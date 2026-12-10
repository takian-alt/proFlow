package com.neuroflow.app.domain.flow

import com.neuroflow.app.data.local.UserPreferences
import com.neuroflow.app.data.local.entity.FlowPresetEntity
import com.neuroflow.app.data.local.entity.TaskEntity
import com.neuroflow.app.domain.assistant.BurnoutRiskLevel
import com.neuroflow.app.domain.assistant.BurnoutRiskState
import com.neuroflow.app.domain.ml.WillpowerMood
import com.neuroflow.app.domain.model.EnergyLevel
import com.neuroflow.app.domain.model.TaskStatus
import com.neuroflow.app.domain.scheduler.TaskBlockPlan
import com.neuroflow.app.domain.service.CircadianSnapshot
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId

enum class CoachingActionType {
    SWITCH_PRESET,
    START_TWO_MIN_DOORWAY,
    APPLY_BURNOUT_SHIELD,
    ADD_PROTECTED_RESET,
    DEFER_HEAVY_AFTERNOON_TASKS,
    OPEN_CALCULATORS
}

data class CoachingAction(
    val id: String,
    val type: CoachingActionType,
    val title: String,
    val subtitle: String,
    val ctaLabel: String,
    val targetPresetId: String? = null,
    val targetTaskId: String? = null,
    val resetMinutes: Int = 10,
    val priority: Int = 50
)

/**
 * Pure-Kotlin deterministic CoachingAction resolver (Slice 3).
 *
 * Preserves the existing 4-key `weeklyAiAuditJson` schema (`primaryAvoidancePattern`,
 * `biologicalCircadianMismatch`, `neuropsychologicalTrigger`, `tacticalPrescriptions`)
 * while translating prescriptions + live telemetry into verified, non-hallucinated 1-tap actions.
 */
object CoachingActionResolver {

    fun resolveActions(
        prefs: UserPreferences,
        snapshot: CircadianSnapshot,
        burnoutRisk: BurnoutRiskState,
        activeTasks: List<TaskEntity>,
        effectiveMood: WillpowerMood = WillpowerMood.STEADY,
        topRecommendedTask: TaskEntity? = null,
        nowMillis: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault()
    ): List<CoachingAction> {
        val actions = mutableListOf<CoachingAction>()
        val nowZdt = Instant.ofEpochMilli(nowMillis).atZone(zoneId)
        val nowMinute = nowZdt.hour * 60 + nowZdt.minute
        val schedulableTasks = activeTasks.filter { it.status == TaskStatus.ACTIVE && it.isSchedulableUserTask() }

        // 1. Live Burnout Guard
        if (burnoutRisk.riskLevel == BurnoutRiskLevel.HIGH || burnoutRisk.riskLevel == BurnoutRiskLevel.APPROACHING) {
            actions += CoachingAction(
                id = "action_burnout_shield",
                type = CoachingActionType.APPLY_BURNOUT_SHIELD,
                title = "Burnout buffer tight",
                subtitle = "Protect a recovery block and cap today's cognitive load.",
                ctaLabel = "Apply Shield",
                resetMinutes = 15,
                priority = 95
            )
        }

        // 2. Low-willpower / overwhelmed rescue
        if (effectiveMood == WillpowerMood.LOW_WILL || effectiveMood == WillpowerMood.STRESSED) {
            val doorwayTarget = topRecommendedTask ?: schedulableTasks.firstOrNull()
            if (doorwayTarget != null) {
                actions += CoachingAction(
                    id = "action_two_min_${doorwayTarget.id}",
                    type = CoachingActionType.START_TWO_MIN_DOORWAY,
                    title = "Low friction start ready",
                    subtitle = "Break inertia on \"${doorwayTarget.title.take(28)}\" with a 2m doorway.",
                    ctaLabel = "2m Start",
                    targetTaskId = doorwayTarget.id,
                    priority = 90
                )
            }
            if (prefs.activePresetId != FlowPresetEntity.BUILT_IN_LOW_WILL_RESCUE) {
                actions += CoachingAction(
                    id = "action_switch_rescue",
                    type = CoachingActionType.SWITCH_PRESET,
                    title = "Switch to Low-Will Rescue",
                    subtitle = "45m gentle waves, 2m doorways first, higher burnout reserve.",
                    ctaLabel = "Use Rescue",
                    targetPresetId = FlowPresetEntity.BUILT_IN_LOW_WILL_RESCUE,
                    priority = 82
                )
            }
        }

        // 3. Deterministic mapping of existing 4-key weeklyAiAuditJson prescriptions
        val auditJson = prefs.weeklyAiAuditJson.trim()
        if (auditJson.startsWith("{")) {
            runCatching {
                val obj = JSONObject(auditJson)
                val combinedText = buildString {
                    append(obj.optString("primaryAvoidancePattern", "")).append(' ')
                    append(obj.optString("biologicalCircadianMismatch", "")).append(' ')
                    append(obj.optString("neuropsychologicalTrigger", "")).append(' ')
                    val arr = obj.optJSONArray("tacticalPrescriptions")
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            append(arr.optString(i, "")).append(' ')
                        }
                    }
                }.lowercase()

                if (combinedText.contains("sleep") || combinedText.contains("caffeine") || combinedText.contains("bedtime")) {
                    if (prefs.activePresetId != FlowPresetEntity.BUILT_IN_SLEEP_REPAIR) {
                        actions += CoachingAction(
                            id = "audit_switch_sleep_repair",
                            type = CoachingActionType.SWITCH_PRESET,
                            title = "Audit: Repair sleep rhythm",
                            subtitle = "10h caffeine cutoff + protected evening wind-down.",
                            ctaLabel = "Sleep Repair",
                            targetPresetId = FlowPresetEntity.BUILT_IN_SLEEP_REPAIR,
                            priority = 78
                        )
                    }
                }

                if (combinedText.contains("afternoon") || combinedText.contains("crash") || combinedText.contains("dip") || combinedText.contains("trough")) {
                    val heavyTasks = schedulableTasks.filter {
                        !it.isFrog && (it.energyLevel == EnergyLevel.HIGH || TaskBlockPlan.plannedMinutes(it) >= 45)
                    }
                    if (heavyTasks.isNotEmpty() && nowMinute >= 12 * 60) {
                        actions += CoachingAction(
                            id = "audit_defer_heavy_afternoon",
                            type = CoachingActionType.DEFER_HEAVY_AFTERNOON_TASKS,
                            title = "Audit: Heavy afternoon load",
                            subtitle = "Shift heavy tasks out of your dip to tomorrow's peak.",
                            ctaLabel = "Defer Heavy",
                            priority = 76
                        )
                    }
                }

                if (combinedText.contains("avoid") || combinedText.contains("procrastin") || combinedText.contains("overwhelm") || combinedText.contains("friction")) {
                    val avoidedTarget = topRecommendedTask ?: schedulableTasks.maxByOrNull { it.postponeCount }
                    if (avoidedTarget != null && actions.none { it.type == CoachingActionType.START_TWO_MIN_DOORWAY }) {
                        actions += CoachingAction(
                            id = "audit_two_min_${avoidedTarget.id}",
                            type = CoachingActionType.START_TWO_MIN_DOORWAY,
                            title = "Audit: Beat start friction",
                            subtitle = "Launch a 2m starter on \"${avoidedTarget.title.take(28)}\".",
                            ctaLabel = "2m Start",
                            targetTaskId = avoidedTarget.id,
                            priority = 74
                        )
                    }
                }

                if (combinedText.contains("break") || combinedText.contains("rest") || combinedText.contains("reset") || combinedText.contains("burnout")) {
                    actions += CoachingAction(
                        id = "audit_protected_reset_10m",
                        type = CoachingActionType.ADD_PROTECTED_RESET,
                        title = "Audit: Insert 10m reset",
                        subtitle = "Block a 10m decompression break on today's schedule.",
                        ctaLabel = "+10m Reset",
                        resetMinutes = 10,
                        priority = 70
                    )
                }
            }
        }

        // 4. Afternoon heavy load during dip / low usable energy
        if (snapshot.usableEnergy < 50 && nowMinute >= 13 * 60 && schedulableTasks.any { it.energyLevel == EnergyLevel.HIGH }) {
            if (actions.none { it.type == CoachingActionType.DEFER_HEAVY_AFTERNOON_TASKS }) {
                actions += CoachingAction(
                    id = "energy_defer_heavy_afternoon",
                    type = CoachingActionType.DEFER_HEAVY_AFTERNOON_TASKS,
                    title = "Low energy for heavy work",
                    subtitle = "Defer high-energy tasks to protect your evening recovery.",
                    ctaLabel = "Rebalance",
                    priority = 68
                )
            }
        }

        // 5. Caffeine cutoff advisory & Calculator deep-link fallback
        val cutoffMinute = FlowPresetEngine.computeEffectiveCaffeineCutoffMinute(
            sleepHour = prefs.sleepHour,
            caffeineCutoffHoursBeforeBed = prefs.caffeineCutoffHoursBeforeBed
        )
        val cutoffLabel = BioFlowCalculatorEngine.formatMinute(cutoffMinute)
        val cutoffTitle = if (nowMinute <= cutoffMinute) {
            "Caffeine cutoff $cutoffLabel"
        } else {
            "Past $cutoffLabel caffeine cutoff"
        }
        actions += CoachingAction(
            id = "action_open_calculators",
            type = CoachingActionType.OPEN_CALCULATORS,
            title = cutoffTitle,
            subtitle = "Check sleep debt, capacity budget & hydration pacing.",
            ctaLabel = "Calculators",
            priority = 40
        )

        return actions
            .distinctBy { it.type }
            .sortedByDescending { it.priority }
    }

    fun resolveTopAction(
        prefs: UserPreferences,
        snapshot: CircadianSnapshot,
        burnoutRisk: BurnoutRiskState,
        activeTasks: List<TaskEntity>,
        effectiveMood: WillpowerMood = WillpowerMood.STEADY,
        topRecommendedTask: TaskEntity? = null,
        nowMillis: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault()
    ): CoachingAction = resolveActions(
        prefs = prefs,
        snapshot = snapshot,
        burnoutRisk = burnoutRisk,
        activeTasks = activeTasks,
        effectiveMood = effectiveMood,
        topRecommendedTask = topRecommendedTask,
        nowMillis = nowMillis,
        zoneId = zoneId
    ).first()
}
