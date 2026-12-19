package com.example.audio

import android.content.Context
import android.net.Uri
import com.example.dsp.SoundSynthesizer
import com.example.model.RecipeBundleJson
import com.example.model.SoundRecipe
import com.example.model.VariationParams
import com.example.model.sanitizeOrNull
import com.squareup.moshi.Moshi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class AudioExporter(
    private val context: Context,
    private val moshi: Moshi,
    private val synthesizer: SoundSynthesizer = SoundSynthesizer(),
) {
    private val bundleAdapter = moshi.adapter(RecipeBundleJson::class.java).indent("  ")
    private val compactRecipeAdapter = moshi.adapter(SoundRecipe::class.java)

    fun serializeBundle(name: String, recipe: SoundRecipe, params: VariationParams): String {
        return bundleAdapter.toJson(RecipeBundleJson(name = name, recipe = recipe, params = params.sanitized()))
    }

    fun recipeByteSize(recipe: SoundRecipe): Int =
        compactRecipeAdapter.toJson(recipe).toByteArray(Charsets.UTF_8).size

    suspend fun exportWav(
        uri: Uri,
        samples: FloatArray,
        sampleRate: Int = SoundRecipe.SYNTH_SAMPLE_RATE,
    ): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            context.contentResolver.openOutputStream(uri)?.use { out ->
                writeWav(out, samples, sampleRate)
                out.flush()
                true
            } ?: false
        }.getOrDefault(false)
    }

    suspend fun exportJson(
        uri: Uri,
        name: String,
        recipe: SoundRecipe,
        params: VariationParams,
    ): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val json = serializeBundle(name, recipe, params)
            context.contentResolver.openOutputStream(uri)?.use { out ->
                out.write(json.toByteArray(Charsets.UTF_8))
                out.flush()
                true
            } ?: false
        }.getOrDefault(false)
    }

    suspend fun exportBatchZip(
        uri: Uri,
        baseName: String,
        recipe: SoundRecipe,
        baseParams: VariationParams,
        variations: List<Pair<Int, VariationParams>>,
    ): Boolean = withContext(Dispatchers.IO) {
        if (variations.isEmpty()) return@withContext false
        val slug = slugify(baseName)
        runCatching {
            context.contentResolver.openOutputStream(uri)?.use { rawOut ->
                ZipOutputStream(rawOut).use { zip ->
                    // Include the compact procedural JSON recipe alongside the WAVs
                    val jsonBytes = serializeBundle(baseName, recipe, baseParams).toByteArray(Charsets.UTF_8)
                    zip.putNextEntry(ZipEntry("${slug}_recette.json"))
                    zip.write(jsonBytes)
                    zip.closeEntry()

                    for ((idx, vParams) in variations) {
                        val pcm = synthesizer.synthesize(recipe, vParams, SoundRecipe.SYNTH_SAMPLE_RATE)
                        val wavBytes = encodeWavBytes(pcm, SoundRecipe.SYNTH_SAMPLE_RATE)
                        val entryName = String.format(Locale.US, "%s_%02d.wav", slug, idx + 1)
                        zip.putNextEntry(ZipEntry(entryName))
                        zip.write(wavBytes)
                        zip.closeEntry()
                    }
                    zip.finish()
                }
                true
            } ?: false
        }.getOrDefault(false)
    }

    suspend fun exportGamePackZip(
        uri: Uri,
        name: String,
        recipe: SoundRecipe,
        params: VariationParams,
    ): Boolean = GameRuntimeExporter(context, this).exportGamePackZip(uri, name, recipe, params)

    suspend fun importJson(uri: Uri): RecipeBundleJson? = withContext(Dispatchers.IO) {
        runCatching {
            val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(4096)
                var total = 0
                val maxBytes = 2 * 1024 * 1024 // 2 MB cap against oversized/malicious files
                while (total <= maxBytes) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    total += n
                    if (total > maxBytes) return@use null
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            } ?: return@withContext null

            val text = bytes.toString(Charsets.UTF_8)
            val parsed = bundleAdapter.fromJson(text) ?: return@withContext null
            val safeRecipe = parsed.recipe.sanitizeOrNull() ?: return@withContext null
            val safeName = parsed.name.trim().take(64).ifEmpty { "Recette importée" }
            RecipeBundleJson(
                app = "SonoForge",
                schemaVersion = SoundRecipe.CURRENT_SCHEMA_VERSION,
                name = safeName,
                recipe = safeRecipe,
                params = parsed.params.sanitized(),
            )
        }.getOrNull()
    }

    companion object {
        fun slugify(raw: String): String {
            val cleaned = raw.lowercase(Locale.US)
                .replace(Regex("[àáâãäå]"), "a")
                .replace(Regex("[èéêë]"), "e")
                .replace(Regex("[ìíîï]"), "i")
                .replace(Regex("[òóôõö]"), "o")
                .replace(Regex("[ùúûü]"), "u")
                .replace("ç", "c")
                .replace(Regex("[^a-z0-9]+"), "_")
                .trim('_')
                .take(36)
            return cleaned.ifEmpty { "sonoforge" }
        }

        fun encodeWavBytes(samples: FloatArray, sampleRate: Int): ByteArray {
            val out = ByteArrayOutputStream(44 + samples.size * 2)
            writeWav(out, samples, sampleRate)
            return out.toByteArray()
        }

        /** Writes a standard uncompressed RIFF WAV header + 16-bit mono PCM payload. */
        fun writeWav(out: OutputStream, samples: FloatArray, sampleRate: Int) {
            val channels = 1
            val bitsPerSample = 16
            val byteRate = sampleRate * channels * (bitsPerSample / 8)
            val blockAlign = channels * (bitsPerSample / 8)
            val dataSize = samples.size * 2
            val chunkSize = 36 + dataSize

            val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            header.put("RIFF".toByteArray(Charsets.US_ASCII))
            header.putInt(chunkSize)
            header.put("WAVE".toByteArray(Charsets.US_ASCII))
            header.put("fmt ".toByteArray(Charsets.US_ASCII))
            header.putInt(16) // PCM subchunk size
            header.putShort(1) // PCM format
            header.putShort(channels.toShort())
            header.putInt(sampleRate)
            header.putInt(byteRate)
            header.putShort(blockAlign.toShort())
            header.putShort(bitsPerSample.toShort())
            header.put("data".toByteArray(Charsets.US_ASCII))
            header.putInt(dataSize)
            out.write(header.array())

            val pcmBuf = ByteArray(minOf(8192, maxOf(2, dataSize)))
            var idx = 0
            while (idx < samples.size) {
                var pos = 0
                while (idx < samples.size && pos + 1 < pcmBuf.size) {
                    val s = (samples[idx].coerceIn(-1f, 1f) * 32767f).toInt().toShort()
                    pcmBuf[pos++] = (s.toInt() and 0xFF).toByte()
                    pcmBuf[pos++] = ((s.toInt() ushr 8) and 0xFF).toByte()
                    idx++
                }
                out.write(pcmBuf, 0, pos)
            }
        }
    }
}
