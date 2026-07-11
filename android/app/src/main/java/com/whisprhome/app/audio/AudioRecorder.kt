package com.whisprhome.app.audio

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import java.io.File

class AudioRecorder(private val context: Context) {
    private var recorder: MediaRecorder? = null
    private var outputFile: File? = null

    val isRecording: Boolean
        get() = recorder != null

    fun start(): File {
        stopInternal(deleteFile = true)
        val file = File(context.cacheDir, "whisprhome-${System.currentTimeMillis()}.m4a")
        val mediaRecorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(context)
        } else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }
        mediaRecorder.setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
        mediaRecorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
        mediaRecorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
        // Speech-oriented: mono 16 kHz / 48 kbps keeps uploads small; Parakeet wants 16 kHz anyway.
        mediaRecorder.setAudioChannels(1)
        mediaRecorder.setAudioEncodingBitRate(48_000)
        mediaRecorder.setAudioSamplingRate(16_000)
        mediaRecorder.setOutputFile(file.absolutePath)
        mediaRecorder.prepare()
        mediaRecorder.start()
        recorder = mediaRecorder
        outputFile = file
        return file
    }

    fun stop(): File? {
        val file = outputFile
        stopInternal(deleteFile = false)
        return file
    }

    fun cancel() {
        stopInternal(deleteFile = true)
    }

    private fun stopInternal(deleteFile: Boolean) {
        val current = recorder
        recorder = null
        if (current != null) {
            runCatching {
                current.stop()
            }
            runCatching {
                current.reset()
                current.release()
            }
        }
        if (deleteFile) {
            outputFile?.delete()
            outputFile = null
        }
    }
}
