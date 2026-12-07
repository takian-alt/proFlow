package com.neuroflow.app.data.local.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.neuroflow.app.data.local.entity.TimeActivityLogEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface TimeActivityLogDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(log: TimeActivityLogEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(logs: List<TimeActivityLogEntity>)

    @Delete
    suspend fun delete(log: TimeActivityLogEntity)

    @Query("DELETE FROM time_activity_logs WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM time_activity_logs WHERE sourceRefId = :sourceRefId")
    suspend fun deleteBySourceRefId(sourceRefId: String)

    @Query("SELECT * FROM time_activity_logs ORDER BY startedAt DESC")
    fun observeAll(): Flow<List<TimeActivityLogEntity>>

    @Query("SELECT * FROM time_activity_logs ORDER BY startedAt DESC")
    suspend fun getAll(): List<TimeActivityLogEntity>

    @Query("SELECT * FROM time_activity_logs WHERE endedAt >= :windowStart AND startedAt <= :windowEnd ORDER BY startedAt ASC")
    fun observeInRange(windowStart: Long, windowEnd: Long): Flow<List<TimeActivityLogEntity>>

    @Query("SELECT * FROM time_activity_logs WHERE endedAt >= :windowStart AND startedAt <= :windowEnd ORDER BY startedAt ASC")
    suspend fun getInRange(windowStart: Long, windowEnd: Long): List<TimeActivityLogEntity>

    @Query("SELECT * FROM time_activity_logs WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): TimeActivityLogEntity?

    @Query("SELECT * FROM time_activity_logs WHERE sourceRefId = :sourceRefId LIMIT 1")
    suspend fun getBySourceRefId(sourceRefId: String): TimeActivityLogEntity?

    @Query("SELECT MIN(startedAt) FROM time_activity_logs WHERE status = 'LOGGED'")
    suspend fun getEarliestLoggedStartMillis(): Long?

    @Query("DELETE FROM time_activity_logs")
    suspend fun deleteAll()
}
