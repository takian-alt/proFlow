package com.neuroflow.app.presentation.v2.assistant

import com.neuroflow.app.data.local.UserPreferences
import com.neuroflow.app.data.local.UserPreferencesDataStore
import com.neuroflow.app.domain.assistant.CheckInConfigEntry
import com.neuroflow.app.domain.assistant.CheckInDailyRecord
import com.neuroflow.app.domain.assistant.CheckInDailyStatus
import com.neuroflow.app.domain.assistant.CheckInLogType
import com.neuroflow.app.domain.assistant.MissedCheckInItem
import com.neuroflow.app.domain.assistant.SmartAssistantCodecs
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

@OptIn(ExperimentalCoroutinesApi::class)
class SmartAssistantViewModelCatchUpTest : StringSpec({

    val testDispatcher = StandardTestDispatcher()

    beforeTest {
        Dispatchers.setMain(testDispatcher)
    }

    afterTest {
        Dispatchers.resetMain()
    }

    "dismissCheckInTemporarily always snoozes instead of silently marking SKIPPED" {
        val epochDay = SmartAssistantCodecs.currentEpochDay(System.currentTimeMillis())
        val existingState = SmartAssistantCodecs.encodeDailyCheckInState(
            epochDay,
            mapOf(
                CheckInLogType.BREAKFAST to CheckInDailyRecord(
                    type = CheckInLogType.BREAKFAST,
                    status = CheckInDailyStatus.PENDING,
                    retryCount = 5 // even after multiple retries, closing should not silently skip
                )
            )
        )
        val prefsDataStore = mockk<UserPreferencesDataStore>(relaxed = true)
        every { prefsDataStore.preferencesFlow } returns flowOf(
            UserPreferences(
                checkInsMasterEnabled = true,
                dailyCheckInStateJson = existingState,
                checkInConfigJson = SmartAssistantCodecs.encodeCheckInConfigs(
                    listOf(CheckInConfigEntry(CheckInLogType.BREAKFAST, enabled = true))
                )
            )
        )

        val viewModel = SmartAssistantViewModel(preferencesDataStore = prefsDataStore)
        val recordSlot = slot<CheckInDailyRecord>()

        runTest(testDispatcher) {
            viewModel.dismissCheckInTemporarily(CheckInLogType.BREAKFAST)
            advanceUntilIdle()

            coVerify(exactly = 1) {
                prefsDataStore.updateDailyCheckInRecord(
                    epochDay = any(),
                    record = capture(recordSlot),
                    promptHandledAtMillis = any()
                )
            }
            recordSlot.captured.type shouldBe CheckInLogType.BREAKFAST
            recordSlot.captured.status shouldBe CheckInDailyStatus.SNOOZED
            recordSlot.captured.retryCount shouldBe 6
        }
    }

    "snoozeMissedCatchUp and skipAllMissedCatchUp update all missed types atomically" {
        val prefsDataStore = mockk<UserPreferencesDataStore>(relaxed = true)
        every { prefsDataStore.preferencesFlow } returns flowOf(UserPreferences())
        val viewModel = SmartAssistantViewModel(preferencesDataStore = prefsDataStore)
        val capturedLists = mutableListOf<List<CheckInDailyRecord>>()

        runTest(testDispatcher) {
            val missed = listOf(CheckInLogType.BREAKFAST, CheckInLogType.CAFFEINE)
            viewModel.snoozeMissedCatchUp(missed, minutes = 45)
            advanceUntilIdle()

            viewModel.skipAllMissedCatchUp(missed)
            advanceUntilIdle()

            coVerify(exactly = 2) {
                prefsDataStore.updateDailyCheckInRecords(
                    epochDay = any(),
                    records = capture(capturedLists),
                    promptHandledAtMillis = any()
                )
            }
            capturedLists[0].map { it.type } shouldBe missed
            capturedLists[0].all { it.status == CheckInDailyStatus.SNOOZED } shouldBe true

            capturedLists[1].map { it.type } shouldBe missed
            capturedLists[1].all { it.status == CheckInDailyStatus.SKIPPED } shouldBe true
        }
    }

    "logMissedCheckInAtDefault logs caffeine at scheduled window time" {
        val prefsDataStore = mockk<UserPreferencesDataStore>(relaxed = true)
        every { prefsDataStore.preferencesFlow } returns flowOf(UserPreferences())
        val viewModel = SmartAssistantViewModel(preferencesDataStore = prefsDataStore)

        runTest(testDispatcher) {
            viewModel.logMissedCheckInAtDefault(
                MissedCheckInItem(
                    type = CheckInLogType.CAFFEINE,
                    effectiveStartMinute = 10 * 60,
                    effectiveEndMinute = 13 * 60 + 30,
                    scheduledTimeLabel = "~10:00 AM"
                )
            )
            advanceUntilIdle()

            coVerify(exactly = 1) {
                prefsDataStore.recordStimulantDose(
                    type = com.neuroflow.app.domain.service.StimulantType.CAFFEINE,
                    doseMg = any(),
                    timestampMillis = any()
                )
            }
            coVerify(exactly = 1) {
                prefsDataStore.updateDailyCheckInRecord(
                    epochDay = any(),
                    record = match {
                        it.type == CheckInLogType.CAFFEINE && it.status == CheckInDailyStatus.LOGGED
                    },
                    promptHandledAtMillis = any()
                )
            }
        }
    }
})
