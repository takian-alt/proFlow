package com.neuroflow.app.domain.ml

import com.neuroflow.app.data.local.entity.TaskEntity
import com.neuroflow.app.domain.model.TaskTimeWindow
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

enum class TimeBucket(val label: String) {
    MORNING("Morning"),
    MIDDAY_AFTERNOON("Afternoon"),
    EVENING("Evening"),
    NIGHT("Night");

    companion object {
        fun fromHour(hour: Int): TimeBucket = when (hour.coerceIn(0, 23)) {
            in 5..11 -> MORNING
            in 12..16 -> MIDDAY_AFTERNOON
            in 17..20 -> EVENING
            else -> NIGHT
        }
    }
}

enum class TimeWindowSource {
    EXPLICIT,
    KEYWORD,
    LEARNED_PRIOR,
    NONE
}

data class TimeWindowResolution(
    val window: TaskTimeWindow,
    val source: TimeWindowSource,
    val isInWindow: Boolean,
    val isClosingSoon: Boolean,
    val nextWindowStartMillis: Long?,
    val statusBadge: String? = null
)

/**
 * Resolves real-world daily time windows ("before evening / daylight", "evening only",
 * "morning", "afternoon", "night") from explicit user choices, task title/tag cues,
 * or learned Bayesian priors, and computes exact resurface timestamps today or tomorrow.
 */
object TaskTimeWindowResolver {

    private val DAYTIME_KEYWORDS = listOf(
        "before evening", "before dark", "daylight", "sunlight", "during the day",
        "daytime", "outside", "outdoor", "errand", "errands", "bank", "post office",
        "pharmacy", "grocery", "groceries", "hardware store", "dry cleaner",
        "dmv", "doctor", "dentist", "vet", "car wash", "parcel", "courier"
    )

    private val EVENING_KEYWORDS = listOf(
        "evening only", "this evening", "in the evening", "after work",
        "tonight", "dinner", "sunset", "evening walk", "evening"
    )

    private val MORNING_KEYWORDS = listOf(
        "early morning", "this morning", "morning", "breakfast", "sunrise",
        "before noon", "first thing"
    )

    private val AFTERNOON_KEYWORDS = listOf(
        "afternoon", "midday", "lunchtime", "lunch break"
    )

    private val NIGHT_KEYWORDS = listOf(
        "late night", "before bed", "bedtime", "night routine", "at night"
    )

    fun inferWindowFromKeywords(
        title: String,
        description: String = "",
        tags: String = "",
        contextTag: String = ""
    ): TaskTimeWindow? {
        val combined = buildString {
            append(title)
            if (description.isNotBlank()) {
                append(' ')
                append(description)
            }
            if (tags.isNotBlank()) {
                append(' ')
                append(tags)
            }
            if (contextTag.isNotBlank()) {
                append(' ')
                append(contextTag)
            }
        }.lowercase()

        if (combined.isBlank()) return null

        // Check specific time phrases first to avoid substring collisions (e.g. "before evening" vs "evening")
        if (containsAnyCue(combined, listOf("before evening", "before dark", "daylight", "sunlight", "daytime", "during the day"))) {
            return TaskTimeWindow.DAYTIME_BEFORE_EVENING
        }
        if (containsAnyCue(combined, NIGHT_KEYWORDS)) {
            return TaskTimeWindow.NIGHT
        }
        if (containsAnyCue(combined, EVENING_KEYWORDS)) {
            return TaskTimeWindow.EVENING_ONLY
        }
        if (containsAnyCue(combined, MORNING_KEYWORDS)) {
            return TaskTimeWindow.MORNING
        }
        if (containsAnyCue(combined, AFTERNOON_KEYWORDS)) {
            return TaskTimeWindow.AFTERNOON
        }
        if (containsAnyCue(combined, DAYTIME_KEYWORDS)) {
            return TaskTimeWindow.DAYTIME_BEFORE_EVENING
        }
        return null
    }

    fun resolveForTask(
        task: TaskEntity,
        nowMillis: Long,
        wakeHour: Int = 7,
        learnedWindow: TaskTimeWindow? = null,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): TimeWindowResolution {
        val hasExplicitClockSchedule = task.scheduledTime != null && (
            task.scheduledTime >= com.neuroflow.app.data.local.entity.ONE_DAY_MILLIS ||
                task.scheduledDate != null ||
                task.habitDate != null ||
                task.isScheduleLocked
            )
        val (window, source) = when {
            task.timeWindow != TaskTimeWindow.ANYTIME -> task.timeWindow to TimeWindowSource.EXPLICIT
            hasExplicitClockSchedule -> TaskTimeWindow.ANYTIME to TimeWindowSource.NONE
            else -> {
                val keywordWindow = inferWindowFromKeywords(
                    title = task.title,
                    description = task.description,
                    tags = task.tags,
                    contextTag = task.contextTag
                )
                when {
                    keywordWindow != null -> keywordWindow to TimeWindowSource.KEYWORD
                    learnedWindow != null && learnedWindow != TaskTimeWindow.ANYTIME ->
                        learnedWindow to TimeWindowSource.LEARNED_PRIOR
                    else -> TaskTimeWindow.ANYTIME to TimeWindowSource.NONE
                }
            }
        }
        return evaluateWindow(
            window = window,
            source = source,
            nowMillis = nowMillis,
            wakeHour = wakeHour,
            zoneId = zoneId
        )
    }

    fun evaluateWindow(
        window: TaskTimeWindow,
        source: TimeWindowSource,
        nowMillis: Long,
        wakeHour: Int = 7,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): TimeWindowResolution {
        if (window == TaskTimeWindow.ANYTIME) {
            return TimeWindowResolution(
                window = TaskTimeWindow.ANYTIME,
                source = source,
                isInWindow = true,
                isClosingSoon = false,
                nextWindowStartMillis = null,
                statusBadge = null
            )
        }

        val zdt = Instant.ofEpochMilli(nowMillis).atZone(zoneId)
        val hour = zdt.hour
        val minuteOfDay = hour * 60 + zdt.minute
        val safeWake = wakeHour.coerceIn(5, 10)
        val today = zdt.toLocalDate()

        val (isInWindow, isClosingSoon) = when (window) {
            TaskTimeWindow.ANYTIME -> true to false
            TaskTimeWindow.MORNING -> {
                val startMin = safeWake * 60
                val endMin = 12 * 60
                val inWin = minuteOfDay in startMin until endMin
                val closing = inWin && (endMin - minuteOfDay) <= 90
                inWin to closing
            }
            TaskTimeWindow.DAYTIME_BEFORE_EVENING -> {
                val startMin = maxOf(6, safeWake) * 60
                val endMin = 18 * 60
                val inWin = minuteOfDay in startMin until endMin
                val closing = inWin && (endMin - minuteOfDay) <= 120
                inWin to closing
            }
            TaskTimeWindow.AFTERNOON -> {
                val startMin = 12 * 60
                val endMin = 17 * 60
                val inWin = minuteOfDay in startMin until endMin
                val closing = inWin && (endMin - minuteOfDay) <= 90
                inWin to closing
            }
            TaskTimeWindow.EVENING_ONLY -> {
                val startMin = 17 * 60
                val endMin = 22 * 60
                val inWin = minuteOfDay in startMin until endMin
                val closing = inWin && (endMin - minuteOfDay) <= 90
                inWin to closing
            }
            TaskTimeWindow.NIGHT -> {
                val inLate = minuteOfDay >= 20 * 60
                val inPreDawn = minuteOfDay < 4 * 60
                val inWin = inLate || inPreDawn
                val closing = inPreDawn && (4 * 60 - minuteOfDay) <= 60
                inWin to closing
            }
        }

        val nextStartMillis = if (isInWindow) {
            null
        } else {
            nextWindowStartMillis(
                window = window,
                nowMillis = nowMillis,
                wakeHour = safeWake,
                zoneId = zoneId,
                today = today,
                minuteOfDay = minuteOfDay
            )
        }

        val badge = when {
            !isInWindow && nextStartMillis != null -> {
                val nextDate = Instant.ofEpochMilli(nextStartMillis).atZone(zoneId).toLocalDate()
                val prefix = if (nextDate == today) "Today" else "Tomorrow"
                val nextTime = Instant.ofEpochMilli(nextStartMillis).atZone(zoneId).toLocalTime()
                "${window.shortLabel} · $prefix ${String.format(java.util.Locale.US, "%02d:%02d", nextTime.hour, nextTime.minute)}"
            }
            isClosingSoon -> "${window.shortLabel} · Closing soon"
            source == TimeWindowSource.EXPLICIT || source == TimeWindowSource.KEYWORD -> window.shortLabel
            else -> null
        }

        return TimeWindowResolution(
            window = window,
            source = source,
            isInWindow = isInWindow,
            isClosingSoon = isClosingSoon,
            nextWindowStartMillis = nextStartMillis,
            statusBadge = badge
        )
    }

    fun nextWindowStartMillis(
        window: TaskTimeWindow,
        nowMillis: Long,
        wakeHour: Int = 7,
        zoneId: ZoneId = ZoneId.systemDefault(),
        today: LocalDate = Instant.ofEpochMilli(nowMillis).atZone(zoneId).toLocalDate(),
        minuteOfDay: Int = Instant.ofEpochMilli(nowMillis).atZone(zoneId).let { it.hour * 60 + it.minute }
    ): Long? {
        val safeWake = wakeHour.coerceIn(5, 10)
        val (startHour, fallbackHour) = when (window) {
            TaskTimeWindow.ANYTIME -> return null
            TaskTimeWindow.MORNING -> safeWake to safeWake
            TaskTimeWindow.DAYTIME_BEFORE_EVENING -> maxOf(7, safeWake) to maxOf(7, safeWake)
            TaskTimeWindow.AFTERNOON -> 12 to 12
            TaskTimeWindow.EVENING_ONLY -> 17 to 17
            TaskTimeWindow.NIGHT -> 20 to 20
        }
        val targetDate = if (minuteOfDay < startHour * 60) today else today.plusDays(1)
        val targetHour = if (targetDate == today) startHour else fallbackHour
        return targetDate.atTime(LocalTime.of(targetHour, 0)).atZone(zoneId).toInstant().toEpochMilli()
    }

    private fun containsAnyCue(haystack: String, cues: List<String>): Boolean {
        return cues.any { cue ->
            if (' ' in cue) {
                haystack.contains(cue)
            } else {
                Regex("""\b${Regex.escape(cue)}\b""").containsMatchIn(haystack)
            }
        }
    }
}
