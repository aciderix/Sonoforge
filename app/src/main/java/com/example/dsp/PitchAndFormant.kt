package com.example.dsp

import com.example.model.SoundRecipe
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class PitchEstimate(
    val f0Hz: Float,
    val voiced: Float,
)

/**
 * High-speed FFT-YIN pitch tracker, CheapTrick-style smooth spectral envelope extractor,
 * and 8-band harmonic-to-interharmonic aperiodicity estimator (WORLD/SMS principles).
 */
class PitchAndFormant(
    private val sampleRate: Int = SoundRecipe.ANALYSIS_SAMPLE_RATE,
) {
    private val fft2048 = FftEngine(2048)
    private val ar = FloatArray(2048)
    private val ai = FloatArray(2048)
    private val br = FloatArray(2048)
    private val bi = FloatArray(2048)
    private val sqPrefix = FloatArray(1025)
    private val diff = FloatArray(600)
    private val cmnd = FloatArray(600)

    /**
     * Exact YIN fundamental frequency estimator accelerated via FFT cross-correlation.
     * [frame] must contain at least 1024 samples.
     */
    fun estimatePitchYin(
        frame: FloatArray,
        minFreqHz: Float = 58f,
        maxFreqHz: Float = 1100f,
        threshold: Float = 0.16f,
    ): PitchEstimate {
        val len = min(frame.size, 1024)
        val tauMin = max(12, (sampleRate / maxFreqHz).toInt())
        val tauMax = min(560, min(len / 2 + 20, (sampleRate / minFreqHz).toInt()))
        val winLen = len - tauMax
        if (winLen < 128 || tauMax <= tauMin + 2) return PitchEstimate(0f, 0f)

        sqPrefix[0] = 0f
        for (i in 0 until len) {
            sqPrefix[i + 1] = sqPrefix[i] + frame[i] * frame[i]
        }
        val baseEnergy = sqPrefix[winLen]
        if (baseEnergy < 1e-6f) return PitchEstimate(0f, 0f)

        // FFT cross-correlation r[tau] = sum_{j=0..winLen-1} x[j] * x[j + tau]
        ar.fill(0f); ai.fill(0f); br.fill(0f); bi.fill(0f)
        for (i in 0 until winLen) ar[i] = frame[i]
        for (i in 0 until len) br[i] = frame[i]
        fft2048.forward(ar, ai)
        fft2048.forward(br, bi)
        for (k in 0 until 2048) {
            // conj(A) * B
            val re = ar[k] * br[k] + ai[k] * bi[k]
            val im = ar[k] * bi[k] - ai[k] * br[k]
            ar[k] = re
            ai[k] = im
        }
        fft2048.inverse(ar, ai)

        cmnd[0] = 1f
        var running = 0f
        for (tau in 1..tauMax) {
            val d = max(0f, baseEnergy + (sqPrefix[winLen + tau] - sqPrefix[tau]) - 2f * ar[tau])
            diff[tau] = d
            running += d
            cmnd[tau] = if (running > 1e-9f) d * tau / running else 1f
        }

        var bestTau = -1
        for (tau in tauMin..tauMax) {
            if (cmnd[tau] < threshold) {
                var t = tau
                while (t + 1 <= tauMax && cmnd[t + 1] < cmnd[t]) t++
                bestTau = t
                break
            }
        }
        if (bestTau == -1) {
            var minVal = Float.MAX_VALUE
            for (tau in tauMin..tauMax) {
                if (cmnd[tau] < minVal) {
                    minVal = cmnd[tau]
                    bestTau = tau
                }
            }
        }
        if (bestTau !in tauMin..tauMax) return PitchEstimate(0f, 0f)

        val bestCmnd = cmnd[bestTau]
        val refinedTau = if (bestTau in (tauMin + 1) until tauMax) {
            val s0 = cmnd[bestTau - 1]
            val s1 = cmnd[bestTau]
            val s2 = cmnd[bestTau + 1]
            val denom = 2f * (2f * s1 - s2 - s0)
            if (abs(denom) > 1e-7f) bestTau + ((s2 - s0) / denom).coerceIn(-0.5f, 0.5f) else bestTau.toFloat()
        } else {
            bestTau.toFloat()
        }

        val f0 = (sampleRate / refinedTau).coerceIn(minFreqHz, maxFreqHz)
        // Strict voicing confidence mapping: noise/impulses stay cleanly at 0
        val voiced = when {
            bestCmnd >= 0.36f -> 0f
            bestCmnd <= 0.08f -> 1f
            else -> ((0.36f - bestCmnd) / 0.28f).coerceIn(0f, 1f)
        }
        return PitchEstimate(f0Hz = if (voiced > 0.05f) f0 else 0f, voiced = voiced)
    }

    /**
     * Suppresses isolated octave jumps & single-frame glitches, keeping unvoiced frames crisp.
     */
    fun smoothPitchContour(rawF0s: FloatArray, rawVoiceds: FloatArray): Triple<FloatArray, FloatArray, Pair<Float, Float>> {
        val n = rawF0s.size
        val voiceds = rawVoiceds.copyOf()
        // Remove isolated 1-frame voiced blips inside pure noise (prevents random buzzing ticks in SFX)
        for (i in 1 until n - 1) {
            if (voiceds[i] > 0.2f && voiceds[i - 1] < 0.12f && voiceds[i + 1] < 0.12f) {
                voiceds[i] *= 0.2f
            }
        }

        val active = ArrayList<Float>()
        for (i in 0 until n) {
            if (voiceds[i] >= 0.45f && rawF0s[i] > 45f) active.add(rawF0s[i])
        }
        if (active.isEmpty()) {
            return Triple(FloatArray(n), voiceds, 0f to 0.01f)
        }
        active.sort()
        val medianF0 = active[active.size / 2]

        // Snap octave doubling/halving outliers to local voiced neighborhood / median
        val corrected = FloatArray(n) { i ->
            val f = rawF0s[i]
            if (voiceds[i] < 0.18f || f <= 0f) {
                0f
            } else if (f > medianF0 * 1.78f && f * 0.5f >= 55f) {
                f * 0.5f
            } else if (f < medianF0 * 0.56f && f * 2f <= 1150f) {
                f * 2f
            } else {
                f
            }
        }

        // 5-point voiced median filter (preserves natural speech inflection & glides)
        val smoothed = FloatArray(n)
        val buf = ArrayList<Float>(5)
        for (i in 0 until n) {
            if (corrected[i] <= 0f) {
                smoothed[i] = 0f
                continue
            }
            buf.clear()
            for (k in max(0, i - 2)..min(n - 1, i + 2)) {
                if (corrected[k] > 0f) buf.add(corrected[k])
            }
            buf.sort()
            smoothed[i] = buf[buf.size / 2]
        }

        var jitterAcc = 0f
        var jitterCnt = 0
        for (i in 1 until n) {
            if (smoothed[i] > 0f && smoothed[i - 1] > 0f) {
                jitterAcc += abs(smoothed[i] - smoothed[i - 1]) / smoothed[i - 1]
                jitterCnt++
            }
        }
        val jitter = if (jitterCnt > 0) (jitterAcc / jitterCnt).coerceIn(0.002f, 0.08f) else 0.008f
        return Triple(smoothed, voiceds, DspMath.round2(medianF0) to DspMath.round3(jitter))
    }

    /**
     * Estimates per-band aperiodicity (0 = purely periodic harmonic, 1 = purely aperiodic noise)
     * across 8 perceptual bands using harmonic-peak vs inter-harmonic-trough power ratio
     * on a high-resolution 2048-point FFT.
     */
    fun estimateBandAperiodicity(
        power2048: FloatArray,
        f0Hz: Float,
        voicing: Float,
        outAp: FloatArray,
    ) {
        if (voicing < 0.22f || f0Hz < 52f) {
            outAp.fill(1f)
            return
        }
        val half = power2048.size
        val binHz = sampleRate.toFloat() / 2048f
        val baseNoiseFloor = (1f - voicing).coerceIn(0f, 1f) * 0.65f

        for (b in 0 until SoundRecipe.NUM_AP_BANDS) {
            val loHz = DspMath.BARK_BAND_EDGES[b]
            val hiHz = DspMath.BARK_BAND_EDGES[b + 1]
            val firstHarm = max(1, (loHz / f0Hz).roundToInt())
            val lastHarm = min((hiHz / f0Hz).toInt(), (sampleRate * 0.46f / f0Hz).toInt())

            if (lastHarm < firstHarm) {
                outAp[b] = if (b >= 5) 0.92f else (0.12f + baseNoiseFloor).coerceIn(0.02f, 1f)
                continue
            }

            var peakSum = 0.0
            var troughSum = 0.0
            var count = 0
            for (h in firstHarm..lastHarm) {
                val pk = (h * f0Hz / binHz).roundToInt().coerceIn(2, half - 3)
                val tr = ((h + 0.5f) * f0Hz / binHz).roundToInt().coerceIn(2, half - 3)
                // Use local max around harmonic & local min around trough to tolerate slight F0 drift
                val pVal = max(power2048[pk], max(power2048[pk - 1], power2048[pk + 1]))
                val tVal = min(power2048[tr], min(power2048[tr - 1], power2048[tr + 1]))
                peakSum += pVal
                troughSum += tVal
                count++
            }
            if (count == 0 || peakSum <= 1e-12) {
                outAp[b] = 1f
            } else {
                // Convert peak/trough ratio into calibrated linear aperiodicity ratio (0..1)
                val ratio = (troughSum / peakSum).toFloat().coerceIn(0f, 1f)
                val calibrated = sqrt(ratio) * 1.15f + baseNoiseFloor * 0.55f
                // High bands above 6 kHz naturally carry organic breath in real voices
                val hfFloor = when {
                    b == 7 -> 0.55f
                    b == 6 -> 0.25f
                    else -> 0.02f
                }
                outAp[b] = calibrated.coerceIn(hfFloor, 1f)
            }
        }
        // Light 3-band smoothing so periodic/aperiodic transition sounds silky
        val copy = outAp.copyOf()
        for (b in 1 until outAp.size - 1) {
            outAp[b] = (0.2f * copy[b - 1] + 0.6f * copy[b] + 0.2f * copy[b + 1]).coerceIn(0.02f, 1f)
        }
    }

    /**
     * Extracts 40 Mel-spaced smooth power-spectral-density (PSD) amplitude values (in relative dB)
     * using CheapTrick-style F0-width smoothing to cancel harmonic comb ripples.
     */
    fun extractMelEnvelopeDb(
        power: FloatArray,
        fftSize: Int,
        f0Hz: Float,
        voicing: Float,
        melEdges: FloatArray,
        outDb: FloatArray,
        outSmoothMag: FloatArray,
    ) {
        val half = power.size
        val binHz = sampleRate.toFloat() / fftSize

        // Prefix sum for O(1) CheapTrick boxcar smoothing
        val prefix = DoubleArray(half + 1)
        for (k in 0 until half) prefix[k + 1] = prefix[k] + power[k]

        val smoothBins = if (voicing >= 0.22f && f0Hz >= 55f) {
            (f0Hz / binHz).roundToInt().coerceIn(3, 31)
        } else {
            3
        }
        val halfW = smoothBins / 2
        val smoothPow = FloatArray(half)
        for (k in 1 until half) {
            val lo = max(1, k - halfW)
            val hi = min(half - 1, k + halfW)
            val avg = ((prefix[hi + 1] - prefix[lo]) / max(1, hi - lo + 1)).toFloat()
            smoothPow[k] = max(avg, 1e-12f)
            outSmoothMag[k] = sqrt(smoothPow[k])
        }
        outSmoothMag[0] = outSmoothMag[1]

        // Triangular Mel filterbank returning bandwidth-normalized PSD amplitude
        val numBands = outDb.size
        var maxDb = -120f
        for (b in 0 until numBands) {
            val fLeft = melEdges[b]
            val fCenter = melEdges[b + 1]
            val fRight = melEdges[b + 2]
            val kLeft = max(1, (fLeft / binHz).toInt())
            val kRight = min(half - 1, (fRight / binHz).toInt() + 1)
            var wSum = 0.0
            var pSum = 0.0
            for (k in kLeft..kRight) {
                val fk = k * binHz
                val w = when {
                    fk <= fLeft || fk >= fRight -> 0f
                    fk <= fCenter -> (fk - fLeft) / max(fCenter - fLeft, 1f)
                    else -> (fRight - fk) / max(fRight - fCenter, 1f)
                }
                if (w > 0f) {
                    wSum += w
                    pSum += w * smoothPow[k]
                }
            }
            val psd = if (wSum > 1e-5) {
                (pSum / wSum).toFloat()
            } else {
                val kc = (fCenter / binHz).roundToInt().coerceIn(1, half - 1)
                smoothPow[kc]
            }
            val db = DspMath.ampToDb(sqrt(psd), -120f)
            outDb[b] = db
            if (db > maxDb) maxDb = db
        }

        // Convert to relative dB inside [ENV_REL_DB_FLOOR .. 0 dB] (exact 0.28 dB resolution!)
        for (b in 0 until numBands) {
            outDb[b] = (outDb[b] - maxDb).coerceIn(SoundRecipe.ENV_REL_DB_FLOOR, 0f)
        }
    }

    /** Picks the top 3 smooth spectral peaks (150–4500 Hz) for the DNA formant trajectory chart. */
    fun readTopThreeFormants(bandCenters: FloatArray, relDb: FloatArray): Triple<Float, Float, Float> {
        val peaks = mutableListOf<Pair<Float, Float>>()
        for (b in 1 until relDb.size - 1) {
            val f = bandCenters[b]
            if (f < 160f || f > 4600f) continue
            if (relDb[b] > relDb[b - 1] && relDb[b] >= relDb[b + 1]) {
                peaks.add(f to relDb[b])
            }
        }
        peaks.sortByDescending { it.second }
        val chosen = mutableListOf<Float>()
        for ((f, _) in peaks) {
            if (chosen.size >= 3) break
            if (chosen.none { abs(it - f) < 260f }) chosen.add(f)
        }
        val defaults = floatArrayOf(500f, 1500f, 2600f)
        while (chosen.size < 3) chosen.add(defaults[chosen.size])
        chosen.sort()
        return Triple(DspMath.round1(chosen[0]), DspMath.round1(chosen[1]), DspMath.round1(chosen[2]))
    }

    companion object {
        /** Convenience wrapper for unit tests inspecting standalone pitch frames. */
        fun estimatePitchYin(frame: FloatArray, sampleRate: Int): PitchEstimate =
            PitchAndFormant(sampleRate).estimatePitchYin(frame)

        /** Convenience static log-envelope smoothness check. */
        fun logSpectralEntropy(values: FloatArray): Float {
            var sum = 0.0
            for (v in values) sum += v
            if (sum <= 1e-12) return 0f
            var ent = 0.0
            for (v in values) {
                val p = v / sum
                if (p > 1e-9) ent -= p * ln(p)
            }
            return (ent / ln(values.size.toDouble())).toFloat().coerceIn(0f, 1f)
        }
    }
}
