package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Casino
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FileOpen
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.dsp.EventDetector
import com.example.dsp.SceneMixer
import com.example.dsp.SegmentAnalyzer
import com.example.model.AnalysisStep
import com.example.model.AudioSource
import com.example.model.LockableParam
import com.example.model.MorphMode
import com.example.model.PlaybackState
import com.example.model.QuickPreset
import com.example.model.SavedPatchSummary
import com.example.model.SceneLayerState
import com.example.model.StudioStage
import com.example.model.StudioSubTab
import com.example.model.VariationParams
import com.example.model.VisualizerMode
import com.example.ui.components.CategoryBadge
import com.example.ui.components.DualWaveformCanvas
import com.example.ui.components.RenameRecipeDialog
import com.example.ui.components.SimilarityReportDialog
import com.example.ui.components.SpectrumBandsCanvas
import com.example.ui.theme.LocalLayerColors
import com.example.ui.theme.MonoSmallStyle
import com.example.ui.theme.MonoValueStyle

@Composable
fun StudioScreen(
    stage: StudioStage,
    playback: PlaybackState,
    libraryPatches: List<SavedPatchSummary>,
    onImportAudio: () -> Unit,
    onRecordMic: () -> Unit,
    onImportJson: () -> Unit,
    onDismissError: () -> Unit,
    onTogglePlay: () -> Unit,
    onSelectSource: (AudioSource) -> Unit,
    onToggleLoop: () -> Unit,
    onRerollSeed: () -> Unit,
    onSave: () -> Unit,
    onRename: (String) -> Unit,
    onExportWav: () -> Unit,
    onExportJson: () -> Unit,
    onExportGamePack: () -> Unit,
    onCopyJson: () -> Unit,
    onResetParams: () -> Unit,
    onUpdateLive: ((VariationParams) -> VariationParams) -> Unit,
    onCommit: () -> Unit,
    onUpdateAndSynthesize: (Boolean, (VariationParams) -> VariationParams) -> Unit,
    onToggleLock: (LockableParam) -> Unit,
    onApplyPreset: (QuickPreset) -> Unit,
    onSelectMorphPatch: (Long) -> Unit,
    onClearMorph: () -> Unit,
    onUpdateMorphMix: (Float) -> Unit,
    onUpdateMorphMode: (MorphMode) -> Unit,
    onCommitMorph: () -> Unit,
    onBakeMorph: () -> Unit,
    onAddSceneLayer: (Long) -> Unit,
    onUpdateSceneLayerLive: (Long, (SceneLayerState) -> SceneLayerState) -> Unit,
    onUpdateSceneLayerCommit: (Long, (SceneLayerState) -> SceneLayerState) -> Unit,
    onRemoveSceneLayer: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    when (stage) {
        is StudioStage.Empty -> EmptyStudioContent(
            onImportAudio = onImportAudio,
            onRecordMic = onRecordMic,
            onImportJson = onImportJson,
            modifier = modifier,
        )
        is StudioStage.Analyzing -> AnalyzingStudioContent(
            stage = stage,
            modifier = modifier,
        )
        is StudioStage.Error -> ErrorStudioContent(
            messageResId = stage.messageResId,
            onRetryImport = onImportAudio,
            onDismiss = onDismissError,
            modifier = modifier,
        )
        is StudioStage.Ready -> ReadyStudioContent(
            stage = stage,
            playback = playback,
            libraryPatches = libraryPatches,
            onImportAudio = onImportAudio,
            onTogglePlay = onTogglePlay,
            onSelectSource = onSelectSource,
            onToggleLoop = onToggleLoop,
            onRerollSeed = onRerollSeed,
            onSave = onSave,
            onRename = onRename,
            onExportWav = onExportWav,
            onExportJson = onExportJson,
            onExportGamePack = onExportGamePack,
            onCopyJson = onCopyJson,
            onResetParams = onResetParams,
            onUpdateLive = onUpdateLive,
            onCommit = onCommit,
            onUpdateAndSynthesize = onUpdateAndSynthesize,
            onToggleLock = onToggleLock,
            onApplyPreset = onApplyPreset,
            onSelectMorphPatch = onSelectMorphPatch,
            onClearMorph = onClearMorph,
            onUpdateMorphMix = onUpdateMorphMix,
            onUpdateMorphMode = onUpdateMorphMode,
            onCommitMorph = onCommitMorph,
            onBakeMorph = onBakeMorph,
            onAddSceneLayer = onAddSceneLayer,
            onUpdateSceneLayerLive = onUpdateSceneLayerLive,
            onUpdateSceneLayerCommit = onUpdateSceneLayerCommit,
            onRemoveSceneLayer = onRemoveSceneLayer,
            modifier = modifier,
        )
    }
}

@Composable
private fun EmptyStudioContent(
    onImportAudio: () -> Unit,
    onRecordMic: () -> Unit,
    onImportJson: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Box(
        contentAlignment = Alignment.TopCenter,
        modifier = modifier.fillMaxSize(),
    ) {
        LazyColumn(
            horizontalAlignment = Alignment.CenterHorizontally,
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 560.dp),
        ) {
            item {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    border = BorderStroke(1.dp, colors.outlineVariant),
                    color = colors.surface,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Image(
                        painter = painterResource(R.drawable.img_studio_hero_1797602327196),
                        contentDescription = stringResource(R.string.cd_studio_hero),
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(16f / 9f),
                    )
                }
            }
            item {
                Surface(
                    color = colors.primaryContainer.copy(alpha = 0.7f),
                    shape = RoundedCornerShape(999.dp),
                ) {
                    Text(
                        text = stringResource(R.string.studio_empty_badge),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onPrimaryContainer,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }
            item {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = stringResource(R.string.studio_empty_title),
                        style = MaterialTheme.typography.headlineMedium,
                        color = colors.onSurface,
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        text = stringResource(R.string.studio_empty_subtitle),
                        style = MaterialTheme.typography.bodyLarge,
                        color = colors.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            }
            item {
                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                ) {
                    Button(
                        onClick = onImportAudio,
                        shape = MaterialTheme.shapes.medium,
                        contentPadding = PaddingValues(vertical = 16.dp, horizontal = 20.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 56.dp)
                            .testTag("import_audio_button"),
                    ) {
                        Icon(Icons.Filled.AudioFile, contentDescription = null, modifier = Modifier.size(22.dp))
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = stringResource(R.string.action_import_audio),
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                    OutlinedButton(
                        onClick = onRecordMic,
                        shape = MaterialTheme.shapes.medium,
                        border = BorderStroke(1.5.dp, colors.outline),
                        contentPadding = PaddingValues(vertical = 14.dp, horizontal = 20.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 54.dp)
                            .testTag("record_mic_button"),
                    ) {
                        Icon(
                            Icons.Filled.Mic,
                            contentDescription = null,
                            tint = colors.secondary,
                            modifier = Modifier.size(22.dp),
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = stringResource(R.string.action_record_mic),
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.onSurface,
                        )
                    }
                    TextButton(
                        onClick = onImportJson,
                        modifier = Modifier
                            .align(Alignment.CenterHorizontally)
                            .heightIn(min = 48.dp)
                            .testTag("import_recipe_button"),
                    ) {
                        Icon(Icons.Outlined.FileOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.action_import_recipe))
                    }
                }
            }
        }
    }
}

@Composable
private fun AnalyzingStudioContent(
    stage: StudioStage.Analyzing,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val stepText = when (stage.step) {
        AnalysisStep.DECODE -> stringResource(R.string.analyzing_step_decode)
        AnalysisStep.PITCH -> stringResource(R.string.analyzing_step_pitch)
        AnalysisStep.FORMANTS -> stringResource(R.string.analyzing_step_formants)
        AnalysisStep.TRANSIENTS -> stringResource(R.string.analyzing_step_transients)
        AnalysisStep.PARTIALS -> stringResource(R.string.analyzing_step_partials)
        AnalysisStep.CALIBRATE -> stringResource(R.string.analyzing_step_calibrate)
        AnalysisStep.DONE -> stringResource(R.string.analyzing_step_done)
    }
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .fillMaxSize()
            .padding(24.dp),
    ) {
        Surface(
            color = colors.surface,
            shape = MaterialTheme.shapes.large,
            border = BorderStroke(1.dp, colors.outlineVariant),
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 420.dp),
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(28.dp),
            ) {
                CircularProgressIndicator(
                    progress = { stage.progress.coerceIn(0.05f, 1f) },
                    color = colors.primary,
                    trackColor = colors.surfaceContainerHigh,
                    strokeWidth = 5.dp,
                    modifier = Modifier.size(56.dp),
                )
                Spacer(modifier = Modifier.height(18.dp))
                Text(
                    text = stringResource(R.string.analyzing_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.onSurface,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = stage.fileName,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(modifier = Modifier.height(14.dp))
                LinearProgressIndicator(
                    progress = { stage.progress.coerceIn(0.05f, 1f) },
                    color = colors.primary,
                    trackColor = colors.surfaceContainerHigh,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(CircleShape),
                )
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = stepText,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun ErrorStudioContent(
    messageResId: Int,
    onRetryImport: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .fillMaxSize()
            .padding(24.dp),
    ) {
        Surface(
            color = colors.surface,
            shape = MaterialTheme.shapes.large,
            border = BorderStroke(1.dp, colors.error.copy(alpha = 0.4f)),
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 420.dp),
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(24.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.ErrorOutline,
                    contentDescription = null,
                    tint = colors.error,
                    modifier = Modifier.size(44.dp),
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = stringResource(messageResId),
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.onSurface,
                    textAlign = TextAlign.Center,
                )
                Spacer(modifier = Modifier.height(18.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = onDismiss) {
                        Text(stringResource(R.string.action_close))
                    }
                    Button(onClick = onRetryImport) {
                        Text(stringResource(R.string.action_import_audio))
                    }
                }
            }
        }
    }
}

@Composable
private fun ReadyStudioContent(
    stage: StudioStage.Ready,
    playback: PlaybackState,
    libraryPatches: List<SavedPatchSummary>,
    onImportAudio: () -> Unit,
    onTogglePlay: () -> Unit,
    onSelectSource: (AudioSource) -> Unit,
    onToggleLoop: () -> Unit,
    onRerollSeed: () -> Unit,
    onSave: () -> Unit,
    onRename: (String) -> Unit,
    onExportWav: () -> Unit,
    onExportJson: () -> Unit,
    onExportGamePack: () -> Unit,
    onCopyJson: () -> Unit,
    onResetParams: () -> Unit,
    onUpdateLive: ((VariationParams) -> VariationParams) -> Unit,
    onCommit: () -> Unit,
    onUpdateAndSynthesize: (Boolean, (VariationParams) -> VariationParams) -> Unit,
    onToggleLock: (LockableParam) -> Unit,
    onApplyPreset: (QuickPreset) -> Unit,
    onSelectMorphPatch: (Long) -> Unit,
    onClearMorph: () -> Unit,
    onUpdateMorphMix: (Float) -> Unit,
    onUpdateMorphMode: (MorphMode) -> Unit,
    onCommitMorph: () -> Unit,
    onBakeMorph: () -> Unit,
    onAddSceneLayer: (Long) -> Unit,
    onUpdateSceneLayerLive: (Long, (SceneLayerState) -> SceneLayerState) -> Unit,
    onUpdateSceneLayerCommit: (Long, (SceneLayerState) -> SceneLayerState) -> Unit,
    onRemoveSceneLayer: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val layers = LocalLayerColors.current
    var subTab by rememberSaveable { mutableStateOf(StudioSubTab.ESSENTIAL) }
    var vizMode by rememberSaveable { mutableStateOf(VisualizerMode.WAVEFORM) }
    var menuExpanded by remember { mutableStateOf(false) }
    var showRename by remember { mutableStateOf(false) }
    var showSimilarity by remember { mutableStateOf(false) }

    val isStudioPlaying = playback.isPlaying && playback.activeTag == "studio"
    val resolvedParams = SegmentAnalyzer.resolveGameDriver(stage.params)
    val segScale = SegmentAnalyzer.computeTimelineScale(stage.segments, resolvedParams)
    val effectiveDuration = when {
        stage.sceneLayers.isNotEmpty() -> SceneMixer.estimateSceneDurationSec(
            stage.recipe,
            stage.params,
            stage.sceneLayers,
        )
        stage.params.cloudEnabled -> stage.params.cloudDurationSec
        stage.params.rpmEnabled -> stage.params.rpmDurationSec
        stage.params.patternEnabled && stage.params.patternSteps.isNotEmpty() ->
            EventDetector.estimatePatternDurationSec(stage.recipe, stage.detectedEvents, stage.params)
        else -> (stage.recipe.durationSec * segScale / resolvedParams.speedFactor).coerceAtLeast(0.05f)
    }

    if (showRename) {
        RenameRecipeDialog(
            initialName = stage.name,
            onDismiss = { showRename = false },
            onConfirm = { newName ->
                onRename(newName)
                showRename = false
            },
        )
    }
    if (showSimilarity) {
        SimilarityReportDialog(
            report = stage.recipe.similarity,
            onDismiss = { showSimilarity = false },
        )
    }

    Box(
        contentAlignment = Alignment.TopCenter,
        modifier = modifier.fillMaxSize(),
    ) {
        LazyColumn(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 720.dp),
        ) {
            // 1. Recipe title, badges & quick actions
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { showRename = true }
                                .padding(horizontal = 4.dp)
                                .testTag("studio_title_button"),
                        ) {
                            Text(
                                text = stage.name,
                                style = MaterialTheme.typography.headlineSmall,
                                color = colors.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Icon(
                                imageVector = Icons.Filled.Edit,
                                contentDescription = stringResource(R.string.action_rename),
                                tint = colors.onSurfaceVariant,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                        FilledTonalButton(
                            onClick = onSave,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("save_patch_button"),
                        ) {
                            Icon(
                                imageVector = if (stage.isSaved) Icons.Filled.Check else Icons.Filled.Save,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(if (stage.isSaved) R.string.action_saved else R.string.action_save))
                        }
                        Box {
                            IconButton(
                                onClick = { menuExpanded = true },
                                modifier = Modifier.testTag("studio_more_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.MoreVert,
                                    contentDescription = stringResource(R.string.action_more),
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                            DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.action_export_wav)) },
                                    leadingIcon = { Icon(Icons.Outlined.Download, null) },
                                    onClick = { menuExpanded = false; onExportWav() },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.action_export_json)) },
                                    leadingIcon = { Icon(Icons.Outlined.Code, null) },
                                    onClick = { menuExpanded = false; onExportJson() },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.action_reset_params)) },
                                    leadingIcon = { Icon(Icons.Outlined.RestartAlt, null) },
                                    onClick = { menuExpanded = false; onResetParams() },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.action_new_sound)) },
                                    leadingIcon = { Icon(Icons.Outlined.FileOpen, null) },
                                    onClick = { menuExpanded = false; onImportAudio() },
                                )
                            }
                        }
                    }

                    // Compact status badge row
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        CategoryBadge(stage.recipe.categoryEnum)
                        Surface(
                            color = colors.primaryContainer.copy(alpha = 0.6f),
                            shape = RoundedCornerShape(8.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.badge_pure_synth),
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.onPrimaryContainer,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                        Spacer(modifier = Modifier.weight(1f))
                        Surface(
                            onClick = { showSimilarity = true },
                            color = colors.surfaceContainerLow,
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, colors.outlineVariant),
                            modifier = Modifier.testTag("similarity_badge_button"),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.badge_similarity, stage.recipe.similarity.overallPercent),
                                    style = MonoSmallStyle,
                                    color = colors.onSurface,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Icon(
                                    imageVector = Icons.Outlined.Info,
                                    contentDescription = null,
                                    tint = colors.onSurfaceVariant,
                                    modifier = Modifier.size(14.dp),
                                )
                            }
                        }
                    }
                }
            }

            // 2. Interactive A/B Visualizer & Transport Card
            item {
                Surface(
                    color = colors.surface,
                    shape = MaterialTheme.shapes.large,
                    border = BorderStroke(1.dp, colors.outlineVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                InlineLegend(stringResource(R.string.legend_synth), colors.primary)
                                if (stage.hasOriginalAudio) {
                                    InlineLegend(stringResource(R.string.legend_original), layers.originalTrace)
                                }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (stage.isSynthesizing) {
                                    Text(
                                        text = stringResource(R.string.synth_busy),
                                        style = MonoSmallStyle,
                                        color = colors.secondary,
                                        modifier = Modifier.padding(end = 6.dp),
                                    )
                                }
                                IconButton(
                                    onClick = { vizMode = VisualizerMode.WAVEFORM },
                                    modifier = Modifier.testTag("viz_mode_waveform"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.GraphicEq,
                                        contentDescription = stringResource(R.string.viz_waveform),
                                        tint = if (vizMode == VisualizerMode.WAVEFORM) colors.primary else colors.onSurfaceVariant,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                                IconButton(
                                    onClick = { vizMode = VisualizerMode.SPECTRUM },
                                    modifier = Modifier.testTag("viz_mode_spectrum"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.BarChart,
                                        contentDescription = stringResource(R.string.viz_spectrum),
                                        tint = if (vizMode == VisualizerMode.SPECTRUM) colors.primary else colors.onSurfaceVariant,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                        }

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(116.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(colors.surfaceContainerLow)
                                .padding(horizontal = 8.dp, vertical = 8.dp),
                        ) {
                            if (vizMode == VisualizerMode.WAVEFORM) {
                                DualWaveformCanvas(
                                    originalWave = stage.originalWaveform,
                                    synthWave = stage.synthWaveform,
                                    hasOriginal = stage.hasOriginalAudio,
                                    activeSource = playback.activeSource,
                                    playheadProgress = if (isStudioPlaying) playback.progress else 0f,
                                    isPlaying = isStudioPlaying,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            } else {
                                SpectrumBandsCanvas(
                                    originalBands = stage.recipe.sourceBandSpectrum,
                                    synthBands = stage.synthBandSpectrum,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(6.dp))
                        Row(
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = stringResource(R.string.duration_label, effectiveDuration),
                                style = MonoSmallStyle,
                                color = colors.onSurfaceVariant,
                            )
                            Text(
                                text = if (!stage.hasOriginalAudio) {
                                    stringResource(R.string.source_original_unavailable)
                                } else {
                                    stringResource(R.string.seed_label, stage.params.seed)
                                },
                                style = MonoSmallStyle,
                                color = colors.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        // A/B Source selector + Transport
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            SingleChoiceSegmentedButtonRow(
                                modifier = Modifier.weight(1f),
                            ) {
                                SegmentedButton(
                                    selected = playback.activeSource == AudioSource.SYNTH || !stage.hasOriginalAudio,
                                    onClick = { onSelectSource(AudioSource.SYNTH) },
                                    shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                                    modifier = Modifier.testTag("source_synth_button"),
                                ) {
                                    Text(
                                        text = stringResource(R.string.source_synth),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                SegmentedButton(
                                    selected = playback.activeSource == AudioSource.ORIGINAL && stage.hasOriginalAudio,
                                    onClick = { onSelectSource(AudioSource.ORIGINAL) },
                                    enabled = stage.hasOriginalAudio,
                                    shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                                    modifier = Modifier.testTag("source_original_button"),
                                ) {
                                    Text(
                                        text = stringResource(R.string.source_original),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }

                            FilledTonalIconButton(
                                onClick = onToggleLoop,
                                colors = IconButtonDefaults.filledTonalIconButtonColors(
                                    containerColor = if (playback.isLooping) colors.primaryContainer else colors.surfaceContainerLow,
                                    contentColor = if (playback.isLooping) colors.primary else colors.onSurfaceVariant,
                                ),
                                modifier = Modifier.testTag("loop_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Repeat,
                                    contentDescription = stringResource(R.string.cd_loop),
                                    modifier = Modifier.size(20.dp),
                                )
                            }

                            FilledTonalIconButton(
                                onClick = onRerollSeed,
                                colors = IconButtonDefaults.filledTonalIconButtonColors(
                                    containerColor = colors.secondaryContainer,
                                    contentColor = colors.secondary,
                                ),
                                modifier = Modifier.testTag("reroll_seed_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Casino,
                                    contentDescription = stringResource(R.string.cd_reroll_seed),
                                    modifier = Modifier.size(22.dp),
                                )
                            }

                            Button(
                                onClick = onTogglePlay,
                                shape = CircleShape,
                                contentPadding = PaddingValues(0.dp),
                                modifier = Modifier
                                    .size(52.dp)
                                    .testTag("studio_play_button"),
                            ) {
                                Icon(
                                    imageVector = if (isStudioPlaying) Icons.Filled.Stop else Icons.Filled.PlayArrow,
                                    contentDescription = stringResource(if (isStudioPlaying) R.string.cd_stop else R.string.cd_play),
                                    modifier = Modifier.size(28.dp),
                                )
                            }
                        }
                    }
                }
            }

            // 3. Control Sub-Tabs (Base / Forge / Couches / ADN)
            item {
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    StudioSubTab.entries.forEachIndexed { idx, tab ->
                        val labelRes = when (tab) {
                            StudioSubTab.ESSENTIAL -> R.string.tab_base
                            StudioSubTab.FORGE -> R.string.tab_forge
                            StudioSubTab.LAYERS -> R.string.tab_layers
                            StudioSubTab.DNA -> R.string.tab_dna
                        }
                        SegmentedButton(
                            selected = subTab == tab,
                            onClick = { subTab = tab },
                            shape = SegmentedButtonDefaults.itemShape(index = idx, count = StudioSubTab.entries.size),
                            modifier = Modifier.testTag("studio_tab_${tab.name.lowercase()}"),
                        ) {
                            Text(
                                text = stringResource(labelRes),
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            // 4. Active Sub-Tab Body
            item {
                when (subTab) {
                    StudioSubTab.ESSENTIAL -> EssentialTabContent(
                        stage = stage,
                        onUpdateLive = onUpdateLive,
                        onCommit = onCommit,
                        onUpdateAndSynthesize = onUpdateAndSynthesize,
                        onToggleLock = onToggleLock,
                        onApplyPreset = onApplyPreset,
                    )
                    StudioSubTab.FORGE -> ProceduralTabContent(
                        stage = stage,
                        libraryPatches = libraryPatches,
                        onUpdateLive = onUpdateLive,
                        onCommit = onCommit,
                        onUpdateAndSynthesize = onUpdateAndSynthesize,
                        onSelectMorphPatch = onSelectMorphPatch,
                        onClearMorph = onClearMorph,
                        onUpdateMorphMix = onUpdateMorphMix,
                        onUpdateMorphMode = onUpdateMorphMode,
                        onCommitMorph = onCommitMorph,
                        onBakeMorph = onBakeMorph,
                        onExportGamePack = onExportGamePack,
                        onAddSceneLayer = onAddSceneLayer,
                        onUpdateSceneLayerLive = onUpdateSceneLayerLive,
                        onUpdateSceneLayerCommit = onUpdateSceneLayerCommit,
                        onRemoveSceneLayer = onRemoveSceneLayer,
                    )
                    StudioSubTab.LAYERS -> LayersTabContent(
                        stage = stage,
                        onUpdateLive = onUpdateLive,
                        onCommit = onCommit,
                        onUpdateAndSynthesize = onUpdateAndSynthesize,
                    )
                    StudioSubTab.DNA -> DnaTabContent(
                        stage = stage,
                        onExportJson = onExportJson,
                        onCopyJson = onCopyJson,
                    )
                }
            }

            item { Spacer(modifier = Modifier.height(16.dp)) }
        }
    }
}

@Composable
private fun InlineLegend(label: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(color),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
