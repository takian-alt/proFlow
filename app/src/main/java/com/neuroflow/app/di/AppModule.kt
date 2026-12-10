package com.neuroflow.app.di

import android.content.Context
import android.content.pm.LauncherApps
import androidx.room.Room
import androidx.work.WorkManager
import com.neuroflow.app.data.local.MIGRATION_1_2
import com.neuroflow.app.data.local.MIGRATION_2_3
import com.neuroflow.app.data.local.MIGRATION_3_4
import com.neuroflow.app.data.local.MIGRATION_4_5
import com.neuroflow.app.data.local.MIGRATION_5_6
import com.neuroflow.app.data.local.MIGRATION_6_7
import com.neuroflow.app.data.local.MIGRATION_7_8
import com.neuroflow.app.data.local.MIGRATION_8_9
import com.neuroflow.app.data.local.MIGRATION_9_10
import com.neuroflow.app.data.local.MIGRATION_10_11
import com.neuroflow.app.data.local.MIGRATION_11_12
import com.neuroflow.app.data.local.MIGRATION_12_13
import com.neuroflow.app.data.local.MIGRATION_13_14
import com.neuroflow.app.data.local.MIGRATION_14_15
import com.neuroflow.app.data.local.MIGRATION_15_16
import com.neuroflow.app.data.local.MIGRATION_16_17
import com.neuroflow.app.data.local.MIGRATION_17_18
import com.neuroflow.app.data.local.MIGRATION_18_19
import com.neuroflow.app.data.local.MIGRATION_17_19
import com.neuroflow.app.data.local.MIGRATION_19_20
import com.neuroflow.app.data.local.MIGRATION_20_21
import com.neuroflow.app.data.local.MIGRATION_21_22
import com.neuroflow.app.data.local.MIGRATION_22_23
import com.neuroflow.app.data.local.MIGRATION_23_24
import com.neuroflow.app.data.local.MIGRATION_24_25
import com.neuroflow.app.data.local.MIGRATION_25_26
import com.neuroflow.app.data.local.MIGRATION_26_27
import com.neuroflow.app.data.local.MIGRATION_27_28
import com.neuroflow.app.data.local.MIGRATION_28_29
import com.neuroflow.app.data.local.MIGRATION_29_30
import com.neuroflow.app.data.local.MIGRATION_30_31
import com.neuroflow.app.data.local.MIGRATION_31_32
import com.neuroflow.app.data.local.MIGRATION_32_33
import com.neuroflow.app.data.local.MIGRATION_33_34
import com.neuroflow.app.data.local.NeuroFlowDatabase
import com.neuroflow.app.data.local.UserPreferencesDataStore
import com.neuroflow.app.data.local.seedBuiltInFlowPresetsSql
import com.neuroflow.app.data.local.dao.AppCategoryRuleDao
import com.neuroflow.app.data.local.dao.DailyAppUsageSnapshotDao
import com.neuroflow.app.data.local.dao.EnergyPredictionDao
import com.neuroflow.app.data.local.dao.FlowPresetDao
import com.neuroflow.app.data.local.dao.TimeActivityLogDao
import com.neuroflow.app.data.local.dao.EventReminderDao
import com.neuroflow.app.data.local.dao.FocusSessionDao
import com.neuroflow.app.data.local.dao.GoalDao
import com.neuroflow.app.data.local.dao.NoteDao
import com.neuroflow.app.data.local.dao.ProtectedSlotDao
import com.neuroflow.app.data.local.dao.QuickNoteDao
import com.neuroflow.app.data.local.dao.SleepLogDao
import com.neuroflow.app.data.local.dao.TaskDao
import com.neuroflow.app.data.local.dao.TaskMicroStepDao
import com.neuroflow.app.data.local.dao.TimeSessionDao
import com.neuroflow.app.data.local.dao.UlyssesContractDao
import com.neuroflow.app.data.local.dao.WoopDao
import com.neuroflow.app.data.repository.NoteRepository
import com.neuroflow.app.data.repository.UlyssesContractRepository
import com.neuroflow.app.data.repository.WoopRepository
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    @Provides
    @Singleton
    fun provideClock(): java.time.Clock = java.time.Clock.systemDefaultZone()

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): NeuroFlowDatabase {
        return Room.databaseBuilder(
            context,
            NeuroFlowDatabase::class.java,
            "neuroflow_database"
        )
            .addMigrations(
                MIGRATION_1_2,
                MIGRATION_2_3,
                MIGRATION_3_4,
                MIGRATION_4_5,
                MIGRATION_5_6,
                MIGRATION_6_7,
                MIGRATION_7_8,
                MIGRATION_8_9,
                MIGRATION_9_10,
                MIGRATION_10_11,
                MIGRATION_11_12,
                MIGRATION_12_13,
                MIGRATION_13_14,
                MIGRATION_14_15,
                MIGRATION_15_16,
                MIGRATION_16_17,
                MIGRATION_17_18,
                MIGRATION_18_19,
                MIGRATION_17_19,
                MIGRATION_19_20,
                MIGRATION_20_21,
                MIGRATION_21_22,
                MIGRATION_22_23,
                MIGRATION_23_24,
                MIGRATION_24_25,
                MIGRATION_25_26,
                MIGRATION_26_27,
                MIGRATION_27_28,
                MIGRATION_28_29,
                MIGRATION_29_30,
                MIGRATION_30_31,
                MIGRATION_31_32,
                MIGRATION_32_33,
                MIGRATION_33_34
            )
            .addCallback(object : androidx.room.RoomDatabase.Callback() {
                override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                    super.onCreate(db)
                    runCatching { seedBuiltInFlowPresetsSql(db) }
                }

                override fun onOpen(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                    super.onOpen(db)
                    db.execSQL("PRAGMA foreign_keys = ON;")
                    runCatching { seedBuiltInFlowPresetsSql(db) }
                }
            })
            .fallbackToDestructiveMigrationOnDowngrade()
            .build()
    }

    @Provides
    fun provideTaskDao(database: NeuroFlowDatabase): TaskDao = database.taskDao()

    @Provides
    fun provideTimeSessionDao(database: NeuroFlowDatabase): TimeSessionDao = database.timeSessionDao()

    @Provides
    fun provideTaskMicroStepDao(database: NeuroFlowDatabase): TaskMicroStepDao = database.taskMicroStepDao()

    @Provides
    fun provideFocusSessionDao(database: NeuroFlowDatabase): FocusSessionDao = database.focusSessionDao()

    @Provides
    fun provideQuickNoteDao(database: NeuroFlowDatabase): QuickNoteDao = database.quickNoteDao()

    @Provides
    fun provideProtectedSlotDao(database: NeuroFlowDatabase): ProtectedSlotDao = database.protectedSlotDao()

    @Provides
    fun provideGoalDao(database: NeuroFlowDatabase): GoalDao = database.goalDao()

    @Provides
    fun provideWoopDao(database: NeuroFlowDatabase): WoopDao = database.woopDao()

    @Provides
    fun provideUlyssesContractDao(database: NeuroFlowDatabase): UlyssesContractDao = database.ulyssesContractDao()

    @Provides
    fun provideSleepLogDao(database: NeuroFlowDatabase): SleepLogDao = database.sleepLogDao()

    @Provides
    fun provideEnergyPredictionDao(database: NeuroFlowDatabase): EnergyPredictionDao = database.energyPredictionDao()

    @Provides
    fun provideNoteDao(database: NeuroFlowDatabase): NoteDao = database.noteDao()

    @Provides
    fun provideEventReminderDao(database: NeuroFlowDatabase): EventReminderDao = database.eventReminderDao()

    @Provides
    fun provideTimeActivityLogDao(database: NeuroFlowDatabase): TimeActivityLogDao = database.timeActivityLogDao()

    @Provides
    fun provideDailyAppUsageSnapshotDao(database: NeuroFlowDatabase): DailyAppUsageSnapshotDao = database.dailyAppUsageSnapshotDao()

    @Provides
    fun provideAppCategoryRuleDao(database: NeuroFlowDatabase): AppCategoryRuleDao = database.appCategoryRuleDao()

    @Provides
    fun provideFlowPresetDao(database: NeuroFlowDatabase): FlowPresetDao = database.flowPresetDao()

    @Provides
    @Singleton
    fun provideNoteRepository(dao: NoteDao): NoteRepository = NoteRepository(dao)

    @Provides
    @Singleton
    fun provideWoopRepository(dao: WoopDao): WoopRepository = WoopRepository(dao)

    @Provides
    @Singleton
    fun provideUlyssesContractRepository(dao: UlyssesContractDao): UlyssesContractRepository = UlyssesContractRepository(dao)

    @Provides
    @Singleton
    fun provideUserPreferencesDataStore(
        @ApplicationContext context: Context,
        protectedSlotDao: ProtectedSlotDao,
        timeActivityLogDao: TimeActivityLogDao
    ): UserPreferencesDataStore = UserPreferencesDataStore(context, protectedSlotDao, timeActivityLogDao)

    @Provides
    @Singleton
    fun provideLauncherApps(@ApplicationContext context: Context): LauncherApps =
        context.getSystemService(Context.LAUNCHER_APPS_SERVICE) as LauncherApps

    @Provides
    @Singleton
    fun provideWorkManager(@ApplicationContext context: Context): WorkManager = WorkManager.getInstance(context)

    @Provides
    @Singleton
    fun providePassiveSleepSyncRepository(
        manager: com.neuroflow.app.data.repository.PassiveSleepSyncManager
    ): com.neuroflow.app.domain.repository.PassiveSleepSyncRepository = manager

    @Provides
    @Singleton
    fun provideMultiDayScheduleOrchestrator(
        schedulerService: com.neuroflow.app.domain.service.TaskSchedulerService,
        circadianEnergyService: com.neuroflow.app.domain.service.CircadianEnergyService,
        calendarSyncRepository: com.neuroflow.app.data.calendar.CalendarSyncRepository,
        sleepTelemetryRepository: com.neuroflow.app.data.sleep.SleepTelemetryRepository,
        preferencesDataStore: UserPreferencesDataStore
    ): com.neuroflow.app.domain.scheduler.MultiDayScheduleOrchestrator = com.neuroflow.app.domain.scheduler.MultiDayScheduleOrchestrator(
        schedulerService = schedulerService,
        circadianEnergyService = circadianEnergyService,
        calendarSyncRepository = calendarSyncRepository,
        sleepTelemetryRepository = sleepTelemetryRepository,
        preferencesDataStore = preferencesDataStore
    )
}
