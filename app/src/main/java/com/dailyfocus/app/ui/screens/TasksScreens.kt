package com.dailyfocus.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import com.dailyfocus.app.core.TimeUtil
import com.dailyfocus.app.data.db.*
import com.dailyfocus.app.data.repo.RecurringEditScope
import com.dailyfocus.app.domain.Recurrence
import com.dailyfocus.app.domain.ScheduleIssue
import com.dailyfocus.app.domain.Scheduler
import com.dailyfocus.app.ui.MainViewModel
import com.dailyfocus.app.ui.components.*
import com.dailyfocus.app.ui.theme.DF
import kotlinx.coroutines.launch
import java.time.LocalDate

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateBar(date: String, today: String, onChange: (String) -> Unit) {
    var picker by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { onChange(LocalDate.parse(date).minusDays(1).toString()) }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Previous day") }
        TextButton(onClick = { picker = true }) {
            val d = LocalDate.parse(date)
            Text(if (date == today) "Today" else d.dayOfWeek.name.take(3).lowercase().replaceFirstChar(Char::uppercase) + " " + date)
        }
        IconButton(onClick = { onChange(LocalDate.parse(date).plusDays(1).toString()) }) { Icon(Icons.AutoMirrored.Filled.ArrowForward, "Next day") }
        if (date != today) TextButton(onClick = { onChange(today) }) { Text("Today") }
    }
    if (picker) {
        val state = rememberDatePickerState(initialSelectedDateMillis = LocalDate.parse(date).toEpochDay() * 86_400_000L)
        DatePickerDialog(
            onDismissRequest = { picker = false },
            confirmButton = { TextButton(onClick = { state.selectedDateMillis?.let { onChange(LocalDate.ofEpochDay(it / 86_400_000L).toString()) }; picker = false }) { Text("OK") } },
            dismissButton = { TextButton(onClick = { picker = false }) { Text("Cancel") } },
        ) { DatePicker(state) }
    }
}

@Composable
fun TasksScreen(vm: MainViewModel, nav: NavHostController) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val cfg = settings ?: return
    var date by rememberSaveable { mutableStateOf(vm.today()) }
    var filter by rememberSaveable { mutableIntStateOf(0) }
    val tasks by remember(date) { vm.tasks.observeDate(date) }.collectAsStateWithLifecycle(emptyList())
    val classes by vm.classifications.collectAsStateWithLifecycle()
    val templates by remember { vm.tasks.observeTemplates() }.collectAsStateWithLifecycle(emptyList())
    var confirmDelete by remember { mutableStateOf<TaskEntity?>(null) }
    var templateMenu by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(date) { vm.tasks.ensureRecurring(LocalDate.parse(date)) }

    Scaffold(
        floatingActionButton = { ExtendedFloatingActionButton(onClick = { nav.navigate("task/new?date=$date") }, icon = { Icon(Icons.Filled.Add, null) }, text = { Text("Add task") }) },
        containerColor = MaterialTheme.colorScheme.background,
    ) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Tasks", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    if (cfg.features.dayTemplates) Box {
                        TextButton(onClick = { templateMenu = true }) { Text("Apply template") }
                        DropdownMenu(templateMenu, { templateMenu = false }) {
                            DropdownMenuItem(text = { Text("Assigned template") }, onClick = { templateMenu = false; vm.applyTemplate(date, null) })
                            templates.forEach { t -> DropdownMenuItem(text = { Text(t.name) }, onClick = { templateMenu = false; vm.applyTemplate(date, t.id) }) }
                            DropdownMenuItem(text = { Text("Manage templates…") }, onClick = { templateMenu = false; nav.navigate("templates") })
                        }
                    }
                }
                DateBar(date, vm.today()) { date = it }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("All", "Open", "Done").forEachIndexed { i, l -> FilterChip(selected = filter == i, onClick = { filter = i }, label = { Text(l) }) }
                    Spacer(Modifier.weight(1f))
                    if (cfg.features.recurringTasks) TextButton(onClick = { nav.navigate("recurring") }) { Text("Recurring") }
                    TextButton(onClick = { nav.navigate("history") }) { Text("History") }
                }
            }
            val shown = tasks.filter {
                when (filter) {
                    1 -> it.status !in Scheduler.terminal
                    2 -> it.status in Scheduler.terminal
                    else -> true
                }
            }
            if (shown.isEmpty()) item {
                EmptyState("No tasks", "Add a task, apply a template, or set up recurring tasks.") {
                    Button(onClick = { nav.navigate("task/new?date=$date") }) { Text("Add task") }
                }
            }
            items(shown, key = { it.id }) { task ->
                var menu by remember { mutableStateOf(false) }
                TaskRow(task, classes.firstOrNull { it.id == task.classificationId }, cfg.schedule.use24h, onClick = { nav.navigate("taskdetail/${task.id}") }) {
                    if (task.status == TaskStatus.PENDING || task.status == TaskStatus.PAUSED) IconButton(onClick = { vm.startTask(task.id) }) { Icon(Icons.Filled.PlayArrow, "Start ${task.name}") }
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More actions for ${task.name}") }
                        DropdownMenu(menu, { menu = false }) {
                            DropdownMenuItem(text = { Text("Edit") }, onClick = { menu = false; nav.navigate("task/${task.id}") })
                            if (task.status !in Scheduler.terminal) DropdownMenuItem(text = { Text("Mark complete") }, onClick = { menu = false; vm.completeTask(task.id) })
                            if (task.status == TaskStatus.COMPLETED) DropdownMenuItem(text = { Text("Undo completion") }, onClick = { menu = false; vm.undoComplete(task.id) })
                            DropdownMenuItem(text = { Text("Duplicate") }, onClick = { menu = false; scope.launch { vm.tasks.duplicate(task.id); vm.message("Duplicated") } })
                            if (task.status == TaskStatus.PENDING || task.status == TaskStatus.PAUSED) {
                                DropdownMenuItem(text = { Text("Move to tomorrow") }, onClick = { menu = false; scope.launch { vm.tasks.rescheduleToDate(task.id, LocalDate.parse(task.date).plusDays(1).toString(), task.plannedStartMin.takeIf { task.scheduleType == ScheduleType.FIXED }); vm.message("Moved to tomorrow") } })
                                DropdownMenuItem(text = { Text("Skip") }, onClick = { menu = false; vm.skipTask(task.id) })
                            }
                            DropdownMenuItem(text = { Text("Delete", color = MaterialTheme.colorScheme.error) }, onClick = { menu = false; confirmDelete = task })
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(80.dp)) }
        }
    }
    confirmDelete?.let { t ->
        ConfirmDialog("Delete \"${t.name}\"?", "Its recorded time stays in your history. Reminders for it are cancelled.", "Delete", destructive = true,
            onConfirm = {
                val timer = vm.timer.value
                if (timer.taskId == t.id && timer.mode != TimerMode.NONE) vm.message("Stop the running timer before deleting this task.")
                else scope.launch { vm.tasks.deleteTask(t.id); vm.message("Task deleted") }
            }, onDismiss = { confirmDelete = null })
    }
}

private val iconChoices = listOf("work", "book", "code", "gym", "coffee", "movie", "person", "home", "music", "walk")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TaskEditScreen(vm: MainViewModel, nav: NavHostController, id: String, dateArg: String?) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val cfg = settings ?: return
    val classes by vm.classifications.collectAsStateWithLifecycle()
    val workoutTemplates by remember { vm.tasks.observeWorkoutTemplates() }.collectAsStateWithLifecycle(emptyList())
    val scope = rememberCoroutineScope()
    val isNew = id == "new"
    var loaded by remember { mutableStateOf(isNew) }
    var task by remember {
        mutableStateOf(
            TaskEntity(
                name = "", date = dateArg ?: vm.today(), classificationId = SystemClassIds.PRODUCTIVE,
                scheduleType = if (cfg.features.flexibleScheduling) ScheduleType.FLEXIBLE else ScheduleType.FIXED,
                timerType = cfg.timer.defaultTimer, durationMin = cfg.timer.focusMin * 2,
            ),
        )
    }
    val checklist = remember { mutableStateListOf<TaskChecklistItem>() }
    var recurrence by remember { mutableStateOf<RecurrenceType?>(null) }
    var recMask by remember { mutableIntStateOf(0) }
    var recInterval by remember { mutableIntStateOf(1) }
    var recEnd by remember { mutableStateOf<String?>(null) }
    var advanced by remember { mutableStateOf(false) }
    var issues by remember { mutableStateOf<List<ScheduleIssue>>(emptyList()) }
    var scopeDialog by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var newItem by remember { mutableStateOf("") }

    LaunchedEffect(id) {
        if (!isNew) {
            vm.tasks.task(id)?.let { task = it }
            checklist.clear(); checklist.addAll(vm.tasks.checklist(id))
            loaded = true
        }
    }
    if (!loaded) return

    fun persist(scopeChoice: RecurringEditScope? = null) {
        scope.launch {
            if (isNew && recurrence != null) {
                vm.tasks.createRecurring(
                    RecurrenceRule(
                        type = recurrence!!, daysOfWeekMask = recMask, intervalDays = recInterval, startDate = task.date, endDate = recEnd,
                        name = task.name.trim(), description = task.description, classificationId = task.classificationId, scheduleType = task.scheduleType,
                        startMin = task.plannedStartMin, durationMin = task.durationMin, timerType = task.timerType, notify = task.notify,
                        reminderLeadMin = task.reminderLeadMin, colorHex = task.colorHex, icon = task.icon, countsForStreak = task.countsForStreak,
                        workoutTemplateId = task.workoutTemplateId, dayOfMonth = LocalDate.parse(task.date).dayOfMonth,
                    ),
                )
                vm.message("Recurring task created")
            } else if (scopeChoice != null) {
                vm.tasks.editRecurring(task.copy(name = task.name.trim()), scopeChoice)
                vm.tasks.saveTask(vm.tasks.task(task.id) ?: task, checklist.toList())
                vm.message("Saved")
            } else {
                vm.tasks.saveTask(task.copy(name = task.name.trim()), checklist.toList())
                vm.message("Saved")
            }
            nav.popBackStack()
        }
    }

    fun trySave() {
        if (task.name.isBlank()) { error = "Enter a task name."; return }
        if (task.scheduleType == ScheduleType.FIXED && (task.plannedStartMin == null)) { error = "Fixed tasks need a start time."; return }
        val s = task.plannedStartMin
        val e = task.plannedEndMin
        if (s != null && e != null && e <= s) { error = "End time must be after start time (use a duration over midnight instead)."; return }
        error = null
        scope.launch {
            val found = if (cfg.schedule.conflictWarnings) vm.tasks.validate(task) else emptyList()
            if (found.isNotEmpty()) issues = found
            else if (!isNew && task.recurrenceRuleId != null) scopeDialog = true
            else persist()
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Text(if (isNew) "New task" else "Edit task", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
            Button(onClick = { trySave() }) { Text("Save") }
        }
        OutlinedTextField(task.name, { task = task.copy(name = it) }, label = { Text("Task name") }, singleLine = true, modifier = Modifier.fillMaxWidth(), isError = error != null && task.name.isBlank())
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        DateBar(task.date, vm.today()) { task = task.copy(date = it) }

        // classification
        var clsMenu by remember { mutableStateOf(false) }
        ExposedDropdownMenuBox(clsMenu, { clsMenu = it }) {
            OutlinedTextField(
                classes.firstOrNull { it.id == task.classificationId }?.name ?: "", {}, readOnly = true, label = { Text("Classification") },
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(clsMenu) }, modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable).fillMaxWidth(),
            )
            ExposedDropdownMenu(clsMenu, { clsMenu = false }) {
                classes.filter { it.enabled && it.category != ClassCategory.IDLE }.forEach { c ->
                    DropdownMenuItem(text = { Text(c.name) }, onClick = {
                        clsMenu = false
                        val timer = if (cfg.features.timerAllowed(c.defaultTimer)) c.defaultTimer else task.timerType
                        task = task.copy(classificationId = c.id, timerType = timer, countsForStreak = c.category != ClassCategory.BREAK && task.countsForStreak)
                    })
                }
            }
        }

        // scheduling type
        if (cfg.features.fixedScheduling && cfg.features.flexibleScheduling) {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                SegmentedButton(task.scheduleType == ScheduleType.FIXED, { task = task.copy(scheduleType = ScheduleType.FIXED, plannedStartMin = task.plannedStartMin ?: cfg.schedule.dayStartMin) }, SegmentedButtonDefaults.itemShape(0, 2)) { Text("Fixed time") }
                SegmentedButton(task.scheduleType == ScheduleType.FLEXIBLE, { task = task.copy(scheduleType = ScheduleType.FLEXIBLE) }, SegmentedButtonDefaults.itemShape(1, 2)) { Text("Flexible") }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TimeField(if (task.scheduleType == ScheduleType.FIXED) "Start" else "Start (optional)", task.plannedStartMin, cfg.schedule.use24h, { m ->
                task = task.copy(plannedStartMin = m, plannedEndMin = m?.plus(task.durationMin))
            }, Modifier.weight(1f), allowClear = task.scheduleType == ScheduleType.FLEXIBLE)
            TimeField("End", task.plannedEndMin, cfg.schedule.use24h, { m ->
                val s = task.plannedStartMin
                if (m != null && s != null) {
                    val end = if (m <= s) m + 1440 else m // crossing midnight
                    task = task.copy(plannedEndMin = end, durationMin = end - s)
                }
            }, Modifier.weight(1f))
        }
        Stepper("Duration", task.durationMin, { d -> task = task.copy(durationMin = d, plannedEndMin = task.plannedStartMin?.plus(d)) }, step = 5, min = 5, max = 24 * 60, suffix = " min")

        // timer type
        Text("Timer", style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            TimerType.entries.filter { cfg.features.timerAllowed(it) }.forEach { tt ->
                FilterChip(task.timerType == tt, { task = task.copy(timerType = tt) }, label = { Text(tt.name.lowercase().replaceFirstChar(Char::uppercase)) })
            }
        }
        if (task.timerType == TimerType.WORKOUT && cfg.features.gymMode) {
            Text("Workout routine", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(task.workoutTemplateId == null, { task = task.copy(workoutTemplateId = null) }, label = { Text("None") })
                workoutTemplates.forEach { w -> FilterChip(task.workoutTemplateId == w.id, { task = task.copy(workoutTemplateId = w.id, durationMin = w.plannedMin) }, label = { Text(w.name) }) }
            }
        }

        TextButton(onClick = { advanced = !advanced }) { Text(if (advanced) "Hide advanced options" else "Advanced options") }
        if (advanced) {
            OutlinedTextField(task.description, { task = task.copy(description = it) }, label = { Text("Description") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
            if (isNew && cfg.features.recurringTasks) {
                Text("Repeat", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    FilterChip(recurrence == null, { recurrence = null }, label = { Text("Never") })
                    listOf(RecurrenceType.DAILY to "Daily", RecurrenceType.WEEKDAYS to "Weekdays", RecurrenceType.WEEKENDS to "Weekends").forEach { (r, l) ->
                        FilterChip(recurrence == r, { recurrence = r }, label = { Text(l) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    listOf(RecurrenceType.SELECTED_DAYS to "Days", RecurrenceType.WEEKLY to "Weekly", RecurrenceType.MONTHLY to "Monthly", RecurrenceType.EVERY_N_DAYS to "Every N").forEach { (r, l) ->
                        FilterChip(recurrence == r, { recurrence = r }, label = { Text(l) })
                    }
                }
                if (recurrence == RecurrenceType.SELECTED_DAYS) WeekdaySelector(recMask, { recMask = it })
                if (recurrence == RecurrenceType.EVERY_N_DAYS || recurrence == RecurrenceType.WEEKLY) Stepper(if (recurrence == RecurrenceType.WEEKLY) "Every N weeks" else "Every N days", recInterval, { recInterval = it }, min = 1, max = 365)
                if (recurrence != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Ends: ${recEnd ?: "never"}", Modifier.weight(1f))
                        TextButton(onClick = { recEnd = LocalDate.parse(task.date).plusMonths(1).toString() }) { Text("In a month") }
                        if (recEnd != null) TextButton(onClick = { recEnd = null }) { Text("Never") }
                    }
                }
            } else if (task.recurrenceRuleId != null) {
                Text("Part of a recurring series. You'll choose whether changes apply to this occurrence only or to the series.", style = MaterialTheme.typography.bodySmall, color = DF.tokens.textSecondary)
            }
            SwitchRow("Reminder", task.notify, { task = task.copy(notify = it) }, "Notify before the planned start")
            if (task.notify) Stepper("Reminder lead time", task.reminderLeadMin ?: cfg.notifications.leadMin, { task = task.copy(reminderLeadMin = it) }, step = 5, min = 0, max = 240, suffix = " min")
            SwitchRow("Lock schedule", task.locked, { task = task.copy(locked = it) }, "Locked tasks are never moved automatically")
            SwitchRow("Counts toward streaks", task.countsForStreak, { task = task.copy(countsForStreak = it) })
            ColorField("Task color", task.colorHex ?: (classes.firstOrNull { it.id == task.classificationId }?.colorHex ?: "#639C80"), { task = task.copy(colorHex = it) })
            Text("Icon", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
                iconChoices.take(5).forEach { ic -> FilterChip(task.icon == ic, { task = task.copy(icon = if (task.icon == ic) null else ic) }, label = { Text(ic) }) }
            }
            Text("Checklist", style = MaterialTheme.typography.labelLarge)
            checklist.forEachIndexed { i, c ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(c.done, { v -> checklist[i] = c.copy(done = v) })
                    Text(c.text, Modifier.weight(1f))
                    IconButton(onClick = { checklist.removeAt(i) }) { Icon(Icons.Filled.Close, "Remove ${c.text}") }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(newItem, { newItem = it }, label = { Text("Add checklist item") }, singleLine = true, modifier = Modifier.weight(1f))
                IconButton(onClick = { if (newItem.isNotBlank()) { checklist.add(TaskChecklistItem(taskId = task.id, text = newItem.trim())); newItem = "" } }) { Icon(Icons.Filled.Add, "Add item") }
            }
        }
        Spacer(Modifier.height(40.dp))
    }

    if (issues.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { issues = emptyList() },
            title = { Text("Schedule conflict") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    issues.forEach { Text("• ${it.message}") }
                    Spacer(Modifier.height(6.dp))
                    Text("Your fixed schedule is never changed silently. Choose how to continue:", style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = {
                        scope.launch {
                            val busy = vm.tasks.tasksFor(task.date).filter { it.id != task.id && it.status !in Scheduler.terminal }.mapNotNull { Scheduler.blockOf(it) }
                            val slot = Scheduler.firstFreeSlot(task.plannedStartMin ?: cfg.schedule.dayStartMin, cfg.schedule.dayEndMin, busy, task.durationMin)
                            if (slot != null) { task = task.copy(plannedStartMin = slot, plannedEndMin = slot + task.durationMin); issues = emptyList(); vm.message("Moved to ${TimeUtil.formatMinuteOfDay(slot, cfg.schedule.use24h)}. Save to confirm.") }
                            else vm.message("No free slot today. Try another day or a shorter duration.")
                        }
                    }) { Text("Move to the next free slot") }
                    TextButton(onClick = { task = task.copy(date = LocalDate.parse(task.date).plusDays(1).toString()); issues = emptyList() }) { Text("Move to tomorrow") }
                    TextButton(onClick = { issues = emptyList() }) { Text("Adjust time or duration") }
                }
            },
            confirmButton = { TextButton(onClick = { issues = emptyList(); if (!isNew && task.recurrenceRuleId != null) scopeDialog = true else persist() }) { Text("Save anyway") } },
            dismissButton = {},
        )
    }
    if (scopeDialog) {
        AlertDialog(
            onDismissRequest = { scopeDialog = false },
            title = { Text("Edit recurring task") },
            text = {
                Column {
                    TextButton(onClick = { scopeDialog = false; persist(RecurringEditScope.ONLY_THIS) }) { Text("Only this occurrence") }
                    TextButton(onClick = { scopeDialog = false; persist(RecurringEditScope.THIS_AND_FUTURE) }) { Text("This and future occurrences") }
                    TextButton(onClick = { scopeDialog = false; persist(RecurringEditScope.TEMPLATE) }) { Text("The whole series (template)") }
                    Text("Completed occurrences are never changed.", style = MaterialTheme.typography.bodySmall, color = DF.tokens.textSecondary)
                }
            },
            confirmButton = {}, dismissButton = { TextButton(onClick = { scopeDialog = false }) { Text("Cancel") } },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TaskDetailScreen(vm: MainViewModel, nav: NavHostController, id: String) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val cfg = settings ?: return
    val task by remember(id) { vm.tasks.observeTask(id) }.collectAsStateWithLifecycle(null)
    val history by remember(id) { vm.tasks.observeStatusHistory(id) }.collectAsStateWithLifecycle(emptyList())
    val execs by remember(id) { vm.tasks.observeExecutions(id) }.collectAsStateWithLifecycle(emptyList())
    val classes by vm.classifications.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var reschedule by remember { mutableStateOf(false) }
    var splitDialog by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val t = task ?: return
    val use24 = cfg.schedule.use24h
    val zone = vm.time.zone()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Text(t.name, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
            IconButton(onClick = { nav.navigate("task/${t.id}") }) { Icon(Icons.Filled.Edit, "Edit") }
        }
        StatusChip(t.status)
        DFCard {
            val cls = classes.firstOrNull { it.id == t.classificationId }
            Text("${cls?.name ?: ""} · ${t.scheduleType.name.lowercase()} · ${t.timerType.name.lowercase()} timer", color = DF.tokens.textSecondary)
            Text("Date ${t.date}" + (t.plannedStartMin?.let { " · ${TimeUtil.formatMinuteOfDay(it, use24)}–${TimeUtil.formatMinuteOfDay(t.plannedEndMin ?: it + t.durationMin, use24)}" } ?: " · unscheduled"))
            Text("Planned ${minutesLabel(t.durationMin)} · Recorded focus ${TimeUtil.formatDuration(t.focusMs, false)}")
            t.actualStartAt?.let { Text("Actual start ${TimeUtil.formatClock(it, zone, use24)}" + (t.actualEndAt?.let { e -> " · end ${TimeUtil.formatClock(e, zone, use24)}" } ?: "")) }
            if (t.description.isNotBlank()) Text(t.description)
            if (t.carriedFromId != null) Text("Carried forward from an earlier day", style = MaterialTheme.typography.bodySmall, color = DF.tokens.textSecondary)
        }
        FlowRowActions {
            if (t.status == TaskStatus.PENDING || t.status == TaskStatus.PAUSED) Button(onClick = { vm.startTask(t.id) }) { Text("Start") }
            if (t.status !in Scheduler.terminal) OutlinedButton(onClick = { vm.completeTask(t.id) }) { Text("Complete") }
            if (t.status in setOf(TaskStatus.COMPLETED, TaskStatus.SKIPPED, TaskStatus.MISSED)) OutlinedButton(onClick = { vm.undoComplete(t.id) }) { Text("Undo ${t.status.name.lowercase()}") }
            if (t.status == TaskStatus.PENDING || t.status == TaskStatus.PAUSED) {
                OutlinedButton(onClick = { vm.skipTask(t.id) }) { Text("Skip") }
                OutlinedButton(onClick = { reschedule = true }) { Text("Reschedule") }
                OutlinedButton(onClick = { splitDialog = true }) { Text("Split") }
            }
            OutlinedButton(onClick = { scope.launch { vm.tasks.duplicate(t.id); vm.message("Duplicated") } }) { Text("Duplicate") }
            if (t.status != TaskStatus.IN_PROGRESS && t.status != TaskStatus.ON_BREAK) OutlinedButton(onClick = { scope.launch { vm.tasks.setLocked(t.id, !t.locked) } }) { Text(if (t.locked) "Unlock" else "Lock") }
            TextButton(onClick = { confirmDelete = true }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
        }
        ChecklistPanel(vm, t.id)
        SectionTitle("Timer history")
        if (execs.isEmpty()) Text("Not started yet.", color = DF.tokens.textSecondary)
        execs.forEach { e ->
            Text(
                "${TimeUtil.formatClock(e.startedAt, zone, use24)} – ${e.endedAt?.let { TimeUtil.formatClock(it, zone, use24) } ?: "running"} · focus ${TimeUtil.formatDuration(e.focusMs, false)} · break ${TimeUtil.formatDuration(e.breakMs, false)}" +
                    (if (e.overtimeMs > 0) " · overtime ${TimeUtil.formatDuration(e.overtimeMs, false)}" else "") + (e.endReason?.let { " · $it" } ?: ""),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        SectionTitle("Status history")
        history.forEach { h ->
            Text("${java.time.Instant.ofEpochMilli(h.at).atZone(zone).toLocalDateTime().toString().replace('T', ' ').take(16)} · ${h.fromStatus?.name?.lowercase() ?: "—"} → ${h.toStatus.name.lowercase()}${if (h.note.isNotBlank()) " (${h.note})" else ""}", style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.height(32.dp))
    }
    if (reschedule) {
        val state = rememberDatePickerState(initialSelectedDateMillis = LocalDate.parse(t.date).plusDays(1).toEpochDay() * 86_400_000L)
        DatePickerDialog(
            onDismissRequest = { reschedule = false },
            confirmButton = {
                TextButton(onClick = {
                    reschedule = false
                    state.selectedDateMillis?.let { ms ->
                        val d = LocalDate.ofEpochDay(ms / 86_400_000L).toString()
                        scope.launch {
                            val moved = vm.tasks.rescheduleToDate(t.id, d, t.plannedStartMin.takeIf { t.scheduleType == ScheduleType.FIXED })
                            if (moved != null) { vm.message("Moved to $d"); nav.popBackStack() } else vm.message("This task can't be moved.")
                        }
                    }
                }) { Text("Move") }
            },
            dismissButton = { TextButton(onClick = { reschedule = false }) { Text("Cancel") } },
        ) { DatePicker(state) }
    }
    if (splitDialog) {
        var first by remember { mutableIntStateOf((t.durationMin / 2).coerceAtLeast(5)) }
        AlertDialog(
            onDismissRequest = { splitDialog = false }, title = { Text("Split task") },
            text = { Stepper("First part", first, { first = it }, step = 5, min = 5, max = (t.durationMin - 5).coerceAtLeast(5), suffix = " min") },
            confirmButton = { TextButton(onClick = { splitDialog = false; scope.launch { if (vm.tasks.split(t.id, first) != null) vm.message("Split into two tasks") else vm.message("Can't split this task") } }) { Text("Split") } },
            dismissButton = { TextButton(onClick = { splitDialog = false }) { Text("Cancel") } },
        )
    }
    if (confirmDelete) ConfirmDialog("Delete \"${t.name}\"?", "Recorded time stays in your history.", "Delete", true, onConfirm = {
        if (vm.timer.value.taskId == t.id && vm.timer.value.mode != TimerMode.NONE) vm.message("Stop the running timer first.")
        else scope.launch { vm.tasks.deleteTask(t.id); nav.popBackStack() }
    }, onDismiss = { confirmDelete = false })
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FlowRowActions(content: @Composable () -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) { content() }
}

@Composable
fun RecurringScreen(vm: MainViewModel, nav: NavHostController) {
    val rules by remember { vm.tasks.observeRules() }.collectAsStateWithLifecycle(emptyList())
    val scope = rememberCoroutineScope()
    var confirm by remember { mutableStateOf<RecurrenceRule?>(null) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                Text("Recurring tasks", style = MaterialTheme.typography.headlineSmall)
            }
            Text("Create a recurring task from \"Add task → Advanced options → Repeat\". Edit an occurrence to change the series.", style = MaterialTheme.typography.bodySmall, color = DF.tokens.textSecondary)
        }
        if (rules.isEmpty()) item { EmptyState("No recurring tasks", "Repeat tasks daily, on weekdays, weekly, monthly or every N days.") }
        items(rules, key = { it.id }) { r ->
            DFCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(r.name, style = MaterialTheme.typography.titleMedium)
                        Text(Recurrence.describe(r) + " · from ${r.startDate}" + if (!r.active) " · stopped" else "", style = MaterialTheme.typography.bodySmall, color = DF.tokens.textSecondary)
                    }
                    if (r.active) TextButton(onClick = { confirm = r }) { Text("Stop") }
                }
            }
        }
    }
    confirm?.let { r ->
        ConfirmDialog("Stop \"${r.name}\"?", "Future pending occurrences are removed. Past and completed occurrences stay in history.", "Stop series", true,
            onConfirm = { scope.launch { vm.tasks.deleteRecurring(r.id); vm.message("Series stopped") } }, onDismiss = { confirm = null })
    }
}

@Composable
fun HistoryScreen(vm: MainViewModel, nav: NavHostController) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val from = LocalDate.parse(vm.today()).minusDays(60).toString()
    val tasks by remember { vm.tasks.observeRange(from, vm.today()) }.collectAsStateWithLifecycle(emptyList())
    val classes by vm.classifications.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf("") }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                Text("Task history (60 days)", style = MaterialTheme.typography.headlineSmall)
            }
            OutlinedTextField(query, { query = it }, label = { Text("Search") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        }
        val shown = tasks.filter { query.isBlank() || it.name.contains(query, true) }
        shown.groupBy { it.date }.forEach { (d, list) ->
            item(key = "h$d") { Text(d, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp)) }
            items(list, key = { it.id }) { t -> TaskRow(t, classes.firstOrNull { it.id == t.classificationId }, settings?.schedule?.use24h ?: false, onClick = { nav.navigate("taskdetail/${t.id}") }) }
        }
    }
}
