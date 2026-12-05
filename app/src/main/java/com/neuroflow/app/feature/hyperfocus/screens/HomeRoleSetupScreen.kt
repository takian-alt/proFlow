package com.neuroflow.app.feature.hyperfocus.screens

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.neuroflow.app.feature.hyperfocus.util.HomeRoleUtil
import com.neuroflow.app.presentation.v2.theme.NeuroFlowThemeV2Colors
import kotlinx.coroutines.delay

/**
 * Shown instead of the activation controls while the Home button still opens another launcher.
 * Without this the black home can be started and never seen, and the session can only be escaped
 * by pressing Home and living with whatever the real launcher shows.
 */
@Composable
fun HomeRoleSetupScreen(
    onGranted: () -> Unit,
    onSkip: () -> Unit = onGranted
) {
    val context = LocalContext.current

    var holdsRole by remember { mutableStateOf(HomeRoleUtil.holdsHomeRole(context)) }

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
                text = "The black home appears when you press Home. You can set NeuroFlow as " +
                    "your home app, or continue with background app blocking.",
                color = NeuroFlowThemeV2Colors.TextSecondary,
                fontSize = 14.sp
            )

            Spacer(modifier = Modifier.height(32.dp))

            Button(
                onClick = {
                    context.startActivity(
                        Intent(Settings.ACTION_HOME_SETTINGS)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = NeuroFlowThemeV2Colors.ElectricIndigo,
                    contentColor = NeuroFlowThemeV2Colors.OnPrimary
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Choose my home app →")
            }

            Spacer(modifier = Modifier.height(12.dp))

            Text(
                text = if (holdsRole) "✓ NeuroFlow is your home app!"
                else "Waiting for you to choose NeuroFlow...",
                color = if (holdsRole) NeuroFlowThemeV2Colors.BioMint else NeuroFlowThemeV2Colors.TextSecondary,
                fontSize = 13.sp,
                fontWeight = if (holdsRole) FontWeight.Bold else FontWeight.Normal
            )

            Spacer(modifier = Modifier.height(16.dp))

            TextButton(
                onClick = onSkip,
                modifier = Modifier.fillMaxWidth()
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
