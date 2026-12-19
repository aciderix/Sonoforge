package com.example.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.example.model.AudioSource
import com.example.model.PlaybackState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.min

/**
 * Non-blocking PCM playback engine backed by [AudioTrack] with live playhead tracking.
 */
class AudioPlayer {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var playJob: Job? = null

    @Volatile
    private var activeTrack: AudioTrack? = null

    private val _state = MutableStateFlow(PlaybackState())
    val state: StateFlow<PlaybackState> = _state.asStateFlow()

    fun setLooping(loop: Boolean) {
        _state.update { it.copy(isLooping = loop) }
    }

    fun setActiveSource(source: AudioSource) {
        _state.update { it.copy(activeSource = source) }
    }

    fun play(
        samples: FloatArray,
        sampleRate: Int,
        source: AudioSource = AudioSource.SYNTH,
        tag: String = "studio",
        loop: Boolean = _state.value.isLooping,
        onFinished: (() -> Unit)? = null,
    ) {
        stop()
        if (samples.isEmpty() || sampleRate <= 0) return

        val pcm = ShortArray(samples.size) { i ->
            (samples[i].coerceIn(-1f, 1f) * 32767f).toInt().toShort()
        }
        val durationMs = ((pcm.size.toLong() * 1000L) / sampleRate).coerceAtLeast(30L)
        _state.update {
            it.copy(
                isPlaying = true,
                activeSource = source,
                activeTag = tag,
                isLooping = loop,
                progress = 0f,
            )
        }

        playJob = scope.launch {
            val minBuf = AudioTrack.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            ).coerceAtLeast(2048)

            val track = runCatching {
                AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(minBuf * 2)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
            }.getOrNull()

            if (track == null || track.state != AudioTrack.STATE_INITIALIZED) {
                runCatching { track?.release() }
                _state.update { it.copy(isPlaying = false, activeTag = null, progress = 0f) }
                return@launch
            }
            activeTrack = track

            try {
                track.play()
                val chunkSize = 1024
                do {
                    val startMs = System.currentTimeMillis()
                    var offset = 0
                    while (isActive && offset < pcm.size) {
                        val count = min(chunkSize, pcm.size - offset)
                        val written = track.write(pcm, offset, count)
                        if (written < 0) break
                        offset += written
                        val elapsed = System.currentTimeMillis() - startMs
                        val prog = (elapsed.toFloat() / durationMs).coerceIn(0f, 1f)
                        _state.update { it.copy(progress = prog) }
                    }
                    // Let remaining buffered frames finish playing naturally
                    val remainingMs = durationMs - (System.currentTimeMillis() - startMs)
                    if (isActive && remainingMs > 0L) {
                        val steps = (remainingMs / 32L).coerceIn(1L, 400L)
                        val stepDelay = remainingMs / steps
                        repeat(steps.toInt()) {
                            if (!isActive) return@repeat
                            delay(stepDelay)
                            val elapsed = System.currentTimeMillis() - startMs
                            _state.update { it.copy(progress = (elapsed.toFloat() / durationMs).coerceIn(0f, 1f)) }
                        }
                    }
                } while (isActive && _state.value.isLooping)
            } catch (_: Exception) {
                // Playback cancelled or interrupted cleanly
            } finally {
                runCatching {
                    if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                        track.pause()
                        track.flush()
                    }
                    track.release()
                }
                if (activeTrack === track) activeTrack = null
                _state.update { it.copy(isPlaying = false, activeTag = null, progress = 0f) }
                onFinished?.invoke()
            }
        }
    }

    fun stop() {
        playJob?.cancel()
        playJob = null
        activeTrack?.let { t ->
            runCatching {
                if (t.playState == AudioTrack.PLAYSTATE_PLAYING) {
                    t.pause()
                    t.flush()
                }
            }
        }
        _state.update { it.copy(isPlaying = false, activeTag = null, progress = 0f) }
    }

    fun release() {
        stop()
        scope.cancel()
    }
}
