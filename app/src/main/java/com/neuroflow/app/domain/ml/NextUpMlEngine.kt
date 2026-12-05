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
import com.neuroflow.app.domain.service.EnergyPhase
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * On-device Next Up ML personalization engine combining:
 * 1) 18-feature L2-regularized AdaGrad Contextual Logistic Bandit
 * 2) Diagonal UCB exploration bonus (vanishes as confidence builds)
 * 3) Hierarchical Beta-Binomial Bayesian priors (14-day exponential half-life)
 * 4) Psychological friction / low-willpower detector + real-world time-window resolver
 */
object NextUpMlEngine {

    const val FEATURE_COUNT = 18
    private const val LEARNING_RATE = 0.28
    private const val L2_LAMBDA = 0.015
    private const val EPS = 1e-6
    private const val HALF_LIFE_MILLIS = 14.0 * 86_400_000.0
    private const val PRUNE_CUTOFF_MILLIS = 42L * 86_400_000L
    private const val COOLDOWN_MAX_AGE_MILLIS = 48L * 3_600_000L
    private const val PSYCH_LOOKBACK_MILLIS = 3L * 3_600_000L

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

    fun emptyState(): NextUpMlState = NextUpMlState(
        weights = DoubleArray(FEATURE_COUNT) { 0.0 },
        diagGradSq = DoubleArray(FEATURE_COUNT) { 1.0 }
    )

    fun parseState(json: String?, nowMillis: Long = System.currentTimeMillis()): NextUpMlState {
        if (json.isNullOrBlank()) return emptyState()
        return runCatching {
            val root = JSONObject(json)
            val weights = DoubleArray(FEATURE_COUNT) { 0.0 }
            val wArr = root.optJSONArray("w")
            if (wArr != null) {
                for (i in 0 until minOf(FEATURE_COUNT, wArr.length())) {
                    weights[i] = wArr.optDouble(i, 0.0).coerceIn(-4.5, 4.5)
                }
            }
            val diag = DoubleArray(FEATURE_COUNT) { 1.0 }
            val hArr = root.optJSONArray("h")
            if (hArr != null) {
                for (i in 0 until minOf(FEATURE_COUNT, hArr.length())) {
                    diag[i] = hArr.optDouble(i, 1.0).coerceAtLeast(1.0)
                }
            }

            val buckets = mutableMapOf<String, BetaBucket>()
            val bObj = root.optJSONObject("b")
            if (bObj != null) {
                val cutoff = nowMillis - PRUNE_CUTOFF_MILLIS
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
                    if (resurfaceAt > nowMillis && (nowMillis - skippedAt) <= COOLDOWN_MAX_AGE_MILLIS) {
                        cooldowns[taskId] = TaskCooldownEntry(
                            taskId = taskId,
                            resurfaceAtMillis = resurfaceAt,
                            reason = reason,
                            skippedAtMillis = skippedAt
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

            NextUpMlState(
                weights = weights,
                diagGradSq = diag,
                totalSignals = root.optInt("n", 0).coerceAtLeast(0),
                positiveSignals = root.optInt("pos", 0).coerceAtLeast(0),
                skipSignals = root.optInt("skp", 0).coerceAtLeast(0),
                bayesianBuckets = buckets,
                taskCooldowns = cooldowns,
                skipEvents = skipEvents.takeLast(24),
                earlyAbandonTimestamps = earlyAbandons.takeLast(16)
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

        val cdObj = JSONObject()
        state.taskCooldowns.forEach { (taskId, entry) ->
            cdObj.put(
                taskId,
                JSONObject().apply {
                    put("until", entry.resurfaceAtMillis)
                    put("at", entry.skippedAtMillis)
                    put("r", entry.reason.name)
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
        zoneId: ZoneId = ZoneId.systemDefault()
    ): MlTaskEvaluation {
        val learnedWindow = inferLearnedTimeWindow(task, mlState, nowMillis)
        val windowResolution = TaskTimeWindowResolver.resolveForTask(
            task = task,
            nowMillis = nowMillis,
            wakeHour = wakeHour,
            learnedWindow = learnedWindow,
            zoneId = zoneId
        )

        val cooldown = mlState.taskCooldowns[task.id]?.takeIf { it.resurfaceAtMillis > nowMillis }
        val hiddenByWindow = !windowResolution.isInWindow && !isPinnedInFocus && !isScheduledNow
        val hiddenByCooldown = cooldown != null && !isPinnedInFocus && !isScheduledNow
        val isHidden = hiddenByWindow || hiddenByCooldown

        val hiddenReason = when {
            hiddenByCooldown -> cooldown?.reason?.label ?: "Skipped temporarily"
            hiddenByWindow -> windowResolution.statusBadge ?: "Outside preferred time window"
            else -> null
        }
        val resurfaceAt = when {
            hiddenByCooldown && hiddenByWindow -> maxOf(cooldown!!.resurfaceAtMillis, windowResolution.nextWindowStartMillis ?: 0L)
            hiddenByCooldown -> cooldown!!.resurfaceAtMillis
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

        var logit = 0.0
        for (i in 0 until FEATURE_COUNT) {
            logit += mlState.weights[i] * features[i]
        }
        val prob = sigmoid(logit)
        val confidenceScale = (mlState.totalSignals / 10.0).coerceIn(0.0, 1.0)
        val banditCentered = (prob - 0.5) * 28.0 * confidenceScale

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

        val totalDelta = (banditCentered + ucbBonus + bayesDelta + windowNudge + lowWillAdjustment)
            .coerceIn(-22.0, 22.0)

        val plannedMins = TaskBlockPlan.plannedMinutes(task)
        val recommend2m = psychState.isLowMotivationMode &&
            (task.isFrog || task.priority == Priority.HIGH || task.quadrant == Quadrant.DO_FIRST ||
                task.isAnxietyTask || task.postponeCount >= 1 || plannedMins >= 20)

        val reasonSummary = buildReasonSummary(
            features = features,
            weights = mlState.weights,
            confidenceScale = confidenceScale,
            windowResolution = windowResolution,
            bayesDelta = bayesDelta,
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
            recommend2mStarter = recommend2m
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
        zoneId: ZoneId = ZoneId.systemDefault()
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

        val weightMultiplier = if (reason == SkipReason.QUICK_SKIP) 0.35 else 1.0
        val (nextWeights, nextDiag) = updateAdaGrad(
            weights = mlState.weights,
            diagGradSq = mlState.diagGradSq,
            features = features,
            targetReward = reason.targetReward,
            learningWeight = weightMultiplier
        )

        val isWindowSpecificSkip = reason == SkipReason.BEFORE_EVENING_ONLY || reason == SkipReason.EVENING_ONLY
        val nextBuckets = updateBayesianBuckets(
            buckets = mlState.bayesianBuckets,
            task = effectiveTask,
            phase = phase,
            isPositive = false,
            weight = weightMultiplier,
            nowMillis = nowMillis,
            zoneId = zoneId,
            assignedWindow = reason.assignsTimeWindow
        )

        val cooldownUntil = computeResurfaceMillisForSkip(
            reason = reason,
            windowResolution = windowResolution,
            nowMillis = nowMillis,
            wakeHour = wakeHour,
            zoneId = zoneId
        )

        val nextCooldowns = mlState.taskCooldowns.toMutableMap()
        nextCooldowns[task.id] = TaskCooldownEntry(
            taskId = task.id,
            resurfaceAtMillis = cooldownUntil,
            reason = reason,
            skippedAtMillis = nowMillis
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
            skipSignals = mlState.skipSignals + (if (isWindowSpecificSkip) 1 else 1),
            bayesianBuckets = nextBuckets,
            taskCooldowns = nextCooldowns,
            skipEvents = nextSkipEvents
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
        zoneId: ZoneId = ZoneId.systemDefault()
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

        val (nextWeights, nextDiag) = updateAdaGrad(
            weights = mlState.weights,
            diagGradSq = mlState.diagGradSq,
            features = features,
            targetReward = signal.targetReward,
            learningWeight = signal.learningWeight
        )

        val nextBuckets = updateBayesianBuckets(
            buckets = mlState.bayesianBuckets,
            task = task,
            phase = phase,
            isPositive = true,
            weight = signal.learningWeight,
            nowMillis = nowMillis,
            zoneId = zoneId,
            assignedWindow = windowResolution.window.takeIf { it != TaskTimeWindow.ANYTIME }
        )

        val nextCooldowns = mlState.taskCooldowns.toMutableMap().apply { remove(task.id) }

        return mlState.copy(
            weights = nextWeights,
            diagGradSq = nextDiag,
            totalSignals = mlState.totalSignals + 1,
            positiveSignals = mlState.positiveSignals + 1,
            bayesianBuckets = nextBuckets,
            taskCooldowns = nextCooldowns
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
        zoneId: ZoneId = ZoneId.systemDefault()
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

        val signal = NegativeFeedbackSignal.FOCUS_EARLY_ABANDON
        val (nextWeights, nextDiag) = updateAdaGrad(
            weights = mlState.weights,
            diagGradSq = mlState.diagGradSq,
            features = features,
            targetReward = signal.targetReward,
            learningWeight = signal.learningWeight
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

        return mlState.copy(
            weights = nextWeights,
            diagGradSq = nextDiag,
            totalSignals = mlState.totalSignals + 1,
            skipSignals = mlState.skipSignals + 1,
            bayesianBuckets = nextBuckets,
            earlyAbandonTimestamps = nextAbandons
        )
    }

    fun confidencePercent(state: NextUpMlState): Int =
        ((state.totalSignals / 25.0).coerceIn(0.0, 1.0) * 100.0).roundToInt()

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
        return buildString {
            append("Next-Up ML Telemetry: ")
            append("${state.totalSignals} signals (${state.positiveSignals} wins, ${state.skipSignals} skips), ")
            append("Mood=${psych.effectiveMood.label}, Friction=${(psych.frictionIndex * 100).roundToInt()}%.")
            if (topReasons.isNotBlank()) {
                append(" Top skip drivers: $topReasons.")
            }
        }
    }

    private fun computeResurfaceMillisForSkip(
        reason: SkipReason,
        windowResolution: TimeWindowResolution,
        nowMillis: Long,
        wakeHour: Int,
        zoneId: ZoneId
    ): Long {
        if (reason == SkipReason.MOVE_TO_TOMORROW) {
            val today = startOfLocalDay(nowMillis)
            val tomorrow = today + 86_400_000L
            return tomorrow + wakeHour.coerceIn(5, 10) * 3_600_000L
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
                return eval.nextWindowStartMillis
            }
            // Even if still in window, snooze briefly until next matching window or 3h
            val nextTomorrow = TaskTimeWindowResolver.nextWindowStartMillis(
                window = assignedWindow,
                nowMillis = startOfLocalDay(nowMillis) + 86_400_000L,
                wakeHour = wakeHour,
                zoneId = zoneId
            )
            return minOf(
                nowMillis + 3L * 3_600_000L,
                nextTomorrow ?: (nowMillis + 3L * 3_600_000L)
            )
        }
        return nowMillis + reason.defaultCooldownMinutes * 60_000L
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
            deadlineMillis <= nowMillis -> 1.0
            else -> {
                val hoursLeft = (deadlineMillis - nowMillis) / 3_600_000.0
                when {
                    hoursLeft <= 6.0 -> 0.95
                    hoursLeft <= 24.0 -> 0.75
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
        x[8] = ((task.impactScore.coerceIn(0, 100) / 100.0) * 0.7 + if (task.isFrog) 0.3 else 0.0).coerceIn(0.0, 1.0)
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

    private fun updateAdaGrad(
        weights: DoubleArray,
        diagGradSq: DoubleArray,
        features: DoubleArray,
        targetReward: Double,
        learningWeight: Double
    ): Pair<DoubleArray, DoubleArray> {
        var logit = 0.0
        for (i in 0 until FEATURE_COUNT) {
            logit += weights[i] * features[i]
        }
        val pred = sigmoid(logit)
        val err = pred - targetReward.coerceIn(0.02, 0.98)

        val nextW = weights.copyOf()
        val nextH = diagGradSq.copyOf()
        for (i in 0 until FEATURE_COUNT) {
            val grad = err * features[i] + L2_LAMBDA * weights[i]
            val newH = (nextH[i] + grad * grad).coerceIn(1.0, 10_000.0)
            nextH[i] = newH
            val step = (LEARNING_RATE * learningWeight) / sqrt(newH + EPS)
            nextW[i] = (nextW[i] - step * grad).coerceIn(-4.5, 4.5)
        }
        return nextW to nextH
    }

    private fun updateBayesianBuckets(
        buckets: Map<String, BetaBucket>,
        task: TaskEntity,
        phase: EnergyPhase,
        isPositive: Boolean,
        weight: Double,
        nowMillis: Long,
        zoneId: ZoneId,
        assignedWindow: TaskTimeWindow? = null
    ): Map<String, BetaBucket> {
        val next = buckets.toMutableMap()
        val zdt = Instant.ofEpochMilli(nowMillis).atZone(zoneId)
        val bucketTime = TimeBucket.fromHour(zdt.hour)
        val dayType = if (SchedulingFeedbackStore.isWeekendDay(nowMillis, zoneId)) "WKND" else "WKDY"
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

    private fun buildReasonSummary(
        features: DoubleArray,
        weights: DoubleArray,
        confidenceScale: Double,
        windowResolution: TimeWindowResolution,
        bayesDelta: Double,
        recommend2m: Boolean,
        totalDelta: Double
    ): String? {
        if (recommend2m) {
            return "2m micro-start recommended for low-willpower momentum"
        }
        if (windowResolution.window != TaskTimeWindow.ANYTIME && windowResolution.isClosingSoon) {
            return "${windowResolution.window.shortLabel} window closing soon"
        }
        if (windowResolution.window != TaskTimeWindow.ANYTIME && !windowResolution.isInWindow) {
            return windowResolution.statusBadge ?: "Resurfaces in ${windowResolution.window.shortLabel}"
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
