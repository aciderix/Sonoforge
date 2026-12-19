package com.example.dsp

import com.example.model.CompactBase64
import com.example.model.SoundRecipe
import com.example.model.VariationParams
import com.example.model.dequantizeU8
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * 100% procedural WORLD/SMS-grade mixed-excitation synthesizer.
 * Rebuilds audio purely from [SoundRecipe]'s quantized parametric curves and a seeded PRNG:
 *  - Component A: 40-band COLA spectrally-shaped Gaussian + velvet noise (voices' breath/fricatives & SFX/foley)
 *  - Component B: Pitch-synchronous minimum-phase real-cepstrum pulse train with exact sub-sample placement
 *  - Component C: Phase-continuous tracked narrow-band sinusoidal partials (bells, glass, lasers, chimes)
 *  - Micro-envelope 2 ms transient shaper (preserves razor-sharp claps, plosives, gunshots, footsteps)
 * Zero source audio samples or original phases are ever used.
 */
class SoundSynthesizer {

    fun synthesize(
        recipe: SoundRecipe,
        rawParams: VariationParams,
        outputSampleRate: Int = SoundRecipe.SYNTH_SAMPLE_RATE,
    ): FloatArray {
        val internalSr = recipe.analysisSampleRate.coerceIn(16000, 48000)
        val rendered = synthesizeInternal(recipe, rawParams, internalSr)
        val dopplered = if (rawParams.dopplerEnabled) {
            DopplerProcessor.apply(rendered, internalSr, rawParams.dopplerSpeed)
        } else {
            rendered
        }
        val spatial = SpatialProcessor.apply(dopplered, internalSr, rawParams)
        return if (outputSampleRate == internalSr) spatial else DspMath.resampleCubic(spatial, internalSr, outputSampleRate)
    }

    internal fun synthesizeInternal(
        recipe: SoundRecipe,
        rawParams: VariationParams,
        sr: Int = recipe.analysisSampleRate,
    ): FloatArray {
        if (rawParams.cloudEnabled) {
            return CloudEngine.synthesizeCloud(this, recipe, rawParams, sr)
        }
        if (rawParams.rpmEnabled) {
            return RpmLoopEngine.synthesizeRpmLoop(this, recipe, rawParams, sr)
        }
        if (rawParams.patternEnabled && rawParams.patternSteps.isNotEmpty()) {
            return EventSequencer.synthesizePattern(this, recipe, rawParams, sr)
        }
        if (rawParams.hordeCount > 1) {
            return HordeEngine.synthesizeHorde(this, recipe, rawParams, sr)
        }
        val params = SegmentAnalyzer.resolveGameDriver(rawParams)
        val tracks = decodeTracks(recipe) ?: return FloatArray(sr / 10)
        val fc = tracks.frameCount
        if (fc < 2) return FloatArray(sr / 10)

        val rng = SeededRng(params.seed)
        val segments = SegmentAnalyzer.detectSegments(recipe)
        val timelineScale = SegmentAnalyzer.computeTimelineScale(segments, params)
        val warpPhaseA = rng.nextFloat() * DspMath.TWO_PI
        val warpPhaseB = rng.nextFloat() * DspMath.TWO_PI
        val driftPhase = rng.nextFloat() * DspMath.TWO_PI
        val tremblePhase = rng.nextFloat() * DspMath.TWO_PI

        val pitchRatio = DspMath.semitonesToRatio(params.pitchSemitones)
        val formantRatio = (1f + params.formantShift).coerceIn(0.45f, 1.85f)
        val speed = params.speedFactor.coerceIn(0.5f, 2.0f)

        val coreDurationSec = ((recipe.durationSec * timelineScale) / speed).coerceIn(0.05f, 16.0f)
        val tailSec = if (params.roomMix > 0.015f) 0.22f + params.roomMix * 0.65f else 0.010f
        val coreSamples = (coreDurationSec * sr).toInt().coerceAtLeast(128)
        val totalSamples = (coreSamples + (tailSec * sr).toInt()).coerceAtMost(sr * 18)

        val gVocal = if (params.vocalMuted) 0f else params.vocalGain
        val gNoise = if (params.noiseMuted) 0f else params.noiseGain
        val gModal = if (params.modalMuted) 0f else params.modalGain
        val gSub = if (params.subMuted) 0f else params.subGain
        val gTrans = if (params.transientsMuted) 0f else params.transientsGain

        val fftSize = 1024
        val half = fftSize / 2
        val fft = FftEngine(fftSize)
        val hann = DspMath.hannWindow(fftSize)
        val binHz = sr.toFloat() / fftSize

        // Precompute Mel mapping table and band widths for exact Parseval energy splitting
        val numBands = tracks.numBands
        val melCenters = tracks.bandCentersHz
        val melCentersMel = FloatArray(numBands) { DspMath.hzToMel(melCenters[it]) }
        val bandWidths = FloatArray(numBands) { b ->
            val lo = if (b == 0) 20f else (melCenters[b - 1] + melCenters[b]) * 0.5f
            val hi = if (b == numBands - 1) sr * 0.5f else (melCenters[b] + melCenters[b + 1]) * 0.5f
            max(10f, hi - lo)
        }
        val binMel = FloatArray(half + 1) { k -> DspMath.hzToMel((k * binHz / formantRatio).coerceIn(20f, sr * 0.495f)) }
        val binHzArr = FloatArray(half + 1) { k -> k * binHz }

        // Precompute tilt EQ (brightness) + sub-band (<240 Hz) dB modifier per FFT bin
        val binEqGain = FloatArray(half + 1) { k ->
            val f = max(25f, binHzArr[k])
            var db = 0f
            if (abs(params.brightness) > 0.005f) {
                db += (params.brightness * 10.5f * log2(f / 1200f)).coerceIn(-24f, 20f)
            }
            if (f < 260f && (abs(gSub - 1f) > 0.01f || params.subMuted)) {
                val blend = ((260f - f) / 140f).coerceIn(0f, 1f)
                val targetDb = if (gSub <= 0.005f) -42f else DspMath.ampToDb(gSub, -42f)
                db += targetDb * blend
            }
            DspMath.dbToAmp(db)
        }

        val out = FloatArray(totalSamples)
        val envDbInterp = FloatArray(numBands)
        val apInterp = FloatArray(SoundRecipe.NUM_AP_BANDS)
        val binEnvAmp = FloatArray(half + 1)
        val binAp = FloatArray(half + 1)
        var lastPerEqRatio = 1f
        var lastAperEqRatio = 1f

        // Precompute per-frame sinusoidal power covered by tracked partials so noise doesn't double-count pure bells
        val modalPowPerFrame = FloatArray(fc)
        for (track in recipe.partialTracks) {
            val len = min(track.freqsHz.size, track.amps.size)
            for (s in 0 until len) {
                val fi = track.startFrame + s
                if (fi in 0 until fc) {
                    val a = track.amps[s]
                    modalPowPerFrame[fi] += 0.5f * a * a
                }
            }
        }

        // Reusable FFT buffers
        val re = FloatArray(fftSize)
        val im = FloatArray(fftSize)
        val logSpec = FloatArray(fftSize)
        val zeroIm = FloatArray(fftSize)

        fun evalFrameState(outNorm: Float, jitterFrac: Float): FrameEval {
            val mapped = SegmentAnalyzer.mapOutputToSource(
                outNorm = (outNorm + jitterFrac).coerceIn(0f, 1f),
                seg = segments,
                params = params,
                warpPhaseA = warpPhaseA,
                warpPhaseB = warpPhaseB,
            )
            val u = mapped.coerceIn(0f, 1f)
            val fPos = u * (fc - 1)
            val i0 = fPos.toInt().coerceIn(0, fc - 1)
            val i1 = min(i0 + 1, fc - 1)
            val frac = fPos - i0

            val rmsDb = lerp(tracks.rmsDb[i0], tracks.rmsDb[i1], frac)
            val fullRms = if (rmsDb <= SoundRecipe.RMS_DB_FLOOR + 0.5f) 0f else DspMath.dbToAmp(rmsDb)
            val modalPow = lerp(modalPowPerFrame[i0], modalPowPerFrame[i1], frac)
            val fullPow = fullRms * fullRms
            val targetRms = if (modalPow > 1e-8f && fullPow > 0f) {
                sqrt(max(fullPow * 0.03f, fullPow - modalPow * 0.90f))
            } else {
                fullRms
            }
            val voicing = lerp(tracks.voicing[i0], tracks.voicing[i1], frac)
            val imp = lerp(tracks.impulsiveness[i0], tracks.impulsiveness[i1], frac)
            val rawF0 = when {
                tracks.f0Filled[i0] > 0f && tracks.f0Filled[i1] > 0f -> lerp(tracks.f0Filled[i0], tracks.f0Filled[i1], frac)
                tracks.f0Filled[i0] > 0f -> tracks.f0Filled[i0]
                else -> tracks.f0Filled[i1]
            }
            val f0 = SegmentAnalyzer.applyContourShape(rawF0, tracks.medianF0, outNorm, params, tremblePhase)

            // Interpolate 40-band relative dB envelope + apply spectral contrast (formantResonance)
            val o0 = i0 * numBands
            val o1 = i1 * numBands
            var meanDb = 0f
            for (b in 0 until numBands) {
                val db = lerp(tracks.envDb[o0 + b], tracks.envDb[o1 + b], frac)
                envDbInterp[b] = db
                meanDb += db
            }
            if (abs(params.formantResonance - 1f) > 0.01f) {
                meanDb /= numBands
                for (b in 0 until numBands) {
                    envDbInterp[b] = (meanDb + (envDbInterp[b] - meanDb) * params.formantResonance).coerceIn(-80f, 12f)
                }
            }
            // Seeded organic spectral/formant drift so every take genuinely evolves like a new performance
            val drift = params.formantDrift.coerceIn(0f, 1f)
            if (drift > 0.01f) {
                val wave = sin(DspMath.TWO_PI * outNorm + driftPhase)
                for (b in 0 until numBands) {
                    val bNorm = b.toFloat() / max(1, numBands - 1)
                    val tilt = sin(PI.toFloat() * 2.5f * bNorm + driftPhase * 0.7f) * wave * drift * 7.5f
                    envDbInterp[b] = (envDbInterp[b] + tilt).coerceIn(-80f, 12f)
                }
            }

            // Interpolate 8-band aperiodicity + apply Breath/Whisper macro
            val ao0 = i0 * SoundRecipe.NUM_AP_BANDS
            val ao1 = i1 * SoundRecipe.NUM_AP_BANDS
            val breath = params.breathGrain.coerceIn(0f, 1f)
            for (b in 0 until SoundRecipe.NUM_AP_BANDS) {
                val rawAp = lerp(tracks.aperiodicity[ao0 + b], tracks.aperiodicity[ao1 + b], frac)
                apInterp[b] = (rawAp + (1f - rawAp) * (breath * breath * 0.96f)).coerceIn(0.02f, 1f)
            }

            // Split target RMS accurately between periodic and aperiodic power using band widths
            var perPow = 0.0
            var aperPow = 0.0
            for (b in 0 until numBands) {
                val amp = DspMath.dbToAmp(envDbInterp[b])
                val p = amp * amp * bandWidths[b]
                val apB = sampleApAtFreq(apInterp, melCenters[b])
                val apPow = apB * apB
                perPow += p * (1f - apPow)
                aperPow += p * apPow
            }
            val totPow = (perPow + aperPow).coerceAtLeast(1e-12)
            val perFrac = (perPow / totPow).toFloat().coerceIn(0f, 1f)
            val aperFrac = (aperPow / totPow).toFloat().coerceIn(0f, 1f)

            return FrameEval(
                rms = targetRms,
                periodicRms = targetRms * sqrt(perFrac) * (if (voicing < 0.05f) 0f else 1f),
                aperiodicRms = targetRms * sqrt(aperFrac),
                f0Hz = f0,
                voicing = voicing,
                impulsiveness = imp,
            )
        }

        fun fillBinEnvelope() {
            var bCursor = 0
            var rawPer = 0.0
            var eqPer = 0.0
            var rawAper = 0.0
            var eqAper = 0.0
            for (k in 0..half) {
                val m = binMel[k]
                while (bCursor + 1 < numBands && melCentersMel[bCursor + 1] < m) bCursor++
                val db = when {
                    m <= melCentersMel[0] -> envDbInterp[0] - (melCentersMel[0] - m) * 0.04f
                    bCursor >= numBands - 1 -> envDbInterp[numBands - 1] - (m - melCentersMel[numBands - 1]) * 0.03f
                    else -> {
                        val t = (m - melCentersMel[bCursor]) / max(1e-4f, melCentersMel[bCursor + 1] - melCentersMel[bCursor])
                        lerp(envDbInterp[bCursor], envDbInterp[bCursor + 1], t)
                    }
                }
                val baseAmp = if (k == 0 || k == half) 0f else DspMath.dbToAmp(db)
                val eqAmp = baseAmp * binEqGain[k]
                val ap = sampleApAtFreq(apInterp, binHzArr[k])
                binEnvAmp[k] = eqAmp
                binAp[k] = ap
                if (k in 1 until half) {
                    val ap2 = (ap * ap).toDouble()
                    val per2 = 1.0 - ap2
                    val bp = (baseAmp * baseAmp).toDouble()
                    val ep = (eqAmp * eqAmp).toDouble()
                    rawPer += bp * per2
                    eqPer += ep * per2
                    rawAper += bp * ap2
                    eqAper += ep * ap2
                }
            }
            lastPerEqRatio = if (rawPer > 1e-12) sqrt(eqPer / rawPer).toFloat().coerceIn(0f, 3.0f) else 0f
            lastAperEqRatio = if (rawAper > 1e-12) sqrt(eqAper / rawAper).toFloat().coerceIn(0f, 3.0f) else 0f
        }

        // ---- Component A: 40-band COLA Spectrally-Shaped Gaussian + Velvet Noise ----
        if (gNoise > 0.005f) {
            val hopN = fftSize / 4 // 256 samples (8 ms at 32 kHz) — exact Hann COLA
            val noiseRng = SeededRng(rng.nextLong())
            val jitterSpanNorm = if (params.timingJitterMs > 0f) (params.timingJitterMs / 1000f) / coreDurationSec else 0f
            var center = 0
            while (center < coreSamples) {
                val tNorm = center.toFloat() / max(1, coreSamples - 1)
                val jitter = if (jitterSpanNorm > 0f) noiseRng.nextSignedFloat() * jitterSpanNorm * 0.35f else 0f
                val ev = evalFrameState(tNorm, jitter)
                if (ev.aperiodicRms > 1.2e-4f) {
                    fillBinEnvelope()
                    val crackleMix = (ev.impulsiveness * 0.85f + params.crackleBoost * 0.9f + params.breathGrain * 0.25f)
                        .coerceIn(0f, 1f)
                    val velvetProb = (0.015f + (1f - crackleMix) * 0.14f).coerceIn(0.012f, 0.18f)
                    for (i in 0 until fftSize) {
                        val gauss = noiseRng.nextGaussianApprox() * 0.58f
                        val velvet = if (crackleMix > 0.08f && noiseRng.nextFloat() < velvetProb) {
                            if (noiseRng.nextFloat() < 0.5f) 4.2f else -4.2f
                        } else {
                            0f
                        }
                        re[i] = (gauss * (1f - crackleMix * 0.55f) + velvet * crackleMix) * hann[i]
                        im[i] = 0f
                    }
                    fft.forward(re, im)
                    for (k in 0..half) {
                        val shape = binEnvAmp[k] * binAp[k]
                        re[k] *= shape
                        im[k] *= shape
                        if (k in 1 until half) {
                            re[fftSize - k] = re[k]
                            im[fftSize - k] = -im[k]
                        }
                    }
                    fft.inverse(re, im)

                    // Apply synthesis Hann window & exact Parseval RMS normalization
                    var frameEnergy = 0.0
                    for (i in 0 until fftSize) {
                        val y = re[i] * hann[i]
                        re[i] = y
                        frameEnergy += y * y
                    }
                    if (frameEnergy > 1e-12 && lastAperEqRatio > 1e-4f) {
                        val scale = (ev.aperiodicRms * lastAperEqRatio * gNoise) * sqrt(hopN.toDouble() / frameEnergy).toFloat()
                        val start = center - half
                        for (i in 0 until fftSize) {
                            val idx = start + i
                            if (idx in 0 until totalSamples) out[idx] += re[i] * scale
                        }
                    }
                }
                center += hopN
            }
        }

        // ---- Component B: WORLD Pitch-Synchronous Minimum-Phase Pulse Train ----
        if (gVocal > 0.005f && recipe.voicedRatio > 0.005f && tracks.medianF0 > 40f) {
            val pulseRng = SeededRng(rng.nextLong())
            val medianF0 = tracks.medianF0
            val growl = params.roughness.coerceIn(0f, 1f)
            val fm = params.fmIndex.coerceIn(0f, 1f)
            var pulsePos = 0.0
            var pulseIndex = 0
            val taperLen = 96

            while (pulsePos < coreSamples) {
                val tNorm = (pulsePos / max(1, coreSamples - 1)).toFloat().coerceIn(0f, 1f)
                val ev = evalFrameState(tNorm, 0f)
                val rawF0 = if (ev.f0Hz > 42f) ev.f0Hz else medianF0
                // Flatten pitch slightly toward monotone when Robot/FM is active
                val infScale = params.inflectionScale * (1f - fm * 0.72f)
                val inflected = medianF0 + (rawF0 - medianF0) * infScale
                // Organic micro-jitter + diplophonic period alternation (authentic vocal fry / monster growl!)
                val jitter = pulseRng.nextSignedFloat() * (recipe.f0Jitter * 0.25f + growl * 0.045f)
                val altSign = if (pulseIndex % 2 == 0) 1f else -1f
                val diploPitch = 1f + altSign * growl * 0.14f
                val instF0 = (inflected * pitchRatio * (1f + jitter) * diploPitch).coerceIn(36f, 1400f)
                val periodSamples = sr.toDouble() / instF0

                if (ev.periodicRms > 1.5e-4f && ev.voicing >= 0.08f) {
                    fillBinEnvelope()
                    // Build conjugate-even log magnitude spectrum for real-cepstrum minimum phase
                    for (k in 0..half) {
                        val perWeight = sqrt((1f - binAp[k] * binAp[k]).coerceIn(0f, 1f))
                        val mag = binEnvAmp[k] * perWeight
                        val lm = ln(max(mag.toDouble(), 1e-6)).toFloat()
                        logSpec[k] = lm
                        if (k in 1 until half) logSpec[fftSize - k] = lm
                    }
                    zeroIm.fill(0f)
                    fft.inverse(logSpec, zeroIm)

                    // Causal minimum-phase cepstral lifter
                    for (n in 1 until half) logSpec[n] *= 2f
                    for (n in half + 1 until fftSize) logSpec[n] = 0f
                    zeroIm.fill(0f)
                    fft.forward(logSpec, zeroIm)

                    // Exact sub-sample fractional delay for silky-smooth alias-free pitch!
                    val intPos = pulsePos.toInt()
                    val frac = (pulsePos - intPos).toFloat()
                    for (k in 0..half) {
                        val amp = exp(logSpec[k].coerceIn(-14f, 10f).toDouble()).toFloat()
                        var phase = zeroIm[k] - DspMath.TWO_PI * k * frac / fftSize
                        // Gentle high-frequency phase dispersion proportional to aperiodicity removes robotic buzz
                        if (k * binHz > 2600f) {
                            phase += pulseRng.nextSignedFloat() * binAp[k] * 0.55f
                        }
                        re[k] = amp * cos(phase)
                        im[k] = amp * sin(phase)
                        if (k in 1 until half) {
                            re[fftSize - k] = re[k]
                            im[fftSize - k] = -im[k]
                        }
                    }
                    im[0] = 0f
                    im[half] = 0f
                    fft.inverse(re, im)

                    // Soft tail taper & exact Parseval RMS scaling (invariant to F0 & formant shift!)
                    var pEnergy = 0.0
                    for (n in 0 until fftSize) {
                        if (n >= fftSize - taperLen) {
                            val u = (n - (fftSize - taperLen)).toFloat() / taperLen
                            re[n] *= 0.5f * (1f + cos(PI.toFloat() * u))
                        }
                        pEnergy += re[n] * re[n]
                    }
                    if (pEnergy > 1e-12 && lastPerEqRatio > 1e-4f) {
                        val diploAmp = (1f + altSign * growl * 0.36f).coerceIn(0.35f, 1.45f)
                        val voiceFade = ((ev.voicing - 0.06f) / 0.14f).coerceIn(0f, 1f)
                        val scale = (ev.periodicRms * lastPerEqRatio * gVocal * voiceFade * diploAmp) *
                            sqrt(periodSamples / pEnergy).toFloat()
                        for (n in 0 until fftSize) {
                            val idx = intPos + n
                            if (idx in 0 until totalSamples) out[idx] += re[n] * scale
                        }
                    }
                }
                pulsePos += periodSamples
                pulseIndex++
            }
        }

        // ---- Component C: Sparse Phase-Continuous Narrow-Band Sinusoidal Tracks ----
        if (gModal > 0.005f && recipe.partialTracks.isNotEmpty()) {
            val modalRng = SeededRng(rng.nextLong())
            val hopOut = ((recipe.hopSamples * timelineScale) / speed).coerceAtLeast(16f)
            val refFreq = recipe.partialTracks.minOfOrNull { it.freqsHz.firstOrNull() ?: 440f }?.coerceAtLeast(80f) ?: 440f
            val inharm = params.inharmonicity.coerceIn(0.7f, 1.45f)
            val fm = params.fmIndex.coerceIn(0f, 1f)

            for (track in recipe.partialTracks) {
                val len = min(track.freqsHz.size, track.amps.size)
                if (len < 2) continue
                var phase = modalRng.nextFloat() * DspMath.TWO_PI
                var modPhase = modalRng.nextFloat() * DspMath.TWO_PI
                for (seg in 0 until len - 1) {
                    val s0 = ((track.startFrame + seg) * hopOut).roundToInt().coerceIn(0, coreSamples)
                    val s1 = ((track.startFrame + seg + 1) * hopOut).roundToInt().coerceIn(s0, coreSamples)
                    if (s1 <= s0) continue
                    val rawF0 = track.freqsHz[seg]
                    val rawF1 = track.freqsHz[seg + 1]
                    val f0 = (refFreq * (rawF0 / refFreq).toDouble().pow(inharm.toDouble()).toFloat() * pitchRatio)
                        .coerceIn(45f, sr * 0.47f)
                    val f1 = (refFreq * (rawF1 / refFreq).toDouble().pow(inharm.toDouble()).toFloat() * pitchRatio)
                        .coerceIn(45f, sr * 0.47f)
                    val a0 = (if (seg == 0 && track.startFrame > 0) 0f else track.amps[seg]) * gModal
                    val a1 = (if (seg == len - 2) 0f else track.amps[seg + 1]) * gModal
                    val invSpan = 1f / (s1 - s0)
                    for (n in s0 until s1) {
                        val u = (n - s0) * invSpan
                        val freq = lerp(f0, f1, u)
                        val amp = lerp(a0, a1, u)
                        phase += DspMath.TWO_PI * freq / sr
                        if (phase > DspMath.TWO_PI) phase -= DspMath.TWO_PI
                        val sig = if (fm > 0.02f) {
                            modPhase += DspMath.TWO_PI * freq * 1.414f / sr
                            if (modPhase > DspMath.TWO_PI) modPhase -= DspMath.TWO_PI
                            sin(phase + sin(modPhase) * fm * 2.2f)
                        } else {
                            sin(phase)
                        }
                        out[n] += sig * amp * 0.95f
                    }
                }
            }
        }

        // ---- 2 ms Micro-Envelope Transient Shaper (sharpens plosives, claps, gunshots, footsteps) ----
        if (gTrans > 0.01f && params.loopBodyCount == 1 &&
            abs(params.attackScale - 1f) < 0.05f && abs(params.bodyScale - 1f) < 0.05f &&
            abs(params.tailScale - 1f) < 0.05f && params.timeWarp < 0.05f
        ) {
            applyMicroTransientShaper(out, coreSamples, tracks, gTrans, params.transientSharpness)
        } else if (gTrans <= 0.01f) {
            // Muting transients gently softens the first 14 ms of each burst
            val softLen = min(coreSamples / 4, (sr * 0.014f).toInt()).coerceAtLeast(1)
            for (i in 0 until softLen) out[i] *= i.toFloat() / softLen
        }

        // Compute expected original RMS from decoded track for fair A/B loudness without boosting mutes
        var refPowAcc = 0.0
        for (f in 0 until fc) {
            val db = tracks.rmsDb[f]
            if (db > SoundRecipe.RMS_DB_FLOOR + 0.5f) {
                val r = DspMath.dbToAmp(db)
                refPowAcc += r * r
            }
        }
        val expectedRms = sqrt(refPowAcc / fc).toFloat()

        // ---- Master conditioning (transparent when macros are neutral!) ----
        applyMasterChain(out, sr, coreSamples, expectedRms, params, tracks.medianF0)
        return out
    }

    private fun applyMicroTransientShaper(
        out: FloatArray,
        coreSamples: Int,
        tracks: DecodedTracks,
        gain: Float,
        sharpness: Float,
    ) {
        val totalSub = tracks.frameCount * SoundRecipe.SUB_ENV_STEPS
        if (totalSub < 4) return
        val strength = (gain * sharpness * 0.78f).coerceIn(0f, 1.35f)
        val step = coreSamples.toFloat() / totalSub
        val subGains = FloatArray(totalSub) { 1f }

        for (f in 0 until tracks.frameCount) {
            val base = f * SoundRecipe.SUB_ENV_STEPS
            var minR = 10f
            var maxR = 0f
            for (s in 0 until SoundRecipe.SUB_ENV_STEPS) {
                val r = tracks.subEnv[base + s]
                if (r < minR) minR = r
                if (r > maxR) maxR = r
            }
            // Skip strongly voiced steady frames (pulse train already carries crisp sub-frame glottal spikes)
            val voiceDamp = ((0.55f - tracks.voicing[f]) / 0.35f).coerceIn(0f, 1f)
            if (voiceDamp < 0.08f) continue
            // Only engage on frames with genuine sub-frame transient contrast (keeps smooth tones untouched!)
            if (maxR - minR < 0.35f) continue
            val localStrength = strength * voiceDamp
            for (s in 0 until SoundRecipe.SUB_ENV_STEPS) {
                val ratio = tracks.subEnv[base + s].coerceIn(0.15f, SoundRecipe.SUB_ENV_MAX_RATIO)
                val shaped = ratio.toDouble().pow(localStrength.toDouble()).toFloat().coerceIn(0.12f, 2.8f)
                subGains[base + s] = shaped
            }
        }

        // Smoothly apply per-sample interpolated micro-envelope gain
        var smoothG = subGains[0]
        val alpha = 0.08f
        for (i in 0 until coreSamples) {
            val idx = (i / step).toInt().coerceIn(0, totalSub - 1)
            smoothG += (subGains[idx] - smoothG) * alpha
            out[i] *= smoothG
        }
    }

    private fun applyMasterChain(
        buffer: FloatArray,
        sr: Int,
        coreSamples: Int,
        expectedRms: Float,
        params: VariationParams,
        medianF0: Float,
    ) {
        val dc = BiquadFilter().apply { setHighpass(28f, 0.707f, sr) }
        val useReverb = params.roomMix > 0.015f
        val reverb = if (useReverb) DampedMicroReverb(sr, params.roomMix) else null
        val useSubDrive = params.subDrive > 0.03f && !params.subMuted
        val subLp = if (useSubDrive) BiquadFilter().apply { setLowpass(220f, 0.707f, sr) } else null
        val useRingFm = params.fmIndex > 0.04f
        val ringFreq = (if (medianF0 > 50f) medianF0 * 0.5f else 95f).coerceIn(45f, 320f)
        var ringPhase = 0f

        var peak = 0f
        var corePow = 0.0
        val coreLen = min(coreSamples, buffer.size).coerceAtLeast(1)
        for (i in buffer.indices) {
            var x = buffer[i]
            if (!x.isFinite()) x = 0f
            x = dc.process(x)
            if (useSubDrive && subLp != null) {
                val low = subLp.process(x)
                val high = x - low
                val driven = tanh((low * (1f + params.subDrive * 4.5f)).toDouble()).toFloat() / (1f + params.subDrive * 1.4f)
                x = high + driven
            }
            if (params.roughness > 0.03f) {
                val drive = 1f + params.roughness * 2.2f
                val gritty = tanh((x * drive).toDouble()).toFloat() / (1f + params.roughness * 0.7f)
                x = lerp(x, gritty, params.roughness * 0.6f)
            }
            if (useRingFm) {
                ringPhase += DspMath.TWO_PI * ringFreq / sr
                if (ringPhase > DspMath.TWO_PI) ringPhase -= DspMath.TWO_PI
                val mod = sin(ringPhase)
                x = lerp(x, x * (0.45f + 0.95f * mod), params.fmIndex * 0.55f)
            }
            if (useReverb && reverb != null) {
                val wet = reverb.process(x)
                x = x * (1f - params.roomMix * 0.45f) + wet * params.roomMix * 0.85f
            }
            buffer[i] = x
            val a = abs(x)
            if (a > peak) peak = a
            if (i < coreLen) corePow += x * x
        }

        // RMS-matched A/B loudness with transparent soft limiting (never boosts muted/attenuated layers!)
        val hasAttenuation = params.vocalMuted || params.noiseMuted || params.modalMuted || params.subMuted ||
            params.vocalGain < 0.9f || params.noiseGain < 0.9f || params.modalGain < 0.9f || params.subGain < 0.9f ||
            params.brightness < -0.05f
        val coreRms = sqrt(corePow / coreLen).toFloat()
        if (peak > 1e-5f) {
            var scale = if (!hasAttenuation && coreRms > 1e-5f && expectedRms > 1e-4f) {
                (expectedRms / coreRms).coerceIn(0.45f, 2.2f)
            } else {
                1f
            }
            if (peak * scale > 1.25f) {
                scale = 1.25f / peak
            }
            for (i in buffer.indices) {
                buffer[i] = DspMath.softLimit(buffer[i] * scale, knee = 0.86f, ceiling = 0.98f)
            }
        }

        // Tiny click-free fade-in (1 ms, preserves t=0 punches) & fade-out (3 ms)
        val fadeIn = min(buffer.size / 12, (sr * 0.001f).toInt()).coerceAtLeast(1)
        val fadeOut = min(buffer.size / 8, (sr * 0.003f).toInt()).coerceAtLeast(1)
        for (i in 0 until fadeIn) {
            buffer[i] *= i.toFloat() / fadeIn
        }
        for (i in 0 until fadeOut) {
            buffer[buffer.size - 1 - i] *= i.toFloat() / fadeOut
        }
    }

    private fun sampleApAtFreq(ap8: FloatArray, freqHz: Float): Float {
        val edges = DspMath.BARK_BAND_EDGES
        for (b in 0 until SoundRecipe.NUM_AP_BANDS) {
            if (freqHz <= edges[b + 1]) return ap8[b]
        }
        return ap8[ap8.size - 1]
    }

    private data class FrameEval(
        val rms: Float,
        val periodicRms: Float,
        val aperiodicRms: Float,
        val f0Hz: Float,
        val voicing: Float,
        val impulsiveness: Float,
    )

    private class DecodedTracks(
        val frameCount: Int,
        val numBands: Int,
        val bandCentersHz: FloatArray,
        val medianF0: Float,
        val rmsDb: FloatArray,
        val f0Filled: FloatArray,
        val voicing: FloatArray,
        val impulsiveness: FloatArray,
        val aperiodicity: FloatArray,
        val envDb: FloatArray,
        val subEnv: FloatArray,
    )

    private fun decodeTracks(recipe: SoundRecipe): DecodedTracks? {
        val fc = recipe.frameCount
        val nb = recipe.numBands
        val na = recipe.numApBands
        val rmsB = CompactBase64.decode(recipe.frameRmsDbB64) ?: return null
        val f0B = CompactBase64.decode(recipe.f0TenthsHzB64) ?: return null
        val vocB = CompactBase64.decode(recipe.voicingB64) ?: return null
        val impB = CompactBase64.decode(recipe.impulsivenessB64) ?: return null
        val apB = CompactBase64.decode(recipe.aperiodicityB64) ?: return null
        val envB = CompactBase64.decode(recipe.spectralEnvB64) ?: return null
        val subB = CompactBase64.decode(recipe.subEnvB64) ?: return null
        if (rmsB.size < fc || f0B.size < fc * 2 || vocB.size < fc || impB.size < fc) return null
        if (apB.size < fc * na || envB.size < fc * nb || subB.size < fc * SoundRecipe.SUB_ENV_STEPS) return null

        val rmsDb = FloatArray(fc) { dequantizeU8(rmsB[it], SoundRecipe.RMS_DB_FLOOR, 0f) }
        val voicing = FloatArray(fc) { dequantizeU8(vocB[it], 0f, 1f) }
        val impulsiveness = FloatArray(fc) { dequantizeU8(impB[it], 0f, 1f) }
        val f0Raw = FloatArray(fc) { i ->
            val hi = f0B[i * 2].toInt() and 0xFF
            val lo = f0B[i * 2 + 1].toInt() and 0xFF
            ((hi shl 8) or lo) / 10f
        }
        // Fill unvoiced gaps with nearest voiced F0 so pulse timing transitions smoothly without jumping
        val fallbackF0 = recipe.medianF0Hz.coerceIn(60f, 900f)
        val f0Filled = f0Raw.copyOf()
        var last = fallbackF0
        for (i in 0 until fc) {
            if (f0Filled[i] > 40f) last = f0Filled[i] else f0Filled[i] = last
        }
        // Backward fill leading unvoiced gap
        for (i in fc - 2 downTo 0) {
            if (f0Raw[i] <= 40f && f0Raw[i + 1] > 40f) f0Filled[i] = f0Filled[i + 1]
        }

        val ap = FloatArray(fc * na) { dequantizeU8(apB[it], 0f, 1f) }
        val envDb = FloatArray(fc * nb) { dequantizeU8(envB[it], SoundRecipe.ENV_REL_DB_FLOOR, 0f) }
        val subEnv = FloatArray(fc * SoundRecipe.SUB_ENV_STEPS) { dequantizeU8(subB[it], 0f, SoundRecipe.SUB_ENV_MAX_RATIO) }

        return DecodedTracks(
            frameCount = fc,
            numBands = nb,
            bandCentersHz = recipe.bandCentersHz.toFloatArray(),
            medianF0 = fallbackF0,
            rmsDb = rmsDb,
            f0Filled = f0Filled,
            voicing = voicing,
            impulsiveness = impulsiveness,
            aperiodicity = ap,
            envDb = envDb,
            subEnv = subEnv,
        )
    }

    private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t
}
