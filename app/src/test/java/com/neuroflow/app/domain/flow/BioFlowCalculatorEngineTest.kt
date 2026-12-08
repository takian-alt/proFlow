package com.neuroflow.app.domain.flow

import com.neuroflow.app.data.local.UserPreferences
import com.neuroflow.app.data.local.entity.FlowPresetEntity
import com.neuroflow.app.data.local.entity.SleepLogEntity
import com.neuroflow.app.data.local.entity.TaskEntity
import com.neuroflow.app.domain.assistant.BurnoutRiskLevel
import com.neuroflow.app.domain.assistant.BurnoutRiskState
import com.neuroflow.app.domain.model.EnergyLevel
import com.neuroflow.app.domain.model.Priority
import com.neuroflow.app.domain.service.CircadianSnapshot
import com.neuroflow.app.domain.service.EnergyPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class BioFlowCalculatorEngineTest {

    private val zone: ZoneId = ZoneId.of("UTC")
    private val today = LocalDate.of(2026, 12, 8)
    private val nowMillis = today.atTime(LocalTime.of(13, 0)).atZone(zone).toInstant().toEpochMilli()
    private val dayStartMillis = today.atStartOfDay(zone).toInstant().toEpochMilli()

    @Test
    fun `resolveTargetSleepMinutes reconciles default 7am-11pm to 480 minutes and falls back to 480 on out-of-range`() {
        assertEquals(480, BioFlowCalculatorEngine.resolveTargetSleepMinutes(wakeUpHour = 7, sleepHour = 23))
        assertEquals(420, BioFlowCalculatorEngine.resolveTargetSleepMinutes(wakeUpHour = 6, sleepHour = 23))
        assertEquals(480, BioFlowCalculatorEngine.resolveTargetSleepMinutes(wakeUpHour = 10, sleepHour = 10))
    }

    @Test
    fun `capacity budget detects overflow and recommends lower-priority non-frog tasks to shed`() {
        val preset = FlowPresetEntity.builtInSeedPresets()
            .first { it.id == FlowPresetEntity.BUILT_IN_BALANCED_HEALTH }
        val prefs = UserPreferences(dailyDeepWorkTargetMinutes = 180, workDayEnd = 17)
        val snapshot = CircadianSnapshot(
            timestampMillis = nowMillis,
            usableEnergy = 55,
            homeostaticPressureS = 0.5,
            circadianAlertnessC = 0.55,
            focusDepletionPenalty = 0.05,
            phase = EnergyPhase.DIP
        )
        val frog = TaskEntity(
            id = "frog-1",
            title = "Critical Architecture",
            estimatedDurationMinutes = 90,
            isFrog = true,
            priority = Priority.HIGH,
            energyLevel = EnergyLevel.HIGH,
            scheduledDate = dayStartMillis
        )
        val extraHeavy = TaskEntity(
            id = "extra-1",
            title = "Heavy Backlog Cleanup",
            estimatedDurationMinutes = 120,
            isFrog = false,
            priority = Priority.LOW,
            energyLevel = EnergyLevel.HIGH,
            scheduledDate = dayStartMillis
        )

        val budget = BioFlowCalculatorEngine.computeCapacityAndBurnoutBudget(
            activeTasks = listOf(frog, extraHeavy),
            prefs = prefs,
            preset = preset,
            snapshot = snapshot,
            burnoutRisk = BurnoutRiskState(riskLevel = BurnoutRiskLevel.APPROACHING, riskScore = 62f),
            calibrationRatio = 1.15f,
            nowMillis = nowMillis,
            zoneId = zone
        )

        assertTrue("Overflow minutes must be positive for heavy overloaded afternoon", budget.overflowMinutes > 0)
        assertTrue("Non-frog low priority heavy task should be first overflow candidate", budget.overflowTaskIds.firstOrNull() == "extra-1")
    }

    @Test
    fun `what-if intervention never logs real stimulant intake`() {
        val result = BioFlowCalculatorEngine.computeWhatIfIntervention(
            includePowerNap20m = true,
            includeSunlightWalk = true,
            includeCaffeinePreview = true,
            bedtimeEarlierMinutes = 30,
            sleepHour = 23,
            caffeineCutoffHoursBeforeBed = 9,
            nowMinuteOfDay = 15 * 60
        )

        assertFalse("Hypothetical caffeine simulation must NEVER log real stimulant", result.logsRealStimulant)
        assertTrue(result.projectedEnergyDeltaPoints > 0)
        assertTrue(result.schedulesProtectedNap)
        assertTrue(result.schedulesProtectedWalk)
        assertTrue(result.updatesBedtimeTarget)
        assertTrue(result.projectedBedtimeRiskNote.contains("preview only", ignoreCase = true))
    }

    @Test
    fun `sleep debt and hydration cup-mL math compute accurately`() {
        val prefs = UserPreferences(
            wakeUpHour = 7,
            sleepHour = 23,
            caffeineCutoffHoursBeforeBed = 9,
            hydrationTargetCount = 10,
            todayHydrationCount = 4,
            todayHydrationEpochDay = today.toEpochDay()
        )
        val recentSleep = SleepLogEntity(
            id = "sleep-1",
            startAt = nowMillis - 12 * 3_600_000L,
            endAt = nowMillis - 6 * 3_600_000L,
            durationMinutes = 360, // 6h vs 8h target = 120m deficit
            source = "MANUAL"
        )

        val sleepResult = BioFlowCalculatorEngine.computeSleepDebtAndCutoff(
            prefs = prefs,
            sleepLogs = listOf(recentSleep),
            nowMillis = nowMillis
        )
        assertEquals(480, sleepResult.targetSleepMinutes)
        assertEquals(120, sleepResult.lastNightDeficitMinutes)
        assertFalse(sleepResult.isEstimated)

        val preset = FlowPresetEntity.builtInSeedPresets()
            .first { it.id == FlowPresetEntity.BUILT_IN_BALANCED_HEALTH }
        val hydration = BioFlowCalculatorEngine.computeHydrationAndRestPace(
            prefs = prefs,
            preset = preset,
            continuousFocusMinutes = 25,
            nowMillis = nowMillis,
            zoneId = zone
        )
        assertEquals(4, hydration.cupsLoggedToday)
        assertEquals(1000, hydration.loggedMl)
        assertEquals(10, hydration.targetCupsToday)
        assertEquals(2500, hydration.targetMl)
        assertEquals(35, hydration.minutesUntilNextReset)
    }
}
