package com.neuroflow.app.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Daily persisted snapshot of foreground app usage reconstructed from Android UsageEvents.
 * Preserves multi-month phone usage history beyond Android's ~7-day UsageEvents eviction window.
 */
@Entity(
    tableName = "daily_app_usage_snapshots",
    indices = [
        Index(value = ["epochDay"], name = "index_daily_app_usage_snapshots_epochDay")
    ]
)
data class DailyAppUsageSnapshotEntity(
    @PrimaryKey val id: String, // deterministic "${epochDay}_${packageName}"
    val epochDay: Long,
    val packageName: String,
    val appLabel: String,
    val bucket: String, // "WASTED_LEAK", "DEEP_FOCUS", "LIFE_ROUTINE", "UNCLASSIFIED"
    val totalDurationMinutes: Int,
    val peakWindowMinutes: Int,
    val intervalsJson: String = "[]", // JSON array of [startMs, endMs] merged intervals
    val syncedAtMillis: Long = System.currentTimeMillis()
)
