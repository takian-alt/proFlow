package com.neuroflow.app.data.repository

import androidx.work.WorkManager
import com.neuroflow.app.data.local.dao.EventReminderDao
import com.neuroflow.app.data.local.entity.EventReminderEntity
import com.neuroflow.app.worker.EventReminderWorker
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class EventReminderRepository @Inject constructor(
    private val dao: EventReminderDao,
    private val workManager: WorkManager
) {
    fun observeActiveReminders(): Flow<List<EventReminderEntity>> = dao.observeActiveReminders()

    fun observeAllReminders(): Flow<List<EventReminderEntity>> = dao.observeAllReminders()

    suspend fun saveReminder(reminder: EventReminderEntity) {
        val updated = reminder.copy(updatedAt = System.currentTimeMillis())
        dao.upsert(updated)
        EventReminderWorker.scheduleAlerts(workManager, updated)
    }

    suspend fun markCompleted(id: String, completed: Boolean = true) {
        dao.setCompleted(id, completed)
        if (completed) {
            EventReminderWorker.cancelAlerts(workManager, id)
        } else {
            dao.getById(id)?.let { EventReminderWorker.scheduleAlerts(workManager, it) }
        }
    }

    suspend fun deleteReminder(id: String) {
        EventReminderWorker.cancelAlerts(workManager, id)
        dao.deleteById(id)
    }
}
