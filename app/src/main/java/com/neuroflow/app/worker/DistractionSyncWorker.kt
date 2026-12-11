package com.neuroflow.app.worker

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.*
import com.neuroflow.app.data.local.UserPreferencesDataStore
import com.neuroflow.app.data.local.dao.TaskDao
import com.neuroflow.app.data.local.dao.TimeSessionDao
import com.neuroflow.app.domain.service.BehavioralSupportService
import com.neuroflow.app.domain.service.CircadianEnergyService
import com.neuroflow.app.domain.service.EnergyPhase
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit
import kotlin.math.ln

/**
 * Runs once daily (or on-demand) to recompute distraction scores for all active tasks
 * using UsageStatsManager data correlated with circadian troughs, then persists the scores back to Room.
 *
 * Requires PACKAGE_USAGE_STATS permission — silently skips if not granted.
 */
@HiltWorker
class DistractionSyncWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted workerParams: WorkerParameters,
    private val taskDao: TaskDao,
    private val sessionDao: TimeSessionDao,
    private val behavioralSupportService: BehavioralSupportService,
    private val circadianEnergyService: CircadianEnergyService,
    private val preferencesDataStore: UserPreferencesDataStore,
    private val dailyAppUsageSyncService: com.neuroflow.app.data.usage.DailyAppUsageSyncService
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        if (!BehavioralSupportService.hasUsagePermission(applicationContext)) return Result.success()

        return try {
            runCatching { dailyAppUsageSyncService.syncRecentDays(lookbackDays = 7, forceToday = true) }
            val tasks = taskDao.getActiveTasks()
            val sessions = sessionDao.getAll()
            val usm = applicationContext.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
                ?: return Result.success()

            val nowMillis = System.currentTimeMillis()
            val lookbackStart = nowMillis - (30L * 24 * 60 * 60 * 1000L) // 30 days
            val prefs = preferencesDataStore.preferencesFlow.first()
            val distractingPackages = prefs.distractingPackages.ifEmpty { BehavioralSupportService.DEFAULT_DISTRACTING_PACKAGES }

            tasks.forEach { task ->
                val taskSessions = sessions.filter {
                    it.taskId == task.id && it.endedAt != null && it.startedAt >= lookbackStart
                }
                if (taskSessions.isEmpty()) return@forEach

                var totalDistractionCount = 0
                var totalDistractedMs = 0L
                var peakDistractionCount = 0
                var dipDistractionCount = 0

                val excluded = com.neuroflow.app.data.usage.UsageTimelineAnalyzer.resolveLauncherPackages(applicationContext) +
                    com.neuroflow.app.data.usage.UsageTimelineAnalyzer.TRANSIENT_OVERLAY_PACKAGES +
                    applicationContext.packageName

                for (session in taskSessions) {
                    val sessionEnd = session.endedAt ?: continue
                    val seedStart = (session.startedAt - 30 * 60_000L).coerceAtLeast(0L)
                    val rawEvents = com.neuroflow.app.data.usage.UsageTimelineAnalyzer.queryRawUsageEvents(
                        usm = usm,
                        startMillis = seedStart,
                        endMillis = sessionEnd
                    )
                    val intervalsByPkg = com.neuroflow.app.data.usage.UsageTimelineAnalyzer.reconstructIntervals(
                        events = rawEvents,
                        windowStartMillis = session.startedAt,
                        windowEndMillis = sessionEnd,
                        excludedPackages = excluded,
                        maxUnclosedTailMillis = 15 * 60_000L,
                        isScreenCurrentlyActive = false,
                        maxSeedAgeMillis = 30 * 60_000L
                    )

                    intervalsByPkg.forEach { (pkg, spans) ->
                        if (pkg !in distractingPackages) return@forEach
                        spans.forEach { (spanStart, spanEnd) ->
                            val duration = (spanEnd - spanStart).coerceAtLeast(0L)
                            if (duration < com.neuroflow.app.data.usage.UsageTimelineAnalyzer.MIN_BLIP_MS) {
                                return@forEach
                            }

                            totalDistractionCount++
                            totalDistractedMs += duration

                            // Circadian correlation: evaluate snapshot at distraction timestamp
                            val snapshot = circadianEnergyService.evaluateSnapshot(
                                timestampMillis = spanStart,
                                wakeTimeMillis = spanStart - 8 * 3600_000L,
                                lastSleepDurationMinutes = 480
                            )
                            if (snapshot.phase == EnergyPhase.PEAK || snapshot.phase == EnergyPhase.SURGE) {
                                peakDistractionCount++
                            } else if (snapshot.phase == EnergyPhase.DIP) {
                                dipDistractionCount++
                            }
                        }
                    }
                }

                if (totalDistractionCount > 0) {
                    val freqScore = ln(1f + totalDistractionCount) * 15f
                    val depthScore = (totalDistractedMs / 60_000f * 1.5f).coerceAtMost(40f)
                    // Peak distraction penalty is severe (wasting prime energy), dip distraction has lower friction
                    val circadianModifier = (peakDistractionCount.toFloat() / totalDistractionCount) * 20f
                    val score = (freqScore + depthScore + circadianModifier).coerceIn(0f, 100f)

                    if (score != task.distractionScore) {
                        taskDao.update(task.copy(distractionScore = score))
                    }
                }
            }

            Result.success()
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            if (runAttemptCount < 3) Result.retry() else Result.failure()
        }
    }

    companion object {
        private const val WORK_NAME = "distraction_sync"

        /** Enqueue a periodic daily sync. Safe to call multiple times — deduped by name. */
        fun schedulePeriodic(context: Context) {
            val request = PeriodicWorkRequestBuilder<DistractionSyncWorker>(1, TimeUnit.DAYS)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiresBatteryNotLow(true)
                        .build()
                )
                .build()

            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }

        /** Run immediately (e.g. after user grants permission). */
        fun runNow(context: Context) {
            val request = OneTimeWorkRequestBuilder<DistractionSyncWorker>().build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                "${WORK_NAME}_immediate",
                ExistingWorkPolicy.REPLACE,
                request
            )
        }
    }
}
