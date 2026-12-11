package com.neuroflow.app.presentation.settings

import android.content.Context
import android.content.Intent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.WorkManager
import com.neuroflow.app.data.local.DatabaseCleaner
import com.neuroflow.app.data.local.UserPreferences
import com.neuroflow.app.data.local.UserPreferencesDataStore
import com.neuroflow.app.data.local.entity.SleepLogEntity
import com.neuroflow.app.data.sleep.SleepTelemetryRepository
import com.neuroflow.app.domain.engine.AutonomyNudgeEngine
import com.neuroflow.app.domain.model.AppColorScheme
import com.neuroflow.app.domain.model.AppTheme
import com.neuroflow.app.domain.repository.EnergyMetricsRepository
import com.neuroflow.app.domain.service.CircadianEnergyService
import com.neuroflow.app.domain.service.DailyCircadianSummary
import com.neuroflow.app.domain.service.DefaultCircadianEnergyService
import com.neuroflow.app.domain.repository.SleepPressureRepository
import com.neuroflow.app.data.calendar.AvailableCalendar
import com.neuroflow.app.data.calendar.CalendarSyncRepository
import com.neuroflow.app.worker.FocusWidgetUpdateWorker
import com.neuroflow.app.worker.NotificationCategory
import com.neuroflow.app.worker.NotificationSoundManager
import com.neuroflow.app.worker.NotificationSoundProfile
import com.neuroflow.app.worker.NotificationVibrationMode
import com.neuroflow.app.worker.scheduleNotificationWorkers
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.util.Calendar
import javax.inject.Inject
import kotlin.math.roundToInt

@HiltViewModel
class SettingsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val preferencesDataStore: UserPreferencesDataStore,
    private val sleepPressureRepository: SleepPressureRepository,
    private val energyMetricsRepository: EnergyMetricsRepository,
    private val databaseCleaner: DatabaseCleaner,
    private val systemsRoadmapSeeder: com.neuroflow.app.data.local.SystemsRoadmapSeeder? = null,
    private val circadianEnergyService: CircadianEnergyService = DefaultCircadianEnergyService(),
    private val sleepTelemetryRepository: SleepTelemetryRepository? = null,
    private val geminiAiOnlineService: com.neuroflow.app.domain.service.GeminiAiOnlineService,
    val passiveSleepSyncRepository: com.neuroflow.app.domain.repository.PassiveSleepSyncRepository? = null,
    private val calendarSyncRepository: CalendarSyncRepository? = null,
    private val flowPresetRepository: com.neuroflow.app.domain.flow.FlowPresetRepository? = null,
    private val decisionLogStore: com.neuroflow.app.domain.ml.NextUpDecisionLogStore? = null
) : ViewModel() {

    // Test convenience constructor
    constructor(
        context: Context,
        preferencesDataStore: UserPreferencesDataStore,
        sleepPressureRepository: SleepPressureRepository,
        energyMetricsRepository: EnergyMetricsRepository,
        databaseCleaner: DatabaseCleaner,
        circadianEnergyService: CircadianEnergyService = DefaultCircadianEnergyService(),
        sleepTelemetryRepository: SleepTelemetryRepository? = null,
        calendarSyncRepository: CalendarSyncRepository? = null
    ) : this(
        context,
        preferencesDataStore,
        sleepPressureRepository,
        energyMetricsRepository,
        databaseCleaner,
        null,
        circadianEnergyService,
        sleepTelemetryRepository,
        com.neuroflow.app.domain.service.DefaultGeminiAiOnlineService(),
        null,
        calendarSyncRepository,
        null,
        null
    )

    private val _mlDecisionLogCount = MutableStateFlow(0)
    val mlDecisionLogCount: StateFlow<Int> = _mlDecisionLogCount.asStateFlow()

    init {
        refreshMlDecisionLogCount()
    }

    fun refreshMlDecisionLogCount() {
        val store = decisionLogStore ?: return
        viewModelScope.launch {
            _mlDecisionLogCount.value = store.getSnapshotCount()
        }
    }

    fun exportMlDecisionLogs() {
        val store = decisionLogStore ?: return
        viewModelScope.launch {
            val content = store.readAllJsonl()
            if (content.isBlank()) return@launch
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, "neuroFlow Next Up ML Decision Logs (JSONL)")
                putExtra(Intent.EXTRA_TEXT, content)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val chooser = Intent.createChooser(sendIntent, "Export Next Up ML Decision Logs").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(chooser) }
        }
    }

    fun clearMlDecisionLogs() {
        val store = decisionLogStore ?: return
        viewModelScope.launch {
            store.clear()
            _mlDecisionLogCount.value = 0
        }
    }

    val isPassiveSyncing = MutableStateFlow(false)
    val passiveSyncStatus = MutableStateFlow<String?>(null)

    fun syncWearableSleep() {
        viewModelScope.launch {
            val repo = passiveSleepSyncRepository
            if (repo == null) {
                passiveSyncStatus.value = "Health Connect integration not active on this device"
                return@launch
            }
            isPassiveSyncing.value = true
            try {
                val now = System.currentTimeMillis()
                val sevenDaysAgo = now - 7L * 24 * 60 * 60 * 1000L
                val result = repo.syncPassiveSleep(sevenDaysAgo, now)
                passiveSyncStatus.value = when (result) {
                    is com.neuroflow.app.domain.repository.PassiveSleepSyncRepository.SyncResult.Success ->
                        if (result.importedLogs.isNotEmpty()) "Imported ${result.importedLogs.size} wearable sleep logs"
                        else "Wearable data is already synchronized"
                    is com.neuroflow.app.domain.repository.PassiveSleepSyncRepository.SyncResult.PermissionRequired ->
                        "Permission required: ${result.missingPermissions.firstOrNull() ?: "READ_SLEEP"}"
                    is com.neuroflow.app.domain.repository.PassiveSleepSyncRepository.SyncResult.ProviderUnavailable ->
                        "Health Provider: ${result.reason}"
                    is com.neuroflow.app.domain.repository.PassiveSleepSyncRepository.SyncResult.Failure ->
                        "Sync failed: ${result.throwable.message}"
                }
            } catch (e: Exception) {
                passiveSyncStatus.value = "Sync error: ${e.message}"
            } finally {
                isPassiveSyncing.value = false
            }
        }
    }

    fun clearPassiveSyncStatus() {
        passiveSyncStatus.value = null
    }

    data class LaunchableApp(val packageName: String, val label: String)

    private val _aiTestStatus = MutableStateFlow<String?>(null)
    val aiTestStatus: StateFlow<String?> = _aiTestStatus.asStateFlow()

    private val _isTestingAi = MutableStateFlow(false)
    val isTestingAi: StateFlow<Boolean> = _isTestingAi.asStateFlow()

    fun testGeminiConnection() {
        val key = preferences.value.geminiApiKey
        if (key.isBlank()) {
            _aiTestStatus.value = "⚠️ Please enter an API key first."
            return
        }
        viewModelScope.launch {
            _isTestingAi.value = true
            _aiTestStatus.value = "Testing connection to Gemini API..."
            try {
                val res = geminiAiOnlineService.testConnection(key)
                _aiTestStatus.value = res.fold(
                    onSuccess = { "✅ $it" },
                    onFailure = { "❌ ${it.message ?: "Connection failed"}" }
                )
            } catch (e: Exception) {
                _aiTestStatus.value = "❌ ${e.message}"
            } finally {
                _isTestingAi.value = false
            }
        }
    }

    private val _launchableApps = MutableStateFlow<List<LaunchableApp>>(emptyList())
    val launchableApps: StateFlow<List<LaunchableApp>> = _launchableApps.asStateFlow()

    private val _launchableAppsLoading = MutableStateFlow(false)
    val launchableAppsLoading: StateFlow<Boolean> = _launchableAppsLoading.asStateFlow()

    /**
     * Enumerating + labelling every launcher activity is PackageManager binder work over
     * hundreds of apps, so it only happens when the distracting-app picker is opened. A failed or
     * empty read leaves the list unloadable, so it is retried on the next open instead of being
     * remembered as "already loaded".
     */
    fun loadLaunchableApps() {
        if (_launchableApps.value.isNotEmpty() || _launchableAppsLoading.value) return
        _launchableAppsLoading.value = true
        viewModelScope.launch(Dispatchers.Default) {
            try {
                val pm = context.packageManager
                val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                @Suppress("DEPRECATION")
                val packages = pm.queryIntentActivities(intent, 0)
                    .asSequence()
                    .map { it.activityInfo.packageName }
                    .filter { it != context.packageName }
                    .distinct()
                    .map { pkg ->
                        val label = runCatching {
                            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
                        }.getOrDefault(pkg)
                        LaunchableApp(pkg, label)
                    }
                    .sortedBy { it.label.lowercase() }
                    .toList()
                _launchableApps.value = packages
            } finally {
                _launchableAppsLoading.value = false
            }
        }
    }

    val preferences: StateFlow<UserPreferences> = preferencesDataStore.preferencesFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), UserPreferences())

    val calendarSyncScope: StateFlow<String> = preferencesDataStore.preferencesFlow
        .map { it.calendarSyncScope }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "FROGS_AND_LOCKED")

    val calendarSyncTargetId: StateFlow<Long?> = preferencesDataStore.preferencesFlow
        .map { it.calendarSyncTargetId }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    private val _availableCalendars = MutableStateFlow<List<AvailableCalendar>>(emptyList())
    val availableCalendars: StateFlow<List<AvailableCalendar>> = _availableCalendars.asStateFlow()

    private val _calendarSyncStatus = MutableStateFlow<String?>(null)
    val calendarSyncStatus: StateFlow<String?> = _calendarSyncStatus.asStateFlow()

    fun loadAvailableCalendars() {
        viewModelScope.launch {
            try {
                val list = calendarSyncRepository?.getAvailableCalendars().orEmpty()
                _availableCalendars.value = list
            } catch (e: Exception) {
                _availableCalendars.value = emptyList()
            }
        }
    }

    fun setCalendarSyncScope(scope: String) {
        viewModelScope.launch {
            preferencesDataStore.setCalendarSyncScope(scope)
        }
    }

    fun setTargetCalendar(calendarId: Long?) {
        viewModelScope.launch {
            preferencesDataStore.setCalendarSyncTargetId(calendarId)
        }
    }

    fun syncNow() {
        viewModelScope.launch {
            _calendarSyncStatus.value = "Triggering calendar sync..."
            try {
                androidx.work.WorkManager.getInstance(context).enqueue(
                    com.neuroflow.app.worker.ScheduleAutoTasksWorker.buildOneTimeWorkRequest(forceReplan = false)
                )
                _calendarSyncStatus.value = "Sync enqueued successfully"
            } catch (e: Exception) {
                _calendarSyncStatus.value = "Sync failed: ${e.message}"
            }
        }
    }

    fun clearCalendarSyncStatus() {
        _calendarSyncStatus.value = null
    }

    val sleepLogs: StateFlow<List<SleepLogEntity>> = sleepPressureRepository.observeSleepLogs()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val circadianSummary: StateFlow<DailyCircadianSummary?> = combine(
        preferencesDataStore.preferencesFlow.distinctUntilChanged { old, new ->
            old.wakeUpHour == new.wakeUpHour
        },
        sleepTelemetryRepository?.observeAllSleepLogs() ?: flowOf(emptyList())
    ) { prefs, sleepLogs ->
        val now = System.currentTimeMillis()
        val zoneId = ZoneId.systemDefault()
        val zonedDateTime = Instant.ofEpochMilli(now).atZone(zoneId)
        var anchor = zonedDateTime.toLocalDate().atTime(prefs.wakeUpHour.coerceIn(0, 23), 0).atZone(zoneId)
        if (anchor.toInstant().toEpochMilli() > now) {
            anchor = anchor.minusDays(1)
        }
        val baseWakeMillis = anchor.toInstant().toEpochMilli()

        val signal = sleepTelemetryRepository?.normalizeLogs(
            logs = sleepLogs,
            baseWakeMillis = baseWakeMillis,
            baseSleepMinutes = 480.0
        )
        val wakeTimeMillis = signal?.normalizedWakeTimeMillis ?: baseWakeMillis
        val sleepDurationMinutes = signal?.blendedDurationMinutes?.roundToInt()?.coerceIn(60, 960) ?: 480

        val naps = signal?.daytimeNaps ?: emptyList()
        if (naps.isNotEmpty()) {
            circadianEnergyService.computeDailySummary(
                timestampMillis = now,
                wakeTimeMillis = wakeTimeMillis,
                lastSleepDurationMinutes = sleepDurationMinutes,
                zoneId = zoneId,
                naps = naps
            )
        } else {
            circadianEnergyService.computeDailySummary(
                timestampMillis = now,
                wakeTimeMillis = wakeTimeMillis,
                lastSleepDurationMinutes = sleepDurationMinutes,
                zoneId = zoneId
            )
        }
    }
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    private val _sleepLogInputError = MutableStateFlow<String?>(null)
    val sleepLogInputError: StateFlow<String?> = _sleepLogInputError.asStateFlow()

    init {
        refreshSleepPressureNow()
    }

    fun updatePreferences(update: (UserPreferences) -> UserPreferences) {
        viewModelScope.launch {
            // Transform the value the store hands us inside its atomic edit rather than
            // rebuilding from `preferences.value`: that mirror lags behind writes made by
            // other screens, and `updatePreferences` persists every key it knows about.
            var committed: UserPreferences? = null
            var previous: UserPreferences? = null
            preferencesDataStore.updatePreferences { current ->
                val updated = update(current)
                previous = current
                committed = updated
                updated
            }
            val after = committed ?: return@launch
            val before = previous ?: return@launch

            val scheduleChanged =
                before.dailyPlanNotificationsEnabled != after.dailyPlanNotificationsEnabled ||
                    before.streakNotificationsEnabled != after.streakNotificationsEnabled ||
                    before.deadlineEscalationNotificationsEnabled != after.deadlineEscalationNotificationsEnabled ||
                    before.dailyPlanNotificationHour != after.dailyPlanNotificationHour ||
                    before.streakCheckNotificationHour != after.streakCheckNotificationHour ||
                    before.energyRecoveryAlertsEnabled != after.energyRecoveryAlertsEnabled ||
                    before.wellnessNudgesEnabled != after.wellnessNudgesEnabled

            val soundOrAlertChanged =
                before.deadlinesSoundProfile != after.deadlinesSoundProfile ||
                    before.focusSoundProfile != after.focusSoundProfile ||
                    before.checkInsSoundProfile != after.checkInsSoundProfile ||
                    before.notificationVibrationMode != after.notificationVibrationMode ||
                    before.notificationHeadsUpEnabled != after.notificationHeadsUpEnabled

            if (soundOrAlertChanged) {
                NotificationSoundManager.syncChannels(context, after)
            }

            if (scheduleChanged) {
                scheduleNotificationWorkers(context, after)
            }

            if (before.energyRecoveryAlertsEnabled && !after.energyRecoveryAlertsEnabled) {
                com.neuroflow.app.worker.EnergyRecoveryNotificationWorker.cancelRecoveryNotification(context)
            }
            if (before.wellnessNudgesEnabled && !after.wellnessNudgesEnabled) {
                com.neuroflow.app.worker.ProactiveWellnessNotificationService.cancelAllWork(context)
            }
            if (before.autonomyNudgeNotificationsEnabled && !after.autonomyNudgeNotificationsEnabled) {
                WorkManager.getInstance(context).cancelAllWorkByTag(AutonomyNudgeEngine.globalTag())
            }
            if (before.deadlineReminderNotificationsEnabled && !after.deadlineReminderNotificationsEnabled) {
                WorkManager.getInstance(context).cancelAllWorkByTag("task_reminder_all")
            }

            val appearanceChanged =
                before.colorScheme != after.colorScheme ||
                    before.theme != after.theme ||
                    before.amoledDarkEnabled != after.amoledDarkEnabled

            if (appearanceChanged) {
                runCatching { FocusWidgetUpdateWorker.enqueueImmediateUpdate(context) }
            }

            val presetKnobChanged =
                before.flowChainAutoContinueEnabled != after.flowChainAutoContinueEnabled ||
                    before.woopAutoPromptOnStart != after.woopAutoPromptOnStart ||
                    before.focusBreakThresholdMinutes != after.focusBreakThresholdMinutes ||
                    before.defaultBreakMinutes != after.defaultBreakMinutes ||
                    before.autoShieldHyperFocus != after.autoShieldHyperFocus ||
                    before.activeSoundscapeType != after.activeSoundscapeType ||
                    before.caffeineCutoffHoursBeforeBed != after.caffeineCutoffHoursBeforeBed ||
                    before.hydrationTargetCount != after.hydrationTargetCount

            if (presetKnobChanged) {
                runCatching { flowPresetRepository?.markPresetCustomizedIfDivergent() }
            }
        }
    }

    private val _notificationTestStatus = MutableStateFlow<String?>(null)
    val notificationTestStatus: StateFlow<String?> = _notificationTestStatus.asStateFlow()

    fun previewNotificationSound(
        profile: NotificationSoundProfile,
        includeVibration: Boolean = true
    ) {
        val vibration = if (includeVibration) {
            NotificationSoundManager.resolveVibrationMode(preferences.value)
        } else {
            null
        }
        NotificationSoundManager.playPreview(context, profile, vibration)
    }

    fun previewVibrationMode(mode: NotificationVibrationMode) {
        NotificationSoundManager.triggerPreviewVibration(context, mode)
    }

    fun sendTestNotification(category: NotificationCategory): Boolean {
        val prefs = preferences.value
        val posted = NotificationSoundManager.sendTestNotification(context, prefs, category)
        _notificationTestStatus.value = if (posted) {
            val profile = NotificationSoundManager.resolveProfileForCategory(prefs, category)
            "Sent ${category.shortLabel} test (${profile.label})"
        } else {
            "Enable notification permission to receive test alerts"
        }
        return posted
    }

    fun sendEscalatedTestNotification(): Boolean {
        val prefs = preferences.value
        val posted = NotificationSoundManager.sendEscalatedTestNotification(context, prefs)
        _notificationTestStatus.value = if (posted) {
            "Sent escalated sticky test alert (Critical channel)"
        } else {
            "Enable notification permission to receive escalated alerts"
        }
        return posted
    }

    fun sendDuolingoPreviewNotification(
        stage: com.neuroflow.app.domain.assistant.DuolingoEscalationStage
    ): Boolean {
        val prefs = preferences.value
        val posted = com.neuroflow.app.worker.DistractionGuardNotifier.postDuolingoPreview(
            context = context,
            prefs = prefs,
            stage = stage
        )
        _notificationTestStatus.value = if (posted) {
            "Sent Duolingo ${stage.badgeLabel} preview"
        } else {
            "Enable notification permission to preview Duolingo Max alerts"
        }
        return posted
    }

    fun pauseDistractionGuardOffDuty2h() {
        viewModelScope.launch {
            preferencesDataStore.setDistractionOffDutyHours(2)
            com.neuroflow.app.worker.DistractionGuardNotifier.cancel(context)
            com.neuroflow.app.worker.DistractionGuardWorker.cancelEpisodeFollowUp(context)
            _notificationTestStatus.value = "Distraction Guard paused (Off-Duty 2h)"
        }
    }

    fun resetDistractionGuardBackoff() {
        viewModelScope.launch {
            preferencesDataStore.clearDistractionBackoffAndOffDuty()
            _notificationTestStatus.value = "Distraction Guard armed — backoff & off-duty cleared"
        }
    }

    fun clearNotificationTestStatus() {
        _notificationTestStatus.value = null
    }

    fun sendTestWellnessNudge() {
        com.neuroflow.app.worker.ProactiveWellnessNotificationService.enqueueImmediateWork(
            context = context,
            forcePreview = true
        )
    }

    override fun onCleared() {
        NotificationSoundManager.stopPreview()
        super.onCleared()
    }

    fun setTheme(theme: AppTheme) {
        updatePreferences { it.copy(theme = theme) }
    }

    fun setColorScheme(scheme: AppColorScheme) {
        updatePreferences { it.copy(colorScheme = scheme) }
    }

    fun refreshSleepPressureNow() {
        viewModelScope.launch {
            sleepPressureRepository.refreshCurrentPressure()
        }
    }

    fun addSleepLog(startAtMillis: Long, endAtMillis: Long) {
        viewModelScope.launch {
            when (sleepPressureRepository.addSleepLog(startAtMillis, endAtMillis)) {
                is SleepPressureRepository.AddSleepLogResult.Added -> {
                    _sleepLogInputError.value = null
                }
                SleepPressureRepository.AddSleepLogResult.OverlapsExisting -> {
                    _sleepLogInputError.value = "This sleep period overlaps an existing sleep log."
                }
                is SleepPressureRepository.AddSleepLogResult.TooLong -> {
                    _sleepLogInputError.value = "Sleep log is too long. Max allowed is 16 hours."
                }
            }
        }
    }

    fun clearSleepLogInputError() {
        _sleepLogInputError.value = null
    }

    fun deleteSleepLog(logId: String) {
        viewModelScope.launch {
            sleepPressureRepository.deleteSleepLog(logId)
        }
    }

    fun clearAllData() {
        viewModelScope.launch {
            databaseCleaner.clearAllDataAndInvalidateBackup()
            scheduleNotificationWorkers(context, UserPreferences())
            WorkManager.getInstance(context).cancelAllWorkByTag(AutonomyNudgeEngine.globalTag())
            WorkManager.getInstance(context).cancelAllWorkByTag("task_reminder_all")
            _sleepLogInputError.value = null
        }
    }

    fun clearEnergyTelemetry() {
        viewModelScope.launch {
            energyMetricsRepository.clearAllPredictions()
        }
    }

    private val _seedResult = MutableStateFlow<String?>(null)
    val seedResult: StateFlow<String?> = _seedResult.asStateFlow()

    fun seedSystemsRoadmap() {
        viewModelScope.launch {
            systemsRoadmapSeeder?.let { seeder ->
                val res = seeder.seedRoadmap()
                if (res.isSuccess) {
                    val (g, t) = res.getOrThrow()
                    _seedResult.value = "Seeded $g Goals and $t Tasks successfully!"
                } else {
                    _seedResult.value = "Failed to seed: ${res.exceptionOrNull()?.message}"
                }
            } ?: run {
                _seedResult.value = "Seeder service not injected."
            }
        }
    }

    fun clearSeedResult() {
        _seedResult.value = null
    }
}
