package com.neuroflow.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.neuroflow.app.data.local.entity.AppCategoryRuleEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface AppCategoryRuleDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(rule: AppCategoryRuleEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(rules: List<AppCategoryRuleEntity>)

    @Query("SELECT * FROM app_category_rules ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<AppCategoryRuleEntity>>

    @Query("SELECT * FROM app_category_rules ORDER BY updatedAt DESC")
    suspend fun getAll(): List<AppCategoryRuleEntity>

    @Query("SELECT * FROM app_category_rules WHERE packageName = :packageName LIMIT 1")
    suspend fun getByPackage(packageName: String): AppCategoryRuleEntity?

    @Query("DELETE FROM app_category_rules WHERE packageName = :packageName")
    suspend fun deleteByPackage(packageName: String)

    @Query("DELETE FROM app_category_rules")
    suspend fun deleteAll()
}
