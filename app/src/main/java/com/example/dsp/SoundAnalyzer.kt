package com.example.dsp

import com.example.model.AnalysisStep
import com.example.model.CompactBase64
import com.example.model.DnaFramePreview
import com.example.model.LayerMix
import com.example.model.PartialTrack
import com.example.model.SimilarityReport
import com.example.model.SoundCategory
import com.example.model.SoundRecipe
import com.example.model.VariationParams
import com.example.model.quantizeU8
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Pure on-device WORLD/SMS-grade DSP analyzer.
 * Extracts ONLY compact quantized acoustic curves (40-band Mel spectral envelope,
 * 8-band aperiodicity, F0, voicing, impulsiveness, 2 ms sub-frame micro-envelope,
 * and sparse narrow-band sinusoidal tracks) — zero waveform samples or phase values kept.
 */
class SoundAnalyzer(
    private val synthesizer: SoundSynthesizer = SoundSynthesizer(),
) {
    sealed interface AnalysisOutcome {
        data class Success(val recipe: SoundRecipe, val trimmedOriginal: FloatArray) : AnalysisOutcome
        data object TooShort : AnalysisOutcome
        data object TooQuiet : AnalysisOutcome
    }

    suspend fun analyze(
        rawSamples: FloatArray,
        sampleRate: Int,
        autoTrimSilence: Boolean = true,
        onProgress: (Float, AnalysisStep) -> Unit = { _, _ -> },
    ): AnalysisOutcome {
        onProgress(0.05f, AnalysisStep.DECODE)
        currentCoroutineContext().ensureActive()

        val sr = SoundRecipe.ANALYSIS_SAMPLE_RATE
        val resampled = DspMath.resampleCubic(rawSamples, sampleRate, sr)
        val (sIdx, eIdx) = if (autoTrimSilence) {
            DspMath.trimSilenceBounds(resampled, sr, thresholdRatio = 0.008f)
        } else {
            0 to resampled.size
        }
        val maxSamples = (sr * SoundRecipe.MAX_DURATION_MS) / 1000
        val trimmed = resampled.copyOfRange(sIdx, min(eIdx, sIdx + maxSamples))
        val durationMs = ((trimmed.size.toLong() * 1000L) / sr).toInt()
        if (durationMs < SoundRecipe.MIN_DURATION_MS) return AnalysisOutcome.TooShort

        val (samples, peak) = DspMath.removeDcAndNormalize(trimmed)
        if (peak < 0.002f) return AnalysisOutcome.TooQuiet
        val globalRms = DspMath.rms(samples)
        if (globalRms < 1e-4f) return AnalysisOutcome.TooQuiet
        val crestFactor = 0.92f / globalRms

        // Adaptive hop: 8 ms (256) for <= 4 s, 12 ms (384) for <= 6 s, 16 ms (512) for <= 8 s
        val hop = when {
            durationMs <= 4200 -> 256
            durationMs <= 6400 -> 384
            else -> 512
        }
        val frameCount = ((samples.size + hop - 1) / hop).coerceIn(3, SoundRecipe.MAX_FRAMES)
        val fftSize = 1024
        val half = fftSize / 2
        val binHz = sr.toFloat() / fftSize
        val hann1024 = DspMath.hannWindow(fftSize)
        val hann2048 = DspMath.hannWindow(2048)
        val hannSum = hann1024.sum()
        val fft1024 = FftEngine(fftSize)
        val fft2048 = FftEngine(2048)
        val pitchTool = PitchAndFormant(sr)

        val numBands = SoundRecipe.NUM_ENV_BANDS
        val numAp = SoundRecipe.NUM_AP_BANDS
        val melEdges = DspMath.buildMelBandEdges(numBands, 40f, sr * 0.485f)
        val melCenters = DspMath.buildMelBandCenters(numBands, 40f, sr * 0.485f)

        val rawF0s = FloatArray(frameCount)
        val rawVoiceds = FloatArray(frameCount)
        val frameRms = FloatArray(frameCount)
        val impulsiveness = FloatArray(frameCount)
        val centroids = FloatArray(frameCount)
        val flatnesses = FloatArray(frameCount)
        val fluxes = FloatArray(frameCount)
        val subEnvs = ByteArray(frameCount * SoundRecipe.SUB_ENV_STEPS)
        val envBytes = ByteArray(frameCount * numBands)
        val apBytes = ByteArray(frameCount * numAp)
        val envDbMatrix = Array(frameCount) { FloatArray(numBands) }

        val frameBuf1024 = FloatArray(fftSize)
        val re1024 = FloatArray(fftSize)
        val im1024 = FloatArray(fftSize)
        val power1024 = FloatArray(half)
        val mag1024 = FloatArray(half)
        val prevMag = FloatArray(half)
        val smoothMag = FloatArray(half)

        val re2048 = FloatArray(2048)
        val im2048 = FloatArray(2048)
        val power2048 = FloatArray(1024)
        val apBuf = FloatArray(numAp)

        val framePeaks = Array<List<PeakCandidate>>(frameCount) { emptyList() }
        val dnaList = mutableListOf<DnaFramePreview>()

        // Pass 1: Frame-level YIN F0, RMS, 2 ms sub-frame envelope, impulsiveness
        for (f in 0 until frameCount) {
            if (f % 32 == 0) {
                currentCoroutineContext().ensureActive()
                onProgress(0.08f + 0.30f * (f.toFloat() / frameCount), AnalysisStep.PITCH)
            }
            val center = f * hop
            val start = center - fftSize / 2
            var zcr = 0
            for (i in 0 until fftSize) {
                val idx = start + i
                val v = if (idx in samples.indices) samples[idx] else 0f
                frameBuf1024[i] = v
                if (i > 0 && ((v >= 0f) != (frameBuf1024[i - 1] >= 0f))) zcr++
            }
            val zcrRate = zcr.toFloat() / fftSize

            // RMS strictly over the core hop window so transients aren't smeared by 32 ms FFT
            val hopStart = (center - hop / 2).coerceAtLeast(0)
            val hopEnd = (center + hop / 2).coerceAtMost(samples.size)
            val fRms = DspMath.rms(samples, hopStart, max(hopStart + 1, hopEnd))
            frameRms[f] = fRms

            // 4 sub-frame micro-envelope ratios (~2 ms each) for razor-sharp attacks/plosives
            val subLen = max(4, (hopEnd - hopStart) / SoundRecipe.SUB_ENV_STEPS)
            val refRms = max(fRms, 1e-5f)
            for (s in 0 until SoundRecipe.SUB_ENV_STEPS) {
                val ss = hopStart + s * subLen
                val se = if (s == SoundRecipe.SUB_ENV_STEPS - 1) hopEnd else min(hopEnd, ss + subLen)
                val srRms = if (fRms > 1e-5f && se > ss) DspMath.rms(samples, ss, se) else 0f
                val ratio = (srRms / refRms).coerceIn(0f, SoundRecipe.SUB_ENV_MAX_RATIO)
                subEnvs[f * SoundRecipe.SUB_ENV_STEPS + s] = quantizeU8(ratio, 0f, SoundRecipe.SUB_ENV_MAX_RATIO)
            }

            // Local peak-to-RMS impulsiveness (for gravel, fire crackle, slap, gunshot snap)
            var localPeak = 0f
            for (i in hopStart until hopEnd) {
                val a = abs(samples[i])
                if (a > localPeak) localPeak = a
            }
            val localCrest = if (fRms > 1e-4f) localPeak / fRms else 1f
            // Gaussian white noise crest ~ 3.0; crackly/impulsive frames > 4.2
            impulsiveness[f] = ((localCrest - 3.3f) / 3.5f).coerceIn(0f, 1f)

            // YIN pitch only when frame has audible energy
            if (fRms > 0.004f) {
                val pitch = pitchTool.estimatePitchYin(frameBuf1024)
                val zcrGate = if (zcrRate > 0.22f) ((0.38f - zcrRate) / 0.16f).coerceIn(0f, 1f) else 1f
                rawF0s[f] = pitch.f0Hz
                rawVoiceds[f] = (pitch.voiced * zcrGate).coerceIn(0f, 1f)
            } else {
                rawF0s[f] = 0f
                rawVoiceds[f] = 0f
            }
        }

        val (smoothedF0s, voiceds, pitchStats) = pitchTool.smoothPitchContour(rawF0s, rawVoiceds)
        val medianF0 = pitchStats.first
        val f0Jitter = pitchStats.second

        // Pass 2: 40-band CheapTrick spectral envelope + 8-band aperiodicity + sharp partial candidates
        val dnaStride = max(1, frameCount / 60)
        var modalEnergyAcc = 0.0
        var totalEnergyAcc = 0.0
        var subEnergyAcc = 0.0
        var periodicEnergyAcc = 0.0
        var aperiodicEnergyAcc = 0.0

        for (f in 0 until frameCount) {
            if (f % 24 == 0) {
                currentCoroutineContext().ensureActive()
                onProgress(0.40f + 0.36f * (f.toFloat() / frameCount), AnalysisStep.FORMANTS)
            }
            val center = f * hop
            val start1024 = center - fftSize / 2
            for (i in 0 until fftSize) {
                val idx = start1024 + i
                re1024[i] = (if (idx in samples.indices) samples[idx] else 0f) * hann1024[i]
                im1024[i] = 0f
            }
            fft1024.forward(re1024, im1024)

            var magSum = 0.0
            var wFreq = 0.0
            var flux = 0.0
            var framePow = 0.0
            var lowPow = 0.0
            for (k in 0 until half) {
                val p = re1024[k] * re1024[k] + im1024[k] * im1024[k]
                val m = sqrt(p)
                power1024[k] = p
                mag1024[k] = m
                if (k >= 1) {
                    magSum += m
                    wFreq += m * k * binHz
                    val d = m - prevMag[k]
                    if (d > 0f) flux += d
                    prevMag[k] = m
                    framePow += p
                    if (k * binHz <= 240f) lowPow += p
                }
            }
            centroids[f] = if (magSum > 1e-6) (wFreq / magSum).toFloat().coerceIn(60f, 15000f) else 1000f
            flatnesses[f] = DspMath.spectralFlatness(mag1024, 2, min(half - 1, (12000f / binHz).toInt()))
            fluxes[f] = flux.toFloat()

            val f0 = smoothedF0s[f]
            val voc = voiceds[f]

            // 40-band CheapTrick-smoothed Mel envelope (relative dB -72..0)
            val envDb = envDbMatrix[f]
            pitchTool.extractMelEnvelopeDb(power1024, fftSize, f0, voc, melEdges, envDb, smoothMag)
            val envOffset = f * numBands
            for (b in 0 until numBands) {
                envBytes[envOffset + b] = quantizeU8(envDb[b], SoundRecipe.ENV_REL_DB_FLOOR, 0f)
            }

            // 8-band aperiodicity via 2048-pt FFT when voiced
            if (voc >= 0.22f && f0 >= 52f) {
                val start2048 = center - 1024
                for (i in 0 until 2048) {
                    val idx = start2048 + i
                    re2048[i] = (if (idx in samples.indices) samples[idx] else 0f) * hann2048[i]
                    im2048[i] = 0f
                }
                fft2048.forward(re2048, im2048)
                for (k in 0 until 1024) {
                    power2048[k] = re2048[k] * re2048[k] + im2048[k] * im2048[k]
                }
                pitchTool.estimateBandAperiodicity(power2048, f0, voc, apBuf)
            } else {
                apBuf.fill(1f)
            }
            val apOffset = f * numAp
            for (b in 0 until numAp) {
                apBytes[apOffset + b] = quantizeU8(apBuf[b], 0f, 1f)
            }

            // Energy accounting for layer activity meters
            val fE = (frameRms[f] * frameRms[f]).toDouble()
            totalEnergyAcc += fE
            val meanAp = (apBuf[0] + apBuf[1] + apBuf[2] + apBuf[3]) * 0.25f
            periodicEnergyAcc += fE * (1f - meanAp)
            aperiodicEnergyAcc += fE * meanAp
            if (framePow > 1e-9) subEnergyAcc += fE * (lowPow / framePow)

            // Detect strictly sharp non-harmonic sinusoidal peaks (> 13.5 dB above off-lobe background)
            var frameModalPow = 0.0
            if (frameRms[f] > 0.008f) {
                val peaks = detectSharpPeaks(mag1024, binHz, hannSum, f0, voc)
                for (pk in peaks) frameModalPow += pk.amp * pk.amp * 0.5
                // If >= 2 strong inharmonic peaks carry > 30% of frame energy, treat frame as inharmonic metallic
                // (so all bell/glass modes — including the lowest mode — render as clean partials instead of buzzing at F0)
                if (peaks.size >= 2 && fE > 1e-8 && frameModalPow > fE * 0.30) {
                    val allPeaks = detectSharpPeaks(mag1024, binHz, hannSum, 0f, 0f)
                    framePeaks[f] = allPeaks
                    frameModalPow = allPeaks.sumOf { (it.amp * it.amp * 0.5f).toDouble() }
                    voiceds[f] *= 0.15f
                    apBuf.fill(1f)
                    for (b in 0 until numAp) apBytes[apOffset + b] = quantizeU8(1f, 0f, 1f)
                } else {
                    framePeaks[f] = peaks
                }
                modalEnergyAcc += frameModalPow
            }

            if (f % dnaStride == 0 || f == frameCount - 1) {
                val (f1, f2, f3) = pitchTool.readTopThreeFormants(melCenters, envDb)
                dnaList.add(
                    DnaFramePreview(
                        timeNorm = DspMath.round3(f.toFloat() / max(1, frameCount - 1)),
                        energy = DspMath.round3(frameRms[f]),
                        f0Hz = DspMath.round1(f0),
                        voiced = DspMath.round2(voc),
                        f1Hz = f1,
                        f2Hz = f2,
                        f3Hz = f3,
                    )
                )
            }
        }

        // Normalize DNA preview energy to 0..1
        val maxDnaE = dnaList.maxOfOrNull { it.energy }?.coerceAtLeast(1e-5f) ?: 1f
        val normDna = dnaList.map { it.copy(energy = DspMath.round3(it.energy / maxDnaE)) }

        // Pass 3: Track sharp sinusoidal peaks into continuous partial tracks
        onProgress(0.79f, AnalysisStep.PARTIALS)
        currentCoroutineContext().ensureActive()
        val partialTracks = trackPartials(framePeaks)
        val transientCount = countTransients(fluxes, frameRms)

        // Quantize compact 1D tracks
        val rmsBytes = ByteArray(frameCount) { f ->
            quantizeU8(DspMath.ampToDb(frameRms[f], SoundRecipe.RMS_DB_FLOOR), SoundRecipe.RMS_DB_FLOOR, 0f)
        }
        val f0Bytes = ByteArray(frameCount * 2)
        for (f in 0 until frameCount) {
            val encoded = (smoothedF0s[f] * 10f).roundToInt().coerceIn(0, 30000)
            f0Bytes[f * 2] = ((encoded ushr 8) and 0xFF).toByte()
            f0Bytes[f * 2 + 1] = (encoded and 0xFF).toByte()
        }
        val voicingBytes = ByteArray(frameCount) { f -> quantizeU8(voiceds[f], 0f, 1f) }
        val impBytes = ByteArray(frameCount) { f -> quantizeU8(impulsiveness[f], 0f, 1f) }

        // Aggregate acoustic statistics
        var wSum = 0f
        var vAcc = 0f
        var cAcc = 0f
        var flAcc = 0f
        var impAcc = 0f
        for (f in 0 until frameCount) {
            val w = frameRms[f]
            wSum += w
            vAcc += voiceds[f] * w
            cAcc += centroids[f] * w
            flAcc += flatnesses[f] * w
            impAcc += impulsiveness[f] * w
        }
        val voicedRatio = if (wSum > 1e-5f) (vAcc / wSum).coerceIn(0f, 1f) else 0f
        val avgCentroid = if (wSum > 1e-5f) cAcc / wSum else 1000f
        val avgFlatness = if (wSum > 1e-5f) flAcc / wSum else 0.3f
        val crackleDensity = if (wSum > 1e-5f) (impAcc / wSum).coerceIn(0f, 1f) else 0f

        val modalShare = if (totalEnergyAcc > 1e-9) sqrt(modalEnergyAcc / totalEnergyAcc).toFloat().coerceIn(0f, 1f) else 0f
        val category = classifyCategory(
            voicedRatio = voicedRatio,
            medianF0 = medianF0,
            avgFlatness = avgFlatness,
            avgCentroid = avgCentroid,
            crestFactor = crestFactor,
            transientCount = transientCount,
            modalShare = modalShare,
            partialCount = partialTracks.size,
            durationMs = durationMs,
        )

        val safeTot = totalEnergyAcc.coerceAtLeast(1e-9)
        val baseMix = LayerMix(
            vocal = DspMath.round3(sqrt(periodicEnergyAcc / safeTot).toFloat().coerceIn(0.05f, 1f)),
            transients = DspMath.round3(((crestFactor - 2.5f) / 8f).coerceIn(0.15f, 1f)),
            noise = DspMath.round3(sqrt(aperiodicEnergyAcc / safeTot).toFloat().coerceIn(0.10f, 1f)),
            modal = DspMath.round3(modalShare.coerceIn(0.05f, 1f)),
            sub = DspMath.round3(sqrt(subEnergyAcc / safeTot).toFloat().coerceIn(0.08f, 1f)),
        )

        val sourceSpectrum = DspMath.computeAverageBandSpectrum(samples, sr)
        val envelopeThumb = DspMath.buildWaveformThumbnail(samples, 48)

        var recipe = SoundRecipe(
            category = category.name,
            durationMs = durationMs,
            analysisSampleRate = sr,
            hopSamples = hop,
            frameCount = frameCount,
            bandCentersHz = melCenters.map { DspMath.round1(it) },
            voicedRatio = DspMath.round3(voicedRatio),
            medianF0Hz = DspMath.round1(medianF0),
            f0Jitter = DspMath.round3(f0Jitter),
            spectralCentroidHz = DspMath.round1(avgCentroid),
            crackleDensity = DspMath.round3(crackleDensity),
            transientCount = transientCount,
            frameRmsDbB64 = CompactBase64.encode(rmsBytes),
            f0TenthsHzB64 = CompactBase64.encode(f0Bytes),
            voicingB64 = CompactBase64.encode(voicingBytes),
            impulsivenessB64 = CompactBase64.encode(impBytes),
            aperiodicityB64 = CompactBase64.encode(apBytes),
            spectralEnvB64 = CompactBase64.encode(envBytes),
            subEnvB64 = CompactBase64.encode(subEnvs),
            partialTracks = partialTracks,
            baseMix = baseMix,
            similarity = SimilarityReport(0, 0, 0, 0),
            sourceBandSpectrum = sourceSpectrum,
            envelopeThumbnail = envelopeThumb,
            dnaFrames = normDna,
        )

        // Pass 4: Synthesize faithful render & compute strict, honest frame-by-frame similarity
        onProgress(0.86f, AnalysisStep.CALIBRATE)
        currentCoroutineContext().ensureActive()
        val synth32k = synthesizer.synthesizeInternal(recipe, VariationParams(), sr)
        val report = computeStrictSimilarity(
            original = samples,
            synth = synth32k,
            origFrameRms = frameRms,
            smoothedF0s = smoothedF0s,
            voiceds = voiceds,
            voicedRatio = voicedRatio,
            origEnvDb = envDbMatrix,
            melEdges = melEdges,
            hop = hop,
            fft = fft1024,
            hann = hann1024,
            pitchTool = pitchTool,
        )
        recipe = recipe.copy(similarity = report)

        onProgress(1f, AnalysisStep.DONE)
        return AnalysisOutcome.Success(recipe = recipe, trimmedOriginal = samples)
    }

    private data class PeakCandidate(val freqHz: Float, val amp: Float, val prominenceDb: Float)

    private fun detectSharpPeaks(
        mag: FloatArray,
        binHz: Float,
        hannSum: Float,
        f0Hz: Float,
        voicing: Float,
    ): List<PeakCandidate> {
        val half = mag.size
        val minBin = max(5, (140f / binHz).toInt())
        val maxBin = min(half - 6, (11500f / binHz).toInt())
        val results = mutableListOf<PeakCandidate>()

        for (k in minBin..maxBin) {
            val m = mag[k]
            if (m <= mag[k - 1] || m < mag[k + 1] || m < 0.01f) continue
            // Hann main lobe spans +-2 bins; measure local floor strictly outside the lobe (+-3..+-5)
            val shoulder = max(mag[k - 2], mag[k + 2])
            if (m < shoulder * 2.1f) continue
            val bg = (
                mag[k - 5] + mag[k - 4] + mag[k - 3] +
                    mag[k + 3] + mag[k + 4] + mag[k + 5]
                ) / 6f + 1e-6f
            val promDb = DspMath.ampToDb(m / bg, 0f)
            if (promDb < 13.5f) continue

            // Parabolic interpolation for exact sub-bin frequency and peak magnitude
            val y0 = mag[k - 1]; val y1 = m; val y2 = mag[k + 1]
            val denom = y0 - 2f * y1 + y2
            val delta = if (abs(denom) > 1e-7f) (0.5f * (y0 - y2) / denom).coerceIn(-0.5f, 0.5f) else 0f
            val freq = (k + delta) * binHz

            // Skip integer harmonics of F0 on voiced frames (measured relative to F0 spacing, NOT freq!)
            if (voicing >= 0.40f && f0Hz >= 55f) {
                val nearestHarm = max(1, (freq / f0Hz).roundToInt())
                val tolHz = min(48f, max(18f, f0Hz * 0.18f))
                if (nearestHarm <= 18 && abs(freq - nearestHarm * f0Hz) < tolHz) continue
            }

            // Convert Hann-windowed parabolic FFT magnitude to true peak sine amplitude
            val peakMag = max(y1, y1 - 0.25f * (y0 - y2) * delta)
            val amp = (2f * peakMag / hannSum).coerceIn(0f, 1.2f)
            if (amp >= 0.014f) {
                results.add(PeakCandidate(freq, amp, promDb))
            }
        }
        return results.sortedByDescending { it.amp * it.prominenceDb }.take(6)
    }

    private fun trackPartials(framePeaks: Array<List<PeakCandidate>>): List<PartialTrack> {
        data class Active(val start: Int, val freqs: MutableList<Float>, val amps: MutableList<Float>, var missed: Int = 0)
        val active = mutableListOf<Active>()
        val finished = mutableListOf<Active>()

        for (f in framePeaks.indices) {
            val peaks = framePeaks[f].toMutableList()
            val iter = active.iterator()
            while (iter.hasNext()) {
                val tr = iter.next()
                val lastF = tr.freqs.last()
                val matchIdx = peaks.indices.minByOrNull { i -> abs(peaks[i].freqHz - lastF) / lastF }
                if (matchIdx != null && abs(peaks[matchIdx].freqHz - lastF) / lastF <= 0.11f) {
                    val pk = peaks.removeAt(matchIdx)
                    tr.freqs.add(DspMath.round1(pk.freqHz))
                    tr.amps.add(DspMath.round3(pk.amp))
                    tr.missed = 0
                } else {
                    tr.missed++
                    if (tr.missed >= 2) {
                        if (tr.freqs.size >= 4) finished.add(tr)
                        iter.remove()
                    } else {
                        tr.freqs.add(lastF)
                        tr.amps.add(0f)
                    }
                }
            }
            for (pk in peaks) {
                if (active.size < 10) {
                    active.add(Active(f, mutableListOf(DspMath.round1(pk.freqHz)), mutableListOf(DspMath.round3(pk.amp))))
                }
            }
        }
        finished.addAll(active.filter { it.freqs.size >= 4 })

        // Keep the 18 strongest sustained tracks so JSON stays compact
        return finished
            .sortedByDescending { tr -> tr.amps.sumOf { (it * it).toDouble() } }
            .take(18)
            .sortedBy { it.start }
            .map { PartialTrack(it.start, it.freqs, it.amps) }
    }

    private fun countTransients(fluxes: FloatArray, frameRms: FloatArray): Int {
        if (fluxes.size < 3) return 0
        val maxF = fluxes.maxOrNull()?.coerceAtLeast(1e-5f) ?: return 0
        val meanF = fluxes.average().toFloat()
        val thresh = max(meanF * 2.1f, maxF * 0.25f)
        val maxR = frameRms.maxOrNull()?.coerceAtLeast(1e-5f) ?: return 0
        var count = if (frameRms[0] > maxR * 0.35f) 1 else 0
        var last = if (count > 0) 0 else -4
        for (i in 1 until fluxes.size - 1) {
            if (i - last >= 4 && fluxes[i] > fluxes[i - 1] && fluxes[i] >= fluxes[i + 1] && fluxes[i] >= thresh) {
                count++
                last = i
            }
        }
        return count.coerceAtMost(99)
    }

    private fun classifyCategory(
        voicedRatio: Float,
        medianF0: Float,
        avgFlatness: Float,
        avgCentroid: Float,
        crestFactor: Float,
        transientCount: Int,
        modalShare: Float,
        partialCount: Int,
        durationMs: Int,
    ): SoundCategory {
        if (modalShare >= 0.32f && partialCount >= 2 && avgCentroid >= 550f && avgFlatness < 0.25f) return SoundCategory.METAL
        if (voicedRatio >= 0.35f && medianF0 in 65f..600f) return SoundCategory.VOICE
        if (crestFactor >= 6.0f && transientCount >= 1 && durationMs <= 2200) return SoundCategory.IMPACT
        if (avgFlatness >= 0.28f && voicedRatio < 0.22f) return SoundCategory.FOLEY
        if (modalShare >= 0.35f || (voicedRatio >= 0.30f && avgFlatness < 0.14f)) return SoundCategory.SYNTH
        return if (voicedRatio < 0.20f) SoundCategory.FOLEY else SoundCategory.HYBRID
    }

    private fun computeStrictSimilarity(
        original: FloatArray,
        synth: FloatArray,
        origFrameRms: FloatArray,
        smoothedF0s: FloatArray,
        voiceds: FloatArray,
        voicedRatio: Float,
        origEnvDb: Array<FloatArray>,
        melEdges: FloatArray,
        hop: Int,
        fft: FftEngine,
        hann: FloatArray,
        pitchTool: PitchAndFormant,
    ): SimilarityReport {
        // Align lengths so short clips aren't skewed by the tiny safety tail
        val alignedSynth = if (synth.size > original.size) synth.copyOfRange(0, original.size) else synth
        val bins = 96
        val envA = DspMath.buildRmsEnvelope(original, bins)
        val envB = DspMath.buildRmsEnvelope(alignedSynth, bins)
        val envSim = DspMath.cosineSimilarity(envA, envB)

        // Frame-by-frame 40-band spectral envelope cosine similarity (sampled across up to 40 frames)
        val fftSize = fft.size
        val half = fftSize / 2
        val re = FloatArray(fftSize)
        val im = FloatArray(fftSize)
        val pow = FloatArray(half)
        val smooth = FloatArray(half)
        val synDb = FloatArray(SoundRecipe.NUM_ENV_BANDS)
        val origLin = FloatArray(SoundRecipe.NUM_ENV_BANDS)
        val synLin = FloatArray(SoundRecipe.NUM_ENV_BANDS)

        val stride = max(1, origFrameRms.size / 40)
        var specAcc = 0f
        var specW = 0f
        val maxRms = origFrameRms.maxOrNull()?.coerceAtLeast(1e-5f) ?: 1f

        var f = 0
        while (f < origFrameRms.size) {
            val w = origFrameRms[f] / maxRms
            if (w > 0.10f) {
                val center = f * hop
                val start = center - fftSize / 2
                for (i in 0 until fftSize) {
                    val idx = start + i
                    re[i] = (if (idx in alignedSynth.indices) alignedSynth[idx] else 0f) * hann[i]
                    im[i] = 0f
                }
                fft.forward(re, im)
                for (k in 0 until half) pow[k] = re[k] * re[k] + im[k] * im[k]
                // Match CheapTrick smoothing width with the original frame for an apples-to-apples comparison
                pitchTool.extractMelEnvelopeDb(pow, fftSize, smoothedF0s[f], voiceds[f], melEdges, synDb, smooth)
                // Compute honest perceptual log-spectral distance (RMS dB error over active bands > -48 dB)
                var sqErr = 0.0
                var bandW = 0.0
                for (b in 0 until SoundRecipe.NUM_ENV_BANDS) {
                    val o = origEnvDb[f][b].coerceAtLeast(-54f)
                    val s = synDb[b].coerceAtLeast(-54f)
                    if (o > -48f || s > -48f) {
                        val bw = ((max(o, s) + 54f) / 54f).coerceIn(0.15f, 1f).toDouble()
                        val diff = (o - s).toDouble()
                        sqErr += diff * diff * bw
                        bandW += bw
                    }
                    origLin[b] = ((o + 54f) / 54f).coerceIn(0f, 1f)
                    synLin[b] = ((s + 54f) / 54f).coerceIn(0f, 1f)
                }
                val lsdDb = if (bandW > 1e-4) sqrt(sqErr / bandW).toFloat() else 0f
                // 0 dB -> 1.0, 3 dB -> 0.90, 6 dB -> 0.80, 12 dB -> 0.60, 24 dB -> 0.20
                val lsdScore = (1f - lsdDb / 30f).coerceIn(0f, 1f)
                val cosScore = DspMath.cosineSimilarity(origLin, synLin)
                specAcc += (0.72f * lsdScore + 0.28f * cosScore) * w
                specW += w
            }
            f += stride
        }
        val specSim = if (specW > 1e-4f) (specAcc / specW).coerceIn(0f, 1f) else envSim

        // Pitch / voicing / centroid agreement on loudest region
        val loudestFrame = origFrameRms.indices.maxByOrNull { origFrameRms[it] } ?: 0
        val center = loudestFrame * hop
        val sOrig = FloatArray(1024) { i -> original.getOrElse(center - 512 + i) { 0f } }
        val sSyn = FloatArray(1024) { i -> synth.getOrElse(center - 512 + i) { 0f } }
        val pOrig = pitchTool.estimatePitchYin(sOrig)
        val pSyn = pitchTool.estimatePitchYin(sSyn)
        val pitchSim = if (voicedRatio > 0.25f && pOrig.f0Hz > 50f && pSyn.f0Hz > 50f) {
            val fRatio = min(pOrig.f0Hz, pSyn.f0Hz) / max(pOrig.f0Hz, pSyn.f0Hz)
            (0.65f * fRatio + 0.35f * (1f - abs(pOrig.voiced - pSyn.voiced))).coerceIn(0f, 1f)
        } else {
            val vAgree = 1f - abs(pOrig.voiced - pSyn.voiced)
            (0.55f * specSim + 0.45f * vAgree).coerceIn(0f, 1f)
        }

        val overall = (0.38f * envSim + 0.44f * specSim + 0.18f * pitchSim).coerceIn(0f, 1f)
        return SimilarityReport(
            overallPercent = (overall * 100f).roundToInt().coerceIn(5, 99),
            envelopePercent = (envSim * 100f).roundToInt().coerceIn(5, 99),
            spectrumPercent = (specSim * 100f).roundToInt().coerceIn(5, 99),
            pitchPercent = (pitchSim * 100f).roundToInt().coerceIn(5, 99),
        )
    }
}
