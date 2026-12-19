package com.example.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "saved_patches")
data class SavedPatchEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val category: String,
    val durationMs: Int,
    val similarityPercent: Int,
    val sizeBytes: Int,
    val isFavorite: Boolean = false,
    val thumbnailCsv: String,
    val recipeJson: String,
    val paramsJson: String,
    val createdAt: Long,
    val updatedAt: Long,
)
