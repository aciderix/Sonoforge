package com.example.dsp

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

object DspMath {
    const val TWO_PI = (2.0 * PI).toFloat()
    const val TWO_PI_D = 2.0 * PI

    // 8 display bands & aperiodicity band edges spanning 40 Hz – 16 kHz
    val BARK_BAND_EDGES = floatArrayOf(
        40f, 220f, 520f, 1000f, 1900f, 3400f, 5800f, 9500f, 15800f,
    )

    val BARK_BAND_LABELS = listOf("130", "350", "740", "1.4k", "2.6k", "4.5k", "7.5k", "12k")

    fun round1(value: Float): Float =
        if (value.isNaN() || value.isInfinite()) 0f else (value * 10f).roundToInt() / 10f

    fun round2(value: Float): Float =
        if (value.isNaN() || value.isInfinite()) 0f else (value * 100f).roundToInt() / 100f

    fun round3(value: Float): Float =
        if (value.isNaN() || value.isInfinite()) 0f else (value * 1000f).roundToInt() / 1000f

    fun hannWindow(size: Int): FloatArray = FloatArray(size) { i ->
        if (size <= 1) 1f else (0.5f * (1f - cos(TWO_PI * i / size)))
    }

    fun hzToMel(hz: Float): Float = (2595.0 * log10(1.0 + hz / 700.0)).toFloat()

    fun melToHz(mel: Float): Float = (700.0 * (10.0.pow(mel / 2595.0) - 1.0)).toFloat()

    fun buildMelBandCenters(numBands: Int, minHz: Float, maxHz: Float): FloatArray {
        val mMin = hzToMel(minHz)
        val mMax = hzToMel(maxHz)
        return FloatArray(numBands) { i ->
            val t = (i + 1).toFloat() / (numBands + 1)
            melToHz(mMin + t * (mMax - mMin))
        }
    }

    fun buildMelBandEdges(numBands: Int, minHz: Float, maxHz: Float): FloatArray {
        val mMin = hzToMel(minHz)
        val mMax = hzToMel(maxHz)
        return FloatArray(numBands + 2) { i ->
            val t = i.toFloat() / (numBands + 1)
            melToHz(mMin + t * (mMax - mMin))
        }
    }

    fun ampToDb(amp: Float, floorDb: Float = -96f): Float {
        if (amp <= 1e-6f) return floorDb
        return (20.0 * log10(amp.toDouble())).toFloat().coerceAtLeast(floorDb)
    }

    fun dbToAmp(db: Float): Float = 10.0.pow(db / 20.0).toFloat()

    fun fftInPlace(real: FloatArray, imag: FloatArray) {
        FftEngine(real.size).forward(real, imag)
    }

    fun removeDcAndNormalize(input: FloatArray): Pair<FloatArray, Float> {
        if (input.isEmpty()) return FloatArray(0) to 0f
        var sum = 0.0
        for (v in input) sum += v
        val mean = (sum / input.size).toFloat()
        var peak = 0f
        val out = FloatArray(input.size)
        for (i in input.indices) {
            val centered = input[i] - mean
            out[i] = centered
            val a = abs(centered)
            if (a > peak) peak = a
        }
        if (peak > 1e-6f) {
            val scale = 0.92f / peak
            for (i in out.indices) out[i] *= scale
        }
        return out to peak
    }

    /** Clean Catmull-Rom cubic Hermite resampler (far smoother highs than linear). */
    fun resampleCubic(input: FloatArray, srcRate: Int, dstRate: Int): FloatArray {
        if (input.isEmpty() || srcRate == dstRate || srcRate <= 0 || dstRate <= 0) {
            return input.copyOf()
        }
        val src = if (srcRate > dstRate * 1.05) {
            val lp1 = BiquadFilter().apply { setLowpass(dstRate * 0.44f, 0.707f, srcRate) }
            val lp2 = BiquadFilter().apply { setLowpass(dstRate * 0.44f, 0.707f, srcRate) }
            FloatArray(input.size) { i -> lp2.process(lp1.process(input[i])) }
        } else {
            input
        }
        val ratio = srcRate.toDouble() / dstRate.toDouble()
        val outLen = max(1, (src.size / ratio).roundToInt())
        val out = FloatArray(outLen)
        val last = src.size - 1
        for (i in 0 until outLen) {
            val pos = i * ratio
            val idx = pos.toInt().coerceIn(0, last)
            val t = (pos - idx).toFloat()
            val y0 = src[(idx - 1).coerceAtLeast(0)]
            val y1 = src[idx]
            val y2 = src[min(idx + 1, last)]
            val y3 = src[min(idx + 2, last)]
            val a0 = -0.5f * y0 + 1.5f * y1 - 1.5f * y2 + 0.5f * y3
            val a1 = y0 - 2.5f * y1 + 2.0f * y2 - 0.5f * y3
            val a2 = -0.5f * y0 + 0.5f * y2
            val a3 = y1
            out[i] = ((a0 * t + a1) * t + a2) * t + a3
        }
        return out
    }

    fun resampleLinear(input: FloatArray, srcRate: Int, dstRate: Int): FloatArray =
        resampleCubic(input, srcRate, dstRate)

    fun trimSilenceBounds(samples: FloatArray, sampleRate: Int, thresholdRatio: Float = 0.008f): Pair<Int, Int> {
        if (samples.isEmpty()) return 0 to 0
        var peak = 0f
        for (v in samples) {
            val a = abs(v)
            if (a > peak) peak = a
        }
        if (peak < 1e-5f) return 0 to samples.size
        val thresh = peak * thresholdRatio
        val margin = (sampleRate * 0.035f).toInt()
        var start = 0
        while (start < samples.size && abs(samples[start]) < thresh) start++
        var end = samples.size - 1
        while (end > start && abs(samples[end]) < thresh) end--
        val s = (start - margin).coerceAtLeast(0)
        val e = (end + margin + 1).coerceAtMost(samples.size)
        return s to max(s + 1, e)
    }

    fun buildWaveformThumbnail(samples: FloatArray, bins: Int): List<Float> {
        if (samples.isEmpty() || bins <= 0) return List(bins.coerceAtLeast(0)) { 0f }
        val step = samples.size.toFloat() / bins
        val raw = FloatArray(bins)
        var maxPeak = 0f
        for (b in 0 until bins) {
            val s = (b * step).toInt().coerceIn(0, samples.size - 1)
            val e = ((b + 1) * step).toInt().coerceIn(s + 1, samples.size)
            var peak = 0f
            for (i in s until e) {
                val a = abs(samples[i])
                if (a > peak) peak = a
            }
            raw[b] = peak
            if (peak > maxPeak) maxPeak = peak
        }
        val inv = if (maxPeak > 1e-5f) 1f / maxPeak else 0f
        return List(bins) { round3((raw[it] * inv).coerceIn(0f, 1f)) }
    }

    fun buildRmsEnvelope(samples: FloatArray, bins: Int): List<Float> {
        if (samples.isEmpty() || bins <= 0) return List(bins.coerceAtLeast(0)) { 0f }
        val step = samples.size.toFloat() / bins
        val raw = FloatArray(bins)
        var maxVal = 0f
        for (b in 0 until bins) {
            val s = (b * step).toInt().coerceIn(0, samples.size - 1)
            val e = ((b + 1) * step).toInt().coerceIn(s + 1, samples.size)
            val r = rms(samples, s, e)
            raw[b] = r
            if (r > maxVal) maxVal = r
        }
        val inv = if (maxVal > 1e-6f) 1f / maxVal else 0f
        return List(bins) { (raw[it] * inv).coerceIn(0f, 1f) }
    }

    fun computeAverageBandSpectrum(samples: FloatArray, sampleRate: Int): List<Float> {
        val n = 1024
        if (samples.size < 64) return List(BARK_BAND_LABELS.size) { 0f }
        val fft = FftEngine(n)
        val window = hannWindow(n)
        val re = FloatArray(n)
        val im = FloatArray(n)
        val hop = max(n / 2, samples.size / 36)
        val bands = DoubleArray(BARK_BAND_LABELS.size)
        var count = 0
        var pos = 0
        val binHz = sampleRate.toFloat() / n
        while (pos < samples.size && count < 48) {
            for (i in 0 until n) {
                val s = if (pos + i < samples.size) samples[pos + i] else 0f
                re[i] = s * window[i]
                im[i] = 0f
            }
            fft.forward(re, im)
            for (b in BARK_BAND_LABELS.indices) {
                val lo = max(1, (BARK_BAND_EDGES[b] / binHz).toInt())
                val hi = min(n / 2 - 1, (BARK_BAND_EDGES[b + 1] / binHz).toInt())
                var energy = 0.0
                for (k in lo..hi) energy += re[k] * re[k] + im[k] * im[k]
                bands[b] += sqrt(energy / max(1, hi - lo + 1))
            }
            count++
            pos += hop
        }
        var maxVal = 0.0
        for (v in bands) if (v > maxVal) maxVal = v
        val inv = if (maxVal > 1e-9) 1.0 / maxVal else 0.0
        return List(bands.size) { round3((bands[it] * inv).toFloat().coerceIn(0f, 1f)) }
    }

    fun cosineSimilarity(a: List<Float>, b: List<Float>): Float {
        val n = min(a.size, b.size)
        if (n == 0) return 0f
        var dot = 0.0
        var na = 0.0
        var nb = 0.0
        for (i in 0 until n) {
            dot += a[i] * b[i]
            na += a[i] * a[i]
            nb += b[i] * b[i]
        }
        if (na <= 1e-12 || nb <= 1e-12) return 0f
        return (dot / sqrt(na * nb)).toFloat().coerceIn(0f, 1f)
    }

    fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
        val n = min(a.size, b.size)
        if (n == 0) return 0f
        var dot = 0.0
        var na = 0.0
        var nb = 0.0
        for (i in 0 until n) {
            dot += a[i] * b[i]
            na += a[i] * a[i]
            nb += b[i] * b[i]
        }
        if (na <= 1e-12 || nb <= 1e-12) return 0f
        return (dot / sqrt(na * nb)).toFloat().coerceIn(0f, 1f)
    }

    fun spectralFlatness(magnitudes: FloatArray, startBin: Int, endBin: Int): Float {
        val count = endBin - startBin + 1
        if (count <= 0) return 0f
        var logSum = 0.0
        var linSum = 0.0
        for (k in startBin..endBin) {
            val m = max(magnitudes[k].toDouble(), 1e-7)
            logSum += ln(m)
            linSum += m
        }
        val arith = linSum / count
        if (arith <= 1e-7) return 0f
        val geom = exp(logSum / count)
        return (geom / arith).toFloat().coerceIn(0f, 1f)
    }

    fun semitonesToRatio(semitones: Float): Float = 2.0.pow(semitones / 12.0).toFloat()

    fun rms(samples: FloatArray, start: Int = 0, end: Int = samples.size): Float {
        val s = start.coerceIn(0, samples.size)
        val e = end.coerceIn(s, samples.size)
        if (e <= s) return 0f
        var acc = 0.0
        for (i in s until e) {
            val v = samples[i]
            acc += v * v
        }
        return sqrt(acc / (e - s)).toFloat()
    }

    /** Soft transparent limiter engaging only above [knee]. */
    fun softLimit(x: Float, knee: Float = 0.90f, ceiling: Float = 0.98f): Float {
        val a = abs(x)
        if (a <= knee) return x
        val excess = a - knee
        val span = (ceiling - knee).coerceAtLeast(0.01f)
        val shaped = knee + span * (excess / (excess + span))
        return if (x >= 0f) shaped else -shaped
    }
}

/**
 * Fast radix-2 FFT with precomputed bit-reversal and twiddle factors (zero per-call trig).
 */
class FftEngine(val size: Int) {
    private val bitRev = IntArray(size)
    private val cosTable = FloatArray(size / 2)
    private val sinTable = FloatArray(size / 2)

    init {
        require(size > 0 && (size and (size - 1)) == 0) { "FFT size must be a power of two" }
        val logN = Integer.numberOfTrailingZeros(size)
        for (i in 0 until size) {
            bitRev[i] = Integer.reverse(i) ushr (32 - logN)
        }
        for (i in 0 until size / 2) {
            val angle = -DspMath.TWO_PI_D * i / size
            cosTable[i] = cos(angle).toFloat()
            sinTable[i] = sin(angle).toFloat()
        }
    }

    fun forward(real: FloatArray, imag: FloatArray) = transform(real, imag, inverse = false)

    fun inverse(real: FloatArray, imag: FloatArray) {
        transform(real, imag, inverse = true)
        val inv = 1f / size
        for (i in 0 until size) {
            real[i] *= inv
            imag[i] *= inv
        }
    }

    private fun transform(real: FloatArray, imag: FloatArray, inverse: Boolean) {
        val n = size
        for (i in 0 until n) {
            val j = bitRev[i]
            if (i < j) {
                val tr = real[i]; real[i] = real[j]; real[j] = tr
                val ti = imag[i]; imag[i] = imag[j]; imag[j] = ti
            }
        }
        var len = 2
        while (len <= n) {
            val half = len shr 1
            val step = n / len
            var i = 0
            while (i < n) {
                var tableIdx = 0
                for (k in 0 until half) {
                    val wR = cosTable[tableIdx]
                    val wI = if (inverse) -sinTable[tableIdx] else sinTable[tableIdx]
                    val a = i + k
                    val b = a + half
                    val uR = real[a]
                    val uI = imag[a]
                    val vR = real[b] * wR - imag[b] * wI
                    val vI = real[b] * wI + imag[b] * wR
                    real[a] = uR + vR
                    imag[a] = uI + vI
                    real[b] = uR - vR
                    imag[b] = uI - vI
                    tableIdx += step
                }
                i += len
            }
            len = len shl 1
        }
    }
}

/**
 * Fast, strictly deterministic SplitMix64 PRNG so every seed reproduces the exact same audio.
 */
class SeededRng(seed: Long) {
    private var state: Long = seed

    fun nextLong(): Long {
        state += -0x61c8864680b583ebL
        var z = state
        z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L
        z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L
        return z xor (z ushr 31)
    }

    /** Uniform in [0, 1). */
    fun nextFloat(): Float = ((nextLong() ushr 40).toInt()) * (1f / (1 shl 24))

    /** Uniform in [-1, 1). */
    fun nextSignedFloat(): Float = nextFloat() * 2f - 1f

    /** Fast unit-variance approximate Gaussian via Irwin-Hall (sum of 3 uniforms). */
    fun nextGaussianApprox(): Float = nextSignedFloat() + nextSignedFloat() + nextSignedFloat()

    /** Uniform in [min, max]. */
    fun nextRange(min: Float, max: Float): Float = min + (max - min) * nextFloat()

    fun nextSeed(): Long = nextLong() and 0x7FFFFFFFL
}

/**
 * Numerically guarded Direct Form II Transposed biquad filter (RBJ Audio EQ Cookbook).
 */
class BiquadFilter {
    private var b0 = 1.0
    private var b1 = 0.0
    private var b2 = 0.0
    private var a1 = 0.0
    private var a2 = 0.0
    private var z1 = 0.0
    private var z2 = 0.0

    fun reset() {
        z1 = 0.0
        z2 = 0.0
    }

    fun setHighpass(freqHz: Float, q: Float, sampleRate: Int) {
        val nyquist = sampleRate * 0.45f
        val f = freqHz.coerceIn(15f, nyquist)
        val safeQ = q.coerceIn(0.5f, 12f)
        val w0 = DspMath.TWO_PI_D * f / sampleRate
        val cosW0 = cos(w0)
        val alpha = sin(w0) / (2.0 * safeQ)
        val a0 = 1.0 + alpha
        b0 = ((1.0 + cosW0) * 0.5) / a0
        b1 = -(1.0 + cosW0) / a0
        b2 = ((1.0 + cosW0) * 0.5) / a0
        a1 = (-2.0 * cosW0) / a0
        a2 = (1.0 - alpha) / a0
    }

    fun setLowpass(freqHz: Float, q: Float, sampleRate: Int) {
        val nyquist = sampleRate * 0.45f
        val f = freqHz.coerceIn(40f, nyquist)
        val safeQ = q.coerceIn(0.5f, 12f)
        val w0 = DspMath.TWO_PI_D * f / sampleRate
        val cosW0 = cos(w0)
        val alpha = sin(w0) / (2.0 * safeQ)
        val a0 = 1.0 + alpha
        b0 = ((1.0 - cosW0) * 0.5) / a0
        b1 = (1.0 - cosW0) / a0
        b2 = ((1.0 - cosW0) * 0.5) / a0
        a1 = (-2.0 * cosW0) / a0
        a2 = (1.0 - alpha) / a0
    }

    fun process(input: Float): Float {
        val x = input.toDouble()
        val y = b0 * x + z1
        z1 = b1 * x - a1 * y + z2
        z2 = b2 * x - a2 * y
        if (y.isNaN() || y.isInfinite() || abs(y) > 1e4) {
            reset()
            return 0f
        }
        return y.toFloat()
    }
}

/**
 * Warm damped Freeverb-style Schroeder micro-reverb (4 lowpass-damped combs + 2 allpass diffusers).
 */
class DampedMicroReverb(sampleRate: Int, roomSize: Float) {
    private val combDelays = intArrayOf(
        (sampleRate * 0.0253f).toInt(),
        (sampleRate * 0.0297f).toInt(),
        (sampleRate * 0.0341f).toInt(),
        (sampleRate * 0.0391f).toInt(),
    )
    private val combs = Array(4) { FloatArray(combDelays[it]) }
    private val combPos = IntArray(4)
    private val combLp = FloatArray(4)
    private val feedback = (0.42f + roomSize * 0.55f).coerceIn(0.35f, 0.78f)
    private val damp = 0.38f

    private val apDelays = intArrayOf(
        (sampleRate * 0.0051f).toInt(),
        (sampleRate * 0.0073f).toInt(),
    )
    private val aps = Array(2) { FloatArray(apDelays[it]) }
    private val apPos = IntArray(2)

    fun process(input: Float): Float {
        var acc = 0f
        for (c in 0 until 4) {
            val buf = combs[c]
            val idx = combPos[c]
            val out = buf[idx]
            val filtered = out * (1f - damp) + combLp[c] * damp
            combLp[c] = filtered
            buf[idx] = input + filtered * feedback
            combPos[c] = (idx + 1) % buf.size
            acc += out
        }
        var wet = acc * 0.28f
        for (a in 0 until 2) {
            val buf = aps[a]
            val idx = apPos[a]
            val delayed = buf[idx]
            val v = wet + delayed * 0.5f
            buf[idx] = v
            apPos[a] = (idx + 1) % buf.size
            wet = delayed - v * 0.5f
        }
        return wet
    }
}
