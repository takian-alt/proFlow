package com.neuroflow.app.domain.flow

import com.neuroflow.app.data.local.UserPreferences
import com.neuroflow.app.data.local.entity.FlowPresetEntity
import com.neuroflow.app.data.local.entity.TaskEntity
import com.neuroflow.app.domain.assistant.BurnoutRiskLevel
import com.neuroflow.app.domain.assistant.BurnoutRiskState
import com.neuroflow.app.domain.ml.WillpowerMood
import com.neuroflow.app.domain.model.EnergyLevel
import com.neuroflow.app.domain.service.CircadianSnapshot
import com.neuroflow.app.domain.service.EnergyPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class CoachingActionResolverTest {

    private val zone: ZoneId = ZoneId.of("UTC")
    private val afternoonMillis = LocalDate.of(2026, 12, 8)
        .atTime(LocalTime.of(14, 30))
        .atZone(zone)
        .toInstant()
        .toEpochMilli()

    private fun dipSnapshot() = CircadianSnapshot(
        timestampMillis = afternoonMillis,
        usableEnergy = 42,
        homeostaticPressureS = 0.62,
        circadianAlertnessC = 0.44,
        focusDepletionPenalty = 0.08,
        phase = EnergyPhase.DIP
    )

    @Test
    fun `maps existing 4-key weeklyAiAuditJson deterministically to verified task and preset actions`() {
        val realTask = TaskEntity(
            id = "task-thesis",
            title = "Write thesis chapter",
            estimatedDurationMinutes = 90,
            energyLevel = EnergyLevel.HIGH,
            postponeCount = 3
        )
        val auditJson = """
            {
              "primaryAvoidancePattern": "Procrastinating heavy afternoon writing due to start friction",
              "biologicalCircadianMismatch": "Late caffeine hurting sleep recovery",
              "neuropsychologicalTrigger": "Afternoon crash and overwhelm",
              "tacticalPrescriptions": ["Take a 10m reset break", "Shift heavy afternoon work"]
            }
        """.trimIndent()
        val prefs = UserPreferences(
            activePresetId = FlowPresetEntity.BUILT_IN_BALANCED_HEALTH,
            weeklyAiAuditJson = auditJson
        )

        val actions = CoachingActionResolver.resolveActions(
            prefs = prefs,
            snapshot = dipSnapshot(),
            burnoutRisk = BurnoutRiskState(riskLevel = BurnoutRiskLevel.APPROACHING, riskScore = 68f),
            activeTasks = listOf(realTask),
            effectiveMood = WillpowerMood.LOW_WILL,
            topRecommendedTask = realTask,
            nowMillis = afternoonMillis,
            zoneId = zone
        )

        assertTrue(actions.isNotEmpty())
        assertEquals(CoachingActionType.APPLY_BURNOUT_SHIELD, actions.first().type)

        val doorwayAction = actions.firstOrNull { it.type == CoachingActionType.START_TWO_MIN_DOORWAY }
        assertEquals("task-thesis", doorwayAction?.targetTaskId)

        val validTaskIds = setOf(realTask.id)
        actions.forEach { action ->
            if (action.targetTaskId != null) {
                assertTrue(
                    "CoachingAction targetTaskId must belong to verified activeTasks",
                    action.targetTaskId in validTaskIds
                )
            }
        }
        assertTrue(actions.any { it.type == CoachingActionType.DEFER_HEAVY_AFTERNOON_TASKS })
        assertTrue(actions.any { it.type == CoachingActionType.ADD_PROTECTED_RESET })
        assertTrue(actions.any { it.type == CoachingActionType.OPEN_CALCULATORS })
    }

    @Test
    fun `resolveTopAction always provides calculator fallback when telemetry is calm and no audit exists`() {
        val calmSnapshot = dipSnapshot().copy(usableEnergy = 85, phase = EnergyPhase.PEAK)
        val top = CoachingActionResolver.resolveTopAction(
            prefs = UserPreferences(weeklyAiAuditJson = ""),
            snapshot = calmSnapshot,
            burnoutRisk = BurnoutRiskState(riskLevel = BurnoutRiskLevel.CALM, riskScore = 15f),
            activeTasks = emptyList(),
            effectiveMood = WillpowerMood.STEADY,
            nowMillis = afternoonMillis,
            zoneId = zone
        )

        assertEquals(CoachingActionType.OPEN_CALCULATORS, top.type)
    }
}
