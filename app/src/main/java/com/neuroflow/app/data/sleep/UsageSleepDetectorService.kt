package com.neuroflow.app.data.sleep

import android.app.usage.UsageStatsManager
import android.content.Context
import com.neuroflow.app.data.usage.UsageTimelineAnalyzer
import com.neuroflow.app.domain.service.BehavioralSupportService
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Android-backed passive sleep reader that queries overnight [UsageStatsManager] events via
 * [UsageTimelineAnalyzer] and runs [OvernightSleepDetector] with lightweight in-memory caching.
 *
 * Strictly reuses already-declared `PACKAGE_USAGE_STATS` — zero extra permissions or wake-locks.
 */
@Singleton
class UsageSleepDetectorService @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private data class CacheEntry(
        val queriedAtMillis: Long,
        val result: DetectedOvernightSleep?
    )

    private val cache = ConcurrentHashMap<LocalDate, CacheEntry>()

    companion object {
        private const val TODAY_CACHE_TTL_MS = 3 * 60_000L
        private const val PAST_DAY_CACHE_TTL_MS = 60 * 60_000L
    }

    fun hasUsageAccess(): Boolean = BehavioralSupportService.hasUsagePermission(context)

    fun invalidateCache() {
        cache.clear()
    }

    /**
     * Detects last night's sleep window (the sleep ending on today's local date).
     */
    suspend fun detectLastNight(
        nowMillis: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
        forceRefresh: Boolean = false
    ): DetectedOvernightSleep? {
        val today = Instant.ofEpochMilli(nowMillis).atZone(zoneId).toLocalDate()
        return detectForWakeDate(today, nowMillis, zoneId, forceRefresh)
    }

    /**
     * Detects the overnight sleep window ending on [wakeDate] (querying from 4:00 PM the prior
     * evening for 2-hour pre-window seeding through `min(nowMillis, wakeDate 14:00)`).
     */
    suspend fun detectForWakeDate(
        wakeDate: LocalDate,
        nowMillis: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
        forceRefresh: Boolean = false
    ): DetectedOvernightSleep? = withContext(Dispatchers.IO) {
        if (!BehavioralSupportService.hasUsagePermission(context)) return@withContext null

        val today = Instant.ofEpochMilli(nowMillis).atZone(zoneId).toLocalDate()
        val ttl = if (wakeDate == today) TODAY_CACHE_TTL_MS else PAST_DAY_CACHE_TTL_MS
        if (!forceRefresh) {
            cache[wakeDate]?.let { entry ->
                if (nowMillis - entry.queriedAtMillis < ttl) {
                    return@withContext entry.result
                }
            }
        }

        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
            ?: return@withContext null

        // Seed 2h before 6:00 PM (4:00 PM prev day) so apps already open at 6 PM are tracked cleanly
        val queryStart = wakeDate.minusDays(1)
            .atTime(LocalTime.of(16, 0))
            .atZone(zoneId)
            .toInstant()
            .toEpochMilli()
        val afternoonCutoff = wakeDate
            .atTime(LocalTime.of(14, 0))
            .atZone(zoneId)
            .toInstant()
            .toEpochMilli()
        val queryEnd = minOf(nowMillis, afternoonCutoff)
        if (queryEnd <= queryStart) return@withContext null

        val rawEvents = UsageTimelineAnalyzer.queryRawUsageEvents(usm, queryStart, queryEnd)
        val detected = OvernightSleepDetector.detectOvernightSleep(
            events = rawEvents,
            targetWakeDate = wakeDate,
            nowMillis = nowMillis,
            zoneId = zoneId
        )

        cache[wakeDate] = CacheEntry(queriedAtMillis = nowMillis, result = detected)
        detected
    }
}
