package com.neuroflow.app.domain.service

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class GeminiAiOnlineServiceTest {

    private lateinit var service: DefaultGeminiAiOnlineService

    @Before
    fun setup() {
        service = DefaultGeminiAiOnlineService()
    }

    @Test
    fun testModelIdIsGeminiFlashLatest() {
        assertEquals("gemini-flash-latest", DefaultGeminiAiOnlineService.MODEL_ID)
        assertTrue(
            "Endpoint must target gemini-flash-latest model",
            DefaultGeminiAiOnlineService.ENDPOINT_BASE.contains("gemini-flash-latest")
        )
    }

    @Test
    fun testLocalFallbackWhenApiKeyIsBlankOrAiDisabled() = runBlocking {
        // When AI is disabled, local fallback must return valid, non-null, robust results
        val enrichment = service.enrichTaskWithAi(
            title = "Refactor Database Schema",
            durationMinutes = 60,
            energyDemand = EnergyDemand.HIGH,
            currentHour = 10,
            isFrog = true,
            apiKey = "",
            useAi = false
        )
        assertNotNull(enrichment)
        assertTrue("Micro-steps must not be empty", enrichment.microSteps.isNotEmpty())
        assertEquals(10, enrichment.suggestedSlotStartHour) // High demand / Frog placed in morning peak
        assertEquals(EnergyDemand.HIGH, enrichment.recommendedEnergyDemand)

        // Task decomposition fallback
        val steps = service.decomposeTask(
            title = "Write quarterly performance report",
            durationMinutes = 45,
            apiKey = null,
            useAi = true // No key provided
        )
        assertTrue("Decomposition fallback must yield steps", steps.size >= 3)
        assertTrue("First step must have low initiation friction (<= 10m)", steps.first().estimatedMinutes <= 10)
    }

    @Test
    fun testDailyBlueprintCoachingRespectsUseAiFalseGate() = runBlocking {
        val result = service.generateDailyBlueprintCoaching(
            tasks = listOf(
                com.neuroflow.app.data.local.entity.TaskEntity(
                    id = "t-blue",
                    title = "Deep Architecture",
                    estimatedDurationMinutes = 60
                )
            ),
            plannedMinutes = 180,
            capacityMinutes = 240,
            peakStartHour = 9,
            peakEndHour = 12,
            apiKey = "fake-key-should-not-hit-network",
            userDirective = "",
            useAi = false
        )
        assertNotNull(result)
        assertTrue("Local blueprint coaching headline must not be blank", result.headline.isNotBlank())
        assertTrue("Local blueprint coaching body must not be blank", result.strategyBody.isNotBlank())
    }

    @Test
    fun testRemedyRejectedSlotRespectsUseAiFalseGate() = runBlocking {
        val window = TimeSlotWindow(1700000000000L, 1700003600000L)
        val result = service.remedyRejectedSlot(
            task = com.neuroflow.app.data.local.entity.TaskEntity(
                id = "t-remedy",
                title = "System Design",
                estimatedDurationMinutes = 60
            ),
            rejectedStartHour = 14,
            reasonTag = "TOO_LOW_ENERGY",
            availableWindows = listOf(window),
            apiKey = "fake-key-should-not-hit-network",
            userDirective = "",
            useAi = false
        )
        assertNotNull(result)
        assertEquals(window.startMillis, result.recommendedStartMillis)
        assertTrue(result.reasoning.isNotBlank())
    }

    @Test
    fun testEnhanceGoalBreakdownLocalFallbackWhenDisabledOrNoKey() = runBlocking {
        val milestones = service.enhanceGoalBreakdown(
            goalTitle = "Launch Android App",
            goalDescription = "Ship MVP to Play Store",
            userDirective = "",
            apiKey = "",
            useAi = false
        )
        assertNotNull(milestones)
        assertTrue("Local goal breakdown must return starter milestones", milestones.isNotEmpty())
        assertTrue("Local goal breakdown milestones must contain subtasks", milestones.any { it.subtasks.isNotEmpty() })
    }

    @Test
    fun testWeeklyAvoidanceAuditAndDirectiveFallback() = runBlocking {
        val result = service.conductWeeklyAuditAndDirective(
            weeklyTelemetryJson = "{}",
            recentlyDeletedTasksJson = "[]",
            chronicallyPostponedTasksJson = "[]",
            apiKey = "",
            useAi = false
        )
        assertNotNull(result)
        assertTrue("Directive must not be empty", result.newSystemDirective.isNotBlank())
        assertTrue("Directive must mention Adaptive System Directive", result.newSystemDirective.contains("Adaptive System Directive"))
        assertTrue("Audit JSON must contain primaryAvoidancePattern", result.avoidanceAuditJson.contains("primaryAvoidancePattern"))
    }

    @Test
    fun testWeeklyAuditFallbackUsesConcretePostponedTaskAndPlainLanguage() = runBlocking {
        val result = service.conductWeeklyAuditAndDirective(
            weeklyTelemetryJson = """{"completionRatePercent":60,"focusHours7d":4.5,"circadianPeakStart":9,"circadianPeakEnd":12}""",
            recentlyDeletedTasksJson = "[]",
            chronicallyPostponedTasksJson = """[{"title":"Write thesis draft","estimatedMinutes":90,"category":"DEEP_WORK","postponeCount":4}]""",
            apiKey = "",
            useAi = false
        )
        assertTrue("Audit should mention the postponed task", result.avoidanceAuditJson.contains("Write thesis draft"))
        assertTrue("Audit should avoid clinical jargon", !result.avoidanceAuditJson.contains("basal ganglia", ignoreCase = true))
    }

    @Test
    fun testSynthesizeQuickNoteFallback() = runBlocking {
        val synthesis = service.synthesizeQuickNote(
            rawContent = "Buy milk and groceries\nMake sure to get almond milk",
            apiKey = "",
            useAi = false
        )
        assertEquals("Buy milk and groceries", synthesis.extractedTaskTitle)
        assertEquals("GENERAL", synthesis.suggestedCategory)
        assertTrue("Tags must contain quick-note", synthesis.tags.contains("quick-note"))
    }

    @Test
    fun testCandidateModelsContainsLatestAndFallback() {
        val models = DefaultGeminiAiOnlineService.CANDIDATE_MODELS
        assertTrue("Primary must be gemini-flash-latest", models.contains("gemini-flash-latest"))
        assertTrue("Must have flash-lite fallback", models.contains("gemini-flash-lite-latest"))
        assertTrue("Must have 2.5-flash fallback", models.contains("gemini-2.5-flash"))
        assertTrue("Must have 2.0-flash fallback", models.contains("gemini-2.0-flash"))
    }

    @Test
    fun testTestConnectionBlankKeyFailsFast() = runBlocking {
        val result = service.testConnection("")
        assertTrue("Blank key must fail", result.isFailure)
    }
}
