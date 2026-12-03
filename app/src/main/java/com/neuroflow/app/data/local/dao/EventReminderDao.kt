package com.neuroflow.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.neuroflow.app.data.local.entity.EventReminderEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface EventReminderDao {

    @Query("SELECT * FROM event_reminders WHERE isCompleted = 0 ORDER BY eventDateMillis ASC, COALESCE(eventTimeMillis, 32400000) ASC")
    fun observeActiveReminders(): Flow<List<EventReminderEntity>>

    @Query("SELECT * FROM event_reminders ORDER BY isCompleted ASC, eventDateMillis ASC")
    fun observeAllReminders(): Flow<List<EventReminderEntity>>

    @Query("SELECT * FROM event_reminders WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): EventReminderEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(reminder: EventReminderEntity)

    @Query("UPDATE event_reminders SET isCompleted = :completed, updatedAt = :updatedAt WHERE id = :id")
    suspend fun setCompleted(id: String, completed: Boolean, updatedAt: Long = System.currentTimeMillis())

    @Query("DELETE FROM event_reminders WHERE id = :id")
    suspend fun deleteById(id: String)
}
