package com.neuroflow.app.feature.hyperfocus.home

import android.app.ActivityOptions
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.neuroflow.app.data.local.UserPreferencesDataStore
import com.neuroflow.app.domain.model.AppColorScheme
import com.neuroflow.app.feature.hyperfocus.HyperFocusActivity
import com.neuroflow.app.kiosk.DeviceOwnerKioskManager
import com.neuroflow.app.presentation.v2.theme.NeuroFlowThemeV2
import dagger.hilt.android.AndroidEntryPoint
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import kotlinx.coroutines.flow.distinctUntilChanged

@AndroidEntryPoint
class HyperFocusHomeActivity : ComponentActivity() {

    @Inject lateinit var preferencesDataStore: UserPreferencesDataStore

    // A field, not a call inside onResume: hiltViewModel() needs the activity's
    // LocalViewModelStoreOwner and has none when invoked from a lifecycle callback body.
    private val viewModel: HyperFocusHomeViewModel by viewModels()
    private val handoffGuard = AtomicBoolean(false)
    private val showEndConfirmation = mutableStateOf(false)
    private val homePressSignal = mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)
        viewModel.resolveHandoff()
        setContent {
            val preferencesFlow = remember(preferencesDataStore) {
                preferencesDataStore.preferencesFlow.distinctUntilChanged { old, new ->
                    old.theme == new.theme &&
                        old.amoledDarkEnabled == new.amoledDarkEnabled &&
                        old.colorScheme == new.colorScheme
                }
            }
            val preferences by preferencesFlow.collectAsStateWithLifecycle(initialValue = null)
            val colorScheme = preferences?.colorScheme ?: AppColorScheme.NORDIC_INK

            val state by viewModel.state.collectAsStateWithLifecycle()
            val target by viewModel.handoffTarget.collectAsStateWithLifecycle()
            val resolved by viewModel.handoffResolved.collectAsStateWithLifecycle()
            val hiddenApps by viewModel.hiddenApps.collectAsStateWithLifecycle()
            val emergencyAvailable by viewModel.emergencyAvailable.collectAsStateWithLifecycle()
            val badgeCounts by viewModel.badgeCounts.collectAsStateWithLifecycle()
            val endTask by viewModel.endGateTask.collectAsStateWithLifecycle()
            val isStrictLockActive by viewModel.isStrictLockActive.collectAsStateWithLifecycle()
            val endDialogVisible by showEndConfirmation
            val scrollSignal by homePressSignal

            BackHandler(enabled = endDialogVisible) {
                showEndConfirmation.value = false
            }
            BackHandler(enabled = !endDialogVisible && state is HomeSurfaceState.Active) {
                // Keep the user in the locked launcher surface
            }

            // Only hand off once DataStore has actually emitted HandOff (never while Loading).
            LaunchedEffect(state, target) {
                if (state is HomeSurfaceState.HandOff && target != null) {
                    handOffIfAllowed()
                }
            }

            NeuroFlowThemeV2(darkTheme = true, amoledDark = true, colorScheme = colorScheme) {
                if (endDialogVisible && !isStrictLockActive) {
                    EndSessionGateScreen(
                        task = endTask,
                        onSubmit = { answers, reason, mismatches, elapsed ->
                            val ended = viewModel.submitEndAttempt(answers, reason, mismatches, elapsed)
                            if (ended) {
                                showEndConfirmation.value = false
                                finishWithoutAnimation()
                            }
                            ended
                        },
                        onCancel = { showEndConfirmation.value = false }
                    )
                } else {
                    HyperFocusHomeScreen(
                        state = state,
                        canHandOff = target != null,
                        handoffResolved = resolved,
                        hiddenApps = hiddenApps,
                        emergencyAvailable = emergencyAvailable,
                        onOpenEssential = viewModel::open,
                        onOpenNeuroFlow = { viewModel.openNeuroFlow() },
                        onOpenTask = { taskId -> viewModel.openNeuroFlow(taskId) },
                        onOpenGate = { openHyperFocus(HyperFocusActivity.DESTINATION_GATE) },
                        onEmergencyOpen = viewModel::emergencyOpen,
                        onDeactivate = { if (!isStrictLockActive) showEndConfirmation.value = true },
                        onOpenAllowlistEditor = { openHyperFocus(HyperFocusActivity.DESTINATION_SETUP) },
                        onOpenHomeAppSettings = viewModel::openHomeAppSettings,
                        badgeCounts = badgeCounts,
                        isStrictLockActive = isStrictLockActive,
                        homePressSignal = scrollSignal
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handoffGuard.set(false)
        didRetryFreshHandoff = false
        showEndConfirmation.value = false
        homePressSignal.intValue += 1
        if (viewModel.state.value is HomeSurfaceState.HandOff && viewModel.handoffTarget.value != null) {
            handOffIfAllowed()
        }
    }

    override fun onResume() {
        super.onResume()
        DeviceOwnerKioskManager.syncLockTaskMode(this)
        handoffGuard.set(false)
        didRetryFreshHandoff = false
        viewModel.resolveHandoff()
        viewModel.refresh()
        if (viewModel.state.value is HomeSurfaceState.HandOff && viewModel.handoffTarget.value != null) {
            handOffIfAllowed()
        }
    }

    override fun onPause() {
        super.onPause()
        handoffGuard.set(false)
    }

    private fun openHyperFocus(startDestination: String) {
        startActivity(
            Intent(this, HyperFocusActivity::class.java)
                .putExtra(HyperFocusActivity.EXTRA_START_DESTINATION, startDestination)
        )
    }

    private fun handOffIfAllowed() {
        val target = viewModel.handoffTarget.value ?: return
        if (target.packageName == packageName) {
            viewModel.markHandoffFailed()
            return
        }
        if (!handoffGuard.compareAndSet(false, true)) return
        runCatching {
            // setComponent is load-bearing: a bare HOME intent re-resolves through the
            // persistent-preferred rule, which pins HOME at *this* package, and the hand-off would
            // deliver the intent straight back here and loop.
            val intent = Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_HOME)
                .setComponent(target)
                .addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED or
                        Intent.FLAG_ACTIVITY_NO_ANIMATION
                )
            val noAnimOptions = ActivityOptions.makeCustomAnimation(this, 0, 0).toBundle()
            startActivity(intent, noAnimOptions)
            finishWithoutAnimation()
        }.onFailure {
            Log.w(TAG, "Hand-off to ${componentKey(target)} failed", it)
            if (!didRetryFreshHandoff) {
                didRetryFreshHandoff = true
                handoffGuard.set(false)
                viewModel.resolveHandoff(forceRefresh = true)
            } else {
                handoffGuard.set(false)
                viewModel.markHandoffFailed()
            }
        }
    }

    private var didRetryFreshHandoff: Boolean = false

    private fun finishWithoutAnimation() {
        finish()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }

    companion object {
        private const val TAG = "HyperFocusHome"
    }
}
