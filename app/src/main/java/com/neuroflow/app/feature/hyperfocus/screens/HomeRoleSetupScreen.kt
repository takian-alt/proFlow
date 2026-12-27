package com.neuroflow.app.feature.hyperfocus.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Circle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.neuroflow.app.feature.hyperfocus.util.HomeRoleUtil
import com.neuroflow.app.presentation.v2.theme.NeuroFlowThemeV2Colors
import kotlinx.coroutines.delay

/**
 * Shown instead of the activation controls while the Home button still opens another launcher.
 * Uses Android's `RoleManager.ROLE_HOME` prompt on Android 10-16+ with a safe fallback to
 * system Default Home settings so OEM launchers never trap the user.
 */
@Composable
fun HomeRoleSetupScreen(
    onGranted: () -> Unit,
    onSkip: () -> Unit = onGranted
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var holdsRole by remember { mutableStateOf(HomeRoleUtil.holdsHomeRole(context)) }
    var promptStatusMessage by remember { mutableStateOf<String?>(null) }

    val homeRoleLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        val grantedNow = HomeRoleUtil.holdsHomeRole(context)
        holdsRole = grantedNow
        if (grantedNow) {
            promptStatusMessage = null
            onGranted()
        } else {
            promptStatusMessage = "If the dialog didn't switch it, open Default Home Settings below."
        }
    }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val grantedNow = HomeRoleUtil.holdsHomeRole(context)
                holdsRole = grantedNow
                if (grantedNow) onGranted()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(Unit) {
        while (true) {
            holdsRole = HomeRoleUtil.holdsHomeRole(context)
            if (holdsRole) {
                onGranted()
                break
            }
            delay(1000)
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = NeuroFlowThemeV2Colors.Obsidian
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 32.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(
                    imageVector = if (holdsRole) Icons.Default.Check else Icons.Default.Circle,
                    contentDescription = null,
                    tint = if (holdsRole) NeuroFlowThemeV2Colors.BioMint else NeuroFlowThemeV2Colors.TextSecondary,
                    modifier = Modifier.size(20.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "Home app",
                        color = NeuroFlowThemeV2Colors.TextPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        "Decides what the Home button opens",
                        color = NeuroFlowThemeV2Colors.TextSecondary,
                        fontSize = 12.sp
                    )
                }
            }

            Spacer(modifier = Modifier.height(24.dp))

            Text(
                text = "Set NeuroFlow as your home app",
                color = NeuroFlowThemeV2Colors.TextPrimary,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold
            )

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = "The calm focus home appears when you press Home during active sessions. " +
                    "On Android 16+, confirm via the system role prompt or Default Apps → Home app.",
                color = NeuroFlowThemeV2Colors.TextSecondary,
                fontSize = 14.sp
            )

            Spacer(modifier = Modifier.height(32.dp))

            Button(
                onClick = {
                    val intent = HomeRoleUtil.createHomeRoleIntent(context)
                    val launched = runCatching { homeRoleLauncher.launch(intent) }.isSuccess
                    if (!launched) {
                        val openedSettings = HomeRoleUtil.openHomeSettingsSafely(context)
                        if (!openedSettings) {
                            promptStatusMessage = "Could not open Home settings automatically. Go to Settings → Apps → Default apps → Home app."
                        }
                    }
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = NeuroFlowThemeV2Colors.ElectricIndigo,
                    contentColor = NeuroFlowThemeV2Colors.OnPrimary
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("choose_home_app_btn")
            ) {
                Text("Choose my home app →")
            }

            Spacer(modifier = Modifier.height(8.dp))

            TextButton(
                onClick = {
                    val opened = HomeRoleUtil.openHomeSettingsSafely(context)
                    if (!opened) {
                        promptStatusMessage = "Open Settings → Apps → Default apps → Home app manually."
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("open_default_home_settings_btn")
            ) {
                Text(
                    "Open system Default Home settings",
                    color = NeuroFlowThemeV2Colors.TextSecondary,
                    fontSize = 13.sp
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = when {
                    holdsRole -> "✓ NeuroFlow is your home app!"
                    promptStatusMessage != null -> promptStatusMessage!!
                    else -> "Waiting for you to choose NeuroFlow..."
                },
                color = if (holdsRole) NeuroFlowThemeV2Colors.BioMint else NeuroFlowThemeV2Colors.TextSecondary,
                fontSize = 13.sp,
                fontWeight = if (holdsRole) FontWeight.Bold else FontWeight.Normal
            )

            Spacer(modifier = Modifier.height(12.dp))

            TextButton(
                onClick = onSkip,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("skip_home_role_btn")
            ) {
                Text(
                    "Continue without changing home app",
                    color = NeuroFlowThemeV2Colors.ElectricIndigo,
                    fontSize = 14.sp
                )
            }
        }
    }
}
