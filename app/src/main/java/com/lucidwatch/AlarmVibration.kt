package com.lucidwatch

import android.content.Context
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log

object AlarmVibration {

    private const val TAG = "LucidVibration"

    fun realityCheck(context: Context) {
        try {
            val vibrator = getVibrator(context)
            if (!vibrator.hasVibrator()) return

            vibrator.cancel()

            // Timings (ms): [initial delay, buzz, pause, buzz, pause, long buzz]
            val timings = longArrayOf(0, 400, 150, 400, 150, 800)
            // Amplitudes: 0 = off, 255 = maximum motor strength
            val amplitudes = intArrayOf(0, 255, 0, 255, 0, 255)

            val effect =
                    if (vibrator.hasAmplitudeControl()) {
                        VibrationEffect.createWaveform(timings, amplitudes, -1)
                    } else {
                        VibrationEffect.createWaveform(timings, -1)
                    }

            val attributes =
                    VibrationAttributes.Builder().setUsage(VibrationAttributes.USAGE_ALARM).build()

            vibrator.vibrate(effect, attributes)
            Log.d(TAG, "Strong waveform vibration submitted")
        } catch (e: Exception) {
            Log.e(TAG, "Vibration failed", e)
        }
    }

    fun nightCue(context: Context) {
        try {
            val vibrator = getVibrator(context)
            Log.d(TAG, "Night cue vibration requested")

            if (!vibrator.hasVibrator()) {
                Log.e(TAG, "Device has no vibrator")
                return
            }

            vibrator.cancel()

            // Ramping pattern: builds up intensity so it's noticeable in REM sleep without being
            // too jarring
            // Timings (ms): [delay, pulse 1, pause, pulse 2, pause, pulse 3]
            val timings = longArrayOf(0, 300, 250, 450, 250, 700)
            // Amplitudes: ramps from 180 (~70%) up to 255 (100% max power)
            val amplitudes = intArrayOf(0, 180, 0, 220, 0, 255)

            val effect =
                    if (vibrator.hasAmplitudeControl()) {
                        VibrationEffect.createWaveform(timings, amplitudes, -1)
                    } else {
                        VibrationEffect.createWaveform(timings, -1)
                    }

            val attributes =
                    VibrationAttributes.Builder().setUsage(VibrationAttributes.USAGE_ALARM).build()

            vibrator.vibrate(effect, attributes)
            Log.d(TAG, "Strong night cue vibration command sent")
        } catch (e: Exception) {
            Log.e(TAG, "Night vibration failed", e)
        }
    }

    private fun getVibrator(context: Context): Vibrator {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val manager =
                    context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
            manager.defaultVibrator
        } else {
            @Suppress("DEPRECATION") context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }
    }
}
