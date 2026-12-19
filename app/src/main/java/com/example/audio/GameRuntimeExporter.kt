package com.example.audio

import android.content.Context
import android.net.Uri
import com.example.dsp.SegmentAnalyzer
import com.example.model.SoundRecipe
import com.example.model.SoundSegments
import com.example.model.VariationParams
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Exports a self-contained game-ready procedural runtime pack (.zip):
 *  - <slug>_recette.json (compact parametric DNA, 0 original audio bytes)
 *  - SonoForgeSynth.cs   (zero-dependency Unity C# real-time procedural synth)
 *  - sonoforge_synth.gd  (zero-dependency Godot 4 GDScript real-time procedural synth)
 *  - README_INTEGRATION.md (concise French integration guide)
 */
class GameRuntimeExporter(
    private val context: Context,
    private val exporter: AudioExporter,
) {
    suspend fun exportGamePackZip(
        uri: Uri,
        name: String,
        recipe: SoundRecipe,
        params: VariationParams,
    ): Boolean = withContext(Dispatchers.IO) {
        val slug = AudioExporter.slugify(name)
        val seg = SegmentAnalyzer.detectSegments(recipe)
        runCatching {
            context.contentResolver.openOutputStream(uri)?.use { rawOut ->
                ZipOutputStream(rawOut).use { zip ->
                    val json = exporter.serializeBundle(name, recipe, params)
                    putText(zip, "${slug}_recette.json", json)
                    putText(zip, "SonoForgeSynth.cs", buildUnityCSharpScript(slug, seg))
                    putText(zip, "sonoforge_synth.gd", buildGodot4Script(slug, seg))
                    putText(zip, "README_INTEGRATION.md", buildReadme(name, slug, recipe, seg))
                    zip.finish()
                }
                true
            } ?: false
        }.getOrDefault(false)
    }

    private fun putText(zip: ZipOutputStream, fileName: String, content: String) {
        zip.putNextEntry(ZipEntry(fileName))
        zip.write(content.toByteArray(Charsets.UTF_8))
        zip.closeEntry()
    }

    companion object {
        fun buildReadme(name: String, slug: String, recipe: SoundRecipe, seg: SoundSegments): String = """
# SonoForge — Pack Procédural « $name »

Recette purement mathématique (**0 octet d'audio original**).
- Durée de base : ${recipe.durationMs} ms · ${recipe.frameCount} trames · ${recipe.numBands} bandes Mel
- Segments détectés : Attaque `0–${(seg.attackEndNorm * 100).toInt()}%` · Corps `${(seg.attackEndNorm * 100).toInt()}–${(seg.bodyEndNorm * 100).toInt()}%` · Queue `${(seg.bodyEndNorm * 100).toInt()}–100%`

## Contenu du pack
- `${slug}_recette.json` : la recette paramétrique compacte
- `SonoForgeSynth.cs` : lecteur procédural autonome pour **Unity (C#)**
- `sonoforge_synth.gd` : lecteur procédural autonome pour **Godot 4 (GDScript)**

## Intégration Unity (5 lignes)
```csharp
public TextAsset recipeJson; // glissez ${slug}_recette.json ici
var clip = SonoForgeSynth.SynthesizeToClip(
    recipeJson.text,
    intensity: 0.75f,     // 0 = doux, 1 = violent
    pitchSemitones: 0f,
    formantShift: 0f,
    loopBodyCount: 1,
    seed: (uint)UnityEngine.Random.Range(1, 999999)
);
GetComponent<AudioSource>().PlayOneShot(clip);
```

## Intégration Godot 4 (5 lignes)
```gdscript
var stream := SonoForgeSynth.synthesize_from_file(
    "res://audio/${slug}_recette.json",
    0.75,   # intensity (0..1)
    0.0,    # pitch_semitones
    0.0,    # formant_shift
    1,      # loop_body_count
    randi() # seed
)
audio_player.stream = stream
audio_player.play()
```

## Paramètres temps réel disponibles
- `intensity` (`0.0..1.0`) : durcit l'attaque, ouvre la brillance, renforce le corps grave et le grain
- `pitchSemitones` (`-12..+12`) : hauteur
- `formantShift` (`-0.45..+0.45`) : taille/caractère (créature ↔ géant)
- `loopBodyCount` (`1..6`) : répète le corps en ping-pong sans couture
- `seed` : garantit un son unique ou strictement reproductible

Le fichier JSON exporté conserve également vos réglages avancés SonoForge v5 (`spacePreset`, `distanceMeters`, `occlusion`, `dopplerEnabled`, `cloudEnabled`, `rpmEnabled`, `hordeCount`, `patternSteps`) pour recharger le patch à l'identique.
""".trimIndent()

        fun buildUnityCSharpScript(slug: String, seg: SoundSegments = SoundSegments()): String = """
// SonoForge — Micro-moteur procédural autonome pour Unity (aucune dépendance externe).
// Lit directement ${slug}_recette.json et synthétise un AudioClip à la volée.
using System;
using UnityEngine;

public static class SonoForgeSynth
{
    [Serializable] public class Bundle { public string name; public Recipe recipe; public Params @params; }
    [Serializable] public class Recipe
    {
        public int durationMs;
        public int analysisSampleRate;
        public int frameCount;
        public int numBands;
        public int numApBands;
        public float[] bandCentersHz;
        public float medianF0Hz;
        public float voicedRatio;
        public string frameRmsDbB64;
        public string f0TenthsHzB64;
        public string voicingB64;
        public string aperiodicityB64;
        public string spectralEnvB64;
    }
    [Serializable] public class Params
    {
        public long seed = 42107;
        public float pitchSemitones = 0f;
        public float formantShift = 0f;
        public float speedFactor = 1f;
        public float brightness = 0f;
        public float roughness = 0f;
        public float attackScale = 1f;
        public float bodyScale = 1f;
        public float tailScale = 1f;
        public int loopBodyCount = 1;
    }

    private const float RMS_FLOOR = -84f;
    private const float ENV_FLOOR = -72f;
    private static readonly float[] AP_EDGES = { 40f, 220f, 520f, 1000f, 1900f, 3400f, 5800f, 9500f, 15800f };

    public static AudioClip SynthesizeToClip(
        string json,
        float intensity = 0.5f,
        float pitchSemitones = 0f,
        float formantShift = 0f,
        int loopBodyCount = 1,
        uint seed = 0)
    {
        var bundle = JsonUtility.FromJson<Bundle>(json);
        var r = bundle.recipe;
        var p = bundle.@params ?? new Params();
        if (seed == 0) seed = (uint)(p.seed & 0xFFFFFFFF);
        if (seed == 0) seed = 42107u;

        int sr = 22050;
        float x = Mathf.Clamp((intensity - 0.5f) * 2f, -1f, 1f);
        float hard = Mathf.Max(0f, x);
        float speed = Mathf.Clamp(p.speedFactor * (1f + x * 0.14f), 0.5f, 2.0f);
        float pitchRatio = Mathf.Pow(2f, Mathf.Clamp(p.pitchSemitones + pitchSemitones + x * 2.2f, -12f, 12f) / 12f);
        float fShift = Mathf.Clamp(1f + p.formantShift + formantShift - hard * 0.14f, 0.5f, 1.8f);
        float bright = Mathf.Clamp(p.brightness + x * 0.28f, -0.5f, 0.5f);
        float rough = Mathf.Clamp01(p.roughness + hard * 0.45f);
        int loops = Mathf.Clamp(loopBodyCount > 0 ? loopBodyCount : p.loopBodyCount, 1, 6);

        byte[] rmsB = Convert.FromBase64String(r.frameRmsDbB64);
        byte[] f0B = Convert.FromBase64String(r.f0TenthsHzB64);
        byte[] vocB = Convert.FromBase64String(r.voicingB64);
        byte[] apB = Convert.FromBase64String(r.aperiodicityB64);
        byte[] envB = Convert.FromBase64String(r.spectralEnvB64);

        int fc = r.frameCount;
        int nb = r.numBands > 0 ? r.numBands : 40;
        int na = r.numApBands > 0 ? r.numApBands : 8;
        float atkEnd = ${seg.attackEndNorm}f, bdyEnd = ${seg.bodyEndNorm}f;
        float effDur = (r.durationMs / 1000f) * (atkEnd * p.attackScale + (bdyEnd - atkEnd) * p.bodyScale * loops + (1f - bdyEnd) * p.tailScale) / speed;
        int nSamples = Mathf.Clamp(Mathf.RoundToInt(effDur * sr), 1024, sr * 12);
        float[] pcm = new float[nSamples];

        // 16-band runtime filterbank (compact CPU footprint for real-time game playback)
        int bankCount = 12;
        float[] bandFreqs = new float[bankCount];
        float[] bandState1 = new float[bankCount];
        float[] bandState2 = new float[bankCount];
        float[] b0 = new float[bankCount], a1 = new float[bankCount], a2 = new float[bankCount];
        for (int b = 0; b < bankCount; b++)
        {
            float t = b / (float)(bankCount - 1);
            bandFreqs[b] = Mathf.Clamp(90f * Mathf.Pow(110f, t) * fShift, 60f, sr * 0.44f);
            float w0 = 2f * Mathf.PI * bandFreqs[b] / sr;
            float alpha = Mathf.Sin(w0) / (2f * 2.1f);
            float inv = 1f / (1f + alpha);
            b0[b] = alpha * inv;
            a1[b] = -2f * Mathf.Cos(w0) * inv;
            a2[b] = (1f - alpha) * inv;
        }

        uint rng = seed;
        float phase = 0f;
        float peak = 0f;
        float invTot = 1f / (atkEnd * p.attackScale + (bdyEnd - atkEnd) * p.bodyScale * loops + (1f - bdyEnd) * p.tailScale);

        for (int n = 0; n < nSamples; n++)
        {
            float u = n / (float)Mathf.Max(1, nSamples - 1);
            float mapped = MapSegment(u, atkEnd, bdyEnd, p.attackScale, p.bodyScale, p.tailScale, loops, invTot);
            int fIdx = Mathf.Clamp(Mathf.RoundToInt(mapped * (fc - 1)), 0, fc - 1);

            float rmsDb = RMS_FLOOR + (rmsB[fIdx] / 255f) * (-RMS_FLOOR);
            float targetRms = rmsDb <= RMS_FLOOR + 0.5f ? 0f : Mathf.Pow(10f, rmsDb / 20f);
            float voc = vocB[fIdx] / 255f;
            float f0Raw = (((f0B[fIdx * 2] & 0xFF) << 8) | (f0B[fIdx * 2 + 1] & 0xFF)) / 10f;
            float f0 = (f0Raw > 40f ? f0Raw : Mathf.Max(80f, r.medianF0Hz)) * pitchRatio;
            float apMean = apB[fIdx * na + Mathf.Min(2, na - 1)] / 255f;

            // Mixed excitation: harmonic saw-pulse + seeded white noise
            rng = rng * 1664525u + 1013904223u;
            float noise = ((rng >> 8) / 16777215f) * 2f - 1f;
            phase += f0 / sr;
            if (phase >= 1f) phase -= 1f;
            float pulse = (phase < 0.08f ? 1f : -0.09f) * (1f - apMean) * voc;
            float exc = pulse * 0.65f + noise * (0.45f + apMean * 0.55f);

            float y = 0f;
            int envOff = fIdx * nb;
            for (int b = 0; b < bankCount; b++)
            {
                int srcBand = Mathf.Clamp(Mathf.RoundToInt(b / (float)(bankCount - 1) * (nb - 1)), 0, nb - 1);
                float db = ENV_FLOOR + (envB[envOff + srcBand] / 255f) * (-ENV_FLOOR);
                float tilt = bright * 10f * Mathf.Log(Mathf.Max(60f, bandFreqs[b]) / 1200f, 2f);
                float g = Mathf.Pow(10f, (db + tilt) / 20f);
                float s = b0[b] * exc + bandState1[b];
                bandState1[b] = -a1[b] * s + bandState2[b];
                bandState2[b] = -b0[b] * exc - a2[b] * s;
                y += s * g;
            }
            float sample = y * targetRms * 2.8f;
            if (rough > 0.02f) sample = (float)Math.Tanh(sample * (1f + rough * 3f));
            pcm[n] = sample;
            float a = Mathf.Abs(sample);
            if (a > peak) peak = a;
        }

        if (peak > 1e-4f)
        {
            float scale = Mathf.Min(20f, 0.90f / peak);
            for (int i = 0; i < nSamples; i++) pcm[i] = Mathf.Clamp(pcm[i] * scale, -1f, 1f);
        }
        int fade = Mathf.Min(nSamples / 10, sr / 300);
        for (int i = 0; i < fade; i++)
        {
            float w = i / (float)Mathf.Max(1, fade);
            pcm[i] *= w;
            pcm[nSamples - 1 - i] *= w;
        }

        var clip = AudioClip.Create(bundle.name ?? "SonoForge", nSamples, 1, sr, false);
        clip.SetData(pcm, 0);
        return clip;
    }

    private static float MapSegment(float u, float atk, float bdyEnd, float atkS, float bdyS, float tailS, int loops, float invTot)
    {
        float t = u / Mathf.Max(1e-4f, invTot);
        float eA = atk * atkS;
        float eB = (bdyEnd - atk) * bdyS * loops;
        if (t <= eA) return (t / Mathf.Max(1e-4f, eA)) * atk;
        if (t <= eA + eB)
        {
            float l = ((t - eA) / Mathf.Max(1e-4f, eB)) * loops;
            int idx = Mathf.Min(loops - 1, (int)l);
            float f = l - idx;
            return atk + (idx % 2 == 1 ? 1f - f : f) * (bdyEnd - atk);
        }
        float eT = (1f - bdyEnd) * tailS;
        return bdyEnd + Mathf.Clamp01((t - eA - eB) / Mathf.Max(1e-4f, eT)) * (1f - bdyEnd);
    }
}
""".trimIndent()

        fun buildGodot4Script(slug: String, seg: SoundSegments = SoundSegments()): String = """
# SonoForge — Micro-moteur procédural autonome pour Godot 4 (GDScript pur).
# Lit directement ${slug}_recette.json et retourne un AudioStreamWAV prêt à jouer.
class_name SonoForgeSynth
extends RefCounted

const RMS_FLOOR := -84.0
const ENV_FLOOR := -72.0

static func synthesize_from_file(
	path: String,
	intensity: float = 0.5,
	pitch_semitones: float = 0.0,
	formant_shift: float = 0.0,
	loop_body_count: int = 1,
	seed_val: int = 0
) -> AudioStreamWAV:
	var f := FileAccess.open(path, FileAccess.READ)
	if f == null:
		return null
	var data: Dictionary = JSON.parse_string(f.get_as_text())
	f.close()
	if data.is_empty():
		return null
	return synthesize_from_bundle(data, intensity, pitch_semitones, formant_shift, loop_body_count, seed_val)

static func synthesize_from_bundle(
	bundle: Dictionary,
	intensity: float = 0.5,
	pitch_semitones: float = 0.0,
	formant_shift: float = 0.0,
	loop_body_count: int = 1,
	seed_val: int = 0
) -> AudioStreamWAV:
	var r: Dictionary = bundle.get("recipe", {})
	var p: Dictionary = bundle.get("params", {})
	var sr := 22050
	var x := clampf((intensity - 0.5) * 2.0, -1.0, 1.0)
	var hard := maxf(0.0, x)
	var speed := clampf(float(p.get("speedFactor", 1.0)) * (1.0 + x * 0.14), 0.5, 2.0)
	var pitch_ratio := pow(2.0, clampf(float(p.get("pitchSemitones", 0.0)) + pitch_semitones + x * 2.2, -12.0, 12.0) / 12.0)
	var f_shift := clampf(1.0 + float(p.get("formantShift", 0.0)) + formant_shift - hard * 0.14, 0.5, 1.8)
	var bright := clampf(float(p.get("brightness", 0.0)) + x * 0.28, -0.5, 0.5)
	var rough := clampf(float(p.get("roughness", 0.0)) + hard * 0.45, 0.0, 1.0)
	var loops := clampi(loop_body_count if loop_body_count > 0 else int(p.get("loopBodyCount", 1)), 1, 6)

	var rms_b := Marshalls.base64_to_raw(str(r.get("frameRmsDbB64", "")))
	var f0_b := Marshalls.base64_to_raw(str(r.get("f0TenthsHzB64", "")))
	var voc_b := Marshalls.base64_to_raw(str(r.get("voicingB64", "")))
	var ap_b := Marshalls.base64_to_raw(str(r.get("aperiodicityB64", "")))
	var env_b := Marshalls.base64_to_raw(str(r.get("spectralEnvB64", "")))

	var fc := int(r.get("frameCount", 0))
	var nb := int(r.get("numBands", 40))
	var na := int(r.get("numApBands", 8))
	if fc < 2 or rms_b.is_empty() or env_b.is_empty():
		return null

	var atk_end := ${seg.attackEndNorm}
	var bdy_end := ${seg.bodyEndNorm}
	var atk_s := float(p.get("attackScale", 1.0))
	var bdy_s := float(p.get("bodyScale", 1.0))
	var tail_s := float(p.get("tailScale", 1.0))
	var tot_scale := atk_end * atk_s + (bdy_end - atk_end) * bdy_s * loops + (1.0 - bdy_end) * tail_s
	var dur_sec := (float(r.get("durationMs", 400)) / 1000.0) * tot_scale / speed
	var n_samples := clampi(roundi(dur_sec * sr), 1024, sr * 12)

	var band_count := 10
	var b_freq := PackedFloat32Array()
	var z1 := PackedFloat32Array()
	var z2 := PackedFloat32Array()
	var b0 := PackedFloat32Array()
	var a1 := PackedFloat32Array()
	var a2 := PackedFloat32Array()
	b_freq.resize(band_count); z1.resize(band_count); z2.resize(band_count)
	b0.resize(band_count); a1.resize(band_count); a2.resize(band_count)
	for b in band_count:
		var t := float(b) / float(band_count - 1)
		b_freq[b] = clampf(90.0 * pow(110.0, t) * f_shift, 60.0, sr * 0.44)
		var w0 := TAU * b_freq[b] / sr
		var alpha := sin(w0) / (2.0 * 2.1)
		var inv := 1.0 / (1.0 + alpha)
		b0[b] = alpha * inv
		a1[b] = -2.0 * cos(w0) * inv
		a2[b] = (1.0 - alpha) * inv

	var rng := RandomNumberGenerator.new()
	rng.seed = seed_val if seed_val != 0 else int(p.get("seed", 42107))
	var phase := 0.0
	var peak := 0.0
	var pcm := PackedFloat32Array()
	pcm.resize(n_samples)
	var median_f0 := maxf(80.0, float(r.get("medianF0Hz", 160.0)))

	for n in n_samples:
		var u := float(n) / float(maxi(1, n_samples - 1))
		var t := u * tot_scale
		var e_a := atk_end * atk_s
		var e_b := (bdy_end - atk_end) * bdy_s * loops
		var mapped := 0.0
		if t <= e_a:
			mapped = (t / maxf(1e-4, e_a)) * atk_end
		elif t <= e_a + e_b:
			var l := ((t - e_a) / maxf(1e-4, e_b)) * loops
			var idx := mini(loops - 1, int(l))
			var fr := l - idx
			mapped = atk_end + ((1.0 - fr) if idx % 2 == 1 else fr) * (bdy_end - atk_end)
		else:
			mapped = bdy_end + clampf((t - e_a - e_b) / maxf(1e-4, (1.0 - bdy_end) * tail_s), 0.0, 1.0) * (1.0 - bdy_end)

		var f_idx := clampi(roundi(mapped * (fc - 1)), 0, fc - 1)
		var rms_db := RMS_FLOOR + (float(rms_b[f_idx]) / 255.0) * (-RMS_FLOOR)
		var target_rms := 0.0 if rms_db <= RMS_FLOOR + 0.5 else pow(10.0, rms_db / 20.0)
		var voc := float(voc_b[f_idx]) / 255.0
		var f0_raw := float((f0_b[f_idx * 2] << 8) | f0_b[f_idx * 2 + 1]) / 10.0
		var f0 := (f0_raw if f0_raw > 40.0 else median_f0) * pitch_ratio
		var ap_mean := float(ap_b[f_idx * na + mini(2, na - 1)]) / 255.0

		phase = fmod(phase + f0 / sr, 1.0)
		var pulse := (1.0 if phase < 0.08 else -0.09) * (1.0 - ap_mean) * voc
		var exc := pulse * 0.65 + rng.randf_range(-1.0, 1.0) * (0.45 + ap_mean * 0.55)
		var y := 0.0
		var env_off := f_idx * nb
		for b in band_count:
			var sb := clampi(roundi(float(b) / float(band_count - 1) * (nb - 1)), 0, nb - 1)
			var db := ENV_FLOOR + (float(env_b[env_off + sb]) / 255.0) * (-ENV_FLOOR)
			var tilt := bright * 10.0 * (log(maxf(60.0, b_freq[b]) / 1200.0) / log(2.0))
			var g := pow(10.0, (db + tilt) / 20.0)
			var s := b0[b] * exc + z1[b]
			z1[b] = -a1[b] * s + z2[b]
			z2[b] = -b0[b] * exc - a2[b] * s
			y += s * g
		var sample := y * target_rms * 2.8
		if rough > 0.02:
			sample = tanh(sample * (1.0 + rough * 3.0))
		pcm[n] = sample
		peak = maxf(peak, absf(sample))

	var scale := minf(20.0, 0.90 / peak) if peak > 1e-4 else 1.0
	var fade := mini(n_samples / 10, sr / 300)
	var bytes := PackedByteArray()
	bytes.resize(n_samples * 2)
	for i in n_samples:
		var env_g := 1.0
		if i < fade: env_g = float(i) / maxf(1.0, fade)
		elif i >= n_samples - fade: env_g = float(n_samples - 1 - i) / maxf(1.0, fade)
		var v := clampi(roundi(pcm[i] * scale * env_g * 32767.0), -32768, 32767)
		bytes.encode_s16(i * 2, v)

	var wav := AudioStreamWAV.new()
	wav.format = AudioStreamWAV.FORMAT_16_BITS
	wav.mix_rate = sr
	wav.stereo = false
	wav.data = bytes
	return wav
""".trimIndent()
    }
}
