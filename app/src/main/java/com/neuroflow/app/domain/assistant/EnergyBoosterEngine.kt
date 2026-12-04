package com.neuroflow.app.domain.assistant

import com.neuroflow.app.data.local.PhysiologicalEventLog
import com.neuroflow.app.data.local.PhysiologicalEventType
import com.neuroflow.app.data.local.UserPreferences
import com.neuroflow.app.data.local.parsePhysiologicalLogs
import com.neuroflow.app.data.local.parseStimulantLogs
import com.neuroflow.app.domain.service.computeLatestSafeStimulantCutoffMinute
import com.neuroflow.app.domain.service.CircadianSnapshot
import com.neuroflow.app.domain.service.CognitiveBlockCategory
import com.neuroflow.app.domain.service.CognitiveBlockWindow
import com.neuroflow.app.domain.service.DaytimeNapBout
import com.neuroflow.app.domain.service.EnergyPhase
import com.neuroflow.app.domain.service.StimulantDoseBout
import com.neuroflow.app.domain.service.StimulantType
import com.neuroflow.app.data.local.entity.TaskEntity
import com.neuroflow.app.data.local.entity.resolveScheduledEpochMillis
import com.neuroflow.app.domain.model.EnergyLevel
import com.neuroflow.app.domain.model.ProtectedTimeSlot
import com.neuroflow.app.domain.model.PtsRecurrence
import com.neuroflow.app.domain.model.TaskStatus
import com.neuroflow.app.domain.model.TaskType
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.max

enum class EnergyBoosterType(
    val emoji: String,
    val title: String,
    val defaultDurationMinutes: Int,
    val supportsBreakTimer: Boolean
) {
    HYDRATION("💧", "Hydrate", 5, false),
    BALANCED_SNACK("🥜", "Balanced Snack", 10, false),
    MEAL_REFUEL("🥗", "Balanced Meal", 25, false),
    SUNLIGHT_WALK("☀️", "Sunlight Walk", 12, false),
    REST_BREAK("🌿", "Rest / NSDR", 10, true),
    POWER_NAP("💤", "Power Nap", 20, true),
    SHORT_WORKOUT("🏃", "Movement Burst", 15, false),
    SMART_CAFFEINE("☕", "Smart Caffeine", 5, false),
    SLEEP_WIND_DOWN("🌙", "Sleep Wind-Down", 20, false)
}

data class BoosterAffinityEntry(
    val completedCount: Int = 0,
    val skippedCount: Int = 0,
    val lastCompletedAtMillis: Long = 0L,
    val lastSkippedAtMillis: Long = 0L,
    val ewmaScore: Double = 0.0
)

data class BedtimeTiming(
    val minutesUntilBedtime: Int,
    val isPastBedtime: Boolean,
    val isNearBedtime: Boolean
)

data class BoosterContext(
    val minutesUntilNextTask: Int? = null,
    val nextTaskTitle: String? = null,
    val nextTaskIsHighEnergy: Boolean = false,
    val availableGapMinutes: Int? = null,
    val wakeTimeMillis: Long? = null,
    val lastSleepDurationMinutes: Int? = null,
    val rollingAverageSleepMinutes: Double? = null,
    val activePlasmaCaffeineMg: Double = 0.0,
    val isCaffeineCrashWindow: Boolean = false,
    val continuousFocusMinutes: Int = 0,
    val curveLiftEvaluator: ((EnergyBoosterRecommendation) -> Int?)? = null,
    val isFocusSessionActive: Boolean = false,
    val activeCommitmentLabel: String? = null,
    val nextProtectedSlotMinutesAway: Int? = null,
    val nextProtectedSlotLabel: String? = null,
    val minutesSinceLastMeal: Int? = null,
    val todayHydrationCount: Int? = null,
    val hydrationTargetCount: Int = 6,
    val skippedCheckInTypesToday: Set<CheckInLogType> = emptySet(),
    val energyDeltaNext60m: Int? = null,
    val upcomingDipInMinutes: Int? = null
)

data class EnergyBoosterRecommendation(
    val id: String,
    val type: EnergyBoosterType,
    val title: String,
    val emoji: String,
    val durationMinutes: Int,
    val predictedBoostPoints: Int,
    val boostBadgeLabel: String,
    val reason: String,
    val priorityScore: Double,
    val supportsTimer: Boolean = type.supportsBreakTimer,
    val simulatedBoostPoints: Int? = null,
    val whyNowTag: String = "",
    val fitsCurrentGap: Boolean = true,
    val isHeroPick: Boolean = false
)

data class EnergyGraphBoosterMarker(
    val id: String,
    val timestampMillis: Long,
    val emoji: String,
    val label: String,
    val boostSummary: String
)

data class EnergyBoosterNudgeProposal(
    val recommendation: EnergyBoosterRecommendation,
    val headline: String,
    val body: String,
    val currentEnergyPercent: Int
)

data class EnergyBoostDeltaBanner(
    val boosterEmoji: String,
    val boosterTitle: String,
    val previousEnergyPercent: Int,
    val newEnergyPercent: Int,
    val deltaPoints: Int,
    val createdAtMillis: Long
)

/**
 * Pure-Kotlin domain engine for NeuroFlow's Dynamic Energy Booster & Live Recovery Curve system:
 * 1. Maps quick physiological logs + rest breaks into unified [CognitiveBlockWindow]s.
 * 2. Generates on-curve [EnergyGraphBoosterMarker]s for completed boosters.
 * 3. Contextually recommends & ranks real-life energy boosters across sleep, nutrition, hydration,
 *    sunlight/walks, rest breaks, movement bursts, and circadian-safe caffeine timing.
 * 4. Evaluates timely, non-intrusive assistant nudges when energy dips or bedtime approaches.
 */
object EnergyBoosterEngine {

    const val BOOSTER_NUDGE_COOLDOWN_MILLIS = 45L * 60_000L
    const val BOOSTER_SKIP_SUPPRESSION_MILLIS = 4L * 3_600_000L

    // Realistic per-modality physiological cooldowns (in minutes) so the same booster
    // cannot be tapped repeatedly to artificially farm energy.
    const val COOLDOWN_HYDRATION_MINUTES = 45
    const val COOLDOWN_REST_BREAK_MINUTES = 45
    const val COOLDOWN_SUNLIGHT_WALK_MINUTES = 90
    const val COOLDOWN_SNACK_MINUTES = 90
    const val COOLDOWN_MEAL_MINUTES = 90
    const val COOLDOWN_WORKOUT_MINUTES = 180
    const val COOLDOWN_NAP_MINUTES = 360
    const val COOLDOWN_CAFFEINE_MINUTES = 150

    fun formatCooldownCompact(minutes: Int): String {
        val safe = minutes.coerceAtLeast(1)
        return if (safe >= 60) {
            val h = safe / 60
            val m = safe % 60
            if (m == 0) "${h}h" else "${h}h ${m}m"
        } else {
            "${safe}m"
        }
    }

    fun parseBoosterAffinity(json: String?): Map<EnergyBoosterType, BoosterAffinityEntry> {
        if (json.isNullOrBlank() || json == "{}") return emptyMap()
        return try {
            val root = JSONObject(json)
            val result = mutableMapOf<EnergyBoosterType, BoosterAffinityEntry>()
            for (type in EnergyBoosterType.values()) {
                val obj = root.optJSONObject(type.name) ?: continue
                result[type] = BoosterAffinityEntry(
                    completedCount = obj.optInt("completed", 0).coerceAtLeast(0),
                    skippedCount = obj.optInt("skipped", 0).coerceAtLeast(0),
                    lastCompletedAtMillis = obj.optLong("lastCompleted", 0L).coerceAtLeast(0L),
                    lastSkippedAtMillis = obj.optLong("lastSkipped", 0L).coerceAtLeast(0L),
                    ewmaScore = obj.optDouble("ewma", 0.0).coerceIn(-1.0, 1.0)
                )
            }
            result
        } catch (_: Exception) {
            emptyMap()
        }
    }

    fun encodeBoosterAffinity(map: Map<EnergyBoosterType, BoosterAffinityEntry>): String {
        val root = JSONObject()
        map.forEach { (type, entry) ->
            val obj = JSONObject().apply {
                put("completed", entry.completedCount.coerceAtLeast(0))
                put("skipped", entry.skippedCount.coerceAtLeast(0))
                put("lastCompleted", entry.lastCompletedAtMillis.coerceAtLeast(0L))
                put("lastSkipped", entry.lastSkippedAtMillis.coerceAtLeast(0L))
                put("ewma", entry.ewmaScore.coerceIn(-1.0, 1.0))
            }
            root.put(type.name, obj)
        }
        return root.toString()
    }

    fun recordAffinityEvent(
        json: String?,
        type: EnergyBoosterType,
        completed: Boolean,
        nowMillis: Long
    ): String {
        val mutable = parseBoosterAffinity(json).toMutableMap()
        val prev = mutable[type] ?: BoosterAffinityEntry()
        val target = if (completed) 1.0 else -1.0
        val nextEwma = (prev.ewmaScore * 0.72 + target * 0.28).coerceIn(-1.0, 1.0)
        mutable[type] = if (completed) {
            prev.copy(
                completedCount = prev.completedCount + 1,
                lastCompletedAtMillis = nowMillis,
                lastSkippedAtMillis = 0L,
                ewmaScore = nextEwma
            )
        } else {
            prev.copy(
                skippedCount = prev.skippedCount + 1,
                lastSkippedAtMillis = nowMillis,
                ewmaScore = nextEwma
            )
        }
        return encodeBoosterAffinity(mutable)
    }

    fun affinityRankingDelta(entry: BoosterAffinityEntry?): Double {
        if (entry == null) return 0.0
        val ewma = entry.ewmaScore.coerceIn(-1.0, 1.0)
        return if (ewma >= 0.0) ewma * 8.0 else ewma * 10.0
    }

    /**
     * Computes sleep-cycle-aware timing until bedtime so past-bedtime and overnight hours
     * (e.g., 23:30 or 00:30 for a 07:00–23:00 schedule) never wrap around to 23+ hours remaining.
     */
    fun computeBedtimeTiming(
        minuteOfDay: Int,
        wakeUpHour: Int,
        sleepHour: Int,
        loggedWakeMinuteOfDayToday: Int? = null
    ): BedtimeTiming {
        val safeMinute = minuteOfDay.coerceIn(0, 1439)
        val safeWakeMin = (wakeUpHour.coerceIn(0, 23)) * 60
        val safeSleepMin = (sleepHour.coerceIn(0, 23)) * 60

        val effectiveWakeMin = if (
            loggedWakeMinuteOfDayToday != null &&
            loggedWakeMinuteOfDayToday in 0..1439 &&
            loggedWakeMinuteOfDayToday < safeWakeMin &&
            (safeWakeMin - loggedWakeMinuteOfDayToday) <= 150
        ) {
            loggedWakeMinuteOfDayToday
        } else {
            safeWakeMin
        }

        return if (effectiveWakeMin < safeSleepMin) {
            // Standard daytime schedule (e.g., 07:00 -> 23:00)
            if (safeMinute >= safeSleepMin || safeMinute < effectiveWakeMin) {
                BedtimeTiming(minutesUntilBedtime = 0, isPastBedtime = true, isNearBedtime = true)
            } else {
                val minsLeft = safeSleepMin - safeMinute
                BedtimeTiming(
                    minutesUntilBedtime = minsLeft,
                    isPastBedtime = false,
                    isNearBedtime = minsLeft <= 90
                )
            }
        } else {
            // Midnight-crossing schedule (e.g., wake 09:00 -> sleep 01:00)
            if (safeMinute in safeSleepMin until effectiveWakeMin) {
                BedtimeTiming(minutesUntilBedtime = 0, isPastBedtime = true, isNearBedtime = true)
            } else {
                val minsLeft = if (safeMinute >= effectiveWakeMin) {
                    (1440 - safeMinute) + safeSleepMin
                } else {
                    safeSleepMin - safeMinute
                }
                BedtimeTiming(
                    minutesUntilBedtime = minsLeft,
                    isPastBedtime = false,
                    isNearBedtime = minsLeft <= 90
                )
            }
        }
    }

    /**
     * Evaluates forward circadian curve trajectory over the next 30-90 minutes to detect
     * either an approaching energy dip/crash or a natural climb into a peak window.
     * Returns Pair(energyDeltaNext60m, upcomingDipInMinutes).
     */
    fun computeCurveTrajectory(
        dayTimeline: List<CircadianSnapshot>,
        nowMillis: Long
    ): Pair<Int?, Int?> {
        if (dayTimeline.size < 2) return null to null
        val nowSnap = dayTimeline.minByOrNull { abs(it.timestampMillis - nowMillis) } ?: return null to null
        val snap60m = dayTimeline.minByOrNull { abs(it.timestampMillis - (nowMillis + 60 * 60_000L)) }
        val delta60m = if (snap60m != null && abs(snap60m.timestampMillis - (nowMillis + 60 * 60_000L)) <= 30 * 60_000L) {
            snap60m.usableEnergy - nowSnap.usableEnergy
        } else {
            null
        }

        val upcomingDip = dayTimeline
            .filter { it.timestampMillis in (nowMillis + 15 * 60_000L)..(nowMillis + 90 * 60_000L) }
            .sortedBy { it.timestampMillis }
            .firstOrNull { futureSnap ->
                val isDipPhase = futureSnap.phase == EnergyPhase.DIP ||
                    futureSnap.phase == EnergyPhase.CRASH ||
                    futureSnap.phase == EnergyPhase.RECOVERY_NEEDED
                val dropsSharply = (nowSnap.usableEnergy - futureSnap.usableEnergy) >= 8
                (isDipPhase && nowSnap.phase != futureSnap.phase) || dropsSharply
            }
            ?.let { ((it.timestampMillis - nowMillis) / 60_000L).toInt().coerceAtLeast(15) }

        return delta60m to upcomingDip
    }

    private fun isProtectedSlotActiveOnDate(
        slot: ProtectedTimeSlot,
        date: java.time.LocalDate,
        zoneId: ZoneId
    ): Boolean {
        if (!slot.isEnabled) return false
        return when (slot.recurrence) {
            PtsRecurrence.DAILY -> true
            PtsRecurrence.WEEKDAYS -> date.dayOfWeek !in setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)
            PtsRecurrence.WEEKENDS -> date.dayOfWeek in setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)
            PtsRecurrence.CUSTOM -> {
                val bit = when (date.dayOfWeek) {
                    DayOfWeek.SUNDAY -> 1 shl 0
                    DayOfWeek.MONDAY -> 1 shl 1
                    DayOfWeek.TUESDAY -> 1 shl 2
                    DayOfWeek.WEDNESDAY -> 1 shl 3
                    DayOfWeek.THURSDAY -> 1 shl 4
                    DayOfWeek.FRIDAY -> 1 shl 5
                    DayOfWeek.SATURDAY -> 1 shl 6
                }
                (slot.weekdayBitmask and bit) != 0
            }
            PtsRecurrence.SPECIFIC_DATE -> {
                val dm = slot.dateMillis ?: return false
                Instant.ofEpochMilli(dm).atZone(zoneId).toLocalDate() == date
            }
        }
    }

    /**
     * Derives upcoming schedule context (minutes until next scheduled task OR recurring protected
     * calendar slot, true free gap duration, active commitment status, and whether the next block
     * is high-energy / deep work) from active tasks and protected time slots.
     */
    fun buildScheduleBoosterContext(
        activeTasks: List<TaskEntity>,
        nowMillis: Long,
        dayStartMillis: Long,
        dayEndMillis: Long,
        protectedTimeSlots: List<ProtectedTimeSlot> = emptyList(),
        isFocusSessionActive: Boolean = false,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): BoosterContext {
        val nowZdt = Instant.ofEpochMilli(nowMillis).atZone(zoneId)
        val todayDate = nowZdt.toLocalDate()

        val activeScheduledTask = activeTasks
            .asSequence()
            .filter { it.status == TaskStatus.ACTIVE && it.scheduledTime != null }
            .firstOrNull { task ->
                val start = task.resolveScheduledEpochMillis(dayStartMillis) ?: return@firstOrNull false
                val durMins = task.plannedBlockMinutes.takeIf { it > 0 }
                    ?: task.estimatedDurationMinutes.takeIf { it > 0 }
                    ?: 30
                val end = start + durMins * 60_000L
                nowMillis in start until end
            }

        val upcomingTaskPair = activeTasks
            .asSequence()
            .filter { it.status == TaskStatus.ACTIVE && it.scheduledTime != null }
            .mapNotNull { task ->
                val start = task.resolveScheduledEpochMillis(dayStartMillis) ?: return@mapNotNull null
                if (start in (nowMillis + 60_000L)..dayEndMillis) task to start else null
            }
            .sortedBy { it.second }
            .firstOrNull()

        val todaySlotsWithBounds = protectedTimeSlots
            .asSequence()
            .filter { isProtectedSlotActiveOnDate(it, todayDate, zoneId) }
            .map { slot ->
                val startMin = slot.startMinuteOfDay.coerceIn(0, 1439)
                val durMins = slot.durationMinutes.coerceIn(5, 720)
                val startMs = todayDate.atStartOfDay(zoneId).toInstant().toEpochMilli() + startMin * 60_000L
                val endMs = startMs + durMins * 60_000L
                Triple(slot, startMs, endMs)
            }
            .toList()

        val activeSlot = todaySlotsWithBounds.firstOrNull { (_, startMs, endMs) ->
            nowMillis in startMs until endMs
        }?.first

        val upcomingSlotPair = todaySlotsWithBounds
            .filter { (_, startMs, _) -> startMs in (nowMillis + 60_000L)..dayEndMillis }
            .minByOrNull { it.second }

        val minsUntilTask = upcomingTaskPair?.let {
            ((it.second - nowMillis) / 60_000L).toInt().coerceAtLeast(1)
        }
        val minsUntilSlot = upcomingSlotPair?.let {
            ((it.second - nowMillis) / 60_000L).toInt().coerceAtLeast(1)
        }

        val trueGap = listOfNotNull(minsUntilTask, minsUntilSlot).minOrNull()

        val nextTask = upcomingTaskPair?.first
        val isHighDemand = nextTask != null && (
            nextTask.energyLevel == EnergyLevel.HIGH ||
                nextTask.isFrog ||
                nextTask.taskType == TaskType.ANALYTICAL ||
                nextTask.tags.contains("deepwork", ignoreCase = true) ||
                nextTask.contextTag.equals("deepwork", ignoreCase = true)
            )

        val activeLabel = activeSlot?.label?.takeIf { it.isNotBlank() }?.take(28)
            ?: activeScheduledTask?.title?.trim()?.take(28)

        return BoosterContext(
            minutesUntilNextTask = minsUntilTask,
            nextTaskTitle = nextTask?.title?.trim()?.take(28),
            nextTaskIsHighEnergy = isHighDemand,
            availableGapMinutes = trueGap,
            isFocusSessionActive = isFocusSessionActive,
            activeCommitmentLabel = activeLabel,
            nextProtectedSlotMinutesAway = minsUntilSlot,
            nextProtectedSlotLabel = upcomingSlotPair?.first?.label?.trim()?.take(28)
        )
    }

    /**
     * Returns remaining cooldown minutes before [type] can be logged again as a meaningful
     * real-life energy booster (0 means ready to log).
     */
    fun remainingCooldownMinutes(
        type: EnergyBoosterType,
        prefs: UserPreferences,
        stimulants: List<StimulantDoseBout>,
        naps: List<DaytimeNapBout>,
        nowMillis: Long,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): Int {
        val zdt = Instant.ofEpochMilli(nowMillis).atZone(zoneId)
        val dayStart = zdt.toLocalDate().atStartOfDay(zoneId).toInstant().toEpochMilli()
        val upperBound = nowMillis + 60_000L
        val physLogs = parsePhysiologicalLogs(prefs.quickPhysiologicalLogsJson)
            .filter { it.timestampMillis in (dayStart - 6 * 3_600_000L)..upperBound }
        val restLogs = SmartAssistantCodecs.parseRestBreakLogs(prefs.restBreakLogsJson)
            .filter { it.completedAtMillis in dayStart..upperBound }

        fun remainingSince(lastAt: Long, cooldownMins: Int): Int {
            if (lastAt <= 0L) return 0
            val elapsed = ((nowMillis - lastAt) / 60_000L).toInt().coerceAtLeast(0)
            return (cooldownMins - elapsed).coerceAtLeast(0)
        }

        return when (type) {
            EnergyBoosterType.HYDRATION -> {
                val last = maxOf(
                    prefs.lastHydrationLoggedAtMillis,
                    physLogs.filter { it.type == PhysiologicalEventType.HYDRATION }.maxOfOrNull { it.timestampMillis } ?: 0L
                )
                remainingSince(last, COOLDOWN_HYDRATION_MINUTES)
            }
            EnergyBoosterType.REST_BREAK -> {
                val last = maxOf(
                    restLogs.maxOfOrNull { it.completedAtMillis } ?: 0L,
                    physLogs.filter { it.type == PhysiologicalEventType.REST_BREAK }.maxOfOrNull { it.timestampMillis } ?: 0L
                )
                remainingSince(last, COOLDOWN_REST_BREAK_MINUTES)
            }
            EnergyBoosterType.SUNLIGHT_WALK -> {
                val last = physLogs.filter { it.type == PhysiologicalEventType.SUNLIGHT_WALK }
                    .maxOfOrNull { it.timestampMillis } ?: 0L
                remainingSince(last, COOLDOWN_SUNLIGHT_WALK_MINUTES)
            }
            EnergyBoosterType.BALANCED_SNACK -> {
                val last = physLogs.filter { it.type == PhysiologicalEventType.SNACK || it.type == PhysiologicalEventType.MEAL }
                    .maxOfOrNull { it.timestampMillis } ?: 0L
                remainingSince(last, COOLDOWN_SNACK_MINUTES)
            }
            EnergyBoosterType.MEAL_REFUEL -> {
                val last = physLogs.filter { it.type == PhysiologicalEventType.MEAL }
                    .maxOfOrNull { it.timestampMillis } ?: 0L
                remainingSince(last, COOLDOWN_MEAL_MINUTES)
            }
            EnergyBoosterType.SHORT_WORKOUT -> {
                val last = physLogs.filter { it.type == PhysiologicalEventType.WORKOUT }
                    .maxOfOrNull { it.timestampMillis } ?: 0L
                remainingSince(last, COOLDOWN_WORKOUT_MINUTES)
            }
            EnergyBoosterType.POWER_NAP -> {
                val last = maxOf(
                    naps.filter { it.startMillis >= dayStart }.maxOfOrNull { it.endMillis } ?: 0L,
                    physLogs.filter { it.type == PhysiologicalEventType.NAP && it.timestampMillis >= dayStart }
                        .maxOfOrNull { it.timestampMillis } ?: 0L
                )
                remainingSince(last, COOLDOWN_NAP_MINUTES)
            }
            EnergyBoosterType.SMART_CAFFEINE -> {
                val last = stimulants.maxOfOrNull { it.timestampMillis } ?: 0L
                remainingSince(last, COOLDOWN_CAFFEINE_MINUTES)
            }
            EnergyBoosterType.SLEEP_WIND_DOWN -> {
                val hasToday = physLogs.any { it.type == PhysiologicalEventType.WIND_DOWN && it.timestampMillis >= dayStart }
                if (hasToday) 720 else 0
            }
        }
    }

    /**
     * Returns remaining cooldown minutes for manual quick-log chips in Bio Log & Stimulants.
     */
    fun remainingCooldownMinutesForEvent(
        type: PhysiologicalEventType,
        prefs: UserPreferences,
        naps: List<DaytimeNapBout>,
        nowMillis: Long,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): Int {
        val boosterType = when (type) {
            PhysiologicalEventType.HYDRATION -> EnergyBoosterType.HYDRATION
            PhysiologicalEventType.SNACK -> EnergyBoosterType.BALANCED_SNACK
            PhysiologicalEventType.MEAL -> EnergyBoosterType.MEAL_REFUEL
            PhysiologicalEventType.SUNLIGHT_WALK -> EnergyBoosterType.SUNLIGHT_WALK
            PhysiologicalEventType.REST_BREAK -> EnergyBoosterType.REST_BREAK
            PhysiologicalEventType.NAP -> EnergyBoosterType.POWER_NAP
            PhysiologicalEventType.WORKOUT -> EnergyBoosterType.SHORT_WORKOUT
            PhysiologicalEventType.WIND_DOWN -> EnergyBoosterType.SLEEP_WIND_DOWN
        }
        return remainingCooldownMinutes(
            type = boosterType,
            prefs = prefs,
            stimulants = emptyList(),
            naps = naps,
            nowMillis = nowMillis,
            zoneId = zoneId
        )
    }

    fun buildActivePhysEventCooldowns(
        prefs: UserPreferences,
        naps: List<DaytimeNapBout>,
        nowMillis: Long,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): Map<PhysiologicalEventType, Int> {
        return PhysiologicalEventType.entries.mapNotNull { type ->
            val rem = remainingCooldownMinutesForEvent(type, prefs, naps, nowMillis, zoneId)
            if (rem > 0) type to rem else null
        }.toMap()
    }

    fun mapPhysiologicalLogToBlock(
        log: PhysiologicalEventLog,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): CognitiveBlockWindow? {
        val logZdt = Instant.ofEpochMilli(log.timestampMillis).atZone(zoneId)
        val minOfDay = logZdt.hour * 60 + logZdt.minute
        val duration = log.durationMinutes.coerceIn(5, 240)
        return when (log.type) {
            PhysiologicalEventType.MEAL -> CognitiveBlockWindow(
                startMinuteOfDay = minOfDay,
                endMinuteOfDay = (minOfDay + duration) % 1440,
                category = CognitiveBlockCategory.MEAL,
                intensity = log.intensity,
                label = "Quick Logged Meal #${log.timestampMillis}",
                explicitStartMillis = log.timestampMillis,
                explicitEndMillis = log.timestampMillis + duration * 60_000L
            )
            PhysiologicalEventType.WORKOUT -> CognitiveBlockWindow(
                startMinuteOfDay = minOfDay,
                endMinuteOfDay = (minOfDay + duration) % 1440,
                category = CognitiveBlockCategory.EXERCISE,
                intensity = log.intensity,
                label = "Quick Logged Workout #${log.timestampMillis}",
                explicitStartMillis = log.timestampMillis,
                explicitEndMillis = log.timestampMillis + duration * 60_000L
            )
            PhysiologicalEventType.SNACK -> CognitiveBlockWindow(
                startMinuteOfDay = minOfDay,
                endMinuteOfDay = (minOfDay + duration) % 1440,
                category = CognitiveBlockCategory.SNACK,
                intensity = log.intensity,
                label = "Balanced Snack #${log.timestampMillis}",
                explicitStartMillis = log.timestampMillis,
                explicitEndMillis = log.timestampMillis + duration * 60_000L
            )
            PhysiologicalEventType.HYDRATION -> CognitiveBlockWindow(
                startMinuteOfDay = minOfDay,
                endMinuteOfDay = (minOfDay + duration) % 1440,
                category = CognitiveBlockCategory.HYDRATION,
                intensity = log.intensity,
                label = "Hydration #${log.timestampMillis}",
                explicitStartMillis = log.timestampMillis,
                explicitEndMillis = log.timestampMillis + duration * 60_000L
            )
            PhysiologicalEventType.SUNLIGHT_WALK -> CognitiveBlockWindow(
                startMinuteOfDay = minOfDay,
                endMinuteOfDay = (minOfDay + duration) % 1440,
                category = CognitiveBlockCategory.SUNLIGHT_WALK,
                intensity = log.intensity,
                label = "Sunlight Walk #${log.timestampMillis}",
                explicitStartMillis = log.timestampMillis,
                explicitEndMillis = log.timestampMillis + duration * 60_000L
            )
            PhysiologicalEventType.REST_BREAK -> CognitiveBlockWindow(
                startMinuteOfDay = minOfDay,
                endMinuteOfDay = (minOfDay + duration) % 1440,
                category = CognitiveBlockCategory.REST_BREAK,
                intensity = log.intensity,
                label = "Rest Break #${log.timestampMillis}",
                explicitStartMillis = log.timestampMillis,
                explicitEndMillis = log.timestampMillis + duration * 60_000L
            )
            PhysiologicalEventType.WIND_DOWN -> CognitiveBlockWindow(
                startMinuteOfDay = minOfDay,
                endMinuteOfDay = (minOfDay + duration) % 1440,
                category = CognitiveBlockCategory.WIND_DOWN,
                intensity = log.intensity,
                label = "Sleep Wind-Down #${log.timestampMillis}",
                explicitStartMillis = log.timestampMillis,
                explicitEndMillis = log.timestampMillis + duration * 60_000L
            )
            PhysiologicalEventType.NAP -> null
        }
    }

    /**
     * Unifies quick physiological logs AND rest break logs into [CognitiveBlockWindow]s for
     * Borbély + physiological impulse evaluation. Deduplicates rest breaks that occur within
     * 2 minutes of a quick-logged REST_BREAK to prevent double counting.
     */
    fun buildBoosterCognitiveBlocks(
        prefs: UserPreferences,
        dayStartMillis: Long,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): List<CognitiveBlockWindow> {
        val windowStart = dayStartMillis - 8 * 3_600_000L
        val windowEnd = dayStartMillis + 26 * 3_600_000L

        val physLogs = parsePhysiologicalLogs(prefs.quickPhysiologicalLogsJson)
            .filter { it.timestampMillis in windowStart..windowEnd }
        val physBlocks = physLogs.mapNotNull { mapPhysiologicalLogToBlock(it, zoneId) }

        val existingRestTimestamps = physLogs
            .filter { it.type == PhysiologicalEventType.REST_BREAK }
            .map { it.timestampMillis }

        val restBreakBlocks = SmartAssistantCodecs.parseRestBreakLogs(prefs.restBreakLogsJson)
            .filter { it.completedAtMillis in windowStart..windowEnd }
            .filter { log ->
                existingRestTimestamps.none { abs(it - log.completedAtMillis) <= 2 * 60_000L }
            }
            .map { log ->
                val zdt = Instant.ofEpochMilli(log.completedAtMillis).atZone(zoneId)
                val minOfDay = zdt.hour * 60 + zdt.minute
                val duration = log.durationMinutes.coerceIn(5, 60)
                CognitiveBlockWindow(
                    startMinuteOfDay = minOfDay,
                    endMinuteOfDay = (minOfDay + duration) % 1440,
                    category = CognitiveBlockCategory.REST_BREAK,
                    intensity = 1.0,
                    label = "Rest Break ${duration}m #${log.completedAtMillis}",
                    explicitStartMillis = log.completedAtMillis,
                    explicitEndMillis = log.completedAtMillis + duration * 60_000L
                )
            }

        return physBlocks + restBreakBlocks
    }

    /**
     * Builds on-curve markers for today's completed real-life energy boosters (hydration, snacks,
     * meals, walks, workouts, rest breaks, naps, caffeine, and wind-down).
     */
    fun buildTodayGraphMarkers(
        prefs: UserPreferences,
        naps: List<DaytimeNapBout>,
        stimulants: List<StimulantDoseBout>,
        dayStartMillis: Long,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): List<EnergyGraphBoosterMarker> {
        val dayEndMillis = dayStartMillis + 24 * 3_600_000L
        val markers = mutableListOf<EnergyGraphBoosterMarker>()

        val physLogs = parsePhysiologicalLogs(prefs.quickPhysiologicalLogsJson)
            .filter { it.timestampMillis in dayStartMillis..dayEndMillis }

        physLogs.forEach { log ->
            val (emoji, label, boost) = when (log.type) {
                PhysiologicalEventType.HYDRATION -> Triple("💧", "Hydrated", "+6% alertness")
                PhysiologicalEventType.SNACK -> Triple("🥜", "Balanced Snack", "+8% steady fuel")
                PhysiologicalEventType.MEAL -> Triple("🍽️", "Meal Logged", "Digestion curve")
                PhysiologicalEventType.SUNLIGHT_WALK -> Triple("☀️", "Sunlight Walk", "+9% boost")
                PhysiologicalEventType.WORKOUT -> Triple("🏃", "Workout", "+12% post-workout")
                PhysiologicalEventType.REST_BREAK -> Triple("🌿", "${log.durationMinutes.coerceAtLeast(5)}m Rest", "+10% recovery")
                PhysiologicalEventType.NAP -> Triple("💤", "${log.durationMinutes.coerceAtLeast(10)}m Nap", "Sleep pressure cleared")
                PhysiologicalEventType.WIND_DOWN -> Triple("🌙", "Wind-Down", "Sleep protection")
            }
            markers.add(
                EnergyGraphBoosterMarker(
                    id = "phys_${log.type.name}_${log.timestampMillis}",
                    timestampMillis = log.timestampMillis,
                    emoji = emoji,
                    label = label,
                    boostSummary = boost
                )
            )
        }

        // Add rest breaks logged via Rest Check-In / Break Timer (deduplicated against physLogs)
        SmartAssistantCodecs.parseRestBreakLogs(prefs.restBreakLogsJson)
            .filter { it.completedAtMillis in dayStartMillis..dayEndMillis }
            .forEach { rest ->
                val alreadyMapped = markers.any {
                    it.emoji == "🌿" && abs(it.timestampMillis - rest.completedAtMillis) <= 2 * 60_000L
                }
                if (!alreadyMapped) {
                    markers.add(
                        EnergyGraphBoosterMarker(
                            id = "rest_${rest.completedAtMillis}",
                            timestampMillis = rest.completedAtMillis,
                            emoji = "🌿",
                            label = "${rest.durationMinutes}m Rest",
                            boostSummary = "+10% recovery"
                        )
                    )
                }
            }

        // Add daytime naps not already represented via quickPhysLogs
        naps.filter { it.startMillis in dayStartMillis..dayEndMillis }.forEach { nap ->
            val alreadyMapped = markers.any {
                it.emoji == "💤" && abs(it.timestampMillis - nap.startMillis) <= 5 * 60_000L
            }
            if (!alreadyMapped) {
                markers.add(
                    EnergyGraphBoosterMarker(
                        id = "nap_${nap.startMillis}",
                        timestampMillis = nap.startMillis,
                        emoji = "💤",
                        label = "${nap.durationMinutes.coerceAtLeast(10)}m Nap",
                        boostSummary = "Sleep pressure cleared"
                    )
                )
            }
        }

        // Add caffeine / stimulant doses
        stimulants.filter { it.timestampMillis in dayStartMillis..dayEndMillis }.forEach { dose ->
            val label = when (dose.type) {
                StimulantType.CAFFEINE -> "Coffee"
                StimulantType.GREEN_TEA_L_THEANINE -> "Green Tea"
                StimulantType.PRESCRIPTION_STIMULANT_IR -> "Rx IR"
                StimulantType.PRESCRIPTION_STIMULANT_XR -> "Rx XR"
            }
            markers.add(
                EnergyGraphBoosterMarker(
                    id = "stim_${dose.type.name}_${dose.timestampMillis}",
                    timestampMillis = dose.timestampMillis,
                    emoji = if (dose.type == StimulantType.GREEN_TEA_L_THEANINE) "🍵" else "☕",
                    label = label,
                    boostSummary = "+${dose.doseMg.toInt()}mg caffeine"
                )
            )
        }

        return markers
            .sortedBy { it.timestampMillis }
            .fold(mutableListOf()) { acc, marker ->
                // Keep markers readable by avoiding overlapping identical-emoji spikes within 10 minutes
                val duplicate = acc.lastOrNull()?.let {
                    it.emoji == marker.emoji && abs(it.timestampMillis - marker.timestampMillis) < 10 * 60_000L
                } ?: false
                if (!duplicate) acc.add(marker)
                acc
            }
    }

    /**
     * Produces the top contextual energy-boosting recommendations right now across all 4 categories:
     * 1. Power nap & sleep wind-down
     * 2. Meals, snacks & hydration
     * 3. Rest breaks, walks & sunlight
     * 4. Short workouts & safe caffeine timing (strictly BEFORE sleep cutoff!)
     *
     * Integrates sleep-cycle bedtime safety (fixing late-night wrap-around), upcoming schedule gap
     * & high-energy block priming, sleep debt / post-wake adenosine / caffeine crash / focus load,
     * real simulated circadian curve lift, and bounded EWMA user affinity learning.
     */
    fun recommendBoosters(
        prefs: UserPreferences,
        snapshot: CircadianSnapshot,
        burnoutRiskState: BurnoutRiskState,
        stimulants: List<StimulantDoseBout>,
        naps: List<DaytimeNapBout>,
        nowMillis: Long,
        zoneId: ZoneId = ZoneId.systemDefault(),
        maxResults: Int = 3,
        context: BoosterContext = BoosterContext()
    ): List<EnergyBoosterRecommendation> {
        val zdt = Instant.ofEpochMilli(nowMillis).atZone(zoneId)
        val minuteOfDay = zdt.hour * 60 + zdt.minute
        val sleepHour = prefs.sleepHour.coerceIn(0, 23)
        val wakeUpHour = prefs.wakeUpHour.coerceIn(0, 23)
        val dayStart = zdt.toLocalDate().atStartOfDay(zoneId).toInstant().toEpochMilli()

        val loggedWakeMinuteToday = context.wakeTimeMillis?.let { wt ->
            if (wt in dayStart..nowMillis) {
                val wzdt = Instant.ofEpochMilli(wt).atZone(zoneId)
                wzdt.hour * 60 + wzdt.minute
            } else {
                null
            }
        }
        val bedtimeTiming = computeBedtimeTiming(
            minuteOfDay = minuteOfDay,
            wakeUpHour = wakeUpHour,
            sleepHour = sleepHour,
            loggedWakeMinuteOfDayToday = loggedWakeMinuteToday
        )
        val minutesUntilBedtime = bedtimeTiming.minutesUntilBedtime
        val isPastBedtime = bedtimeTiming.isPastBedtime
        val isNearBedtime = bedtimeTiming.isNearBedtime ||
            snapshot.phase == EnergyPhase.WIND_DOWN ||
            snapshot.phase == EnergyPhase.TROUGH

        val isDaylightHours = zdt.hour in 7..17 && !isPastBedtime
        val safeCaffeineCutoffMin = computeLatestSafeStimulantCutoffMinute(sleepHour)
        val isBeforeSafeCaffeineCutoff = !isPastBedtime &&
            minutesUntilBedtime >= 390 &&
            (sleepHour <= wakeUpHour || minuteOfDay < safeCaffeineCutoffMin)

        val upperBound = nowMillis + 60_000L
        val physLogs = parsePhysiologicalLogs(prefs.quickPhysiologicalLogsJson)
            .filter { it.timestampMillis in (dayStart - 2 * 3_600_000L)..upperBound }
        val restLogs = SmartAssistantCodecs.parseRestBreakLogs(prefs.restBreakLogsJson)
            .filter { it.completedAtMillis in dayStart..upperBound }

        val lastHydrationAt = maxOf(
            prefs.lastHydrationLoggedAtMillis,
            physLogs.filter { it.type == PhysiologicalEventType.HYDRATION }.maxOfOrNull { it.timestampMillis } ?: 0L
        )
        val minutesSinceHydration = if (lastHydrationAt > 0L) ((nowMillis - lastHydrationAt) / 60_000L).toInt().coerceAtLeast(0) else 180

        val epochDay = zdt.toLocalDate().toEpochDay()
        val todayCheckInRecords = SmartAssistantCodecs.parseDailyCheckInState(prefs.dailyCheckInStateJson, epochDay)
        val skippedCheckIns = context.skippedCheckInTypesToday + todayCheckInRecords.values
            .filter { it.status == CheckInDailyStatus.SKIPPED }
            .map { it.type }

        val lastMealCheckInAt = todayCheckInRecords.values
            .filter {
                it.status == CheckInDailyStatus.LOGGED &&
                    it.type in setOf(CheckInLogType.BREAKFAST, CheckInLogType.LUNCH, CheckInLogType.DINNER) &&
                    it.loggedAtMillis != null &&
                    it.loggedAtMillis <= upperBound
            }
            .maxOfOrNull { it.loggedAtMillis ?: 0L } ?: 0L
        val lastMealPhysAt = physLogs
            .filter { it.type == PhysiologicalEventType.MEAL }
            .maxOfOrNull { it.timestampMillis } ?: 0L
        val lastMealAt = maxOf(lastMealPhysAt, lastMealCheckInAt)
        val computedMinutesSinceMeal = if (lastMealAt > 0L) {
            ((nowMillis - lastMealAt) / 60_000L).toInt().coerceAtLeast(0)
        } else {
            null
        }
        val minutesSinceLastMeal = context.minutesSinceLastMeal ?: computedMinutesSinceMeal
        val isRecentPostMealWindow = minutesSinceLastMeal != null && minutesSinceLastMeal in 0..120
        val isPostMealWalkSweetSpot = minutesSinceLastMeal != null && minutesSinceLastMeal in 10..95

        val lastSnackCheckInAt = todayCheckInRecords[CheckInLogType.SNACKS]
            ?.takeIf { it.status == CheckInDailyStatus.LOGGED && it.loggedAtMillis != null && it.loggedAtMillis <= upperBound }
            ?.loggedAtMillis ?: 0L
        val lastFuelAt = maxOf(
            lastMealAt,
            lastSnackCheckInAt,
            physLogs.filter { it.type == PhysiologicalEventType.SNACK }.maxOfOrNull { it.timestampMillis } ?: 0L
        )
        val minutesSinceFuel = if (lastFuelAt > 0L) ((nowMillis - lastFuelAt) / 60_000L).toInt().coerceAtLeast(0) else 240

        val lastWalkAt = physLogs
            .filter { it.type == PhysiologicalEventType.SUNLIGHT_WALK }
            .maxOfOrNull { it.timestampMillis } ?: 0L
        val minutesSinceWalk = if (lastWalkAt > 0L) ((nowMillis - lastWalkAt) / 60_000L).toInt().coerceAtLeast(0) else 240

        val lastWorkoutAt = maxOf(
            physLogs.filter { it.type == PhysiologicalEventType.WORKOUT }.maxOfOrNull { it.timestampMillis } ?: 0L,
            todayCheckInRecords[CheckInLogType.WORKOUT]
                ?.takeIf { it.status == CheckInDailyStatus.LOGGED && it.loggedAtMillis != null && it.loggedAtMillis <= upperBound }
                ?.loggedAtMillis ?: 0L
        )
        val minutesSinceWorkout = if (lastWorkoutAt > 0L) ((nowMillis - lastWorkoutAt) / 60_000L).toInt().coerceAtLeast(0) else 360

        val lastRestAt = maxOf(
            restLogs.maxOfOrNull { it.completedAtMillis } ?: 0L,
            physLogs.filter { it.type == PhysiologicalEventType.REST_BREAK }.maxOfOrNull { it.timestampMillis } ?: 0L
        )
        val minutesSinceRest = if (lastRestAt > 0L) ((nowMillis - lastRestAt) / 60_000L).toInt().coerceAtLeast(0) else 120

        val hasNappedToday = naps.any { it.startMillis >= dayStart } ||
            physLogs.any { it.type == PhysiologicalEventType.NAP && it.timestampMillis >= dayStart } ||
            todayCheckInRecords[CheckInLogType.NAP]?.status == CheckInDailyStatus.LOGGED
        val lastCaffeineAt = stimulants.maxOfOrNull { it.timestampMillis } ?: 0L
        val minutesSinceCaffeine = if (lastCaffeineAt > 0L) ((nowMillis - lastCaffeineAt) / 60_000L).toInt().coerceAtLeast(0) else 360
        val totalTodayCaffeineMg = stimulants.filter { it.timestampMillis >= dayStart }.sumOf { it.doseMg }
        val hasWindDownToday = physLogs.any { it.type == PhysiologicalEventType.WIND_DOWN && it.timestampMillis >= dayStart }

        val hydrationTarget = context.hydrationTargetCount.coerceIn(4, 12)
        val todayHydrationCount = context.todayHydrationCount ?: if (prefs.todayHydrationEpochDay == epochDay) {
            prefs.todayHydrationCount
        } else {
            physLogs.count { it.type == PhysiologicalEventType.HYDRATION && it.timestampMillis >= dayStart }
        }
        val hoursAwakeSoFar = ((minuteOfDay - wakeUpHour * 60).coerceAtLeast(0) / 60.0)
        val expectedHydrationByNow = (hoursAwakeSoFar / 2.2).toInt().coerceIn(1, hydrationTarget)
        val hydrationDeficitGlasses = (expectedHydrationByNow - todayHydrationCount).coerceAtLeast(0)
        val isBehindHydrationPace = hydrationDeficitGlasses >= 2

        // Context signals: schedule gap (tasks + protected slots), active focus, sleep debt,
        // post-wake adenosine rule, caffeine crash, focus load, and forward curve trajectory
        val availableGap = context.availableGapMinutes
        val minsUntilNextTask = context.minutesUntilNextTask
        val minsUntilNextSlot = context.nextProtectedSlotMinutesAway
        val nextCommitmentLabel = when {
            minsUntilNextSlot != null && (minsUntilNextTask == null || minsUntilNextSlot <= minsUntilNextTask) ->
                context.nextProtectedSlotLabel?.takeIf { it.isNotBlank() } ?: "Protected block"
            else -> context.nextTaskTitle?.takeIf { it.isNotBlank() }
        }
        val isFocusActive = context.isFocusSessionActive
        val isPreHighEnergyWindow = !isFocusActive &&
            context.nextTaskIsHighEnergy &&
            minsUntilNextTask != null &&
            minsUntilNextTask in 8..45
        val shortNextTitle = context.nextTaskTitle?.takeIf { it.isNotBlank() }

        val energyDeltaNext60m = context.energyDeltaNext60m
        val upcomingDipInMinutes = context.upcomingDipInMinutes
        val isApproachingDip = !isPastBedtime && !isNearBedtime &&
            (upcomingDipInMinutes != null || (energyDeltaNext60m != null && energyDeltaNext60m <= -8))
        val isRisingIntoPeak = !isPastBedtime && !isNearBedtime &&
            energyDeltaNext60m != null && energyDeltaNext60m >= 6 && snapshot.usableEnergy >= 60

        val sleepDeficitMinutes = max(0, 450 - (context.lastSleepDurationMinutes ?: 480))
        val rollingSleepDeficit = context.rollingAverageSleepMinutes?.let { it < 420.0 } == true
        val hasSleepDebt = sleepDeficitMinutes >= 60 || rollingSleepDeficit

        val minutesSinceWake = context.wakeTimeMillis?.let { wt ->
            if (wt <= nowMillis) ((nowMillis - wt) / 60_000L).toInt() else null
        }
        val isPostWakeAdenosineWindow = minutesSinceWake != null && minutesSinceWake in 0..74

        val isCaffeineCrash = context.isCaffeineCrashWindow ||
            snapshot.phase == EnergyPhase.CRASH ||
            context.activePlasmaCaffeineMg >= 120.0

        val effectiveFocusMinutes = max(context.continuousFocusMinutes, burnoutRiskState.unbrokenLoadMinutes)
        val hasFocusFatigue = effectiveFocusMinutes >= 60

        val affinityMap = parseBoosterAffinity(prefs.boosterAffinityJson)
        fun isSkippedRecently(type: EnergyBoosterType): Boolean {
            if (type == EnergyBoosterType.SLEEP_WIND_DOWN) return false
            val skippedAt = affinityMap[type]?.lastSkippedAtMillis ?: 0L
            return skippedAt > 0L && (nowMillis - skippedAt) < BOOSTER_SKIP_SUPPRESSION_MILLIS
        }

        val usable = snapshot.usableEnergy
        val sleepPressure = snapshot.homeostaticPressureS
        val candidates = mutableListOf<EnergyBoosterRecommendation>()

        // 1. Sleep Wind-Down (when past bedtime, bedtime <= 90m, or phase is WIND_DOWN / TROUGH)
        if (isNearBedtime && !hasWindDownToday) {
            val score = when {
                isPastBedtime -> 104.0
                minutesUntilBedtime <= 60 -> 98.0
                else -> 86.0
            }
            val whyTag = if (isPastBedtime) "Past bedtime" else "Bedtime in ${minutesUntilBedtime}m"
            val reasonText = if (isPastBedtime) {
                "Past your target bedtime — dim screens and prioritize tonight's recovery sleep"
            } else {
                "Dim screens & wind down now to protect tonight's deep sleep"
            }
            candidates.add(
                EnergyBoosterRecommendation(
                    id = "booster_wind_down",
                    type = EnergyBoosterType.SLEEP_WIND_DOWN,
                    title = "Sleep Wind-Down",
                    emoji = EnergyBoosterType.SLEEP_WIND_DOWN.emoji,
                    durationMinutes = 20,
                    predictedBoostPoints = 14,
                    boostBadgeLabel = "Sleep protection",
                    reason = reasonText,
                    priorityScore = score,
                    supportsTimer = false,
                    whyNowTag = whyTag,
                    fitsCurrentGap = true
                )
            )
        }

        // 2. Power Nap (afternoon dip, sleep debt, or high sleep pressure; safe >= 6h before bedtime; fits gap; not mid-focus)
        val napFitsGap = !isFocusActive && (availableGap == null || availableGap >= 20)
        val napSkippedInCheckIn = CheckInLogType.NAP in skippedCheckIns
        if (
            !isPastBedtime &&
            !hasNappedToday &&
            !napSkippedInCheckIn &&
            !isNearBedtime &&
            napFitsGap &&
            minutesUntilBedtime >= 360 &&
            !isSkippedRecently(EnergyBoosterType.POWER_NAP) &&
            (usable <= 64 || sleepPressure >= 0.48 || snapshot.phase == EnergyPhase.DIP || hasSleepDebt || isApproachingDip)
        ) {
            val isPrimeNapWindow = zdt.hour in 12..16
            val sleepDebtBonus = if (hasSleepDebt) 14.0 else 0.0
            val dipAheadBonus = if (isApproachingDip) 10.0 else 0.0
            val risingPeakPenalty = if (isRisingIntoPeak) -14.0 else 0.0
            val score = (if (isPrimeNapWindow) 78.0 else 58.0) +
                (if (usable < 50) 14.0 else 4.0) +
                (if (sleepPressure >= 0.55) 10.0 else 0.0) +
                sleepDebtBonus + dipAheadBonus + risingPeakPenalty
            val whyTag = when {
                hasSleepDebt -> "Offsets sleep debt"
                upcomingDipInMinutes != null -> "Pre-empts dip in ${upcomingDipInMinutes}m"
                availableGap != null && nextCommitmentLabel != null -> "Fits ${availableGap}m gap before '$nextCommitmentLabel'"
                snapshot.phase == EnergyPhase.DIP -> "Afternoon dip reset"
                else -> "Clears sleep pressure"
            }
            candidates.add(
                EnergyBoosterRecommendation(
                    id = "booster_power_nap",
                    type = EnergyBoosterType.POWER_NAP,
                    title = "20m Power Nap",
                    emoji = EnergyBoosterType.POWER_NAP.emoji,
                    durationMinutes = 20,
                    predictedBoostPoints = 14,
                    boostBadgeLabel = "+14% energy",
                    reason = if (hasSleepDebt) {
                        "Repays short sleep and clears adenosine without deep-sleep grogginess"
                    } else if (upcomingDipInMinutes != null) {
                        "Energy dips in ~${upcomingDipInMinutes}m — a 20m nap clears pressure ahead of the trough"
                    } else {
                        "Clears adenosine sleep pressure without sleep inertia"
                    },
                    priorityScore = score,
                    supportsTimer = true,
                    whyNowTag = whyTag,
                    fitsCurrentGap = true
                )
            )
        }

        // 3. Rest / NSDR Break (high burnout, sustained focus, caffeine crash, sleep debt, or low energy)
        if (minutesSinceRest >= COOLDOWN_REST_BREAK_MINUTES && !isSkippedRecently(EnergyBoosterType.REST_BREAK)) {
            val desiredRestMins = when {
                isFocusActive -> 5
                burnoutRiskState.riskLevel == BurnoutRiskLevel.HIGH -> 15
                else -> 10
            }
            val adaptedRestMins = if (availableGap != null && availableGap in 5 until desiredRestMins) {
                availableGap.coerceIn(5, 10)
            } else {
                desiredRestMins
            }
            val restFitsGap = availableGap == null || availableGap >= adaptedRestMins
            val burnoutBonus = when (burnoutRiskState.riskLevel) {
                BurnoutRiskLevel.HIGH -> 32.0
                BurnoutRiskLevel.APPROACHING -> 22.0
                BurnoutRiskLevel.CALM -> 0.0
            }
            val focusBonus = when {
                effectiveFocusMinutes >= 90 -> 18.0
                effectiveFocusMinutes >= 60 -> 10.0
                else -> 0.0
            }
            val activeFocusPenalty = if (isFocusActive && burnoutRiskState.riskLevel != BurnoutRiskLevel.HIGH) -16.0 else 0.0
            val crashBonus = if (isCaffeineCrash) 12.0 else 0.0
            val dipAheadBonus = if (isApproachingDip) 8.0 else 0.0
            val sleepDebtBonus = if (hasSleepDebt && !isPastBedtime) 10.0 else 0.0
            val primeBonus = if (isPreHighEnergyWindow && restFitsGap && !isPastBedtime) 9.0 else 0.0
            val gapPenalty = if (!restFitsGap) -24.0 else 0.0
            val pastBedtimeCap = if (isPastBedtime) -25.0 else 0.0
            val energyBonus = when {
                usable < 45 -> 18.0
                usable < 65 -> 10.0
                else -> 2.0
            }
            val estGain = if (adaptedRestMins >= 15) 11 else if (adaptedRestMins >= 10) 9 else 6
            val whyTag = when {
                isPastBedtime -> "Gentle calm-down"
                isFocusActive -> "Micro-reset after current block"
                burnoutRiskState.isElevated -> "High cognitive strain"
                isCaffeineCrash -> "Clears caffeine crash"
                upcomingDipInMinutes != null -> "Buffers dip in ${upcomingDipInMinutes}m"
                hasFocusFatigue -> "${effectiveFocusMinutes}m focus streak"
                isPreHighEnergyWindow && shortNextTitle != null -> "Primes '$shortNextTitle' in ${minsUntilNextTask}m"
                hasSleepDebt -> "NSDR sleep recovery"
                else -> "Quick nervous-system reset"
            }
            candidates.add(
                EnergyBoosterRecommendation(
                    id = "booster_rest_break",
                    type = EnergyBoosterType.REST_BREAK,
                    title = "${adaptedRestMins}m Rest / NSDR",
                    emoji = EnergyBoosterType.REST_BREAK.emoji,
                    durationMinutes = adaptedRestMins,
                    predictedBoostPoints = estGain,
                    boostBadgeLabel = "+${estGain}% energy",
                    reason = when {
                        isFocusActive -> "Brief eyes-off-screen decompression once you hit a natural stopping point"
                        isCaffeineCrash -> "Calms jittery crash fatigue and restores steady baseline focus"
                        burnoutRiskState.isElevated || hasFocusFatigue -> "Discharges sustained focus strain and restores mental stamina"
                        upcomingDipInMinutes != null -> "Pre-empts the upcoming energy dip in ~${upcomingDipInMinutes}m"
                        else -> "Short eyes-closed reset to rebound executive clarity"
                    },
                    priorityScore = 54.0 + burnoutBonus + energyBonus + focusBonus + crashBonus + dipAheadBonus +
                        sleepDebtBonus + primeBonus + gapPenalty + pastBedtimeCap + activeFocusPenalty,
                    supportsTimer = true,
                    whyNowTag = whyTag,
                    fitsCurrentGap = restFitsGap
                )
            )
        }

        // 4. Sunlight Walk (daylight hours, great for post-meal digestion, morning light anchor, caffeine crash, dip ahead, or focus streak)
        val walkFitsGap = !isFocusActive && (availableGap == null || availableGap >= 12)
        if (
            isDaylightHours &&
            !isNearBedtime &&
            walkFitsGap &&
            minutesSinceWalk >= COOLDOWN_SUNLIGHT_WALK_MINUTES &&
            !isSkippedRecently(EnergyBoosterType.SUNLIGHT_WALK)
        ) {
            val dipBonus = if (snapshot.phase == EnergyPhase.DIP || usable < 65) 18.0 else 6.0
            val dipAheadBonus = if (isApproachingDip) 11.0 else 0.0
            val postMealBonus = if (isPostMealWalkSweetSpot) 15.0 else 0.0
            val wakeBonus = if (isPostWakeAdenosineWindow) 14.0 else 0.0
            val crashBonus = if (isCaffeineCrash) 10.0 else 0.0
            val focusBonus = if (hasFocusFatigue) 10.0 else 0.0
            val primeBonus = if (isPreHighEnergyWindow) 12.0 else 0.0
            val whyTag = when {
                isPostMealWalkSweetSpot -> "Post-meal digestion walk"
                isPostWakeAdenosineWindow -> "Morning light anchor"
                isCaffeineCrash -> "Clears caffeine crash"
                upcomingDipInMinutes != null -> "Beats dip in ${upcomingDipInMinutes}m"
                isPreHighEnergyWindow && shortNextTitle != null -> "Primes '$shortNextTitle' in ${minsUntilNextTask}m"
                hasFocusFatigue -> "Breaks ${effectiveFocusMinutes}m screen streak"
                snapshot.phase == EnergyPhase.DIP -> "Beats afternoon dip"
                else -> "Daylight alertness boost"
            }
            candidates.add(
                EnergyBoosterRecommendation(
                    id = "booster_sunlight_walk",
                    type = EnergyBoosterType.SUNLIGHT_WALK,
                    title = "12m Sunlight Walk",
                    emoji = EnergyBoosterType.SUNLIGHT_WALK.emoji,
                    durationMinutes = 12,
                    predictedBoostPoints = 9,
                    boostBadgeLabel = "+9% energy",
                    reason = when {
                        isPostMealWalkSweetSpot -> "Light movement after your meal smooths blood sugar and cuts post-meal sluggishness"
                        isPostWakeAdenosineWindow -> "Morning outdoor light anchors your circadian clock and clears waking grogginess"
                        upcomingDipInMinutes != null -> "Outdoor light + steps ahead of your ${upcomingDipInMinutes}m dip keep focus steady"
                        else -> "Outdoor light + gentle steps reset alertness naturally"
                    },
                    priorityScore = 62.0 + dipBonus + dipAheadBonus + postMealBonus + wakeBonus + crashBonus + focusBonus + primeBonus,
                    supportsTimer = false,
                    whyNowTag = whyTag,
                    fitsCurrentGap = true
                )
            )
        }

        // 5. Balanced Snack / Meal Refuel (suppressed right after a logged meal, fits gap, not mid-focus)
        val isMealWindow = zdt.hour in listOf(7, 8, 9, 12, 13, 14, 18, 19) && minutesSinceFuel >= 210
        val fuelDuration = if (isMealWindow) 15 else 10
        val fuelFitsGap = !isFocusActive && (availableGap == null || availableGap >= fuelDuration)
        val snackSkippedInCheckIn = CheckInLogType.SNACKS in skippedCheckIns && !isMealWindow
        if (
            !isPastBedtime &&
            !isNearBedtime &&
            !isRecentPostMealWindow &&
            !snackSkippedInCheckIn &&
            fuelFitsGap &&
            minutesSinceFuel >= 150 &&
            !isSkippedRecently(EnergyBoosterType.BALANCED_SNACK)
        ) {
            val primeBonus = if (isPreHighEnergyWindow) 6.0 else 0.0
            val dipAheadBonus = if (isApproachingDip) 7.0 else 0.0
            val whyTag = when {
                upcomingDipInMinutes != null -> "Steadies dip in ${upcomingDipInMinutes}m"
                isPreHighEnergyWindow && shortNextTitle != null -> "Fuels '$shortNextTitle'"
                minutesSinceFuel >= 240 -> "${minutesSinceFuel / 60}h since last fuel"
                else -> "Steadies blood sugar"
            }
            if (isMealWindow) {
                candidates.add(
                    EnergyBoosterRecommendation(
                        id = "booster_balanced_snack",
                        type = EnergyBoosterType.BALANCED_SNACK,
                        title = "Protein + Fruit Refuel",
                        emoji = EnergyBoosterType.BALANCED_SNACK.emoji,
                        durationMinutes = 15,
                        predictedBoostPoints = 8,
                        boostBadgeLabel = "+8% steady",
                        reason = "Balanced fuel prevents blood-sugar crashes and brain fog",
                        priorityScore = 68.0 + (if (usable < 60) 10.0 else 0.0) + primeBonus + dipAheadBonus,
                        supportsTimer = false,
                        whyNowTag = whyTag,
                        fitsCurrentGap = true
                    )
                )
            } else {
                candidates.add(
                    EnergyBoosterRecommendation(
                        id = "booster_balanced_snack",
                        type = EnergyBoosterType.BALANCED_SNACK,
                        title = "Balanced Snack",
                        emoji = EnergyBoosterType.BALANCED_SNACK.emoji,
                        durationMinutes = 10,
                        predictedBoostPoints = 8,
                        boostBadgeLabel = "+8% energy",
                        reason = "Light protein + complex carbs steady afternoon focus",
                        priorityScore = 64.0 + (if (usable < 60) 12.0 else 0.0) + primeBonus + dipAheadBonus,
                        supportsTimer = false,
                        whyNowTag = whyTag,
                        fitsCurrentGap = true
                    )
                )
            }
        }

        // 6. Hydration (quickest micro-booster; ideal mid-focus, when behind daily water pace, or tight gap)
        val hydrationFitsGap = availableGap == null || availableGap >= 3
        val minHydrationInterval = if (isFocusActive || isBehindHydrationPace) 45 else 75
        if (
            minutesSinceHydration >= minHydrationInterval &&
            (!isPastBedtime || minutesSinceHydration >= 150) &&
            !isSkippedRecently(EnergyBoosterType.HYDRATION)
        ) {
            val gapBonus = when {
                minutesSinceHydration >= 180 -> 22.0
                minutesSinceHydration >= 120 -> 14.0
                else -> 6.0
            }
            val hydrationPaceBonus = when {
                isPastBedtime || isNearBedtime -> 0.0
                hydrationDeficitGlasses >= 3 -> 16.0
                isBehindHydrationPace -> 11.0
                else -> 0.0
            }
            val activeFocusBonus = if (isFocusActive) 18.0 else 0.0
            val postMealHydrationBonus = if (isRecentPostMealWindow && !isNearBedtime && !isPastBedtime) 6.0 else 0.0
            val crashBonus = if (isCaffeineCrash) 14.0 else 0.0
            val wakeBonus = if (isPostWakeAdenosineWindow) 10.0 else 0.0
            val sleepDebtBonus = if (hasSleepDebt && !isPastBedtime && !isNearBedtime) 6.0 else 0.0
            val primeBonus = if (isPreHighEnergyWindow && !isPastBedtime) 10.0 else 0.0
            val tightGapBonus = if (availableGap != null && availableGap in 3..14 && !isPastBedtime) 12.0 else 0.0
            val risingPeakBonus = if (isRisingIntoPeak) 8.0 else 0.0
            val pastBedtimePenalty = when {
                isPastBedtime -> -28.0
                isNearBedtime -> -18.0
                else -> 0.0
            }
            val whyTag = when {
                isPastBedtime || isNearBedtime -> "Light sip before sleep"
                isFocusActive -> "Zero-disruption focus sip"
                isCaffeineCrash -> "Flushes caffeine crash"
                isBehindHydrationPace -> "$todayHydrationCount/$hydrationTarget glasses today"
                isPreHighEnergyWindow && shortNextTitle != null -> "Quick prime before '$shortNextTitle'"
                availableGap != null && availableGap < 15 && nextCommitmentLabel != null ->
                    "Fits ${availableGap}m before '$nextCommitmentLabel'"
                availableGap != null && availableGap < 15 -> "Fits your ${availableGap}m gap"
                isRisingIntoPeak -> "Ride your rising peak"
                isPostWakeAdenosineWindow -> "Morning rehydration"
                minutesSinceHydration >= 180 -> "${minutesSinceHydration / 60}h hydration gap"
                else -> "Fastest 5m lift"
            }
            candidates.add(
                EnergyBoosterRecommendation(
                    id = "booster_hydration",
                    type = EnergyBoosterType.HYDRATION,
                    title = "Drink Water",
                    emoji = EnergyBoosterType.HYDRATION.emoji,
                    durationMinutes = 5,
                    predictedBoostPoints = 6,
                    boostBadgeLabel = "+6% energy",
                    reason = when {
                        isFocusActive -> "Stay in flow — a quick glass of water restores alertness without breaking focus"
                        isCaffeineCrash -> "Rehydrates after caffeine diuresis and lifts foggy crash fatigue"
                        isBehindHydrationPace -> "At $todayHydrationCount of $hydrationTarget glasses — rehydrating restores cognitive speed fast"
                        isRisingIntoPeak -> "Energy is climbing naturally — stay hydrated to extend your peak window"
                        else -> "Even mild dehydration drops focus speed & alertness"
                    },
                    priorityScore = 58.0 + gapBonus + hydrationPaceBonus + activeFocusBonus + postMealHydrationBonus +
                        (if (usable < 65) 6.0 else 0.0) + crashBonus + wakeBonus + sleepDebtBonus +
                        primeBonus + tightGapBonus + risingPeakBonus + pastBedtimePenalty,
                    supportsTimer = false,
                    whyNowTag = whyTag,
                    fitsCurrentGap = hydrationFitsGap
                )
            )
        }

        // 7. Short Movement Burst / Workout (not near/past bedtime, fits gap, not mid-focus, not right after a meal)
        val workoutFitsGap = !isFocusActive && (availableGap == null || availableGap >= 15)
        val workoutSkippedInCheckIn = CheckInLogType.WORKOUT in skippedCheckIns
        if (
            !isPastBedtime &&
            !isNearBedtime &&
            !workoutSkippedInCheckIn &&
            minutesUntilBedtime >= 180 &&
            workoutFitsGap &&
            minutesSinceWorkout >= 240 &&
            burnoutRiskState.riskLevel != BurnoutRiskLevel.HIGH &&
            !isSkippedRecently(EnergyBoosterType.SHORT_WORKOUT)
        ) {
            val primeBonus = if (isPreHighEnergyWindow) 8.0 else 0.0
            val postMealPenalty = if (minutesSinceLastMeal != null && minutesSinceLastMeal in 0..75) -16.0 else 0.0
            val dipAheadBonus = if (isApproachingDip && postMealPenalty == 0.0) 8.0 else 0.0
            val whyTag = when {
                postMealPenalty < 0.0 -> "Light stretch after meal"
                upcomingDipInMinutes != null -> "Outruns dip in ${upcomingDipInMinutes}m"
                isPreHighEnergyWindow && shortNextTitle != null -> "Energizes '$shortNextTitle'"
                else -> "Dopamine & BDNF boost"
            }
            candidates.add(
                EnergyBoosterRecommendation(
                    id = "booster_short_workout",
                    type = EnergyBoosterType.SHORT_WORKOUT,
                    title = "15m Movement Burst",
                    emoji = EnergyBoosterType.SHORT_WORKOUT.emoji,
                    durationMinutes = 15,
                    predictedBoostPoints = 11,
                    boostBadgeLabel = "+11% after",
                    reason = "Triggers dopamine & BDNF surge for your next focus block",
                    priorityScore = 56.0 + (if (usable in 40..72) 12.0 else 0.0) + primeBonus + dipAheadBonus + postMealPenalty,
                    supportsTimer = false,
                    whyNowTag = whyTag,
                    fitsCurrentGap = true
                )
            )
        }

        // 8. Smart Caffeine (STRICTLY before safe sleep cutoff, after 75m wake adenosine window, not in crash, not skipped today)
        val caffeineSkippedInCheckIn = CheckInLogType.CAFFEINE in skippedCheckIns
        if (
            isBeforeSafeCaffeineCutoff &&
            !isPostWakeAdenosineWindow &&
            !isCaffeineCrash &&
            !caffeineSkippedInCheckIn &&
            totalTodayCaffeineMg < 250.0 &&
            minutesSinceCaffeine >= COOLDOWN_CAFFEINE_MINUTES &&
            usable <= 68 &&
            !isSkippedRecently(EnergyBoosterType.SMART_CAFFEINE)
        ) {
            val cutoffFormatted = String.format(
                java.util.Locale.US,
                "%02d:%02d",
                safeCaffeineCutoffMin / 60,
                safeCaffeineCutoffMin % 60
            )
            val sleepDebtCaution = if (hasSleepDebt) -8.0 else 0.0
            val risingPeakPenalty = if (isRisingIntoPeak) -14.0 else 0.0
            val dipAheadBonus = if (isApproachingDip) 9.0 else 0.0
            val primeBonus = if (isPreHighEnergyWindow) 8.0 else 0.0
            val whyTag = when {
                upcomingDipInMinutes != null -> "Counters dip in ${upcomingDipInMinutes}m"
                isPreHighEnergyWindow && shortNextTitle != null -> "Primes '$shortNextTitle' before $cutoffFormatted"
                else -> "Safe before $cutoffFormatted cutoff"
            }
            val reasonText = if (hasSleepDebt) {
                "Safe before $cutoffFormatted cutoff — keep dose light while catching up on sleep"
            } else if (upcomingDipInMinutes != null) {
                "Safe before $cutoffFormatted cutoff — blocks adenosine ahead of your ${upcomingDipInMinutes}m dip"
            } else {
                "Safe before $cutoffFormatted cutoff — blocks adenosine cleanly"
            }
            candidates.add(
                EnergyBoosterRecommendation(
                    id = "booster_smart_caffeine",
                    type = EnergyBoosterType.SMART_CAFFEINE,
                    title = "Smart Caffeine",
                    emoji = EnergyBoosterType.SMART_CAFFEINE.emoji,
                    durationMinutes = 5,
                    predictedBoostPoints = 12,
                    boostBadgeLabel = "+12% peak",
                    reason = reasonText,
                    priorityScore = 60.0 + (if (usable < 55) 14.0 else 4.0) + primeBonus + dipAheadBonus + sleepDebtCaution + risingPeakPenalty,
                    supportsTimer = false,
                    whyNowTag = whyTag,
                    fitsCurrentGap = availableGap == null || availableGap >= 3
                )
            )
        }

        // Apply real simulated curve lift (when evaluator supplied) + bounded EWMA user affinity learning
        val enriched = candidates.map { rec ->
            val simLift = if (rec.type != EnergyBoosterType.SLEEP_WIND_DOWN) {
                context.curveLiftEvaluator?.invoke(rec)?.coerceAtLeast(0)
            } else {
                null
            }
            val curveScoreDelta = if (simLift != null) (simLift.coerceIn(0, 16) * 0.75) else 0.0
            val affinityDelta = if (rec.type == EnergyBoosterType.SLEEP_WIND_DOWN && isPastBedtime) {
                0.0
            } else {
                affinityRankingDelta(affinityMap[rec.type])
            }

            val updatedBadge = when {
                rec.type == EnergyBoosterType.SLEEP_WIND_DOWN -> rec.boostBadgeLabel
                simLift != null && simLift > 0 -> "+${simLift}% curve lift"
                simLift != null -> "Steady recovery"
                else -> rec.boostBadgeLabel
            }

            rec.copy(
                predictedBoostPoints = simLift ?: rec.predictedBoostPoints,
                simulatedBoostPoints = simLift,
                boostBadgeLabel = updatedBadge,
                priorityScore = rec.priorityScore + curveScoreDelta + affinityDelta
            )
        }

        // Never force recently completed boosters back into the list — when all boosters are
        // on cooldown, return only genuinely eligible options (or empty so the UI shows active recovery).
        return enriched
            .sortedByDescending { it.priorityScore }
            .take(maxResults)
            .mapIndexed { index, rec -> rec.copy(isHeroPick = index == 0) }
    }

    /**
     * Evaluates whether the global Smart Assistant should show a proactive Energy Booster nudge card.
     * Strictly silenced during active Focus sessions, active Break timers, snooze windows, or
     * within [BOOSTER_NUDGE_COOLDOWN_MILLIS] of the last booster action/nudge.
     */
    fun evaluateAssistantNudge(
        prefs: UserPreferences,
        snapshot: CircadianSnapshot,
        recommendations: List<EnergyBoosterRecommendation>,
        nowMillis: Long,
        isFocusSessionActive: Boolean,
        isBreakTimerActive: Boolean
    ): EnergyBoosterNudgeProposal? {
        if (!prefs.wellnessNudgesEnabled) return null
        if (isFocusSessionActive || isBreakTimerActive) return null
        if (nowMillis < prefs.snoozedEnergyBoosterUntilMillis) return null
        val lastNudgeInteraction = maxOf(
            prefs.lastEnergyBoosterNudgeAtMillis,
            prefs.lastWellnessNudgeDismissedAtMillis
        )
        if (lastNudgeInteraction > 0L &&
            (nowMillis - lastNudgeInteraction) < BOOSTER_NUDGE_COOLDOWN_MILLIS
        ) {
            return null
        }

        val top = recommendations.firstOrNull() ?: return null
        val shouldNudge = when {
            top.type == EnergyBoosterType.SLEEP_WIND_DOWN -> true
            snapshot.usableEnergy < 62 -> true
            snapshot.phase == EnergyPhase.DIP || snapshot.phase == EnergyPhase.RECOVERY_NEEDED -> true
            else -> false
        }
        if (!shouldNudge) return null

        val headline = when (top.type) {
            EnergyBoosterType.SLEEP_WIND_DOWN -> "Time to wind down for tomorrow's energy"
            EnergyBoosterType.POWER_NAP -> "Energy at ${snapshot.usableEnergy}% — recharge with a quick nap?"
            EnergyBoosterType.BALANCED_SNACK, EnergyBoosterType.MEAL_REFUEL ->
                "Energy dipping to ${snapshot.usableEnergy}% — time to refuel?"
            EnergyBoosterType.HYDRATION -> "Quick ${top.boostBadgeLabel} lift — grab a glass of water"
            EnergyBoosterType.SUNLIGHT_WALK -> "Energy at ${snapshot.usableEnergy}% — step outside for ${top.durationMinutes}m?"
            EnergyBoosterType.REST_BREAK -> "Recharge your battery (${snapshot.usableEnergy}%) with a short rest"
            EnergyBoosterType.SHORT_WORKOUT -> "Shake off the slump (${snapshot.usableEnergy}%) with a ${top.durationMinutes}m move"
            EnergyBoosterType.SMART_CAFFEINE -> "Safe caffeine window open — boost ${snapshot.usableEnergy}% energy?"
        }

        return EnergyBoosterNudgeProposal(
            recommendation = top,
            headline = headline,
            body = "${top.reason}. Logging it updates your live energy curve right away.",
            currentEnergyPercent = snapshot.usableEnergy
        )
    }

    /**
     * Converts a booster recommendation into the simulated lever inputs (naps, stimulants, or
     * physiological impulse blocks) so the user can preview its exact impact on the 24h curve.
     */
    fun toPreviewSimulationInputs(
        recommendation: EnergyBoosterRecommendation,
        nowMillis: Long,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): Triple<List<DaytimeNapBout>, List<StimulantDoseBout>, List<CognitiveBlockWindow>> {
        val zdt = Instant.ofEpochMilli(nowMillis).atZone(zoneId)
        val minOfDay = zdt.hour * 60 + zdt.minute
        val dur = recommendation.durationMinutes.coerceIn(5, 60)
        return when (recommendation.type) {
            EnergyBoosterType.POWER_NAP -> Triple(
                listOf(DaytimeNapBout(nowMillis, nowMillis + dur * 60_000L)),
                emptyList(),
                emptyList()
            )
            EnergyBoosterType.SMART_CAFFEINE -> Triple(
                emptyList(),
                listOf(StimulantDoseBout(timestampMillis = nowMillis, doseMg = 95.0, type = StimulantType.CAFFEINE)),
                emptyList()
            )
            EnergyBoosterType.HYDRATION -> Triple(
                emptyList(),
                emptyList(),
                listOf(
                    CognitiveBlockWindow(
                        startMinuteOfDay = minOfDay,
                        endMinuteOfDay = (minOfDay + dur) % 1440,
                        category = CognitiveBlockCategory.HYDRATION,
                        intensity = 1.0,
                        label = "Preview Hydration",
                        explicitStartMillis = nowMillis,
                        explicitEndMillis = nowMillis + dur * 60_000L
                    )
                )
            )
            EnergyBoosterType.BALANCED_SNACK, EnergyBoosterType.MEAL_REFUEL -> Triple(
                emptyList(),
                emptyList(),
                listOf(
                    CognitiveBlockWindow(
                        startMinuteOfDay = minOfDay,
                        endMinuteOfDay = (minOfDay + dur) % 1440,
                        category = CognitiveBlockCategory.SNACK,
                        intensity = 1.0,
                        label = "Preview Refuel",
                        explicitStartMillis = nowMillis,
                        explicitEndMillis = nowMillis + dur * 60_000L
                    )
                )
            )
            EnergyBoosterType.SUNLIGHT_WALK -> Triple(
                emptyList(),
                emptyList(),
                listOf(
                    CognitiveBlockWindow(
                        startMinuteOfDay = minOfDay,
                        endMinuteOfDay = (minOfDay + dur) % 1440,
                        category = CognitiveBlockCategory.SUNLIGHT_WALK,
                        intensity = 1.0,
                        label = "Preview Sunlight Walk",
                        explicitStartMillis = nowMillis,
                        explicitEndMillis = nowMillis + dur * 60_000L
                    )
                )
            )
            EnergyBoosterType.REST_BREAK -> Triple(
                emptyList(),
                emptyList(),
                listOf(
                    CognitiveBlockWindow(
                        startMinuteOfDay = minOfDay,
                        endMinuteOfDay = (minOfDay + dur) % 1440,
                        category = CognitiveBlockCategory.REST_BREAK,
                        intensity = 1.0,
                        label = "Preview Rest Break",
                        explicitStartMillis = nowMillis,
                        explicitEndMillis = nowMillis + dur * 60_000L
                    )
                )
            )
            EnergyBoosterType.SHORT_WORKOUT -> Triple(
                emptyList(),
                emptyList(),
                listOf(
                    CognitiveBlockWindow(
                        startMinuteOfDay = minOfDay,
                        endMinuteOfDay = (minOfDay + dur) % 1440,
                        category = CognitiveBlockCategory.EXERCISE,
                        intensity = 0.85,
                        label = "Preview Movement Burst",
                        explicitStartMillis = nowMillis,
                        explicitEndMillis = nowMillis + dur * 60_000L
                    )
                )
            )
            EnergyBoosterType.SLEEP_WIND_DOWN -> Triple(
                emptyList(),
                emptyList(),
                listOf(
                    CognitiveBlockWindow(
                        startMinuteOfDay = minOfDay,
                        endMinuteOfDay = (minOfDay + dur) % 1440,
                        category = CognitiveBlockCategory.REST_BREAK,
                        intensity = 0.75,
                        label = "Preview Wind-Down",
                        explicitStartMillis = nowMillis,
                        explicitEndMillis = nowMillis + dur * 60_000L
                    )
                )
            )
        }
    }
}
