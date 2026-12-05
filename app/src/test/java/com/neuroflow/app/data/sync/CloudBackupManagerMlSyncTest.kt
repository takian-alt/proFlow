package com.neuroflow.app.data.sync

import com.neuroflow.app.data.local.Converters
import com.neuroflow.app.data.local.UserPreferences
import com.neuroflow.app.domain.model.TaskTimeWindow
import com.neuroflow.app.domain.model.TaskWorkContext
import org.junit.Assert.assertEquals
import org.junit.Test

class CloudBackupManagerMlSyncTest {

    @Test
    fun `UserPreferences backup map round-trips Next Up ML mood and scheduling preferences`() {
        val original = UserPreferences(
            nextUpMlStateJson = """{"w":[0.12,-0.45],"n":9,"pos":6,"skp":3}""",
            dailyWillpowerMoodJson = """{"mood":"LOW_WILL","day":20558,"ts":1776240000000}""",
            schedulingRejectionsJson = """{"DEEP_WORK|HIGH":2}""",
            boosterAffinityJson = """{"CAFFEINE":3}""",
            activeWorkContextPreset = "AT_DESK"
        )

        val backupMap = original.toBackupMap()
        assertEquals(original.nextUpMlStateJson, backupMap["nextUpMlStateJson"])
        assertEquals(original.dailyWillpowerMoodJson, backupMap["dailyWillpowerMoodJson"])
        assertEquals(original.schedulingRejectionsJson, backupMap["schedulingRejectionsJson"])
        assertEquals(original.boosterAffinityJson, backupMap["boosterAffinityJson"])
        assertEquals(original.activeWorkContextPreset, backupMap["activeWorkContextPreset"])

        val restored = UserPreferences().fromBackupMap(backupMap)
        assertEquals(original.nextUpMlStateJson, restored.nextUpMlStateJson)
        assertEquals(original.dailyWillpowerMoodJson, restored.dailyWillpowerMoodJson)
        assertEquals(original.schedulingRejectionsJson, restored.schedulingRejectionsJson)
        assertEquals(original.boosterAffinityJson, restored.boosterAffinityJson)
        assertEquals(original.activeWorkContextPreset, restored.activeWorkContextPreset)
    }

    @Test
    fun `fromBackupMap gracefully preserves defaults when legacy backup lacks ML keys`() {
        val baseline = UserPreferences(
            nextUpMlStateJson = """{"n":2}""",
            dailyWillpowerMoodJson = """{"mood":"SHARP","day":20558}"""
        )
        val legacyMap = mapOf(
            "wakeUpHour" to "8",
            "sleepHour" to "23"
        )

        val merged = baseline.fromBackupMap(legacyMap)
        assertEquals(8, merged.wakeUpHour)
        assertEquals(23, merged.sleepHour)
        assertEquals(baseline.nextUpMlStateJson, merged.nextUpMlStateJson)
        assertEquals(baseline.dailyWillpowerMoodJson, merged.dailyWillpowerMoodJson)
        assertEquals("ANYWHERE", merged.activeWorkContextPreset)
    }

    @Test
    fun `TaskTimeWindow Room converters round-trip every enum value`() {
        val converters = Converters()
        TaskTimeWindow.entries.forEach { window ->
            val raw = converters.fromTaskTimeWindow(window)
            assertEquals(window, converters.toTaskTimeWindow(raw))
        }
        assertEquals(TaskTimeWindow.ANYTIME, converters.toTaskTimeWindow("UNKNOWN_LEGACY"))
    }

    @Test
    fun `TaskWorkContext Room converters round-trip every enum value`() {
        val converters = Converters()
        TaskWorkContext.entries.forEach { ctx ->
            val raw = converters.fromTaskWorkContext(ctx)
            assertEquals(ctx, converters.toTaskWorkContext(raw))
        }
        assertEquals(TaskWorkContext.AUTO, converters.toTaskWorkContext("UNKNOWN_LEGACY"))
    }
}
