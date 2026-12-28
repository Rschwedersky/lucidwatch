package com.lucidwatch

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.ServiceCompat
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class BiometricSamplingService : Service() {

    companion object {
        const val ACTION_SAMPLE = "com.lucidwatch.BIOMETRIC_SERVICE_SAMPLE"
        const val EXTRA_FORCE_TEST = "force_test"
        const val EXTRA_SIMULATE_REM = "simulate_rem"

        private const val TAG = "LucidAlarm"
        private const val CHANNEL_ID = "biometric_sampling"
        private const val NOTIFICATION_ID = 4102
        private const val SAMPLE_TIMEOUT_MS = 60_000L
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var samplingJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (samplingJob?.isActive == true) {
            Log.w(TAG, "Sampling already running; ignoring duplicate start")
            return START_NOT_STICKY
        }

        val forceTest = intent?.getBooleanExtra(EXTRA_FORCE_TEST, false) ?: false
        val simulateRem = intent?.getBooleanExtra(EXTRA_SIMULATE_REM, false) ?: false

        createNotificationChannel()

        val notification =
                Notification.Builder(this, CHANNEL_ID)
                        .setSmallIcon(R.mipmap.ic_launcher)
                        .setContentTitle("LucidWatch")
                        .setContentText("Collecting sleep sensor data")
                        .setCategory(Notification.CATEGORY_SERVICE)
                        .setOngoing(true)
                        .setOnlyAlertOnce(true)
                        .build()

        try {
            ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH
            )
        } catch (e: Exception) {
            Log.e(TAG, "Could not start health foreground service", e)
            stopSelf(startId)
            return START_NOT_STICKY
        }

        samplingJob =
                serviceScope.launch {
                    val prefs = getSharedPreferences("lucid_prefs", Context.MODE_PRIVATE)
                    val sm = getSystemService(Context.SENSOR_SERVICE) as SensorManager

                    val totalSteps = AtomicReference<Float?>(null)
                    val validBpm = AtomicReference<Float?>(null)
                    val accelMagnitudes = mutableListOf<Double>()

                    val listener =
                            object : SensorEventListener {
                                override fun onSensorChanged(event: SensorEvent) {
                                    when (event.sensor.type) {
                                        Sensor.TYPE_STEP_COUNTER -> {
                                            totalSteps.compareAndSet(null, event.values[0])
                                        }
                                        Sensor.TYPE_ACCELEROMETER -> {
                                            val x = event.values[0].toDouble()
                                            val y = event.values[1].toDouble()
                                            val z = event.values[2].toDouble()

                                            synchronized(accelMagnitudes) {
                                                accelMagnitudes.add(sqrt(x * x + y * y + z * z))
                                            }
                                        }
                                        Sensor.TYPE_HEART_RATE -> {
                                            val bpm = event.values.firstOrNull() ?: 0f

                                            Log.d(
                                                    TAG,
                                                    "HR event: $bpm (accuracy=${event.accuracy})"
                                            )

                                            if (bpm > 30f &&
                                                            event.accuracy >=
                                                                    SensorManager
                                                                            .SENSOR_STATUS_ACCURACY_LOW
                                            ) {
                                                validBpm.set(bpm)
                                            }
                                        }
                                    }
                                }

                                override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
                            }

                    try {
                        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                        wakeLock =
                                pm.newWakeLock(
                                                PowerManager.PARTIAL_WAKE_LOCK,
                                                "LucidWatch:BiometricService"
                                        )
                                        .apply { acquire(65_000L) }

                        sm.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)?.let {
                            Log.d(
                                    TAG,
                                    "Step registration=${sm.registerListener(
                        listener, it, SensorManager.SENSOR_DELAY_NORMAL
                    )}"
                            )
                        }

                        sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let {
                            Log.d(
                                    TAG,
                                    "Accelerometer registration=${sm.registerListener(
                        listener, it, SensorManager.SENSOR_DELAY_NORMAL
                    )}"
                            )
                        }

                        val hrSensor = sm.getDefaultSensor(Sensor.TYPE_HEART_RATE)
                        val registered =
                                hrSensor?.let {
                                    sm.registerListener(
                                            listener,
                                            it,
                                            SensorManager.SENSOR_DELAY_NORMAL
                                    )
                                }
                                        ?: false

                        val registrationTime = SystemClock.elapsedRealtime()

                        Log.d(
                                TAG,
                                "HR sensor: name=${hrSensor?.name}, " +
                                        "wakeUp=${hrSensor?.isWakeUpSensor}, " +
                                        "minDelay=${hrSensor?.minDelay}, " +
                                        "registered=$registered, " +
                                        "wakeLockHeld=${wakeLock?.isHeld}"
                        )

                        if (!registered) {
                            Log.e(TAG, "HR sensor registration failed")
                        } else {
                            val deadline = registrationTime + SAMPLE_TIMEOUT_MS

                            while (isActive &&
                                    validBpm.get() == null &&
                                    SystemClock.elapsedRealtime() < deadline) {
                                delay(250L)
                            }
                        }

                        val firstEventTime = SystemClock.elapsedRealtime()
                        Log.d(
                                TAG,
                                "HR sampling finished; elapsed=${firstEventTime - registrationTime}ms"
                        )
                    } catch (e: Exception) {
                        Log.e(TAG, "Biometric sampling error", e)
                    } finally {
                        sm.unregisterListener(listener)

                        val stepsDelta =
                                totalSteps.get()?.let { current ->
                                    val previous = prefs.getFloat("last_step_counter", -1f)
                                    prefs.edit().putFloat("last_step_counter", current).apply()

                                    if (previous >= 0f && current >= previous) {
                                        (current - previous).toDouble()
                                    } else {
                                        0.0
                                    }
                                }
                                        ?: 0.0

                        val movementStd =
                                synchronized(accelMagnitudes) {
                                    if (accelMagnitudes.size >= 2) {
                                        val mean = accelMagnitudes.average()
                                        sqrt(
                                                accelMagnitudes
                                                        .map { (it - mean) * (it - mean) }
                                                        .average()
                                        )
                                    } else {
                                        1.0
                                    }
                                }

                        val bpm = validBpm.get()

                        if (bpm != null) {
                            Log.d(
                                    TAG,
                                    "Sleep sample (test=$forceTest, sim=$simulateRem): " +
                                            "HR=$bpm, " +
                                            "moveStd=${"%.4f".format(Locale.US, movementStd)}, " +
                                            "steps=$stepsDelta"
                            )

                            if (forceTest) {
                                if (movementStd < 0.08) {
                                    AlarmVibration.nightCue(this@BiometricSamplingService)
                                    Log.d(TAG, "TEST REM CUE VIBRATION FIRED!")
                                } else {
                                    Log.d(TAG, "TEST REM skipped: wrist moved")
                                }
                            } else {
                                evaluateRemAndTrigger(prefs, bpm, movementStd, stepsDelta)
                            }
                        } else {
                            Log.w(TAG, "HR sensor returned null")
                            LucidLogger.logEvent(
                                    this@BiometricSamplingService,
                                    "ASLEEP",
                                    "HR_NULL",
                                    "std=${String.format(Locale.US, "%.3f", movementStd)}"
                            )
                        }

                        if (simulateRem) {
                            prefs.edit().putBoolean("is_user_asleep", false).apply()
                        }

                        wakeLock?.let { if (it.isHeld) it.release() }
                        wakeLock = null

                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf(startId)
                    }
                }

        return START_NOT_STICKY
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        val channel =
                NotificationChannel(
                                CHANNEL_ID,
                                "Biometric sampling",
                                NotificationManager.IMPORTANCE_LOW
                        )
                        .apply {
                            description = "Temporary sleep sensor sampling"
                            setShowBadge(false)
                        }
        manager.createNotificationChannel(channel)
    }

    private fun evaluateRemAndTrigger(
            prefs: android.content.SharedPreferences,
            bpm: Float,
            movementStd: Double,
            stepsDelta: Double
    ) {
        val now = System.currentTimeMillis()
        val sleepOnset = prefs.getLong("sleep_onset_millis", now)
        val elapsedMinutes = (now - sleepOnset) / 60_000L

        val history =
                prefs.getString("hr_history_csv", "")
                        .orEmpty()
                        .split(",")
                        .mapNotNull { it.toFloatOrNull() }
                        .takeLast(8)
                        .toMutableList()

        history.add(bpm)
        prefs.edit().putString("hr_history_csv", history.joinToString(",")).apply()

        if (elapsedMinutes < 90L || history.size < 6) {
            Log.d(TAG, "REM skip: elapsed=${elapsedMinutes}m, samples=${history.size}")
            LucidLogger.logEvent(
                    this,
                    "ASLEEP",
                    "REM_SKIP",
                    "elapsed=${elapsedMinutes}m;n=${history.size}"
            )
            return
        }

        val previousSamples = history.dropLast(1)
        if (previousSamples.isEmpty()) return

        val baselineMin = previousSamples.reduce { a, b -> minOf(a, b) }
        val isStill = movementStd < 0.08 && stepsDelta <= 5.0
        val isHrElevated = bpm >= baselineMin + 4.0f

        val previousConfirm = prefs.getInt("rem_confirm_count", 0)
        val newConfirm = if (isStill && isHrElevated) previousConfirm + 1 else 0

        prefs.edit().putInt("rem_confirm_count", newConfirm).apply()

        val summary =
                "bpm=${bpm.toInt()};base=${baselineMin.toInt()};" +
                        "std=${String.format(Locale.US, "%.3f", movementStd)};" +
                        "c=$newConfirm"

        Log.d(TAG, "REM eval: $summary")
        LucidLogger.logEvent(this, "ASLEEP", "REM_EVAL", summary)

        if (newConfirm >= 2) {
            LucidLogger.logEvent(
                    this,
                    "ASLEEP",
                    "REM_CUE",
                    "TRIGGERED(bpm=${bpm.toInt()};base=${baselineMin.toInt()})"
            )
            RealityCheckScheduler.triggerBiometricRemCue(this)
        }
    }

    override fun onDestroy() {
        samplingJob?.cancel()
        serviceScope.cancel()

        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null

        super.onDestroy()
    }
}
