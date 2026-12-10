package com.neuroflow.app.data.sync

import android.os.Build
import android.util.Log
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.WriteBatch
import com.neuroflow.app.BuildConfig
import com.neuroflow.app.data.local.entity.EnergyPredictionEntity
import com.neuroflow.app.data.local.entity.EventReminderEntity
import com.neuroflow.app.data.local.entity.FlowPresetEntity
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
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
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
    val appCategoryRules: List<AppCategoryRuleEntity> = emptyList(),
    val flowPresets: List<FlowPresetEntity> = emptyList()
)

// ---------------------------------------------------------------------------
// FirestoreBackupRepository
// ---------------------------------------------------------------------------
@Singleton
class FirestoreBackupRepository @Inject constructor(
    private val firestore: FirebaseFirestore,
    private val auth: FirebaseAuth? = null,
    private val databaseId: String = "(default)"
) {
    private companion object {
        const val TAG = "FirestoreBackupRepo"
        const val SDK_HANDSHAKE_TIMEOUT_MS = 12_000L
        val ALL_SUBCOLLECTIONS = listOf(
            "meta", "tasks", "goals", "timeSessions", "woopData",
            "ulyssesContracts", "sleepLogs", "hyperFocusSessions",
            "energyPredictions", "notes", "protectedSlots", "taskMicroSteps", "quickNotes",
            "focusSessions", "eventReminders", "timeActivityLogs", "dailyAppUsageSnapshots",
            "appCategoryRules", "flowPresets", "preferences"
        )
    }

    /** users/{uid}/backups */
    private fun backupsRef(uid: String) =
        firestore.collection("users").document(uid).collection("backups")

    /** users/{uid}/backups/{backupId} */
    private fun backupDocRef(uid: String, backupId: String) =
        backupsRef(uid).document(backupId)

    private fun isTransientConnectivityFailure(e: Throwable): Boolean {
        val fsEx = generateSequence(e) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (fsEx != null && (
                fsEx.code == FirebaseFirestoreException.Code.UNAVAILABLE ||
                    fsEx.code == FirebaseFirestoreException.Code.DEADLINE_EXCEEDED
                )
        ) {
            return true
        }
        val msg = e.message.orEmpty()
        return msg.contains("offline", ignoreCase = true) ||
            msg.contains("UNAVAILABLE", ignoreCase = true) ||
            msg.contains("DEADLINE_EXCEEDED", ignoreCase = true)
    }

    private suspend fun resolveRestSession(): Pair<String, String>? {
        val projectId = runCatching { firestore.app.options.projectId }.getOrNull()
            ?.takeIf { it.isNotBlank() } ?: return null
        val user = auth?.currentUser ?: return null
        val token = runCatching { user.getIdToken(false).await().token }.getOrNull()
            ?.takeIf { it.isNotBlank() } ?: return null
        return projectId to token
    }

    private suspend fun <T> runWithRestFallback(
        sdkTimeoutMs: Long = SDK_HANDSHAKE_TIMEOUT_MS,
        sdkBlock: suspend () -> T,
        restBlock: suspend (projectId: String, idToken: String) -> T
    ): T {
        return try {
            withTimeout(sdkTimeoutMs) {
                sdkBlock()
            }
        } catch (e: CancellationException) {
            if (e is TimeoutCancellationException && currentCoroutineContext().isActive) {
                val session = resolveRestSession() ?: throw e
                Log.w(TAG, "Firestore SDK timed out after ${sdkTimeoutMs}ms; falling back to HTTPS REST")
                restBlock(session.first, session.second)
            } else {
                throw e
            }
        } catch (e: Exception) {
            if (isTransientConnectivityFailure(e)) {
                val session = resolveRestSession() ?: throw e
                Log.w(TAG, "Firestore SDK transient failure (${e.message}); falling back to HTTPS REST")
                restBlock(session.first, session.second)
            } else {
                throw e
            }
        }
    }

    private fun buildMetaMap(
        uid: String,
        backupId: String,
        createdAt: Long,
        payload: BackupPayload
    ): Map<String, Any> = mapOf(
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
        "appCategoryRuleCount" to payload.appCategoryRules.size,
        "flowPresetCount" to payload.flowPresets.size
    )

    private fun payloadCollections(payload: BackupPayload): List<Pair<String, List<Map<String, Any?>>>> = listOf(
        "tasks" to payload.tasks.map { it.toMap() },
        "goals" to payload.goals.map { it.toMap() },
        "timeSessions" to payload.timeSessions.map { it.toMap() },
        "woopData" to payload.woopData.map { it.toMap() },
        "ulyssesContracts" to payload.ulyssesContracts.map { it.toMap() },
        "sleepLogs" to payload.sleepLogs.map { it.toMap() },
        "hyperFocusSessions" to payload.hyperFocusSessions.map { it.toMap() },
        "energyPredictions" to payload.energyPredictions.map { it.toMap() },
        "notes" to payload.notes.map { it.toMap() },
        "protectedSlots" to payload.protectedSlots.map { it.toMap() },
        "taskMicroSteps" to payload.taskMicroSteps.map { it.toMap() },
        "quickNotes" to payload.quickNotes.map { it.toMap() },
        "focusSessions" to payload.focusSessions.map { it.toMap() },
        "eventReminders" to payload.eventReminders.map { it.toMap() },
        "timeActivityLogs" to payload.timeActivityLogs.map { it.toMap() },
        "dailyAppUsageSnapshots" to payload.dailyAppUsageSnapshots.map { it.toMap() },
        "appCategoryRules" to payload.appCategoryRules.map { it.toMap() },
        "flowPresets" to payload.flowPresets.map { it.toMap() }
    )

    private fun docIdForItem(item: Map<String, Any?>): String =
        (item["id"] as? String)?.takeIf { it.isNotBlank() }
            ?: (item["taskId"] as? String)?.takeIf { it.isNotBlank() }
            ?: (item["packageName"] as? String)?.takeIf { it.isNotBlank() }
            ?: UUID.randomUUID().toString()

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
            val backupId = runWithRestFallback(
                sdkTimeoutMs = 60_000L,
                sdkBlock = { uploadBackupViaSdk(uid, payload) },
                restBlock = { projectId, idToken -> uploadBackupViaRest(uid, payload, projectId, idToken) }
            )
            Result.success(backupId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, userDocPath)
            Result.failure(Exception(friendlyFirestoreMessage(e, "Upload failed"), e))
        }
    }

    private suspend fun uploadBackupViaSdk(uid: String, payload: BackupPayload): String {
        val backupId = UUID.randomUUID().toString()
        val backupRef = backupDocRef(uid, backupId)
        val createdAt = System.currentTimeMillis()
        val meta = buildMetaMap(uid, backupId, createdAt, payload)

        // 1. Handshake write with short timeout so stalled gRPC fails over quickly
        withTimeout(SDK_HANDSHAKE_TIMEOUT_MS) {
            backupRef.set(meta).await()
        }

        // 2. Upload entity sub-collections and preferences concurrently
        withTimeout(45_000L) {
            coroutineScope {
                val jobs = payloadCollections(payload)
                    .filter { it.second.isNotEmpty() }
                    .map { (colName, items) ->
                        async { uploadCollection(backupRef.collection(colName), items) }
                    }
                    .toMutableList()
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
        }

        return backupId
    }

    private suspend fun uploadBackupViaRest(
        uid: String,
        payload: BackupPayload,
        projectId: String,
        idToken: String
    ): String {
        val backupId = UUID.randomUUID().toString()
        val createdAt = System.currentTimeMillis()
        val meta = buildMetaMap(uid, backupId, createdAt, payload)
        val backupPath = "users/$uid/backups/$backupId"

        FirestoreRestClient.setDocument(projectId, databaseId, idToken, backupPath, meta)

        val entityWrites = buildList {
            for ((colName, items) in payloadCollections(payload)) {
                for (item in items) {
                    val docId = docIdForItem(item)
                    add("$backupPath/$colName/$docId" to item.filterValues { it != null })
                }
            }
            if (payload.preferences.isNotEmpty()) {
                add("$backupPath/preferences/data" to payload.preferences)
            }
        }
        FirestoreRestClient.batchSetDocuments(projectId, databaseId, idToken, entityWrites)

        val completedMeta = meta + ("isComplete" to true)
        FirestoreRestClient.batchSetDocuments(
            projectId,
            databaseId,
            idToken,
            listOf(
                backupPath to completedMeta,
                "$backupPath/meta/info" to completedMeta
            )
        )

        val userDocPath = "users/$uid"
        val currentDoc = FirestoreRestClient.getDocument(projectId, databaseId, idToken, userDocPath)
        @Suppress("UNCHECKED_CAST")
        val existingList = (currentDoc?.get("backups") as? List<Map<String, Any?>>)?.toMutableList() ?: mutableListOf()
        existingList.removeAll { it["backupId"] == backupId }
        existingList.add(0, completedMeta)
        val trimmedList = existingList.take(5)

        val indexUpdate = mapOf(
            "uid" to uid,
            "latestBackupId" to backupId,
            "updatedAt" to createdAt,
            "backups" to trimmedList
        )
        FirestoreRestClient.setDocument(
            projectId = projectId,
            databaseId = databaseId,
            idToken = idToken,
            relativePath = userDocPath,
            data = indexUpdate,
            mergeFieldPaths = indexUpdate.keys.toList()
        )
        return backupId
    }

    /**
     * Downloads the most recent complete backup and deserialises it into a [BackupPayload].
     * Returns `null` payload when no backups exist yet.
     */
    suspend fun downloadLatestBackup(uid: String): Result<BackupPayload?> {
        val userDocPath = "users/$uid"
        return try {
            val payload = runWithRestFallback(
                sdkTimeoutMs = 40_000L,
                sdkBlock = { downloadLatestBackupViaSdk(uid) },
                restBlock = { projectId, idToken -> downloadLatestBackupViaRest(uid, projectId, idToken) }
            )
            Result.success(payload)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, userDocPath)
            Result.failure(Exception(friendlyFirestoreMessage(e, "Download failed"), e))
        }
    }

    private suspend fun downloadLatestBackupViaSdk(uid: String): BackupPayload? {
        val userDoc = withTimeout(SDK_HANDSHAKE_TIMEOUT_MS) {
            firestore.collection("users").document(uid).get().await()
        }
        val indexedId = userDoc.getString("latestBackupId")

        if (!indexedId.isNullOrBlank()) {
            val payload = downloadBackupByIdViaSdk(uid, indexedId)
            if (payload != null) return payload
        }

        val snapshots = backupsRef(uid).get().await()
        val fallbackId = snapshots.documents
            .filter { it.getBoolean("isComplete") != false }
            .maxByOrNull { it.getLong("createdAt") ?: 0L }
            ?.id
            ?: return null

        return downloadBackupByIdViaSdk(uid, fallbackId)
    }

    private suspend fun downloadLatestBackupViaRest(
        uid: String,
        projectId: String,
        idToken: String
    ): BackupPayload? {
        val userDoc = FirestoreRestClient.getDocument(projectId, databaseId, idToken, "users/$uid")
        val indexedId = userDoc?.str("latestBackupId")
        if (!indexedId.isNullOrBlank()) {
            val payload = downloadBackupByIdViaRest(uid, indexedId, projectId, idToken)
            if (payload != null) return payload
        }

        val backupDocs = FirestoreRestClient.listCollection(projectId, databaseId, idToken, "users/$uid/backups")
        val fallbackId = backupDocs
            .filter { it.second.bool("isComplete") != false }
            .maxByOrNull { it.second.long("createdAt") ?: 0L }
            ?.first
            ?: return null

        return downloadBackupByIdViaRest(uid, fallbackId, projectId, idToken)
    }

    /**
     * Lists all available complete backup metadata entries, ordered newest first.
     */
    suspend fun listBackups(uid: String): Result<List<BackupMeta>> {
        val backupsPath = "users/$uid/backups"
        return try {
            val metas = runWithRestFallback(
                sdkTimeoutMs = 20_000L,
                sdkBlock = { listBackupsViaSdk(uid) },
                restBlock = { projectId, idToken -> listBackupsViaRest(uid, projectId, idToken) }
            )
            Result.success(metas)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, backupsPath)
            Result.failure(Exception(friendlyFirestoreMessage(e, "Failed to list backups"), e))
        }
    }

    private suspend fun listBackupsViaSdk(uid: String): List<BackupMeta> {
        val userDoc = withTimeout(SDK_HANDSHAKE_TIMEOUT_MS) {
            firestore.collection("users").document(uid).get().await()
        }
        @Suppress("UNCHECKED_CAST")
        val indexList = userDoc.get("backups") as? List<Map<String, Any?>>
        parseBackupMetasFromIndex(indexList)?.let { if (it.isNotEmpty()) return it }

        val snapshots = backupsRef(uid).get().await()
        return snapshots.documents.mapNotNull { doc ->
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
    }

    private suspend fun listBackupsViaRest(
        uid: String,
        projectId: String,
        idToken: String
    ): List<BackupMeta> {
        val userDoc = FirestoreRestClient.getDocument(projectId, databaseId, idToken, "users/$uid")
        @Suppress("UNCHECKED_CAST")
        val indexList = userDoc?.get("backups") as? List<Map<String, Any?>>
        parseBackupMetasFromIndex(indexList)?.let { if (it.isNotEmpty()) return it }

        val docs = FirestoreRestClient.listCollection(projectId, databaseId, idToken, "users/$uid/backups")
        return docs.mapNotNull { (docId, data) ->
            if (data.bool("isComplete") == false) return@mapNotNull null
            var createdAt = data.long("createdAt")
            var taskCount = data.int("taskCount")
            var goalCount = data.int("goalCount")

            if (createdAt == null) {
                val sub = FirestoreRestClient.getDocument(
                    projectId,
                    databaseId,
                    idToken,
                    "users/$uid/backups/$docId/meta/info"
                )
                if (sub != null) {
                    if (sub.bool("isComplete") == false) return@mapNotNull null
                    createdAt = sub.long("createdAt")
                    taskCount = sub.int("taskCount")
                    goalCount = sub.int("goalCount")
                }
            }

            BackupMeta(
                backupId = data.str("backupId") ?: docId,
                createdAt = createdAt ?: 0L,
                deviceId = data.str("deviceId") ?: "",
                appVersion = data.str("appVersion") ?: "",
                taskCount = taskCount ?: 0,
                goalCount = goalCount ?: 0
            )
        }.sortedByDescending { it.createdAt }
    }

    private fun parseBackupMetasFromIndex(indexList: List<Map<String, Any?>>?): List<BackupMeta>? {
        if (indexList.isNullOrEmpty()) return null
        return indexList.mapNotNull { map ->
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
            runWithRestFallback(
                sdkTimeoutMs = 30_000L,
                sdkBlock = { deleteBackupViaSdk(uid, backupId) },
                restBlock = { projectId, idToken -> deleteBackupViaRest(uid, backupId, projectId, idToken) }
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, backupPath)
            Result.failure(Exception(friendlyFirestoreMessage(e, "Failed to delete backup"), e))
        }
    }

    private suspend fun deleteBackupViaSdk(uid: String, backupId: String) {
        val backupRef = backupDocRef(uid, backupId)
        coroutineScope {
            ALL_SUBCOLLECTIONS.map { colName ->
                async { deleteCollection(backupRef.collection(colName)) }
            }.awaitAll()
        }
        backupRef.delete().await()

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
    }

    private suspend fun deleteBackupViaRest(
        uid: String,
        backupId: String,
        projectId: String,
        idToken: String
    ) {
        val backupPath = "users/$uid/backups/$backupId"
        coroutineScope {
            ALL_SUBCOLLECTIONS.map { colName ->
                async {
                    FirestoreRestClient.deleteCollection(projectId, databaseId, idToken, "$backupPath/$colName")
                }
            }.awaitAll()
        }
        FirestoreRestClient.deleteDocument(projectId, databaseId, idToken, backupPath)

        val userDocPath = "users/$uid"
        val userDoc = FirestoreRestClient.getDocument(projectId, databaseId, idToken, userDocPath)
        @Suppress("UNCHECKED_CAST")
        val existingList = (userDoc?.get("backups") as? List<Map<String, Any?>>)?.toMutableList()
        if (existingList != null) {
            existingList.removeAll { it["backupId"] == backupId }
            val newLatest = existingList.firstOrNull()?.get("backupId") as? String
            val updates = mutableMapOf<String, Any>(
                "backups" to existingList,
                "updatedAt" to System.currentTimeMillis()
            )
            val deleteFields = if (newLatest != null) {
                updates["latestBackupId"] = newLatest
                emptyList()
            } else {
                listOf("latestBackupId")
            }
            FirestoreRestClient.setDocument(
                projectId = projectId,
                databaseId = databaseId,
                idToken = idToken,
                relativePath = userDocPath,
                data = updates,
                mergeFieldPaths = updates.keys.toList(),
                deleteFieldPaths = deleteFields
            )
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
                val docId = docIdForItem(item)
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
            val payload = runWithRestFallback(
                sdkTimeoutMs = 40_000L,
                sdkBlock = { downloadBackupByIdViaSdk(uid, backupId) },
                restBlock = { projectId, idToken -> downloadBackupByIdViaRest(uid, backupId, projectId, idToken) }
            )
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

    private suspend fun downloadBackupByIdViaSdk(uid: String, backupId: String): BackupPayload? {
        val backupRef = backupDocRef(uid, backupId)
        val backupDoc = withTimeout(SDK_HANDSHAKE_TIMEOUT_MS) {
            backupRef.get().await()
        }
        if (!backupDoc.exists()) return null

        return fetchBackupPayload(
            fetchCollection = { colName ->
                backupRef.collection(colName).get().await().documents.mapNotNull { it.data }
            },
            fetchPreferences = {
                backupRef.collection("preferences").document("data")
                    .get().await().data?.mapValues { it.value?.toString() ?: "" }
                    ?.toMap() ?: emptyMap()
            }
        )
    }

    private suspend fun downloadBackupByIdViaRest(
        uid: String,
        backupId: String,
        projectId: String,
        idToken: String
    ): BackupPayload? {
        val backupPath = "users/$uid/backups/$backupId"
        val backupDoc = FirestoreRestClient.getDocument(projectId, databaseId, idToken, backupPath)
            ?: return null

        // Sanity check empty map on non-existent doc vs real backup metadata
        if (backupDoc.isEmpty()) {
            val metaInfo = FirestoreRestClient.getDocument(
                projectId,
                databaseId,
                idToken,
                "$backupPath/meta/info"
            )
            if (metaInfo == null) return null
        }

        return fetchBackupPayload(
            fetchCollection = { colName ->
                FirestoreRestClient.listCollection(
                    projectId,
                    databaseId,
                    idToken,
                    "$backupPath/$colName"
                ).map { it.second }
            },
            fetchPreferences = {
                FirestoreRestClient.getDocument(
                    projectId,
                    databaseId,
                    idToken,
                    "$backupPath/preferences/data"
                )?.mapValues { it.value?.toString() ?: "" } ?: emptyMap()
            }
        )
    }

    private suspend fun fetchBackupPayload(
        fetchCollection: suspend (String) -> List<Map<String, Any?>>,
        fetchPreferences: suspend () -> Map<String, String>
    ): BackupPayload = coroutineScope {
        val tasksDeferred = async { fetchCollection("tasks").mapNotNull { it.toTaskEntity() } }
        val goalsDeferred = async { fetchCollection("goals").mapNotNull { it.toGoalEntity() } }
        val timeSessionsDeferred = async { fetchCollection("timeSessions").mapNotNull { it.toTimeSessionEntity() } }
        val woopDeferred = async { fetchCollection("woopData").mapNotNull { it.toWoopEntity() } }
        val ulyssesDeferred = async { fetchCollection("ulyssesContracts").mapNotNull { it.toUlyssesContractEntity() } }
        val sleepLogsDeferred = async { fetchCollection("sleepLogs").mapNotNull { it.toSleepLogEntity() } }
        val hyperFocusDeferred = async { fetchCollection("hyperFocusSessions").mapNotNull { it.toHyperFocusSessionEntity() } }
        val energyPredictionsDeferred = async { fetchCollection("energyPredictions").mapNotNull { it.toEnergyPredictionEntity() } }
        val notesDeferred = async { fetchCollection("notes").mapNotNull { it.toNoteEntity() } }
        val protectedSlotsDeferred = async { fetchCollection("protectedSlots").mapNotNull { it.toProtectedSlotEntity() } }
        val taskMicroStepsDeferred = async { fetchCollection("taskMicroSteps").mapNotNull { it.toTaskMicroStepEntity() } }
        val quickNotesDeferred = async { fetchCollection("quickNotes").mapNotNull { it.toQuickNoteEntity() } }
        val focusSessionsDeferred = async { fetchCollection("focusSessions").mapNotNull { it.toFocusSessionEntity() } }
        val eventRemindersDeferred = async { fetchCollection("eventReminders").mapNotNull { it.toEventReminderEntity() } }
        val timeActivityLogsDeferred = async { fetchCollection("timeActivityLogs").mapNotNull { it.toTimeActivityLogEntity() } }
        val dailyAppUsageSnapshotsDeferred = async { fetchCollection("dailyAppUsageSnapshots").mapNotNull { it.toDailyAppUsageSnapshotEntity() } }
        val appCategoryRulesDeferred = async { fetchCollection("appCategoryRules").mapNotNull { it.toAppCategoryRuleEntity() } }
        val flowPresetsDeferred = async { fetchCollection("flowPresets").mapNotNull { it.toFlowPresetEntity() } }
        val preferencesDeferred = async { fetchPreferences() }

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
            appCategoryRules = appCategoryRulesDeferred.await(),
            flowPresets = flowPresetsDeferred.await()
        )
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
    "workContext" to workContext.name,
    "targetRepetitions" to targetRepetitions,
    "completedRepetitions" to completedRepetitions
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
        workContext = enumOf<TaskWorkContext>("workContext") ?: TaskWorkContext.AUTO,
        targetRepetitions = (int("targetRepetitions") ?: 1).coerceAtLeast(1),
        completedRepetitions = (int("completedRepetitions") ?: 0).coerceAtLeast(0)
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
    "isEnabled" to isEnabled,
    "category" to category,
    "recoveryBufferMinutes" to recoveryBufferMinutes,
    "dateMillis" to dateMillis,
    "originPresetId" to originPresetId
)

private fun Map<String, Any?>.toProtectedSlotEntity(): ProtectedSlotEntity? = runCatching {
    ProtectedSlotEntity(
        id = str("id") ?: return null,
        title = str("title") ?: "",
        startHour = int("startHour") ?: 9,
        startMinute = int("startMinute") ?: 0,
        durationMinutes = int("durationMinutes") ?: 60,
        daysOfWeekMask = int("daysOfWeekMask") ?: 127,
        isEnabled = bool("isEnabled") ?: true,
        category = str("category") ?: "BREAK",
        recoveryBufferMinutes = int("recoveryBufferMinutes") ?: 0,
        dateMillis = long("dateMillis"),
        originPresetId = str("originPresetId")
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

// ---------------------------------------------------------------------------
// FlowPresetEntity
// ---------------------------------------------------------------------------
private fun FlowPresetEntity.toMap(): Map<String, Any?> = mapOf(
    "id" to id,
    "name" to name,
    "subtitle" to subtitle,
    "isBuiltIn" to isBuiltIn,
    "soundscapeType" to soundscapeType,
    "autoShieldHyperFocus" to autoShieldHyperFocus,
    "flowChainEnabled" to flowChainEnabled,
    "woopOnEveryTask" to woopOnEveryTask,
    "ultradianWaveMinutes" to ultradianWaveMinutes,
    "recoveryBreakMinutes" to recoveryBreakMinutes,
    "burnoutBufferWeight" to burnoutBufferWeight,
    "caffeineCutoffHoursBeforeBed" to caffeineCutoffHoursBeforeBed,
    "hydrationTargetCups" to hydrationTargetCups,
    "protectedSlotsJson" to protectedSlotsJson,
    "checkInOverrideMaskJson" to checkInOverrideMaskJson,
    "sortOrder" to sortOrder,
    "createdAtMillis" to createdAtMillis,
    "updatedAtMillis" to updatedAtMillis
)

private fun Map<String, Any?>.toFlowPresetEntity(): FlowPresetEntity? = runCatching {
    FlowPresetEntity(
        id = str("id") ?: return null,
        name = str("name") ?: return null,
        subtitle = str("subtitle") ?: "",
        isBuiltIn = bool("isBuiltIn") ?: false,
        soundscapeType = str("soundscapeType"),
        autoShieldHyperFocus = bool("autoShieldHyperFocus") ?: false,
        flowChainEnabled = bool("flowChainEnabled") ?: true,
        woopOnEveryTask = bool("woopOnEveryTask") ?: false,
        ultradianWaveMinutes = int("ultradianWaveMinutes") ?: 60,
        recoveryBreakMinutes = int("recoveryBreakMinutes") ?: 10,
        burnoutBufferWeight = float("burnoutBufferWeight") ?: 1.0f,
        caffeineCutoffHoursBeforeBed = int("caffeineCutoffHoursBeforeBed") ?: 9,
        hydrationTargetCups = int("hydrationTargetCups") ?: 10,
        protectedSlotsJson = str("protectedSlotsJson") ?: "[]",
        checkInOverrideMaskJson = str("checkInOverrideMaskJson"),
        sortOrder = int("sortOrder") ?: 0,
        createdAtMillis = long("createdAtMillis") ?: 0L,
        updatedAtMillis = long("updatedAtMillis") ?: 0L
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
