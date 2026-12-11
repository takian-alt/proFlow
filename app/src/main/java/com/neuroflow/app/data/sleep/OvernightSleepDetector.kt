package com.neuroflow.app.data.sleep

import com.neuroflow.app.data.local.UserPreferences
import com.neuroflow.app.data.local.entity.SleepLogEntity
import com.neuroflow.app.data.usage.RawUsageEvent
import com.neuroflow.app.data.usage.UsageTimelineAnalyzer
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

enum class SleepDetectionConfidence(val label: String) {
    HIGH("High confidence"),
    MEDIUM("Estimated"),
    LOW("Low confidence")
}

data class DetectedOvernightSleep(
    val detectedBedtimeMillis: Long,
    val detectedWakeMillis: Long,
    val rawLastEveningActivityMillis: Long,
    val rawFirstMorningActivityMillis: Long,
    val durationMinutes: Int,
    val ignoredBriefChecksCount: Int,
    val confidence: SleepDetectionConfidence,
    val evidencePill: String,
    val evidenceSummary: String
) {
    fun bedtimeHour(zoneId: ZoneId = ZoneId.systemDefault()): Int =
        Instant.ofEpochMilli(detectedBedtimeMillis).atZone(zoneId).hour

    fun bedtimeMinute(zoneId: ZoneId = ZoneId.systemDefault()): Int =
        Instant.ofEpochMilli(detectedBedtimeMillis).atZone(zoneId).minute

    fun wakeHour(zoneId: ZoneId = ZoneId.systemDefault()): Int =
        Instant.ofEpochMilli(detectedWakeMillis).atZone(zoneId).hour

    fun wakeMinute(zoneId: ZoneId = ZoneId.systemDefault()): Int =
        Instant.ofEpochMilli(detectedWakeMillis).atZone(zoneId).minute
}

data class SleepScheduleShiftProposal(
    val suggestedSleepHour: Int,
    val suggestedWakeHour: Int,
    val shiftedNightCount: Int,
    val averageBedtimeDeltaMinutes: Int,
    val averageWakeDeltaMinutes: Int,
    val summaryText: String
)

/**
 * Pure-Kotlin Usage-Aware Overnight Sleep Detector & Schedule Drift Analyzer.
 *
 * Uses reconstructed phone activity intervals from [UsageTimelineAnalyzer] to:
 * 1. Identify the primary overnight quiet gap (2.5h..15h) instead of assuming a static 11 PM schedule.
 * 2. Ignore brief accidental midnight phone checks (< 5 minutes) flanked by long quiet windows
 *    (>= 45 minutes) so a 90-second clock check at 3 AM never splits your night in half, while
 *    sustained late-night phone use (>= 5 minutes) accurately pushes bedtime later.
 * 3. Detect consistent 3+ night schedule drift (>= 45 minutes) and propose a 1-tap schedule update.
 */
object OvernightSleepDetector {

    const val SOURCE_AUTO_USAGE_ESTIMATE = "AUTO_USAGE_ESTIMATE"
    const val SOURCE_AUTO_DEFAULT = "AUTO_DEFAULT"

    const val BRIEF_CHECK_MAX_MILLIS = 5 * 60_000L
    const val FLANKING_QUIET_MIN_MILLIS = 45 * 60_000L
    const val ACTIVE_BURST_MERGE_GAP_MILLIS = 3 * 60_000L
    const val MIN_SLEEP_GAP_MILLIS = 150 * 60_000L // 2.5 hours
    const val MAX_SLEEP_GAP_MILLIS = 15 * 60 * 60_000L // 15 hours
    const val SCHEDULE_SHIFT_MIN_NIGHTS = 3
    const val SCHEDULE_SHIFT_THRESHOLD_MINUTES = 45
    const val SCHEDULE_SHIFT_DISMISS_COOLDOWN_MILLIS = 7L * 24 * 60 * 60_000L

    private val TIME_FMT = DateTimeFormatter.ofPattern("h:mm a", Locale.US)

    fun isAutoEstimatedSource(source: String): Boolean =
        source.equals(SOURCE_AUTO_DEFAULT, ignoreCase = true) ||
            source.equals(SOURCE_AUTO_USAGE_ESTIMATE, ignoreCase = true)

    fun isConfirmedSleepSource(source: String): Boolean = !isAutoEstimatedSource(source)

    /**
     * Detects the main overnight sleep window ending on [targetWakeDate] from raw [UsageEvents].
     *
     * Returns `null` if there is insufficient phone telemetry (e.g., no evening activity observed
     * or no valid >= 2.5h overnight rest gap), allowing callers to fall back gracefully to defaults.
     */
    fun detectOvernightSleep(
        events: List<RawUsageEvent>,
        targetWakeDate: LocalDate,
        nowMillis: Long,
        zoneId: ZoneId = ZoneId.systemDefault(),
        excludedSystemPackages: Set<String> = UsageTimelineAnalyzer.TRANSIENT_OVERLAY_PACKAGES
    ): DetectedOvernightSleep? {
        val eveningStart = targetWakeDate.minusDays(1)
            .atTime(LocalTime.of(18, 0))
            .atZone(zoneId)
            .toInstant()
            .toEpochMilli()
        val afternoonCutoff = targetWakeDate
            .atTime(LocalTime.of(14, 0))
            .atZone(zoneId)
            .toInstant()
            .toEpochMilli()
        val earliestMorningWake = targetWakeDate
            .atTime(LocalTime.of(3, 30))
            .atZone(zoneId)
            .toInstant()
            .toEpochMilli()
        val latestBedtimeStart = targetWakeDate
            .atTime(LocalTime.of(9, 0))
            .atZone(zoneId)
            .toInstant()
            .toEpochMilli()

        val windowEnd = minOf(nowMillis, afternoonCutoff)
        if (windowEnd <= eveningStart + MIN_SLEEP_GAP_MILLIS) return null

        // Reconstruct true active screen-on intervals across all user apps + launchers
        val intervalsByPkg = UsageTimelineAnalyzer.reconstructIntervals(
            events = events,
            windowStartMillis = eveningStart,
            windowEndMillis = windowEnd,
            excludedPackages = excludedSystemPackages,
            maxUnclosedTailMillis = 30 * 60_000L,
            isScreenCurrentlyActive = false,
            maxSeedAgeMillis = UsageTimelineAnalyzer.PRE_WINDOW_SEED_LOOKBACK_MS
        )

        // Flatten and coalesce active bursts separated by <= 3 minutes
        val allSpans = intervalsByPkg.values.flatten().sortedBy { it.first }
        if (allSpans.isEmpty()) return null

        val activeBursts = mutableListOf<Pair<Long, Long>>()
        for ((s, e) in allSpans) {
            val last = activeBursts.lastOrNull()
            if (last != null && s <= last.second + ACTIVE_BURST_MERGE_GAP_MILLIS) {
                activeBursts[activeBursts.lastIndex] = last.first to maxOf(last.second, e)
            } else {
                activeBursts.add(s to e)
            }
        }

        // Filter out brief (< 5 min) isolated midnight phone checks flanked by >= 45 min quiet gaps
        val filteredBursts = activeBursts.toMutableList()
        var ignoredChecks = 0
        var changed = true
        while (changed && filteredBursts.size >= 2) {
            changed = false
            var idx = 1
            while (idx < filteredBursts.size) {
                val burst = filteredBursts[idx]
                val burstDur = burst.second - burst.first
                val prevEnd = filteredBursts[idx - 1].second
                val nextStart = if (idx + 1 < filteredBursts.size) filteredBursts[idx + 1].first else windowEnd

                val gapBefore = burst.first - prevEnd
                val gapAfter = nextStart - burst.second
                val isMiddleCheck = idx + 1 < filteredBursts.size
                val isTrailingMidnightCheck = !isMiddleCheck && (windowEnd - burst.second) >= FLANKING_QUIET_MIN_MILLIS

                if (burstDur < BRIEF_CHECK_MAX_MILLIS &&
                    gapBefore >= FLANKING_QUIET_MIN_MILLIS &&
                    gapAfter >= FLANKING_QUIET_MIN_MILLIS &&
                    (isMiddleCheck || isTrailingMidnightCheck)
                ) {
                    filteredBursts.removeAt(idx)
                    ignoredChecks++
                    changed = true
                } else {
                    idx++
                }
            }
        }

        data class QuietGap(
            val startMs: Long,
            val endMs: Long,
            val hasObservedMorningWakeBurst: Boolean
        ) {
            val durationMs: Long get() = endMs - startMs
        }

        val candidateGaps = mutableListOf<QuietGap>()

        // Gaps between consecutive remaining active bursts
        for (i in 0 until filteredBursts.lastIndex) {
            val gapStart = filteredBursts[i].second
            val gapEnd = filteredBursts[i + 1].first
            if (gapStart <= latestBedtimeStart &&
                gapEnd >= earliestMorningWake &&
                gapEnd - gapStart in MIN_SLEEP_GAP_MILLIS..MAX_SLEEP_GAP_MILLIS
            ) {
                candidateGaps.add(QuietGap(gapStart, gapEnd, hasObservedMorningWakeBurst = true))
            }
        }

        // Trailing quiet gap up to windowEnd (e.g. user just unlocked phone and opened NeuroFlow right now)
        val lastBurst = filteredBursts.last()
        val trailingGapMs = windowEnd - lastBurst.second
        if (lastBurst.second <= latestBedtimeStart &&
            windowEnd >= earliestMorningWake &&
            trailingGapMs in MIN_SLEEP_GAP_MILLIS..MAX_SLEEP_GAP_MILLIS
        ) {
            candidateGaps.add(QuietGap(lastBurst.second, windowEnd, hasObservedMorningWakeBurst = false))
        }

        if (candidateGaps.isEmpty()) return null

        // Score candidates: primary criterion is longest duration, with slight preference for
        // gaps overlapping core nocturnal hours (00:00..06:00) and observed morning wake bursts.
        val coreNightStart = targetWakeDate.atTime(LocalTime.of(0, 0)).atZone(zoneId).toInstant().toEpochMilli()
        val coreNightEnd = targetWakeDate.atTime(LocalTime.of(6, 0)).atZone(zoneId).toInstant().toEpochMilli()

        val bestGap = candidateGaps.maxByOrNull { gap ->
            val coreOverlapMs = (minOf(gap.endMs, coreNightEnd) - maxOf(gap.startMs, coreNightStart)).coerceAtLeast(0L)
            val morningBonusMs = if (gap.hasObservedMorningWakeBurst) 15 * 60_000L else 0L
            gap.durationMs + (coreOverlapMs / 4L) + morningBonusMs
        } ?: return null

        val roundedBed = roundToNearest5Minutes(bestGap.startMs)
        val roundedWake = roundToNearest5Minutes(bestGap.endMs).coerceAtMost(nowMillis)
        val safeWake = if (roundedWake <= roundedBed + 60 * 60_000L) bestGap.endMs else roundedWake
        val durationMins = ((safeWake - roundedBed) / 60_000L).toInt().coerceAtLeast(150)

        val confidence = when {
            bestGap.hasObservedMorningWakeBurst && durationMins >= 240 && ignoredChecks <= 2 ->
                SleepDetectionConfidence.HIGH
            durationMins >= 180 -> SleepDetectionConfidence.MEDIUM
            else -> SleepDetectionConfidence.LOW
        }

        val lastActiveLabel = formatClock(roundedBed, zoneId)
        val pill = when {
            ignoredChecks == 1 -> "PHONE DETECTED · 1 BRIEF CHECK IGNORED"
            ignoredChecks > 1 -> "PHONE DETECTED · $ignoredChecks BRIEF CHECKS IGNORED"
            confidence == SleepDetectionConfidence.HIGH -> "PHONE DETECTED · HIGH CONFIDENCE"
            else -> "PHONE DETECTED"
        }
        val summary = when {
            ignoredChecks == 1 -> "Detected from phone rest · Last active $lastActiveLabel · 1 quick check ignored"
            ignoredChecks > 1 -> "Detected from phone rest · Last active $lastActiveLabel · $ignoredChecks quick checks ignored"
            else -> "Detected from phone rest · Last active $lastActiveLabel"
        }

        return DetectedOvernightSleep(
            detectedBedtimeMillis = roundedBed,
            detectedWakeMillis = safeWake,
            rawLastEveningActivityMillis = bestGap.startMs,
            rawFirstMorningActivityMillis = bestGap.endMs,
            durationMinutes = durationMins,
            ignoredBriefChecksCount = ignoredChecks,
            confidence = confidence,
            evidencePill = pill,
            evidenceSummary = summary
        )
    }

    /**
     * Evaluates recent nocturnal sleep logs (confirmed MANUAL, HEALTH_CONNECT, and
     * AUTO_USAGE_ESTIMATE — excluding blind AUTO_DEFAULT stamps) to detect whether the user's
     * real bedtime or wake time has shifted by >= 45 minutes for 3+ nights.
     */
    fun evaluateScheduleShiftProposal(
        sleepLogs: List<SleepLogEntity>,
        prefs: UserPreferences,
        nowMillis: Long,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): SleepScheduleShiftProposal? {
        if (!prefs.usageSmartSleepEnabled) return null
        if (prefs.sleepScheduleShiftDismissedUntilMillis > nowMillis) return null

        val sevenDaysAgo = nowMillis - 7L * 24 * 60 * 60_000L
        // Keep one primary nocturnal log (>= 3h) per wake date from the past 7 days
        val recentNights = sleepLogs
            .filter {
                !it.source.equals(SOURCE_AUTO_DEFAULT, ignoreCase = true) &&
                    it.endAt in sevenDaysAgo..nowMillis &&
                    it.durationMinutes >= 180
            }
            .groupBy { Instant.ofEpochMilli(it.endAt).atZone(zoneId).toLocalDate() }
            .values
            .mapNotNull { dayLogs -> dayLogs.maxByOrNull { it.durationMinutes } }
            .sortedByDescending { it.endAt }
            .take(5)

        if (recentNights.size < SCHEDULE_SHIFT_MIN_NIGHTS) return null

        val savedBedMin = prefs.sleepHour.coerceIn(0, 23) * 60
        val savedWakeMin = prefs.wakeUpHour.coerceIn(0, 23) * 60

        val bedMins = recentNights.map { log ->
            val z = Instant.ofEpochMilli(log.startAt).atZone(zoneId)
            z.hour * 60 + z.minute
        }
        val wakeMins = recentNights.map { log ->
            val z = Instant.ofEpochMilli(log.endAt).atZone(zoneId)
            z.hour * 60 + z.minute
        }

        val bedDeltas = bedMins.map { signedCircularDeltaMinutes(it, savedBedMin) }
        val wakeDeltas = wakeMins.map { signedCircularDeltaMinutes(it, savedWakeMin) }

        val shiftedBedLate = bedDeltas.count { it >= SCHEDULE_SHIFT_THRESHOLD_MINUTES }
        val shiftedBedEarly = bedDeltas.count { it <= -SCHEDULE_SHIFT_THRESHOLD_MINUTES }
        val shiftedWakeLate = wakeDeltas.count { it >= SCHEDULE_SHIFT_THRESHOLD_MINUTES }
        val shiftedWakeEarly = wakeDeltas.count { it <= -SCHEDULE_SHIFT_THRESHOLD_MINUTES }

        val consistentShiftedNights = maxOf(
            shiftedBedLate,
            shiftedBedEarly,
            shiftedWakeLate,
            shiftedWakeEarly
        )
        if (consistentShiftedNights < SCHEDULE_SHIFT_MIN_NIGHTS) return null

        val avgBedMin = circularMeanMinuteOfDay(bedMins)
        val avgWakeMin = circularMeanMinuteOfDay(wakeMins)
        val avgBedDelta = signedCircularDeltaMinutes(avgBedMin, savedBedMin)
        val avgWakeDelta = signedCircularDeltaMinutes(avgWakeMin, savedWakeMin)

        val suggestedSleepHour = if (abs(avgBedDelta) >= SCHEDULE_SHIFT_THRESHOLD_MINUTES) {
            ((avgBedMin + 30) / 60) % 24
        } else {
            prefs.sleepHour.coerceIn(0, 23)
        }
        val suggestedWakeHour = if (abs(avgWakeDelta) >= SCHEDULE_SHIFT_THRESHOLD_MINUTES) {
            ((avgWakeMin + 30) / 60) % 24
        } else {
            prefs.wakeUpHour.coerceIn(0, 23)
        }

        if (suggestedSleepHour == prefs.sleepHour && suggestedWakeHour == prefs.wakeUpHour) {
            return null
        }

        val bedLabel = formatHour(suggestedSleepHour)
        val wakeLabel = formatHour(suggestedWakeHour)
        val summary = "You've averaged $bedLabel – $wakeLabel over ${recentNights.size} nights. Update your target sleep schedule?"

        return SleepScheduleShiftProposal(
            suggestedSleepHour = suggestedSleepHour,
            suggestedWakeHour = suggestedWakeHour,
            shiftedNightCount = consistentShiftedNights,
            averageBedtimeDeltaMinutes = avgBedDelta,
            averageWakeDeltaMinutes = avgWakeDelta,
            summaryText = summary
        )
    }

    internal fun roundToNearest5Minutes(epochMillis: Long): Long {
        val fiveMinMs = 5 * 60_000L
        return ((epochMillis + fiveMinMs / 2L) / fiveMinMs) * fiveMinMs
    }

    internal fun signedCircularDeltaMinutes(actualMin: Int, targetMin: Int): Int {
        var diff = (actualMin - targetMin) % 1440
        if (diff > 720) diff -= 1440
        if (diff < -720) diff += 1440
        return diff
    }

    internal fun circularMeanMinuteOfDay(minutes: List<Int>): Int {
        if (minutes.isEmpty()) return 0
        var sumSin = 0.0
        var sumCos = 0.0
        for (m in minutes) {
            val angle = (m / 1440.0) * 2.0 * Math.PI
            sumSin += sin(angle)
            sumCos += cos(angle)
        }
        var meanAngle = atan2(sumSin / minutes.size, sumCos / minutes.size)
        if (meanAngle < 0) meanAngle += 2.0 * Math.PI
        return ((meanAngle / (2.0 * Math.PI)) * 1440.0).roundToInt() % 1440
    }

    private fun formatClock(epochMillis: Long, zoneId: ZoneId): String =
        Instant.ofEpochMilli(epochMillis).atZone(zoneId).format(TIME_FMT)

    private fun formatHour(hour: Int): String {
        val h = hour.coerceIn(0, 23)
        return when {
            h == 0 -> "12:00 AM"
            h < 12 -> "$h:00 AM"
            h == 12 -> "12:00 PM"
            else -> "${h - 12}:00 PM"
        }
    }
}
