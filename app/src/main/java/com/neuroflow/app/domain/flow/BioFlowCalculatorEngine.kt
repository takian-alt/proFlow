package com.neuroflow.app.domain.flow

import com.neuroflow.app.data.local.PhysiologicalEventType
import com.neuroflow.app.data.local.UserPreferences
import com.neuroflow.app.data.local.entity.FlowPresetEntity
import com.neuroflow.app.data.local.entity.SleepLogEntity
import com.neuroflow.app.data.local.entity.TaskEntity
import com.neuroflow.app.data.local.entity.effectiveScheduledDateMillis
import com.neuroflow.app.data.local.entity.resolveScheduledEpochMillis
import com.neuroflow.app.data.local.entity.startOfLocalDay
import com.neuroflow.app.data.local.entity.startOfNextLocalDay
import com.neuroflow.app.data.local.parsePhysiologicalLogs
import com.neuroflow.app.data.local.parseStimulantLogs
import com.neuroflow.app.domain.assistant.BurnoutRiskLevel
import com.neuroflow.app.domain.assistant.BurnoutRiskState
import com.neuroflow.app.domain.model.EnergyLevel
import com.neuroflow.app.domain.model.TaskStatus
import com.neuroflow.app.domain.scheduler.TaskBlockPlan
import com.neuroflow.app.domain.service.CircadianSnapshot
import com.neuroflow.app.domain.service.StimulantType
import java.time.Instant
import java.time.ZoneId
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToInt

data class DayCapacityBudgetResult(
    val plannedMinutesToday: Int,
    val calibratedPlannedMinutesToday: Int,
    val usableCapacityMinutesToday: Int,
    val overflowMinutes: Int,
    val utilizationPercent: Int,
    val burnoutLevel: BurnoutRiskLevel,
    val calibrationFactor: Float,
    val overflowTaskIds: List<String>,
    val recommendedShieldStartMinute: Int,
    val recommendedShieldDurationMinutes: Int,
    val summaryLabel: String
)

data class SleepDebtCutoffResult(
    val targetSleepMinutes: Int,
    val lastNightSleepMinutes: Int,
    val lastNightDeficitMinutes: Int,
    val sevenDayCumulativeDebtMinutes: Int,
    val isEstimated: Boolean,
    val effectiveCaffeineCutoffMinute: Int,
    val projectedResidualMgAtBedtime: Double,
    val projectedSwsSuppressionPercent: Int,
    val isStimulantSafeForBedtime: Boolean,
    val napRecommendationLabel: String
)

data class WhatIfInterventionResult(
    val projectedEnergyDeltaPoints: Int,
    val projectedPeakWindowNote: String,
    val projectedBedtimeRiskNote: String,
    val schedulesProtectedNap: Boolean,
    val schedulesProtectedWalk: Boolean,
    val updatesBedtimeTarget: Boolean,
    val logsRealStimulant: Boolean = false // Invariant: hypothetical simulations NEVER log real stimulant intake
)

data class HydrationUltradianPaceResult(
    val cupsLoggedToday: Int,
    val targetCupsToday: Int,
    val loggedMl: Int,
    val targetMl: Int,
    val remainingCups: Int,
    val progressFraction: Float,
    val ultradianWaveMinutes: Int,
    val continuousFocusMinutes: Int,
    val minutesUntilNextReset: Int,
    val workoutBonusCups: Int,
    val caffeineOffsetCups: Int
)

/**
 * Pure-Kotlin Bio & Flow Calculator Engine backing the ToolsSheet Calculator Hub.
 *
 * Reconciles sleep debt target (scheduled sleep duration, defaulting to 480m / 8h),
 * conservative stimulant cutoff math, today-only capacity & burnout budgeting,
 * safe what-if intervention math (never mutating real stimulant logs), and cup/mL hydration pacing.
 */
object BioFlowCalculatorEngine {

    const val DEFAULT_TARGET_SLEEP_MINUTES = 480
    const val ML_PER_CUP = 250
    const val NON_MEDICAL_DISCLAIMER =
        "Biophysical model estimates for productivity planning only — not medical advice or medication-dosing guidance."

    /**
     * Canonical scheduled target sleep duration in minutes (reconciling 450m vs 480m).
     * Defaults to 480m (8h) whenever wake/sleep hours are unconfigured or outside a sane 6h–10h range.
     */
    fun resolveTargetSleepMinutes(wakeUpHour: Int, sleepHour: Int): Int {
        val wakeMin = wakeUpHour.coerceIn(0, 23) * 60
        val sleepMin = sleepHour.coerceIn(0, 23) * 60
        val raw = if (wakeMin > sleepMin) {
            wakeMin - sleepMin
        } else {
            (24 * 60 - sleepMin) + wakeMin
        }
        return if (raw in 360..600) raw else DEFAULT_TARGET_SLEEP_MINUTES
    }

    fun computeCapacityAndBurnoutBudget(
        activeTasks: List<TaskEntity>,
        prefs: UserPreferences,
        preset: FlowPresetEntity,
        snapshot: CircadianSnapshot,
        burnoutRisk: BurnoutRiskState,
        calibrationRatio: Float = 1.0f,
        todayFocusMinutesDone: Int = 0,
        nowMillis: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault()
    ): DayCapacityBudgetResult {
        val dayStart = startOfLocalDay(nowMillis)
        val dayEnd = startOfNextLocalDay(dayStart) - 1L
        val nowZdt = Instant.ofEpochMilli(nowMillis).atZone(zoneId)
        val nowMinute = nowZdt.hour * 60 + nowZdt.minute
        val workEndMinute = (prefs.workDayEnd.coerceIn(12, 23) * 60).coerceAtLeast(nowMinute + 30)

        val todayTasks = activeTasks.filter { task ->
            if (task.status != TaskStatus.ACTIVE || !task.isSchedulableUserTask()) return@filter false
            val sched = task.resolveScheduledEpochMillis(nowMillis)
            val sDate = task.effectiveScheduledDateMillis()
            (sched != null && sched in dayStart..dayEnd) || (sDate != null && sDate in dayStart..dayEnd)
        }

        val plannedMinutes = todayTasks.sumOf { TaskBlockPlan.plannedMinutes(it).coerceAtLeast(10) }
        val safeRatio = calibrationRatio.coerceIn(0.8f, 1.8f)
        val calibratedPlanned = (plannedMinutes * safeRatio).roundToInt()

        val remainingWorkMinutes = (workEndMinute - nowMinute).coerceAtLeast(30)
        val remainingDeepTarget = (prefs.dailyDeepWorkTargetMinutes - todayFocusMinutesDone).coerceAtLeast(30)
        val energyMultiplier = (0.45 + (snapshot.usableEnergy.coerceIn(15, 100) / 100.0) * 0.65)
        val bufferDivisor = preset.burnoutBufferWeight.coerceIn(0.8f, 1.8f)
        val burnoutPenalty = when (burnoutRisk.riskLevel) {
            BurnoutRiskLevel.HIGH -> 0.65
            BurnoutRiskLevel.APPROACHING -> 0.85
            BurnoutRiskLevel.CALM -> 1.0
        }

        val rawCapacity = minOf(remainingWorkMinutes, remainingDeepTarget)
        val usableCapacity = (rawCapacity * energyMultiplier * burnoutPenalty / bufferDivisor)
            .roundToInt()
            .coerceIn(25, remainingWorkMinutes)

        val overflow = (calibratedPlanned - usableCapacity).coerceAtLeast(0)
        val utilization = if (usableCapacity > 0) ((calibratedPlanned * 100.0) / usableCapacity).roundToInt() else 100

        // Identify lowest-priority / heaviest afternoon tasks to shift if overflowing
        val overflowTaskIds = if (overflow > 0) {
            var remainingToShed = overflow
            val candidates = todayTasks
                .sortedWith(
                    compareBy<TaskEntity> { it.isFrog }
                        .thenByDescending { it.priority.ordinal }
                        .thenByDescending { it.energyLevel == EnergyLevel.HIGH }
                        .thenByDescending { TaskBlockPlan.plannedMinutes(it) }
                )
            buildList {
                for (task in candidates) {
                    if (remainingToShed <= 0) break
                    add(task.id)
                    remainingToShed -= (TaskBlockPlan.plannedMinutes(task) * safeRatio).roundToInt()
                }
            }
        } else {
            emptyList()
        }

        val shieldStart = ((nowMinute + 15) / 5 * 5).coerceIn(0, 1410)
        val shieldDuration = preset.recoveryBreakMinutes.coerceIn(10, 30)

        val summary = when {
            overflow > 45 -> "${overflow}m over realistic energy budget today — shift overflow or apply a shield."
            overflow > 0 -> "Tight fit (+${overflow}m over realistic budget) — protect a ${shieldDuration}m recovery break."
            else -> "Sustainable load (${utilization}% of usable energy budget)."
        }

        return DayCapacityBudgetResult(
            plannedMinutesToday = plannedMinutes,
            calibratedPlannedMinutesToday = calibratedPlanned,
            usableCapacityMinutesToday = usableCapacity,
            overflowMinutes = overflow,
            utilizationPercent = utilization,
            burnoutLevel = burnoutRisk.riskLevel,
            calibrationFactor = safeRatio,
            overflowTaskIds = overflowTaskIds,
            recommendedShieldStartMinute = shieldStart,
            recommendedShieldDurationMinutes = shieldDuration,
            summaryLabel = summary
        )
    }

    fun computeSleepDebtAndCutoff(
        prefs: UserPreferences,
        sleepLogs: List<SleepLogEntity>,
        targetBedtimeMinuteOfDay: Int = prefs.sleepHour.coerceIn(0, 23) * 60,
        caffeineTimeMinuteOfDay: Int = 14 * 60,
        caffeineDoseMg: Double = 100.0,
        stimulantType: StimulantType = StimulantType.CAFFEINE,
        napDurationMinutes: Int = 0,
        nowMillis: Long = System.currentTimeMillis()
    ): SleepDebtCutoffResult {
        val targetSleep = resolveTargetSleepMinutes(prefs.wakeUpHour, prefs.sleepHour)
        val sevenDaysAgo = nowMillis - 7L * 86_400_000L
        val recentLogs = sleepLogs
            .filter { it.endAt >= sevenDaysAgo }
            .sortedByDescending { it.endAt }

        val latestLog = recentLogs.firstOrNull()
        val isEstimated = latestLog == null ||
            com.neuroflow.app.data.sleep.OvernightSleepDetector.isAutoEstimatedSource(latestLog.source)
        val lastNightMinutes = latestLog?.durationMinutes?.coerceIn(60, 840) ?: targetSleep
        val lastNightDeficit = (targetSleep - lastNightMinutes).coerceAtLeast(0)

        val sevenDayDebt = if (recentLogs.isEmpty()) {
            0
        } else {
            recentLogs.take(7).sumOf { log ->
                (targetSleep - log.durationMinutes.coerceIn(60, 840)).coerceAtLeast(0)
            }
        }

        val effectiveSleepHour = (targetBedtimeMinuteOfDay / 60).coerceIn(0, 23)
        val effectiveCutoff = FlowPresetEngine.computeEffectiveCaffeineCutoffMinute(
            sleepHour = effectiveSleepHour,
            caffeineCutoffHoursBeforeBed = prefs.caffeineCutoffHoursBeforeBed,
            doseMg = caffeineDoseMg,
            type = stimulantType
        )

        val normalizedBed = if (targetBedtimeMinuteOfDay < 360) targetBedtimeMinuteOfDay + 1440 else targetBedtimeMinuteOfDay
        val normalizedDose = if (caffeineTimeMinuteOfDay > normalizedBed) caffeineTimeMinuteOfDay - 1440 else caffeineTimeMinuteOfDay
        val hoursToBed = ((normalizedBed - normalizedDose) / 60.0).coerceAtLeast(0.0)

        val ke = ln(2.0) / stimulantType.halfLifeHours
        val residualMg = caffeineDoseMg.coerceAtLeast(0.0) * exp(-ke * hoursToBed)
        val normalizedResidual = (residualMg / stimulantType.referenceDoseMg) * 100.0
        val swsSuppression = when {
            normalizedResidual <= 20.0 -> 0
            normalizedResidual <= 35.0 -> ((normalizedResidual - 20.0) * 0.6).roundToInt()
            else -> (9.0 + (normalizedResidual - 35.0) * 0.45).roundToInt().coerceAtMost(45)
        }
        val napPenalty = if (napDurationMinutes > 30) 6 else 0
        val totalSwsSuppression = (swsSuppression + napPenalty).coerceIn(0, 50)

        val napLabel = when {
            napDurationMinutes <= 0 -> "No nap selected · preserves full evening sleep drive"
            napDurationMinutes <= 25 -> "+${napDurationMinutes}m power nap · clears ~18% sleep pressure with low grogginess"
            napDurationMinutes <= 45 -> "+${napDurationMinutes}m nap · mild inertia risk; take ≥6h before bed"
            else -> "+${napDurationMinutes}m full cycle · strong recovery, keep early in afternoon"
        }

        return SleepDebtCutoffResult(
            targetSleepMinutes = targetSleep,
            lastNightSleepMinutes = lastNightMinutes,
            lastNightDeficitMinutes = lastNightDeficit,
            sevenDayCumulativeDebtMinutes = sevenDayDebt,
            isEstimated = isEstimated,
            effectiveCaffeineCutoffMinute = effectiveCutoff,
            projectedResidualMgAtBedtime = (residualMg * 10.0).roundToInt() / 10.0,
            projectedSwsSuppressionPercent = totalSwsSuppression,
            isStimulantSafeForBedtime = normalizedResidual <= 35.0,
            napRecommendationLabel = napLabel
        )
    }

    /**
     * Pure preview of what-if interventions. By invariant, hypothetical caffeine NEVER logs
     * a real dose (`logsRealStimulant == false`).
     */
    fun computeWhatIfIntervention(
        includePowerNap20m: Boolean,
        includeSunlightWalk: Boolean,
        includeCaffeinePreview: Boolean,
        bedtimeEarlierMinutes: Int,
        sleepHour: Int,
        caffeineCutoffHoursBeforeBed: Int,
        nowMinuteOfDay: Int
    ): WhatIfInterventionResult {
        var delta = 0
        if (includePowerNap20m) delta += 14
        if (includeSunlightWalk) delta += 9
        if (includeCaffeinePreview) delta += 11
        if (bedtimeEarlierMinutes > 0) delta += (bedtimeEarlierMinutes / 15).coerceAtMost(8)

        val cutoff = FlowPresetEngine.computeEffectiveCaffeineCutoffMinute(
            sleepHour = sleepHour,
            caffeineCutoffHoursBeforeBed = caffeineCutoffHoursBeforeBed
        )
        val bedtimeRisk = when {
            includeCaffeinePreview && nowMinuteOfDay > cutoff ->
                "Caffeine now is past your ${formatMinute(cutoff)} safe cutoff (preview only — won't be logged)."
            includeCaffeinePreview ->
                "Caffeine is inside your safe window (before ${formatMinute(cutoff)}; preview only — won't be logged)."
            bedtimeEarlierMinutes > 0 ->
                "Target bedtime shifted ${bedtimeEarlierMinutes}m earlier to build tomorrow's energy reserve."
            else ->
                "Zero bedtime sleep-architecture penalty."
        }

        val peakNote = when {
            includePowerNap20m && includeSunlightWalk -> "Strong afternoon rebound (+${delta} pts over next 2–3h)"
            includePowerNap20m -> "Clears adenosine sleep pressure (+${delta} pts)"
            includeSunlightWalk -> "Circadian light & circulation lift (+${delta} pts)"
            delta > 0 -> "Projected +${delta} energy points"
            else -> "Toggle an intervention to preview energy impact"
        }

        return WhatIfInterventionResult(
            projectedEnergyDeltaPoints = delta,
            projectedPeakWindowNote = peakNote,
            projectedBedtimeRiskNote = bedtimeRisk,
            schedulesProtectedNap = includePowerNap20m,
            schedulesProtectedWalk = includeSunlightWalk,
            updatesBedtimeTarget = bedtimeEarlierMinutes > 0,
            logsRealStimulant = false
        )
    }

    fun computeHydrationAndRestPace(
        prefs: UserPreferences,
        preset: FlowPresetEntity,
        continuousFocusMinutes: Int,
        nowMillis: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault()
    ): HydrationUltradianPaceResult {
        val nowZdt = Instant.ofEpochMilli(nowMillis).atZone(zoneId)
        val epochDay = nowZdt.toLocalDate().toEpochDay()
        val dayStart = nowZdt.toLocalDate().atStartOfDay(zoneId).toInstant().toEpochMilli()

        val physToday = parsePhysiologicalLogs(prefs.quickPhysiologicalLogsJson)
            .filter { it.timestampMillis >= dayStart }
        val stimToday = parseStimulantLogs(prefs.stimulantLogsJson)
            .filter { it.timestampMillis >= dayStart }

        val workoutsToday = physToday.count { it.type == PhysiologicalEventType.WORKOUT }
        val workoutBonus = (workoutsToday * 2).coerceAtMost(4)
        val caffeineOffset = (stimToday.size / 2).coerceAtMost(2)

        val baseTarget = prefs.hydrationTargetCount.coerceIn(4, 20)
        val targetCups = (baseTarget + workoutBonus + caffeineOffset).coerceIn(6, 22)

        val loggedCups = if (prefs.todayHydrationEpochDay == epochDay) {
            prefs.todayHydrationCount
        } else {
            physToday.count { it.type == PhysiologicalEventType.HYDRATION }
        }.coerceAtLeast(0)

        val waveMins = preset.ultradianWaveMinutes.coerceIn(25, 120)
        val untilReset = (waveMins - continuousFocusMinutes.coerceAtLeast(0)).coerceAtLeast(0)

        return HydrationUltradianPaceResult(
            cupsLoggedToday = loggedCups,
            targetCupsToday = targetCups,
            loggedMl = loggedCups * ML_PER_CUP,
            targetMl = targetCups * ML_PER_CUP,
            remainingCups = (targetCups - loggedCups).coerceAtLeast(0),
            progressFraction = (loggedCups.toFloat() / targetCups.toFloat()).coerceIn(0f, 1f),
            ultradianWaveMinutes = waveMins,
            continuousFocusMinutes = continuousFocusMinutes.coerceAtLeast(0),
            minutesUntilNextReset = untilReset,
            workoutBonusCups = workoutBonus,
            caffeineOffsetCups = caffeineOffset
        )
    }

    fun formatMinute(minuteOfDay: Int): String {
        val safe = ((minuteOfDay % 1440) + 1440) % 1440
        val h24 = safe / 60
        val m = safe % 60
        val amPm = if (h24 < 12) "AM" else "PM"
        val h12 = when {
            h24 == 0 -> 12
            h24 > 12 -> h24 - 12
            else -> h24
        }
        return if (m == 0) "$h12 $amPm" else "$h12:${m.toString().padStart(2, '0')} $amPm"
    }
}
