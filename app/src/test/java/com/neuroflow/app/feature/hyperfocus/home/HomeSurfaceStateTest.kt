package com.neuroflow.app.feature.hyperfocus.home

import com.neuroflow.app.feature.hyperfocus.data.HyperFocusPreferences
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe

private const val SELF = "com.neuroflow.app"
private val EXEMPT = setOf("com.android.systemui", "com.android.settings")
private const val NOW = 1_000_000L
private val LABELS = mapOf(
    "com.todoist" to "Todoist",
    "com.android.dialer" to "Dialer",
    "com.somelab.frog" to "Frog"
)

class HomeSurfaceStateTest : StringSpec({

    "HFH-1: an inactive session is a hand-off, not an empty black screen" {
        val prefs = HyperFocusPreferences(
            isActive = false,
            essentialPackages = setOf("com.todoist")
        )
        homeSurfaceStateOf(prefs, LABELS, EXEMPT, SELF, NOW) shouldBe HomeSurfaceState.HandOff
    }

    "HFH-2: essentials render as tiles sorted by label" {
        val prefs = HyperFocusPreferences(
            isActive = true,
            essentialPackages = setOf("com.todoist", "com.somelab.frog")
        )
        val state = homeSurfaceStateOf(prefs, LABELS, EXEMPT, SELF, NOW)
            as HomeSurfaceState.Active
        state.essentials.map { it.label } shouldBe listOf("Frog", "Todoist")
    }

    "HFH-3: an exempt package is never a tile even when the user put it in the tier" {
        val prefs = HyperFocusPreferences(
            isActive = true,
            essentialPackages = setOf("com.android.settings", "com.todoist")
        )
        val state = homeSurfaceStateOf(prefs, LABELS, EXEMPT, SELF, NOW)
            as HomeSurfaceState.Active
        state.essentials.map { it.packageName } shouldContainExactly setOf("com.todoist")
    }

    "HFH-4: this app is never a tile" {
        val prefs = HyperFocusPreferences(
            isActive = true,
            essentialPackages = setOf(SELF, "com.todoist")
        )
        renderableEssentials(prefs, EXEMPT, SELF) shouldContainExactly setOf("com.todoist")
    }

    "HFH-5: a missing label falls back to the package name, never blank" {
        val prefs = HyperFocusPreferences(
            isActive = true,
            essentialPackages = setOf("com.unlabelled.app")
        )
        val state = homeSurfaceStateOf(prefs, LABELS, EXEMPT, SELF, NOW)
            as HomeSurfaceState.Active
        state.essentials.single().label shouldBe "com.unlabelled.app"
    }

    "HFH-6: a live pass surfaces its seconds and package; an expired one surfaces neither" {
        val live = HyperFocusPreferences(
            isActive = true,
            essentialPackages = setOf("com.todoist"),
            activePassPackage = "com.instagram.android",
            activePassExpiresAt = NOW + 120_000L
        )
        val state = homeSurfaceStateOf(live, LABELS, EXEMPT, SELF, NOW)
            as HomeSurfaceState.Active
        state.passSecondsRemaining shouldBe 120L
        state.passPackage shouldBe "com.instagram.android"

        val dead = live.copy(activePassExpiresAt = NOW - 1L)
        val expired = homeSurfaceStateOf(dead, LABELS, EXEMPT, SELF, NOW)
            as HomeSurfaceState.Active
        expired.passSecondsRemaining.shouldBeNull()
        expired.passPackage.shouldBeNull()
    }

    "HFH-7: zero essentials is still an active surface" {
        val prefs = HyperFocusPreferences(isActive = true, essentialPackages = emptySet())
        val state = homeSurfaceStateOf(prefs, LABELS, EXEMPT, SELF, NOW)
        (state is HomeSurfaceState.Active) shouldBe true
        (state as HomeSurfaceState.Active).essentials shouldBe emptyList()
    }

    "HFH-8: the dead end is only shown once a resolution has actually run" {
        // Cold start: handoffTarget is still null because the DataStore read is in flight. Painting
        // "no other home app could be found" there states a conclusion we have not reached, and it
        // is the frame the user sees before the launcher takes over.
        showsOffPlaceholder(handoffResolved = false, canHandOff = false) shouldBe false
        showsOffPlaceholder(handoffResolved = false, canHandOff = true) shouldBe false
        showsOffPlaceholder(handoffResolved = true, canHandOff = true) shouldBe false
        showsOffPlaceholder(handoffResolved = true, canHandOff = false) shouldBe true
    }

    "HFH-9: time-based session surfaces remaining seconds and active break pass cleanly" {
        val startWall = NOW - 10 * 60_000L
        val timedPrefs = HyperFocusPreferences(
            isActive = true,
            sessionMode = com.neuroflow.app.domain.model.HyperFocusSessionMode.TIME_BASED,
            sessionDurationMinutes = 30,
            sessionStartedAtMillis = startWall,
            sessionEndsAtMillis = startWall + 30 * 60_000L,
            essentialPackages = setOf("com.todoist")
        )
        val timedState = homeSurfaceStateOf(timedPrefs, LABELS, EXEMPT, SELF, NOW)
            as HomeSurfaceState.Active
        timedState.isTimeBasedMode shouldBe true
        timedState.isBreakPassActive shouldBe false
        timedState.sessionRemainingSeconds shouldBe 20 * 60L

        val breakPrefs = timedPrefs.copy(
            activeBreakPassTier = com.neuroflow.app.domain.model.RewardTier.MICRO,
            activeBreakPassStartedAtMillis = NOW - 60_000L,
            activeBreakPassExpiresAtMillis = NOW + 4 * 60_000L
        )
        val breakState = homeSurfaceStateOf(breakPrefs, LABELS, EXEMPT, SELF, NOW)
            as HomeSurfaceState.Active
        breakState.isBreakPassActive shouldBe true
        breakState.passSecondsRemaining shouldBe 4 * 60L
        breakState.passPackage.shouldBeNull()
    }

    "HFH-10: task-based session projects locked tasks with active tasks first and hides them in time-based mode" {
        val tasks = listOf(
            com.neuroflow.app.data.local.entity.TaskEntity(
                id = "t-done",
                title = "Alpha finished",
                status = com.neuroflow.app.domain.model.TaskStatus.COMPLETED,
                estimatedDurationMinutes = 15
            ),
            com.neuroflow.app.data.local.entity.TaskEntity(
                id = "t-active-2",
                title = "Write tests",
                status = com.neuroflow.app.domain.model.TaskStatus.ACTIVE,
                estimatedDurationMinutes = 30
            ),
            com.neuroflow.app.data.local.entity.TaskEntity(
                id = "t-active-1",
                title = "Build feature",
                status = com.neuroflow.app.domain.model.TaskStatus.ACTIVE,
                estimatedDurationMinutes = 45
            ),
            com.neuroflow.app.data.local.entity.TaskEntity(
                id = "t-unlocked",
                title = "Unrelated task",
                status = com.neuroflow.app.domain.model.TaskStatus.ACTIVE
            )
        )
        val taskPrefs = HyperFocusPreferences(
            isActive = true,
            sessionMode = com.neuroflow.app.domain.model.HyperFocusSessionMode.TASK_BASED,
            dailyTaskTarget = 3,
            lockedTaskIds = setOf("t-done", "t-active-1", "t-active-2"),
            essentialPackages = setOf("com.todoist")
        )
        val progress = projectLockedTasks(taskPrefs, tasks)
        progress.completedCount shouldBe 1
        progress.totalTarget shouldBe 3
        progress.tasks.map { it.id } shouldBe listOf("t-active-1", "t-active-2", "t-done")
        progress.tasks.map { it.isCompleted } shouldBe listOf(false, false, true)

        val surface = homeSurfaceStateOf(
            prefs = taskPrefs,
            labels = LABELS,
            systemExempt = EXEMPT,
            selfPackage = SELF,
            nowMillis = NOW,
            lockedTasks = progress.tasks,
            completedLockedCount = progress.completedCount,
            totalLockedTarget = progress.totalTarget
        ) as HomeSurfaceState.Active
        surface.lockedTasks.size shouldBe 3
        surface.completedLockedCount shouldBe 1
        surface.totalLockedTarget shouldBe 3

        val timedPrefs = taskPrefs.copy(
            sessionMode = com.neuroflow.app.domain.model.HyperFocusSessionMode.TIME_BASED
        )
        projectLockedTasks(timedPrefs, tasks).tasks shouldBe emptyList()
    }
})
