package com.dailyfocus.app.ui.screens

import androidx.compose.foundation.background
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
import androidx.compose.ui.graphics.Color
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
    var selectedSlice by remember { mutableStateOf<String?>(null) }
    var showRecords by remember { mutableStateOf<ClassCategory?>(null) }
    var showDatePicker by remember { mutableStateOf(false) }
    val isToday = date == vm.today()
    val use24 = cfg.schedule.use24h
    val wide = LocalConfiguration.current.screenWidthDp >= 600

    LaunchedEffect(date) { vm.tasks.ensureRecurring(LocalDate.parse(date)) }

    LazyColumn(
        Modifier.fillMaxSize().widthIn(max = 900.dp),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(t.spacing),
    ) {
        // ------------------------------------------------ header
        item {
            val hour = TimeUtil.minuteOfDay(now, vm.time.zone()) / 60
            val greet = cfg.profile.greeting.ifBlank { when (hour) { in 5..11 -> "Good morning"; in 12..16 -> "Good afternoon"; else -> "Good evening" } }
            val ld = LocalDate.parse(date)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(cfg.profile.appName, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    Text(if (cfg.profile.username.isBlank()) greet else "$greet, ${cfg.profile.username}", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                    Text(ld.format(DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy")) + " · " + TimeUtil.formatClock(now, vm.time.zone(), use24), style = MaterialTheme.typography.bodyMedium, color = t.textSecondary)
                }
                IconButton(onClick = { nav.navigate("settings") }) { Icon(Icons.Filled.Settings, "Settings") }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { date = LocalDate.parse(date).minusDays(1).toString() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Previous day") }
                TextButton(onClick = { showDatePicker = true }) { Text(if (isToday) "Today" else date) }
                IconButton(onClick = { date = LocalDate.parse(date).plusDays(1).toString() }) { Icon(Icons.AutoMirrored.Filled.ArrowForward, "Next day") }
                if (!isToday) TextButton(onClick = { date = vm.today() }) { Text("Back to today") }
            }
        }
        // ------------------------------------------------ day controls
        item { DayControls(vm, day, isToday) }
        // ------------------------------------------------ current task
        if (timer.mode != TimerMode.NONE && (isToday || day?.state == DayState.ACTIVE || day?.state == DayState.PAUSED)) {
            item { CurrentTaskCard(vm, nav, now) }
        }
        // ------------------------------------------------ summary widgets
        item {
            val enabled = cfg.dashboard.widgets.filter { it.enabled }
            val remaining = tasks.filter { it.status in setOf(TaskStatus.PENDING, TaskStatus.PAUSED, TaskStatus.IN_PROGRESS, TaskStatus.ON_BREAK) }
                .sumOf { (it.durationMin * 60_000L - it.focusMs).coerceAtLeast(0) }
            val daily = streaks.firstOrNull { it.streakKey == StreakType.DAILY_COMPLETION.name }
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
            fun accent(id: String): Color? = when (id) {
                DashboardWidgets.PRODUCTIVE -> t.productive; DashboardWidgets.BREAK -> t.breakColor; DashboardWidgets.IDLE -> t.idle
                DashboardWidgets.GYM -> t.gym; DashboardWidgets.ENTERTAINMENT -> t.entertainment; DashboardWidgets.PERSONAL -> t.personal
                else -> null
            }
            val visible = enabled.filter { cfg.features.streaks || (it.id != DashboardWidgets.STREAK && it.id != DashboardWidgets.LONGEST_STREAK) }
                .filter { cfg.features.gymMode || it.id != DashboardWidgets.GYM }
                .filter { cfg.features.pomodoro || it.id != DashboardWidgets.POMODOROS }
            val cols = if (wide) 4 else if (cfg.dashboard.compactStats) 3 else 2
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                visible.chunked(cols).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { w -> StatCard(DashboardWidgets.labels[w.id] ?: w.id, v(w.id), Modifier.weight(1f), accent(w.id)) }
                        repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
        // ------------------------------------------------ chart
        if (cfg.dashboard.showChart) item {
            DFCard {
                SectionTitle("Time utilization")
                val slices = listOf(ClassCategory.PRODUCTIVE, ClassCategory.BREAK, ClassCategory.GYM, ClassCategory.PERSONAL, ClassCategory.ROUTINE, ClassCategory.ENTERTAINMENT, ClassCategory.OTHER, ClassCategory.IDLE)
                    .map { c -> DonutSlice(c.name, categoryLabel(c), breakdown.of(c), categoryColor(c, t)) }.filter { it.value > 0 }
                if (slices.isEmpty()) {
                    Text(if (day == null) "Start your day to begin tracking time." else "No time recorded yet.", color = t.textSecondary)
                } else {
                    val pct = TimeAccounting.percent(breakdown.of(ClassCategory.PRODUCTIVE), breakdown.trackedMs)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        DonutChart(slices, "%.0f%%".format(pct), "productive", Modifier.weight(1f).padding(8.dp), selectedSlice) { k ->
                            selectedSlice = k
                            if (k != null) showRecords = ClassCategory.valueOf(k)
                        }
                        if (wide) Column(Modifier.weight(1f)) { Legend(slices, breakdown.trackedMs) { showRecords = ClassCategory.valueOf(it) } }
                    }
                    if (!wide) Legend(slices, breakdown.trackedMs) { showRecords = ClassCategory.valueOf(it) }
                    if (breakdown.excludedMs > 0) Text("Paused day time (excluded): ${TimeUtil.formatDuration(breakdown.excludedMs, false)}", style = MaterialTheme.typography.bodySmall, color = t.textSecondary)
                    Text("Idle = time with no task, break or workout running in the app.", style = MaterialTheme.typography.bodySmall, color = t.textSecondary)
                }
            }
        }
        // ------------------------------------------------ upcoming
        item { SectionTitle("Upcoming tasks", action = { TextButton(onClick = { nav.navigate("task/new?date=$date") }) { Text("Add") } }) }
        val upcoming = tasks.filter { it.status == TaskStatus.PENDING || it.status == TaskStatus.PAUSED }
            .sortedWith(compareBy({ it.plannedStartMin ?: Int.MAX_VALUE }, { it.sortOrder }))
        if (upcoming.isEmpty()) item { EmptyState("Nothing pending", if (tasks.isEmpty()) "No tasks for this day yet." else "All tasks are handled.") }
        items(upcoming, key = { it.id }) { task ->
            TaskRow(task, clsMap[task.classificationId], use24, onClick = { nav.navigate("taskdetail/${task.id}") },
                trailing = { if (isToday || date <= vm.today()) FilledTonalIconButton(onClick = { vm.startTask(task.id) }) { Icon(Icons.Filled.PlayArrow, "Start ${task.name}") } })
        }
        item { Spacer(Modifier.height(24.dp)) }
    }

    if (showDatePicker) {
        val state = rememberDatePickerState(initialSelectedDateMillis = LocalDate.parse(date).toEpochDay() * 86_400_000L)
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = { TextButton(onClick = { state.selectedDateMillis?.let { date = LocalDate.ofEpochDay(it / 86_400_000L).toString() }; showDatePicker = false }) { Text("OK") } },
            dismissButton = { TextButton(onClick = { showDatePicker = false }) { Text("Cancel") } },
        ) { DatePicker(state) }
    }
    showRecords?.let { cat -> day?.let { d -> RecordsSheet(vm, d, cat) { showRecords = null; selectedSlice = null } } }
}

@Composable
fun DayControls(vm: MainViewModel, day: DaySession?, isToday: Boolean) {
    val state = day?.state ?: DayState.NOT_STARTED
    DFCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                Text(
                    when (state) {
                        DayState.NOT_STARTED -> if (isToday) "Day not started" else "No day record"
                        DayState.ACTIVE -> "Day in progress"
                        DayState.PAUSED -> "Day paused"
                        DayState.ENDED -> "Day ended"
                    },
                    style = MaterialTheme.typography.titleMedium,
                )
                if (state == DayState.PAUSED) Text("Paused time is excluded from tracking.", style = MaterialTheme.typography.bodySmall, color = DF.tokens.textSecondary)
            }
            when (state) {
                DayState.NOT_STARTED -> if (isToday) Button(onClick = { vm.startDay() }) { Text("Start Day") }
                DayState.ACTIVE -> {
                    OutlinedButton(onClick = { vm.pauseDay() }) { Text("Pause") }
                    Button(onClick = { vm.requestEndDay() }) { Text("End Day") }
                }
                DayState.PAUSED -> {
                    Button(onClick = { vm.resumeDay() }) { Text("Resume") }
                    OutlinedButton(onClick = { vm.requestEndDay() }) { Text("End") }
                }
                DayState.ENDED -> if (isToday) OutlinedButton(onClick = { vm.reopenDay(day!!.date) }) { Text("Reopen") }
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
    DFCard(onClick = { nav.navigate("focus") }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(if (timer.mode == TimerMode.BREAK) "On a break" else task?.name ?: "", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text(listOfNotNull(cls?.name, phaseName(timer)).joinToString(" · "), color = t.textSecondary, style = MaterialTheme.typography.bodyMedium)
            }
            Text(
                when {
                    snap.phaseOvertimeMs > 0 -> "+" + TimeUtil.formatDuration(snap.phaseOvertimeMs)
                    snap.phaseRemainingMs != null -> TimeUtil.formatDuration(snap.phaseRemainingMs)
                    else -> TimeUtil.formatDuration(snap.phaseElapsedMs)
                },
                style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold,
                color = if (snap.phaseOvertimeMs > 0) t.warning else MaterialTheme.colorScheme.onSurface,
            )
        }
        Spacer(Modifier.height(6.dp))
        val planned = task?.let { tk -> tk.plannedStartMin?.let { "${TimeUtil.formatMinuteOfDay(it, use24)}–${TimeUtil.formatMinuteOfDay(tk.plannedEndMin ?: (it + tk.durationMin), use24)}" } } ?: "Unscheduled"
        val taskOvertime = ((task?.focusMs ?: 0) + snap.taskElapsedMs - timer.taskPlannedMs).coerceAtLeast(0)
        Text(
            "Planned $planned · Started ${if (timer.taskStartedAt > 0) TimeUtil.formatClock(timer.taskStartedAt, vm.time.zone(), use24) else "—"} · Elapsed ${TimeUtil.formatDuration(snap.taskElapsedMs, false)}" +
                (if (timer.taskPlannedMs > 0) " · Remaining ${TimeUtil.formatDuration((timer.taskPlannedMs - (task?.focusMs ?: 0) - snap.taskElapsedMs).coerceAtLeast(0), false)}" else "") +
                (if (taskOvertime > 0 && timer.mode != TimerMode.BREAK) " · Overtime ${TimeUtil.formatDuration(taskOvertime, false)}" else ""),
            style = MaterialTheme.typography.bodySmall, color = t.textSecondary,
        )
        if (timer.timerType == TimerType.POMODORO) Text("Pomodoro session ${timer.completedFocusCount + if (timer.phase == Phase.FOCUS) 1 else 0}", style = MaterialTheme.typography.bodySmall, color = t.textSecondary)
        Spacer(Modifier.height(8.dp))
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
    Card(onClick = onClick, shape = MaterialTheme.shapes.medium, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), border = androidx.compose.foundation.BorderStroke(1.dp, t.border), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(6.dp).fillMaxHeight().background(color))
            leading()
            Column(Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(task.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f, fill = false))
                    if (task.locked) Icon(Icons.Filled.Lock, "Locked", Modifier.size(14.dp).padding(start = 4.dp), tint = t.textSecondary)
                    if (task.recurrenceRuleId != null) Icon(Icons.Filled.Repeat, "Recurring", Modifier.size(14.dp).padding(start = 4.dp), tint = t.textSecondary)
                }
                val time = task.plannedStartMin?.let { "${TimeUtil.formatMinuteOfDay(it, use24)}–${TimeUtil.formatMinuteOfDay(task.plannedEndMin ?: (it + task.durationMin), use24)}" } ?: "Flexible"
                Text("$time · ${minutesLabel(task.durationMin)} · ${cls?.name ?: ""}${if (task.scheduleType == ScheduleType.FIXED) " · Fixed" else ""}", style = MaterialTheme.typography.bodySmall, color = t.textSecondary)
                Spacer(Modifier.height(4.dp))
                StatusChip(task.status)
            }
            trailing()
            Spacer(Modifier.width(8.dp))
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
                        if (r.interval.kind == IntervalKind.IDLE) TextButton(onClick = { reclassify = r }) { Text("Classify") }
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
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

