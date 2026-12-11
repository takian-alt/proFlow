package com.neuroflow.app.domain.assistant

import com.neuroflow.app.data.local.UserPreferences
import com.neuroflow.app.data.local.entity.TaskEntity
import com.neuroflow.app.data.local.entity.resolveDeadlineEpochMillis
import com.neuroflow.app.data.local.entity.resolveScheduledEpochMillis
import com.neuroflow.app.domain.model.Priority
import com.neuroflow.app.domain.model.Quadrant
import com.neuroflow.app.domain.model.TaskStatus
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import kotlin.math.roundToInt

enum class DistractionTriggerMode(
    val key: String,
    val label: String,
    val subtitle: String
) {
    SMART_HYBRID(
        key = "SMART_HYBRID",
        label = "Smart Hybrid",
        subtitle = "Instant intercept for Urgent & Important; sustained dwell for normal tasks"
    ),
    SUSTAINED_ONLY(
        key = "SUSTAINED_ONLY",
        label = "Sustained",
        subtitle = "Always wait for sustained distracting app dwell before intervening"
    ),
    IMMEDIATE_ONLY(
        key = "IMMEDIATE_ONLY",
        label = "Immediate",
        subtitle = "Trigger immediately on opening any distracting app while tasks wait"
    );

    companion object {
        fun fromKey(key: String?): DistractionTriggerMode {
            if (key.isNullOrBlank()) return SMART_HYBRID
            return entries.firstOrNull { it.key.equals(key.trim(), ignoreCase = true) } ?: SMART_HYBRID
        }
    }
}

enum class DistractionTrack(val key: String) {
    NORMAL_ANTI_ANGER("NORMAL_ANTI_ANGER"),
    DUOLINGO_MAX_URGENT("DUOLINGO_MAX_URGENT")
}

enum class DuolingoEscalationStage(
    val stage: Int,
    val badgeLabel: String,
    val nextFollowUpMinutes: Int,
    val stickyPin: Boolean
) {
    PLAYFUL_NUDGE(1, "STAGE 1/5 · NUDGE", 3, false),
    GUILT_TRIP(2, "STAGE 2/5 · GUILT-TRIP", 5, false),
    DRAMATIC_URGENCY(3, "STAGE 3/5 · RED ALERT", 8, true),
    DEADPAN_OWL(4, "STAGE 4/5 · OWL MODE", 12, true),
    FINAL_BOSS(5, "STAGE 5/5 · FINAL BOSS", 15, true);

    companion object {
        fun fromStage(stage: Int): DuolingoEscalationStage =
            entries.firstOrNull { it.stage == stage.coerceIn(1, 5) } ?: PLAYFUL_NUDGE
    }
}

data class DistractionUsageSignal(
    val foregroundPackage: String?,
    val foregroundAppLabel: String = "",
    val continuousDwellMinutes: Int = 0,
    val recentDistractingSwitches: Int = 0,
    val isScreenInteractive: Boolean = true,
    val isDeviceLocked: Boolean = false,
    val isDndActive: Boolean = false,
    val isFocusSessionActive: Boolean = false
)

data class DistractionGuardState(
    val stateEpochDay: Long = 0L,
    val activePackage: String = "",
    val activeAppLabel: String = "",
    val activeTaskId: String = "",
    val activeTaskTitle: String = "",
    val activeIsDuolingoTrack: Boolean = false,
    val episodeStartedAtMillis: Long = 0L,
    val episodeStage: Int = 0,
    val lastAlertSentAtMillis: Long = 0L,
    val episodeStoodDown: Boolean = false,
    val consecutiveDismissCount: Int = 0,
    val passiveIgnoreCount: Int = 0,
    val backoffUntilMillis: Long = 0L,
    val dailyInterventionsSent: Int = 0,
    val urgentSnoozeCountByTask: Map<String, Int> = emptyMap(),
    val urgentSnoozeUntilByTask: Map<String, Long> = emptyMap(),
    val mutedUrgentTaskIdsToday: Set<String> = emptySet()
)

data class DistractionDecision(
    val shouldFire: Boolean,
    val shouldStandDownAndClear: Boolean = false,
    val track: DistractionTrack = DistractionTrack.NORMAL_ANTI_ANGER,
    val stage: Int = 0,
    val targetTask: TaskEntity? = null,
    val title: String = "",
    val message: String = "",
    val stageBadge: String = "",
    val stickyNotification: Boolean = false,
    val nextCheckDelayMinutes: Int? = null,
    val suppressReason: String? = null,
    val updatedState: DistractionGuardState
)

data class DistractionGuardStatusSummary(
    val badge: String,
    val detail: String,
    val isQuietOrBackedOff: Boolean,
    val dailyUsed: Int,
    val dailyCap: Int
)

data class DuolingoPromptCopy(
    val stage: DuolingoEscalationStage,
    val title: String,
    val message: String,
    val badge: String,
    val sticky: Boolean
)

/**
 * Pure-Kotlin Two-Track Distraction Guard Engine:
 * - Track 1 (Normal Pending Tasks): Calm Anti-Anger Guard with sustained dwell, 2-strike hard cap,
 *   passive-ignore automatic cool-off, swipe-away exponential backoff (20m -> 45m -> 2h -> 4h),
 *   hard daily budget ceiling, and 1-tap Off-Duty 2h pause.
 * - Track 2 (Urgent & Important: DO_FIRST + High / Frog / Overdue / Due <= 60m): Duolingo-style
 *   5-stage escalating personality ladder with immediate 0m intercept, sticky pin from Stage 3+,
 *   compressed snooze cap (10m -> 20m -> 30m), and clean exit on Focus/Complete/Reschedule/Mute.
 */
object DistractionGuardEngine {

    private const val MAX_URGENT_KEYS = 24
    private const val RAPID_SWITCH_THRESHOLD = 3

    fun currentEpochDay(nowMillis: Long, zoneId: ZoneId = ZoneId.systemDefault()): Long =
        Instant.ofEpochMilli(nowMillis).atZone(zoneId).toLocalDate().toEpochDay()

    fun parseState(json: String?, nowMillis: Long, zoneId: ZoneId = ZoneId.systemDefault()): DistractionGuardState {
        val today = currentEpochDay(nowMillis, zoneId)
        if (json.isNullOrBlank() || json == "{}") {
            return DistractionGuardState(stateEpochDay = today)
        }
        return try {
            val obj = JSONObject(json)
            val savedDay = obj.optLong("day", today)
            if (savedDay != today) {
                return DistractionGuardState(stateEpochDay = today)
            }
            val snoozeCounts = mutableMapOf<String, Int>()
            obj.optJSONObject("uCnt")?.let { sc ->
                val keys = sc.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = sc.optInt(k, 0).coerceAtLeast(0)
                    if (v > 0) snoozeCounts[k] = v
                }
            }
            val snoozeUntils = mutableMapOf<String, Long>()
            obj.optJSONObject("uUntil")?.let { su ->
                val keys = su.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = su.optLong(k, 0L)
                    if (v > 0L) snoozeUntils[k] = v
                }
            }
            val mutedIds = mutableSetOf<String>()
            obj.optJSONArray("uMuted")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val id = arr.optString(i)
                    if (id.isNotBlank()) mutedIds.add(id)
                }
            }

            DistractionGuardState(
                stateEpochDay = today,
                activePackage = obj.optString("pkg", ""),
                activeAppLabel = obj.optString("appLabel", ""),
                activeTaskId = obj.optString("taskId", ""),
                activeTaskTitle = obj.optString("taskTitle", ""),
                activeIsDuolingoTrack = obj.optBoolean("duo", false),
                episodeStartedAtMillis = obj.optLong("epStart", 0L),
                episodeStage = obj.optInt("stage", 0).coerceIn(0, 5),
                lastAlertSentAtMillis = obj.optLong("lastAlert", 0L),
                episodeStoodDown = obj.optBoolean("stoodDown", false),
                consecutiveDismissCount = obj.optInt("dismissCnt", 0).coerceAtLeast(0),
                passiveIgnoreCount = obj.optInt("passiveCnt", 0).coerceAtLeast(0),
                backoffUntilMillis = obj.optLong("backoffUntil", 0L),
                dailyInterventionsSent = obj.optInt("dailySent", 0).coerceAtLeast(0),
                urgentSnoozeCountByTask = snoozeCounts,
                urgentSnoozeUntilByTask = snoozeUntils,
                mutedUrgentTaskIdsToday = mutedIds
            )
        } catch (_: Exception) {
            DistractionGuardState(stateEpochDay = today)
        }
    }

    fun encodeState(state: DistractionGuardState): String {
        val obj = JSONObject()
        obj.put("day", state.stateEpochDay)
        if (state.activePackage.isNotBlank()) obj.put("pkg", state.activePackage)
        if (state.activeAppLabel.isNotBlank()) obj.put("appLabel", state.activeAppLabel)
        if (state.activeTaskId.isNotBlank()) obj.put("taskId", state.activeTaskId)
        if (state.activeTaskTitle.isNotBlank()) obj.put("taskTitle", state.activeTaskTitle)
        if (state.activeIsDuolingoTrack) obj.put("duo", true)
        if (state.episodeStartedAtMillis > 0L) obj.put("epStart", state.episodeStartedAtMillis)
        if (state.episodeStage > 0) obj.put("stage", state.episodeStage)
        if (state.lastAlertSentAtMillis > 0L) obj.put("lastAlert", state.lastAlertSentAtMillis)
        if (state.episodeStoodDown) obj.put("stoodDown", true)
        if (state.consecutiveDismissCount > 0) obj.put("dismissCnt", state.consecutiveDismissCount)
        if (state.passiveIgnoreCount > 0) obj.put("passiveCnt", state.passiveIgnoreCount)
        if (state.backoffUntilMillis > 0L) obj.put("backoffUntil", state.backoffUntilMillis)
        if (state.dailyInterventionsSent > 0) obj.put("dailySent", state.dailyInterventionsSent)

        if (state.urgentSnoozeCountByTask.isNotEmpty()) {
            val sc = JSONObject()
            state.urgentSnoozeCountByTask.entries.take(MAX_URGENT_KEYS).forEach { (k, v) ->
                if (v > 0) sc.put(k, v)
            }
            obj.put("uCnt", sc)
        }
        if (state.urgentSnoozeUntilByTask.isNotEmpty()) {
            val su = JSONObject()
            state.urgentSnoozeUntilByTask.entries.take(MAX_URGENT_KEYS).forEach { (k, v) ->
                if (v > 0L) su.put(k, v)
            }
            obj.put("uUntil", su)
        }
        if (state.mutedUrgentTaskIdsToday.isNotEmpty()) {
            val arr = JSONArray()
            state.mutedUrgentTaskIdsToday.take(MAX_URGENT_KEYS).forEach { arr.put(it) }
            obj.put("uMuted", arr)
        }
        return obj.toString()
    }

    /**
     * Classifies whether a task qualifies for Track 2 (Urgent & Important — Duolingo Max Mode):
     * Eat-the-Frog, DO_FIRST + High priority, or overdue / imminent (<= 60m) high-stakes task.
     */
    fun isUrgentAndImportant(task: TaskEntity, nowMillis: Long): Boolean {
        if (task.status != TaskStatus.ACTIVE || task.quadrant == Quadrant.ELIMINATE || task.waitingFor.isNotBlank()) {
            return false
        }
        if (task.isFrog) return true
        if (task.quadrant == Quadrant.DO_FIRST && task.priority == Priority.HIGH) return true

        val targetMs = task.resolveDeadlineEpochMillis(nowMillis) ?: task.resolveScheduledEpochMillis()
        val minsUntil = targetMs?.let { (it - nowMillis) / 60_000L }
        if (minsUntil != null && minsUntil <= 60L && minsUntil >= -7L * 1440L) {
            if (task.quadrant == Quadrant.DO_FIRST || task.priority == Priority.HIGH) {
                return true
            }
        }
        return false
    }

    /**
     * Picks the highest-stakes active task for a distraction intervention and determines which
     * track applies (Track 2 Duolingo Max vs Track 1 Calm Anti-Anger).
     */
    fun selectTargetTask(
        activeTasks: List<TaskEntity>,
        prefs: UserPreferences,
        state: DistractionGuardState,
        nowMillis: Long
    ): Pair<TaskEntity, DistractionTrack>? {
        val actionable = activeTasks.filter {
            it.status == TaskStatus.ACTIVE &&
                it.quadrant != Quadrant.ELIMINATE &&
                it.waitingFor.isBlank()
        }
        if (actionable.isEmpty()) return null

        val urgentCandidates = actionable.filter {
            isUrgentAndImportant(it, nowMillis) && it.id !in state.mutedUrgentTaskIdsToday
        }
        if (prefs.duolingoMaxUrgentEnabled && urgentCandidates.isNotEmpty()) {
            val topUrgent = urgentCandidates.maxByOrNull { task ->
                var score = 0L
                val deadlineMs = task.resolveDeadlineEpochMillis(nowMillis) ?: task.resolveScheduledEpochMillis()
                val minsUntil = deadlineMs?.let { (it - nowMillis) / 60_000L }
                if (minsUntil != null && minsUntil < 0L) score += 10_000L + (-minsUntil).coerceAtMost(1440L)
                else if (minsUntil != null && minsUntil <= 60L) score += 7_000L + (60L - minsUntil)
                if (task.isFrog) score += 4_000L
                if (task.quadrant == Quadrant.DO_FIRST) score += 2_000L
                if (task.priority == Priority.HIGH) score += 1_000L
                score += task.postponeCount * 150L
                score
            }
            if (topUrgent != null) {
                return topUrgent to DistractionTrack.DUOLINGO_MAX_URGENT
            }
        }

        // Track 1: highest-priority non-muted actionable task
        val normalCandidate = actionable.maxByOrNull { task ->
            var score = 0L
            val targetMs = task.resolveDeadlineEpochMillis(nowMillis) ?: task.resolveScheduledEpochMillis()
            val minsUntil = targetMs?.let { (it - nowMillis) / 60_000L }
            if (minsUntil != null && minsUntil <= 180L) score += 2_000L
            if (task.quadrant == Quadrant.DO_FIRST) score += 1_000L
            if (task.priority == Priority.HIGH) score += 600L
            if (task.priority == Priority.MEDIUM) score += 300L
            if (task.isFrog) score += 800L
            score
        } ?: return null

        return normalCandidate to DistractionTrack.NORMAL_ANTI_ANGER
    }

    /**
     * Generates the 5-stage Duolingo-style progressive personality copy for Urgent & Important tasks.
     * Shared by live notifications, in-app takeover modals, and the Settings live preview.
     */
    fun buildDuolingoCopy(
        stage: DuolingoEscalationStage,
        taskTitle: String,
        appLabel: String,
        elapsedMinutes: Int
    ): DuolingoPromptCopy {
        val safeApp = appLabel.ifBlank { "a distracting app" }
        val safeTask = taskTitle.ifBlank { "your Do-First task" }
        val minsLabel = if (elapsedMinutes <= 0) "just opened" else "${elapsedMinutes}m in"

        return when (stage) {
            DuolingoEscalationStage.PLAYFUL_NUDGE -> DuolingoPromptCopy(
                stage = stage,
                title = "Hey 👀 '$safeTask' is waiting",
                message = "You $minsLabel $safeApp while an Urgent & Important task is in Do First. 2 minutes now beats panic later.",
                badge = stage.badgeLabel,
                sticky = stage.stickyPin
            )
            DuolingoEscalationStage.GUILT_TRIP -> DuolingoPromptCopy(
                stage = stage,
                title = "Still in $safeApp? Really?",
                message = "${elapsedMinutes.coerceAtLeast(3)}m spent in $safeApp while '$safeTask' sits untouched. Even 120 seconds breaks the stall…",
                badge = stage.badgeLabel,
                sticky = stage.stickyPin
            )
            DuolingoEscalationStage.DRAMATIC_URGENCY -> DuolingoPromptCopy(
                stage = stage,
                title = "🚨 '$safeTask' is bleeding out",
                message = "${elapsedMinutes.coerceAtLeast(6)}m lost in $safeApp. Your future self is begging you to tap 2m Micro-Start before this slips.",
                badge = stage.badgeLabel,
                sticky = stage.stickyPin
            )
            DuolingoEscalationStage.DEADPAN_OWL -> DuolingoPromptCopy(
                stage = stage,
                title = "I see you ignoring me in $safeApp.",
                message = "'$safeTask' is NOT going to finish itself. One tap starts a 2-minute rescue. I dare you.",
                badge = stage.badgeLabel,
                sticky = stage.stickyPin
            )
            DuolingoEscalationStage.FINAL_BOSS -> DuolingoPromptCopy(
                stage = stage,
                title = "FINAL BOSS: $safeTask",
                message = "Urgent & Important · Staying pinned right here while you're in $safeApp until you start Focus or honestly reschedule it.",
                badge = stage.badgeLabel,
                sticky = stage.stickyPin
            )
        }
    }

    /**
     * Evaluates whether a distraction intervention should fire, advance stage, stand down
     * via the Anti-Anger passive-ignore circuit breaker, or stay silent.
     */
    fun evaluate(
        prefs: UserPreferences,
        activeTasks: List<TaskEntity>,
        signal: DistractionUsageSignal,
        distractingPackages: Set<String>,
        nowMillis: Long,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): DistractionDecision {
        val state = parseState(prefs.distractionGuardStateJson, nowMillis, zoneId)

        if (!prefs.distractionGuardEnabled) {
            return DistractionDecision(
                shouldFire = false,
                suppressReason = "Distraction Guard disabled",
                updatedState = state
            )
        }
        if (!signal.isScreenInteractive || signal.isDeviceLocked || signal.isFocusSessionActive) {
            return DistractionDecision(
                shouldFire = false,
                suppressReason = if (signal.isFocusSessionActive) "Focus session active" else "Screen inactive or locked",
                updatedState = state
            )
        }

        val fgPkg = signal.foregroundPackage
        val isDistractingApp = !fgPkg.isNullOrBlank() && fgPkg in distractingPackages
        if (!isDistractingApp) {
            // User exited distracting app -> clear active episode cleanly while preserving daily budget & backoff
            val clearedEpisode = state.copy(
                activePackage = "",
                activeAppLabel = "",
                activeTaskId = "",
                activeTaskTitle = "",
                activeIsDuolingoTrack = false,
                episodeStartedAtMillis = 0L,
                episodeStage = 0,
                lastAlertSentAtMillis = 0L,
                episodeStoodDown = false
            )
            return DistractionDecision(
                shouldFire = false,
                shouldStandDownAndClear = state.episodeStage > 0,
                suppressReason = "No active distraction",
                updatedState = clearedEpisode
            )
        }

        if (signal.isDndActive) {
            return DistractionDecision(
                shouldFire = false,
                suppressReason = "Do Not Disturb active",
                updatedState = state
            )
        }

        val (targetTask, track) = selectTargetTask(activeTasks, prefs, state, nowMillis)
            ?: return DistractionDecision(
                shouldFire = false,
                suppressReason = "No actionable tasks waiting",
                updatedState = state
            )

        val appLabel = signal.foregroundAppLabel.ifBlank { friendlyLabelFromPackage(fgPkg!!) }
        val triggerMode = DistractionTriggerMode.fromKey(prefs.distractionTriggerMode)

        return when (track) {
            DistractionTrack.DUOLINGO_MAX_URGENT -> evaluateDuolingoMaxTrack(
                prefs = prefs,
                state = state,
                task = targetTask,
                fgPkg = fgPkg!!,
                appLabel = appLabel,
                signal = signal,
                triggerMode = triggerMode,
                nowMillis = nowMillis
            )
            DistractionTrack.NORMAL_ANTI_ANGER -> evaluateNormalAntiAngerTrack(
                prefs = prefs,
                state = state,
                task = targetTask,
                fgPkg = fgPkg!!,
                appLabel = appLabel,
                signal = signal,
                triggerMode = triggerMode,
                nowMillis = nowMillis
            )
        }
    }

    private fun evaluateDuolingoMaxTrack(
        prefs: UserPreferences,
        state: DistractionGuardState,
        task: TaskEntity,
        fgPkg: String,
        appLabel: String,
        signal: DistractionUsageSignal,
        triggerMode: DistractionTriggerMode,
        nowMillis: Long
    ): DistractionDecision {
        // Respect compressed per-task snooze (10m -> 20m -> 30m max)
        val taskSnoozeUntil = state.urgentSnoozeUntilByTask[task.id] ?: 0L
        if (taskSnoozeUntil > nowMillis) {
            return DistractionDecision(
                shouldFire = false,
                track = DistractionTrack.DUOLINGO_MAX_URGENT,
                targetTask = task,
                suppressReason = "Urgent snooze breather active",
                updatedState = state
            )
        }

        // Immediate intercept in SMART_HYBRID and IMMEDIATE_ONLY; honor dwell only if explicitly SUSTAINED_ONLY
        val dwellThreshold = prefs.distractionDwellThresholdMinutes.coerceIn(1, 15)
        if (triggerMode == DistractionTriggerMode.SUSTAINED_ONLY &&
            signal.continuousDwellMinutes < dwellThreshold &&
            signal.recentDistractingSwitches < RAPID_SWITCH_THRESHOLD &&
            state.episodeStage == 0
        ) {
            return DistractionDecision(
                shouldFire = false,
                track = DistractionTrack.DUOLINGO_MAX_URGENT,
                targetTask = task,
                suppressReason = "Waiting for sustained dwell",
                updatedState = state
            )
        }

        val isSameEpisode = state.activeIsDuolingoTrack &&
            state.activeTaskId == task.id &&
            state.activePackage == fgPkg &&
            state.episodeStage > 0

        if (!isSameEpisode) {
            val stage1 = DuolingoEscalationStage.PLAYFUL_NUDGE
            val copy = buildDuolingoCopy(stage1, task.title, appLabel, signal.continuousDwellMinutes)
            val epStart = if (signal.continuousDwellMinutes > 0) {
                nowMillis - signal.continuousDwellMinutes * 60_000L
            } else {
                nowMillis
            }
            val updated = state.copy(
                activePackage = fgPkg,
                activeAppLabel = appLabel,
                activeTaskId = task.id,
                activeTaskTitle = task.title,
                activeIsDuolingoTrack = true,
                episodeStartedAtMillis = epStart,
                episodeStage = stage1.stage,
                lastAlertSentAtMillis = nowMillis,
                episodeStoodDown = false
            )
            return DistractionDecision(
                shouldFire = true,
                track = DistractionTrack.DUOLINGO_MAX_URGENT,
                stage = stage1.stage,
                targetTask = task,
                title = copy.title,
                message = copy.message,
                stageBadge = copy.badge,
                stickyNotification = copy.sticky,
                nextCheckDelayMinutes = stage1.nextFollowUpMinutes,
                updatedState = updated
            )
        }

        val currentStage = DuolingoEscalationStage.fromStage(state.episodeStage)
        val minsSinceLast = ((nowMillis - state.lastAlertSentAtMillis) / 60_000L).coerceAtLeast(0L)
        if (minsSinceLast < currentStage.nextFollowUpMinutes) {
            return DistractionDecision(
                shouldFire = false,
                track = DistractionTrack.DUOLINGO_MAX_URGENT,
                stage = currentStage.stage,
                targetTask = task,
                nextCheckDelayMinutes = (currentStage.nextFollowUpMinutes - minsSinceLast.toInt()).coerceAtLeast(1),
                suppressReason = "Waiting for next Duolingo stage interval",
                updatedState = state
            )
        }

        val nextStage = DuolingoEscalationStage.fromStage((currentStage.stage + 1).coerceAtMost(5))
        val elapsedMins = maxOf(
            signal.continuousDwellMinutes,
            ((nowMillis - state.episodeStartedAtMillis) / 60_000L).toInt().coerceAtLeast(1)
        )
        val copy = buildDuolingoCopy(nextStage, task.title, appLabel, elapsedMins)
        val updated = state.copy(
            activeAppLabel = appLabel,
            activeTaskTitle = task.title,
            episodeStage = nextStage.stage,
            lastAlertSentAtMillis = nowMillis
        )
        return DistractionDecision(
            shouldFire = true,
            track = DistractionTrack.DUOLINGO_MAX_URGENT,
            stage = nextStage.stage,
            targetTask = task,
            title = copy.title,
            message = copy.message,
            stageBadge = copy.badge,
            stickyNotification = copy.sticky,
            nextCheckDelayMinutes = nextStage.nextFollowUpMinutes,
            updatedState = updated
        )
    }

    private fun evaluateNormalAntiAngerTrack(
        prefs: UserPreferences,
        state: DistractionGuardState,
        task: TaskEntity,
        fgPkg: String,
        appLabel: String,
        signal: DistractionUsageSignal,
        triggerMode: DistractionTriggerMode,
        nowMillis: Long
    ): DistractionDecision {
        // Anti-Anger Valve 1: 1-tap Off-Duty pause
        if (prefs.distractionOffDutyUntilMillis > nowMillis) {
            return DistractionDecision(
                shouldFire = false,
                track = DistractionTrack.NORMAL_ANTI_ANGER,
                targetTask = task,
                suppressReason = "Off-Duty quiet mode active",
                updatedState = state
            )
        }

        // Anti-Anger Valve 2: Exponential Dismiss or Passive-Ignore Backoff
        if (state.backoffUntilMillis > nowMillis) {
            return DistractionDecision(
                shouldFire = false,
                track = DistractionTrack.NORMAL_ANTI_ANGER,
                targetTask = task,
                suppressReason = "Anti-anger backoff active",
                updatedState = state
            )
        }

        // Anti-Anger Valve 3: Episode already stood down (deliberate ignore respected)
        if (state.episodeStoodDown && state.activePackage == fgPkg) {
            return DistractionDecision(
                shouldFire = false,
                track = DistractionTrack.NORMAL_ANTI_ANGER,
                targetTask = task,
                suppressReason = "Episode stood down to avoid nagging",
                updatedState = state
            )
        }

        val maxStrikes = prefs.distractionMaxStrikesPerEpisode.coerceIn(1, 2)
        val followUpGap = prefs.distractionFollowUpGapMinutes.coerceIn(2, 10)
        val dailyCap = prefs.distractionDailyBudgetCap.coerceIn(1, 12)
        val isSameEpisode = !state.activeIsDuolingoTrack &&
            state.activePackage == fgPkg &&
            state.episodeStage > 0

        if (isSameEpisode) {
            val minsSinceLast = ((nowMillis - state.lastAlertSentAtMillis) / 60_000L).coerceAtLeast(0L)
            if (minsSinceLast < followUpGap) {
                return DistractionDecision(
                    shouldFire = false,
                    track = DistractionTrack.NORMAL_ANTI_ANGER,
                    stage = state.episodeStage,
                    targetTask = task,
                    nextCheckDelayMinutes = (followUpGap - minsSinceLast.toInt()).coerceAtLeast(1),
                    suppressReason = "Waiting for follow-up / stand-down check",
                    updatedState = state
                )
            }

            // Anti-Anger Valve 4: 2-Strike Ceiling -> Automatic Passive-Ignore Circuit Breaker!
            if (state.episodeStage >= maxStrikes) {
                val nextPassiveCount = state.passiveIgnoreCount + 1
                val coolOffMins = computePassiveIgnoreCoolOffMinutes(nextPassiveCount)
                val stoodDownState = state.copy(
                    episodeStoodDown = true,
                    passiveIgnoreCount = nextPassiveCount,
                    backoffUntilMillis = nowMillis + coolOffMins * 60_000L
                )
                return DistractionDecision(
                    shouldFire = false,
                    shouldStandDownAndClear = true,
                    track = DistractionTrack.NORMAL_ANTI_ANGER,
                    stage = state.episodeStage,
                    targetTask = task,
                    suppressReason = "Passive-ignore circuit breaker engaged (${coolOffMins}m cool-off)",
                    updatedState = stoodDownState
                )
            }

            // Fire Strike 2 (Firm Final Nudge, still swipeable & never locked)
            val elapsedMins = maxOf(
                signal.continuousDwellMinutes,
                ((nowMillis - state.episodeStartedAtMillis) / 60_000L).toInt().coerceAtLeast(followUpGap)
            )
            val updated = state.copy(
                activeAppLabel = appLabel,
                activeTaskId = task.id,
                activeTaskTitle = task.title,
                episodeStage = 2,
                lastAlertSentAtMillis = nowMillis
            )
            return DistractionDecision(
                shouldFire = true,
                track = DistractionTrack.NORMAL_ANTI_ANGER,
                stage = 2,
                targetTask = task,
                title = "${elapsedMins}m in $appLabel · Final gentle nudge",
                message = "Last tap for now — want a 2-minute launch on \"${task.title}\"? Ignore or swipe to stay quiet.",
                stageBadge = "STRIKE 2/$maxStrikes · FINAL TAP",
                stickyNotification = false,
                nextCheckDelayMinutes = followUpGap,
                updatedState = updated
            )
        }

        // Anti-Anger Valve 5: Daily Alert Budget Ceiling (checked before starting a new episode)
        if (state.dailyInterventionsSent >= dailyCap) {
            return DistractionDecision(
                shouldFire = false,
                track = DistractionTrack.NORMAL_ANTI_ANGER,
                targetTask = task,
                suppressReason = "Daily budget ($dailyCap/day) reached",
                updatedState = state
            )
        }

        // Sustained dwell check (unless IMMEDIATE_ONLY)
        val dwellThreshold = prefs.distractionDwellThresholdMinutes.coerceIn(1, 15)
        val rapidBurstDetected = signal.recentDistractingSwitches >= RAPID_SWITCH_THRESHOLD
        val dwellSatisfied = triggerMode == DistractionTriggerMode.IMMEDIATE_ONLY ||
            signal.continuousDwellMinutes >= dwellThreshold ||
            rapidBurstDetected
        if (!dwellSatisfied) {
            return DistractionDecision(
                shouldFire = false,
                track = DistractionTrack.NORMAL_ANTI_ANGER,
                targetTask = task,
                suppressReason = "Below ${dwellThreshold}m dwell threshold",
                updatedState = state
            )
        }

        // Fire Strike 1 (Calm Wake-Up Tap)
        val epStart = if (signal.continuousDwellMinutes > 0) {
            nowMillis - signal.continuousDwellMinutes * 60_000L
        } else {
            nowMillis
        }
        val triggerPhrase = if (rapidBurstDetected && signal.continuousDwellMinutes < dwellThreshold) {
            "App-hopping in $appLabel"
        } else if (signal.continuousDwellMinutes > 0) {
            "${signal.continuousDwellMinutes}m in $appLabel"
        } else {
            "Opened $appLabel"
        }
        val updated = state.copy(
            activePackage = fgPkg,
            activeAppLabel = appLabel,
            activeTaskId = task.id,
            activeTaskTitle = task.title,
            activeIsDuolingoTrack = false,
            episodeStartedAtMillis = epStart,
            episodeStage = 1,
            lastAlertSentAtMillis = nowMillis,
            episodeStoodDown = false,
            dailyInterventionsSent = state.dailyInterventionsSent + 1
        )
        return DistractionDecision(
            shouldFire = true,
            track = DistractionTrack.NORMAL_ANTI_ANGER,
            stage = 1,
            targetTask = task,
            title = "$triggerPhrase · Ready to jump back?",
            message = "\"${task.title}\" is waiting. Tap Start Focus for a quick 2m launch, or swipe away to back off.",
            stageBadge = "STRIKE 1/$maxStrikes · WAKE-UP",
            stickyNotification = false,
            nextCheckDelayMinutes = followUpGap,
            updatedState = updated
        )
    }

    /**
     * Track 1 exponential dismiss/swipe backoff: base=20m -> 20m -> 45m -> 120m -> 240m.
     */
    fun computeDismissBackoffMinutes(consecutiveDismissCount: Int, baseMinutes: Int = 20): Int {
        val safeBase = baseMinutes.coerceIn(10, 60)
        val scale = safeBase / 20.0
        val raw = when (consecutiveDismissCount.coerceAtLeast(1)) {
            1 -> 20
            2 -> 45
            3 -> 120
            else -> 240
        }
        return (raw * scale).roundToInt().coerceIn(safeBase, 240)
    }

    /**
     * Track 1 passive-ignore automatic cool-off: 45m -> 120m -> 240m.
     */
    fun computePassiveIgnoreCoolOffMinutes(passiveIgnoreCount: Int): Int = when (passiveIgnoreCount.coerceAtLeast(1)) {
        1 -> 45
        2 -> 120
        else -> 240
    }

    /**
     * Track 2 Duolingo Max compressed snooze breather: 10m -> 20m -> 30m (capped at user's snooze cap).
     */
    fun computeDuolingoCompressedSnoozeMinutes(snoozeCount: Int, maxCapMinutes: Int = 30): Int {
        val cap = maxCapMinutes.coerceIn(10, 30)
        val raw = when (snoozeCount.coerceAtLeast(1)) {
            1 -> 10
            2 -> 20
            else -> 30
        }
        return raw.coerceAtMost(cap)
    }

    /**
     * Records a deliberate Dismiss button tap OR Android notification Swipe-Away (`deleteIntent`).
     * Returns `(updatedStateJson, appliedBackoffMinutes)`.
     */
    fun recordDismissOrSwipe(
        existingStateJson: String?,
        prefs: UserPreferences,
        isDuolingoTrack: Boolean,
        taskId: String?,
        nowMillis: Long,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): Pair<String, Int> {
        val state = parseState(existingStateJson, nowMillis, zoneId)
        return if (isDuolingoTrack && !taskId.isNullOrBlank()) {
            val nextCount = (state.urgentSnoozeCountByTask[taskId] ?: 0) + 1
            val snoozeMins = computeDuolingoCompressedSnoozeMinutes(
                snoozeCount = nextCount,
                maxCapMinutes = prefs.duolingoMaxSnoozeCapMinutes
            )
            val updatedCounts = state.urgentSnoozeCountByTask.toMutableMap().apply { put(taskId, nextCount) }
            val updatedUntils = state.urgentSnoozeUntilByTask.toMutableMap().apply {
                put(taskId, nowMillis + snoozeMins * 60_000L)
            }
            val updated = state.copy(
                urgentSnoozeCountByTask = updatedCounts,
                urgentSnoozeUntilByTask = updatedUntils
            )
            encodeState(updated) to snoozeMins
        } else {
            val nextDismiss = state.consecutiveDismissCount + 1
            val backoffMins = computeDismissBackoffMinutes(
                consecutiveDismissCount = nextDismiss,
                baseMinutes = prefs.distractionDismissBackoffBaseMinutes
            )
            val updated = state.copy(
                consecutiveDismissCount = nextDismiss,
                backoffUntilMillis = nowMillis + backoffMins * 60_000L,
                episodeStage = 0,
                episodeStoodDown = true
            )
            encodeState(updated) to backoffMins
        }
    }

    /**
     * Resets all dismiss & passive-ignore backoff counters when the user starts Focus, completes
     * a Focus session, completes a task, or reschedules cleanly.
     */
    fun recordFocusOrActionReset(
        existingStateJson: String?,
        taskId: String? = null,
        nowMillis: Long,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): String {
        val state = parseState(existingStateJson, nowMillis, zoneId)
        val updatedCounts = state.urgentSnoozeCountByTask.toMutableMap().apply {
            if (!taskId.isNullOrBlank()) remove(taskId) else clear()
        }
        val updatedUntils = state.urgentSnoozeUntilByTask.toMutableMap().apply {
            if (!taskId.isNullOrBlank()) remove(taskId) else clear()
        }
        val updated = state.copy(
            activePackage = "",
            activeAppLabel = "",
            activeTaskId = "",
            activeTaskTitle = "",
            activeIsDuolingoTrack = false,
            episodeStartedAtMillis = 0L,
            episodeStage = 0,
            lastAlertSentAtMillis = 0L,
            episodeStoodDown = false,
            consecutiveDismissCount = 0,
            passiveIgnoreCount = 0,
            backoffUntilMillis = 0L,
            urgentSnoozeCountByTask = updatedCounts,
            urgentSnoozeUntilByTask = updatedUntils
        )
        return encodeState(updated)
    }

    /**
     * Conscious emergency escape valve for Track 2: mutes Duolingo Max escalation for a specific
     * Urgent & Important task for the rest of today.
     */
    fun recordMuteUrgentTaskToday(
        existingStateJson: String?,
        taskId: String,
        nowMillis: Long,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): String {
        val state = parseState(existingStateJson, nowMillis, zoneId)
        val updatedMuted = state.mutedUrgentTaskIdsToday + taskId
        val clearEpisode = state.activeTaskId == taskId
        val updated = state.copy(
            mutedUrgentTaskIdsToday = updatedMuted,
            activePackage = if (clearEpisode) "" else state.activePackage,
            activeTaskId = if (clearEpisode) "" else state.activeTaskId,
            activeTaskTitle = if (clearEpisode) "" else state.activeTaskTitle,
            activeIsDuolingoTrack = if (clearEpisode) false else state.activeIsDuolingoTrack,
            episodeStage = if (clearEpisode) 0 else state.episodeStage
        )
        return encodeState(updated)
    }

    /**
     * Builds a concise live status summary for the Settings → Notifications Guard Status Strip.
     */
    fun buildStatusSummary(
        prefs: UserPreferences,
        hasUsageAccess: Boolean,
        nowMillis: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault()
    ): DistractionGuardStatusSummary {
        val state = parseState(prefs.distractionGuardStateJson, nowMillis, zoneId)
        val cap = prefs.distractionDailyBudgetCap.coerceIn(1, 12)
        if (!prefs.distractionGuardEnabled) {
            return DistractionGuardStatusSummary(
                badge = "PAUSED",
                detail = "Distraction Guard is off — zero background nudges will fire.",
                isQuietOrBackedOff = true,
                dailyUsed = state.dailyInterventionsSent,
                dailyCap = cap
            )
        }
        if (!hasUsageAccess) {
            return DistractionGuardStatusSummary(
                badge = "NEEDS USAGE ACCESS",
                detail = "Grant Usage Access above so NeuroFlow only nudges when you're distracted.",
                isQuietOrBackedOff = true,
                dailyUsed = state.dailyInterventionsSent,
                dailyCap = cap
            )
        }
        if (prefs.distractionOffDutyUntilMillis > nowMillis) {
            val minsLeft = ((prefs.distractionOffDutyUntilMillis - nowMillis) / 60_000L).toInt().coerceAtLeast(1)
            return DistractionGuardStatusSummary(
                badge = "OFF-DUTY ${PopupIntelligenceEngine.formatDurationCompactMinutes(minsLeft).uppercase()}",
                detail = "Normal reminders paused for ${PopupIntelligenceEngine.formatDurationCompactMinutes(minsLeft)} · ${state.dailyInterventionsSent}/$cap used today.",
                isQuietOrBackedOff = true,
                dailyUsed = state.dailyInterventionsSent,
                dailyCap = cap
            )
        }
        if (state.backoffUntilMillis > nowMillis) {
            val minsLeft = ((state.backoffUntilMillis - nowMillis) / 60_000L).toInt().coerceAtLeast(1)
            return DistractionGuardStatusSummary(
                badge = "COOL-OFF ${PopupIntelligenceEngine.formatDurationCompactMinutes(minsLeft).uppercase()}",
                detail = "Anti-anger backoff active for ${PopupIntelligenceEngine.formatDurationCompactMinutes(minsLeft)} after dismiss/ignore · ${state.dailyInterventionsSent}/$cap today.",
                isQuietOrBackedOff = true,
                dailyUsed = state.dailyInterventionsSent,
                dailyCap = cap
            )
        }
        if (state.dailyInterventionsSent >= cap) {
            return DistractionGuardStatusSummary(
                badge = "BUDGET REACHED",
                detail = "Daily cap ($cap/$cap) reached for normal tasks. Only Urgent & Important Duolingo Max remains armed.",
                isQuietOrBackedOff = true,
                dailyUsed = state.dailyInterventionsSent,
                dailyCap = cap
            )
        }
        val mode = DistractionTriggerMode.fromKey(prefs.distractionTriggerMode)
        val duolingoSuffix = if (prefs.duolingoMaxUrgentEnabled) " · Duolingo Max armed for Urgent & Important" else ""
        return DistractionGuardStatusSummary(
            badge = "ARMED",
            detail = "${mode.label} (${prefs.distractionDwellThresholdMinutes}m dwell) · ${state.dailyInterventionsSent}/$cap normal nudges used today$duolingoSuffix.",
            isQuietOrBackedOff = false,
            dailyUsed = state.dailyInterventionsSent,
            dailyCap = cap
        )
    }

    fun friendlyLabelFromPackage(packageName: String): String {
        val lower = packageName.lowercase()
        return when {
            "instagram" in lower -> "Instagram"
            "tiktok" in lower || "musically" in lower -> "TikTok"
            "youtube" in lower -> "YouTube"
            "twitter" in lower || lower == "com.x.android" -> "X"
            "reddit" in lower -> "Reddit"
            "facebook" in lower -> "Facebook"
            "snapchat" in lower -> "Snapchat"
            "netflix" in lower -> "Netflix"
            "twitch" in lower -> "Twitch"
            "discord" in lower -> "Discord"
            "whatsapp" in lower -> "WhatsApp"
            "telegram" in lower -> "Telegram"
            else -> packageName.substringAfterLast('.').replaceFirstChar { it.uppercaseChar() }
        }
    }
}
