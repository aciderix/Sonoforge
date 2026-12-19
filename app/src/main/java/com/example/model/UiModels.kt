package com.example.model

enum class AppTab(val route: String) {
    STUDIO("studio"),
    VARIATIONS("variations"),
    LIBRARY("library"),
}

enum class StudioSubTab {
    ESSENTIAL,
    FORGE,
    LAYERS,
    DNA,
}

enum class VisualizerMode {
    WAVEFORM,
    SPECTRUM,
}

enum class AudioSource {
    SYNTH,
    ORIGINAL,
}

enum class AnalysisStep {
    DECODE,
    PITCH,
    FORMANTS,
    TRANSIENTS,
    PARTIALS,
    CALIBRATE,
    DONE,
}

enum class LibraryFilter {
    ALL,
    FAVORITES,
    VOICE,
    IMPACT,
    METAL,
    FOLEY,
    SYNTH,
    HYBRID,
}

sealed interface StudioStage {
    data object Empty : StudioStage

    data class Analyzing(
        val fileName: String,
        val progress: Float,
        val step: AnalysisStep,
    ) : StudioStage

    data class Ready(
        val patchId: Long? = null,
        val name: String,
        val recipe: SoundRecipe,
        val recipeSizeBytes: Int,
        val params: VariationParams,
        val hasOriginalAudio: Boolean,
        val originalWaveform: List<Float>,
        val synthWaveform: List<Float>,
        val synthBandSpectrum: List<Float>,
        val segments: SoundSegments = SoundSegments(),
        val detectedEvents: List<DetectedEvent> = emptyList(),
        val sceneLayers: List<SceneLayerState> = emptyList(),
        val morphTargetName: String? = null,
        val morphTargetRecipe: SoundRecipe? = null,
        val morphMix: Float = 0.5f,
        val morphMode: MorphMode = MorphMode.BLEND,
        val isSynthesizing: Boolean = false,
        val isSaved: Boolean = false,
        val activePreset: QuickPreset? = QuickPreset.FAITHFUL,
    ) : StudioStage

    data class Error(val messageResId: Int) : StudioStage
}

data class TrimSession(
    val fileName: String,
    val samples: FloatArray,
    val sampleRate: Int,
    val durationSec: Float,
    val waveform: List<Float>,
    val startSec: Float,
    val endSec: Float,
)

data class PlaybackState(
    val isPlaying: Boolean = false,
    val activeSource: AudioSource = AudioSource.SYNTH,
    val activeTag: String? = null,
    val isLooping: Boolean = false,
    val progress: Float = 0f,
)

data class RecordingState(
    val isRecording: Boolean = false,
    val elapsedSec: Float = 0f,
    val level: Float = 0f,
)

data class VariationItem(
    val index: Int,
    val params: VariationParams,
    val summary: String,
    val waveform: List<Float>,
    val isSelected: Boolean = true,
    val isSynthesizing: Boolean = false,
)

data class SavedPatchSummary(
    val id: Long,
    val name: String,
    val category: SoundCategory,
    val durationMs: Int,
    val similarityPercent: Int,
    val sizeBytes: Int,
    val isFavorite: Boolean,
    val thumbnail: List<Float>,
    val updatedAt: Long,
)
