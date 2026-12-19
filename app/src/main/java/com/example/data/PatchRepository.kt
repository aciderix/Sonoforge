package com.example.data

import com.example.model.SavedPatchSummary
import com.example.model.SoundCategory
import com.example.model.SoundRecipe
import com.example.model.VariationParams
import com.example.model.sanitizeOrNull
import com.squareup.moshi.Moshi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

data class LoadedPatch(
    val id: Long,
    val name: String,
    val recipe: SoundRecipe,
    val params: VariationParams,
    val sizeBytes: Int,
)

class PatchRepository(
    private val dao: PatchDao,
    moshi: Moshi,
) {
    private val recipeAdapter = moshi.adapter(SoundRecipe::class.java)
    private val paramsAdapter = moshi.adapter(VariationParams::class.java)

    val allSummaries: Flow<List<SavedPatchSummary>> = dao.observeAll().map { list ->
        list.map { entity ->
            SavedPatchSummary(
                id = entity.id,
                name = entity.name,
                category = SoundCategory.fromString(entity.category),
                durationMs = entity.durationMs,
                similarityPercent = entity.similarityPercent,
                sizeBytes = entity.sizeBytes,
                isFavorite = entity.isFavorite,
                thumbnail = parseThumbnail(entity.thumbnailCsv),
                updatedAt = entity.updatedAt,
            )
        }
    }

    suspend fun savePatch(
        existingId: Long?,
        name: String,
        recipe: SoundRecipe,
        params: VariationParams,
    ): Long = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val cleanName = name.trim().take(64).ifEmpty { "Recette" }
        val recipeJson = recipeAdapter.toJson(recipe)
        val paramsJson = paramsAdapter.toJson(params.sanitized())
        val sizeBytes = recipeJson.toByteArray(Charsets.UTF_8).size
        val thumbCsv = recipe.envelopeThumbnail.joinToString(",") { "%.3f".format(java.util.Locale.US, it) }

        val existing = existingId?.let { dao.getById(it) }
        if (existing != null) {
            dao.update(
                existing.copy(
                    name = cleanName,
                    category = recipe.category,
                    durationMs = recipe.durationMs,
                    similarityPercent = recipe.similarity.overallPercent,
                    sizeBytes = sizeBytes,
                    thumbnailCsv = thumbCsv,
                    recipeJson = recipeJson,
                    paramsJson = paramsJson,
                    updatedAt = now,
                )
            )
            existing.id
        } else {
            dao.insert(
                SavedPatchEntity(
                    name = cleanName,
                    category = recipe.category,
                    durationMs = recipe.durationMs,
                    similarityPercent = recipe.similarity.overallPercent,
                    sizeBytes = sizeBytes,
                    isFavorite = false,
                    thumbnailCsv = thumbCsv,
                    recipeJson = recipeJson,
                    paramsJson = paramsJson,
                    createdAt = now,
                    updatedAt = now,
                )
            )
        }
    }

    suspend fun loadPatch(id: Long): LoadedPatch? = withContext(Dispatchers.IO) {
        val entity = dao.getById(id) ?: return@withContext null
        val recipe = runCatching { recipeAdapter.fromJson(entity.recipeJson)?.sanitizeOrNull() }.getOrNull()
            ?: return@withContext null
        val params = runCatching { paramsAdapter.fromJson(entity.paramsJson)?.sanitized() }.getOrNull()
            ?: VariationParams()
        LoadedPatch(
            id = entity.id,
            name = entity.name,
            recipe = recipe,
            params = params,
            sizeBytes = entity.sizeBytes,
        )
    }

    suspend fun toggleFavorite(id: Long, favorite: Boolean) = withContext(Dispatchers.IO) {
        dao.setFavorite(id, favorite)
    }

    suspend fun rename(id: Long, newName: String) = withContext(Dispatchers.IO) {
        val clean = newName.trim().take(64)
        if (clean.isNotEmpty()) {
            dao.rename(id, clean, System.currentTimeMillis())
        }
    }

    suspend fun duplicate(id: Long): Long? = withContext(Dispatchers.IO) {
        val src = dao.getById(id) ?: return@withContext null
        val now = System.currentTimeMillis()
        val copyName = "${src.name.take(56)} (copie)"
        dao.insert(
            src.copy(
                id = 0,
                name = copyName,
                isFavorite = false,
                createdAt = now,
                updatedAt = now,
            )
        )
    }

    suspend fun delete(id: Long) = withContext(Dispatchers.IO) {
        dao.deleteById(id)
    }

    private fun parseThumbnail(csv: String): List<Float> {
        if (csv.isBlank()) return List(48) { 0f }
        return csv.split(',').mapNotNull { it.toFloatOrNull()?.coerceIn(0f, 1f) }.ifEmpty { List(48) { 0f } }
    }
}
