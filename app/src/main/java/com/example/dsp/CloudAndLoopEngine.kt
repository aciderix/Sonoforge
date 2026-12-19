package com.example.dsp

import com.example.model.AcousticSpace
import com.example.model.CloudPreset
import com.example.model.SoundRecipe
import com.example.model.VariationParams
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Granular procedural cloud engine for insect swarms, post-explosion debris,
 * wet/visceral organic gore cracks, and seamless infinite ambience loops.
 */
object CloudEngine {

    fun presetParams(preset: CloudPreset, current: VariationParams): VariationParams = when (preset) {
        CloudPreset.SWARM -> current.copy(
            cloudEnabled = true,
            cloudDurationSec = 2.6f,
            cloudDensity = 0.78f,
            cloudScatter = 0.68f,
            cloudWetness = 0.0f,
            cloudSeamlessLoop = true,
        )
        CloudPreset.DEBRIS -> current.copy(
            cloudEnabled = true,
            cloudDurationSec = 2.4f,
            cloudDensity = 0.62f,
            cloudScatter = 0.85f,
            cloudWetness = 0.08f,
            cloudSeamlessLoop = false,
        )
        CloudPreset.WET_GORE -> current.copy(
            cloudEnabled = true,
            cloudDurationSec = 2.0f,
            cloudDensity = 0.56f,
            cloudScatter = 0.72f,
            cloudWetness = 0.88f,
            cloudSeamlessLoop = false,
        )
        CloudPreset.AMBIENCE -> current.copy(
            cloudEnabled = true,
            cloudDurationSec = 3.5f,
            cloudDensity = 0.48f,
            cloudScatter = 0.42f,
            cloudWetness = 0.0f,
            cloudSeamlessLoop = true,
        )
    }.sanitized()

    internal fun synthesizeCloud(
        synth: SoundSynthesizer,
        recipe: SoundRecipe,
        rawParams: VariationParams,
        sr: Int,
    ): FloatArray {
        val params = SegmentAnalyzer.resolveGameDriver(rawParams)
        val events = EventDetector.detectEvents(recipe)
        val durSec = params.cloudDurationSec.coerceIn(0.6f, 6.0f)
        val targetLen = (durSec * sr).toInt().coerceIn(sr / 2, sr * 8)
        val density = params.cloudDensity.coerceIn(0f, 1f)
        val scatter = params.cloudScatter.coerceIn(0f, 1f)
        val wetness = params.cloudWetness.coerceIn(0f, 1f)
        val seamless = params.cloudSeamlessLoop

        // Grain count balanced for mobile CPU: 4..64 crisp independent procedural grains
        val grainsPerSec = 2.8f + density * 16.5f
        val grainCount = (grainsPerSec * durSec).roundToInt().coerceIn(4, 64)
        val rng = SeededRng(params.seed xor 0x6A09E667L)

        // Wrap buffer slightly longer for seamless circular crossfade when looping ambience/swarms
        val workLen = if (seamless) targetLen + (sr * 0.45f).toInt() else targetLen
        val mix = FloatArray(workLen)

        // Pre-slice event sub-recipes once so grain rendering is super fast
        val slicesFwd = events.map { EventDetector.sliceRecipe(recipe, it, reverse = false) }
        val slicesRev = events.map { EventDetector.sliceRecipe(recipe, it, reverse = true) }

        val squelchRng = SeededRng(rng.nextSeed())
        for (g in 0 until grainCount) {
            val baseU = if (seamless) g.toFloat() / grainCount else (g.toFloat() / max(1, grainCount - 1))
            val jitterU = (rng.nextSignedFloat() * 0.14f * (0.4f + scatter))
            // For debris (non-seamless), slightly decay density toward the tail so rubble settles organically!
            val warpedU = if (!seamless && wetness < 0.35f) {
                val uClamped = (baseU + jitterU).coerceIn(0f, 0.96f)
                (uClamped * uClamped * 0.35f + uClamped * 0.65f).coerceIn(0f, 0.96f)
            } else {
                ((baseU + jitterU) % 1f + 1f) % 1f
            }
            val startIdx = (warpedU * (targetLen - 1)).toInt().coerceIn(0, workLen - 64)

            val evIdx = (rng.nextLong().ushr(1) % events.size).toInt()
            val useRev = rng.nextFloat() < scatter * 0.36f
            val subRecipe = if (useRev) slicesRev[evIdx] else slicesFwd[evIdx]

            val pitchDelta = rng.nextRange(-9f, 9f) * scatter
            val formantDelta = rng.nextRange(-0.30f, 0.30f) * scatter
            val brightDelta = rng.nextRange(-0.28f, 0.28f) * scatter
            val speedScale = (0.72f + rng.nextFloat() * 0.95f * scatter).coerceIn(0.55f, 1.9f)
            val grainAmp = (0.38f + rng.nextFloat() * 0.72f) *
                (if (!seamless && wetness < 0.35f) (1f - warpedU * 0.45f) else 1f)

            val gParams = params.copy(
                seed = rng.nextSeed().coerceAtLeast(100L),
                pitchSemitones = (params.pitchSemitones + pitchDelta).coerceIn(-12f, 12f),
                formantShift = (params.formantShift + formantDelta).coerceIn(-0.45f, 0.45f),
                brightness = (params.brightness + brightDelta).coerceIn(-0.5f, 0.5f),
                speedFactor = (params.speedFactor * speedScale).coerceIn(0.5f, 2.0f),
                roomMix = 0f,
                loopBodyCount = 1,
                attackScale = 1f,
                bodyScale = 1f,
                tailScale = 1f,
                timeWarp = 0f,
                cloudEnabled = false,
                rpmEnabled = false,
                patternEnabled = false,
                dopplerEnabled = false,
                hordeCount = 1,
                spacePreset = AcousticSpace.NONE.name,
                distanceMeters = 0f,
                occlusion = 0f,
                useGameDriver = false,
            )

            val rawGrain = synth.synthesizeInternal(subRecipe, gParams, sr)
            // Keep grains punchy (cap to ~450 ms so dense clouds stay crisp instead of muddy)
            val maxGrainLen = min(rawGrain.size, (sr * (0.18f + (1f - density) * 0.36f)).toInt()).coerceAtLeast(64)
            val envFade = min(maxGrainLen / 4, (sr * 0.012f).toInt()).coerceAtLeast(1)

            // Optional resonant wet/squelch bandpass filter sweep for organic gore/slime/insect crunch
            val useWet = wetness > 0.04f && squelchRng.nextFloat() < (0.35f + wetness * 0.65f)
            val wetStartHz = 320f + squelchRng.nextFloat() * 1400f
            val wetEndHz = wetStartHz * (0.45f + squelchRng.nextFloat() * 2.1f)
            val wetBp = if (useWet) BiquadFilter() else null

            for (n in 0 until maxGrainLen) {
                var s = rawGrain[n]
                if (wetBp != null) {
                    if (n % 32 == 0) {
                        val u = n.toFloat() / max(1, maxGrainLen - 1)
                        val fc = (wetStartHz + (wetEndHz - wetStartHz) * u).coerceIn(180f, sr * 0.4f)
                        setResonantBp(wetBp, fc, 3.2f + wetness * 4.5f, sr)
                    }
                    val wetS = wetBp.process(s) * 2.2f
                    s = s * (1f - wetness * 0.72f) + wetS * (wetness * 0.72f)
                }
                var env = grainAmp
                if (n < envFade) env *= n.toFloat() / envFade
                else if (n >= maxGrainLen - envFade) env *= (maxGrainLen - 1 - n).toFloat() / envFade

                val dst = startIdx + n
                if (dst < workLen) {
                    mix[dst] += s * env
                }
            }
        }

        val out = if (seamless) {
            // Circular wrap tail directly onto head so loop plays forever with ZERO click or gap!
            val wrapped = FloatArray(targetLen)
            System.arraycopy(mix, 0, wrapped, 0, targetLen)
            val overflow = workLen - targetLen
            for (i in 0 until min(overflow, targetLen)) {
                wrapped[i] += mix[targetLen + i]
            }
            wrapped
        } else {
            mix.copyOf(targetLen)
        }

        // RMS-aware safety normalization so sparse and dense clouds match comfortably
        var peak = 0f
        var pow = 0.0
        for (x in out) {
            val a = abs(x)
            if (a > peak) peak = a
            pow += x * x
        }
        val rms = sqrt(pow / max(1, out.size)).toFloat()
        if (peak > 1e-4f) {
            val targetRms = 0.16f + density * 0.08f
            var scale = (targetRms / max(rms, 1e-4f)).coerceIn(0.25f, 3.5f)
            if (peak * scale > 1.15f) scale = 1.15f / peak
            for (i in out.indices) out[i] = DspMath.softLimit(out[i] * scale, knee = 0.86f, ceiling = 0.98f)
        }
        if (!seamless) {
            val fade = min(out.size / 12, (sr * 0.008f).toInt()).coerceAtLeast(1)
            for (i in 0 until fade) {
                val w = i.toFloat() / fade
                out[i] *= w
                out[out.size - 1 - i] *= w
            }
        }
        return out
    }

    private fun setResonantBp(bp: BiquadFilter, freqHz: Float, q: Float, sr: Int) {
        // Implement gentle high-cut + low-cut resonance approximation using existing BiquadFilter lowpass with high Q
        bp.setLowpass(freqHz, q.coerceIn(0.8f, 8.0f), sr)
    }
}

/**
 * Continuous RPM / Regime engine loop: extracts the active body of a recipe and drives it
 * continuously with speed-dependent pitch, formant shift, cyclical combustion/wingbeat chug,
 * and saturation — ideal for vehicles, chainsaws, generators, insect hums, or heavy breathing.
 */
object RpmLoopEngine {

    internal fun synthesizeRpmLoop(
        synth: SoundSynthesizer,
        recipe: SoundRecipe,
        rawParams: VariationParams,
        sr: Int,
    ): FloatArray {
        val params = SegmentAnalyzer.resolveGameDriver(rawParams)
        val rpm = params.rpmLevel.coerceIn(0f, 1f)
        val durSec = params.rpmDurationSec.coerceIn(0.8f, 5.0f)
        val targetSamples = (durSec * sr).toInt().coerceIn(sr / 2, sr * 6)

        // Render a clean steady body slice using ping-pong looping so there's zero discontinuity
        val baseBody = synth.synthesizeInternal(
            recipe,
            params.copy(
                pitchSemitones = (params.pitchSemitones + (rpm - 0.5f) * 14f).coerceIn(-12f, 12f),
                formantShift = (params.formantShift + (rpm - 0.5f) * 0.24f).coerceIn(-0.45f, 0.45f),
                brightness = (params.brightness + (rpm - 0.5f) * 0.42f).coerceIn(-0.5f, 0.5f),
                roughness = (params.roughness + rpm * 0.35f).coerceIn(0f, 1f),
                attackScale = 0.3f,
                bodyScale = 1.6f,
                tailScale = 0.25f,
                loopBodyCount = 4,
                rpmEnabled = false,
                cloudEnabled = false,
                patternEnabled = false,
                dopplerEnabled = false,
                hordeCount = 1,
                spacePreset = AcousticSpace.NONE.name,
                distanceMeters = 0f,
                occlusion = 0f,
                roomMix = 0f,
                useGameDriver = false,
            ),
            sr,
        )
        if (baseBody.size < 64) return FloatArray(targetSamples)

        // Skip transient lead-in/out to isolate steady middle texture and ping-pong tile cleanly
        val trim = min(baseBody.size / 6, (sr * 0.08f).toInt())
        val core = if (baseBody.size - trim * 2 > 128) baseBody.copyOfRange(trim, baseBody.size - trim) else baseBody
        val out = FloatArray(targetSamples)
        val cycleFreqHz = 4.5f + rpm * 24.0f // engine chug / wingbeat flutter rate
        val chugDepth = 0.16f + (1f - rpm) * 0.28f // slower idle chugs harder, high RPM smooths into roar
        val drive = 1f + rpm * 1.6f

        for (i in 0 until targetSamples) {
            val cycleIdx = i / core.size
            val pos = i % core.size
            val src = if (cycleIdx % 2 == 1) core.size - 1 - pos else pos
            val t = i.toFloat() / sr
            val pulse = 1f - chugDepth * 0.5f * (1f - sin(DspMath.TWO_PI * cycleFreqHz * t))
            val gritty = kotlin.math.tanh((core[src] * pulse * drive).toDouble()).toFloat()
            out[i] = gritty
        }

        // Crossfade end into start for seamless looping playback
        val xf = min(targetSamples / 8, (sr * 0.04f).toInt()).coerceAtLeast(1)
        for (i in 0 until xf) {
            val w = i.toFloat() / xf
            val tailIdx = targetSamples - xf + i
            val blended = out[tailIdx] * (1f - w) + out[i] * w
            out[i] = blended
            out[tailIdx] = blended
        }
        return out
    }
}

/**
 * Horde / Swarm / Crowd layering: renders 2..6 desynced, pitch/formant-varied clones
 * of a single recipe so one monster cry becomes a pack, or one insect becomes a swarm.
 */
object HordeEngine {

    internal fun synthesizeHorde(
        synth: SoundSynthesizer,
        recipe: SoundRecipe,
        rawParams: VariationParams,
        sr: Int,
    ): FloatArray {
        val count = rawParams.hordeCount.coerceIn(2, 6)
        val spread = rawParams.hordeSpread.coerceIn(0f, 1f)
        val rng = SeededRng(rawParams.seed xor 0xBB67AE85L)

        data class Voice(val offset: Int, val pcm: FloatArray)
        val voices = mutableListOf<Voice>()
        for (v in 0 until count) {
            val isLead = v == 0
            val delayMs = if (isLead) 0f else rng.nextRange(8f, 45f + spread * 240f)
            val delaySamples = ((delayMs / 1000f) * sr).toInt()
            val pitchDelta = if (isLead) 0f else rng.nextRange(-5.5f, 5.5f) * spread
            val formantDelta = if (isLead) 0f else rng.nextRange(-0.24f, 0.24f) * spread
            val speedScale = if (isLead) 1f else (1f + rng.nextRange(-0.18f, 0.22f) * spread).coerceIn(0.65f, 1.45f)
            val amp = if (isLead) 1f else rng.nextRange(0.55f, 0.92f)

            val vp = rawParams.copy(
                seed = rng.nextSeed().coerceAtLeast(100L),
                pitchSemitones = (rawParams.pitchSemitones + pitchDelta).coerceIn(-12f, 12f),
                formantShift = (rawParams.formantShift + formantDelta).coerceIn(-0.45f, 0.45f),
                speedFactor = (rawParams.speedFactor * speedScale).coerceIn(0.5f, 2.0f),
                hordeCount = 1, // guard against recursion
                dopplerEnabled = false,
                spacePreset = AcousticSpace.NONE.name,
                distanceMeters = 0f,
                occlusion = 0f,
            )
            val pcm = synth.synthesizeInternal(recipe, vp, sr)
            if (amp != 1f) {
                for (i in pcm.indices) pcm[i] *= amp
            }
            voices.add(Voice(delaySamples, pcm))
        }

        val totalLen = min(sr * 16, voices.maxOf { it.offset + it.pcm.size }).coerceAtLeast(sr / 20)
        val mix = FloatArray(totalLen)
        val invSqrt = 1f / sqrt(count.toFloat())
        for (v in voices) {
            val copyLen = min(v.pcm.size, totalLen - v.offset)
            for (i in 0 until copyLen) {
                mix[v.offset + i] += v.pcm[i] * invSqrt
            }
        }
        var peak = 0f
        for (x in mix) {
            val a = abs(x)
            if (a > peak) peak = a
        }
        if (peak > 0.96f) {
            val s = 0.96f / peak
            for (i in mix.indices) mix[i] *= s
        }
        return mix
    }
}
