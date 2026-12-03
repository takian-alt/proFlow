package com.neuroflow.app.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.UUID

enum class ReminderCategory(
    val displayName: String,
    val shortLabel: String
) {
    EXAM("Exam", "Exam"),
    DEADLINE("Deadline", "Due"),
    APPOINTMENT("Appointment", "Appt"),
    TRAVEL("Travel", "Trip"),
    PERSONAL("Personal", "Note")
}

@Entity(tableName = "event_reminders")
data class EventReminderEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val title: String,
    val notes: String = "",
    val category: ReminderCategory = ReminderCategory.EXAM,
    /** Local start-of-day epoch millis for the reminder date. */
    val eventDateMillis: Long,
    /** Optional time-of-day offset in millis (0..86_399_999). Null means all-day (defaults alert anchor to 9:00 AM). */
    val eventTimeMillis: Long? = null,
    /** Comma-separated alert lead times in minutes (e.g. "1440,60" = 1 day & 1 hour before). */
    val alertOffsetsMinutes: String = "1440,60",
    val isCompleted: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

data class ReminderCountdownDisplay(
    val badgeText: String,
    val detailText: String,
    val isUrgent: Boolean,
    val isPast: Boolean
)

sealed class ReminderAlertSpec {
    data class BeforeMinutes(val minutes: Long) : ReminderAlertSpec()
    data class ExactTime(val epochMillis: Long) : ReminderAlertSpec()
}

fun ReminderAlertSpec.storageKey(): String = when (this) {
    is ReminderAlertSpec.BeforeMinutes -> "before_$minutes"
    is ReminderAlertSpec.ExactTime -> "exact_$epochMillis"
}

fun ReminderAlertSpec.resolveTriggerMillis(eventEpochMillis: Long): Long = when (this) {
    is ReminderAlertSpec.BeforeMinutes -> eventEpochMillis - minutes * 60_000L
    is ReminderAlertSpec.ExactTime -> epochMillis
}

fun ReminderAlertSpec.formatDisplayLabel(zoneId: ZoneId = ZoneId.systemDefault()): String = when (this) {
    is ReminderAlertSpec.BeforeMinutes -> when {
        minutes <= 0L -> "At event time"
        minutes % 10080L == 0L -> {
            val weeks = minutes / 10080L
            if (weeks == 1L) "1 week before" else "$weeks weeks before"
        }
        minutes % 1440L == 0L -> {
            val days = minutes / 1440L
            if (days == 1L) "1 day before" else "$days days before"
        }
        minutes % 60L == 0L -> {
            val hours = minutes / 60L
            if (hours == 1L) "1 hour before" else "$hours hours before"
        }
        minutes > 60L -> "${minutes / 60L}h ${minutes % 60L}m before"
        else -> "$minutes min before"
    }
    is ReminderAlertSpec.ExactTime -> {
        val zdt = Instant.ofEpochMilli(epochMillis).atZone(zoneId)
        zdt.format(DateTimeFormatter.ofPattern("MMM d · h:mm a"))
    }
}

fun serializeAlertSpecs(specs: Collection<ReminderAlertSpec>): String =
    specs
        .distinct()
        .sortedWith(
            compareBy<ReminderAlertSpec>(
                { if (it is ReminderAlertSpec.ExactTime) 1 else 0 },
                {
                    when (it) {
                        is ReminderAlertSpec.BeforeMinutes -> -it.minutes
                        is ReminderAlertSpec.ExactTime -> it.epochMillis
                    }
                }
            )
        )
        .joinToString(",") { spec ->
            when (spec) {
                is ReminderAlertSpec.BeforeMinutes -> spec.minutes.toString()
                is ReminderAlertSpec.ExactTime -> "at:${spec.epochMillis}"
            }
        }

fun EventReminderEntity.parsedAlertSpecs(): List<ReminderAlertSpec> =
    alertOffsetsMinutes
        .split(",")
        .mapNotNull { raw ->
            val token = raw.trim()
            when {
                token.isEmpty() -> null
                token.startsWith("at:") ->
                    token.removePrefix("at:").toLongOrNull()?.takeIf { it > 0L }?.let {
                        ReminderAlertSpec.ExactTime(it)
                    }
                else ->
                    token.toLongOrNull()?.takeIf { it >= 0L }?.let {
                        ReminderAlertSpec.BeforeMinutes(it)
                    }
            }
        }
        .distinct()
        .sortedWith(
            compareBy<ReminderAlertSpec>(
                { if (it is ReminderAlertSpec.ExactTime) 1 else 0 },
                {
                    when (it) {
                        is ReminderAlertSpec.BeforeMinutes -> -it.minutes
                        is ReminderAlertSpec.ExactTime -> it.epochMillis
                    }
                }
            )
        )

fun EventReminderEntity.parsedAlertOffsets(): List<Long> =
    parsedAlertSpecs()
        .filterIsInstance<ReminderAlertSpec.BeforeMinutes>()
        .map { it.minutes }
        .sortedDescending()

fun EventReminderEntity.resolveEventEpochMillis(
    zoneId: ZoneId = ZoneId.systemDefault()
): Long {
    val date = Instant.ofEpochMilli(eventDateMillis).atZone(zoneId).toLocalDate()
    val offset = eventTimeMillis?.let {
        if (it >= ONE_DAY_MILLIS) localTimeOfDayOffset(it) else it
    }
    return if (offset != null) {
        val totalSeconds = (offset / 1000L).toInt().coerceIn(0, 86_399)
        date.atTime(LocalTime.ofSecondOfDay(totalSeconds.toLong()))
            .atZone(zoneId)
            .toInstant()
            .toEpochMilli()
    } else {
        // All-day event reminder anchors notifications at 9:00 AM local time.
        date.atTime(LocalTime.of(9, 0))
            .atZone(zoneId)
            .toInstant()
            .toEpochMilli()
    }
}

fun EventReminderEntity.formatCountdown(
    nowMillis: Long = System.currentTimeMillis(),
    zoneId: ZoneId = ZoneId.systemDefault()
): ReminderCountdownDisplay {
    val nowZdt = Instant.ofEpochMilli(nowMillis).atZone(zoneId)
    val today: LocalDate = nowZdt.toLocalDate()
    val eventDate: LocalDate = Instant.ofEpochMilli(eventDateMillis).atZone(zoneId).toLocalDate()
    val dayDiff = ChronoUnit.DAYS.between(today, eventDate)

    val timeLabel = eventTimeMillis?.let { raw ->
        val offset = if (raw >= ONE_DAY_MILLIS) localTimeOfDayOffset(raw) else raw
        val totalMinutes = (offset / 60_000L).toInt().coerceIn(0, 1439)
        LocalTime.of(totalMinutes / 60, totalMinutes % 60)
            .format(DateTimeFormatter.ofPattern("h:mm a"))
    }
    val dateLabel = eventDate.format(DateTimeFormatter.ofPattern("EEE, MMM d"))
    val detailText = if (timeLabel != null) "$dateLabel · $timeLabel" else "$dateLabel · All day"

    val targetMillis = resolveEventEpochMillis(zoneId)
    val diffMinutes = ((targetMillis - nowMillis) / 60_000L)

    if (dayDiff < 0 || (dayDiff == 0L && eventTimeMillis != null && diffMinutes < -30)) {
        val daysAgo = kotlin.math.abs(dayDiff)
        val badge = when {
            daysAgo == 0L -> "Earlier today"
            daysAgo == 1L -> "Yesterday"
            else -> "${daysAgo}d ago"
        }
        return ReminderCountdownDisplay(
            badgeText = badge,
            detailText = detailText,
            isUrgent = true,
            isPast = true
        )
    }

    if (dayDiff == 0L) {
        val badge = when {
            eventTimeMillis == null -> "Today"
            diffMinutes <= 0L -> "Now"
            diffMinutes < 60L -> "In ${diffMinutes}m"
            else -> {
                val hours = (diffMinutes + 30L) / 60L
                "In ${hours}h"
            }
        }
        return ReminderCountdownDisplay(
            badgeText = badge,
            detailText = detailText,
            isUrgent = true,
            isPast = false
        )
    }

    if (dayDiff == 1L) {
        val badge = if (timeLabel != null) "Tomorrow · $timeLabel" else "Tomorrow"
        return ReminderCountdownDisplay(
            badgeText = badge,
            detailText = detailText,
            isUrgent = true,
            isPast = false
        )
    }

    val badge = when {
        dayDiff < 14L -> "In ${dayDiff}d"
        dayDiff < 60L -> "In ${dayDiff / 7}w"
        else -> eventDate.format(DateTimeFormatter.ofPattern("MMM d"))
    }
    return ReminderCountdownDisplay(
        badgeText = badge,
        detailText = detailText,
        isUrgent = dayDiff <= 2L,
        isPast = false
    )
}
