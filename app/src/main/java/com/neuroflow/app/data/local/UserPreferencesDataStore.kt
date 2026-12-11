package com.neuroflow.app.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import com.neuroflow.app.domain.service.BehavioralSupportService
import com.neuroflow.app.domain.scheduler.TaskTagSchedulingProfile
import com.neuroflow.app.domain.model.AppColorScheme
import com.neuroflow.app.domain.model.AppTheme
import com.neuroflow.app.domain.model.ProtectedTimeSlot
import com.neuroflow.app.domain.model.PtsCategory
import com.neuroflow.app.domain.model.PtsRecurrence
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlin.math.ceil
import org.json.JSONArray
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "user_preferences")

/**
 * ADR-004 ARCHITECTURAL DIRECTIVE (Track 1):
 * FROZEN TO STRICTLY SCALAR PRIMITIVES GOING FORWARD.
 *
 * All complex, nested, or relational domain models MUST be persisted in Room child tables
 * (e.g. Room v22 `task_micro_steps`, `focus_sessions`, `quick_notes`, `protected_slots`).
 * ViewModels collecting [preferencesFlow] MUST apply `.distinctUntilChanged { old, new -> ... }`
 * on only the specific scalar fields required for their state evaluation.
 */
data class UserPreferences(
    val wakeUpHour: Int = 7,
    val sleepHour: Int = 23,
    val peakEnergyStart: Int = 9,
    val peakEnergyEnd: Int = 12,
    val workDayStart: Int = 8,
    val workDayEnd: Int = 20,
    val defaultPomodoroMinutes: Int = 25,
    val defaultBreakMinutes: Int = 5,
    val identityLabel: String = "",
    val topGoal: String = "",
    val dailyStreak: Int = 0,
    val lastActiveDate: Long = 0L,
    val longestStreak: Int = 0,
    val totalTasksCompleted: Int = 0,
    val totalFocusMinutes: Int = 0,
    val weightQuadrant: Float = 1.0f,
    val weightDeadlineUrgency: Float = 1.0f,
    val weightPriorityLevel: Float = 1.0f,
    val weightDuration: Float = 1.0f,
    val weightImpact: Float = 1.0f,
    val weightFocusMode: Float = 1.0f,
    val weightCircadianMatch: Float = 1.0f,
    val weightFrogBonus: Float = 1.0f,
    val weightPlanBoost: Float = 1.0f,
    val weightSessionProgress: Float = 1.0f,
    val weightEnjoyment: Float = 1.0f,
    // Enjoyment points subtracted from every new enjoyment forecast, learned from how finished
    // tasks actually felt. Negative means the user tends to overestimate how much they'll enjoy work.
    val enjoymentForecastBias: Float = 0f,
    val onboardingCompleted: Boolean = false,
    val theme: AppTheme = AppTheme.SYSTEM,
    val colorScheme: AppColorScheme = AppColorScheme.NORDIC_INK,
    val weeklyIntent: String = "",
    val weeklyIntentIsoWeek: Int = 0,
    val weeklyIntentIsoYear: Int = 0,
    val lastFreshStartShownWeek: Int = 0,
    val lastFreshStartShownYear: Int = 0,
    val lastAppOpenMillis: Long = 0L,
    val firstAppOpenMillis: Long = 0L,
    // Dynamic peak energy detection
    val detectedPeakStart: Int = -1,      // -1 = not yet detected
    val detectedPeakEnd: Int = -1,
    val detectedPeakMinuteOfDay: Int = -1,
    val peakDetectionConfidence: Float = 0f,  // 0.0–1.0
    // Blended effective peak (manual lerp'd with detected, based on confidence)
    val effectivePeakStart: Int = -1,     // -1 = use peakEnergyStart
    val effectivePeakEnd: Int = -1,       // -1 = use peakEnergyEnd
    val effectivePeakMinuteOfDay: Int = -1,
    val quizPeakEnabled: Boolean = true,
    // Subliminal affirmations — stored as JSON array string
    val affirmations: List<String> = emptyList(),
    // Persistent task tag catalog shown in task creation and history filters
    val tagCatalog: List<String> = emptyList(),
    // Auto scheduling controls
    val autoSchedulingEnabled: Boolean = true,
    val isAutoScheduleToggleOn: Boolean = false,
    val autoSchedulingHorizonDays: Int = 3,
    val autoSchedulingBreakAfterCognitiveMinutes: Int = 90,
    val autoSchedulingBreakDurationMinutes: Int = 15,
    val autoSchedulingBackgroundThrottleMinutes: Int = 30,
    // Top 3 goals for the year (JSON array)
    val yearlyGoals: List<String> = emptyList(),
    // Top 3 goals for the current week (JSON array)
    val weeklyGoals: List<String> = emptyList(),
    // Tracks when we last showed the yearly goals refill prompt
    val lastYearlyGoalShownYear: Int = 0,
    // Tracks when we last showed the weekly goals refill prompt (ISO week + year)
    val lastWeeklyGoalShownWeek: Int = 0,
    val lastWeeklyGoalShownYear: Int = 0,
    // ADR-005: Persistent Skip & Handled Guards (scalar ints)
    val lastYearlyGoalHandledYear: Int = 0,
    val lastWeeklyGoalHandledWeek: Int = 0,
    // Focus behaviour toggles
    val woopEnabled: Boolean = true,
    val autoTrackerEnabled: Boolean = false,
    // Notification preferences (fixed-time routine nags retired in favor of Distraction Guard)
    val dailyPlanNotificationsEnabled: Boolean = false,
    val streakNotificationsEnabled: Boolean = false,
    val autonomyNudgeNotificationsEnabled: Boolean = false,
    val deadlineReminderNotificationsEnabled: Boolean = true,
    val deadlineEscalationNotificationsEnabled: Boolean = true,
    val energyRecoveryAlertsEnabled: Boolean = false,
    val recoveryThresholdAutoPersonalized: Boolean = true,
    val recoveryThresholdBasePercent: Int = 45,
    val lastRecoveryAlertSentAtMillis: Long = 0L,
    val dailyPlanNotificationHour: Int = 7,
    val streakCheckNotificationHour: Int = 21,
    val deadlinesSoundProfile: String = "URGENT_BEACON",
    val focusSoundProfile: String = "FOCUS_GONG",
    val checkInsSoundProfile: String = "BRIGHT_HORIZON",
    val notificationVibrationMode: String = "STRONG",
    val notificationHeadsUpEnabled: Boolean = true,
    val userGuidePromptShown: Boolean = false,
    // Left page quick note
    val leftPageQuickNote: String = "",
    // MEQ Chronotype - manual user selection from onboarding
    val manualChronotype: String? = null,
    // MEQ Chronotype - result from completed quiz
    val quizChronotype: String? = null,
    // Quiz progress - JSON string storing which questions answered and selected answers
    val quizProgress: String = "{}",
    // Sleep pressure state (recomputed from logs + elapsed awake time)
    val sleepPressurePoints: Int = 0,
    val sleepPressureTrackingStartedAtMillis: Long = 0L,
    val sleepPressureLastComputedAtMillis: Long = 0L,
    val autoFallbackSleepInsertionEnabled: Boolean = true,
    val usageSmartSleepEnabled: Boolean = true,
    val sleepScheduleShiftDismissedUntilMillis: Long = 0L,
    val dismissedSleepFallbacks: Set<String> = emptySet(),
    // Daily deep-work budget on the Today screen, and the apps that count as distraction
    val dailyDeepWorkTargetMinutes: Int = 240,
    val distractingPackages: Set<String> = BehavioralSupportService.DEFAULT_DISTRACTING_PACKAGES,
    // Moment model sensitivity controls
    val momentInterruptionSensitivity: Float = 1.0f,
    val momentNotificationSensitivity: Float = 1.0f,
    val momentTaskPressureSensitivity: Float = 1.0f,
    // Local telemetry privacy controls
    val energyTelemetryEnabled: Boolean = true,
    val energyTelemetryRetentionDays: Int = 30,
    // Morning calibration auto-tune coefficients (bounded adaptive blend)
    val morningTuneSleepWeight: Float = 0.30f,
    val morningTuneWakeWeight: Float = 0.25f,
    val morningTuneBehaviorWeight: Float = 0.25f,
    val morningTuneBaseWeight: Float = 0.20f,
    val morningTuneUpdatedAtMillis: Long = 0L,
    val morningTuneVersion: Int = 1,
    val adaptivePeakFreezeEnabled: Boolean = false,
    val peakQualityDegradeStreak: Int = 0,
    val peakConfidenceAbstentionEnabled: Boolean = false,
    val peakConfidenceAbstentionReason: String = "",
    val peakConfidenceAbstentionTriggerCount: Int = 0,
    val peakConfidenceAbstentionRecoveryCount: Int = 0,
    val peakConfidenceAbstentionLastChangedAtMillis: Long = 0L,
    val peakConfidenceAbstentionReasonFreezeCount: Int = 0,
    val peakConfidenceAbstentionReasonLowSamplesCount: Int = 0,
    val peakConfidenceAbstentionReasonLowCoverageCount: Int = 0,
    val peakConfidenceAbstentionReasonWakeVarianceCount: Int = 0,
    val peakConfidenceAbstentionReasonDivergenceCount: Int = 0,
    val peakConfidenceAbstentionReasonOtherCount: Int = 0,
    // Manual peak profile override controls
    val manualPeakProfileEnabled: Boolean = false,
    val manualPeakProfileType: String = "AUTO",
    val manualPeakAnchorMinuteOfDay: Int = 360,
    val manualPeakWindow1StartOffsetMinutes: Int = 0,
    val manualPeakWindow2StartOffsetMinutes: Int = 570,
    val manualPeakWindow3StartOffsetMinutes: Int = 810,
    val manualPeakWindow1DurationMinutes: Int = 210,
    val manualPeakWindow2DurationMinutes: Int = 150,
    val manualPeakWindow3DurationMinutes: Int = 60,
    val manualPeakWindow1Amplitude: Float = 1.0f,
    val manualPeakWindow2Amplitude: Float = 0.8f,
    val manualPeakWindow3Amplitude: Float = 0.6f,
    val protectedTimeSlots: List<ProtectedTimeSlot> = emptyList(),
    val dynamicColorEnabled: Boolean = false,
    val amoledDarkEnabled: Boolean = false,
    val dndEnabled: Boolean = true,
    val useV2Ui: Boolean = true,
    val geminiApiKey: String = "",
    val geminiAiEnabled: Boolean = true,
    val adaptiveSystemDirective: String = "",
    val weeklyAiAuditJson: String = "",
    val recentlyDeletedTasksJson: String = "[]",
    val stimulantLogsJson: String = "[]",
    val quickPhysiologicalLogsJson: String = "[]",
    val schedulingRejectionsJson: String = "{}",
    val meqScore: Int = 0,
    val calendarSyncScope: String = "FROGS_AND_LOCKED",
    val calendarSyncTargetId: Long? = null,
    val lastCalendarInboundSyncAt: Long = 0L,
    val wakeTimeHour: Int = wakeUpHour,
    val wakeTimeMinute: Int = 0,
    // Smart Assistant: Overtime mode, proactive check-in popups, hydration & wellness nudges
    val overtimeEnabledEpochDay: Long = 0L,
    val eveningShutdownCycleKey: Long = 0L,
    val checkInsMasterEnabled: Boolean = true,
    val checkInConfigJson: String = "",
    val dailyCheckInStateJson: String = "",
    val lastCheckInPromptAtMillis: Long = 0L,
    val wellnessNudgesEnabled: Boolean = false,
    val hydrationIntervalMinutes: Int = 90,
    val focusBreakThresholdMinutes: Int = 50,
    val todayHydrationCount: Int = 0,
    val todayHydrationEpochDay: Long = 0L,
    val lastHydrationLoggedAtMillis: Long = 0L,
    val lastWellnessNudgeDismissedAtMillis: Long = 0L,
    val restBreakLogsJson: String = "[]",
    val lastRestCheckInPromptAtMillis: Long = 0L,
    val nextRestCheckInAllowedAtMillis: Long = 0L,
    val lastEnergyBoosterNudgeAtMillis: Long = 0L,
    val snoozedEnergyBoosterUntilMillis: Long = 0L,
    val boosterAffinityJson: String = "{}",
    val bodyDoublingEnabled: Boolean = false,
    val bodyDoublingIntervalMinutes: Int = 5,
    val bodyDoublingSoundEnabled: Boolean = true,
    val bodyDoublingHaloOnly: Boolean = false,
    val nextUpMlStateJson: String = "",
    val dailyWillpowerMoodJson: String = "",
    val activeWorkContextPreset: String = "ANYWHERE",
    val lastEveningGapWrapUpEpochDay: Long = 0L,
    // Day-in-Flow Autopilot & Rhythm Presets (ADR-004 scalar fields)
    val onboardingCompletedAtMillis: Long = 0L,
    val firstWinCompleted: Boolean = false,
    val activePresetId: String = com.neuroflow.app.data.local.entity.FlowPresetEntity.BUILT_IN_BALANCED_HEALTH,
    val isPresetCustomized: Boolean = false,
    val woopAutoPromptOnStart: Boolean = false,
    val activeSoundscapeType: String = "",
    val autoShieldHyperFocus: Boolean = false,
    val flowChainAutoContinueEnabled: Boolean = true,
    val caffeineCutoffHoursBeforeBed: Int = 9,
    val hydrationTargetCount: Int = 10,
    val byokBannerDismissed: Boolean = false,
    val notificationPrePrimerShown: Boolean = false,
    // Smart & Escalating Popup Engine preferences & telemetry
    val popupAggressivenessMode: String = com.neuroflow.app.domain.assistant.PopupAggressivenessMode.ASSERTIVE.key,
    val popupModalTakeoverEnabled: Boolean = true,
    val popupStickyCriticalNotificationsEnabled: Boolean = true,
    val popupHabitLearningEnabled: Boolean = true,
    val popupStaleDecayEnabled: Boolean = true,
    val popupStaleThresholdMinutes: Int = 90,
    val popupStaleDecayRatePerHour: Int = 15,
    val popupStaleFloorPolicy: String = com.neuroflow.app.domain.assistant.PopupStaleFloorPolicy.DROP_TO_INLINE.key,
    val popupStaleDecayExemptCritical: Boolean = false,
    val popupHabitTelemetryJson: String = "{}",
    val deferredPopupQueueJson: String = "[]",
    val focusEndedFlushPendingAtMillis: Long = 0L,
    // Zero-Nag Distraction Guard (Track 1 Anti-Anger) & Duolingo Max Mode (Track 2 Urgent & Important)
    val distractionGuardEnabled: Boolean = true,
    val distractionTriggerMode: String = com.neuroflow.app.domain.assistant.DistractionTriggerMode.SMART_HYBRID.key,
    val distractionDwellThresholdMinutes: Int = 4,
    val distractionMaxStrikesPerEpisode: Int = 2,
    val distractionFollowUpGapMinutes: Int = 3,
    val distractionDailyBudgetCap: Int = 4,
    val distractionDismissBackoffBaseMinutes: Int = 20,
    val distractionOffDutyUntilMillis: Long = 0L,
    val duolingoMaxUrgentEnabled: Boolean = true,
    val duolingoMaxSnoozeCapMinutes: Int = 30,
    val distractionGuardStateJson: String = "{}"
)

@Singleton
class UserPreferencesDataStore @Inject constructor(
    private val context: Context,
    private val protectedSlotDao: com.neuroflow.app.data.local.dao.ProtectedSlotDao? = null,
    private val timeActivityLogDao: com.neuroflow.app.data.local.dao.TimeActivityLogDao? = null
) {
    private object Keys {
        val GEMINI_API_KEY = stringPreferencesKey("gemini_api_key")
        val GEMINI_AI_ENABLED = booleanPreferencesKey("gemini_ai_enabled")
        val ADAPTIVE_SYSTEM_DIRECTIVE = stringPreferencesKey("adaptive_system_directive")
        val WEEKLY_AI_AUDIT_JSON = stringPreferencesKey("weekly_ai_audit_json")
        val RECENTLY_DELETED_TASKS_JSON = stringPreferencesKey("recently_deleted_tasks_json")
        val STIMULANT_LOGS_JSON = stringPreferencesKey("stimulant_logs_json")
        val QUICK_PHYSIOLOGICAL_LOGS_JSON = stringPreferencesKey("quick_physiological_logs_json")
        val SCHEDULING_REJECTIONS_JSON = stringPreferencesKey("scheduling_rejections_json")
        val CALENDAR_SYNC_SCOPE = stringPreferencesKey("calendar_sync_scope")
        val CALENDAR_SYNC_TARGET_ID = longPreferencesKey("calendar_sync_target_id")
        val LAST_CALENDAR_INBOUND_SYNC_AT = longPreferencesKey("last_calendar_inbound_sync_at")
        val WAKE_UP_HOUR = intPreferencesKey("wake_up_hour")
        val WAKE_TIME_MINUTE = intPreferencesKey("wake_time_minute")
        val SLEEP_HOUR = intPreferencesKey("sleep_hour")
        val PEAK_ENERGY_START = intPreferencesKey("peak_energy_start")
        val PEAK_ENERGY_END = intPreferencesKey("peak_energy_end")
        val WORK_DAY_START = intPreferencesKey("work_day_start")
        val WORK_DAY_END = intPreferencesKey("work_day_end")
        val DEFAULT_POMODORO_MINUTES = intPreferencesKey("default_pomodoro_minutes")
        val DEFAULT_BREAK_MINUTES = intPreferencesKey("default_break_minutes")
        val IDENTITY_LABEL = stringPreferencesKey("identity_label")
        val TOP_GOAL = stringPreferencesKey("top_goal")
        val DAILY_STREAK = intPreferencesKey("daily_streak")
        val LAST_ACTIVE_DATE = longPreferencesKey("last_active_date")
        val LONGEST_STREAK = intPreferencesKey("longest_streak")
        val TOTAL_TASKS_COMPLETED = intPreferencesKey("total_tasks_completed")
        val TOTAL_FOCUS_MINUTES = intPreferencesKey("total_focus_minutes")
        val WEIGHT_QUADRANT = floatPreferencesKey("weight_quadrant")
        val WEIGHT_DEADLINE_URGENCY = floatPreferencesKey("weight_deadline_urgency")
        val WEIGHT_PRIORITY_LEVEL = floatPreferencesKey("weight_priority_level")
        val WEIGHT_DURATION = floatPreferencesKey("weight_duration")
        val WEIGHT_IMPACT = floatPreferencesKey("weight_impact")
        val WEIGHT_FOCUS_MODE = floatPreferencesKey("weight_focus_mode")
        val WEIGHT_CIRCADIAN_MATCH = floatPreferencesKey("weight_circadian_match")
        val WEIGHT_FROG_BONUS = floatPreferencesKey("weight_frog_bonus")
        val WEIGHT_PLAN_BOOST = floatPreferencesKey("weight_plan_boost")
        val WEIGHT_SESSION_PROGRESS = floatPreferencesKey("weight_session_progress")
        val WEIGHT_ENJOYMENT = floatPreferencesKey("weight_enjoyment")
        val ENJOYMENT_FORECAST_BIAS = floatPreferencesKey("enjoyment_forecast_bias")
        val ONBOARDING_COMPLETED = booleanPreferencesKey("onboarding_completed")
        val THEME = stringPreferencesKey("theme")
        val COLOR_SCHEME = stringPreferencesKey("color_scheme")
        val WEEKLY_INTENT = stringPreferencesKey("weekly_intent")
        val WEEKLY_INTENT_ISO_WEEK = intPreferencesKey("weekly_intent_iso_week")
        val WEEKLY_INTENT_ISO_YEAR = intPreferencesKey("weekly_intent_iso_year")
        val LAST_FRESH_START_SHOWN_WEEK = intPreferencesKey("last_fresh_start_shown_week")
        val LAST_FRESH_START_SHOWN_YEAR = intPreferencesKey("last_fresh_start_shown_year")
        val LAST_APP_OPEN_MILLIS = longPreferencesKey("last_app_open_millis")
        val FIRST_APP_OPEN_MILLIS = longPreferencesKey("first_app_open_millis")
        val DETECTED_PEAK_START = intPreferencesKey("detected_peak_start")
        val DETECTED_PEAK_END = intPreferencesKey("detected_peak_end")
        val DETECTED_PEAK_MINUTE_OF_DAY = intPreferencesKey("detected_peak_minute_of_day")
        val PEAK_DETECTION_CONFIDENCE = floatPreferencesKey("peak_detection_confidence")
        val EFFECTIVE_PEAK_START = intPreferencesKey("effective_peak_start")
        val EFFECTIVE_PEAK_END = intPreferencesKey("effective_peak_end")
        val EFFECTIVE_PEAK_MINUTE_OF_DAY = intPreferencesKey("effective_peak_minute_of_day")
        val QUIZ_PEAK_ENABLED = booleanPreferencesKey("quiz_peak_enabled")
        val AFFIRMATIONS = stringPreferencesKey("affirmations")
        val TAG_CATALOG = stringPreferencesKey("tag_catalog")
        val AUTO_SCHEDULING_ENABLED = booleanPreferencesKey("auto_scheduling_enabled")
        val IS_AUTO_SCHEDULE_TOGGLE_ON = booleanPreferencesKey("is_auto_schedule_toggle_on")
        val AUTO_SCHEDULING_HORIZON_DAYS = intPreferencesKey("auto_scheduling_horizon_days")
        val AUTO_SCHEDULING_BREAK_AFTER_COGNITIVE_MINUTES = intPreferencesKey("auto_scheduling_break_after_cognitive_minutes")
        val AUTO_SCHEDULING_BREAK_DURATION_MINUTES = intPreferencesKey("auto_scheduling_break_duration_minutes")
        val AUTO_SCHEDULING_BACKGROUND_THROTTLE_MINUTES = intPreferencesKey("auto_scheduling_background_throttle_minutes")
        val YEARLY_GOALS = stringPreferencesKey("yearly_goals")
        val WEEKLY_GOALS = stringPreferencesKey("weekly_goals")
        val LAST_YEARLY_GOAL_SHOWN_YEAR = intPreferencesKey("last_yearly_goal_shown_year")
        val LAST_WEEKLY_GOAL_SHOWN_WEEK = intPreferencesKey("last_weekly_goal_shown_week")
        val LAST_WEEKLY_GOAL_SHOWN_YEAR = intPreferencesKey("last_weekly_goal_shown_year")
        val LAST_YEARLY_GOAL_HANDLED_YEAR = intPreferencesKey("last_yearly_goal_handled_year")
        val LAST_WEEKLY_GOAL_HANDLED_WEEK = intPreferencesKey("last_weekly_goal_handled_week")
        val WOOP_ENABLED = booleanPreferencesKey("woop_enabled")
        val AUTO_TRACKER_ENABLED = booleanPreferencesKey("auto_tracker_enabled")
        val DAILY_PLAN_NOTIFICATIONS_ENABLED = booleanPreferencesKey("daily_plan_notifications_enabled")
        val STREAK_NOTIFICATIONS_ENABLED = booleanPreferencesKey("streak_notifications_enabled")
        val AUTONOMY_NUDGE_NOTIFICATIONS_ENABLED = booleanPreferencesKey("autonomy_nudge_notifications_enabled")
        val DEADLINE_REMINDER_NOTIFICATIONS_ENABLED = booleanPreferencesKey("deadline_reminder_notifications_enabled")
        val DEADLINE_ESCALATION_NOTIFICATIONS_ENABLED = booleanPreferencesKey("deadline_escalation_notifications_enabled")
        val ENERGY_RECOVERY_ALERTS_ENABLED = booleanPreferencesKey("energy_recovery_alerts_enabled")
        val RECOVERY_THRESHOLD_AUTO_PERSONALIZED = booleanPreferencesKey("recovery_threshold_auto_personalized")
        val RECOVERY_THRESHOLD_BASE_PERCENT = intPreferencesKey("recovery_threshold_base_percent")
        val LAST_RECOVERY_ALERT_SENT_AT_MILLIS = longPreferencesKey("last_recovery_alert_sent_at_millis")
        val DAILY_PLAN_NOTIFICATION_HOUR = intPreferencesKey("daily_plan_notification_hour")
        val STREAK_CHECK_NOTIFICATION_HOUR = intPreferencesKey("streak_check_notification_hour")
        val DEADLINES_SOUND_PROFILE = stringPreferencesKey("deadlines_sound_profile")
        val FOCUS_SOUND_PROFILE = stringPreferencesKey("focus_sound_profile")
        val CHECK_INS_SOUND_PROFILE = stringPreferencesKey("check_ins_sound_profile")
        val NOTIFICATION_VIBRATION_MODE = stringPreferencesKey("notification_vibration_mode")
        val NOTIFICATION_HEADS_UP_ENABLED = booleanPreferencesKey("notification_heads_up_enabled")
        val USER_GUIDE_PROMPT_SHOWN = booleanPreferencesKey("user_guide_prompt_shown")
        val LEFT_PAGE_QUICK_NOTE = stringPreferencesKey("left_page_quick_note")
        val MANUAL_CHRONOTYPE = stringPreferencesKey("manual_chronotype")
        val QUIZ_CHRONOTYPE = stringPreferencesKey("quiz_chronotype")
        val QUIZ_PROGRESS = stringPreferencesKey("quiz_progress")
        val MEQ_SCORE = intPreferencesKey("meq_score")
        val SLEEP_PRESSURE_POINTS = intPreferencesKey("sleep_pressure_points")
        val SLEEP_PRESSURE_TRACKING_STARTED_AT = longPreferencesKey("sleep_pressure_tracking_started_at")
        val SLEEP_PRESSURE_LAST_COMPUTED_AT = longPreferencesKey("sleep_pressure_last_computed_at")
        val AUTO_FALLBACK_SLEEP_INSERTION_ENABLED = booleanPreferencesKey("auto_fallback_sleep_insertion_enabled")
        val USAGE_SMART_SLEEP_ENABLED = booleanPreferencesKey("usage_smart_sleep_enabled")
        val SLEEP_SCHEDULE_SHIFT_DISMISSED_UNTIL = longPreferencesKey("sleep_schedule_shift_dismissed_until")
        val DISMISSED_SLEEP_FALLBACKS = stringSetPreferencesKey("dismissed_sleep_fallbacks")
        val DAILY_DEEP_WORK_TARGET_MINUTES = intPreferencesKey("daily_deep_work_target_minutes")
        val DISTRACTING_PACKAGES = stringSetPreferencesKey("distracting_packages")
        val MOMENT_INTERRUPTION_SENSITIVITY = floatPreferencesKey("moment_interruption_sensitivity")
        val MOMENT_NOTIFICATION_SENSITIVITY = floatPreferencesKey("moment_notification_sensitivity")
        val MOMENT_TASK_PRESSURE_SENSITIVITY = floatPreferencesKey("moment_task_pressure_sensitivity")
        val ENERGY_TELEMETRY_ENABLED = booleanPreferencesKey("energy_telemetry_enabled")
        val ENERGY_TELEMETRY_RETENTION_DAYS = intPreferencesKey("energy_telemetry_retention_days")
        val MORNING_TUNE_SLEEP_WEIGHT = floatPreferencesKey("morning_tune_sleep_weight")
        val MORNING_TUNE_WAKE_WEIGHT = floatPreferencesKey("morning_tune_wake_weight")
        val MORNING_TUNE_BEHAVIOR_WEIGHT = floatPreferencesKey("morning_tune_behavior_weight")
        val MORNING_TUNE_BASE_WEIGHT = floatPreferencesKey("morning_tune_base_weight")
        val MORNING_TUNE_UPDATED_AT = longPreferencesKey("morning_tune_updated_at")
        val MORNING_TUNE_VERSION = intPreferencesKey("morning_tune_version")
        val ADAPTIVE_PEAK_FREEZE_ENABLED = booleanPreferencesKey("adaptive_peak_freeze_enabled")
        val PEAK_QUALITY_DEGRADE_STREAK = intPreferencesKey("peak_quality_degrade_streak")
        val PEAK_CONFIDENCE_ABSTENTION_ENABLED = booleanPreferencesKey("peak_confidence_abstention_enabled")
        val PEAK_CONFIDENCE_ABSTENTION_REASON = stringPreferencesKey("peak_confidence_abstention_reason")
        val PEAK_CONFIDENCE_ABSTENTION_TRIGGER_COUNT = intPreferencesKey("peak_confidence_abstention_trigger_count")
        val PEAK_CONFIDENCE_ABSTENTION_RECOVERY_COUNT = intPreferencesKey("peak_confidence_abstention_recovery_count")
        val PEAK_CONFIDENCE_ABSTENTION_LAST_CHANGED_AT = longPreferencesKey("peak_confidence_abstention_last_changed_at")
        val PEAK_CONFIDENCE_ABSTENTION_REASON_FREEZE_COUNT = intPreferencesKey("peak_confidence_abstention_reason_freeze_count")
        val PEAK_CONFIDENCE_ABSTENTION_REASON_LOW_SAMPLES_COUNT = intPreferencesKey("peak_confidence_abstention_reason_low_samples_count")
        val PEAK_CONFIDENCE_ABSTENTION_REASON_LOW_COVERAGE_COUNT = intPreferencesKey("peak_confidence_abstention_reason_low_coverage_count")
        val PEAK_CONFIDENCE_ABSTENTION_REASON_WAKE_VARIANCE_COUNT = intPreferencesKey("peak_confidence_abstention_reason_wake_variance_count")
        val PEAK_CONFIDENCE_ABSTENTION_REASON_DIVERGENCE_COUNT = intPreferencesKey("peak_confidence_abstention_reason_divergence_count")
        val PEAK_CONFIDENCE_ABSTENTION_REASON_OTHER_COUNT = intPreferencesKey("peak_confidence_abstention_reason_other_count")
        val MANUAL_PEAK_PROFILE_ENABLED = booleanPreferencesKey("manual_peak_profile_enabled")
        val MANUAL_PEAK_PROFILE_TYPE = stringPreferencesKey("manual_peak_profile_type")
        val MANUAL_PEAK_ANCHOR_MINUTE_OF_DAY = intPreferencesKey("manual_peak_anchor_minute_of_day")
        val MANUAL_PEAK_WINDOW_1_START_OFFSET = intPreferencesKey("manual_peak_window_1_start_offset")
        val MANUAL_PEAK_WINDOW_2_START_OFFSET = intPreferencesKey("manual_peak_window_2_start_offset")
        val MANUAL_PEAK_WINDOW_3_START_OFFSET = intPreferencesKey("manual_peak_window_3_start_offset")
        val MANUAL_PEAK_WINDOW_1_DURATION = intPreferencesKey("manual_peak_window_1_duration")
        val MANUAL_PEAK_WINDOW_2_DURATION = intPreferencesKey("manual_peak_window_2_duration")
        val MANUAL_PEAK_WINDOW_3_DURATION = intPreferencesKey("manual_peak_window_3_duration")
        val MANUAL_PEAK_WINDOW_1_AMPLITUDE = floatPreferencesKey("manual_peak_window_1_amplitude")
        val MANUAL_PEAK_WINDOW_2_AMPLITUDE = floatPreferencesKey("manual_peak_window_2_amplitude")
        val MANUAL_PEAK_WINDOW_3_AMPLITUDE = floatPreferencesKey("manual_peak_window_3_amplitude")
        val PROTECTED_TIME_SLOTS = stringPreferencesKey("protected_time_slots")
        val DYNAMIC_COLOR_ENABLED = booleanPreferencesKey("dynamic_color_enabled")
        val AMOLED_DARK_ENABLED = booleanPreferencesKey("amoled_dark_enabled")
        val DND_ENABLED = booleanPreferencesKey("dnd_enabled")
        val USE_V2_UI = booleanPreferencesKey("use_v2_ui")
        val OVERTIME_ENABLED_EPOCH_DAY = longPreferencesKey("overtime_enabled_epoch_day")
        val EVENING_SHUTDOWN_CYCLE_KEY = longPreferencesKey("evening_shutdown_cycle_key")
        val CHECK_INS_MASTER_ENABLED = booleanPreferencesKey("check_ins_master_enabled")
        val CHECK_IN_CONFIG_JSON = stringPreferencesKey("check_in_config_json")
        val DAILY_CHECK_IN_STATE_JSON = stringPreferencesKey("daily_check_in_state_json")
        val LAST_CHECK_IN_PROMPT_AT_MILLIS = longPreferencesKey("last_check_in_prompt_at_millis")
        val WELLNESS_NUDGES_ENABLED = booleanPreferencesKey("wellness_nudges_enabled")
        val HYDRATION_INTERVAL_MINUTES = intPreferencesKey("hydration_interval_minutes")
        val FOCUS_BREAK_THRESHOLD_MINUTES = intPreferencesKey("focus_break_threshold_minutes")
        val TODAY_HYDRATION_COUNT = intPreferencesKey("today_hydration_count")
        val TODAY_HYDRATION_EPOCH_DAY = longPreferencesKey("today_hydration_epoch_day")
        val LAST_HYDRATION_LOGGED_AT_MILLIS = longPreferencesKey("last_hydration_logged_at_millis")
        val LAST_WELLNESS_NUDGE_DISMISSED_AT_MILLIS = longPreferencesKey("last_wellness_nudge_dismissed_at_millis")
        val REST_BREAK_LOGS_JSON = stringPreferencesKey("rest_break_logs_json")
        val LAST_REST_CHECK_IN_PROMPT_AT_MILLIS = longPreferencesKey("last_rest_check_in_prompt_at_millis")
        val NEXT_REST_CHECK_IN_ALLOWED_AT_MILLIS = longPreferencesKey("next_rest_check_in_allowed_at_millis")
        val LAST_ENERGY_BOOSTER_NUDGE_AT_MILLIS = longPreferencesKey("last_energy_booster_nudge_at_millis")
        val SNOOZED_ENERGY_BOOSTER_UNTIL_MILLIS = longPreferencesKey("snoozed_energy_booster_until_millis")
        val BOOSTER_AFFINITY_JSON = stringPreferencesKey("booster_affinity_json")
        val BODY_DOUBLING_ENABLED = booleanPreferencesKey("body_doubling_enabled")
        val BODY_DOUBLING_INTERVAL_MINUTES = intPreferencesKey("body_doubling_interval_minutes")
        val BODY_DOUBLING_SOUND_ENABLED = booleanPreferencesKey("body_doubling_sound_enabled")
        val BODY_DOUBLING_HALO_ONLY = booleanPreferencesKey("body_doubling_halo_only")
        val NEXT_UP_ML_STATE_JSON = stringPreferencesKey("next_up_ml_state_json")
        val DAILY_WILLPOWER_MOOD_JSON = stringPreferencesKey("daily_willpower_mood_json")
        val ACTIVE_WORK_CONTEXT_PRESET = stringPreferencesKey("active_work_context_preset")
        val LAST_EVENING_GAP_WRAP_UP_EPOCH_DAY = longPreferencesKey("last_evening_gap_wrap_up_epoch_day")
        val ONBOARDING_COMPLETED_AT_MILLIS = longPreferencesKey("onboarding_completed_at_millis")
        val FIRST_WIN_COMPLETED = booleanPreferencesKey("first_win_completed")
        val ACTIVE_PRESET_ID = stringPreferencesKey("active_preset_id")
        val IS_PRESET_CUSTOMIZED = booleanPreferencesKey("is_preset_customized")
        val WOOP_AUTO_PROMPT_ON_START = booleanPreferencesKey("woop_auto_prompt_on_start")
        val ACTIVE_SOUNDSCAPE_TYPE = stringPreferencesKey("active_soundscape_type")
        val AUTO_SHIELD_HYPERFOCUS = booleanPreferencesKey("auto_shield_hyperfocus")
        val FLOW_CHAIN_AUTO_CONTINUE_ENABLED = booleanPreferencesKey("flow_chain_auto_continue_enabled")
        val CAFFEINE_CUTOFF_HOURS_BEFORE_BED = intPreferencesKey("caffeine_cutoff_hours_before_bed")
        val HYDRATION_TARGET_COUNT = intPreferencesKey("hydration_target_count")
        val BYOK_BANNER_DISMISSED = booleanPreferencesKey("byok_banner_dismissed")
        val NOTIFICATION_PRE_PRIMER_SHOWN = booleanPreferencesKey("notification_pre_primer_shown")
        val POPUP_AGGRESSIVENESS_MODE = stringPreferencesKey("popup_aggressiveness_mode")
        val POPUP_MODAL_TAKEOVER_ENABLED = booleanPreferencesKey("popup_modal_takeover_enabled")
        val POPUP_STICKY_CRITICAL_NOTIFICATIONS_ENABLED = booleanPreferencesKey("popup_sticky_critical_notifications_enabled")
        val POPUP_HABIT_LEARNING_ENABLED = booleanPreferencesKey("popup_habit_learning_enabled")
        val POPUP_STALE_DECAY_ENABLED = booleanPreferencesKey("popup_stale_decay_enabled")
        val POPUP_STALE_THRESHOLD_MINUTES = intPreferencesKey("popup_stale_threshold_minutes")
        val POPUP_STALE_DECAY_RATE_PER_HOUR = intPreferencesKey("popup_stale_decay_rate_per_hour")
        val POPUP_STALE_FLOOR_POLICY = stringPreferencesKey("popup_stale_floor_policy")
        val POPUP_STALE_DECAY_EXEMPT_CRITICAL = booleanPreferencesKey("popup_stale_decay_exempt_critical")
        val POPUP_HABIT_TELEMETRY_JSON = stringPreferencesKey("popup_habit_telemetry_json")
        val DEFERRED_POPUP_QUEUE_JSON = stringPreferencesKey("deferred_popup_queue_json")
        val FOCUS_ENDED_FLUSH_PENDING_AT_MILLIS = longPreferencesKey("focus_ended_flush_pending_at_millis")
        val DISTRACTION_GUARD_ENABLED = booleanPreferencesKey("distraction_guard_enabled")
        val DISTRACTION_TRIGGER_MODE = stringPreferencesKey("distraction_trigger_mode")
        val DISTRACTION_DWELL_THRESHOLD_MINUTES = intPreferencesKey("distraction_dwell_threshold_minutes")
        val DISTRACTION_MAX_STRIKES_PER_EPISODE = intPreferencesKey("distraction_max_strikes_per_episode")
        val DISTRACTION_FOLLOW_UP_GAP_MINUTES = intPreferencesKey("distraction_follow_up_gap_minutes")
        val DISTRACTION_DAILY_BUDGET_CAP = intPreferencesKey("distraction_daily_budget_cap")
        val DISTRACTION_DISMISS_BACKOFF_BASE_MINUTES = intPreferencesKey("distraction_dismiss_backoff_base_minutes")
        val DISTRACTION_OFF_DUTY_UNTIL_MILLIS = longPreferencesKey("distraction_off_duty_until_millis")
        val DUOLINGO_MAX_URGENT_ENABLED = booleanPreferencesKey("duolingo_max_urgent_enabled")
        val DUOLINGO_MAX_SNOOZE_CAP_MINUTES = intPreferencesKey("duolingo_max_snooze_cap_minutes")
        val DISTRACTION_GUARD_STATE_JSON = stringPreferencesKey("distraction_guard_state_json")
    }

    val preferencesFlow: Flow<UserPreferences> = context.dataStore.data.map { prefs ->
        val resolvedWakeHour = (prefs[Keys.WAKE_UP_HOUR] ?: 7).coerceIn(0, 23)
        UserPreferences(
            wakeUpHour = resolvedWakeHour,
            wakeTimeHour = resolvedWakeHour,
            wakeTimeMinute = (prefs[Keys.WAKE_TIME_MINUTE] ?: 0).coerceIn(0, 59),
            sleepHour = prefs[Keys.SLEEP_HOUR] ?: 23,
            peakEnergyStart = prefs[Keys.PEAK_ENERGY_START] ?: 9,
            peakEnergyEnd = prefs[Keys.PEAK_ENERGY_END] ?: 12,
            workDayStart = prefs[Keys.WORK_DAY_START] ?: 8,
            workDayEnd = prefs[Keys.WORK_DAY_END] ?: 20,
            defaultPomodoroMinutes = prefs[Keys.DEFAULT_POMODORO_MINUTES] ?: 25,
            defaultBreakMinutes = prefs[Keys.DEFAULT_BREAK_MINUTES] ?: 5,
            identityLabel = prefs[Keys.IDENTITY_LABEL] ?: "",
            topGoal = prefs[Keys.TOP_GOAL] ?: "",
            dailyStreak = prefs[Keys.DAILY_STREAK] ?: 0,
            lastActiveDate = prefs[Keys.LAST_ACTIVE_DATE] ?: 0L,
            longestStreak = prefs[Keys.LONGEST_STREAK] ?: 0,
            totalTasksCompleted = prefs[Keys.TOTAL_TASKS_COMPLETED] ?: 0,
            totalFocusMinutes = prefs[Keys.TOTAL_FOCUS_MINUTES] ?: 0,
            weightQuadrant = prefs[Keys.WEIGHT_QUADRANT] ?: 1.0f,
            weightDeadlineUrgency = prefs[Keys.WEIGHT_DEADLINE_URGENCY] ?: 1.0f,
            weightPriorityLevel = prefs[Keys.WEIGHT_PRIORITY_LEVEL] ?: 1.0f,
            weightDuration = prefs[Keys.WEIGHT_DURATION] ?: 1.0f,
            weightImpact = prefs[Keys.WEIGHT_IMPACT] ?: 1.0f,
            weightFocusMode = prefs[Keys.WEIGHT_FOCUS_MODE] ?: 1.0f,
            weightCircadianMatch = prefs[Keys.WEIGHT_CIRCADIAN_MATCH] ?: 1.0f,
            weightFrogBonus = prefs[Keys.WEIGHT_FROG_BONUS] ?: 1.0f,
            weightPlanBoost = prefs[Keys.WEIGHT_PLAN_BOOST] ?: 1.0f,
            weightSessionProgress = prefs[Keys.WEIGHT_SESSION_PROGRESS] ?: 1.0f,
            weightEnjoyment = prefs[Keys.WEIGHT_ENJOYMENT] ?: 1.0f,
            enjoymentForecastBias = prefs[Keys.ENJOYMENT_FORECAST_BIAS] ?: 0f,
            onboardingCompleted = prefs[Keys.ONBOARDING_COMPLETED] ?: false,
            theme = try {
                AppTheme.valueOf(prefs[Keys.THEME] ?: AppTheme.SYSTEM.name)
            } catch (_: Exception) { AppTheme.SYSTEM },
            colorScheme = parseColorScheme(prefs[Keys.COLOR_SCHEME]),
            weeklyIntent = prefs[Keys.WEEKLY_INTENT] ?: "",
            weeklyIntentIsoWeek = prefs[Keys.WEEKLY_INTENT_ISO_WEEK] ?: 0,
            weeklyIntentIsoYear = prefs[Keys.WEEKLY_INTENT_ISO_YEAR] ?: 0,
            lastFreshStartShownWeek = prefs[Keys.LAST_FRESH_START_SHOWN_WEEK] ?: 0,
            lastFreshStartShownYear = prefs[Keys.LAST_FRESH_START_SHOWN_YEAR] ?: 0,
            lastAppOpenMillis = prefs[Keys.LAST_APP_OPEN_MILLIS] ?: 0L,
            firstAppOpenMillis = prefs[Keys.FIRST_APP_OPEN_MILLIS] ?: 0L,
            detectedPeakStart = prefs[Keys.DETECTED_PEAK_START] ?: -1,
            detectedPeakEnd = prefs[Keys.DETECTED_PEAK_END] ?: -1,
            detectedPeakMinuteOfDay = prefs[Keys.DETECTED_PEAK_MINUTE_OF_DAY] ?: -1,
            peakDetectionConfidence = prefs[Keys.PEAK_DETECTION_CONFIDENCE] ?: 0f,
            effectivePeakStart = prefs[Keys.EFFECTIVE_PEAK_START] ?: -1,
            effectivePeakEnd = prefs[Keys.EFFECTIVE_PEAK_END] ?: -1,
            effectivePeakMinuteOfDay = prefs[Keys.EFFECTIVE_PEAK_MINUTE_OF_DAY] ?: -1,
            quizPeakEnabled = prefs[Keys.QUIZ_PEAK_ENABLED] ?: true,
            affirmations = parseAffirmations(prefs[Keys.AFFIRMATIONS]),
            tagCatalog = if (prefs.contains(Keys.TAG_CATALOG)) {
                parseAffirmations(prefs[Keys.TAG_CATALOG])
            } else {
                TaskTagSchedulingProfile.starterTags
            },
            autoSchedulingEnabled = prefs[Keys.AUTO_SCHEDULING_ENABLED] ?: true,
            isAutoScheduleToggleOn = prefs[Keys.IS_AUTO_SCHEDULE_TOGGLE_ON] ?: false,
            autoSchedulingHorizonDays = (prefs[Keys.AUTO_SCHEDULING_HORIZON_DAYS] ?: 3).coerceIn(1, 7),
            autoSchedulingBreakAfterCognitiveMinutes = (prefs[Keys.AUTO_SCHEDULING_BREAK_AFTER_COGNITIVE_MINUTES] ?: 90).coerceIn(30, 180),
            autoSchedulingBreakDurationMinutes = (prefs[Keys.AUTO_SCHEDULING_BREAK_DURATION_MINUTES] ?: 15).coerceIn(5, 30),
            autoSchedulingBackgroundThrottleMinutes = (prefs[Keys.AUTO_SCHEDULING_BACKGROUND_THROTTLE_MINUTES] ?: 30).coerceIn(15, 240),
            yearlyGoals = parseAffirmations(prefs[Keys.YEARLY_GOALS]),
            weeklyGoals = parseAffirmations(prefs[Keys.WEEKLY_GOALS]),
            lastYearlyGoalShownYear = prefs[Keys.LAST_YEARLY_GOAL_SHOWN_YEAR] ?: 0,
            lastWeeklyGoalShownWeek = prefs[Keys.LAST_WEEKLY_GOAL_SHOWN_WEEK] ?: 0,
            lastWeeklyGoalShownYear = prefs[Keys.LAST_WEEKLY_GOAL_SHOWN_YEAR] ?: 0,
            lastYearlyGoalHandledYear = prefs[Keys.LAST_YEARLY_GOAL_HANDLED_YEAR] ?: 0,
            lastWeeklyGoalHandledWeek = prefs[Keys.LAST_WEEKLY_GOAL_HANDLED_WEEK] ?: 0,
            woopEnabled = prefs[Keys.WOOP_ENABLED] ?: true,
            autoTrackerEnabled = prefs[Keys.AUTO_TRACKER_ENABLED] ?: false,
            dailyPlanNotificationsEnabled = prefs[Keys.DAILY_PLAN_NOTIFICATIONS_ENABLED] ?: false,
            streakNotificationsEnabled = prefs[Keys.STREAK_NOTIFICATIONS_ENABLED] ?: false,
            autonomyNudgeNotificationsEnabled = prefs[Keys.AUTONOMY_NUDGE_NOTIFICATIONS_ENABLED] ?: false,
            deadlineReminderNotificationsEnabled = prefs[Keys.DEADLINE_REMINDER_NOTIFICATIONS_ENABLED] ?: true,
            deadlineEscalationNotificationsEnabled = prefs[Keys.DEADLINE_ESCALATION_NOTIFICATIONS_ENABLED] ?: true,
            energyRecoveryAlertsEnabled = prefs[Keys.ENERGY_RECOVERY_ALERTS_ENABLED] ?: false,
            recoveryThresholdAutoPersonalized = prefs[Keys.RECOVERY_THRESHOLD_AUTO_PERSONALIZED] ?: true,
            recoveryThresholdBasePercent = (prefs[Keys.RECOVERY_THRESHOLD_BASE_PERCENT] ?: 45).coerceIn(20, 75),
            lastRecoveryAlertSentAtMillis = prefs[Keys.LAST_RECOVERY_ALERT_SENT_AT_MILLIS] ?: 0L,
            dailyPlanNotificationHour = prefs[Keys.DAILY_PLAN_NOTIFICATION_HOUR] ?: 7,
            streakCheckNotificationHour = prefs[Keys.STREAK_CHECK_NOTIFICATION_HOUR] ?: 21,
            deadlinesSoundProfile = prefs[Keys.DEADLINES_SOUND_PROFILE] ?: "URGENT_BEACON",
            focusSoundProfile = prefs[Keys.FOCUS_SOUND_PROFILE] ?: "FOCUS_GONG",
            checkInsSoundProfile = prefs[Keys.CHECK_INS_SOUND_PROFILE] ?: "BRIGHT_HORIZON",
            notificationVibrationMode = prefs[Keys.NOTIFICATION_VIBRATION_MODE] ?: "STRONG",
            notificationHeadsUpEnabled = prefs[Keys.NOTIFICATION_HEADS_UP_ENABLED] ?: true,
            userGuidePromptShown = prefs[Keys.USER_GUIDE_PROMPT_SHOWN] ?: false,
            leftPageQuickNote = prefs[Keys.LEFT_PAGE_QUICK_NOTE] ?: "",
            manualChronotype = prefs[Keys.MANUAL_CHRONOTYPE],
            quizChronotype = prefs[Keys.QUIZ_CHRONOTYPE],
            quizProgress = prefs[Keys.QUIZ_PROGRESS] ?: "{}",
            meqScore = prefs[Keys.MEQ_SCORE] ?: 0,
            sleepPressurePoints = prefs[Keys.SLEEP_PRESSURE_POINTS] ?: 0,
            sleepPressureTrackingStartedAtMillis = prefs[Keys.SLEEP_PRESSURE_TRACKING_STARTED_AT] ?: 0L,
            sleepPressureLastComputedAtMillis = prefs[Keys.SLEEP_PRESSURE_LAST_COMPUTED_AT] ?: 0L,
            autoFallbackSleepInsertionEnabled = prefs[Keys.AUTO_FALLBACK_SLEEP_INSERTION_ENABLED] ?: true,
            usageSmartSleepEnabled = prefs[Keys.USAGE_SMART_SLEEP_ENABLED] ?: true,
            sleepScheduleShiftDismissedUntilMillis = prefs[Keys.SLEEP_SCHEDULE_SHIFT_DISMISSED_UNTIL] ?: 0L,
            dismissedSleepFallbacks = prefs[Keys.DISMISSED_SLEEP_FALLBACKS] ?: emptySet(),
            dailyDeepWorkTargetMinutes = (prefs[Keys.DAILY_DEEP_WORK_TARGET_MINUTES] ?: 240).coerceIn(30, 720),
            distractingPackages = prefs[Keys.DISTRACTING_PACKAGES] ?: BehavioralSupportService.DEFAULT_DISTRACTING_PACKAGES,
            momentInterruptionSensitivity = (prefs[Keys.MOMENT_INTERRUPTION_SENSITIVITY] ?: 1.0f).coerceIn(0.5f, 2.0f),
            momentNotificationSensitivity = (prefs[Keys.MOMENT_NOTIFICATION_SENSITIVITY] ?: 1.0f).coerceIn(0.5f, 2.0f),
            momentTaskPressureSensitivity = (prefs[Keys.MOMENT_TASK_PRESSURE_SENSITIVITY] ?: 1.0f).coerceIn(0.5f, 2.0f),
            energyTelemetryEnabled = prefs[Keys.ENERGY_TELEMETRY_ENABLED] ?: true,
            energyTelemetryRetentionDays = (prefs[Keys.ENERGY_TELEMETRY_RETENTION_DAYS] ?: 30).coerceIn(1, 90),
            morningTuneSleepWeight = prefs[Keys.MORNING_TUNE_SLEEP_WEIGHT] ?: 0.30f,
            morningTuneWakeWeight = prefs[Keys.MORNING_TUNE_WAKE_WEIGHT] ?: 0.25f,
            morningTuneBehaviorWeight = prefs[Keys.MORNING_TUNE_BEHAVIOR_WEIGHT] ?: 0.25f,
            morningTuneBaseWeight = prefs[Keys.MORNING_TUNE_BASE_WEIGHT] ?: 0.20f,
            morningTuneUpdatedAtMillis = prefs[Keys.MORNING_TUNE_UPDATED_AT] ?: 0L,
            morningTuneVersion = prefs[Keys.MORNING_TUNE_VERSION] ?: 1,
            adaptivePeakFreezeEnabled = prefs[Keys.ADAPTIVE_PEAK_FREEZE_ENABLED] ?: false,
            peakQualityDegradeStreak = prefs[Keys.PEAK_QUALITY_DEGRADE_STREAK] ?: 0,
            peakConfidenceAbstentionEnabled = prefs[Keys.PEAK_CONFIDENCE_ABSTENTION_ENABLED] ?: false,
            peakConfidenceAbstentionReason = prefs[Keys.PEAK_CONFIDENCE_ABSTENTION_REASON] ?: "",
            peakConfidenceAbstentionTriggerCount = (prefs[Keys.PEAK_CONFIDENCE_ABSTENTION_TRIGGER_COUNT] ?: 0).coerceAtLeast(0),
            peakConfidenceAbstentionRecoveryCount = (prefs[Keys.PEAK_CONFIDENCE_ABSTENTION_RECOVERY_COUNT] ?: 0).coerceAtLeast(0),
            peakConfidenceAbstentionLastChangedAtMillis = prefs[Keys.PEAK_CONFIDENCE_ABSTENTION_LAST_CHANGED_AT] ?: 0L,
            peakConfidenceAbstentionReasonFreezeCount = (prefs[Keys.PEAK_CONFIDENCE_ABSTENTION_REASON_FREEZE_COUNT] ?: 0).coerceAtLeast(0),
            peakConfidenceAbstentionReasonLowSamplesCount = (prefs[Keys.PEAK_CONFIDENCE_ABSTENTION_REASON_LOW_SAMPLES_COUNT] ?: 0).coerceAtLeast(0),
            peakConfidenceAbstentionReasonLowCoverageCount = (prefs[Keys.PEAK_CONFIDENCE_ABSTENTION_REASON_LOW_COVERAGE_COUNT] ?: 0).coerceAtLeast(0),
            peakConfidenceAbstentionReasonWakeVarianceCount = (prefs[Keys.PEAK_CONFIDENCE_ABSTENTION_REASON_WAKE_VARIANCE_COUNT] ?: 0).coerceAtLeast(0),
            peakConfidenceAbstentionReasonDivergenceCount = (prefs[Keys.PEAK_CONFIDENCE_ABSTENTION_REASON_DIVERGENCE_COUNT] ?: 0).coerceAtLeast(0),
            peakConfidenceAbstentionReasonOtherCount = (prefs[Keys.PEAK_CONFIDENCE_ABSTENTION_REASON_OTHER_COUNT] ?: 0).coerceAtLeast(0),
            manualPeakProfileEnabled = prefs[Keys.MANUAL_PEAK_PROFILE_ENABLED] ?: false,
            manualPeakProfileType = prefs[Keys.MANUAL_PEAK_PROFILE_TYPE] ?: "AUTO",
            manualPeakAnchorMinuteOfDay = prefs[Keys.MANUAL_PEAK_ANCHOR_MINUTE_OF_DAY] ?: 360,
            manualPeakWindow1StartOffsetMinutes = prefs[Keys.MANUAL_PEAK_WINDOW_1_START_OFFSET] ?: 0,
            manualPeakWindow2StartOffsetMinutes = prefs[Keys.MANUAL_PEAK_WINDOW_2_START_OFFSET] ?: 570,
            manualPeakWindow3StartOffsetMinutes = prefs[Keys.MANUAL_PEAK_WINDOW_3_START_OFFSET] ?: 810,
            manualPeakWindow1DurationMinutes = prefs[Keys.MANUAL_PEAK_WINDOW_1_DURATION] ?: 210,
            manualPeakWindow2DurationMinutes = prefs[Keys.MANUAL_PEAK_WINDOW_2_DURATION] ?: 150,
            manualPeakWindow3DurationMinutes = prefs[Keys.MANUAL_PEAK_WINDOW_3_DURATION] ?: 60,
            manualPeakWindow1Amplitude = prefs[Keys.MANUAL_PEAK_WINDOW_1_AMPLITUDE] ?: 1.0f,
            manualPeakWindow2Amplitude = prefs[Keys.MANUAL_PEAK_WINDOW_2_AMPLITUDE] ?: 0.8f,
            manualPeakWindow3Amplitude = prefs[Keys.MANUAL_PEAK_WINDOW_3_AMPLITUDE] ?: 0.6f,
            protectedTimeSlots = parseProtectedTimeSlots(prefs[Keys.PROTECTED_TIME_SLOTS]),
            dynamicColorEnabled = prefs[Keys.DYNAMIC_COLOR_ENABLED] ?: false,
            amoledDarkEnabled = prefs[Keys.AMOLED_DARK_ENABLED] ?: false,
            dndEnabled = prefs[Keys.DND_ENABLED] ?: true,
            useV2Ui = prefs[Keys.USE_V2_UI] ?: true,
            geminiApiKey = prefs[Keys.GEMINI_API_KEY] ?: "",
            geminiAiEnabled = prefs[Keys.GEMINI_AI_ENABLED] ?: true,
            adaptiveSystemDirective = prefs[Keys.ADAPTIVE_SYSTEM_DIRECTIVE] ?: "",
            weeklyAiAuditJson = prefs[Keys.WEEKLY_AI_AUDIT_JSON] ?: "",
            recentlyDeletedTasksJson = prefs[Keys.RECENTLY_DELETED_TASKS_JSON] ?: "[]",
            stimulantLogsJson = prefs[Keys.STIMULANT_LOGS_JSON] ?: "[]",
            quickPhysiologicalLogsJson = prefs[Keys.QUICK_PHYSIOLOGICAL_LOGS_JSON] ?: "[]",
            schedulingRejectionsJson = prefs[Keys.SCHEDULING_REJECTIONS_JSON] ?: "{}",
            calendarSyncScope = prefs[Keys.CALENDAR_SYNC_SCOPE] ?: "FROGS_AND_LOCKED",
            calendarSyncTargetId = prefs[Keys.CALENDAR_SYNC_TARGET_ID]?.takeIf { it != -1L },
            lastCalendarInboundSyncAt = prefs[Keys.LAST_CALENDAR_INBOUND_SYNC_AT] ?: 0L,
            overtimeEnabledEpochDay = prefs[Keys.OVERTIME_ENABLED_EPOCH_DAY] ?: 0L,
            eveningShutdownCycleKey = prefs[Keys.EVENING_SHUTDOWN_CYCLE_KEY] ?: 0L,
            checkInsMasterEnabled = prefs[Keys.CHECK_INS_MASTER_ENABLED] ?: true,
            checkInConfigJson = prefs[Keys.CHECK_IN_CONFIG_JSON] ?: "",
            dailyCheckInStateJson = prefs[Keys.DAILY_CHECK_IN_STATE_JSON] ?: "",
            lastCheckInPromptAtMillis = prefs[Keys.LAST_CHECK_IN_PROMPT_AT_MILLIS] ?: 0L,
            wellnessNudgesEnabled = prefs[Keys.WELLNESS_NUDGES_ENABLED] ?: false,
            hydrationIntervalMinutes = (prefs[Keys.HYDRATION_INTERVAL_MINUTES] ?: 90).coerceIn(30, 180),
            focusBreakThresholdMinutes = (prefs[Keys.FOCUS_BREAK_THRESHOLD_MINUTES] ?: 50).coerceIn(25, 120),
            todayHydrationCount = (prefs[Keys.TODAY_HYDRATION_COUNT] ?: 0).coerceAtLeast(0),
            todayHydrationEpochDay = prefs[Keys.TODAY_HYDRATION_EPOCH_DAY] ?: 0L,
            lastHydrationLoggedAtMillis = prefs[Keys.LAST_HYDRATION_LOGGED_AT_MILLIS] ?: 0L,
            lastWellnessNudgeDismissedAtMillis = prefs[Keys.LAST_WELLNESS_NUDGE_DISMISSED_AT_MILLIS] ?: 0L,
            restBreakLogsJson = prefs[Keys.REST_BREAK_LOGS_JSON] ?: "[]",
            lastRestCheckInPromptAtMillis = prefs[Keys.LAST_REST_CHECK_IN_PROMPT_AT_MILLIS] ?: 0L,
            nextRestCheckInAllowedAtMillis = prefs[Keys.NEXT_REST_CHECK_IN_ALLOWED_AT_MILLIS] ?: 0L,
            lastEnergyBoosterNudgeAtMillis = prefs[Keys.LAST_ENERGY_BOOSTER_NUDGE_AT_MILLIS] ?: 0L,
            snoozedEnergyBoosterUntilMillis = prefs[Keys.SNOOZED_ENERGY_BOOSTER_UNTIL_MILLIS] ?: 0L,
            boosterAffinityJson = prefs[Keys.BOOSTER_AFFINITY_JSON] ?: "{}",
            bodyDoublingEnabled = prefs[Keys.BODY_DOUBLING_ENABLED] ?: false,
            bodyDoublingIntervalMinutes = (prefs[Keys.BODY_DOUBLING_INTERVAL_MINUTES] ?: 5).coerceIn(1, 30),
            bodyDoublingSoundEnabled = prefs[Keys.BODY_DOUBLING_SOUND_ENABLED] ?: true,
            bodyDoublingHaloOnly = prefs[Keys.BODY_DOUBLING_HALO_ONLY] ?: false,
            nextUpMlStateJson = prefs[Keys.NEXT_UP_ML_STATE_JSON] ?: "",
            dailyWillpowerMoodJson = prefs[Keys.DAILY_WILLPOWER_MOOD_JSON] ?: "",
            activeWorkContextPreset = prefs[Keys.ACTIVE_WORK_CONTEXT_PRESET] ?: "ANYWHERE",
            lastEveningGapWrapUpEpochDay = prefs[Keys.LAST_EVENING_GAP_WRAP_UP_EPOCH_DAY] ?: 0L,
            onboardingCompletedAtMillis = prefs[Keys.ONBOARDING_COMPLETED_AT_MILLIS] ?: 0L,
            firstWinCompleted = prefs[Keys.FIRST_WIN_COMPLETED]
                ?: ((prefs[Keys.ONBOARDING_COMPLETED] ?: false) ||
                    (prefs[Keys.TOTAL_TASKS_COMPLETED] ?: 0) > 0 ||
                    (prefs[Keys.TOTAL_FOCUS_MINUTES] ?: 0) > 0),
            activePresetId = prefs[Keys.ACTIVE_PRESET_ID]
                ?: com.neuroflow.app.data.local.entity.FlowPresetEntity.BUILT_IN_BALANCED_HEALTH,
            isPresetCustomized = prefs[Keys.IS_PRESET_CUSTOMIZED] ?: false,
            woopAutoPromptOnStart = prefs[Keys.WOOP_AUTO_PROMPT_ON_START] ?: false,
            activeSoundscapeType = prefs[Keys.ACTIVE_SOUNDSCAPE_TYPE] ?: "",
            autoShieldHyperFocus = prefs[Keys.AUTO_SHIELD_HYPERFOCUS] ?: false,
            flowChainAutoContinueEnabled = prefs[Keys.FLOW_CHAIN_AUTO_CONTINUE_ENABLED] ?: true,
            caffeineCutoffHoursBeforeBed = (prefs[Keys.CAFFEINE_CUTOFF_HOURS_BEFORE_BED] ?: 9).coerceIn(4, 14),
            hydrationTargetCount = (prefs[Keys.HYDRATION_TARGET_COUNT] ?: 10).coerceIn(4, 20),
            byokBannerDismissed = prefs[Keys.BYOK_BANNER_DISMISSED] ?: false,
            notificationPrePrimerShown = prefs[Keys.NOTIFICATION_PRE_PRIMER_SHOWN] ?: false,
            popupAggressivenessMode = prefs[Keys.POPUP_AGGRESSIVENESS_MODE]
                ?: com.neuroflow.app.domain.assistant.PopupAggressivenessMode.ASSERTIVE.key,
            popupModalTakeoverEnabled = prefs[Keys.POPUP_MODAL_TAKEOVER_ENABLED] ?: true,
            popupStickyCriticalNotificationsEnabled = prefs[Keys.POPUP_STICKY_CRITICAL_NOTIFICATIONS_ENABLED] ?: true,
            popupHabitLearningEnabled = prefs[Keys.POPUP_HABIT_LEARNING_ENABLED] ?: true,
            popupStaleDecayEnabled = prefs[Keys.POPUP_STALE_DECAY_ENABLED] ?: true,
            popupStaleThresholdMinutes = (prefs[Keys.POPUP_STALE_THRESHOLD_MINUTES] ?: 90).coerceIn(15, 720),
            popupStaleDecayRatePerHour = (prefs[Keys.POPUP_STALE_DECAY_RATE_PER_HOUR] ?: 15).coerceIn(5, 60),
            popupStaleFloorPolicy = prefs[Keys.POPUP_STALE_FLOOR_POLICY]
                ?: com.neuroflow.app.domain.assistant.PopupStaleFloorPolicy.DROP_TO_INLINE.key,
            popupStaleDecayExemptCritical = prefs[Keys.POPUP_STALE_DECAY_EXEMPT_CRITICAL] ?: false,
            popupHabitTelemetryJson = prefs[Keys.POPUP_HABIT_TELEMETRY_JSON] ?: "{}",
            deferredPopupQueueJson = prefs[Keys.DEFERRED_POPUP_QUEUE_JSON] ?: "[]",
            focusEndedFlushPendingAtMillis = prefs[Keys.FOCUS_ENDED_FLUSH_PENDING_AT_MILLIS] ?: 0L,
            distractionGuardEnabled = prefs[Keys.DISTRACTION_GUARD_ENABLED] ?: true,
            distractionTriggerMode = prefs[Keys.DISTRACTION_TRIGGER_MODE]
                ?: com.neuroflow.app.domain.assistant.DistractionTriggerMode.SMART_HYBRID.key,
            distractionDwellThresholdMinutes = (prefs[Keys.DISTRACTION_DWELL_THRESHOLD_MINUTES] ?: 4).coerceIn(1, 15),
            distractionMaxStrikesPerEpisode = (prefs[Keys.DISTRACTION_MAX_STRIKES_PER_EPISODE] ?: 2).coerceIn(1, 2),
            distractionFollowUpGapMinutes = (prefs[Keys.DISTRACTION_FOLLOW_UP_GAP_MINUTES] ?: 3).coerceIn(2, 10),
            distractionDailyBudgetCap = (prefs[Keys.DISTRACTION_DAILY_BUDGET_CAP] ?: 4).coerceIn(1, 12),
            distractionDismissBackoffBaseMinutes = (prefs[Keys.DISTRACTION_DISMISS_BACKOFF_BASE_MINUTES] ?: 20).coerceIn(10, 60),
            distractionOffDutyUntilMillis = prefs[Keys.DISTRACTION_OFF_DUTY_UNTIL_MILLIS] ?: 0L,
            duolingoMaxUrgentEnabled = prefs[Keys.DUOLINGO_MAX_URGENT_ENABLED] ?: true,
            duolingoMaxSnoozeCapMinutes = (prefs[Keys.DUOLINGO_MAX_SNOOZE_CAP_MINUTES] ?: 30).coerceIn(10, 30),
            distractionGuardStateJson = prefs[Keys.DISTRACTION_GUARD_STATE_JSON] ?: "{}"
        )
    }

    companion object {
        private val jsonStringListCache = java.util.concurrent.ConcurrentHashMap<String, List<String>>()
        private val protectedSlotsCache = java.util.concurrent.ConcurrentHashMap<String, List<ProtectedTimeSlot>>()

        internal fun parseColorScheme(raw: String?): AppColorScheme =
            runCatching {
                AppColorScheme.valueOf(raw ?: AppColorScheme.NORDIC_INK.name)
            }.getOrDefault(AppColorScheme.NORDIC_INK)

        internal fun parseAffirmations(json: String?): List<String> {
            if (json.isNullOrBlank()) return emptyList()
            return jsonStringListCache.computeIfAbsent(json) { raw ->
                try {
                    val arr = JSONArray(raw)
                    List(arr.length()) { arr.getString(it) }
                } catch (_: Exception) { emptyList() }
            }
        }

        internal fun encodeAffirmations(list: List<String>): String {
            val arr = JSONArray()
            list.forEach { arr.put(it) }
            return arr.toString()
        }

        internal fun parseProtectedTimeSlots(json: String?): List<ProtectedTimeSlot> {
            if (json.isNullOrBlank()) return emptyList()
            return protectedSlotsCache.computeIfAbsent(json) { raw ->
                try {
                    val arr = JSONArray(raw)
                    val list = mutableListOf<ProtectedTimeSlot>()
                    for (i in 0 until arr.length()) {
                        val obj = arr.getJSONObject(i)
                        list.add(
                            ProtectedTimeSlot(
                                id = obj.optString("id", java.util.UUID.randomUUID().toString()),
                                label = obj.optString("label", "Protected Block"),
                                startMinuteOfDay = obj.optInt("startMinuteOfDay", 480).coerceIn(0, 1439),
                                durationMinutes = obj.optInt("durationMinutes", 60).coerceIn(10, 360),
                                recurrence = runCatching { PtsRecurrence.valueOf(obj.optString("recurrence", "DAILY")) }.getOrDefault(PtsRecurrence.DAILY),
                                weekdayBitmask = obj.optInt("weekdayBitmask", 0b1111111),
                                category = runCatching { PtsCategory.valueOf(obj.optString("category", "BREAK")) }.getOrDefault(PtsCategory.BREAK),
                                recoveryBufferMinutes = obj.optInt("recoveryBufferMinutes", 0).coerceIn(0, 120),
                                isEnabled = obj.optBoolean("isEnabled", true),
                                dateMillis = if (obj.has("dateMillis") && !obj.isNull("dateMillis")) obj.optLong("dateMillis") else null,
                                originPresetId = if (obj.has("originPresetId") && !obj.isNull("originPresetId")) {
                                    obj.optString("originPresetId").takeIf { it.isNotBlank() }
                                } else null
                            )
                        )
                    }
                    list
                } catch (_: Exception) {
                    emptyList()
                }
            }
        }

        internal fun encodeProtectedTimeSlots(list: List<ProtectedTimeSlot>): String {
            val arr = JSONArray()
            list.forEach { slot ->
                val obj = JSONObject().apply {
                    put("id", slot.id)
                    put("label", slot.label)
                    put("startMinuteOfDay", slot.startMinuteOfDay)
                    put("durationMinutes", slot.durationMinutes)
                    put("recurrence", slot.recurrence.name)
                    put("weekdayBitmask", slot.weekdayBitmask)
                    put("category", slot.category.name)
                    put("recoveryBufferMinutes", slot.recoveryBufferMinutes)
                    put("isEnabled", slot.isEnabled)
                    if (slot.dateMillis != null) {
                        put("dateMillis", slot.dateMillis)
                    }
                    if (!slot.originPresetId.isNullOrBlank()) {
                        put("originPresetId", slot.originPresetId)
                    }
                }
                arr.put(obj)
            }
            return arr.toString()
        }
    }

    suspend fun updatePreferences(update: (UserPreferences) -> UserPreferences) {
        context.dataStore.edit { prefs ->
            val currentWakeHour = (prefs[Keys.WAKE_UP_HOUR] ?: 7).coerceIn(0, 23)
            val current = UserPreferences(
                wakeUpHour = currentWakeHour,
                wakeTimeHour = currentWakeHour,
                wakeTimeMinute = (prefs[Keys.WAKE_TIME_MINUTE] ?: 0).coerceIn(0, 59),
                sleepHour = prefs[Keys.SLEEP_HOUR] ?: 23,
                peakEnergyStart = prefs[Keys.PEAK_ENERGY_START] ?: 9,
                peakEnergyEnd = prefs[Keys.PEAK_ENERGY_END] ?: 12,
                workDayStart = prefs[Keys.WORK_DAY_START] ?: 8,
                workDayEnd = prefs[Keys.WORK_DAY_END] ?: 20,
                defaultPomodoroMinutes = prefs[Keys.DEFAULT_POMODORO_MINUTES] ?: 25,
                defaultBreakMinutes = prefs[Keys.DEFAULT_BREAK_MINUTES] ?: 5,
                identityLabel = prefs[Keys.IDENTITY_LABEL] ?: "",
                topGoal = prefs[Keys.TOP_GOAL] ?: "",
                dailyStreak = prefs[Keys.DAILY_STREAK] ?: 0,
                lastActiveDate = prefs[Keys.LAST_ACTIVE_DATE] ?: 0L,
                longestStreak = prefs[Keys.LONGEST_STREAK] ?: 0,
                totalTasksCompleted = prefs[Keys.TOTAL_TASKS_COMPLETED] ?: 0,
                totalFocusMinutes = prefs[Keys.TOTAL_FOCUS_MINUTES] ?: 0,
                weightQuadrant = prefs[Keys.WEIGHT_QUADRANT] ?: 1.0f,
                weightDeadlineUrgency = prefs[Keys.WEIGHT_DEADLINE_URGENCY] ?: 1.0f,
                weightPriorityLevel = prefs[Keys.WEIGHT_PRIORITY_LEVEL] ?: 1.0f,
                weightDuration = prefs[Keys.WEIGHT_DURATION] ?: 1.0f,
                weightImpact = prefs[Keys.WEIGHT_IMPACT] ?: 1.0f,
                weightFocusMode = prefs[Keys.WEIGHT_FOCUS_MODE] ?: 1.0f,
                weightCircadianMatch = prefs[Keys.WEIGHT_CIRCADIAN_MATCH] ?: 1.0f,
                weightFrogBonus = prefs[Keys.WEIGHT_FROG_BONUS] ?: 1.0f,
                weightPlanBoost = prefs[Keys.WEIGHT_PLAN_BOOST] ?: 1.0f,
                weightSessionProgress = prefs[Keys.WEIGHT_SESSION_PROGRESS] ?: 1.0f,
                weightEnjoyment = prefs[Keys.WEIGHT_ENJOYMENT] ?: 1.0f,
            enjoymentForecastBias = prefs[Keys.ENJOYMENT_FORECAST_BIAS] ?: 0f,
                onboardingCompleted = prefs[Keys.ONBOARDING_COMPLETED] ?: false,
                theme = try {
                    AppTheme.valueOf(prefs[Keys.THEME] ?: AppTheme.SYSTEM.name)
                } catch (_: Exception) { AppTheme.SYSTEM },
                colorScheme = parseColorScheme(prefs[Keys.COLOR_SCHEME]),
                weeklyIntent = prefs[Keys.WEEKLY_INTENT] ?: "",
                weeklyIntentIsoWeek = prefs[Keys.WEEKLY_INTENT_ISO_WEEK] ?: 0,
                weeklyIntentIsoYear = prefs[Keys.WEEKLY_INTENT_ISO_YEAR] ?: 0,
                lastFreshStartShownWeek = prefs[Keys.LAST_FRESH_START_SHOWN_WEEK] ?: 0,
                lastFreshStartShownYear = prefs[Keys.LAST_FRESH_START_SHOWN_YEAR] ?: 0,
                lastAppOpenMillis = prefs[Keys.LAST_APP_OPEN_MILLIS] ?: 0L,
                firstAppOpenMillis = prefs[Keys.FIRST_APP_OPEN_MILLIS] ?: 0L,
                detectedPeakStart = prefs[Keys.DETECTED_PEAK_START] ?: -1,
                detectedPeakEnd = prefs[Keys.DETECTED_PEAK_END] ?: -1,
                detectedPeakMinuteOfDay = prefs[Keys.DETECTED_PEAK_MINUTE_OF_DAY] ?: -1,
                peakDetectionConfidence = prefs[Keys.PEAK_DETECTION_CONFIDENCE] ?: 0f,
                effectivePeakStart = prefs[Keys.EFFECTIVE_PEAK_START] ?: -1,
                effectivePeakEnd = prefs[Keys.EFFECTIVE_PEAK_END] ?: -1,
                effectivePeakMinuteOfDay = prefs[Keys.EFFECTIVE_PEAK_MINUTE_OF_DAY] ?: -1,
                quizPeakEnabled = prefs[Keys.QUIZ_PEAK_ENABLED] ?: true,
                affirmations = parseAffirmations(prefs[Keys.AFFIRMATIONS]),
                tagCatalog = if (prefs.contains(Keys.TAG_CATALOG)) {
                    parseAffirmations(prefs[Keys.TAG_CATALOG])
                } else {
                    TaskTagSchedulingProfile.starterTags
                },
                autoSchedulingEnabled = prefs[Keys.AUTO_SCHEDULING_ENABLED] ?: true,
                isAutoScheduleToggleOn = prefs[Keys.IS_AUTO_SCHEDULE_TOGGLE_ON] ?: false,
                autoSchedulingHorizonDays = (prefs[Keys.AUTO_SCHEDULING_HORIZON_DAYS] ?: 3).coerceIn(1, 7),
                autoSchedulingBreakAfterCognitiveMinutes = (prefs[Keys.AUTO_SCHEDULING_BREAK_AFTER_COGNITIVE_MINUTES] ?: 90).coerceIn(30, 180),
                autoSchedulingBreakDurationMinutes = (prefs[Keys.AUTO_SCHEDULING_BREAK_DURATION_MINUTES] ?: 15).coerceIn(5, 30),
                autoSchedulingBackgroundThrottleMinutes = (prefs[Keys.AUTO_SCHEDULING_BACKGROUND_THROTTLE_MINUTES] ?: 30).coerceIn(15, 240),
                yearlyGoals = parseAffirmations(prefs[Keys.YEARLY_GOALS]),
                weeklyGoals = parseAffirmations(prefs[Keys.WEEKLY_GOALS]),
                lastYearlyGoalShownYear = prefs[Keys.LAST_YEARLY_GOAL_SHOWN_YEAR] ?: 0,
                lastWeeklyGoalShownWeek = prefs[Keys.LAST_WEEKLY_GOAL_SHOWN_WEEK] ?: 0,
                lastWeeklyGoalShownYear = prefs[Keys.LAST_WEEKLY_GOAL_SHOWN_YEAR] ?: 0,
                lastYearlyGoalHandledYear = prefs[Keys.LAST_YEARLY_GOAL_HANDLED_YEAR] ?: 0,
                lastWeeklyGoalHandledWeek = prefs[Keys.LAST_WEEKLY_GOAL_HANDLED_WEEK] ?: 0,
                woopEnabled = prefs[Keys.WOOP_ENABLED] ?: true,
                autoTrackerEnabled = prefs[Keys.AUTO_TRACKER_ENABLED] ?: false,
                dailyPlanNotificationsEnabled = prefs[Keys.DAILY_PLAN_NOTIFICATIONS_ENABLED] ?: false,
                streakNotificationsEnabled = prefs[Keys.STREAK_NOTIFICATIONS_ENABLED] ?: false,
                autonomyNudgeNotificationsEnabled = prefs[Keys.AUTONOMY_NUDGE_NOTIFICATIONS_ENABLED] ?: false,
                deadlineReminderNotificationsEnabled = prefs[Keys.DEADLINE_REMINDER_NOTIFICATIONS_ENABLED] ?: true,
                deadlineEscalationNotificationsEnabled = prefs[Keys.DEADLINE_ESCALATION_NOTIFICATIONS_ENABLED] ?: true,
                energyRecoveryAlertsEnabled = prefs[Keys.ENERGY_RECOVERY_ALERTS_ENABLED] ?: false,
                recoveryThresholdAutoPersonalized = prefs[Keys.RECOVERY_THRESHOLD_AUTO_PERSONALIZED] ?: true,
                recoveryThresholdBasePercent = (prefs[Keys.RECOVERY_THRESHOLD_BASE_PERCENT] ?: 45).coerceIn(20, 75),
                lastRecoveryAlertSentAtMillis = prefs[Keys.LAST_RECOVERY_ALERT_SENT_AT_MILLIS] ?: 0L,
                dailyPlanNotificationHour = prefs[Keys.DAILY_PLAN_NOTIFICATION_HOUR] ?: 7,
                streakCheckNotificationHour = prefs[Keys.STREAK_CHECK_NOTIFICATION_HOUR] ?: 21,
                deadlinesSoundProfile = prefs[Keys.DEADLINES_SOUND_PROFILE] ?: "URGENT_BEACON",
                focusSoundProfile = prefs[Keys.FOCUS_SOUND_PROFILE] ?: "FOCUS_GONG",
                checkInsSoundProfile = prefs[Keys.CHECK_INS_SOUND_PROFILE] ?: "BRIGHT_HORIZON",
                notificationVibrationMode = prefs[Keys.NOTIFICATION_VIBRATION_MODE] ?: "STRONG",
                notificationHeadsUpEnabled = prefs[Keys.NOTIFICATION_HEADS_UP_ENABLED] ?: true,
                userGuidePromptShown = prefs[Keys.USER_GUIDE_PROMPT_SHOWN] ?: false,
                leftPageQuickNote = prefs[Keys.LEFT_PAGE_QUICK_NOTE] ?: "",
                manualChronotype = prefs[Keys.MANUAL_CHRONOTYPE],
                quizChronotype = prefs[Keys.QUIZ_CHRONOTYPE],
                quizProgress = prefs[Keys.QUIZ_PROGRESS] ?: "{}",
                meqScore = prefs[Keys.MEQ_SCORE] ?: 0,
                sleepPressurePoints = prefs[Keys.SLEEP_PRESSURE_POINTS] ?: 0,
                sleepPressureTrackingStartedAtMillis = prefs[Keys.SLEEP_PRESSURE_TRACKING_STARTED_AT] ?: 0L,
                sleepPressureLastComputedAtMillis = prefs[Keys.SLEEP_PRESSURE_LAST_COMPUTED_AT] ?: 0L,
                autoFallbackSleepInsertionEnabled = prefs[Keys.AUTO_FALLBACK_SLEEP_INSERTION_ENABLED] ?: true,
                usageSmartSleepEnabled = prefs[Keys.USAGE_SMART_SLEEP_ENABLED] ?: true,
                sleepScheduleShiftDismissedUntilMillis = prefs[Keys.SLEEP_SCHEDULE_SHIFT_DISMISSED_UNTIL] ?: 0L,
                dismissedSleepFallbacks = prefs[Keys.DISMISSED_SLEEP_FALLBACKS] ?: emptySet(),
                dailyDeepWorkTargetMinutes = (prefs[Keys.DAILY_DEEP_WORK_TARGET_MINUTES] ?: 240).coerceIn(30, 720),
                distractingPackages = prefs[Keys.DISTRACTING_PACKAGES] ?: BehavioralSupportService.DEFAULT_DISTRACTING_PACKAGES,
                momentInterruptionSensitivity = (prefs[Keys.MOMENT_INTERRUPTION_SENSITIVITY] ?: 1.0f).coerceIn(0.5f, 2.0f),
                momentNotificationSensitivity = (prefs[Keys.MOMENT_NOTIFICATION_SENSITIVITY] ?: 1.0f).coerceIn(0.5f, 2.0f),
                momentTaskPressureSensitivity = (prefs[Keys.MOMENT_TASK_PRESSURE_SENSITIVITY] ?: 1.0f).coerceIn(0.5f, 2.0f),
                energyTelemetryEnabled = prefs[Keys.ENERGY_TELEMETRY_ENABLED] ?: true,
                energyTelemetryRetentionDays = (prefs[Keys.ENERGY_TELEMETRY_RETENTION_DAYS] ?: 30).coerceIn(1, 90),
                morningTuneSleepWeight = prefs[Keys.MORNING_TUNE_SLEEP_WEIGHT] ?: 0.30f,
                morningTuneWakeWeight = prefs[Keys.MORNING_TUNE_WAKE_WEIGHT] ?: 0.25f,
                morningTuneBehaviorWeight = prefs[Keys.MORNING_TUNE_BEHAVIOR_WEIGHT] ?: 0.25f,
                morningTuneBaseWeight = prefs[Keys.MORNING_TUNE_BASE_WEIGHT] ?: 0.20f,
                morningTuneUpdatedAtMillis = prefs[Keys.MORNING_TUNE_UPDATED_AT] ?: 0L,
                morningTuneVersion = prefs[Keys.MORNING_TUNE_VERSION] ?: 1,
                adaptivePeakFreezeEnabled = prefs[Keys.ADAPTIVE_PEAK_FREEZE_ENABLED] ?: false,
                peakQualityDegradeStreak = prefs[Keys.PEAK_QUALITY_DEGRADE_STREAK] ?: 0,
                peakConfidenceAbstentionEnabled = prefs[Keys.PEAK_CONFIDENCE_ABSTENTION_ENABLED] ?: false,
                peakConfidenceAbstentionReason = prefs[Keys.PEAK_CONFIDENCE_ABSTENTION_REASON] ?: "",
                peakConfidenceAbstentionTriggerCount = (prefs[Keys.PEAK_CONFIDENCE_ABSTENTION_TRIGGER_COUNT] ?: 0).coerceAtLeast(0),
                peakConfidenceAbstentionRecoveryCount = (prefs[Keys.PEAK_CONFIDENCE_ABSTENTION_RECOVERY_COUNT] ?: 0).coerceAtLeast(0),
                peakConfidenceAbstentionLastChangedAtMillis = prefs[Keys.PEAK_CONFIDENCE_ABSTENTION_LAST_CHANGED_AT] ?: 0L,
                peakConfidenceAbstentionReasonFreezeCount = (prefs[Keys.PEAK_CONFIDENCE_ABSTENTION_REASON_FREEZE_COUNT] ?: 0).coerceAtLeast(0),
                peakConfidenceAbstentionReasonLowSamplesCount = (prefs[Keys.PEAK_CONFIDENCE_ABSTENTION_REASON_LOW_SAMPLES_COUNT] ?: 0).coerceAtLeast(0),
                peakConfidenceAbstentionReasonLowCoverageCount = (prefs[Keys.PEAK_CONFIDENCE_ABSTENTION_REASON_LOW_COVERAGE_COUNT] ?: 0).coerceAtLeast(0),
                peakConfidenceAbstentionReasonWakeVarianceCount = (prefs[Keys.PEAK_CONFIDENCE_ABSTENTION_REASON_WAKE_VARIANCE_COUNT] ?: 0).coerceAtLeast(0),
                peakConfidenceAbstentionReasonDivergenceCount = (prefs[Keys.PEAK_CONFIDENCE_ABSTENTION_REASON_DIVERGENCE_COUNT] ?: 0).coerceAtLeast(0),
                peakConfidenceAbstentionReasonOtherCount = (prefs[Keys.PEAK_CONFIDENCE_ABSTENTION_REASON_OTHER_COUNT] ?: 0).coerceAtLeast(0),
                manualPeakProfileEnabled = prefs[Keys.MANUAL_PEAK_PROFILE_ENABLED] ?: false,
                manualPeakProfileType = prefs[Keys.MANUAL_PEAK_PROFILE_TYPE] ?: "AUTO",
                manualPeakAnchorMinuteOfDay = prefs[Keys.MANUAL_PEAK_ANCHOR_MINUTE_OF_DAY] ?: 360,
                manualPeakWindow1StartOffsetMinutes = prefs[Keys.MANUAL_PEAK_WINDOW_1_START_OFFSET] ?: 0,
                manualPeakWindow2StartOffsetMinutes = prefs[Keys.MANUAL_PEAK_WINDOW_2_START_OFFSET] ?: 570,
                manualPeakWindow3StartOffsetMinutes = prefs[Keys.MANUAL_PEAK_WINDOW_3_START_OFFSET] ?: 810,
                manualPeakWindow1DurationMinutes = prefs[Keys.MANUAL_PEAK_WINDOW_1_DURATION] ?: 210,
                manualPeakWindow2DurationMinutes = prefs[Keys.MANUAL_PEAK_WINDOW_2_DURATION] ?: 150,
                manualPeakWindow3DurationMinutes = prefs[Keys.MANUAL_PEAK_WINDOW_3_DURATION] ?: 60,
                manualPeakWindow1Amplitude = prefs[Keys.MANUAL_PEAK_WINDOW_1_AMPLITUDE] ?: 1.0f,
                manualPeakWindow2Amplitude = prefs[Keys.MANUAL_PEAK_WINDOW_2_AMPLITUDE] ?: 0.8f,
                manualPeakWindow3Amplitude = prefs[Keys.MANUAL_PEAK_WINDOW_3_AMPLITUDE] ?: 0.6f,
                protectedTimeSlots = parseProtectedTimeSlots(prefs[Keys.PROTECTED_TIME_SLOTS]),
                dynamicColorEnabled = prefs[Keys.DYNAMIC_COLOR_ENABLED] ?: false,
                amoledDarkEnabled = prefs[Keys.AMOLED_DARK_ENABLED] ?: false,
                dndEnabled = prefs[Keys.DND_ENABLED] ?: true,
                useV2Ui = prefs[Keys.USE_V2_UI] ?: true,
                geminiApiKey = prefs[Keys.GEMINI_API_KEY] ?: "",
                geminiAiEnabled = prefs[Keys.GEMINI_AI_ENABLED] ?: true,
                adaptiveSystemDirective = prefs[Keys.ADAPTIVE_SYSTEM_DIRECTIVE] ?: "",
                weeklyAiAuditJson = prefs[Keys.WEEKLY_AI_AUDIT_JSON] ?: "",
                recentlyDeletedTasksJson = prefs[Keys.RECENTLY_DELETED_TASKS_JSON] ?: "[]",
                stimulantLogsJson = prefs[Keys.STIMULANT_LOGS_JSON] ?: "[]",
                quickPhysiologicalLogsJson = prefs[Keys.QUICK_PHYSIOLOGICAL_LOGS_JSON] ?: "[]",
                schedulingRejectionsJson = prefs[Keys.SCHEDULING_REJECTIONS_JSON] ?: "{}",
                calendarSyncScope = prefs[Keys.CALENDAR_SYNC_SCOPE] ?: "FROGS_AND_LOCKED",
                calendarSyncTargetId = prefs[Keys.CALENDAR_SYNC_TARGET_ID]?.takeIf { it != -1L },
                lastCalendarInboundSyncAt = prefs[Keys.LAST_CALENDAR_INBOUND_SYNC_AT] ?: 0L,
                overtimeEnabledEpochDay = prefs[Keys.OVERTIME_ENABLED_EPOCH_DAY] ?: 0L,
                eveningShutdownCycleKey = prefs[Keys.EVENING_SHUTDOWN_CYCLE_KEY] ?: 0L,
                checkInsMasterEnabled = prefs[Keys.CHECK_INS_MASTER_ENABLED] ?: true,
                checkInConfigJson = prefs[Keys.CHECK_IN_CONFIG_JSON] ?: "",
                dailyCheckInStateJson = prefs[Keys.DAILY_CHECK_IN_STATE_JSON] ?: "",
                lastCheckInPromptAtMillis = prefs[Keys.LAST_CHECK_IN_PROMPT_AT_MILLIS] ?: 0L,
                wellnessNudgesEnabled = prefs[Keys.WELLNESS_NUDGES_ENABLED] ?: false,
                hydrationIntervalMinutes = (prefs[Keys.HYDRATION_INTERVAL_MINUTES] ?: 90).coerceIn(30, 180),
                focusBreakThresholdMinutes = (prefs[Keys.FOCUS_BREAK_THRESHOLD_MINUTES] ?: 50).coerceIn(25, 120),
                todayHydrationCount = (prefs[Keys.TODAY_HYDRATION_COUNT] ?: 0).coerceAtLeast(0),
                todayHydrationEpochDay = prefs[Keys.TODAY_HYDRATION_EPOCH_DAY] ?: 0L,
                lastHydrationLoggedAtMillis = prefs[Keys.LAST_HYDRATION_LOGGED_AT_MILLIS] ?: 0L,
                lastWellnessNudgeDismissedAtMillis = prefs[Keys.LAST_WELLNESS_NUDGE_DISMISSED_AT_MILLIS] ?: 0L,
                restBreakLogsJson = prefs[Keys.REST_BREAK_LOGS_JSON] ?: "[]",
                lastRestCheckInPromptAtMillis = prefs[Keys.LAST_REST_CHECK_IN_PROMPT_AT_MILLIS] ?: 0L,
                nextRestCheckInAllowedAtMillis = prefs[Keys.NEXT_REST_CHECK_IN_ALLOWED_AT_MILLIS] ?: 0L,
                lastEnergyBoosterNudgeAtMillis = prefs[Keys.LAST_ENERGY_BOOSTER_NUDGE_AT_MILLIS] ?: 0L,
                snoozedEnergyBoosterUntilMillis = prefs[Keys.SNOOZED_ENERGY_BOOSTER_UNTIL_MILLIS] ?: 0L,
                boosterAffinityJson = prefs[Keys.BOOSTER_AFFINITY_JSON] ?: "{}",
                bodyDoublingEnabled = prefs[Keys.BODY_DOUBLING_ENABLED] ?: false,
                bodyDoublingIntervalMinutes = (prefs[Keys.BODY_DOUBLING_INTERVAL_MINUTES] ?: 5).coerceIn(1, 30),
                bodyDoublingSoundEnabled = prefs[Keys.BODY_DOUBLING_SOUND_ENABLED] ?: true,
                bodyDoublingHaloOnly = prefs[Keys.BODY_DOUBLING_HALO_ONLY] ?: false,
                nextUpMlStateJson = prefs[Keys.NEXT_UP_ML_STATE_JSON] ?: "",
                dailyWillpowerMoodJson = prefs[Keys.DAILY_WILLPOWER_MOOD_JSON] ?: "",
                activeWorkContextPreset = prefs[Keys.ACTIVE_WORK_CONTEXT_PRESET] ?: "ANYWHERE",
                lastEveningGapWrapUpEpochDay = prefs[Keys.LAST_EVENING_GAP_WRAP_UP_EPOCH_DAY] ?: 0L,
                onboardingCompletedAtMillis = prefs[Keys.ONBOARDING_COMPLETED_AT_MILLIS] ?: 0L,
                firstWinCompleted = prefs[Keys.FIRST_WIN_COMPLETED]
                    ?: ((prefs[Keys.ONBOARDING_COMPLETED] ?: false) ||
                        (prefs[Keys.TOTAL_TASKS_COMPLETED] ?: 0) > 0 ||
                        (prefs[Keys.TOTAL_FOCUS_MINUTES] ?: 0) > 0),
                activePresetId = prefs[Keys.ACTIVE_PRESET_ID]
                    ?: com.neuroflow.app.data.local.entity.FlowPresetEntity.BUILT_IN_BALANCED_HEALTH,
                isPresetCustomized = prefs[Keys.IS_PRESET_CUSTOMIZED] ?: false,
                woopAutoPromptOnStart = prefs[Keys.WOOP_AUTO_PROMPT_ON_START] ?: false,
                activeSoundscapeType = prefs[Keys.ACTIVE_SOUNDSCAPE_TYPE] ?: "",
                autoShieldHyperFocus = prefs[Keys.AUTO_SHIELD_HYPERFOCUS] ?: false,
                flowChainAutoContinueEnabled = prefs[Keys.FLOW_CHAIN_AUTO_CONTINUE_ENABLED] ?: true,
                caffeineCutoffHoursBeforeBed = (prefs[Keys.CAFFEINE_CUTOFF_HOURS_BEFORE_BED] ?: 9).coerceIn(4, 14),
                hydrationTargetCount = (prefs[Keys.HYDRATION_TARGET_COUNT] ?: 10).coerceIn(4, 20),
                byokBannerDismissed = prefs[Keys.BYOK_BANNER_DISMISSED] ?: false,
                notificationPrePrimerShown = prefs[Keys.NOTIFICATION_PRE_PRIMER_SHOWN] ?: false,
                popupAggressivenessMode = prefs[Keys.POPUP_AGGRESSIVENESS_MODE]
                    ?: com.neuroflow.app.domain.assistant.PopupAggressivenessMode.ASSERTIVE.key,
                popupModalTakeoverEnabled = prefs[Keys.POPUP_MODAL_TAKEOVER_ENABLED] ?: true,
                popupStickyCriticalNotificationsEnabled = prefs[Keys.POPUP_STICKY_CRITICAL_NOTIFICATIONS_ENABLED] ?: true,
                popupHabitLearningEnabled = prefs[Keys.POPUP_HABIT_LEARNING_ENABLED] ?: true,
                popupStaleDecayEnabled = prefs[Keys.POPUP_STALE_DECAY_ENABLED] ?: true,
                popupStaleThresholdMinutes = (prefs[Keys.POPUP_STALE_THRESHOLD_MINUTES] ?: 90).coerceIn(15, 720),
                popupStaleDecayRatePerHour = (prefs[Keys.POPUP_STALE_DECAY_RATE_PER_HOUR] ?: 15).coerceIn(5, 60),
                popupStaleFloorPolicy = prefs[Keys.POPUP_STALE_FLOOR_POLICY]
                    ?: com.neuroflow.app.domain.assistant.PopupStaleFloorPolicy.DROP_TO_INLINE.key,
                popupStaleDecayExemptCritical = prefs[Keys.POPUP_STALE_DECAY_EXEMPT_CRITICAL] ?: false,
                popupHabitTelemetryJson = prefs[Keys.POPUP_HABIT_TELEMETRY_JSON] ?: "{}",
                deferredPopupQueueJson = prefs[Keys.DEFERRED_POPUP_QUEUE_JSON] ?: "[]",
                focusEndedFlushPendingAtMillis = prefs[Keys.FOCUS_ENDED_FLUSH_PENDING_AT_MILLIS] ?: 0L,
                distractionGuardEnabled = prefs[Keys.DISTRACTION_GUARD_ENABLED] ?: true,
                distractionTriggerMode = prefs[Keys.DISTRACTION_TRIGGER_MODE]
                    ?: com.neuroflow.app.domain.assistant.DistractionTriggerMode.SMART_HYBRID.key,
                distractionDwellThresholdMinutes = (prefs[Keys.DISTRACTION_DWELL_THRESHOLD_MINUTES] ?: 4).coerceIn(1, 15),
                distractionMaxStrikesPerEpisode = (prefs[Keys.DISTRACTION_MAX_STRIKES_PER_EPISODE] ?: 2).coerceIn(1, 2),
                distractionFollowUpGapMinutes = (prefs[Keys.DISTRACTION_FOLLOW_UP_GAP_MINUTES] ?: 3).coerceIn(2, 10),
                distractionDailyBudgetCap = (prefs[Keys.DISTRACTION_DAILY_BUDGET_CAP] ?: 4).coerceIn(1, 12),
                distractionDismissBackoffBaseMinutes = (prefs[Keys.DISTRACTION_DISMISS_BACKOFF_BASE_MINUTES] ?: 20).coerceIn(10, 60),
                distractionOffDutyUntilMillis = prefs[Keys.DISTRACTION_OFF_DUTY_UNTIL_MILLIS] ?: 0L,
                duolingoMaxUrgentEnabled = prefs[Keys.DUOLINGO_MAX_URGENT_ENABLED] ?: true,
                duolingoMaxSnoozeCapMinutes = (prefs[Keys.DUOLINGO_MAX_SNOOZE_CAP_MINUTES] ?: 30).coerceIn(10, 30),
                distractionGuardStateJson = prefs[Keys.DISTRACTION_GUARD_STATE_JSON] ?: "{}"
            )
            val updated = update(current)
            val nextWakeHour = if (updated.wakeTimeHour != current.wakeTimeHour && updated.wakeUpHour == current.wakeUpHour) {
                updated.wakeTimeHour
            } else {
                updated.wakeUpHour
            }.coerceIn(0, 23)
            prefs[Keys.WAKE_UP_HOUR] = nextWakeHour
            prefs[Keys.WAKE_TIME_MINUTE] = updated.wakeTimeMinute.coerceIn(0, 59)
            prefs[Keys.SLEEP_HOUR] = (if (updated.sleepHour >= 24) updated.sleepHour % 24 else updated.sleepHour).coerceIn(0, 23)
            prefs[Keys.PEAK_ENERGY_START] = updated.peakEnergyStart
            prefs[Keys.PEAK_ENERGY_END] = updated.peakEnergyEnd
            prefs[Keys.WORK_DAY_START] = updated.workDayStart
            prefs[Keys.WORK_DAY_END] = updated.workDayEnd
            prefs[Keys.DEFAULT_POMODORO_MINUTES] = updated.defaultPomodoroMinutes
            prefs[Keys.DEFAULT_BREAK_MINUTES] = updated.defaultBreakMinutes
            prefs[Keys.IDENTITY_LABEL] = updated.identityLabel
            prefs[Keys.TOP_GOAL] = updated.topGoal
            prefs[Keys.DAILY_STREAK] = updated.dailyStreak
            prefs[Keys.LAST_ACTIVE_DATE] = updated.lastActiveDate
            prefs[Keys.LONGEST_STREAK] = updated.longestStreak
            prefs[Keys.TOTAL_TASKS_COMPLETED] = updated.totalTasksCompleted
            prefs[Keys.TOTAL_FOCUS_MINUTES] = updated.totalFocusMinutes
            prefs[Keys.WEIGHT_QUADRANT] = updated.weightQuadrant
            prefs[Keys.WEIGHT_DEADLINE_URGENCY] = updated.weightDeadlineUrgency
            prefs[Keys.WEIGHT_PRIORITY_LEVEL] = updated.weightPriorityLevel
            prefs[Keys.WEIGHT_DURATION] = updated.weightDuration
            prefs[Keys.WEIGHT_IMPACT] = updated.weightImpact
            prefs[Keys.WEIGHT_FOCUS_MODE] = updated.weightFocusMode
            prefs[Keys.WEIGHT_CIRCADIAN_MATCH] = updated.weightCircadianMatch
            prefs[Keys.WEIGHT_FROG_BONUS] = updated.weightFrogBonus
            prefs[Keys.WEIGHT_PLAN_BOOST] = updated.weightPlanBoost
            prefs[Keys.WEIGHT_SESSION_PROGRESS] = updated.weightSessionProgress
            prefs[Keys.WEIGHT_ENJOYMENT] = updated.weightEnjoyment
            prefs[Keys.ENJOYMENT_FORECAST_BIAS] = updated.enjoymentForecastBias
            prefs[Keys.ONBOARDING_COMPLETED] = updated.onboardingCompleted
            prefs[Keys.THEME] = updated.theme.name
            prefs[Keys.COLOR_SCHEME] = updated.colorScheme.name
            prefs[Keys.WEEKLY_INTENT] = updated.weeklyIntent
            prefs[Keys.WEEKLY_INTENT_ISO_WEEK] = updated.weeklyIntentIsoWeek
            prefs[Keys.WEEKLY_INTENT_ISO_YEAR] = updated.weeklyIntentIsoYear
            prefs[Keys.LAST_FRESH_START_SHOWN_WEEK] = updated.lastFreshStartShownWeek
            prefs[Keys.LAST_FRESH_START_SHOWN_YEAR] = updated.lastFreshStartShownYear
            prefs[Keys.LAST_APP_OPEN_MILLIS] = updated.lastAppOpenMillis
            prefs[Keys.FIRST_APP_OPEN_MILLIS] = updated.firstAppOpenMillis
            prefs[Keys.DETECTED_PEAK_START] = updated.detectedPeakStart
            prefs[Keys.DETECTED_PEAK_END] = updated.detectedPeakEnd
            prefs[Keys.DETECTED_PEAK_MINUTE_OF_DAY] = updated.detectedPeakMinuteOfDay
            prefs[Keys.PEAK_DETECTION_CONFIDENCE] = updated.peakDetectionConfidence
            prefs[Keys.EFFECTIVE_PEAK_START] = updated.effectivePeakStart
            prefs[Keys.EFFECTIVE_PEAK_END] = updated.effectivePeakEnd
            prefs[Keys.EFFECTIVE_PEAK_MINUTE_OF_DAY] = updated.effectivePeakMinuteOfDay
            prefs[Keys.QUIZ_PEAK_ENABLED] = updated.quizPeakEnabled
            prefs[Keys.AFFIRMATIONS] = encodeAffirmations(updated.affirmations)
            prefs[Keys.TAG_CATALOG] = encodeAffirmations(updated.tagCatalog)
            prefs[Keys.AUTO_SCHEDULING_ENABLED] = updated.autoSchedulingEnabled
            prefs[Keys.IS_AUTO_SCHEDULE_TOGGLE_ON] = updated.isAutoScheduleToggleOn
            prefs[Keys.AUTO_SCHEDULING_HORIZON_DAYS] = updated.autoSchedulingHorizonDays.coerceIn(1, 7)
            prefs[Keys.AUTO_SCHEDULING_BREAK_AFTER_COGNITIVE_MINUTES] = updated.autoSchedulingBreakAfterCognitiveMinutes.coerceIn(30, 180)
            prefs[Keys.AUTO_SCHEDULING_BREAK_DURATION_MINUTES] = updated.autoSchedulingBreakDurationMinutes.coerceIn(5, 30)
            prefs[Keys.AUTO_SCHEDULING_BACKGROUND_THROTTLE_MINUTES] = updated.autoSchedulingBackgroundThrottleMinutes.coerceIn(15, 240)
            prefs[Keys.YEARLY_GOALS] = encodeAffirmations(updated.yearlyGoals)
            prefs[Keys.WEEKLY_GOALS] = encodeAffirmations(updated.weeklyGoals)
            prefs[Keys.LAST_YEARLY_GOAL_SHOWN_YEAR] = updated.lastYearlyGoalShownYear
            prefs[Keys.LAST_WEEKLY_GOAL_SHOWN_WEEK] = updated.lastWeeklyGoalShownWeek
            prefs[Keys.LAST_WEEKLY_GOAL_SHOWN_YEAR] = updated.lastWeeklyGoalShownYear
            prefs[Keys.LAST_YEARLY_GOAL_HANDLED_YEAR] = updated.lastYearlyGoalHandledYear
            prefs[Keys.LAST_WEEKLY_GOAL_HANDLED_WEEK] = updated.lastWeeklyGoalHandledWeek
            prefs[Keys.WOOP_ENABLED] = updated.woopEnabled
            prefs[Keys.AUTO_TRACKER_ENABLED] = updated.autoTrackerEnabled
            prefs[Keys.DAILY_PLAN_NOTIFICATIONS_ENABLED] = updated.dailyPlanNotificationsEnabled
            prefs[Keys.STREAK_NOTIFICATIONS_ENABLED] = updated.streakNotificationsEnabled
            prefs[Keys.AUTONOMY_NUDGE_NOTIFICATIONS_ENABLED] = updated.autonomyNudgeNotificationsEnabled
            prefs[Keys.DEADLINE_REMINDER_NOTIFICATIONS_ENABLED] = updated.deadlineReminderNotificationsEnabled
            prefs[Keys.DEADLINE_ESCALATION_NOTIFICATIONS_ENABLED] = updated.deadlineEscalationNotificationsEnabled
            prefs[Keys.ENERGY_RECOVERY_ALERTS_ENABLED] = updated.energyRecoveryAlertsEnabled
            prefs[Keys.RECOVERY_THRESHOLD_AUTO_PERSONALIZED] = updated.recoveryThresholdAutoPersonalized
            prefs[Keys.RECOVERY_THRESHOLD_BASE_PERCENT] = updated.recoveryThresholdBasePercent.coerceIn(20, 75)
            prefs[Keys.LAST_RECOVERY_ALERT_SENT_AT_MILLIS] = updated.lastRecoveryAlertSentAtMillis
            prefs[Keys.DAILY_PLAN_NOTIFICATION_HOUR] = updated.dailyPlanNotificationHour.coerceIn(0, 23)
            prefs[Keys.STREAK_CHECK_NOTIFICATION_HOUR] = updated.streakCheckNotificationHour.coerceIn(0, 23)
            prefs[Keys.DEADLINES_SOUND_PROFILE] = updated.deadlinesSoundProfile
            prefs[Keys.FOCUS_SOUND_PROFILE] = updated.focusSoundProfile
            prefs[Keys.CHECK_INS_SOUND_PROFILE] = updated.checkInsSoundProfile
            prefs[Keys.NOTIFICATION_VIBRATION_MODE] = updated.notificationVibrationMode
            prefs[Keys.NOTIFICATION_HEADS_UP_ENABLED] = updated.notificationHeadsUpEnabled
            prefs[Keys.USER_GUIDE_PROMPT_SHOWN] = updated.userGuidePromptShown
            prefs[Keys.LEFT_PAGE_QUICK_NOTE] = updated.leftPageQuickNote
            if (updated.manualChronotype != null) {
                prefs[Keys.MANUAL_CHRONOTYPE] = updated.manualChronotype
            } else {
                prefs.remove(Keys.MANUAL_CHRONOTYPE)
            }
            if (updated.quizChronotype != null) {
                prefs[Keys.QUIZ_CHRONOTYPE] = updated.quizChronotype
            } else {
                prefs.remove(Keys.QUIZ_CHRONOTYPE)
            }
            prefs[Keys.QUIZ_PROGRESS] = updated.quizProgress
            prefs[Keys.MEQ_SCORE] = updated.meqScore
            prefs[Keys.SLEEP_PRESSURE_POINTS] = updated.sleepPressurePoints
            prefs[Keys.SLEEP_PRESSURE_TRACKING_STARTED_AT] = updated.sleepPressureTrackingStartedAtMillis
            prefs[Keys.SLEEP_PRESSURE_LAST_COMPUTED_AT] = updated.sleepPressureLastComputedAtMillis
            prefs[Keys.AUTO_FALLBACK_SLEEP_INSERTION_ENABLED] = updated.autoFallbackSleepInsertionEnabled
            prefs[Keys.USAGE_SMART_SLEEP_ENABLED] = updated.usageSmartSleepEnabled
            prefs[Keys.SLEEP_SCHEDULE_SHIFT_DISMISSED_UNTIL] = updated.sleepScheduleShiftDismissedUntilMillis
            prefs[Keys.DISMISSED_SLEEP_FALLBACKS] = updated.dismissedSleepFallbacks
            prefs[Keys.DAILY_DEEP_WORK_TARGET_MINUTES] = updated.dailyDeepWorkTargetMinutes.coerceIn(30, 720)
            prefs[Keys.DISTRACTING_PACKAGES] = updated.distractingPackages
            prefs[Keys.MOMENT_INTERRUPTION_SENSITIVITY] = updated.momentInterruptionSensitivity.coerceIn(0.5f, 2.0f)
            prefs[Keys.MOMENT_NOTIFICATION_SENSITIVITY] = updated.momentNotificationSensitivity.coerceIn(0.5f, 2.0f)
            prefs[Keys.MOMENT_TASK_PRESSURE_SENSITIVITY] = updated.momentTaskPressureSensitivity.coerceIn(0.5f, 2.0f)
            prefs[Keys.ENERGY_TELEMETRY_ENABLED] = updated.energyTelemetryEnabled
            prefs[Keys.ENERGY_TELEMETRY_RETENTION_DAYS] = updated.energyTelemetryRetentionDays.coerceIn(1, 90)
            prefs[Keys.MORNING_TUNE_SLEEP_WEIGHT] = updated.morningTuneSleepWeight
            prefs[Keys.MORNING_TUNE_WAKE_WEIGHT] = updated.morningTuneWakeWeight
            prefs[Keys.MORNING_TUNE_BEHAVIOR_WEIGHT] = updated.morningTuneBehaviorWeight
            prefs[Keys.MORNING_TUNE_BASE_WEIGHT] = updated.morningTuneBaseWeight
            prefs[Keys.MORNING_TUNE_UPDATED_AT] = updated.morningTuneUpdatedAtMillis
            prefs[Keys.MORNING_TUNE_VERSION] = updated.morningTuneVersion
            prefs[Keys.ADAPTIVE_PEAK_FREEZE_ENABLED] = updated.adaptivePeakFreezeEnabled
            prefs[Keys.PEAK_QUALITY_DEGRADE_STREAK] = updated.peakQualityDegradeStreak.coerceAtLeast(0)
            prefs[Keys.PEAK_CONFIDENCE_ABSTENTION_ENABLED] = updated.peakConfidenceAbstentionEnabled
            prefs[Keys.PEAK_CONFIDENCE_ABSTENTION_REASON] = updated.peakConfidenceAbstentionReason
            prefs[Keys.PEAK_CONFIDENCE_ABSTENTION_TRIGGER_COUNT] = updated.peakConfidenceAbstentionTriggerCount.coerceAtLeast(0)
            prefs[Keys.PEAK_CONFIDENCE_ABSTENTION_RECOVERY_COUNT] = updated.peakConfidenceAbstentionRecoveryCount.coerceAtLeast(0)
            prefs[Keys.PEAK_CONFIDENCE_ABSTENTION_LAST_CHANGED_AT] = updated.peakConfidenceAbstentionLastChangedAtMillis
            prefs[Keys.PEAK_CONFIDENCE_ABSTENTION_REASON_FREEZE_COUNT] = updated.peakConfidenceAbstentionReasonFreezeCount.coerceAtLeast(0)
            prefs[Keys.PEAK_CONFIDENCE_ABSTENTION_REASON_LOW_SAMPLES_COUNT] = updated.peakConfidenceAbstentionReasonLowSamplesCount.coerceAtLeast(0)
            prefs[Keys.PEAK_CONFIDENCE_ABSTENTION_REASON_LOW_COVERAGE_COUNT] = updated.peakConfidenceAbstentionReasonLowCoverageCount.coerceAtLeast(0)
            prefs[Keys.PEAK_CONFIDENCE_ABSTENTION_REASON_WAKE_VARIANCE_COUNT] = updated.peakConfidenceAbstentionReasonWakeVarianceCount.coerceAtLeast(0)
            prefs[Keys.PEAK_CONFIDENCE_ABSTENTION_REASON_DIVERGENCE_COUNT] = updated.peakConfidenceAbstentionReasonDivergenceCount.coerceAtLeast(0)
            prefs[Keys.PEAK_CONFIDENCE_ABSTENTION_REASON_OTHER_COUNT] = updated.peakConfidenceAbstentionReasonOtherCount.coerceAtLeast(0)
            prefs[Keys.MANUAL_PEAK_PROFILE_ENABLED] = updated.manualPeakProfileEnabled
            prefs[Keys.MANUAL_PEAK_PROFILE_TYPE] = updated.manualPeakProfileType
            prefs[Keys.MANUAL_PEAK_ANCHOR_MINUTE_OF_DAY] = updated.manualPeakAnchorMinuteOfDay.coerceIn(0, 1439)
            prefs[Keys.MANUAL_PEAK_WINDOW_1_START_OFFSET] = updated.manualPeakWindow1StartOffsetMinutes.coerceIn(0, 1439)
            prefs[Keys.MANUAL_PEAK_WINDOW_2_START_OFFSET] = updated.manualPeakWindow2StartOffsetMinutes.coerceIn(0, 1439)
            prefs[Keys.MANUAL_PEAK_WINDOW_3_START_OFFSET] = updated.manualPeakWindow3StartOffsetMinutes.coerceIn(0, 1439)
            prefs[Keys.MANUAL_PEAK_WINDOW_1_DURATION] = updated.manualPeakWindow1DurationMinutes.coerceIn(30, 360)
            prefs[Keys.MANUAL_PEAK_WINDOW_2_DURATION] = updated.manualPeakWindow2DurationMinutes.coerceIn(30, 360)
            prefs[Keys.MANUAL_PEAK_WINDOW_3_DURATION] = updated.manualPeakWindow3DurationMinutes.coerceIn(30, 360)
            prefs[Keys.MANUAL_PEAK_WINDOW_1_AMPLITUDE] = updated.manualPeakWindow1Amplitude.coerceIn(0.2f, 1f)
            prefs[Keys.MANUAL_PEAK_WINDOW_2_AMPLITUDE] = updated.manualPeakWindow2Amplitude.coerceIn(0.2f, 1f)
            prefs[Keys.MANUAL_PEAK_WINDOW_3_AMPLITUDE] = updated.manualPeakWindow3Amplitude.coerceIn(0.2f, 1f)
            prefs[Keys.PROTECTED_TIME_SLOTS] = encodeProtectedTimeSlots(updated.protectedTimeSlots)
            prefs[Keys.DYNAMIC_COLOR_ENABLED] = updated.dynamicColorEnabled
            prefs[Keys.AMOLED_DARK_ENABLED] = updated.amoledDarkEnabled
            prefs[Keys.DND_ENABLED] = updated.dndEnabled
            prefs[Keys.USE_V2_UI] = updated.useV2Ui
            prefs[Keys.GEMINI_API_KEY] = updated.geminiApiKey
            prefs[Keys.GEMINI_AI_ENABLED] = updated.geminiAiEnabled
            prefs[Keys.ADAPTIVE_SYSTEM_DIRECTIVE] = updated.adaptiveSystemDirective
            prefs[Keys.WEEKLY_AI_AUDIT_JSON] = updated.weeklyAiAuditJson
            prefs[Keys.RECENTLY_DELETED_TASKS_JSON] = updated.recentlyDeletedTasksJson
            prefs[Keys.STIMULANT_LOGS_JSON] = updated.stimulantLogsJson
            prefs[Keys.QUICK_PHYSIOLOGICAL_LOGS_JSON] = updated.quickPhysiologicalLogsJson
            prefs[Keys.SCHEDULING_REJECTIONS_JSON] = updated.schedulingRejectionsJson
            prefs[Keys.CALENDAR_SYNC_SCOPE] = updated.calendarSyncScope
            if (updated.calendarSyncTargetId != null) {
                prefs[Keys.CALENDAR_SYNC_TARGET_ID] = updated.calendarSyncTargetId
            } else {
                prefs.remove(Keys.CALENDAR_SYNC_TARGET_ID)
            }
            prefs[Keys.LAST_CALENDAR_INBOUND_SYNC_AT] = updated.lastCalendarInboundSyncAt
            prefs[Keys.OVERTIME_ENABLED_EPOCH_DAY] = updated.overtimeEnabledEpochDay
            prefs[Keys.EVENING_SHUTDOWN_CYCLE_KEY] = updated.eveningShutdownCycleKey
            prefs[Keys.CHECK_INS_MASTER_ENABLED] = updated.checkInsMasterEnabled
            prefs[Keys.CHECK_IN_CONFIG_JSON] = updated.checkInConfigJson
            prefs[Keys.DAILY_CHECK_IN_STATE_JSON] = updated.dailyCheckInStateJson
            prefs[Keys.LAST_CHECK_IN_PROMPT_AT_MILLIS] = updated.lastCheckInPromptAtMillis
            prefs[Keys.WELLNESS_NUDGES_ENABLED] = updated.wellnessNudgesEnabled
            prefs[Keys.HYDRATION_INTERVAL_MINUTES] = updated.hydrationIntervalMinutes.coerceIn(30, 180)
            prefs[Keys.FOCUS_BREAK_THRESHOLD_MINUTES] = updated.focusBreakThresholdMinutes.coerceIn(25, 120)
            prefs[Keys.TODAY_HYDRATION_COUNT] = updated.todayHydrationCount.coerceAtLeast(0)
            prefs[Keys.TODAY_HYDRATION_EPOCH_DAY] = updated.todayHydrationEpochDay
            prefs[Keys.LAST_HYDRATION_LOGGED_AT_MILLIS] = updated.lastHydrationLoggedAtMillis
            prefs[Keys.LAST_WELLNESS_NUDGE_DISMISSED_AT_MILLIS] = updated.lastWellnessNudgeDismissedAtMillis
            prefs[Keys.REST_BREAK_LOGS_JSON] = updated.restBreakLogsJson
            prefs[Keys.LAST_REST_CHECK_IN_PROMPT_AT_MILLIS] = updated.lastRestCheckInPromptAtMillis
            prefs[Keys.NEXT_REST_CHECK_IN_ALLOWED_AT_MILLIS] = updated.nextRestCheckInAllowedAtMillis
            prefs[Keys.LAST_ENERGY_BOOSTER_NUDGE_AT_MILLIS] = updated.lastEnergyBoosterNudgeAtMillis
            prefs[Keys.SNOOZED_ENERGY_BOOSTER_UNTIL_MILLIS] = updated.snoozedEnergyBoosterUntilMillis
            prefs[Keys.BOOSTER_AFFINITY_JSON] = updated.boosterAffinityJson
            prefs[Keys.BODY_DOUBLING_ENABLED] = updated.bodyDoublingEnabled
            prefs[Keys.BODY_DOUBLING_INTERVAL_MINUTES] = updated.bodyDoublingIntervalMinutes.coerceIn(1, 30)
            prefs[Keys.BODY_DOUBLING_SOUND_ENABLED] = updated.bodyDoublingSoundEnabled
            prefs[Keys.BODY_DOUBLING_HALO_ONLY] = updated.bodyDoublingHaloOnly
            prefs[Keys.NEXT_UP_ML_STATE_JSON] = updated.nextUpMlStateJson
            prefs[Keys.DAILY_WILLPOWER_MOOD_JSON] = updated.dailyWillpowerMoodJson
            prefs[Keys.ACTIVE_WORK_CONTEXT_PRESET] = updated.activeWorkContextPreset
            prefs[Keys.LAST_EVENING_GAP_WRAP_UP_EPOCH_DAY] = updated.lastEveningGapWrapUpEpochDay
            prefs[Keys.ONBOARDING_COMPLETED_AT_MILLIS] = updated.onboardingCompletedAtMillis
            prefs[Keys.FIRST_WIN_COMPLETED] = updated.firstWinCompleted
            prefs[Keys.ACTIVE_PRESET_ID] = updated.activePresetId
            prefs[Keys.IS_PRESET_CUSTOMIZED] = updated.isPresetCustomized
            prefs[Keys.WOOP_AUTO_PROMPT_ON_START] = updated.woopAutoPromptOnStart
            prefs[Keys.ACTIVE_SOUNDSCAPE_TYPE] = updated.activeSoundscapeType
            prefs[Keys.AUTO_SHIELD_HYPERFOCUS] = updated.autoShieldHyperFocus
            prefs[Keys.FLOW_CHAIN_AUTO_CONTINUE_ENABLED] = updated.flowChainAutoContinueEnabled
            prefs[Keys.CAFFEINE_CUTOFF_HOURS_BEFORE_BED] = updated.caffeineCutoffHoursBeforeBed.coerceIn(4, 14)
            prefs[Keys.HYDRATION_TARGET_COUNT] = updated.hydrationTargetCount.coerceIn(4, 20)
            prefs[Keys.BYOK_BANNER_DISMISSED] = updated.byokBannerDismissed
            prefs[Keys.NOTIFICATION_PRE_PRIMER_SHOWN] = updated.notificationPrePrimerShown
            prefs[Keys.POPUP_AGGRESSIVENESS_MODE] = updated.popupAggressivenessMode
            prefs[Keys.POPUP_MODAL_TAKEOVER_ENABLED] = updated.popupModalTakeoverEnabled
            prefs[Keys.POPUP_STICKY_CRITICAL_NOTIFICATIONS_ENABLED] = updated.popupStickyCriticalNotificationsEnabled
            prefs[Keys.POPUP_HABIT_LEARNING_ENABLED] = updated.popupHabitLearningEnabled
            prefs[Keys.POPUP_STALE_DECAY_ENABLED] = updated.popupStaleDecayEnabled
            prefs[Keys.POPUP_STALE_THRESHOLD_MINUTES] = updated.popupStaleThresholdMinutes.coerceIn(15, 720)
            prefs[Keys.POPUP_STALE_DECAY_RATE_PER_HOUR] = updated.popupStaleDecayRatePerHour.coerceIn(5, 60)
            prefs[Keys.POPUP_STALE_FLOOR_POLICY] = updated.popupStaleFloorPolicy
            prefs[Keys.POPUP_STALE_DECAY_EXEMPT_CRITICAL] = updated.popupStaleDecayExemptCritical
            prefs[Keys.POPUP_HABIT_TELEMETRY_JSON] = updated.popupHabitTelemetryJson
            prefs[Keys.DEFERRED_POPUP_QUEUE_JSON] = updated.deferredPopupQueueJson
            prefs[Keys.FOCUS_ENDED_FLUSH_PENDING_AT_MILLIS] = updated.focusEndedFlushPendingAtMillis
            prefs[Keys.DISTRACTION_GUARD_ENABLED] = updated.distractionGuardEnabled
            prefs[Keys.DISTRACTION_TRIGGER_MODE] = updated.distractionTriggerMode
            prefs[Keys.DISTRACTION_DWELL_THRESHOLD_MINUTES] = updated.distractionDwellThresholdMinutes.coerceIn(1, 15)
            prefs[Keys.DISTRACTION_MAX_STRIKES_PER_EPISODE] = updated.distractionMaxStrikesPerEpisode.coerceIn(1, 2)
            prefs[Keys.DISTRACTION_FOLLOW_UP_GAP_MINUTES] = updated.distractionFollowUpGapMinutes.coerceIn(2, 10)
            prefs[Keys.DISTRACTION_DAILY_BUDGET_CAP] = updated.distractionDailyBudgetCap.coerceIn(1, 12)
            prefs[Keys.DISTRACTION_DISMISS_BACKOFF_BASE_MINUTES] = updated.distractionDismissBackoffBaseMinutes.coerceIn(10, 60)
            prefs[Keys.DISTRACTION_OFF_DUTY_UNTIL_MILLIS] = updated.distractionOffDutyUntilMillis
            prefs[Keys.DUOLINGO_MAX_URGENT_ENABLED] = updated.duolingoMaxUrgentEnabled
            prefs[Keys.DUOLINGO_MAX_SNOOZE_CAP_MINUTES] = updated.duolingoMaxSnoozeCapMinutes.coerceIn(10, 30)
            prefs[Keys.DISTRACTION_GUARD_STATE_JSON] = updated.distractionGuardStateJson
        }
    }

    suspend fun updateDistractionGuardState(stateJson: String) {
        updatePreferences { prefs ->
            prefs.copy(distractionGuardStateJson = stateJson)
        }
    }

    suspend fun recordDistractionDismissOrSwipe(
        isDuolingoTrack: Boolean,
        taskId: String?,
        nowMillis: Long = System.currentTimeMillis()
    ): Int {
        var appliedBackoffMins = 0
        updatePreferences { prefs ->
            val (updatedJson, mins) = com.neuroflow.app.domain.assistant.DistractionGuardEngine.recordDismissOrSwipe(
                existingStateJson = prefs.distractionGuardStateJson,
                prefs = prefs,
                isDuolingoTrack = isDuolingoTrack,
                taskId = taskId,
                nowMillis = nowMillis
            )
            appliedBackoffMins = mins
            prefs.copy(distractionGuardStateJson = updatedJson)
        }
        return appliedBackoffMins
    }

    suspend fun recordDistractionFocusReset(
        taskId: String? = null,
        nowMillis: Long = System.currentTimeMillis()
    ) {
        updatePreferences { prefs ->
            val updatedJson = com.neuroflow.app.domain.assistant.DistractionGuardEngine.recordFocusOrActionReset(
                existingStateJson = prefs.distractionGuardStateJson,
                taskId = taskId,
                nowMillis = nowMillis
            )
            prefs.copy(distractionGuardStateJson = updatedJson)
        }
    }

    suspend fun setDistractionOffDutyHours(
        hours: Int = 2,
        nowMillis: Long = System.currentTimeMillis()
    ) {
        val until = nowMillis + hours.coerceIn(1, 12) * 3_600_000L
        updatePreferences { prefs ->
            prefs.copy(distractionOffDutyUntilMillis = until)
        }
    }

    suspend fun clearDistractionBackoffAndOffDuty(nowMillis: Long = System.currentTimeMillis()) {
        updatePreferences { prefs ->
            val resetJson = com.neuroflow.app.domain.assistant.DistractionGuardEngine.recordFocusOrActionReset(
                existingStateJson = prefs.distractionGuardStateJson,
                taskId = null,
                nowMillis = nowMillis
            )
            prefs.copy(
                distractionOffDutyUntilMillis = 0L,
                distractionGuardStateJson = resetJson
            )
        }
    }

    suspend fun muteUrgentTaskToday(
        taskId: String,
        nowMillis: Long = System.currentTimeMillis()
    ) {
        updatePreferences { prefs ->
            val updatedJson = com.neuroflow.app.domain.assistant.DistractionGuardEngine.recordMuteUrgentTaskToday(
                existingStateJson = prefs.distractionGuardStateJson,
                taskId = taskId,
                nowMillis = nowMillis
            )
            prefs.copy(distractionGuardStateJson = updatedJson)
        }
    }

    suspend fun recordPopupInteraction(
        category: com.neuroflow.app.domain.assistant.PopupCategory,
        itemId: String,
        outcome: com.neuroflow.app.domain.assistant.PopupInteractionOutcome,
        nowMillis: Long = System.currentTimeMillis(),
        snoozeUntilMillis: Long? = null
    ) {
        updatePreferences { prefs ->
            val updatedJson = com.neuroflow.app.domain.assistant.PopupHabitTracker.recordInteraction(
                existingJson = prefs.popupHabitTelemetryJson,
                category = category,
                itemId = itemId,
                outcome = outcome,
                nowMillis = nowMillis,
                snoozeUntilMillis = snoozeUntilMillis
            )
            prefs.copy(popupHabitTelemetryJson = updatedJson)
        }
    }

    suspend fun enqueueDeferredPopupAlert(
        alert: com.neuroflow.app.domain.assistant.DeferredPopupAlert,
        nowMillis: Long = System.currentTimeMillis()
    ) {
        updatePreferences { prefs ->
            val updatedQueue = com.neuroflow.app.domain.assistant.DeferredPopupQueueCodec.enqueue(
                existingJson = prefs.deferredPopupQueueJson,
                alert = alert,
                nowMillis = nowMillis
            )
            prefs.copy(deferredPopupQueueJson = updatedQueue)
        }
    }

    suspend fun dequeueDeferredPopupAlert(
        dedupKey: String,
        nowMillis: Long = System.currentTimeMillis()
    ) {
        updatePreferences { prefs ->
            val updatedQueue = com.neuroflow.app.domain.assistant.DeferredPopupQueueCodec.removeByDedupKey(
                existingJson = prefs.deferredPopupQueueJson,
                dedupKey = dedupKey,
                nowMillis = nowMillis
            )
            prefs.copy(
                deferredPopupQueueJson = updatedQueue,
                focusEndedFlushPendingAtMillis = if (updatedQueue == "[]") 0L else prefs.focusEndedFlushPendingAtMillis
            )
        }
    }

    suspend fun clearDeferredPopupQueue() {
        updatePreferences { prefs ->
            prefs.copy(
                deferredPopupQueueJson = "[]",
                focusEndedFlushPendingAtMillis = 0L
            )
        }
    }

    suspend fun markFocusEndedFlushPending(nowMillis: Long = System.currentTimeMillis()) {
        updatePreferences { prefs ->
            prefs.copy(focusEndedFlushPendingAtMillis = nowMillis)
        }
    }

    suspend fun clearFocusEndedFlushPending() {
        updatePreferences { prefs ->
            if (prefs.focusEndedFlushPendingAtMillis == 0L) prefs
            else prefs.copy(focusEndedFlushPendingAtMillis = 0L)
        }
    }

    suspend fun markFirstWinCompleted() {
        updatePreferences { prefs ->
            if (prefs.firstWinCompleted) prefs else prefs.copy(firstWinCompleted = true)
        }
    }

    suspend fun dismissByokBanner() {
        updatePreferences { prefs ->
            prefs.copy(byokBannerDismissed = true)
        }
    }

    suspend fun markNotificationPrePrimerShown() {
        updatePreferences { prefs ->
            prefs.copy(notificationPrePrimerShown = true)
        }
    }

    val calendarSyncScope: Flow<String> = preferencesFlow.map { it.calendarSyncScope }
    val calendarSyncTargetId: Flow<Long?> = preferencesFlow.map { it.calendarSyncTargetId }

    suspend fun setCalendarSyncScope(scope: String) {
        updatePreferences { it.copy(calendarSyncScope = scope) }
    }

    suspend fun setCalendarSyncTargetId(targetId: Long?) {
        updatePreferences { it.copy(calendarSyncTargetId = targetId) }
    }

    suspend fun setLastCalendarInboundSyncAt(timestamp: Long) {
        updatePreferences { it.copy(lastCalendarInboundSyncAt = timestamp) }
    }

    suspend fun recordRecoveryAlertSent(timestampMillis: Long = System.currentTimeMillis()) {
        updatePreferences { it.copy(lastRecoveryAlertSentAtMillis = timestampMillis) }
    }

    suspend fun updateRecoveryThreshold(
        basePercent: Int? = null,
        autoPersonalized: Boolean? = null,
        enabled: Boolean? = null
    ) {
        updatePreferences { prefs ->
            prefs.copy(
                recoveryThresholdBasePercent = basePercent?.coerceIn(20, 75) ?: prefs.recoveryThresholdBasePercent,
                recoveryThresholdAutoPersonalized = autoPersonalized ?: prefs.recoveryThresholdAutoPersonalized,
                energyRecoveryAlertsEnabled = enabled ?: prefs.energyRecoveryAlertsEnabled
            )
        }
    }

    suspend fun recordSchedulingFeedback(
        category: String,
        hour: Int,
        isNegative: Boolean,
        timestampMillis: Long = System.currentTimeMillis(),
        reasonTag: String? = null,
        isWeekend: Boolean? = null
    ) {
        updatePreferences { prefs ->
            val effectiveIsWeekend = isWeekend ?: com.neuroflow.app.domain.scheduler.SchedulingFeedbackStore.isWeekendDay(timestampMillis)
            val updatedJson = com.neuroflow.app.domain.scheduler.SchedulingFeedbackStore.recordFeedback(
                currentJson = prefs.schedulingRejectionsJson,
                category = category,
                hour = hour,
                isNegative = isNegative,
                timestampMillis = timestampMillis,
                reasonTag = reasonTag,
                isWeekend = effectiveIsWeekend
            )
            prefs.copy(schedulingRejectionsJson = updatedJson)
        }
    }

    suspend fun setUseV2Ui(enabled: Boolean) {
        updatePreferences { prefs ->
            prefs.copy(useV2Ui = enabled)
        }
    }

    suspend fun setColorScheme(scheme: AppColorScheme) {
        updatePreferences { prefs ->
            prefs.copy(colorScheme = scheme)
        }
    }

    internal suspend fun editRawPreferencesForTest(block: (MutablePreferences) -> Unit) {
        context.dataStore.edit(block)
    }

    suspend fun setLastYearlyGoalHandledYear(year: Int) {
        updatePreferences { prefs ->
            prefs.copy(lastYearlyGoalHandledYear = year)
        }
    }

    suspend fun setLastWeeklyGoalHandledWeek(weekKey: Int) {
        updatePreferences { prefs ->
            prefs.copy(lastWeeklyGoalHandledWeek = weekKey)
        }
    }

    suspend fun clearGoalStrings() {
        updatePreferences { prefs ->
            prefs.copy(yearlyGoals = emptyList(), weeklyGoals = emptyList())
        }
    }

    suspend fun clearGoalStringsAndMarkHandled(yearlyHandledYear: Int, weeklyHandledWeek: Int) {
        updatePreferences { prefs ->
            prefs.copy(
                yearlyGoals = emptyList(),
                weeklyGoals = emptyList(),
                lastYearlyGoalHandledYear = if (yearlyHandledYear > 0) yearlyHandledYear else prefs.lastYearlyGoalHandledYear,
                lastWeeklyGoalHandledWeek = if (weeklyHandledWeek > 0) weeklyHandledWeek else prefs.lastWeeklyGoalHandledWeek
            )
        }
    }

    suspend fun setAutoScheduleToggleOn(enabled: Boolean) {
        updatePreferences { prefs ->
            prefs.copy(isAutoScheduleToggleOn = enabled)
        }
    }

    suspend fun updateProtectedTimeSlots(slots: List<ProtectedTimeSlot>) {
        updatePreferences { prefs ->
            prefs.copy(protectedTimeSlots = slots)
        }
        protectedSlotDao?.let { dao ->
            runCatching {
                val currentIds = slots.map { it.id }.toSet()
                val existing = dao.getAll()
                existing.filter { it.id !in currentIds }.forEach { dao.delete(it) }
                dao.insertAll(slots.map { slot ->
                    val mask = when (slot.recurrence) {
                        com.neuroflow.app.domain.model.PtsRecurrence.DAILY -> 0b1111111
                        com.neuroflow.app.domain.model.PtsRecurrence.WEEKDAYS -> 0b0111110
                        com.neuroflow.app.domain.model.PtsRecurrence.WEEKENDS -> 0b1000001
                        com.neuroflow.app.domain.model.PtsRecurrence.CUSTOM -> slot.weekdayBitmask
                        com.neuroflow.app.domain.model.PtsRecurrence.SPECIFIC_DATE -> slot.weekdayBitmask
                    }
                    com.neuroflow.app.data.local.entity.ProtectedSlotEntity(
                        id = slot.id,
                        title = slot.label,
                        startHour = slot.startMinuteOfDay / 60,
                        startMinute = slot.startMinuteOfDay % 60,
                        durationMinutes = slot.durationMinutes,
                        daysOfWeekMask = mask,
                        isEnabled = slot.isEnabled,
                        category = slot.category.name,
                        recoveryBufferMinutes = slot.recoveryBufferMinutes,
                        dateMillis = slot.dateMillis,
                        originPresetId = slot.originPresetId
                    )
                })
            }
        }
    }

    suspend fun mergeTagCatalog(tags: Collection<String>) {
        val cleaned = tags.flatMap { it.split(Regex("""(?=[#@])|[,;]""")) }
            .mapNotNull { it.trim().removePrefix("#").removePrefix("@").takeIf(String::isNotBlank) }
        if (cleaned.isEmpty()) return

        updatePreferences { prefs ->
            prefs.copy(tagCatalog = mergeTags(prefs.tagCatalog, cleaned))
        }
    }

    suspend fun removeTagFromCatalog(tag: String) {
        val cleaned = tag.trim().removePrefix("#").removePrefix("@")
        if (cleaned.isBlank()) return

        updatePreferences { prefs ->
            prefs.copy(tagCatalog = prefs.tagCatalog.filterNot { it.equals(cleaned, ignoreCase = true) })
        }
    }

    private fun mergeTags(existing: List<String>, incoming: Collection<String>): List<String> {
        val merged = mutableListOf<String>()
        val seen = mutableSetOf<String>()

        fun addTag(tag: String) {
            val cleaned = tag.trim().removePrefix("#").removePrefix("@")
            if (cleaned.isBlank()) return
            val key = cleaned.lowercase()
            if (seen.add(key)) {
                merged += cleaned
            }
        }

        existing.forEach(::addTag)
        incoming.forEach(::addTag)
        return merged.sortedWith(String.CASE_INSENSITIVE_ORDER)
    }

    private fun withStarterTagCatalog(existing: List<String>): List<String> {
        val merged = mutableListOf<String>()
        val seen = mutableSetOf<String>()

        fun addTag(tag: String) {
            val cleaned = tag.trim()
            if (cleaned.isBlank()) return
            val key = cleaned.lowercase()
            if (seen.add(key)) {
                merged += cleaned
            }
        }

        existing.forEach(::addTag)
        TaskTagSchedulingProfile.starterTags.forEach(::addTag)
        return merged.sortedWith(String.CASE_INSENSITIVE_ORDER)
    }

    suspend fun recordDeletedTask(title: String, durationMinutes: Int, category: String, postponeCount: Int) {
        val trimmedTitle = title.trim().take(60)
        if (trimmedTitle.isBlank()) return
        updatePreferences { prefs ->
            val list = try {
                val arr = JSONArray(prefs.recentlyDeletedTasksJson.ifBlank { "[]" })
                val items = mutableListOf<JSONObject>()
                for (i in 0 until arr.length()) items.add(arr.getJSONObject(i))
                items
            } catch (_: Exception) {
                mutableListOf<JSONObject>()
            }
            val newItem = JSONObject().apply {
                put("title", trimmedTitle)
                put("durationMinutes", durationMinutes)
                put("category", category)
                put("postponeCount", postponeCount)
                put("deletedAt", System.currentTimeMillis())
            }
            list.add(0, newItem)
            val trimmedList = list.take(15)
            val jsonArr = JSONArray()
            trimmedList.forEach { jsonArr.put(it) }
            prefs.copy(recentlyDeletedTasksJson = jsonArr.toString())
        }
    }

    suspend fun updateAdaptiveSystemDirective(directive: String, auditJson: String? = null) {
        updatePreferences { prefs ->
            prefs.copy(
                adaptiveSystemDirective = directive.trim(),
                weeklyAiAuditJson = auditJson?.trim() ?: prefs.weeklyAiAuditJson
            )
        }
    }

    suspend fun recordStimulantDose(
        type: com.neuroflow.app.domain.service.StimulantType,
        doseMg: Double = when (type) {
            com.neuroflow.app.domain.service.StimulantType.CAFFEINE -> 100.0
            com.neuroflow.app.domain.service.StimulantType.GREEN_TEA_L_THEANINE -> 50.0
            com.neuroflow.app.domain.service.StimulantType.PRESCRIPTION_STIMULANT_IR -> 10.0
            com.neuroflow.app.domain.service.StimulantType.PRESCRIPTION_STIMULANT_XR -> 20.0
        },
        timestampMillis: Long = System.currentTimeMillis()
    ) {
        updatePreferences { prefs ->
            val list = try {
                val arr = JSONArray(prefs.stimulantLogsJson.ifBlank { "[]" })
                val items = mutableListOf<JSONObject>()
                for (i in 0 until arr.length()) items.add(arr.getJSONObject(i))
                items
            } catch (_: Exception) {
                mutableListOf<JSONObject>()
            }
            val newItem = JSONObject().apply {
                put("type", type.name)
                put("doseMg", doseMg)
                put("timestampMillis", timestampMillis)
            }
            list.add(0, newItem)
            val trimmedList = list.take(30)
            val jsonArr = JSONArray()
            trimmedList.forEach { jsonArr.put(it) }
            prefs.copy(stimulantLogsJson = jsonArr.toString())
        }
    }

    suspend fun undoLastStimulantDose(): Boolean {
        var removed = false
        updatePreferences { prefs ->
            val list = try {
                val arr = JSONArray(prefs.stimulantLogsJson.ifBlank { "[]" })
                val items = mutableListOf<JSONObject>()
                for (i in 0 until arr.length()) items.add(arr.getJSONObject(i))
                items
            } catch (_: Exception) {
                mutableListOf<JSONObject>()
            }
            if (list.isNotEmpty()) {
                list.removeAt(0)
                removed = true
                val jsonArr = JSONArray()
                list.forEach { jsonArr.put(it) }
                prefs.copy(stimulantLogsJson = jsonArr.toString())
            } else {
                prefs
            }
        }
        return removed
    }

    suspend fun removeStimulantDose(timestampMillis: Long, type: String? = null): Boolean {
        var removed = false
        updatePreferences { prefs ->
            val list = try {
                val arr = JSONArray(prefs.stimulantLogsJson.ifBlank { "[]" })
                val items = mutableListOf<JSONObject>()
                for (i in 0 until arr.length()) items.add(arr.getJSONObject(i))
                items
            } catch (_: Exception) {
                mutableListOf<JSONObject>()
            }
            val index = list.indexOfFirst { obj ->
                val ts = obj.optLong("timestampMillis")
                val t = obj.optString("type")
                ts == timestampMillis && (type == null || t == type)
            }
            if (index >= 0) {
                list.removeAt(index)
                removed = true
                val jsonArr = JSONArray()
                list.forEach { jsonArr.put(it) }
                prefs.copy(stimulantLogsJson = jsonArr.toString())
            } else {
                prefs
            }
        }
        return removed
    }

    suspend fun updateStimulantDoseTimestamp(
        oldTimestampMillis: Long,
        type: String? = null,
        newTimestampMillis: Long
    ): Boolean {
        var updated = false
        updatePreferences { prefs ->
            val list = try {
                val arr = JSONArray(prefs.stimulantLogsJson.ifBlank { "[]" })
                val items = mutableListOf<JSONObject>()
                for (i in 0 until arr.length()) items.add(arr.getJSONObject(i))
                items
            } catch (_: Exception) {
                mutableListOf<JSONObject>()
            }
            val index = list.indexOfFirst { obj ->
                val ts = obj.optLong("timestampMillis")
                val t = obj.optString("type")
                ts == oldTimestampMillis && (type == null || t == type)
            }
            if (index >= 0) {
                list[index].put("timestampMillis", newTimestampMillis)
                updated = true
                val jsonArr = JSONArray()
                list.sortedByDescending { it.optLong("timestampMillis") }.forEach { jsonArr.put(it) }
                prefs.copy(stimulantLogsJson = jsonArr.toString())
            } else {
                prefs
            }
        }
        return updated
    }

    suspend fun clearStimulantLogs() {
        updatePreferences { prefs ->
            prefs.copy(stimulantLogsJson = "[]")
        }
    }

    suspend fun recordPhysiologicalEvent(
        type: PhysiologicalEventType,
        timestampMillis: Long = System.currentTimeMillis(),
        durationMinutes: Int = when (type) {
            PhysiologicalEventType.MEAL -> 30
            PhysiologicalEventType.WORKOUT -> 45
            PhysiologicalEventType.NAP -> 20
            PhysiologicalEventType.SNACK -> 10
            PhysiologicalEventType.HYDRATION -> 5
            PhysiologicalEventType.SUNLIGHT_WALK -> 15
            PhysiologicalEventType.REST_BREAK -> 10
            PhysiologicalEventType.WIND_DOWN -> 20
        },
        intensity: Double = 1.0,
        sourceCheckInType: String? = null
    ) {
        updatePreferences { prefs ->
            val list = try {
                val arr = JSONArray(prefs.quickPhysiologicalLogsJson.ifBlank { "[]" })
                val items = mutableListOf<JSONObject>()
                for (i in 0 until arr.length()) items.add(arr.getJSONObject(i))
                items
            } catch (_: Exception) {
                mutableListOf<JSONObject>()
            }
            // If updating the same check-in slot for the same day, replace prior entry instead of duplicating.
            val updatedEpochDay = com.neuroflow.app.domain.assistant.SmartAssistantCodecs.currentEpochDay(timestampMillis)
            if (!sourceCheckInType.isNullOrBlank()) {
                list.removeAll { obj ->
                    val existingSource = obj.optString("sourceCheckInType", "")
                    val existingTs = obj.optLong("timestampMillis", 0L)
                    existingSource.equals(sourceCheckInType, ignoreCase = true) &&
                        existingTs > 0L &&
                        com.neuroflow.app.domain.assistant.SmartAssistantCodecs.currentEpochDay(existingTs) == updatedEpochDay
                }
            }
            val newItem = JSONObject().apply {
                put("type", type.name)
                put("timestampMillis", timestampMillis)
                put("durationMinutes", durationMinutes)
                put("intensity", intensity)
                if (!sourceCheckInType.isNullOrBlank()) {
                    put("sourceCheckInType", sourceCheckInType)
                }
            }
            list.add(0, newItem)
            val trimmedList = list
                .sortedByDescending { it.optLong("timestampMillis", 0L) }
                .take(40)
            val jsonArr = JSONArray()
            trimmedList.forEach { jsonArr.put(it) }
            if (type == PhysiologicalEventType.HYDRATION) {
                val nextCount = if (prefs.todayHydrationEpochDay == updatedEpochDay) prefs.todayHydrationCount + 1 else 1
                prefs.copy(
                    quickPhysiologicalLogsJson = jsonArr.toString(),
                    todayHydrationCount = nextCount,
                    todayHydrationEpochDay = updatedEpochDay,
                    lastHydrationLoggedAtMillis = maxOf(prefs.lastHydrationLoggedAtMillis, timestampMillis),
                    lastWellnessNudgeDismissedAtMillis = timestampMillis,
                    lastEnergyBoosterNudgeAtMillis = timestampMillis
                )
            } else {
                prefs.copy(
                    quickPhysiologicalLogsJson = jsonArr.toString(),
                    lastEnergyBoosterNudgeAtMillis = maxOf(prefs.lastEnergyBoosterNudgeAtMillis, timestampMillis)
                )
            }
        }
        // Dual-write non-hydration timed physiological events to Room time_activity_logs anchored [ts - dur, ts].
        if (type != PhysiologicalEventType.HYDRATION) {
            val dao = timeActivityLogDao
            if (dao != null) {
                val safeDur = durationMinutes.coerceIn(1, 360)
                val endMs = timestampMillis
                val startMs = (endMs - safeDur * 60_000L).coerceAtLeast(0L)
                val epochDay = com.neuroflow.app.domain.assistant.SmartAssistantCodecs.currentEpochDay(endMs)
                val (bucket, label) = when (type) {
                    PhysiologicalEventType.NAP -> "SLEEP_RECOVERY" to "Power Nap"
                    PhysiologicalEventType.REST_BREAK -> "SLEEP_RECOVERY" to "Rest Break"
                    PhysiologicalEventType.WIND_DOWN -> "SLEEP_RECOVERY" to "Wind-Down"
                    PhysiologicalEventType.WORKOUT -> "LIFE_ROUTINE" to "Workout"
                    PhysiologicalEventType.SUNLIGHT_WALK -> "LIFE_ROUTINE" to "Sunlight Walk"
                    PhysiologicalEventType.SNACK -> "LIFE_ROUTINE" to "Snack"
                    PhysiologicalEventType.MEAL -> "LIFE_ROUTINE" to when (sourceCheckInType?.uppercase()) {
                        "BREAKFAST" -> "Breakfast"
                        "LUNCH" -> "Lunch"
                        "DINNER" -> "Dinner"
                        else -> "Meal"
                    }
                    PhysiologicalEventType.HYDRATION -> "LIFE_ROUTINE" to "Hydration"
                }
                val refId = if (!sourceCheckInType.isNullOrBlank()) {
                    "checkin_${sourceCheckInType.uppercase()}_$epochDay"
                } else {
                    "phys_${type.name}_${endMs}"
                }
                val existingId = runCatching { dao.getBySourceRefId(refId)?.id }.getOrNull()
                runCatching {
                    dao.upsert(
                        com.neuroflow.app.data.local.entity.TimeActivityLogEntity(
                            id = existingId ?: java.util.UUID.randomUUID().toString(),
                            bucket = bucket,
                            subtype = type.name,
                            label = label,
                            startedAt = startMs,
                            endedAt = endMs,
                            durationMinutes = safeDur,
                            source = if (!sourceCheckInType.isNullOrBlank()) {
                                com.neuroflow.app.data.local.entity.TimeActivityLogEntity.SOURCE_CHECK_IN
                            } else {
                                com.neuroflow.app.data.local.entity.TimeActivityLogEntity.SOURCE_MANUAL
                            },
                            sourceRefId = refId,
                            status = com.neuroflow.app.data.local.entity.TimeActivityLogEntity.STATUS_LOGGED,
                            createdAt = System.currentTimeMillis(),
                            updatedAt = System.currentTimeMillis()
                        )
                    )
                }
            }
        }
    }

    suspend fun updatePhysiologicalEventTimestamp(
        type: PhysiologicalEventType,
        oldTimestampMillis: Long,
        newTimestampMillis: Long
    ): Boolean {
        var updated = false
        updatePreferences { prefs ->
            val list = try {
                val arr = JSONArray(prefs.quickPhysiologicalLogsJson.ifBlank { "[]" })
                val items = mutableListOf<JSONObject>()
                for (i in 0 until arr.length()) items.add(arr.getJSONObject(i))
                items
            } catch (_: Exception) {
                mutableListOf<JSONObject>()
            }
            val index = list.indexOfFirst { obj ->
                obj.optString("type").equals(type.name, ignoreCase = true) &&
                    obj.optLong("timestampMillis", 0L) == oldTimestampMillis
            }
            if (index >= 0) {
                val targetObj = list[index]
                val linkedCheckInName = targetObj.optString("sourceCheckInType", "")
                targetObj.put("timestampMillis", newTimestampMillis)
                updated = true
                val jsonArr = JSONArray()
                list.sortedByDescending { it.optLong("timestampMillis", 0L) }.forEach { jsonArr.put(it) }

                // Keep daily check-in logbook in sync if this event came from a check-in slot
                val epochDay = com.neuroflow.app.domain.assistant.SmartAssistantCodecs.currentEpochDay(newTimestampMillis)
                val checkInMap = com.neuroflow.app.domain.assistant.SmartAssistantCodecs
                    .parseDailyCheckInState(prefs.dailyCheckInStateJson, epochDay)
                    .toMutableMap()
                val matchingKey = checkInMap.entries.firstOrNull { (k, rec) ->
                    (linkedCheckInName.isNotBlank() && k.name.equals(linkedCheckInName, ignoreCase = true)) ||
                        rec.loggedAtMillis == oldTimestampMillis
                }?.key
                val updatedCheckInJson = if (matchingKey != null) {
                    val rec = checkInMap[matchingKey]!!
                    checkInMap[matchingKey] = rec.copy(loggedAtMillis = newTimestampMillis)
                    com.neuroflow.app.domain.assistant.SmartAssistantCodecs.encodeDailyCheckInState(epochDay, checkInMap)
                } else {
                    prefs.dailyCheckInStateJson
                }

                prefs.copy(
                    quickPhysiologicalLogsJson = jsonArr.toString(),
                    dailyCheckInStateJson = updatedCheckInJson
                )
            } else {
                prefs
            }
        }
        return updated
    }

    suspend fun removePhysiologicalEvent(
        type: PhysiologicalEventType,
        timestampMillis: Long
    ): Boolean {
        var removed = false
        updatePreferences { prefs ->
            val list = try {
                val arr = JSONArray(prefs.quickPhysiologicalLogsJson.ifBlank { "[]" })
                val items = mutableListOf<JSONObject>()
                for (i in 0 until arr.length()) items.add(arr.getJSONObject(i))
                items
            } catch (_: Exception) {
                mutableListOf<JSONObject>()
            }
            val index = list.indexOfFirst { obj ->
                obj.optString("type").equals(type.name, ignoreCase = true) &&
                    obj.optLong("timestampMillis", 0L) == timestampMillis
            }
            if (index >= 0) {
                val removedObj = list.removeAt(index)
                val linkedCheckInName = removedObj.optString("sourceCheckInType", "")
                removed = true
                val jsonArr = JSONArray()
                list.forEach { jsonArr.put(it) }

                val epochDay = com.neuroflow.app.domain.assistant.SmartAssistantCodecs.currentEpochDay(timestampMillis)
                val checkInMap = com.neuroflow.app.domain.assistant.SmartAssistantCodecs
                    .parseDailyCheckInState(prefs.dailyCheckInStateJson, epochDay)
                    .toMutableMap()
                val matchingKey = checkInMap.entries.firstOrNull { (k, rec) ->
                    (linkedCheckInName.isNotBlank() && k.name.equals(linkedCheckInName, ignoreCase = true)) ||
                        rec.loggedAtMillis == timestampMillis
                }?.key
                val updatedCheckInJson = if (matchingKey != null) {
                    checkInMap.remove(matchingKey)
                    com.neuroflow.app.domain.assistant.SmartAssistantCodecs.encodeDailyCheckInState(epochDay, checkInMap)
                } else {
                    prefs.dailyCheckInStateJson
                }

                if (type == PhysiologicalEventType.HYDRATION) {
                    val remainingHydration = list.filter {
                        it.optString("type").equals(PhysiologicalEventType.HYDRATION.name, ignoreCase = true)
                    }
                    val lastHydration = remainingHydration.maxOfOrNull { it.optLong("timestampMillis", 0L) } ?: 0L
                    val nextCount = if (prefs.todayHydrationEpochDay == epochDay) {
                        (prefs.todayHydrationCount - 1).coerceAtLeast(0)
                    } else {
                        prefs.todayHydrationCount
                    }
                    prefs.copy(
                        quickPhysiologicalLogsJson = jsonArr.toString(),
                        dailyCheckInStateJson = updatedCheckInJson,
                        todayHydrationCount = nextCount,
                        lastHydrationLoggedAtMillis = lastHydration
                    )
                } else {
                    prefs.copy(
                        quickPhysiologicalLogsJson = jsonArr.toString(),
                        dailyCheckInStateJson = updatedCheckInJson
                    )
                }
            } else {
                prefs
            }
        }
        return removed
    }

    suspend fun undoLastPhysiologicalEvent(): Boolean {
        var removed = false
        updatePreferences { prefs ->
            val list = try {
                val arr = JSONArray(prefs.quickPhysiologicalLogsJson.ifBlank { "[]" })
                val items = mutableListOf<JSONObject>()
                for (i in 0 until arr.length()) items.add(arr.getJSONObject(i))
                items
            } catch (_: Exception) {
                mutableListOf<JSONObject>()
            }
            if (list.isNotEmpty()) {
                list.removeAt(0)
                removed = true
                val jsonArr = JSONArray()
                list.forEach { jsonArr.put(it) }
                prefs.copy(quickPhysiologicalLogsJson = jsonArr.toString())
            } else {
                prefs
            }
        }
        return removed
    }

    suspend fun clearPhysiologicalLogs() {
        updatePreferences { prefs ->
            prefs.copy(
                quickPhysiologicalLogsJson = "[]",
                lastHydrationLoggedAtMillis = 0L,
                restBreakLogsJson = "[]"
            )
        }
    }

    suspend fun setOvertimeForEpochDay(enabled: Boolean, epochDay: Long) {
        updatePreferences { prefs ->
            prefs.copy(overtimeEnabledEpochDay = if (enabled) epochDay else 0L)
        }
    }

    suspend fun setEveningShutdownCycleKey(cycleKey: Long) {
        updatePreferences { prefs ->
            prefs.copy(eveningShutdownCycleKey = cycleKey)
        }
    }

    suspend fun updateCheckInConfig(
        configs: List<com.neuroflow.app.domain.assistant.CheckInConfigEntry>
    ) {
        updatePreferences { prefs ->
            prefs.copy(
                checkInConfigJson = com.neuroflow.app.domain.assistant.SmartAssistantCodecs.encodeCheckInConfigs(configs)
            )
        }
    }

    suspend fun updateDailyCheckInRecord(
        epochDay: Long,
        record: com.neuroflow.app.domain.assistant.CheckInDailyRecord,
        promptHandledAtMillis: Long = System.currentTimeMillis()
    ) = updateDailyCheckInRecords(epochDay, listOf(record), promptHandledAtMillis)

    suspend fun updateDailyCheckInRecords(
        epochDay: Long,
        records: List<com.neuroflow.app.domain.assistant.CheckInDailyRecord>,
        promptHandledAtMillis: Long = System.currentTimeMillis()
    ) {
        if (records.isEmpty()) return
        updatePreferences { prefs ->
            val current = com.neuroflow.app.domain.assistant.SmartAssistantCodecs
                .parseDailyCheckInState(prefs.dailyCheckInStateJson, epochDay)
                .toMutableMap()
            records.forEach { current[it.type] = it }
            prefs.copy(
                dailyCheckInStateJson = com.neuroflow.app.domain.assistant.SmartAssistantCodecs
                    .encodeDailyCheckInState(epochDay, current),
                lastCheckInPromptAtMillis = promptHandledAtMillis,
                lastWellnessNudgeDismissedAtMillis = maxOf(prefs.lastWellnessNudgeDismissedAtMillis, promptHandledAtMillis)
            )
        }
    }

    suspend fun removeDailyCheckInRecord(
        epochDay: Long,
        type: com.neuroflow.app.domain.assistant.CheckInLogType,
        fallbackLoggedTimestampMillis: Long? = null
    ) {
        updatePreferences { prefs ->
            val current = com.neuroflow.app.domain.assistant.SmartAssistantCodecs
                .parseDailyCheckInState(prefs.dailyCheckInStateJson, epochDay)
                .toMutableMap()
            val removedRec = current.remove(type)
            val targetTs = removedRec?.loggedAtMillis ?: fallbackLoggedTimestampMillis

            val updatedPhysJson = if (type != com.neuroflow.app.domain.assistant.CheckInLogType.CAFFEINE &&
                type != com.neuroflow.app.domain.assistant.CheckInLogType.SLEEP_RECAP
            ) {
                val list = try {
                    val arr = JSONArray(prefs.quickPhysiologicalLogsJson.ifBlank { "[]" })
                    val items = mutableListOf<JSONObject>()
                    for (i in 0 until arr.length()) items.add(arr.getJSONObject(i))
                    items
                } catch (_: Exception) {
                    mutableListOf<JSONObject>()
                }
                val expectedPhysType = when (type) {
                    com.neuroflow.app.domain.assistant.CheckInLogType.SNACKS -> PhysiologicalEventType.SNACK.name
                    com.neuroflow.app.domain.assistant.CheckInLogType.WORKOUT -> PhysiologicalEventType.WORKOUT.name
                    com.neuroflow.app.domain.assistant.CheckInLogType.NAP -> PhysiologicalEventType.NAP.name
                    else -> PhysiologicalEventType.MEAL.name
                }
                list.removeAll { obj ->
                    val src = obj.optString("sourceCheckInType", "")
                    val ts = obj.optLong("timestampMillis", 0L)
                    val sameDay = ts > 0L && com.neuroflow.app.domain.assistant.SmartAssistantCodecs.currentEpochDay(ts) == epochDay
                    val matchesSource = src.equals(type.name, ignoreCase = true) && sameDay
                    val matchesExactTs = targetTs != null && ts == targetTs &&
                        obj.optString("type").equals(expectedPhysType, ignoreCase = true)
                    matchesSource || matchesExactTs
                }
                val arr = JSONArray()
                list.forEach { arr.put(it) }
                arr.toString()
            } else {
                prefs.quickPhysiologicalLogsJson
            }

            val updatedStimJson = if (type == com.neuroflow.app.domain.assistant.CheckInLogType.CAFFEINE && targetTs != null) {
                val list = try {
                    val arr = JSONArray(prefs.stimulantLogsJson.ifBlank { "[]" })
                    val items = mutableListOf<JSONObject>()
                    for (i in 0 until arr.length()) items.add(arr.getJSONObject(i))
                    items
                } catch (_: Exception) {
                    mutableListOf<JSONObject>()
                }
                val idx = list.indexOfFirst { it.optLong("timestampMillis", 0L) == targetTs }
                if (idx >= 0) list.removeAt(idx)
                val arr = JSONArray()
                list.forEach { arr.put(it) }
                arr.toString()
            } else {
                prefs.stimulantLogsJson
            }

            prefs.copy(
                dailyCheckInStateJson = com.neuroflow.app.domain.assistant.SmartAssistantCodecs
                    .encodeDailyCheckInState(epochDay, current),
                quickPhysiologicalLogsJson = updatedPhysJson,
                stimulantLogsJson = updatedStimJson
            )
        }
        runCatching {
            timeActivityLogDao?.deleteBySourceRefId("checkin_${type.name.uppercase()}_$epochDay")
        }
    }

    suspend fun recordHydrationDrink(
        nowMillis: Long = System.currentTimeMillis(),
        epochDay: Long = com.neuroflow.app.domain.assistant.SmartAssistantCodecs.currentEpochDay(nowMillis)
    ) {
        updatePreferences { prefs ->
            val nextCount = if (prefs.todayHydrationEpochDay == epochDay) prefs.todayHydrationCount + 1 else 1
            val list = try {
                val arr = JSONArray(prefs.quickPhysiologicalLogsJson.ifBlank { "[]" })
                val items = mutableListOf<JSONObject>()
                for (i in 0 until arr.length()) items.add(arr.getJSONObject(i))
                items
            } catch (_: Exception) {
                mutableListOf<JSONObject>()
            }
            val newItem = JSONObject().apply {
                put("type", PhysiologicalEventType.HYDRATION.name)
                put("timestampMillis", nowMillis)
                put("durationMinutes", 5)
                put("intensity", 1.0)
            }
            list.add(0, newItem)
            val jsonArr = JSONArray()
            list.take(40).forEach { jsonArr.put(it) }
            prefs.copy(
                todayHydrationCount = nextCount,
                todayHydrationEpochDay = epochDay,
                lastHydrationLoggedAtMillis = nowMillis,
                lastCheckInPromptAtMillis = maxOf(prefs.lastCheckInPromptAtMillis, nowMillis),
                lastWellnessNudgeDismissedAtMillis = nowMillis,
                lastEnergyBoosterNudgeAtMillis = nowMillis,
                quickPhysiologicalLogsJson = jsonArr.toString()
            )
        }
    }

    suspend fun snoozeEnergyBoosterNudge(
        snoozeMinutes: Int = 45,
        nowMillis: Long = System.currentTimeMillis()
    ) {
        val safeMinutes = snoozeMinutes.coerceIn(15, 240)
        updatePreferences { prefs ->
            prefs.copy(
                lastCheckInPromptAtMillis = maxOf(prefs.lastCheckInPromptAtMillis, nowMillis),
                lastEnergyBoosterNudgeAtMillis = nowMillis,
                snoozedEnergyBoosterUntilMillis = nowMillis + safeMinutes * 60_000L,
                lastWellnessNudgeDismissedAtMillis = nowMillis
            )
        }
    }

    suspend fun dismissWellnessNudge(nowMillis: Long = System.currentTimeMillis()) {
        updatePreferences { prefs ->
            prefs.copy(
                lastCheckInPromptAtMillis = maxOf(prefs.lastCheckInPromptAtMillis, nowMillis),
                lastWellnessNudgeDismissedAtMillis = nowMillis,
                lastEnergyBoosterNudgeAtMillis = nowMillis
            )
        }
    }

    suspend fun recordWellnessNotificationSent(nowMillis: Long = System.currentTimeMillis()) {
        updatePreferences { prefs ->
            prefs.copy(
                lastEnergyBoosterNudgeAtMillis = maxOf(prefs.lastEnergyBoosterNudgeAtMillis, nowMillis)
            )
        }
    }

    suspend fun recordBoosterCompleted(
        type: com.neuroflow.app.domain.assistant.EnergyBoosterType,
        nowMillis: Long = System.currentTimeMillis()
    ) {
        updatePreferences { prefs ->
            prefs.copy(
                boosterAffinityJson = com.neuroflow.app.domain.assistant.EnergyBoosterEngine.recordAffinityEvent(
                    json = prefs.boosterAffinityJson,
                    type = type,
                    completed = true,
                    nowMillis = nowMillis
                )
            )
        }
    }

    suspend fun recordBoosterSkipped(
        type: com.neuroflow.app.domain.assistant.EnergyBoosterType,
        nowMillis: Long = System.currentTimeMillis()
    ) {
        updatePreferences { prefs ->
            prefs.copy(
                boosterAffinityJson = com.neuroflow.app.domain.assistant.EnergyBoosterEngine.recordAffinityEvent(
                    json = prefs.boosterAffinityJson,
                    type = type,
                    completed = false,
                    nowMillis = nowMillis
                )
            )
        }
    }

    suspend fun recordRestBreak(
        durationMinutes: Int,
        source: com.neuroflow.app.domain.assistant.RestBreakSource = com.neuroflow.app.domain.assistant.RestBreakSource.MANUAL_CONFIRM,
        completedAtMillis: Long = System.currentTimeMillis()
    ) {
        val safeDuration = durationMinutes.coerceIn(1, 240)
        val cutoffMillis = completedAtMillis - 48L * 3_600_000L
        updatePreferences { prefs ->
            val existing = com.neuroflow.app.domain.assistant.SmartAssistantCodecs
                .parseRestBreakLogs(prefs.restBreakLogsJson)
                .filter { it.completedAtMillis >= cutoffMillis }
            val newLog = com.neuroflow.app.domain.assistant.RestBreakLog(
                id = "rest_${completedAtMillis}_${safeDuration}",
                completedAtMillis = completedAtMillis,
                durationMinutes = safeDuration,
                source = source
            )
            val encoded = com.neuroflow.app.domain.assistant.SmartAssistantCodecs
                .encodeRestBreakLogs(listOf(newLog) + existing)
            prefs.copy(
                restBreakLogsJson = encoded,
                lastCheckInPromptAtMillis = maxOf(prefs.lastCheckInPromptAtMillis, completedAtMillis),
                lastRestCheckInPromptAtMillis = completedAtMillis,
                nextRestCheckInAllowedAtMillis = 0L,
                lastWellnessNudgeDismissedAtMillis = completedAtMillis
            )
        }
        val dao = timeActivityLogDao
        if (dao != null) {
            val endMs = completedAtMillis
            val startMs = (endMs - safeDuration * 60_000L).coerceAtLeast(0L)
            val refId = "rest_${completedAtMillis}_${safeDuration}"
            val existingId = runCatching { dao.getBySourceRefId(refId)?.id }.getOrNull()
            runCatching {
                dao.upsert(
                    com.neuroflow.app.data.local.entity.TimeActivityLogEntity(
                        id = existingId ?: java.util.UUID.randomUUID().toString(),
                        bucket = "SLEEP_RECOVERY",
                        subtype = "REST_BREAK",
                        label = "Rest Break",
                        startedAt = startMs,
                        endedAt = endMs,
                        durationMinutes = safeDuration,
                        source = if (source == com.neuroflow.app.domain.assistant.RestBreakSource.BREAK_TIMER) {
                            com.neuroflow.app.data.local.entity.TimeActivityLogEntity.SOURCE_BREAK_TIMER
                        } else {
                            com.neuroflow.app.data.local.entity.TimeActivityLogEntity.SOURCE_CHECK_IN
                        },
                        sourceRefId = refId,
                        status = com.neuroflow.app.data.local.entity.TimeActivityLogEntity.STATUS_LOGGED,
                        createdAt = System.currentTimeMillis(),
                        updatedAt = System.currentTimeMillis()
                    )
                )
            }
        }
    }

    suspend fun markEveningGapWrapUpShown(epochDay: Long) {
        updatePreferences { prefs ->
            prefs.copy(lastEveningGapWrapUpEpochDay = maxOf(prefs.lastEveningGapWrapUpEpochDay, epochDay))
        }
    }

    suspend fun updateDistractingPackage(packageName: String, isDistracting: Boolean) {
        if (packageName.isBlank()) return
        updatePreferences { prefs ->
            val updated = if (isDistracting) {
                prefs.distractingPackages + packageName
            } else {
                prefs.distractingPackages - packageName
            }
            prefs.copy(distractingPackages = updated)
        }
    }

    suspend fun snoozeRestCheckIn(
        nowMillis: Long = System.currentTimeMillis(),
        followUpMinutes: Int = 25
    ) {
        val safeFollowUp = followUpMinutes.coerceIn(15, 45)
        updatePreferences { prefs ->
            prefs.copy(
                lastCheckInPromptAtMillis = maxOf(prefs.lastCheckInPromptAtMillis, nowMillis),
                lastRestCheckInPromptAtMillis = nowMillis,
                nextRestCheckInAllowedAtMillis = nowMillis + safeFollowUp * 60_000L,
                lastWellnessNudgeDismissedAtMillis = maxOf(prefs.lastWellnessNudgeDismissedAtMillis, nowMillis)
            )
        }
    }

    suspend fun saveNextUpMlStateJson(json: String) {
        updatePreferences { prefs ->
            prefs.copy(nextUpMlStateJson = json)
        }
    }

    suspend fun clearNextUpTaskCooldown(taskId: String, nowMillis: Long = System.currentTimeMillis()) {
        updatePreferences { prefs ->
            if (prefs.nextUpMlStateJson.isBlank()) return@updatePreferences prefs
            val state = com.neuroflow.app.domain.ml.NextUpMlEngine.parseState(prefs.nextUpMlStateJson, nowMillis)
            if (!state.taskCooldowns.containsKey(taskId)) return@updatePreferences prefs
            val updated = com.neuroflow.app.domain.ml.NextUpMlEngine.clearTaskCooldown(state, taskId)
            prefs.copy(nextUpMlStateJson = com.neuroflow.app.domain.ml.NextUpMlEngine.serializeState(updated))
        }
    }

    suspend fun saveDailyWillpowerMoodJson(json: String) {
        updatePreferences { prefs ->
            prefs.copy(dailyWillpowerMoodJson = json)
        }
    }

    suspend fun saveActiveWorkContextPreset(presetName: String) {
        val normalized = com.neuroflow.app.domain.ml.WorkContextPreset.fromName(presetName).name
        updatePreferences { prefs ->
            prefs.copy(activeWorkContextPreset = normalized)
        }
    }

    suspend fun resetNextUpMlState() {
        updatePreferences { prefs ->
            prefs.copy(nextUpMlStateJson = "")
        }
    }

    suspend fun clearAll() {
        context.dataStore.edit { it.clear() }
    }
}

enum class PhysiologicalEventType {
    MEAL,
    WORKOUT,
    NAP,
    SNACK,
    HYDRATION,
    SUNLIGHT_WALK,
    REST_BREAK,
    WIND_DOWN
}

data class PhysiologicalEventLog(
    val type: PhysiologicalEventType,
    val timestampMillis: Long,
    val durationMinutes: Int = 0,
    val intensity: Double = 1.0,
    val sourceCheckInType: String? = null
)

fun parsePhysiologicalLogs(json: String?): List<PhysiologicalEventLog> {
    if (json.isNullOrBlank() || json == "[]") return emptyList()
    return try {
        val arr = JSONArray(json)
        val list = mutableListOf<PhysiologicalEventLog>()
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            val typeStr = obj.optString("type", "MEAL")
            val type = try {
                PhysiologicalEventType.valueOf(typeStr.uppercase())
            } catch (_: Exception) {
                PhysiologicalEventType.MEAL
            }
            val ts = obj.optLong("timestampMillis", 0L)
            val dur = obj.optInt("durationMinutes", 0)
            val intensity = obj.optDouble("intensity", 1.0)
            val src = obj.optString("sourceCheckInType", "").takeIf { it.isNotBlank() }
            if (ts > 0L) {
                list.add(
                    PhysiologicalEventLog(
                        type = type,
                        timestampMillis = ts,
                        durationMinutes = dur,
                        intensity = intensity,
                        sourceCheckInType = src
                    )
                )
            }
        }
        list
    } catch (_: Exception) {
        emptyList()
    }
}

fun parseStimulantLogs(json: String?): List<com.neuroflow.app.domain.service.StimulantDoseBout> {
    if (json.isNullOrBlank()) return emptyList()
    return try {
        val arr = JSONArray(json)
        val list = mutableListOf<com.neuroflow.app.domain.service.StimulantDoseBout>()
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            val typeStr = obj.optString("type", "CAFFEINE")
            val type = com.neuroflow.app.domain.service.StimulantType.values().firstOrNull { it.name.equals(typeStr, ignoreCase = true) }
                ?: com.neuroflow.app.domain.service.StimulantType.CAFFEINE
            list.add(
                com.neuroflow.app.domain.service.StimulantDoseBout(
                    timestampMillis = obj.optLong("timestampMillis", System.currentTimeMillis()),
                    doseMg = obj.optDouble("doseMg", 100.0),
                    type = type
                )
            )
        }
        list
    } catch (_: Exception) {
        emptyList()
    }
}

fun UserPreferences.isAdvancedFeaturesUnlocked(nowMillis: Long = System.currentTimeMillis()): Boolean {
    if (dailyStreak >= 7) return true
    if (firstAppOpenMillis == 0L) {
        return onboardingCompleted
    }
    val oneWeekMillis = 7L * 24 * 60 * 60 * 1000L
    return (nowMillis - firstAppOpenMillis) >= oneWeekMillis
}

fun UserPreferences.daysUntilAdvancedUnlock(nowMillis: Long = System.currentTimeMillis()): Int {
    if (isAdvancedFeaturesUnlocked(nowMillis)) return 0
    if (firstAppOpenMillis == 0L) return 7
    val oneWeekMillis = 7L * 24 * 60 * 60 * 1000L
    val oneDayMillis = 24.0 * 60 * 60 * 1000.0
    val elapsed = nowMillis - firstAppOpenMillis
    val remaining = oneWeekMillis - elapsed
    return if (remaining <= 0) 0 else ceil(remaining / oneDayMillis).toInt().coerceIn(1, 7)
}
