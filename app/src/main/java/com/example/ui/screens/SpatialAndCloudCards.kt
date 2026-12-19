package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Grain
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.SpatialAudioOff
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Waves
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.dsp.CloudEngine
import com.example.model.AcousticSpace
import com.example.model.CloudPreset
import com.example.model.VariationParams
import com.example.ui.components.CompactSliderRow
import com.example.ui.theme.LocalLayerColors
import com.example.ui.theme.MonoSmallStyle
import kotlin.math.roundToInt

private fun spaceLabelRes(space: AcousticSpace): Int = when (space) {
    AcousticSpace.NONE -> R.string.space_none
    AcousticSpace.OPEN_AIR -> R.string.space_open_air
    AcousticSpace.FOREST_STREET -> R.string.space_forest_street
    AcousticSpace.SMALL_ROOM -> R.string.space_small_room
    AcousticSpace.HANGAR_BUNKER -> R.string.space_hangar_bunker
    AcousticSpace.TUNNEL_SEWER -> R.string.space_tunnel_sewer
    AcousticSpace.UNDERWATER -> R.string.space_underwater
}

private fun cloudPresetLabelRes(preset: CloudPreset): Int = when (preset) {
    CloudPreset.SWARM -> R.string.cloud_preset_swarm
    CloudPreset.DEBRIS -> R.string.cloud_preset_debris
    CloudPreset.WET_GORE -> R.string.cloud_preset_wet_gore
    CloudPreset.AMBIENCE -> R.string.cloud_preset_ambience
}

@Composable
fun SpatialSectionCards(
    params: VariationParams,
    onUpdateLive: ((VariationParams) -> VariationParams) -> Unit,
    onCommit: () -> Unit,
    onUpdateAndSynthesize: (Boolean, (VariationParams) -> VariationParams) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val layers = LocalLayerColors.current

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // 1. Distance, Environment & Occlusion
        Surface(
            color = if (params.distanceMeters > 0.5f || params.occlusion > 0.02f || params.acousticSpaceEnum != AcousticSpace.NONE) {
                colors.primaryContainer.copy(alpha = 0.25f)
            } else {
                colors.surface
            },
            shape = MaterialTheme.shapes.large,
            border = BorderStroke(1.dp, colors.outlineVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.SpatialAudioOff, contentDescription = null, tint = colors.primary, modifier = Modifier.size(22.dp))
                    Spacer(modifier = Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.spatial_title), style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
                        Text(stringResource(R.string.spatial_desc), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    }
                }
                Text(stringResource(R.string.spatial_space_label), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(AcousticSpace.entries) { space ->
                        FilterChip(
                            selected = params.acousticSpaceEnum == space,
                            onClick = { onUpdateAndSynthesize(true) { it.copy(spacePreset = space.name) } },
                            label = { Text(stringResource(spaceLabelRes(space))) },
                            modifier = Modifier.testTag("space_${space.name.lowercase()}"),
                        )
                    }
                }
                CompactSliderRow(
                    label = stringResource(R.string.spatial_distance),
                    valueText = stringResource(R.string.unit_meters, params.distanceMeters.roundToInt()),
                    value = params.distanceMeters,
                    valueRange = 0f..300f,
                    onValueChange = { v -> onUpdateLive { it.copy(distanceMeters = v) } },
                    onValueChangeFinished = onCommit,
                    accentColor = colors.primary,
                )
                CompactSliderRow(
                    label = stringResource(R.string.spatial_occlusion),
                    valueText = stringResource(R.string.unit_percent, (params.occlusion * 100f).roundToInt()),
                    value = params.occlusion,
                    valueRange = 0f..1f,
                    onValueChange = { v -> onUpdateLive { it.copy(occlusion = v) } },
                    onValueChangeFinished = onCommit,
                    accentColor = layers.sub,
                )
            }
        }

        // 2. Doppler Flyby
        Surface(
            color = if (params.dopplerEnabled) colors.secondaryContainer.copy(alpha = 0.30f) else colors.surface,
            shape = MaterialTheme.shapes.large,
            border = BorderStroke(1.dp, colors.outlineVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Speed, contentDescription = null, tint = layers.transients, modifier = Modifier.size(22.dp))
                    Spacer(modifier = Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.doppler_title), style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
                        Text(stringResource(R.string.doppler_desc), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    }
                    Switch(
                        checked = params.dopplerEnabled,
                        onCheckedChange = { enabled -> onUpdateAndSynthesize(true) { it.copy(dopplerEnabled = enabled) } },
                        modifier = Modifier.testTag("doppler_switch"),
                    )
                }
                AnimatedVisibility(visible = params.dopplerEnabled) {
                    CompactSliderRow(
                        label = stringResource(R.string.doppler_speed),
                        valueText = stringResource(R.string.unit_percent, (params.dopplerSpeed * 100f).roundToInt()),
                        value = params.dopplerSpeed,
                        valueRange = 0f..1f,
                        onValueChange = { v -> onUpdateLive { it.copy(dopplerSpeed = v) } },
                        onValueChangeFinished = onCommit,
                        accentColor = layers.transients,
                    )
                }
            }
        }

        // 3. Horde / Pack / Swarm Chorus
        Surface(
            color = if (params.hordeCount > 1) colors.tertiaryContainer.copy(alpha = 0.32f) else colors.surface,
            shape = MaterialTheme.shapes.large,
            border = BorderStroke(1.dp, colors.outlineVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Groups, contentDescription = null, tint = layers.vocal, modifier = Modifier.size(22.dp))
                    Spacer(modifier = Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.horde_title), style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
                        Text(stringResource(R.string.horde_desc), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    }
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(listOf(1, 2, 3, 4, 6)) { count ->
                        FilterChip(
                            selected = params.hordeCount == count,
                            onClick = { onUpdateAndSynthesize(true) { it.copy(hordeCount = count) } },
                            label = { Text("×$count", style = MonoSmallStyle) },
                            modifier = Modifier.testTag("horde_$count"),
                        )
                    }
                }
                AnimatedVisibility(visible = params.hordeCount > 1) {
                    CompactSliderRow(
                        label = stringResource(R.string.horde_spread),
                        valueText = stringResource(R.string.unit_percent, (params.hordeSpread * 100f).roundToInt()),
                        value = params.hordeSpread,
                        valueRange = 0f..1f,
                        onValueChange = { v -> onUpdateLive { it.copy(hordeSpread = v) } },
                        onValueChangeFinished = onCommit,
                        accentColor = layers.vocal,
                    )
                }
            }
        }
    }
}

@Composable
fun CloudCard(
    params: VariationParams,
    onUpdateLive: ((VariationParams) -> VariationParams) -> Unit,
    onCommit: () -> Unit,
    onUpdateAndSynthesize: (Boolean, (VariationParams) -> VariationParams) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val layers = LocalLayerColors.current

    Surface(
        color = if (params.cloudEnabled) colors.primaryContainer.copy(alpha = 0.28f) else colors.surface,
        shape = MaterialTheme.shapes.large,
        border = BorderStroke(1.dp, if (params.cloudEnabled) colors.primary.copy(alpha = 0.45f) else colors.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Grain, contentDescription = null, tint = layers.noise, modifier = Modifier.size(22.dp))
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.cloud_title), style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
                    Text(stringResource(R.string.cloud_desc), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
                Switch(
                    checked = params.cloudEnabled,
                    onCheckedChange = { enabled -> onUpdateAndSynthesize(true) { it.copy(cloudEnabled = enabled) } },
                    modifier = Modifier.testTag("cloud_switch"),
                )
            }
            AnimatedVisibility(visible = params.cloudEnabled) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(CloudPreset.entries) { preset ->
                            FilterChip(
                                selected = false,
                                onClick = {
                                    onUpdateAndSynthesize(true) { CloudEngine.presetParams(preset, it) }
                                },
                                label = { Text(stringResource(cloudPresetLabelRes(preset))) },
                                modifier = Modifier.testTag("cloud_preset_${preset.name.lowercase()}"),
                            )
                        }
                    }
                    CompactSliderRow(
                        label = stringResource(R.string.cloud_duration),
                        valueText = stringResource(R.string.unit_seconds, params.cloudDurationSec),
                        value = params.cloudDurationSec,
                        valueRange = 0.6f..6.0f,
                        onValueChange = { v -> onUpdateLive { it.copy(cloudDurationSec = v) } },
                        onValueChangeFinished = onCommit,
                        accentColor = layers.noise,
                    )
                    CompactSliderRow(
                        label = stringResource(R.string.cloud_density),
                        valueText = stringResource(R.string.unit_percent, (params.cloudDensity * 100f).roundToInt()),
                        value = params.cloudDensity,
                        valueRange = 0f..1f,
                        onValueChange = { v -> onUpdateLive { it.copy(cloudDensity = v) } },
                        onValueChangeFinished = onCommit,
                        accentColor = layers.transients,
                    )
                    CompactSliderRow(
                        label = stringResource(R.string.cloud_scatter),
                        valueText = stringResource(R.string.unit_percent, (params.cloudScatter * 100f).roundToInt()),
                        value = params.cloudScatter,
                        valueRange = 0f..1f,
                        onValueChange = { v -> onUpdateLive { it.copy(cloudScatter = v) } },
                        onValueChangeFinished = onCommit,
                        accentColor = layers.modal,
                    )
                    CompactSliderRow(
                        label = stringResource(R.string.cloud_wetness),
                        valueText = stringResource(R.string.unit_percent, (params.cloudWetness * 100f).roundToInt()),
                        value = params.cloudWetness,
                        valueRange = 0f..1f,
                        onValueChange = { v -> onUpdateLive { it.copy(cloudWetness = v) } },
                        onValueChangeFinished = onCommit,
                        accentColor = layers.sub,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Filled.Waves, contentDescription = null, tint = colors.primary, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.cloud_seamless),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurface,
                            modifier = Modifier.weight(1f),
                        )
                        Switch(
                            checked = params.cloudSeamlessLoop,
                            onCheckedChange = { on -> onUpdateAndSynthesize(true) { it.copy(cloudSeamlessLoop = on) } },
                            modifier = Modifier.testTag("cloud_seamless_switch"),
                        )
                    }
                }
            }
        }
    }
}
