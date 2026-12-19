package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.outlined.Grain
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.RecordingState
import com.example.model.SimilarityReport
import com.example.model.SoundCategory
import com.example.model.TrimSession
import com.example.ui.theme.LocalLayerColors
import com.example.ui.theme.MonoSmallStyle
import com.example.ui.theme.MonoValueStyle

fun categoryLabelRes(category: SoundCategory): Int = when (category) {
    SoundCategory.VOICE -> R.string.cat_voice
    SoundCategory.IMPACT -> R.string.cat_impact
    SoundCategory.METAL -> R.string.cat_metal
    SoundCategory.FOLEY -> R.string.cat_foley
    SoundCategory.SYNTH -> R.string.cat_synth
    SoundCategory.HYBRID -> R.string.cat_hybrid
}

fun categoryIcon(category: SoundCategory): ImageVector = when (category) {
    SoundCategory.VOICE -> Icons.Filled.RecordVoiceOver
    SoundCategory.IMPACT -> Icons.Filled.Bolt
    SoundCategory.METAL -> Icons.Filled.Notifications
    SoundCategory.FOLEY -> Icons.Outlined.Grain
    SoundCategory.SYNTH -> Icons.Filled.GraphicEq
    SoundCategory.HYBRID -> Icons.Outlined.Tune
}

@Composable
fun categoryAccent(category: SoundCategory): Pair<Color, Color> {
    val layers = LocalLayerColors.current
    return when (category) {
        SoundCategory.VOICE -> layers.vocal to layers.vocalContainer
        SoundCategory.IMPACT -> layers.transients to layers.transientsContainer
        SoundCategory.METAL -> layers.modal to layers.modalContainer
        SoundCategory.FOLEY -> layers.noise to layers.noiseContainer
        SoundCategory.SYNTH -> layers.sub to layers.subContainer
        SoundCategory.HYBRID -> MaterialTheme.colorScheme.primary to MaterialTheme.colorScheme.primaryContainer
    }
}

@Composable
fun CategoryBadge(
    category: SoundCategory,
    modifier: Modifier = Modifier,
) {
    val (fg, bg) = categoryAccent(category)
    Surface(
        color = bg,
        shape = RoundedCornerShape(8.dp),
        modifier = modifier,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        ) {
            Icon(
                imageVector = categoryIcon(category),
                contentDescription = null,
                tint = fg,
                modifier = Modifier.size(14.dp),
            )
            Spacer(modifier = Modifier.width(5.dp))
            Text(
                text = stringResource(categoryLabelRes(category)),
                style = MaterialTheme.typography.labelSmall,
                color = fg,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Ergonomic macro slider row with tap-to-reset label, tabular monospace readout,
 * and a 48.dp+ touch target lock button for batch variation freezing.
 */
@Composable
fun LockedSliderRow(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    isLocked: Boolean,
    isModified: Boolean,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    onReset: () -> Unit,
    onToggleLock: () -> Unit,
    testTagPrefix: String,
    accentColor: Color = MaterialTheme.colorScheme.primary,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 4.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onReset)
                    .padding(vertical = 12.dp, horizontal = 4.dp)
                    .testTag("${testTagPrefix}_reset"),
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (isModified) {
                    Spacer(modifier = Modifier.width(6.dp))
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(accentColor),
                    )
                }
            }
            Surface(
                color = if (isModified) colors.primaryContainer.copy(alpha = 0.7f) else colors.surfaceContainerLow,
                shape = RoundedCornerShape(6.dp),
            ) {
                Text(
                    text = valueText,
                    style = MonoValueStyle,
                    color = if (isModified) colors.onPrimaryContainer else colors.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
            IconButton(
                onClick = onToggleLock,
                modifier = Modifier.testTag("${testTagPrefix}_lock"),
            ) {
                Icon(
                    imageVector = if (isLocked) Icons.Filled.Lock else Icons.Outlined.LockOpen,
                    contentDescription = stringResource(
                        if (isLocked) R.string.cd_unlock_param else R.string.cd_lock_param,
                        label,
                    ),
                    tint = if (isLocked) colors.secondary else colors.onSurfaceVariant.copy(alpha = 0.7f),
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        Slider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = onValueChange,
            onValueChangeFinished = onValueChangeFinished,
            valueRange = valueRange,
            colors = SliderDefaults.colors(
                thumbColor = accentColor,
                activeTrackColor = accentColor,
                inactiveTrackColor = colors.surfaceContainerHighest,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("${testTagPrefix}_slider"),
        )
    }
}

@Composable
fun CompactSliderRow(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit = {},
    accentColor: Color = MaterialTheme.colorScheme.primary,
    enabled: Boolean = true,
) {
    val colors = MaterialTheme.colorScheme
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = if (enabled) colors.onSurface else colors.onSurfaceVariant,
            )
            Text(
                text = valueText,
                style = MonoSmallStyle,
                color = colors.onSurfaceVariant,
            )
        }
        Slider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = onValueChange,
            onValueChangeFinished = onValueChangeFinished,
            valueRange = valueRange,
            enabled = enabled,
            colors = SliderDefaults.colors(
                thumbColor = accentColor,
                activeTrackColor = accentColor,
                inactiveTrackColor = colors.surfaceContainerHighest,
            ),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
fun LayerControlCard(
    title: String,
    description: String,
    icon: ImageVector,
    accent: Color,
    accentContainer: Color,
    baseContribution: Float,
    level: Float,
    isMuted: Boolean,
    onToggleMute: () -> Unit,
    onLevelChange: (Float) -> Unit,
    onCommit: () -> Unit,
    testTagPrefix: String,
    extraContent: @Composable () -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    val active = !isMuted
    Surface(
        color = colors.surface,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, if (active) colors.outlineVariant else colors.outlineVariant.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (active) accentContainer else colors.surfaceContainerHigh),
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = if (active) accent else colors.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        color = if (active) colors.onSurface else colors.onSurfaceVariant,
                    )
                    Text(
                        text = description,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(
                    onClick = onToggleMute,
                    modifier = Modifier.testTag("${testTagPrefix}_mute"),
                ) {
                    Icon(
                        imageVector = if (isMuted) Icons.Filled.VolumeOff else Icons.Filled.VolumeUp,
                        contentDescription = stringResource(
                            if (isMuted) R.string.cd_unmute_layer else R.string.cd_mute_layer,
                            title,
                        ),
                        tint = if (isMuted) colors.onSurfaceVariant else accent,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            LinearProgressIndicator(
                progress = { if (active) (baseContribution * level).coerceIn(0f, 1f) else 0f },
                color = accent,
                trackColor = colors.surfaceContainerLow,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(CircleShape),
            )
            AnimatedVisibility(visible = active) {
                Column(modifier = Modifier.padding(top = 8.dp)) {
                    CompactSliderRow(
                        label = stringResource(R.string.layer_level),
                        valueText = stringResource(R.string.unit_percent, (level * 100f).toInt()),
                        value = level,
                        valueRange = 0f..1.5f,
                        onValueChange = onLevelChange,
                        onValueChangeFinished = onCommit,
                        accentColor = accent,
                    )
                    extraContent()
                }
            }
        }
    }
}

@Composable
fun RenameRecipeDialog(
    initialName: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var text by remember(initialName) { mutableStateOf(initialName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.rename_dialog_title)) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it.take(64) },
                label = { Text(stringResource(R.string.rename_field_label)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("rename_input"),
            )
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(text.trim()) },
                enabled = text.isNotBlank(),
                modifier = Modifier.testTag("rename_confirm_button"),
            ) {
                Text(stringResource(R.string.action_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}

@Composable
fun SimilarityReportDialog(
    report: SimilarityReport,
    onDismiss: () -> Unit,
) {
    val layers = LocalLayerColors.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.similarity_dialog_title, report.overallPercent)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                MetricBarRow(stringResource(R.string.similarity_envelope), report.envelopePercent, layers.modal)
                MetricBarRow(stringResource(R.string.similarity_spectrum), report.spectrumPercent, layers.noise)
                MetricBarRow(stringResource(R.string.similarity_pitch), report.pitchPercent, layers.vocal)
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.similarity_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) {
                Text(stringResource(R.string.action_close))
            }
        },
    )
}

@Composable
private fun MetricBarRow(label: String, percent: Int, color: Color) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            Text("$percent %", style = MonoValueStyle, color = color)
        }
        Spacer(modifier = Modifier.height(4.dp))
        LinearProgressIndicator(
            progress = { (percent / 100f).coerceIn(0f, 1f) },
            color = color,
            trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(CircleShape),
        )
    }
}

@Composable
fun DeleteConfirmDialog(
    patchName: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.delete_confirm_title)) },
        text = { Text(stringResource(R.string.delete_confirm_body, patchName)) },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
            ) {
                Text(stringResource(R.string.action_delete))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}

@Composable
fun RecordMicDialog(
    state: RecordingState,
    onStart: () -> Unit,
    onStopAndUse: () -> Unit,
    onCancel: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.record_title)) },
        text = {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = stringResource(R.string.record_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(20.dp))
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(72.dp)
                        .clip(CircleShape)
                        .background(
                            if (state.isRecording) colors.secondaryContainer else colors.primaryContainer,
                        ),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Mic,
                        contentDescription = null,
                        tint = if (state.isRecording) colors.secondary else colors.primary,
                        modifier = Modifier.size(34.dp),
                    )
                }
                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = stringResource(R.string.record_elapsed, state.elapsedSec),
                    style = MonoValueStyle,
                    color = colors.onSurface,
                )
                Spacer(modifier = Modifier.height(10.dp))
                LinearProgressIndicator(
                    progress = { if (state.isRecording) state.level.coerceIn(0.05f, 1f) else 0f },
                    color = colors.secondary,
                    trackColor = colors.surfaceContainerHigh,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(10.dp)
                        .clip(CircleShape),
                )
            }
        },
        confirmButton = {
            if (state.isRecording) {
                Button(
                    onClick = onStopAndUse,
                    colors = ButtonDefaults.buttonColors(containerColor = colors.secondary),
                    modifier = Modifier.testTag("record_stop_button"),
                ) {
                    Icon(Icons.Filled.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.record_stop_use))
                }
            } else {
                Button(
                    onClick = onStart,
                    modifier = Modifier.testTag("record_start_button"),
                ) {
                    Icon(Icons.Filled.Mic, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.record_start))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel) {
                Text(stringResource(R.string.record_cancel))
            }
        },
    )
}

@Composable
fun TrimAudioDialog(
    session: TrimSession,
    isPlayingPreview: Boolean,
    onRangeChange: (Float, Float) -> Unit,
    onTogglePreview: () -> Unit,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.trim_title)) },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = stringResource(R.string.trim_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(14.dp))
                TrimWaveformCanvas(
                    waveform = session.waveform,
                    durationSec = session.durationSec,
                    startSec = session.startSec,
                    endSec = session.endSec,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(84.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                        .padding(vertical = 4.dp),
                )
                Spacer(modifier = Modifier.height(8.dp))
                RangeSlider(
                    value = session.startSec..session.endSec,
                    onValueChange = { r -> onRangeChange(r.start, r.endInclusive) },
                    valueRange = 0f..session.durationSec.coerceAtLeast(0.2f),
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = stringResource(
                        R.string.trim_range_label,
                        session.startSec,
                        session.endSec,
                        (session.endSec - session.startSec).coerceAtLeast(0f),
                    ),
                    style = MonoSmallStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedButton(
                    onClick = onTogglePreview,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(
                        imageVector = if (isPlayingPreview) Icons.Filled.Stop else Icons.Filled.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(if (isPlayingPreview) R.string.trim_stop else R.string.trim_preview))
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                modifier = Modifier.testTag("trim_confirm_button"),
            ) {
                Text(stringResource(R.string.trim_analyze))
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}
