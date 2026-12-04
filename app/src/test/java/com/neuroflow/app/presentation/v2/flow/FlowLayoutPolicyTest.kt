package com.neuroflow.app.presentation.v2.flow

import com.neuroflow.app.domain.model.EnergyPhase
import com.neuroflow.app.domain.service.SimulationOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FlowLayoutPolicyTest {

    @Test
    fun `secondary overtime banner is hidden when empty-queue Wind-Down hero card is already visible`() {
        assertFalse(
            FlowLayoutPolicy.shouldShowSecondaryOvertimeBanner(
                isShutdownCompletedForCycle = false,
                currentPhase = EnergyPhase.WIND_DOWN,
                hasActiveTakeoverSlot = false,
                baseOvertimePolicyAllows = true,
                hasTopTask = false
            )
        )
    }

    @Test
    fun `secondary overtime banner is shown during Wind-Down when a task occupies the hero card`() {
        assertTrue(
            FlowLayoutPolicy.shouldShowSecondaryOvertimeBanner(
                isShutdownCompletedForCycle = false,
                currentPhase = EnergyPhase.WIND_DOWN,
                hasActiveTakeoverSlot = false,
                baseOvertimePolicyAllows = true,
                hasTopTask = true
            )
        )
    }

    @Test
    fun `overtime assistant policy triggers on wind-down phase and stays visible when overtime is active`() {
        assertTrue(
            com.neuroflow.app.domain.assistant.OvertimeAssistantPolicy.shouldShowAssistantCard(
                isEveningShutdownTime = false,
                dailyTargetReached = false,
                isOvertimeActive = false,
                eveningShutdownDismissed = false,
                isWindDownPhase = true
            )
        )
        assertTrue(
            com.neuroflow.app.domain.assistant.OvertimeAssistantPolicy.shouldShowAssistantCard(
                isEveningShutdownTime = false,
                dailyTargetReached = false,
                isOvertimeActive = true,
                eveningShutdownDismissed = true,
                isWindDownPhase = false
            )
        )
    }

    @Test
    fun `secondary overtime banner is shown when takeover slot replaces hero card or phase is not Wind-Down`() {
        assertTrue(
            FlowLayoutPolicy.shouldShowSecondaryOvertimeBanner(
                isShutdownCompletedForCycle = false,
                currentPhase = EnergyPhase.WIND_DOWN,
                hasActiveTakeoverSlot = true,
                baseOvertimePolicyAllows = true,
                hasTopTask = false
            )
        )
        assertTrue(
            FlowLayoutPolicy.shouldShowSecondaryOvertimeBanner(
                isShutdownCompletedForCycle = false,
                currentPhase = EnergyPhase.DIP,
                hasActiveTakeoverSlot = false,
                baseOvertimePolicyAllows = true,
                hasTopTask = true
            )
        )
        assertFalse(
            FlowLayoutPolicy.shouldShowSecondaryOvertimeBanner(
                isShutdownCompletedForCycle = true,
                currentPhase = EnergyPhase.DIP,
                hasActiveTakeoverSlot = false,
                baseOvertimePolicyAllows = true,
                hasTopTask = true
            )
        )
        assertFalse(
            FlowLayoutPolicy.shouldShowSecondaryOvertimeBanner(
                isShutdownCompletedForCycle = false,
                currentPhase = EnergyPhase.DIP,
                hasActiveTakeoverSlot = false,
                baseOvertimePolicyAllows = false,
                hasTopTask = true
            )
        )
    }

    @Test
    fun `energy hub highlight badge prioritizes active simulation then boost then recommendations then caffeine`() {
        val activeSim = SimulationState(
            isActive = true,
            outcome = SimulationOutcome(
                simulatedTimeline = emptyList(),
                netEnergyDeltaPercent = 12,
                netFocusMinutesSaved = 15,
                sleepPressureDeltaPercent = -4,
                summaryInsight = "Walk"
            )
        )
        assertEquals(
            "Sim +12%",
            FlowLayoutPolicy.resolveEnergyHubHighlightBadge(
                boostPoints = 8,
                boosterRecommendationsCount = 3,
                activePlasmaMg = 85.0,
                simulationState = activeSim
            )
        )

        val inactiveSim = SimulationState(isActive = false)
        assertEquals(
            "+8%",
            FlowLayoutPolicy.resolveEnergyHubHighlightBadge(
                boostPoints = 8,
                boosterRecommendationsCount = 3,
                activePlasmaMg = 85.0,
                simulationState = inactiveSim
            )
        )
        assertEquals(
            "3 Boost",
            FlowLayoutPolicy.resolveEnergyHubHighlightBadge(
                boostPoints = 0,
                boosterRecommendationsCount = 3,
                activePlasmaMg = 85.0,
                simulationState = inactiveSim
            )
        )
        assertEquals(
            "85mg",
            FlowLayoutPolicy.resolveEnergyHubHighlightBadge(
                boostPoints = 0,
                boosterRecommendationsCount = 0,
                activePlasmaMg = 85.4,
                simulationState = inactiveSim
            )
        )
        assertNull(
            FlowLayoutPolicy.resolveEnergyHubHighlightBadge(
                boostPoints = 0,
                boosterRecommendationsCount = 0,
                activePlasmaMg = 4.0,
                simulationState = inactiveSim
            )
        )
    }
}
