package com.example.model

import com.squareup.moshi.JsonClass
import kotlin.math.roundToInt

enum class SoundCategory {
    VOICE,
    IMPACT,
    METAL,
    FOLEY,
    SYNTH,
    HYBRID,
    ;

    companion object {
        fun fromString(raw: String): SoundCategory =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: HYBRID
    }
}

/** Sparse tracked narrow-band sinusoidal peak (emitted only when genuinely >11 dB sharp). */
@JsonClass(generateAdapter = true)
data class PartialTrack(
    val startFrame: Int,
    val freqsHz: List<Float>,
    val amps: List<Float>,
)

/** Compact preview frame used solely to render the DNA formant & pitch trajectory chart. */
@JsonClass(generateAdapter = true)
data class DnaFramePreview(
    val timeNorm: Float,
    val energy: Float,
    val f0Hz: Float,
    val voiced: Float,
    val f1Hz: Float,
    val f2Hz: Float,
    val f3Hz: Float,
)

/** Measured average energy share (0..1) of each procedural component for UI meters. */
@JsonClass(generateAdapter = true)
data class LayerMix(
    val vocal: Float,
    val transients: Float,
    val noise: Float,
    val modal: Float,
    val sub: Float,
)

@JsonClass(generateAdapter = true)
data class SimilarityReport(
    val overallPercent: Int,
    val envelopePercent: Int,
    val spectrumPercent: Int,
    val pitchPercent: Int,
)

/**
 * Purely parametric procedural recipe (schema v2).
 * Contains ZERO original audio samples and ZERO original phase values:
 * only compact quantized acoustic curves (40-band ERB/Mel spectral envelope,
 * 8-band aperiodicity, F0 contour, voicing, impulsiveness, 2 ms micro-envelope,
 * and sparse narrow-band sinusoidal tracks) encoded as compact Base64.
 */
@JsonClass(generateAdapter = true)
data class SoundRecipe(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val category: String = SoundCategory.HYBRID.name,
    val durationMs: Int,
    val analysisSampleRate: Int = ANALYSIS_SAMPLE_RATE,
    val synthesisSampleRate: Int = SYNTH_SAMPLE_RATE,
    val hopSamples: Int,
    val frameCount: Int,
    val numBands: Int = NUM_ENV_BANDS,
    val numApBands: Int = NUM_AP_BANDS,
    val bandCentersHz: List<Float>,
    val voicedRatio: Float,
    val medianF0Hz: Float,
    val f0Jitter: Float,
    val spectralCentroidHz: Float,
    val crackleDensity: Float,
    val transientCount: Int,
    // Quantized parametric curves (Base64, zero raw waveform samples)
    val frameRmsDbB64: String,
    val f0TenthsHzB64: String,
    val voicingB64: String,
    val impulsivenessB64: String,
    val aperiodicityB64: String,
    val spectralEnvB64: String,
    val subEnvB64: String,
    // Sparse sharp narrow-band peaks (bells, glass, lasers, whistles, coins)
    val partialTracks: List<PartialTrack>,
    val baseMix: LayerMix,
    val similarity: SimilarityReport,
    val sourceBandSpectrum: List<Float>,
    val envelopeThumbnail: List<Float>,
    val dnaFrames: List<DnaFramePreview>,
) {
    val categoryEnum: SoundCategory get() = SoundCategory.fromString(category)
    val durationSec: Float get() = durationMs.coerceIn(MIN_DURATION_MS, MAX_DURATION_MS) / 1000f

    companion object {
        const val CURRENT_SCHEMA_VERSION = 2
        const val ANALYSIS_SAMPLE_RATE = 32000
        const val SYNTH_SAMPLE_RATE = 44100
        const val MAX_DURATION_MS = 8000
        const val MIN_DURATION_MS = 50
        const val MAX_FRAMES = 620
        const val NUM_ENV_BANDS = 40
        const val NUM_AP_BANDS = 8
        const val SUB_ENV_STEPS = 4
        const val NUM_DISPLAY_BANDS = 8
        const val RMS_DB_FLOOR = -84f
        const val ENV_REL_DB_FLOOR = -72f
        const val SUB_ENV_MAX_RATIO = 2.6f
    }
}

enum class LockableParam {
    PITCH,
    FORMANT,
    SPEED,
    BRIGHTNESS,
    ROUGHNESS,
    BREATH_GRAIN,
}

enum class ContourMode {
    ORIGINAL,
    RISE,
    FALL,
    ARCH,
    DIP,
    ROBOTIC,
    TREMBLE,
    ;

    companion object {
        fun fromString(raw: String): ContourMode =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: ORIGINAL
    }
}

enum class MorphMode {
    BLEND,
    CROSS_ATTACK,
    VOCODER_X,
}

@JsonClass(generateAdapter = true)
data class SoundSegments(
    val attackEndNorm: Float = 0.22f,
    val bodyEndNorm: Float = 0.72f,
)

/** A discrete acoustic event ("atom", e.g. one "tac" inside "tac-tac-tac") detected purely from parametric curves. */
data class DetectedEvent(
    val index: Int,
    val startFrame: Int,
    val endFrame: Int,
    val startNorm: Float,
    val endNorm: Float,
    val peakNorm: Float,
    val durationMs: Int,
)

/** One step of the procedural event/motif sequencer (e.g. turn "tac-tac-tac" into "tic-tac tic-tac tac-tic"). */
@JsonClass(generateAdapter = true)
data class PatternStep(
    val eventIndex: Int = 0,
    val pitchSemitones: Float = 0f,
    val brightness: Float = 0f,
    val gain: Float = 1f,
    val stepDurationScale: Float = 1f,
    val gapAfterScale: Float = 1f,
    val probability: Float = 1f,
    val reverse: Boolean = false,
    val isRest: Boolean = false,
) {
    fun sanitized(): PatternStep = copy(
        eventIndex = eventIndex.coerceIn(0, 15),
        pitchSemitones = pitchSemitones.safeClamp(-12f, 12f, 0f),
        brightness = brightness.safeClamp(-0.5f, 0.5f, 0f),
        gain = gain.safeClamp(0.15f, 1.5f, 1f),
        stepDurationScale = stepDurationScale.safeClamp(0.45f, 2.0f, 1f),
        gapAfterScale = gapAfterScale.safeClamp(0f, 3.0f, 1f),
        probability = probability.safeClamp(0f, 1f, 1f),
    )
}

enum class SequencePreset {
    TIC_TAC,
    DOUBLE,
    GALLOP,
    STUTTER,
    MIRROR,
    SYLLABLES,
    CHAOS,
}

enum class AcousticSpace {
    NONE,
    OPEN_AIR,
    FOREST_STREET,
    SMALL_ROOM,
    HANGAR_BUNKER,
    TUNNEL_SEWER,
    UNDERWATER,
    ;

    companion object {
        fun fromString(raw: String): AcousticSpace =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: NONE
    }
}

enum class CloudPreset {
    SWARM,
    DEBRIS,
    WET_GORE,
    AMBIENCE,
}

/** One extra synchronized recipe layer inside a multi-layer game scene (e.g. gun + echo + shells). */
data class SceneLayerState(
    val id: Long,
    val patchId: Long,
    val name: String,
    val recipe: SoundRecipe,
    val delayMs: Float = 0f,
    val gain: Float = 1f,
    val pitchSemitones: Float = 0f,
    val formantShift: Float = 0f,
    val muted: Boolean = false,
)

@JsonClass(generateAdapter = true)
data class VariationParams(
    val seed: Long = DEFAULT_SEED,
    // 6 core semantic macros
    val pitchSemitones: Float = 0f,       // -12 .. +12
    val formantShift: Float = 0f,         // -0.45 .. +0.45
    val speedFactor: Float = 1f,          // 0.5 .. 2.0
    val brightness: Float = 0f,           // -0.5 .. +0.5
    val roughness: Float = 0f,            // 0 .. 1
    val breathGrain: Float = 0f,          // 0 .. 1
    // 5 layer gains (0 .. 1.5, default 1.0 = strictly faithful) & mutes
    val vocalGain: Float = 1f,
    val vocalMuted: Boolean = false,
    val transientsGain: Float = 1f,
    val transientsMuted: Boolean = false,
    val noiseGain: Float = 1f,
    val noiseMuted: Boolean = false,
    val modalGain: Float = 1f,
    val modalMuted: Boolean = false,
    val subGain: Float = 1f,
    val subMuted: Boolean = false,
    // Layer fine parameters
    val inflectionScale: Float = 1f,      // 0 .. 2
    val formantResonance: Float = 1f,     // 0.5 .. 1.8 (spectral envelope contrast)
    val transientSharpness: Float = 1f,   // 0.4 .. 1.8
    val crackleBoost: Float = 0f,         // 0 .. 1
    val inharmonicity: Float = 1f,        // 0.7 .. 1.45 (wood <-> metal)
    val fmIndex: Float = 0f,              // 0 .. 1 (robot / ring-FM modulation)
    val subDrive: Float = 0f,             // 0 .. 1 (0 = strictly transparent)
    val roomMix: Float = 0f,              // 0 .. 0.6
    val timingJitterMs: Float = 0f,       // 0 .. 30
    // Procedural structure (Attack / Body / Tail) & infinite body looping
    val attackScale: Float = 1f,          // 0.3 .. 2.5
    val bodyScale: Float = 1f,            // 0.3 .. 3.0
    val tailScale: Float = 1f,            // 0.2 .. 3.0
    val loopBodyCount: Int = 1,           // 1 .. 6
    // Structural mutations (new takes, not just pitch-shifted copies)
    val contourMode: String = ContourMode.ORIGINAL.name,
    val contourDepth: Float = 0f,         // 0 .. 1
    val formantDrift: Float = 0f,         // 0 .. 1
    val timeWarp: Float = 0f,             // 0 .. 1
    // Unified real-time game driver (0 = soft/light, 1 = hard/intense)
    val useGameDriver: Boolean = false,
    val gameIntensity: Float = 0.5f,      // 0 .. 1
    // Procedural event/motif sequencer (slices "tac-tac-tac" into atoms and re-sequences into "tic-tac tic-tac tac-tic")
    val patternEnabled: Boolean = false,
    val patternSteps: List<PatternStep> = emptyList(),
    val patternGapMs: Float = 45f,        // 0 .. 400 ms base gap between steps
    val patternSwing: Float = 0f,         // 0 .. 0.7
    val patternRandomize: Float = 0f,     // 0 .. 1 seed-driven variation per trigger
    // Spatial acoustics: realistic distance, environment & wall occlusion
    val spacePreset: String = AcousticSpace.NONE.name,
    val distanceMeters: Float = 0f,       // 0 .. 300 m (0 = direct/dry)
    val occlusion: Float = 0f,            // 0 .. 1 (behind wall / door)
    // Granular cloud / swarm / debris / wet gore / seamless ambience loop
    val cloudEnabled: Boolean = false,
    val cloudDurationSec: Float = 2.0f,   // 0.6 .. 6.0 s
    val cloudDensity: Float = 0.5f,       // 0 .. 1
    val cloudScatter: Float = 0.55f,      // 0 .. 1 (pitch/timbre/reverse randomness)
    val cloudWetness: Float = 0f,         // 0 .. 1 (resonant organic squelch / crunch)
    val cloudSeamlessLoop: Boolean = false,
    // Continuous RPM / engine loop & Doppler flyby
    val rpmEnabled: Boolean = false,
    val rpmLevel: Float = 0.5f,           // 0 .. 1
    val rpmDurationSec: Float = 2.0f,     // 0.8 .. 5.0 s
    val dopplerEnabled: Boolean = false,
    val dopplerSpeed: Float = 0.5f,       // 0 .. 1
    // Horde / pack / chorus layering (multiple desynced clones)
    val hordeCount: Int = 1,              // 1 .. 6
    val hordeSpread: Float = 0.45f,       // 0 .. 1
    // Locked parameters during batch mutation
    val lockedParams: List<String> = emptyList(),
) {
    val contourModeEnum: ContourMode get() = ContourMode.fromString(contourMode)
    val acousticSpaceEnum: AcousticSpace get() = AcousticSpace.fromString(spacePreset)

    fun isLocked(param: LockableParam): Boolean = lockedParams.contains(param.name)

    fun toggleLock(param: LockableParam): VariationParams {
        val next = if (isLocked(param)) lockedParams - param.name else lockedParams + param.name
        return copy(lockedParams = next)
    }

    fun sanitized(): VariationParams = copy(
        pitchSemitones = pitchSemitones.safeClamp(-12f, 12f, 0f),
        formantShift = formantShift.safeClamp(-0.45f, 0.45f, 0f),
        speedFactor = speedFactor.safeClamp(0.5f, 2.0f, 1f),
        brightness = brightness.safeClamp(-0.5f, 0.5f, 0f),
        roughness = roughness.safeClamp(0f, 1f, 0f),
        breathGrain = breathGrain.safeClamp(0f, 1f, 0f),
        vocalGain = vocalGain.safeClamp(0f, 1.5f, 1f),
        transientsGain = transientsGain.safeClamp(0f, 1.5f, 1f),
        noiseGain = noiseGain.safeClamp(0f, 1.5f, 1f),
        modalGain = modalGain.safeClamp(0f, 1.5f, 1f),
        subGain = subGain.safeClamp(0f, 1.5f, 1f),
        inflectionScale = inflectionScale.safeClamp(0f, 2f, 1f),
        formantResonance = formantResonance.safeClamp(0.5f, 1.8f, 1f),
        transientSharpness = transientSharpness.safeClamp(0.4f, 1.8f, 1f),
        crackleBoost = crackleBoost.safeClamp(0f, 1f, 0f),
        inharmonicity = inharmonicity.safeClamp(0.7f, 1.45f, 1f),
        fmIndex = fmIndex.safeClamp(0f, 1f, 0f),
        subDrive = subDrive.safeClamp(0f, 1f, 0f),
        roomMix = roomMix.safeClamp(0f, 0.6f, 0f),
        timingJitterMs = timingJitterMs.safeClamp(0f, 30f, 0f),
        attackScale = attackScale.safeClamp(0.3f, 2.5f, 1f),
        bodyScale = bodyScale.safeClamp(0.3f, 3.0f, 1f),
        tailScale = tailScale.safeClamp(0.2f, 3.0f, 1f),
        loopBodyCount = loopBodyCount.coerceIn(1, 6),
        contourMode = ContourMode.fromString(contourMode).name,
        contourDepth = contourDepth.safeClamp(0f, 1f, 0f),
        formantDrift = formantDrift.safeClamp(0f, 1f, 0f),
        timeWarp = timeWarp.safeClamp(0f, 1f, 0f),
        gameIntensity = gameIntensity.safeClamp(0f, 1f, 0.5f),
        patternSteps = patternSteps.take(16).map { it.sanitized() },
        patternGapMs = patternGapMs.safeClamp(0f, 400f, 45f),
        patternSwing = patternSwing.safeClamp(0f, 0.7f, 0f),
        patternRandomize = patternRandomize.safeClamp(0f, 1f, 0f),
        spacePreset = AcousticSpace.fromString(spacePreset).name,
        distanceMeters = distanceMeters.safeClamp(0f, 300f, 0f),
        occlusion = occlusion.safeClamp(0f, 1f, 0f),
        cloudDurationSec = cloudDurationSec.safeClamp(0.6f, 6.0f, 2.0f),
        cloudDensity = cloudDensity.safeClamp(0f, 1f, 0.5f),
        cloudScatter = cloudScatter.safeClamp(0f, 1f, 0.55f),
        cloudWetness = cloudWetness.safeClamp(0f, 1f, 0f),
        rpmLevel = rpmLevel.safeClamp(0f, 1f, 0.5f),
        rpmDurationSec = rpmDurationSec.safeClamp(0.8f, 5.0f, 2.0f),
        dopplerSpeed = dopplerSpeed.safeClamp(0f, 1f, 0.5f),
        hordeCount = hordeCount.coerceIn(1, 6),
        hordeSpread = hordeSpread.safeClamp(0f, 1f, 0.45f),
    )

    companion object {
        const val DEFAULT_SEED = 42107L
    }
}

@JsonClass(generateAdapter = true)
data class RecipeBundleJson(
    val app: String = "SonoForge",
    val schemaVersion: Int = SoundRecipe.CURRENT_SCHEMA_VERSION,
    val name: String,
    val recipe: SoundRecipe,
    val params: VariationParams = VariationParams(),
)

enum class QuickPreset {
    FAITHFUL,
    GIANT,
    CREATURE,
    WHISPER,
    ROBOT,
    METALLIC,
    SNAPPY,
    DISTANT,
}

enum class MutationIntensity {
    SUBTLE,
    MODERATE,
    EXTREME,
}

data class MutationRanges(
    val pitchSemitones: Float = 1.0f,
    val formantPercent: Float = 4f,
    val speedPercent: Float = 5f,
    val brightnessPercent: Float = 8f,
    val roughnessPercent: Float = 5f,
    val jitterMs: Float = 5f,
    val structurePercent: Float = 12f,
) {
    companion object {
        fun forIntensity(intensity: MutationIntensity): MutationRanges = when (intensity) {
            MutationIntensity.SUBTLE -> MutationRanges(
                pitchSemitones = 0.8f,
                formantPercent = 4f,
                speedPercent = 5f,
                brightnessPercent = 8f,
                roughnessPercent = 5f,
                jitterMs = 4f,
                structurePercent = 12f,
            )
            MutationIntensity.MODERATE -> MutationRanges(
                pitchSemitones = 2.5f,
                formantPercent = 12f,
                speedPercent = 12f,
                brightnessPercent = 16f,
                roughnessPercent = 18f,
                jitterMs = 10f,
                structurePercent = 36f,
            )
            MutationIntensity.EXTREME -> MutationRanges(
                pitchSemitones = 6.5f,
                formantPercent = 28f,
                speedPercent = 26f,
                brightnessPercent = 32f,
                roughnessPercent = 40f,
                jitterMs = 18f,
                structurePercent = 72f,
            )
        }
    }
}

/**
 * Pure-Kotlin RFC 4648 Base64 codec (works identically on Android API 24+ and JVM unit tests).
 */
object CompactBase64 {
    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    private val DECODE_TABLE = IntArray(128) { -1 }.apply {
        for (i in ALPHABET.indices) this[ALPHABET[i].code] = i
    }

    fun encode(data: ByteArray): String {
        if (data.isEmpty()) return ""
        val sb = StringBuilder(((data.size + 2) / 3) * 4)
        var i = 0
        while (i < data.size) {
            val b0 = data[i].toInt() and 0xFF
            val has1 = i + 1 < data.size
            val has2 = i + 2 < data.size
            val b1 = if (has1) data[i + 1].toInt() and 0xFF else 0
            val b2 = if (has2) data[i + 2].toInt() and 0xFF else 0
            val triple = (b0 shl 16) or (b1 shl 8) or b2
            sb.append(ALPHABET[(triple ushr 18) and 0x3F])
            sb.append(ALPHABET[(triple ushr 12) and 0x3F])
            sb.append(if (has1) ALPHABET[(triple ushr 6) and 0x3F] else '=')
            sb.append(if (has2) ALPHABET[triple and 0x3F] else '=')
            i += 3
        }
        return sb.toString()
    }

    fun decode(input: String): ByteArray? {
        if (input.isEmpty()) return ByteArray(0)
        val clean = input.trim()
        val out = ByteArray((clean.length * 3) / 4 + 3)
        var outIdx = 0
        var acc = 0
        var bits = 0
        for (ch in clean) {
            if (ch == '=') break
            if (ch.isWhitespace()) continue
            val code = ch.code
            if (code >= 128) return null
            val v = DECODE_TABLE[code]
            if (v < 0) return null
            acc = (acc shl 6) or v
            bits += 6
            if (bits >= 8) {
                bits -= 8
                out[outIdx++] = ((acc ushr bits) and 0xFF).toByte()
            }
        }
        return out.copyOf(outIdx)
    }
}

fun Float.safeClamp(min: Float, max: Float, fallback: Float = 0f): Float =
    if (isNaN() || isInfinite()) fallback else coerceIn(min, max)

fun quantizeU8(value: Float, min: Float, max: Float): Byte {
    val norm = ((value - min) / (max - min)).safeClamp(0f, 1f, 0f)
    return (norm * 255f).roundToInt().coerceIn(0, 255).toByte()
}

fun dequantizeU8(byte: Byte, min: Float, max: Float): Float {
    val norm = (byte.toInt() and 0xFF) / 255f
    return min + norm * (max - min)
}

fun SoundRecipe.sanitizeOrNull(): SoundRecipe? {
    if (schemaVersion != SoundRecipe.CURRENT_SCHEMA_VERSION) return null
    val fc = frameCount
    if (fc < 2 || fc > SoundRecipe.MAX_FRAMES) return null
    if (numBands != SoundRecipe.NUM_ENV_BANDS || numApBands != SoundRecipe.NUM_AP_BANDS) return null
    val sr = analysisSampleRate.coerceIn(16000, 48000)
    val hop = hopSamples.coerceIn(64, 1024)
    val rms = CompactBase64.decode(frameRmsDbB64) ?: return null
    val f0 = CompactBase64.decode(f0TenthsHzB64) ?: return null
    val voc = CompactBase64.decode(voicingB64) ?: return null
    val imp = CompactBase64.decode(impulsivenessB64) ?: return null
    val ap = CompactBase64.decode(aperiodicityB64) ?: return null
    val env = CompactBase64.decode(spectralEnvB64) ?: return null
    val sub = CompactBase64.decode(subEnvB64) ?: return null
    if (rms.size != fc || f0.size != fc * 2 || voc.size != fc || imp.size != fc) return null
    if (ap.size != fc * numApBands || env.size != fc * numBands || sub.size != fc * SoundRecipe.SUB_ENV_STEPS) return null

    val safePartials = partialTracks.take(48).mapNotNull { t ->
        val sf = t.startFrame.coerceIn(0, fc - 1)
        val len = minOf(t.freqsHz.size, t.amps.size, fc - sf)
        if (len < 2) return@mapNotNull null
        PartialTrack(
            startFrame = sf,
            freqsHz = t.freqsHz.take(len).map { it.safeClamp(60f, sr * 0.48f, 440f) },
            amps = t.amps.take(len).map { it.safeClamp(0f, 1.5f, 0f) },
        )
    }
    val safeDna = dnaFrames.take(96).map { d ->
        DnaFramePreview(
            timeNorm = d.timeNorm.safeClamp(0f, 1f, 0f),
            energy = d.energy.safeClamp(0f, 1f, 0f),
            f0Hz = d.f0Hz.safeClamp(0f, 1800f, 0f),
            voiced = d.voiced.safeClamp(0f, 1f, 0f),
            f1Hz = d.f1Hz.safeClamp(100f, 6000f, 500f),
            f2Hz = d.f2Hz.safeClamp(100f, 6000f, 1500f),
            f3Hz = d.f3Hz.safeClamp(100f, 6000f, 2500f),
        )
    }
    val safeCenters = if (bandCentersHz.size == numBands) {
        bandCentersHz.map { it.safeClamp(20f, sr * 0.5f, 1000f) }
    } else {
        return null
    }
    return copy(
        category = SoundCategory.fromString(category).name,
        durationMs = durationMs.coerceIn(SoundRecipe.MIN_DURATION_MS, SoundRecipe.MAX_DURATION_MS),
        analysisSampleRate = sr,
        synthesisSampleRate = SoundRecipe.SYNTH_SAMPLE_RATE,
        hopSamples = hop,
        bandCentersHz = safeCenters,
        voicedRatio = voicedRatio.safeClamp(0f, 1f, 0f),
        medianF0Hz = medianF0Hz.safeClamp(0f, 1800f, 0f),
        f0Jitter = f0Jitter.safeClamp(0f, 0.2f, 0.01f),
        spectralCentroidHz = spectralCentroidHz.safeClamp(60f, 15000f, 1000f),
        crackleDensity = crackleDensity.safeClamp(0f, 1f, 0f),
        transientCount = transientCount.coerceIn(0, 200),
        partialTracks = safePartials,
        baseMix = LayerMix(
            vocal = baseMix.vocal.safeClamp(0f, 1f, 0f),
            transients = baseMix.transients.safeClamp(0f, 1f, 0f),
            noise = baseMix.noise.safeClamp(0f, 1f, 0f),
            modal = baseMix.modal.safeClamp(0f, 1f, 0f),
            sub = baseMix.sub.safeClamp(0f, 1f, 0f),
        ),
        similarity = SimilarityReport(
            overallPercent = similarity.overallPercent.coerceIn(0, 100),
            envelopePercent = similarity.envelopePercent.coerceIn(0, 100),
            spectrumPercent = similarity.spectrumPercent.coerceIn(0, 100),
            pitchPercent = similarity.pitchPercent.coerceIn(0, 100),
        ),
        sourceBandSpectrum = List(SoundRecipe.NUM_DISPLAY_BANDS) { i ->
            sourceBandSpectrum.getOrElse(i) { 0f }.safeClamp(0f, 1f, 0f)
        },
        envelopeThumbnail = envelopeThumbnail.take(64).map { it.safeClamp(0f, 1f, 0f) }.ifEmpty { List(48) { 0f } },
        dnaFrames = safeDna,
    )
}
