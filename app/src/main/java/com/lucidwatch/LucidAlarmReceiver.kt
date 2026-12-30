package com.lucidwatch

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.BatteryManager
import android.os.PowerManager
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class LucidAlarmReceiver : BroadcastReceiver() {
    private fun withWakeLock(context: Context, tag: String, block: () -> Unit) {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, tag)
        try {
            wl.acquire(65_000L)
            block()
        } finally {
            if (wl.isHeld) wl.release()
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        // --- existing handling for clock/boot/debug actions ---
        Log.d("LucidAlarm", "onReceive: action=${intent.action}, extras=${intent.extras?.keySet()}")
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
        /* if (intent.action == "com.lucidwatch.ACTION_DEBUG_SET_ASLEEP") {
            val asleep = intent.getBooleanExtra("asleep", true)

            if (asleep) {
                // Seed fast-track state for E2E test:
                // - sleep onset 2 hours ago (>90min gate)
                // - 5 fake HR values (next sample makes n=6)
                // - 1 confirm already (next elevated+still sample triggers)
                val twoHoursAgo = System.currentTimeMillis() - (2 * 3_600_000L)
                context.getSharedPreferences("lucid_prefs", Context.MODE_PRIVATE)
                        .edit()
                        .putLong("sleep_onset_millis", twoHoursAgo)
                        .putString("hr_history_csv", "60.0,61.0,60.0,62.0,60.0")
                        .putInt("rem_confirm_count", 1)
                        .putBoolean("auto_rem_enabled", true)
                        .apply()
            }

            RealityCheckScheduler.setUserAsleep(context, asleep)
            Log.d("LucidAlarm", "DEBUG: asleep=$asleep")
            return
        } */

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

        val batteryManager = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        when (intent.action) {
            RealityCheckScheduler.ACTION_REALITY_CHECK -> {
                if (!batteryManager.isCharging && !RealityCheckScheduler.isUserAsleep(context)) {
                    withWakeLock(context, "LucidWatch:RealityCheck") {
                        AlarmVibration.realityCheck(context)
                        LucidLogger.logEvent(context, "AWAKE", "REALITY_CHECK", "FIRED")
                    }
                }
            }
            RealityCheckScheduler.ACTION_NIGHT_CUE -> {
                if (!batteryManager.isCharging && RealityCheckScheduler.isUserAsleep(context)) {
                    withWakeLock(context, "LucidWatch:NightCue") {
                        AlarmVibration.nightCue(context)
                        LucidLogger.logEvent(context, "ASLEEP", "NIGHT_CUE", "FIRED")
                    }
                }
            }
        }
    }

    /**
     * LoggerWatch-style passive biometric sample:
     * - short PARTIAL_WAKE_LOCK (25s)
     * - register step counter, accelerometer, heart rate directly (no foreground service)
     * - collect for 2s minimum, up to 18s waiting for a valid HR lock
     * - write CSV rows and feed REM evaluation
     */
}
