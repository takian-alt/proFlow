package com.neuroflow.app.presentation.v2.flow

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.neuroflow.app.data.calendar.CalendarSyncRepository
import com.neuroflow.app.data.local.UserPreferences
import com.neuroflow.app.data.local.UserPreferencesDataStore
import com.neuroflow.app.data.local.entity.EventReminderEntity
import com.neuroflow.app.data.local.entity.GoalEntity
import com.neuroflow.app.data.local.entity.NoteEntity
import com.neuroflow.app.data.local.entity.TaskEntity
import com.neuroflow.app.data.local.entity.TaskMicroStepEntity
import com.neuroflow.app.data.local.entity.TimeSessionEntity
import com.neuroflow.app.data.local.entity.buildNormalizedScheduleTimestamps
import com.neuroflow.app.data.local.entity.effectiveScheduledDateMillis
import com.neuroflow.app.data.local.entity.resolveDeadlineEpochMillis
import com.neuroflow.app.data.local.entity.resolveScheduledEpochMillis
import com.neuroflow.app.data.local.entity.startOfLocalDay
import com.neuroflow.app.data.local.entity.startOfPreviousLocalDay
import com.neuroflow.app.data.local.parseStimulantLogs
import com.neuroflow.app.data.local.PhysiologicalEventType
import com.neuroflow.app.data.local.parsePhysiologicalLogs
import com.neuroflow.app.domain.engine.AutonomyNudgeEngine
import com.neuroflow.app.domain.inference.TaskInferenceEngine
import com.neuroflow.app.domain.service.CognitiveBlockCategory
import java.time.Instant
import com.neuroflow.app.data.repository.EventReminderRepository
import com.neuroflow.app.data.repository.GoalRepository
import com.neuroflow.app.data.repository.NoteRepository
import com.neuroflow.app.data.repository.SessionRepository
import com.neuroflow.app.data.repository.TaskRepository
import com.neuroflow.app.domain.assistant.EveningShutdownPlanner
import com.neuroflow.app.domain.assistant.EveningShutdownSummary
import com.neuroflow.app.data.sleep.SleepTelemetryRepository
import com.neuroflow.app.domain.repository.EnergyMetricsRepository
import com.neuroflow.app.domain.model.EnergyLevel
import com.neuroflow.app.domain.model.EnergyUiModel
import com.neuroflow.app.domain.model.CircadianEnergySummary
import com.neuroflow.app.domain.model.buildCircadianEnergySummary
import com.neuroflow.app.domain.model.Priority
import com.neuroflow.app.domain.model.Quadrant
import com.neuroflow.app.domain.model.StepByStepPlanCodec
import com.neuroflow.app.domain.model.StepByStepPlanStep
import com.neuroflow.app.domain.model.TaskStatus
import com.neuroflow.app.domain.model.TaskTimeWindow
import com.neuroflow.app.domain.model.TaskType
import com.neuroflow.app.domain.ml.MlTaskEvaluation
import com.neuroflow.app.domain.ml.NextUpMlEngine
import com.neuroflow.app.domain.ml.PositiveFeedbackSignal
import com.neuroflow.app.domain.ml.PsychologicalState
import com.neuroflow.app.domain.ml.SkipReason
import com.neuroflow.app.domain.ml.WillpowerMood
import com.neuroflow.app.domain.scheduler.DailyBlueprint
import com.neuroflow.app.domain.scheduler.DailyBlueprintOrchestrator
import com.neuroflow.app.domain.scheduler.DependencyGraphResolver
import com.neuroflow.app.domain.scheduler.determineCategory
import com.neuroflow.app.domain.scheduler.isPersonalTask
import com.neuroflow.app.domain.model.buildBehavioralObservations
import com.neuroflow.app.domain.model.buildDailyCognitiveBlocks
import com.neuroflow.app.domain.model.computeEnergyUiState
import com.neuroflow.app.domain.model.computeRollingDailySleepAverage
import com.neuroflow.app.domain.model.extractStimulantDosesFromSlots
import com.neuroflow.app.domain.service.AdaptiveCircadianLearner
import com.neuroflow.app.domain.service.BehavioralSupportService
import com.neuroflow.app.domain.service.ChronotypeProfile
import com.neuroflow.app.domain.service.CircadianEnergyService
import com.neuroflow.app.domain.service.GeminiAiOnlineService
import com.neuroflow.app.domain.service.QuickNoteSynthesis
import dagger.hilt.android.qualifiers.ApplicationContext
import com.neuroflow.app.domain.service.CircadianSnapshot
import com.neuroflow.app.domain.service.CognitiveBlockWindow
import com.neuroflow.app.domain.service.DailyCircadianSummary
import com.neuroflow.app.domain.service.DaytimeNapBout
import com.neuroflow.app.domain.service.DefaultBehavioralSupportService
import com.neuroflow.app.domain.service.DefaultCircadianEnergyService
import com.neuroflow.app.domain.service.DefaultTaskSchedulerService
import com.neuroflow.app.domain.service.EnergyDemand
import com.neuroflow.app.domain.service.FatigueScoreEvaluator
import com.neuroflow.app.domain.service.PharmacokineticStimulantCalculator
import com.neuroflow.app.domain.service.SchedulableTask
import com.neuroflow.app.domain.service.SocialJetlagCalculator
import com.neuroflow.app.domain.service.StimulantDoseBout
import com.neuroflow.app.domain.service.StimulantType
import com.neuroflow.app.domain.service.TaskCategory
import com.neuroflow.app.domain.service.TaskFatigueScoreUi
import com.neuroflow.app.domain.service.TaskSchedulerService
import com.neuroflow.app.domain.service.TaskScoreBreakdown
import com.neuroflow.app.domain.service.TimeSlotWindow
import com.neuroflow.app.domain.service.computeLatestSafeStimulantCutoffMinute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onEmpty
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.Calendar
import java.util.Locale
import javax.inject.Inject
import kotlin.math.roundToInt
import com.neuroflow.app.domain.model.ProtectedTimeSlot
import com.neuroflow.app.domain.model.PtsCategory
import com.neuroflow.app.domain.service.SimulationOutcome
import java.time.LocalTime
import java.time.ZoneId

enum class SimulationLeverType {
    NAP,
    CAFFEINE,
    WALK,
    BEDTIME
}

enum class FlowGroupingMode {
    PRIORITY_SCORE,
    ENERGY_DEMAND
}

data class SimulationState(
    val isActive: Boolean = false,
    val simulatedNaps: List<DaytimeNapBout> = emptyList(),
    val simulatedStimulants: List<StimulantDoseBout> = emptyList(),
    val simulatedImpulses: List<CognitiveBlockWindow> = emptyList(),
    val simulatedBedtimeDeltaMinutes: Int = 0,
    val outcome: SimulationOutcome? = null
)

data class FlowUiStateV2(
    val activeTasks: List<TaskEntity> = emptyList(),
    val filteredTasks: List<TaskEntity> = emptyList(),
    val completedTasks: List<TaskEntity> = emptyList(),
    val energyUi: EnergyUiModel? = null,
    val circadianSummary: DailyCircadianSummary? = null,
    val circadianEnergySummary: CircadianEnergySummary? = null,
    val dayTimeline: List<CircadianSnapshot> = emptyList(),
    val energyTimeline: List<CircadianSnapshot> = emptyList(),
    val dailyCognitiveBlocks: List<CognitiveBlockWindow> = emptyList(),
    val daytimeNaps: List<DaytimeNapBout> = emptyList(),
    val isFallbackSleep: Boolean = false,
    val learnedSampleCount: Double = 0.0,
    val recommendedTask: TaskEntity? = null,
    val preferences: UserPreferences = UserPreferences(),
    val isLoading: Boolean = false,
    val overdueTasksCount: Int = 0,
    val showZeroGuiltPrompt: Boolean = false,
    val zeroGuiltDismissed: Boolean = false,
    val selectedTag: String? = null,
    val availableTags: List<String> = listOf("All", "#deepwork", "#offline", "#admin", "#quickwin"),
    val isEveningShutdownTime: Boolean = false,
    val eveningShutdownDismissed: Boolean = false,
    val isShutdownCompletedForCycle: Boolean = false,
    val lastCompletedTask: TaskEntity? = null,
    val lastDeferredTask: Pair<TaskEntity, Long>? = null,
    val lastActionMessage: String? = null,
    val stimulantDoses: List<StimulantDoseBout> = emptyList(),
    val isCrashWindow: Boolean = false,
    val activePlasmaMg: Double = 0.0,
    val socialJetlagLagHours: Double = 0.0,
    val predictedSwsSuppressionPercent: Int = 0,
    val latestSafeStimulantCutoffFormatted: String = "16:11",
    val dailyBlueprint: DailyBlueprint? = null,
    val isBlueprintLoading: Boolean = false,
    val blueprintIncludedTaskIds: Set<String> = emptySet(),
    val simulationState: SimulationState = SimulationState(),
    val normalizedSleepDurationMinutes: Int = 480,
    val fatigueScoresByTaskId: Map<String, TaskFatigueScoreUi> = emptyMap(),
    val groupingMode: FlowGroupingMode = FlowGroupingMode.PRIORITY_SCORE,
    val priorityScoresByTaskId: Map<String, Int> = emptyMap(),
    val scoreBreakdownsByTaskId: Map<String, TaskScoreBreakdown> = emptyMap(),
    val totalReadyTaskCount: Int = 0,
    val activeGoals: List<GoalEntity> = emptyList(),
    val isOvertimeActive: Boolean = false,
    val dailyTargetReached: Boolean = false,
    val hasUrgentTonightTask: Boolean = false,
    val hasUrgentTomorrowMorningTask: Boolean = false,
    val burnoutRiskState: com.neuroflow.app.domain.assistant.BurnoutRiskState =
        com.neuroflow.app.domain.assistant.BurnoutRiskState(),
    val unboostedDayTimeline: List<CircadianSnapshot> = emptyList(),
    val currentEnergyBoostPoints: Int = 0,
    val energyBoosterRecommendations: List<com.neuroflow.app.domain.assistant.EnergyBoosterRecommendation> = emptyList(),
    val boosterContextSignals: List<String> = emptyList(),
    val graphBoosterMarkers: List<com.neuroflow.app.domain.assistant.EnergyGraphBoosterMarker> = emptyList(),
    val previewedBoosterId: String? = null,
    val previewedBoosterTimeline: List<CircadianSnapshot>? = null,
    val previewedBoosterSummary: String? = null,
    val energyBoostDeltaBanner: com.neuroflow.app.domain.assistant.EnergyBoostDeltaBanner? = null,
    val physEventCooldownMinutes: Map<PhysiologicalEventType, Int> = emptyMap(),
    val todayPhysiologicalLogs: List<com.neuroflow.app.data.local.PhysiologicalEventLog> = emptyList(),
    val heroSyncStatus: FlowHeroSyncStatus = FlowHeroSyncStatus.UNIFIED_RANK,
    val heroScheduledWindowLabel: String? = null,
    val activeFocusSession: com.neuroflow.app.presentation.v2.focus.service.FocusService.Companion.ActiveFocusSession? = null,
    val mlEvaluationsByTaskId: Map<String, MlTaskEvaluation> = emptyMap(),
    val mlConfidencePercent: Int = 0,
    val mlSignalCount: Int = 0,
    val psychologicalState: PsychologicalState = PsychologicalState(
        effectiveMood = WillpowerMood.STEADY,
        manualMoodToday = null,
        frictionIndex = 0.2,
        isLowMotivationMode = false,
        recentSkipStreak = 0,
        summaryLabel = "Steady rhythm"
    ),
    val lastSkippedTaskUndoAvailable: Boolean = false,
    val activeWorkContext: com.neuroflow.app.domain.ml.WorkContextPreset = com.neuroflow.app.domain.ml.WorkContextPreset.ANYWHERE,
    val hiddenByContextCount: Int = 0,
    val snoozedTasks: List<TaskEntity> = emptyList(),
    val presets: List<com.neuroflow.app.data.local.entity.FlowPresetEntity> =
        com.neuroflow.app.data.local.entity.FlowPresetEntity.builtInSeedPresets(),
    val activePreset: com.neuroflow.app.data.local.entity.FlowPresetEntity =
        com.neuroflow.app.data.local.entity.FlowPresetEntity.builtInSeedPresets()
            .first { it.id == com.neuroflow.app.data.local.entity.FlowPresetEntity.BUILT_IN_BALANCED_HEALTH },
    val isPresetCustomized: Boolean = false,
    val effectiveCaffeineCutoffMinute: Int = 14 * 60,
    val topCoachingAction: com.neuroflow.app.domain.flow.CoachingAction? = null
)

@HiltViewModel
class FlowViewModelV2 @Inject constructor(
    private val taskRepository: TaskRepository,
    private val preferencesDataStore: UserPreferencesDataStore,
    private val noteRepository: NoteRepository? = null,
    private val sessionRepository: SessionRepository? = null,
    private val circadianEnergyService: CircadianEnergyService = DefaultCircadianEnergyService(),
    private val sleepTelemetryRepository: SleepTelemetryRepository? = null,
    private val taskSchedulerService: TaskSchedulerService = DefaultTaskSchedulerService(circadianEnergyService),
    private val behavioralSupportService: BehavioralSupportService = DefaultBehavioralSupportService(),
    @ApplicationContext private val context: Context? = null,
    private val geminiAiOnlineService: GeminiAiOnlineService? = null,
    private val energyMetricsRepository: EnergyMetricsRepository? = null,
    private val calendarSyncRepository: CalendarSyncRepository? = null,
    private val dailyBlueprintOrchestrator: DailyBlueprintOrchestrator? = null,
    private val clockTicker: com.neuroflow.app.domain.time.ClockTicker? = null,
    private val eventReminderRepository: EventReminderRepository? = null,
    private val goalRepository: GoalRepository? = null,
    private val flowPresetRepository: com.neuroflow.app.domain.flow.FlowPresetRepository? = null,
    private val decisionLogStore: com.neuroflow.app.domain.ml.NextUpDecisionLogStore? = null
) : ViewModel() {

    private val _dismissedZeroGuilt = MutableStateFlow(false)
    private val _selectedTag = MutableStateFlow<String?>(null)
    private val _eveningShutdownDismissed = MutableStateFlow(false)
    private val _lastCompletedTask = MutableStateFlow<TaskEntity?>(null)
    private val _lastSpawnedRecurringTaskId = MutableStateFlow<String?>(null)
    private var _lastPreCompleteHabitStreak: Int? = null
    private var _lastPreCompleteHabitDate: Long? = null
    private var _hasLastPreCompleteHabitDate: Boolean = false
    private val _lastDeferredTask = MutableStateFlow<Pair<TaskEntity, Long>?>(null)
    private val _lastActionMessage = MutableStateFlow<String?>(null)
    private val _dailyBlueprint = MutableStateFlow<DailyBlueprint?>(null)
    private val _isBlueprintLoading = MutableStateFlow(false)
    private val _blueprintIncludedTaskIds = MutableStateFlow<Set<String>>(emptySet())
    private val _simulationState = MutableStateFlow(SimulationState())
    private val _groupingMode = MutableStateFlow(FlowGroupingMode.PRIORITY_SCORE)
    private val _previewedBooster = MutableStateFlow<com.neuroflow.app.domain.assistant.EnergyBoosterRecommendation?>(null)
    private val _energyBoostDeltaBanner = MutableStateFlow<com.neuroflow.app.domain.assistant.EnergyBoostDeltaBanner?>(null)
    private data class PendingSkipUndo(
        val task: TaskEntity,
        val preSkipMlJson: String,
        val preSkipSchedulingRejectionsJson: String
    )

    private val _hasPendingSkipUndo = MutableStateFlow(false)
    private var _pendingSkipUndoData: PendingSkipUndo? = null
    private var _lastPreCompleteMlJson: String? = null
    private var _lastPreCompleteSchedulingRejectionsJson: String? = null
    private var lastPredictionRecordedAt: Long = 0L

    internal var nowProvider: () -> Long = { System.currentTimeMillis() }
    private val recentBoosterTapMillis = mutableMapOf<String, Long>()

    internal constructor(
        taskRepository: TaskRepository,
        preferencesDataStore: UserPreferencesDataStore,
        noteRepository: NoteRepository? = null,
        sessionRepository: SessionRepository? = null,
        circadianEnergyService: CircadianEnergyService = DefaultCircadianEnergyService(),
        sleepTelemetryRepository: SleepTelemetryRepository? = null,
        taskSchedulerService: TaskSchedulerService = DefaultTaskSchedulerService(circadianEnergyService),
        behavioralSupportService: BehavioralSupportService = DefaultBehavioralSupportService(),
        context: Context? = null,
        geminiAiOnlineService: GeminiAiOnlineService? = null,
        energyMetricsRepository: EnergyMetricsRepository? = null,
        calendarSyncRepository: CalendarSyncRepository? = null,
        dailyBlueprintOrchestrator: DailyBlueprintOrchestrator? = null,
        nowProvider: () -> Long
    ) : this(
        taskRepository,
        preferencesDataStore,
        noteRepository,
        sessionRepository,
        circadianEnergyService,
        sleepTelemetryRepository,
        taskSchedulerService,
        behavioralSupportService,
        context,
        geminiAiOnlineService,
        energyMetricsRepository,
        calendarSyncRepository,
        dailyBlueprintOrchestrator,
        clockTicker = null
    ) {
        this.nowProvider = nowProvider
    }

    val recentNotes: Flow<List<NoteEntity>> = noteRepository?.allNotes ?: flowOf(emptyList())
    val activeReminders: Flow<List<EventReminderEntity>> =
        eventReminderRepository?.observeActiveReminders() ?: flowOf(emptyList())

    val uiState: StateFlow<FlowUiStateV2> = combine(
        combine(
            taskRepository.observeActiveTasks().onEmpty { emit(emptyList()) },
            taskRepository.observeCompletedTasks().onEmpty { emit(emptyList()) },
            preferencesDataStore.preferencesFlow.onEmpty { emit(UserPreferences()) }.distinctUntilChanged { old, new ->
                old.wakeUpHour == new.wakeUpHour &&
                    old.wakeTimeMinute == new.wakeTimeMinute &&
                    old.workDayStart == new.workDayStart &&
                    old.workDayEnd == new.workDayEnd &&
                    old.sleepHour == new.sleepHour &&
                    old.peakEnergyStart == new.peakEnergyStart &&
                    old.peakEnergyEnd == new.peakEnergyEnd &&
                    old.effectivePeakStart == new.effectivePeakStart &&
                    old.effectivePeakEnd == new.effectivePeakEnd &&
                    old.detectedPeakMinuteOfDay == new.detectedPeakMinuteOfDay &&
                    old.sleepPressurePoints == new.sleepPressurePoints &&
                    old.onboardingCompleted == new.onboardingCompleted &&
                    old.tagCatalog == new.tagCatalog &&
                    old.stimulantLogsJson == new.stimulantLogsJson &&
                    old.quickPhysiologicalLogsJson == new.quickPhysiologicalLogsJson &&
                    old.protectedTimeSlots == new.protectedTimeSlots &&
                    old.quizChronotype == new.quizChronotype &&
                    old.manualChronotype == new.manualChronotype &&
                    old.meqScore == new.meqScore &&
                    old.manualPeakProfileEnabled == new.manualPeakProfileEnabled &&
                    old.manualPeakAnchorMinuteOfDay == new.manualPeakAnchorMinuteOfDay &&
                    old.dailyDeepWorkTargetMinutes == new.dailyDeepWorkTargetMinutes &&
                    old.energyTelemetryEnabled == new.energyTelemetryEnabled &&
                    old.affirmations == new.affirmations &&
                    old.quizPeakEnabled == new.quizPeakEnabled &&
                    old.adaptiveSystemDirective == new.adaptiveSystemDirective &&
                    old.weightDeadlineUrgency == new.weightDeadlineUrgency &&
                    old.weightImpact == new.weightImpact &&
                    old.weightCircadianMatch == new.weightCircadianMatch &&
                    old.weightSessionProgress == new.weightSessionProgress &&
                    old.weightFrogBonus == new.weightFrogBonus &&
                    old.weightQuadrant == new.weightQuadrant &&
                    old.weightPriorityLevel == new.weightPriorityLevel &&
                    old.weightDuration == new.weightDuration &&
                    old.weightFocusMode == new.weightFocusMode &&
                    old.weightPlanBoost == new.weightPlanBoost &&
                    old.weightEnjoyment == new.weightEnjoyment &&
                    old.overtimeEnabledEpochDay == new.overtimeEnabledEpochDay &&
                    old.restBreakLogsJson == new.restBreakLogsJson &&
                    old.lastHydrationLoggedAtMillis == new.lastHydrationLoggedAtMillis &&
                    old.todayHydrationCount == new.todayHydrationCount &&
                    old.todayHydrationEpochDay == new.todayHydrationEpochDay &&
                    old.boosterAffinityJson == new.boosterAffinityJson &&
                    old.dailyCheckInStateJson == new.dailyCheckInStateJson &&
                    old.eveningShutdownCycleKey == new.eveningShutdownCycleKey &&
                    old.nextUpMlStateJson == new.nextUpMlStateJson &&
                    old.dailyWillpowerMoodJson == new.dailyWillpowerMoodJson &&
                    old.activeWorkContextPreset == new.activeWorkContextPreset &&
                    old.activePresetId == new.activePresetId &&
                    old.isPresetCustomized == new.isPresetCustomized &&
                    old.caffeineCutoffHoursBeforeBed == new.caffeineCutoffHoursBeforeBed &&
                    old.weeklyAiAuditJson == new.weeklyAiAuditJson &&
                    old.flowChainAutoContinueEnabled == new.flowChainAutoContinueEnabled &&
                    old.autoShieldHyperFocus == new.autoShieldHyperFocus &&
                    old.activeSoundscapeType == new.activeSoundscapeType &&
                    old.hydrationTargetCount == new.hydrationTargetCount
            },
            (sleepTelemetryRepository?.observeAllSleepLogs() ?: flowOf(emptyList())).onEmpty { emit(emptyList()) }
        ) { active, completed, prefs, sleepLogs ->
            Quad(active, completed, prefs, sleepLogs)
        },
        combine(
            _dismissedZeroGuilt,
            _selectedTag,
            _eveningShutdownDismissed,
            _lastCompletedTask
        ) { dismissedGuilt, tag, shutdownDismissed, lastCompleted ->
            Quad(dismissedGuilt, tag, shutdownDismissed, lastCompleted)
        },
        combine<Any?, List<Any?>>(
            _lastDeferredTask,
            _lastActionMessage,
            _dailyBlueprint,
            _isBlueprintLoading,
            _blueprintIncludedTaskIds,
            _simulationState,
            (sessionRepository?.observeAll() ?: flowOf(emptyList<TimeSessionEntity>())).onEmpty {
                emit(runCatching { sessionRepository?.getAllSessions() }.getOrNull() ?: emptyList())
            },
            (clockTicker?.currentMinuteTick ?: flowOf(0L)).onEmpty { emit(0L) },
            _groupingMode,
            _previewedBooster,
            _energyBoostDeltaBanner,
            (goalRepository?.observeAll() ?: flowOf(emptyList<GoalEntity>())).onEmpty { emit(emptyList<GoalEntity>()) },
            com.neuroflow.app.presentation.v2.focus.service.FocusService.activeSession,
            _hasPendingSkipUndo,
            (flowPresetRepository?.observeAllPresets()
                ?: flowOf(com.neuroflow.app.data.local.entity.FlowPresetEntity.builtInSeedPresets()))
                .onEmpty { emit(com.neuroflow.app.data.local.entity.FlowPresetEntity.builtInSeedPresets()) }
        ) { args ->
            args.toList()
        }
    ) { (rawActiveTasks, completedTasks, prefs, sleepLogs), (dismissedGuilt, tag, shutdownDismissed, lastCompleted), thirdList ->
        @Suppress("UNCHECKED_CAST")
        val lastDeferred = thirdList[0] as Pair<TaskEntity, Long>?
        val actionMsg = thirdList[1] as String?
        val dailyBlueprint = thirdList[2] as DailyBlueprint?
        val isBlueprintLoading = thirdList[3] as Boolean
        @Suppress("UNCHECKED_CAST")
        val blueprintIncludedTaskIds = thirdList[4] as Set<String>
        val simState = thirdList[5] as SimulationState
        @Suppress("UNCHECKED_CAST")
        val allSessions = thirdList[6] as List<TimeSessionEntity>
        val groupingMode = thirdList[8] as FlowGroupingMode
        val previewedBooster = thirdList[9] as com.neuroflow.app.domain.assistant.EnergyBoosterRecommendation?
        val energyBoostDeltaBanner = thirdList[10] as com.neuroflow.app.domain.assistant.EnergyBoostDeltaBanner?
        @Suppress("UNCHECKED_CAST")
        val allGoals = thirdList[11] as List<GoalEntity>
        val activeFocusSession = thirdList[12] as com.neuroflow.app.presentation.v2.focus.service.FocusService.Companion.ActiveFocusSession?
        val hasPendingSkipUndo = thirdList[13] as Boolean
        @Suppress("UNCHECKED_CAST")
        val allPresets = (thirdList[14] as? List<com.neuroflow.app.data.local.entity.FlowPresetEntity>)
            ?.takeIf { it.isNotEmpty() }
            ?: com.neuroflow.app.data.local.entity.FlowPresetEntity.builtInSeedPresets()
        val activePreset = com.neuroflow.app.domain.flow.FlowPresetEngine.resolvePresetById(allPresets, prefs.activePresetId)
        val isFocusSessionRunning = activeFocusSession != null && !activeFocusSession.isPaused
        val goalsById = allGoals.associateBy { it.id }
        val activeGoals = allGoals.filter { it.isActive }
        val activeTasks = rawActiveTasks.filter { it.isSchedulableUserTask() }
        val now = nowProvider()
        val currentHour = Calendar.getInstance().apply { timeInMillis = now }.get(Calendar.HOUR_OF_DAY)
        val systemZone = java.time.ZoneId.systemDefault()
        val zonedDateTime = java.time.Instant.ofEpochMilli(now).atZone(systemZone)
        var anchor = zonedDateTime.toLocalDate().atTime(prefs.wakeUpHour.coerceIn(0, 23), prefs.wakeTimeMinute.coerceIn(0, 59)).atZone(systemZone)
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
        val baseNaps = signal?.daytimeNaps ?: emptyList()
        val isFallback = sleepLogs.isEmpty() || (signal != null && signal.consolidatedSessions.isEmpty())

        val rollingAverageSleepMinutes = computeRollingDailySleepAverage(sleepLogs, now, systemZone)

        val dayStart = zonedDateTime.toLocalDate().atStartOfDay(systemZone).toInstant().toEpochMilli()
        val slotBlocks = buildDailyCognitiveBlocks(
            slots = prefs.protectedTimeSlots,
            date = zonedDateTime.toLocalDate(),
            zoneId = systemZone
        )

        val physLogs = parsePhysiologicalLogs(prefs.quickPhysiologicalLogsJson)
            .filter { it.timestampMillis in (dayStart - 8 * 3600_000L)..(dayStart + 26 * 3600_000L) }

        val physBlocks = com.neuroflow.app.domain.assistant.EnergyBoosterEngine.buildBoosterCognitiveBlocks(
            prefs = prefs,
            dayStartMillis = dayStart,
            zoneId = systemZone
        )

        val physNaps = physLogs.filter { it.type == PhysiologicalEventType.NAP }.map { log ->
            val napDuration = log.durationMinutes.coerceIn(5, 180)
            DaytimeNapBout(
                startMillis = log.timestampMillis,
                endMillis = log.timestampMillis + napDuration * 60_000L
            )
        }

        val dailyBlocks = slotBlocks + physBlocks
        val naps = baseNaps + physNaps

        val loggedStimulants = parseStimulantLogs(prefs.stimulantLogsJson)
        val slotStimulants = extractStimulantDosesFromSlots(
            slots = prefs.protectedTimeSlots,
            date = zonedDateTime.toLocalDate(),
            zoneId = systemZone
        )
        val allStimulants = (loggedStimulants + slotStimulants)
            .filter { it.timestampMillis in (dayStart - 8 * 3600_000L)..(dayStart + 26 * 3600_000L) }
            .distinctBy { "${it.timestampMillis}_${it.type}" }

        val stimEffect = PharmacokineticStimulantCalculator.evaluateAt(now, allStimulants)
        val isCrashWindow = allStimulants.any { bout ->
            val elapsed = (now - bout.timestampMillis) / 3_600_000.0
            elapsed in (bout.type.halfLifeHours)..(bout.type.halfLifeHours + 3.5) && bout.type.crashSeverityFactor >= 0.05
        } || (allStimulants.isNotEmpty() && stimEffect.acuteAlertnessBoostPoints < -1.0)

        // Bedtime Slow-Wave Sleep (SWS) Suppression & Safe Stimulant Cutoff
        val plannedBedtimeZdt = zonedDateTime.toLocalDate()
            .atTime(prefs.sleepHour.coerceIn(0, 23), 0)
            .atZone(systemZone)
            .let { if (it.toInstant().toEpochMilli() <= now) it.plusDays(1) else it }
        val swsSuppressionPercent = (PharmacokineticStimulantCalculator.predictBedtimeSwsSuppression(
            plannedSleepMillis = plannedBedtimeZdt.toInstant().toEpochMilli(),
            doses = allStimulants
        ) * 100.0).roundToInt().coerceIn(0, 35)

        val cutoffMin = com.neuroflow.app.domain.flow.FlowPresetEngine.computeEffectiveCaffeineCutoffMinute(
            sleepHour = prefs.sleepHour,
            caffeineCutoffHoursBeforeBed = prefs.caffeineCutoffHoursBeforeBed
        )
        val cutoffFormatted = String.format(Locale.US, "%02d:%02d", cutoffMin / 60, cutoffMin % 60)

        val sleepWindows = sleepLogs.map { TimeSlotWindow(it.startAt, it.endAt) }
        val socialJetlagReport = SocialJetlagCalculator.evaluateFromSleepWindows(sleepWindows, now, systemZone)

        val approvedFeedbackObs = com.neuroflow.app.domain.scheduler.SchedulingFeedbackStore.extractApprovedCircadianObservations(
            json = prefs.schedulingRejectionsJson,
            nowMillis = now
        )
        val behavioralObservations = buildBehavioralObservations(completedTasks = completedTasks, zoneId = systemZone) + approvedFeedbackObs
        val initialPeak = if (prefs.effectivePeakStart in 0..23) prefs.effectivePeakStart.toDouble() else 9.0
        val learnedProfile = if (behavioralObservations.isNotEmpty()) {
            AdaptiveCircadianLearner.learnProfile(behavioralObservations, initialPeakHour = initialPeak)
        } else null
        val sampleCount = learnedProfile?.sampleCount ?: 0.0

        val (snapshot, energyUi) = computeEnergyUiState(
            circadianEnergyService = circadianEnergyService,
            sleepTelemetryRepository = sleepTelemetryRepository,
            prefs = prefs,
            sleepLogs = sleepLogs,
            completedTasks = completedTasks,
            nowMillis = now,
            stimulantDoses = allStimulants
        )

        if (prefs.energyTelemetryEnabled && energyMetricsRepository != null && (now - lastPredictionRecordedAt >= 15 * 60_000L)) {
            lastPredictionRecordedAt = now
            viewModelScope.launch {
                runCatching {
                    energyMetricsRepository.recordEnergyPrediction(
                        predictedAtMillis = now,
                        baselineRawEnergy = snapshot.baselineBiologicalEnergy.toFloat(),
                        peakScore = snapshot.usableEnergy.toFloat(),
                        fatiguePenalty = (snapshot.homeostaticSleepPressure * 100).toFloat(),
                        sleepPressurePoints = prefs.sleepPressurePoints,
                        fatiguePercent = (snapshot.homeostaticSleepPressure * 100).toInt().coerceIn(0, 100),
                        momentAdjustment = (snapshot.physiologicalImpulse + snapshot.learnedAdjustmentPoints).toFloat(),
                        momentConfidence = snapshot.predictionConfidence.toFloat(),
                        momentSupportScore = 50f,
                        momentPressureScore = 50f,
                        adjustedRawEnergy = snapshot.usableEnergy.toFloat(),
                        usableEnergy = snapshot.usableEnergy,
                        chronotype = prefs.quizChronotype ?: prefs.manualChronotype ?: "INTERMEDIATE",
                        wakeUpHour = prefs.wakeUpHour,
                        peakMinuteOfDay = prefs.detectedPeakMinuteOfDay.takeIf { it > 0 } ?: (prefs.peakEnergyStart * 60),
                        peakConfidence = prefs.peakDetectionConfidence.takeIf { it > 0f } ?: 0.85f,
                        activeTaskCount = activeTasks.size
                    )
                }
            }
        }
        val battery = snapshot.usableEnergy
        val currentEnergyZone = when {
            battery >= 65 -> EnergyLevel.HIGH
            battery >= 35 -> EnergyLevel.MEDIUM
            else -> EnergyLevel.LOW
        }

        val overdueTasks = activeTasks.filter { task ->
            val hasExplicitScheduledDay = task.effectiveScheduledDateMillis() != null ||
                (task.scheduledTime ?: 0L) >= com.neuroflow.app.data.local.entity.ONE_DAY_MILLIS
            task.postponeCount >= 2 ||
                (hasExplicitScheduledDay && task.scheduledTime != null && task.resolveScheduledEpochMillis()?.let { it < now - 2 * 3600_000L } == true) ||
                (task.effectiveScheduledDateMillis() != null && task.effectiveScheduledDateMillis()!! < now - 86_400_000L) ||
                (task.deadlineDate != null && task.resolveDeadlineEpochMillis()?.let { it < now } == true)
        }
        val showZeroGuilt = overdueTasks.size >= 3 && !dismissedGuilt

        val defaultTags = listOf("All", "#deepwork", "#offline", "#admin", "#quickwin")
        val dynamicTags = (prefs.tagCatalog + activeTasks.flatMap { task ->
            (task.tags.split(",") + task.contextTag)
        })
            .map { it.trim().removePrefix("#").removePrefix("@") }
            .filter { it.isNotBlank() }
            .map { "#$it" }
        val mergedTags = (defaultTags + dynamicTags).distinctBy { it.lowercase() }

        val dayEnd = com.neuroflow.app.data.local.entity.startOfNextLocalDay(dayStart) - 1
        val completedIds = completedTasks.map { it.id }.toSet()
        val activeTaskIds = activeTasks.map { it.id }.toSet()

        fun isContinuationBlocked(task: TaskEntity, activeIds: Set<String>): Boolean {
            if (!com.neuroflow.app.domain.scheduler.SchedulableTaskMapper.isSplitContinuationTask(task)) {
                return false
            }
            val partNumMatch = Regex("""[#_]part(\d+)""").find(task.id)
            val partNum = partNumMatch?.groupValues?.get(1)?.toIntOrNull()
                ?: Regex("""\(Part (\d+)/""").find(task.title)?.groupValues?.get(1)?.toIntOrNull()
            val parentSlug = task.parentTaskId ?: task.id.replace(Regex("""[#_]part\d+.*$"""), "")
            val isParentActive = (task.parentTaskId != null && task.parentTaskId in activeIds) ||
                (parentSlug != task.id && parentSlug in activeIds)
            val hasPartRegex = task.id.contains(Regex("""[#_]part\d+"""))
            val isPart1Active = if (hasPartRegex) {
                val part1Id = task.id.replace(Regex("""([#_]part)\d+"""), "$1" + "1")
                part1Id != task.id && part1Id in activeIds
            } else false
            val isPrecedingPartActive = if (hasPartRegex && partNum != null) {
                (1 until partNum).any { prevPart ->
                    val prevId = task.id.replace(Regex("""([#_]part)\d+"""), "$1$prevPart")
                    prevId != task.id && prevId in activeIds
                }
            } else if (task.parentTaskId != null && partNum != null && partNum > 1) {
                activeTasks.any { other ->
                    other.id != task.id &&
                        (other.parentTaskId == task.parentTaskId || other.id == task.parentTaskId) &&
                        (Regex("""\(Part (\d+)/""").find(other.title)?.groupValues?.get(1)?.toIntOrNull() ?: 1) < partNum
                }
            } else false
            return isParentActive || isPart1Active || isPrecedingPartActive
        }

        val actionableActiveTasks = activeTasks.filter { task ->
            val isFutureHabit = task.recurrence != com.neuroflow.app.domain.model.Recurrence.NONE &&
                (task.effectiveScheduledDateMillis()?.let { it > dayEnd } == true)
            val isBlocked = isContinuationBlocked(task, activeTaskIds) ||
                DependencyGraphResolver.isTaskBlocked(task, activeTasks, goalsById)
            task.quadrant != Quadrant.ELIMINATE &&
                !isBlocked &&
                !isFutureHabit &&
                task.waitingFor.isBlank()
        }
        val isWindDown = snapshot.phase == com.neuroflow.app.domain.service.EnergyPhase.WIND_DOWN
        val actionableIds = actionableActiveTasks.map { it.id }.toSet()
        val effectiveSnapshot = snapshot.copy(usableEnergy = battery)
        val planningCalibration = com.neuroflow.app.domain.engine.AnalyticsEngine.PlanningCalibration.from(completedTasks + activeTasks)
        val enjoymentCalibration = com.neuroflow.app.domain.engine.AnalyticsEngine.EnjoymentCalibration.from(completedTasks + activeTasks)
        val calibrationRatio = planningCalibration.globalFactor.toDouble().coerceIn(0.8, 1.6)
        val priorityWeights = com.neuroflow.app.domain.scheduler.SchedulableTaskMapper.toPriorityWeights(prefs)

        val readyUnfilteredTasks = activeTasks.filter { task ->
            val isFutureHabit = task.recurrence != com.neuroflow.app.domain.model.Recurrence.NONE &&
                (task.effectiveScheduledDateMillis()?.let { it > dayEnd } == true)
            val isBlocked = isContinuationBlocked(task, activeTaskIds) ||
                DependencyGraphResolver.isTaskBlocked(task, activeTasks, goalsById)
            task.quadrant != Quadrant.ELIMINATE &&
                !isBlocked &&
                !isFutureHabit
        }
        val pinnedFocusTask = activeFocusSession?.let { session ->
            activeTasks.firstOrNull { it.id == session.taskId && it.status == TaskStatus.ACTIVE }
        }
        val allScoredCandidates = (actionableActiveTasks + readyUnfilteredTasks + listOfNotNull(pinnedFocusTask))
            .distinctBy { it.id }

        val candidateSchedulables = allScoredCandidates.associate { task ->
            task.id to com.neuroflow.app.domain.scheduler.SchedulableTaskMapper.toSchedulableTask(
                task = task,
                allContextTasks = activeTasks,
                dayStartMillis = dayStart,
                enjoymentCalibration = enjoymentCalibration,
                usePlannedBlockForScoring = true,
                goalsById = goalsById
            )
        }
        val dependentCounts = com.neuroflow.app.domain.scheduler.SchedulableTaskMapper.computeDependentCounts(
            candidateSchedulables.values.toList()
        )
        val cognitiveLoadDoneToday = completedTasks
            .filter { t ->
                val d = t.effectiveScheduledDateMillis()
                val c = t.completedAt
                ((d != null && d in dayStart..dayEnd) || (c != null && c in dayStart..dayEnd)) &&
                    (t.energyLevel != EnergyLevel.LOW || t.isFrog || t.taskType == TaskType.ANALYTICAL)
            }
            .sumOf { com.neuroflow.app.domain.scheduler.TaskBlockPlan.plannedMinutes(it) }
            .toDouble()

        val todayCompletedDeepWorkMinutes = completedTasks.filter { task ->
            val completionTime = task.completedAt ?: task.updatedAt
            completionTime in dayStart..dayEnd && (
                task.energyLevel == EnergyLevel.HIGH ||
                task.isFrog ||
                task.taskType == TaskType.ANALYTICAL ||
                task.tags.contains("deepwork", ignoreCase = true) ||
                task.contextTag.equals("deepwork", ignoreCase = true)
            )
        }.sumOf { task ->
            (task.actualDurationMinutes?.roundToInt()
                ?: task.totalTimeTrackedMinutes.roundToInt().takeIf { it > 0 }
                ?: com.neuroflow.app.domain.scheduler.TaskBlockPlan.plannedMinutes(task)).coerceAtLeast(1)
        }

        val untrackedTodayMinutes = allSessions
            .filter { it.endedAt != null && it.startedAt in dayStart..dayEnd && it.taskId == com.neuroflow.app.data.local.entity.TaskEntity.TASK_UNTRACKED_FOCUS }
            .sumOf { (it.durationMinutes.takeIf { d -> d > 0f } ?: it.trackedMinutes(it.endedAt ?: now)).roundToInt() }
        val totalCompletedDeepWorkMinutes = todayCompletedDeepWorkMinutes + untrackedTodayMinutes
        val dayProgressRatio = (totalCompletedDeepWorkMinutes.toDouble() / prefs.dailyDeepWorkTargetMinutes.coerceAtLeast(60)).coerceIn(0.0, 1.0)

        val activeScheduledWindowsById = allScoredCandidates.mapNotNull { task ->
            FlowCurrentTaskPolicy.resolveActiveScheduledWindow(task, now, systemZone)?.let { window ->
                task.id to window
            }
        }.toMap()

        val mlState = NextUpMlEngine.parseState(prefs.nextUpMlStateJson, now)
        val psychState = NextUpMlEngine.computePsychologicalState(
            mlState = mlState,
            moodJson = prefs.dailyWillpowerMoodJson,
            nowMillis = now,
            zoneId = systemZone
        )
        val activeWorkContext = com.neuroflow.app.domain.ml.WorkContextPreset.fromName(prefs.activeWorkContextPreset)
        val mlContextSnapshot = com.neuroflow.app.domain.ml.MlContextSnapshot(
            sleepDebtHours = ((450 - sleepDurationMinutes).coerceAtLeast(0)) / 60.0,
            activeCaffeineMg = stimEffect.activeEquivalentMg,
            isCrashWindow = isCrashWindow,
            activeWorkContext = activeWorkContext
        )
        val fatiguePressurePct = (effectiveSnapshot.homeostaticSleepPressure * 100.0).coerceIn(0.0, 100.0)

        val rawPriorityScoresByTaskId = mutableMapOf<String, Int>()
        val rawScoreBreakdownsByTaskId = mutableMapOf<String, TaskScoreBreakdown>()
        val rawUnifiedScoresByTaskId = mutableMapOf<String, Double>()
        val rawMlEvaluationsByTaskId = mutableMapOf<String, MlTaskEvaluation>()

        allScoredCandidates.forEach { task ->
            val schedulable = candidateSchedulables[task.id]!!
            val breakdown = taskSchedulerService.evaluateTaskScoreWithFatigue(
                task = schedulable,
                snapshot = effectiveSnapshot,
                dependentCount = dependentCounts[task.id] ?: 0,
                calibrationRatio = calibrationRatio,
                weights = priorityWeights,
                referenceNowMillis = now,
                cumulativeCognitiveLoadMinutes = cognitiveLoadDoneToday
            )
            val mlEval = NextUpMlEngine.evaluateTask(
                task = task,
                mlState = mlState,
                psychState = psychState,
                availableEnergy = battery,
                phase = effectiveSnapshot.phase,
                fatigueScore = fatiguePressurePct,
                dayProgressRatio = dayProgressRatio,
                nowMillis = now,
                wakeHour = prefs.wakeUpHour,
                isPinnedInFocus = pinnedFocusTask?.id == task.id,
                isScheduledNow = activeScheduledWindowsById.containsKey(task.id),
                zoneId = systemZone,
                contextSnapshot = mlContextSnapshot,
                activeScheduledWindowStartMillis = activeScheduledWindowsById[task.id]?.startMillis
            )
            rawMlEvaluationsByTaskId[task.id] = mlEval
            val unifiedScore = FlowCurrentTaskPolicy.computeUnifiedEnergyPriorityScore(
                task = task,
                schedulable = schedulable,
                breakdown = breakdown,
                currentEnergyZone = currentEnergyZone,
                isWindDown = isWindDown,
                frogBonusWeight = prefs.weightFrogBonus.toDouble(),
                nowMillis = now,
                mlDeltaPoints = mlEval.mlDeltaPoints
            )
            val clampedScore = unifiedScore.coerceIn(1.0, 100.0)
            rawUnifiedScoresByTaskId[task.id] = unifiedScore
            rawPriorityScoresByTaskId[task.id] = clampedScore.roundToInt().coerceIn(1, 100)
            rawScoreBreakdownsByTaskId[task.id] = breakdown.copy(
                totalScore = clampedScore,
                mlAdjustmentPoints = mlEval.mlDeltaPoints,
                mlReasonSummary = mlEval.reasonSummary,
                mlCrossSummary = mlEval.topCrossReason,
                mlContextBadge = mlEval.contextResolution.badgeLabel
            )
        }
        val hiddenByContextCount = readyUnfilteredTasks.count { task ->
            rawMlEvaluationsByTaskId[task.id]?.isHiddenByContextPreset == true
        }

        val syncResult = FlowCurrentTaskPolicy.resolveHeroAndQueue(
            allActiveTasks = activeTasks,
            actionableIds = actionableIds,
            queuePool = readyUnfilteredTasks,
            unifiedScoresByTaskId = rawUnifiedScoresByTaskId,
            activeScheduledWindowsById = activeScheduledWindowsById,
            activeFocusSession = activeFocusSession,
            selectedTag = tag,
            nowMillis = now,
            mlEvaluationsByTaskId = rawMlEvaluationsByTaskId
        )
        val recommended = syncResult.heroTask
        val todayActiveTasks = syncResult.orderedTasks
        val tagFiltered = syncResult.tagFilteredTasks
        val totalReadyTaskCount = tagFiltered.size
        val snoozedTasks = tagFiltered.filter { task ->
            val eval = rawMlEvaluationsByTaskId[task.id]
            eval?.isHiddenByWindowOrCooldown == true &&
                eval.isHiddenByContextPreset != true &&
                task.id != recommended?.id
        }
        val filtered = tagFiltered.take(7)

        val isEvening = currentHour >= prefs.workDayEnd.coerceIn(12, 23)

        val manualPeakHour = if (prefs.manualPeakProfileEnabled) (prefs.manualPeakAnchorMinuteOfDay / 60).coerceIn(0, 23) else null
        val chronotype = if (!prefs.quizChronotype.isNullOrBlank()) {
            ChronotypeProfile.fromString(prefs.quizChronotype)
        } else if (!prefs.manualChronotype.isNullOrBlank()) {
            ChronotypeProfile.fromString(prefs.manualChronotype)
        } else if (prefs.meqScore > 0) {
            when {
                prefs.meqScore >= 70 -> ChronotypeProfile.DEFINITE_MORNING
                prefs.meqScore >= 59 -> ChronotypeProfile.MODERATE_MORNING
                prefs.meqScore >= 42 -> ChronotypeProfile.INTERMEDIATE
                prefs.meqScore >= 31 -> ChronotypeProfile.MODERATE_EVENING
                else -> ChronotypeProfile.DEFINITE_EVENING
            }
        } else {
            ChronotypeProfile.INTERMEDIATE
        }

        val circadianSummary = runCatching {
            circadianEnergyService.computeDailySummary(
                timestampMillis = now,
                wakeTimeMillis = wakeTimeMillis,
                lastSleepDurationMinutes = sleepDurationMinutes,
                continuousActiveFocusMinutes = 0,
                zoneId = systemZone,
                naps = naps,
                chronotype = chronotype,
                manualPeakStartHour = manualPeakHour,
                cognitiveBlocks = dailyBlocks,
                learnedProfile = learnedProfile,
                rollingAverageSleepMinutes = rollingAverageSleepMinutes,
                stimulantDoses = allStimulants,
                socialJetlagLagHours = socialJetlagReport.mondayMorningPhaseLagHours
            )
        }.getOrNull()

        val dayTimeline: List<CircadianSnapshot> = runCatching {
            circadianEnergyService.projectDayTimeline(
                dayStartMillis = dayStart,
                wakeTimeMillis = wakeTimeMillis,
                lastSleepDurationMinutes = sleepDurationMinutes,
                stepMinutes = 15,
                zoneId = systemZone,
                naps = naps,
                chronotype = chronotype,
                manualPeakStartHour = manualPeakHour,
                cognitiveBlocks = dailyBlocks,
                learnedProfile = learnedProfile,
                rollingAverageSleepMinutes = rollingAverageSleepMinutes,
                stimulantDoses = allStimulants,
                socialJetlagLagHours = socialJetlagReport.mondayMorningPhaseLagHours
            )
        }.getOrElse { emptyList() }

        val todayEpochDay = zonedDateTime.toLocalDate().toEpochDay()
        val isOvertimeActive = prefs.overtimeEnabledEpochDay == todayEpochDay
        val dailyTargetReached = totalCompletedDeepWorkMinutes >= prefs.dailyDeepWorkTargetMinutes.coerceAtLeast(60)
        val tomorrowWorkStartMillis = zonedDateTime.toLocalDate().plusDays(1)
            .atTime(prefs.workDayStart.coerceIn(5, 12), 0)
            .atZone(systemZone)
            .toInstant()
            .toEpochMilli()
        val hasUrgentTonightTask = activeTasks.any { task ->
            val deadline = task.resolveDeadlineEpochMillis()
            deadline != null && deadline in now..dayEnd
        }
        val hasUrgentTomorrowMorningTask = activeTasks.any { task ->
            val deadline = task.resolveDeadlineEpochMillis()
            deadline != null && deadline > dayEnd && deadline <= tomorrowWorkStartMillis
        }

        val circadianEnergySummary = buildCircadianEnergySummary(
            dailySummary = circadianSummary,
            snapshot = effectiveSnapshot,
            sleepPressurePoints = prefs.sleepPressurePoints,
            dailyDeepWorkTargetMinutes = prefs.dailyDeepWorkTargetMinutes,
            sleepHour = prefs.sleepHour,
            completedDeepWorkMinutes = totalCompletedDeepWorkMinutes,
            currentTime = zonedDateTime.toLocalTime(),
            isOvertimeActive = isOvertimeActive
        )

        val fatigueScoresByTaskId = FatigueScoreEvaluator.evaluateTasks(
            tasks = (todayActiveTasks + actionableActiveTasks).distinctBy { it.id },
            allContextTasks = activeTasks,
            completedTasks = completedTasks,
            allSessions = allSessions,
            dayStartMillis = dayStart,
            dayEndMillis = dayEnd,
            nowMillis = now,
            timeline = dayTimeline,
            fallbackSnapshot = effectiveSnapshot,
            prefs = prefs,
            taskSchedulerService = taskSchedulerService,
            zoneId = systemZone
        )

        val burnoutRiskState = com.neuroflow.app.domain.assistant.BurnoutGuardEngine.evaluateBurnoutRisk(
            prefs = prefs,
            sessions = allSessions,
            completedTasks = completedTasks,
            activeTasks = activeTasks,
            snapshot = effectiveSnapshot,
            nowMillis = now,
            zoneId = systemZone
        )

        val hasActiveBoostersToday = naps.isNotEmpty() ||
            allStimulants.isNotEmpty() ||
            physBlocks.any { block ->
                block.category == CognitiveBlockCategory.HYDRATION ||
                    block.category == CognitiveBlockCategory.SNACK ||
                    block.category == CognitiveBlockCategory.SUNLIGHT_WALK ||
                    block.category == CognitiveBlockCategory.REST_BREAK ||
                    block.category == CognitiveBlockCategory.EXERCISE
            }

        val unboostedDayTimeline: List<CircadianSnapshot> = if (hasActiveBoostersToday && dayTimeline.size >= 2) {
            runCatching {
                circadianEnergyService.projectDayTimeline(
                    dayStartMillis = dayStart,
                    wakeTimeMillis = wakeTimeMillis,
                    lastSleepDurationMinutes = sleepDurationMinutes,
                    stepMinutes = 15,
                    zoneId = systemZone,
                    naps = emptyList(),
                    chronotype = chronotype,
                    manualPeakStartHour = manualPeakHour,
                    cognitiveBlocks = slotBlocks,
                    learnedProfile = learnedProfile,
                    rollingAverageSleepMinutes = rollingAverageSleepMinutes,
                    stimulantDoses = emptyList(),
                    socialJetlagLagHours = socialJetlagReport.mondayMorningPhaseLagHours
                )
            }.getOrElse { emptyList() }
        } else {
            emptyList()
        }

        val unboostedNowEnergy = unboostedDayTimeline.minByOrNull { kotlin.math.abs(it.timestampMillis - now) }?.usableEnergy
        val boostedNowEnergy = dayTimeline.minByOrNull { kotlin.math.abs(it.timestampMillis - now) }?.usableEnergy ?: battery
        val currentEnergyBoostPoints = if (unboostedNowEnergy != null) {
            (boostedNowEnergy - unboostedNowEnergy).coerceAtLeast(0)
        } else {
            0
        }

        val graphBoosterMarkers = com.neuroflow.app.domain.assistant.EnergyBoosterEngine.buildTodayGraphMarkers(
            prefs = prefs,
            naps = naps,
            stimulants = allStimulants,
            dayStartMillis = dayStart,
            zoneId = systemZone
        )

        val scheduleBoosterCtx = com.neuroflow.app.domain.assistant.EnergyBoosterEngine.buildScheduleBoosterContext(
            activeTasks = activeTasks,
            nowMillis = now,
            dayStartMillis = dayStart,
            dayEndMillis = dayEnd,
            protectedTimeSlots = prefs.protectedTimeSlots,
            isFocusSessionActive = isFocusSessionRunning,
            zoneId = systemZone
        )
        val (curveDelta60m, upcomingDipInMinutes) = com.neuroflow.app.domain.assistant.EnergyBoosterEngine
            .computeCurveTrajectory(dayTimeline, now)
        val epochDayToday = zonedDateTime.toLocalDate().toEpochDay()
        val todayHydrationCount = if (prefs.todayHydrationEpochDay == epochDayToday) {
            prefs.todayHydrationCount
        } else {
            physLogs.count { it.type == PhysiologicalEventType.HYDRATION && it.timestampMillis >= dayStart }
        }
        val boosterCurveEvaluator: ((com.neuroflow.app.domain.assistant.EnergyBoosterRecommendation) -> Int?)? =
            if (dayTimeline.size >= 2) {
                { candidate ->
                    val (extraNaps, extraStims, extraBlocks) = com.neuroflow.app.domain.assistant.EnergyBoosterEngine
                        .toPreviewSimulationInputs(candidate, now, systemZone)
                    val simulated = runCatching {
                        circadianEnergyService.projectDayTimeline(
                            dayStartMillis = dayStart,
                            wakeTimeMillis = wakeTimeMillis,
                            lastSleepDurationMinutes = sleepDurationMinutes,
                            stepMinutes = 30,
                            zoneId = systemZone,
                            naps = naps + extraNaps,
                            chronotype = chronotype,
                            manualPeakStartHour = manualPeakHour,
                            cognitiveBlocks = dailyBlocks + extraBlocks,
                            learnedProfile = learnedProfile,
                            rollingAverageSleepMinutes = rollingAverageSleepMinutes,
                            stimulantDoses = allStimulants + extraStims,
                            socialJetlagLagHours = socialJetlagReport.mondayMorningPhaseLagHours
                        )
                    }.getOrNull()
                    if (simulated != null && simulated.isNotEmpty()) {
                        val windowStart = now - 15 * 60_000L
                        val windowEnd = now + 3L * 3_600_000L
                        simulated
                            .filter { it.timestampMillis in windowStart..windowEnd }
                            .maxOfOrNull { simSnap ->
                                val baseSnap = dayTimeline.minByOrNull { kotlin.math.abs(it.timestampMillis - simSnap.timestampMillis) }
                                if (baseSnap != null) (simSnap.usableEnergy - baseSnap.usableEnergy) else 0
                            }
                            ?.coerceAtLeast(0)
                    } else {
                        null
                    }
                }
            } else {
                null
            }

        val boosterContext = scheduleBoosterCtx.copy(
            wakeTimeMillis = wakeTimeMillis,
            lastSleepDurationMinutes = sleepDurationMinutes,
            rollingAverageSleepMinutes = rollingAverageSleepMinutes,
            activePlasmaCaffeineMg = stimEffect.activeEquivalentMg,
            isCaffeineCrashWindow = isCrashWindow,
            continuousFocusMinutes = burnoutRiskState.unbrokenLoadMinutes,
            curveLiftEvaluator = boosterCurveEvaluator,
            todayHydrationCount = todayHydrationCount,
            energyDeltaNext60m = curveDelta60m,
            upcomingDipInMinutes = upcomingDipInMinutes
        )

        val nowZdtForBooster = java.time.Instant.ofEpochMilli(now).atZone(systemZone)
        val loggedWakeMinToday = if (wakeTimeMillis in dayStart..now) {
            val wz = java.time.Instant.ofEpochMilli(wakeTimeMillis).atZone(systemZone)
            wz.hour * 60 + wz.minute
        } else null
        val bedtimeTiming = com.neuroflow.app.domain.assistant.EnergyBoosterEngine.computeBedtimeTiming(
            minuteOfDay = nowZdtForBooster.hour * 60 + nowZdtForBooster.minute,
            wakeUpHour = prefs.wakeUpHour,
            sleepHour = prefs.sleepHour,
            loggedWakeMinuteOfDayToday = loggedWakeMinToday
        )
        val recentMealAt = physLogs
            .filter { it.type == PhysiologicalEventType.MEAL && it.timestampMillis <= now + 60_000L }
            .maxOfOrNull { it.timestampMillis }
        val minsSinceRecentMeal = recentMealAt?.let { ((now - it) / 60_000L).toInt().coerceAtLeast(0) }
        val boosterContextSignals = buildList {
            if (isFocusSessionRunning) {
                add("In Focus")
            }
            if (bedtimeTiming.isPastBedtime) {
                add("Past bedtime")
            } else if (bedtimeTiming.isNearBedtime) {
                add("Bedtime in ${bedtimeTiming.minutesUntilBedtime}m")
            }
            if (upcomingDipInMinutes != null && !bedtimeTiming.isNearBedtime) {
                add("Dip in ${upcomingDipInMinutes}m")
            } else if (curveDelta60m != null && curveDelta60m >= 6 && !bedtimeTiming.isNearBedtime) {
                add("Rising +${curveDelta60m}%")
            }
            if (minsSinceRecentMeal != null && minsSinceRecentMeal in 0..90) {
                add("Post-meal (${minsSinceRecentMeal}m)")
            }
            val minsNextSlot = boosterContext.nextProtectedSlotMinutesAway
            val minsNextTask = boosterContext.minutesUntilNextTask
            if (minsNextSlot != null && minsNextSlot <= 60 && (minsNextTask == null || minsNextSlot <= minsNextTask)) {
                val slotName = boosterContext.nextProtectedSlotLabel?.ifBlank { "Protected" } ?: "Protected"
                add("$slotName in ${minsNextSlot}m")
            } else if (minsNextTask != null && minsNextTask <= 60) {
                val label = if (boosterContext.nextTaskIsHighEnergy) "Deep work" else "Next block"
                add("$label in ${minsNextTask}m")
            }
            val sleepDeficitMins = (450 - sleepDurationMinutes).coerceAtLeast(0)
            if (sleepDeficitMins >= 60) {
                val hrs = String.format(java.util.Locale.US, "%.1f", sleepDeficitMins / 60.0)
                add("Sleep debt -${hrs}h")
            }
            if (isCrashWindow || effectiveSnapshot.phase == com.neuroflow.app.domain.service.EnergyPhase.CRASH) {
                add("Caffeine crash")
            }
            if (burnoutRiskState.unbrokenLoadMinutes >= 60) {
                add("${burnoutRiskState.unbrokenLoadMinutes}m focus streak")
            }
        }.take(4)

        val energyBoosterRecommendations = com.neuroflow.app.domain.assistant.EnergyBoosterEngine.recommendBoosters(
            prefs = prefs,
            snapshot = effectiveSnapshot,
            burnoutRiskState = burnoutRiskState,
            stimulants = allStimulants,
            naps = naps,
            nowMillis = now,
            zoneId = systemZone,
            maxResults = 4,
            context = boosterContext
        )

        val physEventCooldownMinutes = com.neuroflow.app.domain.assistant.EnergyBoosterEngine.buildActivePhysEventCooldowns(
            prefs = prefs,
            naps = naps,
            nowMillis = now,
            zoneId = systemZone
        )

        val previewedBoosterTimeline: List<CircadianSnapshot>? = if (previewedBooster != null && dayTimeline.size >= 2) {
            val (extraNaps, extraStims, extraBlocks) = com.neuroflow.app.domain.assistant.EnergyBoosterEngine
                .toPreviewSimulationInputs(previewedBooster, now, systemZone)
            runCatching {
                circadianEnergyService.projectDayTimeline(
                    dayStartMillis = dayStart,
                    wakeTimeMillis = wakeTimeMillis,
                    lastSleepDurationMinutes = sleepDurationMinutes,
                    stepMinutes = 15,
                    zoneId = systemZone,
                    naps = naps + extraNaps,
                    chronotype = chronotype,
                    manualPeakStartHour = manualPeakHour,
                    cognitiveBlocks = dailyBlocks + extraBlocks,
                    learnedProfile = learnedProfile,
                    rollingAverageSleepMinutes = rollingAverageSleepMinutes,
                    stimulantDoses = allStimulants + extraStims,
                    socialJetlagLagHours = socialJetlagReport.mondayMorningPhaseLagHours
                )
            }.getOrNull()
        } else {
            null
        }

        val previewedBoosterSummary: String? = if (previewedBooster != null && previewedBoosterTimeline != null && dayTimeline.size == previewedBoosterTimeline.size) {
            val maxDelta = dayTimeline.indices
                .filter { dayTimeline[it].timestampMillis >= now - 15 * 60_000L }
                .maxOfOrNull { previewedBoosterTimeline[it].usableEnergy - dayTimeline[it].usableEnergy }
                ?.coerceAtLeast(0) ?: previewedBooster.predictedBoostPoints
            val shownDelta = maxOf(maxDelta, previewedBooster.predictedBoostPoints.coerceAtMost(14))
            "Preview: ${previewedBooster.emoji} ${previewedBooster.title} → +${shownDelta}% lift"
        } else {
            null
        }

        val currentSleepCycleKey = EveningShutdownPlanner.currentSleepCycleKey(
            nowMillis = now,
            wakeUpHour = prefs.wakeUpHour,
            zoneId = systemZone
        )
        val isShutdownCompletedForCycle = prefs.eveningShutdownCycleKey == currentSleepCycleKey

        val topCoachingAction = if (isFocusSessionRunning) {
            null
        } else {
            com.neuroflow.app.domain.flow.CoachingActionResolver.resolveTopAction(
                prefs = prefs,
                snapshot = effectiveSnapshot,
                burnoutRisk = burnoutRiskState,
                activeTasks = activeTasks,
                effectiveMood = psychState.effectiveMood,
                topRecommendedTask = recommended,
                nowMillis = now,
                zoneId = systemZone
            )
        }

        FlowUiStateV2(
            activeTasks = activeTasks,
            filteredTasks = filtered,
            completedTasks = completedTasks,
            energyUi = energyUi,
            circadianSummary = circadianSummary,
            circadianEnergySummary = circadianEnergySummary,
            dayTimeline = dayTimeline,
            energyTimeline = dayTimeline,
            dailyCognitiveBlocks = dailyBlocks,
            daytimeNaps = naps,
            isFallbackSleep = isFallback,
            learnedSampleCount = sampleCount,
            recommendedTask = recommended,
            preferences = prefs,
            isLoading = false,
            overdueTasksCount = overdueTasks.size,
            showZeroGuiltPrompt = showZeroGuilt,
            zeroGuiltDismissed = dismissedGuilt,
            selectedTag = tag,
            availableTags = mergedTags,
            isEveningShutdownTime = isEvening,
            eveningShutdownDismissed = shutdownDismissed || isShutdownCompletedForCycle,
            isShutdownCompletedForCycle = isShutdownCompletedForCycle,
            lastCompletedTask = lastCompleted,
            lastDeferredTask = lastDeferred,
            lastActionMessage = actionMsg,
            stimulantDoses = allStimulants,
            isCrashWindow = isCrashWindow,
            activePlasmaMg = stimEffect.activeEquivalentMg,
            socialJetlagLagHours = socialJetlagReport.socialJetlagHours,
            predictedSwsSuppressionPercent = swsSuppressionPercent,
            latestSafeStimulantCutoffFormatted = cutoffFormatted,
            dailyBlueprint = dailyBlueprint,
            isBlueprintLoading = isBlueprintLoading,
            blueprintIncludedTaskIds = blueprintIncludedTaskIds,
            simulationState = simState,
            normalizedSleepDurationMinutes = sleepDurationMinutes,
            fatigueScoresByTaskId = fatigueScoresByTaskId,
            groupingMode = groupingMode,
            priorityScoresByTaskId = rawPriorityScoresByTaskId.toMap(),
            scoreBreakdownsByTaskId = rawScoreBreakdownsByTaskId.toMap(),
            totalReadyTaskCount = totalReadyTaskCount,
            activeGoals = activeGoals,
            isOvertimeActive = isOvertimeActive,
            dailyTargetReached = dailyTargetReached,
            hasUrgentTonightTask = hasUrgentTonightTask,
            hasUrgentTomorrowMorningTask = hasUrgentTomorrowMorningTask,
            burnoutRiskState = burnoutRiskState,
            unboostedDayTimeline = unboostedDayTimeline,
            currentEnergyBoostPoints = currentEnergyBoostPoints,
            energyBoosterRecommendations = energyBoosterRecommendations,
            boosterContextSignals = boosterContextSignals,
            graphBoosterMarkers = graphBoosterMarkers,
            previewedBoosterId = previewedBooster?.id,
            previewedBoosterTimeline = previewedBoosterTimeline,
            previewedBoosterSummary = previewedBoosterSummary,
            energyBoostDeltaBanner = energyBoostDeltaBanner,
            physEventCooldownMinutes = physEventCooldownMinutes,
            todayPhysiologicalLogs = physLogs
                .filter { it.timestampMillis >= dayStart }
                .sortedByDescending { it.timestampMillis },
            heroSyncStatus = syncResult.heroSyncStatus,
            heroScheduledWindowLabel = syncResult.heroScheduledWindowLabel,
            activeFocusSession = activeFocusSession,
            mlEvaluationsByTaskId = rawMlEvaluationsByTaskId.toMap(),
            mlConfidencePercent = NextUpMlEngine.confidencePercent(mlState),
            mlSignalCount = mlState.totalSignals,
            psychologicalState = psychState,
            lastSkippedTaskUndoAvailable = hasPendingSkipUndo,
            activeWorkContext = activeWorkContext,
            hiddenByContextCount = hiddenByContextCount,
            snoozedTasks = snoozedTasks,
            presets = allPresets,
            activePreset = activePreset,
            isPresetCustomized = prefs.isPresetCustomized,
            effectiveCaffeineCutoffMinute = cutoffMin,
            topCoachingAction = topCoachingAction
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        FlowUiStateV2(isLoading = true)
    )

    fun applyPreset(presetId: String) {
        viewModelScope.launch {
            val repo = flowPresetRepository
            if (repo != null) {
                val applied = repo.applyPreset(presetId)
                _lastActionMessage.value = "Switched to ${applied.name}"
            } else {
                val preset = com.neuroflow.app.domain.flow.FlowPresetEngine.resolvePresetById(
                    com.neuroflow.app.data.local.entity.FlowPresetEntity.builtInSeedPresets(),
                    presetId
                )
                val current = preferencesDataStore.preferencesFlow.first()
                val (updated, slots) = com.neuroflow.app.domain.flow.FlowPresetEngine.applyPresetToPreferences(current, preset)
                preferencesDataStore.updatePreferences { updated }
                preferencesDataStore.updateProtectedTimeSlots(slots)
                _lastActionMessage.value = "Switched to ${preset.name}"
            }
            context?.let { runCatching { com.neuroflow.app.worker.FocusWidgetUpdateWorker.enqueueImmediateUpdate(it) } }
        }
    }

    fun saveCurrentAsCustomPreset(name: String, subtitle: String = "") {
        viewModelScope.launch {
            val repo = flowPresetRepository ?: return@launch
            val saved = repo.saveCurrentAsCustomPreset(name = name, subtitle = subtitle)
            _lastActionMessage.value = "Saved custom preset \"${saved.name}\""
        }
    }

    fun upsertCustomPreset(preset: com.neuroflow.app.data.local.entity.FlowPresetEntity, activate: Boolean = true) {
        viewModelScope.launch {
            val repo = flowPresetRepository ?: return@launch
            val saved = repo.upsertCustomPreset(preset, activate = activate)
            _lastActionMessage.value = if (activate) "Applied \"${saved.name}\"" else "Saved \"${saved.name}\""
        }
    }

    fun deleteCustomPreset(id: String) {
        viewModelScope.launch {
            val repo = flowPresetRepository ?: return@launch
            repo.deleteCustomPreset(id)
            _lastActionMessage.value = "Deleted custom preset"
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
                applyPreset(targetId)
            }
            com.neuroflow.app.domain.flow.CoachingActionType.START_TWO_MIN_DOORWAY -> {
                val targetId = action.targetTaskId ?: uiState.value.recommendedTask?.id ?: TaskEntity.TASK_UNTRACKED_FOCUS
                onStartDoorway(targetId)
            }
            com.neuroflow.app.domain.flow.CoachingActionType.APPLY_BURNOUT_SHIELD -> {
                applyTodayOnlyBurnoutShield(action.resetMinutes.coerceIn(10, 30))
            }
            com.neuroflow.app.domain.flow.CoachingActionType.ADD_PROTECTED_RESET -> {
                applyTodayOnlyBurnoutShield(action.resetMinutes.coerceIn(10, 30), label = "Protected Reset")
            }
            com.neuroflow.app.domain.flow.CoachingActionType.DEFER_HEAVY_AFTERNOON_TASKS -> {
                deferHeavyAfternoonTasksToTomorrow()
            }
            com.neuroflow.app.domain.flow.CoachingActionType.OPEN_CALCULATORS -> {
                onOpenCalculators()
            }
        }
    }

    private fun applyTodayOnlyBurnoutShield(durationMinutes: Int, label: String = "Burnout Recovery Shield") {
        viewModelScope.launch {
            val now = nowProvider()
            val zone = ZoneId.systemDefault()
            val zdt = Instant.ofEpochMilli(now).atZone(zone)
            val startMin = ((zdt.hour * 60 + zdt.minute + 10) / 5 * 5).coerceIn(0, 1420)
            val dayStart = zdt.toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()
            val existing = preferencesDataStore.preferencesFlow.first().protectedTimeSlots.toMutableList()
            val shieldSlot = ProtectedTimeSlot(
                id = "pts_shield_${now}",
                label = label,
                startMinuteOfDay = startMin,
                durationMinutes = durationMinutes.coerceIn(10, 60),
                recurrence = com.neuroflow.app.domain.model.PtsRecurrence.SPECIFIC_DATE,
                category = PtsCategory.BREAK,
                isEnabled = true,
                dateMillis = dayStart
            )
            existing.add(shieldSlot)
            preferencesDataStore.updateProtectedTimeSlots(existing)
            preferencesDataStore.markFirstWinCompleted()
            _lastActionMessage.value = "Protected ${durationMinutes}m recovery block added for today"
        }
    }

    private fun deferHeavyAfternoonTasksToTomorrow() {
        viewModelScope.launch {
            val now = nowProvider()
            val tomorrowStart = com.neuroflow.app.data.local.entity.startOfNextLocalDay(startOfLocalDay(now))
            val heavyToday = uiState.value.activeTasks.filter { task ->
                task.status == TaskStatus.ACTIVE &&
                    task.isSchedulableUserTask() &&
                    !task.isFrog &&
                    (task.energyLevel == EnergyLevel.HIGH ||
                        com.neuroflow.app.domain.scheduler.TaskBlockPlan.plannedMinutes(task) >= 45)
            }.take(3)
            heavyToday.forEach { task ->
                taskRepository.update(
                    task.copy(
                        scheduledDate = tomorrowStart,
                        scheduledTime = null,
                        updatedAt = now
                    )
                )
            }
            _lastActionMessage.value = if (heavyToday.isNotEmpty()) {
                "Deferred ${heavyToday.size} heavy task(s) to tomorrow's peak"
            } else {
                "No heavy tasks needed deferral"
            }
        }
    }

    fun logRestBreak(durationMinutes: Int) {
        val tapNow = nowProvider()
        val lastTap = recentBoosterTapMillis[com.neuroflow.app.domain.assistant.EnergyBoosterType.REST_BREAK.name] ?: 0L
        if (tapNow - lastTap < 3_000L) return
        recentBoosterTapMillis[com.neuroflow.app.domain.assistant.EnergyBoosterType.REST_BREAK.name] = tapNow
        viewModelScope.launch {
            val prefs = preferencesDataStore.preferencesFlow.first()
            val remaining = com.neuroflow.app.domain.assistant.EnergyBoosterEngine.remainingCooldownMinutes(
                type = com.neuroflow.app.domain.assistant.EnergyBoosterType.REST_BREAK,
                prefs = prefs,
                stimulants = uiState.value.stimulantDoses,
                naps = uiState.value.daytimeNaps,
                nowMillis = tapNow
            )
            if (remaining > 0) {
                val wait = com.neuroflow.app.domain.assistant.EnergyBoosterEngine.formatCooldownCompact(remaining)
                _lastActionMessage.value = "⏳ Rest break already active — next available in $wait"
                return@launch
            }
            val safe = durationMinutes.coerceIn(1, 240)
            val prevEnergy = uiState.value.energyUi?.availableEnergy ?: 50
            val currentBoost = uiState.value.currentEnergyBoostPoints
            preferencesDataStore.recordRestBreak(
                durationMinutes = safe,
                source = com.neuroflow.app.domain.assistant.RestBreakSource.MANUAL_CONFIRM,
                completedAtMillis = tapNow
            )
            val rawDelta = if (safe >= 15) 11 else 9
            val effectiveDelta = rawDelta.coerceAtMost((22 - currentBoost).coerceAtLeast(0))
            if (effectiveDelta > 0) {
                _energyBoostDeltaBanner.value = com.neuroflow.app.domain.assistant.EnergyBoostDeltaBanner(
                    boosterEmoji = "🌿",
                    boosterTitle = "${safe}m Rest Break",
                    previousEnergyPercent = prevEnergy,
                    newEnergyPercent = (prevEnergy + effectiveDelta).coerceAtMost(100),
                    deltaPoints = effectiveDelta,
                    createdAtMillis = tapNow
                )
            }
            val boostedEnergy = (prevEnergy + effectiveDelta).coerceAtMost(100)
            val wokenCount = wakeDrainingCooldownsIfEligible(boostedEnergy, tapNow)
            val wakeSuffix = if (wokenCount > 0) " · $wokenCount snoozed task(s) unlocked" else ""
            _lastActionMessage.value = "🌿 ${safe}m rest logged — energy curve & burnout pressure updated$wakeSuffix"
        }
    }

    fun togglePreviewEnergyBooster(rec: com.neuroflow.app.domain.assistant.EnergyBoosterRecommendation) {
        val next = if (_previewedBooster.value?.id == rec.id) null else rec
        _previewedBooster.value = next
        if (next != null && _simulationState.value.isActive) {
            _simulationState.value = SimulationState(isActive = false)
        }
    }

    fun clearBoosterPreview() {
        _previewedBooster.value = null
    }

    fun completeEnergyBooster(rec: com.neuroflow.app.domain.assistant.EnergyBoosterRecommendation) {
        val tapNow = nowProvider()
        val lastTap = recentBoosterTapMillis[rec.type.name] ?: 0L
        if (tapNow - lastTap < 3_000L) return
        recentBoosterTapMillis[rec.type.name] = tapNow
        viewModelScope.launch {
            val now = tapNow
            val prefs = preferencesDataStore.preferencesFlow.first()
            val remaining = com.neuroflow.app.domain.assistant.EnergyBoosterEngine.remainingCooldownMinutes(
                type = rec.type,
                prefs = prefs,
                stimulants = uiState.value.stimulantDoses,
                naps = uiState.value.daytimeNaps,
                nowMillis = now
            )
            if (remaining > 0) {
                val wait = com.neuroflow.app.domain.assistant.EnergyBoosterEngine.formatCooldownCompact(remaining)
                _lastActionMessage.value = "⏳ ${rec.title} already logged — available again in $wait"
                return@launch
            }
            val prevEnergy = uiState.value.energyUi?.availableEnergy ?: 50
            val currentBoost = uiState.value.currentEnergyBoostPoints
            when (rec.type) {
                com.neuroflow.app.domain.assistant.EnergyBoosterType.HYDRATION -> {
                    preferencesDataStore.recordHydrationDrink(nowMillis = now)
                }
                com.neuroflow.app.domain.assistant.EnergyBoosterType.BALANCED_SNACK -> {
                    preferencesDataStore.recordPhysiologicalEvent(
                        type = PhysiologicalEventType.SNACK,
                        timestampMillis = now,
                        durationMinutes = rec.durationMinutes
                    )
                }
                com.neuroflow.app.domain.assistant.EnergyBoosterType.MEAL_REFUEL -> {
                    preferencesDataStore.recordPhysiologicalEvent(
                        type = PhysiologicalEventType.MEAL,
                        timestampMillis = now,
                        durationMinutes = rec.durationMinutes
                    )
                }
                com.neuroflow.app.domain.assistant.EnergyBoosterType.SUNLIGHT_WALK -> {
                    preferencesDataStore.recordPhysiologicalEvent(
                        type = PhysiologicalEventType.SUNLIGHT_WALK,
                        timestampMillis = now,
                        durationMinutes = rec.durationMinutes
                    )
                }
                com.neuroflow.app.domain.assistant.EnergyBoosterType.REST_BREAK -> {
                    preferencesDataStore.recordRestBreak(
                        durationMinutes = rec.durationMinutes,
                        source = com.neuroflow.app.domain.assistant.RestBreakSource.MANUAL_CONFIRM,
                        completedAtMillis = now
                    )
                }
                com.neuroflow.app.domain.assistant.EnergyBoosterType.POWER_NAP -> {
                    preferencesDataStore.recordPhysiologicalEvent(
                        type = PhysiologicalEventType.NAP,
                        timestampMillis = now,
                        durationMinutes = rec.durationMinutes
                    )
                }
                com.neuroflow.app.domain.assistant.EnergyBoosterType.SHORT_WORKOUT -> {
                    preferencesDataStore.recordPhysiologicalEvent(
                        type = PhysiologicalEventType.WORKOUT,
                        timestampMillis = now,
                        durationMinutes = rec.durationMinutes,
                        intensity = 0.85
                    )
                }
                com.neuroflow.app.domain.assistant.EnergyBoosterType.SMART_CAFFEINE -> {
                    preferencesDataStore.recordStimulantDose(
                        type = StimulantType.CAFFEINE,
                        doseMg = 95.0,
                        timestampMillis = now
                    )
                }
                com.neuroflow.app.domain.assistant.EnergyBoosterType.SLEEP_WIND_DOWN -> {
                    preferencesDataStore.recordPhysiologicalEvent(
                        type = PhysiologicalEventType.WIND_DOWN,
                        timestampMillis = now,
                        durationMinutes = rec.durationMinutes
                    )
                }
            }
            preferencesDataStore.recordBoosterCompleted(type = rec.type, nowMillis = now)
            preferencesDataStore.markFirstWinCompleted()
            _previewedBooster.value = null
            if (rec.type != com.neuroflow.app.domain.assistant.EnergyBoosterType.SLEEP_WIND_DOWN) {
                val isDirectImpulse = rec.type in setOf(
                    com.neuroflow.app.domain.assistant.EnergyBoosterType.HYDRATION,
                    com.neuroflow.app.domain.assistant.EnergyBoosterType.BALANCED_SNACK,
                    com.neuroflow.app.domain.assistant.EnergyBoosterType.SUNLIGHT_WALK,
                    com.neuroflow.app.domain.assistant.EnergyBoosterType.REST_BREAK
                )
                val delta = if (isDirectImpulse) {
                    rec.predictedBoostPoints.coerceAtLeast(4).coerceAtMost((22 - currentBoost).coerceAtLeast(0))
                } else {
                    rec.predictedBoostPoints.coerceAtLeast(4)
                }
                if (delta > 0) {
                    _energyBoostDeltaBanner.value = com.neuroflow.app.domain.assistant.EnergyBoostDeltaBanner(
                        boosterEmoji = rec.emoji,
                        boosterTitle = rec.title,
                        previousEnergyPercent = prevEnergy,
                        newEnergyPercent = (prevEnergy + delta).coerceAtMost(100),
                        deltaPoints = delta,
                        createdAtMillis = now
                    )
                }
            }
            val boostedEnergy = (prevEnergy + rec.predictedBoostPoints.coerceAtLeast(6)).coerceAtMost(100)
            val wokenCount = if (rec.type != com.neuroflow.app.domain.assistant.EnergyBoosterType.SLEEP_WIND_DOWN) {
                wakeDrainingCooldownsIfEligible(boostedEnergy, now)
            } else 0
            val wakeSuffix = if (wokenCount > 0) " · $wokenCount snoozed task(s) unlocked" else ""
            _lastActionMessage.value = "${rec.emoji} ${rec.title} logged — live energy curve updated!$wakeSuffix"
        }
    }

    fun skipEnergyBooster(rec: com.neuroflow.app.domain.assistant.EnergyBoosterRecommendation) {
        viewModelScope.launch {
            val now = nowProvider()
            preferencesDataStore.recordBoosterSkipped(type = rec.type, nowMillis = now)
            if (_previewedBooster.value?.id == rec.id) {
                _previewedBooster.value = null
            }
            _lastActionMessage.value = "Got it — hiding ${rec.title} for a few hours"
        }
    }

    fun dismissEnergyBoostDeltaBanner() {
        _energyBoostDeltaBanner.value = null
    }

    fun refreshUnlockedScheduleAfterBoost() {
        _energyBoostDeltaBanner.value = null
        val appContext = context ?: return
        runCatching {
            androidx.work.WorkManager.getInstance(appContext).enqueueUniqueWork(
                "${com.neuroflow.app.worker.ScheduleAutoTasksWorker.WORK_NAME}_energy_boost_refresh",
                androidx.work.ExistingWorkPolicy.REPLACE,
                com.neuroflow.app.worker.ScheduleAutoTasksWorker.buildOneTimeWorkRequest(forceReplan = true)
            )
            _lastActionMessage.value = "⚡ Refreshing unlocked schedule to match your boosted energy"
        }
    }

    fun openDailyBlueprint(dateMillis: Long = nowProvider()) {
        viewModelScope.launch {
            _isBlueprintLoading.value = true
            try {
                val orchestrator = dailyBlueprintOrchestrator
                if (orchestrator != null) {
                    val blueprint = orchestrator.generateBlueprint(dateMillis)
                    _dailyBlueprint.value = blueprint
                    _blueprintIncludedTaskIds.value = blueprint.items.map { it.task.id }.toSet()
                }
            } catch (e: Exception) {
                _lastActionMessage.value = "Unable to build daily blueprint. Please try again."
            } finally {
                _isBlueprintLoading.value = false
            }
        }
    }

    fun toggleBlueprintTask(taskId: String, isIncluded: Boolean) {
        val current = _blueprintIncludedTaskIds.value.toMutableSet()
        val blueprint = _dailyBlueprint.value
        val baseId = com.neuroflow.app.domain.scheduler.SchedulableTaskMapper.cleanSplitTaskId(taskId)
        val groupIds = blueprint?.items
            ?.map { it.task.id }
            ?.filter { com.neuroflow.app.domain.scheduler.SchedulableTaskMapper.cleanSplitTaskId(it) == baseId }
            ?.ifEmpty { listOf(taskId) }
            ?: listOf(taskId)
        if (isIncluded) {
            current.addAll(groupIds)
        } else {
            current.removeAll(groupIds.toSet())
        }
        _blueprintIncludedTaskIds.value = current
    }

    fun applyDailyBlueprint() {
        viewModelScope.launch {
            val blueprint = _dailyBlueprint.value ?: return@launch
            val orchestrator = dailyBlueprintOrchestrator ?: return@launch
            val included = _blueprintIncludedTaskIds.value
            val result = orchestrator.applyBlueprint(blueprint, included)
            _lastActionMessage.value = "Scheduled ${result.committedCount} tasks"
            _dailyBlueprint.value = null
        }
    }

    fun dismissDailyBlueprint() {
        _dailyBlueprint.value = null
    }

    fun toggleSimulationMode(active: Boolean? = null) {
        val current = _simulationState.value
        val newActive = active ?: !current.isActive
        if (!newActive) {
            _simulationState.value = SimulationState(isActive = false)
        } else {
            _previewedBooster.value = null
            _simulationState.value = current.copy(isActive = true)
        }
    }

    fun toggleSimulatedLever(leverType: SimulationLeverType) {
        val current = _simulationState.value
        val now = nowProvider()
        val zone = ZoneId.systemDefault()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()

        val newNaps = current.simulatedNaps.toMutableList()
        val newStimulants = current.simulatedStimulants.toMutableList()
        val newImpulses = current.simulatedImpulses.toMutableList()
        var newBedtimeDelta = current.simulatedBedtimeDeltaMinutes

        when (leverType) {
            SimulationLeverType.NAP -> {
                if (newNaps.isNotEmpty()) {
                    newNaps.clear()
                } else {
                    val dipStart = today.atTime(LocalTime.of(13, 30)).atZone(zone).toInstant().toEpochMilli()
                    val napStart = if (now < dipStart) dipStart else now + 5 * 60_000L
                    newNaps.add(DaytimeNapBout(napStart, napStart + 20 * 60_000L))
                }
            }
            SimulationLeverType.CAFFEINE -> {
                if (newStimulants.isNotEmpty()) {
                    newStimulants.clear()
                } else {
                    newStimulants.add(StimulantDoseBout(now, 100.0, StimulantType.CAFFEINE))
                }
            }
            SimulationLeverType.WALK -> {
                if (newImpulses.isNotEmpty()) {
                    newImpulses.clear()
                } else {
                    val walkStartMin = Instant.ofEpochMilli(now).atZone(zone).hour * 60 + Instant.ofEpochMilli(now).atZone(zone).minute
                    newImpulses.add(
                        CognitiveBlockWindow(
                            startMinuteOfDay = walkStartMin,
                            endMinuteOfDay = walkStartMin + 30,
                            category = CognitiveBlockCategory.EXERCISE,
                            intensity = 1.0,
                            label = "Walk",
                            explicitStartMillis = now,
                            explicitEndMillis = now + 30 * 60_000L
                        )
                    )
                }
            }
            SimulationLeverType.BEDTIME -> {
                newBedtimeDelta = if (newBedtimeDelta > 0) 0 else 45
            }
        }

        val baseTimeline = uiState.value.energyTimeline.ifEmpty {
            val dayStart = today.atStartOfDay(zone).toInstant().toEpochMilli()
            val wakeTime = dayStart + 7 * 3600_000L
            circadianEnergyService.projectDayTimeline(dayStart, wakeTime, 480, 15, zone)
        }
        val dayStart = today.atStartOfDay(zone).toInstant().toEpochMilli()
        val wakeTime = baseTimeline.firstOrNull()?.timestampMillis ?: (dayStart + 7 * 3600_000L)
        val sleepDuration = uiState.value.normalizedSleepDurationMinutes.takeIf { it in 60..960 } ?: 480

        val outcome = if (newNaps.isNotEmpty() || newStimulants.isNotEmpty() || newImpulses.isNotEmpty() || newBedtimeDelta > 0) {
            circadianEnergyService.simulateDayInterventions(
                baseTimeline = baseTimeline,
                dayStartMillis = dayStart,
                wakeTimeMillis = wakeTime,
                lastSleepDurationMinutes = sleepDuration,
                stepMinutes = 15,
                zoneId = zone,
                simulatedNaps = newNaps,
                simulatedStimulants = newStimulants,
                simulatedImpulses = newImpulses,
                simulatedBedtimeDeltaMinutes = newBedtimeDelta,
                activeBlocks = uiState.value.dailyCognitiveBlocks
            )
        } else null

        _simulationState.value = current.copy(
            isActive = true,
            simulatedNaps = newNaps,
            simulatedStimulants = newStimulants,
            simulatedImpulses = newImpulses,
            simulatedBedtimeDeltaMinutes = newBedtimeDelta,
            outcome = outcome
        )
    }

    fun resetSimulation() {
        _simulationState.value = SimulationState(isActive = false)
    }

    fun applySimulationToPlan() {
        val current = _simulationState.value
        val now = nowProvider()
        val zone = ZoneId.systemDefault()

        viewModelScope.launch {
            val existingSlots = preferencesDataStore.preferencesFlow.first().protectedTimeSlots.toMutableList()

            if (current.simulatedNaps.isNotEmpty()) {
                val nap = current.simulatedNaps.first()
                val napZdt = Instant.ofEpochMilli(nap.startMillis).atZone(zone)
                val startMin = napZdt.hour * 60 + napZdt.minute
                val napSlot = ProtectedTimeSlot(
                    id = "pts_nap_${System.currentTimeMillis()}",
                    label = "Power Nap",
                    startMinuteOfDay = startMin,
                    durationMinutes = nap.durationMinutes,
                    category = PtsCategory.BREAK,
                    isEnabled = true,
                    dateMillis = napZdt.toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()
                )
                existingSlots.add(napSlot)
            }

            if (current.simulatedImpulses.isNotEmpty()) {
                val walk = current.simulatedImpulses.first()
                val walkZdt = Instant.ofEpochMilli(walk.startMillis).atZone(zone)
                val startMin = walkZdt.hour * 60 + walkZdt.minute
                val walkSlot = ProtectedTimeSlot(
                    id = "pts_walk_${System.currentTimeMillis()}",
                    label = "Energy Walk",
                    startMinuteOfDay = startMin,
                    durationMinutes = 30,
                    category = PtsCategory.BREAK,
                    isEnabled = true,
                    dateMillis = walkZdt.toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()
                )
                existingSlots.add(walkSlot)
            }

            if (current.simulatedNaps.isNotEmpty() || current.simulatedImpulses.isNotEmpty()) {
                preferencesDataStore.updateProtectedTimeSlots(existingSlots)
            }

            if (current.simulatedBedtimeDeltaMinutes > 0) {
                preferencesDataStore.updatePreferences { prefs ->
                    val newHour = ((prefs.sleepHour * 60 - current.simulatedBedtimeDeltaMinutes) / 60).coerceIn(18, 23)
                    prefs.copy(sleepHour = newHour)
                }
            }

            // Hypothetical caffeine simulations are preview-only and MUST NEVER log real stimulant intake.
            val hasAppliedChanges = current.simulatedNaps.isNotEmpty() ||
                current.simulatedImpulses.isNotEmpty() ||
                current.simulatedBedtimeDeltaMinutes > 0

            _simulationState.value = SimulationState(isActive = false)
            if (hasAppliedChanges) {
                _lastActionMessage.value = if (current.simulatedStimulants.isNotEmpty()) {
                    "Applied plan adjustments (caffeine preview was not logged)"
                } else {
                    "Applied simulated plan adjustments ⚡"
                }
            } else if (current.simulatedStimulants.isNotEmpty()) {
                _lastActionMessage.value = "Caffeine preview cleared — log real doses manually in Bio Log"
            }
        }
    }

    fun addTask(task: TaskEntity) {
        viewModelScope.launch {
            val dayStart = com.neuroflow.app.data.local.entity.startOfLocalDay(System.currentTimeMillis())
            val boundTask = when {
                task.scheduledTime != null && task.scheduledTime >= com.neuroflow.app.data.local.entity.ONE_DAY_MILLIS -> {
                    val epochStart = com.neuroflow.app.data.local.entity.startOfLocalDay(task.scheduledTime)
                    val timeOffset = task.scheduledTime - epochStart
                    task.copy(
                        scheduledDate = epochStart,
                        scheduledTime = timeOffset,
                        habitDate = if (task.recurrence != com.neuroflow.app.domain.model.Recurrence.NONE) epochStart else task.habitDate
                    )
                }
                task.scheduledDate != null -> {
                    if (task.recurrence != com.neuroflow.app.domain.model.Recurrence.NONE && task.habitDate == null) {
                        task.copy(habitDate = task.scheduledDate)
                    } else {
                        task
                    }
                }
                task.recurrence != com.neuroflow.app.domain.model.Recurrence.NONE -> {
                    task.copy(
                        scheduledDate = dayStart,
                        habitDate = dayStart
                    )
                }
                task.scheduledTime != null -> {
                    // Intraday timed task without date: anchor to dayStart
                    task.copy(
                        scheduledDate = dayStart,
                        habitDate = if (task.recurrence != com.neuroflow.app.domain.model.Recurrence.NONE) dayStart else task.habitDate
                    )
                }
                else -> task
            }
            val (deadDate, deadTime) = if (boundTask.deadlineTime != null && boundTask.deadlineTime >= com.neuroflow.app.data.local.entity.ONE_DAY_MILLIS) {
                val dDay = com.neuroflow.app.data.local.entity.startOfLocalDay(boundTask.deadlineTime)
                dDay to (boundTask.deadlineTime - dDay)
            } else {
                boundTask.deadlineDate to boundTask.deadlineTime
            }
            val finalTask = boundTask.copy(deadlineDate = deadDate, deadlineTime = deadTime)
            taskRepository.insert(finalTask)
            val newTags = (finalTask.tags.split(",") + finalTask.contextTag).map { it.trim().removePrefix("#").removePrefix("@") }.filter { it.isNotBlank() }
            if (newTags.isNotEmpty()) {
                preferencesDataStore.mergeTagCatalog(newTags)
            }
            calendarSyncRepository?.handleTaskStateChanged(finalTask)
            if (finalTask.quadrant != Quadrant.ELIMINATE && finalTask.status == TaskStatus.ACTIVE) {
                context?.let { AutonomyNudgeEngine.scheduleNudge(it, finalTask) }
            }
        }
    }

    fun logStimulant(type: StimulantType, timestampMillis: Long = nowProvider()) {
        viewModelScope.launch {
            val safeTs = timestampMillis.coerceAtMost(nowProvider())
            preferencesDataStore.recordStimulantDose(type = type, timestampMillis = safeTs)
            val label = when (type) {
                StimulantType.CAFFEINE -> "Caffeine ☕"
                StimulantType.GREEN_TEA_L_THEANINE -> "Green Tea 🍵"
                StimulantType.PRESCRIPTION_STIMULANT_IR -> "Meds IR 💊"
                StimulantType.PRESCRIPTION_STIMULANT_XR -> "Meds XR 💊"
            }
            val currentEnergy = uiState.value.energyUi?.availableEnergy ?: 55
            val wokenCount = wakeDrainingCooldownsIfEligible((currentEnergy + 14).coerceAtMost(100), safeTs)
            val wakeSuffix = if (wokenCount > 0) " · $wokenCount snoozed task(s) unlocked" else ""
            val timeStr = com.neuroflow.app.domain.assistant.SmartAssistantCodecs.formatTimestampShort(safeTs)
            _lastActionMessage.value = "$label logged for $timeStr — Energy curve updated$wakeSuffix"
        }
    }

    fun undoLogStimulant() {
        viewModelScope.launch {
            val undone = preferencesDataStore.undoLastStimulantDose()
            if (undone) {
                _lastActionMessage.value = "Undone: Removed last stimulant dose ↩️"
            } else {
                _lastActionMessage.value = null
            }
        }
    }

    fun clearAllStimulants() {
        viewModelScope.launch {
            preferencesDataStore.clearStimulantLogs()
            _lastActionMessage.value = "Cleared all logged stimulants 🧹"
        }
    }

    fun removeStimulantDose(timestampMillis: Long, type: StimulantType? = null) {
        viewModelScope.launch {
            val typeStr = type?.name
            val removed = preferencesDataStore.removeStimulantDose(timestampMillis, typeStr)
            if (removed) {
                _lastActionMessage.value = "Removed stimulant dose 🗑️"
            }
        }
    }

    fun updateStimulantDoseTimestamp(
        oldTimestampMillis: Long,
        type: StimulantType,
        newTimestampMillis: Long
    ) {
        viewModelScope.launch {
            val safeTs = newTimestampMillis.coerceAtMost(nowProvider())
            val updated = preferencesDataStore.updateStimulantDoseTimestamp(
                oldTimestampMillis = oldTimestampMillis,
                type = type.name,
                newTimestampMillis = safeTs
            )
            if (updated) {
                val timeStr = com.neuroflow.app.domain.assistant.SmartAssistantCodecs.formatTimestampShort(safeTs)
                _lastActionMessage.value = "Updated dose time to $timeStr ✓"
            }
        }
    }

    fun logPhysiologicalEvent(type: PhysiologicalEventType, timestampMillis: Long = nowProvider()) {
        val tapNow = nowProvider()
        val isCustomPastTime = kotlin.math.abs(tapNow - timestampMillis) >= 2 * 60_000L
        val key = "phys_${type.name}"
        val lastTap = recentBoosterTapMillis[key] ?: 0L
        if (!isCustomPastTime && tapNow - lastTap < 3_000L) return
        recentBoosterTapMillis[key] = tapNow
        viewModelScope.launch {
            val now = tapNow
            val safeTs = timestampMillis.coerceAtMost(now)
            val prefs = preferencesDataStore.preferencesFlow.first()
            if (!isCustomPastTime) {
                val remaining = com.neuroflow.app.domain.assistant.EnergyBoosterEngine.remainingCooldownMinutesForEvent(
                    type = type,
                    prefs = prefs,
                    naps = uiState.value.daytimeNaps,
                    nowMillis = now
                )
                if (remaining > 0) {
                    val wait = com.neuroflow.app.domain.assistant.EnergyBoosterEngine.formatCooldownCompact(remaining)
                    _lastActionMessage.value = "⏳ Already logged recently — available again in $wait"
                    return@launch
                }
            }
            when (type) {
                PhysiologicalEventType.HYDRATION -> {
                    preferencesDataStore.recordHydrationDrink(nowMillis = safeTs)
                }
                PhysiologicalEventType.REST_BREAK -> {
                    preferencesDataStore.recordRestBreak(
                        durationMinutes = 10,
                        source = com.neuroflow.app.domain.assistant.RestBreakSource.MANUAL_CONFIRM,
                        completedAtMillis = safeTs
                    )
                }
                else -> {
                    preferencesDataStore.recordPhysiologicalEvent(type, timestampMillis = safeTs)
                }
            }
            val label = when (type) {
                PhysiologicalEventType.MEAL -> "Meal 🍽️"
                PhysiologicalEventType.WORKOUT -> "Workout 🏃"
                PhysiologicalEventType.NAP -> "20m Power Nap 💤"
                PhysiologicalEventType.SNACK -> "Balanced Snack 🥜"
                PhysiologicalEventType.HYDRATION -> "Hydration 💧"
                PhysiologicalEventType.SUNLIGHT_WALK -> "Sunlight Walk ☀️"
                PhysiologicalEventType.REST_BREAK -> "10m Rest Break 🌿"
                PhysiologicalEventType.WIND_DOWN -> "Sleep Wind-Down 🌙"
            }
            val boosterLift = when (type) {
                PhysiologicalEventType.NAP -> 18
                PhysiologicalEventType.WORKOUT, PhysiologicalEventType.SUNLIGHT_WALK -> 14
                PhysiologicalEventType.REST_BREAK, PhysiologicalEventType.MEAL, PhysiologicalEventType.SNACK -> 10
                else -> 0
            }
            val wokenCount = if (boosterLift > 0) {
                val baseEnergy = uiState.value.energyUi?.availableEnergy ?: 55
                wakeDrainingCooldownsIfEligible((baseEnergy + boosterLift).coerceAtMost(100), safeTs)
            } else 0
            val wakeSuffix = if (wokenCount > 0) " · $wokenCount snoozed task(s) unlocked" else ""
            val timeStr = com.neuroflow.app.domain.assistant.SmartAssistantCodecs.formatTimestampShort(safeTs)
            _lastActionMessage.value = "$label logged for $timeStr — Curve updated$wakeSuffix"
        }
    }

    fun updatePhysiologicalEventTimestamp(
        type: PhysiologicalEventType,
        oldTimestampMillis: Long,
        newTimestampMillis: Long
    ) {
        viewModelScope.launch {
            val safeTs = newTimestampMillis.coerceAtMost(nowProvider())
            val updated = preferencesDataStore.updatePhysiologicalEventTimestamp(
                type = type,
                oldTimestampMillis = oldTimestampMillis,
                newTimestampMillis = safeTs
            )
            if (updated) {
                recentBoosterTapMillis.clear()
                val timeStr = com.neuroflow.app.domain.assistant.SmartAssistantCodecs.formatTimestampShort(safeTs)
                _lastActionMessage.value = "Updated time to $timeStr ✓"
            }
        }
    }

    fun removePhysiologicalEvent(type: PhysiologicalEventType, timestampMillis: Long) {
        viewModelScope.launch {
            val removed = preferencesDataStore.removePhysiologicalEvent(type, timestampMillis)
            if (removed) {
                recentBoosterTapMillis.clear()
                _lastActionMessage.value = "Removed bio log 🗑️"
            }
        }
    }

    fun undoLogPhysiologicalEvent() {
        viewModelScope.launch {
            val undone = preferencesDataStore.undoLastPhysiologicalEvent()
            if (undone) {
                recentBoosterTapMillis.clear()
                _lastActionMessage.value = "Undone: Removed last physiological event ↩️"
            } else {
                _lastActionMessage.value = null
            }
        }
    }

    fun clearAllPhysiologicalEvents() {
        viewModelScope.launch {
            recentBoosterTapMillis.clear()
            preferencesDataStore.clearPhysiologicalLogs()
            _lastActionMessage.value = "Cleared all physiological events 🧹"
        }
    }

    fun addTaskFromNote(
        synthesis: com.neuroflow.app.domain.service.QuickNoteSynthesis,
        rawContent: String
    ) {
        viewModelScope.launch {
            val fullText = if (synthesis.extractedTaskTitle.isNotBlank()) "${synthesis.extractedTaskTitle}: $rawContent" else rawContent
            val inferred = TaskInferenceEngine.inferFromInput(fullText)
            val now = System.currentTimeMillis()
            val todayStart = com.neuroflow.app.data.local.entity.startOfLocalDay(now)
            val tagsCombined = (synthesis.tags + inferred.contextTags).distinct().filter { it.isNotBlank() }.joinToString(",")
            val contextTag = inferred.contextTags.firstOrNull().orEmpty()
            val stepList: List<com.neuroflow.app.domain.model.StepByStepPlanStep> = if (synthesis.firstActionStep.isNotBlank()) {
                listOf(com.neuroflow.app.domain.model.StepByStepPlanStep(synthesis.firstActionStep, completed = false))
            } else emptyList()
            val ifThenPlanStr = if (stepList.isNotEmpty()) {
                com.neuroflow.app.domain.model.StepByStepPlanCodec.serialize(stepList)
            } else ""

            val rawScheduledTime = inferred.scheduledTime
            val (schedDate, schedTime) = if (rawScheduledTime != null && rawScheduledTime >= com.neuroflow.app.data.local.entity.ONE_DAY_MILLIS) {
                val sDay = com.neuroflow.app.data.local.entity.startOfLocalDay(rawScheduledTime)
                sDay to (rawScheduledTime - sDay)
            } else {
                (inferred.scheduledDate ?: todayStart) to rawScheduledTime
            }

            val rawDeadlineTime = inferred.deadlineTime
            val (deadDate, deadTime) = if (rawDeadlineTime != null && rawDeadlineTime >= com.neuroflow.app.data.local.entity.ONE_DAY_MILLIS) {
                val dDay = com.neuroflow.app.data.local.entity.startOfLocalDay(rawDeadlineTime)
                dDay to (rawDeadlineTime - dDay)
            } else {
                inferred.deadlineDate to rawDeadlineTime
            }

            val newTask = TaskEntity(
                title = synthesis.extractedTaskTitle.ifBlank { inferred.sanitizedTitle.ifBlank { "Quick Task" } },
                description = rawContent,
                estimatedDurationMinutes = if (synthesis.estimatedMinutes > 0) synthesis.estimatedMinutes else inferred.durationMinutes,
                priority = inferred.priority,
                energyLevel = inferred.energyDemand,
                taskType = inferred.taskType,
                quadrant = inferred.quadrant,
                tags = tagsCombined,
                contextTag = contextTag,
                ifThenPlan = ifThenPlanStr,
                scheduledDate = schedDate,
                scheduledTime = schedTime,
                deadlineDate = deadDate,
                deadlineTime = deadTime,
                isFrog = inferred.isFrog,
                createdAt = now,
                updatedAt = now
            )
            taskRepository.insert(newTask)
            val newTags = (newTask.tags.split(",") + newTask.contextTag).map { it.trim().removePrefix("#").removePrefix("@") }.filter { it.isNotBlank() }
            if (newTags.isNotEmpty()) {
                preferencesDataStore.mergeTagCatalog(newTags)
            }
            calendarSyncRepository?.handleTaskStateChanged(newTask)
            if (newTask.quadrant != Quadrant.ELIMINATE && newTask.status == TaskStatus.ACTIVE) {
                context?.let { AutonomyNudgeEngine.scheduleNudge(it, newTask) }
            }
            _lastActionMessage.value = "Created task from note: ${newTask.title.take(24)} ⚡"
        }
    }

    fun addTaskFromNote(title: String, content: String) {
        val inferred = TaskInferenceEngine.inferFromInput(if (title.isNotBlank()) "$title: $content" else content)
        val syn = com.neuroflow.app.domain.service.QuickNoteSynthesis(
            extractedTaskTitle = title.trim().ifBlank { inferred.sanitizedTitle.ifBlank { content.take(35) } },
            suggestedCategory = inferred.taskType.name,
            estimatedMinutes = inferred.durationMinutes,
            tags = inferred.contextTags,
            firstActionStep = ""
        )
        addTaskFromNote(syn, content)
    }

    fun shiftTaskToPeak(task: TaskEntity, nowMillis: Long = System.currentTimeMillis()) {
        viewModelScope.launch {
            val prefs = preferencesDataStore.preferencesFlow.first()
            val summary = uiState.value.circadianSummary
            val manualPeak = if (prefs.manualPeakProfileEnabled) (prefs.manualPeakAnchorMinuteOfDay / 60).coerceIn(0, 23) else null
            val peakHour = manualPeak ?: summary?.peakWindowStartHour
                ?: (if (prefs.effectivePeakStart in 0..23) prefs.effectivePeakStart else prefs.peakEnergyStart).coerceIn(0, 23)
            val peakEndHour = if (manualPeak != null) ((manualPeak + 3) % 24) else (summary?.peakWindowEndHour ?: ((peakHour + 3) % 24))
            val dipEndHour = summary?.dipWindowEndHour ?: 16
            val usableEnergy = summary?.currentSnapshot?.usableEnergy ?: 60

            val now = nowMillis
            val cal = Calendar.getInstance().apply { timeInMillis = now }
            val currentHour = cal.get(Calendar.HOUR_OF_DAY)
            val todayStart = com.neuroflow.app.data.local.entity.startOfLocalDay(now)

            val baseDate = task.effectiveScheduledDateMillis()
                ?: (if (task.scheduledTime != null && task.scheduledTime >= com.neuroflow.app.data.local.entity.ONE_DAY_MILLIS) task.scheduledTime else now)
            val baseCal = Calendar.getInstance().apply {
                timeInMillis = baseDate
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            val baseDayStart = baseCal.timeInMillis

            val targetDate: Long
            val targetHour: Int
            val labelPrefix: String

            val isPeakActive = if (peakHour <= peakEndHour) currentHour in peakHour until peakEndHour else (currentHour >= peakHour || currentHour < peakEndHour)

            if (baseDayStart > todayStart) {
                // Future scheduled date: preserve future day and place at peak hour
                targetDate = baseDayStart
                targetHour = peakHour
                labelPrefix = "Peak Window"
            } else {
                // Today or overdue past task: schedule for today's active/future window, or tomorrow if passed
                val isPeakUpcoming = if (peakHour <= peakEndHour) currentHour < peakHour else (currentHour in peakEndHour until peakHour)
                if (isPeakUpcoming) {
                    targetDate = todayStart
                    targetHour = peakHour
                    labelPrefix = "Peak Window"
                } else if (isPeakActive) {
                    targetDate = todayStart
                    targetHour = currentHour
                    labelPrefix = "Peak Window"
                } else if (currentHour < 18 && usableEnergy >= 55) {
                    targetDate = todayStart
                    targetHour = maxOf(currentHour + 1, dipEndHour).coerceAtMost(17)
                    labelPrefix = "Afternoon Rebound"
                } else {
                    targetDate = com.neuroflow.app.data.local.entity.startOfNextLocalDay(todayStart)
                    targetHour = peakHour
                    labelPrefix = "Tomorrow's Peak"
                }
            }

            // BUG-AUDIT-010 Fix: Preserve minute/second precision from manual peak anchor minute
            val targetMinuteOfDay = if (targetHour == peakHour && prefs.manualPeakProfileEnabled) {
                prefs.manualPeakAnchorMinuteOfDay
            } else {
                targetHour * 60
            }
            val millisInDay = targetMinuteOfDay * 60_000L
            val formattedTime = if (targetMinuteOfDay % 60 != 0) {
                String.format(java.util.Locale.ROOT, "%d:%02d", targetMinuteOfDay / 60, targetMinuteOfDay % 60)
            } else {
                "${targetHour}:00"
            }
            val activeSuffix = if (targetDate == todayStart && isPeakActive && targetHour == currentHour) " Active" else ""
            val messageLabel = "$labelPrefix ($formattedTime$activeSuffix)"
            val updated = task.copy(
                scheduledDate = targetDate,
                scheduledTime = millisInDay,
                isAutoScheduled = false,
                isScheduleLocked = true,
                habitDate = if (task.recurrence != com.neuroflow.app.domain.model.Recurrence.NONE) targetDate else task.habitDate,
                updatedAt = System.currentTimeMillis()
            )
            taskRepository.update(updated)
            calendarSyncRepository?.handleTaskStateChanged(updated)
            if (updated.quadrant != Quadrant.ELIMINATE && updated.status == TaskStatus.ACTIVE) {
                context?.let { AutonomyNudgeEngine.scheduleNudge(it, updated) }
            }
            _lastActionMessage.value = "Shifted '${task.title.take(20)}' to $messageLabel ⚡"
        }
    }

    fun updateTask(task: TaskEntity) {
        viewModelScope.launch {
            taskRepository.update(task)
            val newTags = (task.tags.split(",") + task.contextTag).map { it.trim().removePrefix("#").removePrefix("@") }.filter { it.isNotBlank() }
            if (newTags.isNotEmpty()) {
                preferencesDataStore.mergeTagCatalog(newTags)
            }
            calendarSyncRepository?.handleTaskStateChanged(task)
            if (task.quadrant == Quadrant.ELIMINATE || task.status != TaskStatus.ACTIVE) {
                context?.let { AutonomyNudgeEngine.cancelNudge(it, task.id) }
            } else {
                context?.let { AutonomyNudgeEngine.scheduleNudge(it, task) }
            }
        }
    }

    fun deleteTask(task: TaskEntity) {
        viewModelScope.launch {
            taskRepository.delete(task)
            calendarSyncRepository?.deleteTaskEvent(task.id)
            context?.let { AutonomyNudgeEngine.cancelNudge(it, task.id) }
            _lastActionMessage.value = "Deleted '${task.title.take(24)}'"
        }
    }

    fun toggleMicroStep(taskId: String, stepIndex: Int) {
        viewModelScope.launch {
            val task = taskRepository.getById(taskId) ?: return@launch
            val roomSteps = taskRepository.getMicroSteps(task.id)
            if (stepIndex in roomSteps.indices) {
                taskRepository.toggleMicroStepCompleted(roomSteps[stepIndex])
            }
            val parsedPlan = StepByStepPlanCodec.parse(task.ifThenPlan).toMutableList()
            val updatedPlan = when {
                stepIndex in parsedPlan.indices -> {
                    val step = parsedPlan[stepIndex]
                    parsedPlan[stepIndex] = step.copy(completed = !step.completed)
                    parsedPlan
                }
                parsedPlan.isEmpty() && stepIndex in roomSteps.indices -> {
                    roomSteps.mapIndexed { idx, entity ->
                        StepByStepPlanStep(
                            text = entity.title,
                            completed = if (idx == stepIndex) !entity.isCompleted else entity.isCompleted
                        )
                    }
                }
                else -> parsedPlan
            }
            if (updatedPlan.isNotEmpty()) {
                val serialized = StepByStepPlanCodec.serialize(updatedPlan)
                if (serialized != task.ifThenPlan) {
                    taskRepository.update(
                        task.copy(
                            ifThenPlan = serialized,
                            updatedAt = System.currentTimeMillis()
                        )
                    )
                }
            }
        }
    }

    fun setWorkContextPreset(preset: com.neuroflow.app.domain.ml.WorkContextPreset) {
        viewModelScope.launch {
            val current = uiState.value.activeWorkContext
            val next = if (preset != com.neuroflow.app.domain.ml.WorkContextPreset.ANYWHERE && preset == current) {
                com.neuroflow.app.domain.ml.WorkContextPreset.ANYWHERE
            } else {
                preset
            }
            preferencesDataStore.saveActiveWorkContextPreset(next.name)
        }
    }

    fun recordPickedInstead(chosenTask: TaskEntity) {
        val bypassedHero = uiState.value.recommendedTask ?: return
        if (bypassedHero.id == chosenTask.id) return
        viewModelScope.launch {
            val now = nowProvider()
            val zone = ZoneId.systemDefault()
            val prefs = preferencesDataStore.preferencesFlow.first()
            val currentUi = uiState.value
            val phase = currentUi.circadianSummary?.currentSnapshot?.phase
                ?: com.neuroflow.app.domain.service.EnergyPhase.PEAK
            val availableEnergy = currentUi.energyUi?.availableEnergy ?: 60
            val fatigueChosen = (currentUi.fatigueScoresByTaskId[chosenTask.id]?.fatigueIndex ?: 0.30) * 100.0
            val fatigueBypassed = (currentUi.fatigueScoresByTaskId[bypassedHero.id]?.fatigueIndex ?: 0.30) * 100.0
            val targetDeep = prefs.dailyDeepWorkTargetMinutes.coerceAtLeast(60).toDouble()
            val remainingBudget = currentUi.circadianEnergySummary?.cognitiveBudgetMinutesRemaining
            val dayProgressRatio = if (remainingBudget != null) {
                ((targetDeep - remainingBudget.toDouble()) / targetDeep).coerceIn(0.0, 1.0)
            } else 0.0

            val updatedMl = NextUpMlEngine.recordPickedInstead(
                mlState = NextUpMlEngine.parseState(prefs.nextUpMlStateJson, now),
                chosenTask = chosenTask,
                bypassedTask = bypassedHero,
                availableEnergy = availableEnergy,
                phase = phase,
                fatigueScoreChosen = fatigueChosen,
                fatigueScoreBypassed = fatigueBypassed,
                dayProgressRatio = dayProgressRatio,
                moodJson = prefs.dailyWillpowerMoodJson,
                nowMillis = now,
                wakeHour = prefs.wakeUpHour,
                zoneId = zone,
                contextSnapshot = buildLiveMlContextSnapshot(currentUi, prefs)
            )
            preferencesDataStore.saveNextUpMlStateJson(NextUpMlEngine.serializeState(updatedMl))
        }
    }

    private fun buildLiveMlContextSnapshot(
        currentUi: FlowUiStateV2,
        prefs: UserPreferences
    ): com.neuroflow.app.domain.ml.MlContextSnapshot = com.neuroflow.app.domain.ml.MlContextSnapshot(
        sleepDebtHours = ((450 - currentUi.normalizedSleepDurationMinutes).coerceAtLeast(0)) / 60.0,
        activeCaffeineMg = currentUi.activePlasmaMg,
        isCrashWindow = currentUi.isCrashWindow,
        activeWorkContext = com.neuroflow.app.domain.ml.WorkContextPreset.fromName(prefs.activeWorkContextPreset),
        projectedTimeline = currentUi.dayTimeline
    )

    private suspend fun wakeDrainingCooldownsIfEligible(
        boostedEnergyPercent: Int,
        nowMillis: Long
    ): Int {
        val prefs = preferencesDataStore.preferencesFlow.first()
        val state = NextUpMlEngine.parseState(prefs.nextUpMlStateJson, nowMillis)
        val (updatedState, wokenIds) = NextUpMlEngine.refreshCooldownsAfterBooster(
            mlState = state,
            newUsableEnergy = boostedEnergyPercent.coerceIn(0, 100),
            nowMillis = nowMillis
        )
        if (wokenIds.isNotEmpty()) {
            preferencesDataStore.saveNextUpMlStateJson(NextUpMlEngine.serializeState(updatedState))
        }
        return wokenIds.size
    }

    fun setDailyMood(mood: WillpowerMood?) {
        viewModelScope.launch {
            val now = nowProvider()
            val currentManual = uiState.value.psychologicalState.manualMoodToday
            val targetMood = if (mood != null && mood == currentManual) null else mood
            val json = NextUpMlEngine.serializeMoodState(targetMood, now, ZoneId.systemDefault())
            preferencesDataStore.saveDailyWillpowerMoodJson(json)
        }
    }

    fun skipNextUpTask(task: TaskEntity, reason: SkipReason, autoBreakDown: Boolean = false) {
        viewModelScope.launch {
            val now = nowProvider()
            val zone = ZoneId.systemDefault()
            val prefs = preferencesDataStore.preferencesFlow.first()
            _lastCompletedTask.value = null
            _lastDeferredTask.value = null
            _lastSpawnedRecurringTaskId.value = null
            _pendingSkipUndoData = PendingSkipUndo(
                task = task,
                preSkipMlJson = prefs.nextUpMlStateJson,
                preSkipSchedulingRejectionsJson = prefs.schedulingRejectionsJson
            )
            _hasPendingSkipUndo.value = true

            val currentUi = uiState.value
            val phase = currentUi.circadianSummary?.currentSnapshot?.phase
                ?: com.neuroflow.app.domain.service.EnergyPhase.PEAK
            val availableEnergy = currentUi.energyUi?.availableEnergy ?: 60
            val fatigueScore = (currentUi.fatigueScoresByTaskId[task.id]?.fatigueIndex ?: 0.30) * 100.0
            val targetDeep = prefs.dailyDeepWorkTargetMinutes.coerceAtLeast(60).toDouble()
            val remainingBudget = currentUi.circadianEnergySummary?.cognitiveBudgetMinutesRemaining
            val dayProgressRatio = if (remainingBudget != null) {
                ((targetDeep - remainingBudget.toDouble()) / targetDeep).coerceIn(0.0, 1.0)
            } else 0.0

            val currentMlState = NextUpMlEngine.parseState(prefs.nextUpMlStateJson, now)
            val updatedMlState = NextUpMlEngine.recordSkip(
                mlState = currentMlState,
                task = task,
                reason = reason,
                availableEnergy = availableEnergy,
                phase = phase,
                fatigueScore = fatigueScore,
                dayProgressRatio = dayProgressRatio,
                moodJson = prefs.dailyWillpowerMoodJson,
                nowMillis = now,
                wakeHour = prefs.wakeUpHour,
                zoneId = zone,
                contextSnapshot = buildLiveMlContextSnapshot(currentUi, prefs)
            )
            preferencesDataStore.saveNextUpMlStateJson(NextUpMlEngine.serializeState(updatedMlState))
            logDecisionSnapshot(
                task = task,
                mlState = currentMlState,
                outcome = "SKIP_${reason.name}",
                currentUi = currentUi,
                prefs = prefs,
                nowMillis = now,
                zone = zone
            )

            // Bidirectional ML bridge (Next Up -> Plan Schedule Feedback):
            // Share overlapping time, energy, and place skip signals with SchedulingFeedbackStore.
            val currentHour = java.time.Instant.ofEpochMilli(now).atZone(zone).hour
            val bridgedReasonTag: String? = when (reason) {
                SkipReason.WRONG_TIME_OF_DAY -> when {
                    currentHour < 11 -> "TOO_EARLY"
                    currentHour >= 16 -> "TOO_LATE"
                    else -> ""
                }
                SkipReason.TOO_DRAINING -> "TOO_LOW_ENERGY"
                SkipReason.WRONG_CONTEXT -> "WRONG_CONTEXT"
                SkipReason.BEFORE_EVENING_ONLY -> if (currentHour >= 17) "TOO_LATE" else null
                SkipReason.EVENING_ONLY -> if (currentHour < 17) "TOO_EARLY" else null
                else -> null
            }
            if (bridgedReasonTag != null) {
                preferencesDataStore.recordSchedulingFeedback(
                    category = task.determineCategory().name,
                    hour = currentHour,
                    isNegative = true,
                    timestampMillis = now,
                    reasonTag = bridgedReasonTag.takeIf { it.isNotBlank() },
                    isWeekend = com.neuroflow.app.domain.scheduler.SchedulingFeedbackStore.isWeekendDay(now, zone)
                )
            }

            var updatedTask = task
            var needsTaskUpdate = false
            if (reason.assignsTimeWindow != null && task.timeWindow != reason.assignsTimeWindow) {
                updatedTask = updatedTask.copy(timeWindow = reason.assignsTimeWindow, updatedAt = now)
                needsTaskUpdate = true
            }
            if (reason == SkipReason.MOVE_TO_TOMORROW) {
                val tomorrowStart = com.neuroflow.app.data.local.entity.startOfNextLocalDay(startOfLocalDay(now))
                val morningOffset = prefs.wakeUpHour.coerceIn(6, 10) * 3_600_000L
                updatedTask = updatedTask.copy(
                    scheduledDate = tomorrowStart,
                    scheduledTime = morningOffset,
                    isAutoScheduled = false,
                    isScheduleLocked = false,
                    postponeCount = updatedTask.postponeCount + 1,
                    habitDate = if (updatedTask.recurrence != com.neuroflow.app.domain.model.Recurrence.NONE) tomorrowStart else updatedTask.habitDate,
                    updatedAt = now
                )
                needsTaskUpdate = true
            }
            if (needsTaskUpdate) {
                taskRepository.update(updatedTask)
                calendarSyncRepository?.handleTaskStateChanged(updatedTask)
            }
            if (autoBreakDown && StepByStepPlanCodec.parse(updatedTask.ifThenPlan).isEmpty()) {
                breakDownTask(updatedTask)
            }
            val dynamicLabel = updatedMlState.taskCooldowns[task.id]?.resurfaceLabel
            _lastActionMessage.value = if (!dynamicLabel.isNullOrBlank()) {
                "Skipped '${task.title.take(20)}' · returns $dynamicLabel"
            } else {
                "Skipped '${task.title.take(22)}' (${reason.label})"
            }
        }
    }

    fun undoSkipNextUpTask() {
        val pending = _pendingSkipUndoData ?: return
        val originalTask = pending.task
        viewModelScope.launch {
            _pendingSkipUndoData = null
            _hasPendingSkipUndo.value = false
            val restored = originalTask.copy(updatedAt = nowProvider())
            taskRepository.update(restored)
            calendarSyncRepository?.handleTaskStateChanged(restored)
            if (restored.quadrant != Quadrant.ELIMINATE && restored.status == TaskStatus.ACTIVE) {
                context?.let { AutonomyNudgeEngine.scheduleNudge(it, restored) }
            }
            preferencesDataStore.saveNextUpMlStateJson(pending.preSkipMlJson)
            preferencesDataStore.updatePreferences { prefs ->
                prefs.copy(schedulingRejectionsJson = pending.preSkipSchedulingRejectionsJson)
            }
            _lastActionMessage.value = "Restored: ${originalTask.title}"
        }
    }

    fun bringBackSkippedTask(task: TaskEntity) {
        viewModelScope.launch {
            val now = nowProvider()
            val todayStart = startOfLocalDay(now)
            val endOfTodayMillis = com.neuroflow.app.data.local.entity.startOfNextLocalDay(todayStart) - 1L
            val effectiveDate = task.effectiveScheduledDateMillis()
            if (effectiveDate != null && effectiveDate > endOfTodayMillis) {
                val broughtToToday = task.copy(
                    scheduledDate = todayStart,
                    scheduledTime = null,
                    isAutoScheduled = false,
                    habitDate = if (task.recurrence != com.neuroflow.app.domain.model.Recurrence.NONE) todayStart else task.habitDate,
                    updatedAt = now
                )
                taskRepository.update(broughtToToday)
                calendarSyncRepository?.handleTaskStateChanged(broughtToToday)
                if (broughtToToday.quadrant != Quadrant.ELIMINATE && broughtToToday.status == TaskStatus.ACTIVE) {
                    context?.let { AutonomyNudgeEngine.scheduleNudge(it, broughtToToday) }
                }
            }
            val prefs = preferencesDataStore.preferencesFlow.first()
            val currentMlState = NextUpMlEngine.parseState(prefs.nextUpMlStateJson, now)
            val updatedMlState = NextUpMlEngine.clearTaskCooldown(currentMlState, task.id)
            preferencesDataStore.saveNextUpMlStateJson(NextUpMlEngine.serializeState(updatedMlState))
            if (_pendingSkipUndoData?.task?.id == task.id) {
                _pendingSkipUndoData = null
                _hasPendingSkipUndo.value = false
            }
            _lastActionMessage.value = "Brought back '${task.title.take(22)}'"
        }
    }

    fun recordDoorway2mStart(task: TaskEntity) {
        viewModelScope.launch {
            val now = nowProvider()
            val zone = ZoneId.systemDefault()
            val prefs = preferencesDataStore.preferencesFlow.first()
            val mlState = NextUpMlEngine.parseState(prefs.nextUpMlStateJson, now)
            val currentUi = uiState.value
            val phase = currentUi.circadianSummary?.currentSnapshot?.phase
                ?: com.neuroflow.app.domain.service.EnergyPhase.PEAK
            val energy = currentUi.energyUi?.availableEnergy ?: 60
            val nextMl = NextUpMlEngine.recordPositive(
                mlState = mlState,
                task = task,
                signal = PositiveFeedbackSignal.DOORWAY_2M_START,
                availableEnergy = energy,
                phase = phase,
                moodJson = prefs.dailyWillpowerMoodJson,
                nowMillis = now,
                wakeHour = prefs.wakeUpHour,
                zoneId = zone,
                contextSnapshot = buildLiveMlContextSnapshot(currentUi, prefs)
            )
            preferencesDataStore.saveNextUpMlStateJson(NextUpMlEngine.serializeState(nextMl))
        }
    }

    fun resetNextUpMlModel() {
        viewModelScope.launch {
            _pendingSkipUndoData = null
            _hasPendingSkipUndo.value = false
            preferencesDataStore.resetNextUpMlState()
            _lastActionMessage.value = "Next Up learner reset to baseline"
        }
    }

    fun completeTask(task: TaskEntity) {
        viewModelScope.launch {
            _lastDeferredTask.value = null
            _pendingSkipUndoData = null
            _hasPendingSkipUndo.value = false
            _lastCompletedTask.value = task
            _lastPreCompleteHabitStreak = task.habitStreak
            _lastPreCompleteHabitDate = task.habitDate
            _hasLastPreCompleteHabitDate = true
            val now = nowProvider()
            val zone = ZoneId.systemDefault()
            val prefs = preferencesDataStore.preferencesFlow.first()
            _lastPreCompleteMlJson = prefs.nextUpMlStateJson
            _lastPreCompleteSchedulingRejectionsJson = prefs.schedulingRejectionsJson
            val affirmationSuffix = if (prefs.affirmations.isNotEmpty()) {
                " • \"${prefs.affirmations.random()}\""
            } else ""
            _lastActionMessage.value = "Completed: ${task.title}$affirmationSuffix"
            context?.let { AutonomyNudgeEngine.cancelNudge(it, task.id) }
            val spawnedId = taskRepository.completeAndRecur(task, now)
            _lastSpawnedRecurringTaskId.value = spawnedId
            calendarSyncRepository?.handleTaskStateChanged(
                task.copy(status = TaskStatus.COMPLETED)
            )

            val currentUi = uiState.value
            val phase = currentUi.circadianSummary?.currentSnapshot?.phase
                ?: com.neuroflow.app.domain.service.EnergyPhase.PEAK
            val availableEnergy = currentUi.energyUi?.availableEnergy ?: 60
            val updatedMl = NextUpMlEngine.recordPositive(
                mlState = NextUpMlEngine.parseState(prefs.nextUpMlStateJson, now),
                task = task,
                signal = PositiveFeedbackSignal.TASK_COMPLETED,
                availableEnergy = availableEnergy,
                phase = phase,
                moodJson = prefs.dailyWillpowerMoodJson,
                nowMillis = now,
                wakeHour = prefs.wakeUpHour,
                zoneId = zone,
                contextSnapshot = buildLiveMlContextSnapshot(currentUi, prefs)
            )
            val serializedMl = NextUpMlEngine.serializeState(updatedMl)
            val completionHour = java.time.Instant.ofEpochMilli(now).atZone(zone).hour
            val updatedSchedulingJson = com.neuroflow.app.domain.scheduler.SchedulingFeedbackStore.recordFeedback(
                currentJson = prefs.schedulingRejectionsJson,
                category = task.determineCategory().name,
                hour = completionHour,
                isNegative = false,
                timestampMillis = now,
                isWeekend = com.neuroflow.app.domain.scheduler.SchedulingFeedbackStore.isWeekendDay(now, zone)
            )

            val newCompleted = prefs.totalTasksCompleted + 1
            val lastActive = prefs.lastActiveDate
            val todayStart = startOfLocalDay(now)
            val isNewDay = lastActive < todayStart
            val isConsecutive = lastActive >= startOfPreviousLocalDay(todayStart) && isNewDay
            val newStreak = when {
                isConsecutive -> prefs.dailyStreak + 1
                isNewDay -> 1
                else -> prefs.dailyStreak
            }
            val longest = maxOf(prefs.longestStreak, newStreak)
            preferencesDataStore.updatePreferences {
                it.copy(
                    totalTasksCompleted = newCompleted,
                    dailyStreak = newStreak,
                    longestStreak = longest,
                    lastActiveDate = now,
                    nextUpMlStateJson = serializedMl,
                    schedulingRejectionsJson = updatedSchedulingJson
                )
            }
            logDecisionSnapshot(
                task = task,
                mlState = NextUpMlEngine.parseState(prefs.nextUpMlStateJson, now),
                outcome = "COMPLETED",
                currentUi = currentUi,
                prefs = prefs,
                nowMillis = now,
                zone = zone
            )
        }
    }

    private suspend fun logDecisionSnapshot(
        task: TaskEntity,
        mlState: com.neuroflow.app.domain.ml.NextUpMlState,
        outcome: String,
        currentUi: FlowUiStateV2,
        prefs: UserPreferences,
        nowMillis: Long,
        zone: ZoneId
    ) {
        val store = decisionLogStore ?: return
        val phase = currentUi.circadianSummary?.currentSnapshot?.phase
            ?: com.neuroflow.app.domain.service.EnergyPhase.PEAK
        val availableEnergy = currentUi.energyUi?.availableEnergy ?: 60
        val fatigueScore = (currentUi.fatigueScoresByTaskId[task.id]?.fatigueIndex ?: 0.30) * 100.0
        val targetDeep = prefs.dailyDeepWorkTargetMinutes.coerceAtLeast(60).toDouble()
        val remainingBudget = currentUi.circadianEnergySummary?.cognitiveBudgetMinutesRemaining
        val dayProgressRatio = if (remainingBudget != null) {
            ((targetDeep - remainingBudget.toDouble()) / targetDeep).coerceIn(0.0, 1.0)
        } else 0.0
        val line = NextUpMlEngine.buildDecisionSnapshotJson(
            task = task,
            mlState = mlState,
            outcome = outcome,
            availableEnergy = availableEnergy,
            phase = phase,
            fatigueScore = fatigueScore,
            dayProgressRatio = dayProgressRatio,
            moodJson = prefs.dailyWillpowerMoodJson,
            nowMillis = nowMillis,
            zoneId = zone,
            contextSnapshot = buildLiveMlContextSnapshot(currentUi, prefs),
            isOvertimeActive = currentUi.isOvertimeActive,
            evaluation = currentUi.mlEvaluationsByTaskId[task.id]
        )
        store.appendLine(line)
    }

    fun undoCompleteTask() {
        val task = _lastCompletedTask.value ?: return
        viewModelScope.launch {
            val spawnedId = _lastSpawnedRecurringTaskId.value
            if (spawnedId != null) {
                taskRepository.getById(spawnedId)?.let { taskRepository.delete(it) }
                _lastSpawnedRecurringTaskId.value = null
            }
            val restoredStreak = _lastPreCompleteHabitStreak ?: task.habitStreak
            val restoredHabitDate = if (_hasLastPreCompleteHabitDate) _lastPreCompleteHabitDate else task.habitDate
            _lastPreCompleteHabitStreak = null
            _lastPreCompleteHabitDate = null
            _hasLastPreCompleteHabitDate = false
            val preMlJson = _lastPreCompleteMlJson
            _lastPreCompleteMlJson = null
            val preSchedJson = _lastPreCompleteSchedulingRejectionsJson
            _lastPreCompleteSchedulingRejectionsJson = null
            val updated = task.copy(
                status = TaskStatus.ACTIVE,
                completedAt = null,
                habitStreak = restoredStreak,
                habitDate = restoredHabitDate,
                updatedAt = System.currentTimeMillis()
            )
            taskRepository.update(updated)
            calendarSyncRepository?.handleTaskStateChanged(updated)
            if (updated.quadrant != Quadrant.ELIMINATE && updated.status == TaskStatus.ACTIVE) {
                context?.let { AutonomyNudgeEngine.scheduleNudge(it, updated) }
            }
            preferencesDataStore.updatePreferences { prefs ->
                prefs.copy(
                    totalTasksCompleted = maxOf(0, prefs.totalTasksCompleted - 1),
                    nextUpMlStateJson = preMlJson ?: prefs.nextUpMlStateJson,
                    schedulingRejectionsJson = preSchedJson ?: prefs.schedulingRejectionsJson
                )
            }
            _lastCompletedTask.value = null
            _lastActionMessage.value = "Restored: ${task.title}"
        }
    }

    fun deferTask(task: TaskEntity, hours: Int = 2, nowMillis: Long = System.currentTimeMillis()) {
        viewModelScope.launch {
            _lastCompletedTask.value = null
            _pendingSkipUndoData = null
            _hasPendingSkipUndo.value = false
            _lastSpawnedRecurringTaskId.value = null
            val now = nowMillis
            val currentEpoch = task.resolveScheduledEpochMillis(now) ?: now
            _lastDeferredTask.value = Pair(task, task.scheduledTime ?: 0L)
            val baseEpoch = if (task.scheduledTime == null || (task.scheduledDate != null && currentEpoch < now)) now else currentEpoch
            val newEpoch = baseEpoch + hours * 3600_000L
            val (newDate, newTime) = buildNormalizedScheduleTimestamps(newEpoch)
            val updated = task.copy(
                scheduledDate = newDate,
                scheduledTime = newTime,
                isAutoScheduled = false,
                isScheduleLocked = true,
                postponeCount = task.postponeCount + 1,
                habitDate = if (task.recurrence != com.neuroflow.app.domain.model.Recurrence.NONE) newDate else task.habitDate,
                updatedAt = now
            )
            taskRepository.update(updated)
            calendarSyncRepository?.handleTaskStateChanged(updated)
            if (updated.quadrant != Quadrant.ELIMINATE && updated.status == TaskStatus.ACTIVE) {
                context?.let { AutonomyNudgeEngine.scheduleNudge(it, updated) }
            }
            if (task.scheduledTime != null) {
                val oldHour = java.time.Instant.ofEpochMilli(currentEpoch)
                    .atZone(java.time.ZoneId.systemDefault()).hour
                val inferredTag = when {
                    oldHour >= 16 -> "TOO_LATE"
                    oldHour < 10 -> "TOO_EARLY"
                    else -> null
                }
                preferencesDataStore.recordSchedulingFeedback(
                    category = task.determineCategory().name,
                    hour = oldHour,
                    isNegative = true,
                    timestampMillis = now,
                    reasonTag = inferredTag
                )
            }
            _lastActionMessage.value = "Deferred by ${hours}h: ${task.title}"
        }
    }

    fun undoLastAction() {
        if (_pendingSkipUndoData != null) {
            undoSkipNextUpTask()
        } else if (_lastDeferredTask.value != null) {
            undoDeferTask()
        } else if (_lastCompletedTask.value != null) {
            undoCompleteTask()
        }
    }

    fun undoDeferTask() {
        val pair = _lastDeferredTask.value ?: return
        val (originalTask, _) = pair
        viewModelScope.launch {
            val restored = originalTask.copy(
                scheduledDate = originalTask.scheduledDate,
                scheduledTime = originalTask.scheduledTime,
                postponeCount = originalTask.postponeCount,
                habitDate = originalTask.habitDate,
                updatedAt = System.currentTimeMillis()
            )
            taskRepository.update(restored)
            calendarSyncRepository?.handleTaskStateChanged(restored)
            if (restored.quadrant != Quadrant.ELIMINATE && restored.status == TaskStatus.ACTIVE) {
                context?.let { AutonomyNudgeEngine.scheduleNudge(it, restored) }
            }
            _lastDeferredTask.value = null
            _lastActionMessage.value = "Undid deferral for: ${originalTask.title}"
        }
    }

    fun clearActionMessage() {
        _lastActionMessage.value = null
    }

    fun applyEmergencyReset(resetPlan: com.neuroflow.app.domain.engine.FreshStartEngine.EmergencyResetPlan) {
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val todayStart = startOfLocalDay(now)
            // 1. Reschedule kept essential tasks for today and reset their postpone count (BUG-131)
            resetPlan.tasksToReschedule.forEach { task ->
                val scheduledTimeOffset = task.scheduledTime?.let { time ->
                    val resolved = task.resolveScheduledEpochMillis()
                    if (resolved != null && resolved < now) null else time
                }
                val updated = task.copy(
                    scheduledDate = todayStart,
                    scheduledTime = scheduledTimeOffset,
                    habitDate = if (task.recurrence != com.neuroflow.app.domain.model.Recurrence.NONE) todayStart else task.habitDate,
                    postponeCount = 0,
                    updatedAt = now
                )
                taskRepository.update(updated)
                calendarSyncRepository?.handleTaskStateChanged(updated)
                if (updated.quadrant != Quadrant.ELIMINATE && updated.status == TaskStatus.ACTIVE) {
                    context?.let { AutonomyNudgeEngine.scheduleNudge(it, updated) }
                }
            }
            // 2. Clear schedules and un-pack calendar for tasks pushed to backlog
            resetPlan.tasksPushedToBacklog.forEach { task ->
                val updated = task.copy(
                    scheduledDate = null,
                    scheduledTime = null,
                    habitDate = if (task.recurrence != com.neuroflow.app.domain.model.Recurrence.NONE) null else task.habitDate,
                    isAutoScheduled = false,
                    postponeCount = 0,
                    updatedAt = now
                )
                taskRepository.update(updated)
                calendarSyncRepository?.deleteTaskEvent(task.id)
                context?.let { AutonomyNudgeEngine.cancelNudge(it, task.id) }
            }
            // 3. Protect user streak if streakFreezeApplied is true (BUG-131)
            if (resetPlan.streakFreezeApplied) {
                preferencesDataStore.updatePreferences { prefs ->
                    prefs.copy(lastActiveDate = now)
                }
            }
            _lastCompletedTask.value = null
            _lastDeferredTask.value = null
            _dismissedZeroGuilt.value = true
            _lastActionMessage.value = resetPlan.summaryMessage
        }
    }

    fun freshStartRollover() {
        viewModelScope.launch {
            _lastCompletedTask.value = null
            _lastDeferredTask.value = null
            val now = System.currentTimeMillis()
            val overdue = uiState.value.activeTasks.filter { task ->
                val hasExplicitScheduledDay = task.effectiveScheduledDateMillis() != null ||
                    (task.scheduledTime ?: 0L) >= com.neuroflow.app.data.local.entity.ONE_DAY_MILLIS
                task.postponeCount >= 2 ||
                    (hasExplicitScheduledDay && task.scheduledTime != null && task.resolveScheduledEpochMillis()?.let { it < now - 2 * 3600_000L } == true) ||
                    (task.effectiveScheduledDateMillis() != null && task.effectiveScheduledDateMillis()!! < now - 86_400_000L) ||
                    (task.deadlineDate != null && task.resolveDeadlineEpochMillis()?.let { it < now } == true)
            }
            overdue.forEach { task ->
                taskRepository.update(
                    task.copy(
                        quadrant = Quadrant.ELIMINATE,
                        scheduledTime = null,
                        scheduledDate = null,
                        habitDate = if (task.recurrence != com.neuroflow.app.domain.model.Recurrence.NONE) null else task.habitDate,
                        postponeCount = 0,
                        updatedAt = now
                    )
                )
                calendarSyncRepository?.deleteTaskEvent(task.id)
                context?.let { AutonomyNudgeEngine.cancelNudge(it, task.id) }
            }
            _dismissedZeroGuilt.value = true
            _lastActionMessage.value = "Rolled ${overdue.size} tasks into Icebox. Fresh start active! 🌱"
        }
    }

    fun dismissZeroGuiltPrompt() {
        _dismissedZeroGuilt.value = true
    }

    fun breakDownTask(task: TaskEntity) {
        viewModelScope.launch {
            val cleanTitle = task.title.trim().take(30)
            val prefs = preferencesDataStore.preferencesFlow.first()
            val generated = behavioralSupportService.generateMicroStepsWithAi(
                taskTitle = task.title,
                estimatedMinutes = task.estimatedDurationMinutes,
                apiKey = prefs.geminiApiKey,
                useAi = prefs.geminiAiEnabled,
                userDirective = prefs.adaptiveSystemDirective
            )
            if (generated.isNotEmpty()) {
                val microStepEntities = generated.mapIndexed { index, suggestion ->
                    TaskMicroStepEntity(
                        taskId = task.id,
                        title = suggestion.title,
                        sortOrder = index,
                        estimatedMinutes = suggestion.estimatedMinutes
                    )
                }
                taskRepository.deleteMicroStepsByTaskId(task.id)
                taskRepository.insertMicroSteps(microStepEntities)

                val planSteps = generated.map { StepByStepPlanStep(it.title, false) }
                val serialized = StepByStepPlanCodec.serialize(planSteps)
                val updated = task.copy(
                    ifThenPlan = serialized,
                    updatedAt = System.currentTimeMillis()
                )
                taskRepository.update(updated)
                calendarSyncRepository?.handleTaskStateChanged(updated)
                if (updated.quadrant != Quadrant.ELIMINATE && updated.status == TaskStatus.ACTIVE) {
                    context?.let { AutonomyNudgeEngine.scheduleNudge(it, updated) }
                }
                _lastActionMessage.value = "Decomposed '${cleanTitle}' into ${generated.size} micro-steps 🪄"
            }
        }
    }

    fun selectTag(tag: String?) {
        _selectedTag.value = tag
    }

    fun setGroupingMode(mode: FlowGroupingMode) {
        _groupingMode.value = mode
    }

    fun toggleOvertimeTonight() {
        viewModelScope.launch {
            val todayEpochDay = Instant.ofEpochMilli(nowProvider()).atZone(ZoneId.systemDefault()).toLocalDate().toEpochDay()
            val prefs = preferencesDataStore.preferencesFlow.first()
            val currentlyActive = prefs.overtimeEnabledEpochDay == todayEpochDay
            preferencesDataStore.setOvertimeForEpochDay(
                enabled = !currentlyActive,
                epochDay = todayEpochDay
            )
            if (!currentlyActive) {
                _eveningShutdownDismissed.value = false
                if (prefs.eveningShutdownCycleKey != 0L) {
                    preferencesDataStore.setEveningShutdownCycleKey(0L)
                }
            }
            _lastActionMessage.value = if (currentlyActive) {
                "Overtime Mode turned off. Evening wind-down pacing restored."
            } else {
                "Overtime Mode enabled for tonight. Extra slots & stretch capacity unlocked."
            }
        }
    }

    fun buildEveningShutdownSummary(): EveningShutdownSummary {
        val current = uiState.value
        val now = nowProvider()
        return EveningShutdownPlanner.buildSummary(
            activeTasks = current.activeTasks,
            completedTasks = current.completedTasks,
            nowMillis = now,
            wakeUpHour = current.preferences.wakeUpHour,
            workDayStartHour = current.preferences.workDayStart,
            zoneId = ZoneId.systemDefault()
        )
    }

    fun executeEveningShutdown(
        taskIdsToRollOver: Set<String>,
        brainDumpNote: String = ""
    ) {
        viewModelScope.launch {
            val now = nowProvider()
            val prefs = preferencesDataStore.preferencesFlow.first()
            val summary = EveningShutdownPlanner.buildSummary(
                activeTasks = uiState.value.activeTasks,
                completedTasks = uiState.value.completedTasks,
                nowMillis = now,
                wakeUpHour = prefs.wakeUpHour,
                workDayStartHour = prefs.workDayStart,
                zoneId = ZoneId.systemDefault()
            )

            var rolledCount = 0
            summary.tasksToRollOver
                .filter { it.id in taskIdsToRollOver }
                .forEach { task ->
                    val rolled = EveningShutdownPlanner.rollTaskToMorning(
                        task = task,
                        anchor = summary.morningAnchor,
                        nowMillis = now
                    )
                    taskRepository.update(rolled)
                    calendarSyncRepository?.handleTaskStateChanged(rolled)
                    rolledCount++
                }

            if (brainDumpNote.isNotBlank()) {
                saveQuickNote(
                    content = brainDumpNote.trim(),
                    title = "Evening Brain Dump"
                )
            }

            if (prefs.overtimeEnabledEpochDay > 0L) {
                preferencesDataStore.setOvertimeForEpochDay(enabled = false, epochDay = 0L)
            }
            preferencesDataStore.setEveningShutdownCycleKey(summary.cycleKey)
            _eveningShutdownDismissed.value = true

            _lastActionMessage.value = when {
                rolledCount > 0 ->
                    "Day wrapped · Moved $rolledCount to ${summary.morningAnchor.label}. Rest well 🌙"
                summary.alreadyMorningReadyTasks.isNotEmpty() ->
                    "Day wrapped · ${summary.alreadyMorningReadyTasks.size} ready for ${summary.morningAnchor.label}. Rest well 🌙"
                else -> "Day wrapped. Rest well and recharge 🌙"
            }
        }
    }

    fun completeEveningShutdown() {
        _eveningShutdownDismissed.value = true
        viewModelScope.launch {
            val prefs = preferencesDataStore.preferencesFlow.first()
            val cycleKey = EveningShutdownPlanner.currentSleepCycleKey(
                nowMillis = nowProvider(),
                wakeUpHour = prefs.wakeUpHour,
                zoneId = ZoneId.systemDefault()
            )
            if (prefs.overtimeEnabledEpochDay > 0L) {
                preferencesDataStore.setOvertimeForEpochDay(enabled = false, epochDay = 0L)
            }
            preferencesDataStore.setEveningShutdownCycleKey(cycleKey)
        }
        _lastActionMessage.value = "Wrapped up for today. Rest well and recharge 🌙"
    }

    fun reopenDayFromShutdown() {
        _eveningShutdownDismissed.value = false
        viewModelScope.launch {
            preferencesDataStore.setEveningShutdownCycleKey(0L)
            _lastActionMessage.value = "Day reopened · Ready when you are."
        }
    }

    fun saveEventReminder(reminder: EventReminderEntity) {
        if (eventReminderRepository == null) return
        viewModelScope.launch {
            eventReminderRepository.saveReminder(reminder)
            _lastActionMessage.value = "Reminder saved: '${reminder.title}'"
        }
    }

    fun completeEventReminder(id: String) {
        if (eventReminderRepository == null) return
        viewModelScope.launch {
            eventReminderRepository.markCompleted(id, completed = true)
            _lastActionMessage.value = "Reminder marked done ✓"
        }
    }

    fun deleteEventReminder(id: String) {
        if (eventReminderRepository == null) return
        viewModelScope.launch {
            eventReminderRepository.deleteReminder(id)
            _lastActionMessage.value = "Reminder removed"
        }
    }

    fun saveQuickNote(content: String, title: String = "") {
        if (content.isBlank() || noteRepository == null) return
        viewModelScope.launch {
            noteRepository.saveNote(
                NoteEntity(
                    title = title.ifBlank { "Quick Thought" },
                    content = content.trim(),
                    createdAt = System.currentTimeMillis(),
                    updatedAt = System.currentTimeMillis()
                )
            )
            _lastActionMessage.value = "Note saved to scratchpad 📝"
        }
    }

    suspend fun synthesizeQuickNote(content: String): QuickNoteSynthesis {
        val prefs = preferencesDataStore.preferencesFlow.first()
        return geminiAiOnlineService?.synthesizeQuickNote(
            rawContent = content,
            userDirective = prefs.adaptiveSystemDirective,
            apiKey = prefs.geminiApiKey,
            useAi = prefs.geminiAiEnabled
        ) ?: run {
            val inferred = TaskInferenceEngine.inferFromInput(content)
            QuickNoteSynthesis(
                extractedTaskTitle = inferred.sanitizedTitle.ifBlank { content.take(35) },
                suggestedCategory = inferred.taskType.name,
                estimatedMinutes = inferred.durationMinutes,
                tags = inferred.contextTags,
                firstActionStep = "Review scratchpad note and outline details"
            )
        }
    }

    suspend fun enrichTaskWithAi(taskTitle: String, durationMinutes: Int = 30): com.neuroflow.app.domain.service.TaskEnrichmentResult? {
        val prefs = preferencesDataStore.preferencesFlow.first()
        return geminiAiOnlineService?.enrichTaskWithAi(
            title = taskTitle,
            durationMinutes = durationMinutes,
            userDirective = prefs.adaptiveSystemDirective,
            apiKey = prefs.geminiApiKey,
            useAi = prefs.geminiAiEnabled
        )
    }

    fun logPastTime(task: TaskEntity, minutes: Float) {
        if (minutes.isNaN() || minutes.isInfinite()) return
        val safeMinutes = minutes.coerceAtMost(1440f)
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val session = TimeSessionEntity(
                taskId = task.id,
                startedAt = now - (safeMinutes * 60_000f).toLong(),
                endedAt = now,
                durationMinutes = safeMinutes,
                sessionType = "MANUAL_LOG"
            )
            sessionRepository?.insert(session)
            val newTracked = task.totalTimeTrackedMinutes + safeMinutes
            val newCount = task.sessionCount + 1
            val updated = task.copy(
                totalTimeTrackedMinutes = newTracked,
                sessionCount = newCount,
                lastSessionDurationMinutes = safeMinutes,
                actualDurationMinutes = newTracked,
                updatedAt = now
            )
            taskRepository.update(updated)
            calendarSyncRepository?.handleTaskStateChanged(updated)
            preferencesDataStore.updatePreferences { prefs ->
                val lastActive = prefs.lastActiveDate
                val todayStart = com.neuroflow.app.data.local.entity.startOfLocalDay(now)
                val isNewDay = lastActive < todayStart
                val isConsecutive = lastActive >= com.neuroflow.app.data.local.entity.startOfPreviousLocalDay(todayStart) && isNewDay
                val newStreak = when {
                    isConsecutive -> prefs.dailyStreak + 1
                    isNewDay -> 1
                    else -> prefs.dailyStreak
                }
                val longest = maxOf(prefs.longestStreak, newStreak)
                prefs.copy(
                    totalFocusMinutes = prefs.totalFocusMinutes + safeMinutes.toInt(),
                    lastActiveDate = now,
                    dailyStreak = newStreak,
                    longestStreak = longest
                )
            }
            _lastActionMessage.value = "Logged ${safeMinutes.toInt()}m past time for ${task.title}"
        }
    }

    private data class Quad<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)
}
