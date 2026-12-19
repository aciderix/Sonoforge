package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.SavedPatchSummary
import com.example.model.SceneLayerState
import com.example.ui.components.CompactSliderRow
import com.example.ui.theme.LocalLayerColors
import kotlin.math.roundToInt

@Composable
fun SceneAssemblerCard(
    currentPatchId: Long?,
    layers: List<SceneLayerState>,
    libraryPatches: List<SavedPatchSummary>,
    onAddLayer: (Long) -> Unit,
    onUpdateLayerLive: (Long, (SceneLayerState) -> SceneLayerState) -> Unit,
    onUpdateLayerCommit: (Long, (SceneLayerState) -> SceneLayerState) -> Unit,
    onRemoveLayer: (Long) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val layerColors = LocalLayerColors.current
    var showPicker by remember { mutableStateOf(false) }

    val available = libraryPatches.filter { it.id != currentPatchId }

    if (showPicker) {
        MorphLibraryPickerDialog(
            titleRes = R.string.scene_dialog_title,
            patches = available,
            onDismiss = { showPicker = false },
            onPick = { id ->
                showPicker = false
                onAddLayer(id)
            },
        )
    }

    Surface(
        color = if (layers.isNotEmpty()) colors.secondaryContainer.copy(alpha = 0.24f) else colors.surface,
        shape = MaterialTheme.shapes.large,
        border = BorderStroke(1.dp, if (layers.isNotEmpty()) colors.secondary.copy(alpha = 0.45f) else colors.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Layers, contentDescription = null, tint = colors.secondary, modifier = Modifier.size(22.dp))
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.scene_title), style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
                    Text(stringResource(R.string.scene_desc), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
            }

            layers.forEachIndexed { idx, layer ->
                val accent = when (idx % 4) {
                    0 -> layerColors.transients
                    1 -> layerColors.vocal
                    2 -> layerColors.modal
                    else -> layerColors.noise
                }
                Surface(
                    color = colors.surfaceContainerLow,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.7f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "L${idx + 1} · ${layer.name}",
                                style = MaterialTheme.typography.labelLarge,
                                color = if (layer.muted) colors.onSurfaceVariant else colors.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(
                                onClick = { onUpdateLayerCommit(layer.id) { it.copy(muted = !it.muted) } },
                            ) {
                                Icon(
                                    imageVector = if (layer.muted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                                    contentDescription = stringResource(
                                        if (layer.muted) R.string.cd_unmute_layer else R.string.cd_mute_layer,
                                        layer.name,
                                    ),
                                    tint = if (layer.muted) colors.onSurfaceVariant else accent,
                                )
                            }
                            IconButton(onClick = { onRemoveLayer(layer.id) }) {
                                Icon(
                                    imageVector = Icons.Filled.DeleteOutline,
                                    contentDescription = stringResource(R.string.scene_remove_layer),
                                    tint = colors.error,
                                )
                            }
                        }
                        CompactSliderRow(
                            label = stringResource(R.string.scene_layer_delay),
                            valueText = stringResource(R.string.unit_ms, layer.delayMs.roundToInt()),
                            value = layer.delayMs,
                            valueRange = 0f..1500f,
                            onValueChange = { v -> onUpdateLayerLive(layer.id) { it.copy(delayMs = v) } },
                            onValueChangeFinished = { onUpdateLayerCommit(layer.id) { it } },
                            accentColor = accent,
                        )
                        CompactSliderRow(
                            label = stringResource(R.string.scene_layer_gain),
                            valueText = stringResource(R.string.unit_percent, (layer.gain * 100f).roundToInt()),
                            value = layer.gain,
                            valueRange = 0f..1.5f,
                            onValueChange = { v -> onUpdateLayerLive(layer.id) { it.copy(gain = v) } },
                            onValueChangeFinished = { onUpdateLayerCommit(layer.id) { it } },
                            accentColor = accent,
                        )
                        CompactSliderRow(
                            label = stringResource(R.string.scene_layer_pitch),
                            valueText = stringResource(R.string.unit_semitones, layer.pitchSemitones),
                            value = layer.pitchSemitones,
                            valueRange = -12f..12f,
                            onValueChange = { v -> onUpdateLayerLive(layer.id) { it.copy(pitchSemitones = v) } },
                            onValueChangeFinished = { onUpdateLayerCommit(layer.id) { it } },
                            accentColor = accent,
                        )
                        CompactSliderRow(
                            label = stringResource(R.string.scene_layer_formant),
                            valueText = stringResource(R.string.unit_percent_signed, (layer.formantShift * 100f).roundToInt()),
                            value = layer.formantShift,
                            valueRange = -0.45f..0.45f,
                            onValueChange = { v -> onUpdateLayerLive(layer.id) { it.copy(formantShift = v) } },
                            onValueChangeFinished = { onUpdateLayerCommit(layer.id) { it } },
                            accentColor = accent,
                        )
                    }
                }
            }

            if (layers.size < 4) {
                OutlinedButton(
                    onClick = { showPicker = true },
                    enabled = available.isNotEmpty(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("scene_add_layer_button"),
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.scene_add_layer))
                }
                if (available.isEmpty()) {
                    Text(
                        text = stringResource(R.string.scene_empty_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
