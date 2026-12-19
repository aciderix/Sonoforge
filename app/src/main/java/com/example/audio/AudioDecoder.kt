package com.example.audio

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.provider.OpenableColumns
import com.example.dsp.DspMath
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min

data class DecodedAudio(
    val samples: FloatArray,
    val sampleRate: Int,
    val displayName: String,
) {
    val durationSec: Float get() = if (sampleRate > 0) samples.size.toFloat() / sampleRate else 0f
}

/**
 * Decodes any Android-supported audio URI into mono normalized float samples at 32 000 Hz,
 * using zero-permission ContentResolver streams.
 */
class AudioDecoder(private val context: Context) {

    companion object {
        private const val TARGET_RATE = 32000
        private const val MAX_DECODE_SECONDS = 45
        private const val MAX_WAV_BYTES = 24 * 1024 * 1024
        private const val CODEC_TIMEOUT_US = 10_000L
    }

    suspend fun decode(uri: Uri, fallbackName: String): DecodedAudio? = withContext(Dispatchers.IO) {
        val displayName = resolveDisplayName(uri) ?: fallbackName
        // Try fast direct WAV parser first (handles PCM 8/16/24/32-bit cleanly without codec quirks)
        tryDecodeWav(uri, displayName)?.let { return@withContext it }
        // Fallback to MediaExtractor + MediaCodec for MP3, OGG, M4A, AAC, FLAC, Opus, etc.
        tryDecodeWithMediaCodec(uri, displayName)
    }

    fun resolveDisplayName(uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val raw = c.getString(0)?.trim().orEmpty()
                    if (raw.isNotEmpty()) raw.substringBeforeLast('.') else null
                } else {
                    null
                }
            }
        }.getOrNull()
    }

    private fun tryDecodeWav(uri: Uri, displayName: String): DecodedAudio? {
        return runCatching {
            val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
                val header = ByteArray(12)
                if (readFully(input, header) < 12) return null
                val riff = String(header, 0, 4, Charsets.US_ASCII)
                val wave = String(header, 8, 4, Charsets.US_ASCII)
                if (riff != "RIFF" || wave != "WAVE") return null
                val out = ByteArrayOutputStream()
                out.write(header)
                val chunk = ByteArray(8192)
                var total = 12
                while (total < MAX_WAV_BYTES) {
                    val n = input.read(chunk)
                    if (n <= 0) break
                    val take = min(n, MAX_WAV_BYTES - total)
                    out.write(chunk, 0, take)
                    total += take
                }
                out.toByteArray()
            } ?: return null

            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            buf.position(12)
            var audioFormat = 0
            var channels = 1
            var sampleRate = 0
            var bitsPerSample = 16
            var dataOffset = -1
            var dataSize = 0

            while (buf.remaining() >= 8) {
                val id = ByteArray(4).also { buf.get(it) }.toString(Charsets.US_ASCII)
                val size = buf.int.coerceAtLeast(0)
                if (id == "fmt " && size >= 16 && buf.remaining() >= size) {
                    val start = buf.position()
                    audioFormat = buf.short.toInt() and 0xFFFF
                    channels = (buf.short.toInt() and 0xFFFF).coerceIn(1, 8)
                    sampleRate = buf.int
                    buf.int // byteRate
                    buf.short // blockAlign
                    bitsPerSample = buf.short.toInt() and 0xFFFF
                    buf.position(start + size)
                } else if (id == "data") {
                    dataOffset = buf.position()
                    dataSize = min(size, buf.remaining())
                    break
                } else {
                    val skip = min(size, buf.remaining())
                    buf.position(buf.position() + skip)
                }
                if (size % 2 == 1 && buf.hasRemaining()) buf.get()
            }

            if (dataOffset < 0 || sampleRate !in 4000..192000) return null
            if (audioFormat != 1 && audioFormat != 3) return null // PCM or IEEE float only
            val bytesPerSample = bitsPerSample / 8
            if (bytesPerSample !in 1..4) return null
            val frameStride = bytesPerSample * channels
            val maxFrames = sampleRate * MAX_DECODE_SECONDS
            val totalFrames = min(dataSize / frameStride, maxFrames)
            if (totalFrames <= 0) return null

            val mono = FloatArray(totalFrames)
            val invCh = 1f / channels
            var pos = dataOffset
            for (f in 0 until totalFrames) {
                var sum = 0f
                for (ch in 0 until channels) {
                    val s = when {
                        audioFormat == 3 && bitsPerSample == 32 -> buf.getFloat(pos)
                        bitsPerSample == 16 -> buf.getShort(pos) / 32768f
                        bitsPerSample == 8 -> ((buf.get(pos).toInt() and 0xFF) - 128) / 128f
                        bitsPerSample == 24 -> {
                            val b0 = buf.get(pos).toInt() and 0xFF
                            val b1 = (buf.get(pos + 1).toInt() and 0xFF) shl 8
                            val b2 = buf.get(pos + 2).toInt() shl 16
                            (b0 or b1 or b2) / 8388608f
                        }
                        bitsPerSample == 32 -> buf.getInt(pos) / 2147483648f
                        else -> 0f
                    }
                    sum += if (s.isFinite()) s else 0f
                    pos += bytesPerSample
                }
                mono[f] = (sum * invCh).coerceIn(-1f, 1f)
            }

            val resampled = DspMath.resampleLinear(mono, sampleRate, TARGET_RATE)
            DecodedAudio(resampled, TARGET_RATE, displayName)
        }.getOrNull()
    }

    private fun tryDecodeWithMediaCodec(uri: Uri, displayName: String): DecodedAudio? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        return runCatching {
            extractor.setDataSource(context, uri, null)
            var audioTrack = -1
            var format: MediaFormat? = null
            var mime: String? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val m = f.getString(MediaFormat.KEY_MIME).orEmpty()
                if (m.startsWith("audio/")) {
                    audioTrack = i
                    format = f
                    mime = m
                    break
                }
            }
            if (audioTrack < 0 || format == null || mime == null) return null
            extractor.selectTrack(audioTrack)

            var sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 8)
            var isFloatPcm = false

            codec = MediaCodec.createDecoderByType(mime).apply {
                configure(format, null, null, 0)
                start()
            }
            val activeCodec = codec ?: return null
            val info = MediaCodec.BufferInfo()
            val maxMonoSamples = sampleRate * MAX_DECODE_SECONDS
            val collector = FloatCollector(min(maxMonoSamples, sampleRate * 8))

            var sawInputEos = false
            var sawOutputEos = false
            var idleLoops = 0

            while (!sawOutputEos && collector.size < maxMonoSamples && idleLoops < 400) {
                if (!sawInputEos) {
                    val inIdx = activeCodec.dequeueInputBuffer(CODEC_TIMEOUT_US)
                    if (inIdx >= 0) {
                        val inBuf = activeCodec.getInputBuffer(inIdx)
                        if (inBuf != null) {
                            val read = extractor.readSampleData(inBuf, 0)
                            if (read < 0) {
                                activeCodec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                sawInputEos = true
                            } else {
                                activeCodec.queueInputBuffer(inIdx, 0, read, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                }

                val outIdx = activeCodec.dequeueOutputBuffer(info, CODEC_TIMEOUT_US)
                when {
                    outIdx >= 0 -> {
                        idleLoops = 0
                        val outBuf = activeCodec.getOutputBuffer(outIdx)
                        if (outBuf != null && info.size > 0) {
                            outBuf.position(info.offset)
                            outBuf.limit(info.offset + info.size)
                            val le = outBuf.slice().order(ByteOrder.LITTLE_ENDIAN)
                            val invCh = 1f / channels
                            if (isFloatPcm) {
                                val frames = info.size / (4 * channels)
                                for (f in 0 until frames) {
                                    var sum = 0f
                                    for (ch in 0 until channels) sum += le.float
                                    collector.add((sum * invCh).coerceIn(-1f, 1f))
                                    if (collector.size >= maxMonoSamples) break
                                }
                            } else {
                                val frames = info.size / (2 * channels)
                                for (f in 0 until frames) {
                                    var sum = 0f
                                    for (ch in 0 until channels) sum += le.short / 32768f
                                    collector.add((sum * invCh).coerceIn(-1f, 1f))
                                    if (collector.size >= maxMonoSamples) break
                                }
                            }
                        }
                        activeCodec.releaseOutputBuffer(outIdx, false)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            sawOutputEos = true
                        }
                    }
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outFmt = activeCodec.outputFormat
                        if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            sampleRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        }
                        if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            channels = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 8)
                        }
                        if (outFmt.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                            isFloatPcm = outFmt.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                        }
                    }
                    else -> idleLoops++
                }
            }

            if (collector.size < 64) return null
            val resampled = DspMath.resampleLinear(collector.toFloatArray(), sampleRate, TARGET_RATE)
            DecodedAudio(resampled, TARGET_RATE, displayName)
        }.also {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }.getOrNull()
    }

    private fun readFully(input: java.io.InputStream, dest: ByteArray): Int {
        var offset = 0
        while (offset < dest.size) {
            val n = input.read(dest, offset, dest.size - offset)
            if (n <= 0) break
            offset += n
        }
        return offset
    }
}

private class FloatCollector(initialCapacity: Int) {
    private var data = FloatArray(initialCapacity.coerceAtLeast(1024))
    var size: Int = 0
        private set

    fun add(value: Float) {
        if (size == data.size) {
            data = data.copyOf(data.size * 2)
        }
        data[size++] = value
    }

    fun toFloatArray(): FloatArray = data.copyOf(size)
}
