package com.neuroflow.app.domain.assistant

import com.neuroflow.app.data.local.PhysiologicalEventType
import com.neuroflow.app.data.local.UserPreferences
import com.neuroflow.app.data.local.entity.GoalEntity
import com.neuroflow.app.data.local.entity.SleepLogEntity
import com.neuroflow.app.data.local.entity.TaskEntity
import com.neuroflow.app.data.local.entity.TimeSessionEntity
import com.neuroflow.app.data.local.entity.localTimeOfDayOffset
import com.neuroflow.app.data.local.entity.resolveDeadlineEpochMillis
import com.neuroflow.app.data.local.entity.resolveScheduledEpochMillis
import com.neuroflow.app.data.local.entity.startOfLocalDay
import com.neuroflow.app.data.local.parsePhysiologicalLogs
import com.neuroflow.app.data.local.parseStimulantLogs
import com.neuroflow.app.domain.model.EnergyUiModel
import com.neuroflow.app.domain.model.FatigueZone
import com.neuroflow.app.domain.model.Priority
import com.neuroflow.app.domain.model.TaskStatus
import com.neuroflow.app.domain.scheduler.DependencyGraphResolver
import com.neuroflow.app.domain.service.CircadianSnapshot
import com.neuroflow.app.domain.service.EnergyPhase
import com.neuroflow.app.domain.service.PharmacokineticStimulantCalculator
import com.neuroflow.app.domain.service.computeLatestSafeStimulantCutoffMinute
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

enum class BriefTone {
    OPTIMAL,
    INFO,
    CAUTION,
    URGENT
}

data class BriefPillarCard(
    val id: String,
    val eyebrow: String,
    val headline: String,
    val detail: String,
    val metrics: List<String> = emptyList(),
    val tone: BriefTone = BriefTone.INFO
)

enum class BriefActionType {
    START_FOCUS,
    TAKE_BREAK,
    LOG_HYDRATION
}

data class BriefPrimaryAction(
    val label: String,
    val type: BriefActionType,
    val taskId: String? = null,
    val breakMinutes: Int = 10
)

data class SmartAssistantBriefModel(
    val statusHeadline: String = "Calibrating your daily brief",
    val statusPill: String = "Syncing",
    val trajectoryLabel: String = "",
    val energyPercent: Int = 75,
    val coachDirective: String? = null,
    val pillars: List<BriefPillarCard> = emptyList(),
    val primaryAction: BriefPrimaryAction? = null
)

object SmartAssistantBriefEngine {

    private const val TARGET_SLEEP_MINUTES = 480 // 8h baseline
    private const val HYDRATION_TARGET_CUPS = 6
    private const val ONE_DAY_MILLIS = 86_400_000L

    fun buildBrief(
        nowMillis: Long,
        zoneId: ZoneId = ZoneId.systemDefault(),
        prefs: UserPreferences,
        snapshot: CircadianSnapshot,
        energyUi: EnergyUiModel,
        dayTimeline: List<CircadianSnapshot> = emptyList(),
        allTasks: List<TaskEntity> = emptyList(),
        allGoals: List<GoalEntity> = emptyList(),
        allSessions: List<TimeSessionEntity> = emptyList(),
        sleepLogs: List<SleepLogEntity> = emptyList(),
        activeFocusTitle: String? = null,
        activeFocusRemainingMinutes: Int? = null,
        activeFocusPaused: Boolean = false,
        todayFocusMinutes: Int = 0,
        appSwitchesToday: Int = 0
    ): SmartAssistantBriefModel {
        val nowZdt = Instant.ofEpochMilli(nowMillis).atZone(zoneId)
        val nowMinuteOfDay = nowZdt.hour * 60 + nowZdt.minute
        val dayStartMillis = nowZdt.toLocalDate().atStartOfDay(zoneId).toInstant().toEpochMilli()
        val dayEndMillis = nowZdt.toLocalDate().plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli() - 1L
        val epochDayToday = nowZdt.toLocalDate().toEpochDay()

        val usableEnergy = energyUi.availableEnergy.coerceIn(0, 100)
        val (delta60m, upcomingDipInMinutes) = EnergyBoosterEngine.computeCurveTrajectory(dayTimeline, nowMillis)
        val trajectoryLabel = buildTrajectoryLabel(delta60m, upcomingDipInMinutes)

        val energyPillar = buildEnergyRecoveryPillar(
            nowMillis = nowMillis,
            nowMinuteOfDay = nowMinuteOfDay,
            zoneId = zoneId,
            prefs = prefs,
            snapshot = snapshot,
            energyUi = energyUi,
            sleepLogs = sleepLogs,
            delta60m = delta60m,
            upcomingDipInMinutes = upcomingDipInMinutes
        )

        val focusPillar = buildFocusDeadlinePillar(
            nowMillis = nowMillis,
            dayStartMillis = dayStartMillis,
            dayEndMillis = dayEndMillis,
            zoneId = zoneId,
            prefs = prefs,
            allTasks = allTasks,
            allGoals = allGoals,
            allSessions = allSessions,
            activeFocusTitle = activeFocusTitle,
            activeFocusRemainingMinutes = activeFocusRemainingMinutes,
            activeFocusPaused = activeFocusPaused,
            todayFocusMinutes = todayFocusMinutes,
            appSwitchesToday = appSwitchesToday
        )

        val goalsFuelPillar = buildGoalsAndFuelPillar(
            nowMillis = nowMillis,
            nowMinuteOfDay = nowMinuteOfDay,
            dayStartMillis = dayStartMillis,
            epochDayToday = epochDayToday,
            zoneId = zoneId,
            prefs = prefs,
            allTasks = allTasks,
            allGoals = allGoals,
            sleepLogs = sleepLogs
        )

        val statusHeadline = buildExecutiveHeadline(
            usableEnergy = usableEnergy,
            phase = snapshot.phase,
            focusPillar = focusPillar,
            energyPillar = energyPillar,
            activeFocusTitle = activeFocusTitle
        )
        val statusPill = phaseLabel(snapshot.phase)
        val directive = prefs.adaptiveSystemDirective.trim().takeIf { it.isNotBlank() }
        val primaryAction = resolvePrimaryAction(
            nowMillis = nowMillis,
            nowMinuteOfDay = nowMinuteOfDay,
            dayStartMillis = dayStartMillis,
            dayEndMillis = dayEndMillis,
            epochDayToday = epochDayToday,
            usableEnergy = usableEnergy,
            fatigueZone = energyUi.fatigueZone,
            prefs = prefs,
            allTasks = allTasks,
            allGoals = allGoals,
            activeFocusTitle = activeFocusTitle
        )

        return SmartAssistantBriefModel(
            statusHeadline = statusHeadline,
            statusPill = statusPill,
            trajectoryLabel = trajectoryLabel,
            energyPercent = usableEnergy,
            coachDirective = directive,
            pillars = listOf(energyPillar, focusPillar, goalsFuelPillar),
            primaryAction = primaryAction
        )
    }

    private fun resolvePrimaryAction(
        nowMillis: Long,
        nowMinuteOfDay: Int,
        dayStartMillis: Long,
        dayEndMillis: Long,
        epochDayToday: Long,
        usableEnergy: Int,
        fatigueZone: FatigueZone,
        prefs: UserPreferences,
        allTasks: List<TaskEntity>,
        allGoals: List<GoalEntity>,
        activeFocusTitle: String?
    ): BriefPrimaryAction? {
        if (activeFocusTitle != null) return null

        if (usableEnergy < 38 || fatigueZone == FatigueZone.CRITICAL) {
            return BriefPrimaryAction(
                label = "Take 10m Reset Break",
                type = BriefActionType.TAKE_BREAK,
                breakMinutes = 10
            )
        }

        val activeTasks = allTasks.filter { it.status == TaskStatus.ACTIVE && it.isSchedulableUserTask() }
        val goalsById = allGoals.associateBy { it.id }
        val unblockedActive = activeTasks.filter { !DependencyGraphResolver.isTaskBlocked(it, activeTasks, goalsById) }

        val topUrgent = unblockedActive
            .mapNotNull { task ->
                val due = task.resolveDeadlineEpochMillis(nowMillis) ?: return@mapNotNull null
                if (due <= nowMillis + ONE_DAY_MILLIS) task to due else null
            }
            .minByOrNull { it.second }
            ?.first

        val nextScheduled = unblockedActive
            .mapNotNull { task ->
                val start = task.resolveScheduledEpochMillis(dayStartMillis) ?: return@mapNotNull null
                if (start in (nowMillis - 15 * 60_000L)..dayEndMillis) task to start else null
            }
            .minByOrNull { it.second }
            ?.first

        val topFallback = unblockedActive
            .sortedWith(
                compareByDescending<TaskEntity> { it.isFrog }
                    .thenBy { priorityRank(it.priority) }
            )
            .firstOrNull()

        val focusTarget = topUrgent ?: nextScheduled ?: topFallback
        if (focusTarget != null) {
            return BriefPrimaryAction(
                label = "Start: ${focusTarget.title.truncate(22)}",
                type = BriefActionType.START_FOCUS,
                taskId = focusTarget.id
            )
        }

        val expectedCupsByNow = when {
            nowMinuteOfDay < 11 * 60 -> 1
            nowMinuteOfDay < 15 * 60 -> 3
            else -> 5
        }
        val todayCups = if (prefs.todayHydrationEpochDay == epochDayToday) {
            prefs.todayHydrationCount
        } else {
            parsePhysiologicalLogs(prefs.quickPhysiologicalLogsJson)
                .count { it.type == PhysiologicalEventType.HYDRATION && it.timestampMillis >= dayStartMillis }
        }
        if (todayCups < expectedCupsByNow) {
            return BriefPrimaryAction(
                label = "+1 Cup Water ($todayCups/$HYDRATION_TARGET_CUPS)",
                type = BriefActionType.LOG_HYDRATION
            )
        }

        return null
    }

    private fun buildEnergyRecoveryPillar(
        nowMillis: Long,
        nowMinuteOfDay: Int,
        zoneId: ZoneId,
        prefs: UserPreferences,
        snapshot: CircadianSnapshot,
        energyUi: EnergyUiModel,
        sleepLogs: List<SleepLogEntity>,
        delta60m: Int?,
        upcomingDipInMinutes: Int?
    ): BriefPillarCard {
        val usable = energyUi.availableEnergy.coerceIn(0, 100)
        val stimulants = parseStimulantLogs(prefs.stimulantLogsJson)
        val stimEffect = PharmacokineticStimulantCalculator.evaluateAt(nowMillis, stimulants)
        val activeCaffeineMg = stimEffect.activeEquivalentMg.roundToInt()

        val safeCutoffMin = computeLatestSafeStimulantCutoffMinute(prefs.sleepHour)
        val cutoffLabel = SmartAssistantCodecs.formatMinuteOfDay(safeCutoffMin)
        val minsToCutoff = safeCutoffMin - nowMinuteOfDay
        val pastCutoff = minsToCutoff <= 0

        val latestSleep = sleepLogs
            .filter { it.endAt <= nowMillis + 3_600_000L && it.durationMinutes in 60..960 }
            .maxByOrNull { it.endAt }
        val lastSleepMin = latestSleep?.durationMinutes
        val sleepDebtMin = if (lastSleepMin != null) (TARGET_SLEEP_MINUTES - lastSleepMin).coerceAtLeast(0) else null

        val recent7dSleeps = sleepLogs
            .filter { it.endAt >= nowMillis - 7L * ONE_DAY_MILLIS && it.durationMinutes in 60..960 }
        val avgSleepMin = if (recent7dSleeps.size >= 2) {
            recent7dSleeps.map { it.durationMinutes }.average().roundToInt()
        } else null

        val sleepPart = when {
            lastSleepMin != null && sleepDebtMin != null && sleepDebtMin >= 45 -> {
                "Last sleep ${formatHoursMinutes(lastSleepMin)} (${formatHoursMinutes(sleepDebtMin)} short of 8h)."
            }
            lastSleepMin != null -> {
                "Last sleep ${formatHoursMinutes(lastSleepMin)} — recovery base is solid."
            }
            energyUi.sleepPressurePoints >= 50 -> {
                "Sleep pressure is elevated (${energyUi.sleepPressurePoints} pts) — protect wind-down."
            }
            else -> {
                "Sleep pressure is low (${energyUi.sleepPressurePoints} pts)."
            }
        }

        val caffeinePart = when {
            activeCaffeineMg >= 20 && pastCutoff ->
                "~${activeCaffeineMg}mg caffeine still active past your $cutoffLabel cutoff — switch to water or rest."
            pastCutoff ->
                "Past your $cutoffLabel caffeine cutoff — keep the rest of today stimulant-free."
            activeCaffeineMg >= 20 ->
                "~${activeCaffeineMg}mg caffeine active · safe cutoff $cutoffLabel (${formatCompactDuration(minsToCutoff)} left)."
            minsToCutoff <= 90 ->
                "Caffeine cutoff hits at $cutoffLabel (in ${formatCompactDuration(minsToCutoff)})."
            else ->
                "Caffeine window open until $cutoffLabel."
        }

        val headline = when {
            snapshot.phase == EnergyPhase.CRASH || snapshot.phase == EnergyPhase.RECOVERY_NEEDED || usable < 35 ->
                "Energy low ($usable%) — recharge before heavy work"
            upcomingDipInMinutes != null && upcomingDipInMinutes <= 60 ->
                "$usable% now · afternoon dip approaching in ~${upcomingDipInMinutes}m"
            delta60m != null && delta60m >= 6 ->
                "$usable% and climbing (+${delta60m}% over next hour)"
            usable >= 70 ->
                "$usable% usable energy · ${phaseLabel(snapshot.phase)}"
            else ->
                "$usable% usable energy · steady pacing window"
        }

        val metrics = buildList {
            add("Energy $usable%")
            if (lastSleepMin != null) {
                val debtSuffix = if ((sleepDebtMin ?: 0) >= 30) " (-${formatCompactDuration(sleepDebtMin!!)})" else ""
                add("Sleep ${formatCompactHours(lastSleepMin)}$debtSuffix")
            } else if (avgSleepMin != null) {
                add("7d Avg ${formatCompactHours(avgSleepMin)}")
            } else {
                add("Pressure ${energyUi.sleepPressurePoints}pt")
            }
            if (activeCaffeineMg >= 15) {
                add("${activeCaffeineMg}mg Caffeine")
            }
            add(if (pastCutoff) "Past $cutoffLabel cutoff" else "Cutoff $cutoffLabel")
        }

        val tone = when {
            usable < 35 || energyUi.fatigueZone == FatigueZone.CRITICAL -> BriefTone.URGENT
            (sleepDebtMin ?: 0) >= 90 || (pastCutoff && activeCaffeineMg >= 60) || (upcomingDipInMinutes != null && upcomingDipInMinutes <= 45) -> BriefTone.CAUTION
            usable >= 68 && energyUi.fatigueZone == FatigueZone.RESTED -> BriefTone.OPTIMAL
            else -> BriefTone.INFO
        }

        return BriefPillarCard(
            id = "energy_recovery",
            eyebrow = "ENERGY & RECOVERY",
            headline = headline,
            detail = "$sleepPart $caffeinePart",
            metrics = metrics.take(4),
            tone = tone
        )
    }

    private fun buildFocusDeadlinePillar(
        nowMillis: Long,
        dayStartMillis: Long,
        dayEndMillis: Long,
        zoneId: ZoneId,
        prefs: UserPreferences,
        allTasks: List<TaskEntity>,
        allGoals: List<GoalEntity>,
        allSessions: List<TimeSessionEntity>,
        activeFocusTitle: String?,
        activeFocusRemainingMinutes: Int?,
        activeFocusPaused: Boolean,
        todayFocusMinutes: Int,
        appSwitchesToday: Int
    ): BriefPillarCard {
        val activeTasks = allTasks.filter { it.status == TaskStatus.ACTIVE && it.isSchedulableUserTask() }
        val goalsById = allGoals.associateBy { it.id }
        val unblockedActive = activeTasks.filter { !DependencyGraphResolver.isTaskBlocked(it, activeTasks, goalsById) }

        val datedTasks = activeTasks.mapNotNull { task ->
            val due = task.resolveDeadlineEpochMillis(nowMillis) ?: return@mapNotNull null
            task to due
        }.sortedBy { it.second }

        val overdueTasks = datedTasks.filter { it.second < nowMillis }
        val dueWithin24h = datedTasks.filter { it.second in nowMillis..(nowMillis + ONE_DAY_MILLIS) }
        val topAtRisk = overdueTasks.firstOrNull() ?: dueWithin24h.firstOrNull()

        val nextScheduledToday = unblockedActive
            .mapNotNull { task ->
                val start = task.resolveScheduledEpochMillis(dayStartMillis) ?: return@mapNotNull null
                if (start in (nowMillis - 15 * 60_000L)..dayEndMillis) task to start else null
            }
            .minByOrNull { it.second }

        val topUnscheduledCandidate = unblockedActive
            .sortedWith(
                compareByDescending<TaskEntity> { it.isFrog }
                    .thenBy { it.resolveDeadlineEpochMillis(nowMillis) ?: Long.MAX_VALUE }
                    .thenBy { priorityRank(it.priority) }
            )
            .firstOrNull()

        val unbrokenFocusMin = computeRecentContinuousFocusMinutes(allSessions, nowMillis)

        val headline = when {
            activeFocusTitle != null && !activeFocusPaused -> {
                val rem = activeFocusRemainingMinutes?.let { " · ${it}m left" }.orEmpty()
                "In focus: ${activeFocusTitle.truncate(28)}$rem"
            }
            activeFocusTitle != null && activeFocusPaused -> {
                "Focus paused: ${activeFocusTitle.truncate(26)}"
            }
            overdueTasks.isNotEmpty() -> {
                val (task, due) = overdueTasks.first()
                "${overdueTasks.size} overdue · ${task.title.truncate(26)} (${formatRelativeOverdue(nowMillis - due)})"
            }
            nextScheduledToday != null -> {
                val (task, start) = nextScheduledToday
                val whenStr = if (start <= nowMillis) "Now" else SmartAssistantCodecs.formatTimestampShort(start, zoneId)
                "Next up ($whenStr): ${task.title.truncate(26)}"
            }
            topUnscheduledCandidate != null -> {
                val prefix = if (topUnscheduledCandidate.isFrog) "Top Frog" else "Best next move"
                "$prefix: ${topUnscheduledCandidate.title.truncate(26)}"
            }
            else -> "Open focus runway — no pending blockers"
        }

        val detailParts = mutableListOf<String>()
        if (topAtRisk != null) {
            val (task, due) = topAtRisk
            val dueDesc = if (due < nowMillis) {
                "'${task.title.truncate(24)}' is overdue by ${formatCompactDuration(((nowMillis - due) / 60_000L).toInt().coerceAtLeast(1))}."
            } else {
                "'${task.title.truncate(24)}' is due ${formatDeadlineBrief(due, nowMillis, zoneId)}."
            }
            val extraDue = (overdueTasks.size + dueWithin24h.size) - 1
            detailParts += if (extraDue > 0) "$dueDesc +$extraDue more deadline${if (extraDue == 1) "" else "s"} within 24h." else dueDesc
        } else {
            detailParts += "No timed deadlines at risk in the next 24h."
        }

        if (unbrokenFocusMin >= 80) {
            detailParts += "You have ${unbrokenFocusMin}m of unbroken focus load — schedule a short reset soon."
        } else if (appSwitchesToday > 5) {
            detailParts += "$appSwitchesToday app switches today — guard your next sprint from context switching."
        } else if (todayFocusMinutes > 0) {
            detailParts += "${formatCompactDuration(todayFocusMinutes)} of deep focus logged today."
        }

        val metrics = buildList {
            if (overdueTasks.isNotEmpty()) {
                add("${overdueTasks.size} Overdue")
            } else if (dueWithin24h.isNotEmpty()) {
                add("${dueWithin24h.size} Due <24h")
            } else {
                add("Deadlines Clear")
            }
            add("Focus ${formatCompactDuration(todayFocusMinutes)}")
            if (appSwitchesToday > 5) {
                add("$appSwitchesToday Switches")
            } else if (unblockedActive.isNotEmpty()) {
                add("${unblockedActive.size} Ready")
            }
        }

        val tone = when {
            overdueTasks.isNotEmpty() -> BriefTone.URGENT
            dueWithin24h.any { it.second - nowMillis <= 4 * 3_600_000L } || unbrokenFocusMin >= 90 || appSwitchesToday > 7 -> BriefTone.CAUTION
            activeFocusTitle != null && !activeFocusPaused -> BriefTone.OPTIMAL
            dueWithin24h.isEmpty() -> BriefTone.OPTIMAL
            else -> BriefTone.INFO
        }

        return BriefPillarCard(
            id = "focus_deadlines",
            eyebrow = "FOCUS & DEADLINES",
            headline = headline,
            detail = detailParts.joinToString(" "),
            metrics = metrics.take(3),
            tone = tone
        )
    }

    private fun buildGoalsAndFuelPillar(
        nowMillis: Long,
        nowMinuteOfDay: Int,
        dayStartMillis: Long,
        epochDayToday: Long,
        zoneId: ZoneId,
        prefs: UserPreferences,
        allTasks: List<TaskEntity>,
        allGoals: List<GoalEntity>,
        sleepLogs: List<SleepLogEntity>
    ): BriefPillarCard {
        val activeGoals = allGoals
            .filter { it.isActive && it.completedAt == null }
            .sortedBy { it.targetDate ?: Long.MAX_VALUE }
        val goalsById = allGoals.associateBy { it.id }

        val nearestGoal = activeGoals.firstOrNull()
        val goalProgressLine: String
        var goalAtRisk = false
        var goalOverdue = false
        var nearestGoalMetric: String? = null

        if (nearestGoal != null) {
            val steps = allTasks.filter { it.goalId == nearestGoal.id && it.isSchedulableUserTask() }
            val completedSteps = steps.count { it.status == TaskStatus.COMPLETED }
            val totalSteps = steps.size
            val pct = if (totalSteps > 0) (completedSteps * 100 / totalSteps) else 0
            val blockedBy = DependencyGraphResolver.unfinishedPrerequisiteGoals(nearestGoal, goalsById)
            val targetMs = nearestGoal.targetDate
            val dueText = targetMs?.let { formatDeadlineBrief(it, nowMillis, zoneId) }
            if (targetMs != null) {
                val remMs = targetMs - nowMillis
                if (remMs < 0L && (totalSteps == 0 || completedSteps < totalSteps)) {
                    goalOverdue = true
                } else if (remMs <= 48L * 3_600_000L && pct < 80) {
                    goalAtRisk = true
                }
            }
            nearestGoalMetric = if (totalSteps > 0) "${nearestGoal.title.truncate(14)} $pct%" else nearestGoal.title.truncate(18)
            goalProgressLine = when {
                blockedBy.isNotEmpty() ->
                    "'${nearestGoal.title.truncate(24)}' is waiting on '${blockedBy.first().title.truncate(18)}'."
                totalSteps > 0 && dueText != null ->
                    "'${nearestGoal.title.truncate(24)}' at $completedSteps/$totalSteps steps ($pct%), due $dueText."
                dueText != null ->
                    "'${nearestGoal.title.truncate(24)}' due $dueText — break it into steps to build momentum."
                totalSteps > 0 ->
                    "'${nearestGoal.title.truncate(24)}' at $completedSteps/$totalSteps steps ($pct%)."
                else ->
                    "${activeGoals.size} active goal${if (activeGoals.size == 1) "" else "s"} ready for step planning."
            }
        } else {
            goalProgressLine = "No active goals set yet — add a timed goal to anchor your weekly steps."
        }

        // Check-In Fuel & Hydration Status
        val logbook = ProactiveCheckInCoordinator.buildTodayLogbookEntries(
            prefs = prefs,
            nowMillis = nowMillis,
            sleepLogs = sleepLogs,
            zoneId = zoneId
        )
        val mealTypes = setOf(CheckInLogType.BREAKFAST, CheckInLogType.LUNCH, CheckInLogType.DINNER)
        val loggedMeals = logbook.filter { it.type in mealTypes && it.status == CheckInDailyStatus.LOGGED }
        val pendingPassedMeals = logbook.filter {
            it.type in mealTypes &&
                it.status == CheckInDailyStatus.PENDING &&
                nowMinuteOfDay >= it.defaultMinuteOfDay + 45
        }
        val physLogs = parsePhysiologicalLogs(prefs.quickPhysiologicalLogsJson)
        val latestMealTs = physLogs
            .filter {
                it.timestampMillis in dayStartMillis..nowMillis &&
                    (it.type == PhysiologicalEventType.MEAL || it.type == PhysiologicalEventType.SNACK)
            }
            .maxOfOrNull { it.timestampMillis }
            ?: loggedMeals.mapNotNull { it.loggedAtMillis }.maxOrNull()
        val minutesSinceLastMeal = latestMealTs?.let { ((nowMillis - it) / 60_000L).toInt().coerceAtLeast(0) }

        val hydrationCount = if (prefs.todayHydrationEpochDay == epochDayToday) {
            prefs.todayHydrationCount
        } else {
            physLogs.count { it.type == PhysiologicalEventType.HYDRATION && it.timestampMillis >= dayStartMillis }
        }
        val expectedWaterByNow = ((nowMinuteOfDay - prefs.wakeUpHour * 60).coerceAtLeast(0) / 150)
            .coerceIn(1, HYDRATION_TARGET_CUPS)
        val hydrationBehind = hydrationCount + 2 <= expectedWaterByNow && nowMinuteOfDay >= (prefs.wakeUpHour * 60 + 180)
        val fuelGap = (minutesSinceLastMeal != null && minutesSinceLastMeal >= 240) ||
            (minutesSinceLastMeal == null && pendingPassedMeals.isNotEmpty())

        val fuelLine = when {
            minutesSinceLastMeal != null && minutesSinceLastMeal >= 240 ->
                "${formatCompactDuration(minutesSinceLastMeal)} since your last meal/snack · hydration $hydrationCount/$HYDRATION_TARGET_CUPS cups."
            minutesSinceLastMeal != null ->
                "Last fueled ${formatCompactDuration(minutesSinceLastMeal)} ago (${loggedMeals.size}/3 meals) · hydration $hydrationCount/$HYDRATION_TARGET_CUPS cups."
            pendingPassedMeals.isNotEmpty() ->
                "${pendingPassedMeals.first().type.displayName} not logged yet · hydration $hydrationCount/$HYDRATION_TARGET_CUPS cups."
            else ->
                "${loggedMeals.size}/3 meals logged · hydration $hydrationCount/$HYDRATION_TARGET_CUPS cups today."
        }

        val headline = when {
            goalOverdue -> "Goal deadline passed · check pacing"
            goalAtRisk -> "Goal deadline closing in · fuel steady"
            fuelGap -> "Fuel check: time to log or eat · $hydrationCount/$HYDRATION_TARGET_CUPS water"
            nearestGoal != null -> "Goals pacing · ${activeGoals.size} active · Fuel ${if (hydrationBehind) "needs water" else "on track"}"
            else -> "Fuel status · ${loggedMeals.size}/3 meals · $hydrationCount/$HYDRATION_TARGET_CUPS cups"
        }

        val metrics = buildList {
            if (nearestGoalMetric != null) add(nearestGoalMetric) else add("0 Goals")
            add("${loggedMeals.size}/3 Meals")
            add("Water $hydrationCount/$HYDRATION_TARGET_CUPS")
        }

        val tone = when {
            goalOverdue -> BriefTone.URGENT
            goalAtRisk || fuelGap || hydrationBehind -> BriefTone.CAUTION
            nearestGoal != null && hydrationCount >= expectedWaterByNow -> BriefTone.OPTIMAL
            else -> BriefTone.INFO
        }

        return BriefPillarCard(
            id = "goals_fuel",
            eyebrow = "GOALS & FUEL",
            headline = headline,
            detail = "$goalProgressLine $fuelLine",
            metrics = metrics.take(3),
            tone = tone
        )
    }

    private fun buildExecutiveHeadline(
        usableEnergy: Int,
        phase: EnergyPhase,
        focusPillar: BriefPillarCard,
        energyPillar: BriefPillarCard,
        activeFocusTitle: String?
    ): String = when {
        activeFocusTitle != null -> "Locked in on '${activeFocusTitle.truncate(26)}' at $usableEnergy% energy"
        focusPillar.tone == BriefTone.URGENT -> "Urgent deadlines need attention · $usableEnergy% energy available"
        energyPillar.tone == BriefTone.URGENT -> "Recovery priority — protect your energy before pushing harder"
        usableEnergy >= 72 && (phase == EnergyPhase.PEAK || phase == EnergyPhase.REBOUND || phase == EnergyPhase.SURGE) ->
            "High-clarity window ($usableEnergy%) — ideal for your hardest goal step"
        usableEnergy >= 55 ->
            "Steady cognitive window ($usableEnergy%) — keep deadlines and fuel aligned"
        else ->
            "Moderate-low energy ($usableEnergy%) — pair lighter work with a quick reset"
    }

    private fun buildTrajectoryLabel(delta60m: Int?, upcomingDipInMinutes: Int?): String = when {
        upcomingDipInMinutes != null && upcomingDipInMinutes <= 90 -> "Dip in ~${upcomingDipInMinutes}m"
        delta60m != null && delta60m >= 5 -> "Rising +${delta60m}%/1h"
        delta60m != null && delta60m <= -6 -> "Easing ${delta60m}%/1h"
        delta60m != null -> "Steady next 1h"
        else -> ""
    }

    private fun computeRecentContinuousFocusMinutes(
        sessions: List<TimeSessionEntity>,
        nowMillis: Long
    ): Int {
        val recent = sessions
            .filter { (it.endedAt ?: nowMillis) >= nowMillis - 3 * 3_600_000L }
            .sortedByDescending { it.endedAt ?: nowMillis }
        if (recent.isEmpty()) return 0
        var chainMinutes = 0
        var anchorStart = nowMillis
        for (session in recent) {
            val end = session.endedAt ?: nowMillis
            if (anchorStart - end > 20 * 60_000L) break
            chainMinutes += session.trackedMinutes(nowMillis).roundToInt()
            anchorStart = session.startedAt
        }
        return chainMinutes.coerceAtLeast(0)
    }

    private fun phaseLabel(phase: EnergyPhase): String = when (phase) {
        EnergyPhase.PEAK -> "Peak Window"
        EnergyPhase.MORNING_RAMP -> "Morning Ramp"
        EnergyPhase.REBOUND -> "Second Wind"
        EnergyPhase.DIP -> "Afternoon Dip"
        EnergyPhase.WIND_DOWN -> "Wind-Down"
        EnergyPhase.TROUGH -> "Low Trough"
        EnergyPhase.RECOVERY -> "Restoring"
        EnergyPhase.RECOVERY_NEEDED -> "Needs Rest"
        EnergyPhase.INERTIA -> "Wake Inertia"
        EnergyPhase.CRASH -> "Energy Crash"
        EnergyPhase.SURGE -> "Focus Surge"
    }

    private fun priorityRank(priority: Priority): Int = when (priority) {
        Priority.HIGH -> 0
        Priority.MEDIUM -> 1
        Priority.LOW -> 2
    }

    private fun formatDeadlineBrief(deadlineMillis: Long, nowMillis: Long, zoneId: ZoneId): String {
        val todayStart = startOfLocalDay(nowMillis)
        val dueStart = startOfLocalDay(deadlineMillis)
        val hasExplicitTime = localTimeOfDayOffset(deadlineMillis) > 0L &&
            localTimeOfDayOffset(deadlineMillis) < ONE_DAY_MILLIS - 1_000L
        val timeSuffix = if (hasExplicitTime) {
            " · ${SmartAssistantCodecs.formatTimestampShort(deadlineMillis, zoneId)}"
        } else ""
        return when {
            dueStart == todayStart -> "Today$timeSuffix"
            dueStart == todayStart + ONE_DAY_MILLIS -> "Tomorrow$timeSuffix"
            else -> {
                val dateStr = Instant.ofEpochMilli(deadlineMillis).atZone(zoneId)
                    .format(DateTimeFormatter.ofPattern("MMM d", Locale.getDefault()))
                "$dateStr$timeSuffix"
            }
        }
    }

    private fun formatRelativeOverdue(overdueMillis: Long): String {
        val mins = (overdueMillis / 60_000L).toInt().coerceAtLeast(1)
        return when {
            mins < 60 -> "${mins}m late"
            mins < 24 * 60 -> "${mins / 60}h late"
            else -> "${mins / (24 * 60)}d late"
        }
    }

    private fun formatCompactDuration(totalMinutes: Int): String {
        val safe = totalMinutes.coerceAtLeast(0)
        val h = safe / 60
        val m = safe % 60
        return when {
            h > 0 && m > 0 -> "${h}h ${m}m"
            h > 0 -> "${h}h"
            else -> "${m}m"
        }
    }

    private fun formatHoursMinutes(totalMinutes: Int): String = formatCompactDuration(totalMinutes)

    private fun formatCompactHours(totalMinutes: Int): String {
        val hours = totalMinutes / 60.0
        return if (abs(hours - hours.roundToInt()) < 0.08) {
            "${hours.roundToInt()}h"
        } else {
            String.format(Locale.US, "%.1fh", hours)
        }
    }

    private fun String.truncate(maxLen: Int): String =
        if (length <= maxLen) this else take(maxLen - 1).trimEnd() + "…"
}
