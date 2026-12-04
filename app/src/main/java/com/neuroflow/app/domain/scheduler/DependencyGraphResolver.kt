package com.neuroflow.app.domain.scheduler

import com.neuroflow.app.data.local.entity.GoalEntity
import com.neuroflow.app.data.local.entity.TaskEntity
import com.neuroflow.app.data.local.entity.dependencyIds
import com.neuroflow.app.domain.model.TaskStatus

/**
 * Shared deterministic dependency graph resolver for both Task-level and Goal-level dependencies.
 *
 * Guarantees:
 * - Zero circular dependency loops (cycle detection before saving + pre-flight cycle breaking for auto-schedule).
 * - Goal-level dependency propagation: if Goal B depends on an unfinished Goal A, all tasks in Goal B
 *   inherit Goal A's active tasks as prerequisites AND are treated as blocked until Goal A is accomplished.
 * - Transitive goal/task blocking explanations for clear UI badges.
 */
object DependencyGraphResolver {

    fun parseIdCsv(csv: String): List<String> =
        csv.split(",")
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()

    fun formatIdCsv(ids: Collection<String>): String =
        ids.map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
            .joinToString(",")

    /**
     * Returns true if adding edge [taskId] -> depends on [candidatePrereqId] would create a cycle.
     */
    fun wouldCreateTaskCycle(
        taskId: String,
        candidatePrereqId: String,
        allTasks: List<TaskEntity>
    ): Boolean {
        if (taskId.isBlank() || candidatePrereqId.isBlank()) return false
        if (taskId == candidatePrereqId) return true
        val depsById = allTasks.associate { it.id to it.dependencyIds().toSet() }
        val visited = mutableSetOf<String>()
        val stack = ArrayDeque<String>()
        stack.addLast(candidatePrereqId)
        while (stack.isNotEmpty()) {
            val current = stack.removeLast()
            if (current == taskId) return true
            if (visited.add(current)) {
                depsById[current].orEmpty().forEach { next -> stack.addLast(next) }
            }
        }
        return false
    }

    /**
     * Returns true if adding edge [goalId] -> depends on [candidatePrereqGoalId] would create a cycle.
     */
    fun wouldCreateGoalCycle(
        goalId: String,
        candidatePrereqGoalId: String,
        allGoals: List<GoalEntity>
    ): Boolean {
        if (goalId.isBlank() || candidatePrereqGoalId.isBlank()) return false
        if (goalId == candidatePrereqGoalId) return true
        val depsById = allGoals.associate { it.id to it.dependencyGoalIds().toSet() }
        val visited = mutableSetOf<String>()
        val stack = ArrayDeque<String>()
        stack.addLast(candidatePrereqGoalId)
        while (stack.isNotEmpty()) {
            val current = stack.removeLast()
            if (current == goalId) return true
            if (visited.add(current)) {
                depsById[current].orEmpty().forEach { next -> stack.addLast(next) }
            }
        }
        return false
    }

    /**
     * Returns all transitive unfinished (isActive == true) prerequisite goals for [goal].
     * Safe against malformed cycles in persisted data.
     */
    fun unfinishedPrerequisiteGoals(
        goal: GoalEntity,
        goalsById: Map<String, GoalEntity>
    ): List<GoalEntity> {
        val result = mutableListOf<GoalEntity>()
        val visited = mutableSetOf(goal.id)
        val queue = ArrayDeque<String>()
        goal.dependencyGoalIds().forEach { queue.addLast(it) }
        while (queue.isNotEmpty()) {
            val prereqId = queue.removeFirst()
            if (!visited.add(prereqId)) continue
            val prereqGoal = goalsById[prereqId] ?: continue
            if (prereqGoal.isActive) {
                result.add(prereqGoal)
            }
            prereqGoal.dependencyGoalIds().forEach { next ->
                if (next !in visited) queue.addLast(next)
            }
        }
        return result
    }

    /**
     * Returns all active task IDs that must finish before [task] can be worked on or scheduled,
     * combining:
     *  - Explicit task-level `dependsOnTaskIds`
     *  - Goal-level dependencies: all active tasks inside any unfinished prerequisite goal of [task.goalId]
     */
    fun effectiveActivePrerequisiteTaskIds(
        task: TaskEntity,
        allActiveTasks: List<TaskEntity>,
        goalsById: Map<String, GoalEntity>
    ): Set<String> {
        val activeIds = allActiveTasks.asSequence()
            .filter { it.status == TaskStatus.ACTIVE && it.isSchedulableUserTask() }
            .map { it.id }
            .toSet()

        val result = LinkedHashSet<String>()
        task.dependencyIds().forEach { depId ->
            if (depId != task.id && depId in activeIds) {
                result.add(depId)
            }
        }

        val goal = task.goalId?.let { goalsById[it] }
        if (goal != null) {
            val unfinishedPrereqGoalIds = unfinishedPrerequisiteGoals(goal, goalsById)
                .map { it.id }
                .toSet()
            if (unfinishedPrereqGoalIds.isNotEmpty()) {
                allActiveTasks.forEach { other ->
                    if (other.id != task.id &&
                        other.status == TaskStatus.ACTIVE &&
                        other.isSchedulableUserTask() &&
                        other.goalId in unfinishedPrereqGoalIds
                    ) {
                        result.add(other.id)
                    }
                }
            }
        }
        return result
    }

    /**
     * Returns true if [task] is currently blocked by an unfinished prerequisite task
     * OR an unfinished prerequisite goal (even if that prerequisite goal has 0 tasks created yet).
     */
    fun isTaskBlocked(
        task: TaskEntity,
        allActiveTasks: List<TaskEntity>,
        goalsById: Map<String, GoalEntity>
    ): Boolean {
        val activeTaskIds = allActiveTasks.asSequence()
            .filter { it.status == TaskStatus.ACTIVE && it.isSchedulableUserTask() }
            .map { it.id }
            .toSet()

        if (task.dependencyIds().any { it != task.id && it in activeTaskIds }) {
            return true
        }

        val goal = task.goalId?.let { goalsById[it] }
        if (goal != null && unfinishedPrerequisiteGoals(goal, goalsById).isNotEmpty()) {
            return true
        }

        return false
    }

    /**
     * Human-readable list of active blockers for UI badges (task names and prerequisite goal titles).
     */
    fun blockingLabels(
        task: TaskEntity,
        activeTasksById: Map<String, TaskEntity>,
        goalsById: Map<String, GoalEntity>
    ): List<String> {
        val labels = mutableListOf<String>()
        task.dependencyIds().forEach { depId ->
            val blocker = activeTasksById[depId]
            if (blocker != null && blocker.status == TaskStatus.ACTIVE) {
                labels.add(blocker.title)
            }
        }
        val goal = task.goalId?.let { goalsById[it] }
        if (goal != null) {
            unfinishedPrerequisiteGoals(goal, goalsById).forEach { prereqGoal ->
                labels.add("Goal: ${prereqGoal.title}")
            }
        }
        return labels.distinct()
    }

    /**
     * Pre-flight defensive sanitizer for Auto-Schedule: strips any cycle-closing edges
     * from a map of `taskId -> prerequisiteIds` so topological sorting and scheduling
     * can never deadlock or throw on corrupt/cyclic data.
     */
    fun sanitizeAcyclicPrerequisites(
        prereqsByTaskId: Map<String, Set<String>>
    ): Map<String, Set<String>> {
        val cleaned = prereqsByTaskId.mapValues { (id, deps) ->
            deps.filter { it != id }.toMutableSet()
        }.toMutableMap()

        val state = mutableMapOf<String, Int>() // 0=unvisited, 1=visiting, 2=done

        fun dfs(node: String) {
            state[node] = 1
            val deps = cleaned[node]?.toList().orEmpty()
            for (dep in deps) {
                if (dep !in cleaned) continue
                when (state[dep] ?: 0) {
                    1 -> cleaned[node]?.remove(dep) // Break cycle edge deterministically
                    0 -> dfs(dep)
                }
            }
            state[node] = 2
        }

        cleaned.keys.sorted().forEach { node ->
            if ((state[node] ?: 0) == 0) dfs(node)
        }
        return cleaned.mapValues { it.value.toSet() }
    }
}
