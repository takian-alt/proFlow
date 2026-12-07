package com.neuroflow.app.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * User-learned 1-tap classification rule mapping an Android package to a Time Usage bucket
 * ("DEEP_FOCUS", "LIFE_ROUTINE", "WASTED_LEAK", or "IGNORED").
 */
@Entity(tableName = "app_category_rules")
data class AppCategoryRuleEntity(
    @PrimaryKey val packageName: String,
    val appLabel: String,
    val bucket: String, // "DEEP_FOCUS", "LIFE_ROUTINE", "WASTED_LEAK", "IGNORED"
    val updatedAt: Long = System.currentTimeMillis()
)
