package com.example.dsp

import com.example.model.AcousticSpace
import com.example.model.SceneLayerState
import com.example.model.SoundRecipe
import com.example.model.VariationParams
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Combines the primary recipe with up to 4 synchronized secondary library recipes
 * (e.g. gun mechanism + gunshot boom + shell casing clink, or explosion + delayed debris),
 * sharing one cohesive seed, Doppler flyby, and acoustic environment/distance/occlusion pass.
 */
object SceneMixer {

    fun synthesizeScene(
        synth: SoundSynthesizer,
        primaryRecipe: SoundRecipe,
        primaryParams: VariationParams,
        layers: List<SceneLayerState>,
        outputSampleRate: Int = SoundRecipe.SYNTH_SAMPLE_RATE,
    ): FloatArray {
        val activeLayers = layers.filter { !it.muted && it.gain > 0.01f }
        if (activeLayers.isEmpty()) {
            return synth.synthesize(primaryRecipe, primaryParams, outputSampleRate)
        }

        val sr = primaryRecipe.analysisSampleRate.coerceIn(16000, 48000)
        // Strip global spatial/Doppler from individual layers so the whole scene shares one room/distance!
        val dryParams = primaryParams.copy(
            spacePreset = AcousticSpace.NONE.name,
            distanceMeters = 0f,
            occlusion = 0f,
            dopplerEnabled = false,
            roomMix = 0f,
        )

        val primaryPcm = synth.synthesizeInternal(primaryRecipe, dryParams, sr)
        data class Stem(val startSample: Int, val pcm: FloatArray)
        val stems = mutableListOf(Stem(0, primaryPcm))
        val rng = SeededRng(primaryParams.seed xor 0x3C6EF372L)

        for (layer in activeLayers.take(4)) {
            val lp = VariationParams(
                seed = rng.nextSeed().coerceAtLeast(100L),
                pitchSemitones = layer.pitchSemitones.coerceIn(-12f, 12f),
                formantShift = layer.formantShift.coerceIn(-0.45f, 0.45f),
                brightness = primaryParams.brightness * 0.4f,
                roughness = primaryParams.roughness * 0.35f,
            )
            val lSr = layer.recipe.analysisSampleRate.coerceIn(16000, 48000)
            val raw = synth.synthesizeInternal(layer.recipe, lp, lSr)
            val aligned = if (lSr == sr) raw else DspMath.resampleLinear(raw, lSr, sr)
            val g = layer.gain.coerceIn(0f, 1.5f)
            if (abs(g - 1f) > 0.01f) {
                for (i in aligned.indices) aligned[i] *= g
            }
            val startIdx = ((layer.delayMs.coerceIn(0f, 2500f) / 1000f) * sr).toInt()
            stems.add(Stem(startIdx, aligned))
        }

        val maxEnd = min(sr * 18, stems.maxOf { it.startSample + it.pcm.size }).coerceAtLeast(sr / 20)
        val mix = FloatArray(maxEnd)
        for (stem in stems) {
            val copyLen = min(stem.pcm.size, maxEnd - stem.startSample)
            for (i in 0 until copyLen) {
                mix[stem.startSample + i] += stem.pcm[i]
            }
        }
        var peak = 0f
        for (x in mix) {
            val a = abs(x)
            if (a > peak) peak = a
        }
        if (peak > 0.96f) {
            val scale = 0.96f / peak
            for (i in mix.indices) mix[i] = DspMath.softLimit(mix[i] * scale, knee = 0.86f, ceiling = 0.98f)
        }

        // Apply shared Doppler + shared Distance/Environment/Occlusion once across the entire scene
        val dopplered = if (primaryParams.dopplerEnabled) {
            DopplerProcessor.apply(mix, sr, primaryParams.dopplerSpeed)
        } else {
            mix
        }
        val spatial = SpatialProcessor.apply(dopplered, sr, primaryParams)
        return if (outputSampleRate == sr) spatial else DspMath.resampleCubic(spatial, sr, outputSampleRate)
    }

    fun estimateSceneDurationSec(
        primaryRecipe: SoundRecipe,
        primaryParams: VariationParams,
        layers: List<SceneLayerState>,
    ): Float {
        val baseDur = when {
            primaryParams.cloudEnabled -> primaryParams.cloudDurationSec
            primaryParams.rpmEnabled -> primaryParams.rpmDurationSec
            else -> primaryRecipe.durationSec / primaryParams.speedFactor.coerceIn(0.5f, 2.0f)
        }
        val maxLayerEnd = layers
            .filter { !it.muted && it.gain > 0.01f }
            .maxOfOrNull { (it.delayMs / 1000f) + it.recipe.durationSec } ?: 0f
        return max(baseDur, maxLayerEnd).coerceIn(0.05f, 18f)
    }
}
