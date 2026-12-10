package com.neuroflow.app.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.neuroflow.app.domain.model.EnergyLevel
import com.neuroflow.app.domain.model.Priority
import com.neuroflow.app.domain.model.Quadrant
import com.neuroflow.app.domain.model.Recurrence
import com.neuroflow.app.domain.model.TaskStatus
import com.neuroflow.app.domain.model.TaskTimeWindow
import com.neuroflow.app.domain.model.TaskType
import com.neuroflow.app.domain.model.TaskWorkContext
import java.util.UUID

@Entity(
    tableName = "tasks",
    indices = [
        Index(value = ["status", "scheduledDate"], name = "index_tasks_status_scheduledDate"),
        Index(value = ["status", "deadlineDate"], name = "index_tasks_status_deadlineDate"),
        Index(value = ["parentTaskId"], name = "index_tasks_parentTaskId"),
        Index(value = ["goalId"], name = "index_tasks_goalId"),
        Index(value = ["status", "quadrant"], name = "index_tasks_status_quadrant")
    ]
)
data class TaskEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val title: String,
    val description: String = "",

    // Classification
    val quadrant: Quadrant = Quadrant.SCHEDULE,
    val priority: Priority = Priority.MEDIUM,
    val tags: String = "",

    // Timing
    val deadlineDate: Long? = null,
    val deadlineTime: Long? = null,
    val scheduledDate: Long? = null,
    val scheduledTime: Long? = null,
    val isScheduleLocked: Boolean = false,
    val estimatedDurationMinutes: Int = 0,
    val recurrence: Recurrence = Recurrence.NONE,
    val recurrenceIntervalDays: Int = 1, // used when recurrence == CUSTOM

    // Reminders (bitmask: 15min=1, 30min=2, 1hr=4, 1day=8)
    val reminderFlags: Int = 0,

    // Scoring inputs
    val impactScore: Int = 50,          // 0-100: strategic value/impact
    val valueScore: Int = 50,           // 0-100: intrinsic value (separate from impact)
    val effortScore: Int = 50,          // 0-100: effort required (higher = harder, lowers priority for quick wins)
    val parentTaskId: String? = null,
    val blockingTaskIds: String = "",   // legacy: kept for migration compat
    val dependsOnTaskIds: String = "",  // IDs of tasks THIS task depends on (must be done first)
    val waitingFor: String = "",        // external dependency description (non-task)

    // Time tracking
    val totalTimeTrackedMinutes: Float = 0f,
    val sessionCount: Int = 0,
    val lastSessionDurationMinutes: Float? = null,

    // Adaptive difficulty
    val actualDurationMinutes: Float? = null,
    val estimationErrorMape: Float? = null,
    val estimationErrorSmape: Float? = null,

    // State
    val status: TaskStatus = TaskStatus.ACTIVE,
    val completedAt: Long? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),

    // Neuroscience extras
    val energyLevel: EnergyLevel = EnergyLevel.MEDIUM,
    val taskType: TaskType = TaskType.ANALYTICAL,   // circadian rhythm matching
    val contextTag: String = "",
    val goalId: String? = null,
    val ifThenPlan: String = "",
    val isHabitual: Boolean = false,
    val habitStreak: Int = 0,
    val isFrog: Boolean = false,
    val postponeCount: Int = 0,
    val focusModePoints: Int = 0,

    // Science-backed productivity boosters
    val enjoymentScore: Int = 50,       // 0-100: how enjoyable the task is (temptation bundling)
    val isPublicCommitment: Boolean = false, // commitment device — social accountability
    val isAnxietyTask: Boolean = false,  // stress inoculation — prevents avoidance spiral
    val goalRiskLevel: Int = 0,          // 0=none, 1=at risk, 2=critical — loss aversion boost
    val isAutoScheduled: Boolean = false,
    val lastAutoScheduledAt: Long? = null, // timestamp when task was last auto-scheduled (for replanning cooldown)

    // Habit anchor date — for recurring tasks this is always set and shifts by the recurrence interval
    // on each completion. Independent of deadline/scheduledDate so habits work without a deadline.
    val habitDate: Long? = null,

    // Behavioral motivation engine fields
    val affectiveForecastError: Float? = null,  // REAL nullable — difference between predicted and actual enjoyment
    val woopPromptShown: Boolean = false,        // INTEGER NOT NULL DEFAULT 0 — whether WOOP prompt has been shown

    // Digital Wellbeing distraction score (0–100), refreshed by DistractionSyncWorker
    // -1 = not yet computed (no usage data / permission not granted)
    val distractionScore: Float = -1f,

    // Explicit scheduling category — overrides tag-inferred category when set.
    // Null means the category is inferred at runtime from tags/taskType via determineCategory().
    val schedulingCategory: String? = null,

    // Minutes the auto-scheduler actually reserved for this task at its scheduled start. The
    // planner inflates the raw estimate by the user's learned bias and the slot's energy, so
    // anything asking "did this task get its time?" must read this rather than re-derive it.
    // 0 = never placed automatically (manual schedule, or scheduled before this field existed).
    val plannedBlockMinutes: Int = 0,

    // ADR-031: User feedback on auto-scheduling: -1 = rejected (thumbs down), 0 = unrated, 1 = approved (thumbs up)
    val userSchedulingRating: Int = 0,

    // When userSchedulingRating == -1, the hour-of-day (0..23) rejected by the user
    val schedulingRejectedSlotHour: Int? = null,

    // Timestamp when the scheduler or user stabilized this placement
    val lastStabilizedAt: Long? = null,

    // Persistent manual rank within a Goal workspace
    val goalSortOrder: Int = 0,

    // Preferred / real-world time-of-day window for smart Next Up ranking & rescheduling
    val timeWindow: TaskTimeWindow = TaskTimeWindow.ANYTIME,

    // Explicit place-context override (AUTO uses weighted inference + learned context affinity)
    val workContext: TaskWorkContext = TaskWorkContext.AUTO,

    // Multi-repetition Goal/Habit completion target (1 = standard single completion)
    val targetRepetitions: Int = 1,
    val completedRepetitions: Int = 0
) {
    fun isSyntheticFocusTask(): Boolean = id == TASK_UNTRACKED_FOCUS

    fun isSchedulableUserTask(): Boolean = !isSyntheticFocusTask()

    fun hasRemainingRepetitions(): Boolean = targetRepetitions > 1 && completedRepetitions < targetRepetitions

    companion object {
        const val TASK_UNTRACKED_FOCUS = "untracked_focus_session"

        fun createUntrackedFocusTask(): TaskEntity = TaskEntity(
            id = TASK_UNTRACKED_FOCUS,
            title = "Free Flow Focus",
            description = "Untracked free-flow focus session",
            quadrant = Quadrant.SCHEDULE,
            status = TaskStatus.ACTIVE,
            taskType = TaskType.CREATIVE,
            energyLevel = EnergyLevel.HIGH,
            contextTag = "deepwork",
            tags = "deepwork,freeflow",
            estimatedDurationMinutes = 25
        )
    }
}
