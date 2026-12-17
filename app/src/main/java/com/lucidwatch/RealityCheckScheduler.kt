package com.lucidwatch

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.random.Random

object RealityCheckScheduler {

    const val ACTION_REALITY_CHECK = "com.lucidwatch.ACTION_REALITY_CHECK"
    const val ACTION_NIGHT_CUE = "com.lucidwatch.ACTION_NIGHT_CUE"

    private const val PREFS_NAME = "lucid_prefs"
    private const val KEY_RC_ENABLED = "rc_enabled"
    private const val KEY_AUTO_REM = "auto_rem_enabled"
    private const val KEY_IS_ASLEEP = "is_user_asleep"
    private const val KEY_SLEEP_LOG = "last_sleep_log"

    fun isRealityCheckEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_RC_ENABLED, false)

    fun setRealityCheckEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_RC_ENABLED, enabled).apply()
        if (enabled) scheduleNextDaytimeCheck(context) else cancelDaytimeCheck(context)
    }

    fun isAutoRemEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_AUTO_REM, false)

    fun setAutoRemEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_AUTO_REM, enabled).apply()
        if (!enabled) cancelNightCues(context)
    }

    fun isUserAsleep(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_IS_ASLEEP, false)

    fun setUserAsleep(context: Context, asleep: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_IS_ASLEEP, asleep).apply()
    }

    fun getLastSleepSummary(context: Context): String =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_SLEEP_LOG, "Nenhum sono registrado ainda") ?: "Nenhum sono registrado ainda"

    fun scheduleNextDaytimeCheck(context: Context) {
        if (!isRealityCheckEnabled(context)) return
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pendingIntent = getDaytimePendingIntent(context)

        val randomDelayMillis = Random.nextLong(45L * 60_000L, 105L * 60_000L)
        var triggerAt = System.currentTimeMillis() + randomDelayMillis

        val cal = Calendar.getInstance().apply { timeInMillis = triggerAt }
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        if (hour >= 23 || hour < 8) {
            cal.set(Calendar.HOUR_OF_DAY, 8)
            cal.set(Calendar.MINUTE, Random.nextInt(5, 45))
            if (hour >= 23) cal.add(Calendar.DAY_OF_YEAR, 1)
            triggerAt = cal.timeInMillis
        }

        if (alarmManager.canScheduleExactAlarms()) {
            alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)
        }
    }

    fun cancelDaytimeCheck(context: Context) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        alarmManager.cancel(getDaytimePendingIntent(context))
    }

    fun scheduleNightCuesFrom(context: Context, sleepStartMillis: Long) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val offsetsMinutes = listOf(300L, 375L, 435L) // 5h, 6h15 e 7h15 após adormecer
        val now = System.currentTimeMillis()
        val timeFormat = SimpleDateFormat("HH:mm", Locale.getDefault())

        val sleepTimeStr = timeFormat.format(Date(sleepStartMillis))
        val cueTimesStr = offsetsMinutes.map { minutes ->
            timeFormat.format(Date(sleepStartMillis + (minutes * 60_000L)))
        }

        val summary = "Dormiu: $sleepTimeStr\nPulsos REM: ${cueTimesStr.joinToString(" • ")}"
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_SLEEP_LOG, summary).apply()

        offsetsMinutes.forEachIndexed { index, minutes ->
            val triggerAt = sleepStartMillis + (minutes * 60_000L)
            if (triggerAt > now) {
                val intent = Intent(context, LucidAlarmReceiver::class.java).apply {
                    action = ACTION_NIGHT_CUE
                }
                val pendingIntent = PendingIntent.getBroadcast(
                    context, 2000 + index, intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                if (alarmManager.canScheduleExactAlarms()) {
                    alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)
                }
            }
        }
    }

    fun cancelNightCues(context: Context) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        for (i in 0..2) {
            val intent = Intent(context, LucidAlarmReceiver::class.java).apply {
                action = ACTION_NIGHT_CUE
            }
            val pendingIntent = PendingIntent.getBroadcast(
                context, 2000 + i, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            alarmManager.cancel(pendingIntent)
        }
    }

    private fun getDaytimePendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, LucidAlarmReceiver::class.java).apply {
            action = ACTION_REALITY_CHECK
        }
        return PendingIntent.getBroadcast(
            context, 1001, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
