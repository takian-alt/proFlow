package com.neuroflow.app.data.repository

import com.neuroflow.app.data.local.PhysiologicalEventType
import com.neuroflow.app.data.local.UserPreferencesDataStore
import com.neuroflow.app.data.local.dao.AppCategoryRuleDao
import com.neuroflow.app.data.local.dao.DailyAppUsageSnapshotDao
import com.neuroflow.app.data.local.dao.TimeActivityLogDao
import com.neuroflow.app.data.local.entity.AppCategoryRuleEntity
import com.neuroflow.app.data.local.entity.DailyAppUsageSnapshotEntity
import com.neuroflow.app.data.local.entity.TimeActivityLogEntity
import com.neuroflow.app.data.local.parsePhysiologicalLogs
import com.neuroflow.app.domain.assistant.CheckInLogType
import com.neuroflow.app.domain.assistant.RestBreakSource
import com.neuroflow.app.domain.assistant.SmartAssistantCodecs
import com.neuroflow.app.domain.service.BehavioralSupportService
import com.neuroflow.app.domain.timeusage.PendingProtectedSlotItem
import com.neuroflow.app.domain.timeusage.TimeBucket
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class TimeActivityLogRepository @Inject constructor(
    private val activityLogDao: TimeActivityLogDao,
    private val snapshotDao: DailyAppUsageSnapshotDao,
    private val appRuleDao: AppCategoryRuleDao,
    private val preferencesDataStore: UserPreferencesDataStore
) {
    private val didRunBackfill = AtomicBoolean(false)

    fun observeAllLogs(): Flow<List<TimeActivityLogEntity>> = activityLogDao.observeAll()

    fun observeAllSnapshots(): Flow<List<DailyAppUsageSnapshotEntity>> = snapshotDao.observeAll()

    fun observeAllAppRules(): Flow<List<AppCategoryRuleEntity>> = appRuleDao.observeAll()

    suspend fun getAllLogs(): List<TimeActivityLogEntity> = activityLogDao.getAll()

    suspend fun getLogById(id: String): TimeActivityLogEntity? = activityLogDao.getById(id)

    suspend fun getSnapshotsForDay(epochDay: Long): List<DailyAppUsageSnapshotEntity> =
        snapshotDao.getForDay(epochDay)

    suspend fun upsertLog(log: TimeActivityLogEntity) {
        val now = System.currentTimeMillis()
        val safeEnd = maxOf(log.startedAt + 60_000L, log.endedAt)
        val computedDuration = ((safeEnd - log.startedAt) / 60_000L).toInt().coerceAtLeast(1)
        val normalized = log.copy(
            endedAt = safeEnd,
            durationMinutes = if (log.status == TimeActivityLogEntity.STATUS_SKIPPED) 0 else computedDuration,
            updatedAt = now
        )
        activityLogDao.upsert(normalized)

        // If user manually logs a Nap or Rest Break within the last 48h, keep Borbely/Burnout caches fresh
        val within48h = normalized.status == TimeActivityLogEntity.STATUS_LOGGED &&
            normalized.source == TimeActivityLogEntity.SOURCE_MANUAL &&
            normalized.endedAt >= now - 48L * 3_600_000L
        if (within48h) {
            when (normalized.subtype.uppercase()) {
                "NAP" -> {
                    preferencesDataStore.recordPhysiologicalEvent(
                        type = PhysiologicalEventType.NAP,
                        timestampMillis = normalized.endedAt,
                        durationMinutes = normalized.durationMinutes.coerceIn(10, 180)
                    )
                }
                "REST_BREAK" -> {
                    preferencesDataStore.recordRestBreak(
                        durationMinutes = normalized.durationMinutes.coerceIn(1, 240),
                        source = RestBreakSource.MANUAL_CONFIRM,
                        completedAtMillis = normalized.endedAt
                    )
                }
            }
        }
    }

    /**
     * Deletes a [TimeActivityLogEntity] and synchronizes removal back to DataStore check-in records
     * when the row originated from a daily check-in, keeping Time Usage and Brief & Logbook consistent.
     */
    suspend fun deleteLogAndSyncCheckIn(logId: String) {
        val existing = activityLogDao.getById(logId) ?: return
        activityLogDao.deleteById(logId)

        val ref = existing.sourceRefId ?: return
        if (ref.startsWith("checkin_")) {
            val remainder = ref.removePrefix("checkin_")
            val lastUnderscore = remainder.lastIndexOf('_')
            if (lastUnderscore > 0) {
                val typeName = remainder.substring(0, lastUnderscore)
                val epochDay = remainder.substring(lastUnderscore + 1).toLongOrNull()
                val checkInType = runCatching { CheckInLogType.valueOf(typeName) }.getOrNull()
                if (checkInType != null && epochDay != null) {
                    preferencesDataStore.removeDailyCheckInRecord(
                        epochDay = epochDay,
                        type = checkInType,
                        fallbackLoggedTimestampMillis = existing.endedAt
                    )
                }
            }
        }
    }

    suspend fun confirmProtectedSlot(item: PendingProtectedSlotItem) {
        val existingId = activityLogDao.getBySourceRefId(item.sourceRefId)?.id
        val now = System.currentTimeMillis()
        activityLogDao.upsert(
            TimeActivityLogEntity(
                id = existingId ?: UUID.randomUUID().toString(),
                bucket = item.mappedBucket.code,
                subtype = "PROTECTED_SLOT",
                label = item.slot.label.ifBlank { item.slot.category.name.lowercase().replaceFirstChar { it.uppercase() } },
                startedAt = item.startMillis,
                endedAt = item.endMillis,
                durationMinutes = item.slot.durationMinutes.coerceAtLeast(1),
                source = TimeActivityLogEntity.SOURCE_PROTECTED_SLOT,
                sourceRefId = item.sourceRefId,
                status = TimeActivityLogEntity.STATUS_LOGGED,
                createdAt = now,
                updatedAt = now
            )
        )
    }

    suspend fun skipProtectedSlot(item: PendingProtectedSlotItem) {
        val existingId = activityLogDao.getBySourceRefId(item.sourceRefId)?.id
        val now = System.currentTimeMillis()
        activityLogDao.upsert(
            TimeActivityLogEntity(
                id = existingId ?: UUID.randomUUID().toString(),
                bucket = item.mappedBucket.code,
                subtype = "PROTECTED_SLOT",
                label = item.slot.label,
                startedAt = item.startMillis,
                endedAt = item.endMillis,
                durationMinutes = 0,
                source = TimeActivityLogEntity.SOURCE_PROTECTED_SLOT,
                sourceRefId = item.sourceRefId,
                status = TimeActivityLogEntity.STATUS_SKIPPED,
                createdAt = now,
                updatedAt = now
            )
        )
    }

    suspend fun logGapCatchUp(
        epochDay: Long,
        gapStartMillis: Long,
        gapEndMillis: Long,
        bucket: TimeBucket,
        label: String,
        subtype: String = "CUSTOM"
    ) {
        val refId = "gap_${epochDay}_${gapStartMillis}"
        val existingId = activityLogDao.getBySourceRefId(refId)?.id
        val now = System.currentTimeMillis()
        val safeEnd = maxOf(gapStartMillis + 60_000L, gapEndMillis)
        val mins = ((safeEnd - gapStartMillis) / 60_000L).toInt().coerceAtLeast(1)
        activityLogDao.upsert(
            TimeActivityLogEntity(
                id = existingId ?: UUID.randomUUID().toString(),
                bucket = bucket.code,
                subtype = subtype,
                label = label.ifBlank { bucket.displayName },
                startedAt = gapStartMillis,
                endedAt = safeEnd,
                durationMinutes = mins,
                source = TimeActivityLogEntity.SOURCE_GAP_CATCHUP,
                sourceRefId = refId,
                status = TimeActivityLogEntity.STATUS_LOGGED,
                createdAt = now,
                updatedAt = now
            )
        )
    }

    suspend fun skipGapCatchUp(
        epochDay: Long,
        gapStartMillis: Long,
        gapEndMillis: Long
    ) {
        val refId = "gap_${epochDay}_${gapStartMillis}"
        val existingId = activityLogDao.getBySourceRefId(refId)?.id
        val now = System.currentTimeMillis()
        activityLogDao.upsert(
            TimeActivityLogEntity(
                id = existingId ?: UUID.randomUUID().toString(),
                bucket = TimeBucket.INVISIBLE.code,
                subtype = "GAP_SKIPPED",
                label = "Left Invisible",
                startedAt = gapStartMillis,
                endedAt = maxOf(gapStartMillis + 60_000L, gapEndMillis),
                durationMinutes = 0,
                source = TimeActivityLogEntity.SOURCE_GAP_CATCHUP,
                sourceRefId = refId,
                status = TimeActivityLogEntity.STATUS_SKIPPED,
                createdAt = now,
                updatedAt = now
            )
        )
    }

    /**
     * Saves a learned app classification rule and immediately re-tags all persisted
     * daily app usage snapshots for that package (plus syncs distractingPackages preference).
     */
    suspend fun classifyApp(
        packageName: String,
        appLabel: String,
        bucketCode: String // "DEEP_FOCUS", "LIFE_ROUTINE", "WASTED_LEAK", "IGNORED"
    ) {
        val now = System.currentTimeMillis()
        appRuleDao.upsert(
            AppCategoryRuleEntity(
                packageName = packageName,
                appLabel = appLabel.ifBlank { packageName.substringAfterLast('.') },
                bucket = bucketCode,
                updatedAt = now
            )
        )
        snapshotDao.updateBucketForPackage(packageName, bucketCode)
        preferencesDataStore.updateDistractingPackage(
            packageName = packageName,
            isDistracting = bucketCode == TimeBucket.WASTED_LEAK.code
        )
    }

    /**
     * Removes a learned app classification rule and reverts persisted daily app usage snapshots
     * and distracting-package defaults back to default behavior.
     */
    suspend fun removeAppRule(packageName: String) {
        appRuleDao.deleteByPackage(packageName)
        if (packageName in BehavioralSupportService.DEFAULT_DISTRACTING_PACKAGES) {
            preferencesDataStore.updateDistractingPackage(
                packageName = packageName,
                isDistracting = true
            )
            snapshotDao.updateBucketForPackage(packageName, TimeBucket.WASTED_LEAK.code)
        } else {
            val prefs = preferencesDataStore.preferencesFlow.first()
            val fallbackBucket = if (packageName in prefs.distractingPackages) {
                TimeBucket.WASTED_LEAK.code
            } else {
                "UNCLASSIFIED"
            }
            snapshotDao.updateBucketForPackage(packageName, fallbackBucket)
        }
    }

    /**
     * One-time guarded idempotent backfill migrating legacy DataStore JSON physiological
     * & rest break logs into Room [TimeActivityLogEntity], anchored backward [ts - dur, ts].
     */
    suspend fun backfillLegacyJsonIfNeeded() {
        if (!didRunBackfill.compareAndSet(false, true)) return
        runCatching {
            val prefs = preferencesDataStore.preferencesFlow.first()
            val existingRefs = activityLogDao.getAll().mapNotNull { it.sourceRefId }.toMutableSet()
            val toInsert = mutableListOf<TimeActivityLogEntity>()
            val now = System.currentTimeMillis()

            val physLogs = parsePhysiologicalLogs(prefs.quickPhysiologicalLogsJson)
            for (log in physLogs) {
                if (log.type == PhysiologicalEventType.HYDRATION) continue
                val dur = log.durationMinutes.coerceIn(1, 360)
                val endMs = log.timestampMillis
                val startMs = (endMs - dur * 60_000L).coerceAtLeast(0L)
                val epochDay = SmartAssistantCodecs.currentEpochDay(endMs)
                val refId = if (!log.sourceCheckInType.isNullOrBlank()) {
                    "checkin_${log.sourceCheckInType.uppercase()}_$epochDay"
                } else {
                    "phys_${log.type.name}_${endMs}"
                }
                if (refId in existingRefs) continue
                existingRefs.add(refId)
                val (bucket, label) = when (log.type) {
                    PhysiologicalEventType.NAP -> TimeBucket.SLEEP_RECOVERY.code to "Power Nap"
                    PhysiologicalEventType.REST_BREAK -> TimeBucket.SLEEP_RECOVERY.code to "Rest Break"
                    PhysiologicalEventType.WIND_DOWN -> TimeBucket.SLEEP_RECOVERY.code to "Wind-Down"
                    PhysiologicalEventType.WORKOUT -> TimeBucket.LIFE_ROUTINE.code to "Workout"
                    PhysiologicalEventType.SUNLIGHT_WALK -> TimeBucket.LIFE_ROUTINE.code to "Sunlight Walk"
                    PhysiologicalEventType.SNACK -> TimeBucket.LIFE_ROUTINE.code to "Snack"
                    PhysiologicalEventType.MEAL -> TimeBucket.LIFE_ROUTINE.code to when (log.sourceCheckInType?.uppercase()) {
                        "BREAKFAST" -> "Breakfast"
                        "LUNCH" -> "Lunch"
                        "DINNER" -> "Dinner"
                        else -> "Meal"
                    }
                    PhysiologicalEventType.HYDRATION -> continue
                }
                toInsert.add(
                    TimeActivityLogEntity(
                        id = UUID.randomUUID().toString(),
                        bucket = bucket,
                        subtype = log.type.name,
                        label = label,
                        startedAt = startMs,
                        endedAt = endMs,
                        durationMinutes = dur,
                        source = TimeActivityLogEntity.SOURCE_MIGRATED_JSON,
                        sourceRefId = refId,
                        status = TimeActivityLogEntity.STATUS_LOGGED,
                        createdAt = now,
                        updatedAt = now
                    )
                )
            }

            val restLogs = SmartAssistantCodecs.parseRestBreakLogs(prefs.restBreakLogsJson)
            for (rest in restLogs) {
                val dur = rest.durationMinutes.coerceIn(1, 240)
                val endMs = rest.completedAtMillis
                val startMs = (endMs - dur * 60_000L).coerceAtLeast(0L)
                val refId = "rest_${endMs}_${dur}"
                if (refId in existingRefs) continue
                existingRefs.add(refId)
                toInsert.add(
                    TimeActivityLogEntity(
                        id = UUID.randomUUID().toString(),
                        bucket = TimeBucket.SLEEP_RECOVERY.code,
                        subtype = "REST_BREAK",
                        label = "Rest Break",
                        startedAt = startMs,
                        endedAt = endMs,
                        durationMinutes = dur,
                        source = TimeActivityLogEntity.SOURCE_MIGRATED_JSON,
                        sourceRefId = refId,
                        status = TimeActivityLogEntity.STATUS_LOGGED,
                        createdAt = now,
                        updatedAt = now
                    )
                )
            }

            if (toInsert.isNotEmpty()) {
                activityLogDao.upsertAll(toInsert)
            }
        }
    }
}
