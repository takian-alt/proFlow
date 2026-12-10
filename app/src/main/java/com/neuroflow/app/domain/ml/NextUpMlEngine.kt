package com.neuroflow.app.domain.ml

import com.neuroflow.app.data.local.entity.TaskEntity
import com.neuroflow.app.data.local.entity.resolveDeadlineEpochMillis
import com.neuroflow.app.data.local.entity.startOfLocalDay
import com.neuroflow.app.domain.model.EnergyLevel
import com.neuroflow.app.domain.model.Priority
import com.neuroflow.app.domain.model.Quadrant
import com.neuroflow.app.domain.model.StepByStepPlanCodec
import com.neuroflow.app.domain.model.TaskTimeWindow
import com.neuroflow.app.domain.scheduler.SchedulingFeedbackStore
import com.neuroflow.app.domain.scheduler.TaskBlockPlan
import com.neuroflow.app.domain.service.CircadianSnapshot
import com.neuroflow.app.domain.service.EnergyPhase
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * On-device Next Up ML personalization engine combining:
 * 1) 18-feature L2-regularized AdaGrad Contextual Logistic Bandit + Pairwise BPR updates
 * 2) Compact Sparse Nonlinear Feature Crosses (<=64 keys, AdaGrad + 14-day decay)
 * 3) Diagonal UCB exploration bonus (vanishes as confidence builds)
 * 4) Hierarchical Beta-Binomial Bayesian priors (14-day exponential half-life)
 * 5) Energy-aware dynamic circadian cooldowns + booster early wake-up
 * 6) Psychological friction detector + Real-world time-window & work-context resolvers
 */
object NextUpMlEngine {

    const val FEATURE_COUNT = 18
    private const val LEARNING_RATE = 0.28
    private const val CROSS_LEARNING_RATE = 0.24
    private const val L2_LAMBDA = 0.015
    private const val CROSS_L2_LAMBDA = 0.02
    private const val MAX_CROSS_KEYS = 64
    private const val EPS = 1e-6
    private const val HALF_LIFE_MILLIS = 14.0 * 86_400_000.0
    private const val PRUNE_CUTOFF_MILLIS = 42L * 86_400_000L
    private const val COOLDOWN_MAX_AGE_MILLIS = 48L * 3_600_000L
    private const val PSYCH_LOOKBACK_MILLIS = 3L * 3_600_000L
    private const val PAIRWISE_PENDING_TTL_MILLIS = 2L * 3_600_000L
    private const val PAIRWISE_IMMEDIATE_WEIGHT = 0.45
    private const val PAIRWISE_CONFIRM_WEIGHT = 0.55
    private const val DYNAMIC_COOLDOWN_MIN_MILLIS = 45L * 60_000L
    private const val DYNAMIC_COOLDOWN_MAX_MILLIS = 5L * 3_600_000L
    private val HHMM_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.US)

    private val FEATURE_NAMES = arrayOf(
        "Baseline preference",
        "Energy deficit",
        "Low-battery heavy task",
        "Peak-on-easy opportunity cost",
        "Duration load",
        "Unbroken monolith risk",
        "Micro-step progress",
        "Deadline urgency",
        "Impact & Frog weight",
        "Fatigue pressure",
        "Circadian phase alignment",
        "Avoidance / anxiety resistance",
        "Daily Frog emphasis",
        "Day completion progress",
        "Low-willpower friction",
        "Enjoyment vs dread",
        "Time-window fit",
        "Low-willpower x heavy task"
    )

    private val COLD_START_PRIOR_WEIGHTS = doubleArrayOf(
        0.10,   // 0: Baseline preference
        -0.65,  // 1: Energy deficit
        -0.75,  // 2: Low-battery heavy task
        -0.25,  // 3: Peak-on-easy opportunity cost
        -0.20,  // 4: Duration load
        -0.30,  // 5: Unbroken monolith risk
        0.45,   // 6: Micro-step progress
        0.85,   // 7: Deadline urgency (rescue-first)
        0.40,   // 8: Impact, Goal & Frog weight
        -0.35,  // 9: Fatigue pressure
        0.45,   // 10: Circadian phase alignment
        -0.25,  // 11: Avoidance / anxiety resistance
        0.35,   // 12: Daily Frog emphasis
        0.10,   // 13: Day completion progress
        -0.20,  // 14: Low-willpower friction
        0.30,   // 15: Enjoyment vs dread
        0.55,   // 16: Time-window fit
        -0.45   // 17: Low-willpower x heavy task
    )

    private data class DynamicResurfacePlan(
        val resurfaceAtMillis: Long,
        val label: String?,
        val recoveryEnergyThreshold: Int?
    )

    fun emptyState(): NextUpMlState = NextUpMlState(
        weights = COLD_START_PRIOR_WEIGHTS.copyOf(),
        diagGradSq = DoubleArray(FEATURE_COUNT) { 1.0 }
    )

    fun parseState(json: String?, nowMillis: Long = System.currentTimeMillis()): NextUpMlState {
        if (json.isNullOrBlank()) return emptyState()
        return runCatching {
            val root = JSONObject(json)
            val weights = COLD_START_PRIOR_WEIGHTS.copyOf()
            val wArr = root.optJSONArray("w")
            if (wArr != null) {
                for (i in 0 until minOf(FEATURE_COUNT, wArr.length())) {
                    weights[i] = wArr.optDouble(i, COLD_START_PRIOR_WEIGHTS[i]).coerceIn(-4.5, 4.5)
                }
            }
            val diag = DoubleArray(FEATURE_COUNT) { 1.0 }
            val hArr = root.optJSONArray("h")
            if (hArr != null) {
                for (i in 0 until minOf(FEATURE_COUNT, hArr.length())) {
                    diag[i] = hArr.optDouble(i, 1.0).coerceAtLeast(1.0)
                }
            }

            val cutoff = nowMillis - PRUNE_CUTOFF_MILLIS
            val buckets = mutableMapOf<String, BetaBucket>()
            val bObj = root.optJSONObject("b")
            if (bObj != null) {
                for (key in bObj.keys()) {
                    val item = bObj.optJSONObject(key) ?: continue
                    val lu = item.optLong("lu", nowMillis)
                    if (lu >= cutoff) {
                        buckets[key] = BetaBucket(
                            alpha = item.optDouble("a", 0.0).coerceAtLeast(0.0),
                            beta = item.optDouble("b", 0.0).coerceAtLeast(0.0),
                            lastUpdatedMillis = lu
                        )
                    }
                }
            }

            val crossWeights = mutableMapOf<String, CrossWeightEntry>()
            val cwObj = root.optJSONObject("cw")
            if (cwObj != null) {
                for (key in cwObj.keys()) {
                    val item = cwObj.optJSONObject(key) ?: continue
                    val lu = item.optLong("lu", nowMillis)
                    if (lu >= cutoff) {
                        crossWeights[key] = CrossWeightEntry(
                            weight = item.optDouble("w", 0.0).coerceIn(-2.5, 2.5),
                            diagGradSq = item.optDouble("h", 1.0).coerceIn(1.0, 10_000.0),
                            lastUpdatedMillis = lu
                        )
                    }
                }
            }

            val cooldowns = mutableMapOf<String, TaskCooldownEntry>()
            val cdObj = root.optJSONObject("cd")
            if (cdObj != null) {
                for (taskId in cdObj.keys()) {
                    val item = cdObj.optJSONObject(taskId) ?: continue
                    val resurfaceAt = item.optLong("until", 0L)
                    val skippedAt = item.optLong("at", nowMillis)
                    val reason = runCatching {
                        SkipReason.valueOf(item.optString("r", SkipReason.QUICK_SKIP.name))
                    }.getOrDefault(SkipReason.QUICK_SKIP)
                    val label = item.optString("lbl", "").takeIf { it.isNotBlank() }
                    val threshold = if (item.has("eth")) item.optInt("eth", -1).takeIf { it in 1..100 } else null
                    if (resurfaceAt > nowMillis && (nowMillis - skippedAt) <= COOLDOWN_MAX_AGE_MILLIS) {
                        cooldowns[taskId] = TaskCooldownEntry(
                            taskId = taskId,
                            resurfaceAtMillis = resurfaceAt,
                            reason = reason,
                            skippedAtMillis = skippedAt,
                            resurfaceLabel = label,
                            recoveryEnergyThreshold = threshold
                        )
                    }
                }
            }

            val skipEvents = mutableListOf<SkipTelemetryEvent>()
            val seArr = root.optJSONArray("se")
            if (seArr != null) {
                val eventCutoff = nowMillis - 48L * 3_600_000L
                for (i in 0 until seArr.length()) {
                    val item = seArr.optJSONObject(i) ?: continue
                    val ts = item.optLong("ts", 0L)
                    if (ts >= eventCutoff) {
                        val reason = runCatching {
                            SkipReason.valueOf(item.optString("r", SkipReason.QUICK_SKIP.name))
                        }.getOrDefault(SkipReason.QUICK_SKIP)
                        val tb = runCatching {
                            TimeBucket.valueOf(item.optString("tb", TimeBucket.MORNING.name))
                        }.getOrDefault(TimeBucket.MORNING)
                        skipEvents.add(
                            SkipTelemetryEvent(
                                timestampMillis = ts,
                                reason = reason,
                                category = item.optString("cat", "GENERAL"),
                                timeBucket = tb,
                                taskTitle = item.optString("title", "")
                            )
                        )
                    }
                }
            }

            val earlyAbandons = mutableListOf<Long>()
            val eaArr = root.optJSONArray("ea")
            if (eaArr != null) {
                val eaCutoff = nowMillis - 24L * 3_600_000L
                for (i in 0 until eaArr.length()) {
                    val ts = eaArr.optLong(i, 0L)
                    if (ts >= eaCutoff) earlyAbandons.add(ts)
                }
            }

            val pendingPair = root.optJSONObject("pp")?.let { pp ->
                val createdAt = pp.optLong("ts", 0L)
                if (createdAt > 0L && (nowMillis - createdAt) <= PAIRWISE_PENDING_TTL_MILLIS) {
                    val diffArr = pp.optJSONArray("d")
                    val diff = DoubleArray(FEATURE_COUNT) { 0.0 }
                    if (diffArr != null) {
                        for (i in 0 until minOf(FEATURE_COUNT, diffArr.length())) {
                            diff[i] = diffArr.optDouble(i, 0.0)
                        }
                    }
                    val chosenCross = buildList {
                        val arr = pp.optJSONArray("cc")
                        if (arr != null) for (i in 0 until arr.length()) add(arr.optString(i, ""))
                    }.filter { it.isNotBlank() }
                    val bypassedCross = buildList {
                        val arr = pp.optJSONArray("bc")
                        if (arr != null) for (i in 0 until arr.length()) add(arr.optString(i, ""))
                    }.filter { it.isNotBlank() }
                    PendingPairwiseChoice(
                        chosenTaskId = pp.optString("cid", ""),
                        bypassedTaskId = pp.optString("bid", ""),
                        featureDiff = diff,
                        chosenCrossKeys = chosenCross,
                        bypassedCrossKeys = bypassedCross,
                        chosenCategory = pp.optString("cat", "GENERAL"),
                        chosenPrimaryTag = pp.optString("tag", ""),
                        workContext = WorkContextPreset.fromName(pp.optString("ctx", "ANYWHERE")),
                        createdAtMillis = createdAt
                    ).takeIf { it.chosenTaskId.isNotBlank() && it.bypassedTaskId.isNotBlank() }
                } else null
            }

            NextUpMlState(
                weights = weights,
                diagGradSq = diag,
                totalSignals = root.optInt("n", 0).coerceAtLeast(0),
                positiveSignals = root.optInt("pos", 0).coerceAtLeast(0),
                skipSignals = root.optInt("skp", 0).coerceAtLeast(0),
                bayesianBuckets = buckets,
                taskCooldowns = cooldowns,
                skipEvents = skipEvents.takeLast(24),
                earlyAbandonTimestamps = earlyAbandons.takeLast(16),
                crossWeights = pruneCrossWeights(crossWeights, nowMillis),
                pendingPairwiseChoice = pendingPair,
                pairwiseUpdatesCount = root.optInt("pw", 0).coerceAtLeast(0)
            )
        }.getOrElse { emptyState() }
    }

    fun serializeState(state: NextUpMlState): String {
        val root = JSONObject()
        val wArr = JSONArray()
        for (i in 0 until FEATURE_COUNT) {
            wArr.put(round4(state.weights.getOrElse(i) { 0.0 }))
        }
        val hArr = JSONArray()
        for (i in 0 until FEATURE_COUNT) {
            hArr.put(round4(state.diagGradSq.getOrElse(i) { 1.0 }.coerceAtLeast(1.0)))
        }
        root.put("w", wArr)
        root.put("h", hArr)
        root.put("n", state.totalSignals)
        root.put("pos", state.positiveSignals)
        root.put("skp", state.skipSignals)
        root.put("pw", state.pairwiseUpdatesCount)

        val bObj = JSONObject()
        state.bayesianBuckets.forEach { (key, bucket) ->
            bObj.put(
                key,
                JSONObject().apply {
                    put("a", round4(bucket.alpha))
                    put("b", round4(bucket.beta))
                    put("lu", bucket.lastUpdatedMillis)
                }
            )
        }
        root.put("b", bObj)

        val cwObj = JSONObject()
        state.crossWeights.forEach { (key, entry) ->
            cwObj.put(
                key,
                JSONObject().apply {
                    put("w", round4(entry.weight))
                    put("h", round4(entry.diagGradSq.coerceAtLeast(1.0)))
                    put("lu", entry.lastUpdatedMillis)
                }
            )
        }
        root.put("cw", cwObj)

        val cdObj = JSONObject()
        state.taskCooldowns.forEach { (taskId, entry) ->
            cdObj.put(
                taskId,
                JSONObject().apply {
                    put("until", entry.resurfaceAtMillis)
                    put("at", entry.skippedAtMillis)
                    put("r", entry.reason.name)
                    if (!entry.resurfaceLabel.isNullOrBlank()) put("lbl", entry.resurfaceLabel)
                    if (entry.recoveryEnergyThreshold != null) put("eth", entry.recoveryEnergyThreshold)
                }
            )
        }
        root.put("cd", cdObj)

        val seArr = JSONArray()
        state.skipEvents.takeLast(24).forEach { ev ->
            seArr.put(
                JSONObject().apply {
                    put("ts", ev.timestampMillis)
                    put("r", ev.reason.name)
                    put("cat", ev.category)
                    put("tb", ev.timeBucket.name)
                    put("title", ev.taskTitle.take(40))
                }
            )
        }
        root.put("se", seArr)

        val eaArr = JSONArray()
        state.earlyAbandonTimestamps.takeLast(16).forEach { eaArr.put(it) }
        root.put("ea", eaArr)

        state.pendingPairwiseChoice?.let { pp ->
            root.put(
                "pp",
                JSONObject().apply {
                    put("cid", pp.chosenTaskId)
                    put("bid", pp.bypassedTaskId)
                    put("d", JSONArray().apply {
                        for (i in 0 until FEATURE_COUNT) put(round4(pp.featureDiff.getOrElse(i) { 0.0 }))
                    })
                    put("cc", JSONArray().apply { pp.chosenCrossKeys.forEach { put(it) } })
                    put("bc", JSONArray().apply { pp.bypassedCrossKeys.forEach { put(it) } })
                    put("cat", pp.chosenCategory)
                    put("tag", pp.chosenPrimaryTag)
                    put("ctx", pp.workContext.name)
                    put("ts", pp.createdAtMillis)
                }
            )
        }

        return root.toString()
    }

    fun parseMoodState(
        json: String?,
        nowMillis: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault()
    ): DailyWillpowerMoodState {
        if (json.isNullOrBlank()) return DailyWillpowerMoodState()
        return runCatching {
            val obj = JSONObject(json)
            val savedEpochDay = obj.optLong("day", 0L)
            val todayEpochDay = Instant.ofEpochMilli(nowMillis).atZone(zoneId).toLocalDate().toEpochDay()
            if (savedEpochDay != todayEpochDay) {
                DailyWillpowerMoodState(mood = null, epochDay = todayEpochDay, updatedAtMillis = 0L)
            } else {
                DailyWillpowerMoodState(
                    mood = WillpowerMood.fromName(obj.optString("mood", "")),
                    epochDay = savedEpochDay,
                    updatedAtMillis = obj.optLong("ts", 0L)
                )
            }
        }.getOrElse { DailyWillpowerMoodState() }
    }

    fun serializeMoodState(
        mood: WillpowerMood?,
        nowMillis: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault()
    ): String {
        if (mood == null) return ""
        val todayEpochDay = Instant.ofEpochMilli(nowMillis).atZone(zoneId).toLocalDate().toEpochDay()
        return JSONObject().apply {
            put("mood", mood.name)
            put("day", todayEpochDay)
            put("ts", nowMillis)
        }.toString()
    }

    fun computePsychologicalState(
        mlState: NextUpMlState,
        moodJson: String?,
        nowMillis: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault()
    ): PsychologicalState {
        val parsedMood = parseMoodState(moodJson, nowMillis, zoneId).mood
        val cutoff = nowMillis - PSYCH_LOOKBACK_MILLIS
        val recentSkips = mlState.skipEvents.filter { it.timestampMillis >= cutoff }
        val recentAbandons = mlState.earlyAbandonTimestamps.count { it >= cutoff }

        val lazyOrOverwhelmedSkips = recentSkips.count {
            it.reason == SkipReason.FEELING_LAZY ||
                it.reason == SkipReason.TOO_DRAINING ||
                it.reason == SkipReason.TOO_BIG_OVERWHELMED
        }
        val otherSkips = recentSkips.size - lazyOrOverwhelmedSkips
        val autoFriction = (lazyOrOverwhelmedSkips * 0.22) + (otherSkips * 0.10) + (recentAbandons * 0.18)

        val baseFriction = parsedMood?.frictionBaseline ?: 0.18
        val combinedFriction = if (parsedMood == WillpowerMood.SHARP) {
            (baseFriction + autoFriction * 0.5).coerceIn(0.0, 1.0)
        } else {
            maxOf(baseFriction, (0.18 + autoFriction).coerceIn(0.0, 1.0))
                .let { peak -> ((baseFriction * 0.45) + (peak * 0.55) + autoFriction * 0.25).coerceIn(0.0, 1.0) }
        }

        val effectiveMood = when {
            parsedMood != null && parsedMood != WillpowerMood.SHARP && parsedMood != WillpowerMood.STEADY -> parsedMood
            recentAbandons >= 2 || recentSkips.count { it.reason == SkipReason.TOO_BIG_OVERWHELMED } >= 1 -> WillpowerMood.STRESSED
            lazyOrOverwhelmedSkips >= 1 || recentSkips.size >= 2 || combinedFriction >= 0.52 -> WillpowerMood.LOW_WILL
            parsedMood != null -> parsedMood
            else -> WillpowerMood.STEADY
        }

        val isLowMotivation = effectiveMood == WillpowerMood.LOW_WILL ||
            effectiveMood == WillpowerMood.STRESSED ||
            combinedFriction >= 0.50 ||
            recentSkips.size >= 2

        val summary = when {
            effectiveMood == WillpowerMood.STRESSED -> "High friction · 2m starters prioritized"
            effectiveMood == WillpowerMood.LOW_WILL -> "Low-willpower mode · 2m starters active"
            effectiveMood == WillpowerMood.SHARP -> "Sharp momentum · deep work ready"
            else -> "Steady rhythm"
        }

        return PsychologicalState(
            effectiveMood = effectiveMood,
            manualMoodToday = parsedMood,
            frictionIndex = combinedFriction,
            isLowMotivationMode = isLowMotivation,
            recentSkipStreak = recentSkips.size,
            summaryLabel = summary
        )
    }

    fun evaluateTask(
        task: TaskEntity,
        mlState: NextUpMlState,
        psychState: PsychologicalState,
        availableEnergy: Int,
        phase: EnergyPhase,
        fatigueScore: Double = 0.0,
        dayProgressRatio: Double = 0.0,
        nowMillis: Long = System.currentTimeMillis(),
        wakeHour: Int = 7,
        isPinnedInFocus: Boolean = false,
        isScheduledNow: Boolean = false,
        zoneId: ZoneId = ZoneId.systemDefault(),
        contextSnapshot: MlContextSnapshot = MlContextSnapshot(),
        activeScheduledWindowStartMillis: Long? = null
    ): MlTaskEvaluation {
        val learnedWindow = inferLearnedTimeWindow(task, mlState, nowMillis)
        val windowResolution = TaskTimeWindowResolver.resolveForTask(
            task = task,
            nowMillis = nowMillis,
            wakeHour = wakeHour,
            learnedWindow = learnedWindow,
            zoneId = zoneId
        )
        val contextResolution = TaskContextResolver.resolveForTask(
            task = task,
            activePreset = contextSnapshot.activeWorkContext,
            bayesianBuckets = mlState.bayesianBuckets,
            nowMillis = nowMillis
        )

        val rawCooldown = mlState.taskCooldowns[task.id]?.takeIf { it.resurfaceAtMillis > nowMillis }
        val wokenBySchedule = rawCooldown != null &&
            rawCooldown.reason != SkipReason.MOVE_TO_TOMORROW &&
            ((isScheduledNow && activeScheduledWindowStartMillis != null &&
                rawCooldown.skippedAtMillis < activeScheduledWindowStartMillis) ||
                (task.lastAutoScheduledAt != null && task.lastAutoScheduledAt > rawCooldown.skippedAtMillis))
        val effectiveCooldown = if (wokenBySchedule) null else rawCooldown
        val hiddenByWindow = !windowResolution.isInWindow && !isPinnedInFocus && !isScheduledNow
        val hiddenByCooldown = effectiveCooldown != null && !isPinnedInFocus
        val hiddenByContext = !contextResolution.isCompatibleWithActive && !isPinnedInFocus && !isScheduledNow
        val isHidden = hiddenByWindow || hiddenByCooldown || hiddenByContext

        val hiddenReason = when {
            hiddenByContext -> contextResolution.badgeLabel ?: "Hidden in ${contextSnapshot.activeWorkContext.label}"
            hiddenByCooldown -> effectiveCooldown?.resurfaceLabel?.let { "Returns at $it" }
                ?: effectiveCooldown?.reason?.label
                ?: "Skipped temporarily"
            hiddenByWindow -> windowResolution.statusBadge ?: "Outside preferred time window"
            else -> null
        }
        val resurfaceAt = when {
            hiddenByCooldown && hiddenByWindow -> maxOf(effectiveCooldown!!.resurfaceAtMillis, windowResolution.nextWindowStartMillis ?: 0L)
            hiddenByCooldown -> effectiveCooldown!!.resurfaceAtMillis
            hiddenByWindow -> windowResolution.nextWindowStartMillis
            else -> null
        }

        val features = extractFeatures(
            task = task,
            windowResolution = windowResolution,
            psychState = psychState,
            availableEnergy = availableEnergy,
            phase = phase,
            fatigueScore = fatigueScore,
            dayProgressRatio = dayProgressRatio,
            nowMillis = nowMillis,
            zoneId = zoneId
        )

        var linearLogit = 0.0
        for (i in 0 until FEATURE_COUNT) {
            linearLogit += mlState.weights[i] * features[i]
        }

        val crossKeys = extractCrossKeys(task, psychState, nowMillis, zoneId, contextSnapshot)
        val (rawCrossLogit, topCrossKey, topCrossVal) = evaluateCrosses(crossKeys, mlState.crossWeights, nowMillis)

        val prob = sigmoid(linearLogit + rawCrossLogit)
        val confidenceScale = (0.35 + 0.65 * (mlState.totalSignals / 10.0)).coerceIn(0.35, 1.0)
        val banditCentered = (sigmoid(linearLogit) - 0.5) * 26.0 * confidenceScale
        val crossConfidenceScale = (mlState.totalSignals / 10.0).coerceIn(0.0, 1.0)
        val crossDelta = (rawCrossLogit * 4.5 * crossConfidenceScale).coerceIn(-6.0, 6.0)
        val topCrossReason = if (abs(topCrossVal) >= 0.14 && crossConfidenceScale > 0.1 && topCrossKey != null) {
            formatCrossReason(topCrossKey, topCrossVal > 0.0)
        } else null

        var ucbSum = 0.0
        for (i in 0 until FEATURE_COUNT) {
            val h = mlState.diagGradSq[i].coerceAtLeast(1.0)
            ucbSum += (features[i] * features[i]) / h
        }
        val ucbBonus = (2.4 * sqrt(ucbSum) / sqrt(1.0 + mlState.totalSignals)).coerceIn(0.0, 3.0) *
            if (mlState.totalSignals > 0) 1.0 else 0.0

        val bayesDelta = computeBayesianDelta(task, mlState, phase, nowMillis, zoneId)
        val windowNudge = when {
            windowResolution.window != TaskTimeWindow.ANYTIME && windowResolution.isClosingSoon -> 4.5
            windowResolution.window != TaskTimeWindow.ANYTIME && windowResolution.isInWindow -> 2.0
            !windowResolution.isInWindow -> -10.0
            else -> 0.0
        }
        val contextNudge = if (contextSnapshot.activeWorkContext != WorkContextPreset.ANYWHERE) {
            when {
                !contextResolution.isCompatibleWithActive -> -12.0
                contextResolution.badgeLabel != null -> 2.0
                else -> 0.0
            }
        } else 0.0

        val lowWillAdjustment = if (psychState.isLowMotivationMode) {
            val plannedMins = TaskBlockPlan.plannedMinutes(task)
            val hasSteps = StepByStepPlanCodec.parse(task.ifThenPlan).isNotEmpty()
            when {
                hasSteps && plannedMins <= 25 -> 2.5
                plannedMins <= 15 && task.energyLevel == EnergyLevel.LOW -> 2.0
                !hasSteps && plannedMins >= 45 && !task.isFrog && task.priority != Priority.HIGH -> -3.5
                else -> 0.0
            }
        } else 0.0

        val totalDelta = (banditCentered + crossDelta + ucbBonus + bayesDelta + windowNudge + contextNudge + lowWillAdjustment)
            .coerceIn(-24.0, 24.0)

        val plannedMins = TaskBlockPlan.plannedMinutes(task)
        val recommend2m = psychState.isLowMotivationMode &&
            (task.isFrog || task.priority == Priority.HIGH || task.quadrant == Quadrant.DO_FIRST ||
                task.isAnxietyTask || task.postponeCount >= 1 || plannedMins >= 20)

        val reasonSummary = buildReasonSummary(
            features = features,
            weights = mlState.weights,
            confidenceScale = confidenceScale,
            windowResolution = windowResolution,
            contextResolution = contextResolution,
            activeContext = contextSnapshot.activeWorkContext,
            bayesDelta = bayesDelta,
            crossDelta = crossDelta,
            topCrossReason = topCrossReason,
            recommend2m = recommend2m,
            totalDelta = totalDelta
        )

        return MlTaskEvaluation(
            taskId = task.id,
            mlDeltaPoints = totalDelta,
            predictedProbability = prob,
            ucbBonusPoints = ucbBonus,
            bayesianDeltaPoints = bayesDelta,
            reasonSummary = reasonSummary,
            timeWindowResolution = windowResolution,
            isHiddenByWindowOrCooldown = isHidden,
            hiddenReason = hiddenReason,
            resurfaceAtMillis = resurfaceAt,
            recommend2mStarter = recommend2m,
            crossDeltaPoints = crossDelta,
            topCrossReason = topCrossReason,
            contextResolution = contextResolution,
            isHiddenByContextPreset = hiddenByContext,
            isHiddenByCooldown = hiddenByCooldown,
            isHiddenByWindow = hiddenByWindow,
            cooldownReason = effectiveCooldown?.reason,
            cooldownSkippedAtMillis = effectiveCooldown?.skippedAtMillis
        )
    }

    fun recordSkip(
        mlState: NextUpMlState,
        task: TaskEntity,
        reason: SkipReason,
        availableEnergy: Int,
        phase: EnergyPhase,
        fatigueScore: Double = 0.0,
        dayProgressRatio: Double = 0.0,
        moodJson: String? = null,
        nowMillis: Long = System.currentTimeMillis(),
        wakeHour: Int = 7,
        zoneId: ZoneId = ZoneId.systemDefault(),
        contextSnapshot: MlContextSnapshot = MlContextSnapshot()
    ): NextUpMlState {
        val psych = computePsychologicalState(mlState, moodJson, nowMillis, zoneId)
        val effectiveTask = reason.assignsTimeWindow?.let { task.copy(timeWindow = it) } ?: task
        val windowResolution = TaskTimeWindowResolver.resolveForTask(
            task = effectiveTask,
            nowMillis = nowMillis,
            wakeHour = wakeHour,
            learnedWindow = inferLearnedTimeWindow(effectiveTask, mlState, nowMillis),
            zoneId = zoneId
        )
        val features = extractFeatures(
            task = effectiveTask,
            windowResolution = windowResolution,
            psychState = psych,
            availableEnergy = availableEnergy,
            phase = phase,
            fatigueScore = fatigueScore,
            dayProgressRatio = dayProgressRatio,
            nowMillis = nowMillis,
            zoneId = zoneId
        )
        val crossKeys = extractCrossKeys(effectiveTask, psych, nowMillis, zoneId, contextSnapshot)
        val (crossLogit, _, _) = evaluateCrosses(crossKeys, mlState.crossWeights, nowMillis)

        val weightMultiplier = if (reason == SkipReason.QUICK_SKIP) 0.35 else 1.0
        val (nextWeights, nextDiag, predErr) = updateAdaGrad(
            weights = mlState.weights,
            diagGradSq = mlState.diagGradSq,
            features = features,
            extraLogit = crossLogit,
            targetReward = reason.targetReward,
            learningWeight = weightMultiplier
        )
        val nextCrossWeights = updateCrossWeightsSingle(
            current = mlState.crossWeights,
            keys = crossKeys,
            err = predErr,
            learningWeight = weightMultiplier,
            nowMillis = nowMillis
        )

        val trainContextNegative = reason == SkipReason.WRONG_CONTEXT &&
            contextSnapshot.activeWorkContext != WorkContextPreset.ANYWHERE
        val nextBuckets = updateBayesianBuckets(
            buckets = mlState.bayesianBuckets,
            task = effectiveTask,
            phase = phase,
            isPositive = false,
            weight = weightMultiplier,
            nowMillis = nowMillis,
            zoneId = zoneId,
            assignedWindow = reason.assignsTimeWindow,
            contextPresetForAffinity = if (trainContextNegative) contextSnapshot.activeWorkContext else null,
            contextAffinityWeight = if (trainContextNegative) 1.5 else 0.0
        )

        val resurfacePlan = computeResurfacePlanForSkip(
            reason = reason,
            windowResolution = windowResolution,
            availableEnergy = availableEnergy,
            nowMillis = nowMillis,
            wakeHour = wakeHour,
            zoneId = zoneId,
            projectedTimeline = contextSnapshot.projectedTimeline
        )

        val nextCooldowns = mlState.taskCooldowns.toMutableMap()
        nextCooldowns[task.id] = TaskCooldownEntry(
            taskId = task.id,
            resurfaceAtMillis = resurfacePlan.resurfaceAtMillis,
            reason = reason,
            skippedAtMillis = nowMillis,
            resurfaceLabel = resurfacePlan.label,
            recoveryEnergyThreshold = resurfacePlan.recoveryEnergyThreshold
        )

        val zdt = Instant.ofEpochMilli(nowMillis).atZone(zoneId)
        val nextSkipEvents = (mlState.skipEvents + SkipTelemetryEvent(
            timestampMillis = nowMillis,
            reason = reason,
            category = resolveCategory(task),
            timeBucket = TimeBucket.fromHour(zdt.hour),
            taskTitle = task.title
        )).takeLast(24)

        return mlState.copy(
            weights = nextWeights,
            diagGradSq = nextDiag,
            totalSignals = mlState.totalSignals + 1,
            skipSignals = mlState.skipSignals + 1,
            bayesianBuckets = nextBuckets,
            taskCooldowns = nextCooldowns,
            skipEvents = nextSkipEvents,
            crossWeights = nextCrossWeights
        )
    }

    /**
     * Records an implicit pairwise "picked instead" choice when the user bypasses
     * [bypassedTask] (the top Next Up hero card) and launches [chosenTask] from the queue.
     * Applies a moderate immediate update (0.45) and stores a pending confirmation record
     * that Focus (>=5m dwell or completion) confirms with the remaining 0.55 weight.
     */
    fun recordPickedInstead(
        mlState: NextUpMlState,
        chosenTask: TaskEntity,
        bypassedTask: TaskEntity,
        availableEnergy: Int,
        phase: EnergyPhase,
        fatigueScoreChosen: Double = 0.0,
        fatigueScoreBypassed: Double = 0.0,
        dayProgressRatio: Double = 0.0,
        moodJson: String? = null,
        nowMillis: Long = System.currentTimeMillis(),
        wakeHour: Int = 7,
        zoneId: ZoneId = ZoneId.systemDefault(),
        contextSnapshot: MlContextSnapshot = MlContextSnapshot()
    ): NextUpMlState {
        if (chosenTask.id == bypassedTask.id) return mlState
        val psych = computePsychologicalState(mlState, moodJson, nowMillis, zoneId)
        val winChosen = TaskTimeWindowResolver.resolveForTask(
            task = chosenTask,
            nowMillis = nowMillis,
            wakeHour = wakeHour,
            learnedWindow = inferLearnedTimeWindow(chosenTask, mlState, nowMillis),
            zoneId = zoneId
        )
        val winBypassed = TaskTimeWindowResolver.resolveForTask(
            task = bypassedTask,
            nowMillis = nowMillis,
            wakeHour = wakeHour,
            learnedWindow = inferLearnedTimeWindow(bypassedTask, mlState, nowMillis),
            zoneId = zoneId
        )

        val xChosen = extractFeatures(
            task = chosenTask,
            windowResolution = winChosen,
            psychState = psych,
            availableEnergy = availableEnergy,
            phase = phase,
            fatigueScore = fatigueScoreChosen,
            dayProgressRatio = dayProgressRatio,
            nowMillis = nowMillis,
            zoneId = zoneId
        )
        val xBypassed = extractFeatures(
            task = bypassedTask,
            windowResolution = winBypassed,
            psychState = psych,
            availableEnergy = availableEnergy,
            phase = phase,
            fatigueScore = fatigueScoreBypassed,
            dayProgressRatio = dayProgressRatio,
            nowMillis = nowMillis,
            zoneId = zoneId
        )

        val diff = DoubleArray(FEATURE_COUNT) { i -> xChosen[i] - xBypassed[i] }
        val chosenCrossKeys = extractCrossKeys(chosenTask, psych, nowMillis, zoneId, contextSnapshot)
        val bypassedCrossKeys = extractCrossKeys(bypassedTask, psych, nowMillis, zoneId, contextSnapshot)

        val (nextWeights, nextDiag, nextCross) = applyPairwiseUpdate(
            weights = mlState.weights,
            diagGradSq = mlState.diagGradSq,
            crossWeights = mlState.crossWeights,
            featureDiff = diff,
            chosenCrossKeys = chosenCrossKeys,
            bypassedCrossKeys = bypassedCrossKeys,
            learningWeight = PAIRWISE_IMMEDIATE_WEIGHT,
            nowMillis = nowMillis
        )

        val pending = PendingPairwiseChoice(
            chosenTaskId = chosenTask.id,
            bypassedTaskId = bypassedTask.id,
            featureDiff = diff,
            chosenCrossKeys = chosenCrossKeys,
            bypassedCrossKeys = bypassedCrossKeys,
            chosenCategory = resolveCategory(chosenTask),
            chosenPrimaryTag = resolvePrimaryTag(chosenTask),
            workContext = contextSnapshot.activeWorkContext,
            createdAtMillis = nowMillis
        )

        val nextCooldowns = mlState.taskCooldowns.toMutableMap().apply { remove(chosenTask.id) }

        return mlState.copy(
            weights = nextWeights,
            diagGradSq = nextDiag,
            totalSignals = mlState.totalSignals + 1,
            positiveSignals = mlState.positiveSignals + 1,
            taskCooldowns = nextCooldowns,
            crossWeights = nextCross,
            pendingPairwiseChoice = pending,
            pairwiseUpdatesCount = mlState.pairwiseUpdatesCount + 1
        )
    }

    fun recordPositive(
        mlState: NextUpMlState,
        task: TaskEntity,
        signal: PositiveFeedbackSignal,
        availableEnergy: Int,
        phase: EnergyPhase,
        fatigueScore: Double = 0.0,
        dayProgressRatio: Double = 0.0,
        moodJson: String? = null,
        nowMillis: Long = System.currentTimeMillis(),
        wakeHour: Int = 7,
        zoneId: ZoneId = ZoneId.systemDefault(),
        contextSnapshot: MlContextSnapshot = MlContextSnapshot()
    ): NextUpMlState {
        val psych = computePsychologicalState(mlState, moodJson, nowMillis, zoneId)
        val windowResolution = TaskTimeWindowResolver.resolveForTask(
            task = task,
            nowMillis = nowMillis,
            wakeHour = wakeHour,
            learnedWindow = inferLearnedTimeWindow(task, mlState, nowMillis),
            zoneId = zoneId
        )
        val features = extractFeatures(
            task = task,
            windowResolution = windowResolution,
            psychState = psych,
            availableEnergy = availableEnergy,
            phase = phase,
            fatigueScore = fatigueScore,
            dayProgressRatio = dayProgressRatio,
            nowMillis = nowMillis,
            zoneId = zoneId
        )
        val crossKeys = extractCrossKeys(task, psych, nowMillis, zoneId, contextSnapshot)
        val (crossLogit, _, _) = evaluateCrosses(crossKeys, mlState.crossWeights, nowMillis)

        var (nextWeights, nextDiag, predErr) = updateAdaGrad(
            weights = mlState.weights,
            diagGradSq = mlState.diagGradSq,
            features = features,
            extraLogit = crossLogit,
            targetReward = signal.targetReward,
            learningWeight = signal.learningWeight
        )
        var nextCrossWeights = updateCrossWeightsSingle(
            current = mlState.crossWeights,
            keys = crossKeys,
            err = predErr,
            learningWeight = signal.learningWeight,
            nowMillis = nowMillis
        )

        // Confirm pending pairwise choice if this task was picked over Next Up and now sustained >=5m or completed
        var nextPending = mlState.pendingPairwiseChoice
        var nextPairwiseCount = mlState.pairwiseUpdatesCount
        val shouldConfirmPair = (signal == PositiveFeedbackSignal.FOCUS_DWELL_DEEP ||
            signal == PositiveFeedbackSignal.TASK_COMPLETED) &&
            nextPending != null &&
            nextPending.chosenTaskId == task.id &&
            (nowMillis - nextPending.createdAtMillis) <= PAIRWISE_PENDING_TTL_MILLIS

        if (shouldConfirmPair && nextPending != null) {
            val (pwW, pwH, pwC) = applyPairwiseUpdate(
                weights = nextWeights,
                diagGradSq = nextDiag,
                crossWeights = nextCrossWeights,
                featureDiff = nextPending.featureDiff,
                chosenCrossKeys = nextPending.chosenCrossKeys,
                bypassedCrossKeys = nextPending.bypassedCrossKeys,
                learningWeight = PAIRWISE_CONFIRM_WEIGHT,
                nowMillis = nowMillis
            )
            nextWeights = pwW
            nextDiag = pwH
            nextCrossWeights = pwC
            nextPending = null
            nextPairwiseCount += 1
        }

        val activePresetForAffinity = contextSnapshot.activeWorkContext
            .takeIf { it != WorkContextPreset.ANYWHERE }
        val nextBuckets = updateBayesianBuckets(
            buckets = mlState.bayesianBuckets,
            task = task,
            phase = phase,
            isPositive = true,
            weight = signal.learningWeight,
            nowMillis = nowMillis,
            zoneId = zoneId,
            assignedWindow = windowResolution.window.takeIf { it != TaskTimeWindow.ANYTIME },
            contextPresetForAffinity = activePresetForAffinity,
            contextAffinityWeight = if (activePresetForAffinity != null) signal.learningWeight else 0.0
        )

        val nextCooldowns = mlState.taskCooldowns.toMutableMap().apply { remove(task.id) }

        return mlState.copy(
            weights = nextWeights,
            diagGradSq = nextDiag,
            totalSignals = mlState.totalSignals + 1,
            positiveSignals = mlState.positiveSignals + 1,
            bayesianBuckets = nextBuckets,
            taskCooldowns = nextCooldowns,
            crossWeights = nextCrossWeights,
            pendingPairwiseChoice = nextPending,
            pairwiseUpdatesCount = nextPairwiseCount
        )
    }

    fun recordEarlyAbandon(
        mlState: NextUpMlState,
        task: TaskEntity,
        availableEnergy: Int,
        phase: EnergyPhase,
        fatigueScore: Double = 0.0,
        dayProgressRatio: Double = 0.0,
        moodJson: String? = null,
        nowMillis: Long = System.currentTimeMillis(),
        wakeHour: Int = 7,
        zoneId: ZoneId = ZoneId.systemDefault(),
        contextSnapshot: MlContextSnapshot = MlContextSnapshot()
    ): NextUpMlState {
        val psych = computePsychologicalState(mlState, moodJson, nowMillis, zoneId)
        val windowResolution = TaskTimeWindowResolver.resolveForTask(
            task = task,
            nowMillis = nowMillis,
            wakeHour = wakeHour,
            learnedWindow = inferLearnedTimeWindow(task, mlState, nowMillis),
            zoneId = zoneId
        )
        val features = extractFeatures(
            task = task,
            windowResolution = windowResolution,
            psychState = psych,
            availableEnergy = availableEnergy,
            phase = phase,
            fatigueScore = fatigueScore,
            dayProgressRatio = dayProgressRatio,
            nowMillis = nowMillis,
            zoneId = zoneId
        )
        val crossKeys = extractCrossKeys(task, psych, nowMillis, zoneId, contextSnapshot)
        val (crossLogit, _, _) = evaluateCrosses(crossKeys, mlState.crossWeights, nowMillis)

        val signal = NegativeFeedbackSignal.FOCUS_EARLY_ABANDON
        val (nextWeights, nextDiag, predErr) = updateAdaGrad(
            weights = mlState.weights,
            diagGradSq = mlState.diagGradSq,
            features = features,
            extraLogit = crossLogit,
            targetReward = signal.targetReward,
            learningWeight = signal.learningWeight
        )
        val nextCrossWeights = updateCrossWeightsSingle(
            current = mlState.crossWeights,
            keys = crossKeys,
            err = predErr,
            learningWeight = signal.learningWeight,
            nowMillis = nowMillis
        )

        val nextBuckets = updateBayesianBuckets(
            buckets = mlState.bayesianBuckets,
            task = task,
            phase = phase,
            isPositive = false,
            weight = signal.learningWeight,
            nowMillis = nowMillis,
            zoneId = zoneId
        )

        val nextAbandons = (mlState.earlyAbandonTimestamps + nowMillis)
            .filter { it >= nowMillis - 24L * 3_600_000L }
            .takeLast(16)

        // Discard pending pairwise choice if the chosen task was abandoned <2m
        val nextPending = mlState.pendingPairwiseChoice?.takeUnless { it.chosenTaskId == task.id }

        return mlState.copy(
            weights = nextWeights,
            diagGradSq = nextDiag,
            totalSignals = mlState.totalSignals + 1,
            skipSignals = mlState.skipSignals + 1,
            bayesianBuckets = nextBuckets,
            earlyAbandonTimestamps = nextAbandons,
            crossWeights = nextCrossWeights,
            pendingPairwiseChoice = nextPending
        )
    }

    /**
     * Bidirectional ML bridge (Plan Schedule Feedback -> Next Up ML):
     * Transfers explicit thumbs-up / thumbs-down scheduling feedback from Plan into Next Up's
     * Bayesian affinity buckets, sparse feature crosses, and AdaGrad weights anchored to the
     * rated slot's hour and day-type. Uses attenuated transfer weights (0.65 positive / 0.70 negative)
     * without imposing a Flow task cooldown or inflating Next Up skip telemetry.
     */
    fun recordSchedulingFeedbackSignal(
        mlState: NextUpMlState,
        task: TaskEntity,
        slotHour: Int,
        slotDayEpochMillis: Long = System.currentTimeMillis(),
        isNegative: Boolean,
        reasonTag: String? = null,
        activeWorkContext: WorkContextPreset = WorkContextPreset.ANYWHERE,
        availableEnergy: Int = 60,
        phase: EnergyPhase? = null,
        moodJson: String? = null,
        nowMillis: Long = System.currentTimeMillis(),
        wakeHour: Int = 7,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): NextUpMlState {
        val normalizedTag = reasonTag?.trim()?.uppercase().orEmpty()
        // Only transfer overlapping time, energy, and place signals (not pure block-length requests).
        if (isNegative && normalizedTag.isNotEmpty() &&
            normalizedTag !in setOf("TOO_EARLY", "TOO_LATE", "TOO_LOW_ENERGY", "WRONG_CONTEXT", "ROUTINE_CONFLICT")
        ) {
            return mlState
        }

        val clampedHour = slotHour.coerceIn(0, 23)
        val slotDate = Instant.ofEpochMilli(slotDayEpochMillis).atZone(zoneId).toLocalDate()
        val slotEpochMillis = slotDate.atTime(clampedHour, 0).atZone(zoneId).toInstant().toEpochMilli()

        val inferredPhase = phase ?: inferPhaseForSlotHour(clampedHour, wakeHour)
        val effectivePhase = if (isNegative && normalizedTag == "TOO_LOW_ENERGY" &&
            inferredPhase !in setOf(EnergyPhase.DIP, EnergyPhase.WIND_DOWN, EnergyPhase.TROUGH)
        ) {
            EnergyPhase.DIP
        } else {
            inferredPhase
        }
        val effectiveEnergy = if (isNegative && normalizedTag == "TOO_LOW_ENERGY") {
            minOf(availableEnergy, 35)
        } else {
            availableEnergy
        }

        val psych = computePsychologicalState(mlState, moodJson, nowMillis, zoneId)
        val windowResolution = TaskTimeWindowResolver.resolveForTask(
            task = task,
            nowMillis = slotEpochMillis,
            wakeHour = wakeHour,
            learnedWindow = inferLearnedTimeWindow(task, mlState, nowMillis),
            zoneId = zoneId
        )
        val features = extractFeatures(
            task = task,
            windowResolution = windowResolution,
            psychState = psych,
            availableEnergy = effectiveEnergy,
            phase = effectivePhase,
            fatigueScore = if (isNegative && normalizedTag == "TOO_LOW_ENERGY") 65.0 else 25.0,
            dayProgressRatio = ((clampedHour - wakeHour).coerceAtLeast(0) / 16.0).coerceIn(0.0, 1.0),
            nowMillis = slotEpochMillis,
            zoneId = zoneId
        )
        val contextSnapshot = MlContextSnapshot(activeWorkContext = activeWorkContext)
        val crossKeys = extractCrossKeys(task, psych, slotEpochMillis, zoneId, contextSnapshot)
        val (crossLogit, _, _) = evaluateCrosses(crossKeys, mlState.crossWeights, nowMillis)

        val learningWeight = if (isNegative) 0.70 else 0.65
        val targetReward = if (isNegative) 0.12 else 0.90

        val (nextWeights, nextDiag, predErr) = updateAdaGrad(
            weights = mlState.weights,
            diagGradSq = mlState.diagGradSq,
            features = features,
            extraLogit = crossLogit,
            targetReward = targetReward,
            learningWeight = learningWeight
        )
        val nextCrossWeights = updateCrossWeightsSingle(
            current = mlState.crossWeights,
            keys = crossKeys,
            err = predErr,
            learningWeight = learningWeight,
            nowMillis = nowMillis
        )

        val trainContext = activeWorkContext != WorkContextPreset.ANYWHERE &&
            (normalizedTag == "WRONG_CONTEXT" || !isNegative)
        val contextWeight = when {
            !trainContext -> 0.0
            normalizedTag == "WRONG_CONTEXT" -> 1.15
            else -> 0.55
        }
        val nextBuckets = updateBayesianBuckets(
            buckets = mlState.bayesianBuckets,
            task = task,
            phase = effectivePhase,
            isPositive = !isNegative,
            weight = learningWeight,
            nowMillis = nowMillis,
            zoneId = zoneId,
            contextPresetForAffinity = if (trainContext) activeWorkContext else null,
            contextAffinityWeight = contextWeight,
            slotEpochMillis = slotEpochMillis
        )

        return mlState.copy(
            weights = nextWeights,
            diagGradSq = nextDiag,
            totalSignals = mlState.totalSignals + 1,
            positiveSignals = mlState.positiveSignals + if (!isNegative) 1 else 0,
            skipSignals = mlState.skipSignals + if (isNegative) 1 else 0,
            bayesianBuckets = nextBuckets,
            crossWeights = nextCrossWeights
        )
    }

    private fun inferPhaseForSlotHour(slotHour: Int, wakeHour: Int): EnergyPhase {
        val hoursSinceWake = ((slotHour - wakeHour) + 24) % 24
        return when {
            hoursSinceWake in 0..1 -> EnergyPhase.MORNING_RAMP
            hoursSinceWake in 2..5 -> EnergyPhase.PEAK
            hoursSinceWake in 6..8 -> EnergyPhase.DIP
            hoursSinceWake in 9..12 -> EnergyPhase.REBOUND
            hoursSinceWake in 13..15 -> EnergyPhase.WIND_DOWN
            else -> EnergyPhase.TROUGH
        }
    }

    /**
     * Re-evaluates active `TOO_DRAINING` cooldowns after the user logs a recovery booster
     * (nap, caffeine, walk, workout, rest break). Wakes tasks early when the boosted
     * usable energy crosses their recovery threshold.
     */
    fun refreshCooldownsAfterBooster(
        mlState: NextUpMlState,
        newUsableEnergy: Int,
        nowMillis: Long = System.currentTimeMillis()
    ): Pair<NextUpMlState, List<String>> {
        if (mlState.taskCooldowns.isEmpty()) return mlState to emptyList()
        val wokenIds = mutableListOf<String>()
        val remaining = mutableMapOf<String, TaskCooldownEntry>()
        mlState.taskCooldowns.forEach { (taskId, entry) ->
            val threshold = entry.recoveryEnergyThreshold
            val isDrainingCooldown = entry.reason == SkipReason.TOO_DRAINING && threshold != null
            val elapsedMillis = nowMillis - entry.skippedAtMillis
            val meetsThreshold = threshold != null && (
                (newUsableEnergy >= threshold && elapsedMillis >= 10 * 60_000L) ||
                    newUsableEnergy >= threshold + 5
                )
            if (isDrainingCooldown && meetsThreshold) {
                wokenIds.add(taskId)
            } else {
                remaining[taskId] = entry
            }
        }
        if (wokenIds.isEmpty()) return mlState to emptyList()
        return mlState.copy(taskCooldowns = remaining) to wokenIds
    }

    /**
     * Removes a single task's active skip cooldown without resetting learned ML weights or signals.
     */
    fun clearTaskCooldown(
        mlState: NextUpMlState,
        taskId: String
    ): NextUpMlState {
        if (!mlState.taskCooldowns.containsKey(taskId)) return mlState
        return mlState.copy(taskCooldowns = mlState.taskCooldowns - taskId)
    }

    fun confidencePercent(state: NextUpMlState): Int =
        ((state.totalSignals / 25.0).coerceIn(0.0, 1.0) * 100.0).roundToInt()

    /**
     * Builds a single anonymized JSONL decision snapshot for offline evaluation and prior calibration.
     * Omits all PII (no task title, notes, or raw tags).
     */
    fun buildDecisionSnapshotJson(
        task: TaskEntity,
        mlState: NextUpMlState,
        outcome: String,
        availableEnergy: Int,
        phase: EnergyPhase,
        fatigueScore: Double = 30.0,
        dayProgressRatio: Double = 0.0,
        moodJson: String? = null,
        nowMillis: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
        contextSnapshot: MlContextSnapshot = MlContextSnapshot(),
        isOvertimeActive: Boolean = false,
        evaluation: MlTaskEvaluation? = null
    ): String {
        val zdt = Instant.ofEpochMilli(nowMillis).atZone(zoneId)
        val psych = computePsychologicalState(mlState, moodJson, nowMillis, zoneId)
        val windowRes = TaskTimeWindowResolver.resolveForTask(
            task = task,
            nowMillis = nowMillis,
            zoneId = zoneId
        )
        val features = extractFeatures(
            task = task,
            windowResolution = windowRes,
            psychState = psych,
            availableEnergy = availableEnergy,
            phase = phase,
            fatigueScore = fatigueScore,
            dayProgressRatio = dayProgressRatio,
            nowMillis = nowMillis,
            zoneId = zoneId
        )
        val deadlineMillis = task.resolveDeadlineEpochMillis()
        val hoursToDeadline = deadlineMillis?.let { round4((it - nowMillis) / 3_600_000.0) }
        val steps = StepByStepPlanCodec.parse(task.ifThenPlan)
        return JSONObject().apply {
            put("ts", nowMillis)
            put("hour", zdt.hour)
            put("dow", zdt.dayOfWeek.value)
            put("outcome", outcome)
            put("energy", availableEnergy)
            put("phase", phase.name)
            put("fatigue", round4(fatigueScore))
            put("dayProgress", round4(dayProgressRatio))
            put("sleepDebt", round4(contextSnapshot.sleepDebtHours))
            put("caffMg", round4(contextSnapshot.activeCaffeineMg))
            put("crashWindow", contextSnapshot.isCrashWindow)
            put("overtime", isOvertimeActive)
            put("friction", round4(psych.frictionIndex))
            put("taskHash", task.id.hashCode().toUInt().toString(16))
            put("mins", TaskBlockPlan.plannedMinutes(task))
            put("taskEnergy", task.energyLevel.name)
            put("priority", task.priority.name)
            put("quadrant", task.quadrant.name)
            put("isFrog", task.isFrog)
            put("hasGoal", task.goalId != null)
            put("remReps", (task.targetRepetitions - task.completedRepetitions).coerceAtLeast(0))
            put("hasMicroSteps", steps.isNotEmpty())
            if (hoursToDeadline != null) put("hoursToDeadline", hoursToDeadline)
            put("postponeCount", task.postponeCount)
            if (evaluation != null) {
                put("predProb", round4(evaluation.predictedProbability))
                put("mlDelta", round4(evaluation.mlDeltaPoints))
            }
            put("features", JSONArray().apply {
                for (i in 0 until FEATURE_COUNT) put(round4(features[i]))
            })
        }.toString()
    }

    fun formatSummaryForLlm(
        mlJson: String?,
        moodJson: String?,
        nowMillis: Long = System.currentTimeMillis()
    ): String {
        val state = parseState(mlJson, nowMillis)
        if (state.totalSignals == 0 && moodJson.isNullOrBlank()) return ""
        val psych = computePsychologicalState(state, moodJson, nowMillis)
        val topReasons = state.skipEvents
            .groupingBy { it.reason.label }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .take(3)
            .joinToString(", ") { "${it.key} (${it.value}x)" }
        val topCrosses = state.crossWeights.entries
            .sortedByDescending { abs(it.value.weight) }
            .take(2)
            .filter { abs(it.value.weight) >= 0.18 }
            .joinToString(", ") { (k, v) -> formatCrossReason(k, v.weight > 0.0) }
        return buildString {
            append("Next-Up ML Telemetry: ")
            append("${state.totalSignals} signals (${state.positiveSignals} wins, ${state.skipSignals} skips, ${state.pairwiseUpdatesCount} pairwise), ")
            append("Mood=${psych.effectiveMood.label}, Friction=${(psych.frictionIndex * 100).roundToInt()}%.")
            if (topReasons.isNotBlank()) {
                append(" Top skip drivers: $topReasons.")
            }
            if (topCrosses.isNotBlank()) {
                append(" Learned patterns: $topCrosses.")
            }
        }
    }

    private fun computeResurfacePlanForSkip(
        reason: SkipReason,
        windowResolution: TimeWindowResolution,
        availableEnergy: Int,
        nowMillis: Long,
        wakeHour: Int,
        zoneId: ZoneId,
        projectedTimeline: List<CircadianSnapshot>
    ): DynamicResurfacePlan {
        if (reason == SkipReason.MOVE_TO_TOMORROW) {
            val today = startOfLocalDay(nowMillis)
            val tomorrow = today + 86_400_000L
            val wakeMillis = tomorrow + wakeHour.coerceIn(5, 10) * 3_600_000L
            return DynamicResurfacePlan(wakeMillis, "tomorrow morning", null)
        }
        val assignedWindow = reason.assignsTimeWindow
        if (assignedWindow != null) {
            val eval = TaskTimeWindowResolver.evaluateWindow(
                window = assignedWindow,
                source = TimeWindowSource.EXPLICIT,
                nowMillis = nowMillis,
                wakeHour = wakeHour,
                zoneId = zoneId
            )
            if (!eval.isInWindow && eval.nextWindowStartMillis != null) {
                val timeStr = Instant.ofEpochMilli(eval.nextWindowStartMillis).atZone(zoneId).toLocalTime().format(HHMM_FMT)
                return DynamicResurfacePlan(eval.nextWindowStartMillis, "${assignedWindow.shortLabel} ($timeStr)", null)
            }
            val nextTomorrow = TaskTimeWindowResolver.nextWindowStartMillis(
                window = assignedWindow,
                nowMillis = startOfLocalDay(nowMillis) + 86_400_000L,
                wakeHour = wakeHour,
                zoneId = zoneId
            )
            val until = minOf(nowMillis + 3L * 3_600_000L, nextTomorrow ?: (nowMillis + 3L * 3_600_000L))
            return DynamicResurfacePlan(until, null, null)
        }

        if (reason == SkipReason.TOO_DRAINING || reason == SkipReason.WRONG_TIME_OF_DAY) {
            val minTime = nowMillis + DYNAMIC_COOLDOWN_MIN_MILLIS
            val maxTime = nowMillis + DYNAMIC_COOLDOWN_MAX_MILLIS
            val targetEnergy = if (reason == SkipReason.TOO_DRAINING) {
                maxOf(availableEnergy + 12, 55).coerceAtMost(78)
            } else {
                maxOf(availableEnergy + 8, 50).coerceAtMost(75)
            }

            val reboundSnap = projectedTimeline
                .asSequence()
                .filter { it.timestampMillis in minTime..maxTime }
                .sortedBy { it.timestampMillis }
                .firstOrNull { snap ->
                    val isReboundPhase = snap.phase == EnergyPhase.REBOUND ||
                        snap.phase == EnergyPhase.PEAK ||
                        snap.phase == EnergyPhase.SURGE
                    (isReboundPhase && snap.usableEnergy >= availableEnergy + 5) ||
                        snap.usableEnergy >= targetEnergy
                }

            if (reboundSnap != null) {
                val timeStr = Instant.ofEpochMilli(reboundSnap.timestampMillis).atZone(zoneId).toLocalTime().format(HHMM_FMT)
                val phaseTag = if (reboundSnap.phase == EnergyPhase.PEAK || reboundSnap.phase == EnergyPhase.SURGE) {
                    "peak"
                } else {
                    "rebound"
                }
                return DynamicResurfacePlan(
                    resurfaceAtMillis = reboundSnap.timestampMillis,
                    label = "$timeStr $phaseTag",
                    recoveryEnergyThreshold = if (reason == SkipReason.TOO_DRAINING) targetEnergy else null
                )
            }

            val fallbackMillis = minOf(nowMillis + reason.defaultCooldownMinutes * 60_000L, maxTime)
            val fallbackTimeStr = Instant.ofEpochMilli(fallbackMillis).atZone(zoneId).toLocalTime().format(HHMM_FMT)
            return DynamicResurfacePlan(
                resurfaceAtMillis = fallbackMillis,
                label = if (reason == SkipReason.TOO_DRAINING) "$fallbackTimeStr or after booster" else fallbackTimeStr,
                recoveryEnergyThreshold = if (reason == SkipReason.TOO_DRAINING) targetEnergy else null
            )
        }

        return DynamicResurfacePlan(
            resurfaceAtMillis = nowMillis + reason.defaultCooldownMinutes * 60_000L,
            label = null,
            recoveryEnergyThreshold = null
        )
    }

    private fun extractFeatures(
        task: TaskEntity,
        windowResolution: TimeWindowResolution,
        psychState: PsychologicalState,
        availableEnergy: Int,
        phase: EnergyPhase,
        fatigueScore: Double,
        dayProgressRatio: Double,
        nowMillis: Long,
        zoneId: ZoneId
    ): DoubleArray {
        val x = DoubleArray(FEATURE_COUNT)
        val taskDemandScore = when (task.energyLevel) {
            EnergyLevel.HIGH -> 80.0
            EnergyLevel.MEDIUM -> 50.0
            EnergyLevel.LOW -> 20.0
        }
        val plannedMinutes = TaskBlockPlan.plannedMinutes(task).coerceAtLeast(5)
        val steps = StepByStepPlanCodec.parse(task.ifThenPlan)
        val hasMicroSteps = steps.isNotEmpty()
        val microStepRatio = if (steps.isNotEmpty()) {
            steps.count { it.completed }.toDouble() / steps.size.toDouble()
        } else 0.0

        val deadlineMillis = task.resolveDeadlineEpochMillis()
        val urgency = when {
            deadlineMillis == null -> 0.0
            deadlineMillis <= nowMillis -> 0.78
            else -> {
                val hoursLeft = (deadlineMillis - nowMillis) / 3_600_000.0
                when {
                    hoursLeft <= 6.0 -> 1.00
                    hoursLeft <= 14.0 -> 0.90
                    hoursLeft <= 24.0 -> 0.70
                    hoursLeft <= 72.0 -> 0.45
                    else -> 0.15
                }
            }
        }

        val circadianAlignment = computeCircadianAlignment(task, phase)
        val unbrokenInertia = if (!hasMicroSteps && plannedMinutes >= 30) 1.0 else 0.0

        x[0] = 1.0
        x[1] = ((taskDemandScore - availableEnergy) / 100.0).coerceIn(0.0, 1.0)
        x[2] = if (availableEnergy < 40 && plannedMinutes >= 45 && !hasMicroSteps) 1.0 else 0.0
        x[3] = if (phase == EnergyPhase.PEAK && task.energyLevel == EnergyLevel.LOW && availableEnergy >= 65) 1.0 else 0.0
        x[4] = (plannedMinutes / 90.0).coerceIn(0.0, 1.5)
        x[5] = unbrokenInertia
        x[6] = microStepRatio
        x[7] = urgency
        x[8] = ((task.impactScore.coerceIn(0, 100) / 100.0) * 0.55 +
            (if (task.isFrog) 0.25 else 0.0) +
            (if (task.goalId != null) 0.12 else 0.0) +
            (if (task.hasRemainingRepetitions()) 0.08 else 0.0)).coerceIn(0.0, 1.0)
        x[9] = (fatigueScore / 100.0).coerceIn(0.0, 1.0)
        x[10] = circadianAlignment
        x[11] = ((task.postponeCount / 5.0) + if (task.isAnxietyTask) 0.35 else 0.0).coerceIn(0.0, 1.0)
        x[12] = if (task.isFrog) 1.0 else 0.0
        x[13] = dayProgressRatio.coerceIn(0.0, 1.0)
        x[14] = psychState.frictionIndex.coerceIn(0.0, 1.0)
        x[15] = ((task.enjoymentScore.coerceIn(0, 100) - 50.0) / 50.0).coerceIn(-1.0, 1.0)
        x[16] = when {
            windowResolution.window == TaskTimeWindow.ANYTIME -> 0.0
            !windowResolution.isInWindow -> -1.0
            windowResolution.isClosingSoon -> 1.0
            else -> 0.55
        }
        x[17] = (psychState.frictionIndex * unbrokenInertia).coerceIn(0.0, 1.0)
        return x
    }

    private fun extractCrossKeys(
        task: TaskEntity,
        psychState: PsychologicalState,
        nowMillis: Long,
        zoneId: ZoneId,
        contextSnapshot: MlContextSnapshot
    ): List<String> {
        val zdt = Instant.ofEpochMilli(nowMillis).atZone(zoneId)
        val timeBucket = TimeBucket.fromHour(zdt.hour)
        val category = resolveCategory(task)
        val plannedMinutes = TaskBlockPlan.plannedMinutes(task).coerceAtLeast(5)
        val durBucket = when {
            plannedMinutes <= 15 -> "SHORT"
            plannedMinutes < 45 -> "MED"
            else -> "LONG"
        }
        val sleepBucket = when {
            contextSnapshot.sleepDebtHours >= 1.5 -> "HIGH_DEBT"
            contextSnapshot.sleepDebtHours >= 0.6 -> "MILD_DEBT"
            else -> "RESTED"
        }
        val caffBucket = when {
            contextSnapshot.isCrashWindow -> "CRASH"
            contextSnapshot.activeCaffeineMg >= 25.0 -> "ACTIVE"
            else -> "NONE"
        }

        return buildList(5) {
            add("cat_time:${category}|${timeBucket.name}")
            add("dur_sleep:${durBucket}|${sleepBucket}")
            add("dur_caff:${durBucket}|${caffBucket}")
            add("energy_mood:${task.energyLevel.name}|${psychState.effectiveMood.name}")
            if (contextSnapshot.activeWorkContext != WorkContextPreset.ANYWHERE) {
                add("cat_ctx:${category}|${contextSnapshot.activeWorkContext.name}")
            }
        }
    }

    private fun evaluateCrosses(
        keys: List<String>,
        crossWeights: Map<String, CrossWeightEntry>,
        nowMillis: Long
    ): Triple<Double, String?, Double> {
        if (crossWeights.isEmpty() || keys.isEmpty()) return Triple(0.0, null, 0.0)
        var sum = 0.0
        var topKey: String? = null
        var topAbs = 0.0
        var topSigned = 0.0
        keys.forEach { key ->
            val entry = crossWeights[key] ?: return@forEach
            val decayed = entry.weight * decayFactor(nowMillis - entry.lastUpdatedMillis)
            sum += decayed
            val mag = abs(decayed)
            if (mag > topAbs) {
                topAbs = mag
                topKey = key
                topSigned = decayed
            }
        }
        return Triple(sum.coerceIn(-2.5, 2.5), topKey, topSigned)
    }

    private fun updateCrossWeightsSingle(
        current: Map<String, CrossWeightEntry>,
        keys: List<String>,
        err: Double,
        learningWeight: Double,
        nowMillis: Long
    ): Map<String, CrossWeightEntry> {
        if (keys.isEmpty()) return current
        val next = current.toMutableMap()
        keys.forEach { key ->
            val prev = next[key]
            val prevW = prev?.let { it.weight * decayFactor(nowMillis - it.lastUpdatedMillis) } ?: 0.0
            val prevH = prev?.diagGradSq?.coerceAtLeast(1.0) ?: 1.0
            val grad = err + CROSS_L2_LAMBDA * prevW
            val newH = (prevH + grad * grad).coerceIn(1.0, 10_000.0)
            val step = (CROSS_LEARNING_RATE * learningWeight) / sqrt(newH + EPS)
            val newW = (prevW - step * grad).coerceIn(-2.5, 2.5)
            next[key] = CrossWeightEntry(weight = newW, diagGradSq = newH, lastUpdatedMillis = nowMillis)
        }
        return pruneCrossWeights(next, nowMillis)
    }

    private fun applyPairwiseUpdate(
        weights: DoubleArray,
        diagGradSq: DoubleArray,
        crossWeights: Map<String, CrossWeightEntry>,
        featureDiff: DoubleArray,
        chosenCrossKeys: List<String>,
        bypassedCrossKeys: List<String>,
        learningWeight: Double,
        nowMillis: Long
    ): Triple<DoubleArray, DoubleArray, Map<String, CrossWeightEntry>> {
        var linearDiffLogit = 0.0
        for (i in 0 until FEATURE_COUNT) {
            linearDiffLogit += weights[i] * featureDiff[i]
        }
        val (chosenCrossLogit, _, _) = evaluateCrosses(chosenCrossKeys, crossWeights, nowMillis)
        val (bypassedCrossLogit, _, _) = evaluateCrosses(bypassedCrossKeys, crossWeights, nowMillis)

        // Pairwise BPR/logistic loss: target is 1.0 (chosen > bypassed)
        val pred = sigmoid(linearDiffLogit + chosenCrossLogit - bypassedCrossLogit)
        val err = pred - 0.96

        val nextW = weights.copyOf()
        val nextH = diagGradSq.copyOf()
        for (i in 1 until FEATURE_COUNT) { // skip bias feature 0 since diff[0] == 0
            val d = featureDiff[i]
            if (abs(d) < 1e-6) continue
            val grad = err * d + L2_LAMBDA * weights[i]
            val newH = (nextH[i] + grad * grad).coerceIn(1.0, 10_000.0)
            nextH[i] = newH
            val step = (LEARNING_RATE * learningWeight) / sqrt(newH + EPS)
            nextW[i] = (nextW[i] - step * grad).coerceIn(-4.5, 4.5)
        }

        val chosenSet = chosenCrossKeys.toSet()
        val bypassedSet = bypassedCrossKeys.toSet()
        val onlyChosen = chosenSet - bypassedSet
        val onlyBypassed = bypassedSet - chosenSet
        val nextCross = crossWeights.toMutableMap()

        onlyChosen.forEach { key ->
            val prev = nextCross[key]
            val prevW = prev?.let { it.weight * decayFactor(nowMillis - it.lastUpdatedMillis) } ?: 0.0
            val prevH = prev?.diagGradSq?.coerceAtLeast(1.0) ?: 1.0
            val grad = err + CROSS_L2_LAMBDA * prevW
            val newH = (prevH + grad * grad).coerceIn(1.0, 10_000.0)
            val step = (CROSS_LEARNING_RATE * learningWeight) / sqrt(newH + EPS)
            nextCross[key] = CrossWeightEntry((prevW - step * grad).coerceIn(-2.5, 2.5), newH, nowMillis)
        }
        onlyBypassed.forEach { key ->
            val prev = nextCross[key]
            val prevW = prev?.let { it.weight * decayFactor(nowMillis - it.lastUpdatedMillis) } ?: 0.0
            val prevH = prev?.diagGradSq?.coerceAtLeast(1.0) ?: 1.0
            val grad = -err + CROSS_L2_LAMBDA * prevW
            val newH = (prevH + grad * grad).coerceIn(1.0, 10_000.0)
            val step = (CROSS_LEARNING_RATE * learningWeight) / sqrt(newH + EPS)
            nextCross[key] = CrossWeightEntry((prevW - step * grad).coerceIn(-2.5, 2.5), newH, nowMillis)
        }

        return Triple(nextW, nextH, pruneCrossWeights(nextCross, nowMillis))
    }

    private fun pruneCrossWeights(
        map: Map<String, CrossWeightEntry>,
        nowMillis: Long
    ): Map<String, CrossWeightEntry> {
        val cutoff = nowMillis - PRUNE_CUTOFF_MILLIS
        val filtered = map.filterValues { it.lastUpdatedMillis >= cutoff }
        if (filtered.size <= MAX_CROSS_KEYS) return filtered
        return filtered.entries
            .sortedByDescending { (_, v) ->
                abs(v.weight) * decayFactor(nowMillis - v.lastUpdatedMillis) + 0.05
            }
            .take(MAX_CROSS_KEYS)
            .associate { it.key to it.value }
    }

    private fun updateAdaGrad(
        weights: DoubleArray,
        diagGradSq: DoubleArray,
        features: DoubleArray,
        extraLogit: Double,
        targetReward: Double,
        learningWeight: Double
    ): Triple<DoubleArray, DoubleArray, Double> {
        var logit = extraLogit
        for (i in 0 until FEATURE_COUNT) {
            logit += weights[i] * features[i]
        }
        val pred = sigmoid(logit)
        val err = pred - targetReward.coerceIn(0.02, 0.98)

        val nextW = weights.copyOf()
        val nextH = diagGradSq.copyOf()
        for (i in 0 until FEATURE_COUNT) {
            val grad = err * features[i] + L2_LAMBDA * (weights[i] - COLD_START_PRIOR_WEIGHTS[i])
            val newH = (0.94 * nextH[i] + 0.06 * (1.0 + grad * grad * 8.0)).coerceIn(1.0, 25.0)
            nextH[i] = newH
            val step = (LEARNING_RATE * learningWeight) / sqrt(newH + EPS)
            nextW[i] = (nextW[i] - step * grad).coerceIn(-4.5, 4.5)
        }
        return Triple(nextW, nextH, err)
    }

    private fun updateBayesianBuckets(
        buckets: Map<String, BetaBucket>,
        task: TaskEntity,
        phase: EnergyPhase,
        isPositive: Boolean,
        weight: Double,
        nowMillis: Long,
        zoneId: ZoneId,
        assignedWindow: TaskTimeWindow? = null,
        contextPresetForAffinity: WorkContextPreset? = null,
        contextAffinityWeight: Double = 0.0,
        slotEpochMillis: Long = nowMillis
    ): Map<String, BetaBucket> {
        val next = buckets.toMutableMap()
        val zdt = Instant.ofEpochMilli(slotEpochMillis).atZone(zoneId)
        val bucketTime = TimeBucket.fromHour(zdt.hour)
        val dayType = if (SchedulingFeedbackStore.isWeekendDay(slotEpochMillis, zoneId)) "WKND" else "WKDY"
        val category = resolveCategory(task)
        val tag = resolvePrimaryTag(task)

        val keys = buildList {
            add("cat_global:$category")
            add("cat_phase:${category}_${phase.name}")
            add("energy_day:${task.energyLevel.name}_$dayType")
            if (tag.isNotBlank()) {
                add("tag_time:${tag}_${bucketTime.name}")
            }
            if (assignedWindow != null && assignedWindow != TaskTimeWindow.ANYTIME) {
                add("win_cat:${category}_${assignedWindow.name}")
                if (tag.isNotBlank()) {
                    add("win_tag:${tag}_${assignedWindow.name}")
                }
            }
        }

        keys.forEach { key ->
            val current = next[key]
            val decayedA = current?.let { it.alpha * decayFactor(nowMillis - it.lastUpdatedMillis) } ?: 0.0
            val decayedB = current?.let { it.beta * decayFactor(nowMillis - it.lastUpdatedMillis) } ?: 0.0
            next[key] = BetaBucket(
                alpha = decayedA + if (isPositive) weight else 0.0,
                beta = decayedB + if (!isPositive) weight else 0.0,
                lastUpdatedMillis = nowMillis
            )
        }

        if (contextPresetForAffinity != null &&
            contextPresetForAffinity != WorkContextPreset.ANYWHERE &&
            contextAffinityWeight > 0.0
        ) {
            val ctxKeys = buildList {
                add("ctx_cat:${category}_${contextPresetForAffinity.name}")
                if (tag.isNotBlank()) {
                    add("ctx_tag:${tag}_${contextPresetForAffinity.name}")
                }
            }
            ctxKeys.forEach { key ->
                val current = next[key]
                val decayedA = current?.let { it.alpha * decayFactor(nowMillis - it.lastUpdatedMillis) } ?: 0.0
                val decayedB = current?.let { it.beta * decayFactor(nowMillis - it.lastUpdatedMillis) } ?: 0.0
                next[key] = BetaBucket(
                    alpha = decayedA + if (isPositive) contextAffinityWeight else 0.0,
                    beta = decayedB + if (!isPositive) contextAffinityWeight else 0.0,
                    lastUpdatedMillis = nowMillis
                )
            }
        }
        return next
    }

    private fun computeBayesianDelta(
        task: TaskEntity,
        mlState: NextUpMlState,
        phase: EnergyPhase,
        nowMillis: Long,
        zoneId: ZoneId
    ): Double {
        if (mlState.bayesianBuckets.isEmpty()) return 0.0
        val zdt = Instant.ofEpochMilli(nowMillis).atZone(zoneId)
        val bucketTime = TimeBucket.fromHour(zdt.hour)
        val dayType = if (SchedulingFeedbackStore.isWeekendDay(nowMillis, zoneId)) "WKND" else "WKDY"
        val category = resolveCategory(task)
        val tag = resolvePrimaryTag(task)

        fun decayedMeanAndEff(key: String, priorMean: Double, priorWeight: Double): Pair<Double, Double> {
            val b = mlState.bayesianBuckets[key] ?: return priorMean to 0.0
            val d = decayFactor(nowMillis - b.lastUpdatedMillis)
            val a = b.alpha * d
            val beta = b.beta * d
            val n = a + beta
            val mean = (a + priorMean * priorWeight) / (n + priorWeight)
            return mean to n
        }

        val (catGlobalMean, catGlobalN) = decayedMeanAndEff("cat_global:$category", 0.5, 2.0)
        val (catPhaseMean, catPhaseN) = decayedMeanAndEff("cat_phase:${category}_${phase.name}", catGlobalMean, 2.5)
        val (energyDayMean, energyDayN) = decayedMeanAndEff("energy_day:${task.energyLevel.name}_$dayType", 0.5, 2.5)
        val (tagTimeMean, tagTimeN) = if (tag.isNotBlank()) {
            decayedMeanAndEff("tag_time:${tag}_${bucketTime.name}", catPhaseMean, 2.0)
        } else 0.5 to 0.0

        val weightedSum = (catPhaseMean - 0.5) * catPhaseN * 1.1 +
            (tagTimeMean - 0.5) * tagTimeN * 1.3 +
            (energyDayMean - 0.5) * energyDayN * 0.8 +
            (catGlobalMean - 0.5) * catGlobalN * 0.4
        val totalEff = catPhaseN * 1.1 + tagTimeN * 1.3 + energyDayN * 0.8 + catGlobalN * 0.4
        if (totalEff <= 0.1) return 0.0
        val shrunk = weightedSum / (totalEff + 4.0)
        return (shrunk * 16.0).coerceIn(-8.0, 8.0)
    }

    private fun inferLearnedTimeWindow(
        task: TaskEntity,
        mlState: NextUpMlState,
        nowMillis: Long
    ): TaskTimeWindow? {
        if (mlState.bayesianBuckets.isEmpty()) return null
        val category = resolveCategory(task)
        val tag = resolvePrimaryTag(task)
        var bestWindow: TaskTimeWindow? = null
        var bestScore = 0.0

        for (candidate in TaskTimeWindow.entries) {
            if (candidate == TaskTimeWindow.ANYTIME) continue
            val tagBucket = if (tag.isNotBlank()) mlState.bayesianBuckets["win_tag:${tag}_${candidate.name}"] else null
            val catBucket = mlState.bayesianBuckets["win_cat:${category}_${candidate.name}"]
            val tagEff = tagBucket?.let { (it.alpha + it.beta) * decayFactor(nowMillis - it.lastUpdatedMillis) } ?: 0.0
            val catEff = catBucket?.let { (it.alpha + it.beta) * decayFactor(nowMillis - it.lastUpdatedMillis) } ?: 0.0
            val combined = tagEff * 1.4 + catEff * 0.7
            if (combined >= 2.2 && combined > bestScore) {
                bestScore = combined
                bestWindow = candidate
            }
        }
        return bestWindow
    }

    private fun formatCrossReason(key: String, isPositive: Boolean): String {
        val parts = key.split(":", limit = 2)
        if (parts.size != 2) return if (isPositive) "Positive learned pattern" else "Trimmed by learned pattern"
        val prefix = parts[0]
        val pair = parts[1].split("|")
        val a = pair.getOrNull(0).orEmpty()
        val b = pair.getOrNull(1).orEmpty()
        val verb = if (isPositive) "Thrives on" else "Often skipped for"

        return when (prefix) {
            "cat_time" -> {
                val catLabel = a.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() }
                val tbLabel = runCatching { TimeBucket.valueOf(b).label }.getOrDefault(b.lowercase())
                "$verb $catLabel · $tbLabel"
            }
            "dur_sleep" -> {
                val durLabel = when (a) {
                    "SHORT" -> "quick blocks"
                    "MED" -> "medium blocks"
                    else -> "45m+ blocks"
                }
                val sleepLabel = when (b) {
                    "HIGH_DEBT" -> "high sleep debt"
                    "MILD_DEBT" -> "mild sleep debt"
                    else -> "well-rested days"
                }
                if (isPositive) "Handles $durLabel well on $sleepLabel"
                else "Trimmed $durLabel during $sleepLabel"
            }
            "dur_caff" -> {
                val durLabel = when (a) {
                    "SHORT" -> "quick blocks"
                    "MED" -> "medium blocks"
                    else -> "45m+ blocks"
                }
                val caffLabel = when (b) {
                    "CRASH" -> "caffeine dip"
                    "ACTIVE" -> "active caffeine"
                    else -> "unboosted sessions"
                }
                "$verb $durLabel during $caffLabel"
            }
            "energy_mood" -> {
                val eLabel = a.lowercase().replaceFirstChar { it.uppercase() }
                val mLabel = WillpowerMood.fromName(b)?.label ?: b.lowercase()
                "$verb $eLabel-energy work when $mLabel"
            }
            "cat_ctx" -> {
                val catLabel = a.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() }
                val ctxLabel = WorkContextPreset.fromName(b).label
                "$verb $catLabel · $ctxLabel"
            }
            else -> if (isPositive) "Positive pattern match" else "Trimmed by pattern history"
        }
    }

    private fun buildReasonSummary(
        features: DoubleArray,
        weights: DoubleArray,
        confidenceScale: Double,
        windowResolution: TimeWindowResolution,
        contextResolution: ContextAffinityResolution,
        activeContext: WorkContextPreset,
        bayesDelta: Double,
        crossDelta: Double,
        topCrossReason: String?,
        recommend2m: Boolean,
        totalDelta: Double
    ): String? {
        if (recommend2m) {
            return "2m micro-start recommended for low-willpower momentum"
        }
        if (activeContext != WorkContextPreset.ANYWHERE && !contextResolution.isCompatibleWithActive) {
            return contextResolution.badgeLabel ?: "Hidden in ${activeContext.label}"
        }
        if (windowResolution.window != TaskTimeWindow.ANYTIME && windowResolution.isClosingSoon) {
            return "${windowResolution.window.shortLabel} window closing soon"
        }
        if (windowResolution.window != TaskTimeWindow.ANYTIME && !windowResolution.isInWindow) {
            return windowResolution.statusBadge ?: "Resurfaces in ${windowResolution.window.shortLabel}"
        }
        if (!topCrossReason.isNullOrBlank() && abs(crossDelta) >= 1.2) {
            return topCrossReason
        }
        if (activeContext != WorkContextPreset.ANYWHERE && contextResolution.badgeLabel != null) {
            return contextResolution.badgeLabel
        }
        if (confidenceScale <= 0.0 && abs(bayesDelta) < 0.5) return null

        var bestIdx = -1
        var bestContrib = 0.0
        for (i in 1 until FEATURE_COUNT) {
            val contrib = abs(weights[i] * features[i])
            if (contrib > bestContrib) {
                bestContrib = contrib
                bestIdx = i
            }
        }
        return when {
            abs(bayesDelta) >= 2.0 && abs(bayesDelta) >= bestContrib * 4.0 ->
                if (bayesDelta > 0) "Strong historical fit for this time & category"
                else "Frequently skipped in this time window"
            bestIdx in 1 until FEATURE_COUNT && bestContrib > 0.12 ->
                if (totalDelta >= 0) "Boosted by ${FEATURE_NAMES[bestIdx].lowercase()}"
                else "Trimmed by ${FEATURE_NAMES[bestIdx].lowercase()}"
            else -> null
        }
    }

    private fun computeCircadianAlignment(task: TaskEntity, phase: EnergyPhase): Double = when (phase) {
        EnergyPhase.PEAK, EnergyPhase.SURGE -> when (task.energyLevel) {
            EnergyLevel.HIGH -> 1.0
            EnergyLevel.MEDIUM -> 0.4
            EnergyLevel.LOW -> -0.35
        }
        EnergyPhase.MORNING_RAMP, EnergyPhase.REBOUND, EnergyPhase.RECOVERY -> when (task.energyLevel) {
            EnergyLevel.HIGH -> 0.4
            EnergyLevel.MEDIUM -> 0.9
            EnergyLevel.LOW -> 0.2
        }
        EnergyPhase.TROUGH, EnergyPhase.DIP, EnergyPhase.WIND_DOWN,
        EnergyPhase.RECOVERY_NEEDED, EnergyPhase.INERTIA, EnergyPhase.CRASH -> when (task.energyLevel) {
            EnergyLevel.LOW -> 1.0
            EnergyLevel.MEDIUM -> 0.25
            EnergyLevel.HIGH -> -0.85
        }
    }

    private fun resolveCategory(task: TaskEntity): String =
        task.schedulingCategory?.takeIf { it.isNotBlank() }?.trim()?.uppercase()
            ?: task.taskType.name

    private fun resolvePrimaryTag(task: TaskEntity): String =
        task.contextTag.trim().removePrefix("#").removePrefix("@").lowercase()
            .ifBlank {
                task.tags.split(",")
                    .map { it.trim().removePrefix("#").removePrefix("@").lowercase() }
                    .firstOrNull { it.isNotBlank() }
                    .orEmpty()
            }

    private fun decayFactor(ageMillis: Long): Double {
        if (ageMillis <= 0L) return 1.0
        return exp(-0.6931471805599453 * (ageMillis.toDouble() / HALF_LIFE_MILLIS))
    }

    private fun sigmoid(z: Double): Double {
        val clamped = z.coerceIn(-12.0, 12.0)
        return 1.0 / (1.0 + exp(-clamped))
    }

    private fun round4(v: Double): Double = (v * 10_000.0).roundToInt() / 10_000.0
}
