package com.neuroflow.app.presentation.v2.goals

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.neuroflow.app.data.local.UserPreferences
import com.neuroflow.app.data.local.UserPreferencesDataStore
import com.neuroflow.app.data.local.entity.GoalEntity
import com.neuroflow.app.data.local.entity.TaskEntity
import com.neuroflow.app.data.local.entity.startOfLocalDay
import com.neuroflow.app.data.repository.GoalRepository
import com.neuroflow.app.data.repository.TaskRepository
import com.neuroflow.app.domain.assistant.GoalBreakdownEngine
import com.neuroflow.app.domain.assistant.GoalBreakdownMilestone
import com.neuroflow.app.domain.assistant.TaskSlotRecommender
import com.neuroflow.app.domain.model.EnergyLevel
import com.neuroflow.app.domain.model.Priority
import com.neuroflow.app.domain.model.TaskStatus
import com.neuroflow.app.domain.model.TaskType
import com.neuroflow.app.domain.scheduler.SchedulableTaskMapper
import com.neuroflow.app.domain.scheduler.TagEnergyDemand
import com.neuroflow.app.domain.scheduler.TaskCategory
import com.neuroflow.app.domain.scheduler.TaskTagSchedulingProfile
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class GoalsViewModel @Inject constructor(
    private val goalRepository: GoalRepository,
    private val taskRepository: TaskRepository,
    private val preferencesDataStore: UserPreferencesDataStore? = null
) : ViewModel() {

    private val _selectedGoalId = MutableStateFlow<String?>(null)
    private val _breakdownPreview = MutableStateFlow<List<GoalBreakdownMilestone>?>(null)
    private val _selectedTagFilter = MutableStateFlow<String?>(null)
    private val _actionMessage = MutableStateFlow<String?>(null)

    private val _uiState = MutableStateFlow(GoalsUiState())
    val uiState: StateFlow<GoalsUiState> = _uiState.asStateFlow()

    val userPreferences: StateFlow<UserPreferences> =
        (preferencesDataStore?.preferencesFlow ?: flowOf(UserPreferences()))
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), UserPreferences())

    private var cachedGoals: List<GoalEntity> = emptyList()
    private var cachedTasks: List<TaskEntity> = emptyList()

    private data class WorkspacePrefs(
        val selectedGoalId: String?,
        val breakdownPreview: List<GoalBreakdownMilestone>?,
        val selectedTagFilter: String?,
        val actionMessage: String?
    )

    init {
        viewModelScope.launch {
            val workspaceStateFlow = combine(
                _selectedGoalId,
                _breakdownPreview,
                _selectedTagFilter,
                _actionMessage
            ) { selectedGoalId, breakdown, tagFilter, msg ->
                WorkspacePrefs(selectedGoalId, breakdown, tagFilter, msg)
            }

            combine(
                goalRepository.observeActiveGoals(),
                taskRepository.observeActiveTasks(),
                workspaceStateFlow
            ) { goals, tasks, workspace ->
                cachedGoals = goals
                cachedTasks = tasks
                computeUiState(
                    goals = goals,
                    tasks = tasks,
                    selectedGoalId = workspace.selectedGoalId,
                    breakdownPreview = workspace.breakdownPreview,
                    selectedTagFilter = workspace.selectedTagFilter,
                    actionMessage = workspace.actionMessage
                )
            }.collect { state ->
                _uiState.value = state
            }
        }
    }

    private fun computeUiState(
        goals: List<GoalEntity>,
        tasks: List<TaskEntity>,
        selectedGoalId: String?,
        breakdownPreview: List<GoalBreakdownMilestone>?,
        selectedTagFilter: String?,
        actionMessage: String?
    ): GoalsUiState {
        val parentTaskIdsAll = tasks.mapNotNull { it.parentTaskId }.toSet()
        val goalSummaries = goals
            .sortedWith(
                compareBy<GoalEntity> { priorityRank(it.priority) }
                    .thenByDescending { it.createdAt }
            )
            .map { goal ->
                val goalTasks = tasks.filter { it.goalId == goal.id }
                val completedCount = goalTasks.count { it.status == TaskStatus.COMPLETED }
                val activeGoalTasks = goalTasks.filter { it.status != TaskStatus.COMPLETED }
                val leafActive = activeGoalTasks.filter { it.id !in parentTaskIdsAll }
                val nextAction = (leafActive.ifEmpty { activeGoalTasks })
                    .sortedWith(
                        compareBy<TaskEntity> { priorityRank(it.priority) }
                            .thenBy { it.scheduledDate == null }
                            .thenBy { it.scheduledDate ?: Long.MAX_VALUE }
                            .thenBy { it.createdAt }
                    )
                    .firstOrNull()
                GoalSummaryUi(
                    goal = goal,
                    totalTasks = goalTasks.size,
                    completedTasks = completedCount,
                    nextActionableTask = nextAction
                )
            }

        return GoalsUiState(
            isLoading = false,
            selectedGoalId = selectedGoalId,
            goalSummaries = goalSummaries,
            allRawTasks = tasks,
            breakdownPreview = breakdownPreview,
            selectedTagFilter = selectedTagFilter,
            actionMessage = actionMessage
        )
    }

    fun createGoal(
        title: String,
        description: String = "",
        targetDate: Long? = null,
        priority: Priority = Priority.MEDIUM,
        tags: String = ""
    ) {
        val cleanTitle = title.trim()
        if (cleanTitle.isBlank()) return
        viewModelScope.launch {
            val normalizedTags = SchedulableTaskMapper.mergeTagsCsv(tags, "")
            val goal = GoalEntity(
                title = cleanTitle,
                description = description,
                targetDate = targetDate,
                priority = priority,
                tags = normalizedTags,
                createdAt = System.currentTimeMillis()
            )
            goalRepository.insert(goal)
        }
    }

    fun updateGoal(
        goalId: String,
        title: String,
        description: String = "",
        targetDate: Long? = null,
        priority: Priority = Priority.MEDIUM,
        tags: String = "",
        syncTagsToExistingTasks: Boolean = false
    ) {
        val cleanTitle = title.trim()
        if (cleanTitle.isBlank()) return
        viewModelScope.launch {
            val existing = goalRepository.getById(goalId) ?: return@launch
            val normalizedTags = SchedulableTaskMapper.mergeTagsCsv(tags, "")
            goalRepository.update(
                existing.copy(
                    title = cleanTitle,
                    description = description,
                    targetDate = targetDate,
                    priority = priority,
                    tags = normalizedTags
                )
            )
            if (syncTagsToExistingTasks && tags.isNotBlank()) {
                syncGoalTagsToTasks(goalId, tags)
            }
            _actionMessage.value = "Updated goal '$cleanTitle'"
        }
    }

    fun deleteGoal(goalId: String) {
        viewModelScope.launch {
            val goal = goalRepository.getById(goalId) ?: return@launch
            goalRepository.delete(goal)
            if (_selectedGoalId.value == goalId) {
                _selectedGoalId.value = null
            }
        }
    }

    fun selectGoal(goalId: String) {
        _selectedGoalId.value = goalId
    }

    fun clearSelectedGoal() {
        _selectedGoalId.value = null
        _breakdownPreview.value = null
    }

    fun setGoalTagFilter(tag: String?) {
        _selectedTagFilter.value = tag?.takeIf { it.isNotBlank() }
    }

    fun clearActionMessage() {
        _actionMessage.value = null
    }

    fun quickCreateGoalAndOpen(
        title: String,
        priority: Priority = Priority.MEDIUM,
        tags: String = ""
    ) {
        val cleanTitle = title.trim()
        if (cleanTitle.isBlank()) return
        viewModelScope.launch {
            val normalizedTags = SchedulableTaskMapper.mergeTagsCsv(tags, "")
            val goal = GoalEntity(
                title = cleanTitle,
                priority = priority,
                tags = normalizedTags,
                createdAt = System.currentTimeMillis()
            )
            goalRepository.insert(goal)
            _selectedGoalId.value = goal.id
        }
    }

    fun quickAddOutlineStep(
        goalId: String,
        title: String,
        parentTaskId: String? = null,
        priority: Priority? = null,
        tags: String = ""
    ) {
        val cleanTitle = title.trim()
        if (cleanTitle.isBlank()) return
        viewModelScope.launch {
            val targetParent = parentTaskId ?: goalId
            spawnChildTask(targetParent, cleanTitle, priority, tags)
        }
    }

    fun cycleTaskPriority(taskId: String) {
        viewModelScope.launch {
            val task = taskRepository.getById(taskId) ?: return@launch
            val next = when (task.priority) {
                Priority.LOW -> Priority.MEDIUM
                Priority.MEDIUM -> Priority.HIGH
                Priority.HIGH -> Priority.LOW
            }
            taskRepository.update(
                task.copy(
                    priority = next,
                    updatedAt = System.currentTimeMillis()
                )
            )
        }
    }

    fun onToggleTaskCompletion(taskId: String) {
        viewModelScope.launch {
            val task = taskRepository.getById(taskId) ?: return@launch
            if (task.status == TaskStatus.COMPLETED) {
                taskRepository.update(
                    task.copy(
                        status = TaskStatus.ACTIVE,
                        completedAt = null,
                        updatedAt = System.currentTimeMillis()
                    )
                )
            } else {
                taskRepository.markTaskCompleted(taskId)
            }
        }
    }

    fun updateTask(task: TaskEntity) {
        viewModelScope.launch {
            taskRepository.update(task)
        }
    }

    fun deleteTask(taskId: String) {
        viewModelScope.launch {
            val task = taskRepository.getById(taskId) ?: return@launch
            taskRepository.delete(task)
        }
    }

    fun indentOutlineTask(taskId: String, newParentTaskId: String) {
        if (taskId == newParentTaskId) return
        viewModelScope.launch {
            reparentTask(taskId, newParentTaskId)
        }
    }

    fun outdentOutlineTask(taskId: String) {
        viewModelScope.launch {
            val task = taskRepository.getById(taskId) ?: return@launch
            val parentId = task.parentTaskId ?: return@launch
            val parent = taskRepository.getById(parentId)
            val newParentId = parent?.parentTaskId ?: task.goalId ?: return@launch
            reparentTask(taskId, newParentId)
        }
    }

    fun requestSmartBreakdown(goalId: String) {
        val goal = cachedGoals.firstOrNull { it.id == goalId } ?: return
        _breakdownPreview.value = GoalBreakdownEngine.generateLocalBreakdown(
            goalTitle = goal.title,
            goalDescription = goal.description
        )
    }

    fun dismissSmartBreakdown() {
        _breakdownPreview.value = null
    }

    fun applySmartBreakdown(goalId: String, milestones: List<GoalBreakdownMilestone>) {
        if (milestones.isEmpty()) {
            _breakdownPreview.value = null
            return
        }
        viewModelScope.launch {
            var createdCount = 0
            milestones.forEach { milestone ->
                val parentTask = spawnChildTask(goalId, milestone.title, Priority.HIGH)
                createdCount++
                milestone.subtasks.forEach { sub ->
                    spawnChildTask(parentTask.id, sub, Priority.MEDIUM)
                    createdCount++
                }
            }
            _breakdownPreview.value = null
            _actionMessage.value = "Added $createdCount structured steps to goal"
        }
    }

    fun pushTaskToToday(taskId: String) {
        viewModelScope.launch {
            val task = taskRepository.getById(taskId) ?: return@launch
            val now = System.currentTimeMillis()
            val prefs = runCatching { preferencesDataStore?.preferencesFlow?.first() }.getOrNull() ?: UserPreferences()
            val slots = TaskSlotRecommender.recommendSlots(
                durationMinutes = task.estimatedDurationMinutes.coerceAtLeast(15),
                energyLevel = task.energyLevel,
                targetDateMillis = null,
                deadlineMillis = task.deadlineDate,
                existingTasks = cachedTasks,
                energyTimeline = emptyList(),
                prefs = prefs,
                nowMillis = now
            )
            val chosen = slots.firstOrNull()
            val updated = if (chosen != null) {
                task.copy(
                    scheduledDate = chosen.dayStartMillis,
                    scheduledTime = chosen.timeOfDayOffsetMillis,
                    updatedAt = now
                )
            } else {
                task.copy(
                    scheduledDate = startOfLocalDay(now),
                    updatedAt = now
                )
            }
            taskRepository.update(updated)
            val slotLabel = chosen?.let { "${it.dayLabel} ${it.timeRangeLabel}" } ?: "Today"
            _actionMessage.value = "Scheduled '${task.title}' → $slotLabel"
        }
    }

    fun autoScheduleGoalNextSteps(goalId: String, maxSteps: Int = 3) {
        viewModelScope.launch {
            val goal = goalRepository.getById(goalId)
            val allActive = cachedTasks.filter { it.status != TaskStatus.COMPLETED }
            val parentIds = allActive.mapNotNull { it.parentTaskId }.toSet()
            val goalCandidates = allActive
                .filter { it.goalId == goalId && it.scheduledDate == null }
                .let { list ->
                    val leaves = list.filter { it.id !in parentIds }
                    leaves.ifEmpty { list }
                }
                .sortedWith(
                    compareBy<TaskEntity> { priorityRank(it.priority) }
                        .thenBy { it.createdAt }
                )
                .take(maxSteps)

            if (goalCandidates.isEmpty()) {
                _actionMessage.value = "All active steps under this goal are already scheduled"
                return@launch
            }

            val now = System.currentTimeMillis()
            val prefs = runCatching { preferencesDataStore?.preferencesFlow?.first() }.getOrNull() ?: UserPreferences()
            val workingTasks = cachedTasks.toMutableList()
            var scheduledCount = 0

            for (task in goalCandidates) {
                val slots = TaskSlotRecommender.recommendSlots(
                    durationMinutes = task.estimatedDurationMinutes.coerceAtLeast(25),
                    energyLevel = task.energyLevel,
                    targetDateMillis = null,
                    deadlineMillis = task.deadlineDate ?: goal?.targetDate,
                    existingTasks = workingTasks,
                    energyTimeline = emptyList(),
                    prefs = prefs,
                    nowMillis = now,
                    excludeTaskId = task.id
                )
                val chosen = slots.firstOrNull() ?: continue
                val updated = task.copy(
                    scheduledDate = chosen.dayStartMillis,
                    scheduledTime = chosen.timeOfDayOffsetMillis,
                    isAutoScheduled = true,
                    lastAutoScheduledAt = now,
                    updatedAt = now
                )
                taskRepository.update(updated)
                val idx = workingTasks.indexOfFirst { it.id == task.id }
                if (idx >= 0) workingTasks[idx] = updated else workingTasks.add(updated)
                scheduledCount++
            }

            _actionMessage.value = if (scheduledCount > 0) {
                "Auto-scheduled $scheduledCount prioritized step${if (scheduledCount == 1) "" else "s"} into open slots"
            } else {
                "No open energy slots found — adjust work hours or enable Overtime"
            }
        }
    }

    private suspend fun syncGoalTagsToTasks(goalId: String, goalTags: String) {
        val cleanGoalTags = SchedulableTaskMapper.mergeTagsCsv(goalTags, "")
        if (cleanGoalTags.isBlank()) return
        val goalTasks = taskRepository.getAllTasks().filter {
            it.goalId == goalId && it.status != TaskStatus.COMPLETED
        }
        val now = System.currentTimeMillis()
        goalTasks.forEach { task ->
            val merged = SchedulableTaskMapper.mergeTagsCsv(task.tags, cleanGoalTags)
            if (merged != task.tags) {
                taskRepository.update(
                    task.copy(
                        tags = merged,
                        schedulingCategory = null,
                        updatedAt = now
                    )
                )
            }
        }
    }

    private suspend fun reparentTask(taskId: String, newParentId: String) {
        val task = taskRepository.getById(taskId) ?: return
        val goal = goalRepository.getById(newParentId)
        if (goal != null) {
            val mergedTags = SchedulableTaskMapper.mergeTagsCsv(task.tags, goal.tags)
            taskRepository.update(
                task.copy(
                    goalId = goal.id,
                    parentTaskId = null,
                    tags = mergedTags,
                    updatedAt = System.currentTimeMillis()
                )
            )
            return
        }
        val parentTask = taskRepository.getById(newParentId)
        if (parentTask != null) {
            taskRepository.update(
                task.copy(
                    parentTaskId = parentTask.id,
                    goalId = parentTask.goalId,
                    updatedAt = System.currentTimeMillis()
                )
            )
        }
    }

    private suspend fun spawnChildTask(
        parentId: String,
        title: String,
        priority: Priority? = null,
        tags: String = ""
    ): TaskEntity {
        val goal = goalRepository.getById(parentId)
        val newTask = if (goal != null) {
            val inheritedTags = SchedulableTaskMapper.mergeTagsCsv(tags, goal.tags)
            val (energy, taskType) = inferEnergyAndTypeFromTags(inheritedTags)
            TaskEntity(
                title = title,
                goalId = goal.id,
                parentTaskId = null,
                priority = priority ?: goal.priority,
                tags = inheritedTags,
                energyLevel = energy,
                taskType = taskType,
                estimatedDurationMinutes = 30
            )
        } else {
            val parentTask = taskRepository.getById(parentId)
            val parentGoal = parentTask?.goalId?.let { goalRepository.getById(it) }
            val inheritedTags = SchedulableTaskMapper.mergeTagsCsv(
                tags,
                SchedulableTaskMapper.mergeTagsCsv(parentTask?.tags.orEmpty(), parentGoal?.tags.orEmpty())
            )
            val (energy, taskType) = inferEnergyAndTypeFromTags(inheritedTags)
            TaskEntity(
                title = title,
                parentTaskId = parentId,
                goalId = parentTask?.goalId,
                priority = priority ?: parentTask?.priority ?: parentGoal?.priority ?: Priority.MEDIUM,
                tags = inheritedTags,
                energyLevel = energy,
                taskType = taskType,
                estimatedDurationMinutes = 30
            )
        }
        taskRepository.insert(newTask)
        return newTask
    }

    private fun inferEnergyAndTypeFromTags(tagsCsv: String): Pair<EnergyLevel, TaskType> {
        val profiles = TaskTagSchedulingProfile.profilesFor(tagsCsv)
        val first = profiles.firstOrNull() ?: return EnergyLevel.MEDIUM to TaskType.ANALYTICAL
        val energy = when (first.energyDemand) {
            TagEnergyDemand.HIGH -> EnergyLevel.HIGH
            TagEnergyDemand.MEDIUM -> EnergyLevel.MEDIUM
            TagEnergyDemand.LOW -> EnergyLevel.LOW
        }
        val taskType = when (first.category) {
            TaskCategory.HARD_WORK, TaskCategory.ANALYTICAL -> TaskType.ANALYTICAL
            TaskCategory.CREATIVE -> TaskType.CREATIVE
            TaskCategory.ROUTINE -> TaskType.ADMIN
            TaskCategory.EXERCISE, TaskCategory.PHYSICAL -> TaskType.PHYSICAL
            TaskCategory.MINDFULNESS -> TaskType.MINDFULNESS
            TaskCategory.FLEXIBLE -> TaskType.GENERAL
        }
        return energy to taskType
    }

    private fun priorityRank(priority: Priority): Int = when (priority) {
        Priority.HIGH -> 0
        Priority.MEDIUM -> 1
        Priority.LOW -> 2
    }
}
