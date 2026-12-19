package com.example.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.math.sqrt

/**
 * Lightweight on-demand microphone recorder (mono PCM 16-bit, 44 100 Hz, max 8 seconds).
 * Caller must ensure RECORD_AUDIO permission is granted before invoking [record].
 */
class AudioRecorder {

    companion object {
        const val SAMPLE_RATE = 44100
        const val MAX_SECONDS = 8.0f
    }

    @Volatile
    private var stopRequested = false

    fun requestStop() {
        stopRequested = true
    }

    @SuppressLint("MissingPermission")
    suspend fun record(
        onProgress: (elapsedSec: Float, level: Float) -> Unit,
    ): FloatArray? = withContext(Dispatchers.IO) {
        stopRequested = false
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuf <= 0) return@withContext null

        val bufBytes = (minBuf * 2).coerceAtLeast(4096)
        val recorder = runCatching {
            AudioRecord(
                MediaRecorder.AudioSource.MIC,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufBytes,
            )
        }.getOrNull() ?: return@withContext null

        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            return@withContext null
        }

        val maxSamples = (SAMPLE_RATE * MAX_SECONDS).toInt()
        val captured = FloatArray(maxSamples)
        var written = 0
        val chunk = ShortArray(1024)

        return@withContext try {
            recorder.startRecording()
            while (isActive && !stopRequested && written < maxSamples) {
                val toRead = minOf(chunk.size, maxSamples - written)
                val read = recorder.read(chunk, 0, toRead)
                if (read > 0) {
                    var sumSq = 0.0
                    for (i in 0 until read) {
                        val f = chunk[i] / 32768f
                        captured[written + i] = f
                        sumSq += f * f
                    }
                    written += read
                    val rms = sqrt(sumSq / read).toFloat()
                    val level = (rms * 3.8f).coerceIn(0f, 1f)
                    onProgress(written.toFloat() / SAMPLE_RATE, level)
                } else if (read < 0) {
                    break
                }
            }
            if (written > 0) captured.copyOf(written) else null
        } catch (_: Exception) {
            null
        } finally {
            runCatching { recorder.stop() }
            runCatching { recorder.release() }
        }
    }
}
