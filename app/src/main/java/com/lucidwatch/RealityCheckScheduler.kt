package com.lucidwatch

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Log
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.random.Random

object RealityCheckScheduler {

    const val ACTION_REALITY_CHECK = "com.lucidwatch.ACTION_REALITY_CHECK"
    const val ACTION_NIGHT_CUE = "com.lucidwatch.ACTION_NIGHT_CUE"

    // Change this default anytime, or adjust at runtime via setDailyCheckCount()
    const val DEFAULT_DAILY_CHECKS = 5
    const val ACTION_BIOMETRIC_SAMPLE = "com.lucidwatch.ACTION_BIOMETRIC_SAMPLE"

    private const val WAKING_WINDOW_HOURS = 16L
    private const val MIN_FIRST_DELAY_MINUTES = 20L
    private const val DAYTIME_REQUEST_CODE_BASE = 1000
    private const val MAX_DAILY_CHECKS = 24

    private const val PREFS_NAME = "lucid_prefs"
    private const val KEY_RC_ENABLED = "rc_enabled"
    private const val KEY_AUTO_REM = "auto_rem_enabled"
    private const val KEY_IS_ASLEEP = "is_user_asleep"
    private const val KEY_SLEEP_LOG = "last_sleep_log"
    private const val KEY_WAKE_TIME = "wake_time_millis"
    private const val KEY_DAILY_CHECK_COUNT = "daily_check_count"
    private const val KEY_DAYTIME_SCHEDULE = "daytime_schedule_csv"
    private const val BIOMETRIC_REQUEST_CODE = 3001
    private const val BIOMETRIC_INTERVAL_MS = 5 * 60_000L // 5 minutes
    private const val KEY_LAST_REM_CUE = "last_rem_cue_millis"
    private const val REM_COOLDOWN_MS = 45 * 60_000L
    private const val KEY_FIRED_REM_CUES = "fired_rem_cues_csv"
    private const val KEY_SLEEP_ONSET = "sleep_onset_millis"

    /**
     * Call this in SleepStateService when night sleep starts so last night's log resets cleanly.
     */
    fun startNewNightSession(context: Context, sleepStartMillis: Long) {
        val timeStr = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(sleepStartMillis))
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putLong(KEY_SLEEP_ONSET, sleepStartMillis)
                .putString(KEY_SLEEP_LOG, "Sleep started: $timeStr")
                .remove(KEY_FIRED_REM_CUES)
                .remove("hr_history_csv")
                .remove("last_step_counter")
                .putInt("rem_confirm_count", 0)
                .apply()
    }

    fun triggerBiometricRemCue(context: Context) {
        if (!isAutoRemEnabled(context) || !isUserAsleep(context)) return

        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val lastCue = prefs.getLong(KEY_LAST_REM_CUE, 0L)

        if (now - lastCue < REM_COOLDOWN_MS) return

        // Append this cue's timestamp to the night's fired list
        val existing = prefs.getString(KEY_FIRED_REM_CUES, "").orEmpty()
        val updated = if (existing.isEmpty()) "$now" else "$existing,$now"

        prefs.edit().putLong(KEY_LAST_REM_CUE, now).putString(KEY_FIRED_REM_CUES, updated).apply()

        val timeStr = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(now))
        Log.d("LucidAlarm", "Biometric REM detected at $timeStr -> firing cue!")

        val batteryManager =
                context.getSystemService(Context.BATTERY_SERVICE) as android.os.BatteryManager
        if (!batteryManager.isCharging) {
            AlarmVibration.nightCue(context)
            LucidLogger.logEvent(context, "ASLEEP", "NIGHT_CUE", "FIRED")
        }
    }

    /** Returns formatted HH:mm strings for every REM cue triggered last night. */
    fun getLastNightRemCues(context: Context): List<String> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
        return prefs.getString(KEY_FIRED_REM_CUES, "")
                .orEmpty()
                .split(",")
                .mapNotNull { it.toLongOrNull() }
                .sorted()
                .map { fmt.format(Date(it)) }
    }

    /** Returns formatted sleep onset time (e.g., "00:12") or null if none recorded. */
    fun getLastSleepOnsetTime(context: Context): String? {
        val onset =
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                        .getLong(KEY_SLEEP_ONSET, 0L)
        if (onset <= 0L) return null
        return SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(onset))
    }

    fun scheduleNextBiometricSample(context: Context, delayMs: Long = BIOMETRIC_INTERVAL_MS) {
        if (!isAutoRemEnabled(context) || !isUserAsleep(context)) return
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        if (!alarmManager.canScheduleExactAlarms()) return

        alarmManager.setExactAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                System.currentTimeMillis() + delayMs,
                getBiometricPendingIntent(context)
        )
    }

    fun cancelBiometricSampling(context: Context) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        alarmManager.cancel(getBiometricPendingIntent(context))
    }

    private fun getBiometricPendingIntent(context: Context): PendingIntent {
        val intent =
                Intent(context, LucidAlarmReceiver::class.java).apply {
                    action = ACTION_BIOMETRIC_SAMPLE
                }
        return PendingIntent.getBroadcast(
                context,
                BIOMETRIC_REQUEST_CODE,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    fun isRealityCheckEnabled(context: Context): Boolean =
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .getBoolean(KEY_RC_ENABLED, false)

    fun setRealityCheckEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_RC_ENABLED, enabled)
                .apply()
        if (enabled) {
            scheduleAllDaytimeChecksFromWake(context)
        } else {
            cancelAllDaytimeChecks(context)
        }
    }

    /** Get how many reality checks are scheduled per waking day (defaults to 5). */
    fun getDailyCheckCount(context: Context): Int =
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .getInt(KEY_DAILY_CHECK_COUNT, DEFAULT_DAILY_CHECKS)

    /** Change the number of daily checks anytime and immediately rebuild today's alarms. */
    fun setDailyCheckCount(context: Context, count: Int) {
        val safeCount = count.coerceIn(1, MAX_DAILY_CHECKS)
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putInt(KEY_DAILY_CHECK_COUNT, safeCount)
                .apply()
        if (isRealityCheckEnabled(context)) {
            scheduleAllDaytimeChecksFromWake(context)
        }
    }

    fun isAutoRemEnabled(context: Context): Boolean =
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .getBoolean(KEY_AUTO_REM, false)

    fun setAutoRemEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_AUTO_REM, enabled)
                .apply()
        if (!enabled) cancelNightCues(context)
    }

    fun isUserAsleep(context: Context): Boolean =
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .getBoolean(KEY_IS_ASLEEP, false)

    fun setUserAsleep(
            context: Context,
            asleep: Boolean,
            stateChangeMillis: Long = System.currentTimeMillis()
    ) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val wasAsleep = prefs.getBoolean(KEY_IS_ASLEEP, false)

        prefs.edit().putBoolean(KEY_IS_ASLEEP, asleep).apply()

        if (asleep) {
            // Cancel any leftover daytime alarms while sleeping
            cancelAllDaytimeChecks(context)
            if (!wasAsleep && isAutoRemEnabled(context)) {
                startNewNightSession(context, stateChangeMillis)
                scheduleNextBiometricSample(context, delayMs = 30_000L)
                Log.d("LucidAlarm", "Sleep detected -> biometric sampling scheduled in 30s")
            }
        } else if (wasAsleep) {
            // Transitioned from asleep -> awake: stop overnight sampling and schedule daytime
            // checks
            cancelBiometricSampling(context)
            prefs.edit().putLong(KEY_WAKE_TIME, stateChangeMillis).apply()
            Log.d("LucidAlarm", "Wake-up detected at ${Date(stateChangeMillis)}")
            if (isRealityCheckEnabled(context)) {
                scheduleAllDaytimeChecksFromWake(context, stateChangeMillis)
            }
        }
    }

    fun getLastSleepSummary(context: Context): String {
        val preferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val timeFormat = SimpleDateFormat("HH:mm", Locale.getDefault())
        val upcomingTimes =
                preferences
                        .getString(KEY_DAYTIME_SCHEDULE, "")
                        .orEmpty()
                        .split(",")
                        .mapNotNull { it.toLongOrNull() }
                        .filter { it > now }
                        .sorted()
                        .map { timeFormat.format(Date(it)) }

        return when {
            !isRealityCheckEnabled(context) -> "Daytime reminders are off"
            isUserAsleep(context) -> "Daytime reminders paused (sleeping)"
            upcomingTimes.isNotEmpty() ->
                    "Today's checks (${upcomingTimes.size}):\n${upcomingTimes.joinToString(" • ")}"
            else -> "All daytime reminders done for today"
        }
    }

    /**
     * Generates and registers ALL [count] daytime alarms up front in one pass based on
     * [wakeTimeMillis].
     */
    fun scheduleAllDaytimeChecksFromWake(context: Context, wakeTimeMillis: Long? = null) {
        cancelAllDaytimeChecks(context)

        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        if (!isRealityCheckEnabled(context) || isUserAsleep(context)) {
            Log.d("LucidAlarm", "Scheduling skipped: disabled or sleeping")
            return
        }

        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

        if (!alarmManager.canScheduleExactAlarms()) {
            Log.e("LucidAlarm", "Cannot schedule: exact alarm permission missing")
            return
        }

        val now = System.currentTimeMillis()
        val totalWakingMillis = WAKING_WINDOW_HOURS * 3_600_000L
        val storedWake = prefs.getLong(KEY_WAKE_TIME, 0L)

        // Reuse the previous wake time only while its 16-hour waking window
        // is still active. Otherwise, start a fresh schedule from now.
        val anchorWakeTime =
                when {
                    wakeTimeMillis != null -> wakeTimeMillis
                    storedWake in (now - totalWakingMillis)..now -> storedWake
                    else -> now
                }

        // Persist the actual anchor used for this schedule.
        prefs.edit().putLong(KEY_WAKE_TIME, anchorWakeTime).apply()

        val count = getDailyCheckCount(context)
        val firstAllowedMillis = anchorWakeTime + MIN_FIRST_DELAY_MINUTES * 60_000L
        val endOfDayMillis = anchorWakeTime + totalWakingMillis

        if (endOfDayMillis <= now + 5_000L) {
            Log.d("LucidAlarm", "Waking window expired; no alarms to schedule")
            return
        }

        val usableStart = maxOf(firstAllowedMillis, now + 5_000L)
        val usableSpan = endOfDayMillis - usableStart

        if (usableSpan <= 0L) {
            Log.d("LucidAlarm", "No remaining daytime scheduling window")
            return
        }

        val sliceSize = usableSpan / count
        val scheduledTimes = mutableListOf<Long>()

        for (i in 0 until count) {
            val sliceStart = usableStart + (i * sliceSize)
            val sliceEnd =
                    if (i == count - 1) {
                        endOfDayMillis
                    } else {
                        sliceStart + sliceSize
                    }

            val buffer = (sliceEnd - sliceStart) / 10L
            val minTime = sliceStart + buffer
            val maxTime = (sliceEnd - buffer).coerceAtLeast(minTime + 1L)

            if (maxTime <= minTime) continue

            val triggerAt = Random.nextLong(minTime, maxTime)

            if (triggerAt > now + 5_000L) {
                alarmManager.setExactAndAllowWhileIdle(
                        AlarmManager.RTC_WAKEUP,
                        triggerAt,
                        getDaytimePendingIntent(context, i)
                )
                scheduledTimes.add(triggerAt)
            }
        }

        prefs.edit().putString(KEY_DAYTIME_SCHEDULE, scheduledTimes.joinToString(",")).apply()

        val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())

        Log.d(
                "LucidAlarm",
                "Scheduled ${scheduledTimes.size}/$count daytime alarms. " +
                        "Wake anchor: ${fmt.format(Date(anchorWakeTime))}. " +
                        "Times: ${scheduledTimes.joinToString(", ") { fmt.format(Date(it)) }}"
        )
    }

    /** Cancels all possible up-front daytime alarms (request codes 1000..1023). */
    fun cancelAllDaytimeChecks(context: Context) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        for (i in 0 until MAX_DAILY_CHECKS) {
            alarmManager.cancel(getDaytimePendingIntent(context, i))
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .remove(KEY_DAYTIME_SCHEDULE)
                .apply()
    }

    fun cancelNightCues(context: Context) {
        cancelBiometricSampling(context)
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        for (i in 0..2) {
            val intent =
                    Intent(context, LucidAlarmReceiver::class.java).apply {
                        action = ACTION_NIGHT_CUE
                    }
            val pendingIntent =
                    PendingIntent.getBroadcast(
                            context,
                            2000 + i,
                            intent,
                            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
            alarmManager.cancel(pendingIntent)
        }
    }
    private fun getDaytimePendingIntent(context: Context, index: Int): PendingIntent {
        val intent =
                Intent(context, LucidAlarmReceiver::class.java).apply {
                    action = ACTION_REALITY_CHECK
                }
        return PendingIntent.getBroadcast(
                context,
                DAYTIME_REQUEST_CODE_BASE + index,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
