package com.lucidwatch

import android.content.Context
import android.media.MediaPlayer
import android.media.MediaRecorder
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class DreamAudioManager(private val context: Context) {

    private var recorder: MediaRecorder? = null
    private var player: MediaPlayer? = null

    fun startRecording(): File {
        val dir = File(context.filesDir, "dreams").apply { if (!exists()) mkdirs() }
        val timestamp = SimpleDateFormat("dd-MM_HH-mm", Locale.getDefault()).format(Date())
        val file = File(dir, "Dream_$timestamp.m4a")

        recorder = MediaRecorder(context).apply {
            setAudioSource(MediaRecorder.AudioSource.MIC)
            setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            setAudioEncodingBitRate(32000)
            setAudioSamplingRate(16000)
            setOutputFile(file.absolutePath)
            prepare()
            start()
        }
        return file
    }

    fun stopRecording() {
        try {
            recorder?.stop()
        } catch (_: Exception) {
        } finally {
            recorder?.release()
            recorder = null
        }
    }

    fun listRecordings(): List<File> {
        val dir = File(context.filesDir, "dreams")
        return dir.listFiles()?.sortedByDescending { it.lastModified() } ?: emptyList()
    }

    fun playRecording(file: File, onComplete: () -> Unit) {
        stopPlayback()
        player = MediaPlayer().apply {
            setDataSource(file.absolutePath)
            prepare()
            setOnCompletionListener { onComplete() }
            start()
        }
    }

    fun stopPlayback() {
        player?.release()
        player = null
    }
}
