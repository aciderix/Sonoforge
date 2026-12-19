package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Casino
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.MutationIntensity
import com.example.model.MutationRanges
import com.example.model.PlaybackState
import com.example.model.StudioStage
import com.example.model.VariationItem
import com.example.ui.VariationsUiState
import com.example.ui.components.CompactSliderRow
import com.example.ui.components.MiniWaveformCanvas
import com.example.ui.theme.MonoSmallStyle
import com.example.ui.theme.MonoValueStyle
import kotlin.math.roundToInt

@Composable
fun VariationsScreen(
    studio: StudioStage,
    state: VariationsUiState,
    playback: PlaybackState,
    onGoToStudio: () -> Unit,
    onSetIntensity: (MutationIntensity) -> Unit,
    onSetCount: (Int) -> Unit,
    onToggleRanges: () -> Unit,
    onUpdateRanges: ((MutationRanges) -> MutationRanges) -> Unit,
    onRegenerate: () -> Unit,
    onToggleBurst: () -> Unit,
    onPlayVariation: (Int) -> Unit,
    onToggleSelect: (Int) -> Unit,
    onToggleSelectAll: () -> Unit,
    onOpenInStudio: (Int) -> Unit,
    onExportSingleWav: (Int) -> Unit,
    onExportZip: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val ready = studio as? StudioStage.Ready

    if (ready == null) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = modifier
                .fillMaxSize()
                .padding(28.dp),
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.widthIn(max = 360.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Casino,
                    contentDescription = null,
                    tint = colors.primary,
                    modifier = Modifier.size(48.dp),
                )
                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = stringResource(R.string.variations_empty_title),
                    style = MaterialTheme.typography.titleLarge,
                    textAlign = TextAlign.Center,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.variations_empty_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Spacer(modifier = Modifier.height(18.dp))
                Button(onClick = onGoToStudio) {
                    Text(stringResource(R.string.variations_go_studio))
                }
            }
        }
        return
    }

    val selectedCount = state.items.count { it.isSelected }
    val lockedCount = ready.params.lockedParams.size

    Column(modifier = modifier.fillMaxSize()) {
        BoxWithConstraints(
            contentAlignment = Alignment.TopCenter,
            modifier = Modifier.weight(1f),
        ) {
            val columns = when {
                maxWidth >= 900.dp -> 4
                maxWidth >= 600.dp -> 3
                else -> 2
            }
            LazyColumn(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 960.dp),
            ) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = stringResource(R.string.variations_title),
                            style = MaterialTheme.typography.headlineSmall,
                            color = colors.onSurface,
                        )
                        Text(
                            text = ready.name,
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                // Controls card: intensity, count, collapsible ranges
                item {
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
                                text = stringResource(R.string.variations_intensity),
                                style = MaterialTheme.typography.labelLarge,
                                color = colors.onSurface,
                            )
                            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                                MutationIntensity.entries.forEachIndexed { idx, intensity ->
                                    val labelRes = when (intensity) {
                                        MutationIntensity.SUBTLE -> R.string.intensity_subtle
                                        MutationIntensity.MODERATE -> R.string.intensity_moderate
                                        MutationIntensity.EXTREME -> R.string.intensity_extreme
                                    }
                                    SegmentedButton(
                                        selected = state.intensity == intensity,
                                        onClick = { onSetIntensity(intensity) },
                                        shape = SegmentedButtonDefaults.itemShape(idx, MutationIntensity.entries.size),
                                        modifier = Modifier.testTag("intensity_${intensity.name.lowercase()}"),
                                    ) {
                                        Text(stringResource(labelRes), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = stringResource(R.string.variations_count),
                                    style = MaterialTheme.typography.labelLarge,
                                    modifier = Modifier.padding(end = 4.dp),
                                )
                                listOf(4, 6, 8, 12).forEach { cnt ->
                                    FilterChip(
                                        selected = state.count == cnt,
                                        onClick = { onSetCount(cnt) },
                                        label = { Text("$cnt", style = MonoSmallStyle) },
                                        modifier = Modifier.testTag("var_count_$cnt"),
                                    )
                                }
                            }

                            if (lockedCount > 0) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Lock,
                                        contentDescription = null,
                                        tint = colors.secondary,
                                        modifier = Modifier.size(15.dp),
                                    )
                                    Text(
                                        text = stringResource(R.string.variations_locked_note, lockedCount),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.secondary,
                                    )
                                }
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable(onClick = onToggleRanges)
                                    .padding(horizontal = 4.dp)
                                    .testTag("toggle_ranges_button"),
                            ) {
                                Icon(Icons.Outlined.Tune, contentDescription = null, modifier = Modifier.size(18.dp), tint = colors.onSurfaceVariant)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = stringResource(R.string.variations_ranges_toggle),
                                    style = MaterialTheme.typography.titleSmall,
                                    modifier = Modifier.weight(1f),
                                )
                                Icon(
                                    imageVector = if (state.rangesExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                    contentDescription = null,
                                )
                            }

                            AnimatedVisibility(visible = state.rangesExpanded) {
                                val r = state.ranges
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    CompactSliderRow(
                                        label = stringResource(R.string.range_pitch),
                                        valueText = stringResource(R.string.unit_semitones, r.pitchSemitones),
                                        value = r.pitchSemitones,
                                        valueRange = 0f..10f,
                                        onValueChange = { v -> onUpdateRanges { it.copy(pitchSemitones = v) } },
                                        onValueChangeFinished = onRegenerate,
                                    )
                                    CompactSliderRow(
                                        label = stringResource(R.string.range_formant),
                                        valueText = "±${r.formantPercent.roundToInt()} %",
                                        value = r.formantPercent,
                                        valueRange = 0f..40f,
                                        onValueChange = { v -> onUpdateRanges { it.copy(formantPercent = v) } },
                                        onValueChangeFinished = onRegenerate,
                                    )
                                    CompactSliderRow(
                                        label = stringResource(R.string.range_speed),
                                        valueText = "±${r.speedPercent.roundToInt()} %",
                                        value = r.speedPercent,
                                        valueRange = 0f..40f,
                                        onValueChange = { v -> onUpdateRanges { it.copy(speedPercent = v) } },
                                        onValueChangeFinished = onRegenerate,
                                    )
                                    CompactSliderRow(
                                        label = stringResource(R.string.range_brightness),
                                        valueText = "±${r.brightnessPercent.roundToInt()} %",
                                        value = r.brightnessPercent,
                                        valueRange = 0f..45f,
                                        onValueChange = { v -> onUpdateRanges { it.copy(brightnessPercent = v) } },
                                        onValueChangeFinished = onRegenerate,
                                    )
                                    CompactSliderRow(
                                        label = stringResource(R.string.range_roughness),
                                        valueText = "±${r.roughnessPercent.roundToInt()} %",
                                        value = r.roughnessPercent,
                                        valueRange = 0f..60f,
                                        onValueChange = { v -> onUpdateRanges { it.copy(roughnessPercent = v) } },
                                        onValueChangeFinished = onRegenerate,
                                    )
                                    CompactSliderRow(
                                        label = stringResource(R.string.range_jitter),
                                        valueText = stringResource(R.string.unit_ms, r.jitterMs.roundToInt()),
                                        value = r.jitterMs,
                                        valueRange = 0f..25f,
                                        onValueChange = { v -> onUpdateRanges { it.copy(jitterMs = v) } },
                                        onValueChangeFinished = onRegenerate,
                                    )
                                }
                            }
                        }
                    }
                }

                // Action row: Regenerate + Burst test
                item {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        FilledTonalButton(
                            onClick = onRegenerate,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("regenerate_variations_button"),
                        ) {
                            Icon(Icons.Filled.Casino, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.action_regenerate), maxLines = 1)
                        }
                        FilledTonalButton(
                            onClick = onToggleBurst,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("burst_test_button"),
                        ) {
                            Icon(
                                imageVector = if (state.isBurstPlaying) Icons.Filled.Stop else Icons.Filled.Shuffle,
                                contentDescription = null,
                                tint = if (state.isBurstPlaying) colors.secondary else colors.primary,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(if (state.isBurstPlaying) R.string.action_burst_stop else R.string.action_burst_test),
                                maxLines = 1,
                            )
                        }
                    }
                }

                // Adaptive pad grid rendered cleanly as rows inside LazyColumn
                val chunked = state.items.chunked(columns)
                items(chunked.size) { rowIdx ->
                    val rowItems = chunked[rowIdx]
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        rowItems.forEach { item ->
                            val isPlayingThis = playback.isPlaying && playback.activeTag == "var_${item.index}"
                            VariationPadCard(
                                item = item,
                                isPlaying = isPlayingThis,
                                onPlay = { onPlayVariation(item.index) },
                                onToggleSelect = { onToggleSelect(item.index) },
                                onOpenInStudio = { onOpenInStudio(item.index) },
                                onExportWav = { onExportSingleWav(item.index) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        repeat(columns - rowItems.size) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }

                item { Spacer(modifier = Modifier.height(8.dp)) }
            }
        }

        // Sticky bottom ZIP export bar
        Surface(
            color = colors.surface,
            tonalElevation = 2.dp,
            border = BorderStroke(1.dp, colors.outlineVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.variation_selected_count, selectedCount, state.items.size),
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.onSurface,
                    )
                    TextButton(
                        onClick = onToggleSelectAll,
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(stringResource(R.string.variation_select_all), style = MaterialTheme.typography.labelSmall)
                    }
                }
                Button(
                    onClick = onExportZip,
                    enabled = selectedCount > 0 && !state.isExporting,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("export_zip_button"),
                ) {
                    if (state.isExporting) {
                        CircularProgressIndicator(
                            strokeWidth = 2.dp,
                            color = colors.onPrimary,
                            modifier = Modifier.size(18.dp),
                        )
                    } else {
                        Icon(Icons.Filled.FolderZip, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.action_export_zip))
                }
            }
        }
    }
}

@Composable
private fun VariationPadCard(
    item: VariationItem,
    isPlaying: Boolean,
    onPlay: () -> Unit,
    onToggleSelect: () -> Unit,
    onOpenInStudio: () -> Unit,
    onExportWav: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    var menuOpen by remember { mutableStateOf(false) }

    Surface(
        onClick = onPlay,
        color = if (isPlaying) colors.primaryContainer else colors.surface,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(
            width = if (isPlaying) 2.dp else 1.dp,
            color = if (isPlaying) colors.primary else if (item.isSelected) colors.outlineVariant else colors.outlineVariant.copy(alpha = 0.45f),
        ),
        modifier = modifier.testTag("variation_pad_${item.index}"),
    ) {
        Column(modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 2.dp, bottom = 10.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Checkbox(
                    checked = item.isSelected,
                    onCheckedChange = { onToggleSelect() },
                )
                Text(
                    text = stringResource(R.string.variation_pad_label, item.index + 1),
                    style = MonoValueStyle,
                    fontWeight = FontWeight.SemiBold,
                    color = if (isPlaying) colors.onPrimaryContainer else colors.onSurface,
                    modifier = Modifier.weight(1f),
                )
                Box {
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(
                            imageVector = Icons.Filled.MoreVert,
                            contentDescription = stringResource(R.string.action_more),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.variation_open_studio)) },
                            leadingIcon = { Icon(Icons.Outlined.Tune, null) },
                            onClick = { menuOpen = false; onOpenInStudio() },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.action_export_wav)) },
                            leadingIcon = { Icon(Icons.Outlined.Download, null) },
                            onClick = { menuOpen = false; onExportWav() },
                        )
                    }
                }
            }

            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp)
                    .height(42.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (isPlaying) colors.surface.copy(alpha = 0.55f) else colors.surfaceContainerLow)
                    .padding(horizontal = 6.dp, vertical = 4.dp),
            ) {
                MiniWaveformCanvas(
                    waveform = item.waveform,
                    color = if (isPlaying) colors.secondary else colors.primary.copy(alpha = if (item.isSynthesizing) 0.4f else 0.85f),
                    modifier = Modifier.fillMaxSize(),
                )
            }

            Spacer(modifier = Modifier.height(6.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.PlayArrow,
                    contentDescription = stringResource(R.string.cd_play_variation, item.index + 1),
                    tint = if (isPlaying) colors.secondary else colors.primary,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = item.summary,
                    style = MonoSmallStyle,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
