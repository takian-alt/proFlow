package com.neuroflow.app.di

import com.neuroflow.app.domain.service.BehavioralSupportService
import com.neuroflow.app.domain.service.CircadianEnergyService
import com.neuroflow.app.domain.service.DefaultBehavioralSupportService
import com.neuroflow.app.domain.service.DefaultCircadianEnergyService
import com.neuroflow.app.domain.service.DefaultSmartTaskDecompositionService
import com.neuroflow.app.domain.service.DefaultTaskNaturalLanguageParser
import com.neuroflow.app.domain.service.DefaultTaskSchedulerService
import com.neuroflow.app.domain.service.SmartTaskDecompositionService
import com.neuroflow.app.domain.service.TaskNaturalLanguageParser
import com.neuroflow.app.domain.service.TaskSchedulerService
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class DomainServiceModule {

    @Binds
    @Singleton
    abstract fun bindCircadianEnergyService(
        impl: DefaultCircadianEnergyService
    ): CircadianEnergyService

    @Binds
    @Singleton
    abstract fun bindTaskSchedulerService(
        impl: DefaultTaskSchedulerService
    ): TaskSchedulerService

    @Binds
    @Singleton
    abstract fun bindTaskNaturalLanguageParser(
        impl: DefaultTaskNaturalLanguageParser
    ): TaskNaturalLanguageParser

    @Binds
    @Singleton
    abstract fun bindBehavioralSupportService(
        impl: DefaultBehavioralSupportService
    ): BehavioralSupportService

    @Binds
    @Singleton
    abstract fun bindSmartTaskDecompositionService(
        impl: DefaultSmartTaskDecompositionService
    ): SmartTaskDecompositionService

    @Binds
    @Singleton
    abstract fun bindGeminiAiOnlineService(
        impl: com.neuroflow.app.domain.service.DefaultGeminiAiOnlineService
    ): com.neuroflow.app.domain.service.GeminiAiOnlineService

    @Binds
    @Singleton
    abstract fun bindCalendarSyncRepository(
        impl: com.neuroflow.app.data.calendar.CalendarSyncDataSource
    ): com.neuroflow.app.data.calendar.CalendarSyncRepository

    @Binds
    @Singleton
    abstract fun bindSleepTelemetryRepository(
        impl: com.neuroflow.app.data.sleep.DefaultSleepTelemetryRepository
    ): com.neuroflow.app.data.sleep.SleepTelemetryRepository

    @Binds
    @Singleton
    abstract fun bindClockTicker(
        impl: com.neuroflow.app.domain.time.DefaultClockTicker
    ): com.neuroflow.app.domain.time.ClockTicker

    @Binds
    @Singleton
    abstract fun bindTimeUsageLedgerService(
        impl: com.neuroflow.app.domain.timeusage.DefaultTimeUsageLedgerService
    ): com.neuroflow.app.domain.timeusage.TimeUsageLedgerService
}
