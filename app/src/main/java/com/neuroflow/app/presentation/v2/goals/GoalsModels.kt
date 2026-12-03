package com.neuroflow.app.presentation.v2.goals

import com.neuroflow.app.data.local.entity.GoalEntity
import com.neuroflow.app.data.local.entity.TaskEntity
import com.neuroflow.app.domain.assistant.GoalBreakdownMilestone

data class GoalSummaryUi(
    val goal: GoalEntity,
    val totalTasks: Int,
    val completedTasks: Int,
    val nextActionableTask: TaskEntity?
) {
    val progress: Float
        get() = if (totalTasks > 0) completedTasks.toFloat() / totalTasks.toFloat() else 0f
}

data class GoalsUiState(
    val isLoading: Boolean = true,
    val selectedGoalId: String? = null,
    val goalSummaries: List<GoalSummaryUi> = emptyList(),
    val allRawTasks: List<TaskEntity> = emptyList(),
    val breakdownPreview: List<GoalBreakdownMilestone>? = null,
    val selectedTagFilter: String? = null,
    val actionMessage: String? = null
)
