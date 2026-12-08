package com.neuroflow.app.data.sync

import android.content.Context
import androidx.room.withTransaction
import com.neuroflow.app.data.local.UserPreferences
import com.neuroflow.app.data.local.UserPreferencesDataStore
import com.neuroflow.app.data.local.dao.EnergyPredictionDao
import com.neuroflow.app.data.local.dao.EventReminderDao
import com.neuroflow.app.data.local.dao.FlowPresetDao
import com.neuroflow.app.data.local.dao.FocusSessionDao
import com.neuroflow.app.data.local.dao.GoalDao
import com.neuroflow.app.data.local.dao.NoteDao
import com.neuroflow.app.data.local.dao.ProtectedSlotDao
import com.neuroflow.app.data.local.dao.QuickNoteDao
import com.neuroflow.app.data.local.dao.SleepLogDao
import com.neuroflow.app.data.local.dao.TaskDao
import com.neuroflow.app.data.local.dao.TaskMicroStepDao
import com.neuroflow.app.data.local.dao.AppCategoryRuleDao
import com.neuroflow.app.data.local.dao.DailyAppUsageSnapshotDao
import com.neuroflow.app.data.local.dao.TimeActivityLogDao
import com.neuroflow.app.data.local.dao.TimeSessionDao
import com.neuroflow.app.data.local.dao.UlyssesContractDao
import com.neuroflow.app.data.local.dao.WoopDao
import com.neuroflow.app.data.local.entity.FlowPresetEntity
import com.neuroflow.app.data.local.entity.FocusSessionEntity
import com.neuroflow.app.domain.model.AppColorScheme
import com.neuroflow.app.domain.model.AppTheme
import com.neuroflow.app.feature.hyperfocus.data.HyperFocusSessionDao
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Orchestrates the full cloud backup and restore cycle for proFlow.
 *
 * Backup: reads all Room DAOs + DataStore, builds a [BackupPayload], and uploads
 * it to Firestore via [FirestoreBackupRepository].
 *
 * Restore: downloads the latest (or a specific) [BackupPayload] from Firestore,
 * upserts every entity into the appropriate DAO, and replays preferences into
 * [UserPreferencesDataStore].
 */
@Singleton
class CloudBackupManager @Inject constructor(
    private val taskDao: TaskDao,
    private val goalDao: GoalDao,
    private val timeSessionDao: TimeSessionDao,
    private val woopDao: WoopDao,
    private val ulyssesContractDao: UlyssesContractDao,
    private val sleepLogDao: SleepLogDao,
    private val energyPredictionDao: EnergyPredictionDao,
    private val hyperFocusSessionDao: HyperFocusSessionDao,
    private val noteDao: NoteDao,
    private val firestoreRepo: FirestoreBackupRepository,
    private val signInManager: GoogleSignInManager,
    private val preferencesDataStore: UserPreferencesDataStore,
    @ApplicationContext private val context: Context,
    private val protectedSlotDao: ProtectedSlotDao? = null,
    private val taskMicroStepDao: TaskMicroStepDao? = null,
    private val quickNoteDao: QuickNoteDao? = null,
    private val focusSessionDao: FocusSessionDao? = null,
    private val database: com.neuroflow.app.data.local.NeuroFlowDatabase? = null,
    private val eventReminderDao: EventReminderDao? = null,
    private val timeActivityLogDao: TimeActivityLogDao? = null,
    private val dailyAppUsageSnapshotDao: DailyAppUsageSnapshotDao? = null,
    private val appCategoryRuleDao: AppCategoryRuleDao? = null,
    private val flowPresetDao: FlowPresetDao? = null
) {

    // -------------------------------------------------------------------------
    // Backup
    // -------------------------------------------------------------------------

    /**
     * Collects all local data and uploads it to Firestore.
     */
    suspend fun backup(): BackupStatus {
        val uid = signInManager.getUid()
            ?: return BackupStatus.Error("User is not signed in — backup aborted.")

        var stage = "reading local database"
        return try {
            withTimeout(90_000L) {
                val tasks = taskDao.getAllTasks()
                val goals = goalDao.observeAll().first()
                val timeSessions = timeSessionDao.getAll()
                val woops = tasks.mapNotNull { woopDao.getByTaskId(it.id) }
                val ulyssesContracts = buildList {
                    addAll(ulyssesContractDao.observeActive().first())
                    addAll(ulyssesContractDao.observeArchived().first())
                }
                val sleepLogs = sleepLogDao.getAll()
                val energyPredictions = energyPredictionDao.getRecent(limit = 500)
                val notes = noteDao.getAllNotes()
                val protectedSlots = protectedSlotDao?.getAll() ?: emptyList()
                val taskMicroSteps = taskMicroStepDao?.getAll() ?: emptyList()
                val quickNotes = quickNoteDao?.getAll() ?: emptyList()
                val focusSessions = focusSessionDao?.getAll() ?: emptyList()
                val eventReminders = eventReminderDao?.observeAllReminders()?.first() ?: emptyList()
                val timeActivityLogs = timeActivityLogDao?.getAll() ?: emptyList()
                val dailyAppUsageSnapshots = dailyAppUsageSnapshotDao?.getAll() ?: emptyList()
                val appCategoryRules = appCategoryRuleDao?.getAll() ?: emptyList()
                val flowPresets = flowPresetDao?.getAll() ?: emptyList()

                val prefs = preferencesDataStore.preferencesFlow.first()
                val prefsMap = prefs.toBackupMap()

                val payload = BackupPayload(
                    tasks = tasks,
                    goals = goals,
                    timeSessions = timeSessions,
                    woopData = woops,
                    ulyssesContracts = ulyssesContracts,
                    sleepLogs = sleepLogs,
                    energyPredictions = energyPredictions,
                    hyperFocusSessions = hyperFocusSessionDao.getAll(),
                    preferences = prefsMap,
                    notes = notes,
                    protectedSlots = protectedSlots,
                    taskMicroSteps = taskMicroSteps,
                    quickNotes = quickNotes,
                    focusSessions = focusSessions,
                    eventReminders = eventReminders,
                    timeActivityLogs = timeActivityLogs,
                    dailyAppUsageSnapshots = dailyAppUsageSnapshots,
                    appCategoryRules = appCategoryRules,
                    flowPresets = flowPresets
                )

                stage = "uploading to Firestore"
                firestoreRepo.uploadBackup(uid, payload).fold(
                    onSuccess = { backupId ->
                        stage = "pruning old backups"
                        withTimeoutOrNull(10_000L) {
                            firestoreRepo.pruneOldBackups(uid, keepCount = 3)
                        }
                        BackupStatus.Success(backupId = backupId)
                    },
                    onFailure = { e -> BackupStatus.Error(e.message ?: "Upload failed") }
                )
            }
        } catch (e: TimeoutCancellationException) {
            BackupStatus.Error("Backup timed out while $stage. Please verify your internet connection and Firebase setup.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            BackupStatus.Error(e.message ?: "Unknown error during backup")
        }
    }

    // -------------------------------------------------------------------------
    // Restore (latest)
    // -------------------------------------------------------------------------

    suspend fun restore(): RestoreStatus {
        val uid = signInManager.getUid()
            ?: return RestoreStatus.Error("User is not signed in — restore aborted.")

        var stage = "downloading from Firestore"
        return try {
            val downloadResult = withTimeout(90_000L) {
                firestoreRepo.downloadLatestBackup(uid)
            }
            downloadResult.fold(
                onSuccess = { payload ->
                    if (payload == null) RestoreStatus.Error("No backup found for this account.")
                    else {
                        stage = "saving to local database"
                        applyPayload(payload)
                    }
                },
                onFailure = { e -> RestoreStatus.Error(e.message ?: "Download failed") }
            )
        } catch (e: TimeoutCancellationException) {
            RestoreStatus.Error("Restore timed out while $stage. Please verify your internet connection and Firebase setup.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            RestoreStatus.Error(e.message ?: "Unknown error during restore")
        }
    }

    // -------------------------------------------------------------------------
    // List backups
    // -------------------------------------------------------------------------

    suspend fun listBackups(): List<BackupMeta> {
        val uid = signInManager.getUid() ?: return emptyList()
        return firestoreRepo.listBackups(uid).getOrElse { emptyList() }
    }

    // -------------------------------------------------------------------------
    // Restore from specific backup
    // -------------------------------------------------------------------------

    suspend fun restoreFromBackup(backupId: String): RestoreStatus {
        val uid = signInManager.getUid()
            ?: return RestoreStatus.Error("User is not signed in — restore aborted.")

        return try {
            val downloadResult = withTimeout(90_000L) {
                firestoreRepo.downloadBackup(uid, backupId)
            }
            downloadResult.fold(
                onSuccess = { payload ->
                    if (payload == null) RestoreStatus.Error("Backup '$backupId' not found.")
                    else applyPayload(payload)
                },
                onFailure = { e -> RestoreStatus.Error(e.message ?: "Download failed") }
            )
        } catch (e: TimeoutCancellationException) {
            RestoreStatus.Error("Restore timed out. Please verify your internet connection and Firebase setup.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            RestoreStatus.Error(e.message ?: "Unknown error during restore")
        }
    }

    // -------------------------------------------------------------------------
    // Delete backup
    // -------------------------------------------------------------------------

    suspend fun deleteBackup(backupId: String): Result<Unit> {
        val uid = signInManager.getUid()
            ?: return Result.failure(Exception("User is not signed in"))
        return firestoreRepo.deleteBackup(uid, backupId)
    }

    // -------------------------------------------------------------------------
    // Private helpers
    // -------------------------------------------------------------------------


    private suspend fun applyPayload(payload: BackupPayload): RestoreStatus = withContext(NonCancellable) {
        val db = database
        suspend fun writeAll(): Int {
            if (db != null) {
                db.clearAllTables()
            } else {
                taskDao.deleteAll()
                goalDao.deleteAll()
                timeSessionDao.deleteAll()
                sleepLogDao.deleteAll()
                energyPredictionDao.deleteAll()
                focusSessionDao?.deleteAll()
                taskMicroStepDao?.deleteAll()
            }

            var itemCount = 0

            payload.tasks.forEach { taskDao.insert(it); itemCount++ }
            payload.goals.forEach { goalDao.insert(it); itemCount++ }
            payload.timeSessions.forEach { session ->
                timeSessionDao.insert(session)
                if (payload.focusSessions.isEmpty()) {
                    val durationSec = (session.durationMinutes * 60).toInt()
                    val interruptions = session.pauseResumeCount + session.appSwitchCount + session.interruptionBurstCount
                    runCatching {
                        focusSessionDao?.insert(
                            FocusSessionEntity(
                                id = session.id,
                                taskId = session.taskId,
                                startedAt = session.startedAt,
                                endedAt = session.endedAt,
                                durationSeconds = durationSec,
                                interruptionCount = interruptions,
                                energyAtStart = 50,
                                wasCompleted = session.endedAt != null
                            )
                        )
                    }
                }
                itemCount++
            }
            payload.focusSessions.forEach { fs ->
                runCatching { focusSessionDao?.insert(fs); itemCount++ }
            }
            payload.woopData.forEach { woopDao.upsert(it); itemCount++ }
            payload.ulyssesContracts.forEach { ulyssesContractDao.insert(it); itemCount++ }
            payload.sleepLogs.forEach { sleepLogDao.upsert(it); itemCount++ }
            payload.energyPredictions.forEach { pred ->
                runCatching { energyPredictionDao.insert(pred); itemCount++ }
            }
            payload.hyperFocusSessions.forEach { session ->
                runCatching { hyperFocusSessionDao.insert(session); itemCount++ }
            }
            payload.notes.forEach { note ->
                runCatching { noteDao.insert(note); itemCount++ }
            }
            payload.protectedSlots.forEach { slot ->
                runCatching { protectedSlotDao?.insert(slot); itemCount++ }
            }
            payload.taskMicroSteps.forEach { step ->
                runCatching { taskMicroStepDao?.insert(step); itemCount++ }
            }
            payload.quickNotes.forEach { qNote ->
                runCatching { quickNoteDao?.insert(qNote); itemCount++ }
            }
            payload.eventReminders.forEach { reminder ->
                runCatching { eventReminderDao?.upsert(reminder); itemCount++ }
            }
            payload.timeActivityLogs.forEach { log ->
                runCatching { timeActivityLogDao?.upsert(log); itemCount++ }
            }
            payload.dailyAppUsageSnapshots.forEach { snap ->
                runCatching { dailyAppUsageSnapshotDao?.upsert(snap); itemCount++ }
            }
            payload.appCategoryRules.forEach { rule ->
                runCatching { appCategoryRuleDao?.upsert(rule); itemCount++ }
            }
            payload.flowPresets.forEach { preset ->
                runCatching { flowPresetDao?.upsert(preset); itemCount++ }
            }
            runCatching { flowPresetDao?.insertIgnoreAll(FlowPresetEntity.builtInSeedPresets()) }

            return itemCount
        }

        val itemCount = if (db != null) {
            db.withTransaction { writeAll() }
        } else {
            writeAll()
        }

        if (payload.preferences.isNotEmpty()) {
            preferencesDataStore.updatePreferences { current ->
                current.fromBackupMap(payload.preferences)
            }
        }

        RestoreStatus.Success(itemCount = itemCount)
    }
}

// =============================================================================
// Extension: UserPreferences → Map<String, String>
// =============================================================================

/**
 * Serialises the core user preference fields into a flat [Map<String, String>]
 * suitable for inclusion in a [BackupPayload].
 *
 * Only the fields enumerated in the backup spec are included; complex/derived
 * fields (peak detection state, morning-tune weights, etc.) are excluded to keep
 * the payload focused on user-configurable values.
 */
internal fun UserPreferences.toBackupMap(): Map<String, String> = buildMap {
    put("wakeUpHour", wakeUpHour.toString())
    put("wakeTimeMinute", wakeTimeMinute.toString())
    put("sleepHour", sleepHour.toString())
    put("peakEnergyStart", peakEnergyStart.toString())
    put("peakEnergyEnd", peakEnergyEnd.toString())
    put("workDayStart", workDayStart.toString())
    put("workDayEnd", workDayEnd.toString())
    put("defaultPomodoroMinutes", defaultPomodoroMinutes.toString())
    put("defaultBreakMinutes", defaultBreakMinutes.toString())
    put("dailyDeepWorkTargetMinutes", dailyDeepWorkTargetMinutes.toString())
    // Package names never contain commas, so a flat map can carry the set as-is.
    put("distractingPackages", distractingPackages.joinToString(","))
    put("identityLabel", identityLabel)
    put("topGoal", topGoal)
    put("dailyStreak", dailyStreak.toString())
    put("lastActiveDate", lastActiveDate.toString())
    put("longestStreak", longestStreak.toString())
    put("totalTasksCompleted", totalTasksCompleted.toString())
    put("totalFocusMinutes", totalFocusMinutes.toString())
    put("weightQuadrant", weightQuadrant.toString())
    put("weightDeadlineUrgency", weightDeadlineUrgency.toString())
    put("weightPriorityLevel", weightPriorityLevel.toString())
    put("weightDuration", weightDuration.toString())
    put("weightImpact", weightImpact.toString())
    put("weightFocusMode", weightFocusMode.toString())
    put("onboardingCompleted", onboardingCompleted.toString())
    put("theme", theme.name)
    put("colorScheme", colorScheme.name)
    put("weeklyIntent", weeklyIntent)
    put("weeklyIntentIsoWeek", weeklyIntentIsoWeek.toString())
    put("weeklyIntentIsoYear", weeklyIntentIsoYear.toString())
    put("lastFreshStartShownWeek", lastFreshStartShownWeek.toString())
    put("lastFreshStartShownYear", lastFreshStartShownYear.toString())
    put("lastAppOpenMillis", lastAppOpenMillis.toString())
    put("adaptiveSystemDirective", adaptiveSystemDirective)
    put("weeklyAiAuditJson", weeklyAiAuditJson)
    put("recentlyDeletedTasksJson", recentlyDeletedTasksJson)
    put("stimulantLogsJson", stimulantLogsJson)
    put("quickPhysiologicalLogsJson", quickPhysiologicalLogsJson)
    put("quizChronotype", quizChronotype.orEmpty())
    put("manualChronotype", manualChronotype.orEmpty())
    put("meqScore", meqScore.toString())
    put("affirmations", UserPreferencesDataStore.encodeAffirmations(affirmations))
    put("tagCatalog", UserPreferencesDataStore.encodeAffirmations(tagCatalog))
    put("yearlyGoals", UserPreferencesDataStore.encodeAffirmations(yearlyGoals))
    put("weeklyGoals", UserPreferencesDataStore.encodeAffirmations(weeklyGoals))
    put("protectedTimeSlots", UserPreferencesDataStore.encodeProtectedTimeSlots(protectedTimeSlots))
    put("dailyPlanNotificationsEnabled", dailyPlanNotificationsEnabled.toString())
    put("streakNotificationsEnabled", streakNotificationsEnabled.toString())
    put("autonomyNudgeNotificationsEnabled", autonomyNudgeNotificationsEnabled.toString())
    put("deadlineReminderNotificationsEnabled", deadlineReminderNotificationsEnabled.toString())
    put("deadlineEscalationNotificationsEnabled", deadlineEscalationNotificationsEnabled.toString())
    put("dailyPlanNotificationHour", dailyPlanNotificationHour.toString())
    put("streakCheckNotificationHour", streakCheckNotificationHour.toString())
    put("autoSchedulingEnabled", autoSchedulingEnabled.toString())
    put("isAutoScheduleToggleOn", isAutoScheduleToggleOn.toString())
    put("autoSchedulingHorizonDays", autoSchedulingHorizonDays.toString())
    put("autoSchedulingBreakAfterCognitiveMinutes", autoSchedulingBreakAfterCognitiveMinutes.toString())
    put("autoSchedulingBreakDurationMinutes", autoSchedulingBreakDurationMinutes.toString())
    put("woopEnabled", woopEnabled.toString())
    put("autoTrackerEnabled", autoTrackerEnabled.toString())
    put("firstAppOpenMillis", firstAppOpenMillis.toString())
    put("energyRecoveryAlertsEnabled", energyRecoveryAlertsEnabled.toString())
    put("recoveryThresholdAutoPersonalized", recoveryThresholdAutoPersonalized.toString())
    put("recoveryThresholdBasePercent", recoveryThresholdBasePercent.toString())
    put("deadlinesSoundProfile", deadlinesSoundProfile)
    put("focusSoundProfile", focusSoundProfile)
    put("checkInsSoundProfile", checkInsSoundProfile)
    put("notificationVibrationMode", notificationVibrationMode)
    put("notificationHeadsUpEnabled", notificationHeadsUpEnabled.toString())
    put("dynamicColorEnabled", dynamicColorEnabled.toString())
    put("amoledDarkEnabled", amoledDarkEnabled.toString())
    put("dndEnabled", dndEnabled.toString())
    put("useV2Ui", useV2Ui.toString())
    put("quizPeakEnabled", quizPeakEnabled.toString())
    put("autoSchedulingBackgroundThrottleMinutes", autoSchedulingBackgroundThrottleMinutes.toString())
    put("autoFallbackSleepInsertionEnabled", autoFallbackSleepInsertionEnabled.toString())
    put("energyTelemetryEnabled", energyTelemetryEnabled.toString())
    put("energyTelemetryRetentionDays", energyTelemetryRetentionDays.toString())
    put("geminiAiEnabled", geminiAiEnabled.toString())
    put("calendarSyncScope", calendarSyncScope)
    put("checkInsMasterEnabled", checkInsMasterEnabled.toString())
    put("checkInConfigJson", checkInConfigJson)
    put("wellnessNudgesEnabled", wellnessNudgesEnabled.toString())
    put("hydrationIntervalMinutes", hydrationIntervalMinutes.toString())
    put("focusBreakThresholdMinutes", focusBreakThresholdMinutes.toString())
    put("bodyDoublingEnabled", bodyDoublingEnabled.toString())
    put("bodyDoublingIntervalMinutes", bodyDoublingIntervalMinutes.toString())
    put("bodyDoublingSoundEnabled", bodyDoublingSoundEnabled.toString())
    put("bodyDoublingHaloOnly", bodyDoublingHaloOnly.toString())
    put("schedulingRejectionsJson", schedulingRejectionsJson)
    put("boosterAffinityJson", boosterAffinityJson)
    put("nextUpMlStateJson", nextUpMlStateJson)
    put("dailyWillpowerMoodJson", dailyWillpowerMoodJson)
    put("activeWorkContextPreset", activeWorkContextPreset)
    put("lastEveningGapWrapUpEpochDay", lastEveningGapWrapUpEpochDay.toString())
    put("onboardingCompletedAtMillis", onboardingCompletedAtMillis.toString())
    put("firstWinCompleted", firstWinCompleted.toString())
    put("activePresetId", activePresetId)
    put("isPresetCustomized", isPresetCustomized.toString())
    put("woopAutoPromptOnStart", woopAutoPromptOnStart.toString())
    put("activeSoundscapeType", activeSoundscapeType)
    put("autoShieldHyperFocus", autoShieldHyperFocus.toString())
    put("flowChainAutoContinueEnabled", flowChainAutoContinueEnabled.toString())
    put("caffeineCutoffHoursBeforeBed", caffeineCutoffHoursBeforeBed.toString())
    put("hydrationTargetCount", hydrationTargetCount.toString())
    put("byokBannerDismissed", byokBannerDismissed.toString())
    put("notificationPrePrimerShown", notificationPrePrimerShown.toString())
}

// =============================================================================
// Extension: Map<String, String> → UserPreferences (via copy)
// =============================================================================

/**
 * Deserialises a backup map back into a [UserPreferences] by applying each
 * recognised key on top of [this] (the current live preferences).  Unknown or
 * malformed keys are silently skipped so that partial/old backups still work.
 */
internal fun UserPreferences.fromBackupMap(map: Map<String, String>): UserPreferences {
    fun str(key: String): String? = map[key]
    fun int(key: String, fallback: Int): Int = map[key]?.toIntOrNull() ?: fallback
    fun long(key: String, fallback: Long): Long = map[key]?.toLongOrNull() ?: fallback
    fun float(key: String, fallback: Float): Float = map[key]?.toFloatOrNull() ?: fallback
    fun bool(key: String, fallback: Boolean): Boolean =
        map[key]?.toBooleanStrictOrNull() ?: fallback
    // An empty saved list arrives as "" and must restore as empty, not as the default set.
    fun stringSet(key: String, fallback: Set<String>): Set<String> =
        map[key]?.split(',')?.map { it.trim() }?.filter { it.isNotBlank() }?.toSet() ?: fallback

    val restoredWakeHour = int("wakeUpHour", wakeUpHour)
    val restoredWakeMinute = int("wakeTimeMinute", wakeTimeMinute).coerceIn(0, 59)
    return copy(
        wakeUpHour              = restoredWakeHour,
        wakeTimeHour            = restoredWakeHour,
        wakeTimeMinute          = restoredWakeMinute,
        sleepHour               = int("sleepHour", sleepHour),
        peakEnergyStart         = int("peakEnergyStart", peakEnergyStart),
        peakEnergyEnd           = int("peakEnergyEnd", peakEnergyEnd),
        workDayStart            = int("workDayStart", workDayStart),
        workDayEnd              = int("workDayEnd", workDayEnd),
        defaultPomodoroMinutes  = int("defaultPomodoroMinutes", defaultPomodoroMinutes),
        defaultBreakMinutes     = int("defaultBreakMinutes", defaultBreakMinutes),
        dailyDeepWorkTargetMinutes = int("dailyDeepWorkTargetMinutes", dailyDeepWorkTargetMinutes).coerceIn(30, 720),
        distractingPackages    = stringSet("distractingPackages", distractingPackages),
        identityLabel           = str("identityLabel") ?: identityLabel,
        topGoal                 = str("topGoal") ?: topGoal,
        dailyStreak             = int("dailyStreak", dailyStreak),
        lastActiveDate          = long("lastActiveDate", lastActiveDate),
        longestStreak           = int("longestStreak", longestStreak),
        totalTasksCompleted     = int("totalTasksCompleted", totalTasksCompleted),
        totalFocusMinutes       = int("totalFocusMinutes", totalFocusMinutes),
        weightQuadrant          = float("weightQuadrant", weightQuadrant),
        weightDeadlineUrgency   = float("weightDeadlineUrgency", weightDeadlineUrgency),
        weightPriorityLevel     = float("weightPriorityLevel", weightPriorityLevel),
        weightDuration          = float("weightDuration", weightDuration),
        weightImpact            = float("weightImpact", weightImpact),
        weightFocusMode         = float("weightFocusMode", weightFocusMode),
        onboardingCompleted     = bool("onboardingCompleted", onboardingCompleted),
        theme                   = str("theme")?.let { name ->
            runCatching { AppTheme.valueOf(name) }.getOrNull()
        } ?: theme,
        colorScheme             = str("colorScheme")?.let { name ->
            runCatching { AppColorScheme.valueOf(name) }.getOrNull()
        } ?: colorScheme,
        weeklyIntent            = str("weeklyIntent") ?: weeklyIntent,
        weeklyIntentIsoWeek     = int("weeklyIntentIsoWeek", weeklyIntentIsoWeek),
        weeklyIntentIsoYear     = int("weeklyIntentIsoYear", weeklyIntentIsoYear),
        lastFreshStartShownWeek = int("lastFreshStartShownWeek", lastFreshStartShownWeek),
        lastFreshStartShownYear = int("lastFreshStartShownYear", lastFreshStartShownYear),
        lastAppOpenMillis       = long("lastAppOpenMillis", lastAppOpenMillis),
        adaptiveSystemDirective    = str("adaptiveSystemDirective") ?: adaptiveSystemDirective,
        weeklyAiAuditJson          = str("weeklyAiAuditJson") ?: weeklyAiAuditJson,
        recentlyDeletedTasksJson   = str("recentlyDeletedTasksJson") ?: recentlyDeletedTasksJson,
        stimulantLogsJson          = str("stimulantLogsJson") ?: stimulantLogsJson,
        quickPhysiologicalLogsJson = str("quickPhysiologicalLogsJson") ?: quickPhysiologicalLogsJson,
        quizChronotype             = str("quizChronotype")?.takeIf { it.isNotBlank() } ?: quizChronotype,
        manualChronotype           = str("manualChronotype")?.takeIf { it.isNotBlank() } ?: manualChronotype,
        meqScore                   = int("meqScore", meqScore),
        affirmations               = str("affirmations")?.let { UserPreferencesDataStore.parseAffirmations(it) } ?: affirmations,
        tagCatalog                 = str("tagCatalog")?.let { UserPreferencesDataStore.parseAffirmations(it) } ?: tagCatalog,
        yearlyGoals                = str("yearlyGoals")?.let { UserPreferencesDataStore.parseAffirmations(it) } ?: yearlyGoals,
        weeklyGoals                = str("weeklyGoals")?.let { UserPreferencesDataStore.parseAffirmations(it) } ?: weeklyGoals,
        protectedTimeSlots         = str("protectedTimeSlots")?.let { UserPreferencesDataStore.parseProtectedTimeSlots(it) } ?: protectedTimeSlots,
        dailyPlanNotificationsEnabled = bool("dailyPlanNotificationsEnabled", dailyPlanNotificationsEnabled),
        streakNotificationsEnabled = bool("streakNotificationsEnabled", streakNotificationsEnabled),
        autonomyNudgeNotificationsEnabled = bool("autonomyNudgeNotificationsEnabled", autonomyNudgeNotificationsEnabled),
        deadlineReminderNotificationsEnabled = bool("deadlineReminderNotificationsEnabled", deadlineReminderNotificationsEnabled),
        deadlineEscalationNotificationsEnabled = bool("deadlineEscalationNotificationsEnabled", deadlineEscalationNotificationsEnabled),
        dailyPlanNotificationHour = int("dailyPlanNotificationHour", dailyPlanNotificationHour),
        streakCheckNotificationHour = int("streakCheckNotificationHour", streakCheckNotificationHour),
        autoSchedulingEnabled = bool("autoSchedulingEnabled", autoSchedulingEnabled),
        isAutoScheduleToggleOn = bool("isAutoScheduleToggleOn", isAutoScheduleToggleOn),
        autoSchedulingHorizonDays = int("autoSchedulingHorizonDays", autoSchedulingHorizonDays),
        autoSchedulingBreakAfterCognitiveMinutes = int("autoSchedulingBreakAfterCognitiveMinutes", autoSchedulingBreakAfterCognitiveMinutes),
        autoSchedulingBreakDurationMinutes = int("autoSchedulingBreakDurationMinutes", autoSchedulingBreakDurationMinutes),
        woopEnabled = bool("woopEnabled", woopEnabled),
        autoTrackerEnabled = bool("autoTrackerEnabled", autoTrackerEnabled),
        firstAppOpenMillis = long("firstAppOpenMillis", firstAppOpenMillis),
        energyRecoveryAlertsEnabled = bool("energyRecoveryAlertsEnabled", energyRecoveryAlertsEnabled),
        recoveryThresholdAutoPersonalized = bool("recoveryThresholdAutoPersonalized", recoveryThresholdAutoPersonalized),
        recoveryThresholdBasePercent = int("recoveryThresholdBasePercent", recoveryThresholdBasePercent).coerceIn(20, 75),
        deadlinesSoundProfile = str("deadlinesSoundProfile")?.takeIf { it.isNotBlank() } ?: deadlinesSoundProfile,
        focusSoundProfile = str("focusSoundProfile")?.takeIf { it.isNotBlank() } ?: focusSoundProfile,
        checkInsSoundProfile = str("checkInsSoundProfile")?.takeIf { it.isNotBlank() } ?: checkInsSoundProfile,
        notificationVibrationMode = str("notificationVibrationMode")?.takeIf { it.isNotBlank() } ?: notificationVibrationMode,
        notificationHeadsUpEnabled = bool("notificationHeadsUpEnabled", notificationHeadsUpEnabled),
        dynamicColorEnabled = bool("dynamicColorEnabled", dynamicColorEnabled),
        amoledDarkEnabled = bool("amoledDarkEnabled", amoledDarkEnabled),
        dndEnabled = bool("dndEnabled", dndEnabled),
        useV2Ui = bool("useV2Ui", useV2Ui),
        quizPeakEnabled = bool("quizPeakEnabled", quizPeakEnabled),
        autoSchedulingBackgroundThrottleMinutes = int("autoSchedulingBackgroundThrottleMinutes", autoSchedulingBackgroundThrottleMinutes).coerceIn(15, 240),
        autoFallbackSleepInsertionEnabled = bool("autoFallbackSleepInsertionEnabled", autoFallbackSleepInsertionEnabled),
        energyTelemetryEnabled = bool("energyTelemetryEnabled", energyTelemetryEnabled),
        energyTelemetryRetentionDays = int("energyTelemetryRetentionDays", energyTelemetryRetentionDays).coerceIn(1, 90),
        geminiAiEnabled = bool("geminiAiEnabled", geminiAiEnabled),
        calendarSyncScope = str("calendarSyncScope")?.takeIf { it.isNotBlank() } ?: calendarSyncScope,
        checkInsMasterEnabled = bool("checkInsMasterEnabled", checkInsMasterEnabled),
        checkInConfigJson = str("checkInConfigJson") ?: checkInConfigJson,
        wellnessNudgesEnabled = bool("wellnessNudgesEnabled", wellnessNudgesEnabled),
        hydrationIntervalMinutes = int("hydrationIntervalMinutes", hydrationIntervalMinutes).coerceIn(30, 180),
        focusBreakThresholdMinutes = int("focusBreakThresholdMinutes", focusBreakThresholdMinutes).coerceIn(25, 120),
        bodyDoublingEnabled = bool("bodyDoublingEnabled", bodyDoublingEnabled),
        bodyDoublingIntervalMinutes = int("bodyDoublingIntervalMinutes", bodyDoublingIntervalMinutes).coerceIn(1, 30),
        bodyDoublingSoundEnabled = bool("bodyDoublingSoundEnabled", bodyDoublingSoundEnabled),
        bodyDoublingHaloOnly = bool("bodyDoublingHaloOnly", bodyDoublingHaloOnly),
        schedulingRejectionsJson = str("schedulingRejectionsJson") ?: schedulingRejectionsJson,
        boosterAffinityJson = str("boosterAffinityJson") ?: boosterAffinityJson,
        nextUpMlStateJson = str("nextUpMlStateJson") ?: nextUpMlStateJson,
        dailyWillpowerMoodJson = str("dailyWillpowerMoodJson") ?: dailyWillpowerMoodJson,
        activeWorkContextPreset = str("activeWorkContextPreset")
            ?.takeIf { it.isNotBlank() }
            ?.let { com.neuroflow.app.domain.ml.WorkContextPreset.fromName(it).name }
            ?: activeWorkContextPreset,
        lastEveningGapWrapUpEpochDay = long("lastEveningGapWrapUpEpochDay", lastEveningGapWrapUpEpochDay),
        onboardingCompletedAtMillis = long("onboardingCompletedAtMillis", onboardingCompletedAtMillis),
        firstWinCompleted = bool("firstWinCompleted", firstWinCompleted),
        activePresetId = str("activePresetId")?.takeIf { it.isNotBlank() } ?: activePresetId,
        isPresetCustomized = bool("isPresetCustomized", isPresetCustomized),
        woopAutoPromptOnStart = bool("woopAutoPromptOnStart", woopAutoPromptOnStart),
        activeSoundscapeType = str("activeSoundscapeType") ?: activeSoundscapeType,
        autoShieldHyperFocus = bool("autoShieldHyperFocus", autoShieldHyperFocus),
        flowChainAutoContinueEnabled = bool("flowChainAutoContinueEnabled", flowChainAutoContinueEnabled),
        caffeineCutoffHoursBeforeBed = int("caffeineCutoffHoursBeforeBed", caffeineCutoffHoursBeforeBed).coerceIn(4, 14),
        hydrationTargetCount = int("hydrationTargetCount", hydrationTargetCount).coerceIn(4, 20),
        byokBannerDismissed = bool("byokBannerDismissed", byokBannerDismissed),
        notificationPrePrimerShown = bool("notificationPrePrimerShown", notificationPrePrimerShown)
    )
}
