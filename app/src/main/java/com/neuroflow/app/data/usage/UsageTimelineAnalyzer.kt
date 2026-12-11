package com.neuroflow.app.data.usage

import android.app.KeyguardManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import com.neuroflow.app.domain.service.BehavioralSupportService

/**
 * Pure lightweight event record so interval reconstruction & live distraction analysis are
 * 100% deterministic and JVM unit-testable.
 *
 * New fields ([className], [isGlobalScreenOff]) carry defaults for full backward compatibility.
 */
data class RawUsageEvent(
    val packageName: String,
    val timestampMillis: Long,
    val isForeground: Boolean,
    val isBackgroundOrStop: Boolean,
    val className: String? = null,
    val isGlobalScreenOff: Boolean = false
)

/**
 * Result of analyzing live UsageEvents for real-time distraction detection and foreground resolution.
 */
data class LiveDistractionAnalysis(
    val currentForegroundPackage: String?,
    val continuousDwellMinutes: Int,
    val continuousDwellMillis: Long,
    val recentDistractingSwitches: Int
)

/**
 * Shared, phone-accurate Android UsageStatsManager timeline engine used by:
 * - [DailyAppUsageSyncService] (daily app usage time & peak-hour attribution)
 * - [com.neuroflow.app.worker.DistractionGuardWorker] (live foreground dwell & rapid app-hopping)
 * - [com.neuroflow.app.worker.DistractionSyncWorker] (focus-session distraction scoring)
 * - [com.neuroflow.app.feature.hyperfocus.service.AppBlockingService] (reliable foreground fallback)
 *
 * Fixes classic Android UsageStatsManager accuracy pitfalls:
 * 1. Global screen-off / lock / shutdown events (`SCREEN_NON_INTERACTIVE`, `KEYGUARD_SHOWN`,
 *    `DEVICE_SHUTDOWN`) emit with `packageName = "android"` and must unconditionally terminate
 *    any active foreground app so locked-phone time is NEVER counted as app usage.
 * 2. Multi-activity transitions within the same app (`ACTIVITY_RESUMED` of Activity B followed by
 *    `ACTIVITY_PAUSED`/`ACTIVITY_STOPPED` of Activity A) compare `className` so Activity A's teardown
 *    never prematurely ends the app's foreground interval.
 * 3. Pre-window seed lookback replays events shortly before `windowStartMillis` (e.g. across
 *    midnight or before a Focus session started) so already-open apps are counted accurately from
 *    the exact start of the window.
 * 4. Returning to the Home launcher cleanly terminates any active distracting app session, while
 *    brief (<15s) transient system UI overlays (notification shade / volume slider) do not falsely
 *    wipe out a continuous distraction dwell streak.
 */
object UsageTimelineAnalyzer {

    const val MIN_BLIP_MS = 3_000L
    const val MERGE_GAP_MS = 10_000L
    const val DEFAULT_MAX_UNCLOSED_TAIL_MS = 30 * 60_000L
    const val LIVE_INTERACTIVE_MAX_TAIL_MS = 4 * 60 * 60_000L
    const val PRE_WINDOW_SEED_LOOKBACK_MS = 2 * 60 * 60_000L
    const val LIVE_GUARD_LOOKBACK_MS = 3 * 60 * 60_000L
    const val TRANSIENT_OVERLAY_MAX_MS = 15_000L
    const val SCREEN_OFF_DWELL_BREAK_MS = 60_000L

    // Android framework UsageEvents.Event constants kept explicit for API < 29 safety
    private const val EVENT_ACTIVITY_RESUMED = 1 // MOVE_TO_FOREGROUND
    private const val EVENT_ACTIVITY_PAUSED = 2 // MOVE_TO_BACKGROUND
    private const val EVENT_SCREEN_NON_INTERACTIVE = 16
    private const val EVENT_KEYGUARD_SHOWN = 17
    private const val EVENT_ACTIVITY_STOPPED = 23
    private const val EVENT_DEVICE_SHUTDOWN = 26

    val TRANSIENT_OVERLAY_PACKAGES: Set<String> = setOf(
        "android",
        "com.android.systemui",
        "com.android.permissioncontroller",
        "com.google.android.permissioncontroller"
    )

    val KNOWN_LAUNCHER_PACKAGES: Set<String> = setOf(
        "com.android.launcher",
        "com.android.launcher3",
        "com.google.android.apps.nexuslauncher",
        "com.sec.android.app.launcher",
        "com.miui.home",
        "com.oneplus.launcher",
        "com.oppo.launcher",
        "com.huawei.android.launcher",
        "com.teslacoilsw.launcher",
        "ch.deletescape.lawnchair.plah",
        "com.microsoft.launcher",
        "bitpit.launcher"
    )

    /**
     * Resolves all Home/Launcher package names installed on the device plus known OEM launchers.
     */
    fun resolveLauncherPackages(context: Context): Set<String> {
        val launchers = KNOWN_LAUNCHER_PACKAGES.toMutableSet()
        runCatching {
            val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            val pm = context.packageManager
            val defaultResolve = pm.resolveActivity(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
            defaultResolve?.activityInfo?.packageName?.let { launchers.add(it) }
            @Suppress("DEPRECATION")
            val allHomes = pm.queryIntentActivities(homeIntent, 0)
            allHomes.forEach { info ->
                info.activityInfo?.packageName?.let { launchers.add(it) }
            }
        }
        return launchers
    }

    /**
     * Queries raw [UsageEvents] from Android's [UsageStatsManager] over `[startMillis, endMillis]`,
     * capturing foreground resumes, background pauses/stops (with component `className`), and
     * global screen-off / lock / shutdown events.
     */
    fun queryRawUsageEvents(
        usm: UsageStatsManager,
        startMillis: Long,
        endMillis: Long
    ): List<RawUsageEvent> {
        if (endMillis <= startMillis) return emptyList()
        val result = mutableListOf<RawUsageEvent>()
        runCatching {
            val usageEvents = usm.queryEvents(startMillis, endMillis)
            val event = UsageEvents.Event()
            while (usageEvents.hasNextEvent()) {
                usageEvents.getNextEvent(event)
                val type = event.eventType
                val pkg = event.packageName.orEmpty()
                val cls = event.className?.takeIf { it.isNotBlank() }

                val isGlobalScreenOff = type == EVENT_SCREEN_NON_INTERACTIVE ||
                    type == EVENT_KEYGUARD_SHOWN ||
                    type == EVENT_DEVICE_SHUTDOWN

                if (isGlobalScreenOff) {
                    result.add(
                        RawUsageEvent(
                            packageName = pkg.ifBlank { "android" },
                            timestampMillis = event.timeStamp,
                            isForeground = false,
                            isBackgroundOrStop = true,
                            className = null,
                            isGlobalScreenOff = true
                        )
                    )
                    continue
                }

                if (pkg.isBlank()) continue

                val isFg = type == EVENT_ACTIVITY_RESUMED
                val isBg = type == EVENT_ACTIVITY_PAUSED || type == EVENT_ACTIVITY_STOPPED
                if (isFg || isBg) {
                    result.add(
                        RawUsageEvent(
                            packageName = pkg,
                            timestampMillis = event.timeStamp,
                            isForeground = isFg,
                            isBackgroundOrStop = isBg,
                            className = cls,
                            isGlobalScreenOff = false
                        )
                    )
                }
            }
        }
        return result
    }

    /**
     * Deterministic state-machine interval reconstructor from ordered [RawUsageEvent]s.
     *
     * - Replays any events with `timestampMillis < windowStartMillis` (up to [maxSeedAgeMillis] old)
     *   to seed apps already open when the window began (e.g. crossing midnight or Focus start).
     * - Immediately closes any active app on `isGlobalScreenOff` (`SCREEN_NON_INTERACTIVE`,
     *   `KEYGUARD_SHOWN`, `DEVICE_SHUTDOWN`) regardless of `event.packageName`.
     * - Compares `className` on `ACTIVITY_PAUSED`/`ACTIVITY_STOPPED` so multi-activity transitions
     *   inside the same app never kill the active session.
     * - Drops < 3s micro-blips and merges adjacent gaps <= 10s within the same package.
     */
    fun reconstructIntervals(
        events: List<RawUsageEvent>,
        windowStartMillis: Long,
        windowEndMillis: Long,
        excludedPackages: Set<String>,
        maxUnclosedTailMillis: Long = DEFAULT_MAX_UNCLOSED_TAIL_MS,
        isScreenCurrentlyActive: Boolean = true,
        maxSeedAgeMillis: Long = PRE_WINDOW_SEED_LOOKBACK_MS
    ): Map<String, List<Pair<Long, Long>>> {
        if (events.isEmpty() || windowEndMillis <= windowStartMillis) return emptyMap()

        val sorted = events
            .filter { it.timestampMillis <= windowEndMillis }
            .sortedBy { it.timestampMillis }

        var activePkg: String? = null
        var activeClass: String? = null
        var activeStart: Long = 0L
        var lastResumeAt: Long = 0L

        val perPackage = linkedMapOf<String, MutableList<Pair<Long, Long>>>()

        fun closeActive(endMs: Long) {
            val pkg = activePkg ?: return
            val clampedStart = maxOf(activeStart, windowStartMillis)
            val clampedEnd = endMs.coerceIn(clampedStart, windowEndMillis)
            if (pkg !in excludedPackages && (clampedEnd - clampedStart) >= MIN_BLIP_MS) {
                perPackage.getOrPut(pkg) { mutableListOf() }.add(clampedStart to clampedEnd)
            }
            activePkg = null
            activeClass = null
            activeStart = 0L
            lastResumeAt = 0L
        }

        // Phase 1: Replay pre-window events to detect an app already open at windowStartMillis
        val seedCutoff = windowStartMillis - maxSeedAgeMillis
        for (ev in sorted) {
            if (ev.timestampMillis >= windowStartMillis) break
            if (ev.timestampMillis < seedCutoff) continue
            when {
                ev.isGlobalScreenOff -> {
                    activePkg = null
                    activeClass = null
                    lastResumeAt = 0L
                }
                ev.isForeground -> {
                    activePkg = ev.packageName
                    activeClass = ev.className
                    lastResumeAt = ev.timestampMillis
                }
                ev.isBackgroundOrStop -> {
                    if (activePkg == ev.packageName &&
                        (ev.className.isNullOrBlank() || activeClass.isNullOrBlank() || ev.className == activeClass)
                    ) {
                        activePkg = null
                        activeClass = null
                        lastResumeAt = 0L
                    }
                }
            }
        }
        // If an app was genuinely open before the window started, anchor its interval at windowStartMillis
        if (activePkg != null && (windowStartMillis - lastResumeAt) <= maxSeedAgeMillis) {
            activeStart = windowStartMillis
        } else {
            activePkg = null
            activeClass = null
            activeStart = 0L
        }

        // Phase 2: Process in-window events
        for (ev in sorted) {
            if (ev.timestampMillis < windowStartMillis) continue
            when {
                ev.isGlobalScreenOff -> {
                    closeActive(ev.timestampMillis)
                }
                ev.isForeground -> {
                    if (activePkg != null && activePkg != ev.packageName) {
                        closeActive(ev.timestampMillis)
                    }
                    if (activePkg == null) {
                        activePkg = ev.packageName
                        activeClass = ev.className
                        activeStart = ev.timestampMillis
                        lastResumeAt = ev.timestampMillis
                    } else {
                        // Same package resumed a new activity: keep interval unbroken & update activeClass
                        if (!ev.className.isNullOrBlank()) {
                            activeClass = ev.className
                        }
                        lastResumeAt = ev.timestampMillis
                    }
                }
                ev.isBackgroundOrStop -> {
                    if (activePkg == ev.packageName) {
                        val isStaleOtherActivity = !ev.className.isNullOrBlank() &&
                            !activeClass.isNullOrBlank() &&
                            ev.className != activeClass
                        if (!isStaleOtherActivity) {
                            closeActive(ev.timestampMillis)
                        }
                    }
                }
            }
        }

        // Phase 3: Handle unclosed foreground tail at windowEndMillis
        if (activePkg != null) {
            val effectiveTailCap = if (isScreenCurrentlyActive) {
                maxUnclosedTailMillis.coerceAtLeast(MIN_BLIP_MS)
            } else {
                // Screen is currently off/locked without a screen-off event recorded yet: be conservative
                minOf(maxUnclosedTailMillis, DEFAULT_MAX_UNCLOSED_TAIL_MS)
            }
            val tailEnd = minOf(windowEndMillis, activeStart + effectiveTailCap)
            closeActive(tailEnd)
        }

        // Merge adjacent intervals for each package if gap <= 10 seconds
        return perPackage.mapValues { (_, list) ->
            val merged = mutableListOf<Pair<Long, Long>>()
            for ((s, e) in list.sortedBy { it.first }) {
                val last = merged.lastOrNull()
                if (last != null && s <= last.second + MERGE_GAP_MS) {
                    merged[merged.lastIndex] = last.first to maxOf(last.second, e)
                } else {
                    merged.add(s to e)
                }
            }
            merged
        }
    }

    /**
     * Pure-Kotlin live foreground & distraction dwell analyzer from ordered [RawUsageEvent]s.
     *
     * Accurately computes:
     * - [LiveDistractionAnalysis.currentForegroundPackage]: truly active foreground app right now
     *   (returns `null` when screen is off/locked or user returned to Home launcher).
     * - [LiveDistractionAnalysis.continuousDwellMillis] & `continuousDwellMinutes`: true active
     *   screen-on dwell time inside the current distracting app/session, excluding locked-screen
     *   time and cleanly breaking on Home launcher or productive-app switches.
     * - [LiveDistractionAnalysis.recentDistractingSwitches]: distinct distracting-app hops in the
     *   last 5 minutes.
     */
    fun analyzeLiveDistraction(
        events: List<RawUsageEvent>,
        distractingPackages: Set<String>,
        launcherPackages: Set<String>,
        ownPackageName: String,
        nowMillis: Long,
        isScreenInteractive: Boolean = true,
        isDeviceLocked: Boolean = false,
        foregroundHint: String? = null
    ): LiveDistractionAnalysis {
        if (!isScreenInteractive || isDeviceLocked) {
            return LiveDistractionAnalysis(
                currentForegroundPackage = null,
                continuousDwellMinutes = 0,
                continuousDwellMillis = 0L,
                recentDistractingSwitches = 0
            )
        }

        val sorted = events
            .filter { it.timestampMillis <= nowMillis }
            .sortedBy { it.timestampMillis }

        // Build chronological foreground segments (including launchers so Home exits are explicit)
        data class Segment(val pkg: String, val startMs: Long, val endMs: Long, val closedByScreenOff: Boolean)

        val segments = mutableListOf<Segment>()
        var activePkg: String? = null
        var activeClass: String? = null
        var activeStart: Long = 0L

        fun closeSegment(endMs: Long, byScreenOff: Boolean) {
            val pkg = activePkg ?: return
            if (endMs > activeStart) {
                segments.add(Segment(pkg, activeStart, endMs, byScreenOff))
            }
            activePkg = null
            activeClass = null
            activeStart = 0L
        }

        for (ev in sorted) {
            when {
                ev.isGlobalScreenOff -> {
                    closeSegment(ev.timestampMillis, byScreenOff = true)
                }
                ev.isForeground -> {
                    // Ignore transient systemui/permission overlay interrupts if they only flicker
                    if (ev.packageName in TRANSIENT_OVERLAY_PACKAGES) {
                        continue
                    }
                    if (activePkg != null && activePkg != ev.packageName) {
                        closeSegment(ev.timestampMillis, byScreenOff = false)
                    }
                    if (activePkg == null) {
                        activePkg = ev.packageName
                        activeClass = ev.className
                        activeStart = ev.timestampMillis
                    } else if (!ev.className.isNullOrBlank()) {
                        activeClass = ev.className
                    }
                }
                ev.isBackgroundOrStop -> {
                    if (activePkg == ev.packageName) {
                        val isStaleOtherActivity = !ev.className.isNullOrBlank() &&
                            !activeClass.isNullOrBlank() &&
                            ev.className != activeClass
                        if (!isStaleOtherActivity) {
                            closeSegment(ev.timestampMillis, byScreenOff = false)
                        }
                    }
                }
            }
        }

        // Capture live open segment if still foreground right now
        val openPkg = activePkg
        val openStart = activeStart
        if (openPkg != null && nowMillis > openStart) {
            segments.add(Segment(openPkg, openStart, nowMillis, closedByScreenOff = false))
        }

        // Determine truly current foreground app
        val resolvedPkg = when {
            openPkg != null -> openPkg
            !foregroundHint.isNullOrBlank() -> foregroundHint
            else -> {
                // Only treat the most recent closed segment as still active if it closed < 3s ago
                // (e.g. transient activity transition right at poll instant) and wasn't screen-off
                val lastSeg = segments.lastOrNull()
                if (lastSeg != null && !lastSeg.closedByScreenOff && (nowMillis - lastSeg.endMs) <= MIN_BLIP_MS) {
                    lastSeg.pkg
                } else {
                    null
                }
            }
        }?.takeUnless { it in launcherPackages || it in TRANSIENT_OVERLAY_PACKAGES }

        // Count distinct distracting app switches in the last 5 minutes
        val fiveMinAgo = nowMillis - 5 * 60_000L
        var rapidSwitches = 0
        var prevDistracting: String? = null
        for (seg in segments) {
            if (seg.endMs >= fiveMinAgo && seg.pkg in distractingPackages && (seg.endMs - seg.startMs) >= 1_000L) {
                if (prevDistracting != null && prevDistracting != seg.pkg) {
                    rapidSwitches++
                }
                prevDistracting = seg.pkg
            }
        }

        // Compute true continuous active screen-on dwell time for the current distraction episode
        var dwellMs = 0L
        if (!resolvedPkg.isNullOrBlank() && resolvedPkg in distractingPackages) {
            var cursorStart = nowMillis
            var countedAny = false
            for (i in segments.lastIndex downTo 0) {
                val seg = segments[i]
                // Check gap between this segment's end and the next segment's start
                val gapMs = (cursorStart - seg.endMs).coerceAtLeast(0L)
                if (countedAny && gapMs > SCREEN_OFF_DWELL_BREAK_MS) {
                    break
                }
                if (seg.pkg in distractingPackages) {
                    dwellMs += (seg.endMs - seg.startMs).coerceAtLeast(0L)
                    cursorStart = seg.startMs
                    countedAny = true
                } else if (seg.pkg in TRANSIENT_OVERLAY_PACKAGES ||
                    (seg.pkg == ownPackageName && (seg.endMs - seg.startMs) <= TRANSIENT_OVERLAY_MAX_MS)
                ) {
                    // Brief peek at notification shade or quick NeuroFlow alert doesn't reset doomscroll
                    cursorStart = seg.startMs
                } else {
                    // User went to Home launcher or a productive app -> cleanly breaks distraction streak
                    break
                }
            }
        }

        val dwellMins = (dwellMs / 60_000L).toInt().coerceAtLeast(0)
        return LiveDistractionAnalysis(
            currentForegroundPackage = resolvedPkg,
            continuousDwellMinutes = dwellMins,
            continuousDwellMillis = dwellMs,
            recentDistractingSwitches = rapidSwitches
        )
    }

    /**
     * Reliable live foreground package lookup via [UsageEvents] (replaces broken 2-second
     * `queryUsageStats(INTERVAL_BEST)` calls that return empty/stale buckets on real Android phones).
     */
    fun resolveCurrentForegroundPackage(
        context: Context,
        nowMillis: Long = System.currentTimeMillis()
    ): String? {
        if (!BehavioralSupportService.hasUsagePermission(context)) return null
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager ?: return null
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        val isInteractive = pm?.isInteractive ?: true
        val isLocked = km?.isKeyguardLocked ?: false
        if (!isInteractive || isLocked) return null

        val events = queryRawUsageEvents(usm, nowMillis - LIVE_GUARD_LOOKBACK_MS, nowMillis)
        val launchers = resolveLauncherPackages(context)
        val analysis = analyzeLiveDistraction(
            events = events,
            distractingPackages = emptySet(),
            launcherPackages = launchers,
            ownPackageName = context.packageName,
            nowMillis = nowMillis,
            isScreenInteractive = isInteractive,
            isDeviceLocked = isLocked
        )
        return analysis.currentForegroundPackage
    }

    /**
     * Rounds milliseconds to whole minutes matching Android Digital Wellbeing:
     * durations >= 30 seconds round to nearest minute (so 4m 50s -> 5m instead of 4m).
     */
    fun roundToAccurateMinutes(durationMillis: Long): Int {
        if (durationMillis < 30_000L) return 0
        return ((durationMillis + 30_000L) / 60_000L).toInt()
    }

    /**
     * Fallback total foreground time per package via `queryUsageStats(INTERVAL_DAILY)` for older
     * days where Android's raw `UsageEvents` ring buffer has already been pruned by the OS/OEM.
     */
    fun queryAggregatedDailyFallbackMillis(
        usm: UsageStatsManager,
        dayStartMillis: Long,
        dayEndMillis: Long,
        excludedPackages: Set<String>
    ): Map<String, Long> {
        if (dayEndMillis <= dayStartMillis) return emptyMap()
        val totals = linkedMapOf<String, Long>()
        runCatching {
            val stats = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, dayStartMillis, dayEndMillis)
                ?: return emptyMap()
            for (stat in stats) {
                val pkg = stat.packageName ?: continue
                if (pkg in excludedPackages) continue
                // Guard against UTC-bucket bleed: only keep stats whose usage overlaps the requested day
                if (stat.lastTimeUsed < dayStartMillis || stat.firstTimeStamp > dayEndMillis) continue
                val ms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    maxOf(stat.totalTimeInForeground, stat.totalTimeVisible)
                } else {
                    stat.totalTimeInForeground
                }
                if (ms >= 30_000L) {
                    totals[pkg] = (totals[pkg] ?: 0L) + ms
                }
            }
        }
        return totals
    }
}
