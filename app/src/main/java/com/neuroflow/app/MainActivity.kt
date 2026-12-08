package com.neuroflow.app

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.app.NotificationManagerCompat
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import kotlinx.coroutines.flow.distinctUntilChanged
import com.neuroflow.app.data.local.UserPreferencesDataStore
import com.neuroflow.app.data.local.entity.TaskEntity
import com.neuroflow.app.data.local.entity.startOfLocalDay
import com.neuroflow.app.data.local.entity.startOfNextLocalDay
import com.neuroflow.app.data.local.entity.effectiveScheduledDateMillis
import com.neuroflow.app.data.local.entity.resolveScheduledEpochMillis
import com.neuroflow.app.data.local.entity.dependencyIds
import com.neuroflow.app.data.repository.TaskRepository
import com.neuroflow.app.domain.engine.AutonomyNudgeEngine
import com.neuroflow.app.domain.engine.FreshStartEngine
import com.neuroflow.app.domain.model.AppColorScheme
import com.neuroflow.app.domain.model.Quadrant
import com.neuroflow.app.domain.model.TaskStatus
import com.neuroflow.app.domain.repository.SleepPressureRepository
import android.content.pm.PackageManager
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.platform.testTag
import androidx.core.content.ContextCompat
import com.neuroflow.app.domain.flow.FlowPresetRepository
import com.neuroflow.app.domain.flow.UnifiedNextActionSelector
import com.neuroflow.app.presentation.common.GoalPeriod
import com.neuroflow.app.presentation.common.TopGoalsRefillCard
import com.neuroflow.app.presentation.v2.navigation.NeuroFlowAppV2
import com.neuroflow.app.presentation.common.NewChapterCard
import com.neuroflow.app.presentation.v2.theme.NeuroFlowThemeV2
import com.neuroflow.app.presentation.onboarding.OnboardingScreen
import com.neuroflow.app.worker.AutonomyNudgeWorker
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject lateinit var preferencesDataStore: UserPreferencesDataStore
    @Inject lateinit var taskRepository: TaskRepository
    @Inject lateinit var sleepPressureRepository: SleepPressureRepository
    @Inject lateinit var goalRepository: com.neuroflow.app.data.repository.GoalRepository
    @Inject lateinit var flowPresetRepository: FlowPresetRepository
    @Inject lateinit var unifiedNextActionSelector: UnifiedNextActionSelector

    private var initialFocusTaskId by mutableStateOf<String?>(null)
    private var initialWoopTaskId by mutableStateOf<String?>(null)
    private var initialGuideOpen by mutableStateOf(false)
    private var initialNewTaskOpen by mutableStateOf(false)
    private var initialScheduleOpen by mutableStateOf(false)
    private var isResolvingFocusTask by mutableStateOf(false)
    private var isResolvingWoopTask by mutableStateOf(false)

    private val requestNotificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { /* best effort */ }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)  // Update the intent so onCreate can also handle it
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent) {
        val taskId = (intent.getStringExtra("taskId")
            ?: intent.getStringExtra("task_id")
            ?: intent.getStringExtra("extra_task_id"))?.takeIf { it.isNotBlank() }
        val notificationId = intent.getIntExtra("notificationId", Int.MIN_VALUE)
        if (notificationId != Int.MIN_VALUE) {
            NotificationManagerCompat.from(this).cancel(notificationId)
        }
        val openWoop = intent.getBooleanExtra("openWoop", false)
        val action = intent.action

        // Clean up intent to prevent stale action/extras from re-triggering on configuration changes (BUG-311, BUG-435)
        intent.action = null
        intent.removeExtra("taskId")
        intent.removeExtra("task_id")
        intent.removeExtra("extra_task_id")
        intent.removeExtra("openWoop")
        intent.removeExtra("notificationId")

        if (action == null && !taskId.isNullOrBlank()) {
            if (openWoop) {
                initialWoopTaskId = taskId
            } else {
                initialFocusTaskId = taskId
            }
            return
        }
        when (action) {
            "com.procus.ACTION_OPEN_NEW_TASK", "com.neuroflow.app.ACTION_OPEN_NEW_TASK" -> {
                initialNewTaskOpen = true
                return
            }
            "com.procus.ACTION_OPEN_FOCUS", "com.neuroflow.app.ACTION_OPEN_FOCUS" -> {
                if (!taskId.isNullOrBlank()) {
                    if (openWoop) {
                        initialWoopTaskId = taskId
                    } else {
                        initialFocusTaskId = taskId
                    }
                } else {
                    resolveDefaultFocusTask(openWoop = openWoop)
                }
                return
            }
            "com.procus.ACTION_START_QUICK_FLOW", "com.neuroflow.app.ACTION_START_QUICK_FLOW" -> {
                initialFocusTaskId = TaskEntity.TASK_UNTRACKED_FOCUS
                return
            }
            "com.procus.ACTION_OPEN_GUIDE", "com.neuroflow.app.ACTION_OPEN_GUIDE" -> {
                initialGuideOpen = true
                return
            }
            "com.procus.ACTION_OPEN_SCHEDULE", "com.neuroflow.app.ACTION_OPEN_SCHEDULE" -> {
                initialScheduleOpen = true
                return
            }
            "RESCHEDULE_NUDGE", "com.procus.ACTION_RESCHEDULE_NUDGE", "com.neuroflow.app.ACTION_RESCHEDULE_NUDGE" -> {
                if (taskId == null) return
                val uniqueWorkName = AutonomyNudgeEngine.uniqueWorkName(taskId)
                // Re-enqueue AutonomyNudgeWorker with 1-hour delay
                val request = OneTimeWorkRequestBuilder<AutonomyNudgeWorker>()
                    .setInitialDelay(1, TimeUnit.HOURS)
                    .setInputData(workDataOf("taskId" to taskId))
                    .addTag(AutonomyNudgeEngine.workTag(taskId))
                    .addTag(AutonomyNudgeEngine.globalTag())
                    .build()
                WorkManager.getInstance(this).enqueueUniqueWork(
                    uniqueWorkName,
                    ExistingWorkPolicy.REPLACE,
                    request
                )
            }
            "WOOP_REFLECT", "com.procus.ACTION_WOOP_REFLECT", "com.neuroflow.app.ACTION_WOOP_REFLECT" -> {
                if (!taskId.isNullOrBlank()) {
                    initialWoopTaskId = taskId
                } else {
                    resolveDefaultFocusTask(openWoop = true)
                }
            }
            else -> {
                if (!taskId.isNullOrBlank()) {
                    if (openWoop) {
                        initialWoopTaskId = taskId
                    } else {
                        initialFocusTaskId = taskId
                    }
                }
            }
        }
    }

    private fun resolveDefaultFocusTask(openWoop: Boolean = false) {
        isResolvingFocusTask = true
        isResolvingWoopTask = openWoop
        lifecycleScope.launch {
            try {
                val now = System.currentTimeMillis()
                val activeTasks = taskRepository.getActiveTasks()
                val prefs = preferencesDataStore.preferencesFlow.first()
                val selection = unifiedNextActionSelector.selectNextActions(
                    allActiveTasks = activeTasks,
                    prefs = prefs,
                    nowMillis = now
                )
                val firstTask = selection.recommendedTask
                if (firstTask != null) {
                    if (openWoop) {
                        initialWoopTaskId = firstTask.id
                    } else {
                        initialFocusTaskId = firstTask.id
                    }
                } else {
                    initialFocusTaskId = "tab_focus"
                }
            } catch (e: Exception) {
                initialFocusTaskId = "tab_focus"
            } finally {
                isResolvingFocusTask = false
                isResolvingWoopTask = false
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("saved_focus_task_id", initialFocusTaskId)
        outState.putString("saved_woop_task_id", initialWoopTaskId)
        outState.putBoolean("saved_guide_open", initialGuideOpen)
        outState.putBoolean("saved_schedule_open", initialScheduleOpen)
        outState.putBoolean("saved_new_task_open", initialNewTaskOpen)
        outState.putBoolean("saved_resolving_focus_task", isResolvingFocusTask)
        outState.putBoolean("saved_resolving_woop_task", isResolvingWoopTask)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lifecycleScope.launch {
            goalRepository.checkAndMigrateLegacyGoals()
        }
        enableEdgeToEdge()

        val isFromHistory = (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0
        val isMainLauncher = intent.action == Intent.ACTION_MAIN && intent.categories?.contains(Intent.CATEGORY_LAUNCHER) == true
        val hasPendingAction = !isFromHistory && (!isMainLauncher && !intent.action.isNullOrBlank() || intent.hasExtra("taskId") || intent.hasExtra("task_id") || intent.hasExtra("extra_task_id"))
        if (hasPendingAction) {
            handleIntent(intent)
        } else if (savedInstanceState != null) {
            initialFocusTaskId = savedInstanceState.getString("saved_focus_task_id")
            initialWoopTaskId = savedInstanceState.getString("saved_woop_task_id")
            initialGuideOpen = savedInstanceState.getBoolean("saved_guide_open", false)
            initialScheduleOpen = savedInstanceState.getBoolean("saved_schedule_open", false)
            initialNewTaskOpen = savedInstanceState.getBoolean("saved_new_task_open", false)
            val wasResolving = savedInstanceState.getBoolean("saved_resolving_focus_task", false)
            val wasResolvingWoop = savedInstanceState.getBoolean("saved_resolving_woop_task", false)
            if (wasResolving && initialFocusTaskId == null && initialWoopTaskId == null) {
                resolveDefaultFocusTask(openWoop = wasResolvingWoop)
            } else {
                isResolvingFocusTask = false
                isResolvingWoopTask = false
            }
        }

        setContent {
            val preferencesFlow = remember(preferencesDataStore) {
                preferencesDataStore.preferencesFlow.distinctUntilChanged { old, new ->
                    old.theme == new.theme &&
                    old.colorScheme == new.colorScheme &&
                    old.dynamicColorEnabled == new.dynamicColorEnabled &&
                    old.amoledDarkEnabled == new.amoledDarkEnabled &&
                    old.onboardingCompleted == new.onboardingCompleted &&
                    old.lastAppOpenMillis == new.lastAppOpenMillis &&
                    old.dailyStreak == new.dailyStreak &&
                    old.lastActiveDate == new.lastActiveDate &&
                    old.lastFreshStartShownWeek == new.lastFreshStartShownWeek &&
                    old.lastFreshStartShownYear == new.lastFreshStartShownYear &&
                    old.yearlyGoals == new.yearlyGoals &&
                    old.weeklyGoals == new.weeklyGoals &&
                    old.lastYearlyGoalHandledYear == new.lastYearlyGoalHandledYear &&
                    old.lastWeeklyGoalHandledWeek == new.lastWeeklyGoalHandledWeek &&
                    old.firstAppOpenMillis == new.firstAppOpenMillis &&
                    old.firstWinCompleted == new.firstWinCompleted &&
                    old.notificationPrePrimerShown == new.notificationPrePrimerShown &&
                    old.activePresetId == new.activePresetId
                }
            }
            val preferences by preferencesFlow.collectAsState(initial = null)
            val scope = rememberCoroutineScope()
            // Track whether fresh-start card has been handled this session (persisted across rotation - BUG-311)
            var freshStartHandled by rememberSaveable { mutableStateOf(false) }
            // Track whether goals refill has been handled this session (skip = session-only, persisted across rotation - BUG-311)
            var yearlyGoalHandled by rememberSaveable { mutableStateOf(false) }
            var weeklyGoalHandled by rememberSaveable { mutableStateOf(false) }

            val pendingDirectIntent = initialFocusTaskId != null ||
                initialWoopTaskId != null ||
                initialGuideOpen ||
                initialScheduleOpen ||
                initialNewTaskOpen ||
                isResolvingFocusTask
            var directIntentSessionHandled by rememberSaveable { mutableStateOf(pendingDirectIntent) }
            LaunchedEffect(pendingDirectIntent) {
                if (pendingDirectIntent && !directIntentSessionHandled) {
                    directIntentSessionHandled = true
                }
            }
            val hasDirectIntent = pendingDirectIntent || directIntentSessionHandled

            val isDark = when (preferences?.theme) {
                com.neuroflow.app.domain.model.AppTheme.DARK -> true
                com.neuroflow.app.domain.model.AppTheme.LIGHT -> false
                else -> androidx.compose.foundation.isSystemInDarkTheme()
            }
            NeuroFlowThemeV2(
                darkTheme = isDark,
                amoledDark = preferences?.amoledDarkEnabled ?: false,
                dynamicColor = preferences?.dynamicColorEnabled ?: false,
                colorScheme = preferences?.colorScheme ?: AppColorScheme.NORDIC_INK
            ) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    val prefs = preferences
                    when {
                        // Still loading — render nothing to avoid flash
                        prefs == null -> Unit
                        // First launch — show onboarding
                        !prefs.onboardingCompleted -> OnboardingScreen(
                            onComplete = { data ->
                                scope.launch {
                                    // Bug 6 Fix (ADR-025): Delegate directly to MEQChronotypeDetector to prevent peak window contradiction
                                    val chronotype = try {
                                        com.neuroflow.app.domain.engine.MEQChronotypeDetector.Chronotype.valueOf(data.manualChronotype)
                                    } catch (e: Exception) {
                                        com.neuroflow.app.domain.engine.MEQChronotypeDetector.Chronotype.INTERMEDIATE
                                    }
                                    val (peakStart, peakEnd) = com.neuroflow.app.domain.engine.MEQChronotypeDetector.baselinePeakWindow(chronotype)
                                    val now = System.currentTimeMillis()
                                    preferencesDataStore.updatePreferences { it.copy(
                                        identityLabel      = data.identityLabel,
                                        topGoal            = data.topGoal,
                                        wakeUpHour         = data.wakeUpHour,
                                        sleepHour          = if (data.sleepHour >= 24) data.sleepHour % 24 else data.sleepHour,
                                        peakEnergyStart    = peakStart,
                                        peakEnergyEnd      = peakEnd,
                                        manualChronotype   = data.manualChronotype,
                                        onboardingCompleted = true,
                                        onboardingCompletedAtMillis = now,
                                        firstWinCompleted  = false,
                                        firstAppOpenMillis = if (it.firstAppOpenMillis == 0L) now else it.firstAppOpenMillis
                                    )}
                                    flowPresetRepository.applyPreset(data.selectedPresetId)
                                    // Insert the "first task" as a DO_FIRST task if provided, using inference
                                    if (data.firstTask.isNotBlank()) {
                                        val inferred = com.neuroflow.app.domain.inference.TaskInferenceEngine.inferFromInput(data.firstTask)
                                        taskRepository.insert(
                                            TaskEntity(
                                                title                   = inferred.sanitizedTitle.ifBlank { data.firstTask.trim() },
                                                estimatedDurationMinutes = inferred.durationMinutes,
                                                energyLevel             = inferred.energyDemand,
                                                taskType                = inferred.taskType,
                                                tags                    = inferred.contextTags.joinToString(","),
                                                contextTag              = inferred.contextTags.firstOrNull().orEmpty(),
                                                priority                = inferred.priority,
                                                scheduledDate           = inferred.scheduledDate,
                                                scheduledTime           = inferred.scheduledTime,
                                                deadlineDate            = inferred.deadlineDate ?: inferred.scheduledDate,
                                                deadlineTime            = inferred.deadlineTime ?: inferred.scheduledTime,
                                                quadrant                = Quadrant.DO_FIRST,
                                                impactScore             = 70,
                                                isFrog                  = true
                                            )
                                        )
                                        if (inferred.contextTags.isNotEmpty()) {
                                            preferencesDataStore.mergeTagCatalog(inferred.contextTags)
                                        }
                                    }
                                }
                            }
                        )
                        // Fresh-start check — suppress until user has completed their first win
                        run {
                            prefs.firstWinCompleted && !hasDirectIntent && !freshStartHandled && FreshStartEngine.isFreshStart(
                                nowMillis = System.currentTimeMillis(),
                                lastOpenMillis = prefs.lastAppOpenMillis,
                                dailyStreak = prefs.dailyStreak,
                                lastActiveDate = prefs.lastActiveDate,
                                lastFreshStartShownWeek = prefs.lastFreshStartShownWeek,
                                lastFreshStartShownYear = prefs.lastFreshStartShownYear
                            )
                        } -> NewChapterCard(
                            onConfirm = { intent ->
                                freshStartHandled = true
                                scope.launch {
                                    val now = System.currentTimeMillis()
                                    val anchorRef = FreshStartEngine.sundayWeekAnchorMillis(now)
                                    val isoWeek = FreshStartEngine.isoWeekNumber(anchorRef)
                                    val isoYear = FreshStartEngine.isoYear(anchorRef)
                                    preferencesDataStore.updatePreferences { p ->
                                        p.copy(
                                            weeklyIntent = intent,
                                            weeklyIntentIsoWeek = isoWeek,
                                            weeklyIntentIsoYear = isoYear,
                                            lastFreshStartShownWeek = isoWeek,
                                            lastFreshStartShownYear = isoYear,
                                            lastAppOpenMillis = now
                                        )
                                    }
                                }
                            },
                            onDismiss = {
                                freshStartHandled = true
                                scope.launch {
                                    val now = System.currentTimeMillis()
                                    val anchorRef = FreshStartEngine.sundayWeekAnchorMillis(now)
                                    val isoWeek = FreshStartEngine.isoWeekNumber(anchorRef)
                                    val isoYear = FreshStartEngine.isoYear(anchorRef)
                                    preferencesDataStore.updatePreferences { p ->
                                        p.copy(
                                            lastFreshStartShownWeek = isoWeek,
                                            lastFreshStartShownYear = isoYear,
                                            lastAppOpenMillis = now
                                        )
                                    }
                                }
                            }
                        )
                        // Normal app
                        else -> {
                            // Update lastAppOpenMillis on normal launch inside LaunchedEffect to prevent side effects in composition
                            LaunchedEffect(Unit) {
                                if (!freshStartHandled) {
                                    freshStartHandled = true
                                    preferencesDataStore.updatePreferences { p ->
                                        p.copy(
                                            lastAppOpenMillis = System.currentTimeMillis(),
                                            firstAppOpenMillis = if (p.firstAppOpenMillis == 0L) {
                                                if (p.onboardingCompleted) {
                                                    System.currentTimeMillis() - 7L * 24 * 60 * 60 * 1000L
                                                } else {
                                                    System.currentTimeMillis()
                                                }
                                            } else {
                                                p.firstAppOpenMillis
                                            }
                                        )
                                    }
                                }
                            }
                            // Compute once per composition — stable within a session
                            val nowMillis = remember { System.currentTimeMillis() }
                            val weekAnchorMillis = remember(nowMillis) { FreshStartEngine.sundayWeekAnchorMillis(nowMillis) }
                            val currentYear = remember(weekAnchorMillis) { FreshStartEngine.isoYear(weekAnchorMillis) }
                            val currentWeek = remember(weekAnchorMillis) { FreshStartEngine.isoWeekNumber(weekAnchorMillis) }
                            val yearWeekKey = currentYear * 100 + currentWeek
                            val activeGoals by goalRepository.observeActiveGoals().collectAsState(initial = emptyList())
                            val activeYearlyGoalTitles = remember(activeGoals) {
                                activeGoals.filter { it.description == "Yearly Objective" }
                                    .map { it.title }.filter { it.isNotBlank() }
                            }
                            val activeWeeklyGoalTitles = remember(activeGoals) {
                                activeGoals.filter { it.description == "Weekly Objective" || (it.description != "Yearly Objective" && it.description.isBlank()) }
                                    .map { it.title }.filter { it.isNotBlank() }
                            }
                            val needsYearlyRefill = prefs.firstWinCompleted && !hasDirectIntent && !yearlyGoalHandled &&
                                (prefs.lastYearlyGoalHandledYear != currentYear)
                            val needsWeeklyRefill = prefs.firstWinCompleted && !hasDirectIntent && !weeklyGoalHandled && !needsYearlyRefill &&
                                (prefs.lastWeeklyGoalHandledWeek != yearWeekKey)

                            when {
                                needsYearlyRefill -> TopGoalsRefillCard(
                                    period = GoalPeriod.YEARLY,
                                    existingGoals = activeYearlyGoalTitles.ifEmpty { prefs.yearlyGoals },
                                    onConfirm = { goals ->
                                        yearlyGoalHandled = true
                                        scope.launch {
                                            val existingGoals = goalRepository.getActiveGoals()
                                            val existingYearlyGoals = existingGoals.filter { it.description == "Yearly Objective" }
                                            val validGoals = goals.filter { it.isNotBlank() }
                                                .distinctBy { it.trim().lowercase() }
                                            val validLowerSet = validGoals.map { it.trim().lowercase() }.toSet()
                                            // Reconcile and delete removed yearly goals in Room without wiping weekly goals (BUG-180)
                                            existingYearlyGoals.forEach { existing ->
                                                if (existing.title.trim().lowercase() !in validLowerSet) {
                                                    goalRepository.delete(existing)
                                                }
                                            }
                                            val existingTitles = existingYearlyGoals.map { it.title.trim().lowercase() }.toSet()
                                            validGoals.forEach { title ->
                                                val lower = title.trim().lowercase()
                                                if (lower !in existingTitles) {
                                                    goalRepository.insert(
                                                        com.neuroflow.app.data.local.entity.GoalEntity(
                                                            title = title.trim(),
                                                            description = "Yearly Objective"
                                                        )
                                                    )
                                                }
                                            }
                                            preferencesDataStore.setLastYearlyGoalHandledYear(currentYear)
                                        }
                                    },
                                    onSkip = {
                                        yearlyGoalHandled = true
                                        scope.launch {
                                            preferencesDataStore.setLastYearlyGoalHandledYear(currentYear)
                                        }
                                    }
                                )
                                needsWeeklyRefill -> TopGoalsRefillCard(
                                    period = GoalPeriod.WEEKLY,
                                    existingGoals = activeWeeklyGoalTitles.ifEmpty { prefs.weeklyGoals },
                                    onConfirm = { goals ->
                                        weeklyGoalHandled = true
                                        scope.launch {
                                            val existingGoals = goalRepository.getActiveGoals()
                                            val existingWeeklyGoals = existingGoals.filter { it.description == "Weekly Objective" || (it.description != "Yearly Objective" && it.description.isBlank()) }
                                            val validGoals = goals.filter { it.isNotBlank() }
                                                .distinctBy { it.trim().lowercase() }
                                            val validLowerSet = validGoals.map { it.trim().lowercase() }.toSet()
                                            // Reconcile and delete removed weekly goals in Room without wiping yearly goals (BUG-180)
                                            existingWeeklyGoals.forEach { existing ->
                                                if (existing.title.trim().lowercase() !in validLowerSet) {
                                                    goalRepository.delete(existing)
                                                }
                                            }
                                            val existingTitles = existingWeeklyGoals.map { it.title.trim().lowercase() }.toSet()
                                            validGoals.forEach { title ->
                                                val lower = title.trim().lowercase()
                                                if (lower !in existingTitles) {
                                                    goalRepository.insert(
                                                        com.neuroflow.app.data.local.entity.GoalEntity(
                                                            title = title.trim(),
                                                            description = "Weekly Objective"
                                                        )
                                                    )
                                                }
                                            }
                                            preferencesDataStore.setLastWeeklyGoalHandledWeek(yearWeekKey)
                                        }
                                    },
                                    onSkip = {
                                        weeklyGoalHandled = true
                                        scope.launch {
                                            preferencesDataStore.setLastWeeklyGoalHandledWeek(yearWeekKey)
                                        }
                                    }
                                )
                                else -> {
                                    NeuroFlowAppV2(
                                        initialTaskId = initialFocusTaskId,
                                        onInitialTaskConsumed = { initialFocusTaskId = null },
                                        initialOpenComposer = initialNewTaskOpen,
                                        onInitialComposerConsumed = { initialNewTaskOpen = false },
                                        initialWoopTaskId = initialWoopTaskId,
                                        onInitialWoopConsumed = { initialWoopTaskId = null },
                                        initialGuideOpen = initialGuideOpen,
                                        onInitialGuideConsumed = { initialGuideOpen = false },
                                        initialScheduleOpen = initialScheduleOpen,
                                        onInitialScheduleConsumed = { initialScheduleOpen = false },
                                        darkTheme = isDark,
                                        amoledDark = prefs.amoledDarkEnabled,
                                        dynamicColor = prefs.dynamicColorEnabled,
                                        colorScheme = preferences?.colorScheme ?: AppColorScheme.NORDIC_INK
                                    )
                                    val needsNotificationPrimer = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                        prefs.firstWinCompleted &&
                                        !prefs.notificationPrePrimerShown &&
                                        ContextCompat.checkSelfPermission(
                                            this@MainActivity,
                                            Manifest.permission.POST_NOTIFICATIONS
                                        ) != PackageManager.PERMISSION_GRANTED
                                    if (needsNotificationPrimer) {
                                        AlertDialog(
                                            onDismissRequest = {
                                                scope.launch { preferencesDataStore.markNotificationPrePrimerShown() }
                                            },
                                            title = { Text("Enable Smart Flow Alerts?") },
                                            text = {
                                                Text(
                                                    "Get gentle peak-energy briefs, recovery break cues, and deadline reminders — always silenced during active Focus waves."
                                                )
                                            },
                                            confirmButton = {
                                                Button(
                                                    onClick = {
                                                        scope.launch { preferencesDataStore.markNotificationPrePrimerShown() }
                                                        requestNotificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                                                    },
                                                    modifier = Modifier.testTag("notification_primer_enable_button")
                                                ) {
                                                    Text("Enable Alerts")
                                                }
                                            },
                                            dismissButton = {
                                                TextButton(
                                                    onClick = {
                                                        scope.launch { preferencesDataStore.markNotificationPrePrimerShown() }
                                                    },
                                                    modifier = Modifier.testTag("notification_primer_dismiss_button")
                                                ) {
                                                    Text("Not Now")
                                                }
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        lifecycleScope.launch {
            sleepPressureRepository.refreshCurrentPressure()
        }
    }
}
