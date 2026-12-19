package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.MergeType
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.AcousticSpace
import com.example.model.ContourMode
import com.example.model.MorphMode
import com.example.model.SavedPatchSummary
import com.example.model.SceneLayerState
import com.example.model.SoundSegments
import com.example.model.StudioStage
import com.example.model.VariationParams
import com.example.ui.components.CategoryBadge
import com.example.ui.components.CompactSliderRow
import com.example.ui.theme.LocalLayerColors
import com.example.ui.theme.MonoSmallStyle
import com.example.ui.theme.MonoValueStyle
import kotlin.math.roundToInt

private enum class ForgeSection {
    SPACE,
    RHYTHM,
    ENGINE,
    MIX,
}

private fun contourLabelRes(mode: ContourMode): Int = when (mode) {
    ContourMode.ORIGINAL -> R.string.contour_original
    ContourMode.RISE -> R.string.contour_rise
    ContourMode.FALL -> R.string.contour_fall
    ContourMode.ARCH -> R.string.contour_arch
    ContourMode.DIP -> R.string.contour_dip
    ContourMode.ROBOTIC -> R.string.contour_robotic
    ContourMode.TREMBLE -> R.string.contour_tremble
}

private fun morphModeLabelRes(mode: MorphMode): Int = when (mode) {
    MorphMode.BLEND -> R.string.morph_mode_blend
    MorphMode.CROSS_ATTACK -> R.string.morph_mode_attack
    MorphMode.VOCODER_X -> R.string.morph_mode_cross
}

@Composable
fun ProceduralTabContent(
    stage: StudioStage.Ready,
    libraryPatches: List<SavedPatchSummary>,
    onUpdateLive: ((VariationParams) -> VariationParams) -> Unit,
    onCommit: () -> Unit,
    onUpdateAndSynthesize: (Boolean, (VariationParams) -> VariationParams) -> Unit,
    onSelectMorphPatch: (Long) -> Unit,
    onClearMorph: () -> Unit,
    onUpdateMorphMix: (Float) -> Unit,
    onUpdateMorphMode: (MorphMode) -> Unit,
    onCommitMorph: () -> Unit,
    onBakeMorph: () -> Unit,
    onExportGamePack: () -> Unit,
    onAddSceneLayer: (Long) -> Unit,
    onUpdateSceneLayerLive: (Long, (SceneLayerState) -> SceneLayerState) -> Unit,
    onUpdateSceneLayerCommit: (Long, (SceneLayerState) -> SceneLayerState) -> Unit,
    onRemoveSceneLayer: (Long) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val layers = LocalLayerColors.current
    val p = stage.params
    val seg = stage.segments
    var showPicker by remember { mutableStateOf(false) }
    var activeSection by rememberSaveable { mutableStateOf(ForgeSection.SPACE) }

    val spaceActive = p.acousticSpaceEnum != AcousticSpace.NONE ||
        p.distanceMeters > 0.5f ||
        p.occlusion > 0.02f ||
        p.dopplerEnabled ||
        p.hordeCount > 1
    val rhythmActive = p.patternEnabled || p.cloudEnabled
    val engineActive = p.useGameDriver ||
        p.rpmEnabled ||
        p.loopBodyCount > 1 ||
        p.contourModeEnum != ContourMode.ORIGINAL ||
        p.formantDrift > 0.02f ||
        p.timeWarp > 0.02f
    val mixActive = stage.sceneLayers.isNotEmpty() || stage.morphTargetRecipe != null

    if (showPicker) {
        MorphLibraryPickerDialog(
            patches = libraryPatches.filter { it.id != stage.patchId },
            onDismiss = { showPicker = false },
            onPick = { id ->
                showPicker = false
                onSelectMorphPatch(id)
            },
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Section switcher keeps mobile Forge compact and scannable
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(end = 4.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            items(ForgeSection.entries) { section ->
                val labelRes = when (section) {
                    ForgeSection.SPACE -> R.string.forge_sec_space
                    ForgeSection.RHYTHM -> R.string.forge_sec_rhythm
                    ForgeSection.ENGINE -> R.string.forge_sec_engine
                    ForgeSection.MIX -> R.string.forge_sec_mix
                }
                val isSectionActive = when (section) {
                    ForgeSection.SPACE -> spaceActive
                    ForgeSection.RHYTHM -> rhythmActive
                    ForgeSection.ENGINE -> engineActive
                    ForgeSection.MIX -> mixActive
                }
                val selected = activeSection == section
                FilterChip(
                    selected = selected,
                    onClick = { activeSection = section },
                    label = { Text(stringResource(labelRes)) },
                    leadingIcon = if (isSectionActive) {
                        {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(if (selected) colors.onSecondaryContainer else colors.primary),
                            )
                        }
                    } else {
                        null
                    },
                    modifier = Modifier.testTag("forge_section_${section.name.lowercase()}"),
                )
            }
        }

        if (activeSection == ForgeSection.SPACE) {
            SpatialSectionCards(
                params = p,
                onUpdateLive = onUpdateLive,
                onCommit = onCommit,
                onUpdateAndSynthesize = onUpdateAndSynthesize,
            )
        }

        if (activeSection == ForgeSection.RHYTHM) {
            SequencerCard(
                stage = stage,
                onUpdateLive = onUpdateLive,
                onCommit = onCommit,
                onUpdateAndSynthesize = onUpdateAndSynthesize,
            )
            CloudCard(
                params = p,
                onUpdateLive = onUpdateLive,
                onCommit = onCommit,
                onUpdateAndSynthesize = onUpdateAndSynthesize,
            )
        }

        if (activeSection == ForgeSection.ENGINE) {
        // 1. Live Game Driver (Intensity 0..1)
        Surface(
            color = if (p.useGameDriver) colors.primaryContainer.copy(alpha = 0.45f) else colors.surface,
            shape = MaterialTheme.shapes.large,
            border = BorderStroke(1.dp, if (p.useGameDriver) colors.primary.copy(alpha = 0.45f) else colors.outlineVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Filled.SportsEsports,
                        contentDescription = null,
                        tint = colors.primary,
                        modifier = Modifier.size(22.dp),
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.forge_driver_title),
                            style = MaterialTheme.typography.titleSmall,
                            color = colors.onSurface,
                        )
                        Text(
                            text = stringResource(R.string.forge_driver_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = p.useGameDriver,
                        onCheckedChange = { enabled ->
                            onUpdateAndSynthesize(true) { it.copy(useGameDriver = enabled) }
                        },
                        modifier = Modifier.testTag("game_driver_switch"),
                    )
                }
                AnimatedVisibility(visible = p.useGameDriver) {
                    Column {
                        CompactSliderRow(
                            label = stringResource(R.string.forge_driver_intensity),
                            valueText = stringResource(R.string.unit_percent, (p.gameIntensity * 100f).roundToInt()),
                            value = p.gameIntensity,
                            valueRange = 0f..1f,
                            onValueChange = { v -> onUpdateLive { it.copy(gameIntensity = v) } },
                            onValueChangeFinished = onCommit,
                            accentColor = colors.primary,
                        )
                        Row(
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(stringResource(R.string.forge_driver_soft), style = MonoSmallStyle, color = colors.onSurfaceVariant)
                            Text(stringResource(R.string.forge_driver_hard), style = MonoSmallStyle, color = colors.onSurfaceVariant)
                        }
                    }
                }
            }
        }

        // 2. Continuous RPM / Engine / Hum Loop
        Surface(
            color = if (p.rpmEnabled) colors.tertiaryContainer.copy(alpha = 0.30f) else colors.surface,
            shape = MaterialTheme.shapes.large,
            border = BorderStroke(1.dp, if (p.rpmEnabled) colors.tertiary.copy(alpha = 0.45f) else colors.outlineVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Filled.Speed,
                        contentDescription = null,
                        tint = layers.sub,
                        modifier = Modifier.size(22.dp),
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.rpm_title),
                            style = MaterialTheme.typography.titleSmall,
                            color = colors.onSurface,
                        )
                        Text(
                            text = stringResource(R.string.rpm_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = p.rpmEnabled,
                        onCheckedChange = { enabled ->
                            onUpdateAndSynthesize(true) { it.copy(rpmEnabled = enabled) }
                        },
                        modifier = Modifier.testTag("rpm_switch"),
                    )
                }
                AnimatedVisibility(visible = p.rpmEnabled) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        CompactSliderRow(
                            label = stringResource(R.string.rpm_level),
                            valueText = stringResource(R.string.unit_percent, (p.rpmLevel * 100f).roundToInt()),
                            value = p.rpmLevel,
                            valueRange = 0f..1f,
                            onValueChange = { v -> onUpdateLive { it.copy(rpmLevel = v) } },
                            onValueChangeFinished = onCommit,
                            accentColor = layers.sub,
                        )
                        CompactSliderRow(
                            label = stringResource(R.string.rpm_duration),
                            valueText = stringResource(R.string.unit_seconds, p.rpmDurationSec),
                            value = p.rpmDurationSec,
                            valueRange = 0.8f..5.0f,
                            onValueChange = { v -> onUpdateLive { it.copy(rpmDurationSec = v) } },
                            onValueChangeFinished = onCommit,
                            accentColor = layers.modal,
                        )
                    }
                }
            }
        }

        // 3. Attack / Body / Tail Structure & Seamless Looping
        Surface(
            color = colors.surface,
            shape = MaterialTheme.shapes.large,
            border = BorderStroke(1.dp, colors.outlineVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.GraphicEq, contentDescription = null, tint = layers.transients, modifier = Modifier.size(20.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.forge_segments_title),
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                }

                SegmentStructureBar(
                    segments = seg,
                    durationSec = stage.recipe.durationSec,
                    modifier = Modifier.fillMaxWidth(),
                )

                CompactSliderRow(
                    label = stringResource(R.string.forge_seg_attack),
                    valueText = stringResource(R.string.unit_speed, p.attackScale),
                    value = p.attackScale,
                    valueRange = 0.3f..2.5f,
                    onValueChange = { v -> onUpdateLive { it.copy(attackScale = v) } },
                    onValueChangeFinished = onCommit,
                    accentColor = layers.transients,
                )
                CompactSliderRow(
                    label = stringResource(R.string.forge_seg_body),
                    valueText = stringResource(R.string.unit_speed, p.bodyScale),
                    value = p.bodyScale,
                    valueRange = 0.3f..3.0f,
                    onValueChange = { v -> onUpdateLive { it.copy(bodyScale = v) } },
                    onValueChangeFinished = onCommit,
                    accentColor = layers.vocal,
                )
                CompactSliderRow(
                    label = stringResource(R.string.forge_seg_tail),
                    valueText = stringResource(R.string.unit_speed, p.tailScale),
                    value = p.tailScale,
                    valueRange = 0.2f..3.0f,
                    onValueChange = { v -> onUpdateLive { it.copy(tailScale = v) } },
                    onValueChangeFinished = onCommit,
                    accentColor = layers.modal,
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Filled.Repeat, contentDescription = null, tint = colors.primary, modifier = Modifier.size(18.dp))
                    Text(
                        text = stringResource(R.string.forge_loop_body),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurface,
                    )
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(listOf(1, 2, 3, 4, 6)) { count ->
                        FilterChip(
                            selected = p.loopBodyCount == count,
                            onClick = { onUpdateAndSynthesize(true) { it.copy(loopBodyCount = count) } },
                            label = { Text("×$count", style = MonoSmallStyle) },
                            modifier = Modifier.testTag("loop_body_$count"),
                        )
                    }
                }
            }
        }

        // 3. Structural Mutations (rewrite contours & evolve timbre per take)
        Surface(
            color = colors.surface,
            shape = MaterialTheme.shapes.large,
            border = BorderStroke(1.dp, colors.outlineVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = layers.noise, modifier = Modifier.size(20.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.forge_mutations_title),
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.onSurface,
                    )
                }
                Text(
                    text = stringResource(R.string.forge_contour_label),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(end = 6.dp),
                ) {
                    items(ContourMode.entries) { mode ->
                        FilterChip(
                            selected = p.contourModeEnum == mode,
                            onClick = {
                                onUpdateAndSynthesize(true) { cur ->
                                    cur.copy(
                                        contourMode = mode.name,
                                        contourDepth = if (mode == ContourMode.ORIGINAL) 0f else cur.contourDepth.coerceAtLeast(0.55f),
                                    )
                                }
                            },
                            label = { Text(stringResource(contourLabelRes(mode))) },
                            modifier = Modifier.testTag("contour_${mode.name.lowercase()}"),
                        )
                    }
                }
                AnimatedVisibility(visible = p.contourModeEnum != ContourMode.ORIGINAL) {
                    CompactSliderRow(
                        label = stringResource(R.string.forge_contour_depth),
                        valueText = stringResource(R.string.unit_percent, (p.contourDepth * 100f).roundToInt()),
                        value = p.contourDepth,
                        valueRange = 0f..1f,
                        onValueChange = { v -> onUpdateLive { it.copy(contourDepth = v) } },
                        onValueChangeFinished = onCommit,
                        accentColor = layers.vocal,
                    )
                }
                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))
                CompactSliderRow(
                    label = stringResource(R.string.forge_formant_drift),
                    valueText = stringResource(R.string.unit_percent, (p.formantDrift * 100f).roundToInt()),
                    value = p.formantDrift,
                    valueRange = 0f..1f,
                    onValueChange = { v -> onUpdateLive { it.copy(formantDrift = v) } },
                    onValueChangeFinished = onCommit,
                    accentColor = layers.noise,
                )
                CompactSliderRow(
                    label = stringResource(R.string.forge_time_warp),
                    valueText = stringResource(R.string.unit_percent, (p.timeWarp * 100f).roundToInt()),
                    value = p.timeWarp,
                    valueRange = 0f..1f,
                    onValueChange = { v -> onUpdateLive { it.copy(timeWarp = v) } },
                    onValueChangeFinished = onCommit,
                    accentColor = layers.sub,
                )
            }
        }
        }

        if (activeSection == ForgeSection.MIX) {
        // 1. Multi-Recipe Scene Assembler
        SceneAssemblerCard(
            currentPatchId = stage.patchId,
            layers = stage.sceneLayers,
            libraryPatches = libraryPatches,
            onAddLayer = onAddSceneLayer,
            onUpdateLayerLive = onUpdateSceneLayerLive,
            onUpdateLayerCommit = onUpdateSceneLayerCommit,
            onRemoveLayer = onRemoveSceneLayer,
        )

        // 2. Recipe Morphing & Cross-Hybridization
        Surface(
            color = colors.surface,
            shape = MaterialTheme.shapes.large,
            border = BorderStroke(1.dp, colors.outlineVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.MergeType, contentDescription = null, tint = colors.secondary, modifier = Modifier.size(22.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.forge_morph_title),
                            style = MaterialTheme.typography.titleSmall,
                            color = colors.onSurface,
                        )
                        Text(
                            text = stringResource(R.string.forge_morph_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                    if (stage.morphTargetRecipe != null) {
                        IconButton(onClick = onClearMorph) {
                            Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.action_cancel))
                        }
                    }
                }

                if (stage.morphTargetRecipe == null) {
                    OutlinedButton(
                        onClick = { showPicker = true },
                        enabled = libraryPatches.any { it.id != stage.patchId },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("morph_pick_button"),
                    ) {
                        Icon(Icons.Filled.LibraryMusic, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(stringResource(R.string.forge_morph_pick))
                    }
                    if (libraryPatches.none { it.id != stage.patchId }) {
                        Text(
                            text = stringResource(R.string.forge_morph_empty_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                } else {
                    Surface(
                        color = colors.secondaryContainer.copy(alpha = 0.55f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = stringResource(R.string.forge_morph_active, stage.name, stage.morphTargetName ?: "B"),
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.onSecondaryContainer,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        )
                    }
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        MorphMode.entries.forEachIndexed { idx, mode ->
                            SegmentedButton(
                                selected = stage.morphMode == mode,
                                onClick = { onUpdateMorphMode(mode) },
                                shape = SegmentedButtonDefaults.itemShape(idx, MorphMode.entries.size),
                                modifier = Modifier.testTag("morph_mode_${mode.name.lowercase()}"),
                            ) {
                                Text(stringResource(morphModeLabelRes(mode)), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                    CompactSliderRow(
                        label = stringResource(R.string.forge_morph_mix),
                        valueText = stringResource(R.string.unit_percent, (stage.morphMix * 100f).roundToInt()),
                        value = stage.morphMix,
                        valueRange = 0f..1f,
                        onValueChange = onUpdateMorphMix,
                        onValueChangeFinished = onCommitMorph,
                        accentColor = colors.secondary,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = { showPicker = true },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        ) {
                            Text(stringResource(R.string.forge_morph_change), maxLines = 1)
                        }
                        FilledTonalButton(
                            onClick = onBakeMorph,
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("morph_bake_button"),
                        ) {
                            Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.forge_morph_bake), maxLines = 1)
                        }
                    }
                }
            }
        }

        // 5. Real-Time Game Runtime Pack Export
        Surface(
            color = colors.surface,
            shape = MaterialTheme.shapes.large,
            border = BorderStroke(1.dp, colors.outlineVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = stringResource(R.string.forge_export_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.onSurface,
                )
                Text(
                    text = stringResource(R.string.forge_export_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
                Button(
                    onClick = onExportGamePack,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 50.dp)
                        .testTag("export_game_pack_button"),
                ) {
                    Icon(Icons.Filled.FolderZip, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.forge_export_action))
                }
            }
        }
        }
    }
}

@Composable
private fun SegmentStructureBar(
    segments: SoundSegments,
    durationSec: Float,
    modifier: Modifier = Modifier,
) {
    val layers = LocalLayerColors.current
    val atkFrac = segments.attackEndNorm.coerceIn(0.05f, 0.45f)
    val bdyEnd = segments.bodyEndNorm.coerceIn(atkFrac + 0.1f, 0.95f)
    val bdyFrac = bdyEnd - atkFrac
    val tailFrac = 1f - bdyEnd

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(14.dp)
                .clip(RoundedCornerShape(7.dp)),
        ) {
            val w = size.width
            val h = size.height
            drawRect(layers.transients, topLeft = Offset.Zero, size = Size(w * atkFrac, h))
            drawRect(layers.vocal, topLeft = Offset(w * atkFrac, 0f), size = Size(w * bdyFrac, h))
            drawRect(layers.modal, topLeft = Offset(w * bdyEnd, 0f), size = Size(w * tailFrac, h))
        }
        Row(
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = "A ${(atkFrac * durationSec * 1000).roundToInt()} ms",
                style = MonoSmallStyle,
                color = layers.transients,
            )
            Text(
                text = "C ${(bdyFrac * durationSec * 1000).roundToInt()} ms",
                style = MonoSmallStyle,
                color = layers.vocal,
            )
            Text(
                text = "Q ${(tailFrac * durationSec * 1000).roundToInt()} ms",
                style = MonoSmallStyle,
                color = layers.modal,
            )
        }
    }
}

@Composable
fun MorphLibraryPickerDialog(
    patches: List<SavedPatchSummary>,
    onDismiss: () -> Unit,
    onPick: (Long) -> Unit,
    titleRes: Int = R.string.forge_morph_dialog_title,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(titleRes)) },
        text = {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.heightIn(max = 320.dp),
            ) {
                items(patches, key = { it.id }) { patch ->
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onPick(patch.id) },
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = patch.name,
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = String.format(java.util.Locale.FRANCE, "%.2f s · %d %%", patch.durationMs / 1000f, patch.similarityPercent),
                                    style = MonoValueStyle,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            CategoryBadge(patch.category)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}
