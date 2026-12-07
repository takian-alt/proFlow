package com.neuroflow.app.data.sync

import android.os.Build
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.WriteBatch
import com.neuroflow.app.BuildConfig
import com.neuroflow.app.data.local.entity.EnergyPredictionEntity
import com.neuroflow.app.data.local.entity.EventReminderEntity
import com.neuroflow.app.data.local.entity.FocusSessionEntity
import com.neuroflow.app.data.local.entity.GoalEntity
import com.neuroflow.app.data.local.entity.NoteEntity
import com.neuroflow.app.data.local.entity.ProtectedSlotEntity
import com.neuroflow.app.data.local.entity.QuickNoteEntity
import com.neuroflow.app.data.local.entity.ReminderCategory
import com.neuroflow.app.data.local.entity.SleepLogEntity
import com.neuroflow.app.data.local.entity.TaskEntity
import com.neuroflow.app.data.local.entity.TaskMicroStepEntity
import com.neuroflow.app.data.local.entity.AppCategoryRuleEntity
import com.neuroflow.app.data.local.entity.DailyAppUsageSnapshotEntity
import com.neuroflow.app.data.local.entity.TimeActivityLogEntity
import com.neuroflow.app.data.local.entity.TimeSessionEntity
import com.neuroflow.app.data.local.entity.UlyssesContractEntity
import com.neuroflow.app.data.local.entity.WoopEntity
import com.neuroflow.app.domain.model.EnergyLevel
import com.neuroflow.app.domain.model.HyperFocusState
import com.neuroflow.app.domain.model.Priority
import com.neuroflow.app.domain.model.Quadrant
import com.neuroflow.app.domain.model.Recurrence
import com.neuroflow.app.domain.model.RewardTier
import com.neuroflow.app.domain.model.TaskStatus
import com.neuroflow.app.domain.model.TaskTimeWindow
import com.neuroflow.app.domain.model.TaskWorkContext
import com.neuroflow.app.domain.model.TaskType
import com.neuroflow.app.feature.hyperfocus.data.HyperFocusSessionEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.tasks.await
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

// ---------------------------------------------------------------------------
// BackupPayload — all local data packed into a single snapshot
// ---------------------------------------------------------------------------
data class BackupPayload(
    val tasks: List<TaskEntity>,
    val goals: List<GoalEntity>,
    val timeSessions: List<TimeSessionEntity>,
    val woopData: List<WoopEntity>,
    val ulyssesContracts: List<UlyssesContractEntity>,
    val sleepLogs: List<SleepLogEntity>,
    val energyPredictions: List<EnergyPredictionEntity>,
    val hyperFocusSessions: List<HyperFocusSessionEntity>,
    val preferences: Map<String, String>,  // DataStore key-value pairs
    val notes: List<NoteEntity> = emptyList(),
    val protectedSlots: List<ProtectedSlotEntity> = emptyList(),
    val taskMicroSteps: List<TaskMicroStepEntity> = emptyList(),
    val quickNotes: List<QuickNoteEntity> = emptyList(),
    val focusSessions: List<FocusSessionEntity> = emptyList(),
    val eventReminders: List<EventReminderEntity> = emptyList(),
    val timeActivityLogs: List<TimeActivityLogEntity> = emptyList(),
    val dailyAppUsageSnapshots: List<DailyAppUsageSnapshotEntity> = emptyList(),
    val appCategoryRules: List<AppCategoryRuleEntity> = emptyList()
)

// ---------------------------------------------------------------------------
// FirestoreBackupRepository
// ---------------------------------------------------------------------------
@Singleton
class FirestoreBackupRepository @Inject constructor(
    private val firestore: FirebaseFirestore
) {
    // -----------------------------------------------------------------------
    // Firestore path helpers
    // -----------------------------------------------------------------------

    /** users/{uid}/backups */
    private fun backupsRef(uid: String) =
        firestore.collection("users").document(uid).collection("backups")

    /** users/{uid}/backups/{backupId} */
    private fun backupDocRef(uid: String, backupId: String) =
        backupsRef(uid).document(backupId)

    // -----------------------------------------------------------------------
    // Public API
    // -----------------------------------------------------------------------

    /**
     * Uploads a complete backup snapshot to Firestore.
     * Structure:
     *   users/{uid}/backups/{backupId}/meta        — single document
     *   users/{uid}/backups/{backupId}/tasks        — sub-collection
     *   users/{uid}/backups/{backupId}/goals        — sub-collection
     *   ... (all entity types)
     *   users/{uid}/backups/{backupId}/preferences — single document
     *
     * @return [Result] wrapping the new backupId on success.
     */
    suspend fun uploadBackup(uid: String, payload: BackupPayload): Result<String> {
        val userDocPath = "users/$uid"
        return try {
            require(uid.isNotBlank()) { "User ID must not be blank" }
            val backupId = UUID.randomUUID().toString()
            val backupRef = backupDocRef(uid, backupId)
            val createdAt = System.currentTimeMillis()

            // --- meta document -------------------------------------------
            val meta = mapOf<String, Any>(
                "backupId" to backupId,
                "userId" to uid,
                "createdAt" to createdAt,
                "deviceId" to (Build.MODEL?.takeIf { it.isNotBlank() } ?: "Android"),
                "appVersion" to BuildConfig.VERSION_NAME,
                "isComplete" to false,
                "taskCount" to payload.tasks.size,
                "goalCount" to payload.goals.size,
                "timeSessionCount" to payload.timeSessions.size,
                "woopCount" to payload.woopData.size,
                "ulyssesCount" to payload.ulyssesContracts.size,
                "sleepLogCount" to payload.sleepLogs.size,
                "energyPredictionCount" to payload.energyPredictions.size,
                "hyperFocusCount" to payload.hyperFocusSessions.size,
                "noteCount" to payload.notes.size,
                "protectedSlotCount" to payload.protectedSlots.size,
                "taskMicroStepCount" to payload.taskMicroSteps.size,
                "quickNoteCount" to payload.quickNotes.size,
                "focusSessionCount" to payload.focusSessions.size,
                "eventReminderCount" to payload.eventReminders.size,
                "timeActivityLogCount" to payload.timeActivityLogs.size,
                "dailyAppUsageSnapshotCount" to payload.dailyAppUsageSnapshots.size,
                "appCategoryRuleCount" to payload.appCategoryRules.size
            )

            // 1. Write document directly at users/{uid}/backups/{backupId} so it is never virtual
            backupRef.set(meta).await()

            // 2. Upload entity sub-collections and preferences concurrently
            coroutineScope {
                val jobs = mutableListOf(
                    async { uploadCollection(backupRef.collection("tasks"), payload.tasks.map { it.toMap() }) },
                    async { uploadCollection(backupRef.collection("goals"), payload.goals.map { it.toMap() }) },
                    async { uploadCollection(backupRef.collection("timeSessions"), payload.timeSessions.map { it.toMap() }) },
                    async { uploadCollection(backupRef.collection("woopData"), payload.woopData.map { it.toMap() }) },
                    async { uploadCollection(backupRef.collection("ulyssesContracts"), payload.ulyssesContracts.map { it.toMap() }) },
                    async { uploadCollection(backupRef.collection("sleepLogs"), payload.sleepLogs.map { it.toMap() }) },
                    async { uploadCollection(backupRef.collection("hyperFocusSessions"), payload.hyperFocusSessions.map { it.toMap() }) },
                    async { uploadCollection(backupRef.collection("energyPredictions"), payload.energyPredictions.map { it.toMap() }) },
                    async { uploadCollection(backupRef.collection("notes"), payload.notes.map { it.toMap() }) },
                    async { uploadCollection(backupRef.collection("protectedSlots"), payload.protectedSlots.map { it.toMap() }) },
                    async { uploadCollection(backupRef.collection("taskMicroSteps"), payload.taskMicroSteps.map { it.toMap() }) },
                    async { uploadCollection(backupRef.collection("quickNotes"), payload.quickNotes.map { it.toMap() }) },
                    async { uploadCollection(backupRef.collection("focusSessions"), payload.focusSessions.map { it.toMap() }) },
                    async { uploadCollection(backupRef.collection("eventReminders"), payload.eventReminders.map { it.toMap() }) },
                    async { uploadCollection(backupRef.collection("timeActivityLogs"), payload.timeActivityLogs.map { it.toMap() }) },
                    async { uploadCollection(backupRef.collection("dailyAppUsageSnapshots"), payload.dailyAppUsageSnapshots.map { it.toMap() }) },
                    async { uploadCollection(backupRef.collection("appCategoryRules"), payload.appCategoryRules.map { it.toMap() }) }
                )
                if (payload.preferences.isNotEmpty()) {
                    jobs.add(async {
                        backupRef.collection("preferences").document("data")
                            .set(payload.preferences.toMap()).await()
                        Unit
                    })
                }
                jobs.awaitAll()
            }

            // 3. Finalize backup metadata only after all subcollections finish uploading
            val completedMeta = meta + ("isComplete" to true)
            coroutineScope {
                listOf(
                    async { backupRef.set(completedMeta).await() },
                    async { backupRef.collection("meta").document("info").set(completedMeta).await() }
                ).awaitAll()
            }

            // 4. Index in user root document last so latestBackupId never points to partial data
            val userDocRef = firestore.collection("users").document(uid)
            val currentDoc = userDocRef.get().await()
            @Suppress("UNCHECKED_CAST")
            val existingList = (currentDoc.get("backups") as? List<Map<String, Any?>>)?.toMutableList() ?: mutableListOf()
            existingList.removeAll { it["backupId"] == backupId }
            existingList.add(0, completedMeta)
            val trimmedList = existingList.take(5)

            userDocRef.set(
                mapOf(
                    "uid" to uid,
                    "latestBackupId" to backupId,
                    "updatedAt" to createdAt,
                    "backups" to trimmedList
                ),
                SetOptions.merge()
            ).await()

            Result.success(backupId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, userDocPath)
            Result.failure(Exception(friendlyFirestoreMessage(e, "Upload failed"), e))
        }
    }

    /**
     * Downloads the most recent complete backup and deserialises it into a [BackupPayload].
     * Returns `null` payload when no backups exist yet.
     */
    suspend fun downloadLatestBackup(uid: String): Result<BackupPayload?> {
        val userDocPath = "users/$uid"
        return try {
            val userDoc = firestore.collection("users").document(uid).get().await()
            val indexedId = userDoc.getString("latestBackupId")

            if (!indexedId.isNullOrBlank()) {
                val payload = downloadBackupById(uid, indexedId)
                if (payload != null) return Result.success(payload)
            }

            val snapshots = backupsRef(uid).get().await()
            val fallbackId = snapshots.documents
                .filter { it.getBoolean("isComplete") != false }
                .maxByOrNull { it.getLong("createdAt") ?: 0L }
                ?.id
                ?: return Result.success(null)

            val payload = downloadBackupById(uid, fallbackId)
            Result.success(payload)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, userDocPath)
            Result.failure(Exception(friendlyFirestoreMessage(e, "Download failed"), e))
        }
    }

    /**
     * Lists all available complete backup metadata entries, ordered newest first.
     */
    suspend fun listBackups(uid: String): Result<List<BackupMeta>> {
        val backupsPath = "users/$uid/backups"
        return try {
            val userDoc = firestore.collection("users").document(uid).get().await()
            @Suppress("UNCHECKED_CAST")
            val indexList = userDoc.get("backups") as? List<Map<String, Any?>>
            if (!indexList.isNullOrEmpty()) {
                val metas = indexList.mapNotNull { map ->
                    if (map["isComplete"] == false) return@mapNotNull null
                    val bid = map["backupId"] as? String ?: return@mapNotNull null
                    BackupMeta(
                        backupId = bid,
                        createdAt = (map["createdAt"] as? Number)?.toLong() ?: 0L,
                        deviceId = map["deviceId"] as? String ?: "",
                        appVersion = map["appVersion"] as? String ?: "",
                        taskCount = (map["taskCount"] as? Number)?.toInt() ?: 0,
                        goalCount = (map["goalCount"] as? Number)?.toInt() ?: 0
                    )
                }.sortedByDescending { it.createdAt }
                if (metas.isNotEmpty()) return Result.success(metas)
            }

            // Fallback: query collection directly
            val snapshots = backupsRef(uid).get().await()
            val metas = snapshots.documents.mapNotNull { doc ->
                if (doc.getBoolean("isComplete") == false) return@mapNotNull null
                var createdAt = doc.getLong("createdAt")
                var taskCount = doc.getLong("taskCount")?.toInt()
                var goalCount = doc.getLong("goalCount")?.toInt()

                if (createdAt == null) {
                    val sub = doc.reference.collection("meta").document("info").get().await()
                    if (sub.exists()) {
                        if (sub.getBoolean("isComplete") == false) return@mapNotNull null
                        createdAt = sub.getLong("createdAt")
                        taskCount = sub.getLong("taskCount")?.toInt()
                        goalCount = sub.getLong("goalCount")?.toInt()
                    }
                }

                BackupMeta(
                    backupId = doc.getString("backupId") ?: doc.id,
                    createdAt = createdAt ?: 0L,
                    deviceId = doc.getString("deviceId") ?: "",
                    appVersion = doc.getString("appVersion") ?: "",
                    taskCount = taskCount ?: 0,
                    goalCount = goalCount ?: 0
                )
            }.sortedByDescending { it.createdAt }

            Result.success(metas)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, backupsPath)
            Result.failure(Exception(friendlyFirestoreMessage(e, "Failed to list backups"), e))
        }
    }

    /**
     * Prunes old backups, keeping only the [keepCount] most recent ones.
     */
    suspend fun pruneOldBackups(uid: String, keepCount: Int = 3) {
        try {
            val allMetas = listBackups(uid).getOrNull() ?: return
            if (allMetas.size <= keepCount) return

            val toDelete = allMetas.drop(keepCount)
            for (meta in toDelete) {
                deleteBackup(uid, meta.backupId)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Best-effort pruning — do not propagate
        }
    }

    /**
     * Deletes a specific backup document and all its sub-collections.
     */
    suspend fun deleteBackup(uid: String, backupId: String): Result<Unit> {
        val backupPath = "users/$uid/backups/$backupId"
        return try {
            val backupRef = backupDocRef(uid, backupId)
            val subCollections = listOf(
                "meta", "tasks", "goals", "timeSessions", "woopData",
                "ulyssesContracts", "sleepLogs", "hyperFocusSessions",
                "energyPredictions", "notes", "protectedSlots", "taskMicroSteps", "quickNotes",
                "focusSessions", "eventReminders", "timeActivityLogs", "dailyAppUsageSnapshots",
                "appCategoryRules", "preferences"
            )
            coroutineScope {
                subCollections.map { colName ->
                    async { deleteCollection(backupRef.collection(colName)) }
                }.awaitAll()
            }
            backupRef.delete().await()

            // Update user document index without writing explicit null
            val userDocRef = firestore.collection("users").document(uid)
            val userDoc = userDocRef.get().await()
            @Suppress("UNCHECKED_CAST")
            val existingList = (userDoc.get("backups") as? List<Map<String, Any?>>)?.toMutableList()
            if (existingList != null) {
                existingList.removeAll { it["backupId"] == backupId }
                val newLatest = existingList.firstOrNull()?.get("backupId") as? String
                val updates = mutableMapOf<String, Any>(
                    "backups" to existingList,
                    "updatedAt" to System.currentTimeMillis()
                )
                updates["latestBackupId"] = newLatest ?: FieldValue.delete()
                userDocRef.set(updates, SetOptions.merge()).await()
            }

            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, backupPath)
            Result.failure(Exception(friendlyFirestoreMessage(e, "Failed to delete backup"), e))
        }
    }


    // -----------------------------------------------------------------------
    // Private helpers
    // -----------------------------------------------------------------------

    /**
     * Writes a list of maps to a Firestore sub-collection in batches of 500.
     * Each document uses the map's "id" / "taskId" field as its Firestore document ID,
     * falling back to a random UUID.
     */
    private suspend fun uploadCollection(
        colRef: com.google.firebase.firestore.CollectionReference,
        items: List<Map<String, Any?>>
    ) {
        if (items.isEmpty()) return

        val chunks = items.chunked(500)
        for (chunk in chunks) {
            val batch: WriteBatch = firestore.batch()
            for (item in chunk) {
                val docId = (item["id"] as? String)?.takeIf { it.isNotBlank() }
                    ?: (item["taskId"] as? String)?.takeIf { it.isNotBlank() }
                    ?: (item["packageName"] as? String)?.takeIf { it.isNotBlank() }
                    ?: UUID.randomUUID().toString()
                val cleanItem = item.filterValues { it != null }
                batch.set(colRef.document(docId), cleanItem)
            }
            batch.commit().await()
        }
    }

    /**
     * Deletes all documents in a collection in batches of 500.
     */
    private suspend fun deleteCollection(
        colRef: com.google.firebase.firestore.CollectionReference,
        batchSize: Int = 500
    ) {
        var snapshot = colRef.limit(batchSize.toLong()).get().await()
        while (snapshot.documents.isNotEmpty()) {
            val batch: WriteBatch = firestore.batch()
            snapshot.documents.forEach { batch.delete(it.reference) }
            batch.commit().await()
            if (snapshot.documents.size < batchSize) break
            snapshot = colRef.limit(batchSize.toLong()).get().await()
        }
    }

    /**
     * Downloads and deserialises a specific backup by its ID.
     * Public so [CloudBackupManager] can request a specific historical snapshot.
     */
    suspend fun downloadBackup(uid: String, backupId: String): Result<BackupPayload?> {
        val backupPath = "users/$uid/backups/$backupId"
        return try {
            val payload = downloadBackupById(uid, backupId)
            Result.success(payload)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, backupPath)
            Result.failure(Exception(friendlyFirestoreMessage(e, "Download failed"), e))
        }
    }

    // -----------------------------------------------------------------------
    // Private helpers
    // -----------------------------------------------------------------------

    private suspend fun downloadBackupById(uid: String, backupId: String): BackupPayload? {
        val backupRef = backupDocRef(uid, backupId)
        val backupDoc = backupRef.get().await()
        if (!backupDoc.exists()) return null

        return coroutineScope {
            val tasksDeferred = async {
                backupRef.collection("tasks").get().await()
                    .documents.mapNotNull { it.data?.toTaskEntity() }
            }
            val goalsDeferred = async {
                backupRef.collection("goals").get().await()
                    .documents.mapNotNull { it.data?.toGoalEntity() }
            }
            val timeSessionsDeferred = async {
                backupRef.collection("timeSessions").get().await()
                    .documents.mapNotNull { it.data?.toTimeSessionEntity() }
            }
            val woopDeferred = async {
                backupRef.collection("woopData").get().await()
                    .documents.mapNotNull { it.data?.toWoopEntity() }
            }
            val ulyssesDeferred = async {
                backupRef.collection("ulyssesContracts").get().await()
                    .documents.mapNotNull { it.data?.toUlyssesContractEntity() }
            }
            val sleepLogsDeferred = async {
                backupRef.collection("sleepLogs").get().await()
                    .documents.mapNotNull { it.data?.toSleepLogEntity() }
            }
            val hyperFocusDeferred = async {
                backupRef.collection("hyperFocusSessions").get().await()
                    .documents.mapNotNull { it.data?.toHyperFocusSessionEntity() }
            }
            val energyPredictionsDeferred = async {
                backupRef.collection("energyPredictions").get().await()
                    .documents.mapNotNull { it.data?.toEnergyPredictionEntity() }
            }
            val notesDeferred = async {
                backupRef.collection("notes").get().await()
                    .documents.mapNotNull { it.data?.toNoteEntity() }
            }
            val protectedSlotsDeferred = async {
                backupRef.collection("protectedSlots").get().await()
                    .documents.mapNotNull { it.data?.toProtectedSlotEntity() }
            }
            val taskMicroStepsDeferred = async {
                backupRef.collection("taskMicroSteps").get().await()
                    .documents.mapNotNull { it.data?.toTaskMicroStepEntity() }
            }
            val quickNotesDeferred = async {
                backupRef.collection("quickNotes").get().await()
                    .documents.mapNotNull { it.data?.toQuickNoteEntity() }
            }
            val focusSessionsDeferred = async {
                backupRef.collection("focusSessions").get().await()
                    .documents.mapNotNull { it.data?.toFocusSessionEntity() }
            }
            val eventRemindersDeferred = async {
                backupRef.collection("eventReminders").get().await()
                    .documents.mapNotNull { it.data?.toEventReminderEntity() }
            }
            val timeActivityLogsDeferred = async {
                backupRef.collection("timeActivityLogs").get().await()
                    .documents.mapNotNull { it.data?.toTimeActivityLogEntity() }
            }
            val dailyAppUsageSnapshotsDeferred = async {
                backupRef.collection("dailyAppUsageSnapshots").get().await()
                    .documents.mapNotNull { it.data?.toDailyAppUsageSnapshotEntity() }
            }
            val appCategoryRulesDeferred = async {
                backupRef.collection("appCategoryRules").get().await()
                    .documents.mapNotNull { it.data?.toAppCategoryRuleEntity() }
            }
            val preferencesDeferred = async {
                backupRef.collection("preferences").document("data")
                    .get().await().data?.mapValues { it.value?.toString() ?: "" }
                    ?.toMap() ?: emptyMap()
            }

            BackupPayload(
                tasks = tasksDeferred.await(),
                goals = goalsDeferred.await(),
                timeSessions = timeSessionsDeferred.await(),
                woopData = woopDeferred.await(),
                ulyssesContracts = ulyssesDeferred.await(),
                sleepLogs = sleepLogsDeferred.await(),
                energyPredictions = energyPredictionsDeferred.await(),
                hyperFocusSessions = hyperFocusDeferred.await(),
                preferences = preferencesDeferred.await(),
                notes = notesDeferred.await(),
                protectedSlots = protectedSlotsDeferred.await(),
                taskMicroSteps = taskMicroStepsDeferred.await(),
                quickNotes = quickNotesDeferred.await(),
                focusSessions = focusSessionsDeferred.await(),
                eventReminders = eventRemindersDeferred.await(),
                timeActivityLogs = timeActivityLogsDeferred.await(),
                dailyAppUsageSnapshots = dailyAppUsageSnapshotsDeferred.await(),
                appCategoryRules = appCategoryRulesDeferred.await()
            )
        }
    }
}

// ===========================================================================


// Serialization — toMap() extension functions (reflection-free)
// ===========================================================================

// ---------------------------------------------------------------------------
// TaskEntity
// ---------------------------------------------------------------------------
private fun TaskEntity.toMap(): Map<String, Any?> = mapOf(
    "id" to id,
    "title" to title,
    "description" to description,
    "quadrant" to quadrant.name,
    "priority" to priority.name,
    "tags" to tags,
    "deadlineDate" to deadlineDate,
    "deadlineTime" to deadlineTime,
    "scheduledDate" to scheduledDate,
    "scheduledTime" to scheduledTime,
    "isScheduleLocked" to isScheduleLocked,
    "estimatedDurationMinutes" to estimatedDurationMinutes,
    "recurrence" to recurrence.name,
    "recurrenceIntervalDays" to recurrenceIntervalDays,
    "reminderFlags" to reminderFlags,
    "impactScore" to impactScore,
    "valueScore" to valueScore,
    "effortScore" to effortScore,
    "parentTaskId" to parentTaskId,
    "blockingTaskIds" to blockingTaskIds,
    "dependsOnTaskIds" to dependsOnTaskIds,
    "waitingFor" to waitingFor,
    "totalTimeTrackedMinutes" to totalTimeTrackedMinutes.toDouble(),
    "sessionCount" to sessionCount,
    "lastSessionDurationMinutes" to lastSessionDurationMinutes?.toDouble(),
    "actualDurationMinutes" to actualDurationMinutes?.toDouble(),
    "estimationErrorMape" to estimationErrorMape?.toDouble(),
    "estimationErrorSmape" to estimationErrorSmape?.toDouble(),
    "status" to status.name,
    "completedAt" to completedAt,
    "createdAt" to createdAt,
    "updatedAt" to updatedAt,
    "energyLevel" to energyLevel.name,
    "taskType" to taskType.name,
    "contextTag" to contextTag,
    "goalId" to goalId,
    "ifThenPlan" to ifThenPlan,
    "isHabitual" to isHabitual,
    "habitStreak" to habitStreak,
    "isFrog" to isFrog,
    "postponeCount" to postponeCount,
    "focusModePoints" to focusModePoints,
    "enjoymentScore" to enjoymentScore,
    "isPublicCommitment" to isPublicCommitment,
    "isAnxietyTask" to isAnxietyTask,
    "goalRiskLevel" to goalRiskLevel,
    "isAutoScheduled" to isAutoScheduled,
    "lastAutoScheduledAt" to lastAutoScheduledAt,
    "habitDate" to habitDate,
    "affectiveForecastError" to affectiveForecastError?.toDouble(),
    "woopPromptShown" to woopPromptShown,
    "distractionScore" to distractionScore.toDouble(),
    "schedulingCategory" to schedulingCategory,
    "plannedBlockMinutes" to plannedBlockMinutes,
    "userSchedulingRating" to userSchedulingRating,
    "schedulingRejectedSlotHour" to schedulingRejectedSlotHour,
    "lastStabilizedAt" to lastStabilizedAt,
    "goalSortOrder" to goalSortOrder,
    "timeWindow" to timeWindow.name,
    "workContext" to workContext.name
)

private fun Map<String, Any?>.toTaskEntity(): TaskEntity? = runCatching {
    TaskEntity(
        id = str("id") ?: return null,
        title = str("title") ?: return null,
        description = str("description") ?: "",
        quadrant = enumOf<Quadrant>("quadrant") ?: Quadrant.SCHEDULE,
        priority = enumOf<Priority>("priority") ?: Priority.MEDIUM,
        tags = str("tags") ?: "",
        deadlineDate = long("deadlineDate"),
        deadlineTime = long("deadlineTime"),
        scheduledDate = long("scheduledDate"),
        scheduledTime = long("scheduledTime"),
        isScheduleLocked = bool("isScheduleLocked") ?: false,
        estimatedDurationMinutes = int("estimatedDurationMinutes") ?: 0,
        recurrence = enumOf<Recurrence>("recurrence") ?: Recurrence.NONE,
        recurrenceIntervalDays = int("recurrenceIntervalDays") ?: 1,
        reminderFlags = int("reminderFlags") ?: 0,
        impactScore = int("impactScore") ?: 50,
        valueScore = int("valueScore") ?: 50,
        effortScore = int("effortScore") ?: 50,
        parentTaskId = str("parentTaskId"),
        blockingTaskIds = str("blockingTaskIds") ?: "",
        dependsOnTaskIds = str("dependsOnTaskIds") ?: "",
        waitingFor = str("waitingFor") ?: "",
        totalTimeTrackedMinutes = float("totalTimeTrackedMinutes") ?: 0f,
        sessionCount = int("sessionCount") ?: 0,
        lastSessionDurationMinutes = float("lastSessionDurationMinutes"),
        actualDurationMinutes = float("actualDurationMinutes"),
        estimationErrorMape = float("estimationErrorMape"),
        estimationErrorSmape = float("estimationErrorSmape"),
        status = enumOf<TaskStatus>("status") ?: TaskStatus.ACTIVE,
        completedAt = long("completedAt"),
        createdAt = long("createdAt") ?: System.currentTimeMillis(),
        updatedAt = long("updatedAt") ?: System.currentTimeMillis(),
        energyLevel = enumOf<EnergyLevel>("energyLevel") ?: EnergyLevel.MEDIUM,
        taskType = enumOf<TaskType>("taskType") ?: TaskType.ANALYTICAL,
        contextTag = str("contextTag") ?: "",
        goalId = str("goalId"),
        ifThenPlan = str("ifThenPlan") ?: "",
        isHabitual = bool("isHabitual") ?: false,
        habitStreak = int("habitStreak") ?: 0,
        isFrog = bool("isFrog") ?: false,
        postponeCount = int("postponeCount") ?: 0,
        focusModePoints = int("focusModePoints") ?: 0,
        enjoymentScore = int("enjoymentScore") ?: 50,
        isPublicCommitment = bool("isPublicCommitment") ?: false,
        isAnxietyTask = bool("isAnxietyTask") ?: false,
        goalRiskLevel = int("goalRiskLevel") ?: 0,
        isAutoScheduled = bool("isAutoScheduled") ?: false,
        lastAutoScheduledAt = long("lastAutoScheduledAt"),
        habitDate = long("habitDate"),
        affectiveForecastError = float("affectiveForecastError"),
        woopPromptShown = bool("woopPromptShown") ?: false,
        distractionScore = float("distractionScore") ?: -1f,
        schedulingCategory = str("schedulingCategory"),
        plannedBlockMinutes = int("plannedBlockMinutes") ?: 0,
        userSchedulingRating = int("userSchedulingRating") ?: 0,
        schedulingRejectedSlotHour = int("schedulingRejectedSlotHour"),
        lastStabilizedAt = long("lastStabilizedAt"),
        goalSortOrder = int("goalSortOrder") ?: 0,
        timeWindow = enumOf<TaskTimeWindow>("timeWindow") ?: TaskTimeWindow.ANYTIME,
        workContext = enumOf<TaskWorkContext>("workContext") ?: TaskWorkContext.AUTO
    )
}.getOrNull()

// ---------------------------------------------------------------------------
// GoalEntity
// ---------------------------------------------------------------------------
private fun GoalEntity.toMap(): Map<String, Any?> = mapOf(
    "id" to id,
    "title" to title,
    "description" to description,
    "targetDate" to targetDate,
    "identityStatement" to identityStatement,
    "priority" to priority.name,
    "tags" to tags,
    "completedTaskCount" to completedTaskCount,
    "isActive" to isActive,
    "completedAt" to completedAt,
    "dependsOnGoalIds" to dependsOnGoalIds,
    "createdAt" to createdAt
)

private fun Map<String, Any?>.toGoalEntity(): GoalEntity? = runCatching {
    GoalEntity(
        id = str("id") ?: return null,
        title = str("title") ?: return null,
        description = str("description") ?: "",
        targetDate = long("targetDate"),
        identityStatement = str("identityStatement") ?: "",
        priority = str("priority")?.let { runCatching { Priority.valueOf(it) }.getOrNull() } ?: Priority.MEDIUM,
        tags = str("tags") ?: "",
        completedTaskCount = int("completedTaskCount") ?: 0,
        isActive = bool("isActive") ?: true,
        completedAt = long("completedAt"),
        dependsOnGoalIds = str("dependsOnGoalIds") ?: "",
        createdAt = long("createdAt") ?: System.currentTimeMillis()
    )
}.getOrNull()

// ---------------------------------------------------------------------------
// TimeSessionEntity
// ---------------------------------------------------------------------------
private fun TimeSessionEntity.toMap(): Map<String, Any?> = mapOf(
    "id" to id,
    "taskId" to taskId,
    "startedAt" to startedAt,
    "endedAt" to endedAt,
    "pausedAt" to pausedAt,
    "totalPausedMs" to totalPausedMs,
    "durationMinutes" to durationMinutes.toDouble(),
    "pauseResumeCount" to pauseResumeCount,
    "appSwitchCount" to appSwitchCount,
    "interruptionBurstCount" to interruptionBurstCount,
    "sessionType" to sessionType,
    "pomodoroNumber" to pomodoroNumber,
    "notes" to notes
)

private fun Map<String, Any?>.toTimeSessionEntity(): TimeSessionEntity? = runCatching {
    TimeSessionEntity(
        id = str("id") ?: return null,
        taskId = str("taskId") ?: return null,
        startedAt = long("startedAt") ?: return null,
        endedAt = long("endedAt"),
        pausedAt = long("pausedAt"),
        totalPausedMs = long("totalPausedMs") ?: 0L,
        durationMinutes = float("durationMinutes") ?: 0f,
        pauseResumeCount = int("pauseResumeCount") ?: 0,
        appSwitchCount = int("appSwitchCount") ?: 0,
        interruptionBurstCount = int("interruptionBurstCount") ?: 0,
        sessionType = str("sessionType") ?: "MANUAL",
        pomodoroNumber = int("pomodoroNumber") ?: 0,
        notes = str("notes") ?: ""
    )
}.getOrNull()

// ---------------------------------------------------------------------------
// WoopEntity
// ---------------------------------------------------------------------------
private fun WoopEntity.toMap(): Map<String, Any?> = mapOf(
    "taskId" to taskId,
    "wish" to wish,
    "outcome" to outcome,
    "obstacle" to obstacle,
    "plan" to plan,
    "createdAt" to createdAt,
    "updatedAt" to updatedAt
)

private fun Map<String, Any?>.toWoopEntity(): WoopEntity? = runCatching {
    WoopEntity(
        taskId = str("taskId") ?: return null,
        wish = str("wish") ?: "",
        outcome = str("outcome") ?: "",
        obstacle = str("obstacle") ?: "",
        plan = str("plan") ?: "",
        createdAt = long("createdAt") ?: System.currentTimeMillis(),
        updatedAt = long("updatedAt") ?: System.currentTimeMillis()
    )
}.getOrNull()

// ---------------------------------------------------------------------------
// UlyssesContractEntity
// ---------------------------------------------------------------------------
private fun UlyssesContractEntity.toMap(): Map<String, Any?> = mapOf(
    "id" to id,
    "taskId" to taskId,
    "deadlineAt" to deadlineAt,
    "consequence" to consequence,
    "outcome" to outcome?.name,
    "createdAt" to createdAt
)

private fun Map<String, Any?>.toUlyssesContractEntity(): UlyssesContractEntity? = runCatching {
    UlyssesContractEntity(
        id = str("id") ?: return null,
        taskId = str("taskId") ?: return null,
        deadlineAt = long("deadlineAt") ?: return null,
        consequence = str("consequence") ?: "",
        outcome = str("outcome")?.let {
            runCatching { com.neuroflow.app.data.local.entity.ContractOutcome.valueOf(it) }.getOrNull()
        },
        createdAt = long("createdAt") ?: System.currentTimeMillis()
    )
}.getOrNull()

// ---------------------------------------------------------------------------
// SleepLogEntity
// ---------------------------------------------------------------------------
private fun SleepLogEntity.toMap(): Map<String, Any?> = mapOf(
    "id" to id,
    "startAt" to startAt,
    "endAt" to endAt,
    "durationMinutes" to durationMinutes,
    "source" to source,
    "notes" to notes,
    "createdAt" to createdAt
)

private fun Map<String, Any?>.toSleepLogEntity(): SleepLogEntity? = runCatching {
    SleepLogEntity(
        id = str("id") ?: return null,
        startAt = long("startAt") ?: return null,
        endAt = long("endAt") ?: return null,
        durationMinutes = int("durationMinutes") ?: return null,
        source = str("source") ?: "MANUAL",
        notes = str("notes") ?: "",
        createdAt = long("createdAt") ?: System.currentTimeMillis()
    )
}.getOrNull()

// ---------------------------------------------------------------------------
// EnergyPredictionEntity
// ---------------------------------------------------------------------------
private fun EnergyPredictionEntity.toMap(): Map<String, Any?> = mapOf(
    "id" to id,
    "predictedAtMillis" to predictedAtMillis,
    "predictedAtDayOfWeek" to predictedAtDayOfWeek,
    "predictedAtHourOfDay" to predictedAtHourOfDay,
    "peakDetectionAgeMillis" to peakDetectionAgeMillis,
    "sleepLogAgeMillis" to sleepLogAgeMillis,
    "sessionDataAgeMillis" to sessionDataAgeMillis,
    "baselineRawEnergy" to baselineRawEnergy.toDouble(),
    "peakScore" to peakScore.toDouble(),
    "fatiguePenalty" to fatiguePenalty.toDouble(),
    "sleepPressurePoints" to sleepPressurePoints,
    "fatiguePercent" to fatiguePercent,
    "momentAdjustment" to momentAdjustment.toDouble(),
    "momentConfidence" to momentConfidence.toDouble(),
    "momentSupportScore" to momentSupportScore.toDouble(),
    "momentPressureScore" to momentPressureScore.toDouble(),
    "adjustedRawEnergy" to adjustedRawEnergy.toDouble(),
    "usableEnergy" to usableEnergy,
    "chronotype" to chronotype,
    "wakeUpHour" to wakeUpHour,
    "peakMinuteOfDay" to peakMinuteOfDay,
    "peakConfidence" to peakConfidence.toDouble(),
    "recentFocusMinutes" to recentFocusMinutes.toDouble(),
    "recentInterruptionCount" to recentInterruptionCount,
    "recentAppSwitchCount" to recentAppSwitchCount,
    "activeTaskCount" to activeTaskCount,
    "notificationCount" to notificationCount,
    "createdAtMillis" to createdAtMillis
)

private fun Map<String, Any?>.toEnergyPredictionEntity(): EnergyPredictionEntity? = runCatching {
    EnergyPredictionEntity(
        id = str("id") ?: return null,
        predictedAtMillis = long("predictedAtMillis") ?: return null,
        predictedAtDayOfWeek = int("predictedAtDayOfWeek") ?: return null,
        predictedAtHourOfDay = int("predictedAtHourOfDay") ?: return null,
        peakDetectionAgeMillis = long("peakDetectionAgeMillis") ?: return null,
        sleepLogAgeMillis = long("sleepLogAgeMillis") ?: return null,
        sessionDataAgeMillis = long("sessionDataAgeMillis") ?: return null,
        baselineRawEnergy = float("baselineRawEnergy") ?: return null,
        peakScore = float("peakScore") ?: return null,
        fatiguePenalty = float("fatiguePenalty") ?: return null,
        sleepPressurePoints = int("sleepPressurePoints") ?: return null,
        fatiguePercent = int("fatiguePercent") ?: return null,
        momentAdjustment = float("momentAdjustment") ?: return null,
        momentConfidence = float("momentConfidence") ?: return null,
        momentSupportScore = float("momentSupportScore") ?: return null,
        momentPressureScore = float("momentPressureScore") ?: return null,
        adjustedRawEnergy = float("adjustedRawEnergy") ?: return null,
        usableEnergy = int("usableEnergy") ?: return null,
        chronotype = str("chronotype") ?: return null,
        wakeUpHour = int("wakeUpHour") ?: return null,
        peakMinuteOfDay = int("peakMinuteOfDay") ?: return null,
        peakConfidence = float("peakConfidence") ?: return null,
        recentFocusMinutes = float("recentFocusMinutes") ?: return null,
        recentInterruptionCount = int("recentInterruptionCount") ?: return null,
        recentAppSwitchCount = int("recentAppSwitchCount") ?: return null,
        activeTaskCount = int("activeTaskCount") ?: return null,
        notificationCount = int("notificationCount") ?: return null,
        createdAtMillis = long("createdAtMillis") ?: System.currentTimeMillis()
    )
}.getOrNull()

// ---------------------------------------------------------------------------
// HyperFocusSessionEntity
// ---------------------------------------------------------------------------
private fun HyperFocusSessionEntity.toMap(): Map<String, Any?> = mapOf(
    "id" to id,
    "startedAt" to startedAt,
    "state" to state.name,
    "blockedPackages" to blockedPackages,
    "dailyTaskTarget" to dailyTaskTarget,
    "tasksCompletedAtStart" to tasksCompletedAtStart,
    "currentTier" to currentTier.name,
    "fullyUnlockedAt" to fullyUnlockedAt,
    "endedAt" to endedAt
)

private fun Map<String, Any?>.toHyperFocusSessionEntity(): HyperFocusSessionEntity? = runCatching {
    HyperFocusSessionEntity(
        id = str("id") ?: return null,
        startedAt = long("startedAt") ?: return null,
        state = str("state")?.let {
            runCatching { HyperFocusState.valueOf(it) }.getOrNull()
        } ?: HyperFocusState.INACTIVE,
        blockedPackages = str("blockedPackages") ?: "[]",
        dailyTaskTarget = int("dailyTaskTarget") ?: 0,
        tasksCompletedAtStart = int("tasksCompletedAtStart") ?: 0,
        currentTier = str("currentTier")?.let {
            runCatching { RewardTier.valueOf(it) }.getOrNull()
        } ?: RewardTier.NONE,
        fullyUnlockedAt = long("fullyUnlockedAt"),
        endedAt = long("endedAt")
    )
}.getOrNull()

// ---------------------------------------------------------------------------
// NoteEntity
// ---------------------------------------------------------------------------
private fun NoteEntity.toMap(): Map<String, Any?> = mapOf(
    "id" to id,
    "title" to title,
    "content" to content,
    "colorHex" to colorHex,
    "isPinned" to isPinned,
    "createdAt" to createdAt,
    "updatedAt" to updatedAt,
    "tags" to tags
)

private fun Map<String, Any?>.toNoteEntity(): NoteEntity? = runCatching {
    NoteEntity(
        id = str("id") ?: return null,
        title = str("title") ?: "",
        content = str("content") ?: "",
        colorHex = str("colorHex") ?: "#FFFFFF",
        isPinned = bool("isPinned") ?: false,
        createdAt = long("createdAt") ?: System.currentTimeMillis(),
        updatedAt = long("updatedAt") ?: System.currentTimeMillis(),
        tags = str("tags") ?: ""
    )
}.getOrNull()

// ---------------------------------------------------------------------------
// ProtectedSlotEntity
// ---------------------------------------------------------------------------
private fun ProtectedSlotEntity.toMap(): Map<String, Any?> = mapOf(
    "id" to id,
    "title" to title,
    "startHour" to startHour,
    "startMinute" to startMinute,
    "durationMinutes" to durationMinutes,
    "daysOfWeekMask" to daysOfWeekMask,
    "isEnabled" to isEnabled
)

private fun Map<String, Any?>.toProtectedSlotEntity(): ProtectedSlotEntity? = runCatching {
    ProtectedSlotEntity(
        id = str("id") ?: return null,
        title = str("title") ?: "",
        startHour = int("startHour") ?: 9,
        startMinute = int("startMinute") ?: 0,
        durationMinutes = int("durationMinutes") ?: 60,
        daysOfWeekMask = int("daysOfWeekMask") ?: 127,
        isEnabled = bool("isEnabled") ?: true
    )
}.getOrNull()

// ---------------------------------------------------------------------------
// TaskMicroStepEntity
// ---------------------------------------------------------------------------
private fun TaskMicroStepEntity.toMap(): Map<String, Any?> = mapOf(
    "id" to id,
    "taskId" to taskId,
    "title" to title,
    "sortOrder" to sortOrder,
    "isCompleted" to isCompleted,
    "estimatedMinutes" to estimatedMinutes
)

private fun Map<String, Any?>.toTaskMicroStepEntity(): TaskMicroStepEntity? = runCatching {
    TaskMicroStepEntity(
        id = str("id") ?: return null,
        taskId = str("taskId") ?: return null,
        title = str("title") ?: "",
        sortOrder = int("sortOrder") ?: 0,
        isCompleted = bool("isCompleted") ?: false,
        estimatedMinutes = int("estimatedMinutes") ?: 5
    )
}.getOrNull()

// ---------------------------------------------------------------------------
// QuickNoteEntity
// ---------------------------------------------------------------------------
private fun QuickNoteEntity.toMap(): Map<String, Any?> = mapOf(
    "id" to id,
    "content" to content,
    "isPinned" to isPinned,
    "convertedTaskId" to convertedTaskId,
    "createdAt" to createdAt,
    "updatedAt" to updatedAt
)

private fun Map<String, Any?>.toQuickNoteEntity(): QuickNoteEntity? = runCatching {
    QuickNoteEntity(
        id = str("id") ?: return null,
        content = str("content") ?: "",
        isPinned = bool("isPinned") ?: false,
        convertedTaskId = str("convertedTaskId"),
        createdAt = long("createdAt") ?: System.currentTimeMillis(),
        updatedAt = long("updatedAt") ?: System.currentTimeMillis()
    )
}.getOrNull()

private fun FocusSessionEntity.toMap(): Map<String, Any?> = mapOf(
    "id" to id,
    "taskId" to taskId,
    "startedAt" to startedAt,
    "endedAt" to endedAt,
    "durationSeconds" to durationSeconds,
    "interruptionCount" to interruptionCount,
    "energyAtStart" to energyAtStart,
    "wasCompleted" to wasCompleted
)

private fun Map<String, Any?>.toFocusSessionEntity(): FocusSessionEntity? = runCatching {
    FocusSessionEntity(
        id = str("id") ?: return null,
        taskId = str("taskId") ?: return null,
        startedAt = long("startedAt") ?: return null,
        endedAt = long("endedAt"),
        durationSeconds = int("durationSeconds") ?: 0,
        interruptionCount = int("interruptionCount") ?: 0,
        energyAtStart = int("energyAtStart") ?: 50,
        wasCompleted = bool("wasCompleted") ?: false
    )
}.getOrNull()

// ---------------------------------------------------------------------------
// EventReminderEntity
// ---------------------------------------------------------------------------
private fun EventReminderEntity.toMap(): Map<String, Any?> = mapOf(
    "id" to id,
    "title" to title,
    "notes" to notes,
    "category" to category.name,
    "eventDateMillis" to eventDateMillis,
    "eventTimeMillis" to eventTimeMillis,
    "alertOffsetsMinutes" to alertOffsetsMinutes,
    "isCompleted" to isCompleted,
    "createdAt" to createdAt,
    "updatedAt" to updatedAt
)

private fun Map<String, Any?>.toEventReminderEntity(): EventReminderEntity? = runCatching {
    EventReminderEntity(
        id = str("id") ?: return null,
        title = str("title") ?: return null,
        notes = str("notes") ?: "",
        category = enumOf<ReminderCategory>("category") ?: ReminderCategory.EXAM,
        eventDateMillis = long("eventDateMillis") ?: return null,
        eventTimeMillis = long("eventTimeMillis"),
        alertOffsetsMinutes = str("alertOffsetsMinutes") ?: "1440,60",
        isCompleted = bool("isCompleted") ?: false,
        createdAt = long("createdAt") ?: System.currentTimeMillis(),
        updatedAt = long("updatedAt") ?: System.currentTimeMillis()
    )
}.getOrNull()

// ---------------------------------------------------------------------------
// TimeActivityLogEntity
// ---------------------------------------------------------------------------
private fun TimeActivityLogEntity.toMap(): Map<String, Any?> = mapOf(
    "id" to id,
    "bucket" to bucket,
    "subtype" to subtype,
    "label" to label,
    "packageName" to packageName,
    "overrideAutoSnapshot" to overrideAutoSnapshot,
    "startedAt" to startedAt,
    "endedAt" to endedAt,
    "durationMinutes" to durationMinutes,
    "source" to source,
    "sourceRefId" to sourceRefId,
    "status" to status,
    "notes" to notes,
    "createdAt" to createdAt,
    "updatedAt" to updatedAt
)

private fun Map<String, Any?>.toTimeActivityLogEntity(): TimeActivityLogEntity? = runCatching {
    TimeActivityLogEntity(
        id = str("id") ?: return null,
        bucket = str("bucket") ?: "LIFE_ROUTINE",
        subtype = str("subtype") ?: "CUSTOM",
        label = str("label") ?: "",
        packageName = str("packageName"),
        overrideAutoSnapshot = bool("overrideAutoSnapshot") ?: false,
        startedAt = long("startedAt") ?: return null,
        endedAt = long("endedAt") ?: return null,
        durationMinutes = int("durationMinutes") ?: 0,
        source = str("source") ?: TimeActivityLogEntity.SOURCE_MANUAL,
        sourceRefId = str("sourceRefId"),
        status = str("status") ?: TimeActivityLogEntity.STATUS_LOGGED,
        notes = str("notes") ?: "",
        createdAt = long("createdAt") ?: System.currentTimeMillis(),
        updatedAt = long("updatedAt") ?: System.currentTimeMillis()
    )
}.getOrNull()

// ---------------------------------------------------------------------------
// DailyAppUsageSnapshotEntity
// ---------------------------------------------------------------------------
private fun DailyAppUsageSnapshotEntity.toMap(): Map<String, Any?> = mapOf(
    "id" to id,
    "epochDay" to epochDay,
    "packageName" to packageName,
    "appLabel" to appLabel,
    "bucket" to bucket,
    "totalDurationMinutes" to totalDurationMinutes,
    "peakWindowMinutes" to peakWindowMinutes,
    "intervalsJson" to intervalsJson,
    "syncedAtMillis" to syncedAtMillis
)

private fun Map<String, Any?>.toDailyAppUsageSnapshotEntity(): DailyAppUsageSnapshotEntity? = runCatching {
    DailyAppUsageSnapshotEntity(
        id = str("id") ?: return null,
        epochDay = long("epochDay") ?: return null,
        packageName = str("packageName") ?: return null,
        appLabel = str("appLabel") ?: "",
        bucket = str("bucket") ?: "UNCLASSIFIED",
        totalDurationMinutes = int("totalDurationMinutes") ?: 0,
        peakWindowMinutes = int("peakWindowMinutes") ?: 0,
        intervalsJson = str("intervalsJson") ?: "[]",
        syncedAtMillis = long("syncedAtMillis") ?: System.currentTimeMillis()
    )
}.getOrNull()

// ---------------------------------------------------------------------------
// AppCategoryRuleEntity
// ---------------------------------------------------------------------------
private fun AppCategoryRuleEntity.toMap(): Map<String, Any?> = mapOf(
    "packageName" to packageName,
    "appLabel" to appLabel,
    "bucket" to bucket,
    "updatedAt" to updatedAt
)

private fun Map<String, Any?>.toAppCategoryRuleEntity(): AppCategoryRuleEntity? = runCatching {
    AppCategoryRuleEntity(
        packageName = str("packageName") ?: return null,
        appLabel = str("appLabel") ?: "",
        bucket = str("bucket") ?: "WASTED_LEAK",
        updatedAt = long("updatedAt") ?: System.currentTimeMillis()
    )
}.getOrNull()

// ===========================================================================
// Map accessor helpers — safe typed reads from Firestore Map<String, Any?>
// ===========================================================================

private fun Map<String, Any?>.str(key: String): String? =
    this[key] as? String

private fun Map<String, Any?>.long(key: String): Long? =
    when (val v = this[key]) {
        is Long -> v
        is Int -> v.toLong()
        is Double -> v.toLong()
        is Number -> v.toLong()
        else -> null
    }

private fun Map<String, Any?>.int(key: String): Int? =
    when (val v = this[key]) {
        is Int -> v
        is Long -> v.toInt()
        is Double -> v.toInt()
        is Number -> v.toInt()
        else -> null
    }

private fun Map<String, Any?>.float(key: String): Float? =
    when (val v = this[key]) {
        is Float -> v
        is Double -> v.toFloat()
        is Long -> v.toFloat()
        is Int -> v.toFloat()
        is Number -> v.toFloat()
        else -> null
    }

private fun Map<String, Any?>.bool(key: String): Boolean? =
    this[key] as? Boolean

private inline fun <reified T : Enum<T>> Map<String, Any?>.enumOf(key: String): T? =
    str(key)?.let { runCatching { enumValueOf<T>(it) }.getOrNull() }
