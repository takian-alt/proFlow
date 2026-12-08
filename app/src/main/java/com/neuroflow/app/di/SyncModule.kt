package com.neuroflow.app.di

import android.content.Context
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreSettings
import com.google.firebase.firestore.MemoryCacheSettings
import com.neuroflow.app.R
import com.neuroflow.app.data.local.NeuroFlowDatabase
import com.neuroflow.app.data.local.UserPreferencesDataStore
import com.neuroflow.app.data.local.dao.AppCategoryRuleDao
import com.neuroflow.app.data.local.dao.DailyAppUsageSnapshotDao
import com.neuroflow.app.data.local.dao.EnergyPredictionDao
import com.neuroflow.app.data.local.dao.EventReminderDao
import com.neuroflow.app.data.local.dao.FlowPresetDao
import com.neuroflow.app.data.local.dao.FocusSessionDao
import com.neuroflow.app.data.local.dao.GoalDao
import com.neuroflow.app.data.local.dao.NoteDao
import com.neuroflow.app.data.local.dao.ProtectedSlotDao
import com.neuroflow.app.data.local.dao.QuickNoteDao
import com.neuroflow.app.data.local.dao.SleepLogDao
import com.neuroflow.app.data.local.dao.TaskDao
import com.neuroflow.app.data.local.dao.TaskMicroStepDao
import com.neuroflow.app.data.local.dao.TimeActivityLogDao
import com.neuroflow.app.data.local.dao.TimeSessionDao
import com.neuroflow.app.data.local.dao.UlyssesContractDao
import com.neuroflow.app.data.local.dao.WoopDao
import com.neuroflow.app.data.sync.CloudBackupManager
import com.neuroflow.app.data.sync.FirestoreBackupRepository
import com.neuroflow.app.data.sync.GoogleSignInManager
import com.neuroflow.app.feature.hyperfocus.data.HyperFocusSessionDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object SyncModule {

    @Provides
    @Singleton
    fun provideFirebaseAuth(): FirebaseAuth = FirebaseAuth.getInstance()

    @Provides
    @Singleton
    fun provideFirebaseFirestore(@ApplicationContext context: Context): FirebaseFirestore {
        val databaseId = context.getString(R.string.firestore_database_id).trim()
        require(databaseId.isNotBlank()) { "R.string.firestore_database_id must not be blank" }
        val instance = if (databaseId == "(default)") {
            FirebaseFirestore.getInstance()
        } else {
            FirebaseFirestore.getInstance(databaseId)
        }
        // Room/DataStore is already the offline source of truth; memory-only cache avoids
        // stale disk cache / queued write deadlocks after database switches or failed syncs.
        runCatching {
            instance.firestoreSettings = FirebaseFirestoreSettings.Builder()
                .setLocalCacheSettings(MemoryCacheSettings.newBuilder().build())
                .build()
        }
        return instance
    }

    @Provides
    @Singleton
    fun provideGoogleSignInManager(auth: FirebaseAuth): GoogleSignInManager =
        GoogleSignInManager(auth)

    @Provides
    @Singleton
    fun provideFirestoreBackupRepository(
        @ApplicationContext context: Context,
        firestore: FirebaseFirestore,
        auth: FirebaseAuth
    ): FirestoreBackupRepository {
        val databaseId = context.getString(R.string.firestore_database_id).trim()
            .ifBlank { "(default)" }
        return FirestoreBackupRepository(
            firestore = firestore,
            auth = auth,
            databaseId = databaseId
        )
    }

    @Provides
    @Singleton
    fun provideCloudBackupManager(
        taskDao: TaskDao,
        goalDao: GoalDao,
        timeSessionDao: TimeSessionDao,
        woopDao: WoopDao,
        ulyssesContractDao: UlyssesContractDao,
        sleepLogDao: SleepLogDao,
        energyPredictionDao: EnergyPredictionDao,
        hyperFocusSessionDao: HyperFocusSessionDao,
        noteDao: NoteDao,
        firestoreRepo: FirestoreBackupRepository,
        signInManager: GoogleSignInManager,
        preferencesDataStore: UserPreferencesDataStore,
        @ApplicationContext context: Context,
        protectedSlotDao: ProtectedSlotDao,
        taskMicroStepDao: TaskMicroStepDao,
        quickNoteDao: QuickNoteDao,
        focusSessionDao: FocusSessionDao,
        database: NeuroFlowDatabase,
        eventReminderDao: EventReminderDao,
        timeActivityLogDao: TimeActivityLogDao,
        dailyAppUsageSnapshotDao: DailyAppUsageSnapshotDao,
        appCategoryRuleDao: AppCategoryRuleDao,
        flowPresetDao: FlowPresetDao
    ): CloudBackupManager = CloudBackupManager(
        taskDao = taskDao,
        goalDao = goalDao,
        timeSessionDao = timeSessionDao,
        woopDao = woopDao,
        ulyssesContractDao = ulyssesContractDao,
        sleepLogDao = sleepLogDao,
        energyPredictionDao = energyPredictionDao,
        hyperFocusSessionDao = hyperFocusSessionDao,
        noteDao = noteDao,
        firestoreRepo = firestoreRepo,
        signInManager = signInManager,
        preferencesDataStore = preferencesDataStore,
        context = context,
        protectedSlotDao = protectedSlotDao,
        taskMicroStepDao = taskMicroStepDao,
        quickNoteDao = quickNoteDao,
        focusSessionDao = focusSessionDao,
        database = database,
        eventReminderDao = eventReminderDao,
        timeActivityLogDao = timeActivityLogDao,
        dailyAppUsageSnapshotDao = dailyAppUsageSnapshotDao,
        appCategoryRuleDao = appCategoryRuleDao,
        flowPresetDao = flowPresetDao
    )
}
