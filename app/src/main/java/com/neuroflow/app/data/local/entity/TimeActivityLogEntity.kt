package com.neuroflow.app.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import java.util.UUID

/**
 * Permanent Room ledger for all non-sleep, non-task timed activity blocks:
 * check-ins (meals, workouts, naps), rest breaks, confirmed/skipped Protected Slots,
 * manual focus/routine/leak blocks, gap catch-ups, and one-time migrated JSON telemetry.
 */
@Entity(
    tableName = "time_activity_logs",
    indices = [
        Index(value = ["startedAt"], name = "index_time_activity_logs_startedAt"),
        Index(value = ["endedAt"], name = "index_time_activity_logs_endedAt"),
        Index(value = ["sourceRefId"], name = "index_time_activity_logs_sourceRefId")
    ]
)
data class TimeActivityLogEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val bucket: String, // "DEEP_FOCUS", "SLEEP_RECOVERY", "LIFE_ROUTINE", "WASTED_LEAK"
    val subtype: String, // "MEAL", "SNACK", "WORKOUT", "NAP", "REST_BREAK", "SUNLIGHT_WALK", "WIND_DOWN", "PROTECTED_SLOT", "COMMUTE", "FAMILY", "CHORES", "SCROLLING", "GAMING", "PROCRASTINATION", "CUSTOM", "FOCUS_BLOCK"
    val label: String,
    val packageName: String? = null,
    val overrideAutoSnapshot: Boolean = false,
    val startedAt: Long,
    val endedAt: Long,
    val durationMinutes: Int,
    val source: String, // "CHECK_IN", "BREAK_TIMER", "PROTECTED_SLOT", "MANUAL", "MIGRATED_JSON", "GAP_CATCHUP"
    val sourceRefId: String? = null,
    val status: String = STATUS_LOGGED, // "LOGGED" | "SKIPPED"
    val notes: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
) {
    companion object {
        const val STATUS_LOGGED = "LOGGED"
        const val STATUS_SKIPPED = "SKIPPED"

        const val SOURCE_CHECK_IN = "CHECK_IN"
        const val SOURCE_BREAK_TIMER = "BREAK_TIMER"
        const val SOURCE_PROTECTED_SLOT = "PROTECTED_SLOT"
        const val SOURCE_MANUAL = "MANUAL"
        const val SOURCE_MIGRATED_JSON = "MIGRATED_JSON"
        const val SOURCE_GAP_CATCHUP = "GAP_CATCHUP"
    }
}
