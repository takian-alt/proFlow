package com.neuroflow.app.presentation.v2.calculators

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.neuroflow.app.data.local.UserPreferences
import com.neuroflow.app.data.local.UserPreferencesDataStore
import com.neuroflow.app.data.local.entity.FlowPresetEntity
import com.neuroflow.app.data.local.entity.SleepLogEntity
import com.neuroflow.app.data.local.entity.TaskEntity
import com.neuroflow.app.data.local.entity.startOfLocalDay
import com.neuroflow.app.data.local.entity.startOfNextLocalDay
import com.neuroflow.app.data.repository.SessionRepository
import com.neuroflow.app.data.repository.TaskRepository
import com.neuroflow.app.data.sleep.SleepTelemetryRepository
import com.neuroflow.app.domain.assistant.BurnoutGuardEngine
import com.neuroflow.app.domain.engine.AnalyticsEngine
import com.neuroflow.app.domain.flow.BioFlowCalculatorEngine
import com.neuroflow.app.domain.flow.DayCapacityBudgetResult
import com.neuroflow.app.domain.flow.FlowPresetEngine
import com.neuroflow.app.domain.flow.FlowPresetRepository
import com.neuroflow.app.domain.flow.HydrationUltradianPaceResult
import com.neuroflow.app.domain.flow.SleepDebtCutoffResult
import com.neuroflow.app.domain.flow.WhatIfInterventionResult
import com.neuroflow.app.domain.model.ProtectedTimeSlot
import com.neuroflow.app.domain.model.PtsCategory
import com.neuroflow.app.domain.model.PtsRecurrence
import com.neuroflow.app.domain.model.computeEnergyUiState
import com.neuroflow.app.domain.repository.SleepPressureRepository
import com.neuroflow.app.domain.service.CircadianEnergyService
import com.neuroflow.app.domain.service.DefaultCircadianEnergyService
import com.neuroflow.app.domain.service.StimulantType
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onEmpty
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import javax.inject.Inject
import kotlin.math.roundToInt

data class BioFlowCalculatorsUiState(
    val preferences: UserPreferences = UserPreferences(),
    val activePreset: FlowPresetEntity = FlowPresetEntity.builtInSeedPresets()
        .first { it.id == FlowPresetEntity.BUILT_IN_BALANCED_HEALTH },
    val capacityResult: DayCapacityBudgetResult? = null,
    val sleepCutoffResult: SleepDebtCutoffResult? = null,
    val whatIfResult: WhatIfInterventionResult? = null,
    val hydrationResult: HydrationUltradianPaceResult? = null,
    // Interactive preview sliders (read-only until explicitly saved/applied)
    val previewBedtimeMinuteOfDay: Int = 23 * 60,
    val previewCaffeineMinuteOfDay: Int = 14 * 60,
    val previewCaffeineDoseMg: Int = 100,
    val previewNapMinutes: Int = 0,
    val whatIfNap20m: Boolean = false,
    val whatIfWalk: Boolean = false,
    val whatIfCaffeinePreview: Boolean = false,
    val whatIfBedtimeEarlierMinutes: Int = 0,
    val statusMessage: String? = null
)

@HiltViewModel
class BioFlowCalculatorsViewModel @Inject constructor(
    private val taskRepository: TaskRepository,
    private val preferencesDataStore: UserPreferencesDataStore,
    private val sleepTelemetryRepository: SleepTelemetryRepository? = null,
    private val sleepPressureRepository: SleepPressureRepository? = null,
    private val sessionRepository: SessionRepository? = null,
    private val flowPresetRepository: FlowPresetRepository? = null,
    private val circadianEnergyService: CircadianEnergyService = DefaultCircadianEnergyService()
) : ViewModel() {

    private val _previewBedtimeMinute = MutableStateFlow<Int?>(null)
    private val _previewCaffeineMinute = MutableStateFlow(14 * 60)
    private val _previewCaffeineDoseMg = MutableStateFlow(100)
    private val _previewNapMinutes = MutableStateFlow(0)

    private val _whatIfNap20m = MutableStateFlow(false)
    private val _whatIfWalk = MutableStateFlow(false)
    private val _whatIfCaffeinePreview = MutableStateFlow(false)
    private val _whatIfBedtimeEarlier = MutableStateFlow(0)
    private val _statusMessage = MutableStateFlow<String?>(null)

    private data class SliderInputs(
        val bedtimeMin: Int?,
        val caffeineMin: Int,
        val doseMg: Int,
        val napMin: Int
    )

    private data class WhatIfInputs(
        val nap20m: Boolean,
        val walk: Boolean,
        val caffeinePreview: Boolean,
        val bedtimeEarlier: Int,
        val statusMessage: String?
    )

    private val sliderFlow = combine(
        _previewBedtimeMinute,
        _previewCaffeineMinute,
        _previewCaffeineDoseMg,
        _previewNapMinutes
    ) { bed, caf, dose, nap -> SliderInputs(bed, caf, dose, nap) }

    private val whatIfFlow = combine(
        _whatIfNap20m,
        _whatIfWalk,
        _whatIfCaffeinePreview,
        _whatIfBedtimeEarlier,
        _statusMessage
    ) { nap, walk, caf, bed, msg -> WhatIfInputs(nap, walk, caf, bed, msg) }

    val uiState: StateFlow<BioFlowCalculatorsUiState> = combine(
        combine(
            taskRepository.observeActiveTasks().onEmpty { emit(emptyList()) },
            taskRepository.observeCompletedTasks().onEmpty { emit(emptyList()) },
            preferencesDataStore.preferencesFlow.onEmpty { emit(UserPreferences()) },
            (sleepTelemetryRepository?.observeAllSleepLogs() ?: flowOf(emptyList())).onEmpty { emit(emptyList()) }
        ) { active, completed, prefs, sleeps ->
            DataBundle(active, completed, prefs, sleeps)
        },
        combine(
            (sessionRepository?.observeAll() ?: flowOf(emptyList())).onEmpty { emit(emptyList()) },
            (flowPresetRepository?.observeAllPresets() ?: flowOf(FlowPresetEntity.builtInSeedPresets()))
                .onEmpty { emit(FlowPresetEntity.builtInSeedPresets()) },
            sliderFlow,
            whatIfFlow
        ) { sessions, presets, sliders, whatIf ->
            AuxBundle(sessions, presets, sliders, whatIf)
        }
    ) { data, aux ->
        val now = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()
        val nowZdt = Instant.ofEpochMilli(now).atZone(zone)
        val nowMin = nowZdt.hour * 60 + nowZdt.minute
        val dayStart = startOfLocalDay(now)
        val dayEnd = startOfNextLocalDay(dayStart) - 1L

        val activePreset = FlowPresetEngine.resolvePresetById(aux.presets, data.prefs.activePresetId)
        val (snapshot, _) = computeEnergyUiState(
            circadianEnergyService = circadianEnergyService,
            sleepTelemetryRepository = sleepTelemetryRepository,
            prefs = data.prefs,
            sleepLogs = data.sleeps,
            completedTasks = data.completed,
            nowMillis = now
        )
        val burnoutRisk = BurnoutGuardEngine.evaluateBurnoutRisk(
            prefs = data.prefs,
            sessions = aux.sessions,
            completedTasks = data.completed,
            activeTasks = data.active,
            snapshot = snapshot,
            nowMillis = now,
            zoneId = zone
        )
        val calibration = AnalyticsEngine.PlanningCalibration.from(data.completed + data.active)
        val todayFocusMinutes = aux.sessions
            .filter { it.endedAt != null && it.startedAt in dayStart..dayEnd }
            .sumOf { it.durationMinutes.roundToInt().coerceAtLeast(0) }

        val capacity = BioFlowCalculatorEngine.computeCapacityAndBurnoutBudget(
            activeTasks = data.active,
            prefs = data.prefs,
            preset = activePreset,
            snapshot = snapshot,
            burnoutRisk = burnoutRisk,
            calibrationRatio = calibration.globalFactor,
            todayFocusMinutesDone = todayFocusMinutes,
            nowMillis = now,
            zoneId = zone
        )

        val effectiveBedMin = aux.sliders.bedtimeMin ?: (data.prefs.sleepHour.coerceIn(0, 23) * 60)
        val sleepCutoff = BioFlowCalculatorEngine.computeSleepDebtAndCutoff(
            prefs = data.prefs,
            sleepLogs = data.sleeps,
            targetBedtimeMinuteOfDay = effectiveBedMin,
            caffeineTimeMinuteOfDay = aux.sliders.caffeineMin,
            caffeineDoseMg = aux.sliders.doseMg.toDouble(),
            stimulantType = StimulantType.CAFFEINE,
            napDurationMinutes = aux.sliders.napMin,
            nowMillis = now
        )

        val whatIf = BioFlowCalculatorEngine.computeWhatIfIntervention(
            includePowerNap20m = aux.whatIf.nap20m,
            includeSunlightWalk = aux.whatIf.walk,
            includeCaffeinePreview = aux.whatIf.caffeinePreview,
            bedtimeEarlierMinutes = aux.whatIf.bedtimeEarlier,
            sleepHour = data.prefs.sleepHour,
            caffeineCutoffHoursBeforeBed = data.prefs.caffeineCutoffHoursBeforeBed,
            nowMinuteOfDay = nowMin
        )

        val hydration = BioFlowCalculatorEngine.computeHydrationAndRestPace(
            prefs = data.prefs,
            preset = activePreset,
            continuousFocusMinutes = burnoutRisk.unbrokenLoadMinutes,
            nowMillis = now,
            zoneId = zone
        )

        BioFlowCalculatorsUiState(
            preferences = data.prefs,
            activePreset = activePreset,
            capacityResult = capacity,
            sleepCutoffResult = sleepCutoff,
            whatIfResult = whatIf,
            hydrationResult = hydration,
            previewBedtimeMinuteOfDay = effectiveBedMin,
            previewCaffeineMinuteOfDay = aux.sliders.caffeineMin,
            previewCaffeineDoseMg = aux.sliders.doseMg,
            previewNapMinutes = aux.sliders.napMin,
            whatIfNap20m = aux.whatIf.nap20m,
            whatIfWalk = aux.whatIf.walk,
            whatIfCaffeinePreview = aux.whatIf.caffeinePreview,
            whatIfBedtimeEarlierMinutes = aux.whatIf.bedtimeEarlier,
            statusMessage = aux.whatIf.statusMessage
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        BioFlowCalculatorsUiState()
    )

    private data class DataBundle(
        val active: List<TaskEntity>,
        val completed: List<TaskEntity>,
        val prefs: UserPreferences,
        val sleeps: List<SleepLogEntity>
    )

    private data class AuxBundle(
        val sessions: List<com.neuroflow.app.data.local.entity.TimeSessionEntity>,
        val presets: List<FlowPresetEntity>,
        val sliders: SliderInputs,
        val whatIf: WhatIfInputs
    )

    fun setPreviewBedtimeMinute(minute: Int) {
        _previewBedtimeMinute.value = minute.coerceIn(19 * 60, 23 * 60 + 45)
    }

    fun setPreviewCaffeineMinute(minute: Int) {
        _previewCaffeineMinute.value = minute.coerceIn(5 * 60, 22 * 60)
    }

    fun setPreviewCaffeineDoseMg(mg: Int) {
        _previewCaffeineDoseMg.value = mg.coerceIn(0, 300)
    }

    fun setPreviewNapMinutes(mins: Int) {
        _previewNapMinutes.value = mins.coerceIn(0, 90)
    }

    fun toggleWhatIfNap() { _whatIfNap20m.value = !_whatIfNap20m.value }
    fun toggleWhatIfWalk() { _whatIfWalk.value = !_whatIfWalk.value }
    fun toggleWhatIfCaffeinePreview() { _whatIfCaffeinePreview.value = !_whatIfCaffeinePreview.value }
    fun setWhatIfBedtimeEarlier(mins: Int) { _whatIfBedtimeEarlier.value = mins.coerceIn(0, 90) }
    fun clearStatusMessage() { _statusMessage.value = null }

    fun applyBurnoutShieldToday() {
        val cap = uiState.value.capacityResult ?: return
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val zone = ZoneId.systemDefault()
            val dayStart = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()
            val existing = preferencesDataStore.preferencesFlow.first().protectedTimeSlots.toMutableList()
            existing.add(
                ProtectedTimeSlot(
                    id = "pts_calc_shield_$now",
                    label = "Burnout Recovery Shield",
                    startMinuteOfDay = cap.recommendedShieldStartMinute,
                    durationMinutes = cap.recommendedShieldDurationMinutes.coerceIn(10, 60),
                    recurrence = PtsRecurrence.SPECIFIC_DATE,
                    category = PtsCategory.BREAK,
                    isEnabled = true,
                    dateMillis = dayStart
                )
            )
            preferencesDataStore.updateProtectedTimeSlots(existing)
            preferencesDataStore.markFirstWinCompleted()
            _statusMessage.value = "Protected ${cap.recommendedShieldDurationMinutes}m shield added for today"
        }
    }

    fun autoShiftOverflowTasks() {
        val cap = uiState.value.capacityResult ?: return
        if (cap.overflowTaskIds.isEmpty()) {
            _statusMessage.value = "No overflow tasks to shift today"
            return
        }
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val tomorrow = startOfNextLocalDay(startOfLocalDay(now))
            val active = taskRepository.observeActiveTasks().first()
            val targets = active.filter { it.id in cap.overflowTaskIds }
            targets.forEach { task ->
                taskRepository.update(
                    task.copy(scheduledDate = tomorrow, scheduledTime = null, updatedAt = now)
                )
            }
            _statusMessage.value = "Shifted ${targets.size} overflow task(s) to tomorrow"
        }
    }

    fun saveTargetBedtime() {
        val bedMin = uiState.value.previewBedtimeMinuteOfDay
        val newHour = (bedMin / 60).coerceIn(18, 23)
        viewModelScope.launch {
            preferencesDataStore.updatePreferences { it.copy(sleepHour = newHour) }
            _statusMessage.value = "Saved target bedtime (${BioFlowCalculatorEngine.formatMinute(newHour * 60)})"
        }
    }

    fun confirmEstimatedLastNightSleep() {
        val repo = sleepPressureRepository ?: return
        viewModelScope.launch {
            val prefs = preferencesDataStore.preferencesFlow.first()
            val zone = ZoneId.systemDefault()
            val today = Instant.ofEpochMilli(System.currentTimeMillis()).atZone(zone).toLocalDate()
            val wakeMillis = today.atTime(prefs.wakeUpHour.coerceIn(0, 23), prefs.wakeTimeMinute.coerceIn(0, 59))
                .atZone(zone).toInstant().toEpochMilli()
            val targetMin = BioFlowCalculatorEngine.resolveTargetSleepMinutes(prefs.wakeUpHour, prefs.sleepHour)
            val startMillis = wakeMillis - targetMin * 60_000L
            repo.addSleepLog(startMillis, wakeMillis)
            preferencesDataStore.markFirstWinCompleted()
            _statusMessage.value = "Confirmed last night's sleep log (${targetMin / 60}h)"
        }
    }

    fun applyWhatIfToTodayPlan() {
        val state = uiState.value
        val result = state.whatIfResult ?: return
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val zone = ZoneId.systemDefault()
            val nowZdt = Instant.ofEpochMilli(now).atZone(zone)
            val nowMin = nowZdt.hour * 60 + nowZdt.minute
            val dayStart = nowZdt.toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()
            val existing = preferencesDataStore.preferencesFlow.first().protectedTimeSlots.toMutableList()
            var changed = false

            if (result.schedulesProtectedNap) {
                existing.add(
                    ProtectedTimeSlot(
                        id = "pts_whatif_nap_$now",
                        label = "Power Nap (20m)",
                        startMinuteOfDay = maxOf(nowMin + 10, 13 * 60 + 30).coerceAtMost(17 * 60),
                        durationMinutes = 20,
                        recurrence = PtsRecurrence.SPECIFIC_DATE,
                        category = PtsCategory.BREAK,
                        isEnabled = true,
                        dateMillis = dayStart
                    )
                )
                changed = true
            }
            if (result.schedulesProtectedWalk) {
                existing.add(
                    ProtectedTimeSlot(
                        id = "pts_whatif_walk_$now",
                        label = "Sunlight Walk",
                        startMinuteOfDay = (nowMin + 15).coerceAtMost(19 * 60),
                        durationMinutes = 20,
                        recurrence = PtsRecurrence.SPECIFIC_DATE,
                        category = PtsCategory.EXERCISE,
                        isEnabled = true,
                        dateMillis = dayStart
                    )
                )
                changed = true
            }
            if (changed) {
                preferencesDataStore.updateProtectedTimeSlots(existing)
            }
            if (result.updatesBedtimeTarget && state.whatIfBedtimeEarlierMinutes > 0) {
                preferencesDataStore.updatePreferences { prefs ->
                    val newHour = ((prefs.sleepHour * 60 - state.whatIfBedtimeEarlierMinutes) / 60).coerceIn(18, 23)
                    prefs.copy(sleepHour = newHour)
                }
                changed = true
            }
            // Invariant: result.logsRealStimulant is ALWAYS false — never log simulated caffeine
            _whatIfNap20m.value = false
            _whatIfWalk.value = false
            _whatIfCaffeinePreview.value = false
            _whatIfBedtimeEarlier.value = 0

            _statusMessage.value = when {
                changed && state.whatIfCaffeinePreview ->
                    "Applied plan blocks (caffeine preview was not logged)"
                changed ->
                    "Applied interventions to today's plan"
                state.whatIfCaffeinePreview ->
                    "Caffeine preview only — log real doses manually in Bio Log"
                else ->
                    "Select an intervention first"
            }
        }
    }

    fun logOneCupWater() {
        viewModelScope.launch {
            preferencesDataStore.recordHydrationDrink(nowMillis = System.currentTimeMillis())
            preferencesDataStore.markFirstWinCompleted()
            _statusMessage.value = "Logged +1 cup (250 ml)"
        }
    }
}
