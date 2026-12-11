package com.neuroflow.app.presentation.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import com.neuroflow.app.data.local.entity.localStartOfDayToUtcDateMillis
import com.neuroflow.app.data.local.entity.utcDateMillisToLocalStartOfDay
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.neuroflow.app.data.local.entity.SleepLogEntity
import com.neuroflow.app.domain.model.FatigueZone
import com.neuroflow.app.domain.service.EnergyPhase
import com.neuroflow.app.presentation.v2.theme.NeuroFlowThemeV2Colors
import com.neuroflow.app.presentation.v2.theme.phaseAccentColor
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.compose.material3.rememberDatePickerState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SleepLogsScreen(
    onNavigateBack: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel()
) {
    val prefs by viewModel.preferences.collectAsStateWithLifecycle()
    val sleepLogs by viewModel.sleepLogs.collectAsStateWithLifecycle()
    val passiveSyncStatus by viewModel.passiveSyncStatus.collectAsStateWithLifecycle()
    val isPassiveSyncing by viewModel.isPassiveSyncing.collectAsStateWithLifecycle()
    val sleepLogInputError by viewModel.sleepLogInputError.collectAsStateWithLifecycle()

    var logDateMillis by rememberSaveable { mutableStateOf(com.neuroflow.app.data.local.entity.startOfLocalDay(System.currentTimeMillis())) }
    var showDatePicker by remember { mutableStateOf(false) }
    var logStartHour by remember { mutableStateOf(23) }
    var logStartMinute by remember { mutableStateOf(0) }
    var wakeHour by remember { mutableStateOf(7) }
    var wakeMinute by remember { mutableStateOf(0) }
    var seededFromSettings by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        viewModel.refreshSleepPressureNow()
    }

    LaunchedEffect(prefs.sleepHour, prefs.wakeUpHour) {
        if (!seededFromSettings) {
            logStartHour = prefs.sleepHour
            wakeHour = prefs.wakeUpHour
            seededFromSettings = true
        }
    }

    if (showDatePicker) {
        val datePickerState = rememberDatePickerState(
            initialSelectedDateMillis = localStartOfDayToUtcDateMillis(logDateMillis)
        )
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    logDateMillis = datePickerState.selectedDateMillis?.let {
                        utcDateMillisToLocalStartOfDay(it)
                    } ?: logDateMillis
                    showDatePicker = false
                    viewModel.clearSleepLogInputError()
                }) {
                    Text("OK")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) {
                    Text("Cancel")
                }
            }
        ) {
            DatePicker(state = datePickerState)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Sleep Logs") },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                    navigationIconContentColor = MaterialTheme.colorScheme.onSurface
                )
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val fatigueZone = FatigueZone.fromPressurePoints(prefs.sleepPressurePoints)
            val sleepSnapshot = remember(prefs.sleepPressurePoints) {
                com.neuroflow.app.domain.repository.SleepPressureRepository.Snapshot(
                    pressurePoints = prefs.sleepPressurePoints,
                    fatiguePercent = FatigueZone.fatiguePercent(prefs.sleepPressurePoints),
                    fatigueZone = fatigueZone,
                    refreshedAtMillis = System.currentTimeMillis()
                )
            }
            com.neuroflow.app.presentation.v2.settings.UpgradedSleepPressureOverviewCard(
                snapshot = sleepSnapshot,
                hasHealthConnectSync = viewModel.passiveSleepSyncRepository != null,
                onSyncHealthConnectClick = { viewModel.syncWearableSleep() }
            )

            val currentStatus = passiveSyncStatus
            if (currentStatus != null) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = currentStatus,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = { viewModel.clearPassiveSyncStatus() },
                            modifier = Modifier.size(24.dp)
                        ) {
                            Icon(Icons.Default.Delete, contentDescription = "Dismiss", modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            SleepLogsSection("Add Sleep Log") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Sleep date",
                        fontSize = 14.sp,
                        modifier = Modifier.weight(1f, fill = false),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    OutlinedButton(onClick = { showDatePicker = true }) {
                        Text(formatDateOnly(logDateMillis))
                    }
                }
                SleepNumberRow("Start hour", logStartHour, 0, 23, formatHour = true) {
                    logStartHour = it
                    viewModel.clearSleepLogInputError()
                }
                SleepNumberRow("Start minute", logStartMinute, 0, 59) {
                    logStartMinute = it
                    viewModel.clearSleepLogInputError()
                }
                SleepNumberRow("Wake hour", wakeHour, 0, 23, formatHour = true) {
                    wakeHour = it
                    viewModel.clearSleepLogInputError()
                }
                SleepNumberRow("Wake minute", wakeMinute, 0, 59) {
                    wakeMinute = it
                    viewModel.clearSleepLogInputError()
                }
                Spacer(modifier = Modifier.height(8.dp))

                val previewStartAt = sleepLogStartMillis(logDateMillis, logStartHour, logStartMinute)
                val previewEndAt = sleepLogEndMillis(previewStartAt, wakeHour, wakeMinute)
                val previewDurationMinutes = ((previewEndAt - previewStartAt) / 60_000L).toInt()
                Text(
                    "Calculated sleep: $previewDurationMinutes minutes",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    "Max allowed per log: 16 hours",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    "Start: ${formatDateTime(previewStartAt)}  |  Wake: ${formatDateTime(previewEndAt)}",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(4.dp))

                Button(
                    onClick = {
                        val startAt = sleepLogStartMillis(logDateMillis, logStartHour, logStartMinute)
                        val endAt = sleepLogEndMillis(startAt, wakeHour, wakeMinute)
                        viewModel.addSleepLog(startAt, endAt)
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Add Sleep Log")
                }

                sleepLogInputError?.let { errorMessage ->
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = errorMessage,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }

            SleepLogsSection("Saved Logs") {
                if (sleepLogs.isEmpty()) {
                    Text(
                        "No sleep logs yet.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    sleepLogs.take(30).forEach { log ->
                        SleepLogRow(
                            log = log,
                            onDelete = { viewModel.deleteSleepLog(log.id) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SleepLogsSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(title, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Spacer(modifier = Modifier.height(12.dp))
            content()
        }
    }
}

@Composable
private fun SleepNumberRow(
    label: String,
    value: Int,
    min: Int,
    max: Int,
    formatHour: Boolean = false,
    onValueChange: (Int) -> Unit
) {
    val displayValue = if (formatHour) hourLabel(value) else "$value"
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            label,
            fontSize = 14.sp,
            modifier = Modifier.weight(1f, fill = false),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.width(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { if (value > min) onValueChange(value - 1) }, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Filled.Remove, "Decrease", modifier = Modifier.size(18.dp))
            }
            Text(
                displayValue,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.width(52.dp),
                textAlign = TextAlign.Center,
                fontSize = 13.sp
            )
            IconButton(onClick = { if (value < max) onValueChange(value + 1) }, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Filled.Add, "Increase", modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun SleepLogRow(
    log: SleepLogEntity,
    onDelete: () -> Unit
) {
    val recovery = FatigueZone.recoveryForSleepMinutes(log.durationMinutes)
    val hrs = log.durationMinutes / 60
    val mins = log.durationMinutes % 60
    val durationLabel = when {
        hrs > 0 && mins > 0 -> "${hrs}h ${mins}m"
        hrs > 0 -> "${hrs}h"
        else -> "${mins}m"
    }
    val wakeTimeLabel = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(log.endAt))
    val sourceTag = when (log.source) {
        "AUTO_USAGE_ESTIMATE" -> " · Phone Estimated"
        "AUTO_DEFAULT" -> " · Estimated"
        "HEALTH_CONNECT" -> " · Health Connect"
        else -> ""
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f, fill = false)) {
            Text(
                text = "${formatDateTime(log.startAt)} → $wakeTimeLabel ($durationLabel)",
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "Recovery: $recovery pts$sourceTag",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        IconButton(onClick = onDelete) {
            Icon(Icons.Filled.Delete, contentDescription = "Delete sleep log")
        }
    }
}

private fun hourLabel(hour: Int) = when {
    hour == 0 -> "12 am"
    hour < 12 -> "$hour am"
    hour == 12 -> "12 pm"
    else -> "${hour - 12} pm"
}

private fun sleepLogStartMillis(dateMillis: Long, startHour: Int, startMinute: Int): Long {
    val selectedDate = Instant.ofEpochMilli(dateMillis)
        .atZone(ZoneId.systemDefault())
        .toLocalDate()

    return selectedDate
        .atTime(startHour.coerceIn(0, 23), startMinute.coerceIn(0, 59))
        .atZone(ZoneId.systemDefault())
        .toInstant()
        .toEpochMilli()
}

private fun sleepLogEndMillis(startAtMillis: Long, wakeHour: Int, wakeMinute: Int): Long {
    val zoneId = ZoneId.systemDefault()
    val start = Instant.ofEpochMilli(startAtMillis).atZone(zoneId)
    var wake = start.toLocalDate()
        .atTime(wakeHour.coerceIn(0, 23), wakeMinute.coerceIn(0, 59))
        .atZone(zoneId)

    if (!wake.toInstant().isAfter(start.toInstant())) {
        wake = wake.plusDays(1)
    }

    return wake.toInstant().toEpochMilli()
}

private fun formatDateTime(millis: Long): String {
    val sdf = SimpleDateFormat("MMM d, h:mm a", Locale.getDefault())
    return sdf.format(Date(millis))
}

private fun formatDateOnly(millis: Long): String {
    val date = Instant.ofEpochMilli(millis)
        .atZone(ZoneId.systemDefault())
        .toLocalDate()
    return date.format(DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.getDefault()))
}

private fun todayUtcDateMillis(): Long {
    return LocalDate.now(ZoneId.systemDefault())
        .atStartOfDay(ZoneOffset.UTC)
        .toInstant()
        .toEpochMilli()
}

@Composable
private fun fatigueZoneColor(zone: FatigueZone) = when (zone) {
    FatigueZone.RESTED -> NeuroFlowThemeV2Colors.BioMint
    FatigueZone.MODERATE -> NeuroFlowThemeV2Colors.SolarAmber
    FatigueZone.HIGH -> phaseAccentColor(EnergyPhase.CRASH)
    FatigueZone.CRITICAL -> NeuroFlowThemeV2Colors.RoseCoral
}
