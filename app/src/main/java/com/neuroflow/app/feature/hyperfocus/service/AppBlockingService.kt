package com.neuroflow.app.feature.hyperfocus.service

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityNodeInfo
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import androidx.core.content.ContextCompat
import com.neuroflow.app.BuildConfig
import com.neuroflow.app.domain.model.HyperFocusSessionMode
import com.neuroflow.app.kiosk.DeviceOwnerKioskManager
import com.neuroflow.app.feature.hyperfocus.HyperFocusActivity
import com.neuroflow.app.feature.hyperfocus.data.HyperFocusDataStore
import com.neuroflow.app.feature.hyperfocus.data.HyperFocusPreferences
import com.neuroflow.app.feature.hyperfocus.domain.HyperFocusManager
import com.neuroflow.app.feature.hyperfocus.domain.RewardEngine
import com.neuroflow.app.feature.hyperfocus.surface.FocusSurfaceModel
import com.neuroflow.app.feature.hyperfocus.surface.SystemExempt
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import javax.inject.Inject

@AndroidEntryPoint
class AppBlockingService : AccessibilityService() {

    @Inject lateinit var hyperFocusDataStore: HyperFocusDataStore
    @Inject lateinit var hyperFocusManager: HyperFocusManager
    // An AccessibilityService cannot take constructor injection, so the exemption source is a field.
    @Inject lateinit var systemExempt: SystemExempt
    @Inject lateinit var userPreferencesDataStore: com.neuroflow.app.data.local.UserPreferencesDataStore

    private val heartbeatScope = CoroutineScope(Dispatchers.IO)
    private var lastBlockedPackage: String? = null
    private var lastBlockTime: Long = 0
    @Volatile private var lastSeenForegroundPackage: String? = null
    @Volatile private var cachedPrefs: HyperFocusPreferences = HyperFocusPreferences()
    @Volatile private var cachedDistractionGuardEnabled: Boolean = true
    @Volatile private var cachedDistractingPackages: Set<String> =
        com.neuroflow.app.domain.service.BehavioralSupportService.DEFAULT_DISTRACTING_PACKAGES
    private var lastDistractionCheckPkg: String? = null
    private var lastDistractionCheckAtMillis: Long = 0L

    companion object {
        private const val TAG = "AppBlockingService"
        private const val BLOCK_DEBOUNCE_MS = 1000L
        private const val HEARTBEAT_INTERVAL_MS = 2_000L
        private const val POLLING_INTERVAL_MS = 2_000L

        private val SETTINGS_PACKAGES = setOf(
            "com.android.settings",
            "com.samsung.android.settings",
            "com.miui.securitycenter",
            "com.coloros.safecenter",
            "com.oplus.safecenter",
            "com.huawei.systemmanager"
        )

        private val PERMISSION_CONTROLLER_PACKAGES = setOf(
            "com.google.android.permissioncontroller",
            "com.android.permissioncontroller"
        )

        private val PACKAGE_INSTALLER_PACKAGES = setOf(
            "com.google.android.packageinstaller",
            "com.android.packageinstaller",
            "com.miui.packageinstaller"
        )

        private val APP_PROTECTION_TOKENS = setOf(
            BuildConfig.APPLICATION_ID.lowercase(Locale.ROOT),
            "proflow",
            "neuroflow"
        )

        private val APP_MANAGEMENT_KEYWORDS = setOf(
            "app info",
            "app details",
            "manage app",
            "uninstall",
            "remove app",
            "delete app"
        )

        private val DEVICE_ADMIN_KEYWORDS = setOf(
            "device admin",
            "device administrator",
            "device admin apps",
            "admin app",
            "deviceadminadd",
            "add device admin"
        )
    }

    private data class ProtectedSurfaceDecision(
        val shouldBlock: Boolean,
        val tamperReason: String?
    )

    // When the unlock timer expires, reset debounce and immediately check current app
    private val unlockExpiredReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == UnlockTimerService.ACTION_UNLOCK_EXPIRED) {
                Log.d(TAG, "Unlock expired — resetting debounce and immediately checking current app")
                lastBlockedPackage = null
                lastBlockTime = 0
                val currentApp = rootInActiveWindow?.packageName?.toString()
                    ?: getForegroundAppFromUsageStats()
                    ?: lastSeenForegroundPackage
                if (currentApp != null) {
                    checkAndBlockApp(
                        currentApp,
                        className = rootInActiveWindow?.className?.toString(),
                        eventSnapshot = getLiveWindowSnapshot()
                    )
                }
            }
        }
    }

    private val packageTamperReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val action = intent.action ?: return
            val packageName = intent.data?.schemeSpecificPart ?: return

            heartbeatScope.launch {
                val prefs = cachedPrefs.takeIf { it.isActive } ?: hyperFocusDataStore.current()
                if (!prefs.isActive) return@launch

                if (packageName == BuildConfig.APPLICATION_ID) {
                    Log.w(TAG, "Tamper: own package event detected ($action).")
                    hyperFocusManager.reportTamper("App package event: $action")
                }

                if (FocusSurfaceModel.isGated(
                        packageName, prefs, systemExempt.packages(), BuildConfig.APPLICATION_ID,
                        System.currentTimeMillis()
                    )) {
                    Log.w(TAG, "Tamper: event detected for a gated package ($action) for $packageName")
                    hyperFocusManager.reportTamper("Gated app package event: $action for $packageName")
                }
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            event.eventType != AccessibilityEvent.TYPE_WINDOWS_CHANGED) return

        // Prefer rootInActiveWindow package — more reliable than event.packageName
        // event.packageName can be system UI or launcher on some ROMs
        val pkg = rootInActiveWindow?.packageName?.toString()
            ?: event.packageName?.toString()
            ?: return

        lastSeenForegroundPackage = pkg

        val className = event.className?.toString()
        val eventSnapshot = buildEventSnapshot(event, className)
        checkAndBlockApp(pkg, className, eventSnapshot)
        maybeNotifyDistractionGuard(pkg)
    }

    private fun maybeNotifyDistractionGuard(pkg: String) {
        if (pkg == BuildConfig.APPLICATION_ID) return
        if (cachedPrefs.isActive) return
        if (!cachedDistractionGuardEnabled) return
        if (pkg !in cachedDistractingPackages) return
        val now = System.currentTimeMillis()
        if (pkg == lastDistractionCheckPkg && (now - lastDistractionCheckAtMillis) < 30_000L) return
        lastDistractionCheckPkg = pkg
        lastDistractionCheckAtMillis = now
        runCatching {
            com.neuroflow.app.worker.DistractionGuardWorker.runImmediateCheck(
                context = applicationContext,
                foregroundPkgHint = pkg
            )
        }
    }

    override fun onInterrupt() {
        Log.d(TAG, "AppBlockingService interrupted")
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        Log.d(TAG, "AppBlockingService connected")

        runCatching {
            DeviceOwnerKioskManager.enableHybridProtection(this)
        }.onFailure { error ->
            Log.w(TAG, "Failed to re-arm kiosk/keepalive protections from accessibility service", error)
        }

        serviceInfo?.let { info ->
            info.flags = info.flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
        }

        registerReceiverCompat(
            unlockExpiredReceiver,
            IntentFilter(UnlockTimerService.ACTION_UNLOCK_EXPIRED)
        )

        registerReceiverCompat(
            packageTamperReceiver,
            IntentFilter().apply {
                addDataScheme("package")
                addAction(Intent.ACTION_PACKAGE_REMOVED)
                addAction(Intent.ACTION_PACKAGE_CHANGED)
                addAction(Intent.ACTION_PACKAGE_REPLACED)
                addAction(Intent.ACTION_PACKAGE_RESTARTED)
            }
        )

        // Cache preferences in memory to avoid reading/deserializing DataStore on every check
        heartbeatScope.launch {
            hyperFocusDataStore.flow.collect { prefs ->
                cachedPrefs = prefs
            }
        }
        heartbeatScope.launch {
            userPreferencesDataStore.preferencesFlow.collect { userPrefs ->
                cachedDistractionGuardEnabled = userPrefs.distractionGuardEnabled
                cachedDistractingPackages = userPrefs.distractingPackages.ifEmpty {
                    com.neuroflow.app.domain.service.BehavioralSupportService.DEFAULT_DISTRACTING_PACKAGES
                }
            }
        }

        // Heartbeat
        heartbeatScope.launch {
            while (true) {
                hyperFocusManager.updateHeartbeat()  // now suspend, safe to call here
                delay(HEARTBEAT_INTERVAL_MS)
            }
        }

        // Polling backup — quiet fallback for edge cases
        // Uses rootInActiveWindow as primary (no permission needed), UsageStats as secondary
        heartbeatScope.launch {
            while (true) {
                delay(POLLING_INTERVAL_MS)
                val prefs = cachedPrefs.takeIf { it.isActive } ?: hyperFocusDataStore.current()
                if (prefs.isActive) {
                    val now = System.currentTimeMillis()
                    // UnlockTimerService normally expires a spent pass; this is the backstop for when
                    // it dies. Guarded on prefs so a poll with nothing to expire writes nothing.
                    val singlePassExpired = prefs.activePassPackage != null && !RewardEngine.isPassActive(prefs, now)
                    val breakPassExpired = prefs.activeBreakPassExpiresAtMillis != null &&
                        !com.neuroflow.app.feature.hyperfocus.domain.UltradianTimeRewardEngine.isBreakPassActive(prefs, now)
                    if (singlePassExpired || breakPassExpired) {
                        hyperFocusManager.expirePassIfDue(now)
                    }
                    val currentApp = rootInActiveWindow?.packageName?.toString()
                        ?: getForegroundAppFromUsageStats()
                        ?: lastSeenForegroundPackage
                    if (currentApp != null) {
                        checkAndBlockApp(
                            currentApp,
                            className = rootInActiveWindow?.className?.toString(),
                            eventSnapshot = getLiveWindowSnapshot()
                        )
                    }
                }
            }
        }
    }

    private fun checkAndBlockApp(pkg: String, className: String?, eventSnapshot: String?) {
        if (pkg == BuildConfig.APPLICATION_ID) return

        heartbeatScope.launch {
            val prefs = cachedPrefs.takeIf { it.isActive } ?: hyperFocusDataStore.current()
            if (!prefs.isActive) return@launch

            val now = System.currentTimeMillis()
            val elapsedRealtime = runCatching { android.os.SystemClock.elapsedRealtime() }.getOrNull()
            if (prefs.sessionMode == HyperFocusSessionMode.TIME_BASED) {
                if (com.neuroflow.app.feature.hyperfocus.domain.UltradianTimeRewardEngine.isSessionExpired(
                        prefs = prefs,
                        nowWallMillis = now,
                        nowElapsedRealtimeMillis = elapsedRealtime
                    )
                ) {
                    hyperFocusManager.deactivate()
                    return@launch
                }
            }

            val exempt = systemExempt.packages()
            val protectedSurfaceDecision = evaluateProtectedSurface(
                packageName = pkg,
                className = className,
                eventSnapshot = eventSnapshot,
                strictLockEnabled = prefs.strictLockEnabled
            )
            val isTamperSensitive = protectedSurfaceDecision?.shouldBlock == true
            val isGatedApp = FocusSurfaceModel.isGated(pkg, prefs, exempt, BuildConfig.APPLICATION_ID, now)
            // E1: leaving the granted app ends the pass, and the budget clock keeps running. Computed
            // before either early return, so a gated arrival ends it on the way to being bounced.
            if (RewardEngine.endsPassOnForeground(pkg, prefs, exempt, now)) {
                hyperFocusManager.clearActivePass()
            }
            if (!isGatedApp && !isTamperSensitive) return@launch

            if (isTamperSensitive && !isGatedApp) {
                hyperFocusManager.reportTamper(
                    protectedSurfaceDecision?.tamperReason ?: "Protected settings opened: $pkg"
                )
            }

            if (pkg == lastBlockedPackage && (now - lastBlockTime) < BLOCK_DEBOUNCE_MS) return@launch

            lastBlockedPackage = pkg
            lastBlockTime = now
            Log.d(TAG, "Blocking app: $pkg")

            val launchIntent = Intent(this@AppBlockingService, HyperFocusActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(HyperFocusActivity.EXTRA_BLOCKED_PACKAGE, pkg)
            }

            val launched = runCatching {
                startActivity(launchIntent)
            }.onFailure { error ->
                Log.w(TAG, "Failed to launch blocking overlay for $pkg", error)
            }.isSuccess

            if (!launched) {
                if (DeviceOwnerKioskManager.isStrictKioskEnforcementEnabled(this@AppBlockingService)) {
                    DeviceOwnerKioskManager.bringHyperFocusHomeToFront(this@AppBlockingService)
                }
                // Android 12+ can deny background launches; force HOME so user exits blocked app.
                runCatching {
                    performGlobalAction(GLOBAL_ACTION_HOME)
                }.onFailure { error ->
                    Log.w(TAG, "Fallback HOME action failed after overlay launch denial", error)
                }
            }
        }
    }

    private fun evaluateProtectedSurface(
        packageName: String,
        className: String?,
        eventSnapshot: String?,
        strictLockEnabled: Boolean
    ): ProtectedSurfaceDecision? {
        val snapshot = ((eventSnapshot ?: "") + " " + getWindowTextSnapshot())
        val decision = com.neuroflow.app.feature.hyperfocus.domain.HyperFocusStrictLockPolicy.evaluateProtectedSurface(
            packageName = packageName,
            className = className,
            windowSnapshot = snapshot,
            strictLockEnabled = strictLockEnabled,
            isDeviceAdminActive = DeviceOwnerKioskManager.isAdminActive(this),
            appProtectionTokens = APP_PROTECTION_TOKENS
        ) ?: return null
        return ProtectedSurfaceDecision(
            shouldBlock = decision.shouldBlock,
            tamperReason = decision.tamperReason
        )
    }

    private fun buildEventSnapshot(event: AccessibilityEvent, className: String?): String {
        val textPart = event.text?.joinToString(" ") { it?.toString().orEmpty() }.orEmpty()
        val contentDescription = event.contentDescription?.toString().orEmpty()
        return "$className $textPart $contentDescription"
    }

    private fun getWindowTextSnapshot(maxNodes: Int = 120): String {
        val root = rootInActiveWindow ?: return ""
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        val builder = StringBuilder()
        queue.add(root)

        var visited = 0
        while (queue.isNotEmpty() && visited < maxNodes) {
            val node = queue.removeFirst()
            visited += 1

            node.text?.toString()?.takeIf { it.isNotBlank() }?.let {
                builder.append(it).append(' ')
            }
            node.contentDescription?.toString()?.takeIf { it.isNotBlank() }?.let {
                builder.append(it).append(' ')
            }
            node.viewIdResourceName?.takeIf { it.isNotBlank() }?.let {
                builder.append(it).append(' ')
            }

            for (index in 0 until node.childCount) {
                node.getChild(index)?.let { queue.addLast(it) }
            }
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                @Suppress("DEPRECATION")
                node.recycle()
            }
        }
        return builder.toString()
    }

    private fun getLiveWindowSnapshot(): String {
        return getWindowTextSnapshot()
    }

    private fun registerReceiverCompat(receiver: BroadcastReceiver, filter: IntentFilter) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(receiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            ContextCompat.registerReceiver(
                this,
                receiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
        }
    }

    private fun getForegroundAppFromUsageStats(): String? {
        return com.neuroflow.app.data.usage.UsageTimelineAnalyzer.resolveCurrentForegroundPackage(this)
    }

    override fun onDestroy() {
        super.onDestroy()
        Log.d(TAG, "AppBlockingService destroyed")
        runCatching { unregisterReceiver(unlockExpiredReceiver) }
        runCatching { unregisterReceiver(packageTamperReceiver) }
        heartbeatScope.cancel()
    }
}
