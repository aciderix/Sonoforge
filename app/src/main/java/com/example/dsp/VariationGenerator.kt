package com.example.dsp

import com.example.model.LockableParam
import com.example.model.MutationRanges
import com.example.model.QuickPreset
import com.example.model.VariationParams
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

object VariationGenerator {

    fun generateBatch(
        base: VariationParams,
        count: Int,
        ranges: MutationRanges,
        batchSeed: Long,
    ): List<VariationParams> {
        val rng = SeededRng(batchSeed)
        val safeCount = count.coerceIn(1, 24)
        return List(safeCount) {
            val nextSeed = rng.nextSeed().let { if (it == 0L) 1337L else it }
            val pitch = if (base.isLocked(LockableParam.PITCH)) {
                base.pitchSemitones
            } else {
                (base.pitchSemitones + rng.nextRange(-ranges.pitchSemitones, ranges.pitchSemitones))
                    .coerceIn(-12f, 12f)
            }
            val formantDelta = ranges.formantPercent / 100f
            val formant = if (base.isLocked(LockableParam.FORMANT)) {
                base.formantShift
            } else {
                (base.formantShift + rng.nextRange(-formantDelta, formantDelta))
                    .coerceIn(-0.45f, 0.45f)
            }
            val speedDelta = ranges.speedPercent / 100f
            val speed = if (base.isLocked(LockableParam.SPEED)) {
                base.speedFactor
            } else {
                (base.speedFactor * (1f + rng.nextRange(-speedDelta, speedDelta)))
                    .coerceIn(0.5f, 2.0f)
            }
            val brightDelta = ranges.brightnessPercent / 100f
            val brightness = if (base.isLocked(LockableParam.BRIGHTNESS)) {
                base.brightness
            } else {
                (base.brightness + rng.nextRange(-brightDelta, brightDelta))
                    .coerceIn(-0.5f, 0.5f)
            }
            val roughDelta = ranges.roughnessPercent / 100f
            val roughness = if (base.isLocked(LockableParam.ROUGHNESS)) {
                base.roughness
            } else {
                (base.roughness + rng.nextRange(-roughDelta * 0.4f, roughDelta))
                    .coerceIn(0f, 1f)
            }
            val breath = if (base.isLocked(LockableParam.BREATH_GRAIN)) {
                base.breathGrain
            } else {
                (base.breathGrain + rng.nextRange(-0.06f, 0.10f) * (ranges.brightnessPercent / 20f).coerceIn(0.25f, 1.8f))
                    .coerceIn(0f, 1f)
            }
            val inharm = (base.inharmonicity + rng.nextRange(-0.04f, 0.04f) * (ranges.formantPercent / 15f).coerceIn(0.25f, 1.8f))
                .coerceIn(0.7f, 1.45f)
            val jitter = if (ranges.jitterMs > 0f) rng.nextRange(0f, ranges.jitterMs) else 0f

            // Structural mutations: vary internal envelope, timbre evolution, and pitch contour shape
            val structAmt = (ranges.structurePercent / 100f).coerceIn(0f, 1f)
            val atkScale = if (base.isLocked(LockableParam.SPEED)) {
                base.attackScale
            } else {
                (base.attackScale * (1f + rng.nextRange(-structAmt * 0.45f, structAmt * 0.55f))).coerceIn(0.35f, 2.2f)
            }
            val bdyScale = if (base.isLocked(LockableParam.SPEED)) {
                base.bodyScale
            } else {
                (base.bodyScale * (1f + rng.nextRange(-structAmt * 0.35f, structAmt * 0.45f))).coerceIn(0.4f, 2.4f)
            }
            val tailScale = if (base.isLocked(LockableParam.SPEED)) {
                base.tailScale
            } else {
                (base.tailScale * (1f + rng.nextRange(-structAmt * 0.40f, structAmt * 0.55f))).coerceIn(0.3f, 2.6f)
            }
            val drift = (base.formantDrift + rng.nextRange(0f, structAmt * 0.72f)).coerceIn(0f, 1f)
            val warp = (base.timeWarp + rng.nextRange(0f, structAmt * 0.65f)).coerceIn(0f, 1f)
            val contourChoices = com.example.model.ContourMode.entries
            val nextContour = if (!base.isLocked(LockableParam.PITCH) && structAmt >= 0.30f && rng.nextFloat() < structAmt * 0.85f) {
                contourChoices[(rng.nextLong().ushr(1) % contourChoices.size).toInt()].name
            } else {
                base.contourMode
            }
            val nextContourDepth = if (nextContour != com.example.model.ContourMode.ORIGINAL.name) {
                (base.contourDepth.coerceAtLeast(0.18f) + rng.nextRange(0f, structAmt * 0.65f)).coerceIn(0f, 1f)
            } else {
                base.contourDepth
            }

            base.copy(
                seed = nextSeed,
                pitchSemitones = DspMath.round2(pitch),
                formantShift = DspMath.round3(formant),
                speedFactor = DspMath.round3(speed),
                brightness = DspMath.round3(brightness),
                roughness = DspMath.round3(roughness),
                breathGrain = DspMath.round3(breath),
                inharmonicity = DspMath.round3(inharm),
                timingJitterMs = DspMath.round2(jitter),
                attackScale = DspMath.round2(atkScale),
                bodyScale = DspMath.round2(bdyScale),
                tailScale = DspMath.round2(tailScale),
                formantDrift = DspMath.round2(drift),
                timeWarp = DspMath.round2(warp),
                contourMode = nextContour,
                contourDepth = DspMath.round2(nextContourDepth),
            ).sanitized()
        }
    }

    fun formatDeltaSummary(base: VariationParams, variant: VariationParams): String {
        val parts = mutableListOf<String>()
        val dp = variant.pitchSemitones - base.pitchSemitones
        if (abs(dp) >= 0.15f) {
            parts.add(String.format(Locale.FRANCE, "%+.1f st", dp))
        }
        val df = ((variant.formantShift - base.formantShift) * 100f).roundToInt()
        if (abs(df) >= 2) {
            parts.add(String.format(Locale.FRANCE, "F%+d%%", df))
        }
        val ds = ((variant.speedFactor / base.speedFactor.coerceAtLeast(0.1f) - 1f) * 100f).roundToInt()
        if (abs(ds) >= 2) {
            parts.add(String.format(Locale.FRANCE, "V%+d%%", ds))
        }
        if (parts.isEmpty()) {
            val db = ((variant.brightness - base.brightness) * 100f).roundToInt()
            if (abs(db) >= 2) parts.add(String.format(Locale.FRANCE, "B%+d%%", db))
            else parts.add("Graine #${variant.seed % 10000}")
        }
        return parts.take(2).joinToString(" · ")
    }

    fun applyQuickPreset(current: VariationParams, preset: QuickPreset): VariationParams {
        val locks = current.lockedParams
        val seed = current.seed
        return when (preset) {
            QuickPreset.FAITHFUL -> VariationParams(seed = seed, lockedParams = locks)
            QuickPreset.GIANT -> VariationParams(
                seed = seed,
                pitchSemitones = -7.0f,
                formantShift = -0.32f,
                speedFactor = 0.80f,
                brightness = -0.20f,
                roughness = 0.48f,
                subGain = 1.4f,
                subDrive = 0.45f,
                roomMix = 0.24f,
                lockedParams = locks,
            )
            QuickPreset.CREATURE -> VariationParams(
                seed = seed,
                pitchSemitones = -2.5f,
                formantShift = 0.24f,
                speedFactor = 0.96f,
                brightness = 0.14f,
                roughness = 0.78f,
                breathGrain = 0.30f,
                inflectionScale = 1.4f,
                formantResonance = 1.28f,
                crackleBoost = 0.32f,
                lockedParams = locks,
            )
            QuickPreset.WHISPER -> VariationParams(
                seed = seed,
                pitchSemitones = 0f,
                formantShift = 0.06f,
                speedFactor = 0.94f,
                brightness = 0.22f,
                roughness = 0f,
                breathGrain = 0.98f,
                noiseGain = 1.2f,
                subGain = 0.25f,
                formantResonance = 1.2f,
                roomMix = 0.18f,
                lockedParams = locks,
            )
            QuickPreset.ROBOT -> VariationParams(
                seed = seed,
                pitchSemitones = -1.5f,
                formantShift = -0.02f,
                speedFactor = 1.0f,
                brightness = 0.18f,
                roughness = 0.18f,
                inflectionScale = 0.12f,
                formantResonance = 1.35f,
                fmIndex = 0.72f,
                lockedParams = locks,
            )
            QuickPreset.METALLIC -> VariationParams(
                seed = seed,
                pitchSemitones = 1.5f,
                formantShift = 0.14f,
                brightness = 0.30f,
                modalGain = 1.45f,
                inharmonicity = 1.34f,
                fmIndex = 0.42f,
                transientSharpness = 1.35f,
                roomMix = 0.28f,
                lockedParams = locks,
            )
            QuickPreset.SNAPPY -> VariationParams(
                seed = seed,
                speedFactor = 1.28f,
                brightness = 0.14f,
                transientsGain = 1.45f,
                transientSharpness = 1.65f,
                subGain = 1.2f,
                subDrive = 0.30f,
                roomMix = 0f,
                lockedParams = locks,
            )
            QuickPreset.DISTANT -> VariationParams(
                seed = seed,
                pitchSemitones = 0f,
                formantShift = -0.08f,
                brightness = -0.40f,
                transientsGain = 0.45f,
                transientSharpness = 0.55f,
                roomMix = 0.55f,
                lockedParams = locks,
            )
        }.sanitized()
    }
}
