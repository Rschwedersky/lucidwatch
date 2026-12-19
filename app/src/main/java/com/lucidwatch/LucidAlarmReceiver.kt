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

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            // Re-register any remaining up-front alarms for today after a watch reboot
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
                Log.d("LucidAlarm", "REALITY CHECK RECEIVED")

                val charging = batteryManager.isCharging
                val asleep = RealityCheckScheduler.isUserAsleep(context)

                Log.d("LucidAlarm", "Conditions: charging=$charging, asleep=$asleep")

                if (!charging && !asleep) {
                    Log.d("LucidAlarm", "Calling realityCheck vibration")
                    val powerManager =
                            context.getSystemService(Context.POWER_SERVICE) as PowerManager

                    val wakeLock =
                            powerManager.newWakeLock(
                                    PowerManager.PARTIAL_WAKE_LOCK,
                                    "LucidWatch:RealityCheck"
                            )

                    try {
                        wakeLock.acquire(5_000L)
                        Log.d("LucidAlarm", "Wake lock acquired")
                        AlarmVibration.realityCheck(context)
                    } finally {
                        if (wakeLock.isHeld) {
                            wakeLock.release()
                            Log.d("LucidAlarm", "Wake lock released")
                        }
                    }
                } else {
                    Log.w("LucidAlarm", "VIBRATION SKIPPED")
                }
                // All alarms are already scheduled up front—no rescheduling needed here!
            }
            RealityCheckScheduler.ACTION_NIGHT_CUE -> {
                Log.d("LucidAlarm", "NIGHT CUE RECEIVED")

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
                        if (wakeLock.isHeld) {
                            wakeLock.release()
                        }
                    }
                }
            }
        }
    }
}
