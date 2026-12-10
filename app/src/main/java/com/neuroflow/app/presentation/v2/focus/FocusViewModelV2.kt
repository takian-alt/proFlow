package com.neuroflow.app.presentation.v2.focus

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.neuroflow.app.data.local.UserPreferences
import com.neuroflow.app.data.local.UserPreferencesDataStore
import com.neuroflow.app.data.local.entity.TaskEntity
import com.neuroflow.app.data.local.entity.TimeSessionEntity
import com.neuroflow.app.data.local.entity.WoopEntity
import com.neuroflow.app.data.repository.SessionRepository
import com.neuroflow.app.data.repository.TaskRepository
import com.neuroflow.app.data.repository.WoopRepository
import com.neuroflow.app.domain.model.EnergyLevel
import com.neuroflow.app.domain.model.Quadrant
import com.neuroflow.app.domain.model.StepByStepPlanCodec
import com.neuroflow.app.domain.model.StepByStepPlanStep
import com.neuroflow.app.domain.model.TaskStatus
import com.neuroflow.app.presentation.v2.focus.audio.NeuralSoundscapePlayer
import com.neuroflow.app.presentation.v2.focus.audio.SoundscapeType
import com.neuroflow.app.presentation.v2.focus.engine.FocusTimingCalculator
import com.neuroflow.app.presentation.v2.focus.service.FocusService
import com.neuroflow.app.data.local.entity.TaskMicroStepEntity
import com.neuroflow.app.domain.engine.AutonomyNudgeEngine
import com.neuroflow.app.domain.ml.NextUpMlEngine
import com.neuroflow.app.domain.ml.PositiveFeedbackSignal
import com.neuroflow.app.domain.scheduler.TaskBlockPlan
import com.neuroflow.app.domain.service.BehavioralSupportService
import com.neuroflow.app.domain.service.DefaultBehavioralSupportService
import com.neuroflow.app.domain.service.EnergyPhase
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import com.neuroflow.app.data.local.entity.startOfLocalDay
import com.neuroflow.app.data.local.entity.startOfPreviousLocalDay
import com.neuroflow.app.data.local.entity.startOfNextLocalDay
import com.neuroflow.app.data.local.entity.effectiveScheduledDateMillis
import com.neuroflow.app.data.local.entity.resolveScheduledEpochMillis
import com.neuroflow.app.data.local.entity.dependencyIds
import com.neuroflow.app.BuildConfig
import com.neuroflow.app.data.local.entity.ONE_DAY_MILLIS
import com.neuroflow.app.feature.hyperfocus.data.AllowlistMigrationRunner
import com.neuroflow.app.feature.hyperfocus.data.AppCatalogRepository
import com.neuroflow.app.feature.hyperfocus.data.HyperFocusDataStore
import com.neuroflow.app.feature.hyperfocus.domain.HyperFocusManager
import com.neuroflow.app.feature.hyperfocus.surface.HyperFocusAppPreset
import com.neuroflow.app.feature.hyperfocus.surface.HyperFocusBlockPolicy
import com.neuroflow.app.feature.hyperfocus.surface.SystemExempt
import com.neuroflow.app.feature.hyperfocus.surface.editableApps
import com.neuroflow.app.feature.hyperfocus.util.AccessibilityUtil
import com.neuroflow.app.domain.flow.UnifiedNextActionSelector
import java.util.UUID
import javax.inject.Inject
import kotlin.math.max

enum class FocusTimerModeV2(val durationSeconds: Long, val title: String) {
    JUST_5_MIN(300L, "5m Micro-Start"),
    POMODORO_25(1500L, "25m Pomodoro"),
    ULTRADIAN_90(5400L, "90m Ultradian Block"),
    FLOW_STOPWATCH(0L, "Flow Stopwatch")
}

data class FocusUiStateV2(
    val task: TaskEntity? = null,
    val timerMode: FocusTimerModeV2 = FocusTimerModeV2.POMODORO_25,
    val isRunning: Boolean = false,
    val isPaused: Boolean = false,
    val elapsedSeconds: Long = 0L,
    val remainingSeconds: Long = 1500L,
    val activeSessionId: String? = null,
    val startedAtMillis: Long = 0L,
    val accumulatedPauseMillis: Long = 0L,
    val pausedAtMillis: Long? = null,
    val woopData: WoopEntity? = null,
    val microSteps: List<StepByStepPlanStep> = emptyList(),
    val isCompleted: Boolean = false,
    val showCompletionCelebration: Boolean = false,
    val pointsEarned: Int = 0,
    val nextTaskId: String? = null,
    val nextTaskTitle: String? = null,
    val preferences: UserPreferences = UserPreferences(),
    val isLoading: Boolean = true,
    val showAffordanceRating: Boolean = false,
    val affordanceRatingSubmitted: Boolean = false,
    val selectedSoundscape: SoundscapeType = SoundscapeType.DEFAULT,
    val soundscapeVolume: Float = 0.7f,
    val showDecompressionZone: Boolean = false,
    val decompressionRemainingSeconds: Int = 180,
    val isDecompressionSighActive: Boolean = false,
    val decompressionSighRemainingSeconds: Int = 0,
    val isDecompressionBypassed: Boolean = false,
    val skippedMicroStepIndices: Set<Int> = emptySet(),
    val showSprintCompletionSheet: Boolean = false,
    val isSprintCompleted: Boolean = false,
    val completionAffirmation: String? = null,
    val showDndNotice: Boolean = false,
    val bodyDoublingEnabled: Boolean = false,
    val bodyDoublingIntervalMinutes: Int = 5,
    val bodyDoublingSoundEnabled: Boolean = true,
    val bodyDoublingHaloOnly: Boolean = false,
    val bodyDoublingPulseCount: Int = 0,
    val bodyDoublingLockedCount: Int = 0,
    val bodyDoublingPromptActive: Boolean = false,
    val bodyDoublingNextPulseInSeconds: Long = 300L,
    val bodyDoublingFeedbackMessage: String? = null,
    val isHyperFocusActive: Boolean = false,
    val isHyperFocusStrictLockActive: Boolean = false,
    val selectedHyperFocusStrictLock: Boolean = true,
    val hyperFocusRemainingSeconds: Long? = null,
    val hyperFocusBlockedCount: Int = 0,
    val hyperFocusEditableAppCount: Int = 0,
    val isHyperFocusBlockerEnabled: Boolean = false,
    val showHyperFocusSetupPrompt: Boolean = false,
    val hyperFocusFeedbackMessage: String? = null,
    val showFlowGlideBanner: Boolean = false,
    val flowGlideCountdownSeconds: Int = 5,
    val flowGlideCompletedTitle: String? = null,
    val flowGlideNextTaskId: String? = null,
    val flowGlideNextTaskTitle: String? = null,
    val waveCumulativeFocusMinutes: Int = 0,
    val waveCeilingMinutes: Int = 50,
    val isWaveCeilingReached: Boolean = false,
    val isUltradianLimitExceeded: Boolean = elapsedSeconds >= ULTRADIAN_LIMIT_SECONDS,
    val ultradianWarning: String? = if (isUltradianLimitExceeded) ULTRADIAN_WARNING_MESSAGE else null
) {
    val isSessionActive: Boolean get() = isRunning || isPaused

    companion object {
        const val ULTRADIAN_LIMIT_SECONDS = 5400L // 90 minutes
        const val ULTRADIAN_WARNING_MESSAGE =
            "⚠️ 90m ultradian limit reached. Neural efficiency is declining — consider wrapping up or taking a break."
    }
}

@HiltViewModel
class FocusViewModelV2 @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val taskRepository: TaskRepository,
    private val sessionRepository: SessionRepository,
    private val woopRepository: WoopRepository,
    private val preferencesDataStore: UserPreferencesDataStore,
    @ApplicationContext private val context: Context? = null,
    private val behavioralSupportService: BehavioralSupportService = DefaultBehavioralSupportService(),
    private val focusCompletionNotifier: FocusCompletionNotifier? = null,
    private val focusSessionFinalizer: com.neuroflow.app.presentation.v2.focus.service.FocusSessionFinalizer? = null,
    private val hyperFocusDataStore: HyperFocusDataStore? = null,
    private val hyperFocusManager: HyperFocusManager? = null,
    private val appCatalogRepository: AppCatalogRepository? = null,
    private val allowlistMigrationRunner: AllowlistMigrationRunner? = null,
    private val unifiedNextActionSelector: UnifiedNextActionSelector = UnifiedNextActionSelector()
) : ViewModel() {

    var taskId: String = checkNotNull(savedStateHandle["taskId"])
        private set
    private val initialModeName: String? = savedStateHandle["mode"]

    private val _uiState = MutableStateFlow(FocusUiStateV2(selectedSoundscape = activeSoundscape))
    val uiState: StateFlow<FocusUiStateV2> = _uiState.asStateFlow()

    private var timerJob: Job? = null
    private var flowGlideJob: Job? = null
    private var pauseCount: Int = 0
    private var hasNotifiedCompletion = false
    private var twoMinuteWarningPlayed = false
    private var autoTrackerJob: Job? = null
    private var autoTrackerTriggered = false
    private var lastBodyDoublingPulseBucket: Int = 0
    private var bodyDoublingPromptShownAtElapsed: Long = 0L
    private var bodyDoublingFeedbackJob: Job? = null
    private var hyperFocusCountdownJob: Job? = null
    private var hyperFocusFeedbackJob: Job? = null
    private var hyperFocusArmedByFocusScreen: Boolean = false
    private var cachedEditableApps: List<AppCatalogRepository.AppEntry> = emptyList()
    private var recordedPositiveMlForSessionId: String? = null
    private var recordedAbandonMlForSessionId: String? = null

    val soundscapePlayer: NeuralSoundscapePlayer by lazy {
        NeuralSoundscapePlayer(context)
    }

    init {
        loadTask()
        observePreferences()
        observeActiveSession()
        observeHyperFocus()
    }

    private fun loadTask() {
        context?.let { AutonomyNudgeEngine.cancelNudge(it, taskId) }
        viewModelScope.launch {
            val isUntracked = taskId == TaskEntity.TASK_UNTRACKED_FOCUS
            var task = taskRepository.getById(taskId)
            if (task == null && isUntracked) {
                task = taskRepository.ensureUntrackedFocusTask()
            }
            val woop = if (isUntracked) null else woopRepository.getByTaskId(taskId)
            var steps = if (isUntracked) emptyList() else task?.let { StepByStepPlanCodec.parse(it.ifThenPlan) } ?: emptyList()
            if (!isUntracked && steps.isEmpty() && task != null) {
                val dbSteps = taskRepository.getMicroSteps(task.id)
                if (dbSteps.isNotEmpty()) {
                    steps = dbSteps.map { StepByStepPlanStep(it.title, it.isCompleted) }
                }
            }

            // Find next task (prioritizing frogs and actionable non-icebox tasks)
            val activeTasks = taskRepository.getActiveTasks().filterNot { it.id == TaskEntity.TASK_UNTRACKED_FOCUS }
            val next = findNextActionableTask(activeTasks, taskId)

            val openSession = sessionRepository.getOpenSessionForTask(taskId)?.takeIf { it.id.isNotBlank() && it.startedAt > 0L }
            if (openSession != null) {
                val startedAt = openSession.startedAt
                val accPause = openSession.totalPausedMs
                val pausedAt = openSession.pausedAt
                val isPaused = pausedAt != null
                pauseCount = openSession.pauseResumeCount

                val recoveredMode = FocusTimerModeV2.entries.firstOrNull { it.name == openSession.sessionType }
                    ?: _uiState.value.timerMode

                val now = System.currentTimeMillis()
                val timing = FocusTimingCalculator.calculate(
                    startedAtMillis = startedAt,
                    accumulatedPauseMillis = accPause,
                    pausedAtMillis = pausedAt,
                    nowMillis = now,
                    targetDurationSeconds = recoveredMode.durationSeconds
                )

                val isExpired = timing.isExpired && recoveredMode != FocusTimerModeV2.FLOW_STOPWATCH
                val isRunning = !isPaused && !isExpired

                if (isExpired) {
                    val durationSec = recoveredMode.durationSeconds
                    val actualMinutes = max(1, (durationSec / 60).toInt())
                    val calculatedEndAt = minOf(now, startedAt + (durationSec * 1000L) + accPause)

                    _uiState.update {
                        it.copy(
                            task = task,
                            timerMode = recoveredMode,
                            woopData = woop,
                            microSteps = steps,
                            nextTaskId = next?.id,
                            nextTaskTitle = next?.title,
                            activeSessionId = openSession.id,
                            startedAtMillis = startedAt,
                            accumulatedPauseMillis = accPause,
                            pausedAtMillis = null,
                            isRunning = false,
                            isPaused = false,
                            elapsedSeconds = durationSec,
                            remainingSeconds = 0L,
                            isSprintCompleted = true,
                            showSprintCompletionSheet = true,
                            isLoading = false
                        )
                    }

                    disableDnd()
                    soundscapePlayer.pauseWithFadeOut()
                    FocusService.stopService(context)

                    if (focusSessionFinalizer != null) {
                        viewModelScope.launch {
                            val result = focusSessionFinalizer.finalize(
                                taskId = taskId,
                                markComplete = false,
                                now = now,
                                fallbackStartedAt = startedAt,
                                fallbackAccumulatedPauseMs = accPause,
                                fallbackPausedAtMs = null,
                                fallbackIsPaused = false,
                                fallbackDurationSeconds = durationSec,
                                fallbackPauseCount = pauseCount,
                                fallbackSessionId = openSession.id,
                                context = context
                            )
                            result.task?.let { updatedTask ->
                                _uiState.update { it.copy(task = updatedTask) }
                            }
                        }
                    } else {
                        viewModelScope.launch {
                            sessionRepository.update(
                                openSession.copy(
                                    endedAt = calculatedEndAt,
                                    pausedAt = null,
                                    totalPausedMs = accPause,
                                    durationMinutes = durationSec / 60f,
                                    pauseResumeCount = pauseCount
                                )
                            )
                            val currentTask = _uiState.value.task
                            if (currentTask != null) {
                                val updatedTask = currentTask.copy(
                                    totalTimeTrackedMinutes = currentTask.totalTimeTrackedMinutes + actualMinutes,
                                    actualDurationMinutes = currentTask.totalTimeTrackedMinutes + actualMinutes,
                                    sessionCount = currentTask.sessionCount + 1,
                                    lastSessionDurationMinutes = actualMinutes.toFloat()
                                )
                                taskRepository.update(updatedTask)
                                _uiState.update { it.copy(task = updatedTask) }
                            }

                            val nowTs = System.currentTimeMillis()
                            preferencesDataStore.updatePreferences { prefs ->
                                val newFocusMinutes = prefs.totalFocusMinutes + actualMinutes
                                val lastActive = prefs.lastActiveDate
                                val todayStart = startOfLocalDay(nowTs)
                                val isNewDay = lastActive < todayStart
                                val isConsecutive = lastActive >= startOfPreviousLocalDay(todayStart) && isNewDay
                                val newStreak = when {
                                    isConsecutive -> prefs.dailyStreak + 1
                                    isNewDay -> 1
                                    else -> prefs.dailyStreak
                                }
                                val longest = maxOf(prefs.longestStreak, newStreak)
                                prefs.copy(
                                    totalFocusMinutes = newFocusMinutes,
                                    dailyStreak = newStreak,
                                    longestStreak = longest,
                                    lastActiveDate = nowTs
                                )
                            }
                        }
                    }
                } else {
                    _uiState.update {
                        it.copy(
                            task = task,
                            timerMode = recoveredMode,
                            woopData = woop,
                            microSteps = steps,
                            nextTaskId = next?.id,
                            nextTaskTitle = next?.title,
                            activeSessionId = openSession.id,
                            startedAtMillis = startedAt,
                            accumulatedPauseMillis = accPause,
                            pausedAtMillis = pausedAt,
                            isRunning = isRunning,
                            isPaused = isPaused,
                            elapsedSeconds = timing.elapsedSeconds,
                            remainingSeconds = timing.remainingSeconds,
                            isUltradianLimitExceeded = timing.elapsedSeconds >= FocusUiStateV2.ULTRADIAN_LIMIT_SECONDS,
                            ultradianWarning = if (timing.elapsedSeconds >= FocusUiStateV2.ULTRADIAN_LIMIT_SECONDS) FocusUiStateV2.ULTRADIAN_WARNING_MESSAGE else null,
                            isLoading = false
                        )
                    }

                    if (isRunning) {
                        startTicker()
                        FocusService.startService(
                            context = context,
                            taskId = taskId,
                            taskTitle = task?.title ?: "Deep Focus",
                            durationSeconds = recoveredMode.durationSeconds,
                            startedAtMillis = startedAt,
                            accumulatedPauseMillis = accPause,
                            pausedAtMillis = pausedAt,
                            isPaused = false
                        )
                        if (_uiState.value.selectedSoundscape != SoundscapeType.NONE) {
                            soundscapePlayer.setVolume(_uiState.value.soundscapeVolume)
                            soundscapePlayer.play(_uiState.value.selectedSoundscape)
                        }
                    } else if (isPaused) {
                        FocusService.startService(
                            context = context,
                            taskId = taskId,
                            taskTitle = task?.title ?: "Deep Focus",
                            durationSeconds = recoveredMode.durationSeconds,
                            startedAtMillis = startedAt,
                            accumulatedPauseMillis = accPause,
                            pausedAtMillis = pausedAt,
                            isPaused = true
                        )
                    }
                }
            } else {
                val isCompleted = if (isUntracked) false else task?.status == TaskStatus.COMPLETED
                val requestedMode = initialModeName
                    ?.takeIf { it.isNotBlank() }
                    ?.let { name -> FocusTimerModeV2.entries.firstOrNull { it.name == name } }
                _uiState.update {
                    val effectiveMode = requestedMode ?: it.timerMode
                    it.copy(
                        task = task,
                        timerMode = effectiveMode,
                        remainingSeconds = effectiveMode.durationSeconds,
                        woopData = woop,
                        microSteps = steps,
                        nextTaskId = next?.id,
                        nextTaskTitle = next?.title,
                        isCompleted = isCompleted,
                        isLoading = false
                    )
                }
            }
            checkAutoTracker(_uiState.value.preferences)
        }
    }

    private fun observePreferences() {
        viewModelScope.launch {
            preferencesDataStore.preferencesFlow
                .collect { prefs ->
                    _uiState.update { current ->
                        val intervalSec = prefs.bodyDoublingIntervalMinutes.coerceIn(1, 30) * 60L
                        val nextIn = if (current.isRunning && current.elapsedSeconds > 0L) {
                            intervalSec - (current.elapsedSeconds % intervalSec)
                        } else {
                            intervalSec
                        }
                        current.copy(
                            preferences = prefs,
                            bodyDoublingEnabled = prefs.bodyDoublingEnabled,
                            bodyDoublingIntervalMinutes = prefs.bodyDoublingIntervalMinutes.coerceIn(1, 30),
                            bodyDoublingSoundEnabled = prefs.bodyDoublingSoundEnabled,
                            bodyDoublingHaloOnly = prefs.bodyDoublingHaloOnly,
                            bodyDoublingPromptActive = if (prefs.bodyDoublingHaloOnly) false else current.bodyDoublingPromptActive,
                            bodyDoublingNextPulseInSeconds = nextIn
                        )
                    }
                    checkDndNotice(prefs)
                    if (!prefs.dndEnabled) {
                        disableDnd()
                    }
                    checkAutoTracker(prefs)
                }
        }
    }

    private fun checkAutoTracker(prefs: UserPreferences) {
        if (_uiState.value.isLoading || _uiState.value.task == null) return
        if (!prefs.autoTrackerEnabled || autoTrackerTriggered || _uiState.value.isRunning || _uiState.value.isPaused ||
            _uiState.value.isCompleted || _uiState.value.isSprintCompleted || _uiState.value.showSprintCompletionSheet ||
            _uiState.value.task?.status == TaskStatus.COMPLETED) return
        if (autoTrackerJob == null || autoTrackerJob?.isActive == false) {
            autoTrackerJob = viewModelScope.launch {
                delay(8000L)
                if (!_uiState.value.isRunning && !_uiState.value.isPaused && !autoTrackerTriggered &&
                    !_uiState.value.isCompleted && !_uiState.value.isSprintCompleted && !_uiState.value.showSprintCompletionSheet &&
                    _uiState.value.task?.status != TaskStatus.COMPLETED) {
                    autoTrackerTriggered = true
                    startTimer()
                }
            }
        }
    }

    private fun observeActiveSession() {
        viewModelScope.launch {
            FocusService.activeSession.collect { serviceSession ->
                if (serviceSession == null) {
                    if (!_uiState.value.isCompleted) {
                        val task = taskRepository.getById(taskId)
                        if (task?.status == TaskStatus.COMPLETED) {
                            val freshActiveTasks = taskRepository.getActiveTasks().filter { it.id != taskId }
                            val freshNext = findNextActionableTask(freshActiveTasks, taskId)
                            _uiState.update {
                                it.copy(
                                    isRunning = false,
                                    isPaused = false,
                                    isCompleted = true,
                                    nextTaskId = freshNext?.id,
                                    nextTaskTitle = freshNext?.title,
                                    showSprintCompletionSheet = false,
                                    showCompletionCelebration = true,
                                    pointsEarned = task.focusModePoints,
                                    task = task
                                )
                            }
                            timerJob?.cancel()
                            timerJob = null
                            disableDnd()
                            soundscapePlayer.pauseWithFadeOut()
                        } else if (_uiState.value.isRunning) {
                            val now = System.currentTimeMillis()
                            val timing = FocusTimingCalculator.calculate(
                                startedAtMillis = _uiState.value.startedAtMillis,
                                accumulatedPauseMillis = _uiState.value.accumulatedPauseMillis,
                                pausedAtMillis = _uiState.value.pausedAtMillis,
                                nowMillis = now,
                                targetDurationSeconds = _uiState.value.timerMode.durationSeconds
                            )
                            if (timing.isExpired && _uiState.value.timerMode != FocusTimerModeV2.FLOW_STOPWATCH) {
                                timerJob?.cancel()
                                timerJob = null
                                disableDnd()
                                soundscapePlayer.pauseWithFadeOut()
                                _uiState.update {
                                    it.copy(
                                        isRunning = false,
                                        isPaused = false,
                                        elapsedSeconds = it.timerMode.durationSeconds,
                                        remainingSeconds = 0L,
                                        isSprintCompleted = true,
                                        showSprintCompletionSheet = true
                                    )
                                }
                            }
                        }
                    }
                } else if (serviceSession.taskId == taskId) {
                    val isStopwatch = _uiState.value.timerMode == FocusTimerModeV2.FLOW_STOPWATCH
                    if (!isStopwatch && serviceSession.remainingSeconds <= 0L && _uiState.value.isRunning) {
                        timerJob?.cancel()
                        timerJob = null
                        disableDnd()
                        soundscapePlayer.pauseWithFadeOut()
                        val snapshotState = _uiState.value
                        val refreshedTask = if (focusSessionFinalizer != null) {
                            focusSessionFinalizer.finalize(
                                taskId = taskId,
                                markComplete = false,
                                fallbackStartedAt = snapshotState.startedAtMillis,
                                fallbackAccumulatedPauseMs = snapshotState.accumulatedPauseMillis,
                                fallbackPausedAtMs = snapshotState.pausedAtMillis,
                                fallbackIsPaused = snapshotState.isPaused,
                                fallbackDurationSeconds = snapshotState.timerMode.durationSeconds,
                                fallbackPauseCount = pauseCount,
                                fallbackSessionId = snapshotState.activeSessionId,
                                context = context
                            ).task
                        } else {
                            runCatching { taskRepository.getById(taskId) }.getOrNull()
                        }
                        _uiState.update {
                            it.copy(
                                task = refreshedTask ?: it.task,
                                isRunning = false,
                                isPaused = false,
                                elapsedSeconds = it.timerMode.durationSeconds,
                                remainingSeconds = 0L,
                                isSprintCompleted = true,
                                showSprintCompletionSheet = true
                            )
                        }
                        if (!hasNotifiedCompletion) {
                            hasNotifiedCompletion = true
                            focusCompletionNotifier?.playCompletionChimeAndHaptics(viewModelScope)
                        }
                    } else if (serviceSession.isPaused && _uiState.value.isRunning && !_uiState.value.isPaused) {
                        val now = System.currentTimeMillis()
                        val timing = FocusTimingCalculator.calculate(
                            startedAtMillis = _uiState.value.startedAtMillis,
                            accumulatedPauseMillis = _uiState.value.accumulatedPauseMillis,
                            pausedAtMillis = now,
                            nowMillis = now,
                            targetDurationSeconds = _uiState.value.timerMode.durationSeconds
                        )
                        timerJob?.cancel()
                        timerJob = null
                        soundscapePlayer.pauseWithFadeOut()
                        val isUltradian = timing.elapsedSeconds >= FocusUiStateV2.ULTRADIAN_LIMIT_SECONDS
                        _uiState.update {
                            it.copy(
                                isRunning = false,
                                isPaused = true,
                                pausedAtMillis = now,
                                elapsedSeconds = timing.elapsedSeconds,
                                remainingSeconds = if (it.timerMode == FocusTimerModeV2.FLOW_STOPWATCH) 0L else timing.remainingSeconds,
                                isUltradianLimitExceeded = isUltradian,
                                ultradianWarning = if (isUltradian) FocusUiStateV2.ULTRADIAN_WARNING_MESSAGE else null
                            )
                        }
                    } else if (!serviceSession.isPaused && _uiState.value.isPaused) {
                        val now = System.currentTimeMillis()
                        val pausedAt = _uiState.value.pausedAtMillis ?: now
                        val (newAcc, _) = FocusTimingCalculator.onResume(pausedAt, _uiState.value.accumulatedPauseMillis, now)
                        val timing = FocusTimingCalculator.calculate(
                            startedAtMillis = _uiState.value.startedAtMillis,
                            accumulatedPauseMillis = newAcc,
                            pausedAtMillis = null,
                            nowMillis = now,
                            targetDurationSeconds = _uiState.value.timerMode.durationSeconds
                        )
                        val elapsed = maxOf(_uiState.value.elapsedSeconds, timing.elapsedSeconds)
                        val isStopwatch = _uiState.value.timerMode == FocusTimerModeV2.FLOW_STOPWATCH
                        val remaining = if (isStopwatch) 0L else maxOf(0L, _uiState.value.timerMode.durationSeconds - elapsed)

                        val isUltradian = elapsed >= FocusUiStateV2.ULTRADIAN_LIMIT_SECONDS
                        _uiState.update {
                            it.copy(
                                isRunning = true,
                                isPaused = false,
                                pausedAtMillis = null,
                                accumulatedPauseMillis = newAcc,
                                elapsedSeconds = elapsed,
                                remainingSeconds = remaining,
                                isUltradianLimitExceeded = isUltradian,
                                ultradianWarning = if (isUltradian) FocusUiStateV2.ULTRADIAN_WARNING_MESSAGE else null
                            )
                        }
                        if (_uiState.value.selectedSoundscape != SoundscapeType.NONE) {
                            soundscapePlayer.setVolume(_uiState.value.soundscapeVolume)
                            soundscapePlayer.play(_uiState.value.selectedSoundscape)
                        }
                        startTicker()
                    }
                }
            }
        }
    }

    fun markWoopPromptShown() {
        viewModelScope.launch {
            val task = _uiState.value.task ?: return@launch
            if (!task.woopPromptShown) {
                val updated = task.copy(woopPromptShown = true, updatedAt = System.currentTimeMillis())
                taskRepository.update(updated)
                _uiState.update { it.copy(task = updated) }
            }
        }
    }

    fun selectTimerMode(mode: FocusTimerModeV2) {
        if (_uiState.value.isRunning || _uiState.value.isPaused) return
        autoTrackerJob?.cancel()
        autoTrackerJob = null
        hasNotifiedCompletion = false
        twoMinuteWarningPlayed = false
        lastBodyDoublingPulseBucket = 0
        bodyDoublingPromptShownAtElapsed = 0L
        _uiState.update {
            val intervalSec = it.bodyDoublingIntervalMinutes.coerceIn(1, 30) * 60L
            it.copy(
                timerMode = mode,
                remainingSeconds = mode.durationSeconds,
                elapsedSeconds = 0L,
                startedAtMillis = 0L,
                accumulatedPauseMillis = 0L,
                pausedAtMillis = null,
                isSprintCompleted = false,
                showSprintCompletionSheet = false,
                isUltradianLimitExceeded = false,
                ultradianWarning = null,
                bodyDoublingPulseCount = 0,
                bodyDoublingLockedCount = 0,
                bodyDoublingPromptActive = false,
                bodyDoublingNextPulseInSeconds = intervalSec,
                bodyDoublingFeedbackMessage = null
            )
        }
    }

    fun toggleBodyDoubling() {
        val current = _uiState.value
        val nextEnabled = !current.bodyDoublingEnabled
        val intervalSec = current.bodyDoublingIntervalMinutes.coerceIn(1, 30) * 60L
        if (nextEnabled) {
            lastBodyDoublingPulseBucket = (current.elapsedSeconds / intervalSec).toInt()
            if (!current.bodyDoublingHaloOnly) {
                focusCompletionNotifier?.playBodyDoublingGroundingTap()
            }
        }
        val nextIn = if (current.isRunning && current.elapsedSeconds > 0L) {
            intervalSec - (current.elapsedSeconds % intervalSec)
        } else {
            intervalSec
        }
        _uiState.update {
            it.copy(
                bodyDoublingEnabled = nextEnabled,
                bodyDoublingPromptActive = if (nextEnabled && !it.bodyDoublingHaloOnly) it.bodyDoublingPromptActive else false,
                bodyDoublingNextPulseInSeconds = nextIn
            )
        }
        viewModelScope.launch {
            preferencesDataStore.updatePreferences { prefs ->
                prefs.copy(bodyDoublingEnabled = nextEnabled)
            }
        }
    }

    fun setBodyDoublingHaloOnly(haloOnly: Boolean) {
        val current = _uiState.value
        if (current.bodyDoublingHaloOnly == haloOnly) return
        val intervalSec = current.bodyDoublingIntervalMinutes.coerceIn(1, 30) * 60L
        if (!haloOnly) {
            lastBodyDoublingPulseBucket = (current.elapsedSeconds / intervalSec).toInt()
        }
        val nextIn = if (current.isRunning && current.elapsedSeconds > 0L) {
            intervalSec - (current.elapsedSeconds % intervalSec)
        } else {
            intervalSec
        }
        _uiState.update {
            it.copy(
                bodyDoublingHaloOnly = haloOnly,
                bodyDoublingPromptActive = if (haloOnly) false else it.bodyDoublingPromptActive,
                bodyDoublingFeedbackMessage = if (haloOnly) null else it.bodyDoublingFeedbackMessage,
                bodyDoublingNextPulseInSeconds = nextIn
            )
        }
        viewModelScope.launch {
            preferencesDataStore.updatePreferences { prefs ->
                prefs.copy(bodyDoublingHaloOnly = haloOnly)
            }
        }
    }

    fun setBodyDoublingInterval(minutes: Int) {
        val safe = minutes.coerceIn(1, 30)
        val intervalSec = safe * 60L
        val elapsed = _uiState.value.elapsedSeconds
        lastBodyDoublingPulseBucket = (elapsed / intervalSec).toInt()
        val nextIn = if (_uiState.value.isRunning && elapsed > 0L) {
            intervalSec - (elapsed % intervalSec)
        } else {
            intervalSec
        }
        _uiState.update {
            it.copy(
                bodyDoublingIntervalMinutes = safe,
                bodyDoublingNextPulseInSeconds = nextIn
            )
        }
        viewModelScope.launch {
            preferencesDataStore.updatePreferences { prefs ->
                prefs.copy(bodyDoublingIntervalMinutes = safe)
            }
        }
    }

    fun toggleBodyDoublingSound() {
        val nextSound = !_uiState.value.bodyDoublingSoundEnabled
        _uiState.update { it.copy(bodyDoublingSoundEnabled = nextSound) }
        viewModelScope.launch {
            preferencesDataStore.updatePreferences { prefs ->
                prefs.copy(bodyDoublingSoundEnabled = nextSound)
            }
        }
    }

    fun triggerTestBodyDoublingPulse() {
        val current = _uiState.value
        if (current.bodyDoublingHaloOnly) return
        focusCompletionNotifier?.playBodyDoublingAnchorPulse(
            scope = viewModelScope,
            includeSoftChime = current.bodyDoublingSoundEnabled
        )
        bodyDoublingPromptShownAtElapsed = current.elapsedSeconds
        _uiState.update {
            it.copy(
                bodyDoublingEnabled = true,
                bodyDoublingPromptActive = true,
                bodyDoublingPulseCount = it.bodyDoublingPulseCount + 1,
                bodyDoublingFeedbackMessage = null
            )
        }
    }

    fun confirmBodyDoublingLockedIn() {
        val nextLocked = _uiState.value.bodyDoublingLockedCount + 1
        val totalPulses = maxOf(_uiState.value.bodyDoublingPulseCount, nextLocked)
        _uiState.update {
            it.copy(
                bodyDoublingLockedCount = nextLocked,
                bodyDoublingPulseCount = totalPulses,
                bodyDoublingPromptActive = false,
                bodyDoublingFeedbackMessage = "Locked in ✓ ($nextLocked/$totalPulses anchors held)"
            )
        }
        scheduleBodyDoublingFeedbackClear()
    }

    fun confirmBodyDoublingRefocus() {
        focusCompletionNotifier?.playBodyDoublingGroundingTap()
        _uiState.update {
            it.copy(
                bodyDoublingPromptActive = false,
                bodyDoublingFeedbackMessage = "No guilt — take one breath & return to your current step"
            )
        }
        scheduleBodyDoublingFeedbackClear()
    }

    private fun scheduleBodyDoublingFeedbackClear() {
        bodyDoublingFeedbackJob?.cancel()
        bodyDoublingFeedbackJob = viewModelScope.launch {
            delay(6_000L)
            _uiState.update { it.copy(bodyDoublingFeedbackMessage = null) }
        }
    }

    fun selectSoundscape(type: SoundscapeType) {
        activeSoundscape = type
        _uiState.update { it.copy(selectedSoundscape = type) }
        if (type == SoundscapeType.NONE) {
            soundscapePlayer.play(SoundscapeType.NONE)
        } else if (_uiState.value.isRunning && !_uiState.value.isPaused) {
            soundscapePlayer.setVolume(_uiState.value.soundscapeVolume)
            soundscapePlayer.play(type)
        } else if (soundscapePlayer.isAudioPlaying) {
            // Audio was actively sounding (e.g. lingering from timer expiration frame); switch immediately
            soundscapePlayer.setVolume(_uiState.value.soundscapeVolume)
            soundscapePlayer.play(type)
        }
    }

    fun setSoundscapeVolume(volume: Float) {
        val clamped = volume.coerceIn(0f, 1f)
        _uiState.update { it.copy(soundscapeVolume = clamped) }
        soundscapePlayer.setVolume(clamped)
    }

    fun onScreenExit() {
        autoTrackerJob?.cancel()
        autoTrackerJob = null
        flowGlideJob?.cancel()
        flowGlideJob = null
        FocusService.setFlowChainTransitionActive(false)
        val state = _uiState.value
        if (!state.isCompleted && !state.isSprintCompleted && state.elapsedSeconds in 5L..119L) {
            val sessionKey = state.activeSessionId ?: taskId
            if (recordedAbandonMlForSessionId != sessionKey) {
                recordedAbandonMlForSessionId = sessionKey
                recordFocusMlSignalAsync(isPositive = false)
            }
        }
        if (!state.isSessionActive && state.selectedSoundscape != SoundscapeType.NONE) {
            soundscapePlayer.pauseWithFadeOut()
        }
        if (!state.isSessionActive || state.isCompleted) {
            disableDnd()
        }
    }

    fun saveWoop(wish: String, outcome: String, obstacle: String, plan: String) {
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val existing = woopRepository.getByTaskId(taskId)
            val entity = existing?.copy(
                wish = wish,
                outcome = outcome,
                obstacle = obstacle,
                plan = plan,
                updatedAt = now
            ) ?: WoopEntity(
                taskId = taskId,
                wish = wish,
                outcome = outcome,
                obstacle = obstacle,
                plan = plan,
                createdAt = now,
                updatedAt = now
            )
            woopRepository.upsert(entity)

            val task = _uiState.value.task
            val updatedTask = if (task != null && (task.ifThenPlan.isNullOrBlank() || !task.ifThenPlan!!.contains("["))) {
                val t = task.copy(ifThenPlan = plan, updatedAt = now)
                taskRepository.update(t)
                t
            } else task
            _uiState.update { it.copy(woopData = entity, task = updatedTask) }
        }
    }

    fun startTimer() {
        autoTrackerJob?.cancel()
        autoTrackerJob = null
        autoTrackerTriggered = true
        if (_uiState.value.isCompleted || _uiState.value.task?.status == TaskStatus.COMPLETED) return
        if (_uiState.value.isRunning && !_uiState.value.isPaused) return

        if (_uiState.value.isPaused) {
            resumeTimer()
            return
        }

        val now = System.currentTimeMillis()
        val sessionId = UUID.randomUUID().toString()
        hasNotifiedCompletion = false
        twoMinuteWarningPlayed = false
        pauseCount = 0
        lastBodyDoublingPulseBucket = 0
        bodyDoublingPromptShownAtElapsed = 0L

        _uiState.update {
            val intervalSec = it.bodyDoublingIntervalMinutes.coerceIn(1, 30) * 60L
            it.copy(
                isRunning = true,
                isPaused = false,
                activeSessionId = sessionId,
                startedAtMillis = now,
                accumulatedPauseMillis = 0L,
                pausedAtMillis = null,
                elapsedSeconds = 0L,
                remainingSeconds = if (it.timerMode == FocusTimerModeV2.FLOW_STOPWATCH) 0L else it.timerMode.durationSeconds,
                isSprintCompleted = false,
                showSprintCompletionSheet = false,
                isUltradianLimitExceeded = false,
                ultradianWarning = null,
                bodyDoublingPulseCount = 0,
                bodyDoublingLockedCount = 0,
                bodyDoublingPromptActive = false,
                bodyDoublingNextPulseInSeconds = intervalSec,
                bodyDoublingFeedbackMessage = null
            )
        }

        viewModelScope.launch {
            val existingSession = sessionRepository.getOpenSessionForTask(taskId)
            if (existingSession == null) {
                sessionRepository.insert(
                    TimeSessionEntity(
                        id = sessionId,
                        taskId = taskId,
                        startedAt = now,
                        sessionType = _uiState.value.timerMode.name
                    )
                )
            } else {
                _uiState.update { it.copy(activeSessionId = existingSession.id) }
            }
        }

        val prefs = _uiState.value.preferences
        val presetSoundscape = prefs.activeSoundscapeType
            .takeIf { it.isNotBlank() }
            ?.let { name ->
                SoundscapeType.entries.firstOrNull { it.name == name } ?: when (name) {
                    "RAIN", "RAIN_STORM", "BINAURAL_ALPHA" -> SoundscapeType.PINK_NOISE
                    "BINAURAL_40HZ" -> SoundscapeType.GAMMA_40HZ
                    else -> null
                }
            }
        val effectiveSoundscape = if (_uiState.value.selectedSoundscape == SoundscapeType.NONE && presetSoundscape != null) {
            activeSoundscape = presetSoundscape
            _uiState.update { it.copy(selectedSoundscape = presetSoundscape) }
            presetSoundscape
        } else {
            _uiState.value.selectedSoundscape
        }

        FocusService.setFlowChainTransitionActive(false)
        enableDndIfPermitted()
        if (effectiveSoundscape != SoundscapeType.NONE && !soundscapePlayer.isAudioPlaying) {
            soundscapePlayer.setVolume(_uiState.value.soundscapeVolume)
            soundscapePlayer.play(effectiveSoundscape)
        }

        // Silent best-effort wave-scoped HyperFocus auto-arm when preset enables it and permissions are ready
        if (prefs.autoShieldHyperFocus && !_uiState.value.isHyperFocusActive && hyperFocusManager != null) {
            val ctx = context
            val blockerReady = ctx != null && runCatching { AccessibilityUtil.isAppBlockingServiceEnabled(ctx) }.getOrDefault(false)
            if (blockerReady && _uiState.value.hyperFocusBlockedCount > 0) {
                viewModelScope.launch {
                    val waveMinutes = prefs.focusBreakThresholdMinutes.coerceIn(25, 120)
                    val strictLock = _uiState.value.selectedHyperFocusStrictLock
                    runCatching {
                        hyperFocusManager.activateWaveShield(waveMinutes, strictLock = strictLock)
                        hyperFocusArmedByFocusScreen = true
                    }
                }
            }
        }

        FocusService.startService(
            context = context,
            taskId = taskId,
            taskTitle = _uiState.value.task?.title ?: "Deep Focus",
            durationSeconds = _uiState.value.timerMode.durationSeconds,
            startedAtMillis = now
        )

        startTicker()
    }

    private fun startTicker() {
        timerJob?.cancel()
        timerJob = viewModelScope.launch {
            while (isActive && _uiState.value.isRunning && !_uiState.value.isPaused) {
                delay(1000)
                if (!isActive || !_uiState.value.isRunning || _uiState.value.isPaused) break
                tickSecond()
            }
        }
    }

    fun tickSecond() {
        if (!_uiState.value.isRunning || _uiState.value.isPaused) return
        var countdownHitZero = false
        var triggerBodyDoublingPulseNow = false
        var includeBodyDoublingChime = true
        val now = System.currentTimeMillis()
        _uiState.update { current ->
            if (!current.isRunning || current.isPaused) return@update current
            val timing = FocusTimingCalculator.calculate(
                startedAtMillis = current.startedAtMillis,
                accumulatedPauseMillis = current.accumulatedPauseMillis,
                pausedAtMillis = current.pausedAtMillis,
                nowMillis = now,
                targetDurationSeconds = current.timerMode.durationSeconds
            )
            val elapsed = maxOf(current.elapsedSeconds + 1, timing.elapsedSeconds)
            val isStopwatch = current.timerMode == FocusTimerModeV2.FLOW_STOPWATCH
            val remaining = if (isStopwatch) 0L else maxOf(0L, current.timerMode.durationSeconds - elapsed)
            val isExpired = (!isStopwatch) && (elapsed >= current.timerMode.durationSeconds)

            if (isExpired) {
                countdownHitZero = true
                current.copy(
                    isRunning = false,
                    isPaused = false,
                    elapsedSeconds = current.timerMode.durationSeconds,
                    remainingSeconds = 0L,
                    isSprintCompleted = true,
                    showSprintCompletionSheet = true,
                    bodyDoublingPromptActive = false,
                    isUltradianLimitExceeded = current.timerMode.durationSeconds >= FocusUiStateV2.ULTRADIAN_LIMIT_SECONDS,
                    ultradianWarning = if (current.timerMode.durationSeconds >= FocusUiStateV2.ULTRADIAN_LIMIT_SECONDS) FocusUiStateV2.ULTRADIAN_WARNING_MESSAGE else null
                )
            } else {
                val isUltradian = elapsed >= FocusUiStateV2.ULTRADIAN_LIMIT_SECONDS
                val intervalSec = current.bodyDoublingIntervalMinutes.coerceIn(1, 30) * 60L
                val bucket = (elapsed / intervalSec).toInt()
                val nextPulseIn = intervalSec - (elapsed % intervalSec)
                var nextPromptActive = current.bodyDoublingPromptActive
                var nextPulseCount = current.bodyDoublingPulseCount

                if (current.bodyDoublingEnabled && !current.bodyDoublingHaloOnly && bucket > lastBodyDoublingPulseBucket) {
                    lastBodyDoublingPulseBucket = bucket
                    nextPulseCount += 1
                    nextPromptActive = true
                    bodyDoublingPromptShownAtElapsed = elapsed
                    triggerBodyDoublingPulseNow = true
                    includeBodyDoublingChime = current.bodyDoublingSoundEnabled
                } else if (current.bodyDoublingHaloOnly) {
                    nextPromptActive = false
                } else if (nextPromptActive && (elapsed - bodyDoublingPromptShownAtElapsed) >= 45L) {
                    // Auto-fade silently after 45s so deep hyperfocus is never interrupted
                    nextPromptActive = false
                }

                current.copy(
                    elapsedSeconds = elapsed,
                    remainingSeconds = remaining,
                    bodyDoublingPulseCount = nextPulseCount,
                    bodyDoublingPromptActive = nextPromptActive,
                    bodyDoublingNextPulseInSeconds = nextPulseIn,
                    isUltradianLimitExceeded = isUltradian,
                    ultradianWarning = if (isUltradian) FocusUiStateV2.ULTRADIAN_WARNING_MESSAGE else null
                )
            }
        }
        if (!countdownHitZero) {
            val current = _uiState.value
            val isStopwatch = current.timerMode == FocusTimerModeV2.FLOW_STOPWATCH
            if (!twoMinuteWarningPlayed && !isStopwatch && current.timerMode.durationSeconds > 120L && current.remainingSeconds in 1L..120L) {
                twoMinuteWarningPlayed = true
                focusCompletionNotifier?.playTwoMinuteWarningCue(viewModelScope)
            }
            if (triggerBodyDoublingPulseNow) {
                focusCompletionNotifier?.playBodyDoublingAnchorPulse(
                    scope = viewModelScope,
                    includeSoftChime = includeBodyDoublingChime
                )
            }
        }
        if (countdownHitZero) {
            timerJob?.cancel()
            timerJob = null
            disableDnd()
            soundscapePlayer.pauseWithFadeOut()
            FocusService.stopService(context)

            val durationSec = _uiState.value.elapsedSeconds
            val actualMinutes = max(1, (durationSec / 60).toInt())

            if (focusSessionFinalizer != null) {
                val snapshotState = _uiState.value
                viewModelScope.launch {
                    val result = focusSessionFinalizer.finalize(
                        taskId = taskId,
                        markComplete = false,
                        now = now,
                        fallbackStartedAt = snapshotState.startedAtMillis,
                        fallbackAccumulatedPauseMs = snapshotState.accumulatedPauseMillis,
                        fallbackPausedAtMs = snapshotState.pausedAtMillis,
                        fallbackIsPaused = snapshotState.isPaused,
                        fallbackDurationSeconds = durationSec,
                        fallbackPauseCount = pauseCount,
                        fallbackSessionId = snapshotState.activeSessionId,
                        context = context
                    )
                    result.task?.let { updatedTask ->
                        _uiState.update { it.copy(task = updatedTask) }
                    }
                }
            } else {
                updateSessionRecord(isOpen = false)

                viewModelScope.launch {
                    val currentTask = _uiState.value.task
                    if (currentTask != null) {
                        val updatedTask = currentTask.copy(
                            totalTimeTrackedMinutes = currentTask.totalTimeTrackedMinutes + actualMinutes,
                            actualDurationMinutes = currentTask.totalTimeTrackedMinutes + actualMinutes,
                            sessionCount = currentTask.sessionCount + 1,
                            lastSessionDurationMinutes = actualMinutes.toFloat()
                        )
                        taskRepository.update(updatedTask)
                        _uiState.update { it.copy(task = updatedTask) }
                    }

                    val nowTs = System.currentTimeMillis()
                    preferencesDataStore.updatePreferences { prefs ->
                        val newFocusMinutes = prefs.totalFocusMinutes + actualMinutes
                        val lastActive = prefs.lastActiveDate
                        val todayStart = startOfLocalDay(nowTs)
                        val isNewDay = lastActive < todayStart
                        val isConsecutive = lastActive >= startOfPreviousLocalDay(todayStart) && isNewDay
                        val newStreak = when {
                            isConsecutive -> prefs.dailyStreak + 1
                            isNewDay -> 1
                            else -> prefs.dailyStreak
                        }
                        val longest = maxOf(prefs.longestStreak, newStreak)
                        prefs.copy(
                            totalFocusMinutes = newFocusMinutes,
                            dailyStreak = newStreak,
                            longestStreak = longest,
                            lastActiveDate = nowTs
                        )
                    }
                }
            }

            val sessionKey = _uiState.value.activeSessionId ?: taskId
            if (recordedPositiveMlForSessionId != sessionKey) {
                if (_uiState.value.timerMode == FocusTimerModeV2.JUST_5_MIN && durationSec >= 120L) {
                    recordedPositiveMlForSessionId = sessionKey
                    recordFocusMlSignalAsync(isPositive = true, positiveSignal = PositiveFeedbackSignal.DOORWAY_2M_START)
                } else if (focusSessionFinalizer == null && durationSec >= 300L) {
                    recordedPositiveMlForSessionId = sessionKey
                    recordFocusMlSignalAsync(isPositive = true, positiveSignal = PositiveFeedbackSignal.FOCUS_DWELL_DEEP)
                }
            }
            if (durationSec >= 120L) {
                viewModelScope.launch { runCatching { preferencesDataStore.markFirstWinCompleted() } }
            }

            if (!hasNotifiedCompletion) {
                hasNotifiedCompletion = true
                focusCompletionNotifier?.playCompletionChimeAndHaptics(viewModelScope)
            }
        }
    }

    fun pauseTimer() {
        if (!_uiState.value.isRunning) return
        val now = System.currentTimeMillis()
        val currentPausedAt = _uiState.value.pausedAtMillis
        val newPausedAt = FocusTimingCalculator.onPause(currentPausedAt, now)
        pauseCount++

        timerJob?.cancel()
        timerJob = null
        disableDnd()
        soundscapePlayer.pauseWithFadeOut()

        val timing = FocusTimingCalculator.calculate(
            startedAtMillis = _uiState.value.startedAtMillis,
            accumulatedPauseMillis = _uiState.value.accumulatedPauseMillis,
            pausedAtMillis = newPausedAt,
            nowMillis = now,
            targetDurationSeconds = _uiState.value.timerMode.durationSeconds
        )

        val elapsed = maxOf(_uiState.value.elapsedSeconds, timing.elapsedSeconds)
        val isStopwatch = _uiState.value.timerMode == FocusTimerModeV2.FLOW_STOPWATCH
        val remaining = if (isStopwatch) 0L else maxOf(0L, _uiState.value.timerMode.durationSeconds - elapsed)

        val isUltradian = elapsed >= FocusUiStateV2.ULTRADIAN_LIMIT_SECONDS
        _uiState.update {
            it.copy(
                isPaused = true,
                isRunning = false,
                pausedAtMillis = newPausedAt,
                elapsedSeconds = elapsed,
                remainingSeconds = remaining,
                isUltradianLimitExceeded = isUltradian,
                ultradianWarning = if (isUltradian) FocusUiStateV2.ULTRADIAN_WARNING_MESSAGE else null
            )
        }

        viewModelScope.launch {
            val session = sessionRepository.getOpenSessionForTask(taskId)
            if (session != null) {
                pauseCount = maxOf(pauseCount, session.pauseResumeCount)
                sessionRepository.update(
                    session.copy(
                        pausedAt = newPausedAt,
                        totalPausedMs = _uiState.value.accumulatedPauseMillis,
                        durationMinutes = elapsed / 60f,
                        pauseResumeCount = pauseCount
                    )
                )
            }
        }

        FocusService.pauseService(context)
    }

    fun resumeTimer() {
        if (!_uiState.value.isPaused) {
            startTimer()
            return
        }

        val now = System.currentTimeMillis()
        val pausedAt = _uiState.value.pausedAtMillis
        val currentAcc = _uiState.value.accumulatedPauseMillis
        val newAcc = if (pausedAt != null) {
            val (resAcc, _) = FocusTimingCalculator.onResume(pausedAt, currentAcc, now)
            resAcc
        } else {
            currentAcc
        }

        val timing = FocusTimingCalculator.calculate(
            startedAtMillis = _uiState.value.startedAtMillis,
            accumulatedPauseMillis = newAcc,
            pausedAtMillis = null,
            nowMillis = now,
            targetDurationSeconds = _uiState.value.timerMode.durationSeconds
        )

        val elapsed = maxOf(_uiState.value.elapsedSeconds, timing.elapsedSeconds)
        val isStopwatch = _uiState.value.timerMode == FocusTimerModeV2.FLOW_STOPWATCH
        val remaining = if (isStopwatch) 0L else maxOf(0L, _uiState.value.timerMode.durationSeconds - elapsed)

        val isUltradian = elapsed >= FocusUiStateV2.ULTRADIAN_LIMIT_SECONDS
        _uiState.update {
            it.copy(
                isRunning = true,
                isPaused = false,
                pausedAtMillis = null,
                accumulatedPauseMillis = newAcc,
                elapsedSeconds = elapsed,
                remainingSeconds = remaining,
                isUltradianLimitExceeded = isUltradian,
                ultradianWarning = if (isUltradian) FocusUiStateV2.ULTRADIAN_WARNING_MESSAGE else null
            )
        }

        enableDndIfPermitted()
        if (_uiState.value.selectedSoundscape != SoundscapeType.NONE) {
            soundscapePlayer.setVolume(_uiState.value.soundscapeVolume)
            soundscapePlayer.play(_uiState.value.selectedSoundscape)
        }

        viewModelScope.launch {
            val session = sessionRepository.getOpenSessionForTask(taskId)
            if (session != null) {
                sessionRepository.update(
                    session.copy(
                        pausedAt = null,
                        totalPausedMs = newAcc,
                        durationMinutes = timing.elapsedSeconds / 60f
                    )
                )
            }
        }

        FocusService.resumeService(context)
        startTicker()
    }

    /**
     * Stops the active or paused focus session and resets the timer to idle without completing the task.
     * Sessions of 60s or longer are finalized and credited; shorter cancelled starts are discarded cleanly.
     */
    fun stopTimer() {
        val snapshotState = _uiState.value
        if (!snapshotState.isRunning && !snapshotState.isPaused) return

        autoTrackerJob?.cancel()
        autoTrackerJob = null
        timerJob?.cancel()
        timerJob = null
        hasNotifiedCompletion = false
        twoMinuteWarningPlayed = false
        lastBodyDoublingPulseBucket = 0
        bodyDoublingPromptShownAtElapsed = 0L

        disableDnd()
        soundscapePlayer.pauseWithFadeOut()
        FocusService.stopService(context)

        if (hyperFocusArmedByFocusScreen && snapshotState.isHyperFocusActive) {
            viewModelScope.launch {
                val deactivated = runCatching { hyperFocusManager?.requestManualDeactivate() == true }.getOrDefault(false)
                if (deactivated) {
                    hyperFocusArmedByFocusScreen = false
                }
            }
        }

        val now = System.currentTimeMillis()
        val timing = FocusTimingCalculator.calculate(
            startedAtMillis = snapshotState.startedAtMillis,
            accumulatedPauseMillis = snapshotState.accumulatedPauseMillis,
            pausedAtMillis = snapshotState.pausedAtMillis,
            nowMillis = now,
            targetDurationSeconds = snapshotState.timerMode.durationSeconds
        )
        val calcElapsed = maxOf(snapshotState.elapsedSeconds, timing.elapsedSeconds)
        val durationSec = if (snapshotState.timerMode != FocusTimerModeV2.FLOW_STOPWATCH && snapshotState.timerMode.durationSeconds > 0L) {
            minOf(calcElapsed, snapshotState.timerMode.durationSeconds)
        } else {
            minOf(calcElapsed, (TimeSessionEntity.LIVE_SESSION_CEILING_MINUTES * 60f).toLong())
        }
        val capturedPauseCount = pauseCount
        pauseCount = 0

        _uiState.update {
            val intervalSec = it.bodyDoublingIntervalMinutes.coerceIn(1, 30) * 60L
            it.copy(
                isRunning = false,
                isPaused = false,
                activeSessionId = null,
                startedAtMillis = 0L,
                accumulatedPauseMillis = 0L,
                pausedAtMillis = null,
                elapsedSeconds = 0L,
                remainingSeconds = if (it.timerMode == FocusTimerModeV2.FLOW_STOPWATCH) 0L else it.timerMode.durationSeconds,
                isSprintCompleted = false,
                showSprintCompletionSheet = false,
                isUltradianLimitExceeded = false,
                ultradianWarning = null,
                bodyDoublingPulseCount = 0,
                bodyDoublingLockedCount = 0,
                bodyDoublingPromptActive = false,
                bodyDoublingNextPulseInSeconds = intervalSec,
                bodyDoublingFeedbackMessage = null
            )
        }

        viewModelScope.launch {
            if (durationSec < 60L) {
                sessionRepository.deleteOpenSessionsByTaskId(taskId)
                return@launch
            }

            if (focusSessionFinalizer != null) {
                val result = focusSessionFinalizer.finalize(
                    taskId = taskId,
                    markComplete = false,
                    now = now,
                    fallbackStartedAt = snapshotState.startedAtMillis,
                    fallbackAccumulatedPauseMs = snapshotState.accumulatedPauseMillis,
                    fallbackPausedAtMs = snapshotState.pausedAtMillis,
                    fallbackIsPaused = snapshotState.isPaused,
                    fallbackDurationSeconds = snapshotState.timerMode.durationSeconds,
                    fallbackPauseCount = capturedPauseCount,
                    fallbackSessionId = snapshotState.activeSessionId,
                    context = context
                )
                result.task?.let { updatedTask ->
                    _uiState.update { it.copy(task = updatedTask) }
                }
            } else {
                val currentPause = if (snapshotState.isPaused && snapshotState.pausedAtMillis != null) {
                    maxOf(0L, now - snapshotState.pausedAtMillis)
                } else 0L
                val totalPause = snapshotState.accumulatedPauseMillis + currentPause
                val session = sessionRepository.getOpenSessionForTask(taskId)
                if (session != null) {
                    val mergedPauseCount = maxOf(capturedPauseCount, session.pauseResumeCount)
                    sessionRepository.update(
                        session.copy(
                            endedAt = now,
                            pausedAt = null,
                            totalPausedMs = totalPause,
                            durationMinutes = durationSec / 60f,
                            pauseResumeCount = mergedPauseCount
                        )
                    )
                }

                val actualMinutes = max(1, (durationSec / 60).toInt())
                val currentTask = _uiState.value.task
                if (currentTask != null) {
                    val updatedTask = currentTask.copy(
                        totalTimeTrackedMinutes = currentTask.totalTimeTrackedMinutes + actualMinutes,
                        actualDurationMinutes = currentTask.totalTimeTrackedMinutes + actualMinutes,
                        sessionCount = currentTask.sessionCount + 1,
                        lastSessionDurationMinutes = actualMinutes.toFloat()
                    )
                    taskRepository.update(updatedTask)
                    _uiState.update { it.copy(task = updatedTask) }
                }

                creditFocusMinutesAndStreak(now = now, actualMinutes = actualMinutes)
            }
        }
    }

    private suspend fun creditFocusMinutesAndStreak(now: Long, actualMinutes: Int) {
        preferencesDataStore.updatePreferences { prefs ->
            val newFocusMinutes = prefs.totalFocusMinutes + actualMinutes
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
            prefs.copy(
                totalFocusMinutes = newFocusMinutes,
                dailyStreak = newStreak,
                longestStreak = longest,
                lastActiveDate = now
            )
        }
    }

    fun completeTask() {
        if (_uiState.value.isCompleted || _uiState.value.task?.status == TaskStatus.COMPLETED) return
        flowGlideJob?.cancel()
        flowGlideJob = null
        timerJob?.cancel()
        timerJob = null
        disableDnd()
        FocusService.stopService(context)
        context?.let { ctx ->
            runCatching { AutonomyNudgeEngine.cancelNudge(ctx, taskId) }
            runCatching { com.neuroflow.app.worker.TaskReminderWorker.cancelReminder(ctx, taskId) }
            runCatching {
                val nm = ctx.getSystemService(android.app.NotificationManager::class.java)
                nm?.cancel(taskId.hashCode())
            }
        }
        val now = System.currentTimeMillis()
        val wasSprintCompleted = _uiState.value.isSprintCompleted
        val hasRunTimer = _uiState.value.elapsedSeconds > 0L || _uiState.value.startedAtMillis > 0L

        val timing = if (hasRunTimer && !wasSprintCompleted) {
            FocusTimingCalculator.calculate(
                startedAtMillis = _uiState.value.startedAtMillis,
                accumulatedPauseMillis = _uiState.value.accumulatedPauseMillis,
                pausedAtMillis = _uiState.value.pausedAtMillis,
                nowMillis = now,
                targetDurationSeconds = _uiState.value.timerMode.durationSeconds
            )
        } else null

        val durationSec = when {
            wasSprintCompleted -> _uiState.value.elapsedSeconds
            timing != null -> {
                val calcElapsed = maxOf(_uiState.value.elapsedSeconds, timing.elapsedSeconds)
                if (_uiState.value.timerMode != FocusTimerModeV2.FLOW_STOPWATCH && _uiState.value.timerMode.durationSeconds > 0L) {
                    minOf(calcElapsed, _uiState.value.timerMode.durationSeconds)
                } else {
                    minOf(calcElapsed, (TimeSessionEntity.LIVE_SESSION_CEILING_MINUTES * 60f).toLong())
                }
            }
            else -> _uiState.value.elapsedSeconds
        }
        val actualMinutes = if (hasRunTimer) max(1, (durationSec / 60).toInt()) else 0

        viewModelScope.launch {
            val isUntracked = taskId == TaskEntity.TASK_UNTRACKED_FOCUS
            val updatedTask: TaskEntity?
            val points: Int

            if (focusSessionFinalizer != null) {
                val snapshotState = _uiState.value
                val finalResult = focusSessionFinalizer.finalize(
                    taskId = taskId,
                    markComplete = true,
                    now = now,
                    fallbackStartedAt = snapshotState.startedAtMillis,
                    fallbackAccumulatedPauseMs = snapshotState.accumulatedPauseMillis,
                    fallbackPausedAtMs = snapshotState.pausedAtMillis,
                    fallbackIsPaused = snapshotState.isPaused,
                    fallbackDurationSeconds = snapshotState.timerMode.durationSeconds,
                    fallbackPauseCount = pauseCount,
                    fallbackSessionId = snapshotState.activeSessionId,
                    wasSprintAlreadyCompleted = wasSprintCompleted,
                    context = context
                )
                updatedTask = finalResult.task ?: snapshotState.task
                val currentTask = updatedTask ?: return@launch
                points = if (isUntracked) 0 else finalResult.pointsEarned.takeIf { it > 0 }
                    ?: (50 + (if (currentTask.isFrog) 50 else 0) + (currentTask.impactScore / 2))
            } else {
                val session = sessionRepository.getOpenSessionForTask(taskId)
                val currentPause = if (_uiState.value.isPaused && _uiState.value.pausedAtMillis != null) {
                    maxOf(0L, now - _uiState.value.pausedAtMillis!!)
                } else 0L
                val totalPause = _uiState.value.accumulatedPauseMillis + currentPause

                if (session != null) {
                    pauseCount = maxOf(pauseCount, session.pauseResumeCount)
                    sessionRepository.update(
                        session.copy(
                            endedAt = now,
                            pausedAt = null,
                            totalPausedMs = totalPause,
                            durationMinutes = durationSec / 60f,
                            pauseResumeCount = pauseCount
                        )
                    )
                }

                val currentTask = _uiState.value.task ?: return@launch
                val finalTracked = if (wasSprintCompleted) {
                    currentTask.totalTimeTrackedMinutes
                } else {
                    currentTask.totalTimeTrackedMinutes + actualMinutes
                }
                val est = TaskBlockPlan.plannedMinutes(currentTask).toFloat()
                val mape = if (est > 0f) Math.abs(finalTracked - est) / est else null
                val smape = if (est > 0f || finalTracked > 0f) (2f * Math.abs(finalTracked - est)) / (est + finalTracked) else null

                points = 50 + (if (currentTask.isFrog) 50 else 0) + (currentTask.impactScore / 2)

                val hasUnfinishedSession = hasRunTimer && !wasSprintCompleted
                val finalSessionCount = if (hasUnfinishedSession) currentTask.sessionCount + 1 else currentTask.sessionCount
                val finalLastSessionDuration = if (hasUnfinishedSession) actualMinutes.toFloat() else currentTask.lastSessionDurationMinutes

                val taskToComplete = currentTask.copy(
                    totalTimeTrackedMinutes = finalTracked,
                    actualDurationMinutes = finalTracked,
                    sessionCount = finalSessionCount,
                    lastSessionDurationMinutes = finalLastSessionDuration,
                    estimationErrorMape = mape,
                    estimationErrorSmape = smape,
                    focusModePoints = points
                )
                updatedTask = if (isUntracked) {
                    val updated = taskToComplete.copy(
                        status = TaskStatus.ACTIVE,
                        completedAt = null,
                        updatedAt = now
                    )
                    taskRepository.update(updated)
                    updated
                } else {
                    taskRepository.completeAndRecur(taskToComplete, now)
                    val isRemainingRepetition = taskToComplete.targetRepetitions > 1 &&
                        taskToComplete.completedRepetitions + 1 < taskToComplete.targetRepetitions
                    taskToComplete.copy(
                        status = if (isRemainingRepetition) TaskStatus.ACTIVE else TaskStatus.COMPLETED,
                        completedRepetitions = if (taskToComplete.targetRepetitions > 1) {
                            (taskToComplete.completedRepetitions + 1).coerceAtMost(taskToComplete.targetRepetitions)
                        } else {
                            taskToComplete.completedRepetitions
                        },
                        completedAt = if (isRemainingRepetition) null else now,
                        updatedAt = now
                    )
                }

                if (isUntracked) {
                    if (hasRunTimer && !wasSprintCompleted) {
                        preferencesDataStore.updatePreferences { prefs ->
                            val newFocusMinutes = prefs.totalFocusMinutes + actualMinutes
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
                            prefs.copy(
                                totalFocusMinutes = newFocusMinutes,
                                dailyStreak = newStreak,
                                longestStreak = longest,
                                lastActiveDate = now
                            )
                        }
                    }
                } else if (hasRunTimer && !wasSprintCompleted) {
                    preferencesDataStore.updatePreferences { prefs ->
                        val newFocusMinutes = prefs.totalFocusMinutes + actualMinutes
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
                        prefs.copy(
                            totalFocusMinutes = newFocusMinutes,
                            totalTasksCompleted = newCompleted,
                            dailyStreak = newStreak,
                            longestStreak = longest,
                            lastActiveDate = now
                        )
                    }
                } else {
                    preferencesDataStore.updatePreferences { prefs ->
                        val newCompleted = prefs.totalTasksCompleted + 1
                        prefs.copy(totalTasksCompleted = newCompleted)
                    }
                }
                if (!isUntracked) {
                    recordFocusMlSignalAsync(isPositive = true, positiveSignal = PositiveFeedbackSignal.TASK_COMPLETED)
                }
            }

            runCatching { preferencesDataStore.markFirstWinCompleted() }
            val prefs = preferencesDataStore.preferencesFlow.first()
            val affirmation = if (prefs.affirmations.isNotEmpty()) prefs.affirmations.random() else null

            val freshActiveTasks = taskRepository.getActiveTasks().filter { it.id != taskId }
            val freshNext = findNextActionableTask(freshActiveTasks, taskId)

            val newWaveMins = _uiState.value.waveCumulativeFocusMinutes + actualMinutes
            val waveCeiling = prefs.focusBreakThresholdMinutes.coerceIn(25, 120)
            val reachedWaveCeiling = newWaveMins >= waveCeiling
            val canFlowGlide = prefs.flowChainAutoContinueEnabled &&
                !isUntracked &&
                freshNext != null &&
                !reachedWaveCeiling

            if (canFlowGlide) {
                // Keep soundscape continuous and wave-scoped HyperFocus armed across chained tasks
                FocusService.setFlowChainTransitionActive(true)
                _uiState.update {
                    it.copy(
                        task = updatedTask,
                        isRunning = false,
                        isPaused = false,
                        isCompleted = true,
                        nextTaskId = freshNext!!.id,
                        nextTaskTitle = freshNext.title,
                        showSprintCompletionSheet = false,
                        showCompletionCelebration = false,
                        showAffordanceRating = false,
                        showDecompressionZone = false,
                        showFlowGlideBanner = true,
                        flowGlideCountdownSeconds = 5,
                        flowGlideCompletedTitle = updatedTask?.title,
                        flowGlideNextTaskId = freshNext.id,
                        flowGlideNextTaskTitle = freshNext.title,
                        waveCumulativeFocusMinutes = newWaveMins,
                        waveCeilingMinutes = waveCeiling,
                        isWaveCeilingReached = false,
                        pointsEarned = points,
                        completionAffirmation = affirmation
                    )
                }
                startFlowGlideCountdown(freshNext!!.id)
            } else {
                // Wave finished (ultradian ceiling reached, queue cleared, or Flow Chain disabled)
                FocusService.setFlowChainTransitionActive(false)
                soundscapePlayer.pauseWithFadeOut()
                if (hyperFocusArmedByFocusScreen && _uiState.value.isHyperFocusActive) {
                    val unlocked = runCatching {
                        hyperFocusManager?.deactivateForWaveCompletion() == true
                    }.getOrDefault(false)
                    if (unlocked) {
                        hyperFocusArmedByFocusScreen = false
                    }
                }
                _uiState.update {
                    it.copy(
                        task = updatedTask,
                        isRunning = false,
                        isPaused = false,
                        isCompleted = true,
                        nextTaskId = freshNext?.id,
                        nextTaskTitle = freshNext?.title,
                        showSprintCompletionSheet = false,
                        showFlowGlideBanner = false,
                        showCompletionCelebration = true,
                        showAffordanceRating = !isUntracked,
                        pointsEarned = points,
                        showDecompressionZone = true,
                        decompressionRemainingSeconds = 180,
                        isDecompressionSighActive = false,
                        decompressionSighRemainingSeconds = 0,
                        isDecompressionBypassed = false,
                        waveCumulativeFocusMinutes = newWaveMins,
                        waveCeilingMinutes = waveCeiling,
                        isWaveCeilingReached = reachedWaveCeiling,
                        completionAffirmation = affirmation
                    )
                }
            }
        }
    }

    private fun startFlowGlideCountdown(nextTaskId: String) {
        flowGlideJob?.cancel()
        flowGlideJob = viewModelScope.launch {
            for (remaining in 5 downTo 1) {
                _uiState.update { it.copy(flowGlideCountdownSeconds = remaining) }
                delay(1_000L)
            }
            // Countdown expired unattended -> load next task paused/ready (zero phantom focus minutes)
            switchToChainedTaskInPlace(nextTaskId = nextTaskId, autoStart = false)
        }
    }

    fun startFlowGlideNextNow() {
        val nextId = _uiState.value.flowGlideNextTaskId ?: _uiState.value.nextTaskId ?: return
        flowGlideJob?.cancel()
        flowGlideJob = null
        switchToChainedTaskInPlace(nextTaskId = nextId, autoStart = true)
    }

    fun pauseAndReflectFromFlowGlide() {
        flowGlideJob?.cancel()
        flowGlideJob = null
        FocusService.setFlowChainTransitionActive(false)
        soundscapePlayer.pauseWithFadeOut()
        viewModelScope.launch {
            if (hyperFocusArmedByFocusScreen && _uiState.value.isHyperFocusActive) {
                val unlocked = runCatching {
                    hyperFocusManager?.deactivateForWaveCompletion() == true
                }.getOrDefault(false)
                if (unlocked) {
                    hyperFocusArmedByFocusScreen = false
                }
            }
        }
        val isUntracked = taskId == TaskEntity.TASK_UNTRACKED_FOCUS
        _uiState.update {
            it.copy(
                showFlowGlideBanner = false,
                showAffordanceRating = !isUntracked,
                showDecompressionZone = true,
                decompressionRemainingSeconds = 180,
                showCompletionCelebration = true
            )
        }
    }

    fun triggerOneMinuteBreathFromFlowGlide() {
        flowGlideJob?.cancel()
        flowGlideJob = null
        _uiState.update {
            it.copy(
                showFlowGlideBanner = false,
                showDecompressionZone = true,
                decompressionRemainingSeconds = 60,
                isDecompressionSighActive = true,
                decompressionSighRemainingSeconds = 60,
                showAffordanceRating = false,
                showCompletionCelebration = false
            )
        }
        startDecompressionTicker()
    }

    /**
     * In-place chained task swap preserving NeuralSoundscapePlayer audio continuity
     * and wave-scoped HyperFocus state without popping the navigation destination.
     */
    fun switchToChainedTaskInPlace(nextTaskId: String, autoStart: Boolean) {
        if (nextTaskId.isBlank()) return
        flowGlideJob?.cancel()
        flowGlideJob = null
        timerJob?.cancel()
        timerJob = null
        decompressionJob?.cancel()
        decompressionJob = null
        autoTrackerJob?.cancel()
        autoTrackerJob = null
        hasNotifiedCompletion = false
        twoMinuteWarningPlayed = false
        pauseCount = 0
        lastBodyDoublingPulseBucket = 0
        bodyDoublingPromptShownAtElapsed = 0L

        taskId = nextTaskId
        context?.let { AutonomyNudgeEngine.cancelNudge(it, nextTaskId) }

        viewModelScope.launch {
            val isUntracked = nextTaskId == TaskEntity.TASK_UNTRACKED_FOCUS
            var nextTask = taskRepository.getById(nextTaskId)
            if (nextTask == null && isUntracked) {
                nextTask = taskRepository.ensureUntrackedFocusTask()
            }
            val woop = if (isUntracked) null else woopRepository.getByTaskId(nextTaskId)
            var steps = if (isUntracked) emptyList() else nextTask?.let { StepByStepPlanCodec.parse(it.ifThenPlan) } ?: emptyList()
            if (!isUntracked && steps.isEmpty() && nextTask != null) {
                val dbSteps = taskRepository.getMicroSteps(nextTask.id)
                if (dbSteps.isNotEmpty()) {
                    steps = dbSteps.map { StepByStepPlanStep(it.title, it.isCompleted) }
                }
            }
            val activeTasks = taskRepository.getActiveTasks().filterNot { it.id == TaskEntity.TASK_UNTRACKED_FOCUS }
            val upcomingNext = findNextActionableTask(activeTasks, nextTaskId)

            val waveCeilingMin = _uiState.value.preferences.focusBreakThresholdMinutes.coerceIn(25, 120)
            val remainingWaveSeconds = maxOf(60L, (waveCeilingMin - _uiState.value.waveCumulativeFocusMinutes) * 60L)
            _uiState.update { current ->
                val mode = current.timerMode
                val nextRemaining = when {
                    mode == FocusTimerModeV2.FLOW_STOPWATCH -> 0L
                    mode == FocusTimerModeV2.ULTRADIAN_90 || mode.durationSeconds >= waveCeilingMin * 60L ->
                        minOf(mode.durationSeconds, remainingWaveSeconds)
                    else -> mode.durationSeconds
                }
                current.copy(
                    task = nextTask,
                    woopData = woop,
                    microSteps = steps,
                    skippedMicroStepIndices = emptySet(),
                    nextTaskId = upcomingNext?.id,
                    nextTaskTitle = upcomingNext?.title,
                    isRunning = false,
                    isPaused = false,
                    isCompleted = false,
                    activeSessionId = null,
                    startedAtMillis = 0L,
                    accumulatedPauseMillis = 0L,
                    pausedAtMillis = null,
                    elapsedSeconds = 0L,
                    remainingSeconds = nextRemaining,
                    isSprintCompleted = false,
                    showSprintCompletionSheet = false,
                    showCompletionCelebration = false,
                    showAffordanceRating = false,
                    affordanceRatingSubmitted = false,
                    showDecompressionZone = false,
                    showFlowGlideBanner = false,
                    flowGlideCompletedTitle = null,
                    flowGlideNextTaskId = null,
                    flowGlideNextTaskTitle = null,
                    isLoading = false
                )
            }

            if (autoStart) {
                startTimer()
            } else {
                FocusService.setFlowChainTransitionActive(false)
            }
        }
    }

    fun dismissCompletionCelebration() {
        _uiState.update { it.copy(showCompletionCelebration = false) }
    }

    fun submitAffordanceRating(rating: Float) {
        val task = _uiState.value.task ?: return
        viewModelScope.launch {
            val updated = task.copy(
                affectiveForecastError = rating,
                status = if (task.status == TaskStatus.COMPLETED) TaskStatus.COMPLETED else task.status,
                completedAt = task.completedAt ?: if (task.status == TaskStatus.COMPLETED) System.currentTimeMillis() else null,
                updatedAt = System.currentTimeMillis()
            )
            taskRepository.update(updated)
            _uiState.update { it.copy(task = updated, showAffordanceRating = false, affordanceRatingSubmitted = true) }
        }
    }

    fun dismissAffordanceRating() {
        _uiState.update { it.copy(showAffordanceRating = false) }
    }

    fun keepGoing(nextMode: FocusTimerModeV2 = FocusTimerModeV2.POMODORO_25) {
        twoMinuteWarningPlayed = false
        _uiState.update {
            it.copy(
                timerMode = nextMode,
                showSprintCompletionSheet = false,
                isSprintCompleted = false,
                activeSessionId = null
            )
        }
        startTimer()
    }

    fun takeDecompressionRest() {
        twoMinuteWarningPlayed = false
        soundscapePlayer.pauseWithFadeOut()
        _uiState.update {
            it.copy(
                showSprintCompletionSheet = false,
                isSprintCompleted = false,
                showDecompressionZone = true,
                decompressionRemainingSeconds = 180,
                isDecompressionSighActive = false,
                decompressionSighRemainingSeconds = 0,
                isDecompressionBypassed = false,
                startedAtMillis = if (!it.isCompleted) 0L else it.startedAtMillis,
                accumulatedPauseMillis = if (!it.isCompleted) 0L else it.accumulatedPauseMillis,
                pausedAtMillis = null,
                elapsedSeconds = if (!it.isCompleted) 0L else it.elapsedSeconds,
                remainingSeconds = if (!it.isCompleted && it.timerMode != FocusTimerModeV2.FLOW_STOPWATCH) it.timerMode.durationSeconds else it.remainingSeconds,
                activeSessionId = if (!it.isCompleted) null else it.activeSessionId
            )
        }
        startDecompressionTicker()
    }

    fun dismissSprintCompletionSheet() {
        _uiState.update { it.copy(showSprintCompletionSheet = false) }
    }

    private var decompressionJob: Job? = null

    fun startDecompressionTicker() {
        decompressionJob?.cancel()
        decompressionJob = viewModelScope.launch {
            while (isActive && _uiState.value.showDecompressionZone && _uiState.value.decompressionRemainingSeconds > 0) {
                delay(1000)
                if (!isActive || !_uiState.value.showDecompressionZone) break
                tickDecompressionSecond()
            }
        }
    }

    fun tickDecompressionSecond() {
        _uiState.update { current ->
            if (!current.showDecompressionZone) return@update current
            val newRemaining = maxOf(0, current.decompressionRemainingSeconds - 1)
            val newSighRemaining = if (current.isDecompressionSighActive) maxOf(0, current.decompressionSighRemainingSeconds - 1) else 0
            val newSighActive = current.isDecompressionSighActive && newSighRemaining > 0
            current.copy(
                decompressionRemainingSeconds = newRemaining,
                isDecompressionSighActive = newSighActive,
                decompressionSighRemainingSeconds = newSighRemaining
            )
        }
    }

    fun triggerDecompressionSigh() {
        _uiState.update {
            it.copy(
                isDecompressionSighActive = true,
                decompressionSighRemainingSeconds = 60
            )
        }
    }

    fun readyNowBypassDecompression() {
        decompressionJob?.cancel()
        decompressionJob = null
        _uiState.update {
            it.copy(
                decompressionRemainingSeconds = 0,
                isDecompressionSighActive = false,
                decompressionSighRemainingSeconds = 0,
                isDecompressionBypassed = true,
                showDecompressionZone = false,
                startedAtMillis = if (!it.isCompleted) 0L else it.startedAtMillis,
                accumulatedPauseMillis = if (!it.isCompleted) 0L else it.accumulatedPauseMillis,
                pausedAtMillis = null,
                elapsedSeconds = if (!it.isCompleted) 0L else it.elapsedSeconds,
                remainingSeconds = if (!it.isCompleted && it.timerMode != FocusTimerModeV2.FLOW_STOPWATCH) it.timerMode.durationSeconds else it.remainingSeconds
            )
        }
    }

    fun dismissDecompressionZone() {
        decompressionJob?.cancel()
        decompressionJob = null
        _uiState.update {
            it.copy(
                showDecompressionZone = false,
                startedAtMillis = if (!it.isCompleted) 0L else it.startedAtMillis,
                accumulatedPauseMillis = if (!it.isCompleted) 0L else it.accumulatedPauseMillis,
                pausedAtMillis = null,
                elapsedSeconds = if (!it.isCompleted) 0L else it.elapsedSeconds,
                remainingSeconds = if (!it.isCompleted && it.timerMode != FocusTimerModeV2.FLOW_STOPWATCH) it.timerMode.durationSeconds else it.remainingSeconds
            )
        }
    }

    fun autoBreakDownTask() {
        val task = _uiState.value.task ?: return
        if (task.id == TaskEntity.TASK_UNTRACKED_FOCUS) return
        viewModelScope.launch {
            val prefs = preferencesDataStore.preferencesFlow.first()
            val generated = behavioralSupportService.generateMicroStepsWithAi(
                taskTitle = task.title,
                estimatedMinutes = TaskBlockPlan.plannedMinutes(task),
                apiKey = prefs.geminiApiKey,
                useAi = prefs.geminiAiEnabled,
                userDirective = prefs.adaptiveSystemDirective
            )
            if (generated.isEmpty()) return@launch
            val microStepEntities = generated.mapIndexed { index, suggestion ->
                TaskMicroStepEntity(
                    taskId = task.id,
                    title = suggestion.title,
                    sortOrder = index,
                    estimatedMinutes = suggestion.estimatedMinutes
                )
            }
            val planSteps = generated.map { StepByStepPlanStep(it.title, false) }
            val serialized = StepByStepPlanCodec.serialize(planSteps)
            val updated = task.copy(ifThenPlan = serialized, updatedAt = System.currentTimeMillis())
            _uiState.update { it.copy(task = updated, microSteps = planSteps, skippedMicroStepIndices = emptySet()) }
            taskRepository.deleteMicroStepsByTaskId(task.id)
            taskRepository.insertMicroSteps(microStepEntities)
            taskRepository.update(updated)
        }
    }

    private fun recordFocusMlSignalAsync(
        isPositive: Boolean,
        positiveSignal: PositiveFeedbackSignal? = null
    ) {
        if (taskId == TaskEntity.TASK_UNTRACKED_FOCUS) return
        val taskSnapshot = _uiState.value.task ?: return
        viewModelScope.launch(kotlinx.coroutines.NonCancellable + kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val nowMillis = System.currentTimeMillis()
                val hour = java.time.Instant.ofEpochMilli(nowMillis)
                    .atZone(java.time.ZoneId.systemDefault())
                    .hour
                val phase = when (hour) {
                    in 8..12 -> EnergyPhase.PEAK
                    in 13..15 -> EnergyPhase.TROUGH
                    in 16..18 -> EnergyPhase.REBOUND
                    in 19..23, in 0..4 -> EnergyPhase.WIND_DOWN
                    else -> EnergyPhase.MORNING_RAMP
                }
                val approxEnergy = when (phase) {
                    EnergyPhase.PEAK, EnergyPhase.SURGE -> 78
                    EnergyPhase.REBOUND, EnergyPhase.RECOVERY -> 64
                    EnergyPhase.MORNING_RAMP -> 58
                    EnergyPhase.TROUGH, EnergyPhase.DIP -> 42
                    EnergyPhase.WIND_DOWN, EnergyPhase.INERTIA -> 32
                    EnergyPhase.CRASH, EnergyPhase.RECOVERY_NEEDED -> 25
                }
                preferencesDataStore.updatePreferences { prefs ->
                    val state = NextUpMlEngine.parseState(prefs.nextUpMlStateJson, nowMillis)
                    val ctxSnapshot = com.neuroflow.app.domain.ml.MlContextSnapshot(
                        activeWorkContext = com.neuroflow.app.domain.ml.WorkContextPreset.fromName(prefs.activeWorkContextPreset)
                    )
                    val updated = if (isPositive && positiveSignal != null) {
                        NextUpMlEngine.recordPositive(
                            mlState = state,
                            task = taskSnapshot,
                            signal = positiveSignal,
                            availableEnergy = approxEnergy,
                            phase = phase,
                            moodJson = prefs.dailyWillpowerMoodJson,
                            nowMillis = nowMillis,
                            wakeHour = prefs.wakeUpHour,
                            contextSnapshot = ctxSnapshot
                        )
                    } else {
                        NextUpMlEngine.recordEarlyAbandon(
                            mlState = state,
                            task = taskSnapshot,
                            availableEnergy = approxEnergy,
                            phase = phase,
                            moodJson = prefs.dailyWillpowerMoodJson,
                            nowMillis = nowMillis,
                            wakeHour = prefs.wakeUpHour,
                            contextSnapshot = ctxSnapshot
                        )
                    }
                    prefs.copy(nextUpMlStateJson = NextUpMlEngine.serializeState(updated))
                }
            }
        }
    }

    private var dndNoticeDismissed = false

    fun dismissDndNotice() {
        dndNoticeDismissed = true
        _uiState.update { it.copy(showDndNotice = false) }
    }

    fun checkDndNotice(prefs: UserPreferences = _uiState.value.preferences) {
        if (dndNoticeDismissed) return
        val isDndEnabled = prefs.dndEnabled
        val ctx = context
        if (isDndEnabled && ctx != null) {
            val nm = runCatching { ctx.getSystemService(android.app.NotificationManager::class.java) }.getOrNull()
            val granted = nm?.isNotificationPolicyAccessGranted == true
            _uiState.update { it.copy(showDndNotice = !granted) }
        } else {
            _uiState.update { it.copy(showDndNotice = false) }
        }
    }

    fun onScreenResumed() {
        val ctx = context
        if (ctx != null) {
            val nm = runCatching { ctx.getSystemService(android.app.NotificationManager::class.java) }.getOrNull()
            if (nm?.isNotificationPolicyAccessGranted == true) {
                _uiState.update { it.copy(showDndNotice = false) }
                if (_uiState.value.isRunning && !_uiState.value.isPaused && _uiState.value.preferences.dndEnabled) {
                    enableDndIfPermitted()
                }
            } else if (!dndNoticeDismissed) {
                checkDndNotice()
            }
        }
        refreshHyperFocusReadiness()
    }

    private fun observeHyperFocus() {
        val ds = hyperFocusDataStore ?: return
        viewModelScope.launch {
            runCatching { allowlistMigrationRunner?.runIfNeeded() }
            refreshEditableAppCatalog()
            val blockerReady = context?.let {
                runCatching { AccessibilityUtil.isAppBlockingServiceEnabled(it) }.getOrDefault(false)
            } ?: false
            _uiState.update { it.copy(isHyperFocusBlockerEnabled = blockerReady) }

            ds.flow.collect { hfPrefs ->
                val editablePackages = cachedEditableApps.map { it.packageName }.toSet()
                val allowedPackages = HyperFocusBlockPolicy.unifiedAllowedPackages(hfPrefs)
                val blockedCount = HyperFocusBlockPolicy.countBlocked(editablePackages, allowedPackages)
                val remainingSec = com.neuroflow.app.feature.hyperfocus.domain.UltradianTimeRewardEngine
                    .computeRemainingSessionSeconds(
                        prefs = hfPrefs,
                        nowWallMillis = System.currentTimeMillis(),
                        nowElapsedRealtimeMillis = runCatching { android.os.SystemClock.elapsedRealtime() }.getOrNull()
                    )

                if (!hfPrefs.isActive) {
                    hyperFocusArmedByFocusScreen = false
                }

                _uiState.update {
                    it.copy(
                        isHyperFocusActive = hfPrefs.isActive,
                        isHyperFocusStrictLockActive = hfPrefs.isActive && hfPrefs.strictLockEnabled,
                        selectedHyperFocusStrictLock = hfPrefs.preferredStrictLock,
                        hyperFocusRemainingSeconds = remainingSec,
                        hyperFocusBlockedCount = blockedCount,
                        hyperFocusEditableAppCount = editablePackages.size
                    )
                }

                hyperFocusCountdownJob?.cancel()
                if (hfPrefs.isActive && hfPrefs.sessionDurationMinutes != null) {
                    hyperFocusCountdownJob = viewModelScope.launch {
                        while (isActive) {
                            val left = com.neuroflow.app.feature.hyperfocus.domain.UltradianTimeRewardEngine
                                .computeRemainingSessionSeconds(
                                    prefs = hfPrefs,
                                    nowWallMillis = System.currentTimeMillis(),
                                    nowElapsedRealtimeMillis = runCatching { android.os.SystemClock.elapsedRealtime() }.getOrNull()
                                ) ?: 0L
                            _uiState.update { it.copy(hyperFocusRemainingSeconds = left) }
                            if (left <= 0L) break
                            delay(1000L)
                        }
                    }
                }
            }
        }
    }

    private suspend fun refreshEditableAppCatalog() {
        val repo = appCatalogRepository ?: return
        val all = runCatching { repo.launchableApps() }.getOrDefault(emptyList())
        val keep = editableApps(
            all = all.map { it.packageName }.toSet(),
            systemExempt = SystemExempt.STATIC,
            selfPackage = BuildConfig.APPLICATION_ID
        )
        cachedEditableApps = all.filter { it.packageName in keep }
    }

    fun refreshHyperFocusReadiness() {
        val ctx = context ?: return
        val blockerReady = runCatching { AccessibilityUtil.isAppBlockingServiceEnabled(ctx) }.getOrDefault(false)
        _uiState.update { it.copy(isHyperFocusBlockerEnabled = blockerReady) }
        val ds = hyperFocusDataStore ?: return
        viewModelScope.launch {
            if (cachedEditableApps.isEmpty()) refreshEditableAppCatalog()
            val hfPrefs = runCatching { ds.current() }.getOrNull() ?: return@launch
            val editablePackages = cachedEditableApps.map { it.packageName }.toSet()
            val blockedCount = HyperFocusBlockPolicy.countBlocked(
                editablePackages,
                HyperFocusBlockPolicy.unifiedAllowedPackages(hfPrefs)
            )
            _uiState.update {
                it.copy(
                    hyperFocusBlockedCount = blockedCount,
                    hyperFocusEditableAppCount = editablePackages.size
                )
            }
        }
    }

    fun setFocusHyperFocusStrictLock(strictLock: Boolean) {
        _uiState.update { it.copy(selectedHyperFocusStrictLock = strictLock) }
        val ds = hyperFocusDataStore ?: return
        viewModelScope.launch {
            runCatching { ds.update { it.copy(preferredStrictLock = strictLock) } }
        }
    }

    fun toggleHyperFocusFromFocus() {
        val manager = hyperFocusManager ?: return
        val current = _uiState.value
        if (current.isHyperFocusActive) {
            if (current.isHyperFocusStrictLockActive) {
                showHyperFocusToast("Strict Lock active — unlocks when timer finishes")
                return
            }
            viewModelScope.launch {
                val deactivated = runCatching { manager.requestManualDeactivate() }.getOrDefault(false)
                if (deactivated) {
                    hyperFocusArmedByFocusScreen = false
                    showHyperFocusToast("HyperFocus shield turned off")
                } else {
                    showHyperFocusToast("Strict Lock active — unlocks when timer finishes")
                }
            }
            return
        }

        val blockerReady = context?.let {
            runCatching { AccessibilityUtil.isAppBlockingServiceEnabled(it) }.getOrDefault(false)
        } ?: true
        _uiState.update { it.copy(isHyperFocusBlockerEnabled = blockerReady) }

        val needsAppRules = current.hyperFocusEditableAppCount > 0 && current.hyperFocusBlockedCount == 0
        if (!blockerReady || needsAppRules) {
            _uiState.update { it.copy(showHyperFocusSetupPrompt = true) }
            return
        }

        // Open quick sheet so user can confirm Strict Lock vs Standard before locking
        _uiState.update { it.copy(showHyperFocusSetupPrompt = true) }
    }

    fun autoBlockDistractionsAndStartHyperFocus() {
        val ds = hyperFocusDataStore ?: return
        viewModelScope.launch {
            if (cachedEditableApps.isEmpty()) refreshEditableAppCatalog()
            val pairs = cachedEditableApps.map { it.packageName to it.label }
            val allowedAfterPreset = HyperFocusBlockPolicy.applyPreset(
                HyperFocusAppPreset.BLOCK_DISTRACTIONS,
                pairs
            ).ifEmpty {
                // Ensure at least 1 utility app stays allowed so the shield can activate safely
                pairs.firstOrNull()?.first?.let { setOf(it) } ?: emptySet()
            }
            ds.update { it.copy(essentialPackages = allowedAfterPreset, allowedPackages = emptySet()) }
            _uiState.update { it.copy(showHyperFocusSetupPrompt = false) }
            activateHyperFocusForCurrentTimer()
        }
    }

    fun activateHyperFocusForCurrentTimer() {
        val manager = hyperFocusManager ?: return
        val ds = hyperFocusDataStore ?: return
        viewModelScope.launch {
            runCatching { allowlistMigrationRunner?.runIfNeeded() }
            val current = _uiState.value
            val fallbackMinutes = when (current.timerMode) {
                FocusTimerModeV2.FLOW_STOPWATCH ->
                    current.task?.estimatedDurationMinutes?.takeIf { it > 0 } ?: 45
                else -> (current.timerMode.durationSeconds / 60L).toInt().coerceAtLeast(5)
            }
            val durationMinutes = HyperFocusBlockPolicy.resolveFocusShieldMinutes(
                remainingSeconds = if (current.timerMode == FocusTimerModeV2.FLOW_STOPWATCH) 0L else current.remainingSeconds,
                fallbackMinutes = fallbackMinutes
            )

            // Guarantee non-empty surface if user had uninitialized tiers
            val prefs = ds.current()
            val unifiedAllowed = HyperFocusBlockPolicy.unifiedAllowedPackages(prefs)
            if (unifiedAllowed.isEmpty() && cachedEditableApps.isNotEmpty()) {
                val defaultAllowed = HyperFocusBlockPolicy.applyPreset(
                    HyperFocusAppPreset.BLOCK_DISTRACTIONS,
                    cachedEditableApps.map { it.packageName to it.label }
                ).ifEmpty { setOf(cachedEditableApps.first().packageName) }
                ds.update { it.copy(essentialPackages = defaultAllowed, allowedPackages = emptySet()) }
            }

            val strictLock = current.selectedHyperFocusStrictLock
            runCatching { manager.activateTimed(durationMinutes, strictLock = strictLock) }
            hyperFocusArmedByFocusScreen = true
            _uiState.update { it.copy(showHyperFocusSetupPrompt = false) }
            val modeLabel = if (strictLock) "Strict Lock" else "Standard"
            showHyperFocusToast("HyperFocus $modeLabel · ${durationMinutes}m")
        }
    }

    fun dismissHyperFocusSetupPrompt() {
        _uiState.update { it.copy(showHyperFocusSetupPrompt = false) }
    }

    private fun showHyperFocusToast(message: String) {
        hyperFocusFeedbackJob?.cancel()
        _uiState.update { it.copy(hyperFocusFeedbackMessage = message) }
        hyperFocusFeedbackJob = viewModelScope.launch {
            delay(3_000L)
            _uiState.update { it.copy(hyperFocusFeedbackMessage = null) }
        }
    }

    private fun enableDndIfPermitted() {
        try {
            val ctx = context ?: return
            if (!_uiState.value.preferences.dndEnabled) return
            val nm = ctx.getSystemService(android.app.NotificationManager::class.java)
            if (nm != null && nm.isNotificationPolicyAccessGranted) {
                nm.setInterruptionFilter(android.app.NotificationManager.INTERRUPTION_FILTER_PRIORITY)
            } else if (nm != null && !nm.isNotificationPolicyAccessGranted && !dndNoticeDismissed) {
                _uiState.update { it.copy(showDndNotice = true) }
            }
        } catch (_: Exception) {}
    }

    private fun disableDnd() {
        FocusDndHelper.disableDnd(context)
    }

    private fun updateSessionRecord(isOpen: Boolean) {
        val duration = _uiState.value.elapsedSeconds
        val now = System.currentTimeMillis()

        viewModelScope.launch {
            val session = sessionRepository.getOpenSessionForTask(taskId)
            if (session != null) {
                pauseCount = maxOf(pauseCount, session.pauseResumeCount)
                sessionRepository.update(
                    session.copy(
                        endedAt = if (isOpen) null else now,
                        pausedAt = if (isOpen) _uiState.value.pausedAtMillis else null,
                        totalPausedMs = _uiState.value.accumulatedPauseMillis,
                        durationMinutes = duration / 60f,
                        pauseResumeCount = pauseCount
                    )
                )
            }
        }
    }

    fun toggleMicroStep(index: Int) {
        val currentSteps = _uiState.value.microSteps
        if (index !in currentSteps.indices) return

        val updated = currentSteps.toMutableList()
        val step = updated[index]
        updated[index] = step.copy(completed = !step.completed)

        val serialized = StepByStepPlanCodec.serialize(updated)
        val task = _uiState.value.task ?: return
        val updatedTask = task.copy(ifThenPlan = serialized, updatedAt = System.currentTimeMillis())
        _uiState.update { it.copy(task = updatedTask, microSteps = updated, skippedMicroStepIndices = it.skippedMicroStepIndices - index) }

        viewModelScope.launch {
            val roomSteps = taskRepository.getMicroSteps(task.id)
            if (index in roomSteps.indices) {
                taskRepository.toggleMicroStepCompleted(roomSteps[index])
            }
            taskRepository.update(updatedTask)
        }
    }

    fun skipCurrentMicroStep(index: Int) {
        _uiState.update { current ->
            val nextSkipped = current.skippedMicroStepIndices + index
            val remainingIncomplete = current.microSteps.indices.filter { !current.microSteps[it].completed }
            if (remainingIncomplete.all { it in nextSkipped }) {
                current.copy(skippedMicroStepIndices = setOf(index))
            } else {
                current.copy(skippedMicroStepIndices = nextSkipped)
            }
        }
    }

    fun addMicroStep(stepText: String) {
        if (stepText.isBlank()) return
        val currentSteps = _uiState.value.microSteps
        val updated = currentSteps + StepByStepPlanStep(stepText.trim(), false)
        val serialized = StepByStepPlanCodec.serialize(updated)

        val task = _uiState.value.task
        val updatedTask = task?.copy(ifThenPlan = serialized, updatedAt = System.currentTimeMillis())
        _uiState.update { it.copy(task = updatedTask ?: it.task, microSteps = updated) }

        if (task == null) return
        viewModelScope.launch {
            val roomSteps = taskRepository.getMicroSteps(task.id)
            val nextOrder = (roomSteps.maxOfOrNull { it.sortOrder } ?: -1) + 1
            taskRepository.insertMicroStep(
                TaskMicroStepEntity(
                    taskId = task.id,
                    title = stepText.trim(),
                    sortOrder = nextOrder,
                    isCompleted = false,
                    estimatedMinutes = 5
                )
            )
            taskRepository.update(task.copy(ifThenPlan = serialized, updatedAt = System.currentTimeMillis()))
        }
    }

    fun parkIntrusiveThought(thoughtText: String) {
        if (thoughtText.isBlank()) return
        viewModelScope.launch {
            val newTask = TaskEntity(
                title = thoughtText.trim(),
                quadrant = Quadrant.DELEGATE,
                energyLevel = EnergyLevel.LOW,
                estimatedDurationMinutes = 10,
                impactScore = 30
            )
            taskRepository.insert(newTask)
        }
    }

    fun clearForTest() {
        onCleared()
    }

    public override fun onCleared() {
        super.onCleared()
        flowGlideJob?.cancel()
        timerJob?.cancel()
        decompressionJob?.cancel()
        FocusService.setFlowChainTransitionActive(false)
        disableDnd()
        if ((!_uiState.value.isRunning && !_uiState.value.isPaused) || _uiState.value.isCompleted) {
            soundscapePlayer.release()
            FocusService.stopService(context)
            if (!_uiState.value.isCompleted) {
                context?.let { ctx ->
                    _uiState.value.task?.let { task ->
                        if (task.status == TaskStatus.ACTIVE && task.quadrant != Quadrant.ELIMINATE) {
                            AutonomyNudgeEngine.scheduleNudge(ctx, task)
                        }
                    }
                }
            }
        } else {
            soundscapePlayer.releaseWithFadeOut()
        }
    }

    private fun findNextActionableTask(activeTasks: List<TaskEntity>, currentTaskId: String): TaskEntity? {
        return unifiedNextActionSelector.selectNextActions(
            allActiveTasks = activeTasks,
            prefs = _uiState.value.preferences,
            excludeTaskIds = setOf(currentTaskId)
        ).recommendedTask
    }

    companion object {
        var activeSoundscape: SoundscapeType = SoundscapeType.DEFAULT
    }
}
