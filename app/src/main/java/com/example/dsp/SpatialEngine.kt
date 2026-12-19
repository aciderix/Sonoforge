package com.example.dsp

import com.example.model.AcousticSpace
import com.example.model.VariationParams
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Physical acoustic environment, distance attenuation, air absorption, and wall occlusion engine.
 * Strictly transparent bypass when distance == 0, occlusion == 0, and spacePreset == NONE.
 */
object SpatialProcessor {

    fun isActive(params: VariationParams): Boolean =
        params.distanceMeters > 0.5f ||
            params.occlusion > 0.015f ||
            params.acousticSpaceEnum != AcousticSpace.NONE

    fun apply(buffer: FloatArray, sr: Int, params: VariationParams): FloatArray {
        if (!isActive(params) || buffer.isEmpty()) return buffer

        val dist = params.distanceMeters.coerceIn(0f, 300f)
        val distNorm = (dist / 300f).coerceIn(0f, 1f)
        val occ = params.occlusion.coerceIn(0f, 1f)
        val space = params.acousticSpaceEnum

        // Extend buffer for authentic environment tail when a space or distance is active
        val extraTailSec = when (space) {
            AcousticSpace.NONE -> distNorm * 0.25f
            AcousticSpace.OPEN_AIR -> 0.35f + distNorm * 0.70f
            AcousticSpace.FOREST_STREET -> 0.45f + distNorm * 0.65f
            AcousticSpace.SMALL_ROOM -> 0.35f
            AcousticSpace.HANGAR_BUNKER -> 1.15f
            AcousticSpace.TUNNEL_SEWER -> 0.95f
            AcousticSpace.UNDERWATER -> 0.60f
        }
        val extraSamples = min(sr * 3, (extraTailSec * sr).toInt())
        val out = FloatArray(buffer.size + extraSamples)
        System.arraycopy(buffer, 0, out, 0, buffer.size)

        // 1. Air absorption (exponential high-frequency rolloff with distance) + gentle attack rounding
        val airCutoffHz = (18000f * exp(-distNorm * 2.95f)).coerceIn(850f, 18000f)
        val airLp = BiquadFilter().apply { setLowpass(airCutoffHz, 0.707f, sr) }
        val airLp2 = if (dist > 60f) BiquadFilter().apply { setLowpass((airCutoffHz * 1.15f).coerceIn(900f, 18000f), 0.707f, sr) } else null

        // 2. Wall/door occlusion (steep dual cascaded lowpass + slight low-mid wall body)
        val occCutoffHz = (12000f * exp(-occ * 3.85f)).coerceIn(220f, 12000f)
        val occLp1 = if (occ > 0.015f) BiquadFilter().apply { setLowpass(occCutoffHz, 0.78f, sr) } else null
        val occLp2 = if (occ > 0.015f) BiquadFilter().apply { setLowpass((occCutoffHz * 1.1f).coerceIn(240f, 12000f), 0.68f, sr) } else null

        // 3. Space-specific early reflections + tuned comb/allpass reverb
        val env = when (space) {
            AcousticSpace.NONE -> if (dist > 2f) SpaceTuning(wetBase = 0.05f, room = 0.35f, tapDelaysMs = intArrayOf(42), tapGains = floatArrayOf(0.14f), lpHz = 5000f, hpHz = 120f) else null
            AcousticSpace.OPEN_AIR -> SpaceTuning(wetBase = 0.16f, room = 0.42f, tapDelaysMs = intArrayOf(115, 240, 390), tapGains = floatArrayOf(0.26f, 0.16f, 0.08f), lpHz = 4200f, hpHz = 140f)
            AcousticSpace.FOREST_STREET -> SpaceTuning(wetBase = 0.24f, room = 0.50f, tapDelaysMs = intArrayOf(38, 86, 154, 245, 360), tapGains = floatArrayOf(0.24f, 0.20f, 0.15f, 0.11f, 0.07f), lpHz = 3600f, hpHz = 160f)
            AcousticSpace.SMALL_ROOM -> SpaceTuning(wetBase = 0.28f, room = 0.38f, tapDelaysMs = intArrayOf(11, 19, 29, 43), tapGains = floatArrayOf(0.32f, 0.24f, 0.18f, 0.12f), lpHz = 6200f, hpHz = 110f)
            AcousticSpace.HANGAR_BUNKER -> SpaceTuning(wetBase = 0.44f, room = 0.88f, tapDelaysMs = intArrayOf(46, 98, 173, 275, 410), tapGains = floatArrayOf(0.34f, 0.26f, 0.20f, 0.16f, 0.12f), lpHz = 4800f, hpHz = 95f)
            AcousticSpace.TUNNEL_SEWER -> SpaceTuning(wetBase = 0.48f, room = 0.82f, tapDelaysMs = intArrayOf(28, 61, 112, 168, 224), tapGains = floatArrayOf(0.40f, 0.30f, 0.24f, 0.19f, 0.14f), lpHz = 3100f, hpHz = 220f)
            AcousticSpace.UNDERWATER -> SpaceTuning(wetBase = 0.36f, room = 0.65f, tapDelaysMs = intArrayOf(32, 74, 140), tapGains = floatArrayOf(0.28f, 0.18f, 0.12f), lpHz = 720f, hpHz = 55f)
        }

        val reverb = env?.let { DampedMicroReverb(sr, it.room) }
        val wetLp = env?.let { BiquadFilter().apply { setLowpass(it.lpHz, 0.707f, sr) } }
        val wetHp = env?.let { BiquadFilter().apply { setHighpass(it.hpHz, 0.707f, sr) } }
        val tapBuffers = env?.tapDelaysMs?.map { ms -> FloatArray(max(1, (ms * sr) / 1000)) }
        val tapPos = IntArray(env?.tapDelaysMs?.size ?: 0)
        val uwLp = if (space == AcousticSpace.UNDERWATER) BiquadFilter().apply { setLowpass(640f, 1.3f, sr) } else null

        // Distance softly pushes wet/dry ratio up and slightly drops dry level (stays clearly audible at 300m for preview!)
        val dryGain = (1f / (1f + distNorm * 1.45f)) * (1f - occ * 0.42f)
        val wetGain = if (env != null) (env.wetBase + distNorm * 0.38f).coerceIn(0f, 0.88f) * (1f - occ * 0.25f) else 0f

        var peak = 0f
        var uwPhase = 0.0
        for (i in out.indices) {
            var dry = out[i]
            if (dist > 0.5f) {
                dry = airLp.process(dry)
                if (airLp2 != null) dry = airLp2.process(dry)
            }
            if (space == AcousticSpace.UNDERWATER && uwLp != null) {
                uwPhase += DspMath.TWO_PI_D * 1.15 / sr
                val mod = 0.85f + 0.15f * sin(uwPhase).toFloat()
                dry = uwLp.process(dry) * mod
            }

            var wet = 0f
            if (env != null && reverb != null && wetLp != null && wetHp != null && tapBuffers != null) {
                var early = 0f
                for (t in tapBuffers.indices) {
                    val buf = tapBuffers[t]
                    val idx = tapPos[t]
                    early += buf[idx] * env.tapGains[t]
                    buf[idx] = dry
                    tapPos[t] = (idx + 1) % buf.size
                }
                val rev = reverb.process(dry + early * 0.35f)
                wet = wetHp.process(wetLp.process(early * 0.65f + rev * 0.95f))
            }

            var mix = dry * dryGain + wet * wetGain
            if (occLp1 != null && occLp2 != null) {
                mix = occLp2.process(occLp1.process(mix))
            }
            out[i] = mix
            val a = abs(mix)
            if (a > peak) peak = a
        }

        // Prevent reverb/tunnel buildup from clipping while keeping genuine distance drop
        if (peak > 0.97f) {
            val scale = 0.97f / peak
            for (i in out.indices) out[i] *= scale
        }
        val fadeOut = min(out.size / 10, (sr * 0.008f).toInt()).coerceAtLeast(1)
        for (i in 0 until fadeOut) {
            out[out.size - 1 - i] *= i.toFloat() / fadeOut
        }
        return out
    }

    private class SpaceTuning(
        val wetBase: Float,
        val room: Float,
        val tapDelaysMs: IntArray,
        val tapGains: FloatArray,
        val lpHz: Float,
        val hpHz: Float,
    )
}

/**
 * Smooth relativistic Doppler flyby: approach (higher pitch + rising volume/brightness)
 * -> closest pass -> recede (pitch drop + air rolloff + fading level).
 */
object DopplerProcessor {

    fun apply(buffer: FloatArray, sr: Int, speedNorm: Float): FloatArray {
        val sp = speedNorm.coerceIn(0f, 1f)
        if (buffer.size < 64 || sp <= 0.01f) return buffer

        val n = buffer.size
        val out = FloatArray(n)
        // Map output time to fractional read position so playback speed smoothly drops from +(maxShift) to -(maxShift)
        val maxShift = 0.12 + sp * 0.34 // up to ~±7 semitones dramatic vehicle/projectile flyby!
        val rates = DoubleArray(n)
        var integral = 0.0
        for (i in 0 until n) {
            val u = (i.toDouble() / max(1, n - 1)) * 2.0 - 1.0 // -1..+1
            val dopplerCurve = -kotlin.math.tanh(u * (1.8 + sp * 2.8))
            val r = (1.0 + dopplerCurve * maxShift).coerceIn(0.55, 1.75)
            rates[i] = r
            integral += r
        }
        val normScale = (n - 1).toDouble() / max(1.0, integral)
        var readPos = 0.0
        val airLp = BiquadFilter()
        val updateStride = 64

        for (i in 0 until n) {
            val u = (i.toFloat() / max(1, n - 1)) * 2f - 1f // -1 (approach), 0 (pass), +1 (recede)
            val distFactor = sqrt(1f + (u * (2.1f + sp * 2.6f)).let { it * it })
            val gain = (1.08f / distFactor).coerceIn(0.18f, 1.15f)
            if (i % updateStride == 0) {
                val cutoff = (16500f / (distFactor.pow(0.85f))).coerceIn(1100f, 16500f)
                airLp.setLowpass(cutoff, 0.707f, sr)
            }
            val s = sampleCubic(buffer, readPos)
            out[i] = DspMath.softLimit(airLp.process(s) * gain, knee = 0.86f, ceiling = 0.98f)
            readPos = (readPos + rates[i] * normScale).coerceIn(0.0, (n - 1).toDouble())
        }
        val fade = min(n / 12, (sr * 0.01f).toInt()).coerceAtLeast(1)
        for (i in 0 until fade) {
            val w = i.toFloat() / fade
            out[i] *= w
            out[n - 1 - i] *= w
        }
        return out
    }

    private fun sampleCubic(buf: FloatArray, pos: Double): Float {
        val i = pos.toInt().coerceIn(0, buf.size - 1)
        val t = (pos - i).toFloat()
        val p0 = buf[(i - 1).coerceAtLeast(0)]
        val p1 = buf[i]
        val p2 = buf[(i + 1).coerceAtMost(buf.size - 1)]
        val p3 = buf[(i + 2).coerceAtMost(buf.size - 1)]
        val a0 = -0.5f * p0 + 1.5f * p1 - 1.5f * p2 + 0.5f * p3
        val a1 = p0 - 2.5f * p1 + 2.0f * p2 - 0.5f * p3
        val a2 = -0.5f * p0 + 0.5f * p2
        return ((a0 * t + a1) * t + a2) * t + p1
    }
}
