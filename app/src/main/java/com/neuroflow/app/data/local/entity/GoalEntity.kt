package com.neuroflow.app.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.neuroflow.app.domain.model.Priority
import java.util.UUID

@Entity(tableName = "goals")
data class GoalEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val title: String,
    val description: String = "",
    val targetDate: Long? = null,
    val identityStatement: String = "",
    val priority: Priority = Priority.MEDIUM,
    val tags: String = "",
    val completedTaskCount: Int = 0,
    val isActive: Boolean = true,
    val completedAt: Long? = null,
    val dependsOnGoalIds: String = "",
    val createdAt: Long = System.currentTimeMillis()
) {
    fun dependencyGoalIds(): List<String> =
        dependsOnGoalIds.split(",")
            .map { it.trim() }
            .filter { it.isNotBlank() && it != id }
            .distinct()
}

