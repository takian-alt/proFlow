package com.neuroflow.app.domain.timeusage

import com.neuroflow.app.data.local.UserPreferencesDataStore
import com.neuroflow.app.data.local.entity.TimeActivityLogEntity
import com.neuroflow.app.data.local.entity.TimeSessionEntity
import com.neuroflow.app.data.local.entity.startOfLocalDay
import com.neuroflow.app.data.local.entity.startOfPreviousLocalDay
import com.neuroflow.app.data.repository.SessionRepository
import com.neuroflow.app.data.repository.SleepLogRepository
import com.neuroflow.app.data.repository.TaskRepository
import com.neuroflow.app.data.repository.TimeActivityLogRepository
import com.neuroflow.app.domain.model.TaskStatus
import com.neuroflow.app.domain.repository.SleepPressureRepository
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

data class SavedTimeBlockRequest(
    val bucket: TimeBucket,
    val subtype: String,
    val label: String,
    val startedAt: Long,
    val endedAt: Long,
    val packageName: String? = null,
    val overrideAutoSnapshot: Boolean = false,
    val taskId: String? = null,
    val notes: String = "",
    val source: String = TimeActivityLogEntity.SOURCE_MANUAL,
    val sourceRefId: String? = null,
    val editLogId: String? = null,
    val editSessionId: String? = null
) {
    val durationMinutes: Int
        get() = ((endedAt - startedAt).coerceAtLeast(60_000L) / 60_000L).toInt().coerceAtLeast(1)
}

@Singleton
class TimeBlockPersistenceCoordinator @Inject constructor(
    private val timeActivityLogRepository: TimeActivityLogRepository,
    private val sessionRepository: SessionRepository,
    private val taskRepository: TaskRepository,
    private val sleepLogRepository: SleepLogRepository,
    private val sleepPressureRepository: SleepPressureRepository,
    private val preferencesDataStore: UserPreferencesDataStore
) {
    suspend fun saveTimeBlock(request: SavedTimeBlockRequest): String {
        val now = System.currentTimeMillis()
        val safeStart = minOf(request.startedAt, request.endedAt)
        val safeEnd = maxOf(safeStart + 60_000L, request.endedAt).coerceAtMost(now + 10 * 60_000L)
        val durationMinutes = ((safeEnd - safeStart) / 60_000L).toInt().coerceAtLeast(1)
        val durationFloat = durationMinutes.toFloat()

        // 1. Night Sleep routes through SleepPressureRepository for full Borbely + Sleep History sync
        if (request.bucket == TimeBucket.SLEEP_RECOVERY && request.subtype.equals("NIGHT_SLEEP", ignoreCase = true)) {
            if (durationMinutes < 15 || durationMinutes > SleepPressureRepository.MAX_SLEEP_LOG_DURATION_MINUTES) {
                return "Sleep duration must be between 15m and 16h"
            }
            val overlapping = sleepLogRepository.getOverlapping(safeStart - 30 * 60_000L, safeEnd + 30 * 60_000L)
            overlapping.forEach { existing ->
                if (com.neuroflow.app.data.sleep.OvernightSleepDetector.isAutoEstimatedSource(existing.source) ||
                    existing.source == "MANUAL"
                ) {
                    sleepPressureRepository.deleteSleepLog(existing.id)
                }
            }
            val res = sleepPressureRepository.addSleepLog(safeStart, safeEnd)
            return if (res is SleepPressureRepository.AddSleepLogResult.TooLong) {
                "Sleep log cannot exceed 16 hours"
            } else {
                "Sleep logged (${formatDurationBrief(durationMinutes)})"
            }
        }

        // 2. Task-linked Deep Focus routes through TimeSessionEntity + Task reconciliation
        if (request.bucket == TimeBucket.DEEP_FOCUS && !request.taskId.isNullOrBlank()) {
            val task = taskRepository.getById(request.taskId)
            if (task != null) {
                if (!request.editSessionId.isNullOrBlank()) {
                    val existing = sessionRepository.getByTaskId(task.id)
                        .firstOrNull { it.id == request.editSessionId }
                    if (existing != null) {
                        val updated = existing.copy(
                            startedAt = safeStart,
                            endedAt = safeEnd,
                            durationMinutes = durationFloat
                        )
                        sessionRepository.update(updated)
                        reconcileTaskTotals(task.id)
                        return "Updated ${task.title} (${formatDurationBrief(durationMinutes)})"
                    }
                }
                val newSession = TimeSessionEntity(
                    taskId = task.id,
                    startedAt = safeStart,
                    endedAt = safeEnd,
                    durationMinutes = durationFloat,
                    sessionType = "MANUAL_LOG"
                )
                sessionRepository.insert(newSession)
                reconcileTaskTotals(task.id)
                updateFocusStreakIfNeeded(durationMinutes, now)
                return "Logged ${formatDurationBrief(durationMinutes)} on ${task.title}"
            }
        }

        // 3. All other blocks (standalone focus, routine, nap/rest, wasted/leak) save to TimeActivityLogEntity
        val existingId = request.editLogId
            ?: request.sourceRefId?.let { ref ->
                timeActivityLogRepository.getAllLogs().firstOrNull { it.sourceRefId == ref }?.id
            }
            ?: UUID.randomUUID().toString()

        timeActivityLogRepository.upsertLog(
            TimeActivityLogEntity(
                id = existingId,
                bucket = request.bucket.code,
                subtype = request.subtype.ifBlank { "CUSTOM" },
                label = request.label.ifBlank { request.bucket.displayName },
                startedAt = safeStart,
                endedAt = safeEnd,
                durationMinutes = durationMinutes,
                source = request.source,
                sourceRefId = request.sourceRefId,
                status = TimeActivityLogEntity.STATUS_LOGGED,
                packageName = request.packageName,
                overrideAutoSnapshot = request.overrideAutoSnapshot,
                notes = request.notes,
                createdAt = now,
                updatedAt = now
            )
        )
        return if (request.editLogId != null) {
            "Updated ${request.label.ifBlank { request.bucket.displayName }} (${formatDurationBrief(durationMinutes)})"
        } else {
            "Logged ${formatDurationBrief(durationMinutes)} · ${request.label.ifBlank { request.bucket.displayName }}"
        }
    }

    suspend fun deleteTimeBlock(editLogId: String?, editSessionId: String?): String {
        if (!editLogId.isNullOrBlank()) {
            timeActivityLogRepository.deleteLogAndSyncCheckIn(editLogId)
            return "Time block deleted"
        }
        if (!editSessionId.isNullOrBlank()) {
            val existing = sessionRepository.getAllSessions().firstOrNull { it.id == editSessionId }
            if (existing != null) {
                sessionRepository.delete(existing)
                reconcileTaskTotals(existing.taskId)
                return "Focus session deleted"
            }
        }
        return "Nothing to delete"
    }

    private suspend fun reconcileTaskTotals(taskId: String) {
        val task = taskRepository.getById(taskId) ?: return
        val sessions = sessionRepository.getByTaskId(taskId)
        val totalMinutes = sessions.sumOf { s ->
            val m = if (s.durationMinutes > 0f) s.durationMinutes.toDouble()
            else if (s.endedAt != null) s.trackedMinutes(s.endedAt).toDouble()
            else 0.0
            m
        }.toFloat()
        val updated = task.copy(
            totalTimeTrackedMinutes = totalMinutes,
            sessionCount = sessions.size,
            actualDurationMinutes = if (task.status == TaskStatus.COMPLETED) totalMinutes else task.actualDurationMinutes,
            updatedAt = System.currentTimeMillis()
        )
        taskRepository.update(updated)
    }

    private suspend fun updateFocusStreakIfNeeded(addedMinutes: Int, now: Long) {
        preferencesDataStore.updatePreferences { prefs ->
            val lastActive = prefs.lastActiveDate
            val todayStart = startOfLocalDay(now)
            val isNewDay = lastActive < todayStart
            val isConsecutive = lastActive >= startOfPreviousLocalDay(todayStart) && isNewDay
            val newStreak = when {
                isConsecutive -> prefs.dailyStreak + 1
                isNewDay -> 1
                else -> prefs.dailyStreak
            }
            prefs.copy(
                totalFocusMinutes = prefs.totalFocusMinutes + addedMinutes,
                lastActiveDate = now,
                dailyStreak = newStreak,
                longestStreak = maxOf(prefs.longestStreak, newStreak)
            )
        }
    }
}
