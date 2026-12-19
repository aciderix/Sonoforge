package com.example.dsp

import com.example.model.CompactBase64
import com.example.model.ContourMode
import com.example.model.DnaFramePreview
import com.example.model.LayerMix
import com.example.model.MorphMode
import com.example.model.PartialTrack
import com.example.model.SimilarityReport
import com.example.model.SoundCategory
import com.example.model.SoundRecipe
import com.example.model.SoundSegments
import com.example.model.VariationParams
import com.example.model.dequantizeU8
import com.example.model.quantizeU8
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Automatic Attack / Body / Tail decomposition so any recipe can be reshaped,
 * cross-assembled, or seamlessly looped without speeding it up like tape.
 */
object SegmentAnalyzer {

    fun detectSegments(recipe: SoundRecipe): SoundSegments {
        val rmsBytes = CompactBase64.decode(recipe.frameRmsDbB64) ?: return SoundSegments()
        val fc = min(recipe.frameCount, rmsBytes.size)
        if (fc < 6) return SoundSegments()

        val amp = FloatArray(fc) { i ->
            val db = dequantizeU8(rmsBytes[i], SoundRecipe.RMS_DB_FLOOR, 0f)
            if (db <= SoundRecipe.RMS_DB_FLOOR + 0.5f) 0f else DspMath.dbToAmp(db)
        }
        var peakIdx = 0
        var peakVal = 0f
        for (i in 0 until fc) {
            if (amp[i] > peakVal) {
                peakVal = amp[i]
                peakIdx = i
            }
        }
        if (peakVal < 1e-5f) return SoundSegments()

        if (fc < 8) return SoundSegments()

        // Attack ends just after peak energy settles (or early on percussive hits)
        val peakNorm = peakIdx.toFloat() / max(1, fc - 1)
        val settleThresh = peakVal * 0.72f
        val maxAtkIdx = max(1, fc - 4)
        var attackEndIdx = min(maxAtkIdx, max(1, min(peakIdx + 1, (fc * 0.36f).toInt())))
        if (peakNorm < 0.35f) {
            for (i in peakIdx until min(maxAtkIdx, peakIdx + max(3, (fc * 0.16f).toInt()))) {
                attackEndIdx = i
                if (amp[i] <= settleThresh && i > peakIdx) break
            }
        }
        val attackEnd = (attackEndIdx.toFloat() / max(1, fc - 1)).coerceIn(0.08f, 0.38f)

        // Tail begins when smoothed energy drops into final decay (< 38% of peak)
        val minTailIdx = (attackEndIdx + 2).coerceAtMost(fc - 2)
        val maxTailIdx = max(minTailIdx, fc - 2)
        var tailStartIdx = (fc * 0.74f).toInt().coerceIn(minTailIdx, maxTailIdx)
        for (i in (fc - 1) downTo minTailIdx) {
            if (amp[i] >= peakVal * 0.38f) {
                tailStartIdx = min(maxTailIdx, i + 1)
                break
            }
        }
        val bodyEnd = (tailStartIdx.toFloat() / max(1, fc - 1))
            .coerceIn(attackEnd + 0.22f, 0.90f)

        return SoundSegments(
            attackEndNorm = DspMath.round3(attackEnd),
            bodyEndNorm = DspMath.round3(bodyEnd),
        )
    }

    /** Computes effective duration multiplier and Attack/Body/Tail boundaries in output time. */
    fun computeTimelineScale(seg: SoundSegments, params: VariationParams): Float {
        val atk = seg.attackEndNorm.coerceIn(0.05f, 0.45f)
        val bdy = (seg.bodyEndNorm - atk).coerceIn(0.10f, 0.85f)
        val tail = (1f - seg.bodyEndNorm).coerceIn(0.05f, 0.55f)
        val effAtk = atk * params.attackScale.coerceIn(0.3f, 2.5f)
        val effBdy = bdy * params.bodyScale.coerceIn(0.3f, 3.0f) * params.loopBodyCount.coerceIn(1, 6)
        val effTail = tail * params.tailScale.coerceIn(0.2f, 3.0f)
        return (effAtk + effBdy + effTail).coerceIn(0.25f, 10.0f)
    }

    /**
     * Maps normalized output time [0..1] into normalized source recipe time [0..1]
     * using Attack/Body/Tail scaling, ping-pong seamless body looping, and optional
     * seeded rhythmic warping.
     */
    fun mapOutputToSource(
        outNorm: Float,
        seg: SoundSegments,
        params: VariationParams,
        warpPhaseA: Float,
        warpPhaseB: Float,
    ): Float {
        val u = outNorm.coerceIn(0f, 1f)
        val atk = seg.attackEndNorm.coerceIn(0.05f, 0.45f)
        val bdyEnd = seg.bodyEndNorm.coerceIn(atk + 0.10f, 0.95f)
        val bdy = bdyEnd - atk
        val tail = 1f - bdyEnd

        val effAtk = atk * params.attackScale.coerceIn(0.3f, 2.5f)
        val loops = params.loopBodyCount.coerceIn(1, 6)
        val effBdy = bdy * params.bodyScale.coerceIn(0.3f, 3.0f) * loops
        val effTail = tail * params.tailScale.coerceIn(0.2f, 3.0f)
        val total = (effAtk + effBdy + effTail).coerceAtLeast(1e-4f)

        val t = u * total
        var srcNorm = when {
            t <= effAtk -> {
                val local = (t / max(1e-4f, effAtk)).coerceIn(0f, 1f)
                local * atk
            }
            t <= effAtk + effBdy -> {
                val localAll = ((t - effAtk) / max(1e-4f, effBdy)).coerceIn(0f, 1f) * loops
                val loopIdx = localAll.toInt().coerceAtMost(loops - 1)
                val frac = (localAll - loopIdx).coerceIn(0f, 1f)
                // Ping-pong odd passes so looped bodies have zero spectral seam/click!
                val folded = if (loopIdx % 2 == 1) 1f - frac else frac
                atk + folded * bdy
            }
            else -> {
                val local = ((t - effAtk - effBdy) / max(1e-4f, effTail)).coerceIn(0f, 1f)
                bdyEnd + local * tail
            }
        }

        // Seeded smooth internal timing warp (shifts internal syllable/transient rhythm without stretching ends)
        val warp = params.timeWarp.coerceIn(0f, 1f)
        if (warp > 0.01f) {
            val env = sin(PI.toFloat() * u)
            val delta = warp * 0.14f * env * (
                0.65f * sin(DspMath.TWO_PI * u + warpPhaseA) +
                    0.35f * sin(DspMath.TWO_PI * 2f * u + warpPhaseB)
                )
            srcNorm = (srcNorm + delta).coerceIn(0f, 1f)
        }
        return srcNorm
    }

    /** Rewrites fundamental frequency contour structurally according to [ContourMode]. */
    fun applyContourShape(
        rawF0: Float,
        medianF0: Float,
        outNorm: Float,
        params: VariationParams,
        tremblePhase: Float,
    ): Float {
        val depth = params.contourDepth.coerceIn(0f, 1f)
        if (depth <= 0.01f || medianF0 <= 40f) return rawF0
        val mode = params.contourModeEnum
        if (mode == ContourMode.ORIGINAL) return rawF0

        val u = outNorm.coerceIn(0f, 1f)
        val targetF0 = when (mode) {
            ContourMode.ORIGINAL -> rawF0
            ContourMode.RISE -> medianF0 * DspMath.semitonesToRatio((-4.5f + 10.5f * u) * depth)
            ContourMode.FALL -> medianF0 * DspMath.semitonesToRatio((5.5f - 12.0f * u) * depth)
            ContourMode.ARCH -> medianF0 * DspMath.semitonesToRatio((-3.0f + 9.5f * sin(PI.toFloat() * u)) * depth)
            ContourMode.DIP -> medianF0 * DspMath.semitonesToRatio((3.5f - 8.5f * sin(PI.toFloat() * u)) * depth)
            ContourMode.ROBOTIC -> {
                // Step-quantize F0 onto crisp semitone intervals around median
                val st = (12.0 * kotlin.math.ln((rawF0 / medianF0).coerceIn(0.25f, 4f).toDouble()) / kotlin.math.ln(2.0))
                val snapped = (st / 2.0).roundToInt() * 2.0
                medianF0 * DspMath.semitonesToRatio(snapped.toFloat())
            }
            ContourMode.TREMBLE -> {
                val vib = sin(DspMath.TWO_PI * 6.5f * u + tremblePhase)
                rawF0 * DspMath.semitonesToRatio(vib * 2.8f * depth)
            }
        }
        return (rawF0 + (targetF0 - rawF0) * depth).coerceIn(36f, 1400f)
    }

    /** Resolves unified game-driver macro into concrete DSP parameters without mutating saved base sliders. */
    fun resolveGameDriver(raw: VariationParams): VariationParams {
        val p = raw.sanitized()
        if (!p.useGameDriver) return p
        val x = (p.gameIntensity - 0.5f) * 2f // -1 (soft) .. +1 (brutal)
        val hard = x.coerceAtLeast(0f)
        val soft = (-x).coerceAtLeast(0f)
        return p.copy(
            pitchSemitones = (p.pitchSemitones + x * 2.2f).coerceIn(-12f, 12f),
            formantShift = (p.formantShift - hard * 0.14f + soft * 0.08f).coerceIn(-0.45f, 0.45f),
            speedFactor = (p.speedFactor * (1f + x * 0.14f)).coerceIn(0.5f, 2.0f),
            brightness = (p.brightness + x * 0.28f).coerceIn(-0.5f, 0.5f),
            roughness = (p.roughness + hard * 0.52f).coerceIn(0f, 1f),
            breathGrain = (p.breathGrain + soft * 0.24f).coerceIn(0f, 1f),
            transientSharpness = (p.transientSharpness * (1f + x * 0.45f)).coerceIn(0.4f, 1.8f),
            subGain = (p.subGain * (1f + hard * 0.35f - soft * 0.25f)).coerceIn(0f, 1.5f),
            subDrive = (p.subDrive + hard * 0.45f).coerceIn(0f, 1f),
            attackScale = (p.attackScale * (1f - hard * 0.30f + soft * 0.35f)).coerceIn(0.3f, 2.5f),
        )
    }
}

/**
 * Pure parametric cross-hybridization & morphing engine between two [SoundRecipe] objects.
 * Outputs a brand-new standalone [SoundRecipe] with zero raw audio samples stored.
 */
object RecipeMorpher {

    fun morph(
        primary: SoundRecipe,
        secondary: SoundRecipe,
        rawMix: Float,
        mode: MorphMode,
    ): SoundRecipe {
        val m = rawMix.coerceIn(0f, 1f)
        if (m <= 0.005f) return primary
        if (m >= 0.995f && mode == MorphMode.BLEND) return secondary

        val a = decodeRaw(primary) ?: return primary
        val b = decodeRaw(secondary) ?: return primary
        val segA = SegmentAnalyzer.detectSegments(primary)

        val numBands = SoundRecipe.NUM_ENV_BANDS
        val numAp = SoundRecipe.NUM_AP_BANDS
        val fc = when (mode) {
            MorphMode.BLEND -> ((primary.frameCount * (1f - m) + secondary.frameCount * m).roundToInt())
                .coerceIn(8, SoundRecipe.MAX_FRAMES)
            MorphMode.CROSS_ATTACK -> primary.frameCount.coerceIn(8, SoundRecipe.MAX_FRAMES)
            MorphMode.VOCODER_X -> primary.frameCount.coerceIn(8, SoundRecipe.MAX_FRAMES)
        }
        val durationMs = when (mode) {
            MorphMode.BLEND -> ((primary.durationMs * (1f - m) + secondary.durationMs * m).roundToInt())
                .coerceIn(SoundRecipe.MIN_DURATION_MS, SoundRecipe.MAX_DURATION_MS)
            MorphMode.CROSS_ATTACK, MorphMode.VOCODER_X -> primary.durationMs
        }
        val sr = SoundRecipe.ANALYSIS_SAMPLE_RATE
        val hop = ((durationMs.toLong() * sr) / (1000L * fc)).toInt().coerceIn(64, 1024)

        val rmsBytes = ByteArray(fc)
        val f0Bytes = ByteArray(fc * 2)
        val vocBytes = ByteArray(fc)
        val impBytes = ByteArray(fc)
        val apBytes = ByteArray(fc * numAp)
        val envBytes = ByteArray(fc * numBands)
        val subBytes = ByteArray(fc * SoundRecipe.SUB_ENV_STEPS)
        val dnaList = mutableListOf<DnaFramePreview>()
        val dnaStride = max(1, fc / 56)

        val bandCenters = primary.bandCentersHz.toFloatArray()
        val melCenters = if (bandCenters.size == numBands) bandCenters else DspMath.buildMelBandCenters(numBands, 40f, sr * 0.485f)
        val pitchHelper = PitchAndFormant(sr)
        val tmpEnv = FloatArray(numBands)

        for (f in 0 until fc) {
            val u = f.toFloat() / max(1, fc - 1)
            val wB = when (mode) {
                MorphMode.BLEND -> m
                MorphMode.CROSS_ATTACK -> {
                    // Use recipe B strongly for the attack window, smoothly crossfade back to A for body/tail
                    val edge = segA.attackEndNorm.coerceIn(0.14f, 0.36f)
                    val fade = ((edge + 0.14f - u) / 0.16f).coerceIn(0f, 1f)
                    (fade * (0.35f + m * 0.65f)).coerceIn(0f, 1f)
                }
                MorphMode.VOCODER_X -> 0f // Rhythm/energy/pitch come from A; spectrum comes from B!
            }
            val wSpecB = if (mode == MorphMode.VOCODER_X) m else wB

            val rmsDb = lerp(sample1D(a.rmsDb, u), sample1D(b.rmsDb, u), wB)
            rmsBytes[f] = quantizeU8(rmsDb, SoundRecipe.RMS_DB_FLOOR, 0f)

            val vocA = sample1D(a.voicing, u)
            val vocB = sample1D(b.voicing, u)
            val voc = lerp(vocA, vocB, wB)
            vocBytes[f] = quantizeU8(voc, 0f, 1f)

            val f0A = sample1D(a.f0, u)
            val f0B = sample1D(b.f0, u)
            val f0 = when {
                f0A > 40f && f0B > 40f -> lerp(f0A, f0B, wB)
                f0A > 40f && wB < 0.72f -> f0A
                f0B > 40f && wB >= 0.28f -> f0B
                else -> 0f
            }
            val encF0 = (f0 * 10f).roundToInt().coerceIn(0, 30000)
            f0Bytes[f * 2] = ((encF0 ushr 8) and 0xFF).toByte()
            f0Bytes[f * 2 + 1] = (encF0 and 0xFF).toByte()

            val imp = lerp(sample1D(a.imp, u), sample1D(b.imp, u), wSpecB)
            impBytes[f] = quantizeU8(imp, 0f, 1f)

            for (k in 0 until numAp) {
                val apVal = lerp(sample2D(a.ap, a.fc, numAp, u, k), sample2D(b.ap, b.fc, numAp, u, k), wB)
                apBytes[f * numAp + k] = quantizeU8(apVal, 0f, 1f)
            }

            var maxEnv = -120f
            for (k in 0 until numBands) {
                val e = lerp(sample2D(a.envDb, a.fc, numBands, u, k), sample2D(b.envDb, b.fc, numBands, u, k), wSpecB)
                tmpEnv[k] = e
                if (e > maxEnv) maxEnv = e
            }
            for (k in 0 until numBands) {
                val normDb = (tmpEnv[k] - maxEnv).coerceIn(SoundRecipe.ENV_REL_DB_FLOOR, 0f)
                tmpEnv[k] = normDb
                envBytes[f * numBands + k] = quantizeU8(normDb, SoundRecipe.ENV_REL_DB_FLOOR, 0f)
            }

            for (s in 0 until SoundRecipe.SUB_ENV_STEPS) {
                val se = lerp(
                    sample2D(a.subEnv, a.fc, SoundRecipe.SUB_ENV_STEPS, u, s),
                    sample2D(b.subEnv, b.fc, SoundRecipe.SUB_ENV_STEPS, u, s),
                    wB,
                )
                subBytes[f * SoundRecipe.SUB_ENV_STEPS + s] = quantizeU8(se, 0f, SoundRecipe.SUB_ENV_MAX_RATIO)
            }

            if (f % dnaStride == 0 || f == fc - 1) {
                val (f1, f2, f3) = pitchHelper.readTopThreeFormants(melCenters, tmpEnv)
                val linE = if (rmsDb <= SoundRecipe.RMS_DB_FLOOR + 0.5f) 0f else DspMath.dbToAmp(rmsDb)
                dnaList.add(
                    DnaFramePreview(
                        timeNorm = DspMath.round3(u),
                        energy = DspMath.round3(linE),
                        f0Hz = DspMath.round1(f0),
                        voiced = DspMath.round2(voc),
                        f1Hz = f1,
                        f2Hz = f2,
                        f3Hz = f3,
                    )
                )
            }
        }

        val maxE = dnaList.maxOfOrNull { it.energy }?.coerceAtLeast(1e-5f) ?: 1f
        val normDna = dnaList.map { it.copy(energy = DspMath.round3(it.energy / maxE)) }

        // Combine sparse narrow-band partial tracks cleanly with amplitude scaling
        val tracks = mutableListOf<PartialTrack>()
        val scaleA = when (mode) {
            MorphMode.VOCODER_X -> 1f - m * 0.7f
            else -> 1f - m
        }
        val scaleB = when (mode) {
            MorphMode.CROSS_ATTACK -> m
            else -> m
        }
        if (scaleA > 0.08f) {
            primary.partialTracks.forEach { t ->
                val sf = ((t.startFrame.toFloat() / max(1, primary.frameCount - 1)) * (fc - 1)).roundToInt().coerceIn(0, fc - 2)
                val len = min(t.amps.size, fc - sf)
                if (len >= 2) {
                    tracks.add(PartialTrack(sf, t.freqsHz.take(len), t.amps.take(len).map { DspMath.round3(it * scaleA) }))
                }
            }
        }
        if (scaleB > 0.08f) {
            secondary.partialTracks.forEach { t ->
                val sf = ((t.startFrame.toFloat() / max(1, secondary.frameCount - 1)) * (fc - 1)).roundToInt().coerceIn(0, fc - 2)
                val len = min(t.amps.size, fc - sf)
                if (len >= 2) {
                    tracks.add(PartialTrack(sf, t.freqsHz.take(len), t.amps.take(len).map { DspMath.round3(it * scaleB) }))
                }
            }
        }
        val finalTracks = tracks
            .sortedByDescending { tr -> tr.amps.sumOf { (it * it).toDouble() } }
            .take(24)
            .sortedBy { it.startFrame }

        val srcSpec = List(SoundRecipe.NUM_DISPLAY_BANDS) { i ->
            DspMath.round3(
                lerp(
                    primary.sourceBandSpectrum.getOrElse(i) { 0f },
                    secondary.sourceBandSpectrum.getOrElse(i) { 0f },
                    m,
                )
            )
        }
        val thumb = List(48) { i ->
            val u = i / 47f
            DspMath.round3(lerp(sampleList(primary.envelopeThumbnail, u), sampleList(secondary.envelopeThumbnail, u), m))
        }
        val sim = SimilarityReport(
            overallPercent = lerp(primary.similarity.overallPercent.toFloat(), secondary.similarity.overallPercent.toFloat(), m).roundToInt(),
            envelopePercent = lerp(primary.similarity.envelopePercent.toFloat(), secondary.similarity.envelopePercent.toFloat(), m).roundToInt(),
            spectrumPercent = lerp(primary.similarity.spectrumPercent.toFloat(), secondary.similarity.spectrumPercent.toFloat(), m).roundToInt(),
            pitchPercent = lerp(primary.similarity.pitchPercent.toFloat(), secondary.similarity.pitchPercent.toFloat(), m).roundToInt(),
        )
        return SoundRecipe(
            category = SoundCategory.HYBRID.name,
            durationMs = durationMs,
            analysisSampleRate = sr,
            hopSamples = hop,
            frameCount = fc,
            bandCentersHz = melCenters.map { DspMath.round1(it) },
            voicedRatio = DspMath.round3(lerp(primary.voicedRatio, secondary.voicedRatio, if (mode == MorphMode.VOCODER_X) 0f else m)),
            medianF0Hz = DspMath.round1(
                when {
                    primary.medianF0Hz > 40f && secondary.medianF0Hz > 40f ->
                        lerp(primary.medianF0Hz, secondary.medianF0Hz, if (mode == MorphMode.VOCODER_X) 0f else m)
                    primary.medianF0Hz > 40f -> primary.medianF0Hz
                    else -> secondary.medianF0Hz
                }
            ),
            f0Jitter = DspMath.round3(lerp(primary.f0Jitter, secondary.f0Jitter, m)),
            spectralCentroidHz = DspMath.round1(lerp(primary.spectralCentroidHz, secondary.spectralCentroidHz, m)),
            crackleDensity = DspMath.round3(lerp(primary.crackleDensity, secondary.crackleDensity, m)),
            transientCount = max(primary.transientCount, secondary.transientCount),
            frameRmsDbB64 = CompactBase64.encode(rmsBytes),
            f0TenthsHzB64 = CompactBase64.encode(f0Bytes),
            voicingB64 = CompactBase64.encode(vocBytes),
            impulsivenessB64 = CompactBase64.encode(impBytes),
            aperiodicityB64 = CompactBase64.encode(apBytes),
            spectralEnvB64 = CompactBase64.encode(envBytes),
            subEnvB64 = CompactBase64.encode(subBytes),
            partialTracks = finalTracks,
            baseMix = LayerMix(
                vocal = DspMath.round3(lerp(primary.baseMix.vocal, secondary.baseMix.vocal, m)),
                transients = DspMath.round3(lerp(primary.baseMix.transients, secondary.baseMix.transients, m)),
                noise = DspMath.round3(lerp(primary.baseMix.noise, secondary.baseMix.noise, m)),
                modal = DspMath.round3(lerp(primary.baseMix.modal, secondary.baseMix.modal, m)),
                sub = DspMath.round3(lerp(primary.baseMix.sub, secondary.baseMix.sub, m)),
            ),
            similarity = sim,
            sourceBandSpectrum = srcSpec,
            envelopeThumbnail = thumb,
            dnaFrames = normDna,
        )
    }

    private class RawCurves(
        val fc: Int,
        val rmsDb: FloatArray,
        val f0: FloatArray,
        val voicing: FloatArray,
        val imp: FloatArray,
        val ap: FloatArray,
        val envDb: FloatArray,
        val subEnv: FloatArray,
    )

    private fun decodeRaw(r: SoundRecipe): RawCurves? {
        val fc = r.frameCount
        val rmsB = CompactBase64.decode(r.frameRmsDbB64) ?: return null
        val f0B = CompactBase64.decode(r.f0TenthsHzB64) ?: return null
        val vocB = CompactBase64.decode(r.voicingB64) ?: return null
        val impB = CompactBase64.decode(r.impulsivenessB64) ?: return null
        val apB = CompactBase64.decode(r.aperiodicityB64) ?: return null
        val envB = CompactBase64.decode(r.spectralEnvB64) ?: return null
        val subB = CompactBase64.decode(r.subEnvB64) ?: return null
        if (rmsB.size < fc || f0B.size < fc * 2 || vocB.size < fc || impB.size < fc) return null
        if (apB.size < fc * r.numApBands || envB.size < fc * r.numBands || subB.size < fc * SoundRecipe.SUB_ENV_STEPS) return null

        val f0 = FloatArray(fc) { i ->
            val hi = f0B[i * 2].toInt() and 0xFF
            val lo = f0B[i * 2 + 1].toInt() and 0xFF
            ((hi shl 8) or lo) / 10f
        }
        return RawCurves(
            fc = fc,
            rmsDb = FloatArray(fc) { dequantizeU8(rmsB[it], SoundRecipe.RMS_DB_FLOOR, 0f) },
            f0 = f0,
            voicing = FloatArray(fc) { dequantizeU8(vocB[it], 0f, 1f) },
            imp = FloatArray(fc) { dequantizeU8(impB[it], 0f, 1f) },
            ap = FloatArray(fc * r.numApBands) { dequantizeU8(apB[it], 0f, 1f) },
            envDb = FloatArray(fc * r.numBands) { dequantizeU8(envB[it], SoundRecipe.ENV_REL_DB_FLOOR, 0f) },
            subEnv = FloatArray(fc * SoundRecipe.SUB_ENV_STEPS) { dequantizeU8(subB[it], 0f, SoundRecipe.SUB_ENV_MAX_RATIO) },
        )
    }

    private fun sample1D(arr: FloatArray, u: Float): Float {
        if (arr.isEmpty()) return 0f
        val pos = u.coerceIn(0f, 1f) * (arr.size - 1)
        val i0 = pos.toInt().coerceIn(0, arr.size - 1)
        val i1 = min(i0 + 1, arr.size - 1)
        return lerp(arr[i0], arr[i1], pos - i0)
    }

    private fun sample2D(arr: FloatArray, rows: Int, cols: Int, u: Float, col: Int): Float {
        val pos = u.coerceIn(0f, 1f) * (rows - 1)
        val i0 = pos.toInt().coerceIn(0, rows - 1)
        val i1 = min(i0 + 1, rows - 1)
        return lerp(arr[i0 * cols + col], arr[i1 * cols + col], pos - i0)
    }

    private fun sampleList(list: List<Float>, u: Float): Float {
        if (list.isEmpty()) return 0f
        val pos = u.coerceIn(0f, 1f) * (list.size - 1)
        val i0 = pos.toInt().coerceIn(0, list.size - 1)
        val i1 = min(i0 + 1, list.size - 1)
        return lerp(list[i0], list[i1], pos - i0)
    }

    private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t
}
