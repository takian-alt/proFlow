package com.neuroflow.app.data.repository

import com.neuroflow.app.data.local.UserPreferences
import com.neuroflow.app.data.local.UserPreferencesDataStore
import com.neuroflow.app.data.local.dao.AppCategoryRuleDao
import com.neuroflow.app.data.local.dao.DailyAppUsageSnapshotDao
import com.neuroflow.app.data.local.dao.TimeActivityLogDao
import com.neuroflow.app.data.local.entity.AppCategoryRuleEntity
import com.neuroflow.app.domain.service.BehavioralSupportService
import com.neuroflow.app.domain.timeusage.TimeBucket
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.clearMocks
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.flow.flowOf

class TimeActivityLogRepositoryTest : StringSpec({

    val activityLogDao = mockk<TimeActivityLogDao>(relaxed = true)
    val snapshotDao = mockk<DailyAppUsageSnapshotDao>(relaxed = true)
    val appRuleDao = mockk<AppCategoryRuleDao>(relaxed = true)
    val preferencesDataStore = mockk<UserPreferencesDataStore>(relaxed = true)

    val repository = TimeActivityLogRepository(
        activityLogDao = activityLogDao,
        snapshotDao = snapshotDao,
        appRuleDao = appRuleDao,
        preferencesDataStore = preferencesDataStore
    )

    beforeTest {
        clearMocks(activityLogDao, snapshotDao, appRuleDao, preferencesDataStore)
    }

    "classifyApp saves rule, updates snapshots, and syncs distractingPackages" {
        val ruleSlot = slot<AppCategoryRuleEntity>()

        repository.classifyApp(
            packageName = "com.instagram.android",
            appLabel = "Instagram",
            bucketCode = TimeBucket.DEEP_FOCUS.code
        )

        coVerify(exactly = 1) { appRuleDao.upsert(capture(ruleSlot)) }
        ruleSlot.captured.packageName shouldBe "com.instagram.android"
        ruleSlot.captured.appLabel shouldBe "Instagram"
        ruleSlot.captured.bucket shouldBe TimeBucket.DEEP_FOCUS.code

        coVerify(exactly = 1) {
            snapshotDao.updateBucketForPackage("com.instagram.android", TimeBucket.DEEP_FOCUS.code)
        }
        coVerify(exactly = 1) {
            preferencesDataStore.updateDistractingPackage("com.instagram.android", isDistracting = false)
        }
    }

    "removeAppRule restores default distracting package to WASTED_LEAK and distractingPackages" {
        val pkg = BehavioralSupportService.DEFAULT_DISTRACTING_PACKAGES.first()

        repository.removeAppRule(pkg)

        coVerify(exactly = 1) { appRuleDao.deleteByPackage(pkg) }
        coVerify(exactly = 1) { preferencesDataStore.updateDistractingPackage(pkg, isDistracting = true) }
        coVerify(exactly = 1) { snapshotDao.updateBucketForPackage(pkg, TimeBucket.WASTED_LEAK.code) }
    }

    "removeAppRule reverts non-distracting package snapshots to UNCLASSIFIED" {
        val pkg = "com.example.customreader"
        every { preferencesDataStore.preferencesFlow } returns flowOf(
            UserPreferences(distractingPackages = BehavioralSupportService.DEFAULT_DISTRACTING_PACKAGES)
        )

        repository.removeAppRule(pkg)

        coVerify(exactly = 1) { appRuleDao.deleteByPackage(pkg) }
        coVerify(exactly = 0) { preferencesDataStore.updateDistractingPackage(pkg, any()) }
        coVerify(exactly = 1) { snapshotDao.updateBucketForPackage(pkg, "UNCLASSIFIED") }
    }

    "removeAppRule keeps WASTED_LEAK for user-added distracting package" {
        val pkg = "com.example.distractingshop"
        every { preferencesDataStore.preferencesFlow } returns flowOf(
            UserPreferences(distractingPackages = setOf(pkg))
        )

        repository.removeAppRule(pkg)

        coVerify(exactly = 1) { appRuleDao.deleteByPackage(pkg) }
        coVerify(exactly = 1) { snapshotDao.updateBucketForPackage(pkg, TimeBucket.WASTED_LEAK.code) }
    }
})
