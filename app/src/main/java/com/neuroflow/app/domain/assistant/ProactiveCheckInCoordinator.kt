package com.neuroflow.app.domain.assistant

import com.neuroflow.app.data.local.PhysiologicalEventLog
import com.neuroflow.app.data.local.PhysiologicalEventType
import com.neuroflow.app.data.local.UserPreferences
import com.neuroflow.app.data.local.entity.SleepLogEntity
import com.neuroflow.app.data.local.parsePhysiologicalLogs
import com.neuroflow.app.data.local.parseStimulantLogs
import com.neuroflow.app.domain.flow.FlowPresetEngine
import com.neuroflow.app.domain.scheduler.SchedulingContextFactory
import com.neuroflow.app.domain.service.ChronotypeProfile
import com.neuroflow.app.domain.service.StimulantDoseBout
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs

object ProactiveCheckInCoordinator {

    const val GLOBAL_POPUP_COOLDOWN_MS = 20 * 60_000L
    const val DAY1_FIRST_WIN_GRACE_MS = 10 * 60_000L
    const val MAX_GENTLE_RETRIES = 2
    const val DEFAULT_QUICK_SNOOZE_MINUTES = 25
    const val DISMISS_FOLLOW_UP_MINUTES = 35
    const val CATCH_UP_SNOOZE_MINUTES = 45
    private const val SNOOZE_EXPIRY_GRACE_MINUTES = 45
    private const val MAX_DAILY_CAFFEINE_MG_FOR_PROMPT = 250.0
    private const val MIN_MINUTES_BEFORE_BED_FOR_NAP = 360
    private const val RECENT_MEAL_SNACK_SUPPRESSION_MS = 120 * 60_000L

    /**
     * Returns true on Day 1 during the 10-minute grace window after onboarding completes
     * while the user has not yet completed their first win.
     */
    fun isInDay1PreFirstWinGrace(prefs: UserPreferences, nowMillis: Long): Boolean {
        val onboardedAt = prefs.onboardingCompletedAtMillis
        if (onboardedAt <= 0L || prefs.firstWinCompleted) return false
        val elapsed = nowMillis - onboardedAt
        return elapsed in 0 until DAY1_FIRST_WIN_GRACE_MS
    }

    /**
     * Unified timestamp of the most recent interaction with ANY proactive assistant popup
     * (Check-In, Wellness Nudge, Energy Booster Nudge, or Burnout Rest Check-In).
     */
    fun lastGlobalPopupInteractionMillis(prefs: UserPreferences): Long = maxOf(
        prefs.lastCheckInPromptAtMillis,
        prefs.lastWellnessNudgeDismissedAtMillis,
        prefs.lastEnergyBoosterNudgeAtMillis,
        prefs.lastRestCheckInPromptAtMillis
    )

    /**
     * Returns true when any proactive popup was recently logged, snoozed, skipped, or dismissed
     * within [GLOBAL_POPUP_COOLDOWN_MS] so multiple popups never pile up back-to-back.
     */
    fun isInGlobalPopupCooldown(prefs: UserPreferences, nowMillis: Long): Boolean {
        val lastInteraction = lastGlobalPopupInteractionMillis(prefs)
        return lastInteraction > 0L && (nowMillis - lastInteraction) in 0 until GLOBAL_POPUP_COOLDOWN_MS
    }

    /**
     * Resolves the active clock-minute window `(startMinute, endMinute)` for a check-in.
     * - If the user explicitly customized this check-in's time in Settings, respects [CheckInConfigEntry.defaultMinuteOfDay].
     * - Otherwise adapts dynamically to the user's `wakeUpHour`, `sleepHour`, and resolved chronotype.
     * - Caps `CAFFEINE` at the safe circadian stimulant cutoff and `NAP` at 6 hours before bedtime.
     */
    fun resolveEffectiveWindow(
        cfg: CheckInConfigEntry,
        prefs: UserPreferences,
        detectedOvernightSleep: com.neuroflow.app.data.sleep.DetectedOvernightSleep? = null,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): Pair<Int, Int> {
        val wakeMin = prefs.wakeUpHour.coerceIn(0, 23) * 60
        val rawBedMin = prefs.sleepHour.coerceIn(0, 23) * 60
        val bedMinForSchedule = if (rawBedMin <= wakeMin) rawBedMin + 1440 else rawBedMin

        val chronotypeShift = when (SchedulingContextFactory.resolveChronotype(prefs)) {
            ChronotypeProfile.DEFINITE_MORNING -> -30
            ChronotypeProfile.MODERATE_MORNING -> -15
            ChronotypeProfile.INTERMEDIATE -> 0
            ChronotypeProfile.MODERATE_EVENING -> 20
            ChronotypeProfile.DEFINITE_EVENING -> 35
        }

        val startMin = if (cfg.isUserCustomized) {
            cfg.defaultMinuteOfDay.coerceIn(0, 1439)
        } else if (cfg.type == CheckInLogType.SLEEP_RECAP &&
            prefs.usageSmartSleepEnabled &&
            detectedOvernightSleep != null
        ) {
            // Ready immediately as soon as the user opens NeuroFlow after their detected wake time
            val detectedWakeMin = detectedOvernightSleep.wakeHour(zoneId) * 60 + detectedOvernightSleep.wakeMinute(zoneId)
            detectedWakeMin.coerceIn(210, 840) // 3:30 AM .. 2:00 PM
        } else {
            val baseStart = when (cfg.type) {
                CheckInLogType.SLEEP_RECAP -> wakeMin + 30
                CheckInLogType.BREAKFAST -> wakeMin + 120
                CheckInLogType.CAFFEINE -> wakeMin + 180
                CheckInLogType.LUNCH -> wakeMin + 360
                CheckInLogType.NAP -> wakeMin + 480
                CheckInLogType.SNACKS -> wakeMin + 540
                CheckInLogType.WORKOUT -> wakeMin + 660
                CheckInLogType.DINNER -> bedMinForSchedule - 180
            }
            val shifted = baseStart + chronotypeShift
            if (cfg.type == CheckInLogType.SLEEP_RECAP) {
                shifted.coerceIn(maxOf(wakeMin + 15, 0), 1420)
            } else {
                shifted.coerceIn(0, 1420)
            }
        }

        val rawEndMin = (startMin + cfg.type.windowDurationMinutes).coerceAtMost(1439)
        val cappedEndMin = when (cfg.type) {
            CheckInLogType.SLEEP_RECAP -> {
                if (prefs.usageSmartSleepEnabled && detectedOvernightSleep != null) {
                    maxOf(rawEndMin, 840).coerceAtMost(1439) // Keep morning recap available until 2:00 PM
                } else {
                    rawEndMin
                }
            }
            CheckInLogType.CAFFEINE -> {
                val safeCutoff = FlowPresetEngine.computeEffectiveCaffeineCutoffMinute(
                    sleepHour = prefs.sleepHour,
                    caffeineCutoffHoursBeforeBed = prefs.caffeineCutoffHoursBeforeBed
                )
                if (safeCutoff >= wakeMin) minOf(rawEndMin, safeCutoff) else rawEndMin
            }
            CheckInLogType.NAP -> {
                val latestSafeNapMin = (bedMinForSchedule - MIN_MINUTES_BEFORE_BED_FOR_NAP).coerceAtMost(1439)
                minOf(rawEndMin, latestSafeNapMin)
            }
            else -> rawEndMin
        }

        return startMin to cappedEndMin
    }

    /**
     * Backward-compatible entry point returning the due [CheckInConfigEntry], if any.
     */
    fun evaluateNextDueCheckIn(
        prefs: UserPreferences,
        nowMillis: Long,
        isFocusSessionActive: Boolean,
        sleepLogs: List<SleepLogEntity> = emptyList(),
        zoneId: ZoneId = ZoneId.systemDefault(),
        usableEnergy: Int? = null,
        sleepPressureS: Double? = null
    ): CheckInConfigEntry? = evaluateNextDueCheckInProposal(
        prefs = prefs,
        nowMillis = nowMillis,
        isFocusSessionActive = isFocusSessionActive,
        sleepLogs = sleepLogs,
        zoneId = zoneId,
        usableEnergy = usableEnergy,
        sleepPressureS = sleepPressureS
    )?.config

    /**
     * Evaluates the highest-priority timely, relevant proactive check-in with rich UI context.
     *
     * Rules:
     * 1. Never interrupts an active focus timer session.
     * 2. Respects master switch and per-log enabled flags.
     * 3. Matured snoozes / gentle follow-ups fire promptly (overriding global cooldown) as long as
     *    the item is still unlogged, contextually relevant, and within the window + grace period.
     * 4. Pending check-ins respect the unified 20-minute cross-popup cooldown, expire automatically
     *    once past their active window (no stale morning prompts in the evening), adapt to wake/bed/
     *    chronotype, and suppress irrelevant prompts (late caffeine, unneeded nap, post-meal snack).
     */
    fun evaluateNextDueCheckInProposal(
        prefs: UserPreferences,
        nowMillis: Long,
        isFocusSessionActive: Boolean,
        sleepLogs: List<SleepLogEntity> = emptyList(),
        zoneId: ZoneId = ZoneId.systemDefault(),
        usableEnergy: Int? = null,
        sleepPressureS: Double? = null,
        detectedOvernightSleep: com.neuroflow.app.data.sleep.DetectedOvernightSleep? = null
    ): DueCheckInProposal? {
        if (!prefs.checkInsMasterEnabled || isFocusSessionActive) return null
        if (isInDay1PreFirstWinGrace(prefs, nowMillis)) return null

        val zdt = Instant.ofEpochMilli(nowMillis).atZone(zoneId)
        val epochDay = zdt.toLocalDate().toEpochDay()
        val nowMinuteOfDay = zdt.hour * 60 + zdt.minute
        val dayStartMillis = zdt.toLocalDate().atStartOfDay(zoneId).toInstant().toEpochMilli()

        val configs = SmartAssistantCodecs.parseCheckInConfigs(prefs.checkInConfigJson)
        val records = SmartAssistantCodecs.parseDailyCheckInState(prefs.dailyCheckInStateJson, epochDay)
        val physLogsToday = parsePhysiologicalLogs(prefs.quickPhysiologicalLogsJson)
            .filter { it.timestampMillis >= dayStartMillis }
        val stimLogsToday = parseStimulantLogs(prefs.stimulantLogsJson)
            .filter { it.timestampMillis >= dayStartMillis }
        val hasSleepLogToday = sleepLogs.any {
            com.neuroflow.app.data.sleep.OvernightSleepDetector.isConfirmedSleepSource(it.source) &&
                it.endAt >= dayStartMillis - 4 * 3600_000L
        }

        // 1. Matured snoozes / timely follow-ups first (bypass global cooldown when the user asked
        //    to be reminded or dismissed without logging yet), still subject to telemetry & window expiry.
        val maturedSnooze = configs
            .filter { it.enabled }
            .mapNotNull { cfg ->
                val rec = records[cfg.type] ?: return@mapNotNull null
                if (rec.status != CheckInDailyStatus.SNOOZED || rec.snoozedUntilMillis == null) {
                    return@mapNotNull null
                }
                if (nowMillis < rec.snoozedUntilMillis) return@mapNotNull null

                val (effectiveStart, effectiveEnd) = resolveEffectiveWindow(cfg, prefs, detectedOvernightSleep, zoneId)
                if (effectiveEnd < effectiveStart) return@mapNotNull null
                if (nowMinuteOfDay > effectiveEnd + SNOOZE_EXPIRY_GRACE_MINUTES) return@mapNotNull null

                if (isAlreadyCoveredByTelemetry(
                        type = cfg.type,
                        effectiveStartMinute = effectiveStart,
                        physLogsToday = physLogsToday,
                        stimLogsToday = stimLogsToday,
                        hasSleepLogToday = hasSleepLogToday,
                        zoneId = zoneId
                    )
                ) return@mapNotNull null

                if (!isContextuallyRelevant(
                        type = cfg.type,
                        prefs = prefs,
                        nowMillis = nowMillis,
                        nowMinuteOfDay = nowMinuteOfDay,
                        physLogsToday = physLogsToday,
                        stimLogsToday = stimLogsToday,
                        usableEnergy = usableEnergy,
                        sleepPressureS = sleepPressureS
                    )
                ) return@mapNotNull null

                buildProposal(
                    cfg = cfg,
                    effectiveStart = effectiveStart,
                    effectiveEnd = effectiveEnd,
                    nowMinuteOfDay = nowMinuteOfDay,
                    isFollowUp = true,
                    retryCount = rec.retryCount
                )
            }
            .maxByOrNull { it.effectiveStartMinute }

        if (maturedSnooze != null) return maturedSnooze

        // 2. Enforce unified global cooldown across all popup families for fresh prompts.
        if (isInGlobalPopupCooldown(prefs, nowMillis)) return null

        // 3. Evaluate pending enabled check-ins strictly inside their active, relevant window.
        val activeDueCandidates = configs
            .filter { it.enabled }
            .mapNotNull { cfg ->
                val rec = records[cfg.type]
                if (rec != null && rec.status != CheckInDailyStatus.PENDING) {
                    return@mapNotNull null
                }

                val (effectiveStart, effectiveEnd) = resolveEffectiveWindow(cfg, prefs, detectedOvernightSleep, zoneId)
                if (effectiveEnd < effectiveStart) return@mapNotNull null
                if (nowMinuteOfDay !in effectiveStart..effectiveEnd) return@mapNotNull null

                if (isAlreadyCoveredByTelemetry(
                        type = cfg.type,
                        effectiveStartMinute = effectiveStart,
                        physLogsToday = physLogsToday,
                        stimLogsToday = stimLogsToday,
                        hasSleepLogToday = hasSleepLogToday,
                        zoneId = zoneId
                    )
                ) return@mapNotNull null

                if (!isContextuallyRelevant(
                        type = cfg.type,
                        prefs = prefs,
                        nowMillis = nowMillis,
                        nowMinuteOfDay = nowMinuteOfDay,
                        physLogsToday = physLogsToday,
                        stimLogsToday = stimLogsToday,
                        usableEnergy = usableEnergy,
                        sleepPressureS = sleepPressureS
                    )
                ) return@mapNotNull null

                val baseProposal = buildProposal(
                    cfg = cfg,
                    effectiveStart = effectiveStart,
                    effectiveEnd = effectiveEnd,
                    nowMinuteOfDay = nowMinuteOfDay,
                    isFollowUp = false,
                    retryCount = rec?.retryCount ?: 0
                )
                if (cfg.type == CheckInLogType.SLEEP_RECAP && detectedOvernightSleep != null) {
                    baseProposal.copy(
                        reasonSubtitle = detectedOvernightSleep.evidenceSummary
                    )
                } else {
                    baseProposal
                }
            }

        // Prioritize the most recently opened active window so current meals/events take precedence.
        return activeDueCandidates.maxByOrNull { it.effectiveStartMinute }
    }

    /**
     * Evaluates all enabled daily bio/meal/recovery check-ins whose scheduled window has already
     * closed today without being logged (either via check-in or telemetry) or explicitly skipped.
     * Supports persistent catch-up across all 8 [CheckInLogType]s and matured snooze follow-ups.
     */
    fun evaluateMissedCheckInCatchUp(
        prefs: UserPreferences,
        nowMillis: Long,
        isFocusSessionActive: Boolean,
        sleepLogs: List<SleepLogEntity> = emptyList(),
        zoneId: ZoneId = ZoneId.systemDefault(),
        ignoreGlobalCooldown: Boolean = false
    ): MissedCheckInsProposal? {
        if (!prefs.checkInsMasterEnabled || isFocusSessionActive) return null
        if (isInDay1PreFirstWinGrace(prefs, nowMillis)) return null

        val zdt = Instant.ofEpochMilli(nowMillis).atZone(zoneId)
        val epochDay = zdt.toLocalDate().toEpochDay()
        val nowMinuteOfDay = zdt.hour * 60 + zdt.minute
        val dayStartMillis = zdt.toLocalDate().atStartOfDay(zoneId).toInstant().toEpochMilli()

        val onboardingCutoffMinuteOnInstallDay: Int? = prefs.onboardingCompletedAtMillis
            .takeIf { it > 0L }
            ?.let { onboardedAt ->
                val oz = Instant.ofEpochMilli(onboardedAt).atZone(zoneId)
                if (oz.toLocalDate().toEpochDay() == epochDay) oz.hour * 60 + oz.minute else null
            }

        val configs = SmartAssistantCodecs.parseCheckInConfigs(prefs.checkInConfigJson)
        val records = SmartAssistantCodecs.parseDailyCheckInState(prefs.dailyCheckInStateJson, epochDay)
        val physLogsToday = parsePhysiologicalLogs(prefs.quickPhysiologicalLogsJson)
            .filter { it.timestampMillis >= dayStartMillis }
        val stimLogsToday = parseStimulantLogs(prefs.stimulantLogsJson)
            .filter { it.timestampMillis >= dayStartMillis }
        val hasSleepLogToday = sleepLogs.any {
            com.neuroflow.app.data.sleep.OvernightSleepDetector.isConfirmedSleepSource(it.source) &&
                it.endAt >= dayStartMillis - 4 * 3600_000L
        }

        var hasMaturedSnooze = false
        var isFollowUp = false

        val missedItems = configs
            .filter { it.enabled }
            .mapNotNull { cfg ->
                val (effectiveStart, effectiveEnd) = resolveEffectiveWindow(cfg, prefs)
                if (effectiveEnd < effectiveStart) return@mapNotNull null
                if (nowMinuteOfDay <= effectiveEnd) return@mapNotNull null
                if (onboardingCutoffMinuteOnInstallDay != null && effectiveEnd <= onboardingCutoffMinuteOnInstallDay) {
                    return@mapNotNull null
                }

                val rec = records[cfg.type]
                if (rec?.status == CheckInDailyStatus.LOGGED || rec?.status == CheckInDailyStatus.SKIPPED) {
                    return@mapNotNull null
                }
                if (rec?.status == CheckInDailyStatus.SNOOZED &&
                    rec.snoozedUntilMillis != null &&
                    nowMillis < rec.snoozedUntilMillis
                ) {
                    return@mapNotNull null
                }

                if (isAlreadyCoveredByTelemetry(
                        type = cfg.type,
                        effectiveStartMinute = effectiveStart,
                        physLogsToday = physLogsToday,
                        stimLogsToday = stimLogsToday,
                        hasSleepLogToday = hasSleepLogToday,
                        zoneId = zoneId
                    )
                ) return@mapNotNull null

                if (rec?.status == CheckInDailyStatus.SNOOZED &&
                    (rec.snoozedUntilMillis == null || nowMillis >= rec.snoozedUntilMillis)
                ) {
                    hasMaturedSnooze = true
                }
                if ((rec?.retryCount ?: 0) > 0 || rec?.status == CheckInDailyStatus.SNOOZED) {
                    isFollowUp = true
                }

                val timeLabel = if (cfg.type == CheckInLogType.SLEEP_RECAP) {
                    "Last night"
                } else {
                    "~${SmartAssistantCodecs.formatMinuteOfDay(effectiveStart)}"
                }
                MissedCheckInItem(
                    type = cfg.type,
                    effectiveStartMinute = effectiveStart,
                    effectiveEndMinute = effectiveEnd,
                    scheduledTimeLabel = timeLabel
                )
            }
            .sortedBy { it.effectiveStartMinute }

        if (missedItems.isEmpty()) return null
        if (!ignoreGlobalCooldown && !hasMaturedSnooze && isInGlobalPopupCooldown(prefs, nowMillis)) {
            return null
        }

        return MissedCheckInsProposal(
            items = missedItems,
            isFollowUp = isFollowUp
        )
    }

    fun buildTodayLogbookEntries(
        prefs: UserPreferences,
        nowMillis: Long,
        sleepLogs: List<SleepLogEntity> = emptyList(),
        zoneId: ZoneId = ZoneId.systemDefault()
    ): List<DailyLogbookEntry> {
        val zdt = Instant.ofEpochMilli(nowMillis).atZone(zoneId)
        val epochDay = zdt.toLocalDate().toEpochDay()
        val dayStartMillis = zdt.toLocalDate().atStartOfDay(zoneId).toInstant().toEpochMilli()

        val configs = SmartAssistantCodecs.parseCheckInConfigs(prefs.checkInConfigJson)
        val records = SmartAssistantCodecs.parseDailyCheckInState(prefs.dailyCheckInStateJson, epochDay)
        val physLogsToday = parsePhysiologicalLogs(prefs.quickPhysiologicalLogsJson)
            .filter { it.timestampMillis >= dayStartMillis }
        val stimLogsToday = parseStimulantLogs(prefs.stimulantLogsJson)
            .filter { it.timestampMillis >= dayStartMillis }
        val latestSleep = sleepLogs
            .filter {
                com.neuroflow.app.data.sleep.OvernightSleepDetector.isConfirmedSleepSource(it.source) &&
                    it.endAt >= dayStartMillis - 4 * 3600_000L
            }
            .maxByOrNull { it.endAt }

        val effectiveStartByType = configs.associate { cfg ->
            cfg.type to resolveEffectiveWindow(cfg, prefs).first
        }
        val untaggedMealAssignments = assignUntaggedMealsToSingleSlot(
            configs = configs,
            records = records,
            effectiveStartByType = effectiveStartByType,
            physLogsToday = physLogsToday,
            zoneId = zoneId
        )

        return configs.map { cfg ->
            val effectiveStart = effectiveStartByType[cfg.type] ?: cfg.type.defaultMinuteOfDay
            val rec = records[cfg.type]
            if (rec != null && rec.status != CheckInDailyStatus.PENDING) {
                DailyLogbookEntry(
                    type = cfg.type,
                    status = rec.status,
                    loggedAtMillis = rec.loggedAtMillis,
                    snoozedUntilMillis = rec.snoozedUntilMillis,
                    detailLabel = rec.detailLabel,
                    defaultMinuteOfDay = effectiveStart
                )
            } else {
                val inferredTs = findMatchingTelemetryTimestamp(
                    type = cfg.type,
                    physLogsToday = physLogsToday,
                    stimLogsToday = stimLogsToday,
                    latestSleep = latestSleep,
                    untaggedMealAssignments = untaggedMealAssignments
                )
                if (inferredTs != null) {
                    val inferredDetail = if (cfg.type == CheckInLogType.SLEEP_RECAP && latestSleep != null) {
                        val bed = SmartAssistantCodecs.formatTimestampShort(latestSleep.startAt, zoneId)
                        val wake = SmartAssistantCodecs.formatTimestampShort(latestSleep.endAt, zoneId)
                        val dur = SmartAssistantCodecs.formatDurationCompact(latestSleep.durationMinutes)
                        "$bed → $wake ($dur)"
                    } else {
                        ""
                    }
                    DailyLogbookEntry(
                        type = cfg.type,
                        status = CheckInDailyStatus.LOGGED,
                        loggedAtMillis = inferredTs,
                        detailLabel = inferredDetail,
                        defaultMinuteOfDay = effectiveStart
                    )
                } else {
                    DailyLogbookEntry(
                        type = cfg.type,
                        status = CheckInDailyStatus.PENDING,
                        defaultMinuteOfDay = effectiveStart
                    )
                }
            }
        }
    }

    /**
     * Maps untagged MEAL telemetry events (from Quick Bio Log) one-to-one to the single closest
     * open meal slot (BREAKFAST, LUNCH, DINNER) within ±90 minutes. Explicitly tagged check-in
     * meals are never cross-assigned to another meal slot or to SNACKS.
     */
    private fun assignUntaggedMealsToSingleSlot(
        configs: List<CheckInConfigEntry>,
        records: Map<CheckInLogType, CheckInDailyRecord>,
        effectiveStartByType: Map<CheckInLogType, Int>,
        physLogsToday: List<PhysiologicalEventLog>,
        zoneId: ZoneId
    ): Map<CheckInLogType, Long> {
        val mealSlotTypes = listOf(CheckInLogType.BREAKFAST, CheckInLogType.LUNCH, CheckInLogType.DINNER)
        val openSlots = mealSlotTypes.filter { type ->
            val rec = records[type]
            val hasExplicitRecord = rec != null && rec.status != CheckInDailyStatus.PENDING
            val hasTaggedLog = physLogsToday.any { it.sourceCheckInType.equals(type.name, ignoreCase = true) }
            !hasExplicitRecord && !hasTaggedLog && configs.any { it.type == type }
        }.toMutableSet()

        if (openSlots.isEmpty()) return emptyMap()

        val untaggedMeals = physLogsToday
            .filter { it.type == PhysiologicalEventType.MEAL && it.sourceCheckInType.isNullOrBlank() }
            .sortedBy { it.timestampMillis }

        val assigned = mutableMapOf<CheckInLogType, Long>()
        for (meal in untaggedMeals) {
            if (openSlots.isEmpty()) break
            val z = Instant.ofEpochMilli(meal.timestampMillis).atZone(zoneId)
            val mealMin = z.hour * 60 + z.minute
            val bestSlot = openSlots
                .mapNotNull { slotType ->
                    val startMin = effectiveStartByType[slotType] ?: return@mapNotNull null
                    val dist = abs(mealMin - startMin)
                    if (dist <= 90) slotType to dist else null
                }
                .minByOrNull { it.second }
                ?.first
            if (bestSlot != null) {
                assigned[bestSlot] = meal.timestampMillis
                openSlots.remove(bestSlot)
            }
        }
        return assigned
    }

    private fun buildProposal(
        cfg: CheckInConfigEntry,
        effectiveStart: Int,
        effectiveEnd: Int,
        nowMinuteOfDay: Int,
        isFollowUp: Boolean,
        retryCount: Int
    ): DueCheckInProposal {
        val remainingMinutes = (effectiveEnd - nowMinuteOfDay).coerceAtLeast(0)
        val suggestedSnooze = if (remainingMinutes in 15..35) 15 else DEFAULT_QUICK_SNOOZE_MINUTES

        val contextBadge = when {
            isFollowUp && retryCount > 0 -> "FOLLOW-UP"
            isFollowUp -> "REMINDER"
            remainingMinutes in 1..45 -> "CLOSING IN ${remainingMinutes}M"
            cfg.type == CheckInLogType.SLEEP_RECAP -> "MORNING RECAP"
            else -> "${SmartAssistantCodecs.formatMinuteOfDay(effectiveStart)} WINDOW"
        }

        val reasonSubtitle = if (isFollowUp) {
            "Checking back in — ${cfg.type.impactHint.replaceFirstChar { it.lowercase() }}"
        } else {
            cfg.type.impactHint
        }

        return DueCheckInProposal(
            config = cfg,
            effectiveStartMinute = effectiveStart,
            effectiveEndMinute = effectiveEnd,
            contextBadge = contextBadge,
            reasonSubtitle = reasonSubtitle,
            isFollowUp = isFollowUp,
            suggestedSnoozeMinutes = suggestedSnooze
        )
    }

    private fun isContextuallyRelevant(
        type: CheckInLogType,
        prefs: UserPreferences,
        nowMillis: Long,
        nowMinuteOfDay: Int,
        physLogsToday: List<PhysiologicalEventLog>,
        stimLogsToday: List<StimulantDoseBout>,
        usableEnergy: Int?,
        sleepPressureS: Double?
    ): Boolean {
        val wakeMin = prefs.wakeUpHour.coerceIn(0, 23) * 60
        val rawBedMin = prefs.sleepHour.coerceIn(0, 23) * 60
        val bedMin = if (rawBedMin <= wakeMin) rawBedMin + 1440 else rawBedMin

        return when (type) {
            CheckInLogType.CAFFEINE -> {
                val safeCutoff = FlowPresetEngine.computeEffectiveCaffeineCutoffMinute(
                    sleepHour = prefs.sleepHour,
                    caffeineCutoffHoursBeforeBed = prefs.caffeineCutoffHoursBeforeBed
                )
                val pastSafeCutoff = safeCutoff >= wakeMin && nowMinuteOfDay > safeCutoff
                val totalCaffeineMgToday = stimLogsToday.sumOf { it.doseMg }
                !pastSafeCutoff && totalCaffeineMgToday < MAX_DAILY_CAFFEINE_MG_FOR_PROMPT
            }
            CheckInLogType.NAP -> {
                val minutesUntilBedtime = bedMin - nowMinuteOfDay
                if (minutesUntilBedtime < MIN_MINUTES_BEFORE_BED_FOR_NAP) return false
                val highEnergyLowPressure = usableEnergy != null &&
                    sleepPressureS != null &&
                    usableEnergy > 68 &&
                    sleepPressureS < 0.45
                !highEnergyLowPressure
            }
            CheckInLogType.SNACKS -> {
                val ateMealRecently = physLogsToday.any { log ->
                    log.type == PhysiologicalEventType.MEAL &&
                        (nowMillis - log.timestampMillis) in 0L..RECENT_MEAL_SNACK_SUPPRESSION_MS
                }
                !ateMealRecently
            }
            else -> true
        }
    }

    private fun isAlreadyCoveredByTelemetry(
        type: CheckInLogType,
        effectiveStartMinute: Int,
        physLogsToday: List<PhysiologicalEventLog>,
        stimLogsToday: List<StimulantDoseBout>,
        hasSleepLogToday: Boolean,
        zoneId: ZoneId
    ): Boolean {
        return when (type) {
            CheckInLogType.SLEEP_RECAP -> hasSleepLogToday
            CheckInLogType.CAFFEINE -> stimLogsToday.isNotEmpty()
            CheckInLogType.WORKOUT -> physLogsToday.any { it.type == PhysiologicalEventType.WORKOUT }
            CheckInLogType.NAP -> physLogsToday.any { it.type == PhysiologicalEventType.NAP }
            CheckInLogType.SNACKS -> physLogsToday.any {
                it.type == PhysiologicalEventType.SNACK ||
                    it.sourceCheckInType.equals(CheckInLogType.SNACKS.name, ignoreCase = true)
            }
            CheckInLogType.BREAKFAST, CheckInLogType.LUNCH, CheckInLogType.DINNER -> {
                physLogsToday.any { log ->
                    if (log.type != PhysiologicalEventType.MEAL) return@any false
                    if (!log.sourceCheckInType.isNullOrBlank()) {
                        log.sourceCheckInType.equals(type.name, ignoreCase = true)
                    } else {
                        val z = Instant.ofEpochMilli(log.timestampMillis).atZone(zoneId)
                        val m = z.hour * 60 + z.minute
                        abs(m - effectiveStartMinute) <= 90
                    }
                }
            }
        }
    }

    private fun findMatchingTelemetryTimestamp(
        type: CheckInLogType,
        physLogsToday: List<PhysiologicalEventLog>,
        stimLogsToday: List<StimulantDoseBout>,
        latestSleep: SleepLogEntity?,
        untaggedMealAssignments: Map<CheckInLogType, Long>
    ): Long? {
        return when (type) {
            CheckInLogType.SLEEP_RECAP -> latestSleep?.endAt
            CheckInLogType.CAFFEINE -> stimLogsToday.maxByOrNull { it.timestampMillis }?.timestampMillis
            CheckInLogType.WORKOUT -> physLogsToday
                .filter { it.type == PhysiologicalEventType.WORKOUT }
                .maxByOrNull { it.timestampMillis }?.timestampMillis
            CheckInLogType.NAP -> physLogsToday
                .filter { it.type == PhysiologicalEventType.NAP }
                .maxByOrNull { it.timestampMillis }?.timestampMillis
            CheckInLogType.SNACKS -> physLogsToday
                .filter {
                    it.type == PhysiologicalEventType.SNACK ||
                        it.sourceCheckInType.equals(CheckInLogType.SNACKS.name, ignoreCase = true)
                }
                .maxByOrNull { it.timestampMillis }?.timestampMillis
            CheckInLogType.BREAKFAST, CheckInLogType.LUNCH, CheckInLogType.DINNER -> {
                physLogsToday
                    .filter {
                        it.type == PhysiologicalEventType.MEAL &&
                            it.sourceCheckInType.equals(type.name, ignoreCase = true)
                    }
                    .maxByOrNull { it.timestampMillis }?.timestampMillis
                    ?: untaggedMealAssignments[type]
            }
        }
    }
}
