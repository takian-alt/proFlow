package com.neuroflow.app.feature.hyperfocus.home

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.neuroflow.app.MainActivity
import com.neuroflow.app.data.local.entity.TaskEntity
import com.neuroflow.app.data.repository.TaskRepository
import com.neuroflow.app.domain.model.HyperFocusSessionMode
import com.neuroflow.app.feature.hyperfocus.data.AppCatalogRepository
import com.neuroflow.app.feature.hyperfocus.data.GateGrantSource
import com.neuroflow.app.feature.hyperfocus.data.GateRequestLogger
import com.neuroflow.app.feature.hyperfocus.data.HyperFocusDataStore
import com.neuroflow.app.feature.hyperfocus.domain.HyperFocusManager
import com.neuroflow.app.feature.hyperfocus.domain.HyperFocusStrictLockPolicy
import com.neuroflow.app.feature.hyperfocus.domain.RewardEngine
import com.neuroflow.app.feature.hyperfocus.gate.GateTaskEngine
import com.neuroflow.app.feature.hyperfocus.surface.FocusSurfaceModel
import com.neuroflow.app.feature.hyperfocus.surface.SystemExempt
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class HyperFocusHomeViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val hyperFocusDataStore: HyperFocusDataStore,
    private val hyperFocusManager: HyperFocusManager,
    private val appCatalogRepository: AppCatalogRepository,
    private val systemExempt: SystemExempt,
    private val gateRequestLogger: GateRequestLogger,
    private val realHomeResolver: RealHomeResolver,
    private val badgeManager: com.neuroflow.app.data.badge.NotificationBadgeManager? = null,
    private val taskRepository: TaskRepository? = null
) : ViewModel() {

    val badgeCounts: StateFlow<Map<String, Int>> = badgeManager?.badgeCounts ?: MutableStateFlow(emptyMap())

    private val initialCachedEntries = runCatching { appCatalogRepository.cachedLaunchableApps() }
        .getOrDefault(emptyList())
    private val labels = MutableStateFlow<Map<String, String>>(
        initialCachedEntries.associate { it.packageName to it.label }
    )
    private val entries = MutableStateFlow<List<AppCatalogRepository.AppEntry>>(initialCachedEntries)

    /** One engine, so the stimulus the screen shows is the one the answer is checked against. */
    private val endGateEngine = GateTaskEngine()
    val endGateTask = MutableStateFlow(endGateEngine.newTask())
    private var storedHome: String? = null
    private val _handoffTarget = MutableStateFlow<ComponentName?>(null)
    val handoffTarget: StateFlow<ComponentName?> = _handoffTarget.asStateFlow()

    /** False until a resolution has actually run, so the surface never claims there is no launcher. */
    private val _handoffResolved = MutableStateFlow(false)
    val handoffResolved: StateFlow<Boolean> = _handoffResolved.asStateFlow()

    /**
     * Ticks once per second ONLY while an active countdown is visible (Time-Based session or live
     * unlock/break pass), preventing unnecessary grid recompositions when idle or in Task-Based mode.
     */
    private val countdownTickFlow = hyperFocusDataStore.flow
        .map { prefs ->
            prefs.isActive && (
                prefs.sessionMode == HyperFocusSessionMode.TIME_BASED ||
                    RewardEngine.isPassActive(prefs, System.currentTimeMillis())
                )
        }
        .distinctUntilChanged()
        .flatMapLatest { needsTick ->
            if (!needsTick) {
                flowOf(System.currentTimeMillis())
            } else {
                flow {
                    while (true) {
                        emit(System.currentTimeMillis())
                        delay(1_000L)
                    }
                }
            }
        }

    private val allTasksFlow = taskRepository?.observeAll() ?: flowOf(emptyList<TaskEntity>())

    val state: StateFlow<HomeSurfaceState> =
        combine(hyperFocusDataStore.flow, countdownTickFlow, labels, allTasksFlow) { prefs, now, known, allTasks ->
            val elapsed = runCatching { SystemClock.elapsedRealtime() }.getOrNull()
            val progress = projectLockedTasks(prefs, allTasks)
            homeSurfaceStateOf(
                prefs = prefs,
                labels = known,
                // STATIC, not packages(): the grid must hide never-gated machinery, but the dialers
                // are in packages() and must stay visible tiles (spec 6.2 + 6.4).
                systemExempt = SystemExempt.STATIC,
                selfPackage = context.packageName,
                nowMillis = now,
                nowElapsedRealtimeMillis = elapsed,
                lockedTasks = progress.tasks,
                completedLockedCount = progress.completedCount,
                totalLockedTarget = progress.totalTarget
            )
        }
            .distinctUntilChanged()
            .stateIn(viewModelScope, SharingStarted.Eagerly, HomeSurfaceState.Loading)

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            val prefs = runCatching { hyperFocusDataStore.current() }.getOrNull() ?: return@launch
            if (!prefs.isActive) return@launch
            if (prefs.sessionMode == HyperFocusSessionMode.TASK_BASED) {
                runCatching { hyperFocusManager.onTaskCompleted() }
                val updatedPrefs = runCatching { hyperFocusDataStore.current() }.getOrNull()
                if (updatedPrefs != null && !updatedPrefs.isActive) return@launch
            }
            if (prefs.essentialPackages.isNotEmpty()) {
                val missing = prefs.essentialPackages.filterNot { it in labels.value }
                if (missing.isNotEmpty()) {
                    val fastLabels = runCatching { appCatalogRepository.labelsFor(missing) }.getOrDefault(emptyMap())
                    if (fastLabels.isNotEmpty()) {
                        labels.value = labels.value + fastLabels
                    }
                }
            }
            val all = runCatching { appCatalogRepository.launchableApps() }.getOrDefault(emptyList())
            if (all.isNotEmpty() || entries.value.isEmpty()) {
                entries.value = all
                val updatedLabels = all.associate { it.packageName to it.label }
                if (updatedLabels.isNotEmpty()) {
                    labels.value = labels.value + updatedLabels
                }
            }
        }
    }

    /** Hidden = launchable and not in the resolved allowlist: what the gate and the emergency spend. */
    val hiddenApps: StateFlow<List<AppCatalogRepository.AppEntry>> =
        combine(hyperFocusDataStore.flow, entries) { prefs, all ->
            if (!prefs.isActive) emptyList()
            else {
                val keep = FocusSurfaceModel.resolvedAllowlist(
                    prefs, systemExempt.packages(), context.packageName, System.currentTimeMillis()
                )
                all.filter { it.packageName !in keep }
            }
        }
            .distinctUntilChanged()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val emergencyAvailable: StateFlow<Boolean> = hyperFocusDataStore.flow
        .map { it.isActive && !it.emergencyUsed && it.sessionMode != HyperFocusSessionMode.TIME_BASED }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    /** Called from the activity's `onCreate`, `onNewIntent`, and `onResume`; runs off the main thread. */
    fun resolveHandoff(forceRefresh: Boolean = false) {
        viewModelScope.launch {
            val prefs = hyperFocusDataStore.current()
            val known = prefs.realHomeComponent
            storedHome = known
            val target = withContext(Dispatchers.IO) {
                if (forceRefresh) {
                    realHomeResolver.invalidateCache()
                }
                realHomeResolver.handoff(known, forceRefresh = forceRefresh)
            }
            _handoffTarget.value = target
            _handoffResolved.value = true
            if (target != null && (known == null || isSystemFallbackHomeKey(known))) {
                hyperFocusDataStore.update { it.copy(realHomeComponent = componentKey(target)) }
            }
        }
    }

    /** Clears a failing hand-off target so the user sees recovery controls instead of a frozen black screen. */
    fun markHandoffFailed() {
        realHomeResolver.invalidateCache()
        _handoffTarget.value = null
        _handoffResolved.value = true
        viewModelScope.launch {
            hyperFocusDataStore.update { it.copy(realHomeComponent = null) }
        }
    }

    fun open(packageName: String) {
        viewModelScope.launch { appCatalogRepository.launch(packageName) }
    }

    fun openNeuroFlow(taskId: String? = null) {
        runCatching {
            val intent = Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                if (!taskId.isNullOrBlank()) {
                    putExtra("taskId", taskId)
                }
            }
            context.startActivity(intent)
        }
    }

    /**
     * Ungated by F4, so it is reachable straight from the home — but it is still a grant, and the
     * gateway logs its emergency. A home that grants without writing the row would leave the audit
     * looking like the user never left the black screen.
     */
    fun emergencyOpen(packageName: String) {
        viewModelScope.launch {
            val before = hyperFocusDataStore.current()
            hyperFocusManager.triggerEmergencyBypass(packageName)
            if (!before.emergencyUsed) gateRequestLogger.logEmergencyGrant(packageName)
            appCatalogRepository.launch(packageName)
        }
    }

    val isStrictLockActive: StateFlow<Boolean> = hyperFocusDataStore.flow
        .map { it.isActive && it.strictLockEnabled }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /**
     * Ending a session is the largest exit available: it removes every block on the device at once.
     * Under Strict Lock manual early exit is blocked completely. In Standard mode it asks for the
     * gate challenge and a written reason before allowing deactivation.
     */
    fun submitEndAttempt(
        answer: List<String>,
        reason: String,
        mismatchCount: Int,
        elapsedMillis: Long
    ): Boolean {
        if (isStrictLockActive.value) return false
        val task = endGateTask.value
        val passed = endGateEngine.checkAnswer(task, answer) || endGateEngine.shouldAutoPass(mismatchCount)
        val willEnd = passed && endGateEngine.allowsSubmit(elapsedMillis, reason)
        if (willEnd) {
            viewModelScope.launch {
                val prefs = hyperFocusDataStore.current()
                if (!HyperFocusStrictLockPolicy.canManuallyDeactivate(prefs)) {
                    return@launch
                }
                gateRequestLogger.log(
                    packageName = "",
                    statedReason = reason.trim(),
                    taskType = task.type.name,
                    mismatchCount = mismatchCount,
                    elapsedMillis = elapsedMillis,
                    grantSource = GateGrantSource.ABANDONED
                )
                hyperFocusManager.requestManualDeactivate()
            }
        }
        return willEnd
    }

    fun openHomeAppSettings() {
        com.neuroflow.app.feature.hyperfocus.util.HomeRoleUtil.openHomeSettingsSafely(context)
    }
}
