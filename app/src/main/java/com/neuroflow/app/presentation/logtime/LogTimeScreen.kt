package com.neuroflow.app.presentation.logtime

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.neuroflow.app.domain.timeusage.TimeBucket
import com.neuroflow.app.domain.timeusage.formatDurationBrief
import com.neuroflow.app.presentation.common.LogTimeBlockPrefill
import com.neuroflow.app.presentation.common.LogTimeBlockSheet
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Full-featured manual time logging screen supporting all 4 active time buckets,
 * any past date, task-linked sessions (active + completed), and editing recent blocks.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LogTimeScreen(
    onNavigateBack: () -> Unit,
    viewModel: LogTimeViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var activePrefill by remember { mutableStateOf<LogTimeBlockPrefill?>(null) }
    val zoneId = remember { ZoneId.systemDefault() }
    val timeFmt = remember { DateTimeFormatter.ofPattern("MMM d · h:mm a", Locale.getDefault()) }

    LaunchedEffect(uiState.feedbackMessage) {
        val msg = uiState.feedbackMessage
        if (!msg.isNullOrBlank()) {
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            viewModel.clearFeedback()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Log Time") },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    TextButton(
                        onClick = { activePrefill = LogTimeBlockPrefill() },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("log_time_new_block_btn")
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Log Block", fontWeight = FontWeight.Bold)
                    }
                }
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Text(
                    text = "QUICK LOG BY CATEGORY",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.8.sp
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(
                        TimeBucket.DEEP_FOCUS to "Focus",
                        TimeBucket.LIFE_ROUTINE to "Life",
                        TimeBucket.SLEEP_RECOVERY to "Sleep",
                        TimeBucket.WASTED_LEAK to "Leak"
                    ).forEach { (bucket, label) ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable {
                                    activePrefill = LogTimeBlockPrefill(bucket = bucket)
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 12.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "+ $label",
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }

            if (uiState.allActiveTasks.isNotEmpty()) {
                item {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "ACTIVE TASKS",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.8.sp
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                items(uiState.allActiveTasks, key = { "task_${it.id}" }) { task ->
                    ListItem(
                        headlineContent = {
                            Text(
                                task.title,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        supportingContent = {
                            val est = task.estimatedDurationMinutes
                            val tracked = task.totalTimeTrackedMinutes.toInt()
                            Text(
                                buildString {
                                    if (tracked > 0) append("${formatDurationBrief(tracked)} logged")
                                    if (est > 0) {
                                        if (isNotEmpty()) append(" · ")
                                        append("Est. ${est}m")
                                    }
                                    if (isEmpty()) append("Tap to log time")
                                }
                            )
                        },
                        trailingContent = {
                            TextButton(
                                onClick = {
                                    activePrefill = LogTimeBlockPrefill(
                                        bucket = TimeBucket.DEEP_FOCUS,
                                        subtype = "TASK_FOCUS",
                                        label = task.title,
                                        taskId = task.id,
                                        durationMinutes = task.estimatedDurationMinutes.takeIf { it > 0 } ?: 30
                                    )
                                }
                            ) {
                                Text("Log")
                            }
                        },
                        modifier = Modifier.clickable {
                            activePrefill = LogTimeBlockPrefill(
                                bucket = TimeBucket.DEEP_FOCUS,
                                subtype = "TASK_FOCUS",
                                label = task.title,
                                taskId = task.id,
                                durationMinutes = task.estimatedDurationMinutes.takeIf { it > 0 } ?: 30
                            )
                        }
                    )
                    HorizontalDivider()
                }
            }

            if (uiState.recentActivityLogs.isNotEmpty()) {
                item {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "RECENT LOGGED BLOCKS (TAP TO EDIT)",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.8.sp
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                items(uiState.recentActivityLogs.take(12), key = { "log_${it.id}" }) { log ->
                    val startLabel = Instant.ofEpochMilli(log.startedAt).atZone(zoneId).format(timeFmt)
                    ListItem(
                        headlineContent = {
                            Text(log.label, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        },
                        supportingContent = {
                            Text("${TimeBucket.fromCode(log.bucket).displayName} · $startLabel")
                        },
                        trailingContent = {
                            Text(
                                text = formatDurationBrief(log.durationMinutes),
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        },
                        modifier = Modifier.clickable {
                            activePrefill = LogTimeBlockPrefill(
                                epochDay = Instant.ofEpochMilli(log.endedAt).atZone(zoneId).toLocalDate().toEpochDay(),
                                startMillis = log.startedAt,
                                endMillis = log.endedAt,
                                durationMinutes = log.durationMinutes,
                                bucket = TimeBucket.fromCode(log.bucket),
                                subtype = log.subtype,
                                label = log.label,
                                packageName = log.packageName,
                                notes = log.notes,
                                source = log.source,
                                sourceRefId = log.sourceRefId,
                                editLogId = log.id,
                                defaultOverrideAutoSnapshot = log.overrideAutoSnapshot
                            )
                        }
                    )
                    HorizontalDivider()
                }
            }

            if (uiState.allActiveTasks.isEmpty() && uiState.recentActivityLogs.isEmpty()) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 40.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = "Log focus, routine, sleep, or off-track time for any day.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Button(onClick = { activePrefill = LogTimeBlockPrefill() }) {
                            Text("Log Time Block")
                        }
                    }
                }
            }
        }
    }

    activePrefill?.let { prefill ->
        LogTimeBlockSheet(
            prefill = prefill,
            tasks = uiState.allTasks,
            distractingPackages = uiState.distractingPackages,
            appCategoryRules = uiState.appCategoryRules,
            appUsageSnapshots = uiState.appUsageSnapshots,
            recentLogs = uiState.recentActivityLogs,
            onSave = { req ->
                viewModel.saveTimeBlock(req)
                activePrefill = null
            },
            onDelete = { editLogId, editSessionId ->
                viewModel.deleteTimeBlock(editLogId, editSessionId)
                activePrefill = null
            },
            onDismiss = { activePrefill = null }
        )
    }
}
