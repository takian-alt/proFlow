package com.neuroflow.app.presentation.logtime

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.neuroflow.app.data.local.UserPreferencesDataStore
import com.neuroflow.app.data.local.entity.AppCategoryRuleEntity
import com.neuroflow.app.data.local.entity.DailyAppUsageSnapshotEntity
import com.neuroflow.app.data.local.entity.TaskEntity
import com.neuroflow.app.data.local.entity.TimeActivityLogEntity
import com.neuroflow.app.data.repository.SessionRepository
import com.neuroflow.app.data.repository.TaskRepository
import com.neuroflow.app.data.repository.TimeActivityLogRepository
import com.neuroflow.app.domain.timeusage.SavedTimeBlockRequest
import com.neuroflow.app.domain.timeusage.TimeBlockPersistenceCoordinator
import com.neuroflow.app.domain.timeusage.TimeBucket
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class LogTimeUiState(
    val allActiveTasks: List<TaskEntity> = emptyList(),
    val completedTasks: List<TaskEntity> = emptyList(),
    val recentActivityLogs: List<TimeActivityLogEntity> = emptyList(),
    val appUsageSnapshots: List<DailyAppUsageSnapshotEntity> = emptyList(),
    val appCategoryRules: List<AppCategoryRuleEntity> = emptyList(),
    val distractingPackages: Set<String> = emptySet(),
    val feedbackMessage: String? = null
) {
    val allTasks: List<TaskEntity>
        get() = allActiveTasks + completedTasks
}

@HiltViewModel
class LogTimeViewModel @Inject constructor(
    private val taskRepository: TaskRepository,
    private val sessionRepository: SessionRepository,
    private val preferencesDataStore: UserPreferencesDataStore,
    private val timeActivityLogRepository: TimeActivityLogRepository? = null,
    private val persistenceCoordinator: TimeBlockPersistenceCoordinator? = null
) : ViewModel() {

    private val _feedbackMessage = MutableStateFlow<String?>(null)

    val uiState: StateFlow<LogTimeUiState> = combine(
        combine(
            taskRepository.observeActiveTasks(),
            taskRepository.observeCompletedTasks()
        ) { active, completed -> active to completed },
        timeActivityLogRepository?.observeAllLogs() ?: flowOf(emptyList()),
        timeActivityLogRepository?.observeAllSnapshots() ?: flowOf(emptyList()),
        timeActivityLogRepository?.observeAllAppRules() ?: flowOf(emptyList()),
        combine(
            preferencesDataStore.preferencesFlow,
            _feedbackMessage
        ) { prefs, msg -> prefs.distractingPackages to msg }
    ) { (active, completed), logs, snapshots, rules, (distracting, msg) ->
        LogTimeUiState(
            allActiveTasks = active,
            completedTasks = completed,
            recentActivityLogs = logs
                .filter { it.status == TimeActivityLogEntity.STATUS_LOGGED }
                .sortedByDescending { it.endedAt }
                .take(30),
            appUsageSnapshots = snapshots,
            appCategoryRules = rules,
            distractingPackages = distracting,
            feedbackMessage = msg
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = LogTimeUiState()
    )

    fun saveTimeBlock(request: SavedTimeBlockRequest) {
        viewModelScope.launch {
            val msg = persistenceCoordinator?.saveTimeBlock(request)
                ?: "Logged ${request.durationMinutes}m"
            _feedbackMessage.value = msg
        }
    }

    fun deleteTimeBlock(editLogId: String?, editSessionId: String?) {
        viewModelScope.launch {
            val msg = persistenceCoordinator?.deleteTimeBlock(editLogId, editSessionId)
                ?: "Deleted"
            _feedbackMessage.value = msg
        }
    }

    fun logTimeOnly(task: TaskEntity, manualMinutes: Float) {
        val now = System.currentTimeMillis()
        val mins = manualMinutes.toInt().coerceAtLeast(1)
        saveTimeBlock(
            SavedTimeBlockRequest(
                bucket = TimeBucket.DEEP_FOCUS,
                subtype = "TASK_FOCUS",
                label = task.title,
                startedAt = now - mins * 60_000L,
                endedAt = now,
                taskId = task.id
            )
        )
    }

    fun clearFeedback() {
        _feedbackMessage.value = null
    }
}
