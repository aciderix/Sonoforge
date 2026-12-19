package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Grain
import androidx.compose.material.icons.outlined.Verified
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.LockableParam
import com.example.model.QuickPreset
import com.example.model.StudioStage
import com.example.model.VariationParams
import com.example.ui.components.CompactSliderRow
import com.example.ui.components.DnaTrajectoryCanvas
import com.example.ui.components.LayerControlCard
import com.example.ui.components.LockedSliderRow
import com.example.ui.theme.LocalLayerColors
import com.example.ui.theme.MonoValueStyle
import kotlin.math.abs
import kotlin.math.roundToInt

private fun presetLabelRes(preset: QuickPreset): Int = when (preset) {
    QuickPreset.FAITHFUL -> R.string.preset_faithful
    QuickPreset.GIANT -> R.string.preset_giant
    QuickPreset.CREATURE -> R.string.preset_creature
    QuickPreset.WHISPER -> R.string.preset_whisper
    QuickPreset.ROBOT -> R.string.preset_robot
    QuickPreset.METALLIC -> R.string.preset_metallic
    QuickPreset.SNAPPY -> R.string.preset_snappy
    QuickPreset.DISTANT -> R.string.preset_distant
}

@Composable
fun EssentialTabContent(
    stage: StudioStage.Ready,
    onUpdateLive: ((VariationParams) -> VariationParams) -> Unit,
    onCommit: () -> Unit,
    onUpdateAndSynthesize: (Boolean, (VariationParams) -> VariationParams) -> Unit,
    onToggleLock: (LockableParam) -> Unit,
    onApplyPreset: (QuickPreset) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val layers = LocalLayerColors.current
    val p = stage.params

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Quick creative transforms
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = stringResource(R.string.presets_title),
                style = MaterialTheme.typography.titleSmall,
                color = colors.onSurfaceVariant,
            )
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(end = 8.dp),
            ) {
                items(QuickPreset.entries) { preset ->
                    FilterChip(
                        selected = stage.activePreset == preset,
                        onClick = { onApplyPreset(preset) },
                        label = { Text(stringResource(presetLabelRes(preset))) },
                        modifier = Modifier.testTag("preset_${preset.name.lowercase()}"),
                    )
                }
            }
        }

        // 6 primary semantic macros
        Surface(
            color = colors.surface,
            shape = MaterialTheme.shapes.large,
            border = BorderStroke(1.dp, colors.outlineVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                LockedSliderRow(
                    label = stringResource(R.string.macro_pitch),
                    valueText = stringResource(R.string.unit_semitones, p.pitchSemitones),
                    value = p.pitchSemitones,
                    valueRange = -12f..12f,
                    isLocked = p.isLocked(LockableParam.PITCH),
                    isModified = abs(p.pitchSemitones) > 0.05f,
                    onValueChange = { v -> onUpdateLive { it.copy(pitchSemitones = v) } },
                    onValueChangeFinished = onCommit,
                    onReset = { onUpdateAndSynthesize(false) { it.copy(pitchSemitones = 0f) } },
                    onToggleLock = { onToggleLock(LockableParam.PITCH) },
                    testTagPrefix = "macro_pitch",
                    accentColor = colors.primary,
                )
                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))
                LockedSliderRow(
                    label = stringResource(R.string.macro_formant),
                    valueText = stringResource(R.string.unit_percent_signed, (p.formantShift * 100f).roundToInt()),
                    value = p.formantShift,
                    valueRange = -0.45f..0.45f,
                    isLocked = p.isLocked(LockableParam.FORMANT),
                    isModified = abs(p.formantShift) > 0.01f,
                    onValueChange = { v -> onUpdateLive { it.copy(formantShift = v) } },
                    onValueChangeFinished = onCommit,
                    onReset = { onUpdateAndSynthesize(false) { it.copy(formantShift = 0f) } },
                    onToggleLock = { onToggleLock(LockableParam.FORMANT) },
                    testTagPrefix = "macro_formant",
                    accentColor = layers.vocal,
                )
                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))
                LockedSliderRow(
                    label = stringResource(R.string.macro_speed),
                    valueText = stringResource(R.string.unit_speed, p.speedFactor),
                    value = p.speedFactor,
                    valueRange = 0.5f..2.0f,
                    isLocked = p.isLocked(LockableParam.SPEED),
                    isModified = abs(p.speedFactor - 1f) > 0.01f,
                    onValueChange = { v -> onUpdateLive { it.copy(speedFactor = v) } },
                    onValueChangeFinished = onCommit,
                    onReset = { onUpdateAndSynthesize(false) { it.copy(speedFactor = 1f) } },
                    onToggleLock = { onToggleLock(LockableParam.SPEED) },
                    testTagPrefix = "macro_speed",
                    accentColor = colors.primary,
                )
                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))
                LockedSliderRow(
                    label = stringResource(R.string.macro_brightness),
                    valueText = stringResource(R.string.unit_percent_signed, (p.brightness * 100f).roundToInt()),
                    value = p.brightness,
                    valueRange = -0.5f..0.5f,
                    isLocked = p.isLocked(LockableParam.BRIGHTNESS),
                    isModified = abs(p.brightness) > 0.01f,
                    onValueChange = { v -> onUpdateLive { it.copy(brightness = v) } },
                    onValueChangeFinished = onCommit,
                    onReset = { onUpdateAndSynthesize(false) { it.copy(brightness = 0f) } },
                    onToggleLock = { onToggleLock(LockableParam.BRIGHTNESS) },
                    testTagPrefix = "macro_brightness",
                    accentColor = layers.noise,
                )
                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))
                LockedSliderRow(
                    label = stringResource(R.string.macro_roughness),
                    valueText = stringResource(R.string.unit_percent, (p.roughness * 100f).roundToInt()),
                    value = p.roughness,
                    valueRange = 0f..1f,
                    isLocked = p.isLocked(LockableParam.ROUGHNESS),
                    isModified = p.roughness > 0.01f,
                    onValueChange = { v -> onUpdateLive { it.copy(roughness = v) } },
                    onValueChangeFinished = onCommit,
                    onReset = { onUpdateAndSynthesize(false) { it.copy(roughness = 0f) } },
                    onToggleLock = { onToggleLock(LockableParam.ROUGHNESS) },
                    testTagPrefix = "macro_roughness",
                    accentColor = layers.transients,
                )
                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))
                LockedSliderRow(
                    label = stringResource(R.string.macro_breath_grain),
                    valueText = stringResource(R.string.unit_percent, (p.breathGrain * 100f).roundToInt()),
                    value = p.breathGrain,
                    valueRange = 0f..1f,
                    isLocked = p.isLocked(LockableParam.BREATH_GRAIN),
                    isModified = p.breathGrain > 0.01f,
                    onValueChange = { v -> onUpdateLive { it.copy(breathGrain = v) } },
                    onValueChangeFinished = onCommit,
                    onReset = { onUpdateAndSynthesize(false) { it.copy(breathGrain = 0f) } },
                    onToggleLock = { onToggleLock(LockableParam.BREATH_GRAIN) },
                    testTagPrefix = "macro_breath",
                    accentColor = layers.sub,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.macro_hint_reset),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
fun LayersTabContent(
    stage: StudioStage.Ready,
    onUpdateLive: ((VariationParams) -> VariationParams) -> Unit,
    onCommit: () -> Unit,
    onUpdateAndSynthesize: (Boolean, (VariationParams) -> VariationParams) -> Unit,
) {
    val layers = LocalLayerColors.current
    val colors = MaterialTheme.colorScheme
    val p = stage.params
    val mix = stage.recipe.baseMix

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        LayerControlCard(
            title = stringResource(R.string.layer_vocal),
            description = stringResource(R.string.layer_vocal_desc),
            icon = Icons.Filled.RecordVoiceOver,
            accent = layers.vocal,
            accentContainer = layers.vocalContainer,
            baseContribution = mix.vocal,
            level = p.vocalGain,
            isMuted = p.vocalMuted,
            onToggleMute = { onUpdateAndSynthesize(false) { it.copy(vocalMuted = !it.vocalMuted) } },
            onLevelChange = { v -> onUpdateLive { it.copy(vocalGain = v) } },
            onCommit = onCommit,
            testTagPrefix = "layer_vocal",
        ) {
            CompactSliderRow(
                label = stringResource(R.string.param_inflection),
                valueText = stringResource(R.string.unit_percent, (p.inflectionScale * 100f).roundToInt()),
                value = p.inflectionScale,
                valueRange = 0f..2f,
                onValueChange = { v -> onUpdateLive { it.copy(inflectionScale = v) } },
                onValueChangeFinished = onCommit,
                accentColor = layers.vocal,
            )
            CompactSliderRow(
                label = stringResource(R.string.param_resonance),
                valueText = stringResource(R.string.unit_percent, (p.formantResonance * 100f).roundToInt()),
                value = p.formantResonance,
                valueRange = 0.5f..1.8f,
                onValueChange = { v -> onUpdateLive { it.copy(formantResonance = v) } },
                onValueChangeFinished = onCommit,
                accentColor = layers.vocal,
            )
        }

        LayerControlCard(
            title = stringResource(R.string.layer_transients),
            description = stringResource(R.string.layer_transients_desc),
            icon = Icons.Filled.Bolt,
            accent = layers.transients,
            accentContainer = layers.transientsContainer,
            baseContribution = mix.transients,
            level = p.transientsGain,
            isMuted = p.transientsMuted,
            onToggleMute = { onUpdateAndSynthesize(false) { it.copy(transientsMuted = !it.transientsMuted) } },
            onLevelChange = { v -> onUpdateLive { it.copy(transientsGain = v) } },
            onCommit = onCommit,
            testTagPrefix = "layer_transients",
        ) {
            CompactSliderRow(
                label = stringResource(R.string.param_sharpness),
                valueText = stringResource(R.string.unit_percent, (p.transientSharpness * 100f).roundToInt()),
                value = p.transientSharpness,
                valueRange = 0.4f..1.8f,
                onValueChange = { v -> onUpdateLive { it.copy(transientSharpness = v) } },
                onValueChangeFinished = onCommit,
                accentColor = layers.transients,
            )
        }

        LayerControlCard(
            title = stringResource(R.string.layer_noise),
            description = stringResource(R.string.layer_noise_desc),
            icon = Icons.Outlined.Grain,
            accent = layers.noise,
            accentContainer = layers.noiseContainer,
            baseContribution = mix.noise,
            level = p.noiseGain,
            isMuted = p.noiseMuted,
            onToggleMute = { onUpdateAndSynthesize(false) { it.copy(noiseMuted = !it.noiseMuted) } },
            onLevelChange = { v -> onUpdateLive { it.copy(noiseGain = v) } },
            onCommit = onCommit,
            testTagPrefix = "layer_noise",
        ) {
            CompactSliderRow(
                label = stringResource(R.string.param_crackle),
                valueText = stringResource(R.string.unit_percent, (p.crackleBoost * 100f).roundToInt()),
                value = p.crackleBoost,
                valueRange = 0f..1f,
                onValueChange = { v -> onUpdateLive { it.copy(crackleBoost = v) } },
                onValueChangeFinished = onCommit,
                accentColor = layers.noise,
            )
        }

        LayerControlCard(
            title = stringResource(R.string.layer_modal),
            description = stringResource(R.string.layer_modal_desc),
            icon = Icons.Filled.Notifications,
            accent = layers.modal,
            accentContainer = layers.modalContainer,
            baseContribution = mix.modal,
            level = p.modalGain,
            isMuted = p.modalMuted,
            onToggleMute = { onUpdateAndSynthesize(false) { it.copy(modalMuted = !it.modalMuted) } },
            onLevelChange = { v -> onUpdateLive { it.copy(modalGain = v) } },
            onCommit = onCommit,
            testTagPrefix = "layer_modal",
        ) {
            CompactSliderRow(
                label = stringResource(R.string.param_inharmonicity),
                valueText = stringResource(R.string.unit_speed, p.inharmonicity),
                value = p.inharmonicity,
                valueRange = 0.7f..1.45f,
                onValueChange = { v -> onUpdateLive { it.copy(inharmonicity = v) } },
                onValueChangeFinished = onCommit,
                accentColor = layers.modal,
            )
            CompactSliderRow(
                label = stringResource(R.string.param_fm),
                valueText = stringResource(R.string.unit_percent, (p.fmIndex * 100f).roundToInt()),
                value = p.fmIndex,
                valueRange = 0f..1f,
                onValueChange = { v -> onUpdateLive { it.copy(fmIndex = v) } },
                onValueChangeFinished = onCommit,
                accentColor = layers.modal,
            )
        }

        LayerControlCard(
            title = stringResource(R.string.layer_sub),
            description = stringResource(R.string.layer_sub_desc),
            icon = Icons.Filled.GraphicEq,
            accent = layers.sub,
            accentContainer = layers.subContainer,
            baseContribution = mix.sub,
            level = p.subGain,
            isMuted = p.subMuted,
            onToggleMute = { onUpdateAndSynthesize(false) { it.copy(subMuted = !it.subMuted) } },
            onLevelChange = { v -> onUpdateLive { it.copy(subGain = v) } },
            onCommit = onCommit,
            testTagPrefix = "layer_sub",
        ) {
            CompactSliderRow(
                label = stringResource(R.string.param_drive),
                valueText = stringResource(R.string.unit_percent, (p.subDrive * 100f).roundToInt()),
                value = p.subDrive,
                valueRange = 0f..1f,
                onValueChange = { v -> onUpdateLive { it.copy(subDrive = v) } },
                onValueChangeFinished = onCommit,
                accentColor = layers.sub,
            )
        }

        // Procedural micro-room space
        Surface(
            color = colors.surface,
            shape = MaterialTheme.shapes.medium,
            border = BorderStroke(1.dp, colors.outlineVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                CompactSliderRow(
                    label = stringResource(R.string.macro_room),
                    valueText = stringResource(R.string.unit_percent, (p.roomMix * 100f / 0.6f).roundToInt()),
                    value = p.roomMix,
                    valueRange = 0f..0.6f,
                    onValueChange = { v -> onUpdateLive { it.copy(roomMix = v) } },
                    onValueChangeFinished = onCommit,
                    accentColor = colors.primary,
                )
            }
        }
    }
}

@Composable
fun DnaTabContent(
    stage: StudioStage.Ready,
    onExportJson: () -> Unit,
    onCopyJson: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val r = stage.recipe
    val sizeKb = stage.recipeSizeBytes / 1024f

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Surface(
            color = colors.primaryContainer.copy(alpha = 0.55f),
            shape = MaterialTheme.shapes.medium,
            border = BorderStroke(1.dp, colors.primary.copy(alpha = 0.25f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                verticalAlignment = Alignment.Top,
                modifier = Modifier.padding(14.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Verified,
                    contentDescription = null,
                    tint = colors.primary,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column {
                    Text(
                        text = stringResource(R.string.dna_banner_title),
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.onPrimaryContainer,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = stringResource(R.string.dna_banner_body, sizeKb, stage.params.seed),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onPrimaryContainer,
                    )
                }
            }
        }

        // 2x3 acoustic metric grid
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            DnaMetricTile(stringResource(R.string.dna_metric_frames), "${r.frameCount}", Modifier.weight(1f))
            DnaMetricTile(
                stringResource(R.string.dna_metric_voiced),
                stringResource(R.string.unit_percent, (r.voicedRatio * 100f).roundToInt()),
                Modifier.weight(1f),
            )
            DnaMetricTile(
                stringResource(R.string.dna_metric_f0),
                if (r.medianF0Hz > 40f && r.voicedRatio > 0.15f) {
                    stringResource(R.string.unit_hz, r.medianF0Hz.roundToInt())
                } else {
                    stringResource(R.string.dna_metric_none)
                },
                Modifier.weight(1f),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            DnaMetricTile(stringResource(R.string.dna_metric_onsets), "${r.transientCount}", Modifier.weight(1f))
            DnaMetricTile(stringResource(R.string.dna_metric_partials), "${r.partialTracks.size}", Modifier.weight(1f))
            DnaMetricTile(
                stringResource(R.string.dna_metric_centroid),
                stringResource(R.string.unit_hz, r.spectralCentroidHz.roundToInt()),
                Modifier.weight(1f),
            )
        }

        // Formant & pitch trajectory plot
        Surface(
            color = colors.surface,
            shape = MaterialTheme.shapes.large,
            border = BorderStroke(1.dp, colors.outlineVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Text(
                    text = stringResource(R.string.dna_chart_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.onSurface,
                )
                Spacer(modifier = Modifier.height(10.dp))
                DnaTrajectoryCanvas(frames = r.dnaFrames, modifier = Modifier.fillMaxWidth())
            }
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            OutlinedButton(
                onClick = onCopyJson,
                modifier = Modifier
                    .weight(1f)
                    .testTag("copy_json_button"),
            ) {
                Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(stringResource(R.string.dna_copy_json), maxLines = 1)
            }
            Button(
                onClick = onExportJson,
                modifier = Modifier
                    .weight(1f)
                    .testTag("export_json_button"),
            ) {
                Icon(Icons.Outlined.Code, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(stringResource(R.string.dna_export_json), maxLines = 1)
            }
        }
    }
}

@Composable
private fun DnaMetricTile(label: String, value: String, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Surface(
        color = colors.surface,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, colors.outlineVariant),
        modifier = modifier,
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant,
                maxLines = 1,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = value,
                style = MonoValueStyle,
                color = colors.onSurface,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
    }
}
