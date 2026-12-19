package com.example.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface PatchDao {
    @Query("SELECT * FROM saved_patches ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<SavedPatchEntity>>

    @Query("SELECT * FROM saved_patches WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): SavedPatchEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: SavedPatchEntity): Long

    @Update
    suspend fun update(entity: SavedPatchEntity)

    @Query("UPDATE saved_patches SET isFavorite = :favorite WHERE id = :id")
    suspend fun setFavorite(id: Long, favorite: Boolean)

    @Query("UPDATE saved_patches SET name = :name, updatedAt = :updatedAt WHERE id = :id")
    suspend fun rename(id: Long, name: String, updatedAt: Long)

    @Query("DELETE FROM saved_patches WHERE id = :id")
    suspend fun deleteById(id: Long)
}
