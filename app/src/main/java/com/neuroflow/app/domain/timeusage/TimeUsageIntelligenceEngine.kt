package com.neuroflow.app.domain.timeusage

import com.neuroflow.app.data.local.UserPreferences
import com.neuroflow.app.data.local.entity.DailyAppUsageSnapshotEntity
import com.neuroflow.app.data.local.entity.GoalEntity
import com.neuroflow.app.data.local.entity.SleepLogEntity
import com.neuroflow.app.data.local.entity.TaskEntity
import com.neuroflow.app.data.local.entity.TimeActivityLogEntity
import com.neuroflow.app.data.local.entity.TimeSessionEntity
import com.neuroflow.app.data.local.entity.resolveScheduledEpochMillis
import com.neuroflow.app.domain.model.EnergyLevel
import com.neuroflow.app.domain.model.ProtectedTimeSlot
import com.neuroflow.app.domain.model.TaskStatus
import com.neuroflow.app.domain.scheduler.ProtectedSlotClock
import com.neuroflow.app.domain.service.CircadianEnergyService
import com.neuroflow.app.domain.service.DefaultCircadianEnergyService
import com.neuroflow.app.domain.service.EnergyPhase
import org.json.JSONArray
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pure Kotlin behavioral time-intelligence engine.
 *
 * Correlates Focus sessions, App Usage leaks, Sleep logs, Borbely circadian energy phases,
 * Tasks/Goals, and historical activity patterns to produce:
 * - Ranked cross-signal insights (max 3 calm, actionable findings)
 * - Weekday- and schedule-aware Smart Gap Guesses for Invisible stretches
 * - Heuristic 1-tap bucket suggestions for unclassified frequent apps
 * - Same-hour personal baseline pace comparison for Today
 * - Compact 7-day telemetry summary for Gemini BYOK coach audits (zero extra API calls)
 */
object TimeUsageIntelligenceEngine {

    private val shortTimeFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("h:mm a", Locale.getDefault())

    /**
     * Suggests the most likely TimeBucket for an unclassified Android app using package and
     * display-name heuristics (plus optional Android ApplicationInfo.category int).
     */
    fun suggestAppBucket(
        packageName: String,
        appLabel: String,
        appCategory: Int? = null
    ): Pair<TimeBucket, String> {
        val pkg = packageName.lowercase(Locale.ROOT)
        val lbl = appLabel.lowercase(Locale.ROOT)
        val combined = "$pkg $lbl"

        // Android ApplicationInfo category constants:
        // CATEGORY_GAME = 0, CATEGORY_AUDIO = 1, CATEGORY_VIDEO = 2, CATEGORY_IMAGE = 3,
        // CATEGORY_SOCIAL = 4, CATEGORY_NEWS = 5, CATEGORY_MAPS = 6, CATEGORY_PRODUCTIVITY = 7
        when (appCategory) {
            0 -> return TimeBucket.WASTED_LEAK to "Game app"
            4 -> return TimeBucket.WASTED_LEAK to "Social app"
            2 -> return TimeBucket.WASTED_LEAK to "Video streaming"
            7 -> return TimeBucket.DEEP_FOCUS to "Productivity app"
            6 -> return TimeBucket.LIFE_ROUTINE to "Navigation & travel"
        }

        val leakKeywords = listOf(
            "instagram", "tiktok", "musically", "trill", "reddit", "twitter", "x.android",
            "facebook", "snapchat", "youtube", "netflix", "twitch", "hulu", "disney",
            "game", "clash", "roblox", "minecraft", "pubg", "candycrush", "threads",
            "pinterest", "9gag", "buzzfeed", "shorts", "reels"
        )
        if (leakKeywords.any { combined.contains(it) }) {
            return TimeBucket.WASTED_LEAK to "Social / entertainment"
        }

        val focusKeywords = listOf(
            "docs", "sheets", "slides", "notion", "obsidian", "anki", "kindle", "duolingo",
            "slack", "teams", "zoom", "meet", "calendar", "gmail", "outlook", "mail",
            "github", "termux", "vscode", "code", "studio", "figma", "linear", "jira",
            "trello", "todo", "notes", "keep", "evernote", "onenote", "acrobat", "pdf",
            "coursera", "udemy", "khan", "quizlet", "browser", "chrome", "firefox"
        )
        if (focusKeywords.any { combined.contains(it) }) {
            return TimeBucket.DEEP_FOCUS to "Work / study tool"
        }

        val lifeKeywords = listOf(
            "maps", "waze", "uber", "lyft", "transit", "strava", "fitness", "health",
            "workout", "nike", "garmin", "fitbit", "spotify", "music", "podcast",
            "audible", "calm", "headspace", "bank", "pay", "wallet", "venmo", "shop",
            "amazon", "grocery", "doordash", "ubereats", "instacart", "weather", "camera",
            "photos", "gallery", "phone", "dialer", "contacts", "clock", "alarm"
        )
        if (lifeKeywords.any { combined.contains(it) }) {
            return TimeBucket.LIFE_ROUTINE to "Daily utility / routine"
        }

        return TimeBucket.LIFE_ROUTINE to "General app"
    }

    /**
     * Predicts the most likely activity for each significant Invisible gap (>= 30m) by ranking:
     * 1. Scheduled unstarted/untracked TaskEntity overlapping the gap
     * 2. Enabled ProtectedTimeSlot occurring inside the gap on that weekday
     * 3. Weekday-weighted historical TimeActivityLogEntity patterns within +-50 min over past 21d
     * 4. Circadian EnergyPhase & meal-window priors
     */
    fun buildSmartGapGuesses(
        ribbonSegments: List<TimeRibbonSegment>,
        tasks: List<TaskEntity>,
        protectedSlots: List<ProtectedTimeSlot>,
        allActivityLogs: List<TimeActivityLogEntity>,
        prefs: UserPreferences,
        circadianEnergyService: CircadianEnergyService,
        wakeTimeMillis: Long,
        lastSleepMinutes: Int,
        zoneId: ZoneId,
        minGapMinutes: Int = 30
    ): Map<Long, SmartGapGuess> {
        val gaps = ribbonSegments.filter {
            it.bucket == TimeBucket.INVISIBLE && it.durationMinutes >= minGapMinutes
        }
        if (gaps.isEmpty()) return emptyMap()

        val result = linkedMapOf<Long, SmartGapGuess>()
        val loggedHistory = allActivityLogs.filter {
            it.status == TimeActivityLogEntity.STATUS_LOGGED && it.durationMinutes >= 10
        }

        for (gap in gaps) {
            val gapStartZdt = Instant.ofEpochMilli(gap.startMillis).atZone(zoneId)
            val gapMidMillis = (gap.startMillis + gap.endMillis) / 2L
            val gapMidZdt = Instant.ofEpochMilli(gapMidMillis).atZone(zoneId)
            val gapDate = gapStartZdt.toLocalDate()
            val gapIsWeekend = gapDate.dayOfWeek == DayOfWeek.SATURDAY || gapDate.dayOfWeek == DayOfWeek.SUNDAY
            val gapStartMin = gapStartZdt.hour * 60 + gapStartZdt.minute
            val gapEndMin = Instant.ofEpochMilli(gap.endMillis).atZone(zoneId).let { it.hour * 60 + it.minute }
            val dayStartMillis = gapDate.atStartOfDay(zoneId).toInstant().toEpochMilli()

            // 1. Check scheduled tasks overlapping this gap
            val overlappingTask = tasks
                .filter { it.status == TaskStatus.ACTIVE || (it.completedAt != null && it.completedAt in gap.startMillis..gap.endMillis) }
                .mapNotNull { task ->
                    val schedStart = task.resolveScheduledEpochMillis() ?: return@mapNotNull null
                    val schedDur = task.estimatedDurationMinutes.coerceIn(15, 240)
                    val schedEnd = schedStart + schedDur * 60_000L
                    val overlap = minOf(schedEnd, gap.endMillis) - maxOf(schedStart, gap.startMillis)
                    if (overlap >= 15 * 60_000L) task to overlap else null
                }
                .maxByOrNull { it.second }
                ?.first

            if (overlappingTask != null) {
                result[gap.startMillis] = SmartGapGuess(
                    gapStartMillis = gap.startMillis,
                    gapEndMillis = gap.endMillis,
                    durationMinutes = gap.durationMinutes,
                    suggestedBucket = TimeBucket.DEEP_FOCUS,
                    suggestedLabel = overlappingTask.title,
                    suggestedSubtype = "FOCUS_BLOCK",
                    taskId = overlappingTask.id,
                    confidence = 0.88f,
                    reason = "Scheduled ${formatShortTime(gap.startMillis, zoneId)}"
                )
                continue
            }

            // 2. Check enabled ProtectedTimeSlot occurring on this day inside this gap
            val matchingSlot = protectedSlots
                .filter { it.isEnabled && ProtectedSlotClock.occursOnDay(it, dayStartMillis) }
                .mapNotNull { slot ->
                    val slotStart = dayStartMillis + slot.startMinuteOfDay * 60_000L
                    val slotEnd = slotStart + slot.durationMinutes * 60_000L
                    val overlap = minOf(slotEnd, gap.endMillis) - maxOf(slotStart, gap.startMillis)
                    if (overlap >= 15 * 60_000L) slot to overlap else null
                }
                .maxByOrNull { it.second }
                ?.first

            if (matchingSlot != null) {
                result[gap.startMillis] = SmartGapGuess(
                    gapStartMillis = gap.startMillis,
                    gapEndMillis = gap.endMillis,
                    durationMinutes = gap.durationMinutes,
                    suggestedBucket = TimeBucket.forProtectedSlotCategory(matchingSlot.category),
                    suggestedLabel = matchingSlot.label,
                    suggestedSubtype = "PROTECTED_SLOT",
                    protectedSlotId = matchingSlot.id,
                    confidence = 0.84f,
                    reason = "Protected block"
                )
                continue
            }

            // 3. Weekday-weighted 21-day historical habit match within +-50 min of gap start/mid
            val lookbackStart = gap.startMillis - 21L * 86_400_000L
            data class HabitCandidate(
                val label: String,
                val bucket: TimeBucket,
                val subtype: String,
                var score: Double = 0.0,
                var sampleCount: Int = 0
            )
            val habitScores = linkedMapOf<String, HabitCandidate>()
            for (log in loggedHistory) {
                if (log.startedAt < lookbackStart || log.startedAt >= dayStartMillis) continue
                val logZdt = Instant.ofEpochMilli(log.startedAt).atZone(zoneId)
                val logStartMin = logZdt.hour * 60 + logZdt.minute
                val minDiff = minOf(abs(logStartMin - gapStartMin), abs(logStartMin - (gapStartMin + gap.durationMinutes / 2)))
                if (minDiff > 50) continue

                val logIsWeekend = logZdt.dayOfWeek == DayOfWeek.SATURDAY || logZdt.dayOfWeek == DayOfWeek.SUNDAY
                val dayAffinity = if (logIsWeekend == gapIsWeekend) 1.5 else 0.8
                val daysAgo = ((gap.startMillis - log.startedAt) / 86_400_000.0).coerceAtLeast(1.0)
                val recency = 1.0 / (1.0 + daysAgo * 0.12)
                val timeCloseness = 1.0 - (minDiff / 60.0).coerceIn(0.0, 0.85)
                val durRatio = minOf(log.durationMinutes, gap.durationMinutes).toDouble() /
                    maxOf(log.durationMinutes, gap.durationMinutes, 1).toDouble()
                val weight = dayAffinity * recency * (0.65 + 0.35 * timeCloseness) * (0.6 + 0.4 * durRatio)

                val bucket = TimeBucket.fromCode(log.bucket)
                val key = "${bucket.code}::${log.label.lowercase(Locale.ROOT)}"
                val cand = habitScores.getOrPut(key) {
                    HabitCandidate(label = log.label, bucket = bucket, subtype = log.subtype)
                }
                cand.score += weight
                cand.sampleCount++
            }

            val topHabit = habitScores.values.maxByOrNull { it.score }
            if (topHabit != null && (topHabit.sampleCount >= 2 || topHabit.score >= 0.85)) {
                val dayKind = if (gapIsWeekend) "weekends" else "weekdays"
                result[gap.startMillis] = SmartGapGuess(
                    gapStartMillis = gap.startMillis,
                    gapEndMillis = gap.endMillis,
                    durationMinutes = gap.durationMinutes,
                    suggestedBucket = topHabit.bucket,
                    suggestedLabel = topHabit.label,
                    suggestedSubtype = topHabit.subtype,
                    confidence = (0.58f + (topHabit.sampleCount * 0.08f)).coerceAtMost(0.86f),
                    reason = "Usual $dayKind around ${formatShortTime(gap.startMillis, zoneId)}"
                )
                continue
            }

            // 4. Circadian EnergyPhase & meal-hour smart fallback
            val snapshot = runCatching {
                circadianEnergyService.evaluateSnapshot(
                    timestampMillis = gapMidMillis,
                    wakeTimeMillis = wakeTimeMillis,
                    lastSleepDurationMinutes = lastSleepMinutes
                )
            }.getOrNull()

            val midHour = gapMidZdt.hour
            val (bucket, label, subtype, reason) = when {
                midHour in 11..13 && gap.durationMinutes in 25..95 ->
                    Quad(TimeBucket.LIFE_ROUTINE, "Lunch & Break", "MEAL", "Midday meal window")
                midHour in 18..20 && gap.durationMinutes in 25..100 ->
                    Quad(TimeBucket.LIFE_ROUTINE, "Dinner & Evening", "MEAL", "Evening meal window")
                snapshot?.phase == EnergyPhase.DIP || snapshot?.phase == EnergyPhase.CRASH ->
                    Quad(TimeBucket.SLEEP_RECOVERY, "Rest / Recharge", "REST_BREAK", "During afternoon dip")
                snapshot?.phase == EnergyPhase.PEAK || snapshot?.phase == EnergyPhase.SURGE ->
                    Quad(TimeBucket.DEEP_FOCUS, "Offline Deep Work", "FOCUS_BLOCK", "During your Peak window")
                gapStartMin >= prefs.sleepHour.coerceIn(18, 23) * 60 - 60 || gapEndMin <= prefs.wakeUpHour * 60 ->
                    Quad(TimeBucket.SLEEP_RECOVERY, "Wind-Down", "WIND_DOWN", "Late evening wind-down")
                else ->
                    Quad(TimeBucket.LIFE_ROUTINE, "Life / Errands", "CUSTOM", "Unlogged daytime stretch")
            }

            result[gap.startMillis] = SmartGapGuess(
                gapStartMillis = gap.startMillis,
                gapEndMillis = gap.endMillis,
                durationMinutes = gap.durationMinutes,
                suggestedBucket = bucket,
                suggestedLabel = label,
                suggestedSubtype = subtype,
                confidence = 0.45f,
                reason = reason
            )
        }

        return result
    }

    /**
     * Runs the full cross-signal behavioral intelligence suite and returns:
     * - Top 2..3 highest-leverage ranked [TimeLeakInsight] cards
     * - Detailed [TimeIntelligenceDetails] for the Calibration & Friction sheet
     */
    fun analyze(
        selection: TimeRangeSelection,
        windowStartMillis: Long,
        windowEndMillis: Long,
        isTodayPartial: Boolean,
        nowMillis: Long,
        zoneId: ZoneId,
        bucketTotalsMinutes: Map<TimeBucket, Int>,
        ribbonSegments: List<TimeRibbonSegment>,
        smartGapGuesses: Map<Long, SmartGapGuess>,
        tasks: List<TaskEntity>,
        goals: List<GoalEntity>,
        timeSessions: List<TimeSessionEntity>,
        sleepLogs: List<SleepLogEntity>,
        allSnapshots: List<DailyAppUsageSnapshotEntity>,
        allHistoricalSessions: List<TimeSessionEntity>,
        allHistoricalSnapshots: List<DailyAppUsageSnapshotEntity>,
        prefs: UserPreferences,
        circadianEnergyService: CircadianEnergyService = DefaultCircadianEnergyService(),
        weightedSmape: Float = 0f,
        smapeGrade: String = "Calibrating",
        planningCalibrationFactor: Float = 1.0f
    ): Pair<List<TimeLeakInsight>, TimeIntelligenceDetails> {
        val taskById = tasks.associateBy { it.id }
        val activeGoalIds = goals.filter { it.isActive && it.completedAt == null }.map { it.id }.toSet()

        val focusMinutes = bucketTotalsMinutes[TimeBucket.DEEP_FOCUS] ?: 0
        val wasteMinutes = bucketTotalsMinutes[TimeBucket.WASTED_LEAK] ?: 0
        val invisibleMinutes = bucketTotalsMinutes[TimeBucket.INVISIBLE] ?: 0

        // --- 1. Goal Alignment % ---
        val windowSessions = timeSessions.filter { s ->
            val end = s.endedAt ?: nowMillis
            end >= windowStartMillis && s.startedAt <= windowEndMillis
        }
        var goalFocusedMinutes = 0
        var totalSessionMinutes = 0
        val sessionDurations = mutableListOf<Int>()
        for (s in windowSessions) {
            val effStart = maxOf(s.startedAt, windowStartMillis)
            val effEnd = minOf(s.endedAt ?: nowMillis, windowEndMillis)
            if (effEnd <= effStart) continue
            val fullSpan = maxOf(1L, (s.endedAt ?: nowMillis) - s.startedAt)
            val mins = (s.trackedMinutes(nowMillis) * ((effEnd - effStart).toDouble() / fullSpan.toDouble())).roundToInt()
            if (mins <= 0) continue
            totalSessionMinutes += mins
            sessionDurations.add(mins)
            val task = taskById[s.taskId]
            val isGoalAligned = task != null && (
                (task.goalId != null && (activeGoalIds.isEmpty() || task.goalId in activeGoalIds)) ||
                    task.isFrog
                )
            if (isGoalAligned) goalFocusedMinutes += mins
        }
        val goalAlignmentPct = if (totalSessionMinutes > 0) {
            ((goalFocusedMinutes * 100.0) / totalSessionMinutes).roundToInt().coerceIn(0, 100)
        } else 0

        // --- 2. Focus Continuity / Fragmentation ---
        val avgFocusBlock = if (sessionDurations.isNotEmpty()) sessionDurations.average().roundToInt() else 0
        val longestFocusBlock = sessionDurations.maxOrNull() ?: 0
        val fragmentedCount = sessionDurations.count { it in 1..14 }
        val pauses = windowSessions.sumOf { it.pauseResumeCount }
        val appSwitches = windowSessions.sumOf { it.appSwitchCount }
        val bursts = windowSessions.sumOf { it.interruptionBurstCount }

        // --- 3. Danger Hour (2-Hour Recurring Leak Cluster) ---
        val dangerLookbackStart = if (selection.isSingleDay) {
            windowStartMillis - 13L * 86_400_000L
        } else {
            windowStartMillis
        }
        val dangerStartDay = Instant.ofEpochMilli(dangerLookbackStart).atZone(zoneId).toLocalDate().toEpochDay()
        val dangerEndDay = Instant.ofEpochMilli(windowEndMillis).atZone(zoneId).toLocalDate().toEpochDay()
        val hourlyWasteMs = LongArray(24)
        for (snap in allHistoricalSnapshots) {
            if (snap.epochDay !in dangerStartDay..dangerEndDay) continue
            if (snap.bucket != TimeBucket.WASTED_LEAK.code) continue
            val intervals = parseSnapshotIntervals(snap.intervalsJson)
            if (intervals.isNotEmpty()) {
                for ((s, e) in intervals) {
                    accumulateHourlyOverlap(s, e, zoneId, hourlyWasteMs)
                }
            } else if (snap.totalDurationMinutes > 0) {
                val middayHour = 14
                hourlyWasteMs[middayHour] += snap.totalDurationMinutes * 60_000L
            }
        }
        // Also fold ribbon WASTED_LEAK segments (captures manual leak logs too)
        if (hourlyWasteMs.sum() == 0L) {
            for (seg in ribbonSegments) {
                if (seg.bucket == TimeBucket.WASTED_LEAK) {
                    accumulateHourlyOverlap(seg.startMillis, seg.endMillis, zoneId, hourlyWasteMs)
                }
            }
        }
        val totalHourlyWasteMs = hourlyWasteMs.sum()
        var bestClusterStartHour = -1
        var bestClusterMs = 0L
        if (totalHourlyWasteMs >= 20 * 60_000L) {
            for (h in 0..22) {
                val twoHourMs = hourlyWasteMs[h] + hourlyWasteMs[h + 1]
                if (twoHourMs > bestClusterMs) {
                    bestClusterMs = twoHourMs
                    bestClusterStartHour = h
                }
            }
        }
        val dangerSharePct = if (totalHourlyWasteMs > 0L) {
            ((bestClusterMs * 100.0) / totalHourlyWasteMs).roundToInt().coerceIn(0, 100)
        } else 0
        val dangerHourLabel = if (bestClusterStartHour >= 0 && dangerSharePct >= 28 && bestClusterMs >= 15 * 60_000L) {
            "${formatHourShort(bestClusterStartHour)}–${formatHourShort((bestClusterStartHour + 2) % 24)}"
        } else null
        val dangerPhaseLabel = if (bestClusterStartHour >= 0) {
            classifyHourPhaseLabel(bestClusterStartHour + 1, prefs)
        } else null

        // --- 4. Energy-Matched Efficiency (Borbely Curve x Time Usage) ---
        val peakStart = (if (prefs.effectivePeakStart in 0..23) prefs.effectivePeakStart else prefs.peakEnergyStart).coerceIn(0, 23)
        val peakEnd = (if (prefs.effectivePeakEnd in 0..23) prefs.effectivePeakEnd else prefs.peakEnergyEnd).coerceIn(0, 23)
        var peakFocusMs = 0L
        var peakWasteMs = 0L
        var lowEnergyGrindMs = 0L

        // Cache circadian snapshots per day for fast evaluation
        val todayWakeFallbackHour = prefs.wakeUpHour.coerceIn(0, 23)
        for (seg in ribbonSegments) {
            if (seg.bucket != TimeBucket.DEEP_FOCUS && seg.bucket != TimeBucket.WASTED_LEAK) continue
            val segMs = (seg.endMillis - seg.startMillis).coerceAtLeast(0L)
            if (segMs <= 0L) continue
            val midMs = (seg.startMillis + seg.endMillis) / 2L
            val midZdt = Instant.ofEpochMilli(midMs).atZone(zoneId)
            val dayStart = midZdt.toLocalDate().atStartOfDay(zoneId).toInstant().toEpochMilli()
            val wakeMs = dayStart + todayWakeFallbackHour * 3_600_000L
            val snap = runCatching {
                circadianEnergyService.evaluateSnapshot(
                    timestampMillis = midMs,
                    wakeTimeMillis = wakeMs,
                    lastSleepDurationMinutes = 450
                )
            }.getOrNull()

            val inPeakHour = if (peakStart <= peakEnd) midZdt.hour in peakStart until peakEnd else (midZdt.hour >= peakStart || midZdt.hour < peakEnd)
            val isHighEnergy = (snap != null && (snap.usableEnergy >= 65 || snap.phase == EnergyPhase.PEAK || snap.phase == EnergyPhase.SURGE)) || inPeakHour
            val isLowEnergy = snap != null && snap.usableEnergy < 42

            if (seg.bucket == TimeBucket.DEEP_FOCUS) {
                if (isHighEnergy) peakFocusMs += segMs
                if (isLowEnergy) {
                    val taskRef = seg.sourceRef as? LedgerBlockRef.TaskSession
                    val task = taskRef?.let { taskById[it.taskId] }
                    if (task == null || task.energyLevel == EnergyLevel.HIGH) {
                        lowEnergyGrindMs += segMs
                    }
                }
            } else if (seg.bucket == TimeBucket.WASTED_LEAK && isHighEnergy) {
                peakWasteMs += segMs
            }
        }
        val peakFocusMinutes = (peakFocusMs / 60_000L).toInt()
        val peakWasteMinutes = (peakWasteMs / 60_000L).toInt()
        val lowEnergyGrindMinutes = (lowEnergyGrindMs / 60_000L).toInt()
        val peakActiveTotal = peakFocusMinutes + peakWasteMinutes
        val peakLeveragePct = if (peakActiveTotal > 0) {
            ((peakFocusMinutes * 100.0) / peakActiveTotal).roundToInt().coerceIn(0, 100)
        } else 0

        // --- 5. Post-Focus Dopamine Crash Detection ---
        val wasteIntervals = ribbonSegments
            .filter { it.bucket == TimeBucket.WASTED_LEAK }
            .map { it.startMillis to it.endMillis }
        var postFocusCrashCount = 0
        var postFocusCrashMinutes = 0
        for (s in windowSessions) {
            val end = s.endedAt ?: continue
            if (s.trackedMinutes(end) < 25f) continue
            val crashWindowEnd = end + 15 * 60_000L
            val leakedAfterMs = wasteIntervals
                .filter { (ws, we) -> ws in end..crashWindowEnd && we > ws }
                .sumOf { (ws, we) -> we - ws }
            if (leakedAfterMs >= 10 * 60_000L) {
                postFocusCrashCount++
                postFocusCrashMinutes += (leakedAfterMs / 60_000L).toInt()
            }
        }

        // --- 6. Sleep -> Next-Day Waste Correlation ---
        var shortSleepAvgWaste: Int? = null
        var goodSleepAvgWaste: Int? = null
        var sleepWasteIncreasePct: Int? = null
        if (!selection.isSingleDay) {
            val wasteByDay = mutableMapOf<Long, Int>()
            for (snap in allSnapshots) {
                if (snap.bucket == TimeBucket.WASTED_LEAK.code) {
                    wasteByDay[snap.epochDay] = (wasteByDay[snap.epochDay] ?: 0) + snap.totalDurationMinutes
                }
            }
            val sleepByWakeDay = mutableMapOf<Long, Int>()
            for (log in sleepLogs) {
                if (log.source == "AUTO_DEFAULT" || log.durationMinutes < 180) continue
                val wakeDay = Instant.ofEpochMilli(log.endAt).atZone(zoneId).toLocalDate().toEpochDay()
                sleepByWakeDay[wakeDay] = maxOf(sleepByWakeDay[wakeDay] ?: 0, log.durationMinutes)
            }
            val shortDaysWaste = mutableListOf<Int>()
            val goodDaysWaste = mutableListOf<Int>()
            for ((day, sleepMins) in sleepByWakeDay) {
                val dayWaste = wasteByDay[day] ?: continue
                if (sleepMins < 390) shortDaysWaste.add(dayWaste)
                else if (sleepMins >= 420) goodDaysWaste.add(dayWaste)
            }
            if (shortDaysWaste.size >= 2 && goodDaysWaste.size >= 2) {
                val shortAvg = shortDaysWaste.average().roundToInt()
                val goodAvg = goodDaysWaste.average().roundToInt()
                shortSleepAvgWaste = shortAvg
                goodSleepAvgWaste = goodAvg
                if (goodAvg > 0 && shortAvg > goodAvg) {
                    sleepWasteIncreasePct = (((shortAvg - goodAvg) * 100.0) / goodAvg).roundToInt()
                }
            }
        }

        // --- 7. Same-Hour Personal Baseline Pace Comparison (Today only) ---
        var paceVsBaselineLabel: String? = null
        if (isTodayPartial) {
            val todayZdt = Instant.ofEpochMilli(nowMillis).atZone(zoneId)
            val elapsedMsToday = (nowMillis - windowStartMillis).coerceAtLeast(1L)
            if (elapsedMsToday >= 2 * 3_600_000L) {
                val todayDate = todayZdt.toLocalDate()
                val pastFocusList = mutableListOf<Int>()
                for (offset in 1..14) {
                    val d = todayDate.minusDays(offset.toLong())
                    val dStart = d.atStartOfDay(zoneId).toInstant().toEpochMilli()
                    val dCutoff = dStart + elapsedMsToday
                    val mins = allHistoricalSessions
                        .filter { (it.endedAt ?: it.startedAt) >= dStart && it.startedAt <= dCutoff }
                        .sumOf { s ->
                            val eStart = maxOf(s.startedAt, dStart)
                            val eEnd = minOf(s.endedAt ?: dCutoff, dCutoff)
                            if (eEnd <= eStart) 0 else ((eEnd - eStart) / 60_000L).toInt()
                        }
                    if (mins > 0) pastFocusList.add(mins)
                }
                if (pastFocusList.size >= 3) {
                    val baselineFocus = pastFocusList.average()
                    if (baselineFocus >= 15.0) {
                        val deltaPct = (((focusMinutes - baselineFocus) / baselineFocus) * 100.0).roundToInt()
                        if (abs(deltaPct) >= 15) {
                            val sign = if (deltaPct > 0) "+" else ""
                            paceVsBaselineLabel = "Focus pace ${sign}${deltaPct}% vs your usual ${formatHourShort(todayZdt.hour)}"
                        }
                    }
                }
            }
        }

        // --- 8. Procrastination Displacement (Avoidance Signal) ---
        val topAvoidedTask = tasks
            .filter { it.status == TaskStatus.ACTIVE && (it.postponeCount >= 2 || it.isFrog) }
            .sortedWith(compareByDescending<TaskEntity> { it.isFrog }.thenByDescending { it.postponeCount })
            .firstOrNull()

        val topWasteSink = ribbonSegments
            .filter { it.bucket == TimeBucket.WASTED_LEAK }
            .groupBy { it.title }
            .mapValues { (_, segs) -> segs.sumOf { it.durationMinutes } }
            .maxByOrNull { it.value }

        // --- 9. Rank & Deduplicate Candidate Insights (Top 3 Max) ---
        val candidates = mutableListOf<TimeLeakInsight>()

        // A. Avoidance Displacement (High-impact actionable)
        if (wasteMinutes >= 25 && topAvoidedTask != null) {
            val sinkName = topWasteSink?.key ?: "distracting apps"
            val sinkMins = topWasteSink?.value?.takeIf { it > 0 } ?: wasteMinutes
            val tagStr = if (topAvoidedTask.isFrog) "Frog" else "postponed ${topAvoidedTask.postponeCount}×"
            candidates.add(
                TimeLeakInsight(
                    id = "avoidance_${topAvoidedTask.id}",
                    category = "Avoidance Signal",
                    title = "'${topAvoidedTask.title}' stalled while ${formatDurationBrief(sinkMins)} leaked",
                    body = "Your $tagStr task is still open while time went to $sinkName. A 5-minute doorway sprint breaks the freeze.",
                    severityScore = 92f + (sinkMins / 6f).coerceAtMost(20f),
                    accentBucket = TimeBucket.WASTED_LEAK,
                    actionLabel = "5m Start",
                    action = InsightAction.StartDoorwayFocus(topAvoidedTask.id, topAvoidedTask.title)
                )
            )
        }

        // B. High-Energy Peak Waste
        if (peakWasteMinutes >= 15) {
            candidates.add(
                TimeLeakInsight(
                    id = "peak_waste",
                    category = "Peak Window Leak",
                    title = "${formatDurationBrief(peakWasteMinutes)} leaked during high-energy Peak",
                    body = if (peakFocusMinutes > 0) {
                        "Peak Leverage is $peakLeveragePct% (${formatDurationBrief(peakFocusMinutes)} Focus vs ${formatDurationBrief(peakWasteMinutes)} Leak). Guarding peak hours yields the biggest return."
                    } else {
                        "Your highest biological clarity went to distracting apps instead of deep work."
                    },
                    severityScore = 88f + (peakWasteMinutes / 5f).coerceAtMost(20f),
                    accentBucket = TimeBucket.WASTED_LEAK,
                    actionLabel = "HyperFocus",
                    action = InsightAction.OpenHyperFocus
                )
            )
        }

        // C. Post-Focus Dopamine Crash
        if (postFocusCrashCount >= 2 || (selection.isSingleDay && postFocusCrashMinutes >= 15)) {
            candidates.add(
                TimeLeakInsight(
                    id = "post_focus_crash",
                    category = "Post-Focus Crash",
                    title = "${formatDurationBrief(postFocusCrashMinutes)} leaked right after deep work",
                    body = "Detected $postFocusCrashCount ${if (postFocusCrashCount == 1) "sprint" else "sprints"} followed within 15m by scrolling. Chaining a 5m physical reset prevents dopamine rebound.",
                    severityScore = 84f + postFocusCrashCount * 4f,
                    accentBucket = TimeBucket.WASTED_LEAK,
                    actionLabel = "5m Break",
                    action = InsightAction.StartBreakTimer(5)
                )
            )
        }

        // D. Recurring Danger Hour
        if (dangerHourLabel != null && dangerSharePct >= 30) {
            candidates.add(
                TimeLeakInsight(
                    id = "danger_hour",
                    category = "Danger Hour",
                    title = "$dangerHourLabel accounts for $dangerSharePct% of your leaks",
                    body = "This cluster falls in your ${dangerPhaseLabel ?: "recurring low-guard"} window. Enable HyperFocus or schedule a planned break here.",
                    severityScore = 80f + (dangerSharePct / 5f),
                    accentBucket = TimeBucket.WASTED_LEAK,
                    actionLabel = "Guard Window",
                    action = InsightAction.OpenHyperFocus
                )
            )
        }

        // E. Sleep -> Next-Day Leak Correlation (Multi-day)
        if (sleepWasteIncreasePct != null && sleepWasteIncreasePct >= 20 && shortSleepAvgWaste != null) {
            candidates.add(
                TimeLeakInsight(
                    id = "sleep_waste_corr",
                    category = "Sleep → Leaks",
                    title = "Nights under 6.5h averaged +$sleepWasteIncreasePct% more leaks",
                    body = "Short-sleep days averaged ${formatDurationBrief(shortSleepAvgWaste)} of leaks vs ${formatDurationBrief(goodSleepAvgWaste ?: 0)} after 7h+ sleep.",
                    severityScore = 78f + (sleepWasteIncreasePct / 8f).coerceAtMost(15f),
                    accentBucket = TimeBucket.SLEEP_RECOVERY
                )
            )
        }

        // F. Smart Blind-Spot Gap Suggestion (Single day)
        val topGapGuess = smartGapGuesses.values
            .filter { it.durationMinutes >= 45 }
            .maxByOrNull { it.durationMinutes * (0.5f + it.confidence) }
        if (selection.isSingleDay && topGapGuess != null) {
            val rangeStr = "${formatShortTime(topGapGuess.gapStartMillis, zoneId)}–${formatShortTime(topGapGuess.gapEndMillis, zoneId)}"
            candidates.add(
                TimeLeakInsight(
                    id = "gap_${topGapGuess.gapStartMillis}",
                    category = "Blind Spot",
                    title = "$rangeStr (${formatDurationBrief(topGapGuess.durationMinutes)}) looks like ${topGapGuess.suggestedLabel}",
                    body = "${topGapGuess.reason}. Confirm in 1 tap so your awake ledger stays accurate.",
                    severityScore = 74f + (topGapGuess.durationMinutes / 12f).coerceAtMost(14f),
                    accentBucket = TimeBucket.INVISIBLE,
                    actionLabel = "Confirm",
                    action = InsightAction.TagGap(
                        startMillis = topGapGuess.gapStartMillis,
                        endMillis = topGapGuess.gapEndMillis,
                        suggestedBucket = topGapGuess.suggestedBucket,
                        suggestedLabel = topGapGuess.suggestedLabel,
                        taskId = topGapGuess.taskId
                    )
                )
            )
        }

        // G. Fragmented Focus Diagnosis
        if (fragmentedCount >= 3 && avgFocusBlock in 1..18 && focusMinutes >= 25) {
            candidates.add(
                TimeLeakInsight(
                    id = "fragmented_focus",
                    category = "Focus Continuity",
                    title = "Focus split into short ${avgFocusBlock}m bursts",
                    body = "$fragmentedCount sessions ended under 15m (longest ${longestFocusBlock}m). Protecting one 25m sprint will feel noticeably calmer.",
                    severityScore = 72f,
                    accentBucket = TimeBucket.DEEP_FOCUS,
                    actionLabel = "Details",
                    action = InsightAction.OpenCalibrationDetails
                )
            )
        }

        // H. Goal Alignment / Peak Leverage Positive Signal
        if (totalSessionMinutes >= 25) {
            candidates.add(
                TimeLeakInsight(
                    id = "goal_alignment",
                    category = "Goal Alignment",
                    title = "$goalAlignmentPct% of Deep Focus went to active Goals & Frogs",
                    body = if (paceVsBaselineLabel != null) {
                        "$paceVsBaselineLabel · ${formatDurationBrief(goalFocusedMinutes)} of ${formatDurationBrief(totalSessionMinutes)} focus aligned."
                    } else if (peakFocusMinutes > 0) {
                        "Peak Leverage: $peakLeveragePct% (${formatDurationBrief(peakFocusMinutes)} deep work during high-energy hours)."
                    } else {
                        "${formatDurationBrief(goalFocusedMinutes)} invested in your highest-leverage outcomes."
                    },
                    severityScore = if (goalAlignmentPct < 40) 76f else 64f,
                    accentBucket = TimeBucket.DEEP_FOCUS,
                    actionLabel = "Details",
                    action = InsightAction.OpenCalibrationDetails
                )
            )
        } else if (paceVsBaselineLabel != null) {
            candidates.add(
                TimeLeakInsight(
                    id = "pace_baseline",
                    category = "Daily Pace",
                    title = paceVsBaselineLabel,
                    body = "Compared against your trailing 14-day progress at this same hour of the day.",
                    severityScore = 62f,
                    accentBucket = TimeBucket.DEEP_FOCUS
                )
            )
        }

        // I. Low-Energy Grind Warning
        if (lowEnergyGrindMinutes >= 35) {
            candidates.add(
                TimeLeakInsight(
                    id = "low_energy_grind",
                    category = "Energy Mismatch",
                    title = "${formatDurationBrief(lowEnergyGrindMinutes)} of heavy work in low energy",
                    body = "High-effort focus ran below 42% Borbely readiness. Moving demanding tasks to your peak window cuts friction.",
                    severityScore = 68f,
                    accentBucket = TimeBucket.LIFE_ROUTINE,
                    actionLabel = "Details",
                    action = InsightAction.OpenCalibrationDetails
                )
            )
        }

        // Fallback calm empty-state insight if day just started
        if (candidates.isEmpty()) {
            val body = if (invisibleMinutes >= 60) {
                "${formatDurationBrief(invisibleMinutes)} of awake time isn't categorized yet. Tap any stretch on the ribbon or use + Log."
            } else {
                "Your day is freshly underway. Start a focus sprint or confirm your morning check-ins to build live insights."
            }
            candidates.add(
                TimeLeakInsight(
                    id = "calm_baseline",
                    category = "Time Pulse",
                    title = "Clean slate — ready for high-clarity work",
                    body = body,
                    severityScore = 40f,
                    accentBucket = TimeBucket.DEEP_FOCUS
                )
            )
        }

        val rankedInsights = candidates
            .distinctBy { it.id }
            .sortedByDescending { it.severityScore }
            .take(3)

        val details = TimeIntelligenceDetails(
            goalAlignmentPercent = goalAlignmentPct,
            goalFocusedMinutes = goalFocusedMinutes,
            totalFocusedMinutes = totalSessionMinutes,
            dangerHourLabel = dangerHourLabel,
            dangerHourPhaseLabel = dangerPhaseLabel,
            dangerHourSharePercent = dangerSharePct,
            postFocusCrashCount = postFocusCrashCount,
            postFocusCrashMinutes = postFocusCrashMinutes,
            peakLeveragePercent = peakLeveragePct,
            peakFocusMinutes = peakFocusMinutes,
            peakWasteMinutes = peakWasteMinutes,
            lowEnergyGrindMinutes = lowEnergyGrindMinutes,
            avgFocusBlockMinutes = avgFocusBlock,
            longestFocusBlockMinutes = longestFocusBlock,
            fragmentedSessionCount = fragmentedCount,
            shortSleepAvgWasteMinutes = shortSleepAvgWaste,
            goodSleepAvgWasteMinutes = goodSleepAvgWaste,
            sleepWasteIncreasePercent = sleepWasteIncreasePct,
            paceVsBaselineLabel = paceVsBaselineLabel,
            weightedSmape = weightedSmape,
            smapeGrade = smapeGrade,
            planningCalibrationFactor = planningCalibrationFactor,
            pauseResumeCount = pauses,
            appSwitchCount = appSwitches,
            interruptionBurstCount = bursts
        )

        return rankedInsights to details
    }

    /**
     * Compact JSON object embedded into existing `calibrateAiCoach` weekly telemetry prompt
     * so Gemini BYOK gets full 7-day 5-bucket + behavioral pattern visibility with zero extra API calls.
     */
    fun buildTimeUsage7dJson(report7d: TimeUsageReport): JSONObject {
        val d = report7d.intelligenceDetails
        return JSONObject().apply {
            put("deepFocusMinutes", report7d.minutesOf(TimeBucket.DEEP_FOCUS))
            put("sleepRecoveryMinutes", report7d.minutesOf(TimeBucket.SLEEP_RECOVERY))
            put("lifeRoutineMinutes", report7d.minutesOf(TimeBucket.LIFE_ROUTINE))
            put("wastedLeakMinutes", report7d.minutesOf(TimeBucket.WASTED_LEAK))
            put("invisibleMinutes", report7d.minutesOf(TimeBucket.INVISIBLE))
            put("goalAlignmentPct", d.goalAlignmentPercent)
            put("peakLeveragePct", d.peakLeveragePercent)
            put("highEnergyWasteMinutes", d.peakWasteMinutes)
            put("postFocusCrashCount", d.postFocusCrashCount)
            d.dangerHourLabel?.let { put("dangerHourWindow", it) }
            d.sleepWasteIncreasePercent?.let { put("shortSleepWasteIncreasePct", it) }
            val topLeaks = JSONArray()
            report7d.topSinks
                .filter { it.bucket == TimeBucket.WASTED_LEAK }
                .take(4)
                .forEach { sink ->
                    topLeaks.put(JSONObject().apply {
                        put("label", sink.label)
                        put("minutes", sink.totalMinutes)
                    })
                }
            put("topWasteSinks", topLeaks)
        }
    }

    internal fun parseSnapshotIntervals(intervalsJson: String): List<Pair<Long, Long>> {
        if (intervalsJson.isBlank() || intervalsJson == "[]") return emptyList()
        return runCatching {
            val arr = JSONArray(intervalsJson)
            buildList {
                for (i in 0 until arr.length()) {
                    val pair = arr.optJSONArray(i) ?: continue
                    if (pair.length() >= 2) {
                        val s = pair.optLong(0, 0L)
                        val e = pair.optLong(1, 0L)
                        if (s > 0L && e > s) add(s to e)
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun accumulateHourlyOverlap(
        startMs: Long,
        endMs: Long,
        zoneId: ZoneId,
        hourlyBuckets: LongArray
    ) {
        if (endMs <= startMs) return
        var cursor = startMs
        while (cursor < endMs) {
            val zdt = Instant.ofEpochMilli(cursor).atZone(zoneId)
            val hour = zdt.hour.coerceIn(0, 23)
            val nextHourStart = zdt.truncatedTo(java.time.temporal.ChronoUnit.HOURS)
                .plusHours(1)
                .toInstant()
                .toEpochMilli()
            val segEnd = minOf(endMs, nextHourStart)
            hourlyBuckets[hour] += (segEnd - cursor).coerceAtLeast(0L)
            cursor = segEnd.coerceAtLeast(cursor + 1L)
        }
    }

    private fun formatHourShort(hour24: Int): String {
        val h = ((hour24 % 24) + 24) % 24
        return when {
            h == 0 -> "12 AM"
            h < 12 -> "$h AM"
            h == 12 -> "12 PM"
            else -> "${h - 12} PM"
        }
    }

    private fun formatShortTime(millis: Long, zoneId: ZoneId): String =
        Instant.ofEpochMilli(millis).atZone(zoneId).format(shortTimeFormatter)

    private fun classifyHourPhaseLabel(hour: Int, prefs: UserPreferences): String {
        val peakStart = if (prefs.effectivePeakStart in 0..23) prefs.effectivePeakStart else prefs.peakEnergyStart
        val peakEnd = if (prefs.effectivePeakEnd in 0..23) prefs.effectivePeakEnd else prefs.peakEnergyEnd
        val sleepHour = prefs.sleepHour.coerceIn(18, 23)
        return when {
            hour in peakStart until peakEnd -> "Morning Peak"
            hour in 13..15 -> "Post-Lunch Dip"
            hour >= sleepHour - 2 -> "Evening Wind-Down"
            hour in 16..18 -> "Late-Afternoon Rebound"
            else -> "Daytime"
        }
    }

    private data class Quad<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)
}
