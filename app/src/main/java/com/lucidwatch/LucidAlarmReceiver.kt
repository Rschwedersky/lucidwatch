package com.lucidwatch

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.BatteryManager
import android.os.PowerManager
import android.util.Log
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class LucidAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            if (RealityCheckScheduler.isRealityCheckEnabled(context)) {
                RealityCheckScheduler.scheduleAllDaytimeChecksFromWake(context)
            }
            if (intent.action == Intent.ACTION_DATE_CHANGED ||
                            intent.action == Intent.ACTION_TIME_CHANGED ||
                            intent.action == Intent.ACTION_TIMEZONE_CHANGED
            ) {
                Log.d("LucidAlarm", "Clock/date changed; rebuilding daytime schedule")
                RealityCheckScheduler.scheduleAllDaytimeChecksFromWake(context)
                return
            }

            if (RealityCheckScheduler.isRealityCheckEnabled(context) ||
                            RealityCheckScheduler.isAutoRemEnabled(context)
            ) {
                val pendingResult = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        SleepStateService.registerPassiveSleepListener(context)
                    } finally {
                        pendingResult.finish()
                    }
                }
            }
            return
        }

        val batteryManager = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        when (intent.action) {
            RealityCheckScheduler.ACTION_REALITY_CHECK -> {
                val charging = batteryManager.isCharging
                val asleep = RealityCheckScheduler.isUserAsleep(context)

                if (!charging && !asleep) {
                    val powerManager =
                            context.getSystemService(Context.POWER_SERVICE) as PowerManager
                    val wakeLock =
                            powerManager.newWakeLock(
                                    PowerManager.PARTIAL_WAKE_LOCK,
                                    "LucidWatch:RealityCheck"
                            )
                    try {
                        wakeLock.acquire(5_000L)
                        AlarmVibration.realityCheck(context)
                    } finally {
                        if (wakeLock.isHeld) wakeLock.release()
                    }
                }
            }
            RealityCheckScheduler.ACTION_NIGHT_CUE -> {
                if (!batteryManager.isCharging && RealityCheckScheduler.isUserAsleep(context)) {
                    val powerManager =
                            context.getSystemService(Context.POWER_SERVICE) as PowerManager
                    val wakeLock =
                            powerManager.newWakeLock(
                                    PowerManager.PARTIAL_WAKE_LOCK,
                                    "LucidWatch:NightCue"
                            )
                    try {
                        wakeLock.acquire(5_000L)
                        AlarmVibration.nightCue(context)
                    } finally {
                        if (wakeLock.isHeld) wakeLock.release()
                    }
                }
            }
            RealityCheckScheduler.ACTION_BIOMETRIC_SAMPLE -> {
                val forceTest = intent.getBooleanExtra("force_test", false)
                if (!forceTest &&
                                (batteryManager.isCharging ||
                                        !RealityCheckScheduler.isUserAsleep(context) ||
                                        !RealityCheckScheduler.isAutoRemEnabled(context))
                ) {
                    return
                }

                if (!forceTest) {
                    RealityCheckScheduler.scheduleNextBiometricSample(context)
                }

                val pendingResult = goAsync()
                val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
                val wakeLock =
                        powerManager.newWakeLock(
                                PowerManager.PARTIAL_WAKE_LOCK,
                                "LucidWatch:BiometricSample"
                        )
                wakeLock.acquire(25_000L)

                CoroutineScope(Dispatchers.IO).launch {
                    val sm = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
                    val prefs = context.getSharedPreferences("lucid_prefs", Context.MODE_PRIVATE)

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
                                            if (bpm > 30f &&
                                                            event.accuracy >=
                                                                    SensorManager
                                                                            .SENSOR_STATUS_ACCURACY_LOW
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
                            sm.registerListener(listener, it, SensorManager.SENSOR_DELAY_NORMAL)
                        }

                        val deadline = System.currentTimeMillis() + 18_000L
                        delay(2_000L)
                        while (validBpm == null && System.currentTimeMillis() < deadline) {
                            delay(500L)
                        }
                    } finally {
                        sm.unregisterListener(listener)

                        val stepsDelta =
                                totalSteps?.let { current ->
                                    val prev = prefs.getFloat("last_step_counter", -1f)
                                    prefs.edit().putFloat("last_step_counter", current).apply()
                                    if (prev >= 0f && current >= prev) (current - prev).toDouble()
                                    else 0.0
                                }
                                        ?: 0.0

                        val movementStd =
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

                        if (validBpm != null) {
                            val bpm = validBpm!!
                            Log.d(
                                    "LucidAlarm",
                                    "Sleep sample (test=$forceTest): HR=$bpm, moveStd=${"%.4f".format(movementStd)}, steps=$stepsDelta"
                            )
                            if (forceTest) {
                                // Simulate REM confirmed + fire vibration immediately if wrist is
                                // still
                                if (movementStd < 0.08) {
                                    AlarmVibration.nightCue(context)
                                    Log.d("LucidAlarm", "TEST REM CUE VIBRATION FIRED!")
                                } else {
                                    Log.d(
                                            "LucidAlarm",
                                            "TEST REM skipped: wrist moved (std=$movementStd)"
                                    )
                                }
                            } else {
                                evaluateRemAndTrigger(context, prefs, bpm, movementStd, stepsDelta)
                            }
                        } else {
                            Log.w(
                                    "LucidAlarm",
                                    "Sleep sample: HR sensor returned null (check wrist fit / permission)"
                            )
                        }

                        if (wakeLock.isHeld) wakeLock.release()
                        pendingResult.finish()
                    }
                }
            }
        }
    }

    private fun evaluateRemAndTrigger(
            context: Context,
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

        Log.d(
                "LucidAlarm",
                "REM eval: bpm=$bpm, base=$baselineMin, move=${"%.4f".format(movementStd)}, confirm=$newConfirm"
        )

        if (newConfirm >= 2) {
            RealityCheckScheduler.triggerBiometricRemCue(context)
        }
    }
}
