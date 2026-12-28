package com.lucidwatch

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.BatteryManager
import android.os.PowerManager
import android.util.Log
import androidx.core.content.ContextCompat
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class LucidAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_DATE_CHANGED ||
                        intent.action == Intent.ACTION_TIME_CHANGED ||
                        intent.action == Intent.ACTION_TIMEZONE_CHANGED
        ) {
            Log.d("LucidAlarm", "Clock/date changed; rebuilding daytime schedule")
            if (RealityCheckScheduler.isRealityCheckEnabled(context)) {
                RealityCheckScheduler.scheduleAllDaytimeChecksFromWake(context)
            }
            return
        }

        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            if (RealityCheckScheduler.isRealityCheckEnabled(context)) {
                RealityCheckScheduler.scheduleAllDaytimeChecksFromWake(context)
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

        if (intent.action == "com.lucidwatch.ACTION_DEBUG_SET_ASLEEP") {
            val asleep = intent.getBooleanExtra("asleep", true)

            RealityCheckScheduler.setAutoRemEnabled(context, true)
            RealityCheckScheduler.setUserAsleep(context, asleep)

            Log.d(
                    "LucidAlarm",
                    "DEBUG sleep state set: asleep=$asleep, " +
                            "autoRem=${RealityCheckScheduler.isAutoRemEnabled(context)}"
            )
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
                        wakeLock.acquire(65_000L)
                        AlarmVibration.realityCheck(context)
                        LucidLogger.logEvent(context, "AWAKE", "REALITY_CHECK", "FIRED")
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
                        wakeLock.acquire(65_000L)
                        AlarmVibration.nightCue(context)
                        LucidLogger.logEvent(context, "ASLEEP", "NIGHT_CUE", "FIRED")
                    } finally {
                        if (wakeLock.isHeld) wakeLock.release()
                    }
                }
            }
            RealityCheckScheduler.ACTION_BIOMETRIC_SAMPLE -> {
                val prefs = context.getSharedPreferences("lucid_prefs", Context.MODE_PRIVATE)

                val forceTest = intent.getBooleanExtra("force_test", false)
                val simulateRem = intent.getBooleanExtra("simulate_rem", false)

                // Prepare simulated sleep state for testing.
                if (simulateRem) {
                    val twoHoursAgo = System.currentTimeMillis() - (2 * 3_600_000L)

                    prefs.edit()
                            .putBoolean("auto_rem_enabled", true)
                            .putBoolean("is_user_asleep", true)
                            .putLong("sleep_onset_millis", twoHoursAgo)
                            .putString("hr_history_csv", "60.0,61.0,60.0,62.0,60.0,61.0")
                            .putInt("rem_confirm_count", 1)
                            .remove("last_rem_cue_millis")
                            .apply()
                }

                // Skip sampling when the user is not sleeping,
                // Auto REM is disabled, or the watch is charging.
                if (!forceTest &&
                                !simulateRem &&
                                (batteryManager.isCharging ||
                                        !RealityCheckScheduler.isUserAsleep(context) ||
                                        !RealityCheckScheduler.isAutoRemEnabled(context))
                ) {
                    Log.d(
                            "LucidAlarm",
                            "Biometric sample skipped: " +
                                    "charging=${batteryManager.isCharging}, " +
                                    "asleep=${RealityCheckScheduler.isUserAsleep(context)}, " +
                                    "autoRem=${RealityCheckScheduler.isAutoRemEnabled(context)}"
                    )
                    return
                }

                // Schedule the next sample before starting this one.
                if (!forceTest && !simulateRem) {
                    RealityCheckScheduler.scheduleNextBiometricSample(context)
                }

                // Delegate all sensor collection to the foreground service.
                val serviceIntent =
                        Intent(context, BiometricSamplingService::class.java).apply {
                            action = BiometricSamplingService.ACTION_SAMPLE

                            putExtra(BiometricSamplingService.EXTRA_FORCE_TEST, forceTest)

                            putExtra(BiometricSamplingService.EXTRA_SIMULATE_REM, simulateRem)
                        }

                try {
                    ContextCompat.startForegroundService(context, serviceIntent)

                    Log.d(
                            "LucidAlarm",
                            "Biometric sampling service requested " +
                                    "(forceTest=$forceTest, simulateRem=$simulateRem)"
                    )
                } catch (e: Exception) {
                    Log.e("LucidAlarm", "Failed to start biometric sampling service", e)

                    // Record service-start failure.
                    LucidLogger.logEvent(
                            context,
                            "ASLEEP",
                            "HR_SERVICE_ERROR",
                            e.javaClass.simpleName
                    )

                    // Restore the simulated state after a failed test.
                    if (simulateRem) {
                        prefs.edit().putBoolean("is_user_asleep", false).apply()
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
            LucidLogger.logEvent(
                    context,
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
                "bpm=${bpm.toInt()};base=${baselineMin.toInt()};std=${String.format(Locale.US, "%.3f", movementStd)};c=$newConfirm"
        Log.d("LucidAlarm", "REM eval: $evalSummary")
        LucidLogger.logEvent(context, "ASLEEP", "REM_EVAL", evalSummary)
        if (newConfirm >= 2) {
            LucidLogger.logEvent(
                    context,
                    "ASLEEP",
                    "REM_CUE",
                    "TRIGGERED(bpm=${bpm.toInt()};base=${baselineMin.toInt()})"
            )
            RealityCheckScheduler.triggerBiometricRemCue(context)
        }
    }
}
