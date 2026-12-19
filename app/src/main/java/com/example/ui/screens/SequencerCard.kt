package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CompareArrows
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.dsp.EventSequencer
import com.example.model.DetectedEvent
import com.example.model.PatternStep
import com.example.model.SequencePreset
import com.example.model.StudioStage
import com.example.model.VariationParams
import com.example.ui.components.CompactSliderRow
import com.example.ui.theme.LocalLayerColors
import com.example.ui.theme.MonoSmallStyle
import java.util.Locale
import kotlin.math.roundToInt

private fun seqPresetLabelRes(preset: SequencePreset): Int = when (preset) {
    SequencePreset.TIC_TAC -> R.string.seq_preset_tic_tac
    SequencePreset.DOUBLE -> R.string.seq_preset_double
    SequencePreset.GALLOP -> R.string.seq_preset_gallop
    SequencePreset.STUTTER -> R.string.seq_preset_stutter
    SequencePreset.MIRROR -> R.string.seq_preset_mirror
    SequencePreset.SYLLABLES -> R.string.seq_preset_syllables
    SequencePreset.CHAOS -> R.string.seq_preset_chaos
}

@Composable
fun SequencerCard(
    stage: StudioStage.Ready,
    onUpdateLive: ((VariationParams) -> VariationParams) -> Unit,
    onCommit: () -> Unit,
    onUpdateAndSynthesize: (Boolean, (VariationParams) -> VariationParams) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val layers = LocalLayerColors.current
    val p = stage.params
    val events = stage.detectedEvents.ifEmpty {
        listOf(DetectedEvent(0, 0, (stage.recipe.frameCount - 1).coerceAtLeast(1), 0f, 1f, 0.5f, stage.recipe.durationMs))
    }
    var selectedStepIdx by rememberSaveable { mutableIntStateOf(0) }
    val safeSelectedIdx = if (p.patternSteps.isEmpty()) 0 else selectedStepIdx.coerceIn(0, p.patternSteps.lastIndex)

    fun mutateStep(index: Int, autoPlay: Boolean = false, liveOnly: Boolean = false, transform: (PatternStep) -> PatternStep) {
        val updater: (VariationParams) -> VariationParams = { cur ->
            val updated = cur.patternSteps.mapIndexed { i, st ->
                if (i == index) transform(st).sanitized() else st
            }
            cur.copy(patternSteps = updated)
        }
        if (liveOnly) onUpdateLive(updater) else onUpdateAndSynthesize(autoPlay, updater)
    }

    Surface(
        color = if (p.patternEnabled) colors.secondaryContainer.copy(alpha = 0.28f) else colors.surface,
        shape = MaterialTheme.shapes.large,
        border = BorderStroke(
            1.dp,
            if (p.patternEnabled) colors.secondary.copy(alpha = 0.5f) else colors.outlineVariant,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Header + ON/OFF switch
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Filled.QueueMusic,
                    contentDescription = null,
                    tint = colors.secondary,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.seq_title),
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.onSurface,
                    )
                    Text(
                        text = if (events.size <= 1) {
                            stringResource(R.string.seq_desc_one)
                        } else {
                            stringResource(R.string.seq_desc_many, events.size)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = p.patternEnabled,
                    onCheckedChange = { enabled ->
                        onUpdateAndSynthesize(true) { cur ->
                            val seededSteps = if (enabled && cur.patternSteps.isEmpty()) {
                                EventSequencer.buildPresetSteps(SequencePreset.TIC_TAC, events.size, cur.seed)
                            } else {
                                cur.patternSteps
                            }
                            cur.copy(patternEnabled = enabled, patternSteps = seededSteps)
                        }
                        selectedStepIdx = 0
                    },
                    modifier = Modifier.testTag("sequencer_switch"),
                )
            }

            AnimatedVisibility(visible = p.patternEnabled) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    // Detected event atoms visualization strip
                    DetectedEventsBar(
                        envelope = stage.recipe.envelopeThumbnail,
                        events = events,
                        selectedEventIdx = p.patternSteps.getOrNull(safeSelectedIdx)?.let { it.eventIndex % events.size },
                        modifier = Modifier.fillMaxWidth(),
                    )

                    // 1-tap rhythmic/melodic motif presets
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(SequencePreset.entries) { preset ->
                            FilterChip(
                                selected = false,
                                onClick = {
                                    selectedStepIdx = 0
                                    onUpdateAndSynthesize(true) { cur ->
                                        cur.copy(
                                            patternEnabled = true,
                                            patternSteps = EventSequencer.buildPresetSteps(
                                                preset = preset,
                                                eventCount = events.size,
                                                seed = cur.seed + preset.ordinal * 37L,
                                            ),
                                        )
                                    }
                                },
                                label = { Text(stringResource(seqPresetLabelRes(preset))) },
                                modifier = Modifier.testTag("seq_preset_${preset.name.lowercase()}"),
                            )
                        }
                    }

                    // Interactive Step Strip
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(end = 4.dp),
                    ) {
                        itemsIndexed(p.patternSteps) { idx, st ->
                            val isSelected = idx == safeSelectedIdx
                            val bg = when {
                                isSelected -> colors.secondaryContainer
                                st.isRest -> colors.surfaceContainerLow
                                else -> colors.surfaceContainer
                            }
                            val stroke = if (isSelected) colors.secondary else colors.outlineVariant
                            Surface(
                                color = bg,
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(if (isSelected) 1.5.dp else 1.dp, stroke),
                                modifier = Modifier
                                    .widthIn(min = 56.dp)
                                    .heightIn(min = 52.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable { selectedStepIdx = idx }
                                    .testTag("seq_step_$idx"),
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                ) {
                                    if (st.isRest) {
                                        Icon(
                                            imageVector = Icons.Filled.Pause,
                                            contentDescription = stringResource(R.string.seq_rest),
                                            tint = colors.onSurfaceVariant,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Text(
                                            text = "—",
                                            style = MonoSmallStyle,
                                            color = colors.onSurfaceVariant,
                                        )
                                    } else {
                                        val evLabel = "E${(st.eventIndex % events.size) + 1}${if (st.reverse) "⇄" else ""}"
                                        Text(
                                            text = evLabel,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = if (isSelected) colors.onSecondaryContainer else colors.onSurface,
                                        )
                                        val pitchLabel = String.format(Locale.FRANCE, "%+.0fst", st.pitchSemitones)
                                        Text(
                                            text = pitchLabel,
                                            style = MonoSmallStyle,
                                            color = if (st.pitchSemitones >= 2f) layers.transients else colors.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                        if (p.patternSteps.size < 16) {
                            item {
                                Surface(
                                    color = colors.surfaceContainerLow,
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(1.dp, colors.outlineVariant),
                                    modifier = Modifier
                                        .size(width = 52.dp, height = 52.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable {
                                            val curSteps = p.patternSteps
                                            val toAdd = curSteps.getOrNull(safeSelectedIdx) ?: PatternStep()
                                            onUpdateAndSynthesize(true) { cur ->
                                                cur.copy(patternSteps = (cur.patternSteps + toAdd).take(16))
                                            }
                                            selectedStepIdx = curSteps.size.coerceAtMost(15)
                                        }
                                        .testTag("seq_add_step"),
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.Center,
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Add,
                                            contentDescription = stringResource(R.string.seq_add_step),
                                            tint = colors.primary,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Selected Step Editor
                    p.patternSteps.getOrNull(safeSelectedIdx)?.let { step ->
                        Surface(
                            color = colors.surfaceContainerLow,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.7f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(
                                        text = stringResource(R.string.seq_step_label, safeSelectedIdx + 1, p.patternSteps.size),
                                        style = MaterialTheme.typography.labelLarge,
                                        color = colors.onSurface,
                                        modifier = Modifier.weight(1f),
                                    )
                                    FilterChip(
                                        selected = step.isRest,
                                        onClick = { mutateStep(safeSelectedIdx, autoPlay = true) { it.copy(isRest = !it.isRest) } },
                                        label = { Text(stringResource(R.string.seq_rest)) },
                                        leadingIcon = { Icon(Icons.Filled.Pause, null, modifier = Modifier.size(16.dp)) },
                                        modifier = Modifier.padding(end = 6.dp),
                                    )
                                    IconButton(
                                        onClick = {
                                            if (p.patternSteps.size > 1) {
                                                val removeAt = safeSelectedIdx
                                                selectedStepIdx = (removeAt - 1).coerceAtLeast(0)
                                                onUpdateAndSynthesize(true) { cur ->
                                                    cur.copy(patternSteps = cur.patternSteps.filterIndexed { i, _ -> i != removeAt })
                                                }
                                            }
                                        },
                                        enabled = p.patternSteps.size > 1,
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.DeleteOutline,
                                            contentDescription = stringResource(R.string.seq_delete_step),
                                            tint = if (p.patternSteps.size > 1) colors.error else colors.outline,
                                        )
                                    }
                                }

                                if (!step.isRest) {
                                    if (events.size > 1) {
                                        Text(
                                            text = stringResource(R.string.seq_event_label),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.onSurfaceVariant,
                                        )
                                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            items(events) { ev ->
                                                FilterChip(
                                                    selected = (step.eventIndex % events.size) == ev.index,
                                                    onClick = { mutateStep(safeSelectedIdx, autoPlay = true) { it.copy(eventIndex = ev.index) } },
                                                    label = { Text("E${ev.index + 1} · ${ev.durationMs} ms", style = MonoSmallStyle) },
                                                )
                                            }
                                        }
                                    }

                                    FilterChip(
                                        selected = step.reverse,
                                        onClick = { mutateStep(safeSelectedIdx, autoPlay = true) { it.copy(reverse = !it.reverse) } },
                                        label = { Text(stringResource(R.string.seq_reverse)) },
                                        leadingIcon = { Icon(Icons.AutoMirrored.Filled.CompareArrows, null, modifier = Modifier.size(16.dp)) },
                                    )

                                    CompactSliderRow(
                                        label = stringResource(R.string.seq_step_pitch),
                                        valueText = stringResource(R.string.unit_semitones, step.pitchSemitones),
                                        value = step.pitchSemitones,
                                        valueRange = -12f..12f,
                                        onValueChange = { v -> mutateStep(safeSelectedIdx, liveOnly = true) { it.copy(pitchSemitones = v) } },
                                        onValueChangeFinished = onCommit,
                                        accentColor = layers.transients,
                                    )
                                    CompactSliderRow(
                                        label = stringResource(R.string.seq_step_bright),
                                        valueText = stringResource(R.string.unit_percent_signed, (step.brightness * 100f).roundToInt()),
                                        value = step.brightness,
                                        valueRange = -0.5f..0.5f,
                                        onValueChange = { v -> mutateStep(safeSelectedIdx, liveOnly = true) { it.copy(brightness = v) } },
                                        onValueChangeFinished = onCommit,
                                        accentColor = layers.noise,
                                    )
                                    CompactSliderRow(
                                        label = stringResource(R.string.seq_step_gain),
                                        valueText = stringResource(R.string.unit_percent, (step.gain * 100f).roundToInt()),
                                        value = step.gain,
                                        valueRange = 0.2f..1.5f,
                                        onValueChange = { v -> mutateStep(safeSelectedIdx, liveOnly = true) { it.copy(gain = v) } },
                                        onValueChangeFinished = onCommit,
                                        accentColor = layers.vocal,
                                    )
                                    CompactSliderRow(
                                        label = stringResource(R.string.seq_step_dur),
                                        valueText = stringResource(R.string.unit_speed, step.stepDurationScale),
                                        value = step.stepDurationScale,
                                        valueRange = 0.45f..2.0f,
                                        onValueChange = { v -> mutateStep(safeSelectedIdx, liveOnly = true) { it.copy(stepDurationScale = v) } },
                                        onValueChangeFinished = onCommit,
                                        accentColor = layers.modal,
                                    )
                                    CompactSliderRow(
                                        label = stringResource(R.string.seq_step_prob),
                                        valueText = stringResource(R.string.unit_percent, (step.probability * 100f).roundToInt()),
                                        value = step.probability,
                                        valueRange = 0f..1f,
                                        onValueChange = { v -> mutateStep(safeSelectedIdx, liveOnly = true) { it.copy(probability = v) } },
                                        onValueChangeFinished = onCommit,
                                        accentColor = layers.sub,
                                    )
                                }

                                CompactSliderRow(
                                    label = stringResource(R.string.seq_step_gap),
                                    valueText = stringResource(R.string.unit_speed, step.gapAfterScale),
                                    value = step.gapAfterScale,
                                    valueRange = 0f..3.0f,
                                    onValueChange = { v -> mutateStep(safeSelectedIdx, liveOnly = true) { it.copy(gapAfterScale = v) } },
                                    onValueChangeFinished = onCommit,
                                    accentColor = colors.secondary,
                                )
                            }
                        }
                    }

                    HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))

                    // Global Sequencer Timing & Variation
                    CompactSliderRow(
                        label = stringResource(R.string.seq_base_gap),
                        valueText = stringResource(R.string.unit_ms, p.patternGapMs.roundToInt()),
                        value = p.patternGapMs,
                        valueRange = 0f..400f,
                        onValueChange = { v -> onUpdateLive { it.copy(patternGapMs = v) } },
                        onValueChangeFinished = onCommit,
                        accentColor = colors.secondary,
                    )
                    CompactSliderRow(
                        label = stringResource(R.string.seq_swing),
                        valueText = stringResource(R.string.unit_percent, (p.patternSwing * 100f).roundToInt()),
                        value = p.patternSwing,
                        valueRange = 0f..0.7f,
                        onValueChange = { v -> onUpdateLive { it.copy(patternSwing = v) } },
                        onValueChangeFinished = onCommit,
                        accentColor = layers.vocal,
                    )
                    CompactSliderRow(
                        label = stringResource(R.string.seq_randomize),
                        valueText = stringResource(R.string.unit_percent, (p.patternRandomize * 100f).roundToInt()),
                        value = p.patternRandomize,
                        valueRange = 0f..1f,
                        onValueChange = { v -> onUpdateLive { it.copy(patternRandomize = v) } },
                        onValueChangeFinished = onCommit,
                        accentColor = layers.transients,
                    )
                }
            }
        }
    }
}

@Composable
private fun DetectedEventsBar(
    envelope: List<Float>,
    events: List<DetectedEvent>,
    selectedEventIdx: Int?,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val layers = LocalLayerColors.current
    val palette = listOf(layers.transients, layers.vocal, layers.modal, layers.noise, layers.sub, colors.secondary)

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp)
                .clip(RoundedCornerShape(8.dp)),
        ) {
            val w = size.width
            val h = size.height
            drawRect(colors.surfaceContainerLow, size = size)

            events.forEach { ev ->
                val c = palette[ev.index % palette.size]
                val alpha = if (selectedEventIdx == ev.index) 0.42f else 0.18f
                val x0 = ev.startNorm * w
                val x1 = ev.endNorm * w
                drawRect(c.copy(alpha = alpha), topLeft = Offset(x0, 0f), size = Size((x1 - x0).coerceAtLeast(2f), h))
            }

            if (envelope.size >= 2) {
                val barW = (w / envelope.size).coerceAtLeast(1.5f)
                envelope.forEachIndexed { idx, v ->
                    val bh = (v.coerceIn(0f, 1f) * h * 0.85f).coerceAtLeast(2f)
                    val x = idx * w / envelope.size
                    drawRect(
                        color = colors.onSurface.copy(alpha = 0.65f),
                        topLeft = Offset(x, (h - bh) * 0.5f),
                        size = Size((barW * 0.68f).coerceAtLeast(1f), bh),
                    )
                }
            }
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(events) { ev ->
                val c = palette[ev.index % palette.size]
                Text(
                    text = "E${ev.index + 1} (${ev.durationMs} ms)",
                    style = MonoSmallStyle,
                    color = c,
                    fontWeight = if (selectedEventIdx == ev.index) FontWeight.Bold else FontWeight.Normal,
                )
            }
        }
    }
}
