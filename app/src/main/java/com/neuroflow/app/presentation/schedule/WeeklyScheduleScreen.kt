package com.neuroflow.app.presentation.schedule

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Today
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import com.neuroflow.app.data.local.entity.TaskEntity
import com.neuroflow.app.data.local.entity.timelineStartMinuteOfDay
import com.neuroflow.app.data.local.entity.startOfNextLocalDay
import com.neuroflow.app.domain.model.ProtectedTimeSlot
import com.neuroflow.app.domain.scheduler.TaskBlockPlan
import com.neuroflow.app.presentation.common.getQuadrantBgColor
import com.neuroflow.app.presentation.common.getQuadrantTextColor
import com.neuroflow.app.presentation.common.isProtectedSlotOnDay
import com.neuroflow.app.presentation.common.isSameCalendarDay
import com.neuroflow.app.presentation.common.isTaskOnDay
import com.neuroflow.app.presentation.v2.theme.NeuroFlowPaletteV2
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private val HOUR_HEIGHT = 64.dp
private val DAY_COLUMN_WIDTH = 110.dp
private val TIME_GUTTER_WIDTH = 52.dp

internal data class WeeklyTaskLayout(
    val task: TaskEntity,
    val startMinute: Int,
    val durationMins: Int,
    val laneIndex: Int,
    val totalLanes: Int
)

internal fun computeWeeklyTaskLayouts(tasks: List<TaskEntity>): List<WeeklyTaskLayout> {
    if (tasks.isEmpty()) return emptyList()
    val sorted = tasks.map { task ->
        val start = task.timelineStartMinuteOfDay()
        val duration = TaskBlockPlan.plannedMinutes(task).coerceIn(15, 360)
        task to (start to start + duration)
    }.sortedWith(compareBy({ it.second.first }, { it.second.second }))

    val clusters = mutableListOf<MutableList<Pair<TaskEntity, Pair<Int, Int>>>>()
    var currentCluster = mutableListOf<Pair<TaskEntity, Pair<Int, Int>>>()
    var clusterEnd = -1

    for (item in sorted) {
        val (start, end) = item.second
        if (currentCluster.isEmpty() || start < clusterEnd) {
            currentCluster.add(item)
            clusterEnd = maxOf(clusterEnd, end)
        } else {
            clusters.add(currentCluster)
            currentCluster = mutableListOf(item)
            clusterEnd = end
        }
    }
    if (currentCluster.isNotEmpty()) {
        clusters.add(currentCluster)
    }

    val result = mutableListOf<WeeklyTaskLayout>()
    for (cluster in clusters) {
        val lanes = mutableListOf<Int>()
        val taskLanes = mutableListOf<Pair<Pair<TaskEntity, Pair<Int, Int>>, Int>>()
        for (item in cluster) {
            val (start, end) = item.second
            var assigned = -1
            for (i in lanes.indices) {
                if (lanes[i] <= start) {
                    assigned = i
                    lanes[i] = end
                    break
                }
            }
            if (assigned == -1) {
                assigned = lanes.size
                lanes.add(end)
            }
            taskLanes.add(item to assigned)
        }
        val totalLanes = maxOf(1, lanes.size)
        for ((item, lane) in taskLanes) {
            result.add(
                WeeklyTaskLayout(
                    task = item.first,
                    startMinute = item.second.first,
                    durationMins = item.second.second - item.second.first,
                    laneIndex = lane,
                    totalLanes = totalLanes
                )
            )
        }
    }
    return result
}

private fun formatHourLabel(hour: Int): String {
    return when {
        hour == 0 -> "12 AM"
        hour < 12 -> "$hour AM"
        hour == 12 -> "12 PM"
        else -> "${hour - 12} PM"
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WeeklyScheduleScreen(
    onNavigateBack: () -> Unit,
    onNavigateToDay: (Long) -> Unit,
    onNavigateToFocus: (String) -> Unit,
    hideTopBar: Boolean = false,
    viewModel: WeeklyScheduleViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    var showProtectedSlotsSheet by remember { mutableStateOf(false) }
    var showIntentEditDialog by remember { mutableStateOf(false) }
    var intentInputText by remember { mutableStateOf("") }

    val verticalScrollState = rememberScrollState()
    val horizontalScrollState = rememberScrollState()

    var currentMinuteOfDay by remember {
        val cal = Calendar.getInstance()
        mutableIntStateOf(cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE))
    }
    val currentHour = currentMinuteOfDay / 60

    LaunchedEffect(Unit) {
        while (true) {
            val cal = Calendar.getInstance()
            currentMinuteOfDay = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
            kotlinx.coroutines.delay(30_000L)
        }
    }
    val todayMillis = com.neuroflow.app.data.local.entity.startOfLocalDay(System.currentTimeMillis())

    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    // Auto-scroll to current time and today on initial load and when week updates to current week
    var initialScrollDone by remember { mutableStateOf(false) }
    LaunchedEffect(uiState.weekDays) {
        if (uiState.weekDays.isNotEmpty()) {
            val todayIndex = uiState.weekDays.indexOfFirst { isSameCalendarDay(it, todayMillis) }
            if (todayIndex >= 0) {
                val targetHour = (currentHour - 1).coerceAtLeast(0)
                val targetY = with(density) { (targetHour * HOUR_HEIGHT.toPx()).toInt() }
                val targetCol = (todayIndex - 1).coerceAtLeast(0)
                val targetX = with(density) { (targetCol * DAY_COLUMN_WIDTH.toPx()).toInt() }
                if (!initialScrollDone) {
                    verticalScrollState.scrollTo(targetY)
                    horizontalScrollState.scrollTo(targetX)
                    initialScrollDone = true
                } else {
                    horizontalScrollState.animateScrollTo(targetX)
                    verticalScrollState.animateScrollTo(targetY)
                }
            }
        }
    }

    val weekStartFormat = SimpleDateFormat("MMM d", Locale.getDefault())
    val weekEndFormat = SimpleDateFormat("MMM d, yyyy", Locale.getDefault())
    val weekRangeText = if (uiState.weekDays.isNotEmpty()) {
        "${weekStartFormat.format(Date(uiState.weekDays.first()))} – ${weekEndFormat.format(Date(uiState.weekDays.last()))}"
    } else {
        "Weekly Schedule"
    }

    Scaffold(
        topBar = {
            if (!hideTopBar) {
                TopAppBar(
                    title = {
                        Text(
                            text = "Weekly Schedule",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = onNavigateBack) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Back"
                            )
                        }
                    },
                    actions = {
                        IconButton(
                            onClick = {
                                viewModel.goToCurrentWeek()
                                val todayIndex = uiState.weekDays.indexOfFirst { isSameCalendarDay(it, todayMillis) }
                                if (todayIndex >= 0) {
                                    val targetHour = (currentHour - 1).coerceAtLeast(0)
                                    val targetY = with(density) { (targetHour * HOUR_HEIGHT.toPx()).toInt() }
                                    val targetCol = (todayIndex - 1).coerceAtLeast(0)
                                    val targetX = with(density) { (targetCol * DAY_COLUMN_WIDTH.toPx()).toInt() }
                                    scope.launch {
                                        horizontalScrollState.animateScrollTo(targetX)
                                        verticalScrollState.animateScrollTo(targetY)
                                    }
                                }
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Today,
                                contentDescription = "This Week",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                        IconButton(onClick = { showProtectedSlotsSheet = true }) {
                            Icon(
                                imageVector = Icons.Filled.Lock,
                                contentDescription = "Protected Slots",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    )
                )
            }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            // Week switcher bar & Focus banner
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
                    // Navigation controls
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = { viewModel.previousWeek() },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(Icons.Filled.ChevronLeft, contentDescription = "Previous Week")
                        }

                        Text(
                            text = weekRangeText,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f, fill = false),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )

                        IconButton(
                            onClick = { viewModel.nextWeek() },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(Icons.Filled.ChevronRight, contentDescription = "Next Week")
                        }
                    }

                    // Weekly Focus / Intention
                    // In ISO-8601, Thursday (weekDays[4]) canonically defines the week number for Sunday-Saturday schedules (BUG-132)
                    val weekDays = uiState.weekDays
                    val anchorRef = weekDays.getOrNull(4) ?: weekDays.getOrNull(3) ?: uiState.currentReferenceMillis
                    val currentIsoWeek = com.neuroflow.app.domain.engine.FreshStartEngine.isoWeekNumber(anchorRef)
                    val currentIsoYear = com.neuroflow.app.domain.engine.FreshStartEngine.isoYear(anchorRef)
                    val isMatchingWeek = uiState.weeklyIntentIsoWeek == currentIsoWeek && uiState.weeklyIntentIsoYear == currentIsoYear
                    val displayIntent = if (isMatchingWeek && uiState.weeklyIntent.isNotBlank()) uiState.weeklyIntent else ""

                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                intentInputText = displayIntent
                                showIntentEditDialog = true
                            }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("🎯", fontSize = 13.sp)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = if (displayIntent.isNotBlank()) displayIntent else "Tap to set weekly focus / goal...",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = if (displayIntent.isNotBlank()) FontWeight.Medium else FontWeight.Normal,
                                    color = if (displayIntent.isNotBlank()) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Icon(
                                imageVector = Icons.Filled.Edit,
                                contentDescription = "Edit weekly goal",
                                modifier = Modifier.size(13.dp),
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }

            HorizontalDivider()

            // Timetable Header: Frozen vertically, scrolls horizontally in sync with grid
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface)
            ) {
                // Top-left corner spacer aligned with time gutter
                Box(
                    modifier = Modifier
                        .width(TIME_GUTTER_WIDTH)
                        .height(48.dp)
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.2f)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Time",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 10.sp
                    )
                }

                // 7 Day Headers: Sunday to Saturday
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(horizontalScrollState)
                ) {
                    val dayHeaderNameFormat = SimpleDateFormat("EEE", Locale.getDefault())
                    val dayHeaderNumFormat = SimpleDateFormat("d", Locale.getDefault())

                    uiState.weekDays.forEach { dayMillis ->
                        val isToday = isSameCalendarDay(dayMillis, todayMillis)
                        val dayDate = Date(dayMillis)

                        Surface(
                            modifier = Modifier
                                .width(DAY_COLUMN_WIDTH)
                                .height(48.dp)
                                .clickable { onNavigateToDay(dayMillis) },
                            color = if (isToday) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f) else MaterialTheme.colorScheme.surface,
                            border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        ) {
                            Column(
                                modifier = Modifier.fillMaxSize(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center
                            ) {
                                Text(
                                    text = dayHeaderNameFormat.format(dayDate).uppercase(),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = if (isToday) FontWeight.Bold else FontWeight.Medium,
                                    color = if (isToday) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 11.sp
                                )
                                Text(
                                    text = dayHeaderNumFormat.format(dayDate),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = if (isToday) FontWeight.ExtraBold else FontWeight.SemiBold,
                                    color = if (isToday) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                    fontSize = 13.sp
                                )
                            }
                        }
                    }
                }
            }

            HorizontalDivider()

            // All-Day / Untimed Tasks Strip (BUG-129 Fix)
            val hasUntimedTasks = uiState.weekDays.any { dayMillis ->
                val dayStart = dayMillis
                val dayEnd = startOfNextLocalDay(dayStart)
                uiState.activeTasks.any { isTaskOnDay(it, dayStart, dayEnd) && it.scheduledTime == null }
            }
            if (hasUntimedTasks) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f))
                ) {
                    Box(
                        modifier = Modifier
                            .width(TIME_GUTTER_WIDTH)
                            .padding(vertical = 4.dp, horizontal = 2.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "All day",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 9.sp,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                    }
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .horizontalScroll(horizontalScrollState)
                    ) {
                        uiState.weekDays.forEach { dayMillis ->
                            val dayStart = dayMillis
                            val dayEnd = startOfNextLocalDay(dayStart)
                            val untimedTasks = uiState.activeTasks.filter { isTaskOnDay(it, dayStart, dayEnd) && it.scheduledTime == null }
                            Box(
                                modifier = Modifier
                                    .width(DAY_COLUMN_WIDTH)
                                    .padding(horizontal = 2.dp, vertical = 2.dp)
                            ) {
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    untimedTasks.forEach { task ->
                                        val bgColor = getQuadrantBgColor(task.quadrant)
                                        val textColor = getQuadrantTextColor(task.quadrant)
                                        Surface(
                                            shape = RoundedCornerShape(4.dp),
                                            color = bgColor,
                                            border = BorderStroke(0.5.dp, textColor.copy(alpha = 0.5f)),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable { onNavigateToFocus(task.id) }
                                        ) {
                                            Text(
                                                text = task.title,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = textColor,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                fontSize = 9.sp,
                                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                HorizontalDivider()
            }

            // Timetable Body: Left time gutter + 7 day columns, scrolls vertically & horizontally
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(verticalScrollState)
            ) {
                // Left Time Axis: 24 Hours
                Column(
                    modifier = Modifier
                        .width(TIME_GUTTER_WIDTH)
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.15f))
                ) {
                    for (hour in 0 until 24) {
                        Box(
                            modifier = Modifier
                                .width(TIME_GUTTER_WIDTH)
                                .height(HOUR_HEIGHT)
                                .padding(end = 4.dp, top = 2.dp),
                            contentAlignment = Alignment.TopEnd
                        ) {
                            Text(
                                text = formatHourLabel(hour),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 9.sp
                            )
                        }
                    }
                }

                // 7 Day Grid Columns: Sunday to Saturday
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(horizontalScrollState)
                ) {
                    uiState.weekDays.forEach { dayMillis ->
                        val isToday = isSameCalendarDay(dayMillis, todayMillis)
                        val dayStart = dayMillis
                        val dayEnd = startOfNextLocalDay(dayStart)

                        // Filter tasks and protected slots for this day
                        val dayTasks = uiState.activeTasks.filter { isTaskOnDay(it, dayStart, dayEnd) }
                        val daySlots = uiState.protectedSlots.filter { isProtectedSlotOnDay(it, dayMillis) }

                        Box(
                            modifier = Modifier
                                .width(DAY_COLUMN_WIDTH)
                                .height(HOUR_HEIGHT * 24)
                                .clipToBounds()
                                .background(if (isToday) MaterialTheme.colorScheme.primary.copy(alpha = 0.02f) else Color.Transparent)
                        ) {
                            // Hour divider lines & clickable hour cells
                            Column(modifier = Modifier.fillMaxSize()) {
                                for (hour in 0 until 24) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(HOUR_HEIGHT)
                                            .clickable { onNavigateToDay(dayMillis) }
                                    ) {
                                        HorizontalDivider(
                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                                            thickness = 0.5.dp,
                                            modifier = Modifier.align(Alignment.TopCenter)
                                        )
                                    }
                                }
                            }

                            // Right vertical column border
                            Box(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .width(0.5.dp)
                                    .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                                    .align(Alignment.CenterEnd)
                            )

                            // Render Protected Time Slots
                            daySlots.forEach { slot ->
                                val slotOffsetY = (slot.startMinuteOfDay / 60f) * HOUR_HEIGHT.value
                                val maxAvailableSlotHeight = ((1440 - slot.startMinuteOfDay) / 60f * HOUR_HEIGHT.value).coerceAtLeast(24f)
                                val slotHeight = ((slot.durationMinutes / 60f) * HOUR_HEIGHT.value).coerceIn(24f, maxAvailableSlotHeight)
                                val categoryColor = resolvePtsCategoryColor(slot.category)

                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = categoryColor.copy(alpha = 0.85f),
                                    border = BorderStroke(1.dp, categoryColor),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 2.dp)
                                        .offset(y = slotOffsetY.dp)
                                        .height(slotHeight.dp)
                                        .clickable { showProtectedSlotsSheet = true }
                                ) {
                                    val slotTextColor = NeuroFlowPaletteV2.onAccentColorForTheme(categoryColor)
                                    val slotSubtextColor = slotTextColor.copy(alpha = 0.8f)
                                    Column(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .padding(horizontal = 4.dp, vertical = 2.dp)
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text(
                                                text = getPtsCategoryEmoji(slot.category),
                                                fontSize = 10.sp
                                            )
                                            Spacer(modifier = Modifier.width(3.dp))
                                            Text(
                                                text = slot.label,
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = slotTextColor,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                fontSize = 10.sp,
                                                modifier = Modifier.weight(1f, fill = false)
                                            )
                                        }
                                        if (slotHeight >= 36f) {
                                            val startH = slot.startMinuteOfDay / 60
                                            val startM = slot.startMinuteOfDay % 60
                                            val endM = (slot.startMinuteOfDay + slot.durationMinutes) % 60
                                            val endH = ((slot.startMinuteOfDay + slot.durationMinutes) / 60) % 24
                                            Text(
                                                text = String.format(Locale.getDefault(), "%02d:%02d-%02d:%02d", startH, startM, endH, endM),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = slotSubtextColor,
                                                fontSize = 8.5.sp,
                                                maxLines = 1
                                            )
                                        }
                                    }
                                }
                            }

                            // Render Scheduled Tasks (only timed tasks are placed on the hour grid)
                            val timedTasks = dayTasks.filter { it.scheduledTime != null }
                            val taskLayouts = remember(timedTasks) { computeWeeklyTaskLayouts(timedTasks) }
                            taskLayouts.forEach { layout ->
                                val task = layout.task
                                val startMinute = layout.startMinute
                                val durationMins = layout.durationMins
                                val taskOffsetY = (startMinute / 60f) * HOUR_HEIGHT.value
                                val maxAvailableHeight = ((1440 - startMinute) / 60f * HOUR_HEIGHT.value).coerceAtLeast(24f)
                                val taskHeight = ((durationMins / 60f) * HOUR_HEIGHT.value).coerceIn(24f, maxAvailableHeight)

                                val bgColor = getQuadrantBgColor(task.quadrant)
                                val textColor = getQuadrantTextColor(task.quadrant)

                                val laneWidth = DAY_COLUMN_WIDTH / layout.totalLanes
                                val laneOffsetX = laneWidth * layout.laneIndex

                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = bgColor,
                                    border = BorderStroke(0.8.dp, textColor.copy(alpha = 0.5f)),
                                    modifier = Modifier
                                        .width(laneWidth)
                                        .padding(horizontal = 1.dp)
                                        .offset(x = laneOffsetX, y = taskOffsetY.dp)
                                        .height(taskHeight.dp)
                                        .clickable { onNavigateToFocus(task.id) }
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .padding(horizontal = 4.dp, vertical = 2.dp)
                                    ) {
                                        Text(
                                            text = task.title,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = textColor,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            fontSize = 10.sp
                                        )
                                        if (taskHeight >= 36f) {
                                            val startH = startMinute / 60
                                            val startM = startMinute % 60
                                            val endTotal = startMinute + durationMins
                                            val endH = (endTotal / 60) % 24
                                            val endM = endTotal % 60
                                            Text(
                                                text = String.format(Locale.getDefault(), "%02d:%02d (%dm)", startH, startM, durationMins),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = textColor.copy(alpha = 0.75f),
                                                fontSize = 8.5.sp,
                                                maxLines = 1
                                            )
                                        }
                                    }
                                }
                            }

                            // Today current time indicator
                            if (isToday) {
                                val indicatorY = (currentMinuteOfDay / 60f) * HOUR_HEIGHT.value
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .offset(y = indicatorY.dp)
                                ) {
                                    // Red line across day
                                    HorizontalDivider(
                                        color = MaterialTheme.colorScheme.error,
                                        thickness = 2.dp,
                                        modifier = Modifier.align(Alignment.CenterStart)
                                    )
                                    // Dot at start
                                    Box(
                                        modifier = Modifier
                                            .size(7.dp)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.error)
                                            .align(Alignment.CenterStart)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Protected Slots Bottom Sheet
    if (showProtectedSlotsSheet) {
        ProtectedSlotBottomSheet(
            protectedSlots = uiState.protectedSlots,
            onDismiss = { showProtectedSlotsSheet = false },
            onSaveSlot = { slot -> viewModel.addProtectedSlot(slot) },
            onDeleteSlot = { slotId -> viewModel.removeProtectedSlot(slotId) },
            onToggleSlot = { slotId -> viewModel.toggleProtectedSlot(slotId) }
        )
    }

    // Weekly Intent Edit Dialog
    if (showIntentEditDialog) {
        AlertDialog(
            onDismissRequest = { showIntentEditDialog = false },
            title = { Text("Weekly Focus / Intention") },
            text = {
                Column {
                    Text(
                        "Set your core goal or priority for this week to keep planning aligned.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedTextField(
                        value = intentInputText,
                        onValueChange = { intentInputText = it },
                        placeholder = { Text("e.g. Finish feature launch, deep study") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.saveWeeklyIntent(intentInputText.trim())
                        showIntentEditDialog = false
                    }
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { showIntentEditDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}
