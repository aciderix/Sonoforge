package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.example.dsp.DspMath
import com.example.model.AudioSource
import com.example.model.DnaFramePreview
import com.example.ui.theme.LocalLayerColors
import com.example.ui.theme.MonoSmallStyle
import kotlin.math.max
import kotlin.math.min

/**
 * Dual A/B waveform canvas overlaying the reference envelope and active procedural synthesis,
 * plus a synchronized live playhead.
 */
@Composable
fun DualWaveformCanvas(
    originalWave: List<Float>,
    synthWave: List<Float>,
    hasOriginal: Boolean,
    activeSource: AudioSource,
    playheadProgress: Float,
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val layers = LocalLayerColors.current
    val synthColor = colors.primary
    val origColor = layers.originalTrace
    val gridColor = colors.outlineVariant.copy(alpha = 0.55f)
    val playheadColor = layers.playhead
    val playedTint = colors.primary.copy(alpha = 0.08f)

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas
        val midY = h * 0.5f
        val maxAmp = h * 0.43f

        // Subtle horizontal guide lines
        drawLine(gridColor, Offset(0f, midY), Offset(w, midY), strokeWidth = 1f)
        drawLine(gridColor.copy(alpha = 0.35f), Offset(0f, midY - maxAmp * 0.6f), Offset(w, midY - maxAmp * 0.6f), 1f)
        drawLine(gridColor.copy(alpha = 0.35f), Offset(0f, midY + maxAmp * 0.6f), Offset(w, midY + maxAmp * 0.6f), 1f)

        if (isPlaying && playheadProgress > 0f) {
            drawRect(playedTint, topLeft = Offset.Zero, size = Size(w * playheadProgress.coerceIn(0f, 1f), h))
        }

        val count = max(originalWave.size, synthWave.size).coerceAtLeast(1)
        val step = w / count
        val barW = (step * 0.58f).coerceAtLeast(1.6f)

        // Original ghost trace (more prominent when listening to Original)
        if (originalWave.isNotEmpty()) {
            val alpha = when {
                !hasOriginal -> 0.22f
                activeSource == AudioSource.ORIGINAL -> 0.85f
                else -> 0.34f
            }
            for (i in originalWave.indices) {
                val amp = (originalWave[i].coerceIn(0f, 1f) * maxAmp).coerceAtLeast(1.5f)
                val x = i * step + (step - barW) * 0.5f
                drawRoundRect(
                    color = origColor.copy(alpha = alpha),
                    topLeft = Offset(x, midY - amp),
                    size = Size(barW, amp * 2f),
                    cornerRadius = CornerRadius(barW * 0.5f, barW * 0.5f),
                )
            }
        }

        // Synthesized waveform trace
        if (synthWave.isNotEmpty()) {
            val synthAlpha = if (activeSource == AudioSource.SYNTH || !hasOriginal) 0.94f else 0.38f
            val innerW = (barW * 0.72f).coerceAtLeast(1.4f)
            for (i in synthWave.indices) {
                val amp = (synthWave[i].coerceIn(0f, 1f) * maxAmp).coerceAtLeast(1.5f)
                val x = i * step + (step - innerW) * 0.5f
                val isBeforePlayhead = isPlaying && (i.toFloat() / synthWave.size) <= playheadProgress
                drawRoundRect(
                    color = if (isBeforePlayhead) synthColor else synthColor.copy(alpha = synthAlpha),
                    topLeft = Offset(x, midY - amp),
                    size = Size(innerW, amp * 2f),
                    cornerRadius = CornerRadius(innerW * 0.5f, innerW * 0.5f),
                )
            }
        }

        // Live playhead line
        if (isPlaying) {
            val px = (playheadProgress.coerceIn(0f, 1f) * w).coerceIn(1f, w - 1f)
            drawLine(playheadColor, Offset(px, 4f), Offset(px, h - 4f), strokeWidth = 3f, cap = StrokeCap.Round)
            drawCircle(playheadColor, radius = 5f, center = Offset(px, 6f))
        }
    }
}

/**
 * Paired 8-band perceptual spectrum comparison (Original vs Synthesized).
 */
@Composable
fun SpectrumBandsCanvas(
    originalBands: List<Float>,
    synthBands: List<Float>,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val layers = LocalLayerColors.current

    Column(modifier = modifier) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        ) {
            val w = size.width
            val h = size.height
            if (w <= 0f || h <= 0f) return@Canvas
            val n = DspMath.BARK_BAND_LABELS.size
            val slot = w / n
            val barW = (slot * 0.30f).coerceAtLeast(4f)
            val gap = (slot * 0.08f).coerceAtLeast(2f)

            drawLine(colors.outlineVariant.copy(alpha = 0.6f), Offset(0f, h - 1f), Offset(w, h - 1f), 1f)
            drawLine(colors.outlineVariant.copy(alpha = 0.3f), Offset(0f, h * 0.5f), Offset(w, h * 0.5f), 1f)

            for (i in 0 until n) {
                val cx = i * slot + slot * 0.5f
                val origV = originalBands.getOrElse(i) { 0f }.coerceIn(0f, 1f)
                val synthV = synthBands.getOrElse(i) { 0f }.coerceIn(0f, 1f)
                val origH = max(3f, origV * (h - 8f))
                val synthH = max(3f, synthV * (h - 8f))
                drawRoundRect(
                    color = layers.originalTrace.copy(alpha = 0.55f),
                    topLeft = Offset(cx - barW - gap * 0.5f, h - origH),
                    size = Size(barW, origH),
                    cornerRadius = CornerRadius(4f, 4f),
                )
                drawRoundRect(
                    color = colors.primary,
                    topLeft = Offset(cx + gap * 0.5f, h - synthH),
                    size = Size(barW, synthH),
                    cornerRadius = CornerRadius(4f, 4f),
                )
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceAround,
        ) {
            DspMath.BARK_BAND_LABELS.forEach { label ->
                Text(
                    text = label,
                    style = MonoSmallStyle,
                    color = colors.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * Compact mirrored waveform silhouette used inside variation trigger pads and library cards.
 */
@Composable
fun MiniWaveformCanvas(
    waveform: List<Float>,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f || waveform.isEmpty()) return@Canvas
        val midY = h * 0.5f
        val maxAmp = h * 0.44f
        val step = w / waveform.size
        val barW = (step * 0.62f).coerceIn(1.5f, 4f)
        for (i in waveform.indices) {
            val amp = (waveform[i].coerceIn(0f, 1f) * maxAmp).coerceAtLeast(1.4f)
            val x = i * step + (step - barW) * 0.5f
            drawRoundRect(
                color = color,
                topLeft = Offset(x, midY - amp),
                size = Size(barW, amp * 2f),
                cornerRadius = CornerRadius(barW * 0.5f, barW * 0.5f),
            )
        }
    }
}

/**
 * DNA trajectory chart plotting extracted formant tracks (F1–F3) and fundamental pitch F0(t).
 */
@Composable
fun DnaTrajectoryCanvas(
    frames: List<DnaFramePreview>,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val layers = LocalLayerColors.current
    val formantColors = listOf(layers.vocal, layers.modal, layers.noise)
    val f0Color = layers.transients

    Column(modifier = modifier) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(148.dp),
        ) {
            val w = size.width
            val h = size.height
            if (w <= 0f || h <= 0f || frames.size < 2) return@Canvas
            val maxFreq = 4600f

            // Reference frequency lines
            listOf(500f, 1500f, 3000f, 4000f).forEach { freq ->
                val y = h - (freq / maxFreq) * h
                drawLine(colors.outlineVariant.copy(alpha = 0.45f), Offset(0f, y), Offset(w, y), 1f)
            }

            // Formant curves F1, F2, F3
            for (k in 0..2) {
                val path = Path()
                var started = false
                for (i in frames.indices) {
                    val fr = frames[i]
                    val freqHz = when (k) {
                        0 -> fr.f1Hz
                        1 -> fr.f2Hz
                        else -> fr.f3Hz
                    }
                    val x = (i.toFloat() / (frames.size - 1)) * w
                    val y = h - (freqHz.coerceIn(100f, maxFreq) / maxFreq) * h
                    if (fr.energy > 0.08f) {
                        if (!started) {
                            path.moveTo(x, y)
                            started = true
                        } else {
                            path.lineTo(x, y)
                        }
                    } else {
                        started = false
                    }
                }
                drawPath(
                    path = path,
                    color = formantColors[k],
                    style = Stroke(width = 3f, cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
            }

            // Voiced pitch F0 contour (scaled gently 2.5x so it stays readable below F1)
            for (i in frames.indices) {
                val fr = frames[i]
                if (fr.voiced >= 0.30f && fr.f0Hz > 40f && fr.energy > 0.08f) {
                    val x = (i.toFloat() / (frames.size - 1)) * w
                    val y = h - ((fr.f0Hz * 2f).coerceIn(80f, maxFreq) / maxFreq) * h
                    drawCircle(color = f0Color, radius = 3.2f, center = Offset(x, y))
                }
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            LegendDot("F1", formantColors[0])
            LegendDot("F2", formantColors[1])
            LegendDot("F3", formantColors[2])
            LegendDot("F0 (×2)", f0Color)
        }
    }
}

@Composable
private fun LegendDot(label: String, color: Color) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
    ) {
        Canvas(modifier = Modifier.height(8.dp).padding(end = 0.dp)) {
            drawCircle(color = color, radius = 4f, center = Offset(4f, size.height * 0.5f))
        }
        Text(
            text = label,
            style = MonoSmallStyle,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 6.dp),
        )
    }
}

@Composable
fun TrimWaveformCanvas(
    waveform: List<Float>,
    durationSec: Float,
    startSec: Float,
    endSec: Float,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val layers = LocalLayerColors.current
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f || waveform.isEmpty() || durationSec <= 0f) return@Canvas
        val midY = h * 0.5f
        val maxAmp = h * 0.42f
        val sFrac = (startSec / durationSec).coerceIn(0f, 1f)
        val eFrac = (endSec / durationSec).coerceIn(sFrac, 1f)
        val sX = sFrac * w
        val eX = eFrac * w

        // Active window highlight
        drawRect(colors.primaryContainer.copy(alpha = 0.55f), Offset(sX, 0f), Size(max(1f, eX - sX), h))

        val step = w / waveform.size
        val barW = (step * 0.6f).coerceAtLeast(1.6f)
        for (i in waveform.indices) {
            val frac = i.toFloat() / waveform.size
            val inside = frac in sFrac..eFrac
            val amp = (waveform[i].coerceIn(0f, 1f) * maxAmp).coerceAtLeast(1.5f)
            val x = i * step + (step - barW) * 0.5f
            drawRoundRect(
                color = if (inside) colors.primary else colors.onSurfaceVariant.copy(alpha = 0.28f),
                topLeft = Offset(x, midY - amp),
                size = Size(barW, amp * 2f),
                cornerRadius = CornerRadius(barW * 0.5f, barW * 0.5f),
            )
        }
        drawLine(layers.playhead, Offset(sX, 0f), Offset(sX, h), strokeWidth = 3f)
        drawLine(layers.playhead, Offset(min(w - 1.5f, eX), 0f), Offset(min(w - 1.5f, eX), h), strokeWidth = 3f)
    }
}
