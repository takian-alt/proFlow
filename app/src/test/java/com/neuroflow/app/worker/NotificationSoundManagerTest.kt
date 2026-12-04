package com.neuroflow.app.worker

import com.neuroflow.app.data.local.UserPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationSoundManagerTest {

    @Test
    fun `default preferences resolve expected loud chime profiles and strong vibration`() {
        val prefs = UserPreferences()

        assertEquals(
            NotificationSoundProfile.URGENT_BEACON,
            NotificationSoundManager.resolveProfileForCategory(prefs, NotificationCategory.DEADLINES)
        )
        assertEquals(
            NotificationSoundProfile.FOCUS_GONG,
            NotificationSoundManager.resolveProfileForCategory(prefs, NotificationCategory.FOCUS)
        )
        assertEquals(
            NotificationSoundProfile.BRIGHT_HORIZON,
            NotificationSoundManager.resolveProfileForCategory(prefs, NotificationCategory.CHECK_INS)
        )
        assertEquals(
            NotificationVibrationMode.STRONG,
            NotificationSoundManager.resolveVibrationMode(prefs)
        )
        assertTrue(prefs.notificationHeadsUpEnabled)
    }

    @Test
    fun `channel IDs change deterministically across sound profile, vibration, and heads-up toggles`() {
        val base = UserPreferences()
        val baseDeadlineId = NotificationSoundManager.activeChannelId(base, NotificationCategory.DEADLINES)
        assertTrue(baseDeadlineId.startsWith(NotificationSoundManager.CHANNEL_PREFIX))
        assertEquals("nf_v2_deadlines_urgent_beacon_strong_hu", baseDeadlineId)

        val changedSoundId = NotificationSoundManager.activeChannelId(
            base.copy(deadlinesSoundProfile = NotificationSoundProfile.CRYSTAL_BELL.key),
            NotificationCategory.DEADLINES
        )
        val changedVibId = NotificationSoundManager.activeChannelId(
            base.copy(notificationVibrationMode = NotificationVibrationMode.TRIPLE.key),
            NotificationCategory.DEADLINES
        )
        val changedHeadsUpId = NotificationSoundManager.activeChannelId(
            base.copy(notificationHeadsUpEnabled = false),
            NotificationCategory.DEADLINES
        )

        assertNotEquals(baseDeadlineId, changedSoundId)
        assertNotEquals(baseDeadlineId, changedVibId)
        assertNotEquals(baseDeadlineId, changedHeadsUpId)
        assertEquals("nf_v2_deadlines_crystal_bell_strong_hu", changedSoundId)
        assertEquals("nf_v2_deadlines_urgent_beacon_triple_hu", changedVibId)
        assertEquals("nf_v2_deadlines_urgent_beacon_strong_std", changedHeadsUpId)
    }

    @Test
    fun `unknown or blank preference keys fall back safely to category defaults`() {
        val corrupted = UserPreferences(
            deadlinesSoundProfile = "DOES_NOT_EXIST",
            focusSoundProfile = "",
            checkInsSoundProfile = "   ",
            notificationVibrationMode = "MEGA_SHAKE"
        )

        assertEquals(
            NotificationSoundManager.DEFAULT_DEADLINES_PROFILE,
            NotificationSoundManager.resolveProfileForCategory(corrupted, NotificationCategory.DEADLINES)
        )
        assertEquals(
            NotificationSoundManager.DEFAULT_FOCUS_PROFILE,
            NotificationSoundManager.resolveProfileForCategory(corrupted, NotificationCategory.FOCUS)
        )
        assertEquals(
            NotificationSoundManager.DEFAULT_CHECK_INS_PROFILE,
            NotificationSoundManager.resolveProfileForCategory(corrupted, NotificationCategory.CHECK_INS)
        )
        assertEquals(
            NotificationVibrationMode.STRONG,
            NotificationSoundManager.resolveVibrationMode(corrupted)
        )
    }

    @Test
    fun `all custom chime profiles carry raw resources and vibration patterns are distinct`() {
        val customProfiles = NotificationSoundProfile.entries.filter { it != NotificationSoundProfile.SYSTEM_DEFAULT }
        assertEquals(5, customProfiles.size)
        customProfiles.forEach { profile ->
            assertNotNull("${profile.key} should map to a bundled raw audio resource", profile.rawResId)
        }
        assertNull(NotificationSoundProfile.SYSTEM_DEFAULT.rawResId)

        assertEquals(2, NotificationVibrationMode.STANDARD.pattern.size)
        assertEquals(4, NotificationVibrationMode.STRONG.pattern.size)
        assertEquals(6, NotificationVibrationMode.TRIPLE.pattern.size)
    }

    @Test
    fun `activeChannelIds produces three unique channels across categories`() {
        val prefs = UserPreferences(
            deadlinesSoundProfile = NotificationSoundProfile.CRISP_PULSE.key,
            focusSoundProfile = NotificationSoundProfile.CRISP_PULSE.key,
            checkInsSoundProfile = NotificationSoundProfile.CRISP_PULSE.key
        )
        val ids = NotificationSoundManager.activeChannelIds(prefs)
        assertEquals(3, ids.size)
    }
}
