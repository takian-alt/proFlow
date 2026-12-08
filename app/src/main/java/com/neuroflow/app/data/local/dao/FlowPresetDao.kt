package com.neuroflow.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.neuroflow.app.data.local.entity.FlowPresetEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface FlowPresetDao {
    @Query("SELECT * FROM flow_presets ORDER BY sortOrder ASC, createdAtMillis ASC")
    fun observeAll(): Flow<List<FlowPresetEntity>>

    @Query("SELECT * FROM flow_presets ORDER BY sortOrder ASC, createdAtMillis ASC")
    suspend fun getAll(): List<FlowPresetEntity>

    @Query("SELECT * FROM flow_presets WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): FlowPresetEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(preset: FlowPresetEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(presets: List<FlowPresetEntity>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnoreAll(presets: List<FlowPresetEntity>)

    @Query("DELETE FROM flow_presets WHERE id = :id AND isBuiltIn = 0")
    suspend fun deleteCustomById(id: String)

    @Query("DELETE FROM flow_presets")
    suspend fun deleteAll()
}
