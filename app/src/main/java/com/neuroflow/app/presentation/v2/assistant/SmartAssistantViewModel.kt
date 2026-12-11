package com.neuroflow.app.presentation.v2.assistant

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.neuroflow.app.data.local.PhysiologicalEventType
import com.neuroflow.app.data.local.UserPreferences
import com.neuroflow.app.data.local.UserPreferencesDataStore
import com.neuroflow.app.data.local.entity.AppCategoryRuleEntity
import com.neuroflow.app.data.local.entity.DailyAppUsageSnapshotEntity
import com.neuroflow.app.data.local.entity.TaskEntity
import com.neuroflow.app.data.local.entity.TimeActivityLogEntity
import com.neuroflow.app.data.repository.SessionRepository
import com.neuroflow.app.data.repository.SleepLogRepository
import com.neuroflow.app.data.repository.TaskRepository
import com.neuroflow.app.data.repository.TimeActivityLogRepository
import com.neuroflow.app.data.sleep.OvernightSleepDetector
import com.neuroflow.app.data.sleep.SleepScheduleShiftProposal
import com.neuroflow.app.data.sleep.SleepTelemetryRepository
import com.neuroflow.app.domain.timeusage.DefaultTimeUsageLedgerService
import com.neuroflow.app.domain.timeusage.LedgerBlockRef
import com.neuroflow.app.domain.timeusage.PendingProtectedSlotItem
import com.neuroflow.app.domain.timeusage.SavedTimeBlockRequest
import com.neuroflow.app.domain.timeusage.SmartGapGuess
import com.neuroflow.app.domain.timeusage.TimeBlockPersistenceCoordinator
import com.neuroflow.app.domain.timeusage.TimeBucket
import com.neuroflow.app.domain.timeusage.TimeRangePreset
import com.neuroflow.app.domain.timeusage.TimeRangeSelection
import com.neuroflow.app.domain.timeusage.TimeUsageLedgerService
import com.neuroflow.app.domain.timeusage.formatDurationBrief
import com.neuroflow.app.domain.assistant.ActiveBreakTimerState
import com.neuroflow.app.domain.assistant.BurnoutGuardEngine
import com.neuroflow.app.domain.assistant.BurnoutRiskState
import com.neuroflow.app.domain.assistant.CheckInConfigEntry
import com.neuroflow.app.domain.assistant.CheckInDailyRecord
import com.neuroflow.app.domain.assistant.CheckInDailyStatus
import com.neuroflow.app.domain.assistant.CheckInLogType
import com.neuroflow.app.domain.assistant.DailyLogbookEntry
import com.neuroflow.app.domain.assistant.DueCheckInProposal
import com.neuroflow.app.domain.assistant.MissedCheckInItem
import com.neuroflow.app.domain.assistant.MissedCheckInsProposal
import com.neuroflow.app.domain.assistant.ProactiveCheckInCoordinator
import com.neuroflow.app.domain.assistant.RestBreakSource
import com.neuroflow.app.domain.assistant.RestCheckInProposal
import com.neuroflow.app.domain.assistant.SmartAssistantCodecs
import com.neuroflow.app.domain.assistant.WellnessNudgeEvaluator
import com.neuroflow.app.domain.assistant.WellnessNudgeProposal
import com.neuroflow.app.domain.model.computeEnergyUiState
import com.neuroflow.app.domain.repository.SleepPressureRepository
import com.neuroflow.app.domain.service.CircadianEnergyService
import com.neuroflow.app.domain.service.DefaultCircadianEnergyService
import com.neuroflow.app.domain.service.EnergyPhase
import com.neuroflow.app.domain.service.StimulantType
import com.neuroflow.app.domain.time.ClockTicker
import com.neuroflow.app.presentation.v2.focus.service.FocusService
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onEmpty
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.ZoneId
import javax.inject.Inject

data class SmartAssistantUiState(
    val dueCheckInProposal: DueCheckInProposal? = null,
    val dueCheckIn: CheckInConfigEntry? = dueCheckInProposal?.config,
    val missedCheckInsProposal: MissedCheckInsProposal? = null,
    val dueProtectedSlot: PendingProtectedSlotItem? = null,
    val activeGapCatchUp: SmartGapGuess? = null,
    val isEveningGapWrapUp: Boolean = false,
    val activeRestCheckIn: RestCheckInProposal? = null,
    val burnoutRiskState: BurnoutRiskState = BurnoutRiskState(),
    val breakTimer: ActiveBreakTimerState = ActiveBreakTimerState(),
    val activeEnergyBoosterNudge: com.neuroflow.app.domain.assistant.EnergyBoosterNudgeProposal? = null,
    val activeWellnessNudge: WellnessNudgeProposal? = null,
    val deferredFocusAlerts: List<com.neuroflow.app.domain.assistant.DeferredPopupAlert> = emptyList(),
    val urgentTaskProposal: com.neuroflow.app.domain.assistant.UrgentTaskPopupProposal? = null,
    val activePopupAssessment: com.neuroflow.app.domain.assistant.PopupUrgencyAssessment? = null,
    val queuedPopupCount: Int = 0,
    val todayLogbook: List<DailyLogbookEntry> = emptyList(),
    val todayHydrationCount: Int = 0,
    val preferences: UserPreferences = UserPreferences(),
    val toastMessage: String? = null,
    val allTasks: List<TaskEntity> = emptyList(),
    val appUsageSnapshots: List<DailyAppUsageSnapshotEntity> = emptyList(),
    val appCategoryRules: List<AppCategoryRuleEntity> = emptyList(),
    val recentActivityLogs: List<TimeActivityLogEntity> = emptyList(),
    val detectedOvernightSleep: com.neuroflow.app.data.sleep.DetectedOvernightSleep? = null,
    val sleepScheduleShiftProposal: com.neuroflow.app.data.sleep.SleepScheduleShiftProposal? = null
)

@HiltViewModel
class SmartAssistantViewModel @Inject constructor(
    private val preferencesDataStore: UserPreferencesDataStore,
    private val sleepTelemetryRepository: SleepTelemetryRepository? = null,
    private val sleepLogRepository: SleepLogRepository? = null,
    private val sleepPressureRepository: SleepPressureRepository? = null,
    private val sessionRepository: SessionRepository? = null,
    private val taskRepository: TaskRepository? = null,
    private val circadianEnergyService: CircadianEnergyService = DefaultCircadianEnergyService(),
    private val clockTicker: ClockTicker? = null,
    private val timeActivityLogRepository: TimeActivityLogRepository? = null,
    private val timeUsageLedgerService: TimeUsageLedgerService = DefaultTimeUsageLedgerService(),
    private val timeBlockPersistenceCoordinator: TimeBlockPersistenceCoordinator? = null,
    private val usageSleepDetectorService: com.neuroflow.app.data.sleep.UsageSleepDetectorService? = null
) : ViewModel() {

    private val _sessionDismissedTypes = MutableStateFlow<Set<CheckInLogType>>(emptySet())
    private val _catchUpFlowActive = MutableStateFlow(false)
    private val _snoozedProtectedSlotRefs = MutableStateFlow<Set<String>>(emptySet())
    private val _dismissedGapStarts = MutableStateFlow<Set<Long>>(emptySet())
    private val _toastMessage = MutableStateFlow<String?>(null)
    private val _breakTimer = MutableStateFlow(ActiveBreakTimerState())
    private val _detectedOvernightSleep = MutableStateFlow<com.neuroflow.app.data.sleep.DetectedOvernightSleep?>(null)
    private var breakTimerJob: Job? = null

    init {
        refreshOvernightSleepDetection()
    }

    fun refreshOvernightSleepDetection(force: Boolean = false) {
        val detector = usageSleepDetectorService ?: return
        viewModelScope.launch {
            val prefs = preferencesDataStore.preferencesFlow.first()
            if (!prefs.usageSmartSleepEnabled || !detector.hasUsageAccess()) {
                _detectedOvernightSleep.value = null
                return@launch
            }
            val now = System.currentTimeMillis()
            val zoneId = ZoneId.systemDefault()
            val detected = runCatching {
                detector.detectLastNight(nowMillis = now, zoneId = zoneId, forceRefresh = force)
            }.getOrNull()
            _detectedOvernightSleep.value = detected
            if (detected != null) {
                // Upgrade Auto Sleep log & Borbely pressure immediately if user hasn't confirmed yet
                runCatching { sleepPressureRepository?.refreshCurrentPressure(now) }
            }
        }
    }

    private data class TimeUsageBundle(
        val logs: List<TimeActivityLogEntity> = emptyList(),
        val snapshots: List<DailyAppUsageSnapshotEntity> = emptyList(),
        val rules: List<AppCategoryRuleEntity> = emptyList(),
        val snoozedSlotRefs: Set<String> = emptySet(),
        val dismissedGapStarts: Set<Long> = emptySet()
    )

    private val tasksBundleFlow = combine(
        (taskRepository?.observeActiveTasks() ?: flowOf(emptyList())).onEmpty { emit(emptyList()) },
        (taskRepository?.observeCompletedTasks() ?: flowOf(emptyList())).onEmpty { emit(emptyList()) }
    ) { active, completed -> active to completed }

    private val timeUsageBundleFlow = combine(
        (timeActivityLogRepository?.observeAllLogs() ?: flowOf(emptyList())).onEmpty { emit(emptyList()) },
        (timeActivityLogRepository?.observeAllSnapshots() ?: flowOf(emptyList())).onEmpty { emit(emptyList()) },
        (timeActivityLogRepository?.observeAllAppRules() ?: flowOf(emptyList())).onEmpty { emit(emptyList()) },
        _snoozedProtectedSlotRefs,
        _dismissedGapStarts
    ) { logs, snapshots, rules, snoozedSlots, dismissedGaps ->
        TimeUsageBundle(logs, snapshots, rules, snoozedSlots, dismissedGaps)
    }

    val uiState: StateFlow<SmartAssistantUiState> = combine(
        preferencesDataStore.preferencesFlow.onEmpty { emit(UserPreferences()) },
        (sleepTelemetryRepository?.observeAllSleepLogs() ?: flowOf(emptyList())).onEmpty { emit(emptyList()) },
        combine(
            (sessionRepository?.observeAll() ?: flowOf(emptyList())).onEmpty { emit(emptyList()) },
            tasksBundleFlow
        ) { sessions, tasksPair -> Triple(sessions, tasksPair.first, tasksPair.second) },
        combine(
            FocusService.activeSession,
            FocusService.isFlowChainTransitionActive,
            _breakTimer,
            timeUsageBundleFlow
        ) { activeFocus, inFlowChain, breakTimer, timeUsage ->
            listOf(activeFocus, inFlowChain, breakTimer, timeUsage)
        },
        combine(
            (clockTicker?.currentMinuteTick ?: flowOf(0L)).onEmpty { emit(0L) },
            _sessionDismissedTypes,
            _catchUpFlowActive,
            _toastMessage,
            _detectedOvernightSleep
        ) { tick, dismissed, catchUpActive, msg, detectedSleep ->
            listOf(tick, dismissed, catchUpActive, msg, detectedSleep)
        }
    ) { prefs, sleepLogs, (sessions, activeTasks, completedTasks), focusBundle, meta ->
        val activeFocus = focusBundle[0] as FocusService.Companion.ActiveFocusSession?
        val inFlowChainTransition = focusBundle[1] as Boolean
        val breakTimer = focusBundle[2] as ActiveBreakTimerState
        val timeUsage = focusBundle[3] as TimeUsageBundle
        @Suppress("UNCHECKED_CAST")
        val dismissedTypes = meta[1] as Set<CheckInLogType>
        val catchUpFlowActive = meta[2] as Boolean
        val toast = meta[3] as String?
        val rawDetectedSleep = meta[4] as com.neuroflow.app.data.sleep.DetectedOvernightSleep?
        val detectedOvernightSleep = if (prefs.usageSmartSleepEnabled) rawDetectedSleep else null
        val nowMillis = System.currentTimeMillis()
        val zoneId = ZoneId.systemDefault()
        val epochDay = SmartAssistantCodecs.currentEpochDay(nowMillis, zoneId)
        val isShortFocusPause = activeFocus != null &&
            activeFocus.isPaused &&
            activeFocus.pausedAtMillis != null &&
            (nowMillis - activeFocus.pausedAtMillis) in 0L..(5 * 60_000L)
        val isFocusRunning = (activeFocus != null && !activeFocus.isPaused) ||
            inFlowChainTransition ||
            isShortFocusPause

        val (snapshot, _) = computeEnergyUiState(
            circadianEnergyService = circadianEnergyService,
            sleepTelemetryRepository = sleepTelemetryRepository,
            prefs = prefs,
            sleepLogs = sleepLogs,
            nowMillis = nowMillis
        )

        // 1. Focus-deferred queue flush (highest priority once Focus finishes, with stale decay applied)
        val activeTaskIds = activeTasks.map { it.id }.toSet()
        val deferredFocusAlerts = if (!isFocusRunning && !breakTimer.isActive) {
            com.neuroflow.app.domain.assistant.DeferredPopupQueueCodec.parseWithDecay(
                json = prefs.deferredPopupQueueJson,
                prefs = prefs,
                nowMillis = nowMillis
            ).filter { alert ->
                when (alert.category) {
                    com.neuroflow.app.domain.assistant.PopupCategory.TASK_DEADLINE,
                    com.neuroflow.app.domain.assistant.PopupCategory.AUTONOMY_AVOIDANCE ->
                        alert.itemId in activeTaskIds
                    else -> true
                }
            }
        } else {
            emptyList()
        }

        // 2. Active Duolingo Max Track 2 distraction takeover (when user opens NeuroFlow mid-episode)
        val duolingoDistractionProposal = if (!isFocusRunning && !breakTimer.isActive && deferredFocusAlerts.isEmpty() && prefs.duolingoMaxUrgentEnabled) {
            val guardState = com.neuroflow.app.domain.assistant.DistractionGuardEngine.parseState(
                prefs.distractionGuardStateJson,
                nowMillis,
                zoneId
            )
            val isFreshEpisode = guardState.lastAlertSentAtMillis > 0L &&
                (nowMillis - guardState.lastAlertSentAtMillis) <= 45 * 60_000L
            if (guardState.activeIsDuolingoTrack && guardState.episodeStage >= 2 && isFreshEpisode) {
                val targetTask = activeTasks.firstOrNull {
                    it.id == guardState.activeTaskId && it.id !in guardState.mutedUrgentTaskIdsToday
                } ?: com.neuroflow.app.domain.assistant.DistractionGuardEngine.selectTargetTask(
                    activeTasks = activeTasks,
                    prefs = prefs,
                    state = guardState,
                    nowMillis = nowMillis
                )?.takeIf { (_, track) ->
                    track == com.neuroflow.app.domain.assistant.DistractionTrack.DUOLINGO_MAX_URGENT
                }?.first
                val taskSnoozeUntil = targetTask?.let { guardState.urgentSnoozeUntilByTask[it.id] ?: 0L } ?: 0L
                if (targetTask != null && taskSnoozeUntil <= nowMillis) {
                    val stage = com.neuroflow.app.domain.assistant.DuolingoEscalationStage.fromStage(
                        guardState.episodeStage
                    )
                    val appLabel = guardState.activeAppLabel.ifBlank {
                        com.neuroflow.app.domain.assistant.DistractionGuardEngine.friendlyLabelFromPackage(
                            guardState.activePackage
                        )
                    }
                    val elapsedMins = ((nowMillis - guardState.episodeStartedAtMillis).coerceAtLeast(60_000L) / 60_000L).toInt()
                    val copy = com.neuroflow.app.domain.assistant.DistractionGuardEngine.buildDuolingoCopy(
                        stage = stage,
                        taskTitle = targetTask.title,
                        appLabel = appLabel,
                        elapsedMinutes = elapsedMins
                    )
                    val tier = if (stage.stage >= 3) {
                        com.neuroflow.app.domain.assistant.PopupEscalationTier.MODAL_TAKEOVER
                    } else {
                        com.neuroflow.app.domain.assistant.PopupEscalationTier.ELEVATED_BANNER
                    }
                    val nextSnoozeCount = (guardState.urgentSnoozeCountByTask[targetTask.id] ?: 0) + 1
                    val snoozeMins = com.neuroflow.app.domain.assistant.DistractionGuardEngine
                        .computeDuolingoCompressedSnoozeMinutes(
                            snoozeCount = nextSnoozeCount,
                            maxCapMinutes = prefs.duolingoMaxSnoozeCapMinutes
                        )
                    com.neuroflow.app.domain.assistant.UrgentTaskPopupProposal(
                        task = targetTask,
                        reason = if (targetTask.isFrog) {
                            com.neuroflow.app.domain.assistant.UrgentTaskPopupReason.AVOIDED_FROG
                        } else {
                            com.neuroflow.app.domain.assistant.UrgentTaskPopupReason.DEADLINE_IMMINENT
                        },
                        title = copy.title,
                        subtitle = copy.message,
                        contextPill = copy.badge,
                        primaryActionLabel = "2m Micro-Start",
                        assessment = com.neuroflow.app.domain.assistant.PopupUrgencyAssessment(
                            score = (72 + stage.stage * 5).coerceAtMost(100),
                            tier = tier,
                            retryCount = stage.stage,
                            suggestedSnoozeMinutes = snoozeMins,
                            stickyNotification = copy.sticky,
                            escalatedSoundAndHaptics = stage.stage >= 3,
                            primaryReasonTag = "DUOLINGO_MAX_STAGE_${stage.stage}"
                        )
                    )
                } else {
                    null
                }
            } else {
                null
            }
        } else {
            null
        }

        // 2B. Urgent task / avoided Frog / streak-at-risk evaluation
        val rawUrgentTaskProposal = duolingoDistractionProposal ?: if (!isFocusRunning && !breakTimer.isActive && deferredFocusAlerts.isEmpty()) {
            com.neuroflow.app.domain.assistant.PopupIntelligenceEngine.evaluateUrgentTaskPopup(
                prefs = prefs,
                activeTasks = activeTasks,
                completedTasks = completedTasks,
                nowMillis = nowMillis,
                isFocusSessionActive = isFocusRunning,
                usableEnergy = snapshot.usableEnergy,
                zoneId = zoneId
            )
        } else {
            null
        }
        val isTier3UrgentTask = rawUrgentTaskProposal?.assessment?.tier ==
            com.neuroflow.app.domain.assistant.PopupEscalationTier.MODAL_TAKEOVER

        val rawDueProposal = if (deferredFocusAlerts.isEmpty() && !isTier3UrgentTask) {
            ProactiveCheckInCoordinator.evaluateNextDueCheckInProposal(
                prefs = prefs,
                nowMillis = nowMillis,
                isFocusSessionActive = isFocusRunning,
                sleepLogs = sleepLogs,
                zoneId = zoneId,
                usableEnergy = snapshot.usableEnergy,
                sleepPressureS = snapshot.homeostaticPressureS,
                detectedOvernightSleep = detectedOvernightSleep
            )
        } else {
            null
        }
        val dueCheckInProposal = rawDueProposal?.takeUnless { it.type in dismissedTypes }
        val dueCheckIn = dueCheckInProposal?.config
        val urgentTaskProposal = if (isTier3UrgentTask || dueCheckIn == null) rawUrgentTaskProposal else null

        val missedCheckInsProposal = if (
            deferredFocusAlerts.isEmpty() &&
            urgentTaskProposal == null &&
            dueCheckIn == null &&
            !breakTimer.isActive
        ) {
            ProactiveCheckInCoordinator.evaluateMissedCheckInCatchUp(
                prefs = prefs,
                nowMillis = nowMillis,
                isFocusSessionActive = isFocusRunning,
                sleepLogs = sleepLogs,
                zoneId = zoneId,
                ignoreGlobalCooldown = catchUpFlowActive
            )
        } else {
            null
        }

        val todayLogbook = ProactiveCheckInCoordinator.buildTodayLogbookEntries(
            prefs = prefs,
            nowMillis = nowMillis,
            sleepLogs = sleepLogs,
            zoneId = zoneId
        )

        // Adaptive cooldowns by aggressiveness tier instead of rigid 20-minute ceiling
        val inTier1Cooldown = com.neuroflow.app.domain.assistant.PopupIntelligenceEngine.isGlobalCooldownBlocking(
            prefs = prefs,
            nowMillis = nowMillis,
            tier = com.neuroflow.app.domain.assistant.PopupEscalationTier.INLINE_CARD
        )
        val inTier2Cooldown = com.neuroflow.app.domain.assistant.PopupIntelligenceEngine.isGlobalCooldownBlocking(
            prefs = prefs,
            nowMillis = nowMillis,
            tier = com.neuroflow.app.domain.assistant.PopupEscalationTier.ELEVATED_BANNER
        )

        val burnoutRiskState = BurnoutGuardEngine.evaluateBurnoutRisk(
            prefs = prefs,
            sessions = sessions,
            completedTasks = completedTasks,
            activeTasks = activeTasks,
            snapshot = snapshot,
            nowMillis = nowMillis,
            zoneId = zoneId
        )

        val burnoutAssessment = com.neuroflow.app.domain.assistant.PopupIntelligenceEngine.assessUrgency(
            prefs = prefs,
            category = com.neuroflow.app.domain.assistant.PopupCategory.BURNOUT_REST,
            itemId = "burnout_rest_${epochDay}",
            nowMillis = nowMillis,
            zoneId = zoneId,
            usableEnergy = snapshot.usableEnergy,
            energyPhase = snapshot.phase,
            burnoutRiskLevel = burnoutRiskState.riskLevel,
            unbrokenLoadMinutes = burnoutRiskState.unbrokenLoadMinutes
        )

        val dueProtectedSlot = if (
            timeActivityLogRepository != null &&
            !isFocusRunning &&
            deferredFocusAlerts.isEmpty() &&
            urgentTaskProposal == null &&
            dueCheckIn == null &&
            missedCheckInsProposal == null &&
            !breakTimer.isActive &&
            !inTier2Cooldown
        ) {
            timeUsageLedgerService.evaluateDueProtectedSlotPopup(
                protectedSlots = prefs.protectedTimeSlots,
                activityLogs = timeUsage.logs,
                nowMillis = nowMillis,
                zoneId = zoneId,
                snoozedRefIds = timeUsage.snoozedSlotRefs
            )
        } else {
            null
        }

        val hasMaturedRestSnooze = prefs.nextRestCheckInAllowedAtMillis in 1L..nowMillis
        val restCooldownBlocked = com.neuroflow.app.domain.assistant.PopupIntelligenceEngine.isGlobalCooldownBlocking(
            prefs = prefs,
            nowMillis = nowMillis,
            tier = burnoutAssessment.tier
        )
        val activeRestCheckIn = if (
            deferredFocusAlerts.isEmpty() &&
            urgentTaskProposal == null &&
            dueCheckIn == null &&
            missedCheckInsProposal == null &&
            dueProtectedSlot == null &&
            (!restCooldownBlocked || hasMaturedRestSnooze)
        ) {
            BurnoutGuardEngine.evaluatePersistentRestCheckIn(
                prefs = prefs,
                riskState = burnoutRiskState,
                nowMillis = nowMillis,
                isFocusSessionActive = isFocusRunning,
                isBreakTimerActive = breakTimer.isActive
            )
        } else {
            null
        }

        val gapBaseAssessment = com.neuroflow.app.domain.assistant.PopupIntelligenceEngine.assessUrgency(
            prefs = prefs,
            category = com.neuroflow.app.domain.assistant.PopupCategory.TIME_GAP,
            itemId = "gap_${epochDay}",
            nowMillis = nowMillis,
            zoneId = zoneId
        )

        val (activeGapCatchUp, isEveningGapWrapUp) = if (
            timeActivityLogRepository != null &&
            !isFocusRunning &&
            deferredFocusAlerts.isEmpty() &&
            urgentTaskProposal == null &&
            dueCheckIn == null &&
            missedCheckInsProposal == null &&
            dueProtectedSlot == null &&
            activeRestCheckIn == null &&
            !breakTimer.isActive &&
            !inTier1Cooldown &&
            !gapBaseAssessment.suppressedForQuietNoiseHour
        ) {
            val zdtNow = java.time.Instant.ofEpochMilli(nowMillis).atZone(zoneId)
            val nowMinute = zdtNow.hour * 60 + zdtNow.minute
            val eveningThresholdMinute = (prefs.sleepHour * 60 - 60).coerceIn(18 * 60, 23 * 60)
            val isEveningCandidate = nowMinute >= eveningThresholdMinute &&
                prefs.lastEveningGapWrapUpEpochDay < epochDay
            val minGapMinutes = if (isEveningCandidate) 60 else 90

            val todayReport = timeUsageLedgerService.computeReport(
                selection = TimeRangeSelection(TimeRangePreset.TODAY),
                nowMillis = nowMillis,
                zoneId = zoneId,
                tasks = activeTasks + completedTasks,
                timeSessions = sessions,
                sleepLogs = sleepLogs,
                activityLogs = timeUsage.logs,
                appUsageSnapshots = timeUsage.snapshots,
                appCategoryRules = timeUsage.rules,
                protectedSlots = prefs.protectedTimeSlots,
                prefs = prefs,
                activeFocusSession = activeFocus
            )

            val handledGapRefs = timeUsage.logs
                .mapNotNull { it.sourceRefId }
                .filter { it.startsWith("gap_${epochDay}_") }
                .toSet()

            val candidateGaps = todayReport.ribbonSegments
                .filter { seg ->
                    seg.sourceRef is LedgerBlockRef.InvisibleGap &&
                        seg.durationMinutes >= minGapMinutes &&
                        seg.startMillis >= todayReport.awakeRibbonStartMillis &&
                        seg.startMillis !in timeUsage.dismissedGapStarts &&
                        "gap_${epochDay}_${seg.startMillis}" !in handledGapRefs
                }

            val chosenGap = if (isEveningCandidate) {
                candidateGaps.maxByOrNull { it.durationMinutes }
            } else {
                candidateGaps.maxByOrNull { it.endMillis }
            }

            if (chosenGap != null) {
                val guess = todayReport.smartGapGuesses[chosenGap.startMillis] ?: SmartGapGuess(
                    gapStartMillis = chosenGap.startMillis,
                    gapEndMillis = chosenGap.endMillis,
                    durationMinutes = chosenGap.durationMinutes,
                    suggestedBucket = TimeBucket.LIFE_ROUTINE,
                    suggestedLabel = "Life & Routine",
                    suggestedSubtype = "CUSTOM",
                    confidence = 0.5f,
                    reason = "Unlogged block"
                )
                guess to isEveningCandidate
            } else {
                null to false
            }
        } else {
            null to false
        }

        val twoHoursAgo = nowMillis - 2 * 3600_000L
        val recentFocusMinutes = sessions
            .filter { (it.endedAt ?: nowMillis) >= twoHoursAgo }
            .sumOf { it.trackedMinutes(nowMillis).toInt() }

        val dayStartMillis = java.time.Instant.ofEpochMilli(nowMillis)
            .atZone(zoneId)
            .toLocalDate()
            .atStartOfDay(zoneId)
            .toInstant()
            .toEpochMilli()
        val todayStimulants = com.neuroflow.app.data.local.parseStimulantLogs(prefs.stimulantLogsJson)
            .filter { it.timestampMillis in (dayStartMillis - 8 * 3_600_000L)..(dayStartMillis + 26 * 3_600_000L) }
        val todayNaps = com.neuroflow.app.data.local.parsePhysiologicalLogs(prefs.quickPhysiologicalLogsJson)
            .filter { it.type == PhysiologicalEventType.NAP && it.timestampMillis >= dayStartMillis }
            .map { log ->
                com.neuroflow.app.domain.service.DaytimeNapBout(
                    startMillis = log.timestampMillis,
                    endMillis = log.timestampMillis + log.durationMinutes.coerceIn(5, 180) * 60_000L
                )
            }

        val wellnessBaseAssessment = com.neuroflow.app.domain.assistant.PopupIntelligenceEngine.assessUrgency(
            prefs = prefs,
            category = com.neuroflow.app.domain.assistant.PopupCategory.WELLNESS_ENERGY,
            itemId = "wellness_${epochDay}",
            nowMillis = nowMillis,
            zoneId = zoneId,
            usableEnergy = snapshot.usableEnergy,
            energyPhase = snapshot.phase,
            burnoutRiskLevel = burnoutRiskState.riskLevel,
            unbrokenLoadMinutes = burnoutRiskState.unbrokenLoadMinutes
        )

        val activeEnergyBoosterNudge = if (
            deferredFocusAlerts.isEmpty() &&
            urgentTaskProposal == null &&
            dueCheckIn == null &&
            missedCheckInsProposal == null &&
            dueProtectedSlot == null &&
            activeGapCatchUp == null &&
            activeRestCheckIn == null &&
            !breakTimer.isActive &&
            !inTier1Cooldown &&
            !wellnessBaseAssessment.suppressedForQuietNoiseHour
        ) {
            val dayEndMillis = dayStartMillis + 24L * 3_600_000L - 1L
            val boosterCtx = com.neuroflow.app.domain.assistant.EnergyBoosterEngine
                .buildScheduleBoosterContext(
                    activeTasks = activeTasks,
                    nowMillis = nowMillis,
                    dayStartMillis = dayStartMillis,
                    dayEndMillis = dayEndMillis,
                    protectedTimeSlots = prefs.protectedTimeSlots,
                    isFocusSessionActive = isFocusRunning,
                    zoneId = zoneId
                )
                .copy(
                    isCaffeineCrashWindow = snapshot.phase == EnergyPhase.CRASH,
                    continuousFocusMinutes = maxOf(recentFocusMinutes, burnoutRiskState.unbrokenLoadMinutes),
                    todayHydrationCount = if (prefs.todayHydrationEpochDay == epochDay) prefs.todayHydrationCount else 0
                )
            val recs = com.neuroflow.app.domain.assistant.EnergyBoosterEngine.recommendBoosters(
                prefs = prefs,
                snapshot = snapshot,
                burnoutRiskState = burnoutRiskState,
                stimulants = todayStimulants,
                naps = todayNaps,
                nowMillis = nowMillis,
                zoneId = zoneId,
                context = boosterCtx
            )
            com.neuroflow.app.domain.assistant.EnergyBoosterEngine.evaluateAssistantNudge(
                prefs = prefs,
                snapshot = snapshot,
                recommendations = recs,
                nowMillis = nowMillis,
                isFocusSessionActive = isFocusRunning,
                isBreakTimerActive = breakTimer.isActive
            )
        } else {
            null
        }

        val wellnessNudge = if (
            deferredFocusAlerts.isEmpty() &&
            urgentTaskProposal == null &&
            dueCheckIn == null &&
            missedCheckInsProposal == null &&
            dueProtectedSlot == null &&
            activeGapCatchUp == null &&
            activeRestCheckIn == null &&
            activeEnergyBoosterNudge == null &&
            !breakTimer.isActive &&
            !inTier1Cooldown &&
            !wellnessBaseAssessment.suppressedForQuietNoiseHour
        ) {
            WellnessNudgeEvaluator.evaluateWellnessNudge(
                prefs = prefs,
                usableEnergy = snapshot.usableEnergy,
                phase = snapshot.phase,
                isCrashWindow = snapshot.phase == EnergyPhase.CRASH,
                continuousFocusMinutes = recentFocusMinutes,
                nowMillis = nowMillis,
                isFocusSessionActive = isFocusRunning
            )
        } else {
            null
        }

        val activePopupAssessment = when {
            deferredFocusAlerts.isNotEmpty() -> {
                val top = deferredFocusAlerts.first()
                val ageMins = ((nowMillis - top.enqueuedAtMillis) / 60_000L).coerceAtLeast(0L)
                com.neuroflow.app.domain.assistant.PopupIntelligenceEngine.assessUrgency(
                    prefs = prefs,
                    category = top.category,
                    itemId = top.itemId,
                    nowMillis = nowMillis,
                    zoneId = zoneId,
                    explicitRetryCount = top.retryCount,
                    alertAgeMinutes = ageMins
                ).let { assessed ->
                    val effectiveScore = if (assessed.isStaleDecayed) {
                        minOf(assessed.score, top.urgencyScore)
                    } else {
                        maxOf(assessed.score, top.urgencyScore)
                    }
                    val mode = com.neuroflow.app.domain.assistant.PopupIntelligenceEngine.resolveMode(prefs)
                    val tier = when {
                        assessed.isStaleDecayed -> assessed.tier
                        effectiveScore >= mode.tier3Threshold && prefs.popupModalTakeoverEnabled ->
                            com.neuroflow.app.domain.assistant.PopupEscalationTier.MODAL_TAKEOVER
                        effectiveScore >= mode.tier2Threshold ->
                            com.neuroflow.app.domain.assistant.PopupEscalationTier.ELEVATED_BANNER
                        else -> assessed.tier
                    }
                    assessed.copy(
                        score = effectiveScore,
                        tier = tier,
                        primaryReasonTag = if (assessed.isStaleDecayed) {
                            "Held · Decayed -${assessed.staleDecayPoints}pt"
                        } else {
                            "Held during Focus"
                        }
                    )
                }
            }
            urgentTaskProposal != null -> urgentTaskProposal.assessment
            dueCheckInProposal != null -> {
                val dailyState = SmartAssistantCodecs.parseDailyCheckInState(prefs.dailyCheckInStateJson, epochDay)
                val checkInRetries = dailyState[dueCheckInProposal.type]?.retryCount ?: 0
                val nowMinuteOfDay = java.time.Instant.ofEpochMilli(nowMillis).atZone(zoneId).let {
                    it.hour * 60 + it.minute
                }
                val (windowStartMin, _) = ProactiveCheckInCoordinator.resolveEffectiveWindow(
                    dueCheckInProposal.config,
                    prefs
                )
                val checkInAgeMins = (nowMinuteOfDay - windowStartMin).coerceAtLeast(0).toLong()
                com.neuroflow.app.domain.assistant.PopupIntelligenceEngine.assessUrgency(
                    prefs = prefs,
                    category = com.neuroflow.app.domain.assistant.PopupCategory.CHECK_IN,
                    itemId = dueCheckInProposal.type.name,
                    nowMillis = nowMillis,
                    zoneId = zoneId,
                    explicitRetryCount = checkInRetries,
                    usableEnergy = snapshot.usableEnergy,
                    energyPhase = snapshot.phase,
                    alertAgeMinutes = checkInAgeMins
                )
            }
            missedCheckInsProposal != null -> com.neuroflow.app.domain.assistant.PopupIntelligenceEngine.assessUrgency(
                prefs = prefs,
                category = com.neuroflow.app.domain.assistant.PopupCategory.CHECK_IN,
                itemId = "missed_catchup_${epochDay}",
                nowMillis = nowMillis,
                zoneId = zoneId,
                explicitRetryCount = if (missedCheckInsProposal.items.size >= 3) 1 else 0
            )
            dueProtectedSlot != null -> com.neuroflow.app.domain.assistant.PopupIntelligenceEngine.assessUrgency(
                prefs = prefs,
                category = com.neuroflow.app.domain.assistant.PopupCategory.TIME_GAP,
                itemId = dueProtectedSlot.sourceRefId,
                nowMillis = nowMillis,
                zoneId = zoneId
            )
            activeRestCheckIn != null -> burnoutAssessment
            activeGapCatchUp != null -> gapBaseAssessment
            activeEnergyBoosterNudge != null || wellnessNudge != null -> wellnessBaseAssessment
            else -> null
        }

        val queuedPopupCount = (deferredFocusAlerts.size - 1).coerceAtLeast(0) +
            (if (deferredFocusAlerts.isNotEmpty() && rawUrgentTaskProposal != null) 1 else 0)

        val hydrationCount = if (prefs.todayHydrationEpochDay == epochDay) prefs.todayHydrationCount else 0
        val sleepScheduleShiftProposal = com.neuroflow.app.data.sleep.OvernightSleepDetector.evaluateScheduleShiftProposal(
            sleepLogs = sleepLogs,
            prefs = prefs,
            nowMillis = nowMillis,
            zoneId = zoneId
        )

        SmartAssistantUiState(
            dueCheckInProposal = dueCheckInProposal,
            dueCheckIn = dueCheckIn,
            missedCheckInsProposal = missedCheckInsProposal,
            dueProtectedSlot = dueProtectedSlot,
            activeGapCatchUp = activeGapCatchUp,
            isEveningGapWrapUp = isEveningGapWrapUp,
            activeRestCheckIn = activeRestCheckIn,
            burnoutRiskState = burnoutRiskState,
            breakTimer = breakTimer,
            activeEnergyBoosterNudge = activeEnergyBoosterNudge,
            activeWellnessNudge = wellnessNudge,
            deferredFocusAlerts = deferredFocusAlerts,
            urgentTaskProposal = urgentTaskProposal,
            activePopupAssessment = activePopupAssessment,
            queuedPopupCount = queuedPopupCount,
            todayLogbook = todayLogbook,
            todayHydrationCount = hydrationCount,
            preferences = prefs,
            toastMessage = toast,
            allTasks = activeTasks + completedTasks,
            appUsageSnapshots = timeUsage.snapshots,
            appCategoryRules = timeUsage.rules,
            recentActivityLogs = timeUsage.logs,
            detectedOvernightSleep = detectedOvernightSleep,
            sleepScheduleShiftProposal = sleepScheduleShiftProposal
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        SmartAssistantUiState()
    )

    /**
     * Logs an exact bedtime -> wake time sleep interval through the canonical SleepPressureRepository
     * pipeline, replacing any overlapping synthetic AUTO_DEFAULT or prior same-night manual log so
     * Sleep History, Borbély pressure, and Vault Logbook stay 100% consistent.
     */
    fun logSleepInterval(bedtimeMillis: Long, wakeMillis: Long, fromCatchUp: Boolean = false) {
        viewModelScope.launch {
            if (fromCatchUp) {
                val remainingBefore = uiState.value.missedCheckInsProposal?.items?.count { it.type != CheckInLogType.SLEEP_RECAP } ?: 0
                _catchUpFlowActive.value = remainingBefore > 0
            } else {
                _catchUpFlowActive.value = false
            }
            val now = System.currentTimeMillis()
            val zoneId = ZoneId.systemDefault()
            val epochDay = SmartAssistantCodecs.currentEpochDay(now, zoneId)
            val safeBed = minOf(bedtimeMillis, wakeMillis)
            val safeWake = maxOf(bedtimeMillis, wakeMillis).coerceAtMost(now + 10 * 60_000L)
            val durationMinutes = ((safeWake - safeBed) / 60_000L).toInt()
            if (durationMinutes < 15 || durationMinutes > SleepPressureRepository.MAX_SLEEP_LOG_DURATION_MINUTES) {
                _toastMessage.value = "Sleep duration must be between 15m and 16h"
                return@launch
            }

            // Clear any overlapping manual or auto-estimated logs for the same sleep window to prevent duplicates/mismatches
            val overlapping = sleepLogRepository?.getOverlapping(safeBed - 30 * 60_000L, safeWake + 30 * 60_000L).orEmpty()
            overlapping.forEach { existing ->
                if (com.neuroflow.app.data.sleep.OvernightSleepDetector.isAutoEstimatedSource(existing.source) ||
                    existing.source == "MANUAL"
                ) {
                    if (sleepPressureRepository != null) {
                        sleepPressureRepository.deleteSleepLog(existing.id)
                    } else {
                        sleepLogRepository?.deleteById(existing.id)
                    }
                }
            }

            if (sleepPressureRepository != null) {
                val res = sleepPressureRepository.addSleepLog(safeBed, safeWake)
                if (res is SleepPressureRepository.AddSleepLogResult.TooLong) {
                    _toastMessage.value = "Sleep log cannot exceed 16 hours"
                    return@launch
                }
            } else {
                sleepLogRepository?.addLog(
                    startAt = safeBed,
                    endAt = safeWake,
                    source = "MANUAL",
                    notes = "Logged via Smart Check-In"
                )
            }

            val bedLabel = SmartAssistantCodecs.formatTimestampShort(safeBed, zoneId)
            val wakeLabel = SmartAssistantCodecs.formatTimestampShort(safeWake, zoneId)
            val durLabel = SmartAssistantCodecs.formatDurationCompact(durationMinutes)

            preferencesDataStore.updateDailyCheckInRecord(
                epochDay = epochDay,
                record = CheckInDailyRecord(
                    type = CheckInLogType.SLEEP_RECAP,
                    status = CheckInDailyStatus.LOGGED,
                    loggedAtMillis = safeWake,
                    detailLabel = "$bedLabel → $wakeLabel ($durLabel)"
                ),
                promptHandledAtMillis = now
            )
            preferencesDataStore.recordPopupInteraction(
                category = com.neuroflow.app.domain.assistant.PopupCategory.CHECK_IN,
                itemId = CheckInLogType.SLEEP_RECAP.name,
                outcome = com.neuroflow.app.domain.assistant.PopupInteractionOutcome.ACTED,
                nowMillis = now
            )
            _sessionDismissedTypes.value = _sessionDismissedTypes.value - CheckInLogType.SLEEP_RECAP
            _toastMessage.value = "🌙 Sleep logged: $bedLabel → $wakeLabel ($durLabel)"
        }
    }

    fun logCheckInAtTime(
        type: CheckInLogType,
        occurredAtMillis: Long,
        intensityOrSubtype: String = "Normal",
        durationMinutesOverride: Int? = null,
        fromCatchUp: Boolean = false
    ) {
        viewModelScope.launch {
            if (fromCatchUp) {
                val remainingBefore = uiState.value.missedCheckInsProposal?.items?.count { it.type != type } ?: 0
                _catchUpFlowActive.value = remainingBefore > 0
            } else {
                _catchUpFlowActive.value = false
            }
            val now = System.currentTimeMillis()
            val zoneId = ZoneId.systemDefault()
            val epochDay = SmartAssistantCodecs.currentEpochDay(now, zoneId)
            val clampedTs = occurredAtMillis.coerceAtMost(now)

            when (type) {
                CheckInLogType.SNACKS -> {
                    val intensity = when (intensityOrSubtype.lowercase()) {
                        "light" -> 0.75
                        "heavy" -> 1.25
                        else -> 1.0
                    }
                    val duration = durationMinutesOverride ?: 10
                    preferencesDataStore.recordPhysiologicalEvent(
                        type = PhysiologicalEventType.SNACK,
                        timestampMillis = clampedTs,
                        durationMinutes = duration,
                        intensity = intensity,
                        sourceCheckInType = type.name
                    )
                }
                CheckInLogType.BREAKFAST, CheckInLogType.LUNCH, CheckInLogType.DINNER -> {
                    val intensity = when (intensityOrSubtype.lowercase()) {
                        "light" -> 0.65
                        "heavy" -> 1.35
                        else -> 1.0
                    }
                    val duration = durationMinutesOverride ?: 30
                    preferencesDataStore.recordPhysiologicalEvent(
                        type = PhysiologicalEventType.MEAL,
                        timestampMillis = clampedTs,
                        durationMinutes = duration,
                        intensity = intensity,
                        sourceCheckInType = type.name
                    )
                }
                CheckInLogType.WORKOUT -> {
                    val intensity = when (intensityOrSubtype.lowercase()) {
                        "light" -> 0.7
                        "intense", "heavy" -> 1.3
                        else -> 1.0
                    }
                    val duration = (durationMinutesOverride ?: 40).coerceIn(10, 180)
                    preferencesDataStore.recordPhysiologicalEvent(
                        type = PhysiologicalEventType.WORKOUT,
                        timestampMillis = clampedTs,
                        durationMinutes = duration,
                        intensity = intensity,
                        sourceCheckInType = type.name
                    )
                }
                CheckInLogType.NAP -> {
                    val duration = (durationMinutesOverride ?: 20).coerceIn(10, 120)
                    preferencesDataStore.recordPhysiologicalEvent(
                        type = PhysiologicalEventType.NAP,
                        timestampMillis = clampedTs,
                        durationMinutes = duration,
                        intensity = 1.0,
                        sourceCheckInType = type.name
                    )
                }
                CheckInLogType.CAFFEINE -> {
                    val stimType = when (intensityOrSubtype.lowercase()) {
                        "tea" -> StimulantType.GREEN_TEA_L_THEANINE
                        "med ir" -> StimulantType.PRESCRIPTION_STIMULANT_IR
                        "med xr" -> StimulantType.PRESCRIPTION_STIMULANT_XR
                        else -> StimulantType.CAFFEINE
                    }
                    preferencesDataStore.recordStimulantDose(
                        type = stimType,
                        timestampMillis = clampedTs
                    )
                }
                CheckInLogType.SLEEP_RECAP -> {
                    // Fallback if called directly; prefer logSleepInterval(bedtimeMillis, wakeMillis)
                    val durMs = ((durationMinutesOverride ?: 450).coerceIn(15, 960)) * 60_000L
                    logSleepInterval(bedtimeMillis = clampedTs - durMs, wakeMillis = clampedTs, fromCatchUp = fromCatchUp)
                    return@launch
                }
            }

            val detail = when {
                type.supportsDuration && durationMinutesOverride != null -> "${durationMinutesOverride}m · $intensityOrSubtype"
                else -> intensityOrSubtype
            }
            preferencesDataStore.updateDailyCheckInRecord(
                epochDay = epochDay,
                record = CheckInDailyRecord(
                    type = type,
                    status = CheckInDailyStatus.LOGGED,
                    loggedAtMillis = clampedTs,
                    detailLabel = detail
                ),
                promptHandledAtMillis = now
            )
            preferencesDataStore.recordPopupInteraction(
                category = com.neuroflow.app.domain.assistant.PopupCategory.CHECK_IN,
                itemId = type.name,
                outcome = com.neuroflow.app.domain.assistant.PopupInteractionOutcome.ACTED,
                nowMillis = now
            )
            _sessionDismissedTypes.value = _sessionDismissedTypes.value - type
            val formattedTime = SmartAssistantCodecs.formatTimestampShort(clampedTs, zoneId)
            _toastMessage.value = "${type.emoji} ${type.displayName} logged for $formattedTime"
        }
    }

    fun removeCheckInLog(type: CheckInLogType, fallbackLoggedAtMillis: Long? = null) {
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val zoneId = ZoneId.systemDefault()
            val epochDay = SmartAssistantCodecs.currentEpochDay(now, zoneId)
            preferencesDataStore.removeDailyCheckInRecord(
                epochDay = epochDay,
                type = type,
                fallbackLoggedTimestampMillis = fallbackLoggedAtMillis
            )
            _sessionDismissedTypes.value = _sessionDismissedTypes.value - type
            _toastMessage.value = "Removed ${type.displayName.lowercase()} log 🗑️"
        }
    }

    fun quickSnoozeCheckIn(
        type: CheckInLogType,
        minutes: Int = ProactiveCheckInCoordinator.DEFAULT_QUICK_SNOOZE_MINUTES
    ) {
        val safeMins = minutes.coerceIn(10, 120)
        snoozeCheckInUntil(type, System.currentTimeMillis() + safeMins * 60_000L)
    }

    fun snoozeCheckInUntil(type: CheckInLogType, targetMillis: Long) {
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val zoneId = ZoneId.systemDefault()
            val epochDay = SmartAssistantCodecs.currentEpochDay(now, zoneId)
            val safeTarget = maxOf(targetMillis, now + 5 * 60_000L)
            val prefs = preferencesDataStore.preferencesFlow.first()
            val existingRetry = SmartAssistantCodecs.parseDailyCheckInState(
                prefs.dailyCheckInStateJson,
                epochDay
            )[type]?.retryCount ?: 0

            preferencesDataStore.updateDailyCheckInRecord(
                epochDay = epochDay,
                record = CheckInDailyRecord(
                    type = type,
                    status = CheckInDailyStatus.SNOOZED,
                    snoozedUntilMillis = safeTarget,
                    retryCount = existingRetry
                ),
                promptHandledAtMillis = now
            )
            preferencesDataStore.recordPopupInteraction(
                category = com.neuroflow.app.domain.assistant.PopupCategory.CHECK_IN,
                itemId = type.name,
                outcome = com.neuroflow.app.domain.assistant.PopupInteractionOutcome.SNOOZED,
                nowMillis = now
            )
            _sessionDismissedTypes.value = _sessionDismissedTypes.value - type
            val formattedTime = SmartAssistantCodecs.formatTimestampShort(safeTarget, zoneId)
            _toastMessage.value = "Got it — I'll ask about ${type.displayName.lowercase()} after $formattedTime"
        }
    }

    fun skipCheckInToday(type: CheckInLogType, fromCatchUp: Boolean = false) {
        viewModelScope.launch {
            if (fromCatchUp) {
                val remainingBefore = uiState.value.missedCheckInsProposal?.items?.count { it.type != type } ?: 0
                _catchUpFlowActive.value = remainingBefore > 0
            } else {
                _catchUpFlowActive.value = false
            }
            val now = System.currentTimeMillis()
            val epochDay = SmartAssistantCodecs.currentEpochDay(now)
            preferencesDataStore.updateDailyCheckInRecord(
                epochDay = epochDay,
                record = CheckInDailyRecord(
                    type = type,
                    status = CheckInDailyStatus.SKIPPED
                ),
                promptHandledAtMillis = now
            )
            preferencesDataStore.recordPopupInteraction(
                category = com.neuroflow.app.domain.assistant.PopupCategory.CHECK_IN,
                itemId = type.name,
                outcome = com.neuroflow.app.domain.assistant.PopupInteractionOutcome.SKIPPED,
                nowMillis = now
            )
            _sessionDismissedTypes.value = _sessionDismissedTypes.value + type
            _toastMessage.value = "Skipped ${type.displayName.lowercase()} for today"
        }
    }

    fun dismissCheckInTemporarily(type: CheckInLogType) {
        viewModelScope.launch {
            _catchUpFlowActive.value = false
            val now = System.currentTimeMillis()
            val zoneId = ZoneId.systemDefault()
            val zdt = java.time.Instant.ofEpochMilli(now).atZone(zoneId)
            val epochDay = zdt.toLocalDate().toEpochDay()
            val nowMinute = zdt.hour * 60 + zdt.minute
            val prefs = preferencesDataStore.preferencesFlow.first()
            val configs = SmartAssistantCodecs.parseCheckInConfigs(prefs.checkInConfigJson)
            val cfg = configs.firstOrNull { it.type == type } ?: CheckInConfigEntry(type)
            val (_, effectiveEnd) = ProactiveCheckInCoordinator.resolveEffectiveWindow(cfg, prefs)
            val existingRetry = SmartAssistantCodecs.parseDailyCheckInState(
                prefs.dailyCheckInStateJson,
                epochDay
            )[type]?.retryCount ?: 0

            val assessment = com.neuroflow.app.domain.assistant.PopupIntelligenceEngine.assessUrgency(
                prefs = prefs,
                category = com.neuroflow.app.domain.assistant.PopupCategory.CHECK_IN,
                itemId = type.name,
                nowMillis = now,
                zoneId = zoneId,
                explicitRetryCount = existingRetry + 1
            )
            val remainingMinutes = effectiveEnd - nowMinute
            val baseFollowUp = if (remainingMinutes >= ProactiveCheckInCoordinator.DISMISS_FOLLOW_UP_MINUTES) {
                ProactiveCheckInCoordinator.DISMISS_FOLLOW_UP_MINUTES
            } else {
                ProactiveCheckInCoordinator.CATCH_UP_SNOOZE_MINUTES
            }
            val followUpMinutes = minOf(baseFollowUp, assessment.suggestedSnoozeMinutes).coerceAtLeast(10)
            val followUpTarget = now + followUpMinutes * 60_000L
            preferencesDataStore.updateDailyCheckInRecord(
                epochDay = epochDay,
                record = CheckInDailyRecord(
                    type = type,
                    status = CheckInDailyStatus.SNOOZED,
                    snoozedUntilMillis = followUpTarget,
                    retryCount = existingRetry + 1
                ),
                promptHandledAtMillis = now
            )
            preferencesDataStore.recordPopupInteraction(
                category = com.neuroflow.app.domain.assistant.PopupCategory.CHECK_IN,
                itemId = type.name,
                outcome = com.neuroflow.app.domain.assistant.PopupInteractionOutcome.DISMISSED,
                nowMillis = now,
                snoozeUntilMillis = followUpTarget
            )
            _sessionDismissedTypes.value = _sessionDismissedTypes.value - type
            _toastMessage.value = "Okay — I'll check back about ${type.displayName.lowercase()} in ${followUpMinutes}m"
        }
    }

    fun logMissedCheckInAtDefault(item: MissedCheckInItem) {
        val now = System.currentTimeMillis()
        val zoneId = ZoneId.systemDefault()
        if (item.type == CheckInLogType.SLEEP_RECAP) {
            val detected = _detectedOvernightSleep.value
            val (bedMillis, wakeMillis) = if (detected != null) {
                detected.detectedBedtimeMillis to detected.detectedWakeMillis
            } else {
                val prefs = uiState.value.preferences
                SmartAssistantCodecs.resolveLastNightSleepInterval(
                    bedHour = prefs.sleepHour,
                    bedMinute = 0,
                    wakeHour = prefs.wakeUpHour,
                    wakeMinute = 0,
                    nowMillis = now,
                    zoneId = zoneId
                )
            }
            logSleepInterval(bedtimeMillis = bedMillis, wakeMillis = wakeMillis, fromCatchUp = true)
            return
        }
        val today = java.time.Instant.ofEpochMilli(now).atZone(zoneId).toLocalDate()
        val scheduledMillis = today
            .atTime(
                (item.effectiveStartMinute / 60).coerceIn(0, 23),
                (item.effectiveStartMinute % 60).coerceIn(0, 59)
            )
            .atZone(zoneId)
            .toInstant()
            .toEpochMilli()
            .coerceAtMost(now)
        val defaultDetail = if (item.type.supportsStimulantSubtype) "Coffee" else "Normal"
        val defaultDuration = when (item.type) {
            CheckInLogType.NAP -> 20
            CheckInLogType.WORKOUT -> 30
            else -> null
        }
        logCheckInAtTime(
            type = item.type,
            occurredAtMillis = scheduledMillis,
            intensityOrSubtype = defaultDetail,
            durationMinutesOverride = defaultDuration,
            fromCatchUp = true
        )
    }

    fun snoozeMissedCatchUp(
        types: List<CheckInLogType>,
        minutes: Int = ProactiveCheckInCoordinator.CATCH_UP_SNOOZE_MINUTES
    ) {
        if (types.isEmpty()) return
        viewModelScope.launch {
            _catchUpFlowActive.value = false
            val now = System.currentTimeMillis()
            val zoneId = ZoneId.systemDefault()
            val epochDay = SmartAssistantCodecs.currentEpochDay(now, zoneId)
            val safeMins = minutes.coerceIn(15, 180)
            val targetMillis = now + safeMins * 60_000L
            val prefs = preferencesDataStore.preferencesFlow.first()
            val existing = SmartAssistantCodecs.parseDailyCheckInState(prefs.dailyCheckInStateJson, epochDay)
            val updatedRecords = types.map { t ->
                val prevRetry = existing[t]?.retryCount ?: 0
                CheckInDailyRecord(
                    type = t,
                    status = CheckInDailyStatus.SNOOZED,
                    snoozedUntilMillis = targetMillis,
                    retryCount = prevRetry + 1
                )
            }
            preferencesDataStore.updateDailyCheckInRecords(
                epochDay = epochDay,
                records = updatedRecords,
                promptHandledAtMillis = now
            )
            _toastMessage.value = "Got it — I'll ask about those missed logs again in ${safeMins}m"
        }
    }

    fun skipAllMissedCatchUp(types: List<CheckInLogType>) {
        if (types.isEmpty()) return
        viewModelScope.launch {
            _catchUpFlowActive.value = false
            val now = System.currentTimeMillis()
            val epochDay = SmartAssistantCodecs.currentEpochDay(now)
            val updatedRecords = types.map { t ->
                CheckInDailyRecord(
                    type = t,
                    status = CheckInDailyStatus.SKIPPED
                )
            }
            preferencesDataStore.updateDailyCheckInRecords(
                epochDay = epochDay,
                records = updatedRecords,
                promptHandledAtMillis = now
            )
            _toastMessage.value = "Marked missed bio logs as skipped for today"
        }
    }

    fun logHydrationDrink() {
        viewModelScope.launch {
            preferencesDataStore.recordHydrationDrink()
            preferencesDataStore.recordPopupInteraction(
                category = com.neuroflow.app.domain.assistant.PopupCategory.WELLNESS_ENERGY,
                itemId = "hydration",
                outcome = com.neuroflow.app.domain.assistant.PopupInteractionOutcome.ACTED
            )
            _toastMessage.value = "💧 Hydration logged — stay sharp!"
        }
    }

    fun dismissWellnessNudge() {
        viewModelScope.launch {
            preferencesDataStore.dismissWellnessNudge()
            preferencesDataStore.recordPopupInteraction(
                category = com.neuroflow.app.domain.assistant.PopupCategory.WELLNESS_ENERGY,
                itemId = "wellness_nudge",
                outcome = com.neuroflow.app.domain.assistant.PopupInteractionOutcome.DISMISSED
            )
        }
    }

    fun logRestBreak(
        durationMinutes: Int,
        source: RestBreakSource = RestBreakSource.MANUAL_CONFIRM
    ) {
        val safeMins = durationMinutes.coerceIn(1, 240)
        breakTimerJob?.cancel()
        breakTimerJob = null
        _breakTimer.value = ActiveBreakTimerState()
        viewModelScope.launch {
            preferencesDataStore.recordRestBreak(
                durationMinutes = safeMins,
                source = source
            )
            preferencesDataStore.recordPopupInteraction(
                category = com.neuroflow.app.domain.assistant.PopupCategory.BURNOUT_REST,
                itemId = "burnout_rest",
                outcome = com.neuroflow.app.domain.assistant.PopupInteractionOutcome.ACTED
            )
            _toastMessage.value = "🌿 ${safeMins}m rest logged — burnout pressure eased!"
        }
    }

    fun snoozeRestCheckInNotYet(followUpMinutes: Int = BurnoutGuardEngine.REST_CHECK_IN_FOLLOW_UP_MINUTES) {
        val mins = followUpMinutes.coerceIn(10, 30)
        viewModelScope.launch {
            val prefs = preferencesDataStore.preferencesFlow.first()
            val now = System.currentTimeMillis()
            val assessment = com.neuroflow.app.domain.assistant.PopupIntelligenceEngine.assessUrgency(
                prefs = prefs,
                category = com.neuroflow.app.domain.assistant.PopupCategory.BURNOUT_REST,
                itemId = "burnout_rest",
                nowMillis = now,
                burnoutRiskLevel = uiState.value.burnoutRiskState.riskLevel,
                unbrokenLoadMinutes = uiState.value.burnoutRiskState.unbrokenLoadMinutes
            )
            val compressedMins = minOf(mins, assessment.suggestedSnoozeMinutes).coerceAtLeast(10)
            preferencesDataStore.snoozeRestCheckIn(followUpMinutes = compressedMins)
            preferencesDataStore.recordPopupInteraction(
                category = com.neuroflow.app.domain.assistant.PopupCategory.BURNOUT_REST,
                itemId = "burnout_rest",
                outcome = com.neuroflow.app.domain.assistant.PopupInteractionOutcome.SNOOZED,
                nowMillis = now,
                snoozeUntilMillis = now + compressedMins * 60_000L
            )
            _toastMessage.value = "Got it — I'll check in again in ${compressedMins}m"
        }
    }

    fun startBreakTimer(durationMinutes: Int) {
        val safeMins = durationMinutes.coerceIn(1, 60)
        val totalSecs = safeMins * 60
        breakTimerJob?.cancel()
        _breakTimer.value = ActiveBreakTimerState(
            totalSeconds = totalSecs,
            remainingSeconds = totalSecs,
            isRunning = true,
            isPaused = false,
            startedAtMillis = System.currentTimeMillis()
        )
        _toastMessage.value = "🌿 ${safeMins}m break timer started — take a breather"
        breakTimerJob = viewModelScope.launch {
            while (isActive) {
                delay(1_000L)
                val current = _breakTimer.value
                if (!current.isActive) break
                if (current.isPaused) continue
                val nextRemaining = (current.remainingSeconds - 1).coerceAtLeast(0)
                if (nextRemaining == 0) {
                    _breakTimer.value = ActiveBreakTimerState()
                    preferencesDataStore.recordRestBreak(
                        durationMinutes = safeMins,
                        source = RestBreakSource.BREAK_TIMER
                    )
                    _toastMessage.value = "🌿 ${safeMins}m break complete — rest logged & energy refreshed!"
                    break
                } else {
                    _breakTimer.value = current.copy(remainingSeconds = nextRemaining)
                }
            }
        }
    }

    fun togglePauseBreakTimer() {
        val current = _breakTimer.value
        if (!current.isActive) return
        _breakTimer.value = current.copy(
            isPaused = !current.isPaused,
            isRunning = current.isPaused
        )
    }

    fun finishBreakTimerEarly() {
        val current = _breakTimer.value
        breakTimerJob?.cancel()
        breakTimerJob = null
        _breakTimer.value = ActiveBreakTimerState()
        val elapsedMins = ((current.totalSeconds - current.remainingSeconds) / 60.0).let {
            if (it >= 0.75) kotlin.math.max(1, it.toInt()) else 0
        }
        if (elapsedMins > 0) {
            viewModelScope.launch {
                preferencesDataStore.recordRestBreak(
                    durationMinutes = elapsedMins,
                    source = RestBreakSource.BREAK_TIMER
                )
                _toastMessage.value = "🌿 ${elapsedMins}m rest logged — welcome back!"
            }
        } else {
            _toastMessage.value = "Break timer ended"
        }
    }

    fun cancelBreakTimer() {
        breakTimerJob?.cancel()
        breakTimerJob = null
        _breakTimer.value = ActiveBreakTimerState()
    }

    fun completeEnergyBoosterFromNudge(rec: com.neuroflow.app.domain.assistant.EnergyBoosterRecommendation) {
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val prefs = preferencesDataStore.preferencesFlow.first()
            val stims = com.neuroflow.app.data.local.parseStimulantLogs(prefs.stimulantLogsJson)
            val remaining = com.neuroflow.app.domain.assistant.EnergyBoosterEngine.remainingCooldownMinutes(
                type = rec.type,
                prefs = prefs,
                stimulants = stims,
                naps = emptyList(),
                nowMillis = now
            )
            if (remaining > 0) {
                val wait = com.neuroflow.app.domain.assistant.EnergyBoosterEngine.formatCooldownCompact(remaining)
                _toastMessage.value = "⏳ ${rec.title} already logged — available again in $wait"
                return@launch
            }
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
                        source = RestBreakSource.MANUAL_CONFIRM,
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
            // Enforce unified global popup cooldown after completing any booster from the popup
            preferencesDataStore.snoozeEnergyBoosterNudge(snoozeMinutes = 20, nowMillis = now)
            preferencesDataStore.recordPopupInteraction(
                category = com.neuroflow.app.domain.assistant.PopupCategory.WELLNESS_ENERGY,
                itemId = rec.type.name,
                outcome = com.neuroflow.app.domain.assistant.PopupInteractionOutcome.ACTED,
                nowMillis = now
            )
            _toastMessage.value = "${rec.emoji} ${rec.title} logged — energy curve updated!"
        }
    }

    fun snoozeEnergyBoosterNudge(snoozeMinutes: Int = 45) {
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            preferencesDataStore.snoozeEnergyBoosterNudge(snoozeMinutes = snoozeMinutes)
            preferencesDataStore.recordPopupInteraction(
                category = com.neuroflow.app.domain.assistant.PopupCategory.WELLNESS_ENERGY,
                itemId = "energy_booster",
                outcome = com.neuroflow.app.domain.assistant.PopupInteractionOutcome.SNOOZED,
                nowMillis = now,
                snoozeUntilMillis = now + snoozeMinutes * 60_000L
            )
        }
    }

    fun confirmProtectedSlot(item: PendingProtectedSlotItem) {
        viewModelScope.launch {
            timeActivityLogRepository?.confirmProtectedSlot(item)
            preferencesDataStore.recordPopupInteraction(
                category = com.neuroflow.app.domain.assistant.PopupCategory.TIME_GAP,
                itemId = item.sourceRefId,
                outcome = com.neuroflow.app.domain.assistant.PopupInteractionOutcome.ACTED
            )
            _snoozedProtectedSlotRefs.value = _snoozedProtectedSlotRefs.value - item.sourceRefId
            _toastMessage.value = "Logged ${item.slot.label.ifBlank { item.mappedBucket.displayName }} (${formatDurationBrief(item.slot.durationMinutes)})"
        }
    }

    fun skipProtectedSlot(item: PendingProtectedSlotItem) {
        viewModelScope.launch {
            timeActivityLogRepository?.skipProtectedSlot(item)
            preferencesDataStore.recordPopupInteraction(
                category = com.neuroflow.app.domain.assistant.PopupCategory.TIME_GAP,
                itemId = item.sourceRefId,
                outcome = com.neuroflow.app.domain.assistant.PopupInteractionOutcome.SKIPPED
            )
            _snoozedProtectedSlotRefs.value = _snoozedProtectedSlotRefs.value - item.sourceRefId
            _toastMessage.value = "Skipped ${item.slot.label.ifBlank { "slot" }} for today"
        }
    }

    fun snoozeProtectedSlot(refId: String) {
        _snoozedProtectedSlotRefs.value = _snoozedProtectedSlotRefs.value + refId
        recordPopupOutcome(
            category = com.neuroflow.app.domain.assistant.PopupCategory.TIME_GAP,
            itemId = refId,
            outcome = com.neuroflow.app.domain.assistant.PopupInteractionOutcome.SNOOZED,
            snoozeMinutes = 20
        )
    }

    fun logGapCatchUpQuick(
        guess: SmartGapGuess,
        bucket: TimeBucket = guess.suggestedBucket,
        label: String = guess.suggestedLabel,
        subtype: String = guess.suggestedSubtype,
        isEveningWrapUp: Boolean = false
    ) {
        viewModelScope.launch {
            val epochDay = SmartAssistantCodecs.currentEpochDay(guess.gapEndMillis)
            timeActivityLogRepository?.logGapCatchUp(
                epochDay = epochDay,
                gapStartMillis = guess.gapStartMillis,
                gapEndMillis = guess.gapEndMillis,
                bucket = bucket,
                label = label,
                subtype = subtype
            )
            if (isEveningWrapUp) {
                preferencesDataStore.markEveningGapWrapUpShown(epochDay)
            }
            preferencesDataStore.recordPopupInteraction(
                category = com.neuroflow.app.domain.assistant.PopupCategory.TIME_GAP,
                itemId = "gap_${epochDay}",
                outcome = com.neuroflow.app.domain.assistant.PopupInteractionOutcome.ACTED
            )
            _dismissedGapStarts.value = _dismissedGapStarts.value + guess.gapStartMillis
            _toastMessage.value = "Logged ${formatDurationBrief(guess.durationMinutes)} · $label"
        }
    }

    fun leaveGapInvisible(guess: SmartGapGuess, isEveningWrapUp: Boolean = false) {
        viewModelScope.launch {
            val epochDay = SmartAssistantCodecs.currentEpochDay(guess.gapEndMillis)
            timeActivityLogRepository?.skipGapCatchUp(
                epochDay = epochDay,
                gapStartMillis = guess.gapStartMillis,
                gapEndMillis = guess.gapEndMillis
            )
            if (isEveningWrapUp) {
                preferencesDataStore.markEveningGapWrapUpShown(epochDay)
            }
            preferencesDataStore.recordPopupInteraction(
                category = com.neuroflow.app.domain.assistant.PopupCategory.TIME_GAP,
                itemId = "gap_${epochDay}",
                outcome = com.neuroflow.app.domain.assistant.PopupInteractionOutcome.SKIPPED
            )
            _dismissedGapStarts.value = _dismissedGapStarts.value + guess.gapStartMillis
        }
    }

    fun dismissGapPromptTemporarily(gapStartMillis: Long, isEveningWrapUp: Boolean = false) {
        viewModelScope.launch {
            val epochDay = SmartAssistantCodecs.currentEpochDay(System.currentTimeMillis())
            if (isEveningWrapUp) {
                preferencesDataStore.markEveningGapWrapUpShown(epochDay)
            }
            preferencesDataStore.recordPopupInteraction(
                category = com.neuroflow.app.domain.assistant.PopupCategory.TIME_GAP,
                itemId = "gap_${epochDay}",
                outcome = com.neuroflow.app.domain.assistant.PopupInteractionOutcome.DISMISSED
            )
            _dismissedGapStarts.value = _dismissedGapStarts.value + gapStartMillis
        }
    }

    fun saveTimeBlockFromOverlay(request: SavedTimeBlockRequest) {
        viewModelScope.launch {
            val msg = timeBlockPersistenceCoordinator?.saveTimeBlock(request)
                ?: "Saved ${formatDurationBrief(request.durationMinutes)}"
            _toastMessage.value = msg
        }
    }

    fun deleteTimeBlockFromOverlay(editLogId: String?, editSessionId: String?) {
        viewModelScope.launch {
            val msg = timeBlockPersistenceCoordinator?.deleteTimeBlock(editLogId, editSessionId)
                ?: "Removed time block"
            _toastMessage.value = msg
        }
    }

    fun clearToastMessage() {
        _toastMessage.value = null
    }

    // ── Smart Popup Habit Telemetry & 1-Tap Action Chaining ────────────────────────

    fun recordPopupOutcome(
        category: com.neuroflow.app.domain.assistant.PopupCategory,
        itemId: String,
        outcome: com.neuroflow.app.domain.assistant.PopupInteractionOutcome,
        snoozeMinutes: Int? = null
    ) {
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            preferencesDataStore.recordPopupInteraction(
                category = category,
                itemId = itemId,
                outcome = outcome,
                nowMillis = now,
                snoozeUntilMillis = snoozeMinutes?.let { now + it * 60_000L }
            )
        }
    }

    fun actOnUrgentTask(proposal: com.neuroflow.app.domain.assistant.UrgentTaskPopupProposal) {
        viewModelScope.launch {
            val category = when (proposal.reason) {
                com.neuroflow.app.domain.assistant.UrgentTaskPopupReason.AVOIDED_FROG ->
                    com.neuroflow.app.domain.assistant.PopupCategory.AUTONOMY_AVOIDANCE
                com.neuroflow.app.domain.assistant.UrgentTaskPopupReason.STREAK_AT_RISK ->
                    com.neuroflow.app.domain.assistant.PopupCategory.STREAK_RISK
                else -> com.neuroflow.app.domain.assistant.PopupCategory.TASK_DEADLINE
            }
            val itemId = proposal.task?.id ?: "streak_${SmartAssistantCodecs.currentEpochDay(System.currentTimeMillis())}"
            preferencesDataStore.recordPopupInteraction(
                category = category,
                itemId = itemId,
                outcome = com.neuroflow.app.domain.assistant.PopupInteractionOutcome.ACTED
            )
            preferencesDataStore.dequeueDeferredPopupAlert("${category.key}:$itemId")
            preferencesDataStore.recordDistractionFocusReset()
        }
    }

    fun completeTaskFromPopup(taskId: String) {
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val task = taskRepository?.getById(taskId)
            if (task != null) {
                taskRepository?.completeAndRecur(task, now)
                preferencesDataStore.recordPopupInteraction(
                    category = com.neuroflow.app.domain.assistant.PopupCategory.TASK_DEADLINE,
                    itemId = taskId,
                    outcome = com.neuroflow.app.domain.assistant.PopupInteractionOutcome.ACTED,
                    nowMillis = now
                )
                preferencesDataStore.dequeueDeferredPopupAlert(
                    "${com.neuroflow.app.domain.assistant.PopupCategory.TASK_DEADLINE.key}:$taskId",
                    nowMillis = now
                )
                preferencesDataStore.dequeueDeferredPopupAlert(
                    "${com.neuroflow.app.domain.assistant.PopupCategory.AUTONOMY_AVOIDANCE.key}:$taskId",
                    nowMillis = now
                )
                preferencesDataStore.recordDistractionFocusReset(nowMillis = now)
                _toastMessage.value = "✅ Completed \"${task.title}\""
            }
        }
    }

    fun rescheduleTaskFromPopup(taskId: String, deltaMinutes: Int = 60) {
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val task = taskRepository?.getById(taskId)
            if (task != null) {
                val targetMs = maxOf(now + deltaMinutes * 60_000L, (task.scheduledTime ?: now) + deltaMinutes * 60_000L)
                val newDate = com.neuroflow.app.data.local.entity.startOfLocalDay(targetMs)
                taskRepository?.update(
                    task.copy(
                        scheduledDate = newDate,
                        scheduledTime = targetMs,
                        deadlineDate = if (task.deadlineDate != null) newDate else null,
                        deadlineTime = if (task.deadlineTime != null) targetMs else null,
                        postponeCount = task.postponeCount + 1,
                        updatedAt = now
                    )
                )
                preferencesDataStore.recordPopupInteraction(
                    category = com.neuroflow.app.domain.assistant.PopupCategory.TASK_DEADLINE,
                    itemId = taskId,
                    outcome = com.neuroflow.app.domain.assistant.PopupInteractionOutcome.RESCHEDULED,
                    nowMillis = now,
                    snoozeUntilMillis = targetMs
                )
                preferencesDataStore.dequeueDeferredPopupAlert(
                    "${com.neuroflow.app.domain.assistant.PopupCategory.TASK_DEADLINE.key}:$taskId",
                    nowMillis = now
                )
                preferencesDataStore.dequeueDeferredPopupAlert(
                    "${com.neuroflow.app.domain.assistant.PopupCategory.AUTONOMY_AVOIDANCE.key}:$taskId",
                    nowMillis = now
                )
                preferencesDataStore.recordDistractionFocusReset(nowMillis = now)
                _toastMessage.value = "⏱️ Rescheduled \"${task.title}\" +${deltaMinutes}m"
            }
        }
    }

    fun snoozeUrgentTaskPopup(proposal: com.neuroflow.app.domain.assistant.UrgentTaskPopupProposal) {
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val category = when (proposal.reason) {
                com.neuroflow.app.domain.assistant.UrgentTaskPopupReason.AVOIDED_FROG ->
                    com.neuroflow.app.domain.assistant.PopupCategory.AUTONOMY_AVOIDANCE
                com.neuroflow.app.domain.assistant.UrgentTaskPopupReason.STREAK_AT_RISK ->
                    com.neuroflow.app.domain.assistant.PopupCategory.STREAK_RISK
                else -> com.neuroflow.app.domain.assistant.PopupCategory.TASK_DEADLINE
            }
            val itemId = proposal.task?.id ?: "streak_${SmartAssistantCodecs.currentEpochDay(now)}"
            val snoozeMins = proposal.assessment.suggestedSnoozeMinutes
            preferencesDataStore.recordPopupInteraction(
                category = category,
                itemId = itemId,
                outcome = com.neuroflow.app.domain.assistant.PopupInteractionOutcome.SNOOZED,
                nowMillis = now,
                snoozeUntilMillis = now + snoozeMins * 60_000L
            )
            if (proposal.assessment.primaryReasonTag.startsWith("DUOLINGO_MAX")) {
                preferencesDataStore.recordDistractionDismissOrSwipe(
                    isDuolingoTrack = true,
                    taskId = proposal.task?.id,
                    nowMillis = now
                )
            }
            _toastMessage.value = "⏰ Escalating follow-up in ${snoozeMins}m"
        }
    }

    fun actOnDeferredAlert(alert: com.neuroflow.app.domain.assistant.DeferredPopupAlert) {
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            preferencesDataStore.dequeueDeferredPopupAlert(alert.dedupKey, nowMillis = now)
            preferencesDataStore.recordPopupInteraction(
                category = alert.category,
                itemId = alert.itemId,
                outcome = com.neuroflow.app.domain.assistant.PopupInteractionOutcome.ACTED,
                nowMillis = now
            )
            if (uiState.value.deferredFocusAlerts.size <= 1) {
                preferencesDataStore.clearFocusEndedFlushPending()
            }
        }
    }

    fun dismissDeferredAlert(
        alert: com.neuroflow.app.domain.assistant.DeferredPopupAlert,
        outcome: com.neuroflow.app.domain.assistant.PopupInteractionOutcome =
            com.neuroflow.app.domain.assistant.PopupInteractionOutcome.DISMISSED
    ) {
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            preferencesDataStore.dequeueDeferredPopupAlert(alert.dedupKey, nowMillis = now)
            preferencesDataStore.recordPopupInteraction(
                category = alert.category,
                itemId = alert.itemId,
                outcome = outcome,
                nowMillis = now,
                snoozeUntilMillis = if (outcome == com.neuroflow.app.domain.assistant.PopupInteractionOutcome.SNOOZED) {
                    now + 15 * 60_000L
                } else {
                    null
                }
            )
            if (uiState.value.deferredFocusAlerts.size <= 1) {
                preferencesDataStore.clearFocusEndedFlushPending()
            }
        }
    }

    fun clearAllDeferredAlerts() {
        viewModelScope.launch {
            preferencesDataStore.clearDeferredPopupQueue()
            _toastMessage.value = "Cleared queued post-Focus alerts"
        }
    }

    fun acceptSleepScheduleShift(proposal: SleepScheduleShiftProposal) {
        viewModelScope.launch {
            preferencesDataStore.updatePreferences { prefs ->
                prefs.copy(
                    sleepHour = proposal.suggestedSleepHour.coerceIn(0, 23),
                    wakeUpHour = proposal.suggestedWakeHour.coerceIn(0, 23),
                    sleepScheduleShiftDismissedUntilMillis = 0L
                )
            }
            sleepPressureRepository?.refreshCurrentPressure()
            _toastMessage.value = "Updated target sleep schedule"
        }
    }

    fun dismissSleepScheduleShift() {
        viewModelScope.launch {
            val dismissUntil = System.currentTimeMillis() + OvernightSleepDetector.SCHEDULE_SHIFT_DISMISS_COOLDOWN_MILLIS
            preferencesDataStore.updatePreferences { prefs ->
                prefs.copy(sleepScheduleShiftDismissedUntilMillis = dismissUntil)
            }
            _toastMessage.value = "Keeping current sleep schedule"
        }
    }
}
