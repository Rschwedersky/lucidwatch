package com.lucidwatch

import android.content.Context
import android.os.PowerManager
import java.io.File
import java.io.FileWriter
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

data class SensorLogRow(
        val timestampIso: String,
        val epochMs: Long,
        val powerMode: String,
        val sleepState: String,
        val metric: String,
        val value: String
) {
    val shortTime: String
        get() =
                timestampIso
                        .substringAfter("T")
                        .substringBefore(".")
                        .substringBefore("+")
                        .substringBefore("-")
}

object LucidLogger {
    private const val CSV_FILE_NAME = "passive_sleep_log.csv"
    private const val HEADER = "timestamp_iso,epoch_ms,power_mode,sleep_state,metric,value"

    private fun csvFile(context: Context): File {
        val dir = context.getExternalFilesDir(null) ?: context.filesDir
        return File(dir, CSV_FILE_NAME)
    }

    fun appendCsv(context: Context, rows: List<String>) {
        if (rows.isEmpty()) return
        synchronized(LucidLogger::class.java) {
            try {
                val file = csvFile(context)
                val isNew = !file.exists() || file.length() == 0L
                FileWriter(file, true).use { writer ->
                    if (isNew) {
                        writer.append("$HEADER\n")
                    }
                    rows.forEach { writer.append("$it\n") }
                }
            } catch (_: Exception) {}
        }
    }

    fun logEvent(
            context: Context,
            sleepState: String,
            metric: String,
            value: String,
            timestamp: Instant = Instant.now()
    ) {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val mode = if (pm.isPowerSaveMode) "ECONOMY" else "NORMAL"
        val localIso =
                ZonedDateTime.ofInstant(timestamp, ZoneId.systemDefault())
                        .truncatedTo(ChronoUnit.MILLIS)
                        .toOffsetDateTime()
                        .toString()
        val epoch = timestamp.toEpochMilli()
        appendCsv(context, listOf("$localIso,$epoch,$mode,$sleepState,$metric,$value"))
    }

    fun getFileSizeKb(context: Context): Long {
        val file = csvFile(context)
        return if (file.exists()) file.length() / 1024L else 0L
    }

    fun readRecent(context: Context, limit: Int = 80): List<SensorLogRow> {
        synchronized(LucidLogger::class.java) {
            return try {
                val file = csvFile(context)
                if (!file.exists()) return emptyList()
                file.readLines()
                        .drop(1) // skip header
                        .takeLast(limit)
                        .reversed()
                        .mapNotNull { line ->
                            val p = line.split(",", limit = 6)
                            if (p.size == 6) {
                                SensorLogRow(
                                        timestampIso = p[0],
                                        epochMs = p[1].toLongOrNull() ?: 0L,
                                        powerMode = p[2],
                                        sleepState = p[3],
                                        metric = p[4],
                                        value = p[5]
                                )
                            } else null
                        }
            } catch (_: Exception) {
                emptyList()
            }
        }
    }

    fun clear(context: Context) {
        synchronized(LucidLogger::class.java) {
            try {
                val file = csvFile(context)
                if (file.exists()) {
                    file.writeText("$HEADER\n")
                }
            } catch (_: Exception) {}
        }
    }
}
