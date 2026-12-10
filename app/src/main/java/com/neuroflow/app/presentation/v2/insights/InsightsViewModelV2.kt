package com.neuroflow.app.presentation.v2.insights

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.WorkManager
import com.neuroflow.app.data.local.UserPreferences
import com.neuroflow.app.data.local.UserPreferencesDataStore
import com.neuroflow.app.data.local.entity.AppCategoryRuleEntity
import com.neuroflow.app.data.local.entity.DailyAppUsageSnapshotEntity
import com.neuroflow.app.data.local.entity.TaskEntity
import com.neuroflow.app.data.local.entity.TimeActivityLogEntity
import com.neuroflow.app.data.local.entity.resolveScheduledEpochMillis
import com.neuroflow.app.data.repository.GoalRepository
import com.neuroflow.app.data.repository.SessionRepository
import com.neuroflow.app.data.repository.TaskRepository
import com.neuroflow.app.data.repository.TimeActivityLogRepository
import com.neuroflow.app.data.repository.UlyssesContractRepository
import com.neuroflow.app.data.sleep.SleepTelemetryRepository
import com.neuroflow.app.data.usage.DailyAppUsageSyncService
import com.neuroflow.app.domain.assistant.SmartAssistantBriefEngine
import com.neuroflow.app.domain.assistant.SmartAssistantBriefModel
import com.neuroflow.app.domain.engine.AnalyticsEngine
import com.neuroflow.app.domain.model.EnergyLevel
import com.neuroflow.app.domain.model.EnergyUiModel
import com.neuroflow.app.domain.model.FatigueZone
import com.neuroflow.app.domain.model.computeEnergyUiState
import com.neuroflow.app.domain.scheduler.BehavioralInsightsEngine
import com.neuroflow.app.domain.service.ChronotypeProfile
import com.neuroflow.app.domain.service.CircadianEnergyService
import com.neuroflow.app.domain.service.DefaultCircadianEnergyService
import com.neuroflow.app.domain.timeusage.DefaultTimeUsageLedgerService
import com.neuroflow.app.domain.timeusage.PendingProtectedSlotItem
import com.neuroflow.app.domain.timeusage.SavedTimeBlockRequest
import com.neuroflow.app.domain.timeusage.SmartGapGuess
import com.neuroflow.app.domain.timeusage.TimeBlockPersistenceCoordinator
import com.neuroflow.app.domain.timeusage.TimeBucket
import com.neuroflow.app.domain.timeusage.TimeRangePreset
import com.neuroflow.app.domain.timeusage.TimeRangeSelection
import com.neuroflow.app.domain.timeusage.TimeUsageIntelligenceEngine
import com.neuroflow.app.domain.timeusage.TimeUsageLedgerService
import com.neuroflow.app.domain.timeusage.TimeUsageReport
import com.neuroflow.app.domain.timeusage.formatDurationBrief
import com.neuroflow.app.presentation.v2.focus.service.FocusService
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.util.Calendar
import javax.inject.Inject

data class InsightsMetricsUiModel(
    val velocity7d: Int = 0,
    val velocity30d: Int = 0,
    val focusHours7d: Float = 0f,
    val focusHours30d: Float = 0f,
    val weightedSmape: Float = 0f,
    val smapeGrade: String = "Calibrating",
    val hourlyDensity: List<Float> = emptyList()
)

data class InsightsUiStateV2(
    val energyUi: EnergyUiModel? = null,
    val analyticsSummary: AnalyticsEngine.AnalyticsSummary? = null,
    val planningCalibrationFactor: Float = 1.0f,
    val preferences: UserPreferences = UserPreferences(),
    val circadianAlignmentRate: Int = 85,
    val interruptionPauseResumeCount: Int = 0,
    val interruptionAppSwitchCount: Int = 0,
    val interruptionBurstCount: Int = 0,
    val focusEfficiencyPercent: Int = 92,
    val dailyStreak: Int = 0,
    val frogsEatenCount: Int = 0,
    val totalFocusMinutesToday: Int = 0,
    val totalFocusMinutesWeek: Int = 0,
    val totalTasksCompletedToday: Int = 0,
    val activeContractsCount: Int = 0,
    val neuroscienceInterventions: List<String> = emptyList(),
    val plainEnglishTakeaways: List<String> = emptyList(),
    val plainEnglishEstimationNote: String = "",
    val assistantBrief: SmartAssistantBriefModel = SmartAssistantBriefModel(),
    val selectedRange: TimeRangeSelection = TimeRangeSelection(),
    val timeUsageReport: TimeUsageReport = TimeUsageReport(),
    val hourlyEpochDay: Long? = null,
    val hourlyDayReport: TimeUsageReport? = null,
    val allTasks: List<TaskEntity> = emptyList(),
    val appUsageSnapshots: List<DailyAppUsageSnapshotEntity> = emptyList(),
    val appCategoryRules: List<AppCategoryRuleEntity> = emptyList(),
    val recentActivityLogs: List<TimeActivityLogEntity> = emptyList(),
    val coachingActions: List<com.neuroflow.app.domain.flow.CoachingAction> = emptyList(),
    val feedbackMessage: String? = null,
    val isLoading: Boolean = true
)

@HiltViewModel
class InsightsViewModelV2 @Inject constructor(
    val taskRepository: TaskRepository,
    private val sessionRepository: SessionRepository,
    private val preferencesDataStore: UserPreferencesDataStore,
    val contractRepository: UlyssesContractRepository,
    val workManager: WorkManager? = null,
    private val circadianEnergyService: CircadianEnergyService = DefaultCircadianEnergyService(),
    private val sleepTelemetryRepository: SleepTelemetryRepository? = null,
    private val geminiAiOnlineService: com.neuroflow.app.domain.service.GeminiAiOnlineService = com.neuroflow.app.domain.service.DefaultGeminiAiOnlineService(),
    private val clockTicker: com.neuroflow.app.domain.time.ClockTicker? = null,
    private val goalRepository: GoalRepository? = null,
    private val timeActivityLogRepository: TimeActivityLogRepository? = null,
    private val timeUsageLedgerService: TimeUsageLedgerService = DefaultTimeUsageLedgerService(),
    private val dailyAppUsageSyncService: DailyAppUsageSyncService? = null,
    private val timeBlockPersistenceCoordinator: TimeBlockPersistenceCoordinator? = null,
    private val flowPresetRepository: com.neuroflow.app.domain.flow.FlowPresetRepository? = null
) : ViewModel() {

    private val _isCalibratingCoach = MutableStateFlow(false)
    val isCalibratingCoach: StateFlow<Boolean> = _isCalibratingCoach.asStateFlow()

    private val _selectedRange = MutableStateFlow(TimeRangeSelection())
    val selectedRange: StateFlow<TimeRangeSelection> = _selectedRange.asStateFlow()

    private val _hourlySheetEpochDay = MutableStateFlow<Long?>(null)
    private val _feedbackMessage = MutableStateFlow<String?>(null)

    init {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { timeActivityLogRepository?.backfillLegacyJsonIfNeeded() }
            runCatching { dailyAppUsageSyncService?.syncRecentDays(lookbackDays = 7, forceToday = false) }
        }
    }

    fun refreshUsageIfNeeded(forceToday: Boolean = false) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { dailyAppUsageSyncService?.syncRecentDays(lookbackDays = 7, forceToday = forceToday) }
        }
    }

    fun setRangePreset(preset: TimeRangePreset) {
        _selectedRange.update { current ->
            current.copy(
                preset = preset,
                customEpochDay = if (preset == TimeRangePreset.CUSTOM_DATE) current.customEpochDay else null
            )
        }
    }

    fun selectCustomDate(epochDay: Long) {
        _selectedRange.update {
            it.copy(preset = TimeRangePreset.CUSTOM_DATE, customEpochDay = epochDay)
        }
    }

    fun setPastDaysCount(days: Int) {
        _selectedRange.update {
            it.copy(
                preset = TimeRangePreset.PAST_X_DAYS,
                pastDaysCount = days.coerceIn(2, 365)
            )
        }
    }

    fun openHourlySheet(epochDay: Long? = null) {
        val todayEpoch = java.time.LocalDate.now(ZoneId.systemDefault()).toEpochDay()
        val sel = _selectedRange.value
        val resolved = epochDay ?: when {
            sel.preset == TimeRangePreset.CUSTOM_DATE && sel.customEpochDay != null -> sel.customEpochDay
            else -> todayEpoch
        }
        _hourlySheetEpochDay.value = resolved.coerceAtMost(todayEpoch)
    }

    fun stepHourlySheetDay(deltaDays: Long) {
        val todayEpoch = java.time.LocalDate.now(ZoneId.systemDefault()).toEpochDay()
        val current = _hourlySheetEpochDay.value ?: todayEpoch
        _hourlySheetEpochDay.value = (current + deltaDays).coerceAtMost(todayEpoch)
    }

    fun selectHourlySheetToday() {
        _hourlySheetEpochDay.value = java.time.LocalDate.now(ZoneId.systemDefault()).toEpochDay()
    }

    fun closeHourlySheet() {
        _hourlySheetEpochDay.value = null
    }

    fun confirmProtectedSlot(item: PendingProtectedSlotItem) {
        viewModelScope.launch {
            timeActivityLogRepository?.confirmProtectedSlot(item)
            _feedbackMessage.value = "Logged ${item.slot.label.ifBlank { item.mappedBucket.displayName }} (${formatDurationBrief(item.slot.durationMinutes)})"
        }
    }

    fun skipProtectedSlot(item: PendingProtectedSlotItem) {
        viewModelScope.launch {
            timeActivityLogRepository?.skipProtectedSlot(item)
            _feedbackMessage.value = "Skipped ${item.slot.label.ifBlank { "slot" }} for today"
        }
    }

    fun classifyApp(packageName: String, appLabel: String, bucketCode: String) {
        viewModelScope.launch {
            timeActivityLogRepository?.classifyApp(packageName, appLabel, bucketCode)
            if (bucketCode != "IGNORED") {
                runCatching { dailyAppUsageSyncService?.syncRecentDays(lookbackDays = 7, forceToday = true) }
            }
            val label = when (bucketCode) {
                TimeBucket.DEEP_FOCUS.code -> "Deep Focus"
                TimeBucket.LIFE_ROUTINE.code -> "Life & Routine"
                TimeBucket.WASTED_LEAK.code -> "Wasted / Leak"
                else -> "Ignored"
            }
            _feedbackMessage.value = "$appLabel → $label"
        }
    }

    fun removeAppRule(packageName: String, appLabel: String? = null) {
        viewModelScope.launch {
            timeActivityLogRepository?.removeAppRule(packageName)
            runCatching { dailyAppUsageSyncService?.syncRecentDays(lookbackDays = 7, forceToday = true) }
            val resolvedLabel = appLabel?.takeIf { it.isNotBlank() }
                ?: packageName.substringAfterLast('.').replaceFirstChar { it.uppercase() }
            _feedbackMessage.value = "Removed rule for $resolvedLabel"
        }
    }

    fun quickTagGap(guess: SmartGapGuess) {
        viewModelScope.launch {
            val epochDay = Instant.ofEpochMilli(guess.gapEndMillis).atZone(ZoneId.systemDefault()).toLocalDate().toEpochDay()
            timeActivityLogRepository?.logGapCatchUp(
                epochDay = epochDay,
                gapStartMillis = guess.gapStartMillis,
                gapEndMillis = guess.gapEndMillis,
                bucket = guess.suggestedBucket,
                label = guess.suggestedLabel,
                subtype = guess.suggestedSubtype
            )
            _feedbackMessage.value = "Tagged ${formatDurationBrief(guess.durationMinutes)} as ${guess.suggestedLabel}"
        }
    }

    fun saveTimeBlock(request: SavedTimeBlockRequest) {
        viewModelScope.launch {
            val msg = timeBlockPersistenceCoordinator?.saveTimeBlock(request)
                ?: "Saved ${formatDurationBrief(request.durationMinutes)}"
            _feedbackMessage.value = msg
        }
    }

    fun deleteTimeBlock(editLogId: String?, editSessionId: String?) {
        viewModelScope.launch {
            val msg = timeBlockPersistenceCoordinator?.deleteTimeBlock(editLogId, editSessionId)
                ?: "Time block deleted"
            _feedbackMessage.value = msg
        }
    }

    fun confirmEstimatedSleep(startMillis: Long, endMillis: Long) {
        saveTimeBlock(
            SavedTimeBlockRequest(
                bucket = TimeBucket.SLEEP_RECOVERY,
                subtype = "NIGHT_SLEEP",
                label = "Night Sleep",
                startedAt = startMillis,
                endedAt = endMillis
            )
        )
    }

    fun resetEstimationData() {
        viewModelScope.launch {
            taskRepository.resetEstimationErrors()
            _feedbackMessage.value = "Estimation calibration data reset"
        }
    }

    fun clearFeedbackMessage() {
        _feedbackMessage.value = null
    }

    fun calibrateAiCoach() {
        viewModelScope.launch {
            _isCalibratingCoach.value = true
            try {
                val prefs = preferencesDataStore.preferencesFlow.first()
                val allTasks = taskRepository.getAllTasks()
                val allSessions = sessionRepository.getAllSessions()
                val sleepLogs = sleepTelemetryRepository?.observeAllSleepLogs()?.first().orEmpty()
                val allGoals = goalRepository?.observeAll()?.first().orEmpty()
                val activityLogs = timeActivityLogRepository?.getAllLogs().orEmpty()
                val snapshots = timeActivityLogRepository?.observeAllSnapshots()?.first().orEmpty()
                val rules = timeActivityLogRepository?.observeAllAppRules()?.first().orEmpty()
                val metrics = computeSmapeAndCircadianDensity(allTasks, prefs)

                val report7d = timeUsageLedgerService.computeReport(
                    selection = TimeRangeSelection(TimeRangePreset.SEVEN_DAYS),
                    nowMillis = System.currentTimeMillis(),
                    zoneId = ZoneId.systemDefault(),
                    tasks = allTasks,
                    goals = allGoals,
                    timeSessions = allSessions,
                    sleepLogs = sleepLogs,
                    activityLogs = activityLogs,
                    appUsageSnapshots = snapshots,
                    appCategoryRules = rules,
                    protectedSlots = prefs.protectedTimeSlots,
                    prefs = prefs,
                    weightedSmape = metrics.weightedSmape,
                    smapeGrade = metrics.smapeGrade
                )

                val telemetryJson = org.json.JSONObject().apply {
                    put("completionRatePercent", if (allTasks.isNotEmpty()) (allTasks.count { it.completedAt != null } * 100 / allTasks.size) else 0)
                    put("weightedSmape", metrics.weightedSmape)
                    put("velocity7d", metrics.velocity7d)
                    put("focusHours7d", metrics.focusHours7d)
                    put("circadianPeakStart", prefs.peakEnergyStart)
                    put("circadianPeakEnd", prefs.peakEnergyEnd)
                    put("timeUsage7d", TimeUsageIntelligenceEngine.buildTimeUsage7dJson(report7d))
                }.toString()

                val deletedJson = prefs.recentlyDeletedTasksJson.ifBlank { "[]" }
                val postponedTasks = allTasks.filter { it.postponeCount >= 2 && it.status.name == "ACTIVE" }.take(10)
                val postponedJson = org.json.JSONArray().apply {
                    postponedTasks.forEach { t ->
                        put(org.json.JSONObject().apply {
                            put("title", t.title)
                            put("estimatedMinutes", t.estimatedDurationMinutes)
                            put("category", t.taskType.name)
                            put("postponeCount", t.postponeCount)
                        })
                    }
                }.toString()

                val rejectionsSummary = buildString {
                    append(com.neuroflow.app.domain.scheduler.SchedulingFeedbackStore.formatSummaryForLlm(prefs.schedulingRejectionsJson))
                    val mlSummary = com.neuroflow.app.domain.ml.NextUpMlEngine.formatSummaryForLlm(
                        mlJson = prefs.nextUpMlStateJson,
                        moodJson = prefs.dailyWillpowerMoodJson
                    )
                    if (mlSummary.isNotBlank()) {
                        if (isNotBlank()) append(" | ")
                        append(mlSummary)
                    }
                }

                val result = geminiAiOnlineService.conductWeeklyAuditAndDirective(
                    weeklyTelemetryJson = telemetryJson,
                    recentlyDeletedTasksJson = deletedJson,
                    chronicallyPostponedTasksJson = postponedJson,
                    recentRejectionsJson = rejectionsSummary,
                    apiKey = prefs.geminiApiKey,
                    useAi = prefs.geminiAiEnabled
                )

                preferencesDataStore.updateAdaptiveSystemDirective(
                    directive = result.newSystemDirective,
                    auditJson = result.avoidanceAuditJson
                )
            } catch (e: Exception) {
                android.util.Log.e("InsightsViewModelV2", "Failed to calibrate AI coach", e)
            } finally {
                _isCalibratingCoach.value = false
            }
        }
    }

    private data class TimeUsageSourcesBundle(
        val selection: TimeRangeSelection = TimeRangeSelection(),
        val hourlyEpochDay: Long? = null,
        val activityLogs: List<TimeActivityLogEntity> = emptyList(),
        val snapshots: List<DailyAppUsageSnapshotEntity> = emptyList(),
        val appRules: List<AppCategoryRuleEntity> = emptyList(),
        val feedbackMessage: String? = null
    )

    private val timeUsageSourcesFlow = combine(
        combine(_selectedRange, _hourlySheetEpochDay) { sel, hDay -> sel to hDay },
        (timeActivityLogRepository?.observeAllLogs() ?: flowOf(emptyList())).onEmpty { emit(emptyList()) },
        (timeActivityLogRepository?.observeAllSnapshots() ?: flowOf(emptyList())).onEmpty { emit(emptyList()) },
        (timeActivityLogRepository?.observeAllAppRules() ?: flowOf(emptyList())).onEmpty { emit(emptyList()) },
        _feedbackMessage
    ) { (selection, hDay), logs, snapshots, rules, msg ->
        TimeUsageSourcesBundle(selection, hDay, logs, snapshots, rules, msg)
    }

    val uiState: StateFlow<InsightsUiStateV2> = combine(
        taskRepository.observeAll(),
        sessionRepository.observeAll(),
        preferencesDataStore.preferencesFlow,
        combine(
            contractRepository.observeActive(),
            timeUsageSourcesFlow
        ) { contracts, tu -> contracts to tu },
        combine(
            sleepTelemetryRepository?.observeAllSleepLogs() ?: flowOf(emptyList()),
            goalRepository?.observeAll() ?: flowOf(emptyList()),
            FocusService.activeSession,
            clockTicker?.currentMinuteTick ?: flowOf(0L)
        ) { sleepLogs, allGoals, activeFocus, _ ->
            Triple(sleepLogs, allGoals, activeFocus)
        }
    ) { allTasks, allSessions, prefs, (activeContracts, timeUsageBundle), liveBundle ->
        val (sleepLogs, allGoals, activeFocus) = liveBundle
        val now = System.currentTimeMillis()
        val zoneId = ZoneId.systemDefault()
        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val startOfToday = cal.timeInMillis
        val startOfWeek = startOfToday - 6 * 86400_000L

        val todaySessions = allSessions.filter { it.startedAt >= startOfToday || (it.endedAt != null && it.endedAt!! >= startOfToday) }
        val weekSessions = allSessions.filter { it.startedAt >= startOfWeek }

        fun clampedMinutes(s: com.neuroflow.app.data.local.entity.TimeSessionEntity, windowStart: Long): Double {
            val effStart = maxOf(s.startedAt, windowStart)
            val effEnd = minOf(s.endedAt ?: now, now)
            if (effEnd <= effStart) return 0.0
            val fullDuration = s.trackedMinutes(now)
            val span = maxOf(1L, (s.endedAt ?: now) - s.startedAt)
            val overlap = effEnd - effStart
            return (fullDuration * (overlap.toDouble() / span.toDouble())).coerceAtLeast(0.0)
        }

        val todayFocusMinutes = todaySessions.sumOf { clampedMinutes(it, startOfToday).toInt() }
        val weekFocusMinutes = weekSessions.sumOf { clampedMinutes(it, startOfWeek).toInt() }

        val pauses = todaySessions.sumOf { it.pauseResumeCount }
        val appSwitches = todaySessions.sumOf { it.appSwitchCount }
        val bursts = todaySessions.sumOf { it.interruptionBurstCount }

        val completedToday = allTasks.filter {
            it.completedAt != null && it.completedAt >= startOfToday
        }
        val frogsToday = completedToday.count { it.isFrog }

        // Circadian alignment: % of high energy tasks executed or completed during peak window
        val peakStart = (if (prefs.effectivePeakStart in 0..23) prefs.effectivePeakStart else prefs.peakEnergyStart).coerceIn(0, 23)
        val peakEnd = (if (prefs.effectivePeakEnd in 0..23) prefs.effectivePeakEnd else prefs.peakEnergyEnd).coerceIn(0, 23)
        val highEnergyTasks = allTasks.filter { it.energyLevel == EnergyLevel.HIGH }
        val evaluatedTasks = highEnergyTasks.filter {
            (it.scheduledTime != null && it.resolveScheduledEpochMillis() != null) || it.completedAt != null
        }
        val alignedHighEnergy = evaluatedTasks.count { task ->
            val timestamp = if (task.completedAt != null) {
                task.completedAt
            } else if (task.scheduledTime != null) {
                task.resolveScheduledEpochMillis()
            } else null
            val taskHour = timestamp?.let {
                Instant.ofEpochMilli(it).atZone(zoneId).hour
            }
            when {
                taskHour == null -> false
                peakStart <= peakEnd -> taskHour in peakStart until peakEnd
                else -> taskHour >= peakStart || taskHour < peakEnd
            }
        }
        val alignmentRate = if (evaluatedTasks.isNotEmpty()) {
            ((alignedHighEnergy.toFloat() / evaluatedTasks.size) * 100).toInt().coerceIn(0, 100)
        } else 85

        val totalMinutes = todaySessions.sumOf { clampedMinutes(it, startOfToday) }
        val penaltyMinutes = (pauses * 0.5 + appSwitches * 0.75)
        val efficiency = if (totalMinutes > 0.0) {
            (((totalMinutes - penaltyMinutes).coerceAtLeast(0.0) / totalMinutes) * 100).toInt().coerceIn(30, 99)
        } else 95

        val (circadianSnapshot, energyUi) = computeEnergyUiState(
            circadianEnergyService = circadianEnergyService,
            sleepTelemetryRepository = sleepTelemetryRepository,
            prefs = prefs,
            sleepLogs = sleepLogs,
            nowMillis = now
        )

        val todayLocalDate = Instant.ofEpochMilli(now).atZone(zoneId).toLocalDate()
        val latestSleep = sleepLogs
            .filter { it.endAt <= now + 3_600_000L && it.durationMinutes in 60..960 }
            .maxByOrNull { it.endAt }
        val wakeTimeForTimeline = latestSleep?.endAt?.takeIf { it >= startOfToday - 4 * 3_600_000L }
            ?: todayLocalDate.atTime(prefs.wakeUpHour.coerceIn(0, 23), 0).atZone(zoneId).toInstant().toEpochMilli()
        val sleepDurForTimeline = latestSleep?.durationMinutes ?: 450
        val dayTimeline = runCatching {
            circadianEnergyService.projectDayTimeline(
                dayStartMillis = startOfToday,
                wakeTimeMillis = wakeTimeForTimeline,
                lastSleepDurationMinutes = sleepDurForTimeline,
                stepMinutes = 30,
                zoneId = zoneId,
                chronotype = ChronotypeProfile.fromString(prefs.manualChronotype?.takeIf { it.isNotBlank() } ?: prefs.quizChronotype),
                stimulantDoses = com.neuroflow.app.data.local.parseStimulantLogs(prefs.stimulantLogsJson)
            )
        }.getOrElse { emptyList() }

        val assistantBrief = SmartAssistantBriefEngine.buildBrief(
            nowMillis = now,
            zoneId = zoneId,
            prefs = prefs,
            snapshot = circadianSnapshot,
            energyUi = energyUi,
            dayTimeline = dayTimeline,
            allTasks = allTasks,
            allGoals = allGoals,
            allSessions = allSessions,
            sleepLogs = sleepLogs,
            activeFocusTitle = activeFocus?.taskTitle,
            activeFocusRemainingMinutes = activeFocus?.let { ((it.remainingSeconds + 59L) / 60L).toInt() },
            activeFocusPaused = activeFocus?.isPaused == true,
            todayFocusMinutes = todayFocusMinutes,
            appSwitchesToday = appSwitches
        )

        val analyticsSummary = AnalyticsEngine.buildSummary(
            allTasks = allTasks,
            allSessions = allSessions,
            prefs = prefs
        )
        val planningCalibrationFactor = AnalyticsEngine.PlanningCalibration.from(allTasks).globalFactor
        val weightedSmape = AnalyticsEngine.computeWeightedSmape(allTasks)
        val smapeGrade = AnalyticsEngine.mapeGrade(weightedSmape)

        val timeUsageReport = timeUsageLedgerService.computeReport(
            selection = timeUsageBundle.selection,
            nowMillis = now,
            zoneId = zoneId,
            tasks = allTasks,
            goals = allGoals,
            timeSessions = allSessions,
            sleepLogs = sleepLogs,
            activityLogs = timeUsageBundle.activityLogs,
            appUsageSnapshots = timeUsageBundle.snapshots,
            appCategoryRules = timeUsageBundle.appRules,
            protectedSlots = prefs.protectedTimeSlots,
            prefs = prefs,
            activeFocusSession = activeFocus,
            weightedSmape = weightedSmape,
            smapeGrade = smapeGrade,
            planningCalibrationFactor = planningCalibrationFactor
        )

        val todayEpoch = Instant.ofEpochMilli(now).atZone(zoneId).toLocalDate().toEpochDay()
        val hourlyEpoch = timeUsageBundle.hourlyEpochDay?.coerceAtMost(todayEpoch)
        val hourlyDayReport = if (hourlyEpoch != null) {
            val matchesMainReport =
                (hourlyEpoch == todayEpoch && timeUsageBundle.selection.preset == TimeRangePreset.TODAY) ||
                    (timeUsageBundle.selection.preset == TimeRangePreset.CUSTOM_DATE &&
                        timeUsageBundle.selection.customEpochDay == hourlyEpoch)
            if (matchesMainReport) {
                timeUsageReport
            } else {
                val hourlySelection = if (hourlyEpoch == todayEpoch) {
                    TimeRangeSelection(TimeRangePreset.TODAY)
                } else {
                    TimeRangeSelection(TimeRangePreset.CUSTOM_DATE, customEpochDay = hourlyEpoch)
                }
                timeUsageLedgerService.computeReport(
                    selection = hourlySelection,
                    nowMillis = now,
                    zoneId = zoneId,
                    tasks = allTasks,
                    goals = allGoals,
                    timeSessions = allSessions,
                    sleepLogs = sleepLogs,
                    activityLogs = timeUsageBundle.activityLogs,
                    appUsageSnapshots = timeUsageBundle.snapshots,
                    appCategoryRules = timeUsageBundle.appRules,
                    protectedSlots = prefs.protectedTimeSlots,
                    prefs = prefs,
                    activeFocusSession = activeFocus,
                    weightedSmape = weightedSmape,
                    smapeGrade = smapeGrade,
                    planningCalibrationFactor = planningCalibrationFactor
                )
            }
        } else {
            null
        }

        val interventions = mutableListOf<String>()
        val pressure = energyUi.sleepPressurePoints
        val zone = energyUi.fatigueZone

        when (zone) {
            FatigueZone.CRITICAL, FatigueZone.HIGH -> {
                interventions.add("Process S Sleep Pressure is high ($pressure pts). Prioritize sleep or a 20m recovery break.")
            }
            FatigueZone.MODERATE -> {
                interventions.add("Moderate cognitive fatigue detected. Shift to structured low-effort tasks or take a 10m walk.")
            }
            FatigueZone.RESTED -> {
                interventions.add("High neurochemical capacity available. Ideal window for deep focus and Frogs.")
            }
        }
        if (appSwitches > 5) {
            interventions.add("Context-switching penalty: $appSwitches app switches today.")
        }
        if (frogsToday > 0) {
            interventions.add("Frogs conquered today: $frogsToday.")
        }

        fun formatHour12(hour: Int): String {
            val h = hour.coerceIn(0, 23)
            val amPm = if (h < 12) "AM" else "PM"
            val h12 = when {
                h == 0 -> 12
                h > 12 -> h - 12
                else -> h
            }
            return "$h12 $amPm"
        }

        val takeaways = mutableListOf<String>()
        val directive = prefs.adaptiveSystemDirective.trim()
        if (directive.isNotBlank()) {
            takeaways.add(directive)
        } else {
            takeaways.add(
                "Your strongest focus window is ${formatHour12(peakStart)}–${formatHour12(peakEnd)}. Save demanding work for then."
            )
        }
        when (zone) {
            FatigueZone.CRITICAL, FatigueZone.HIGH -> {
                takeaways.add("Energy is running low right now — switch to quick Easy Wins or take a 15-minute recharge break.")
            }
            FatigueZone.MODERATE -> {
                takeaways.add("Steady energy right now — ideal for medium-focus tasks, follow-ups, or clearing small blockers.")
            }
            FatigueZone.RESTED -> {
                takeaways.add("You're in a high-clarity zone — a great moment to knock out your most important task.")
            }
        }
        if (frogsToday > 0) {
            takeaways.add("Nice momentum: you finished $frogsToday top-priority Frog${if (frogsToday == 1) "" else "s"} today.")
        } else if (appSwitches > 5) {
            takeaways.add("Lots of app switching today ($appSwitches switches) — try a short 15-minute distraction-free sprint.")
        }

        val estimationNote = when {
            planningCalibrationFactor >= 1.12f -> {
                val extraPct = ((planningCalibrationFactor - 1f) * 100f).toInt().coerceIn(10, 120)
                "Your tasks usually take ~$extraPct% longer than planned — Smart Plan adds buffer automatically."
            }
            planningCalibrationFactor <= 0.88f -> {
                "You usually finish faster than your estimates — you have healthy breathing room built in."
            }
            else -> {
                "Your time estimates are well-calibrated with how long tasks actually take."
            }
        }

        val activeTasksOnly = allTasks.filter {
            it.status == com.neuroflow.app.domain.model.TaskStatus.ACTIVE && it.isSchedulableUserTask()
        }
        val completedTasksOnly = allTasks.filter {
            it.status == com.neuroflow.app.domain.model.TaskStatus.COMPLETED
        }
        val burnoutRisk = com.neuroflow.app.domain.assistant.BurnoutGuardEngine.evaluateBurnoutRisk(
            prefs = prefs,
            sessions = allSessions,
            completedTasks = completedTasksOnly,
            activeTasks = activeTasksOnly,
            snapshot = circadianSnapshot,
            nowMillis = now,
            zoneId = zoneId
        )
        val coachingActions = com.neuroflow.app.domain.flow.CoachingActionResolver.resolveActions(
            prefs = prefs,
            snapshot = circadianSnapshot,
            burnoutRisk = burnoutRisk,
            activeTasks = activeTasksOnly,
            nowMillis = now,
            zoneId = zoneId
        )

        InsightsUiStateV2(
            energyUi = energyUi,
            analyticsSummary = analyticsSummary,
            planningCalibrationFactor = planningCalibrationFactor,
            preferences = prefs,
            circadianAlignmentRate = alignmentRate,
            interruptionPauseResumeCount = pauses,
            interruptionAppSwitchCount = appSwitches,
            interruptionBurstCount = bursts,
            focusEfficiencyPercent = efficiency,
            dailyStreak = prefs.dailyStreak,
            frogsEatenCount = frogsToday,
            totalFocusMinutesToday = todayFocusMinutes,
            totalFocusMinutesWeek = weekFocusMinutes,
            totalTasksCompletedToday = completedToday.size,
            activeContractsCount = activeContracts.size,
            neuroscienceInterventions = interventions,
            plainEnglishTakeaways = takeaways.take(3),
            plainEnglishEstimationNote = estimationNote,
            assistantBrief = assistantBrief,
            selectedRange = timeUsageBundle.selection,
            timeUsageReport = timeUsageReport,
            hourlyEpochDay = hourlyEpoch,
            hourlyDayReport = hourlyDayReport,
            allTasks = allTasks,
            appUsageSnapshots = timeUsageBundle.snapshots,
            appCategoryRules = timeUsageBundle.appRules,
            recentActivityLogs = timeUsageBundle.activityLogs,
            coachingActions = coachingActions,
            feedbackMessage = timeUsageBundle.feedbackMessage,
            isLoading = false
        )
    }
        .flowOn(Dispatchers.Default)
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            InsightsUiStateV2()
        )

    val insightsMetricsFlow: StateFlow<InsightsMetricsUiModel> = combine(
        taskRepository.observeAll(),
        preferencesDataStore.preferencesFlow.distinctUntilChanged { old, new ->
            old.peakEnergyStart == new.peakEnergyStart &&
                old.peakEnergyEnd == new.peakEnergyEnd
        }
    ) { allTasks, prefs ->
        computeSmapeAndCircadianDensity(allTasks, prefs)
    }
        .flowOn(Dispatchers.Default)
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            InsightsMetricsUiModel()
        )

    fun computeSmapeAndCircadianDensity(
        allTasks: List<TaskEntity>,
        prefs: UserPreferences,
        now: Long = System.currentTimeMillis()
    ): InsightsMetricsUiModel {
        val sevenDaysAgo = now - 7L * 86400_000L
        val thirtyDaysAgo = now - 30L * 86400_000L

        val completed7d = allTasks.filter { it.completedAt != null && it.completedAt >= sevenDaysAgo }
        val completed30d = allTasks.filter { it.completedAt != null && it.completedAt >= thirtyDaysAgo }

        val velocity7d = completed7d.size
        val velocity30d = completed30d.size
        val focusHours7d = completed7d.sumOf { (it.actualDurationMinutes ?: it.totalTimeTrackedMinutes).toDouble() }.toFloat() / 60f
        val focusHours30d = completed30d.sumOf { (it.actualDurationMinutes ?: it.totalTimeTrackedMinutes).toDouble() }.toFloat() / 60f

        val weightedSmape = AnalyticsEngine.computeWeightedSmape(allTasks)
        val smapeGrade = AnalyticsEngine.mapeGrade(weightedSmape)

        val map = mutableMapOf<Int, Int>()
        allTasks.forEach { task ->
            val hour = when {
                task.completedAt != null -> {
                    Calendar.getInstance().apply { timeInMillis = task.completedAt }.get(Calendar.HOUR_OF_DAY)
                }
                task.scheduledTime != null -> {
                    val epoch = task.resolveScheduledEpochMillis()
                    epoch?.let {
                        Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).hour
                    } ?: ((task.scheduledTime / 3600_000L) % 24).toInt()
                }
                else -> {
                    Calendar.getInstance().apply { timeInMillis = task.updatedAt }.get(Calendar.HOUR_OF_DAY)
                }
            }
            val mins = (task.actualDurationMinutes ?: task.totalTimeTrackedMinutes).toInt()
            if (mins > 0) {
                map[hour] = (map[hour] ?: 0) + mins
            }
        }
        if (map.isEmpty()) {
            val pStart = prefs.peakEnergyStart.coerceIn(0, 23)
            val pEnd = prefs.peakEnergyEnd.coerceIn(0, 23)
            if (pStart <= pEnd) {
                for (h in pStart until pEnd) {
                    map[h] = 45
                }
            } else {
                for (h in pStart..23) map[h] = 45
                for (h in 0 until pEnd) map[h] = 45
            }
        }
        val hourlyDensity = BehavioralInsightsEngine.calculateHourlyCircadianDensity(map)

        return InsightsMetricsUiModel(
            velocity7d = velocity7d,
            velocity30d = velocity30d,
            focusHours7d = focusHours7d,
            focusHours30d = focusHours30d,
            weightedSmape = weightedSmape,
            smapeGrade = smapeGrade,
            hourlyDensity = hourlyDensity
        )
    }

    fun dismissByokBanner() {
        viewModelScope.launch {
            preferencesDataStore.dismissByokBanner()
        }
    }

    fun executeCoachingAction(
        action: com.neuroflow.app.domain.flow.CoachingAction,
        onStartDoorway: (String) -> Unit,
        onOpenCalculators: () -> Unit
    ) {
        when (action.type) {
            com.neuroflow.app.domain.flow.CoachingActionType.SWITCH_PRESET -> {
                val targetId = action.targetPresetId ?: return
                viewModelScope.launch {
                    val applied = flowPresetRepository?.applyPreset(targetId)
                    _feedbackMessage.value = if (applied != null) {
                        "Switched to ${applied.name}"
                    } else {
                        "Updated rhythm preset"
                    }
                }
            }
            com.neuroflow.app.domain.flow.CoachingActionType.START_TWO_MIN_DOORWAY -> {
                val targetId = action.targetTaskId ?: TaskEntity.TASK_UNTRACKED_FOCUS
                onStartDoorway(targetId)
            }
            com.neuroflow.app.domain.flow.CoachingActionType.APPLY_BURNOUT_SHIELD,
            com.neuroflow.app.domain.flow.CoachingActionType.ADD_PROTECTED_RESET -> {
                viewModelScope.launch {
                    val now = System.currentTimeMillis()
                    val zone = ZoneId.systemDefault()
                    val zdt = Instant.ofEpochMilli(now).atZone(zone)
                    val startMin = ((zdt.hour * 60 + zdt.minute + 10) / 5 * 5).coerceIn(0, 1420)
                    val dayStart = zdt.toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()
                    val existing = preferencesDataStore.preferencesFlow.first().protectedTimeSlots.toMutableList()
                    existing.add(
                        com.neuroflow.app.domain.model.ProtectedTimeSlot(
                            id = "pts_vault_reset_$now",
                            label = if (action.type == com.neuroflow.app.domain.flow.CoachingActionType.APPLY_BURNOUT_SHIELD) {
                                "Burnout Recovery Shield"
                            } else {
                                "Protected Reset"
                            },
                            startMinuteOfDay = startMin,
                            durationMinutes = action.resetMinutes.coerceIn(10, 45),
                            recurrence = com.neuroflow.app.domain.model.PtsRecurrence.SPECIFIC_DATE,
                            category = com.neuroflow.app.domain.model.PtsCategory.BREAK,
                            isEnabled = true,
                            dateMillis = dayStart
                        )
                    )
                    preferencesDataStore.updateProtectedTimeSlots(existing)
                    preferencesDataStore.markFirstWinCompleted()
                    _feedbackMessage.value = "Protected ${action.resetMinutes}m recovery block added for today"
                }
            }
            com.neuroflow.app.domain.flow.CoachingActionType.DEFER_HEAVY_AFTERNOON_TASKS -> {
                viewModelScope.launch {
                    val now = System.currentTimeMillis()
                    val tomorrow = com.neuroflow.app.data.local.entity.startOfNextLocalDay(
                        com.neuroflow.app.data.local.entity.startOfLocalDay(now)
                    )
                    val heavy = uiState.value.allTasks.filter {
                        it.status == com.neuroflow.app.domain.model.TaskStatus.ACTIVE &&
                            it.isSchedulableUserTask() &&
                            !it.isFrog &&
                            (it.energyLevel == EnergyLevel.HIGH ||
                                com.neuroflow.app.domain.scheduler.TaskBlockPlan.plannedMinutes(it) >= 45)
                    }.take(3)
                    heavy.forEach { task ->
                        taskRepository.update(
                            task.copy(scheduledDate = tomorrow, scheduledTime = null, updatedAt = now)
                        )
                    }
                    _feedbackMessage.value = if (heavy.isNotEmpty()) {
                        "Deferred ${heavy.size} heavy task(s) to tomorrow's peak"
                    } else {
                        "No heavy tasks needed deferral"
                    }
                }
            }
            com.neuroflow.app.domain.flow.CoachingActionType.OPEN_CALCULATORS -> {
                onOpenCalculators()
            }
        }
    }
}
