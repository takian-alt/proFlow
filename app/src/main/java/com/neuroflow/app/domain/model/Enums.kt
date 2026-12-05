package com.neuroflow.app.domain.model

enum class Quadrant {
    DO_FIRST,
    SCHEDULE,
    DELEGATE,
    ELIMINATE
}

enum class Priority {
    HIGH,
    MEDIUM,
    LOW
}

enum class TaskStatus {
    ACTIVE,
    COMPLETED,
    ARCHIVED
}

enum class Recurrence {
    NONE,
    DAILY,
    WEEKLY,
    MONTHLY,
    CUSTOM
}

enum class EnergyLevel {
    HIGH,
    MEDIUM,
    LOW
}

enum class AppTheme {
    LIGHT,
    DARK,
    SYSTEM
}

enum class AppColorScheme(val displayName: String, val subtitle: String) {
    NORDIC_INK("Nordic Ink", "Crisp graphite & cobalt ink"),
    EUCALYPTUS_STONE("Eucalyptus & Stone", "Calm forest charcoal & sage"),
    CLASSIC("Classic", "Original indigo & bioluminescent mint")
}

// Circadian rhythm task type — used to match task to optimal time of day
// ANALYTICAL: deep work, problem solving, writing (best in peak hours)
// CREATIVE: brainstorming, design, ideation (best mid-morning or late afternoon)
// ADMIN: emails, scheduling, routine tasks(best in low-energy slots)
// PHYSICAL: exercise, errands, calls (flexible)
enum class TaskType {
    ANALYTICAL,
    CREATIVE,
    ADMIN,
    PHYSICAL,
    GENERAL,
    MINDFULNESS
}

enum class HyperFocusState {
    INACTIVE,
    ACTIVE,
    // All tasks done — user must add ≥3 tasks for tomorrow before apps unlock
    FULL_REWARD_PENDING
}

enum class HyperFocusSessionMode {
    TASK_BASED,
    TIME_BASED
}

enum class RewardTier(val unlockMinutes: Int, val taskThreshold: Int) {
    NONE(0, 0),
    MICRO(2, 1),
    PARTIAL(10, 3),
    EARNED(30, 5),
    FULL(Int.MAX_VALUE, Int.MAX_VALUE)
}

enum class TaskTimeWindow(val shortLabel: String) {
    ANYTIME("Anytime"),
    MORNING("Morning"),
    DAYTIME_BEFORE_EVENING("Before Evening"),
    AFTERNOON("Afternoon"),
    EVENING_ONLY("Evening Only"),
    NIGHT("Night")
}

enum class TaskWorkContext(val shortLabel: String) {
    AUTO("Auto"),
    ANYWHERE("Anywhere"),
    AT_DESK("At Desk"),
    OUT_AND_ABOUT("Out & About"),
    LOW_NOISE("Low Noise")
}
