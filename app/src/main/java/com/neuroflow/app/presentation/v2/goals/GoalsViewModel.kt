package com.neuroflow.app.presentation.v2.goals

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.neuroflow.app.data.local.UserPreferences
import com.neuroflow.app.data.local.UserPreferencesDataStore
import com.neuroflow.app.data.local.entity.GoalEntity
import com.neuroflow.app.data.local.entity.TaskEntity
import com.neuroflow.app.data.local.entity.resolveDeadlineEpochMillis
import com.neuroflow.app.data.local.entity.splitGoalDeadlineToTaskFields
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
import com.neuroflow.app.domain.scheduler.DependencyGraphResolver
import com.neuroflow.app.domain.scheduler.SchedulableTaskMapper
import com.neuroflow.app.domain.scheduler.TagEnergyDemand
import com.neuroflow.app.domain.scheduler.TaskCategory
import com.neuroflow.app.domain.scheduler.TaskTagSchedulingProfile
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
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
    private val preferencesDataStore: UserPreferencesDataStore? = null,
    private val geminiAiOnlineService: com.neuroflow.app.domain.service.GeminiAiOnlineService? = null
) : ViewModel() {

    private val _selectedGoalId = MutableStateFlow<String?>(null)
    private val _breakdownPreview = MutableStateFlow<List<GoalBreakdownMilestone>?>(null)
    private val _selectedTagFilter = MutableStateFlow<String?>(null)
    private val _actionMessage = MutableStateFlow<String?>(null)
    private val _undoDeleteTaskTitle = MutableStateFlow<String?>(null)

    private val _uiState = MutableStateFlow(GoalsUiState())
    val uiState: StateFlow<GoalsUiState> = _uiState.asStateFlow()

    val userPreferences: StateFlow<UserPreferences> =
        (preferencesDataStore?.preferencesFlow ?: flowOf(UserPreferences()))
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), UserPreferences())

    private var cachedGoals: List<GoalEntity> = emptyList()
    private var cachedTasks: List<TaskEntity> = emptyList()
    private var lastDeletedTask: TaskEntity? = null

    private data class WorkspacePrefs(
        val selectedGoalId: String?,
        val breakdownPreview: List<GoalBreakdownMilestone>?,
        val selectedTagFilter: String?,
        val actionMessage: String?,
        val undoDeleteTaskTitle: String?
    )

    init {
        viewModelScope.launch {
            val workspaceStateFlow = combine(
                _selectedGoalId,
                _breakdownPreview,
                _selectedTagFilter,
                _actionMessage,
                _undoDeleteTaskTitle
            ) { selectedGoalId, breakdown, tagFilter, msg, undoTitle ->
                WorkspacePrefs(selectedGoalId, breakdown, tagFilter, msg, undoTitle)
            }

            combine(
                goalRepository.observeAll(),
                taskRepository.observeAll(),
                workspaceStateFlow
            ) { goals, rawTasks, workspace ->
                val tasks = rawTasks.filter { it.isSchedulableUserTask() }
                cachedGoals = goals
                cachedTasks = tasks
                computeUiState(
                    goals = goals,
                    tasks = tasks,
                    selectedGoalId = workspace.selectedGoalId,
                    breakdownPreview = workspace.breakdownPreview,
                    selectedTagFilter = workspace.selectedTagFilter,
                    actionMessage = workspace.actionMessage,
                    undoDeleteTaskTitle = workspace.undoDeleteTaskTitle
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
        actionMessage: String?,
        undoDeleteTaskTitle: String?
    ): GoalsUiState {
        val goalsById = goals.associateBy { it.id }
        val allActiveTasks = tasks.filter { it.status == TaskStatus.ACTIVE }
        val parentTaskIdsAll = tasks.mapNotNull { it.parentTaskId }.toSet()

        fun buildSummary(goal: GoalEntity): GoalSummaryUi {
            val goalTasks = tasks.filter { it.goalId == goal.id }
            val completedCount = goalTasks.count { it.status == TaskStatus.COMPLETED }
            val activeGoalTasks = goalTasks.filter { it.status != TaskStatus.COMPLETED }
            val blockedGoals = DependencyGraphResolver.unfinishedPrerequisiteGoals(goal, goalsById)
            val unblockedActiveGoalTasks = activeGoalTasks.filterNot { task ->
                DependencyGraphResolver.isTaskBlocked(task, allActiveTasks, goalsById)
            }
            val leafActive = unblockedActiveGoalTasks.filter { it.id !in parentTaskIdsAll }
            val nextAction = (leafActive.ifEmpty { unblockedActiveGoalTasks })
                .sortedWith(
                    compareBy<TaskEntity> { it.goalSortOrder }
                        .thenBy { priorityRank(it.priority) }
                        .thenBy { it.scheduledDate == null }
                        .thenBy { it.scheduledDate ?: Long.MAX_VALUE }
                        .thenBy { it.createdAt }
                )
                .firstOrNull()
            return GoalSummaryUi(
                goal = goal,
                totalTasks = goalTasks.size,
                completedTasks = completedCount,
                nextActionableTask = nextAction,
                blockedByGoalTitles = blockedGoals.map { it.title }
            )
        }

        val activeSummaries = goals
            .filter { it.isActive }
            .sortedWith(
                compareBy<GoalEntity> { priorityRank(it.priority) }
                    .thenBy { it.targetDate ?: Long.MAX_VALUE }
                    .thenByDescending { it.createdAt }
            )
            .map(::buildSummary)

        val accomplishedSummaries = goals
            .filter { !it.isActive }
            .sortedByDescending { it.completedAt ?: it.createdAt }
            .map(::buildSummary)

        return GoalsUiState(
            isLoading = false,
            selectedGoalId = selectedGoalId,
            goalSummaries = activeSummaries,
            accomplishedGoalSummaries = accomplishedSummaries,
            allRawTasks = tasks,
            breakdownPreview = breakdownPreview,
            selectedTagFilter = selectedTagFilter,
            actionMessage = actionMessage,
            undoDeleteTaskTitle = undoDeleteTaskTitle
        )
    }

    fun createGoal(
        title: String,
        description: String = "",
        targetDate: Long? = null,
        priority: Priority = Priority.MEDIUM,
        tags: String = "",
        dependsOnGoalIds: List<String> = emptyList()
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
                dependsOnGoalIds = DependencyGraphResolver.formatIdCsv(dependsOnGoalIds),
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
        syncTagsToExistingTasks: Boolean = true,
        dependsOnGoalIds: List<String>? = null
    ) {
        val cleanTitle = title.trim()
        if (cleanTitle.isBlank()) return
        viewModelScope.launch {
            val existing = goalRepository.getById(goalId) ?: return@launch
            val normalizedTags = SchedulableTaskMapper.mergeTagsCsv(tags, "")
            val allGoals = goalRepository.getAllGoals().ifEmpty { cachedGoals }

            val sanitizedDepsCsv = if (dependsOnGoalIds != null) {
                val safeIds = filterSafeGoalDependencies(goalId, dependsOnGoalIds, allGoals)
                DependencyGraphResolver.formatIdCsv(safeIds)
            } else {
                existing.dependsOnGoalIds
            }

            goalRepository.update(
                existing.copy(
                    title = cleanTitle,
                    description = description,
                    targetDate = targetDate,
                    priority = priority,
                    tags = normalizedTags,
                    dependsOnGoalIds = sanitizedDepsCsv
                )
            )
            propagateGoalUpdatesToTasks(
                goalId = goalId,
                previousTagsCsv = existing.tags,
                newTagsCsv = normalizedTags,
                previousDeadlineMillis = existing.targetDate,
                newDeadlineMillis = targetDate,
                newPriority = priority,
                syncTags = syncTagsToExistingTasks
            )
            _actionMessage.value = "Updated goal '$cleanTitle' & synced active steps"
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

    fun accomplishGoal(goalId: String) {
        viewModelScope.launch {
            val goal = goalRepository.getById(goalId) ?: return@launch
            val goalTasks = taskRepository.getAllTasks().filter { it.goalId == goalId && it.isSchedulableUserTask() }
            val hasIncomplete = goalTasks.any { it.status != TaskStatus.COMPLETED }
            if (goalTasks.isEmpty() || hasIncomplete) {
                _actionMessage.value = "Complete all steps in '${goal.title}' before accomplishing"
                return@launch
            }
            goalRepository.accomplishGoal(goalId)
            _actionMessage.value = "Accomplished '${goal.title}'!"
        }
    }

    fun reopenGoal(goalId: String) {
        viewModelScope.launch {
            val goal = goalRepository.getById(goalId) ?: return@launch
            goalRepository.reopenGoal(goalId)
            _actionMessage.value = "Reopened '${goal.title}'"
        }
    }

    fun updateGoalDependencies(goalId: String, prereqGoalIds: Set<String>) {
        viewModelScope.launch {
            val allGoals = goalRepository.getAllGoals().ifEmpty { cachedGoals }
            val safeIds = filterSafeGoalDependencies(goalId, prereqGoalIds.toList(), allGoals)
            goalRepository.updateGoalDependencies(goalId, DependencyGraphResolver.formatIdCsv(safeIds))
            _actionMessage.value = if (safeIds.isEmpty()) {
                "Cleared goal prerequisites"
            } else {
                "Updated goal prerequisites (${safeIds.size})"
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

    fun clearUndoDelete() {
        _undoDeleteTaskTitle.value = null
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
            lastDeletedTask = task
            taskRepository.delete(task)
            _undoDeleteTaskTitle.value = task.title
        }
    }

    fun undoDeleteTask() {
        val toRestore = lastDeletedTask ?: return
        lastDeletedTask = null
        _undoDeleteTaskTitle.value = null
        viewModelScope.launch {
            taskRepository.insert(toRestore.copy(updatedAt = System.currentTimeMillis()))
            _actionMessage.value = "Restored '${toRestore.title}'"
        }
    }

    fun moveTaskUp(taskId: String) {
        moveTaskStep(taskId, delta = -1)
    }

    fun moveTaskDown(taskId: String) {
        moveTaskStep(taskId, delta = 1)
    }

    fun reorderGoalTask(goalId: String, orderedTaskIds: List<String>) {
        if (orderedTaskIds.isEmpty()) return
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val byId = taskRepository.getAllTasks()
                .filter { it.goalId == goalId && it.isSchedulableUserTask() }
                .associateBy { it.id }
            orderedTaskIds.forEachIndexed { index, id ->
                val task = byId[id] ?: return@forEachIndexed
                if (task.goalSortOrder != index) {
                    taskRepository.update(task.copy(goalSortOrder = index, updatedAt = now))
                }
            }
        }
    }

    private fun moveTaskStep(taskId: String, delta: Int) {
        viewModelScope.launch {
            val allGoalTasks = taskRepository.getAllTasks().filter { it.isSchedulableUserTask() }
            val target = allGoalTasks.firstOrNull { it.id == taskId } ?: return@launch
            if (target.status == TaskStatus.COMPLETED) return@launch
            val goalId = target.goalId ?: return@launch

            val goalTasks = allGoalTasks.filter { it.goalId == goalId }
            val validIds = goalTasks.map { it.id }.toSet()
            fun normalizedParent(task: TaskEntity): String? =
                task.parentTaskId?.takeIf { it in validIds }

            val targetParent = normalizedParent(target)
            val activeSiblings = goalTasks
                .filter { it.status != TaskStatus.COMPLETED && normalizedParent(it) == targetParent }
                .sortedWith(
                    compareBy<TaskEntity> { it.goalSortOrder }
                        .thenBy { priorityRank(it.priority) }
                        .thenBy { it.createdAt }
                )
                .toMutableList()

            val currentIndex = activeSiblings.indexOfFirst { it.id == taskId }
            val swapIndex = currentIndex + delta
            if (currentIndex < 0 || swapIndex !in activeSiblings.indices) return@launch

            val moved = activeSiblings.removeAt(currentIndex)
            activeSiblings.add(swapIndex, moved)

            val now = System.currentTimeMillis()
            activeSiblings.forEachIndexed { index, sibling ->
                if (sibling.goalSortOrder != index) {
                    taskRepository.update(sibling.copy(goalSortOrder = index, updatedAt = now))
                }
            }
        }
    }

    fun updateTaskDependencies(taskId: String, prereqIds: Set<String>) {
        viewModelScope.launch {
            val allTasks = taskRepository.getAllTasks().filter { it.isSchedulableUserTask() }
            val target = allTasks.firstOrNull { it.id == taskId } ?: return@launch
            val workingTasks = allTasks.toMutableList()
            val validIds = mutableListOf<String>()
            for (candidateId in prereqIds) {
                if (!DependencyGraphResolver.wouldCreateTaskCycle(taskId, candidateId, workingTasks)) {
                    validIds.add(candidateId)
                    val idx = workingTasks.indexOfFirst { it.id == taskId }
                    if (idx >= 0) {
                        workingTasks[idx] = workingTasks[idx].copy(
                            dependsOnTaskIds = DependencyGraphResolver.formatIdCsv(validIds)
                        )
                    }
                }
            }
            taskRepository.update(
                target.copy(
                    dependsOnTaskIds = DependencyGraphResolver.formatIdCsv(validIds),
                    updatedAt = System.currentTimeMillis()
                )
            )
            _actionMessage.value = if (validIds.isEmpty()) {
                "Cleared task prerequisites"
            } else {
                "Linked ${validIds.size} prerequisite step${if (validIds.size == 1) "" else "s"}"
            }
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
        // Show deterministic local breakdown immediately for zero latency
        val local = GoalBreakdownEngine.generateLocalBreakdown(
            goalTitle = goal.title,
            goalDescription = goal.description
        )
        _breakdownPreview.value = local

        val aiService = geminiAiOnlineService ?: return
        val prefsStore = preferencesDataStore ?: return
        viewModelScope.launch {
            val prefs = prefsStore.preferencesFlow.first()
            val canUseAi = prefs.geminiAiEnabled && prefs.geminiApiKey.isNotBlank()
            if (!canUseAi) return@launch
            val enhanced = runCatching {
                aiService.enhanceGoalBreakdown(
                    goalTitle = goal.title,
                    goalDescription = goal.description,
                    userDirective = prefs.adaptiveSystemDirective,
                    apiKey = prefs.geminiApiKey,
                    useAi = true
                )
            }.getOrNull()
            if (!enhanced.isNullOrEmpty() && _breakdownPreview.value != null) {
                _breakdownPreview.value = enhanced
            }
        }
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
            try {
                val task = taskRepository.getById(taskId) ?: return@launch
                if (!task.isSchedulableUserTask()) return@launch
                val allGoals = goalRepository.getAllGoals().ifEmpty { cachedGoals }
                val allActive = cachedTasks.filter { it.status == TaskStatus.ACTIVE }
                val goalsById = allGoals.associateBy { it.id }
                if (DependencyGraphResolver.isTaskBlocked(task, allActive, goalsById)) {
                    val blockers = DependencyGraphResolver.blockingLabels(
                        task = task,
                        activeTasksById = allActive.associateBy { it.id },
                        goalsById = goalsById
                    )
                    _actionMessage.value = "Blocked by ${blockers.firstOrNull() ?: "prerequisite"} — finish it first"
                    return@launch
                }

                val now = System.currentTimeMillis()
                val prefs = runCatching { preferencesDataStore?.preferencesFlow?.first() }.getOrNull() ?: UserPreferences()
                val slots = TaskSlotRecommender.recommendSlots(
                    durationMinutes = task.estimatedDurationMinutes.coerceIn(15, 480),
                    energyLevel = task.energyLevel,
                    targetDateMillis = null,
                    deadlineMillis = task.resolveDeadlineEpochMillis(now) ?: task.goalId?.let { goalsById[it]?.targetDate },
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
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _actionMessage.value = "Could not schedule task safely"
            }
        }
    }

    fun autoScheduleGoalNextSteps(goalId: String, maxSteps: Int = 3) {
        viewModelScope.launch {
            try {
                val allGoals = goalRepository.getAllGoals().ifEmpty { cachedGoals }
                val goalsById = allGoals.associateBy { it.id }
                val goal = goalsById[goalId] ?: goalRepository.getById(goalId)
                if (goal != null) {
                    val blockingGoals = DependencyGraphResolver.unfinishedPrerequisiteGoals(goal, goalsById)
                    if (blockingGoals.isNotEmpty()) {
                        _actionMessage.value = "Accomplish '${blockingGoals.first().title}' first before auto-scheduling"
                        return@launch
                    }
                }

                val allActive = cachedTasks.filter { it.status == TaskStatus.ACTIVE && it.isSchedulableUserTask() }
                val parentIds = allActive.mapNotNull { it.parentTaskId }.toSet()
                val goalCandidates = allActive
                    .filter {
                        it.goalId == goalId &&
                            it.scheduledDate == null &&
                            !DependencyGraphResolver.isTaskBlocked(it, allActive, goalsById)
                    }
                    .let { list ->
                        val leaves = list.filter { it.id !in parentIds }
                        leaves.ifEmpty { list }
                    }
                    .sortedWith(
                        compareBy<TaskEntity> { it.goalSortOrder }
                            .thenBy { priorityRank(it.priority) }
                            .thenBy { it.createdAt }
                    )
                    .take(maxSteps)

                if (goalCandidates.isEmpty()) {
                    _actionMessage.value = "No unblocked unscheduled steps ready to schedule"
                    return@launch
                }

                val now = System.currentTimeMillis()
                val prefs = runCatching { preferencesDataStore?.preferencesFlow?.first() }.getOrNull() ?: UserPreferences()
                val workingTasks = cachedTasks.toMutableList()
                var scheduledCount = 0

                for (task in goalCandidates) {
                    val slots = TaskSlotRecommender.recommendSlots(
                        durationMinutes = task.estimatedDurationMinutes.coerceIn(25, 480),
                        energyLevel = task.energyLevel,
                        targetDateMillis = null,
                        deadlineMillis = task.resolveDeadlineEpochMillis(now) ?: goal?.targetDate,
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
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _actionMessage.value = "Auto-schedule skipped due to invalid task timing data"
            }
        }
    }

    private suspend fun propagateGoalUpdatesToTasks(
        goalId: String,
        previousTagsCsv: String,
        newTagsCsv: String,
        previousDeadlineMillis: Long?,
        newDeadlineMillis: Long?,
        newPriority: Priority,
        syncTags: Boolean
    ) {
        val goalTasks = taskRepository.getAllTasks().filter {
            it.goalId == goalId && it.status != TaskStatus.COMPLETED && it.isSchedulableUserTask()
        }
        if (goalTasks.isEmpty()) return

        val oldGoalTagsLower = previousTagsCsv.split(",")
            .map { it.trim().trimStart('#', '@').lowercase() }
            .filter { it.isNotBlank() }
            .toSet()

        val (oldGoalDate, oldGoalTime) = splitGoalDeadlineToTaskFields(previousDeadlineMillis)
        val (newGoalDate, newGoalTime) = splitGoalDeadlineToTaskFields(newDeadlineMillis)

        val now = System.currentTimeMillis()
        goalTasks.forEach { task ->
            val updatedTags = if (syncTags) {
                val taskOnlyTags = task.tags.split(",")
                    .map { it.trim().trimStart('#', '@') }
                    .filter { it.isNotBlank() && it.lowercase() !in oldGoalTagsLower }
                SchedulableTaskMapper.mergeTagsCsv(taskOnlyTags.joinToString(","), newTagsCsv)
            } else {
                task.tags
            }
            val inheritsGoalDeadline =
                (task.deadlineDate == null && task.deadlineTime == null) ||
                (task.deadlineDate == oldGoalDate && task.deadlineTime == oldGoalTime) ||
                (previousDeadlineMillis != null && task.deadlineDate == previousDeadlineMillis && task.deadlineTime == null)

            val nextDeadlineDate = if (inheritsGoalDeadline) newGoalDate else task.deadlineDate
            val nextDeadlineTime = if (inheritsGoalDeadline) newGoalTime else task.deadlineTime

            if (task.deadlineDate != nextDeadlineDate ||
                task.deadlineTime != nextDeadlineTime ||
                task.priority != newPriority ||
                updatedTags != task.tags
            ) {
                taskRepository.update(
                    task.copy(
                        deadlineDate = nextDeadlineDate,
                        deadlineTime = nextDeadlineTime,
                        priority = newPriority,
                        tags = updatedTags,
                        schedulingCategory = if (updatedTags != task.tags) null else task.schedulingCategory,
                        updatedAt = now
                    )
                )
            }
        }
    }

    private fun filterSafeGoalDependencies(
        goalId: String,
        candidateIds: List<String>,
        allGoals: List<GoalEntity>
    ): List<String> {
        val workingGoals = allGoals.toMutableList()
        val accepted = mutableListOf<String>()
        for (candidateId in candidateIds.distinct()) {
            if (candidateId == goalId) continue
            if (!DependencyGraphResolver.wouldCreateGoalCycle(goalId, candidateId, workingGoals)) {
                accepted.add(candidateId)
                val idx = workingGoals.indexOfFirst { it.id == goalId }
                if (idx >= 0) {
                    workingGoals[idx] = workingGoals[idx].copy(
                        dependsOnGoalIds = DependencyGraphResolver.formatIdCsv(accepted)
                    )
                }
            }
        }
        return accepted
    }

    private suspend fun reparentTask(taskId: String, newParentId: String) {
        val task = taskRepository.getById(taskId) ?: return
        val goal = goalRepository.getById(newParentId)
        if (goal != null) {
            val mergedTags = SchedulableTaskMapper.mergeTagsCsv(task.tags, goal.tags)
            val (goalDate, goalTime) = splitGoalDeadlineToTaskFields(goal.targetDate)
            val shouldInheritDeadline = task.deadlineDate == null && task.deadlineTime == null
            taskRepository.update(
                task.copy(
                    goalId = goal.id,
                    parentTaskId = null,
                    tags = mergedTags,
                    deadlineDate = if (shouldInheritDeadline) goalDate else task.deadlineDate,
                    deadlineTime = if (shouldInheritDeadline) goalTime else task.deadlineTime,
                    updatedAt = System.currentTimeMillis()
                )
            )
            return
        }
        val parentTask = taskRepository.getById(newParentId)
        if (parentTask != null) {
            val parentGoal = parentTask.goalId?.let { goalRepository.getById(it) }
            val (fallbackDate, fallbackTime) = if (parentTask.deadlineDate != null) {
                parentTask.deadlineDate to parentTask.deadlineTime
            } else {
                splitGoalDeadlineToTaskFields(parentGoal?.targetDate)
            }
            val shouldInheritDeadline = task.deadlineDate == null && task.deadlineTime == null
            taskRepository.update(
                task.copy(
                    parentTaskId = parentTask.id,
                    goalId = parentTask.goalId,
                    deadlineDate = if (shouldInheritDeadline) fallbackDate else task.deadlineDate,
                    deadlineTime = if (shouldInheritDeadline) fallbackTime else task.deadlineTime,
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
        val existingAllTasks = runCatching { taskRepository.getAllTasks() }.getOrElse { cachedTasks }
        val newTask = if (goal != null) {
            val inheritedTags = SchedulableTaskMapper.mergeTagsCsv(tags, goal.tags)
            val (energy, taskType) = inferEnergyAndTypeFromTags(inheritedTags)
            val nextOrder = (existingAllTasks.filter { it.goalId == goal.id }.maxOfOrNull { it.goalSortOrder } ?: -1) + 1
            val (inheritedDate, inheritedTime) = splitGoalDeadlineToTaskFields(goal.targetDate)
            TaskEntity(
                title = title,
                goalId = goal.id,
                parentTaskId = null,
                goalSortOrder = nextOrder,
                priority = priority ?: goal.priority,
                tags = inheritedTags,
                deadlineDate = inheritedDate,
                deadlineTime = inheritedTime,
                scheduledDate = null,
                scheduledTime = null,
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
            val goalId = parentTask?.goalId
            val nextOrder = if (goalId != null) {
                (existingAllTasks.filter { it.goalId == goalId }.maxOfOrNull { it.goalSortOrder } ?: -1) + 1
            } else 0
            val (inheritedDate, inheritedTime) = when {
                parentTask?.deadlineDate != null -> {
                    if (parentTask.deadlineTime != null) {
                        parentTask.deadlineDate to parentTask.deadlineTime
                    } else if (parentGoal?.targetDate != null && parentTask.deadlineDate == parentGoal.targetDate) {
                        splitGoalDeadlineToTaskFields(parentGoal.targetDate)
                    } else {
                        parentTask.deadlineDate to null
                    }
                }
                else -> splitGoalDeadlineToTaskFields(parentGoal?.targetDate)
            }
            TaskEntity(
                title = title,
                parentTaskId = parentId,
                goalId = goalId,
                goalSortOrder = nextOrder,
                priority = priority ?: parentTask?.priority ?: parentGoal?.priority ?: Priority.MEDIUM,
                tags = inheritedTags,
                deadlineDate = inheritedDate,
                deadlineTime = inheritedTime,
                scheduledDate = null,
                scheduledTime = null,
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
