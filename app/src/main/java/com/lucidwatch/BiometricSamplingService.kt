package com.lucidwatch

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class BiometricSamplingService : Service() {

    private val scope = CoroutineScope(Dispatchers.IO)
    private var loopJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                    NOTIFICATION_ID,
                    notification,
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        if (loopJob?.isActive == true) return START_STICKY

        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock =
                pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "LucidWatch:BioLoop").apply {
                    setReferenceCounted(false)
                    acquire() // held for the entire ASLEEP session
                }

        loopJob =
                scope.launch {
                    Log.d("LucidAlarm", "Biometric loop started")
                    // Small initial delay so the first sample matches LoggerWatch (30s after sleep
                    // onset)
                    delay(30_000L)
                    while (isActive) {
                        val prefs = getSharedPreferences("lucid_prefs", Context.MODE_PRIVATE)
                        if (!RealityCheckScheduler.isUserAsleep(this@BiometricSamplingService) ||
                                        !RealityCheckScheduler.isAutoRemEnabled(
                                                this@BiometricSamplingService
                                        )
                        ) {
                            Log.d("LucidAlarm", "Loop stopping: not asleep or autoRem off")
                            break
                        }
                        val sleepOnset = prefs.getLong("sleep_onset_millis", 0L)
                        val maxSleepMs = 12 * 3_600_000L
                        if (sleepOnset > 0L && System.currentTimeMillis() - sleepOnset > maxSleepMs
                        ) {
                            Log.d("LucidAlarm", "Stale ASLEEP >12h -> forcing awake")
                            RealityCheckScheduler.setUserAsleep(
                                    this@BiometricSamplingService,
                                    false,
                                    System.currentTimeMillis()
                            )
                            break
                        }
                        val batteryManager =
                                getSystemService(Context.BATTERY_SERVICE) as BatteryManager
                        if (!batteryManager.isCharging) {
                            runSample()
                        } else {
                            Log.d("LucidAlarm", "Sample skipped: charging")
                        }

                        // 5-minute wait, minus the ~20s spent sampling, so cadence stays close to
                        // 5:00
                        delay(INTERVAL_MS)
                    }
                    Log.d("LucidAlarm", "Biometric loop ended")
                    stopSelf()
                }

        return START_STICKY
    }

    override fun onDestroy() {
        loopJob?.cancel()
        wakeLock?.let { if (it.isHeld) it.release() }
        super.onDestroy()
        Log.d("LucidAlarm", "BiometricSamplingService destroyed")
    }

    private suspend fun runSample() {
        val prefs = getSharedPreferences("lucid_prefs", Context.MODE_PRIVATE)
        val sm = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        val mode = if (pm.isPowerSaveMode) "ECONOMY" else "NORMAL"

        val rows = mutableListOf<String>()
        var totalSteps: Float? = null
        var validBpm: Float? = null
        val accelMagnitudes = mutableListOf<Double>()

        val listener =
                object : SensorEventListener {
                    override fun onSensorChanged(event: SensorEvent) {
                        when (event.sensor.type) {
                            Sensor.TYPE_STEP_COUNTER -> {
                                if (totalSteps == null) totalSteps = event.values[0]
                            }
                            Sensor.TYPE_ACCELEROMETER -> {
                                val x = event.values[0].toDouble()
                                val y = event.values[1].toDouble()
                                val z = event.values[2].toDouble()
                                accelMagnitudes.add(sqrt(x * x + y * y + z * z))
                            }
                            Sensor.TYPE_HEART_RATE -> {
                                val bpm = event.values.firstOrNull() ?: 0f
                                Log.d("LucidAlarm", "HR raw: bpm=$bpm acc=${event.accuracy}")
                                if (bpm > 30f &&
                                                event.accuracy >=
                                                        SensorManager.SENSOR_STATUS_ACCURACY_LOW
                                ) {
                                    validBpm = bpm
                                }
                            }
                        }
                    }
                    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
                }

        try {
            sm.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)?.let {
                sm.registerListener(listener, it, SensorManager.SENSOR_DELAY_NORMAL)
            }
            sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let {
                sm.registerListener(listener, it, SensorManager.SENSOR_DELAY_NORMAL)
            }
            sm.getDefaultSensor(Sensor.TYPE_HEART_RATE)?.let {
                sm.registerListener(listener, it, SensorManager.SENSOR_DELAY_FASTEST)
            }

            val deadline = System.currentTimeMillis() + HR_DEADLINE_MS
            delay(2_000L)
            while (validBpm == null && System.currentTimeMillis() < deadline) {
                delay(500L)
            }
        } finally {
            sm.unregisterListener(listener)

            val now = Instant.now()
            val localIso =
                    ZonedDateTime.ofInstant(now, ZoneId.systemDefault())
                            .truncatedTo(ChronoUnit.MILLIS)
                            .toOffsetDateTime()
                            .toString()
            val epoch = now.toEpochMilli()

            totalSteps?.let { current ->
                val prev = prefs.getFloat("last_step_counter", -1f)
                prefs.edit().putFloat("last_step_counter", current).apply()
                val delta = if (prev >= 0f && current >= prev) (current - prev).toDouble() else 0.0
                rows.add("$localIso,$epoch,$mode,ASLEEP,STEPS_DELTA,$delta")
            }

            var movementStd = 0.0
            if (accelMagnitudes.size >= 2) {
                val mean = accelMagnitudes.average()
                movementStd = sqrt(accelMagnitudes.map { (it - mean) * (it - mean) }.average())
                rows.add(
                        "$localIso,$epoch,$mode,ASLEEP,MOVEMENT_STD," +
                                String.format(Locale.US, "%.4f", movementStd)
                )
            }

            validBpm?.let { bpm ->
                rows.add("$localIso,$epoch,$mode,ASLEEP,HEART_RATE,$bpm")
                evaluateRemAndTrigger(prefs, bpm, movementStd, 0.0)
            }

            if (rows.isNotEmpty()) {
                LucidLogger.appendCsv(this, rows)
            }
        }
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
            Log.d("LucidAlarm", "REM skip: elapsed=${elapsedMinutes}m, samples=${history.size}")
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
        val baselineMin = previousSamples.reduce { acc, v -> minOf(acc, v) }
        val isStill = movementStd < 0.08 && stepsDelta <= 5.0
        val isHrElevated = bpm >= (baselineMin + 4.0f)
        val prevConfirm = prefs.getInt("rem_confirm_count", 0)
        val newConfirm = if (isStill && isHrElevated) prevConfirm + 1 else 0
        prefs.edit().putInt("rem_confirm_count", newConfirm).apply()

        val evalSummary =
                "bpm=${bpm.toInt()};base=${baselineMin.toInt()};" +
                        "std=${String.format(Locale.US, "%.3f", movementStd)};c=$newConfirm"
        Log.d("LucidAlarm", "REM eval: $evalSummary")
        LucidLogger.logEvent(this, "ASLEEP", "REM_EVAL", evalSummary)

        if (newConfirm >= 2) {
            val fired = RealityCheckScheduler.triggerBiometricRemCue(this)
            if (fired) {
                prefs.edit().putInt("rem_confirm_count", 0).apply() // reset after successful cue
                LucidLogger.logEvent(
                        this,
                        "ASLEEP",
                        "REM_CUE",
                        "TRIGGERED(bpm=${bpm.toInt()};base=${baselineMin.toInt()})"
                )
            } else {
                Log.d("LucidAlarm", "REM candidate c=$newConfirm blocked by cooldown")
            }
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel =
                    NotificationChannel(
                                    CHANNEL_ID,
                                    "Sleep REM Monitoring",
                                    NotificationManager.IMPORTANCE_LOW
                            )
                            .apply { description = "Runs during sleep to detect REM" }
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                    .createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("LucidWatch")
                .setContentText("Sleep REM monitoring active")
                .setSmallIcon(android.R.drawable.ic_menu_info_details)
                .setOngoing(true)
                .build()
    }

    companion object {
        private const val CHANNEL_ID = "lucidwatch_biometric"
        private const val NOTIFICATION_ID = 4242
        private const val INTERVAL_MS = 5 * 60_000L
        private const val HR_DEADLINE_MS = 20_000L
    }
}
