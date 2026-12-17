package com.lucidwatch

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.BatteryManager
import android.os.VibrationEffect
import android.os.VibratorManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class LucidAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            RealityCheckScheduler.scheduleNextDaytimeCheck(context)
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
        val vibratorManager = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
        val vibrator = vibratorManager.defaultVibrator

        when (intent.action) {
            RealityCheckScheduler.ACTION_REALITY_CHECK -> {
                if (!batteryManager.isCharging && !RealityCheckScheduler.isUserAsleep(context)) {
                    val pattern = longArrayOf(0, 80, 120, 80)
                    val amplitudes = intArrayOf(0, 180, 0, 220)
                    vibrator.vibrate(VibrationEffect.createWaveform(pattern, amplitudes, -1))
                }
                RealityCheckScheduler.scheduleNextDaytimeCheck(context)
            }

            RealityCheckScheduler.ACTION_NIGHT_CUE -> {
                if (!batteryManager.isCharging && RealityCheckScheduler.isUserAsleep(context)) {
                    val pattern = longArrayOf(0, 150, 350, 200, 350, 250)
                    val amplitudes = intArrayOf(0, 45, 0, 75, 0, 105)
                    vibrator.vibrate(VibrationEffect.createWaveform(pattern, amplitudes, -1))
                }
            }
        }
    }
}
