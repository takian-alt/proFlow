package com.neuroflow.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.neuroflow.app.data.local.entity.DailyAppUsageSnapshotEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface DailyAppUsageSnapshotDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(snapshot: DailyAppUsageSnapshotEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(snapshots: List<DailyAppUsageSnapshotEntity>)

    @Query("SELECT * FROM daily_app_usage_snapshots ORDER BY epochDay DESC, totalDurationMinutes DESC")
    fun observeAll(): Flow<List<DailyAppUsageSnapshotEntity>>

    @Query("SELECT * FROM daily_app_usage_snapshots ORDER BY epochDay DESC, totalDurationMinutes DESC")
    suspend fun getAll(): List<DailyAppUsageSnapshotEntity>

    @Query("SELECT * FROM daily_app_usage_snapshots WHERE epochDay BETWEEN :startEpochDay AND :endEpochDay ORDER BY epochDay ASC, totalDurationMinutes DESC")
    fun observeRange(startEpochDay: Long, endEpochDay: Long): Flow<List<DailyAppUsageSnapshotEntity>>

    @Query("SELECT * FROM daily_app_usage_snapshots WHERE epochDay = :epochDay ORDER BY totalDurationMinutes DESC")
    suspend fun getForDay(epochDay: Long): List<DailyAppUsageSnapshotEntity>

    @Query("SELECT MAX(syncedAtMillis) FROM daily_app_usage_snapshots WHERE epochDay = :epochDay")
    suspend fun getLastSyncedAtForDay(epochDay: Long): Long?

    @Query("UPDATE daily_app_usage_snapshots SET bucket = :bucket WHERE packageName = :packageName")
    suspend fun updateBucketForPackage(packageName: String, bucket: String)

    @Query("DELETE FROM daily_app_usage_snapshots WHERE epochDay = :epochDay")
    suspend fun deleteForDay(epochDay: Long)

    @Query("DELETE FROM daily_app_usage_snapshots WHERE packageName = :packageName AND :removeIfIgnored = 1")
    suspend fun deleteForPackageIfIgnored(packageName: String, removeIfIgnored: Int = 1)

    @Query("DELETE FROM daily_app_usage_snapshots")
    suspend fun deleteAll()
}
