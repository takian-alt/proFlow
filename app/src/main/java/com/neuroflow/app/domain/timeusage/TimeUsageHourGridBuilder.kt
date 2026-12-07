package com.neuroflow.app.domain.timeusage

import java.time.Instant
import java.time.ZoneId

/**
 * Pure domain helper that partitions a single-day [TimeUsageReport] into chronological
 * hour-by-hour slots (`00:00` up to the active end hour) for the Hour-by-Hour Day View.
 */
object TimeUsageHourGridBuilder {

    fun buildDayHourSlots(
        report: TimeUsageReport,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): List<DayHourSlot> {
        val windowEnd = report.windowEndMillis
        if (windowEnd <= report.windowStartMillis) return emptyList()

        val dayDate = Instant.ofEpochMilli(report.windowStartMillis).atZone(zoneId).toLocalDate()
        val segments = (report.allDaySegments.ifEmpty { report.ribbonSegments })
            .filter { it.endMillis > it.startMillis }
            .sortedBy { it.startMillis }

        val slots = mutableListOf<DayHourSlot>()
        for (hour in 0..23) {
            val hourStart = dayDate.atTime(hour, 0).atZone(zoneId).toInstant().toEpochMilli()
            if (hourStart >= windowEnd) break

            val rawHourEnd = if (hour == 23) {
                dayDate.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli()
            } else {
                dayDate.atTime(hour + 1, 0).atZone(zoneId).toInstant().toEpochMilli()
            }
            val hourEnd = minOf(rawHourEnd, windowEnd)
            if (hourEnd <= hourStart) continue

            val isPartial = windowEnd < rawHourEnd
            val isOvernight = hourEnd <= report.awakeRibbonStartMillis

            val rawSlices = mutableListOf<HourBlockSlice>()
            for (seg in segments) {
                if (seg.endMillis <= hourStart) continue
                if (seg.startMillis >= hourEnd) break
                val cs = maxOf(seg.startMillis, hourStart)
                val ce = minOf(seg.endMillis, hourEnd)
                if (ce <= cs) continue
                val mins = ((ce - cs) / 60_000L).toInt()
                if (mins < 1) continue

                // When inspecting an awake hour inside an unlogged stretch that started before wake time,
                // anchor its actionable gap start to awakeRibbonStartMillis so manual logging stays awake-scoped.
                val effectiveSourceSeg = if (
                    !isOvernight &&
                    seg.bucket == TimeBucket.INVISIBLE &&
                    seg.startMillis < report.awakeRibbonStartMillis &&
                    seg.endMillis > report.awakeRibbonStartMillis
                ) {
                    val awakeStart = report.awakeRibbonStartMillis
                    val awakeDur = ((seg.endMillis - awakeStart).coerceAtLeast(60_000L) / 60_000L).toInt()
                    seg.copy(
                        startMillis = awakeStart,
                        sourceRef = LedgerBlockRef.InvisibleGap(
                            startMillis = awakeStart,
                            endMillis = seg.endMillis,
                            durationMinutes = awakeDur
                        )
                    )
                } else {
                    seg
                }

                rawSlices.add(
                    HourBlockSlice(
                        startMillis = cs,
                        endMillis = ce,
                        durationMinutes = mins,
                        bucket = seg.bucket,
                        title = seg.title,
                        packageName = seg.packageName,
                        isEstimated = seg.isEstimated,
                        isContinuationFromPrevHour = seg.startMillis < hourStart,
                        continuesIntoNextHour = seg.endMillis > hourEnd && !isPartial,
                        sourceSegment = effectiveSourceSeg
                    )
                )
            }

            // Coalesce adjacent identical slices & prune sub-2m noise when other blocks exist
            val coalesced = mutableListOf<HourBlockSlice>()
            for (slice in rawSlices) {
                val prev = coalesced.lastOrNull()
                if (prev != null &&
                    prev.bucket == slice.bucket &&
                    prev.title == slice.title &&
                    prev.packageName == slice.packageName &&
                    prev.endMillis == slice.startMillis
                ) {
                    coalesced[coalesced.lastIndex] = prev.copy(
                        endMillis = slice.endMillis,
                        durationMinutes = ((slice.endMillis - prev.startMillis) / 60_000L).toInt(),
                        continuesIntoNextHour = slice.continuesIntoNextHour
                    )
                } else {
                    coalesced.add(slice)
                }
            }
            val cleaned = if (coalesced.size > 1) {
                coalesced.filter { it.durationMinutes >= 2 }.ifEmpty { coalesced }
            } else {
                coalesced
            }

            slots.add(
                DayHourSlot(
                    hourOfDay = hour,
                    hourStartMillis = hourStart,
                    hourEndMillis = hourEnd,
                    isOvernight = isOvernight,
                    isPartialCurrentHour = isPartial,
                    blocks = cleaned
                )
            )
        }
        return slots
    }
}
