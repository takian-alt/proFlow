package com.neuroflow.app.domain.ml

import com.neuroflow.app.data.local.entity.TaskEntity
import com.neuroflow.app.domain.model.EnergyLevel
import com.neuroflow.app.domain.model.TaskTimeWindow
import com.neuroflow.app.domain.model.TaskType
import com.neuroflow.app.domain.model.TaskWorkContext
import com.neuroflow.app.domain.scheduler.TaskTagSchedulingProfile
import java.util.Locale
import kotlin.math.exp

/**
 * Resolves real-world work context compatibility (`Anywhere`, `At Desk`,
 * `Out & About`, `Low Noise`) using:
 * 1. Explicit per-task override (`TaskWorkContext`) when pinned by the user.
 * 2. Learned Bayesian context affinity buckets (`ctx_cat`, `ctx_tag`).
 * 3. Weighted multi-signal scoring across explicit tags, tag scheduling profiles,
 *    compound phrase disambiguators, body cues, and task type/energy priors.
 */
object TaskContextResolver {

    private const val HALF_LIFE_MILLIS = 14.0 * 86_400_000.0

    private data class ContextScores(
        val outScore: Double,
        val callMobileScore: Double,
        val deskScore: Double,
        val quietScore: Double,
        val homeScore: Double,
        val noisyScore: Double
    )

    // Compound phrases disambiguated BEFORE single-word cues to prevent false positives
    // such as "data store" -> store, "stock market" -> market, or "API call" -> call.
    private val DESK_COMPOUND_CUES = listOf(
        "data store", "datastore", "object store", "key-value store", "key value store",
        "vector store", "state store", "app store", "play store", "cloud store", "storefront",
        "stock market", "market report", "market analysis", "market research",
        "go to market", "go-to-market", "market fit", "market share", "market cap",
        "code walkthrough", "design walkthrough", "walk-through", "walkthrough",
        "call stack", "callback", "api call", "function call", "method call",
        "system call", "rpc call", "on call", "on-call",
        "run tests", "unit test", "test run", "dry run", "run script", "run query",
        "run build", "pipeline run", "sprint review", "code review", "pull request",
        "pr review", "design doc", "tech spec", "financial model", "book keeping"
    )

    private val VIDEO_MEETING_COMPOUNDS = listOf(
        "video call", "zoom call", "screen share", "screenshare",
        "google meet", "teams call", "teams meeting", "webinar", "workshop"
    )

    private val OUTDOOR_COMPOUND_CUES = listOf(
        "hardware store", "grocery store", "post office", "dry cleaner", "car wash",
        "pick up", "drop off", "walk the dog", "morning walk", "evening walk",
        "go for a walk", "gas station", "coffee shop", "farmers market", "farmer's market",
        "site visit", "field work"
    )

    private val CALL_MOBILE_COMPOUNDS = listOf(
        "phone call", "call client", "client call", "call dentist", "call doctor",
        "call bank", "call mom", "call dad", "return call", "voice memo",
        "quick call", "on the go", "on-the-go", "send text", "text message"
    )

    // Tag-level signals (+4.0 per matching tag)
    private val OUTDOOR_TAGS = setOf(
        "errand", "errands", "outdoor", "outside", "outdoors", "walking", "walk",
        "running", "run", "jogging", "jog", "commute", "transit", "groceries",
        "grocery", "shopping", "pickup", "gym", "exercise", "workout", "fieldwork"
    )

    private val CALL_MOBILE_TAGS = setOf(
        "calls", "call", "phone", "mobile", "voicemail", "sms",
        "podcast", "audiobook", "voice-memo", "on-the-go"
    )

    private val DESK_TAGS = setOf(
        "coding", "code", "dev", "programming", "debug", "debugging", "deepwork",
        "deep work", "deep-work", "hard work", "hard-work", "computer", "desk",
        "work", "finance", "analytics", "analysis", "research", "writing",
        "study", "learning", "design", "admin", "planning", "review",
        "spreadsheet", "backend", "frontend", "sql", "api", "meetings", "meeting"
    )

    private val QUIET_TAGS = setOf(
        "quiet", "low noise", "low-noise", "reading", "read", "writing", "study",
        "journaling", "journal", "meditation", "meditate", "mindfulness",
        "breathwork", "yoga", "reflection", "deepwork", "deep work", "focus"
    )

    private val HOME_CHORE_TAGS = setOf(
        "home", "chores", "chore", "household", "cleaning", "clean",
        "laundry", "dishes", "cooking", "meal-prep", "maintenance", "repairs"
    )

    private val NOISY_TAGS = setOf(
        "calls", "call", "phone", "meetings", "meeting", "sync",
        "interview", "presentation", "podcast"
    )

    // Single cues in title / description (+1.5 per matching cue)
    private val OUTDOOR_ERRAND_CUES = listOf(
        "outside", "outdoor", "outdoors", "errand", "errands", "bank", "pharmacy",
        "grocery", "groceries", "dmv", "doctor", "dentist", "vet", "parcel",
        "courier", "pickup", "commute", "transit", "supermarket", "market",
        "walk", "walking", "run", "running", "jog", "jogging", "gym", "workout",
        "exercise", "store", "shop", "shopping", "mall", "airport", "train",
        "bus", "fieldwork", "hike", "bike", "cycling"
    )

    private val CALL_MOBILE_CUES = listOf(
        "call", "phone", "voicemail", "sms", "whatsapp", "mobile", "audiobook", "podcast"
    )

    private val DESK_COMPUTER_CUES = listOf(
        "desk", "computer", "laptop", "code", "coding", "refactor", "debug", "compile",
        "deploy", "spreadsheet", "excel", "slides", "figma", "wireframe", "deepwork",
        "deep work", "hard work", "architecture", "architect", "sql", "database", "ide",
        "dashboard", "report", "tax", "invoice", "inbox", "email", "bug", "script",
        "terminal", "repository", "git", "backend", "frontend", "analytics",
        "algorithm", "programming", "software", "schema"
    )

    private val NOISY_OR_CALL_CUES = listOf(
        "call", "phone", "voicemail", "meeting", "meetings", "sync", "standup",
        "interview", "presentation", "demo", "zoom", "voice", "record video",
        "podcast", "workshop"
    )

    private val QUIET_COMPATIBLE_CUES = listOf(
        "read", "reading", "write", "writing", "study", "review", "plan", "planning",
        "journal", "journaling", "meditate", "meditation", "mindfulness", "breathwork",
        "yoga", "notes", "research", "quiet", "low noise", "draft", "docs", "book"
    )

    private val HOME_CHORE_CUES = listOf(
        "laundry", "dishes", "vacuum", "mop", "clean", "cleaning", "trash",
        "cook", "cooking", "meal prep", "tidy", "sweep", "dishwasher",
        "chores", "household"
    )

    fun inferKeywordContext(task: TaskEntity): WorkContextPreset {
        return when (task.workContext) {
            TaskWorkContext.ANYWHERE -> WorkContextPreset.ANYWHERE
            TaskWorkContext.AT_DESK -> WorkContextPreset.AT_DESK
            TaskWorkContext.OUT_AND_ABOUT -> WorkContextPreset.OUT_AND_ABOUT
            TaskWorkContext.LOW_NOISE -> WorkContextPreset.LOW_NOISE
            TaskWorkContext.AUTO -> inferAutoContext(task)
        }
    }

    fun inferAutoContext(task: TaskEntity): WorkContextPreset {
        val scores = computeScores(task)
        return resolveAutoWinningContext(scores)
    }

    fun resolveForTask(
        task: TaskEntity,
        activePreset: WorkContextPreset,
        bayesianBuckets: Map<String, BetaBucket>,
        nowMillis: Long
    ): ContextAffinityResolution {
        val scores = computeScores(task)

        // 1. Explicit per-task override always takes precedence over heuristics and learned skips.
        if (task.workContext != TaskWorkContext.AUTO) {
            return resolveExplicitOverride(task.workContext, activePreset, scores)
        }

        val autoContext = resolveAutoWinningContext(scores)

        if (activePreset == WorkContextPreset.ANYWHERE) {
            val badge = autoContext.takeIf { it != WorkContextPreset.ANYWHERE }?.label
            return ContextAffinityResolution(
                inferredContext = autoContext,
                isCompatibleWithActive = true,
                badgeLabel = badge
            )
        }

        // 2. Check learned Bayesian affinity for this task's tag & category under the active preset.
        val category = resolveCategory(task)
        val tag = resolvePrimaryTag(task)
        val (learnedMean, learnedEff) = learnedContextAffinity(
            category = category,
            tag = tag,
            preset = activePreset,
            buckets = bayesianBuckets,
            nowMillis = nowMillis
        )
        val stronglyLearnedPositive = learnedEff >= 1.4 && learnedMean >= 0.66
        val stronglyLearnedNegative = learnedEff >= 1.4 && learnedMean <= 0.34

        if (stronglyLearnedNegative) {
            return ContextAffinityResolution(
                inferredContext = autoContext,
                isCompatibleWithActive = false,
                badgeLabel = "Learned mismatch for ${activePreset.label}"
            )
        }
        if (stronglyLearnedPositive) {
            return ContextAffinityResolution(
                inferredContext = activePreset,
                isCompatibleWithActive = true,
                badgeLabel = "Fits ${activePreset.label}"
            )
        }

        // 3. Weighted multi-signal compatibility check per active preset.
        val isOutAndAboutDominant = scores.outScore >= 1.5 && scores.outScore > scores.deskScore
        val isCallOrMobileEligible = scores.callMobileScore >= 1.5 &&
            scores.deskScore < scores.callMobileScore + 1.0 &&
            scores.homeScore == 0.0
        val isDeskDominant = scores.deskScore >= 1.5 && scores.deskScore >= scores.outScore
        val isQuietFit = scores.quietScore >= 1.5 &&
            scores.noisyScore < 1.5 &&
            scores.outScore < 1.5

        val compatible = when (activePreset) {
            WorkContextPreset.ANYWHERE -> true
            WorkContextPreset.AT_DESK -> !isOutAndAboutDominant
            WorkContextPreset.OUT_AND_ABOUT -> isOutAndAboutDominant || isCallOrMobileEligible
            WorkContextPreset.LOW_NOISE -> {
                val blockedByNoise = scores.noisyScore >= 1.5 && scores.quietScore <= scores.noisyScore + 2.0
                !blockedByNoise && !isOutAndAboutDominant
            }
        }

        val badge = when {
            !compatible -> "Hidden in ${activePreset.label}"
            activePreset == WorkContextPreset.OUT_AND_ABOUT && isOutAndAboutDominant -> "Out & About match"
            activePreset == WorkContextPreset.OUT_AND_ABOUT && isCallOrMobileEligible -> "Call / Mobile match"
            activePreset == WorkContextPreset.AT_DESK && isDeskDominant -> "Desk match"
            activePreset == WorkContextPreset.LOW_NOISE && isQuietFit -> "Quiet match"
            else -> null
        }

        return ContextAffinityResolution(
            inferredContext = if (autoContext != WorkContextPreset.ANYWHERE) autoContext else activePreset,
            isCompatibleWithActive = compatible,
            badgeLabel = badge
        )
    }

    private fun resolveExplicitOverride(
        override: TaskWorkContext,
        activePreset: WorkContextPreset,
        scores: ContextScores
    ): ContextAffinityResolution {
        return when (override) {
            TaskWorkContext.ANYWHERE -> ContextAffinityResolution(
                inferredContext = WorkContextPreset.ANYWHERE,
                isCompatibleWithActive = true,
                badgeLabel = if (activePreset != WorkContextPreset.ANYWHERE) "Pinned: Anywhere" else null
            )
            TaskWorkContext.AT_DESK -> {
                val compatible = when (activePreset) {
                    WorkContextPreset.ANYWHERE, WorkContextPreset.AT_DESK -> true
                    WorkContextPreset.OUT_AND_ABOUT -> false
                    WorkContextPreset.LOW_NOISE -> scores.noisyScore < 1.5 || scores.quietScore > scores.noisyScore + 2.0
                }
                val badge = when {
                    !compatible -> "Hidden in ${activePreset.label}"
                    activePreset == WorkContextPreset.ANYWHERE -> "At Desk"
                    else -> "Pinned: At Desk"
                }
                ContextAffinityResolution(
                    inferredContext = WorkContextPreset.AT_DESK,
                    isCompatibleWithActive = compatible,
                    badgeLabel = badge
                )
            }
            TaskWorkContext.OUT_AND_ABOUT -> {
                val compatible = activePreset == WorkContextPreset.ANYWHERE ||
                    activePreset == WorkContextPreset.OUT_AND_ABOUT
                val badge = when {
                    !compatible -> "Hidden in ${activePreset.label}"
                    activePreset == WorkContextPreset.ANYWHERE -> "Out & About"
                    else -> "Pinned: Out & About"
                }
                ContextAffinityResolution(
                    inferredContext = WorkContextPreset.OUT_AND_ABOUT,
                    isCompatibleWithActive = compatible,
                    badgeLabel = badge
                )
            }
            TaskWorkContext.LOW_NOISE -> {
                val compatible = activePreset != WorkContextPreset.OUT_AND_ABOUT
                val badge = when {
                    !compatible -> "Hidden in ${activePreset.label}"
                    activePreset == WorkContextPreset.ANYWHERE -> "Low Noise"
                    else -> "Pinned: Low Noise"
                }
                ContextAffinityResolution(
                    inferredContext = WorkContextPreset.LOW_NOISE,
                    isCompatibleWithActive = compatible,
                    badgeLabel = badge
                )
            }
            TaskWorkContext.AUTO -> ContextAffinityResolution()
        }
    }

    private fun resolveAutoWinningContext(scores: ContextScores): WorkContextPreset {
        val outAndMobile = maxOf(scores.outScore, scores.callMobileScore)
        return when {
            scores.outScore >= 1.5 && scores.outScore > scores.deskScore -> WorkContextPreset.OUT_AND_ABOUT
            scores.callMobileScore >= 1.5 &&
                scores.deskScore < scores.callMobileScore + 1.0 &&
                scores.homeScore == 0.0 -> WorkContextPreset.OUT_AND_ABOUT
            scores.deskScore >= 1.5 && scores.deskScore >= outAndMobile -> WorkContextPreset.AT_DESK
            scores.quietScore >= 1.5 && scores.noisyScore < 1.5 && scores.outScore < 1.5 -> WorkContextPreset.LOW_NOISE
            else -> WorkContextPreset.ANYWHERE
        }
    }

    private fun computeScores(task: TaskEntity): ContextScores {
        var outScore = 0.0
        var callMobileScore = 0.0
        var deskScore = 0.0
        var quietScore = 0.0
        var homeScore = 0.0
        var noisyScore = 0.0

        // 1. Explicit tags & contextTag (+4.0 per tag hit)
        val normalizedTags = buildList {
            if (task.contextTag.isNotBlank()) {
                add(task.contextTag.trim().trimStart('#', '@').lowercase(Locale.ROOT))
            }
            task.tags.split(',')
                .map { it.trim().trimStart('#', '@').lowercase(Locale.ROOT) }
                .filter { it.isNotBlank() }
                .forEach { add(it) }
        }.distinct()

        for (tag in normalizedTags) {
            if (tag in OUTDOOR_TAGS) outScore += 4.0
            if (tag in CALL_MOBILE_TAGS) callMobileScore += 4.0
            if (tag in DESK_TAGS) deskScore += 4.0
            if (tag in QUIET_TAGS) quietScore += 4.0
            if (tag in HOME_CHORE_TAGS) homeScore += 4.0
            if (tag in NOISY_TAGS) noisyScore += 4.0
        }

        // 2. TaskTagSchedulingProfile metadata (+2.5 per profile preferredContext)
        val profiles = normalizedTags.mapNotNull { TaskTagSchedulingProfile.profileFor(it) }
        for (profile in profiles) {
            when (profile.preferredContext?.lowercase(Locale.ROOT)) {
                "@errands", "@outdoor" -> outScore += 2.5
                "@calls", "@mobile" -> callMobileScore += 2.5
                "@computer", "@work" -> deskScore += 2.5
                "@home" -> homeScore += 2.5
                "@quiet" -> quietScore += 2.5
            }
        }

        // 3. Compound phrase disambiguators on title + description (+3.5 / +3.0, stripped before single cues)
        var body = buildString {
            append(task.title)
            if (task.description.isNotBlank()) {
                append(' ')
                append(task.description)
            }
        }.lowercase(Locale.ROOT)

        body = stripAndScoreCompounds(body, DESK_COMPOUND_CUES) { hits ->
            deskScore += hits * 3.5
        }
        body = stripAndScoreCompounds(body, VIDEO_MEETING_COMPOUNDS) { hits ->
            deskScore += hits * 2.5
            noisyScore += hits * 2.5
        }
        body = stripAndScoreCompounds(body, OUTDOOR_COMPOUND_CUES) { hits ->
            outScore += hits * 3.0
        }
        body = stripAndScoreCompounds(body, CALL_MOBILE_COMPOUNDS) { hits ->
            callMobileScore += hits * 3.0
            noisyScore += hits * 2.0
        }

        // 4. Single-word / remaining cues (+1.5 per matched cue)
        outScore += countMatches(body, OUTDOOR_ERRAND_CUES) * 1.5
        callMobileScore += countMatches(body, CALL_MOBILE_CUES) * 1.5
        deskScore += countMatches(body, DESK_COMPUTER_CUES) * 1.5
        quietScore += countMatches(body, QUIET_COMPATIBLE_CUES) * 1.5
        homeScore += countMatches(body, HOME_CHORE_CUES) * 1.5
        noisyScore += countMatches(body, NOISY_OR_CALL_CUES) * 1.5

        // 5. TaskType & EnergyLevel priors
        if (task.taskType == TaskType.PHYSICAL && homeScore == 0.0) {
            outScore += 0.8
        }
        if (task.taskType == TaskType.ANALYTICAL && task.energyLevel == EnergyLevel.HIGH) {
            deskScore += 1.2
        }
        if (task.taskType == TaskType.MINDFULNESS) {
            quietScore += 1.0
        }
        if (task.timeWindow == TaskTimeWindow.DAYTIME_BEFORE_EVENING && outScore > 0.0) {
            outScore += 0.5
        }

        return ContextScores(
            outScore = outScore,
            callMobileScore = callMobileScore,
            deskScore = deskScore,
            quietScore = quietScore,
            homeScore = homeScore,
            noisyScore = noisyScore
        )
    }

    private fun stripAndScoreCompounds(
        input: String,
        phrases: List<String>,
        onHits: (Int) -> Unit
    ): String {
        var working = input
        var hits = 0
        for (phrase in phrases) {
            val regex = Regex("""\b${Regex.escape(phrase)}\b""")
            val count = regex.findAll(working).count()
            if (count > 0) {
                hits += count
                working = regex.replace(working, " ")
            }
        }
        if (hits > 0) onHits(hits)
        return working
    }

    private fun countMatches(haystack: String, cues: List<String>): Int {
        var count = 0
        for (cue in cues) {
            val matched = if (' ' in cue) {
                haystack.contains(cue)
            } else {
                Regex("""\b${Regex.escape(cue)}\b""").containsMatchIn(haystack)
            }
            if (matched) count++
        }
        return count
    }

    private fun learnedContextAffinity(
        category: String,
        tag: String,
        preset: WorkContextPreset,
        buckets: Map<String, BetaBucket>,
        nowMillis: Long
    ): Pair<Double, Double> {
        if (buckets.isEmpty()) return 0.5 to 0.0
        var weightedAlpha = 0.0
        var weightedBeta = 0.0
        if (tag.isNotBlank()) {
            buckets["ctx_tag:${tag}_${preset.name}"]?.let { b ->
                val d = decayFactor(nowMillis - b.lastUpdatedMillis)
                weightedAlpha += b.alpha * d * 1.4
                weightedBeta += b.beta * d * 1.4
            }
        }
        buckets["ctx_cat:${category}_${preset.name}"]?.let { b ->
            val d = decayFactor(nowMillis - b.lastUpdatedMillis)
            weightedAlpha += b.alpha * d * 0.8
            weightedBeta += b.beta * d * 0.8
        }
        val eff = weightedAlpha + weightedBeta
        if (eff <= 0.05) return 0.5 to 0.0
        val mean = (weightedAlpha + 1.0) / (eff + 2.0)
        return mean to eff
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
}
