package com.example.dsp

import com.example.model.CompactBase64
import com.example.model.DetectedEvent
import com.example.model.PartialTrack
import com.example.model.PatternStep
import com.example.model.SequencePreset
import com.example.model.SoundRecipe
import com.example.model.VariationParams
import com.example.model.dequantizeU8
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Detects discrete acoustic events ("atoms", e.g. each "tac" in "tac-tac-tac")
 * purely from a recipe's quantized energy & impulsiveness curves, and slices
 * pure sub-recipes with zero original audio samples involved.
 */
object EventDetector {

    fun detectEvents(recipe: SoundRecipe, maxEvents: Int = 8): List<DetectedEvent> {
        val fc = recipe.frameCount
        if (fc < 6) {
            return listOf(
                DetectedEvent(
                    index = 0,
                    startFrame = 0,
                    endFrame = max(1, fc - 1),
                    startNorm = 0f,
                    endNorm = 1f,
                    peakNorm = 0.5f,
                    durationMs = recipe.durationMs.coerceAtLeast(50),
                )
            )
        }
        val rmsBytes = CompactBase64.decode(recipe.frameRmsDbB64) ?: return fallbackSingle(recipe)
        val n = min(fc, rmsBytes.size)
        val rawAmp = FloatArray(n) { i ->
            val db = dequantizeU8(rmsBytes[i], SoundRecipe.RMS_DB_FLOOR, 0f)
            if (db <= SoundRecipe.RMS_DB_FLOOR + 0.5f) 0f else DspMath.dbToAmp(db)
        }
        // Gentle 3-tap smoothing prevents micro-ripple from falsely splitting a single note
        val amp = FloatArray(n) { i ->
            val a = rawAmp[max(0, i - 1)]
            val b = rawAmp[i]
            val c = rawAmp[min(n - 1, i + 1)]
            (a + 2f * b + c) * 0.25f
        }
        var maxPeak = 0f
        for (v in amp) if (v > maxPeak) maxPeak = v
        if (maxPeak < 1e-5f) return fallbackSingle(recipe)

        val hopMs = (recipe.hopSamples * 1000f) / recipe.analysisSampleRate.coerceAtLeast(16000)
        val minPeakGapFrames = max(3, (48f / hopMs.coerceAtLeast(2f)).roundToInt())
        val activeThresh = maxPeak * 0.14f
        val peakThresh = maxPeak * 0.26f

        // Find salient local energy peaks separated by genuine valleys
        data class PeakInfo(val idx: Int, val value: Float)
        val candidatePeaks = mutableListOf<PeakInfo>()
        for (i in 0 until n) {
            val v = amp[i]
            if (v < peakThresh) continue
            val left = if (i == 0) 0f else amp[i - 1]
            val right = if (i == n - 1) 0f else amp[i + 1]
            if (v >= left && v >= right) {
                val last = candidatePeaks.lastOrNull()
                if (last == null) {
                    candidatePeaks.add(PeakInfo(i, v))
                } else {
                    var valley = min(last.value, v)
                    for (k in last.idx..i) if (amp[k] < valley) valley = amp[k]
                    val deepDip = valley < min(last.value, v) * 0.52f || valley < activeThresh
                    if (i - last.idx >= minPeakGapFrames && deepDip) {
                        candidatePeaks.add(PeakInfo(i, v))
                    } else if (v > last.value) {
                        candidatePeaks[candidatePeaks.lastIndex] = PeakInfo(i, v)
                    }
                }
            }
        }

        if (candidatePeaks.size <= 1) {
            // Trim outer dead silence for clean single-atom re-triggering
            var firstActive = 0
            while (firstActive < n - 4 && amp[firstActive] < activeThresh * 0.55f) firstActive++
            var lastActive = n - 1
            while (lastActive > firstActive + 3 && amp[lastActive] < activeThresh * 0.40f) lastActive--
            val sf = max(0, firstActive - 1)
            val ef = min(n - 1, lastActive + 1)
            val durMs = ((ef - sf + 1) * hopMs).roundToInt().coerceAtLeast(50)
            return listOf(
                DetectedEvent(
                    index = 0,
                    startFrame = sf,
                    endFrame = ef,
                    startNorm = sf.toFloat() / max(1, n - 1),
                    endNorm = ef.toFloat() / max(1, n - 1),
                    peakNorm = (candidatePeaks.firstOrNull()?.idx ?: (sf + ef) / 2).toFloat() / max(1, n - 1),
                    durationMs = durMs,
                )
            )
        }

        // Keep top maxEvents strongest peaks, restored in chronological order
        val selected = candidatePeaks
            .sortedByDescending { it.value }
            .take(maxEvents.coerceIn(1, 12))
            .sortedBy { it.idx }

        // Split boundaries at the deepest valley between consecutive peaks, then trim outer silence
        val boundaries = IntArray(selected.size + 1)
        var startEdge = 0
        while (startEdge < selected.first().idx && amp[startEdge] < activeThresh * 0.5f) startEdge++
        boundaries[0] = max(0, startEdge - 1)

        var endEdge = n - 1
        while (endEdge > selected.last().idx && amp[endEdge] < activeThresh * 0.35f) endEdge--
        boundaries[selected.size] = min(n - 1, endEdge + 1)

        for (i in 0 until selected.size - 1) {
            val a = selected[i].idx
            val b = selected[i + 1].idx
            var minIdx = (a + b) / 2
            var minVal = Float.MAX_VALUE
            for (k in a..b) {
                if (amp[k] < minVal) {
                    minVal = amp[k]
                    minIdx = k
                }
            }
            boundaries[i + 1] = minIdx
        }

        val events = mutableListOf<DetectedEvent>()
        for (i in selected.indices) {
            var sf = boundaries[i]
            var ef = boundaries[i + 1]
            // Trim dead air right inside each cell so hits snap tightly when re-sequenced
            while (sf < selected[i].idx - 1 && amp[sf] < activeThresh * 0.45f) sf++
            while (ef > selected[i].idx + 1 && amp[ef] < activeThresh * 0.32f) ef--
            if (ef - sf < 3) {
                sf = max(0, selected[i].idx - 2)
                ef = min(n - 1, selected[i].idx + 2)
            }
            if (ef <= sf) ef = min(n - 1, sf + 1)
            val durMs = ((ef - sf + 1) * hopMs).roundToInt().coerceAtLeast(35)
            events.add(
                DetectedEvent(
                    index = events.size,
                    startFrame = sf,
                    endFrame = ef,
                    startNorm = DspMath.round3(sf.toFloat() / max(1, n - 1)),
                    endNorm = DspMath.round3(ef.toFloat() / max(1, n - 1)),
                    peakNorm = DspMath.round3(selected[i].idx.toFloat() / max(1, n - 1)),
                    durationMs = durMs,
                )
            )
        }
        return events.ifEmpty { fallbackSingle(recipe) }
    }

    /** Extracts a pure sub-recipe for one detected event (optionally time-reversed). */
    fun sliceRecipe(recipe: SoundRecipe, event: DetectedEvent, reverse: Boolean = false): SoundRecipe {
        val fc = recipe.frameCount
        val sf = event.startFrame.coerceIn(0, max(0, fc - 2))
        val ef = event.endFrame.coerceIn(sf + 1, fc - 1)
        val newFc = (ef - sf + 1).coerceAtLeast(2)

        val rmsSrc = CompactBase64.decode(recipe.frameRmsDbB64) ?: return recipe
        val f0Src = CompactBase64.decode(recipe.f0TenthsHzB64) ?: return recipe
        val vocSrc = CompactBase64.decode(recipe.voicingB64) ?: return recipe
        val impSrc = CompactBase64.decode(recipe.impulsivenessB64) ?: return recipe
        val apSrc = CompactBase64.decode(recipe.aperiodicityB64) ?: return recipe
        val envSrc = CompactBase64.decode(recipe.spectralEnvB64) ?: return recipe
        val subSrc = CompactBase64.decode(recipe.subEnvB64) ?: return recipe

        val nb = recipe.numBands
        val na = recipe.numApBands
        val ns = SoundRecipe.SUB_ENV_STEPS

        val rmsDst = ByteArray(newFc)
        val f0Dst = ByteArray(newFc * 2)
        val vocDst = ByteArray(newFc)
        val impDst = ByteArray(newFc)
        val apDst = ByteArray(newFc * na)
        val envDst = ByteArray(newFc * nb)
        val subDst = ByteArray(newFc * ns)

        var voicedFrames = 0
        for (i in 0 until newFc) {
            val srcF = if (reverse) ef - i else sf + i
            rmsDst[i] = rmsSrc[srcF]
            f0Dst[i * 2] = f0Src[srcF * 2]
            f0Dst[i * 2 + 1] = f0Src[srcF * 2 + 1]
            vocDst[i] = vocSrc[srcF]
            impDst[i] = impSrc[srcF]
            if (dequantizeU8(vocSrc[srcF], 0f, 1f) >= 0.45f) voicedFrames++

            System.arraycopy(apSrc, srcF * na, apDst, i * na, na)
            System.arraycopy(envSrc, srcF * nb, envDst, i * nb, nb)
            for (s in 0 until ns) {
                val srcS = if (reverse) (ns - 1 - s) else s
                subDst[i * ns + s] = subSrc[srcF * ns + srcS]
            }
        }

        val slicedPartials = mutableListOf<PartialTrack>()
        for (t in recipe.partialTracks) {
            val tEnd = t.startFrame + min(t.freqsHz.size, t.amps.size) - 1
            val oStart = max(sf, t.startFrame)
            val oEnd = min(ef, tEnd)
            val oLen = oEnd - oStart + 1
            if (oLen < 2) continue
            val localOffset = oStart - t.startFrame
            val freqs = t.freqsHz.subList(localOffset, localOffset + oLen)
            val amps = t.amps.subList(localOffset, localOffset + oLen)
            if (reverse) {
                val newStart = (ef - oEnd).coerceIn(0, newFc - 2)
                slicedPartials.add(PartialTrack(newStart, freqs.asReversed(), amps.asReversed()))
            } else {
                val newStart = (oStart - sf).coerceIn(0, newFc - 2)
                slicedPartials.add(PartialTrack(newStart, freqs.toList(), amps.toList()))
            }
        }

        val durMs = ((newFc.toLong() * recipe.hopSamples * 1000L) / recipe.analysisSampleRate.coerceAtLeast(16000))
            .toInt()
            .coerceIn(SoundRecipe.MIN_DURATION_MS, SoundRecipe.MAX_DURATION_MS)

        return recipe.copy(
            durationMs = durMs,
            frameCount = newFc,
            voicedRatio = DspMath.round3(voicedFrames.toFloat() / newFc),
            frameRmsDbB64 = CompactBase64.encode(rmsDst),
            f0TenthsHzB64 = CompactBase64.encode(f0Dst),
            voicingB64 = CompactBase64.encode(vocDst),
            impulsivenessB64 = CompactBase64.encode(impDst),
            aperiodicityB64 = CompactBase64.encode(apDst),
            spectralEnvB64 = CompactBase64.encode(envDst),
            subEnvB64 = CompactBase64.encode(subDst),
            partialTracks = slicedPartials,
        )
    }

    /** Fast duration estimate for the Studio readout without running full synthesis. */
    fun estimatePatternDurationSec(
        recipe: SoundRecipe,
        events: List<DetectedEvent>,
        params: VariationParams,
    ): Float {
        if (!params.patternEnabled || params.patternSteps.isEmpty()) return recipe.durationSec
        val safeEvents = if (events.isEmpty()) fallbackSingle(recipe) else events
        val medianMs = safeEvents.map { it.durationMs }.sorted()[safeEvents.size / 2].toFloat()
        val resolved = SegmentAnalyzer.resolveGameDriver(params)
        val speed = resolved.speedFactor.coerceIn(0.5f, 2.0f)
        var totalMs = 0f
        for (i in params.patternSteps.indices) {
            val st = params.patternSteps[i]
            val durMs = if (st.isRest) {
                medianMs * 0.55f * st.stepDurationScale
            } else {
                safeEvents[st.eventIndex % safeEvents.size].durationMs * st.stepDurationScale / speed
            }
            val gapMs = if (i < params.patternSteps.lastIndex) params.patternGapMs * st.gapAfterScale else 0f
            totalMs += durMs + gapMs
        }
        return (totalMs / 1000f).coerceIn(0.05f, 16f)
    }

    private fun fallbackSingle(recipe: SoundRecipe): List<DetectedEvent> = listOf(
        DetectedEvent(
            index = 0,
            startFrame = 0,
            endFrame = max(1, recipe.frameCount - 1),
            startNorm = 0f,
            endNorm = 1f,
            peakNorm = 0.5f,
            durationMs = recipe.durationMs.coerceAtLeast(50),
        )
    )
}

/**
 * Re-sequences detected acoustic atoms into brand-new rhythmic/melodic motifs
 * (e.g. "tac-tac-tac" -> "tic-tac tic-tac tac-tic") entirely procedurally.
 */
object EventSequencer {

    fun buildPresetSteps(preset: SequencePreset, eventCount: Int, seed: Long): List<PatternStep> {
        val ec = eventCount.coerceAtLeast(1)
        val rng = SeededRng(seed xor 0x51F2A7C1L)
        fun ev(i: Int) = i % ec
        return when (preset) {
            // Classic "tic-tac · tic-tac · tac-tic" with crisp pitch/brightness contrast and paired pauses
            SequencePreset.TIC_TAC -> listOf(
                PatternStep(eventIndex = ev(0), pitchSemitones = 5.0f, brightness = 0.24f, gain = 1.0f, gapAfterScale = 0.45f),
                PatternStep(eventIndex = ev(1), pitchSemitones = -1.5f, brightness = -0.10f, gain = 0.85f, gapAfterScale = 2.0f),
                PatternStep(eventIndex = ev(0), pitchSemitones = 5.0f, brightness = 0.24f, gain = 1.0f, gapAfterScale = 0.45f),
                PatternStep(eventIndex = ev(2), pitchSemitones = -1.5f, brightness = -0.10f, gain = 0.85f, gapAfterScale = 2.0f),
                PatternStep(eventIndex = ev(1), pitchSemitones = -1.5f, brightness = -0.10f, gain = 0.90f, gapAfterScale = 0.45f),
                PatternStep(eventIndex = ev(0), pitchSemitones = 6.0f, brightness = 0.28f, gain = 1.15f, gapAfterScale = 1.0f),
            )
            // "tac-tac · tac-TIC"
            SequencePreset.DOUBLE -> listOf(
                PatternStep(eventIndex = ev(0), pitchSemitones = 0f, brightness = 0f, gain = 0.95f, gapAfterScale = 0.5f),
                PatternStep(eventIndex = ev(1), pitchSemitones = -1.0f, brightness = -0.05f, gain = 0.85f, gapAfterScale = 1.8f),
                PatternStep(eventIndex = ev(0), pitchSemitones = 0.5f, brightness = 0.05f, gain = 0.95f, gapAfterScale = 0.5f),
                PatternStep(eventIndex = ev(2), pitchSemitones = 7.0f, brightness = 0.30f, gain = 1.2f, gapAfterScale = 1.0f),
            )
            // Horse/creature gallop: "ta-da-DUM · ta-da-DUM"
            SequencePreset.GALLOP -> listOf(
                PatternStep(eventIndex = ev(0), pitchSemitones = 2.0f, gain = 0.72f, stepDurationScale = 0.8f, gapAfterScale = 0.30f),
                PatternStep(eventIndex = ev(1), pitchSemitones = 4.0f, gain = 0.85f, stepDurationScale = 0.8f, gapAfterScale = 0.30f),
                PatternStep(eventIndex = ev(2), pitchSemitones = -3.0f, brightness = -0.16f, gain = 1.20f, stepDurationScale = 1.1f, gapAfterScale = 1.8f),
                PatternStep(eventIndex = ev(0), pitchSemitones = 2.0f, gain = 0.72f, stepDurationScale = 0.8f, gapAfterScale = 0.30f),
                PatternStep(eventIndex = ev(1), pitchSemitones = 4.0f, gain = 0.85f, stepDurationScale = 0.8f, gapAfterScale = 0.30f),
                PatternStep(eventIndex = ev(2), pitchSemitones = -4.0f, brightness = -0.20f, gain = 1.25f, stepDurationScale = 1.15f, gapAfterScale = 1.0f),
            )
            // Accelerating stutter "ti-ti-ti-TAC"
            SequencePreset.STUTTER -> listOf(
                PatternStep(eventIndex = ev(0), pitchSemitones = 4.0f, brightness = 0.2f, gain = 0.70f, stepDurationScale = 0.6f, gapAfterScale = 0.8f),
                PatternStep(eventIndex = ev(0), pitchSemitones = 5.0f, brightness = 0.22f, gain = 0.82f, stepDurationScale = 0.55f, gapAfterScale = 0.5f),
                PatternStep(eventIndex = ev(0), pitchSemitones = 6.0f, brightness = 0.26f, gain = 0.94f, stepDurationScale = 0.5f, gapAfterScale = 0.25f),
                PatternStep(eventIndex = ev(1), pitchSemitones = -2.0f, brightness = -0.12f, gain = 1.25f, stepDurationScale = 1.25f, gapAfterScale = 1.0f),
            )
            // Mirror: reverse atom order with reverse-envelope sweep on middle step
            SequencePreset.MIRROR -> List(min(6, max(4, ec * 2))) { i ->
                val src = (ec - 1) - (i % ec)
                val rise = if (i % 2 == 0) 3.5f else -2.5f
                PatternStep(
                    eventIndex = src.coerceAtLeast(0),
                    pitchSemitones = rise,
                    brightness = if (i % 2 == 0) 0.16f else -0.08f,
                    gain = if (i == 0) 1.1f else 0.92f,
                    reverse = i == 2,
                    gapAfterScale = if (i % 2 == 1) 1.6f else 0.55f,
                )
            }
            // Creature / Alien language: organic chain of varied vocal syllables & short pauses
            SequencePreset.SYLLABLES -> List(7) { i ->
                val isPause = i == 2 || i == 5
                PatternStep(
                    eventIndex = (rng.nextLong().ushr(1) % ec).toInt(),
                    pitchSemitones = DspMath.round1(rng.nextRange(-4.5f, 5.5f)),
                    brightness = DspMath.round2(rng.nextRange(-0.18f, 0.25f)),
                    gain = DspMath.round2(rng.nextRange(0.70f, 1.18f)),
                    stepDurationScale = DspMath.round2(rng.nextRange(0.65f, 1.25f)),
                    gapAfterScale = if (isPause) 2.3f else DspMath.round2(rng.nextRange(0.28f, 0.72f)),
                    probability = if (i == 0) 1f else 0.90f,
                    reverse = false,
                    isRest = false,
                )
            }
            // Seed-randomized procedural motif
            SequencePreset.CHAOS -> List(6) { i ->
                val rest = i in 1..4 && rng.nextFloat() < 0.18f
                PatternStep(
                    eventIndex = (rng.nextLong().ushr(1) % ec).toInt(),
                    pitchSemitones = DspMath.round1(rng.nextRange(-6f, 8f)),
                    brightness = DspMath.round2(rng.nextRange(-0.25f, 0.35f)),
                    gain = DspMath.round2(rng.nextRange(0.55f, 1.25f)),
                    stepDurationScale = DspMath.round2(rng.nextRange(0.65f, 1.35f)),
                    gapAfterScale = DspMath.round2(rng.nextRange(0.35f, 1.85f)),
                    probability = if (i == 0) 1f else DspMath.round2(rng.nextRange(0.75f, 1f)),
                    reverse = rng.nextFloat() < 0.28f,
                    isRest = rest,
                )
            }
        }
    }

    internal fun synthesizePattern(
        synth: SoundSynthesizer,
        recipe: SoundRecipe,
        rawParams: VariationParams,
        sr: Int,
    ): FloatArray {
        val params = SegmentAnalyzer.resolveGameDriver(rawParams)
        val steps = params.patternSteps.take(16)
        if (steps.isEmpty()) {
            return synth.synthesizeInternal(recipe, rawParams.copy(patternEnabled = false), sr)
        }
        val events = EventDetector.detectEvents(recipe)
        val medianDurMs = events.map { it.durationMs }.sorted()[events.size / 2].toFloat()
        val maxTotalSamples = sr * 16
        val baseGapSamples = ((params.patternGapMs.coerceIn(0f, 400f) / 1000f) * sr).toInt()
        val swing = params.patternSwing.coerceIn(0f, 0.7f)
        val randomize = params.patternRandomize.coerceIn(0f, 1f)

        data class PlacedStep(val startSample: Int, val pcm: FloatArray)
        val placed = mutableListOf<PlacedStep>()
        var cursor = 0
        val masterRng = SeededRng(params.seed xor 0x3197A42DL)

        for (i in steps.indices) {
            if (cursor >= maxTotalSamples) break
            val step = steps[i].sanitized()
            val stepRng = SeededRng(masterRng.nextSeed() xor (i.toLong() * 0x9E3779B97F4A7C15UL.toLong()))

            val skipForProb = step.probability < 0.999f && stepRng.nextFloat() > step.probability
            val swingExtra = if (i % 2 == 1 && swing > 0.01f) {
                (baseGapSamples * swing * 0.85f).toInt()
            } else {
                0
            }
            val gapJitter = if (randomize > 0.02f) {
                (baseGapSamples * stepRng.nextRange(-0.35f, 0.45f) * randomize).toInt()
            } else {
                0
            }
            val stepGap = max(0, (baseGapSamples * step.gapAfterScale).toInt() + swingExtra + gapJitter)

            if (step.isRest || skipForProb) {
                val restLen = ((medianDurMs * 0.55f * step.stepDurationScale / 1000f) * sr).toInt()
                cursor += restLen + stepGap
                continue
            }

            // Optional seed-driven event swap so repeated plays feel alive
            val chosenEventIdx = if (events.size > 1 && randomize > 0.35f && stepRng.nextFloat() < (randomize - 0.3f) * 0.85f) {
                (stepRng.nextLong().ushr(1) % events.size).toInt()
            } else {
                step.eventIndex % events.size
            }
            val event = events[chosenEventIdx]
            val reverseStep = if (randomize > 0.65f && stepRng.nextFloat() < (randomize - 0.6f) * 0.45f) !step.reverse else step.reverse
            val subRecipe = EventDetector.sliceRecipe(recipe, event, reverse = reverseStep)

            val pitchJitter = if (randomize > 0.02f) stepRng.nextRange(-3.2f, 3.2f) * randomize else 0f
            val brightJitter = if (randomize > 0.02f) stepRng.nextRange(-0.18f, 0.18f) * randomize else 0f
            val gainJitter = if (randomize > 0.02f) 1f + stepRng.nextRange(-0.22f, 0.22f) * randomize else 1f
            val stepPitch = (params.pitchSemitones + step.pitchSemitones + pitchJitter).coerceIn(-12f, 12f)
            // Shift formants slightly with step pitch so "tac" -> "tic" sounds naturally smaller and crisper
            val stepFormant = (params.formantShift + step.pitchSemitones * 0.022f).coerceIn(-0.45f, 0.45f)
            val stepBright = (params.brightness + step.brightness + brightJitter).coerceIn(-0.5f, 0.5f)
            val stepSpeed = (params.speedFactor / step.stepDurationScale.coerceIn(0.45f, 2.0f)).coerceIn(0.5f, 2.0f)

            val stepParams = params.copy(
                seed = stepRng.nextSeed().coerceAtLeast(100L),
                pitchSemitones = stepPitch,
                formantShift = stepFormant,
                brightness = stepBright,
                speedFactor = stepSpeed,
                roomMix = 0f,           // Apply global room reverb once after assembly
                loopBodyCount = 1,      // Sequencer handles rhythmic repetition
                attackScale = 1f,
                bodyScale = 1f,
                tailScale = 1f,
                timeWarp = 0f,
                useGameDriver = false,  // Already resolved into `params`
                patternEnabled = false, // Guard against recursion
                cloudEnabled = false,
                rpmEnabled = false,
                dopplerEnabled = false,
                hordeCount = 1,
                spacePreset = com.example.model.AcousticSpace.NONE.name,
                distanceMeters = 0f,
                occlusion = 0f,
            )

            val rawStepPcm = synth.synthesizeInternal(subRecipe, stepParams, sr)
            val stepGain = (step.gain * gainJitter).coerceIn(0.15f, 1.5f)
            val fadeSamples = min(rawStepPcm.size / 6, (sr * 0.003f).toInt()).coerceAtLeast(1)
            for (n in rawStepPcm.indices) {
                var g = stepGain
                if (n < fadeSamples) g *= n.toFloat() / fadeSamples
                else if (n >= rawStepPcm.size - fadeSamples) g *= (rawStepPcm.size - 1 - n).toFloat() / fadeSamples
                rawStepPcm[n] *= g
            }
            placed.add(PlacedStep(cursor, rawStepPcm))
            cursor += rawStepPcm.size + (if (i < steps.lastIndex) stepGap else 0)
        }

        if (placed.isEmpty()) return FloatArray(sr / 10)
        val tailSamples = if (params.roomMix > 0.015f) ((0.22f + params.roomMix * 0.65f) * sr).toInt() else 0
        val totalLen = min(maxTotalSamples, max(sr / 20, placed.maxOf { it.startSample + it.pcm.size } + tailSamples))
        val mix = FloatArray(totalLen)
        for (p in placed) {
            val copyLen = min(p.pcm.size, totalLen - p.startSample)
            for (n in 0 until copyLen) {
                mix[p.startSample + n] += p.pcm[n]
            }
        }

        // Single global reverb pass + soft safety limiter so accents never clip
        val useReverb = params.roomMix > 0.015f
        val reverb = if (useReverb) DampedMicroReverb(sr, params.roomMix) else null
        var peak = 0f
        for (i in mix.indices) {
            var x = mix[i]
            if (!x.isFinite()) x = 0f
            if (reverb != null) {
                val wet = reverb.process(x)
                x = x * (1f - params.roomMix * 0.45f) + wet * params.roomMix * 0.85f
            }
            mix[i] = x
            val a = abs(x)
            if (a > peak) peak = a
        }
        val normScale = if (peak > 0.96f) 0.96f / peak else 1f
        for (i in mix.indices) {
            mix[i] = DspMath.softLimit(mix[i] * normScale, knee = 0.86f, ceiling = 0.98f)
        }
        return mix
    }
}
