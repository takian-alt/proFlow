package com.neuroflow.app.domain.assistant

import com.neuroflow.app.data.local.UserPreferences
import com.neuroflow.app.data.local.entity.TaskEntity
import com.neuroflow.app.data.local.entity.resolveDeadlineEpochMillis
import com.neuroflow.app.data.local.entity.resolveScheduledEpochMillis
import com.neuroflow.app.data.local.entity.startOfLocalDay
import com.neuroflow.app.domain.model.Priority
import com.neuroflow.app.domain.model.Quadrant
import com.neuroflow.app.domain.model.TaskStatus
import com.neuroflow.app.domain.service.EnergyPhase
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import kotlin.math.exp
import kotlin.math.roundToInt

/**
 * User-configurable aggressiveness posture for all in-app popups and system alerts.
 * Defaults to [ASSERTIVE] so urgent deadlines, avoided tasks, and high burnout states
 * automatically escalate into modal takeovers and sticky alerts.
 */
enum class PopupAggressivenessMode(
    val key: String,
    val label: String,
    val subtitle: String,
    val tier2Threshold: Int,
    val tier3Threshold: Int,
    val cooldownScale: Double,
    val retryBoostPoints: Int,
    val minSnoozeMinutes: Int
) {
    BALANCED(
        key = "BALANCED",
        label = "Balanced",
        subtitle = "Smart timing with modal takeovers reserved for critical alerts",
        tier2Threshold = 52,
        tier3Threshold = 82,
        cooldownScale = 1.25,
        retryBoostPoints = 14,
        minSnoozeMinutes = 15
    ),
    ASSERTIVE(
        key = "ASSERTIVE",
        label = "Assertive",
        subtitle = "Escalating banners, sticky alerts & modal takeovers when ignored",
        tier2Threshold = 45,
        tier3Threshold = 75,
        cooldownScale = 1.0,
        retryBoostPoints = 18,
        minSnoozeMinutes = 10
    ),
    RELENTLESS(
        key = "RELENTLESS",
        label = "Relentless",
        subtitle = "Rapid follow-ups, immediate escalation & aggressive anti-avoidance",
        tier2Threshold = 35,
        tier3Threshold = 62,
        cooldownScale = 0.65,
        retryBoostPoints = 24,
        minSnoozeMinutes = 8
    );

    companion object {
        fun fromKey(key: String?): PopupAggressivenessMode {
            if (key.isNullOrBlank()) return ASSERTIVE
            return entries.firstOrNull { it.key.equals(key.trim(), ignoreCase = true) } ?: ASSERTIVE
        }
    }
}

enum class PopupEscalationTier(val level: Int, val badgeLabel: String) {
    INLINE_CARD(1, "SMART"),
    ELEVATED_BANNER(2, "URGENT"),
    MODAL_TAKEOVER(3, "CRITICAL")
}

enum class PopupCategory(val key: String, val displayName: String, val baseUrgency: Int) {
    TASK_DEADLINE("TASK_DEADLINE", "Deadline & Task", 58),
    AUTONOMY_AVOIDANCE("AUTONOMY_AVOIDANCE", "Avoidance Guard", 52),
    STREAK_RISK("STREAK_RISK", "Streak Protection", 62),
    BURNOUT_REST("BURNOUT_REST", "Burnout Guard", 55),
    EVENT_REMINDER("EVENT_REMINDER", "Event Alert", 54),
    CHECK_IN("CHECK_IN", "Bio Check-In", 30),
    WELLNESS_ENERGY("WELLNESS_ENERGY", "Energy & Wellness", 34),
    TIME_GAP("TIME_GAP", "Time Ledger", 26);

    companion object {
        fun fromKey(key: String?): PopupCategory? =
            entries.firstOrNull { it.key.equals(key?.trim(), ignoreCase = true) }
    }
}

enum class PopupInteractionOutcome {
    ACTED,
    RESCHEDULED,
    SNOOZED,
    DISMISSED,
    SKIPPED
}

enum class PopupStaleFloorPolicy(
    val key: String,
    val label: String,
    val subtitle: String
) {
    DROP_TO_INLINE(
        key = "DROP_TO_INLINE",
        label = "Inline Card",
        subtitle = "Downgrade stale alerts down to a calm inline card"
    ),
    DROP_TO_BANNER(
        key = "DROP_TO_BANNER",
        label = "Keep Banner",
        subtitle = "Drop modal takeover & sticky pin while keeping an urgent banner"
    ),
    AUTO_EXPIRE(
        key = "AUTO_EXPIRE",
        label = "Auto-Expire",
        subtitle = "Automatically silence & prune stale alerts once urgency bottoms out"
    );

    companion object {
        fun fromKey(key: String?): PopupStaleFloorPolicy {
            if (key.isNullOrBlank()) return DROP_TO_INLINE
            return entries.firstOrNull { it.key.equals(key.trim(), ignoreCase = true) } ?: DROP_TO_INLINE
        }
    }
}

enum class PopupDecayRatePreset(
    val pointsPerHour: Int,
    val label: String
) {
    GENTLE(8, "Gentle"),
    BALANCED(15, "Balanced"),
    FAST(25, "Fast"),
    RAPID(40, "Rapid")
}

data class PopupStaleDecayResult(
    val penaltyPoints: Int = 0,
    val isStale: Boolean = false,
    val isAutoExpired: Boolean = false,
    val staleMinutesPastThreshold: Long = 0L,
    val effectiveFloorScore: Int = 0,
    val floorPolicy: PopupStaleFloorPolicy = PopupStaleFloorPolicy.DROP_TO_INLINE
)

data class PopupUrgencyAssessment(
    val score: Int,
    val tier: PopupEscalationTier,
    val retryCount: Int,
    val suggestedSnoozeMinutes: Int,
    val stickyNotification: Boolean,
    val escalatedSoundAndHaptics: Boolean,
    val primaryReasonTag: String,
    val habitMultiplier: Float = 1.0f,
    val suppressedForQuietNoiseHour: Boolean = false,
    val staleDecayPoints: Int = 0,
    val isStaleDecayed: Boolean = false,
    val isStaleExpired: Boolean = false
)

data class DeferredPopupAlert(
    val category: PopupCategory,
    val itemId: String,
    val title: String,
    val message: String,
    val urgencyScore: Int,
    val retryCount: Int = 0,
    val enqueuedAtMillis: Long = System.currentTimeMillis(),
    val primaryActionLabel: String = "Act Now",
    val actionPayload: String = ""
) {
    val dedupKey: String get() = "${category.key}:$itemId"
}

enum class UrgentTaskPopupReason {
    OVERDUE_TASK,
    DEADLINE_IMMINENT,
    AVOIDED_FROG,
    STREAK_AT_RISK
}

data class UrgentTaskPopupProposal(
    val task: TaskEntity?,
    val reason: UrgentTaskPopupReason,
    val title: String,
    val subtitle: String,
    val contextPill: String,
    val primaryActionLabel: String,
    val assessment: PopupUrgencyAssessment
)

data class PopupHourBucket(
    val acted: Float = 0f,
    val snoozed: Float = 0f,
    val dismissed: Float = 0f
) {
    val total: Float get() = acted + snoozed + dismissed
}

data class PopupHabitProfile(
    val lastUpdatedEpochDay: Long = 0L,
    val categoryHourBuckets: Map<PopupCategory, Map<Int, PopupHourBucket>> = emptyMap(),
    val dailyItemRetries: Map<String, Int> = emptyMap(),
    val dailyItemSnoozedUntil: Map<String, Long> = emptyMap(),
    val dailyItemFirstSeen: Map<String, Long> = emptyMap(),
    val retryEpochDay: Long = 0L
)

/**
 * Compact on-device behavioral habit learner for popups.
 * Learns per-category & per-hour responsiveness with exponential decay so NeuroFlow
 * pushes harder when stakes are high, boosts alerts during receptive hours, and avoids
 * wasting low-urgency prompts during chronic-dismiss windows.
 */
object PopupHabitTracker {
    private const val DAILY_DECAY = 0.88f
    private const val MAX_RETRY_KEYS = 48

    fun itemKey(category: PopupCategory, itemId: String): String = "${category.key}:$itemId"

    fun parse(json: String?, currentEpochDay: Long): PopupHabitProfile {
        if (json.isNullOrBlank() || json == "{}") {
            return PopupHabitProfile(lastUpdatedEpochDay = currentEpochDay, retryEpochDay = currentEpochDay)
        }
        return try {
            val root = JSONObject(json)
            val savedDay = root.optLong("lastDay", currentEpochDay)
            val retryDay = root.optLong("retryDay", currentEpochDay)
            val dayGap = (currentEpochDay - savedDay).coerceIn(0L, 30L)
            val decay = if (dayGap > 0L) Math.pow(DAILY_DECAY.toDouble(), dayGap.toDouble()).toFloat() else 1f

            val bucketsMap = mutableMapOf<PopupCategory, Map<Int, PopupHourBucket>>()
            val catsObj = root.optJSONObject("cats")
            if (catsObj != null) {
                val keys = catsObj.keys()
                while (keys.hasNext()) {
                    val catKey = keys.next()
                    val cat = PopupCategory.fromKey(catKey) ?: continue
                    val hoursObj = catsObj.optJSONObject(catKey) ?: continue
                    val hourMap = mutableMapOf<Int, PopupHourBucket>()
                    val hKeys = hoursObj.keys()
                    while (hKeys.hasNext()) {
                        val hStr = hKeys.next()
                        val h = hStr.toIntOrNull()?.takeIf { it in 0..23 } ?: continue
                        val arr = hoursObj.optJSONArray(hStr) ?: continue
                        if (arr.length() >= 3) {
                            val acted = (arr.optDouble(0, 0.0).toFloat() * decay).coerceAtLeast(0f)
                            val snoozed = (arr.optDouble(1, 0.0).toFloat() * decay).coerceAtLeast(0f)
                            val dismissed = (arr.optDouble(2, 0.0).toFloat() * decay).coerceAtLeast(0f)
                            if (acted + snoozed + dismissed >= 0.05f) {
                                hourMap[h] = PopupHourBucket(acted, snoozed, dismissed)
                            }
                        }
                    }
                    if (hourMap.isNotEmpty()) bucketsMap[cat] = hourMap
                }
            }

            val retries = mutableMapOf<String, Int>()
            val snoozes = mutableMapOf<String, Long>()
            val firstSeen = mutableMapOf<String, Long>()
            if (retryDay == currentEpochDay) {
                val retriesObj = root.optJSONObject("retries")
                if (retriesObj != null) {
                    val rKeys = retriesObj.keys()
                    while (rKeys.hasNext()) {
                        val rk = rKeys.next()
                        val count = retriesObj.optInt(rk, 0).coerceAtLeast(0)
                        if (count > 0) retries[rk] = count
                    }
                }
                val snoozesObj = root.optJSONObject("snoozes")
                if (snoozesObj != null) {
                    val sKeys = snoozesObj.keys()
                    while (sKeys.hasNext()) {
                        val sk = sKeys.next()
                        val ts = snoozesObj.optLong(sk, 0L)
                        if (ts > 0L) snoozes[sk] = ts
                    }
                }
                val firstSeenObj = root.optJSONObject("firstSeen")
                if (firstSeenObj != null) {
                    val fKeys = firstSeenObj.keys()
                    while (fKeys.hasNext()) {
                        val fk = fKeys.next()
                        val ts = firstSeenObj.optLong(fk, 0L)
                        if (ts > 0L) firstSeen[fk] = ts
                    }
                }
            }

            PopupHabitProfile(
                lastUpdatedEpochDay = currentEpochDay,
                categoryHourBuckets = bucketsMap,
                dailyItemRetries = retries,
                dailyItemSnoozedUntil = snoozes,
                dailyItemFirstSeen = firstSeen,
                retryEpochDay = currentEpochDay
            )
        } catch (_: Exception) {
            PopupHabitProfile(lastUpdatedEpochDay = currentEpochDay, retryEpochDay = currentEpochDay)
        }
    }

    fun encode(profile: PopupHabitProfile): String {
        val root = JSONObject()
        root.put("lastDay", profile.lastUpdatedEpochDay)
        root.put("retryDay", profile.retryEpochDay)

        val catsObj = JSONObject()
        profile.categoryHourBuckets.forEach { (cat, hours) ->
            val hObj = JSONObject()
            hours.forEach { (h, b) ->
                if (b.total >= 0.05f) {
                    val arr = JSONArray()
                    arr.put(((b.acted * 100f).roundToInt() / 100.0))
                    arr.put(((b.snoozed * 100f).roundToInt() / 100.0))
                    arr.put(((b.dismissed * 100f).roundToInt() / 100.0))
                    hObj.put(h.toString(), arr)
                }
            }
            if (hObj.length() > 0) catsObj.put(cat.key, hObj)
        }
        root.put("cats", catsObj)

        val retriesObj = JSONObject()
        profile.dailyItemRetries.entries.take(MAX_RETRY_KEYS).forEach { (k, v) ->
            if (v > 0) retriesObj.put(k, v)
        }
        root.put("retries", retriesObj)

        val snoozesObj = JSONObject()
        profile.dailyItemSnoozedUntil.entries.take(MAX_RETRY_KEYS).forEach { (k, v) ->
            if (v > 0L) snoozesObj.put(k, v)
        }
        root.put("snoozes", snoozesObj)

        val firstSeenObj = JSONObject()
        profile.dailyItemFirstSeen.entries.take(MAX_RETRY_KEYS).forEach { (k, v) ->
            if (v > 0L) firstSeenObj.put(k, v)
        }
        root.put("firstSeen", firstSeenObj)

        return root.toString()
    }

    fun recordInteraction(
        existingJson: String?,
        category: PopupCategory,
        itemId: String,
        outcome: PopupInteractionOutcome,
        nowMillis: Long,
        zoneId: ZoneId = ZoneId.systemDefault(),
        snoozeUntilMillis: Long? = null
    ): String {
        val zdt = Instant.ofEpochMilli(nowMillis).atZone(zoneId)
        val epochDay = zdt.toLocalDate().toEpochDay()
        val hour = zdt.hour.coerceIn(0, 23)
        val current = parse(existingJson, epochDay)

        val catHours = current.categoryHourBuckets[category]?.toMutableMap() ?: mutableMapOf()
        val prev = catHours[hour] ?: PopupHourBucket()
        val updatedBucket = when (outcome) {
            PopupInteractionOutcome.ACTED, PopupInteractionOutcome.RESCHEDULED ->
                prev.copy(acted = (prev.acted + 1f).coerceAtMost(40f))
            PopupInteractionOutcome.SNOOZED ->
                prev.copy(snoozed = (prev.snoozed + 1f).coerceAtMost(40f))
            PopupInteractionOutcome.DISMISSED, PopupInteractionOutcome.SKIPPED ->
                prev.copy(dismissed = (prev.dismissed + 1f).coerceAtMost(40f))
        }
        catHours[hour] = updatedBucket

        val updatedBuckets = current.categoryHourBuckets.toMutableMap().apply {
            put(category, catHours)
        }

        val key = itemKey(category, itemId)
        val updatedRetries = current.dailyItemRetries.toMutableMap()
        val updatedSnoozes = current.dailyItemSnoozedUntil.toMutableMap()
        val updatedFirstSeen = current.dailyItemFirstSeen.toMutableMap()

        when (outcome) {
            PopupInteractionOutcome.ACTED, PopupInteractionOutcome.RESCHEDULED, PopupInteractionOutcome.SKIPPED -> {
                updatedRetries.remove(key)
                updatedSnoozes.remove(key)
                updatedFirstSeen.remove(key)
            }
            PopupInteractionOutcome.SNOOZED, PopupInteractionOutcome.DISMISSED -> {
                updatedRetries[key] = ((updatedRetries[key] ?: 0) + 1).coerceAtMost(10)
                if (key !in updatedFirstSeen) {
                    updatedFirstSeen[key] = nowMillis
                }
                if (snoozeUntilMillis != null && snoozeUntilMillis > nowMillis) {
                    updatedSnoozes[key] = snoozeUntilMillis
                }
            }
        }

        return encode(
            current.copy(
                lastUpdatedEpochDay = epochDay,
                retryEpochDay = epochDay,
                categoryHourBuckets = updatedBuckets,
                dailyItemRetries = updatedRetries,
                dailyItemSnoozedUntil = updatedSnoozes,
                dailyItemFirstSeen = updatedFirstSeen
            )
        )
    }

    fun getRetryCount(
        json: String?,
        category: PopupCategory,
        itemId: String,
        nowMillis: Long,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): Int {
        val epochDay = Instant.ofEpochMilli(nowMillis).atZone(zoneId).toLocalDate().toEpochDay()
        val profile = parse(json, epochDay)
        return profile.dailyItemRetries[itemKey(category, itemId)] ?: 0
    }

    fun getSnoozedUntil(
        json: String?,
        category: PopupCategory,
        itemId: String,
        nowMillis: Long,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): Long {
        val epochDay = Instant.ofEpochMilli(nowMillis).atZone(zoneId).toLocalDate().toEpochDay()
        val profile = parse(json, epochDay)
        return profile.dailyItemSnoozedUntil[itemKey(category, itemId)] ?: 0L
    }

    /**
     * Computes a bounded [0.65f, 1.30f] engagement multiplier for [category] around [hourOfDay]
     * using a smooth 3-hour neighborhood kernel (hour-1, hour, hour+1) with Laplace prior smoothing.
     */
    fun computeHourlyEngagementMultiplier(
        profile: PopupHabitProfile,
        category: PopupCategory,
        hourOfDay: Int
    ): Float {
        val hours = profile.categoryHourBuckets[category] ?: return 1.0f
        var actedSum = 0f
        var snoozedSum = 0f
        var dismissedSum = 0f

        for (offset in -1..1) {
            val h = (hourOfDay + offset + 24) % 24
            val weight = if (offset == 0) 1.0f else 0.45f
            val bucket = hours[h] ?: continue
            actedSum += bucket.acted * weight
            snoozedSum += bucket.snoozed * weight
            dismissedSum += bucket.dismissed * weight
        }

        val total = actedSum + snoozedSum + dismissedSum
        if (total < 1.5f) return 1.0f

        // Prior: 2.0 neutral observations so small samples never overfit
        val actRate = (actedSum + 1.0f) / (total + 2.0f)
        val dismissRate = (dismissedSum + 0.5f) / (total + 2.0f)

        return when {
            actRate >= 0.65f -> (1.0f + (actRate - 0.55f) * 0.65f).coerceIn(1.0f, 1.30f)
            dismissRate >= 0.65f -> (1.0f - (dismissRate - 0.50f) * 0.70f).coerceIn(0.65f, 1.0f)
            else -> (0.85f + actRate * 0.30f).coerceIn(0.80f, 1.15f)
        }
    }

    /**
     * Returns true when the user chronically dismisses this low-stakes category during this hour
     * (at least 4 weighted observations with >= 75% dismissal rate). Never suppresses high-stakes alerts.
     */
    fun isChronicDismissNoiseHour(
        profile: PopupHabitProfile,
        category: PopupCategory,
        hourOfDay: Int
    ): Boolean {
        if (category == PopupCategory.TASK_DEADLINE ||
            category == PopupCategory.STREAK_RISK ||
            category == PopupCategory.BURNOUT_REST ||
            category == PopupCategory.EVENT_REMINDER
        ) {
            return false
        }
        val bucket = profile.categoryHourBuckets[category]?.get(hourOfDay.coerceIn(0, 23)) ?: return false
        if (bucket.total < 3.5f) return false
        val dismissRatio = bucket.dismissed / bucket.total
        return dismissRatio >= 0.75f
    }

    /**
     * Builds a concise human-readable insight string for Settings showing what the habit learner
     * has discovered about the user's response patterns.
     */
    fun buildInsightSummary(json: String?, nowMillis: Long = System.currentTimeMillis()): String {
        val epochDay = Instant.ofEpochMilli(nowMillis).atZone(ZoneId.systemDefault()).toLocalDate().toEpochDay()
        val profile = parse(json, epochDay)
        var totalActed = 0f
        var totalAll = 0f
        val hourActed = FloatArray(24)
        val hourTotal = FloatArray(24)

        profile.categoryHourBuckets.values.forEach { hours ->
            hours.forEach { (h, b) ->
                totalActed += b.acted
                totalAll += b.total
                hourActed[h] += b.acted
                hourTotal[h] += b.total
            }
        }

        if (totalAll < 3f) {
            return "Learning your response rhythm — act or snooze popups to personalize timing."
        }

        val responsePct = ((totalActed / totalAll) * 100f).roundToInt().coerceIn(0, 100)
        val bestHour = (0..23)
            .filter { hourTotal[it] >= 1.5f }
            .maxByOrNull { hourActed[it] / (hourTotal[it] + 0.5f) }
        val peakWindowText = if (bestHour != null) {
            " · Best response around ${SmartAssistantCodecs.formatMinuteOfDay(bestHour * 60)}"
        } else {
            ""
        }
        return "${responsePct}% action rate across ${totalAll.roundToInt()} popups$peakWindowText"
    }
}

/**
 * Bounded persistent queue for alerts suppressed while a Focus session is actively running.
 * Flushed immediately on Focus completion/stop in descending urgency order.
 */
object DeferredPopupQueueCodec {
    private const val MAX_ITEMS = 10
    private const val MAX_AGE_MS = 6L * 3_600_000L

    fun parse(json: String?, nowMillis: Long = System.currentTimeMillis()): List<DeferredPopupAlert> {
        if (json.isNullOrBlank() || json == "[]") return emptyList()
        return try {
            val arr = JSONArray(json)
            val result = mutableListOf<DeferredPopupAlert>()
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val cat = PopupCategory.fromKey(obj.optString("category")) ?: continue
                val itemId = obj.optString("itemId")
                if (itemId.isBlank()) continue
                val enqueuedAt = obj.optLong("enqueuedAtMillis", nowMillis)
                if (nowMillis - enqueuedAt > MAX_AGE_MS) continue
                result.add(
                    DeferredPopupAlert(
                        category = cat,
                        itemId = itemId,
                        title = obj.optString("title", cat.displayName),
                        message = obj.optString("message", ""),
                        urgencyScore = obj.optInt("urgencyScore", cat.baseUrgency).coerceIn(0, 100),
                        retryCount = obj.optInt("retryCount", 0).coerceAtLeast(0),
                        enqueuedAtMillis = enqueuedAt,
                        primaryActionLabel = obj.optString("primaryActionLabel", "Act Now"),
                        actionPayload = obj.optString("actionPayload", "")
                    )
                )
            }
            result.sortedByDescending { it.urgencyScore }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun encode(items: List<DeferredPopupAlert>): String {
        val arr = JSONArray()
        items.sortedByDescending { it.urgencyScore }
            .take(MAX_ITEMS)
            .forEach { item ->
                arr.put(
                    JSONObject().apply {
                        put("category", item.category.key)
                        put("itemId", item.itemId)
                        put("title", item.title)
                        put("message", item.message)
                        put("urgencyScore", item.urgencyScore.coerceIn(0, 100))
                        put("retryCount", item.retryCount.coerceAtLeast(0))
                        put("enqueuedAtMillis", item.enqueuedAtMillis)
                        put("primaryActionLabel", item.primaryActionLabel)
                        if (item.actionPayload.isNotBlank()) put("actionPayload", item.actionPayload)
                    }
                )
            }
        return arr.toString()
    }

    fun enqueue(
        existingJson: String?,
        alert: DeferredPopupAlert,
        nowMillis: Long = System.currentTimeMillis()
    ): String {
        val current = parse(existingJson, nowMillis).toMutableList()
        current.removeAll { it.dedupKey == alert.dedupKey }
        current.add(alert.copy(enqueuedAtMillis = nowMillis))
        return encode(current)
    }

    fun removeByDedupKey(
        existingJson: String?,
        dedupKey: String,
        nowMillis: Long = System.currentTimeMillis()
    ): String {
        val filtered = parse(existingJson, nowMillis).filterNot { it.dedupKey == dedupKey }
        return encode(filtered)
    }

    /**
     * Parses queued alerts and applies user-defined stale decay rules based on how long each alert
     * has waited in the queue. Auto-expired alerts are dropped and remaining alerts are re-ordered
     * by their decayed urgency score.
     */
    fun parseWithDecay(
        json: String?,
        prefs: UserPreferences,
        nowMillis: Long = System.currentTimeMillis()
    ): List<DeferredPopupAlert> {
        val raw = parse(json, nowMillis)
        if (raw.isEmpty() || !prefs.popupStaleDecayEnabled) return raw
        return raw.mapNotNull { alert ->
            val ageMinutes = ((nowMillis - alert.enqueuedAtMillis) / 60_000L).coerceAtLeast(0L)
            val decay = PopupIntelligenceEngine.computeStaleDecay(
                prefs = prefs,
                category = alert.category,
                alertAgeMinutes = ageMinutes,
                baseScore = alert.urgencyScore
            )
            if (decay.isAutoExpired) {
                null
            } else if (decay.isStale && decay.penaltyPoints > 0) {
                val decayedScore = (alert.urgencyScore - decay.penaltyPoints)
                    .coerceAtLeast(decay.effectiveFloorScore)
                    .coerceIn(0, 100)
                alert.copy(urgencyScore = decayedScore)
            } else {
                alert
            }
        }.sortedByDescending { it.urgencyScore }
    }
}

/**
 * Central pure-Kotlin intelligence engine governing urgency scoring, escalation tiers,
 * habit-aware suppression/boosting, adaptive cooldown compression, and urgent task takeover
 * detection across all in-app popups and background notification workers.
 */
object PopupIntelligenceEngine {

    const val TIER1_BASE_COOLDOWN_MS = 12 * 60_000L
    const val TIER2_BASE_COOLDOWN_MS = 4 * 60_000L
    const val TIER3_COOLDOWN_MS = 0L

    fun resolveMode(prefs: UserPreferences): PopupAggressivenessMode =
        PopupAggressivenessMode.fromKey(prefs.popupAggressivenessMode)

    fun effectiveGlobalCooldownMs(
        prefs: UserPreferences,
        tier: PopupEscalationTier
    ): Long {
        if (tier == PopupEscalationTier.MODAL_TAKEOVER) return TIER3_COOLDOWN_MS
        val mode = resolveMode(prefs)
        val base = when (tier) {
            PopupEscalationTier.INLINE_CARD -> TIER1_BASE_COOLDOWN_MS
            PopupEscalationTier.ELEVATED_BANNER -> TIER2_BASE_COOLDOWN_MS
            PopupEscalationTier.MODAL_TAKEOVER -> TIER3_COOLDOWN_MS
        }
        return (base * mode.cooldownScale).toLong().coerceAtLeast(60_000L)
    }

    fun isGlobalCooldownBlocking(
        prefs: UserPreferences,
        nowMillis: Long,
        tier: PopupEscalationTier
    ): Boolean {
        if (tier == PopupEscalationTier.MODAL_TAKEOVER) return false
        val lastInteraction = ProactiveCheckInCoordinator.lastGlobalPopupInteractionMillis(prefs)
        if (lastInteraction <= 0L) return false
        val elapsed = nowMillis - lastInteraction
        if (elapsed < 0L) return false
        return elapsed < effectiveGlobalCooldownMs(prefs, tier)
    }

    /**
     * Evaluates customizable stale-alert priority decay once an unresolved alert ages past
     * [UserPreferences.popupStaleThresholdMinutes].
     */
    fun computeStaleDecay(
        prefs: UserPreferences,
        category: PopupCategory,
        alertAgeMinutes: Long?,
        baseScore: Int
    ): PopupStaleDecayResult {
        val policy = PopupStaleFloorPolicy.fromKey(prefs.popupStaleFloorPolicy)
        if (!prefs.popupStaleDecayEnabled || alertAgeMinutes == null) {
            return PopupStaleDecayResult(floorPolicy = policy)
        }
        val thresholdMinutes = prefs.popupStaleThresholdMinutes.coerceIn(15, 720)
        if (alertAgeMinutes <= thresholdMinutes) {
            return PopupStaleDecayResult(floorPolicy = policy)
        }
        if (prefs.popupStaleDecayExemptCritical &&
            (category == PopupCategory.TASK_DEADLINE || category == PopupCategory.STREAK_RISK)
        ) {
            return PopupStaleDecayResult(floorPolicy = policy)
        }

        val pastThresholdMins = alertAgeMinutes - thresholdMinutes
        val ratePerHour = prefs.popupStaleDecayRatePerHour.coerceIn(5, 60)
        val rawPenalty = kotlin.math.ceil((pastThresholdMins / 60.0) * ratePerHour).toInt().coerceAtLeast(1)
        val mode = resolveMode(prefs)
        val floorScore = when (policy) {
            PopupStaleFloorPolicy.DROP_TO_BANNER -> mode.tier2Threshold
            PopupStaleFloorPolicy.DROP_TO_INLINE -> 15
            PopupStaleFloorPolicy.AUTO_EXPIRE -> 0
        }
        val cappedFloor = minOf(floorScore, baseScore.coerceIn(0, 100))
        val effectiveScore = (baseScore - rawPenalty).coerceAtLeast(cappedFloor)
        val appliedPenalty = (baseScore - effectiveScore).coerceAtLeast(0)
        val autoExpireWindowMins = maxOf(60L, thresholdMinutes * 2L)
        val isAutoExpired = policy == PopupStaleFloorPolicy.AUTO_EXPIRE &&
            (effectiveScore < 20 || pastThresholdMins >= autoExpireWindowMins)

        return PopupStaleDecayResult(
            penaltyPoints = appliedPenalty,
            isStale = true,
            isAutoExpired = isAutoExpired,
            staleMinutesPastThreshold = pastThresholdMins,
            effectiveFloorScore = cappedFloor,
            floorPolicy = policy
        )
    }

    fun formatDurationCompactMinutes(minutes: Int): String {
        val safe = minutes.coerceAtLeast(1)
        val hours = safe / 60
        val rem = safe % 60
        return when {
            hours > 0 && rem > 0 -> "${hours}h ${rem}m"
            hours > 0 -> "${hours}h"
            else -> "${rem}m"
        }
    }

    /**
     * Generates a live human-readable preview of how an 85-point critical alert will decay
     * under the user's current decay rules (shown in Settings).
     */
    fun previewDecayTrajectory(prefs: UserPreferences): String {
        if (!prefs.popupStaleDecayEnabled) {
            return "Stale decay off — unresolved alerts stay at full priority until acted on."
        }
        val threshold = prefs.popupStaleThresholdMinutes.coerceIn(15, 720)
        val rate = prefs.popupStaleDecayRatePerHour.coerceIn(5, 60)
        val policy = PopupStaleFloorPolicy.fromKey(prefs.popupStaleFloorPolicy)
        val mode = resolveMode(prefs)
        val sampleStart = 85
        val oneHourLaterAge = threshold + 60
        val afterOneHour = computeStaleDecay(
            prefs = prefs,
            category = PopupCategory.WELLNESS_ENERGY,
            alertAgeMinutes = oneHourLaterAge.toLong(),
            baseScore = sampleStart
        )
        val scoreAfterOneHour = (sampleStart - afterOneHour.penaltyPoints).coerceAtLeast(afterOneHour.effectiveFloorScore)
        val floorLabel = when (policy) {
            PopupStaleFloorPolicy.DROP_TO_INLINE -> {
                val minsToInline = kotlin.math.ceil(((sampleStart - (mode.tier2Threshold - 1)).coerceAtLeast(1) / rate.toDouble()) * 60.0).toInt()
                "reaches Inline Card at ${formatDurationCompactMinutes(threshold + minsToInline)}"
            }
            PopupStaleFloorPolicy.DROP_TO_BANNER ->
                "settles at Urgent Banner (floor ${mode.tier2Threshold})"
            PopupStaleFloorPolicy.AUTO_EXPIRE -> {
                val minsToExpire = kotlin.math.ceil(((sampleStart - 19).coerceAtLeast(1) / rate.toDouble()) * 60.0).toInt()
                val capped = minOf(minsToExpire, maxOf(60, threshold * 2))
                "auto-expires at ${formatDurationCompactMinutes(threshold + capped)}"
            }
        }
        return "Preview: Score $sampleStart drops to $scoreAfterOneHour after ${formatDurationCompactMinutes(oneHourLaterAge)} & $floorLabel."
    }

    /**
     * Evaluates a multi-signal 0..100 urgency score and escalation tier for any popup candidate,
     * applying user-defined stale decay rules once an alert ages past the stale threshold.
     */
    fun assessUrgency(
        prefs: UserPreferences,
        category: PopupCategory,
        itemId: String = category.key,
        nowMillis: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
        minutesUntilDeadline: Long? = null,
        isFrog: Boolean = false,
        priority: Priority = Priority.MEDIUM,
        explicitRetryCount: Int? = null,
        taskPostponeCount: Int = 0,
        usableEnergy: Int? = null,
        energyPhase: EnergyPhase? = null,
        burnoutRiskLevel: BurnoutRiskLevel = BurnoutRiskLevel.CALM,
        unbrokenLoadMinutes: Int = 0,
        streakDaysAtRisk: Int = 0,
        alertAgeMinutes: Long? = null
    ): PopupUrgencyAssessment {
        val mode = resolveMode(prefs)
        val zdt = Instant.ofEpochMilli(nowMillis).atZone(zoneId)
        val epochDay = zdt.toLocalDate().toEpochDay()
        val hour = zdt.hour.coerceIn(0, 23)
        val habitProfile = PopupHabitTracker.parse(prefs.popupHabitTelemetryJson, epochDay)

        val itemKey = PopupHabitTracker.itemKey(category, itemId)
        val trackedRetries = habitProfile.dailyItemRetries[itemKey] ?: 0
        val retryCount = maxOf(explicitRetryCount ?: 0, trackedRetries)

        var score = category.baseUrgency.toFloat()
        val reasons = mutableListOf<String>()

        // 1. Deadline / start proximity signal
        if (minutesUntilDeadline != null) {
            when {
                minutesUntilDeadline < 0L -> {
                    val overdueMins = (-minutesUntilDeadline).coerceAtMost(720L)
                    score += 28f + (overdueMins / 30f).coerceAtMost(14f)
                    reasons.add(if (overdueMins >= 60L) "Overdue ${overdueMins / 60}h" else "Overdue ${overdueMins}m")
                }
                minutesUntilDeadline <= 15L -> {
                    score += 26f
                    reasons.add("Due in ${minutesUntilDeadline.coerceAtLeast(1)}m")
                }
                minutesUntilDeadline <= 60L -> {
                    score += 18f
                    reasons.add("Due in ${minutesUntilDeadline}m")
                }
                minutesUntilDeadline <= 180L -> {
                    score += 9f
                    reasons.add("Due in ${minutesUntilDeadline / 60}h")
                }
            }
        }

        // 2. Task priority & frog multiplier
        if (isFrog) {
            score += 14f
            reasons.add("Frog priority")
        }
        if (priority == Priority.HIGH) {
            score += 8f
        }

        // 3. Avoidance & ignore/snooze escalation
        val effectiveAvoidance = retryCount + (taskPostponeCount.coerceAtMost(5) / 2)
        if (retryCount > 0) {
            score += retryCount * mode.retryBoostPoints
            reasons.add("Ignored ${retryCount}×")
        }
        if (taskPostponeCount >= 2) {
            score += (taskPostponeCount.coerceAtMost(6) * 4f)
            if (retryCount == 0) reasons.add("Postponed ${taskPostponeCount}×")
        }

        // 4. Live circadian energy & burnout signal
        when (burnoutRiskLevel) {
            BurnoutRiskLevel.HIGH -> {
                score += if (category == PopupCategory.BURNOUT_REST || category == PopupCategory.WELLNESS_ENERGY) 28f else 8f
                if (category == PopupCategory.BURNOUT_REST || category == PopupCategory.WELLNESS_ENERGY) {
                    reasons.add("High burnout · ${unbrokenLoadMinutes}m load")
                }
            }
            BurnoutRiskLevel.APPROACHING -> {
                score += if (category == PopupCategory.BURNOUT_REST || category == PopupCategory.WELLNESS_ENERGY) 14f else 0f
                if (category == PopupCategory.BURNOUT_REST) {
                    reasons.add("${unbrokenLoadMinutes}m unbroken load")
                }
            }
            BurnoutRiskLevel.CALM -> Unit
        }

        if (usableEnergy != null && usableEnergy <= 30 &&
            (category == PopupCategory.BURNOUT_REST || category == PopupCategory.WELLNESS_ENERGY)
        ) {
            score += 14f
            if (reasons.isEmpty()) reasons.add("Energy $usableEnergy%")
        }
        if (energyPhase == EnergyPhase.CRASH || energyPhase == EnergyPhase.RECOVERY_NEEDED) {
            if (category == PopupCategory.BURNOUT_REST || category == PopupCategory.WELLNESS_ENERGY) {
                score += 12f
            }
        }

        // 5. Streak-at-risk evening pressure
        if (streakDaysAtRisk > 0) {
            score += 16f + (streakDaysAtRisk.coerceAtMost(14) * 1.2f)
            reasons.add("${streakDaysAtRisk}d streak at risk")
        }

        // 6. Behavioral habit timing fit (opt-in enabled by default)
        val habitMultiplier = if (prefs.popupHabitLearningEnabled) {
            PopupHabitTracker.computeHourlyEngagementMultiplier(habitProfile, category, hour)
        } else {
            1.0f
        }
        val noiseSuppressed = prefs.popupHabitLearningEnabled &&
            retryCount == 0 &&
            score < mode.tier2Threshold &&
            PopupHabitTracker.isChronicDismissNoiseHour(habitProfile, category, hour)

        // Never let habit dampening bury genuinely critical/high-stakes alerts
        val effectiveMultiplier = if (score >= mode.tier2Threshold) {
            habitMultiplier.coerceAtLeast(0.95f)
        } else {
            habitMultiplier
        }
        val preDecayScore = (score * effectiveMultiplier).roundToInt().coerceIn(0, 100)

        // 7. Customizable stale alert decay
        val inferredAgeMinutes = alertAgeMinutes
            ?: habitProfile.dailyItemFirstSeen[itemKey]?.let { ((nowMillis - it) / 60_000L).coerceAtLeast(0L) }
            ?: minutesUntilDeadline?.takeIf { it < 0L }?.let { -it }
        val staleDecay = computeStaleDecay(
            prefs = prefs,
            category = category,
            alertAgeMinutes = inferredAgeMinutes,
            baseScore = preDecayScore
        )
        val finalScore = if (staleDecay.isAutoExpired) {
            0
        } else if (staleDecay.isStale) {
            (preDecayScore - staleDecay.penaltyPoints)
                .coerceAtLeast(staleDecay.effectiveFloorScore)
                .coerceIn(0, 100)
        } else {
            preDecayScore
        }

        // Resolve escalation tier (stale alerts downgrade gracefully without retry-override re-escalation)
        val rawTier = when {
            staleDecay.isAutoExpired -> PopupEscalationTier.INLINE_CARD
            staleDecay.isStale -> when {
                staleDecay.floorPolicy == PopupStaleFloorPolicy.DROP_TO_BANNER ->
                    if (finalScore >= mode.tier2Threshold) PopupEscalationTier.ELEVATED_BANNER
                    else PopupEscalationTier.INLINE_CARD
                finalScore >= mode.tier3Threshold -> PopupEscalationTier.MODAL_TAKEOVER
                finalScore >= mode.tier2Threshold -> PopupEscalationTier.ELEVATED_BANNER
                else -> PopupEscalationTier.INLINE_CARD
            }
            finalScore >= mode.tier3Threshold -> PopupEscalationTier.MODAL_TAKEOVER
            retryCount >= 2 && finalScore >= mode.tier2Threshold -> PopupEscalationTier.MODAL_TAKEOVER
            finalScore >= mode.tier2Threshold || retryCount >= 1 || effectiveAvoidance >= 2 ->
                PopupEscalationTier.ELEVATED_BANNER
            else -> PopupEscalationTier.INLINE_CARD
        }

        val resolvedTier = if (rawTier == PopupEscalationTier.MODAL_TAKEOVER && !prefs.popupModalTakeoverEnabled) {
            PopupEscalationTier.ELEVATED_BANNER
        } else {
            rawTier
        }

        // Escalating snooze compression: 25m -> 15m -> 10m (or 8m in Relentless); relaxed once decayed to Tier 1
        val suggestedSnoozeMinutes = when {
            staleDecay.isStale && resolvedTier == PopupEscalationTier.INLINE_CARD -> 30
            resolvedTier == PopupEscalationTier.MODAL_TAKEOVER || (!staleDecay.isStale && retryCount >= 2) ->
                mode.minSnoozeMinutes
            resolvedTier == PopupEscalationTier.ELEVATED_BANNER || (!staleDecay.isStale && retryCount == 1) ->
                maxOf(mode.minSnoozeMinutes, 15)
            else -> when (mode) {
                PopupAggressivenessMode.RELENTLESS -> 15
                PopupAggressivenessMode.ASSERTIVE -> 20
                PopupAggressivenessMode.BALANCED -> 25
            }
        }

        val stickyNotification = !staleDecay.isAutoExpired &&
            prefs.popupStickyCriticalNotificationsEnabled &&
            (rawTier == PopupEscalationTier.MODAL_TAKEOVER ||
                (!staleDecay.isStale && mode == PopupAggressivenessMode.RELENTLESS && finalScore >= mode.tier2Threshold + 10))
        val escalatedAudio = !staleDecay.isAutoExpired &&
            (rawTier != PopupEscalationTier.INLINE_CARD || (!staleDecay.isStale && retryCount >= 1))

        val primaryReasonTag = when {
            staleDecay.isStale && staleDecay.penaltyPoints > 0 ->
                "Stale · -${staleDecay.penaltyPoints}pt"
            reasons.isNotEmpty() -> reasons.first()
            else -> when (resolvedTier) {
                PopupEscalationTier.MODAL_TAKEOVER -> "Action required"
                PopupEscalationTier.ELEVATED_BANNER -> "High priority"
                PopupEscalationTier.INLINE_CARD -> category.displayName
            }
        }

        return PopupUrgencyAssessment(
            score = finalScore,
            tier = resolvedTier,
            retryCount = retryCount,
            suggestedSnoozeMinutes = suggestedSnoozeMinutes,
            stickyNotification = stickyNotification,
            escalatedSoundAndHaptics = escalatedAudio,
            primaryReasonTag = primaryReasonTag,
            habitMultiplier = habitMultiplier,
            suppressedForQuietNoiseHour = noiseSuppressed,
            staleDecayPoints = staleDecay.penaltyPoints,
            isStaleDecayed = staleDecay.isStale && staleDecay.penaltyPoints > 0,
            isStaleExpired = staleDecay.isAutoExpired
        )
    }

    /**
     * Evaluates whether an active task (overdue, imminent deadline, avoided Frog) or an at-risk
     * daily streak deserves an immediate in-app urgent popup card or modal takeover.
     */
    fun evaluateUrgentTaskPopup(
        prefs: UserPreferences,
        activeTasks: List<TaskEntity>,
        completedTasks: List<TaskEntity>,
        nowMillis: Long,
        isFocusSessionActive: Boolean,
        usableEnergy: Int? = null,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): UrgentTaskPopupProposal? {
        if (isFocusSessionActive) return null
        if (ProactiveCheckInCoordinator.isInDay1PreFirstWinGrace(prefs, nowMillis)) return null

        val mode = resolveMode(prefs)
        val zdt = Instant.ofEpochMilli(nowMillis).atZone(zoneId)
        val todayStart = startOfLocalDay(nowMillis)
        val actionableTasks = activeTasks.filter {
            it.status == TaskStatus.ACTIVE &&
                it.quadrant != Quadrant.ELIMINATE &&
                it.waitingFor.isBlank()
        }

        val candidates = mutableListOf<UrgentTaskPopupProposal>()

        actionableTasks.forEach { task ->
            val deadlineMs = task.resolveDeadlineEpochMillis(nowMillis)
            val scheduledMs = task.resolveScheduledEpochMillis()
            val targetMs = deadlineMs ?: scheduledMs
            val minsUntil = targetMs?.let { (it - nowMillis) / 60_000L }

            val isOverdue = minsUntil != null && minsUntil < -5L && minsUntil >= -7L * 1440L
            val isImminent = minsUntil != null && minsUntil in -5L..60L
            val isAvoidedFrog = (task.isFrog || task.priority == Priority.HIGH) &&
                task.sessionCount == 0 &&
                task.postponeCount >= 2

            val reason = when {
                isOverdue -> UrgentTaskPopupReason.OVERDUE_TASK
                isImminent -> UrgentTaskPopupReason.DEADLINE_IMMINENT
                isAvoidedFrog -> UrgentTaskPopupReason.AVOIDED_FROG
                else -> null
            } ?: return@forEach

            val category = if (reason == UrgentTaskPopupReason.AVOIDED_FROG) {
                PopupCategory.AUTONOMY_AVOIDANCE
            } else {
                PopupCategory.TASK_DEADLINE
            }

            // Respect active snooze window for this specific task popup
            val snoozedUntil = PopupHabitTracker.getSnoozedUntil(
                json = prefs.popupHabitTelemetryJson,
                category = category,
                itemId = task.id,
                nowMillis = nowMillis,
                zoneId = zoneId
            )
            if (snoozedUntil > nowMillis) return@forEach

            val assessment = assessUrgency(
                prefs = prefs,
                category = category,
                itemId = task.id,
                nowMillis = nowMillis,
                zoneId = zoneId,
                minutesUntilDeadline = minsUntil,
                isFrog = task.isFrog,
                priority = task.priority,
                taskPostponeCount = task.postponeCount,
                usableEnergy = usableEnergy,
                alertAgeMinutes = minsUntil?.takeIf { it < 0L }?.let { -it }
            )

            // Drop auto-expired stale candidates and only elevate into urgent popup if >= Tier 2 urgency
            if (assessment.isStaleExpired || assessment.score < mode.tier2Threshold) return@forEach

            val (title, subtitle, pill, cta) = when (reason) {
                UrgentTaskPopupReason.OVERDUE_TASK -> {
                    val overdueText = if (minsUntil != null && -minsUntil >= 60L) {
                        "${-minsUntil / 60}h overdue"
                    } else {
                        "${-(minsUntil ?: 0L)}m overdue"
                    }
                    Quad(
                        task.title,
                        "This task passed its window ($overdueText). Jump straight in for a 2-minute launch or reschedule cleanly.",
                        overdueText.uppercase(),
                        "Start Focus Now"
                    )
                }
                UrgentTaskPopupReason.DEADLINE_IMMINENT -> {
                    val dueText = if (minsUntil != null && minsUntil > 0L) "Due in ${minsUntil}m" else "Due right now"
                    Quad(
                        task.title,
                        "$dueText${usableEnergy?.let { " · You have $it% energy right now" } ?: ""}. Lock in before the window slips.",
                        dueText.uppercase(),
                        "Start Focus Now"
                    )
                }
                UrgentTaskPopupReason.AVOIDED_FROG -> Quad(
                    task.title,
                    "Postponed ${task.postponeCount}× without starting. Break the resistance loop with a zero-friction 2m micro-start.",
                    "AVOIDED ${task.postponeCount}×",
                    "2m Micro-Start"
                )
                UrgentTaskPopupReason.STREAK_AT_RISK -> Quad(
                    task.title,
                    "Protect your streak with one quick win.",
                    "STREAK AT RISK",
                    "Start Focus Now"
                )
            }

            candidates.add(
                UrgentTaskPopupProposal(
                    task = task,
                    reason = reason,
                    title = title,
                    subtitle = subtitle,
                    contextPill = pill,
                    primaryActionLabel = cta,
                    assessment = assessment
                )
            )
        }

        // Check evening streak-at-risk if user has an active streak and 0 completions today
        val completedToday = completedTasks.any { (it.completedAt ?: 0L) >= todayStart }
        val streakAlertStartHour = (prefs.streakCheckNotificationHour - 2).coerceIn(17, 22)
        if (prefs.streakNotificationsEnabled &&
            prefs.dailyStreak > 0 &&
            !completedToday &&
            zdt.hour >= streakAlertStartHour &&
            actionableTasks.isNotEmpty()
        ) {
            val streakItemId = "streak_${zdt.toLocalDate().toEpochDay()}"
            val snoozedUntil = PopupHabitTracker.getSnoozedUntil(
                json = prefs.popupHabitTelemetryJson,
                category = PopupCategory.STREAK_RISK,
                itemId = streakItemId,
                nowMillis = nowMillis,
                zoneId = zoneId
            )
            if (snoozedUntil <= nowMillis) {
                val quickTask = actionableTasks.minByOrNull { it.estimatedDurationMinutes } ?: actionableTasks.first()
                val assessment = assessUrgency(
                    prefs = prefs,
                    category = PopupCategory.STREAK_RISK,
                    itemId = streakItemId,
                    nowMillis = nowMillis,
                    zoneId = zoneId,
                    usableEnergy = usableEnergy,
                    streakDaysAtRisk = prefs.dailyStreak
                )
                candidates.add(
                    UrgentTaskPopupProposal(
                        task = quickTask,
                        reason = UrgentTaskPopupReason.STREAK_AT_RISK,
                        title = "${prefs.dailyStreak}-day streak ends tonight",
                        subtitle = "Knock out \"${quickTask.title}\" (${quickTask.estimatedDurationMinutes.coerceAtLeast(2)}m) right now to keep your streak alive.",
                        contextPill = "${prefs.dailyStreak}D STREAK",
                        primaryActionLabel = "Save Streak Now",
                        assessment = assessment
                    )
                )
            }
        }

        val winner = candidates.maxByOrNull { it.assessment.score } ?: return null
        if (isGlobalCooldownBlocking(prefs, nowMillis, winner.assessment.tier)) return null
        return winner
    }

    private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)
}
