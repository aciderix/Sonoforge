package com.example.ui

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.R
import com.example.audio.AudioDecoder
import com.example.audio.AudioExporter
import com.example.audio.AudioPlayer
import com.example.audio.AudioRecorder
import com.example.data.PatchRepository
import com.example.data.ThemePreferences
import com.example.dsp.DspMath
import com.example.dsp.EventDetector
import com.example.dsp.RecipeMorpher
import com.example.dsp.SceneMixer
import com.example.dsp.SeededRng
import com.example.dsp.SegmentAnalyzer
import com.example.dsp.SoundAnalyzer
import com.example.dsp.SoundSynthesizer
import com.example.dsp.VariationGenerator
import com.example.model.AnalysisStep
import com.example.model.AudioSource
import com.example.model.DetectedEvent
import com.example.model.LibraryFilter
import com.example.model.LockableParam
import com.example.model.MorphMode
import com.example.model.MutationIntensity
import com.example.model.MutationRanges
import com.example.model.PlaybackState
import com.example.model.QuickPreset
import com.example.model.RecordingState
import com.example.model.SavedPatchSummary
import com.example.model.SceneLayerState
import com.example.model.SoundCategory
import com.example.model.SoundRecipe
import com.example.model.SoundSegments
import com.example.model.StudioStage
import com.example.model.TrimSession
import com.example.model.VariationItem
import com.example.model.VariationParams
import com.example.ui.theme.ThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max
import kotlin.math.min

sealed interface UiMessage {
    data class Res(val resId: Int, val arg1: Any? = null) : UiMessage
}

data class VariationsUiState(
    val intensity: MutationIntensity = MutationIntensity.SUBTLE,
    val count: Int = 6,
    val ranges: MutationRanges = MutationRanges.forIntensity(MutationIntensity.SUBTLE),
    val rangesExpanded: Boolean = false,
    val items: List<VariationItem> = emptyList(),
    val isBurstPlaying: Boolean = false,
    val isExporting: Boolean = false,
    val recipeStamp: Int = 0,
)

class SonoForgeViewModel(
    private val decoder: AudioDecoder,
    private val recorder: AudioRecorder,
    private val player: AudioPlayer,
    private val exporter: AudioExporter,
    private val repository: PatchRepository,
    private val themePrefs: ThemePreferences,
    private val analyzer: SoundAnalyzer = SoundAnalyzer(),
    private val synthesizer: SoundSynthesizer = SoundSynthesizer(),
) : ViewModel() {

    val themeMode: StateFlow<ThemeMode> = themePrefs.themeMode
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ThemeMode.LIGHT)

    val playback: StateFlow<PlaybackState> = player.state

    private val _studio = MutableStateFlow<StudioStage>(StudioStage.Empty)
    val studio: StateFlow<StudioStage> = _studio.asStateFlow()

    private val _trimSession = MutableStateFlow<TrimSession?>(null)
    val trimSession: StateFlow<TrimSession?> = _trimSession.asStateFlow()

    private val _showRecordDialog = MutableStateFlow(false)
    val showRecordDialog: StateFlow<Boolean> = _showRecordDialog.asStateFlow()

    private val _recording = MutableStateFlow(RecordingState())
    val recording: StateFlow<RecordingState> = _recording.asStateFlow()

    private val _variations = MutableStateFlow(VariationsUiState())
    val variations: StateFlow<VariationsUiState> = _variations.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _libraryFilter = MutableStateFlow(LibraryFilter.ALL)
    val libraryFilter: StateFlow<LibraryFilter> = _libraryFilter.asStateFlow()

    val allPatches: StateFlow<List<SavedPatchSummary>> = repository.allSummaries
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val filteredPatches: StateFlow<List<SavedPatchSummary>> = combine(
        repository.allSummaries,
        _searchQuery,
        _libraryFilter,
    ) { list, query, filter ->
        val q = query.trim().lowercase()
        list.filter { item ->
            val matchQuery = q.isEmpty() || item.name.lowercase().contains(q)
            val matchFilter = when (filter) {
                LibraryFilter.ALL -> true
                LibraryFilter.FAVORITES -> item.isFavorite
                LibraryFilter.VOICE -> item.category == SoundCategory.VOICE
                LibraryFilter.IMPACT -> item.category == SoundCategory.IMPACT
                LibraryFilter.METAL -> item.category == SoundCategory.METAL
                LibraryFilter.FOLEY -> item.category == SoundCategory.FOLEY
                LibraryFilter.SYNTH -> item.category == SoundCategory.SYNTH
                LibraryFilter.HYBRID -> item.category == SoundCategory.HYBRID
            }
            matchQuery && matchFilter
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _messages = MutableSharedFlow<UiMessage>(extraBufferCapacity = 8)
    val messages: SharedFlow<UiMessage> = _messages.asSharedFlow()

    // Ephemeral in-memory PCM buffers (NEVER persisted to disk or recipe)
    @Volatile
    private var sessionOriginalPcm: FloatArray? = null

    @Volatile
    private var sessionSynthPcm: FloatArray? = null

    private val variationAudioCache = ConcurrentHashMap<Int, FloatArray>()
    private var analyzeJob: Job? = null
    private var synthJob: Job? = null
    private var recordJob: Job? = null
    private var variationBatchJob: Job? = null
    private var burstJob: Job? = null
    private var seedCounter = SeededRng(System.currentTimeMillis())

    fun cycleTheme() {
        val next = themeMode.value.next()
        viewModelScope.launch { themePrefs.setThemeMode(next) }
    }

    fun emitMessage(resId: Int, arg1: Any? = null) {
        _messages.tryEmit(UiMessage.Res(resId, arg1))
    }

    // ---- Import & Trim ----

    fun importAudioUri(uri: Uri, fallbackName: String) {
        stopAllPlayback()
        analyzeJob?.cancel()
        _studio.value = StudioStage.Analyzing(fallbackName, 0.03f, AnalysisStep.DECODE)
        analyzeJob = viewModelScope.launch {
            val decoded = decoder.decode(uri, fallbackName)
            if (decoded == null) {
                _studio.value = StudioStage.Error(R.string.err_decode_failed)
                return@launch
            }
            if (decoded.durationSec < 0.05f) {
                _studio.value = StudioStage.Error(R.string.err_too_short)
                return@launch
            }
            val (_, peak) = DspMath.removeDcAndNormalize(decoded.samples)
            if (peak < 0.002f) {
                _studio.value = StudioStage.Error(R.string.err_too_quiet)
                return@launch
            }
            if (decoded.durationSec > 4.5f) {
                // Offer quick ergonomic trimmer when clip is long
                val thumb = withContext(Dispatchers.Default) {
                    DspMath.buildWaveformThumbnail(decoded.samples, 96)
                }
                _studio.value = StudioStage.Empty
                _trimSession.value = TrimSession(
                    fileName = decoded.displayName,
                    samples = decoded.samples,
                    sampleRate = decoded.sampleRate,
                    durationSec = decoded.durationSec,
                    waveform = thumb,
                    startSec = 0f,
                    endSec = min(decoded.durationSec, 8.0f),
                )
            } else {
                runAnalysis(decoded.samples, decoded.sampleRate, decoded.displayName, autoTrim = true)
            }
        }
    }

    fun updateTrimRange(startSec: Float, endSec: Float) {
        val cur = _trimSession.value ?: return
        var s = startSec.coerceIn(0f, max(0f, cur.durationSec - 0.1f))
        var e = endSec.coerceIn(s + 0.1f, cur.durationSec)
        if (e - s > 8.0f) {
            if (s != cur.startSec) e = (s + 8.0f).coerceAtMost(cur.durationSec)
            else s = (e - 8.0f).coerceAtLeast(0f)
        }
        _trimSession.value = cur.copy(startSec = s, endSec = e)
    }

    fun toggleTrimPreview() {
        if (playback.value.isPlaying && playback.value.activeTag == "trim") {
            player.stop()
            return
        }
        val cur = _trimSession.value ?: return
        val sIdx = (cur.startSec * cur.sampleRate).toInt().coerceIn(0, cur.samples.size - 1)
        val eIdx = (cur.endSec * cur.sampleRate).toInt().coerceIn(sIdx + 1, cur.samples.size)
        val slice = cur.samples.copyOfRange(sIdx, eIdx)
        player.play(slice, cur.sampleRate, AudioSource.ORIGINAL, tag = "trim", loop = false)
    }

    fun cancelTrim() {
        player.stop()
        _trimSession.value = null
    }

    fun confirmTrim() {
        val cur = _trimSession.value ?: return
        player.stop()
        _trimSession.value = null
        val sIdx = (cur.startSec * cur.sampleRate).toInt().coerceIn(0, cur.samples.size - 1)
        val eIdx = (cur.endSec * cur.sampleRate).toInt().coerceIn(sIdx + 1, cur.samples.size)
        val slice = cur.samples.copyOfRange(sIdx, eIdx)
        analyzeJob?.cancel()
        analyzeJob = viewModelScope.launch {
            runAnalysis(slice, cur.sampleRate, cur.fileName, autoTrim = false)
        }
    }

    // ---- Microphone capture ----

    fun openRecordDialog() {
        stopAllPlayback()
        _recording.value = RecordingState()
        _showRecordDialog.value = true
    }

    fun closeRecordDialog() {
        recorder.requestStop()
        recordJob?.cancel()
        _recording.value = RecordingState()
        _showRecordDialog.value = false
    }

    fun startRecording(defaultName: String) {
        if (_recording.value.isRecording) return
        stopAllPlayback()
        _recording.value = RecordingState(isRecording = true, elapsedSec = 0f, level = 0f)
        recordJob = viewModelScope.launch {
            val captured = recorder.record { elapsed, level ->
                _recording.value = RecordingState(isRecording = true, elapsedSec = elapsed, level = level)
            }
            _recording.value = RecordingState(isRecording = false)
            _showRecordDialog.value = false
            if (captured == null || captured.size < AudioRecorder.SAMPLE_RATE / 20) {
                emitMessage(R.string.record_error)
                return@launch
            }
            analyzeJob?.cancel()
            analyzeJob = viewModelScope.launch {
                runAnalysis(captured, AudioRecorder.SAMPLE_RATE, defaultName, autoTrim = true)
            }
        }
    }

    fun stopRecordingAndUse() {
        recorder.requestStop()
    }

    // ---- Core Analysis & Synthesis ----

    private suspend fun runAnalysis(
        samples: FloatArray,
        sampleRate: Int,
        displayName: String,
        autoTrim: Boolean,
    ) {
        _studio.value = StudioStage.Analyzing(displayName, 0.05f, AnalysisStep.DECODE)
        val outcome = withContext(Dispatchers.Default) {
            analyzer.analyze(samples, sampleRate, autoTrimSilence = autoTrim) { progress, step ->
                _studio.value = StudioStage.Analyzing(displayName, progress, step)
            }
        }
        when (outcome) {
            is SoundAnalyzer.AnalysisOutcome.TooShort -> {
                _studio.value = StudioStage.Error(R.string.err_too_short)
            }
            is SoundAnalyzer.AnalysisOutcome.TooQuiet -> {
                _studio.value = StudioStage.Error(R.string.err_too_quiet)
            }
            is SoundAnalyzer.AnalysisOutcome.Success -> {
                val orig44k = withContext(Dispatchers.Default) {
                    DspMath.resampleLinear(outcome.trimmedOriginal, SoundRecipe.ANALYSIS_SAMPLE_RATE, SoundRecipe.SYNTH_SAMPLE_RATE)
                }
                val initialParams = VariationParams(seed = seedCounter.nextSeed().coerceAtLeast(1000L))
                loadRecipeIntoStudio(
                    patchId = null,
                    name = displayName.trim().take(64).ifEmpty { "Son analysé" },
                    recipe = outcome.recipe,
                    params = initialParams,
                    original44k = orig44k,
                    isSaved = false,
                    autoPlay = false,
                )
            }
        }
    }

    private suspend fun loadRecipeIntoStudio(
        patchId: Long?,
        name: String,
        recipe: SoundRecipe,
        params: VariationParams,
        original44k: FloatArray?,
        isSaved: Boolean,
        autoPlay: Boolean,
    ) {
        stopAllPlayback()
        sessionOriginalPcm = original44k
        variationAudioCache.clear()
        val (synthPcm, synthWave, origWave, synthSpec, sizeBytes, segs, events) = withContext(Dispatchers.Default) {
            val pcm = synthesizer.synthesize(recipe, params, SoundRecipe.SYNTH_SAMPLE_RATE)
            val sw = DspMath.buildWaveformThumbnail(pcm, 96)
            val ow = if (original44k != null) {
                DspMath.buildWaveformThumbnail(original44k, 96)
            } else {
                DspMath.buildWaveformThumbnail(
                    FloatArray(recipe.envelopeThumbnail.size) { recipe.envelopeThumbnail[it] },
                    96,
                )
            }
            val spec = DspMath.computeAverageBandSpectrum(pcm, SoundRecipe.SYNTH_SAMPLE_RATE)
            val bytes = exporter.recipeByteSize(recipe)
            val detectedSegs = SegmentAnalyzer.detectSegments(recipe)
            val detectedEvs = EventDetector.detectEvents(recipe)
            SynthSnapshot(pcm, sw, ow, spec, bytes, detectedSegs, detectedEvs)
        }
        sessionSynthPcm = synthPcm
        player.setActiveSource(AudioSource.SYNTH)

        _studio.value = StudioStage.Ready(
            patchId = patchId,
            name = name,
            recipe = recipe,
            segments = segs,
            detectedEvents = events,
            recipeSizeBytes = sizeBytes,
            params = params.sanitized(),
            hasOriginalAudio = original44k != null,
            originalWaveform = origWave,
            synthWaveform = synthWave,
            synthBandSpectrum = synthSpec,
            isSynthesizing = false,
            isSaved = isSaved,
            activePreset = if (params == VariationParams(seed = params.seed, lockedParams = params.lockedParams)) {
                QuickPreset.FAITHFUL
            } else {
                null
            },
        )
        // Regenerate variations cleanly for the new recipe
        _variations.update { it.copy(items = emptyList(), recipeStamp = it.recipeStamp + 1) }
        regenerateVariations()
        if (autoPlay) playStudio(AudioSource.SYNTH)
    }

    fun dismissError() {
        _studio.value = StudioStage.Empty
    }

    fun updateParamsLive(transform: (VariationParams) -> VariationParams) {
        val cur = _studio.value as? StudioStage.Ready ?: return
        val next = transform(cur.params).sanitized()
        _studio.value = cur.copy(params = next, isSaved = false, activePreset = null)
    }

    fun commitParamsAndSynthesize(autoPlay: Boolean = false) {
        val cur = _studio.value as? StudioStage.Ready ?: return
        resynthesizeStudio(cur, cur.params, autoPlay)
    }

    fun updateAndSynthesize(autoPlay: Boolean = false, transform: (VariationParams) -> VariationParams) {
        val cur = _studio.value as? StudioStage.Ready ?: return
        val next = transform(cur.params).sanitized()
        val updated = cur.copy(params = next, isSaved = false, activePreset = null)
        _studio.value = updated
        resynthesizeStudio(updated, next, autoPlay)
    }

    fun toggleLock(param: LockableParam) {
        val cur = _studio.value as? StudioStage.Ready ?: return
        _studio.value = cur.copy(params = cur.params.toggleLock(param))
    }

    fun applyQuickPreset(preset: QuickPreset) {
        val cur = _studio.value as? StudioStage.Ready ?: return
        val next = VariationGenerator.applyQuickPreset(cur.params, preset)
        val updated = cur.copy(params = next, isSaved = false, activePreset = preset)
        _studio.value = updated
        resynthesizeStudio(updated, next, autoPlay = true)
    }

    fun resetParams() {
        applyQuickPreset(QuickPreset.FAITHFUL)
    }

    fun rerollSeed(autoPlay: Boolean = true) {
        val cur = _studio.value as? StudioStage.Ready ?: return
        val nextSeed = seedCounter.nextSeed().coerceAtLeast(100L)
        val next = cur.params.copy(seed = nextSeed)
        val updated = cur.copy(params = next, isSaved = false)
        _studio.value = updated
        resynthesizeStudio(updated, next, autoPlay = autoPlay)
    }

    // ---- Morphing & Hybridization ----

    fun selectMorphTarget(patchId: Long) {
        val cur = _studio.value as? StudioStage.Ready ?: return
        viewModelScope.launch {
            val loaded = repository.loadPatch(patchId)
            if (loaded == null) {
                emitMessage(R.string.err_load_patch)
                return@launch
            }
            val latest = _studio.value as? StudioStage.Ready ?: cur
            val updated = latest.copy(
                morphTargetName = loaded.name,
                morphTargetRecipe = loaded.recipe,
                morphMix = 0.5f,
                isSaved = false,
            )
            _studio.value = updated
            resynthesizeStudio(updated, updated.params, autoPlay = true)
        }
    }

    fun clearMorphTarget() {
        val cur = _studio.value as? StudioStage.Ready ?: return
        val updated = cur.copy(
            morphTargetName = null,
            morphTargetRecipe = null,
            morphMix = 0.5f,
        )
        _studio.value = updated
        resynthesizeStudio(updated, updated.params, autoPlay = true)
    }

    fun updateMorphMix(mix: Float) {
        val cur = _studio.value as? StudioStage.Ready ?: return
        _studio.value = cur.copy(morphMix = mix.coerceIn(0f, 1f), isSaved = false)
    }

    fun commitMorph() {
        val cur = _studio.value as? StudioStage.Ready ?: return
        resynthesizeStudio(cur, cur.params, autoPlay = false)
    }

    fun updateMorphMode(mode: MorphMode) {
        val cur = _studio.value as? StudioStage.Ready ?: return
        val updated = cur.copy(morphMode = mode, isSaved = false)
        _studio.value = updated
        resynthesizeStudio(updated, updated.params, autoPlay = true)
    }

    fun bakeMorph() {
        val cur = _studio.value as? StudioStage.Ready ?: return
        val target = cur.morphTargetRecipe ?: return
        val targetLabel = cur.morphTargetName ?: "B"
        synthJob?.cancel()
        _studio.update { (it as? StudioStage.Ready)?.copy(isSynthesizing = true) ?: it }
        viewModelScope.launch {
            val snap = withContext(Dispatchers.Default) {
                val baked = RecipeMorpher.morph(cur.recipe, target, cur.morphMix, cur.morphMode)
                val segs = SegmentAnalyzer.detectSegments(baked)
                val evs = EventDetector.detectEvents(baked)
                val bytes = exporter.recipeByteSize(baked)
                val pcm = synthesizer.synthesize(baked, cur.params, SoundRecipe.SYNTH_SAMPLE_RATE)
                val wave = DspMath.buildWaveformThumbnail(pcm, 96)
                val spec = DspMath.computeAverageBandSpectrum(pcm, SoundRecipe.SYNTH_SAMPLE_RATE)
                BakedSnapshot(baked, segs, evs, bytes, pcm, wave, spec)
            }
            val newName = "${cur.name.take(36)} × ${targetLabel.take(24)}".take(64)
            sessionOriginalPcm = null
            sessionSynthPcm = snap.pcm
            variationAudioCache.clear()
            _studio.value = cur.copy(
                patchId = null,
                name = newName,
                recipe = snap.recipe,
                segments = snap.segments,
                detectedEvents = snap.events,
                recipeSizeBytes = snap.sizeBytes,
                hasOriginalAudio = false,
                synthWaveform = snap.synthWave,
                synthBandSpectrum = snap.synthSpec,
                isSynthesizing = false,
                isSaved = false,
                morphTargetName = null,
                morphTargetRecipe = null,
                morphMix = 0.5f,
            )
            _variations.update { it.copy(items = emptyList(), recipeStamp = it.recipeStamp + 1) }
            regenerateVariations()
            emitMessage(R.string.msg_morph_baked)
            playStudio(AudioSource.SYNTH)
        }
    }

    // ---- Multi-Recipe Scene Assembler ----

    fun addSceneLayer(patchId: Long) {
        val cur = _studio.value as? StudioStage.Ready ?: return
        if (cur.sceneLayers.size >= 4) return
        viewModelScope.launch {
            val loaded = repository.loadPatch(patchId)
            if (loaded == null) {
                emitMessage(R.string.err_load_patch)
                return@launch
            }
            val latest = _studio.value as? StudioStage.Ready ?: cur
            val nextId = (latest.sceneLayers.maxOfOrNull { it.id } ?: 0L) + 1L
            val newLayer = SceneLayerState(
                id = nextId,
                patchId = loaded.id,
                name = loaded.name,
                recipe = loaded.recipe,
                delayMs = (latest.sceneLayers.size * 90f).coerceAtMost(270f),
                gain = 0.85f,
            )
            val updated = latest.copy(sceneLayers = latest.sceneLayers + newLayer)
            _studio.value = updated
            resynthesizeStudio(updated, updated.params, autoPlay = true)
        }
    }

    fun updateSceneLayerLive(layerId: Long, transform: (SceneLayerState) -> SceneLayerState) {
        val cur = _studio.value as? StudioStage.Ready ?: return
        val next = cur.sceneLayers.map { if (it.id == layerId) transform(it) else it }
        _studio.value = cur.copy(sceneLayers = next)
    }

    fun updateSceneLayerAndSynthesize(layerId: Long, autoPlay: Boolean = true, transform: (SceneLayerState) -> SceneLayerState) {
        val cur = _studio.value as? StudioStage.Ready ?: return
        val next = cur.sceneLayers.map { if (it.id == layerId) transform(it) else it }
        val updated = cur.copy(sceneLayers = next)
        _studio.value = updated
        resynthesizeStudio(updated, updated.params, autoPlay = autoPlay)
    }

    fun removeSceneLayer(layerId: Long) {
        val cur = _studio.value as? StudioStage.Ready ?: return
        val updated = cur.copy(sceneLayers = cur.sceneLayers.filterNot { it.id == layerId })
        _studio.value = updated
        resynthesizeStudio(updated, updated.params, autoPlay = true)
    }

    private fun effectiveRecipe(stage: StudioStage.Ready): SoundRecipe {
        val target = stage.morphTargetRecipe ?: return stage.recipe
        return RecipeMorpher.morph(stage.recipe, target, stage.morphMix, stage.morphMode)
    }

    private fun resynthesizeStudio(stage: StudioStage.Ready, params: VariationParams, autoPlay: Boolean) {
        synthJob?.cancel()
        val baseRecipe = stage.recipe
        val targetRecipe = stage.morphTargetRecipe
        val mix = stage.morphMix
        val mode = stage.morphMode
        val layers = stage.sceneLayers
        _studio.update { (it as? StudioStage.Ready)?.copy(isSynthesizing = true) ?: it }
        synthJob = viewModelScope.launch {
            val (pcm, wave, spec) = withContext(Dispatchers.Default) {
                val r = if (targetRecipe != null) {
                    RecipeMorpher.morph(baseRecipe, targetRecipe, mix, mode)
                } else {
                    baseRecipe
                }
                val rendered = if (layers.isNotEmpty()) {
                    SceneMixer.synthesizeScene(synthesizer, r, params, layers, SoundRecipe.SYNTH_SAMPLE_RATE)
                } else {
                    synthesizer.synthesize(r, params, SoundRecipe.SYNTH_SAMPLE_RATE)
                }
                val w = DspMath.buildWaveformThumbnail(rendered, 96)
                val s = DspMath.computeAverageBandSpectrum(rendered, SoundRecipe.SYNTH_SAMPLE_RATE)
                Triple(rendered, w, s)
            }
            sessionSynthPcm = pcm
            _studio.update { cur ->
                (cur as? StudioStage.Ready)?.copy(
                    synthWaveform = wave,
                    synthBandSpectrum = spec,
                    isSynthesizing = false,
                ) ?: cur
            }
            if (autoPlay || (playback.value.isPlaying && playback.value.activeTag == "studio" && playback.value.activeSource == AudioSource.SYNTH)) {
                playStudio(AudioSource.SYNTH)
            }
        }
    }

    // ---- Playback ----

    fun selectAudioSource(source: AudioSource) {
        val cur = _studio.value as? StudioStage.Ready ?: return
        if (source == AudioSource.ORIGINAL && !cur.hasOriginalAudio) return
        val wasPlaying = playback.value.isPlaying && playback.value.activeTag == "studio"
        player.setActiveSource(source)
        if (wasPlaying) playStudio(source)
    }

    fun toggleStudioPlay() {
        val cur = playback.value
        if (cur.isPlaying && cur.activeTag == "studio") {
            player.stop()
        } else {
            playStudio(cur.activeSource)
        }
    }

    private fun playStudio(source: AudioSource) {
        stopBurst()
        val buf = when (source) {
            AudioSource.SYNTH -> sessionSynthPcm
            AudioSource.ORIGINAL -> sessionOriginalPcm ?: sessionSynthPcm
        } ?: return
        val effectiveSource = if (source == AudioSource.ORIGINAL && sessionOriginalPcm != null) {
            AudioSource.ORIGINAL
        } else {
            AudioSource.SYNTH
        }
        player.play(buf, SoundRecipe.SYNTH_SAMPLE_RATE, effectiveSource, tag = "studio", loop = playback.value.isLooping)
    }

    fun toggleLoop() {
        player.setLooping(!playback.value.isLooping)
    }

    fun stopAllPlayback() {
        stopBurst()
        player.stop()
    }

    // ---- Save & Rename ----

    fun saveCurrentPatch() {
        val cur = _studio.value as? StudioStage.Ready ?: return
        viewModelScope.launch {
            val id = repository.savePatch(cur.patchId, cur.name, cur.recipe, cur.params)
            _studio.update { (it as? StudioStage.Ready)?.copy(patchId = id, isSaved = true) ?: it }
            emitMessage(R.string.msg_saved_ok)
        }
    }

    fun renameCurrentPatch(newName: String) {
        val clean = newName.trim().take(64)
        if (clean.isEmpty()) return
        val cur = _studio.value as? StudioStage.Ready ?: return
        _studio.value = cur.copy(name = clean)
        cur.patchId?.let { id ->
            viewModelScope.launch { repository.rename(id, clean) }
        }
    }

    // ---- Export / Import JSON & WAV ----

    fun suggestedBaseSlug(): String {
        val name = (_studio.value as? StudioStage.Ready)?.name ?: "sonoforge"
        return AudioExporter.slugify(name)
    }

    fun currentBundleJson(): String? {
        val cur = _studio.value as? StudioStage.Ready ?: return null
        return exporter.serializeBundle(cur.name, effectiveRecipe(cur), cur.params)
    }

    fun exportStudioWav(uri: Uri) {
        val pcm = sessionSynthPcm ?: return
        viewModelScope.launch {
            val ok = exporter.exportWav(uri, pcm, SoundRecipe.SYNTH_SAMPLE_RATE)
            emitMessage(if (ok) R.string.msg_exported_wav else R.string.err_export_failed)
        }
    }

    fun exportVariationWav(uri: Uri, index: Int) {
        val cur = _studio.value as? StudioStage.Ready ?: return
        val item = _variations.value.items.firstOrNull { it.index == index } ?: return
        viewModelScope.launch {
            val pcm = variationAudioCache[index] ?: withContext(Dispatchers.Default) {
                synthesizer.synthesize(effectiveRecipe(cur), item.params, SoundRecipe.SYNTH_SAMPLE_RATE)
            }
            val ok = exporter.exportWav(uri, pcm, SoundRecipe.SYNTH_SAMPLE_RATE)
            emitMessage(if (ok) R.string.msg_exported_wav else R.string.err_export_failed)
        }
    }

    fun exportStudioJson(uri: Uri) {
        val cur = _studio.value as? StudioStage.Ready ?: return
        viewModelScope.launch {
            val r = withContext(Dispatchers.Default) { effectiveRecipe(cur) }
            val ok = exporter.exportJson(uri, cur.name, r, cur.params)
            emitMessage(if (ok) R.string.msg_exported_json else R.string.err_export_failed)
        }
    }

    fun exportGamePackZip(uri: Uri) {
        val cur = _studio.value as? StudioStage.Ready ?: return
        viewModelScope.launch {
            val r = withContext(Dispatchers.Default) { effectiveRecipe(cur) }
            val ok = exporter.exportGamePackZip(uri, cur.name, r, cur.params)
            emitMessage(if (ok) R.string.msg_exported_game_pack else R.string.err_export_failed)
        }
    }

    fun importRecipeJson(uri: Uri) {
        viewModelScope.launch {
            val bundle = exporter.importJson(uri)
            if (bundle == null) {
                emitMessage(R.string.err_invalid_json)
                return@launch
            }
            loadRecipeIntoStudio(
                patchId = null,
                name = bundle.name,
                recipe = bundle.recipe,
                params = bundle.params,
                original44k = null,
                isSaved = false,
                autoPlay = false,
            )
            emitMessage(R.string.msg_imported_json, bundle.name)
        }
    }

    // ---- Variations Batch Generator ----

    fun setVariationIntensity(intensity: MutationIntensity) {
        _variations.update {
            it.copy(intensity = intensity, ranges = MutationRanges.forIntensity(intensity))
        }
        regenerateVariations()
    }

    fun setVariationCount(count: Int) {
        _variations.update { it.copy(count = count.coerceIn(4, 12)) }
        regenerateVariations()
    }

    fun toggleRangesExpanded() {
        _variations.update { it.copy(rangesExpanded = !it.rangesExpanded) }
    }

    fun updateMutationRanges(transform: (MutationRanges) -> MutationRanges) {
        _variations.update { it.copy(ranges = transform(it.ranges)) }
    }

    fun regenerateVariations() {
        val cur = _studio.value as? StudioStage.Ready ?: return
        stopBurst()
        variationBatchJob?.cancel()
        variationAudioCache.clear()
        val cfg = _variations.value
        val batchSeed = seedCounter.nextLong()
        val paramsList = VariationGenerator.generateBatch(cur.params, cfg.count, cfg.ranges, batchSeed)
        val placeholders = paramsList.mapIndexed { idx, vp ->
            VariationItem(
                index = idx,
                params = vp,
                summary = VariationGenerator.formatDeltaSummary(cur.params, vp),
                waveform = cur.synthWaveform.filterIndexed { i, _ -> i % 2 == 0 },
                isSelected = true,
                isSynthesizing = true,
            )
        }
        _variations.update { it.copy(items = placeholders) }

        variationBatchJob = viewModelScope.launch {
            val recipe = withContext(Dispatchers.Default) { effectiveRecipe(cur) }
            for (idx in paramsList.indices) {
                if (!isActive) break
                val vp = paramsList[idx]
                // Render thumbnail waveform at internal 32 kHz first, full 44.1 kHz on tap/export
                val wave = withContext(Dispatchers.Default) {
                    val preview = synthesizer.synthesize(recipe, vp, SoundRecipe.ANALYSIS_SAMPLE_RATE)
                    DspMath.buildWaveformThumbnail(preview, 40)
                }
                _variations.update { st ->
                    st.copy(
                        items = st.items.map { item ->
                            if (item.index == idx) item.copy(waveform = wave, isSynthesizing = false) else item
                        }
                    )
                }
            }
        }
    }

    fun playVariation(index: Int) {
        val cur = _studio.value as? StudioStage.Ready ?: return
        val item = _variations.value.items.firstOrNull { it.index == index } ?: return
        stopBurst()
        val tag = "var_$index"
        viewModelScope.launch {
            val pcm = variationAudioCache[index] ?: withContext(Dispatchers.Default) {
                synthesizer.synthesize(effectiveRecipe(cur), item.params, SoundRecipe.SYNTH_SAMPLE_RATE).also {
                    variationAudioCache[index] = it
                }
            }
            player.play(pcm, SoundRecipe.SYNTH_SAMPLE_RATE, AudioSource.SYNTH, tag = tag, loop = false)
        }
    }

    fun toggleVariationSelected(index: Int) {
        _variations.update { st ->
            st.copy(items = st.items.map { if (it.index == index) it.copy(isSelected = !it.isSelected) else it })
        }
    }

    fun toggleSelectAllVariations() {
        _variations.update { st ->
            val allSelected = st.items.all { it.isSelected }
            st.copy(items = st.items.map { it.copy(isSelected = !allSelected) })
        }
    }

    fun loadVariationIntoStudio(index: Int) {
        val cur = _studio.value as? StudioStage.Ready ?: return
        val item = _variations.value.items.firstOrNull { it.index == index } ?: return
        val updated = cur.copy(params = item.params, isSaved = false, activePreset = null)
        _studio.value = updated
        resynthesizeStudio(updated, item.params, autoPlay = true)
        emitMessage(R.string.msg_loaded_variation, index + 1)
    }

    fun toggleBurstTest() {
        if (_variations.value.isBurstPlaying) {
            stopBurst()
            player.stop()
            return
        }
        val cur = _studio.value as? StudioStage.Ready ?: return
        val selected = _variations.value.items.filter { it.isSelected }.ifEmpty { _variations.value.items }
        if (selected.isEmpty()) return

        _variations.update { it.copy(isBurstPlaying = true) }
        burstJob = viewModelScope.launch {
            val recipe = withContext(Dispatchers.Default) { effectiveRecipe(cur) }
            val rng = SeededRng(System.nanoTime())
            var lastIdx = -1
            val shots = min(8, max(5, selected.size + 1))
            repeat(shots) {
                if (!isActive) return@launch
                val candidates = if (selected.size > 1) selected.filter { it.index != lastIdx } else selected
                val pick = candidates[(rng.nextLong().ushr(1) % candidates.size).toInt()]
                lastIdx = pick.index
                val pcm = variationAudioCache[pick.index] ?: withContext(Dispatchers.Default) {
                    synthesizer.synthesize(recipe, pick.params, SoundRecipe.SYNTH_SAMPLE_RATE).also {
                        variationAudioCache[pick.index] = it
                    }
                }
                player.play(pcm, SoundRecipe.SYNTH_SAMPLE_RATE, AudioSource.SYNTH, tag = "var_${pick.index}", loop = false)
                val waitMs = ((pcm.size * 1000L) / SoundRecipe.SYNTH_SAMPLE_RATE).coerceIn(180L, 1400L) + 120L
                delay(waitMs)
            }
            _variations.update { it.copy(isBurstPlaying = false) }
        }
    }

    private fun stopBurst() {
        burstJob?.cancel()
        burstJob = null
        _variations.update { if (it.isBurstPlaying) it.copy(isBurstPlaying = false) else it }
    }

    fun exportSelectedVariationsZip(uri: Uri) {
        val cur = _studio.value as? StudioStage.Ready ?: return
        val selected = _variations.value.items.filter { it.isSelected }
        if (selected.isEmpty()) {
            emitMessage(R.string.msg_select_one_variation)
            return
        }
        _variations.update { it.copy(isExporting = true) }
        viewModelScope.launch {
            val recipe = withContext(Dispatchers.Default) { effectiveRecipe(cur) }
            val ok = exporter.exportBatchZip(
                uri = uri,
                baseName = cur.name,
                recipe = recipe,
                baseParams = cur.params,
                variations = selected.map { it.index to it.params },
            )
            _variations.update { it.copy(isExporting = false) }
            if (ok) emitMessage(R.string.msg_exported_zip, selected.size)
            else emitMessage(R.string.err_export_failed)
        }
    }

    // ---- Library ----

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun setLibraryFilter(filter: LibraryFilter) {
        _libraryFilter.value = filter
    }

    fun quickPlayPatch(id: Long) {
        val tag = "lib_$id"
        if (playback.value.isPlaying && playback.value.activeTag == tag) {
            player.stop()
            return
        }
        stopBurst()
        viewModelScope.launch {
            val loaded = repository.loadPatch(id)
            if (loaded == null) {
                emitMessage(R.string.err_load_patch)
                return@launch
            }
            val pcm = withContext(Dispatchers.Default) {
                synthesizer.synthesize(loaded.recipe, loaded.params, SoundRecipe.SYNTH_SAMPLE_RATE)
            }
            player.play(pcm, SoundRecipe.SYNTH_SAMPLE_RATE, AudioSource.SYNTH, tag = tag, loop = false)
        }
    }

    fun openPatchInStudio(id: Long, onOpened: () -> Unit) {
        viewModelScope.launch {
            val loaded = repository.loadPatch(id)
            if (loaded == null) {
                emitMessage(R.string.err_load_patch)
                return@launch
            }
            loadRecipeIntoStudio(
                patchId = loaded.id,
                name = loaded.name,
                recipe = loaded.recipe,
                params = loaded.params,
                original44k = null,
                isSaved = true,
                autoPlay = false,
            )
            onOpened()
        }
    }

    fun togglePatchFavorite(id: Long, current: Boolean) {
        viewModelScope.launch { repository.toggleFavorite(id, !current) }
    }

    fun renamePatch(id: Long, newName: String) {
        viewModelScope.launch {
            repository.rename(id, newName)
            _studio.update { stage ->
                if (stage is StudioStage.Ready && stage.patchId == id) stage.copy(name = newName.trim().take(64))
                else stage
            }
        }
    }

    fun duplicatePatch(id: Long) {
        viewModelScope.launch {
            val copy = repository.duplicate(id)
            if (copy != null) emitMessage(R.string.msg_duplicated)
        }
    }

    fun deletePatch(id: Long) {
        viewModelScope.launch {
            if (playback.value.activeTag == "lib_$id") player.stop()
            repository.delete(id)
            _studio.update { stage ->
                if (stage is StudioStage.Ready && stage.patchId == id) stage.copy(patchId = null, isSaved = false)
                else stage
            }
            emitMessage(R.string.msg_deleted)
        }
    }

    override fun onCleared() {
        super.onCleared()
        recorder.requestStop()
        player.release()
    }

    private data class SynthSnapshot(
        val pcm: FloatArray,
        val synthWave: List<Float>,
        val origWave: List<Float>,
        val synthSpec: List<Float>,
        val sizeBytes: Int,
        val segments: SoundSegments,
        val events: List<DetectedEvent>,
    )

    private data class BakedSnapshot(
        val recipe: SoundRecipe,
        val segments: SoundSegments,
        val events: List<DetectedEvent>,
        val sizeBytes: Int,
        val pcm: FloatArray,
        val synthWave: List<Float>,
        val synthSpec: List<Float>,
    )

    class Factory(
        private val decoder: AudioDecoder,
        private val recorder: AudioRecorder,
        private val player: AudioPlayer,
        private val exporter: AudioExporter,
        private val repository: PatchRepository,
        private val themePrefs: ThemePreferences,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return SonoForgeViewModel(
                decoder = decoder,
                recorder = recorder,
                player = player,
                exporter = exporter,
                repository = repository,
                themePrefs = themePrefs,
            ) as T
        }
    }
}
