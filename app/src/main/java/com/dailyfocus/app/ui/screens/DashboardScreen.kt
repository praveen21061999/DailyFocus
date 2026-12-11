package com.dailyfocus.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import com.dailyfocus.app.ui.navigateTab
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import com.dailyfocus.app.core.TimeUtil
import com.dailyfocus.app.data.db.*
import com.dailyfocus.app.data.repo.IntervalRow
import com.dailyfocus.app.data.settings.DashboardWidgets
import com.dailyfocus.app.domain.TimeAccounting
import com.dailyfocus.app.domain.TimeBreakdown
import com.dailyfocus.app.domain.TimerMath
import com.dailyfocus.app.ui.MainViewModel
import com.dailyfocus.app.ui.UiDialog
import com.dailyfocus.app.ui.components.*
import com.dailyfocus.app.ui.theme.DF
import com.dailyfocus.app.ui.theme.classColor
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import java.time.LocalDate
import java.time.format.DateTimeFormatter

fun categoryColor(c: ClassCategory, t: com.dailyfocus.app.ui.theme.DFTokens): Color = when (c) {
    ClassCategory.PRODUCTIVE -> t.productive
    ClassCategory.BREAK -> t.breakColor
    ClassCategory.GYM -> t.gym
    ClassCategory.ENTERTAINMENT -> t.entertainment
    ClassCategory.PERSONAL -> t.personal
    ClassCategory.ROUTINE -> t.routine
    ClassCategory.IDLE -> t.idle
    ClassCategory.OTHER -> t.excluded
}

fun categoryLabel(c: ClassCategory) = when (c) {
    ClassCategory.PRODUCTIVE -> "Productive"
    ClassCategory.BREAK -> "Breaks"
    ClassCategory.GYM -> "Physical"
    ClassCategory.ENTERTAINMENT -> "Entertainment"
    ClassCategory.PERSONAL -> "Personal"
    ClassCategory.ROUTINE -> "Daily routine"
    ClassCategory.IDLE -> "Idle"
    ClassCategory.OTHER -> "Other"
}

@OptIn(ExperimentalCoroutinesApi::class, ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(vm: MainViewModel, nav: NavHostController) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val cfg = settings ?: return
    val t = DF.tokens
    var date by rememberSaveable { mutableStateOf(vm.today()) }
    val now by vm.ticker.collectAsStateWithLifecycle(initialValue = vm.time.now())
    val day by remember(date) { vm.db.days().observeByDate(date) }.collectAsStateWithLifecycle(null)
    val intervals by remember(date) { vm.db.days().observeByDate(date).flatMapLatest { d -> if (d == null) flowOf(emptyList()) else vm.db.intervals().observeForDay(d.id) } }
        .collectAsStateWithLifecycle(emptyList())
    val tasks by remember(date) { vm.tasks.observeDate(date) }.collectAsStateWithLifecycle(emptyList())
    val classes by vm.classifications.collectAsStateWithLifecycle()
    val streaks by remember { vm.db.streaks().observeAll() }.collectAsStateWithLifecycle(emptyList())
    val timer by vm.timer.collectAsStateWithLifecycle()
    val clsMap = remember(classes) { classes.associateBy { it.id } }
    val breakdown = remember(intervals, now / 15_000, clsMap) { TimeAccounting.breakdown(intervals, clsMap, now) }
    val pomodoros by produceState(0, day, intervals.size) { value = vm.reports.pomodorosToday(day) }
    val week by produceState<com.dailyfocus.app.data.repo.RangeReport?>(null, date, now / 60_000) {
        val end = LocalDate.parse(date)
        value = vm.reports.range(end.minusDays(6), end)
    }
    var selectedSlice by remember { mutableStateOf<String?>(null) }
    var showRecords by remember { mutableStateOf<ClassCategory?>(null) }
    var showDatePicker by remember { mutableStateOf(false) }
    val isToday = date == vm.today()
    val use24 = cfg.schedule.use24h
    val wide = LocalConfiguration.current.screenWidthDp >= 600

    LaunchedEffect(date) { vm.ensureDate(date) }

    val eligible = tasks.filter { it.countsForStreak && clsMap[it.classificationId]?.category != ClassCategory.BREAK && it.status != TaskStatus.RESCHEDULED }
    val done = eligible.count { it.status == TaskStatus.COMPLETED }
    val goalPct = if (eligible.isEmpty()) 0f else done.toFloat() / eligible.size
    val daily = streaks.firstOrNull { it.streakKey == StreakType.DAILY_COMPLETION.name }

    LazyColumn(
        Modifier.fillMaxSize().animateContentSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(t.spacing),
    ) {
        // ------------------------------------------------ header
        item {
            val hour = TimeUtil.minuteOfDay(now, vm.time.zone()) / 60
            val greet = cfg.profile.greeting.ifBlank { when (hour) { in 5..11 -> "Good morning"; in 12..16 -> "Good afternoon"; else -> "Good evening" } }
            val name = cfg.profile.username.ifBlank { "there" }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(46.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary), contentAlignment = Alignment.Center) {
                    Text(name.take(1).uppercase(), color = MaterialTheme.colorScheme.onPrimary, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("Hello, ${name.replaceFirstChar { it.uppercase() }}!", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text("$greet · be productive today", style = MaterialTheme.typography.bodySmall, color = t.textSecondary)
                }
                val darkNow = DF.tokens.dark
                IconButton(onClick = {
                    vm.updateSettings { it.copy(appearance = it.appearance.copy(themeMode = if (darkNow) com.dailyfocus.app.data.settings.ThemeMode.LIGHT else com.dailyfocus.app.data.settings.ThemeMode.DARK)) }
                }) {
                    androidx.compose.animation.Crossfade(darkNow, label = "themeIcon") { d -> Icon(if (d) Icons.Filled.LightMode else Icons.Filled.DarkMode, if (d) "Switch to light mode" else "Switch to dark mode") }
                }
                IconButton(onClick = { nav.navigate("notifications") }) { Icon(Icons.Filled.Notifications, "Notification history") }
                IconButton(onClick = { nav.navigate("settings") }) { Icon(Icons.Filled.Settings, "Settings") }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { date = LocalDate.parse(date).minusDays(1).toString() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Previous day") }
                TextButton(onClick = { showDatePicker = true }, modifier = Modifier.weight(1f)) {
                    val ld = LocalDate.parse(date)
                    Text(
                        (if (isToday) "Today · " else "") + ld.format(DateTimeFormatter.ofPattern("EEE, d MMM")) + if (isToday) " · " + TimeUtil.formatClock(now, vm.time.zone(), use24) else "",
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
                IconButton(onClick = { date = LocalDate.parse(date).plusDays(1).toString() }) { Icon(Icons.AutoMirrored.Filled.ArrowForward, "Next day") }
            }
        }
        // ------------------------------------------------ day controls
        item { DayControls(vm, day, isToday) }
        // ------------------------------------------------ current task
        if (timer.mode != TimerMode.NONE && (isToday || day?.state == DayState.ACTIVE || day?.state == DayState.PAUSED)) {
            item { SectionHeader("Current task") }
            item { CurrentTaskCard(vm, nav, now) }
        }
        // ------------------------------------------------ daily goals hero
        item {
            SectionHeader("Daily goals")
            Box(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(t.corner)).background(Brush.linearGradient(listOf(t.heroStart, t.heroEnd)))
                    .clickable { nav.navigateTab("tasks") }.padding(18.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ProgressRing(goalPct, Color.White, Modifier.size(78.dp), track = Color.White.copy(alpha = 0.25f), stroke = 7.dp) {
                        Text("${(goalPct * 100).toInt()}%", color = Color.White, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                    }
                    Spacer(Modifier.width(16.dp))
                    Column {
                        Text(
                            when {
                                eligible.isEmpty() -> "Plan your day"
                                goalPct >= 1f -> "All goals done! 🎉"
                                goalPct >= 0.6f -> "Your daily goals are almost done!"
                                goalPct > 0f -> "Good start, keep going!"
                                else -> "Let's get started!"
                            },
                            color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                        )
                        Text(if (eligible.isEmpty()) "Add tasks to set today's goals" else "$done of ${eligible.size} completed", color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.bodySmall)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Focus ${TimeUtil.formatDuration(breakdown.of(ClassCategory.PRODUCTIVE), false)}" + (if (cfg.features.pomodoro) " · 🍅 $pomodoros" else "") +
                                if (cfg.features.streaks) " · 🔥 ${daily?.current ?: 0} days" else "",
                            color = Color.White, style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
            }
        }
        // ------------------------------------------------ quick links
        item {
            val links = buildList {
                if (cfg.features.habits) add(Triple("Habits", Icons.Filled.SelfImprovement, "habits"))
                add(Triple("Weekly review", Icons.Filled.Insights, "review"))
                if (cfg.features.achievements) add(Triple("Achievements", Icons.Filled.EmojiEvents, "achievements"))
                if (cfg.features.dayTemplates) add(Triple("Templates", Icons.Filled.ViewTimeline, "templates"))
                add(Triple("Streaks", Icons.Filled.LocalFireDepartment, "streaks"))
            }
            androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(links) { (label, icon, route) ->
                    AssistChip(onClick = { nav.navigate(route) }, label = { Text(label, maxLines = 1) }, leadingIcon = { Icon(icon, null, Modifier.size(18.dp)) })
                }
            }
        }
        if (cfg.features.habits && isToday) item { HabitsStrip(vm, nav) }
        // ------------------------------------------------ metric tiles
        item {
            SectionHeader("At a glance")
            val enabled = cfg.dashboard.widgets.filter { it.enabled }
            val remaining = tasks.filter { it.status in setOf(TaskStatus.PENDING, TaskStatus.PAUSED, TaskStatus.IN_PROGRESS, TaskStatus.ON_BREAK) }
                .sumOf { (it.durationMin * 60_000L - it.focusMs).coerceAtLeast(0) }
            fun v(id: String): String = when (id) {
                DashboardWidgets.PLANNED_START -> TimeUtil.formatMinuteOfDay(day?.plannedStartMin ?: cfg.schedule.dayStartMin, use24)
                DashboardWidgets.PLANNED_END -> TimeUtil.formatMinuteOfDay(day?.plannedEndMin ?: cfg.schedule.dayEndMin, use24)
                DashboardWidgets.ACTUAL_START -> day?.actualStartAt?.let { TimeUtil.formatClock(it, vm.time.zone(), use24) } ?: "—"
                DashboardWidgets.ELAPSED -> TimeUtil.formatDuration(breakdown.elapsedMs, false)
                DashboardWidgets.PRODUCTIVE -> TimeUtil.formatDuration(breakdown.of(ClassCategory.PRODUCTIVE), false)
                DashboardWidgets.BREAK -> TimeUtil.formatDuration(breakdown.of(ClassCategory.BREAK), false)
                DashboardWidgets.IDLE -> TimeUtil.formatDuration(breakdown.of(ClassCategory.IDLE), false)
                DashboardWidgets.GYM -> TimeUtil.formatDuration(breakdown.of(ClassCategory.GYM), false)
                DashboardWidgets.ENTERTAINMENT -> TimeUtil.formatDuration(breakdown.of(ClassCategory.ENTERTAINMENT), false)
                DashboardWidgets.PERSONAL -> TimeUtil.formatDuration(breakdown.of(ClassCategory.PERSONAL) + breakdown.of(ClassCategory.ROUTINE), false)
                DashboardWidgets.REMAINING -> TimeUtil.formatDuration(remaining, false)
                DashboardWidgets.COMPLETED -> tasks.count { it.status == TaskStatus.COMPLETED }.toString()
                DashboardWidgets.PENDING -> tasks.count { it.status in setOf(TaskStatus.PENDING, TaskStatus.PAUSED, TaskStatus.IN_PROGRESS, TaskStatus.ON_BREAK) }.toString()
                DashboardWidgets.MISSED -> tasks.count { it.status == TaskStatus.MISSED }.toString()
                DashboardWidgets.POMODOROS -> pomodoros.toString()
                DashboardWidgets.STREAK -> "${daily?.current ?: 0} days"
                DashboardWidgets.LONGEST_STREAK -> "${daily?.longest ?: 0} days"
                else -> ""
            }
            fun style(id: String): Pair<androidx.compose.ui.graphics.vector.ImageVector, Color> = when (id) {
                DashboardWidgets.PLANNED_START -> Icons.Filled.WbSunny to t.routine
                DashboardWidgets.PLANNED_END -> Icons.Filled.Bedtime to t.entertainment
                DashboardWidgets.ACTUAL_START -> Icons.Filled.PlayCircle to t.go
                DashboardWidgets.ELAPSED -> Icons.Filled.Schedule to t.personal
                DashboardWidgets.PRODUCTIVE -> Icons.Filled.Bolt to t.productive
                DashboardWidgets.BREAK -> Icons.Filled.Coffee to t.breakColor
                DashboardWidgets.IDLE -> Icons.Filled.HourglassEmpty to t.idle
                DashboardWidgets.GYM -> Icons.Filled.FitnessCenter to t.gym
                DashboardWidgets.ENTERTAINMENT -> Icons.Filled.Movie to t.entertainment
                DashboardWidgets.PERSONAL -> Icons.Filled.SelfImprovement to t.personal
                DashboardWidgets.REMAINING -> Icons.Filled.Timelapse to t.productive
                DashboardWidgets.COMPLETED -> Icons.Filled.CheckCircle to t.go
                DashboardWidgets.PENDING -> Icons.Filled.PendingActions to t.warning
                DashboardWidgets.MISSED -> Icons.Filled.Cancel to t.stop
                DashboardWidgets.POMODOROS -> Icons.Filled.Timer to t.stop
                DashboardWidgets.STREAK -> Icons.Filled.LocalFireDepartment to t.routine
                DashboardWidgets.LONGEST_STREAK -> Icons.Filled.EmojiEvents to t.breakColor
                else -> Icons.Filled.Circle to t.personal
            }
            val visible = enabled.filter { cfg.features.streaks || (it.id != DashboardWidgets.STREAK && it.id != DashboardWidgets.LONGEST_STREAK) }
                .filter { cfg.features.gymMode || it.id != DashboardWidgets.GYM }
                .filter { cfg.features.pomodoro || it.id != DashboardWidgets.POMODOROS }
            val groups = listOf(
                "Your day" to listOf(DashboardWidgets.PLANNED_START, DashboardWidgets.PLANNED_END, DashboardWidgets.ACTUAL_START, DashboardWidgets.ELAPSED, DashboardWidgets.REMAINING),
                "Time spent" to listOf(DashboardWidgets.PRODUCTIVE, DashboardWidgets.BREAK, DashboardWidgets.IDLE, DashboardWidgets.GYM, DashboardWidgets.ENTERTAINMENT, DashboardWidgets.PERSONAL),
                "Progress" to listOf(DashboardWidgets.COMPLETED, DashboardWidgets.PENDING, DashboardWidgets.MISSED, DashboardWidgets.POMODOROS, DashboardWidgets.STREAK, DashboardWidgets.LONGEST_STREAK),
            )
            val shortLabels = mapOf(
                DashboardWidgets.PLANNED_START to "Planned start", DashboardWidgets.PLANNED_END to "Planned end",
                DashboardWidgets.ACTUAL_START to "Started at", DashboardWidgets.REMAINING to "Left to do",
                DashboardWidgets.STREAK to "Streak", DashboardWidgets.LONGEST_STREAK to "Best streak",
                DashboardWidgets.ENTERTAINMENT to "Fun", DashboardWidgets.POMODOROS to "Pomodoros",
            )
            val visibleIds = visible.map { it.id }.toSet()
            val cols = if (wide) 6 else 3
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                groups.forEach { (title, ids) ->
                    val shown = ids.filter { it in visibleIds }
                    if (shown.isNotEmpty()) DFCard {
                        Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(10.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            shown.chunked(cols).forEach { row ->
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    row.forEach { id ->
                                        val (icon, color) = style(id)
                                        CompactStat(shortLabels[id] ?: DashboardWidgets.labels[id] ?: id, v(id), icon, color, Modifier.weight(1f))
                                    }
                                    repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
                                }
                            }
                        }
                    }
                }
            }
        }
        // ------------------------------------------------ pie chart
        if (cfg.dashboard.showChart) item {
            DFCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Where your time went", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    Text("%.0f%% productive".format(breakdown.percentOf(ClassCategory.PRODUCTIVE)), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                }
                Spacer(Modifier.height(8.dp))
                val slices = listOf(ClassCategory.PRODUCTIVE, ClassCategory.BREAK, ClassCategory.GYM, ClassCategory.PERSONAL, ClassCategory.ROUTINE, ClassCategory.ENTERTAINMENT, ClassCategory.OTHER, ClassCategory.IDLE)
                    .map { c -> DonutSlice(c.name, categoryLabel(c), breakdown.of(c), categoryColor(c, t)) }.filter { it.value > 0 }
                if (slices.isEmpty()) {
                    BigEmptyState(Icons.Filled.PieChart, "No time recorded yet", if (day == null) "Start your day to begin tracking." else "Start a task to fill this chart.")
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        PieChart(slices, Modifier.weight(0.45f), selectedSlice) { k ->
                            selectedSlice = k
                            if (k != null) showRecords = ClassCategory.valueOf(k)
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(0.55f)) { Legend(slices, breakdown.trackedMs) { showRecords = ClassCategory.valueOf(it) } }
                    }
                    if (breakdown.excludedMs > 0) Text("Paused day time (excluded): ${TimeUtil.formatDuration(breakdown.excludedMs, false)}", style = MaterialTheme.typography.bodySmall, color = t.textSecondary)
                    Text("Tap a slice to see its records. Idle = no task, break or workout running.", style = MaterialTheme.typography.bodySmall, color = t.textSecondary)
                }
            }
        }
        // ------------------------------------------------ line chart (7 days)
        if (cfg.dashboard.showChart) item {
            DFCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Focus this week", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    TextButton(onClick = { nav.navigateTab("reports") }) { Text("Statistics", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
                val w = week
                if (w == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                else {
                    val labels = w.perDay.map { it.first.dayOfWeek.getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.getDefault()) }
                    val hours = { c: ClassCategory -> w.perDay.map { it.second.of(c) / 3_600_000f } }
                    LineChart(
                        listOf(LineSeries("Focus", t.productive, hours(ClassCategory.PRODUCTIVE)), LineSeries("Breaks", t.breakColor, hours(ClassCategory.BREAK)), LineSeries("Idle", t.idle, hours(ClassCategory.IDLE))),
                        labels,
                        yFormatter = { v -> if (v < 1f && v > 0f) "${(v * 60).toInt()}m" else "%.1fh".format(v).replace(".0h", "h") },
                        initiallySelected = labels.lastIndex,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text("Average focus ${TimeUtil.formatDuration(w.avgDailyFocusMs, false)} · longest ${TimeUtil.formatDuration(w.longestFocusMs, false)} · ${w.pomodoros} pomodoros", style = MaterialTheme.typography.bodySmall, color = t.textSecondary)
                }
            }
        }
        // ------------------------------------------------ today's tasks
        val upcoming = tasks.filter { it.status == TaskStatus.PENDING || it.status == TaskStatus.PAUSED }
            .sortedWith(compareBy({ it.plannedStartMin ?: Int.MAX_VALUE }, { it.sortOrder }))
        item { SectionHeader("${if (isToday) "Today's" else "Day's"} tasks (${upcoming.size})", "View all") { nav.navigateTab("tasks") } }
        if (upcoming.isEmpty()) item {
            BigEmptyState(Icons.Filled.EventAvailable, if (tasks.isEmpty()) "No task for today" else "All caught up", if (tasks.isEmpty()) "Tap the + button to create a new task." else "Every task for this day is handled.")
        }
        items(upcoming, key = { it.id }) { task ->
            TaskRow(task, clsMap[task.classificationId], use24, onClick = { nav.navigate("taskdetail/${task.id}") },
                trailing = { if (date <= vm.today()) RoundAction(Icons.Filled.PlayArrow, "Start ${task.name}", t.go, { vm.startTask(task.id) }) })
        }
        item { Spacer(Modifier.height(24.dp)) }
    }

    if (showDatePicker) {
        val state = rememberDatePickerState(initialSelectedDateMillis = LocalDate.parse(date).toEpochDay() * 86_400_000L)
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = { TextButton(onClick = { state.selectedDateMillis?.let { date = LocalDate.ofEpochDay(it / 86_400_000L).toString() }; showDatePicker = false }) { Text("OK", maxLines = 1, overflow = TextOverflow.Ellipsis) } },
            dismissButton = { TextButton(onClick = { showDatePicker = false }) { Text("Cancel", maxLines = 1, overflow = TextOverflow.Ellipsis) } },
        ) { DatePicker(state) }
    }
    showRecords?.let { cat -> day?.let { d -> RecordsSheet(vm, d, cat) { showRecords = null; selectedSlice = null } } }
}

@Composable
fun DayControls(vm: MainViewModel, day: DaySession?, isToday: Boolean) {
    val state = day?.state ?: DayState.NOT_STARTED
    val t = DF.tokens
    val (title, sub, color) = when (state) {
        DayState.NOT_STARTED -> Triple(if (isToday) "Ready to start your day?" else "No day record", if (isToday) "Tracking begins when you tap Start Day" else "", MaterialTheme.colorScheme.primary)
        DayState.ACTIVE -> Triple("Day in progress", day?.actualStartAt?.let { "Started ${TimeUtil.formatClock(it, vm.time.zone(), false)}" } ?: "", t.go)
        DayState.PAUSED -> Triple("Day paused", "Paused time is excluded from tracking", t.warning)
        DayState.ENDED -> Triple("Day ended", "Summary saved", t.textSecondary)
    }
    if (state == DayState.NOT_STARTED && !isToday) return
    DFCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(color))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                if (sub.isNotBlank()) Text(sub, style = MaterialTheme.typography.bodySmall, color = t.textSecondary)
            }
            when (state) {
                DayState.NOT_STARTED -> Button(onClick = { vm.startDay() }) { Text("Start Day", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                DayState.ACTIVE -> {
                    IconButton(onClick = { vm.pauseDay() }) { Icon(Icons.Filled.PauseCircle, "Pause day", tint = t.warning) }
                    FilledTonalButton(onClick = { vm.requestEndDay() }, contentPadding = PaddingValues(horizontal = 14.dp)) { Text("End Day", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
                DayState.PAUSED -> {
                    Button(onClick = { vm.resumeDay() }) { Text("Resume", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    TextButton(onClick = { vm.requestEndDay() }) { Text("End", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
                DayState.ENDED -> if (isToday) TextButton(onClick = { vm.reopenDay(day!!.date) }) { Text("Reopen", maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }
    }
}

@Composable
fun CurrentTaskCard(vm: MainViewModel, nav: NavHostController, now: Long) {
    val timer by vm.timer.collectAsStateWithLifecycle()
    val task by vm.activeTask.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val classes by vm.classifications.collectAsStateWithLifecycle()
    val use24 = settings?.schedule?.use24h ?: false
    val snap = TimerMath.snapshot(timer, now)
    val t = DF.tokens
    val cls = classes.firstOrNull { it.id == task?.classificationId }
    val isBreak = timer.mode == TimerMode.BREAK || TimerMath.isBreakPhase(timer.phase)
    val big = when {
        snap.phaseOvertimeMs > 0 -> "+" + TimeUtil.formatDuration(snap.phaseOvertimeMs)
        snap.phaseRemainingMs != null -> TimeUtil.formatDuration(snap.phaseRemainingMs)
        else -> TimeUtil.formatDuration(snap.phaseElapsedMs)
    }
    val fraction = if (timer.phasePlannedMs > 0) snap.phaseElapsedMs.toFloat() / timer.phasePlannedMs else 0f
    DFCard(onClick = { nav.navigateTab("focus") }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (timer.mode == TimerMode.BREAK) CategoryIcon(null, size = 44.dp, iconName = "coffee", colorOverride = t.breakColor)
            else CategoryIcon(cls, size = 44.dp, iconName = task?.icon, colorOverride = task?.colorHex?.let { com.dailyfocus.app.ui.theme.hex(it, classColor(cls)) })
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(if (timer.mode == TimerMode.BREAK) "On a break" else task?.name ?: "", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Text(phaseName(timer) + (if (timer.timerType == TimerType.POMODORO) " · ${timer.completedFocusCount + if (timer.phase == Phase.FOCUS) 1 else 0}" else ""), style = MaterialTheme.typography.bodySmall, color = t.textSecondary)
            }
            ProgressRing(fraction, if (snap.phaseOvertimeMs > 0) t.warning else if (isBreak) t.breakColor else MaterialTheme.colorScheme.primary, Modifier.size(64.dp), stroke = 5.dp) {
                RoundAction(
                    if (timer.paused) Icons.Filled.PlayArrow else Icons.Filled.Pause, if (timer.paused) "Resume" else "Pause",
                    if (timer.paused) t.go else t.stop, { if (timer.paused) vm.resume() else vm.pause() }, size = 40.dp,
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(big, style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold, color = if (snap.phaseOvertimeMs > 0) t.warning else MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.width(8.dp))
            Text(if (timer.paused) "paused" else if (snap.phaseOvertimeMs > 0) "overtime" else if (snap.phaseRemainingMs != null) "left" else "elapsed", color = t.textSecondary, modifier = Modifier.padding(bottom = 6.dp))
        }
        val planned = task?.let { tk -> tk.plannedStartMin?.let { "${TimeUtil.formatMinuteOfDay(it, use24)}–${TimeUtil.formatMinuteOfDay(tk.plannedEndMin ?: (it + tk.durationMin), use24)}" } } ?: "Unscheduled"
        val taskOvertime = ((task?.focusMs ?: 0) + snap.taskElapsedMs - timer.taskPlannedMs).coerceAtLeast(0)
        Text(
            "Planned $planned · started ${if (timer.taskStartedAt > 0) TimeUtil.formatClock(timer.taskStartedAt, vm.time.zone(), use24) else "—"} · elapsed ${TimeUtil.formatDuration(snap.taskElapsedMs, false)}" +
                (if (timer.taskPlannedMs > 0 && timer.mode != TimerMode.BREAK) " · ${TimeUtil.formatDuration((timer.taskPlannedMs - (task?.focusMs ?: 0) - snap.taskElapsedMs).coerceAtLeast(0), false)} remaining" else "") +
                (if (taskOvertime > 0 && timer.mode != TimerMode.BREAK) " · overtime ${TimeUtil.formatDuration(taskOvertime, false)}" else ""),
            style = MaterialTheme.typography.bodySmall, color = t.textSecondary,
        )
        Spacer(Modifier.height(12.dp))
        TimerControlsRow(vm, compact = true)
    }
}

fun phaseName(s: ActiveTimerState): String = when (s.phase) {
    Phase.FOCUS -> "Focus"
    Phase.SHORT_BREAK -> "Short break"
    Phase.LONG_BREAK -> "Long break"
    Phase.BREAK -> "Break"
    Phase.WORKOUT -> "Workout"
    Phase.WORKOUT_REST -> "Rest"
    Phase.RUNNING -> when (s.timerType) { TimerType.STOPWATCH -> "Stopwatch"; else -> "Countdown" }
} + if (s.paused) " (paused)" else ""

@Composable
fun TaskRow(task: TaskEntity, cls: ActivityClassification?, use24: Boolean, onClick: () -> Unit, leading: @Composable () -> Unit = {}, trailing: @Composable () -> Unit = {}) {
    val t = DF.tokens
    val color = task.colorHex?.let { com.dailyfocus.app.ui.theme.hex(it, classColor(cls)) } ?: classColor(cls)
    val finished = task.status in setOf(TaskStatus.COMPLETED, TaskStatus.SKIPPED, TaskStatus.MISSED, TaskStatus.RESCHEDULED)
    Card(
        onClick = onClick, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = androidx.compose.foundation.BorderStroke(1.dp, t.border),
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            leading()
            CategoryIcon(cls, size = 42.dp, iconName = task.icon, colorOverride = color.copy(alpha = if (finished) 0.45f else 1f))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        task.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1,
                        textDecoration = if (task.status == TaskStatus.COMPLETED) androidx.compose.ui.text.style.TextDecoration.LineThrough else null,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (task.locked) Icon(Icons.Filled.Lock, "Locked", Modifier.size(14.dp).padding(start = 4.dp), tint = t.textSecondary)
                    if (task.recurrenceRuleId != null) Icon(Icons.Filled.Repeat, "Recurring", Modifier.size(14.dp).padding(start = 4.dp), tint = t.textSecondary)
                }
                val time = task.plannedStartMin?.let { "${TimeUtil.formatMinuteOfDay(it, use24)} – ${TimeUtil.formatMinuteOfDay(task.plannedEndMin ?: (it + task.durationMin), use24)}" }
                Text(
                    listOfNotNull(minutesLabel(task.durationMin).replace("m", " mins").replace("h ", "h "), cls?.name, time).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = t.textSecondary, maxLines = 1,
                )
                if (task.status != TaskStatus.PENDING) { Spacer(Modifier.height(4.dp)); StatusChip(task.status) }
            }
            trailing()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecordsSheet(vm: MainViewModel, day: DaySession, category: ClassCategory?, onDismiss: () -> Unit) {
    val rows by produceState<List<IntervalRow>>(emptyList(), day, category) { value = vm.reports.intervalsFor(day, category) }
    val settings by vm.settings.collectAsStateWithLifecycle()
    val use24 = settings?.schedule?.use24h ?: false
    var reclassify by remember { mutableStateOf<IntervalRow?>(null) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp)) {
            Text(category?.let { categoryLabel(it) } ?: "All records", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(8.dp))
            if (rows.isEmpty()) Text("No records.", color = DF.tokens.textSecondary)
            LazyColumn(Modifier.heightIn(max = 480.dp)) {
                items(rows, key = { it.interval.id }) { r ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(r.taskName ?: r.classification?.name ?: r.interval.kind.name.lowercase(), style = MaterialTheme.typography.bodyLarge)
                            Text(
                                TimeUtil.formatClock(r.interval.startAt, vm.time.zone(), use24) + " – " + (r.interval.endAt?.let { TimeUtil.formatClock(it, vm.time.zone(), use24) } ?: "now") +
                                    " · " + r.interval.kind.name.lowercase().replace('_', ' ') + if (r.interval.note.isNotBlank()) " · ${r.interval.note}" else "",
                                style = MaterialTheme.typography.bodySmall, color = DF.tokens.textSecondary,
                            )
                        }
                        Text(TimeUtil.formatDuration(r.durationMs, false))
                        if (r.interval.kind == IntervalKind.IDLE) TextButton(onClick = { reclassify = r }) { Text("Classify", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    }
                    HorizontalDivider()
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
    reclassify?.let { r -> ReclassifyDialog(vm, r) { reclassify = null } }
}

@Composable
fun ReclassifyDialog(vm: MainViewModel, row: IntervalRow, onDismiss: () -> Unit) {
    val classes by vm.classifications.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val use24 = settings?.schedule?.use24h ?: false
    val zone = vm.time.zone()
    val iv = row.interval
    val end = iv.endAt ?: vm.time.now()
    val date = TimeUtil.dateOf(iv.startAt, zone)
    var fromMin by remember { mutableIntStateOf(TimeUtil.minuteOfDay(iv.startAt, zone, date)) }
    var toMin by remember { mutableIntStateOf(TimeUtil.minuteOfDay(end, zone, date)) }
    var cls by remember { mutableStateOf(classes.firstOrNull { it.category == ClassCategory.PRODUCTIVE }?.id) }
    var note by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Classify idle time") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Choose what you were doing. Only this idle period can be changed, so records never overlap.", style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TimeField("From", fromMin, use24, { it?.let { m -> fromMin = m } }, Modifier.weight(1f))
                    TimeField("To", toMin, use24, { it?.let { m -> toMin = m } }, Modifier.weight(1f))
                }
                classes.filter { it.enabled && it.category != ClassCategory.IDLE }.forEach { c ->
                    Row(Modifier.fillMaxWidth().clickable { cls = c.id }, verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = cls == c.id, onClick = { cls = c.id }); Text(c.name)
                    }
                }
                OutlinedTextField(note, { note = it }, label = { Text("Note (optional)") }, singleLine = true)
            }
        },
        confirmButton = {
            TextButton(enabled = cls != null, onClick = {
                val from = TimeUtil.epochAt(date, fromMin, zone).coerceAtLeast(iv.startAt)
                val to = TimeUtil.epochAt(date, toMin, zone).let { if (toMin == TimeUtil.minuteOfDay(end, zone, date)) end else it }.coerceAtMost(end)
                vm.run { vm.engine.reclassifyIdle(iv.id, from, to, cls!!, note) }
                onDismiss()
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", maxLines = 1, overflow = TextOverflow.Ellipsis) } },
    )
}

