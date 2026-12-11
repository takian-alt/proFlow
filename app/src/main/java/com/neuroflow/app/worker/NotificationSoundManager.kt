package com.neuroflow.app.worker

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.Ringtone
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.annotation.RawRes
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.neuroflow.app.MainActivity
import com.neuroflow.app.R
import com.neuroflow.app.data.local.UserPreferences
import com.neuroflow.app.domain.assistant.PopupEscalationTier
import com.neuroflow.app.domain.assistant.PopupUrgencyAssessment

/**
 * Distinct user-facing alert categories that can each use their own custom loud chime.
 */
enum class NotificationCategory(
    val key: String,
    val displayName: String,
    val shortLabel: String,
    val description: String
) {
    DEADLINES(
        key = "deadlines",
        displayName = "Deadlines & Tasks",
        shortLabel = "Deadlines",
        description = "Task reminders, calendar alerts & deadline escalations"
    ),
    FOCUS(
        key = "focus",
        displayName = "Focus & Streaks",
        shortLabel = "Focus",
        description = "Focus sprint finishes, streak alerts & autonomy nudges"
    ),
    CHECK_INS(
        key = "check_ins",
        displayName = "Check-Ins & Wellness",
        shortLabel = "Check-Ins",
        description = "Daily plan, check-in prompts, hydration & energy breaks"
    )
}

/**
 * Selectable custom high-loudness notification chimes bundled in res/raw plus System Default.
 */
enum class NotificationSoundProfile(
    val key: String,
    val label: String,
    val subtitle: String,
    @RawRes val rawResId: Int?
) {
    CRYSTAL_BELL(
        key = "CRYSTAL_BELL",
        label = "Crystal Bell",
        subtitle = "Bright dual-tone chime",
        rawResId = R.raw.notif_crystal_bell
    ),
    FOCUS_GONG(
        key = "FOCUS_GONG",
        label = "Focus Gong",
        subtitle = "Warm resonant gong",
        rawResId = R.raw.notif_focus_gong
    ),
    CRISP_PULSE(
        key = "CRISP_PULSE",
        label = "Crisp Pulse",
        subtitle = "Rhythmic 3-note pulse",
        rawResId = R.raw.notif_crisp_pulse
    ),
    BRIGHT_HORIZON(
        key = "BRIGHT_HORIZON",
        label = "Bright Horizon",
        subtitle = "Uplifting major arpeggio",
        rawResId = R.raw.notif_bright_horizon
    ),
    URGENT_BEACON(
        key = "URGENT_BEACON",
        label = "Urgent Beacon",
        subtitle = "Loud double attention chime",
        rawResId = R.raw.notif_urgent_beacon
    ),
    SYSTEM_DEFAULT(
        key = "SYSTEM_DEFAULT",
        label = "System Default",
        subtitle = "Device notification tone",
        rawResId = null
    );

    companion object {
        fun fromKey(
            key: String?,
            fallback: NotificationSoundProfile
        ): NotificationSoundProfile {
            if (key.isNullOrBlank()) return fallback
            return entries.firstOrNull { it.key.equals(key.trim(), ignoreCase = true) } ?: fallback
        }
    }
}

/**
 * Selectable haptic vibration strength patterns for user-facing notifications.
 */
enum class NotificationVibrationMode(
    val key: String,
    val label: String,
    val subtitle: String,
    val pattern: LongArray
) {
    STANDARD(
        key = "STANDARD",
        label = "Standard",
        subtitle = "Single crisp pulse",
        pattern = longArrayOf(0L, 220L)
    ),
    STRONG(
        key = "STRONG",
        label = "Strong",
        subtitle = "Bold double buzz",
        pattern = longArrayOf(0L, 320L, 120L, 320L)
    ),
    TRIPLE(
        key = "TRIPLE",
        label = "Triple",
        subtitle = "Unmistakable triple buzz",
        pattern = longArrayOf(0L, 240L, 100L, 240L, 100L, 380L)
    );

    companion object {
        fun fromKey(key: String?): NotificationVibrationMode {
            if (key.isNullOrBlank()) return STRONG
            return entries.firstOrNull { it.key.equals(key.trim(), ignoreCase = true) } ?: STRONG
        }
    }
}

/**
 * Manages profile-keyed Android NotificationChannels (working around Android 8+ channel
 * immutability), custom res/raw chime URIs, stronger vibration patterns, heads-up banners,
 * in-app audio previews, and live test notifications.
 */
object NotificationSoundManager {

    const val CHANNEL_PREFIX = "nf_v2_"
    const val CRITICAL_CHANNEL_ID = "nf_v2_critical_escalated_v1"
    const val TEST_NOTIFICATION_ID = 9801
    const val TEST_ESCALATED_NOTIFICATION_ID = 9809

    val DEFAULT_DEADLINES_PROFILE = NotificationSoundProfile.URGENT_BEACON
    val DEFAULT_FOCUS_PROFILE = NotificationSoundProfile.FOCUS_GONG
    val DEFAULT_CHECK_INS_PROFILE = NotificationSoundProfile.BRIGHT_HORIZON
    val DEFAULT_VIBRATION_MODE = NotificationVibrationMode.STRONG

    private val LEGACY_SOUND_CHANNELS = setOf(
        "tasks",
        "focus",
        "daily_plan",
        "autonomy_nudge",
        "energy_recovery",
        "proactive_wellness_nudges",
        "focus_completed"
    )

    private val previewLock = Any()
    @Volatile
    private var activeMediaPlayer: MediaPlayer? = null
    @Volatile
    private var activeRingtone: Ringtone? = null

    fun defaultProfileFor(category: NotificationCategory): NotificationSoundProfile = when (category) {
        NotificationCategory.DEADLINES -> DEFAULT_DEADLINES_PROFILE
        NotificationCategory.FOCUS -> DEFAULT_FOCUS_PROFILE
        NotificationCategory.CHECK_INS -> DEFAULT_CHECK_INS_PROFILE
    }

    fun resolveProfileForCategory(
        prefs: UserPreferences,
        category: NotificationCategory
    ): NotificationSoundProfile = when (category) {
        NotificationCategory.DEADLINES ->
            NotificationSoundProfile.fromKey(prefs.deadlinesSoundProfile, DEFAULT_DEADLINES_PROFILE)
        NotificationCategory.FOCUS ->
            NotificationSoundProfile.fromKey(prefs.focusSoundProfile, DEFAULT_FOCUS_PROFILE)
        NotificationCategory.CHECK_INS ->
            NotificationSoundProfile.fromKey(prefs.checkInsSoundProfile, DEFAULT_CHECK_INS_PROFILE)
    }

    fun resolveVibrationMode(prefs: UserPreferences): NotificationVibrationMode =
        NotificationVibrationMode.fromKey(prefs.notificationVibrationMode)

    fun buildChannelId(
        category: NotificationCategory,
        profile: NotificationSoundProfile,
        vibrationMode: NotificationVibrationMode,
        headsUpEnabled: Boolean
    ): String {
        val importanceToken = if (headsUpEnabled) "hu" else "std"
        return "${CHANNEL_PREFIX}${category.key}_${profile.key.lowercase()}_${vibrationMode.key.lowercase()}_$importanceToken"
    }

    fun activeChannelId(
        prefs: UserPreferences,
        category: NotificationCategory
    ): String {
        val profile = resolveProfileForCategory(prefs, category)
        val vibration = resolveVibrationMode(prefs)
        return buildChannelId(
            category = category,
            profile = profile,
            vibrationMode = vibration,
            headsUpEnabled = prefs.notificationHeadsUpEnabled
        )
    }

    fun activeChannelIds(prefs: UserPreferences): Set<String> =
        NotificationCategory.entries.mapTo(linkedSetOf()) { activeChannelId(prefs, it) }

    fun soundUriFor(context: Context, profile: NotificationSoundProfile): Uri {
        val resId = profile.rawResId
        return if (resId != null) {
            Uri.parse("${ContentResolver.SCHEME_ANDROID_RESOURCE}://${context.packageName}/$resId")
        } else {
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        }
    }

    /**
     * Ensures the 3 active category channels exist with the configured sound, vibration pattern,
     * and heads-up importance, and removes stale versioned/legacy alert channels.
     */
    fun syncChannels(context: Context, prefs: UserPreferences) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return

        val desiredIds = activeChannelIds(prefs)
        NotificationCategory.entries.forEach { category ->
            ensureChannelForCategory(context, prefs, category)
        }
        ensureCriticalChannel(context)

        // Remove superseded nf_v2_* channels and legacy alert channels so Android Settings stays clean.
        runCatching {
            val existing = manager.notificationChannels.orEmpty()
            existing.forEach { channel ->
                val id = channel.id
                val isStaleVersioned = id.startsWith(CHANNEL_PREFIX) && id !in desiredIds && id != CRITICAL_CHANNEL_ID
                val isLegacy = id in LEGACY_SOUND_CHANNELS
                if (isStaleVersioned || isLegacy) {
                    manager.deleteNotificationChannel(id)
                }
            }
        }
    }

    /**
     * Dedicated high-importance channel for Tier 3 escalated critical alerts
     * (loud Urgent Beacon chime + unmistakable Triple vibration + lock-screen public visibility).
     */
    fun ensureCriticalChannel(context: Context): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            if (manager != null && manager.getNotificationChannel(CRITICAL_CHANNEL_ID) == null) {
                val audioAttributes = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                val channel = NotificationChannel(
                    CRITICAL_CHANNEL_ID,
                    "Critical Escalated Alerts",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "Persistent sticky alerts for overdue tasks, repeated avoidance, streak emergencies, and high burnout risk"
                    setSound(soundUriFor(context, NotificationSoundProfile.URGENT_BEACON), audioAttributes)
                    enableVibration(true)
                    vibrationPattern = NotificationVibrationMode.TRIPLE.pattern
                    enableLights(true)
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                }
                manager.createNotificationChannel(channel)
            }
        }
        return CRITICAL_CHANNEL_ID
    }

    /**
     * Resolves the channel ID for a notification taking its [PopupUrgencyAssessment] into account.
     * Critical Tier 3 alerts with escalated audio automatically route to [CRITICAL_CHANNEL_ID].
     */
    fun resolveChannelForAssessment(
        context: Context,
        prefs: UserPreferences,
        category: NotificationCategory,
        assessment: PopupUrgencyAssessment
    ): String {
        return if (assessment.stickyNotification || assessment.tier == PopupEscalationTier.MODAL_TAKEOVER) {
            ensureCriticalChannel(context)
        } else {
            ensureChannelForCategory(context, prefs, category)
        }
    }

    /**
     * Guarantees the active channel for [category] exists and returns its channel ID.
     */
    fun ensureChannelForCategory(
        context: Context,
        prefs: UserPreferences,
        category: NotificationCategory
    ): String {
        val profile = resolveProfileForCategory(prefs, category)
        val vibration = resolveVibrationMode(prefs)
        val headsUp = prefs.notificationHeadsUpEnabled
        val channelId = buildChannelId(category, profile, vibration, headsUp)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            if (manager != null && manager.getNotificationChannel(channelId) == null) {
                val importance = if (headsUp) {
                    NotificationManager.IMPORTANCE_HIGH
                } else {
                    NotificationManager.IMPORTANCE_DEFAULT
                }
                val audioAttributes = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                val channel = NotificationChannel(channelId, category.displayName, importance).apply {
                    description = "${category.description} (${profile.label}, ${vibration.label} vibration)"
                    setSound(soundUriFor(context, profile), audioAttributes)
                    enableVibration(true)
                    vibrationPattern = vibration.pattern
                    enableLights(true)
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                }
                manager.createNotificationChannel(channel)
            }
        }
        return channelId
    }

    /**
     * Resolves the active channel ID for [category]. When [prefs] is provided, ensures the exact
     * channel matching [prefs]; otherwise reuses the currently synced `nf_v2_<category>_*` channel
     * from NotificationManager (or creates the default channel if none exists yet).
     */
    fun resolveLiveChannelId(
        context: Context,
        category: NotificationCategory,
        prefs: UserPreferences? = null
    ): String {
        if (prefs != null) {
            return ensureChannelForCategory(context, prefs, category)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            val categoryPrefix = "${CHANNEL_PREFIX}${category.key}_"
            val existing = runCatching {
                manager?.notificationChannels?.firstOrNull { it.id.startsWith(categoryPrefix) }?.id
            }.getOrNull()
            if (!existing.isNullOrBlank()) return existing
        }
        return ensureChannelForCategory(context, UserPreferences(), category)
    }

    /**
     * Applies priority, category, vibration, and sound settings to a NotificationCompat.Builder
     * for consistent heads-up banners and pre-Android O parity.
     */
    fun applyAlertStyle(
        builder: NotificationCompat.Builder,
        context: Context,
        prefs: UserPreferences,
        category: NotificationCategory
    ): NotificationCompat.Builder {
        val profile = resolveProfileForCategory(prefs, category)
        val vibration = resolveVibrationMode(prefs)
        val priority = if (prefs.notificationHeadsUpEnabled) {
            NotificationCompat.PRIORITY_HIGH
        } else {
            NotificationCompat.PRIORITY_DEFAULT
        }
        val notifCategory = when (category) {
            NotificationCategory.DEADLINES -> NotificationCompat.CATEGORY_REMINDER
            NotificationCategory.FOCUS -> NotificationCompat.CATEGORY_ALARM
            NotificationCategory.CHECK_INS -> NotificationCompat.CATEGORY_RECOMMENDATION
        }
        return builder
            .setPriority(priority)
            .setCategory(notifCategory)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setSound(soundUriFor(context, profile))
            .setVibrate(vibration.pattern)
            .setDefaults(NotificationCompat.DEFAULT_LIGHTS)
    }

    /**
     * Applies escalating urgency styling on top of [applyAlertStyle]:
     * - Tier 2 / retries: re-alerts loudly (`onlyAlertOnce = false`), stronger vibration, high priority.
     * - Tier 3 / sticky critical: `ongoing = true` (sticky until acted upon), `PRIORITY_MAX`,
     *   `TRIPLE` vibration, `URGENT_BEACON` chime, and alarm category for maximum prominence.
     */
    fun applyEscalatedAlertStyle(
        builder: NotificationCompat.Builder,
        context: Context,
        prefs: UserPreferences,
        category: NotificationCategory,
        assessment: PopupUrgencyAssessment
    ): NotificationCompat.Builder {
        applyAlertStyle(builder, context, prefs, category)
        if (assessment.escalatedSoundAndHaptics) {
            builder
                .setOnlyAlertOnce(false)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setVibrate(NotificationVibrationMode.TRIPLE.pattern)
        }
        if (assessment.stickyNotification) {
            builder
                .setOngoing(true)
                .setAutoCancel(false)
                .setOnlyAlertOnce(false)
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setSound(soundUriFor(context, NotificationSoundProfile.URGENT_BEACON))
                .setVibrate(NotificationVibrationMode.TRIPLE.pattern)
        }
        return builder
    }

    /**
     * Plays an immediate in-app preview of [profile] and optional haptic vibration pulse.
     */
    fun playPreview(
        context: Context,
        profile: NotificationSoundProfile,
        vibrationMode: NotificationVibrationMode? = null
    ) {
        stopPreview()
        val appContext = context.applicationContext

        if (vibrationMode != null) {
            triggerPreviewVibration(appContext, vibrationMode)
        }

        val uri = soundUriFor(appContext, profile)
        if (profile.rawResId == null) {
            runCatching {
                val ringtone = RingtoneManager.getRingtone(appContext, uri)
                if (ringtone != null) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                        ringtone.audioAttributes = previewAudioAttributes(appContext)
                    }
                    synchronized(previewLock) {
                        activeRingtone = ringtone
                    }
                    ringtone.play()
                }
            }
            return
        }

        runCatching {
            val player = MediaPlayer().apply {
                setAudioAttributes(previewAudioAttributes(appContext))
                setDataSource(appContext, uri)
                setOnCompletionListener { mp ->
                    runCatching { mp.release() }
                    synchronized(previewLock) {
                        if (activeMediaPlayer === mp) activeMediaPlayer = null
                    }
                }
                setOnErrorListener { mp, _, _ ->
                    runCatching { mp.release() }
                    synchronized(previewLock) {
                        if (activeMediaPlayer === mp) activeMediaPlayer = null
                    }
                    true
                }
                prepare()
                start()
            }
            synchronized(previewLock) {
                activeMediaPlayer = player
            }
        }
    }

    fun triggerPreviewVibration(
        context: Context,
        vibrationMode: NotificationVibrationMode
    ) {
        runCatching {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vm?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            } ?: return
            if (!vibrator.hasVibrator()) return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createWaveform(vibrationMode.pattern, -1))
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(vibrationMode.pattern, -1)
            }
        }
    }

    fun stopPreview() {
        synchronized(previewLock) {
            runCatching {
                activeMediaPlayer?.let { mp ->
                    if (mp.isPlaying) mp.stop()
                    mp.release()
                }
            }
            activeMediaPlayer = null

            runCatching {
                activeRingtone?.stop()
            }
            activeRingtone = null
        }
    }

    fun hasNotificationPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }

    /**
     * Dispatches a live system notification on the active channel for [category] so the user can
     * verify heads-up banner, custom chime loudness, and vibration pattern end-to-end.
     *
     * @return true if posted, false if POST_NOTIFICATIONS permission is missing.
     */
    fun sendTestNotification(
        context: Context,
        prefs: UserPreferences,
        category: NotificationCategory
    ): Boolean {
        if (!hasNotificationPermission(context)) return false
        syncChannels(context, prefs)
        val channelId = ensureChannelForCategory(context, prefs, category)
        val profile = resolveProfileForCategory(prefs, category)
        val vibration = resolveVibrationMode(prefs)

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPendingIntent = PendingIntent.getActivity(
            context,
            TEST_NOTIFICATION_ID + category.ordinal,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = when (category) {
            NotificationCategory.DEADLINES -> "Deadline Alert Preview"
            NotificationCategory.FOCUS -> "Focus Alert Preview"
            NotificationCategory.CHECK_INS -> "Check-In Alert Preview"
        }
        val body = "${category.displayName} • ${profile.label} chime • ${vibration.label} vibration" +
            if (prefs.notificationHeadsUpEnabled) " • Heads-up on" else ""

        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(contentPendingIntent)
            .setAutoCancel(true)

        applyAlertStyle(builder, context, prefs, category)

        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return false
        manager.notify(TEST_NOTIFICATION_ID + category.ordinal, builder.build())
        return true
    }

    /**
     * Sends a live escalated sticky critical notification preview with 1-tap acknowledge action
     * so users can experience Tier 3 persistence right from Notification Settings.
     */
    fun sendEscalatedTestNotification(
        context: Context,
        prefs: UserPreferences
    ): Boolean {
        if (!hasNotificationPermission(context)) return false
        val channelId = ensureCriticalChannel(context)
        val openIntent = Intent(context, MainActivity::class.java).apply {
            action = "com.procus.ACTION_OPEN_FOCUS"
            putExtra("notificationId", TEST_ESCALATED_NOTIFICATION_ID)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPendingIntent = PendingIntent.getActivity(
            context,
            TEST_ESCALATED_NOTIFICATION_ID,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val ackIntent = Intent(context, com.neuroflow.app.receiver.PopupNotificationActionReceiver::class.java).apply {
            action = com.neuroflow.app.receiver.PopupNotificationActionReceiver.ACTION_ACKNOWLEDGE_STICKY
            putExtra(
                com.neuroflow.app.receiver.PopupNotificationActionReceiver.EXTRA_NOTIFICATION_ID,
                TEST_ESCALATED_NOTIFICATION_ID
            )
            putExtra(
                com.neuroflow.app.receiver.PopupNotificationActionReceiver.EXTRA_POPUP_CATEGORY,
                com.neuroflow.app.domain.assistant.PopupCategory.TASK_DEADLINE.key
            )
            putExtra(
                com.neuroflow.app.receiver.PopupNotificationActionReceiver.EXTRA_ITEM_ID,
                "test_escalated"
            )
        }
        val ackPendingIntent = PendingIntent.getBroadcast(
            context,
            TEST_ESCALATED_NOTIFICATION_ID + 1,
            ackIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val assessment = PopupUrgencyAssessment(
            score = 92,
            tier = PopupEscalationTier.MODAL_TAKEOVER,
            retryCount = 2,
            suggestedSnoozeMinutes = 10,
            stickyNotification = prefs.popupStickyCriticalNotificationsEnabled,
            escalatedSoundAndHaptics = true,
            primaryReasonTag = "Escalation Preview"
        )
        val body = if (prefs.popupStickyCriticalNotificationsEnabled) {
            "Sticky critical alert • Urgent Beacon + Triple buzz • Stays pinned until you tap an action."
        } else {
            "Escalated high-priority alert • Urgent Beacon + Triple buzz."
        }
        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle("Critical Alert Escalation (Score 92)")
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(contentPendingIntent)
            .addAction(android.R.drawable.ic_media_play, "Start Focus", contentPendingIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Acknowledge", ackPendingIntent)
        applyEscalatedAlertStyle(builder, context, prefs, NotificationCategory.DEADLINES, assessment)

        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return false
        manager.notify(TEST_ESCALATED_NOTIFICATION_ID, builder.build())
        return true
    }

    private fun previewAudioAttributes(context: Context): AudioAttributes {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val notifVolume = audioManager?.getStreamVolume(AudioManager.STREAM_NOTIFICATION) ?: 1
        // Use real notification stream when audible; fall back to media stream if notification volume is 0
        // so tapping a preview chip in Settings always gives clear audio feedback.
        val usage = if (notifVolume > 0) {
            AudioAttributes.USAGE_NOTIFICATION
        } else {
            AudioAttributes.USAGE_MEDIA
        }
        return AudioAttributes.Builder()
            .setUsage(usage)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
    }
}
