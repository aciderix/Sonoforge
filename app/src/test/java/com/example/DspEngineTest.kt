package com.example

import com.example.audio.AudioExporter
import com.example.audio.GameRuntimeExporter
import com.example.dsp.BiquadFilter
import com.example.dsp.CloudEngine
import com.example.dsp.DopplerProcessor
import com.example.dsp.DspMath
import com.example.dsp.EventDetector
import com.example.dsp.EventSequencer
import com.example.dsp.PitchAndFormant
import com.example.dsp.RecipeMorpher
import com.example.dsp.SceneMixer
import com.example.dsp.SeededRng
import com.example.dsp.SegmentAnalyzer
import com.example.dsp.SoundAnalyzer
import com.example.dsp.SoundSynthesizer
import com.example.dsp.SpatialProcessor
import com.example.dsp.VariationGenerator
import com.example.model.AcousticSpace
import com.example.model.CloudPreset
import com.example.model.ContourMode
import com.example.model.LockableParam
import com.example.model.MorphMode
import com.example.model.MutationIntensity
import com.example.model.MutationRanges
import com.example.model.PatternStep
import com.example.model.QuickPreset
import com.example.model.RecipeBundleJson
import com.example.model.SceneLayerState
import com.example.model.SequencePreset
import com.example.model.SoundCategory
import com.example.model.SoundRecipe
import com.example.model.VariationParams
import com.example.model.sanitizeOrNull
import com.squareup.moshi.Moshi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

class DspEngineTest {

    @Test
    fun fftDetectsExactSinePeak() {
        val n = 1024
        val sr = 32000
        val targetHz = 1000f
        val re = FloatArray(n) { i -> sin(2.0 * PI * targetHz * i / sr).toFloat() }
        val im = FloatArray(n)
        DspMath.fftInPlace(re, im)

        var maxBin = 0
        var maxMag = 0f
        for (k in 1 until n / 2) {
            val m = sqrt(re[k] * re[k] + im[k] * im[k])
            if (m > maxMag) {
                maxMag = m
                maxBin = k
            }
        }
        val detectedHz = maxBin * sr.toFloat() / n
        assertTrue("Expected ~1000 Hz, got $detectedHz Hz", abs(detectedHz - targetHz) < 35f)
    }

    @Test
    fun yinEstimatesVocalFundamentalAccurately() {
        val sr = 32000
        for (f0 in listOf(110f, 185f, 290f)) {
            val frame = FloatArray(1024) { i ->
                val t = i.toDouble() / sr
                (sin(2 * PI * f0 * t) + 0.6 * sin(2 * PI * f0 * 2 * t) + 0.35 * sin(2 * PI * f0 * 3 * t)).toFloat()
            }
            val est = PitchAndFormant.estimatePitchYin(frame, sr)
            assertTrue("Expected strong voicing for $f0 Hz, got ${est.voiced}", est.voiced > 0.85f)
            assertTrue("Expected ~$f0 Hz, got ${est.f0Hz} Hz", abs(est.f0Hz - f0) < 4.5f)
        }
    }

    @Test
    fun pureFilteredNoiseStaysUnvoicedWithoutMidiBuzz() = runTest {
        val sr = 32000
        val len = (sr * 0.6f).toInt()
        val rng = SeededRng(17L)
        val lp = BiquadFilter().apply { setLowpass(2400f, 0.8f, sr) }
        val hp = BiquadFilter().apply { setHighpass(650f, 0.8f, sr) }
        val noise = FloatArray(len) { i ->
            val t = i.toFloat() / sr
            val env = (t / 0.08f).coerceAtMost(1f) * ((0.6f - t) / 0.12f).coerceIn(0f, 1f)
            hp.process(lp.process(rng.nextGaussianApprox() * 0.35f)) * env
        }

        val outcome = SoundAnalyzer().analyze(noise, sr, autoTrimSilence = false)
        assertTrue(outcome is SoundAnalyzer.AnalysisOutcome.Success)
        val recipe = (outcome as SoundAnalyzer.AnalysisOutcome.Success).recipe
        println("NOISE sim=${recipe.similarity} voiced=${recipe.voicedRatio} partials=${recipe.partialTracks.size}")

        assertTrue("Noise should stay unvoiced, got ${recipe.voicedRatio}", recipe.voicedRatio < 0.08f)
        assertTrue("Filtered noise should have no fake partial tracks, got ${recipe.partialTracks.size}", recipe.partialTracks.isEmpty())
        assertTrue("Noise envelope sim too low: ${recipe.similarity.envelopePercent}", recipe.similarity.envelopePercent >= 80)
        assertTrue("Noise spectrum sim too low: ${recipe.similarity.spectrumPercent}", recipe.similarity.spectrumPercent >= 82)
    }

    @Test
    fun expressiveVoiceGlideAndFricativeReconstructsFaithfullyAndDeterministically() = runTest {
        val sr = 32000
        val dur = 0.65f
        val len = (sr * dur).toInt()
        val rng = SeededRng(99L)
        var phase = 0.0
        val sHp = BiquadFilter().apply { setHighpass(4800f, 0.9f, sr) }

        val signal = FloatArray(len) { i ->
            val t = i.toFloat() / sr
            if (t < 0.46f) {
                val u = t / 0.46f
                // Rising-then-falling F0 contour (145 -> 215 -> 160 Hz)
                val f0 = 145f + 70f * sin(PI.toFloat() * u)
                phase += 2.0 * PI * f0 / sr
                // /a/ (730/1090/2440) morphing smoothly toward /i/ (270/2290/3010)
                val f1 = 730f + (270f - 730f) * u
                val f2 = 1090f + (2290f - 1090f) * u
                val f3 = 2440f + (3010f - 2440f) * u
                var vocal = 0.0
                var h = 1
                while (h * f0 < 9000f) {
                    val fh = h * f0
                    val glottal = 1.0 / (h * h * 0.18 + 1.0)
                    val g1 = exp(-((fh - f1) * (fh - f1)) / (2.0 * 110.0 * 110.0))
                    val g2 = 0.75 * exp(-((fh - f2) * (fh - f2)) / (2.0 * 150.0 * 150.0))
                    val g3 = 0.40 * exp(-((fh - f3) * (fh - f3)) / (2.0 * 210.0 * 210.0))
                    vocal += glottal * (g1 + g2 + g3) * sin(phase * h)
                    h++
                }
                val env = (t / 0.03f).coerceAtMost(1f) * ((0.46f - t) / 0.04f).coerceIn(0f, 1f)
                val breath = rng.nextGaussianApprox() * 0.015f
                (vocal.toFloat() * 0.42f + breath) * env
            } else {
                // Unvoiced /s/ fricative tail (0.46..0.65 s)
                val u = (t - 0.46f) / 0.19f
                val env = (u / 0.12f).coerceAtMost(1f) * ((1f - u) / 0.25f).coerceIn(0f, 1f)
                sHp.process(rng.nextGaussianApprox() * 0.22f) * env
            }
        }

        val outcome = SoundAnalyzer().analyze(signal, sr, autoTrimSilence = false)
        assertTrue(outcome is SoundAnalyzer.AnalysisOutcome.Success)
        val success = outcome as SoundAnalyzer.AnalysisOutcome.Success
        val recipe = success.recipe
        println("VOICE sim=${recipe.similarity} voiced=${recipe.voicedRatio} f0=${recipe.medianF0Hz} frames=${recipe.frameCount}")

        assertTrue("Expected frames > 30, got ${recipe.frameCount}", recipe.frameCount > 30)
        assertTrue("Expected voiced ratio > 0.35, got ${recipe.voicedRatio}", recipe.voicedRatio > 0.35f)
        assertTrue("Voice envelope sim too low: ${recipe.similarity.envelopePercent}", recipe.similarity.envelopePercent >= 80)
        assertTrue("Voice spectrum sim too low: ${recipe.similarity.spectrumPercent}", recipe.similarity.spectrumPercent >= 80)
        assertTrue("Voice overall sim too low: ${recipe.similarity.overallPercent}", recipe.similarity.overallPercent >= 78)

        val synth = SoundSynthesizer()
        val params = VariationParams(seed = 123456L)
        val t0 = System.nanoTime()
        val outA = synth.synthesize(recipe, params, SoundRecipe.SYNTH_SAMPLE_RATE)
        val elapsedMs = (System.nanoTime() - t0) / 1_000_000L
        val outB = synth.synthesize(recipe, params, SoundRecipe.SYNTH_SAMPLE_RATE)
        val outDiffSeed = synth.synthesize(recipe, params.copy(seed = 987654L), SoundRecipe.SYNTH_SAMPLE_RATE)
        println("VOICE synth time=${elapsedMs}ms rmsOrig=${DspMath.rms(success.trimmedOriginal)} rmsSynth=${DspMath.rms(outA)}")

        assertTrue(outA.isNotEmpty())
        assertTrue(outA.all { it.isFinite() && it in -1f..1f })
        assertArrayEquals(outA, outB, 1e-6f)
        assertFalse("Different seed should alter realization", outA.contentEquals(outDiffSeed))
        assertTrue("1s-class voice synth took too long: ${elapsedMs}ms", elapsedMs < 2000L)
    }

    @Test
    fun crispNoisyImpactReconstructsWithSharpEnvelopeAndSpectrum() = runTest {
        val sr = 32000
        val len = (sr * 0.32f).toInt()
        val rng = SeededRng(303L)
        val lp = BiquadFilter().apply { setLowpass(320f, 0.7f, sr) }
        val bp = BiquadFilter().apply { setHighpass(1100f, 0.7f, sr) }
        var thumpPhase = 0.0

        val impact = FloatArray(len) { i ->
            val t = i.toFloat() / sr
            val freq = 65f + 190f * exp(-t / 0.018f)
            thumpPhase += 2.0 * PI * freq / sr
            val thump = sin(thumpPhase).toFloat() * exp(-t / 0.065f) * 0.75f
            val crackEnv = exp(-t / 0.010f)
            val tailEnv = exp(-t / 0.085f)
            val crack = bp.process(rng.nextGaussianApprox() * 0.45f) * crackEnv
            val rumble = lp.process(rng.nextGaussianApprox() * 0.55f) * tailEnv
            thump + crack + rumble
        }

        val outcome = SoundAnalyzer().analyze(impact, sr, autoTrimSilence = false)
        assertTrue(outcome is SoundAnalyzer.AnalysisOutcome.Success)
        val recipe = (outcome as SoundAnalyzer.AnalysisOutcome.Success).recipe
        println("IMPACT sim=${recipe.similarity} voiced=${recipe.voicedRatio} transients=${recipe.transientCount}")

        assertTrue("Impact envelope sim too low: ${recipe.similarity.envelopePercent}", recipe.similarity.envelopePercent >= 78)
        assertTrue("Impact spectrum sim too low: ${recipe.similarity.spectrumPercent}", recipe.similarity.spectrumPercent >= 78)
        val rendered = SoundSynthesizer().synthesize(recipe, VariationParams(), SoundRecipe.SYNTH_SAMPLE_RATE)
        assertTrue(rendered.all { it.isFinite() && it in -1f..1f })
    }

    @Test
    fun inharmonicMetallicBellTracksSharpPartialsCleanly() = runTest {
        val sr = 32000
        val len = (sr * 0.55f).toInt()
        val modes = listOf(520.0 to 1.0, 1430.0 to 0.72, 2810.0 to 0.52, 4640.0 to 0.34)
        val decays = listOf(0.28, 0.21, 0.15, 0.11)

        val bell = FloatArray(len) { i ->
            val t = i.toDouble() / sr
            val attack = (t / 0.004).coerceAtMost(1.0)
            var sum = 0.0
            for (m in modes.indices) {
                sum += modes[m].second * exp(-t / decays[m]) * sin(2.0 * PI * modes[m].first * t)
            }
            (sum * attack * 0.4f).toFloat()
        }

        val outcome = SoundAnalyzer().analyze(bell, sr, autoTrimSilence = false)
        assertTrue(outcome is SoundAnalyzer.AnalysisOutcome.Success)
        val recipe = (outcome as SoundAnalyzer.AnalysisOutcome.Success).recipe
        val freqs = recipe.partialTracks.mapNotNull { it.freqsHz.firstOrNull() }
        println("BELL sim=${recipe.similarity} partials=${recipe.partialTracks.size} freqs=$freqs voiced=${recipe.voicedRatio} cat=${recipe.category}")

        assertTrue("Bell should track >= 2 sharp partials, got ${recipe.partialTracks.size}", recipe.partialTracks.size >= 2)
        assertEquals("Inharmonic bell should classify as METAL", SoundCategory.METAL, recipe.categoryEnum)
        assertTrue("Bell envelope sim too low: ${recipe.similarity.envelopePercent}", recipe.similarity.envelopePercent >= 78)
        val rendered = SoundSynthesizer().synthesize(recipe, VariationParams(), SoundRecipe.SYNTH_SAMPLE_RATE)
        assertTrue(rendered.all { it.isFinite() && it in -1f..1f })
    }

    @Test
    fun subMuteAndCreativePresetsBehaveCleanly() = runTest {
        val sr = 32000
        val len = (sr * 0.35f).toInt()
        val rng = SeededRng(55L)
        val bass = FloatArray(len) { i ->
            val t = i.toDouble() / sr
            val env = (0.5 - 0.5 * cos(2.0 * PI * t / 0.35)).toFloat()
            (sin(2.0 * PI * 95.0 * t).toFloat() * 0.9f + rng.nextGaussianApprox() * 0.005f) * env
        }
        val recipe = (SoundAnalyzer().analyze(bass, sr, autoTrimSilence = false) as SoundAnalyzer.AnalysisOutcome.Success).recipe
        val synth = SoundSynthesizer()
        val fullRms = DspMath.rms(synth.synthesize(recipe, VariationParams(), sr))
        val mutedSubRms = DspMath.rms(synth.synthesize(recipe, VariationParams(subMuted = true), sr))
        println("BASS fullRms=$fullRms mutedSubRms=$mutedSubRms")
        assertTrue("Muting sub on 95 Hz bass should strongly cut RMS ($mutedSubRms vs $fullRms)", mutedSubRms < fullRms * 0.35f)

        for (preset in listOf(QuickPreset.WHISPER, QuickPreset.GIANT, QuickPreset.ROBOT, QuickPreset.DISTANT)) {
            val out = synth.synthesize(recipe, VariationGenerator.applyQuickPreset(VariationParams(), preset), sr)
            assertTrue("Preset $preset produced invalid sample", out.all { it.isFinite() && it in -1f..1f })
            assertTrue("Preset $preset should be audible", DspMath.rms(out) > 1e-3f)
        }
    }

    @Test
    fun variationGeneratorRespectsLockedParams() {
        val base = VariationParams(
            pitchSemitones = 2.0f,
            formantShift = 0.1f,
            lockedParams = listOf(LockableParam.PITCH.name, LockableParam.SPEED.name),
        )
        val batch = VariationGenerator.generateBatch(
            base = base,
            count = 8,
            ranges = MutationRanges.forIntensity(MutationIntensity.EXTREME),
            batchSeed = 777L,
        )
        assertEquals(8, batch.size)
        for (v in batch) {
            assertEquals(2.0f, v.pitchSemitones, 1e-4f)
            assertEquals(1.0f, v.speedFactor, 1e-4f)
        }
        assertEquals(8, batch.map { it.seed }.toSet().size)
    }

    @Test
    fun wavEncoderProducesValidRiffHeader() {
        val sr = 44100
        val samples = FloatArray(100) { if (it % 2 == 0) 0.5f else -0.5f }
        val bytes = AudioExporter.encodeWavBytes(samples, sr)
        assertEquals(44 + samples.size * 2, bytes.size)
        assertEquals("RIFF", String(bytes, 0, 4, Charsets.US_ASCII))
        assertEquals("WAVE", String(bytes, 8, 4, Charsets.US_ASCII))
        assertEquals("fmt ", String(bytes, 12, 4, Charsets.US_ASCII))
        assertEquals("data", String(bytes, 36, 4, Charsets.US_ASCII))
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(1.toShort(), buf.getShort(20))
        assertEquals(1.toShort(), buf.getShort(22))
        assertEquals(sr, buf.getInt(24))
        assertEquals(16.toShort(), buf.getShort(34))
        assertEquals(samples.size * 2, buf.getInt(40))
    }

    @Test
    fun moshiRoundTripAndSanitizationRejectInvalidSchema() = runTest {
        val sr = 32000
        val impact = FloatArray(6400) { i ->
            val env = exp(-i / 650.0).toFloat()
            sin(2.0 * PI * 140.0 * i / sr).toFloat() * env
        }
        val res = SoundAnalyzer().analyze(impact, sr, autoTrimSilence = false)
        assertTrue(res is SoundAnalyzer.AnalysisOutcome.Success)
        val recipe = (res as SoundAnalyzer.AnalysisOutcome.Success).recipe
        val bundle = RecipeBundleJson(name = "Impact test", recipe = recipe, params = VariationParams(pitchSemitones = -3f))

        val moshi = Moshi.Builder().build()
        val adapter = moshi.adapter(RecipeBundleJson::class.java)
        val json = adapter.toJson(bundle)
        val decoded = adapter.fromJson(json)
        assertNotNull(decoded)
        val sanitized = decoded!!.recipe.sanitizeOrNull()
        assertNotNull(sanitized)
        assertEquals(SoundCategory.fromString(recipe.category), sanitized!!.categoryEnum)
        assertEquals(-3f, decoded.params.sanitized().pitchSemitones, 1e-3f)

        // Legacy schema v1 and corrupted Base64 payloads must be cleanly rejected
        assertNull(recipe.copy(schemaVersion = 1).sanitizeOrNull())
        assertNull(recipe.copy(spectralEnvB64 = "!!!not-base64!!!").sanitizeOrNull())
        assertNull(recipe.copy(frameRmsDbB64 = "").sanitizeOrNull())
    }

    @Test
    fun analyzerRejectsSilenceAndTooShort() = runTest {
        val analyzer = SoundAnalyzer()
        val silence = FloatArray(10000) { 0f }
        assertTrue(analyzer.analyze(silence, 32000) is SoundAnalyzer.AnalysisOutcome.TooQuiet)
        val tiny = FloatArray(100) { 0.5f }
        assertTrue(analyzer.analyze(tiny, 32000) is SoundAnalyzer.AnalysisOutcome.TooShort)
    }

    @Test
    fun segmentAnalyzerAndPingPongBodyLoopingWorkCleanly() = runTest {
        val sr = 32000
        val dur = 0.5f
        val len = (sr * dur).toInt()
        val tone = FloatArray(len) { i ->
            val t = i.toFloat() / sr
            val env = (t / 0.04f).coerceAtMost(1f) * ((dur - t) / 0.14f).coerceIn(0f, 1f)
            sin(2.0 * PI * 190.0 * t).toFloat() * env * 0.6f
        }
        val recipe = (SoundAnalyzer().analyze(tone, sr, autoTrimSilence = false) as SoundAnalyzer.AnalysisOutcome.Success).recipe
        val seg = SegmentAnalyzer.detectSegments(recipe)
        assertTrue("Expected 0 < attackEnd < bodyEnd < 1, got $seg", seg.attackEndNorm > 0f && seg.attackEndNorm < seg.bodyEndNorm && seg.bodyEndNorm < 1f)

        val synth = SoundSynthesizer()
        val baseOut = synth.synthesize(recipe, VariationParams(seed = 42L, loopBodyCount = 1), sr)
        val loopOut = synth.synthesize(recipe, VariationParams(seed = 42L, loopBodyCount = 3), sr)
        assertTrue("Looped audio should be significantly longer (${loopOut.size} vs ${baseOut.size})", loopOut.size > baseOut.size * 1.8)
        assertTrue("Looped output must remain finite and normalized", loopOut.all { it.isFinite() && it in -1f..1f })
    }

    @Test
    fun contourMutationsDriftAndTimeWarpAreDeterministicAndAudible() = runTest {
        val sr = 32000
        val len = (sr * 0.5f).toInt()
        val voice = FloatArray(len) { i ->
            val t = i.toDouble() / sr
            val env = (t / 0.04).coerceAtMost(1.0) * ((0.5 - t) / 0.06).coerceIn(0.0, 1.0)
            ((sin(2 * PI * 165 * t) + 0.5 * sin(2 * PI * 330 * t)) * env * 0.4).toFloat()
        }
        val recipe = (SoundAnalyzer().analyze(voice, sr, autoTrimSilence = false) as SoundAnalyzer.AnalysisOutcome.Success).recipe
        val synth = SoundSynthesizer()
        val orig = synth.synthesize(recipe, VariationParams(seed = 77L), sr)

        for (mode in listOf(ContourMode.RISE, ContourMode.FALL, ContourMode.ROBOTIC)) {
            val vp = VariationParams(seed = 77L, contourMode = mode.name, contourDepth = 0.9f, formantDrift = 0.4f, timeWarp = 0.35f)
            val a = synth.synthesize(recipe, vp, sr)
            val b = synth.synthesize(recipe, vp, sr)
            assertTrue("$mode produced invalid samples", a.all { it.isFinite() && it in -1f..1f })
            assertArrayEquals("$mode should be deterministic for identical seed", a, b, 1e-6f)
            assertFalse("$mode should visibly alter output vs original", a.contentEquals(orig))
        }
    }

    @Test
    fun recipeMorpherProducesValidHybridAcrossAllModes() = runTest {
        val sr = 32000
        val lenA = (sr * 0.45f).toInt()
        val lenB = (sr * 0.38f).toInt()
        val rng = SeededRng(12L)
        val aPcm = FloatArray(lenA) { i ->
            val t = i.toDouble() / sr
            (sin(2 * PI * 150 * t) + 0.45 * sin(2 * PI * 300 * t)).toFloat() * 0.45f *
                ((t / 0.03).coerceAtMost(1.0) * ((0.45 - t) / 0.08).coerceIn(0.0, 1.0)).toFloat()
        }
        val bPcm = FloatArray(lenB) { i ->
            val t = i.toFloat() / sr
            val env = exp(-t / 0.07f)
            (sin(2.0 * PI * 980.0 * t).toFloat() * 0.4f + rng.nextGaussianApprox() * 0.35f) * env
        }
        val recA = (SoundAnalyzer().analyze(aPcm, sr, autoTrimSilence = false) as SoundAnalyzer.AnalysisOutcome.Success).recipe
        val recB = (SoundAnalyzer().analyze(bPcm, sr, autoTrimSilence = false) as SoundAnalyzer.AnalysisOutcome.Success).recipe
        val synth = SoundSynthesizer()

        for (mode in MorphMode.entries) {
            val hybrid = RecipeMorpher.morph(recA, recB, 0.55f, mode)
            assertNotNull("Morph mode $mode must pass sanitizeOrNull", hybrid.sanitizeOrNull())
            assertEquals(SoundCategory.HYBRID, hybrid.categoryEnum)
            val rendered = synth.synthesize(hybrid, VariationParams(seed = 515L), sr)
            assertTrue("Morph mode $mode rendered invalid samples", rendered.all { it.isFinite() && it in -1f..1f })
            assertTrue("Morph mode $mode should be audible", DspMath.rms(rendered) > 1e-3f)
        }
    }

    @Test
    fun gameDriverIntensityAltersTimbreAndBrightness() = runTest {
        val sr = 32000
        val rng = SeededRng(81L)
        val len = (sr * 0.4f).toInt()
        val hit = FloatArray(len) { i ->
            val t = i.toFloat() / sr
            (sin(2.0 * PI * 120.0 * t).toFloat() * 0.5f + rng.nextGaussianApprox() * 0.25f) * exp(-t / 0.09f)
        }
        val recipe = (SoundAnalyzer().analyze(hit, sr, autoTrimSilence = false) as SoundAnalyzer.AnalysisOutcome.Success).recipe
        val synth = SoundSynthesizer()
        val soft = synth.synthesize(recipe, VariationParams(seed = 9L, useGameDriver = true, gameIntensity = 0.0f), sr)
        val hard = synth.synthesize(recipe, VariationParams(seed = 9L, useGameDriver = true, gameIntensity = 1.0f), sr)
        assertTrue(soft.all { it.isFinite() && it in -1f..1f })
        assertTrue(hard.all { it.isFinite() && it in -1f..1f })
        assertFalse("Intensity 0.0 and 1.0 should produce distinct audio", soft.contentEquals(hard))

        val softSpec = DspMath.computeAverageBandSpectrum(soft, sr)
        val hardSpec = DspMath.computeAverageBandSpectrum(hard, sr)
        val softHigh = softSpec.takeLast(8).average()
        val hardHigh = hardSpec.takeLast(8).average()
        assertTrue("Hard intensity should be brighter in highs ($hardHigh vs $softHigh)", hardHigh > softHigh)
    }

    @Test
    fun gameRuntimeExporterGeneratesConsistentUnityAndGodotScripts() = runTest {
        val sr = 32000
        val tone = FloatArray(8000) { i -> sin(2.0 * PI * 220.0 * i / sr).toFloat() * exp(-i / 2200f) }
        val recipe = (SoundAnalyzer().analyze(tone, sr, autoTrimSilence = false) as SoundAnalyzer.AnalysisOutcome.Success).recipe
        val seg = SegmentAnalyzer.detectSegments(recipe)

        val cs = GameRuntimeExporter.buildUnityCSharpScript("laser_tir", seg)
        val gd = GameRuntimeExporter.buildGodot4Script("laser_tir", seg)
        val md = GameRuntimeExporter.buildReadme("Laser Tir", "laser_tir", recipe, seg)

        for (key in listOf("frameRmsDbB64", "f0TenthsHzB64", "voicingB64", "aperiodicityB64", "spectralEnvB64")) {
            assertTrue("Unity script missing $key", cs.contains(key))
            assertTrue("Godot script missing $key", gd.contains(key))
        }
        assertTrue("Unity script should bake detected attackEndNorm", cs.contains("${seg.attackEndNorm}f"))
        assertTrue("Godot script should bake detected bodyEndNorm", gd.contains("${seg.bodyEndNorm}"))
        assertTrue("README should mention Unity & Godot 4", md.contains("SynthesizeToClip") && md.contains("synthesize_from_file"))
    }

    @Test
    fun extremeVariationBatchMutatesStructuralParameters() {
        val base = VariationParams(seed = 100L)
        val batch = VariationGenerator.generateBatch(
            base = base,
            count = 10,
            ranges = MutationRanges.forIntensity(MutationIntensity.EXTREME),
            batchSeed = 999L,
        )
        assertEquals(10, batch.size)
        val structChanged = batch.any {
            abs(it.attackScale - 1f) > 0.05f ||
                abs(it.bodyScale - 1f) > 0.05f ||
                abs(it.tailScale - 1f) > 0.05f ||
                it.formantDrift > 0.05f ||
                it.timeWarp > 0.05f
        }
        assertTrue("EXTREME batch should mutate structural parameters", structChanged)
    }

    @Test
    fun eventDetectorSlicesTacTacTacAndSequencerBuildsTicTacMotif() = runTest {
        val sr = 32000
        val durSec = 0.72f
        val len = (sr * durSec).toInt()
        val rng = SeededRng(404L)
        val hitTimes = listOf(0.05f, 0.28f, 0.51f)
        val tacTacTac = FloatArray(len) { i ->
            val t = i.toFloat() / sr
            var sum = 0f
            for (ht in hitTimes) {
                val dt = t - ht
                if (dt >= 0f && dt < 0.14f) {
                    val env = exp(-dt / 0.024f)
                    val tone = sin(2.0 * PI * 320.0 * dt).toFloat() * 0.65f
                    val crack = rng.nextGaussianApprox() * 0.35f * exp(-dt / 0.008f)
                    sum += (tone + crack) * env
                }
            }
            sum
        }

        val recipe = (SoundAnalyzer().analyze(tacTacTac, sr, autoTrimSilence = false) as SoundAnalyzer.AnalysisOutcome.Success).recipe
        val events = EventDetector.detectEvents(recipe)
        println("TAC-TAC-TAC detected events=${events.size} -> $events")
        assertEquals("Expected 3 distinct tac events", 3, events.size)

        // Slicing forward & reversed must produce valid pure sub-recipes
        val sliced = EventDetector.sliceRecipe(recipe, events[0], reverse = false)
        val reversed = EventDetector.sliceRecipe(recipe, events[0], reverse = true)
        assertNotNull(sliced.sanitizeOrNull())
        assertNotNull(reversed.sanitizeOrNull())
        assertEquals(sliced.frameCount, reversed.frameCount)

        // Build TIC_TAC motif (6 steps: tic-tac · tic-tac · tac-tic) and synthesize cleanly
        val synth = SoundSynthesizer()
        val steps = EventSequencer.buildPresetSteps(SequencePreset.TIC_TAC, events.size, 77L)
        assertEquals(6, steps.size)
        val seqParams = VariationParams(
            seed = 77L,
            patternEnabled = true,
            patternSteps = steps,
            patternGapMs = 55f,
            patternSwing = 0.15f,
            patternRandomize = 0f,
        )
        val outA = synth.synthesize(recipe, seqParams, sr)
        val outB = synth.synthesize(recipe, seqParams, sr)
        assertTrue(outA.isNotEmpty())
        assertTrue("Sequenced output must be finite and bounded", outA.all { it.isFinite() && it in -1f..1f })
        assertArrayEquals("Deterministic seed must yield identical motif", outA, outB, 1e-6f)
        assertTrue("Audible motif expected", DspMath.rms(outA) > 0.01f)

        // Seed randomization should produce distinct performances when enabled
        val randA = synth.synthesize(recipe, seqParams.copy(seed = 11L, patternRandomize = 0.8f), sr)
        val randB = synth.synthesize(recipe, seqParams.copy(seed = 99L, patternRandomize = 0.8f), sr)
        assertFalse("High randomize + different seed must vary motif", randA.contentEquals(randB))

        // Estimate duration matches rendered length roughly
        val estSec = EventDetector.estimatePatternDurationSec(recipe, events, seqParams)
        val actualSec = outA.size.toFloat() / sr
        assertTrue("Estimated ($estSec) should be close to actual ($actualSec)", abs(estSec - actualSec) < 0.25f)

        // Moshi round-trip preserves pattern steps cleanly
        val moshi = Moshi.Builder().build()
        val adapter = moshi.adapter(RecipeBundleJson::class.java)
        val json = adapter.toJson(RecipeBundleJson(name = "Tic Tac", recipe = recipe, params = seqParams))
        val decoded = adapter.fromJson(json)
        assertNotNull(decoded)
        assertTrue(decoded!!.params.patternEnabled)
        assertEquals(6, decoded.params.patternSteps.size)
        assertEquals(5.0f, decoded.params.patternSteps[0].pitchSemitones, 1e-3f)

        // Ensure rest steps lengthen pattern without crashing
        val withRest = seqParams.copy(
            patternSteps = listOf(
                PatternStep(eventIndex = 0, pitchSemitones = 5f),
                PatternStep(isRest = true, stepDurationScale = 1.5f),
                PatternStep(eventIndex = 1, pitchSemitones = -2f, reverse = true),
            )
        )
        val restOut = synth.synthesize(recipe, withRest, sr)
        assertTrue(restOut.all { it.isFinite() && it in -1f..1f })
    }

    @Test
    fun spatialProcessorBypassesCleanlyAndFiltersAllEnvironments() = runTest {
        val sr = 32000
        val rng = SeededRng(501L)
        val dry = FloatArray((sr * 0.35f).toInt()) { i ->
            val t = i.toFloat() / sr
            (sin(2.0 * PI * 420.0 * t).toFloat() * 0.45f + rng.nextGaussianApprox() * 0.32f) * exp(-t / 0.12f)
        }

        // Neutral params must bypass identically
        val neutral = VariationParams()
        val bypassed = SpatialProcessor.apply(dry, sr, neutral)
        assertArrayEquals("Neutral SpatialProcessor must bypass untouched", dry, bypassed, 0f)

        // All 6 environments produce finite, bounded output with extended tail
        for (space in AcousticSpace.entries.filter { it != AcousticSpace.NONE }) {
            val out = SpatialProcessor.apply(
                dry,
                sr,
                VariationParams(spacePreset = space.name, distanceMeters = 35f, occlusion = 0.2f),
            )
            assertTrue("Space $space should extend tail (${out.size} vs ${dry.size})", out.size > dry.size)
            assertTrue("Space $space produced invalid sample", out.all { it.isFinite() && it in -1f..1f })
            assertTrue("Space $space should stay audible", DspMath.rms(out) > 1e-3f)
        }

        // Far distance + heavy wall occlusion must strongly cut high frequencies vs dry
        val muffled = SpatialProcessor.apply(
            dry,
            sr,
            VariationParams(spacePreset = AcousticSpace.SMALL_ROOM.name, distanceMeters = 250f, occlusion = 0.85f),
        )
        val dryHigh = DspMath.computeAverageBandSpectrum(dry, sr).takeLast(10).average()
        val mufHigh = DspMath.computeAverageBandSpectrum(muffled, sr).takeLast(10).average()
        assertTrue("Expected heavy HF rolloff for 250m + 85% wall ($mufHigh vs $dryHigh)", mufHigh < dryHigh)
    }

    @Test
    fun dopplerFlybyProducesDistinctFiniteOutput() = runTest {
        val sr = 32000
        val dry = FloatArray((sr * 0.6f).toInt()) { i ->
            val t = i.toFloat() / sr
            val env = (t / 0.05f).coerceAtMost(1f) * ((0.6f - t) / 0.05f).coerceIn(0f, 1f)
            sin(2.0 * PI * 280.0 * t).toFloat() * env * 0.6f
        }
        val out = DopplerProcessor.apply(dry, sr, 0.75f)
        assertTrue(out.isNotEmpty())
        assertTrue("Doppler output must be finite and bounded", out.all { it.isFinite() && it in -1f..1f })
        assertFalse("Doppler flyby must alter signal vs dry", out.contentEquals(dry))
        assertTrue("Doppler output must stay audible", DspMath.rms(out) > 1e-2f)
    }

    @Test
    fun cloudEngineAllPresetsAndSeamlessLoopProduceValidAudio() = runTest {
        val sr = 32000
        val rng = SeededRng(602L)
        val src = FloatArray((sr * 0.45f).toInt()) { i ->
            val t = i.toFloat() / sr
            (sin(2.0 * PI * 360.0 * t).toFloat() * 0.35f + rng.nextGaussianApprox() * 0.35f) * exp(-t / 0.09f)
        }
        val recipe = (SoundAnalyzer().analyze(src, sr, autoTrimSilence = false) as SoundAnalyzer.AnalysisOutcome.Success).recipe
        val synth = SoundSynthesizer()

        for (preset in CloudPreset.entries) {
            val vp = CloudEngine.presetParams(preset, VariationParams(seed = 808L))
            val out = synth.synthesize(recipe, vp, sr)
            assertTrue("Cloud preset $preset produced invalid samples", out.all { it.isFinite() && it in -1f..1f })
            assertTrue("Cloud preset $preset must be audible", DspMath.rms(out) > 1e-3f)
            if (vp.cloudSeamlessLoop) {
                val expectedLen = (vp.cloudDurationSec * sr).toInt()
                assertTrue("Seamless cloud $preset length (${out.size}) should match $expectedLen", abs(out.size - expectedLen) <= 64)
            }
        }
    }

    @Test
    fun rpmLoopAndHordeProduceDistinctFiniteOutputs() = runTest {
        val sr = 32000
        val rng = SeededRng(703L)
        val engine = FloatArray((sr * 0.55f).toInt()) { i ->
            val t = i.toFloat() / sr
            val pulse = (sin(2.0 * PI * 95.0 * t) + 0.45 * sin(2.0 * PI * 190.0 * t)).toFloat()
            val env = (t / 0.04f).coerceAtMost(1f) * ((0.55f - t) / 0.06f).coerceIn(0f, 1f)
            (pulse * 0.45f + rng.nextGaussianApprox() * 0.14f) * env
        }
        val recipe = (SoundAnalyzer().analyze(engine, sr, autoTrimSilence = false) as SoundAnalyzer.AnalysisOutcome.Success).recipe
        val synth = SoundSynthesizer()

        val lowRpm = synth.synthesize(recipe, VariationParams(seed = 12L, rpmEnabled = true, rpmLevel = 0.1f, rpmDurationSec = 1.6f), sr)
        val highRpm = synth.synthesize(recipe, VariationParams(seed = 12L, rpmEnabled = true, rpmLevel = 0.9f, rpmDurationSec = 1.6f), sr)
        assertTrue(lowRpm.all { it.isFinite() && it in -1f..1f })
        assertTrue(highRpm.all { it.isFinite() && it in -1f..1f })
        assertTrue("RPM loop must be audible", DspMath.rms(lowRpm) > 1e-2f && DspMath.rms(highRpm) > 1e-2f)
        assertFalse("Low and high RPM should sound distinct", lowRpm.contentEquals(highRpm))

        val single = synth.synthesize(recipe, VariationParams(seed = 33L, hordeCount = 1), sr)
        val horde = synth.synthesize(recipe, VariationParams(seed = 33L, hordeCount = 4, hordeSpread = 0.7f), sr)
        assertTrue("Horde output must be finite and bounded", horde.all { it.isFinite() && it in -1f..1f })
        assertTrue("Horde should be longer or richer than solo (${horde.size} vs ${single.size})", horde.size >= single.size)
        assertFalse("Horde ×4 must differ from solo voice", horde.contentEquals(single))
    }

    @Test
    fun sceneMixerCombinesPrimaryAndDelayedLayersUnderSharedSpace() = runTest {
        val sr = 32000
        val rng = SeededRng(804L)
        val boom = FloatArray((sr * 0.4f).toInt()) { i ->
            val t = i.toFloat() / sr
            (sin(2.0 * PI * 110.0 * t).toFloat() * 0.65f + rng.nextGaussianApprox() * 0.25f) * exp(-t / 0.11f)
        }
        val clink = FloatArray((sr * 0.25f).toInt()) { i ->
            val t = i.toFloat() / sr
            sin(2.0 * PI * 1650.0 * t).toFloat() * exp(-t / 0.05f) * 0.6f
        }
        val rBoom = (SoundAnalyzer().analyze(boom, sr, autoTrimSilence = false) as SoundAnalyzer.AnalysisOutcome.Success).recipe
        val rClink = (SoundAnalyzer().analyze(clink, sr, autoTrimSilence = false) as SoundAnalyzer.AnalysisOutcome.Success).recipe
        val synth = SoundSynthesizer()
        val layers = listOf(
            SceneLayerState(id = 1L, patchId = 10L, name = "Débris 1", recipe = rClink, delayMs = 180f, gain = 0.85f, pitchSemitones = -2f),
            SceneLayerState(id = 2L, patchId = 11L, name = "Douille", recipe = rClink, delayMs = 360f, gain = 0.6f, pitchSemitones = 4f),
        )
        val params = VariationParams(seed = 512L, spacePreset = AcousticSpace.HANGAR_BUNKER.name, distanceMeters = 22f, occlusion = 0.15f)
        val solo = synth.synthesize(rBoom, params, sr)
        val mixed = SceneMixer.synthesizeScene(synth, rBoom, params, layers, sr)
        assertTrue("Scene output must be finite and bounded", mixed.all { it.isFinite() && it in -1f..1f })
        assertTrue("Delayed layers should extend scene (${mixed.size} vs ${solo.size})", mixed.size > solo.size)
        assertTrue("Scene must be audible", DspMath.rms(mixed) > 1e-2f)
    }

    @Test
    fun syllablesPresetAndV5MoshiRoundTripWorkCleanly() = runTest {
        val sr = 32000
        val vocal = FloatArray((sr * 0.45f).toInt()) { i ->
            val t = i.toFloat() / sr
            val env = (t / 0.03f).coerceAtMost(1f) * ((0.45f - t) / 0.08f).coerceIn(0f, 1f)
            (sin(2.0 * PI * 190.0 * t) + 0.5 * sin(2.0 * PI * 380.0 * t)).toFloat() * env * 0.4f
        }
        val recipe = (SoundAnalyzer().analyze(vocal, sr, autoTrimSilence = false) as SoundAnalyzer.AnalysisOutcome.Success).recipe
        val steps = EventSequencer.buildPresetSteps(SequencePreset.SYLLABLES, 3, 21L)
        assertTrue("SYLLABLES preset should build >= 4 steps", steps.size >= 4)

        val v5Params = VariationParams(
            seed = 909L,
            spacePreset = AcousticSpace.TUNNEL_SEWER.name,
            distanceMeters = 45f,
            occlusion = 0.35f,
            cloudEnabled = false,
            cloudDurationSec = 2.8f,
            cloudDensity = 0.7f,
            cloudScatter = 0.6f,
            cloudWetness = 0.5f,
            cloudSeamlessLoop = true,
            rpmEnabled = true,
            rpmLevel = 0.65f,
            rpmDurationSec = 2.2f,
            dopplerEnabled = true,
            dopplerSpeed = 0.55f,
            hordeCount = 3,
            hordeSpread = 0.6f,
            patternEnabled = true,
            patternSteps = steps,
        )
        val seqOut = SoundSynthesizer().synthesize(recipe, v5Params.copy(rpmEnabled = false, cloudEnabled = false), sr)
        assertTrue("SYLLABLES output must be finite and bounded", seqOut.all { it.isFinite() && it in -1f..1f })

        val moshi = Moshi.Builder().build()
        val adapter = moshi.adapter(RecipeBundleJson::class.java)
        val json = adapter.toJson(RecipeBundleJson(name = "V5 Test", recipe = recipe, params = v5Params))
        val decoded = adapter.fromJson(json)
        assertNotNull(decoded)
        val p = decoded!!.params.sanitized()
        assertEquals(AcousticSpace.TUNNEL_SEWER, p.acousticSpaceEnum)
        assertEquals(45f, p.distanceMeters, 1e-3f)
        assertEquals(0.35f, p.occlusion, 1e-3f)
        assertEquals(true, p.cloudSeamlessLoop)
        assertEquals(0.65f, p.rpmLevel, 1e-3f)
        assertEquals(true, p.dopplerEnabled)
        assertEquals(3, p.hordeCount)
        assertEquals(steps.size, p.patternSteps.size)
    }
}
