package com.dailyfocus.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.border
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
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
        if (date != today) TextButton(onClick = { onChange(today) }) { Text("Today", maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
    if (picker) {
        val state = rememberDatePickerState(initialSelectedDateMillis = LocalDate.parse(date).toEpochDay() * 86_400_000L)
        DatePickerDialog(
            onDismissRequest = { picker = false },
            confirmButton = { TextButton(onClick = { state.selectedDateMillis?.let { onChange(LocalDate.ofEpochDay(it / 86_400_000L).toString()) }; picker = false }) { Text("OK", maxLines = 1, overflow = TextOverflow.Ellipsis) } },
            dismissButton = { TextButton(onClick = { picker = false }) { Text("Cancel", maxLines = 1, overflow = TextOverflow.Ellipsis) } },
        ) { DatePicker(state) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TasksScreen(vm: MainViewModel, nav: NavHostController) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val cfg = settings ?: return
    val t = DF.tokens
    var date by rememberSaveable { mutableStateOf(vm.today()) }
    var filter by rememberSaveable { mutableIntStateOf(0) }
    var view by rememberSaveable { mutableIntStateOf(0) } // 0 list, 1 timeline, 2 templates
    val tasks by remember(date) { vm.tasks.observeDate(date) }.collectAsStateWithLifecycle(emptyList())
    val classes by vm.classifications.collectAsStateWithLifecycle()
    val templates by remember { vm.tasks.observeTemplates() }.collectAsStateWithLifecycle(emptyList())
    var confirmDelete by remember { mutableStateOf<TaskEntity?>(null) }
    var templateMenu by remember { mutableStateOf(false) }
    var moreMenu by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(date) { vm.ensureDate(date) }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
            Text("Tasks", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            if (cfg.features.dayTemplates) Box {
                IconButton(onClick = { templateMenu = true }) { Icon(Icons.Filled.Dashboard, "Apply a day template") }
                DropdownMenu(templateMenu, { templateMenu = false }) {
                    DropdownMenuItem(text = { Text("Apply assigned template") }, onClick = { templateMenu = false; vm.applyTemplate(date, null) })
                    templates.forEach { tp -> DropdownMenuItem(text = { Text("Apply ${tp.name}") }, onClick = { templateMenu = false; vm.applyTemplate(date, tp.id) }) }
                    DropdownMenuItem(text = { Text("Manage templates…") }, onClick = { templateMenu = false; nav.navigate("templates") })
                }
            }
            Box {
                IconButton(onClick = { moreMenu = true }) { Icon(Icons.Filled.MoreVert, "More") }
                DropdownMenu(moreMenu, { moreMenu = false }) {
                    if (cfg.features.recurringTasks) DropdownMenuItem(text = { Text("Recurring tasks") }, onClick = { moreMenu = false; nav.navigate("recurring") })
                    DropdownMenuItem(text = { Text("History") }, onClick = { moreMenu = false; nav.navigate("history") })
                    if (cfg.features.gymMode) DropdownMenuItem(text = { Text("Workout routines") }, onClick = { moreMenu = false; nav.navigate("gym") })
                    if (cfg.features.breakManagement) DropdownMenuItem(text = { Text("Breaks") }, onClick = { moreMenu = false; nav.navigate("breaks") })
                }
            }
            IconButton(onClick = { nav.navigate("settings") }) { Icon(Icons.Filled.Settings, "Settings") }
        }
        AnimatedVisibility(view != 2) {
            Column {
                DateStrip(LocalDate.parse(date), LocalDate.parse(vm.today()), { date = it.toString() })
                Spacer(Modifier.height(10.dp))
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SingleChoiceSegmentedButtonRow(Modifier.weight(1f)) {
                listOf("List", "Timeline", "Templates").forEachIndexed { i, l ->
                    SegmentedButton(view == i, { view = i }, SegmentedButtonDefaults.itemShape(i, 3)) { Text(l, maxLines = 1) }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        androidx.compose.animation.AnimatedContent(
            targetState = view, modifier = Modifier.weight(1f), label = "tasksView",
            transitionSpec = { androidx.compose.animation.fadeIn() togetherWith androidx.compose.animation.fadeOut() },
        ) { v ->
        if (v == 1) {
            Box(Modifier.fillMaxSize()) { ScheduleScreen(vm, nav, externalDate = date) }
        } else if (v == 2) {
            Box(Modifier.fillMaxSize()) { TemplatesScreen(vm, nav, embedded = true) }
        } else Column(Modifier.fillMaxSize()) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("All", "Open", "Done").forEachIndexed { i, l -> FilterChip(selected = filter == i, onClick = { filter = i }, label = { Text(l, maxLines = 1, overflow = TextOverflow.Ellipsis) }) }
            }
            val shown = tasks.filter {
                when (filter) {
                    1 -> it.status !in Scheduler.terminal
                    2 -> it.status in Scheduler.terminal
                    else -> true
                }
            }
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (shown.isEmpty()) item {
                    BigEmptyState(Icons.Filled.EventNote, "No task for this day", "You don't have anything scheduled. Tap + to create a task, or apply a day template.") {
                        Button(onClick = { nav.navigate("task/new?date=$date") }) { Text("Create a task", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    }
                }
                items(shown, key = { it.id }) { task ->
                    var menu by remember { mutableStateOf(false) }
                    val dismiss = rememberSwipeToDismissBoxState(confirmValueChange = { v ->
                        if (v == SwipeToDismissBoxValue.EndToStart) confirmDelete = task
                        false
                    })
                    SwipeToDismissBox(
                        state = dismiss,
                        enableDismissFromStartToEnd = false,
                        backgroundContent = {
                            Box(
                                Modifier.fillMaxSize().clip(MaterialTheme.shapes.medium).background(t.stop.copy(alpha = 0.15f)).padding(end = 20.dp),
                                contentAlignment = Alignment.CenterEnd,
                            ) { Icon(Icons.Filled.Delete, "Delete", tint = t.stop) }
                        },
                    ) {
                        TaskRow(task, classes.firstOrNull { it.id == task.classificationId }, cfg.schedule.use24h, onClick = { nav.navigate("taskdetail/${task.id}") }) {
                            if (task.status == TaskStatus.PENDING || task.status == TaskStatus.PAUSED) RoundAction(Icons.Filled.PlayArrow, "Start ${task.name}", t.go, { vm.startTask(task.id) })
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
                }
                item { Spacer(Modifier.height(24.dp)) }
            }
        }
        }
    }
    confirmDelete?.let { tk ->
        ConfirmDialog("Delete \"${tk.name}\"?", "Its recorded time stays in your history. Reminders for it are cancelled.", "Delete", destructive = true,
            onConfirm = {
                val timer = vm.timer.value
                if (timer.taskId == tk.id && timer.mode != TimerMode.NONE) vm.message("Stop the running timer before deleting this task.")
                else scope.launch { vm.tasks.deleteTask(tk.id); vm.message("Task deleted") }
            }, onDismiss = { confirmDelete = null })
    }
}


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
                timerType = cfg.timer.defaultTimer, durationMin = 60,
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

    fun timerFor(c: ActivityClassification?): TimerType {
        val wanted = c?.defaultTimer?.takeIf { it != TimerType.WORKOUT && it != TimerType.BREAK } ?: cfg.timer.defaultTimer
        return when {
            cfg.features.timerAllowed(wanted) -> wanted
            cfg.features.timerAllowed(cfg.timer.defaultTimer) -> cfg.timer.defaultTimer
            cfg.features.countdown -> TimerType.COUNTDOWN
            else -> TimerType.STOPWATCH
        }
    }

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
        val cls = classes.firstOrNull { it.id == task.classificationId }
        val start = task.plannedStartMin
        task = task.copy(
            name = task.name.trim(),
            timerType = if (cfg.features.gymMode && task.workoutTemplateId != null) TimerType.WORKOUT else timerFor(cls),
            scheduleType = if (start != null) ScheduleType.FIXED else ScheduleType.FLEXIBLE,
            plannedEndMin = start?.plus(task.durationMin),
        )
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

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp).animateContentSize(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Text(if (isNew) "Create new task" else "Edit task", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        }
        OutlinedTextField(task.name, { task = task.copy(name = it) }, label = { Text("Task name", maxLines = 1, overflow = TextOverflow.Ellipsis) }, placeholder = { Text("e.g. Reading the book") }, singleLine = true, modifier = Modifier.fillMaxWidth(), isError = error != null && task.name.isBlank())
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }

        TypePicker(classes, task.classificationId, onSelect = { c ->
            task = task.copy(classificationId = c.id, countsForStreak = c.category != ClassCategory.BREAK, icon = null)
        }, onManage = { nav.navigate("classifications") })

        // date + start time
        var datePicker by remember { mutableStateOf(false) }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedCard(onClick = { datePicker = true }, modifier = Modifier.weight(1f)) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.CalendarMonth, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text("Date", style = MaterialTheme.typography.labelSmall, color = DF.tokens.textSecondary)
                        Text(if (task.date == vm.today()) "Today" else LocalDate.parse(task.date).format(java.time.format.DateTimeFormatter.ofPattern("EEE, d MMM")), style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
            TimeField("Start time", task.plannedStartMin, cfg.schedule.use24h, { m -> task = task.copy(plannedStartMin = m) }, Modifier.weight(1f), allowClear = true)
        }
        if (datePicker) {
            val state = rememberDatePickerState(initialSelectedDateMillis = LocalDate.parse(task.date).toEpochDay() * 86_400_000L)
            DatePickerDialog(
                onDismissRequest = { datePicker = false },
                confirmButton = { TextButton(onClick = { state.selectedDateMillis?.let { task = task.copy(date = LocalDate.ofEpochDay(it / 86_400_000L).toString()) }; datePicker = false }) { Text("OK", maxLines = 1, overflow = TextOverflow.Ellipsis) } },
                dismissButton = { TextButton(onClick = { datePicker = false }) { Text("Cancel", maxLines = 1, overflow = TextOverflow.Ellipsis) } },
            ) { DatePicker(state) }
        }

        DurationInput(task.durationMin, { d -> task = task.copy(durationMin = d) })
        if (cfg.extras.smartEstimates) {
            val est by produceState<com.dailyfocus.app.data.repo.Estimate?>(null, task.name) {
                kotlinx.coroutines.delay(400)
                value = vm.extras.estimateFor(task.name)
            }
            est?.let { e ->
                if (e.typicalMin != task.durationMin) Surface(
                    onClick = { task = task.copy(durationMin = e.typicalMin) },
                    shape = MaterialTheme.shapes.small, color = DF.tokens.breakColor.copy(alpha = 0.18f), modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.AutoAwesome, null, tint = DF.tokens.warning, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Usually takes about ${minutesLabel(e.typicalMin)} (from ${e.samples} past times). Tap to use.", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    }
                }
            }
        }

        // computed end time
        Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Schedule, null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                val s0 = task.plannedStartMin
                Text(
                    if (s0 != null) "${TimeUtil.formatMinuteOfDay(s0, cfg.schedule.use24h)} – ${TimeUtil.formatMinuteOfDay(s0 + task.durationMin, cfg.schedule.use24h)} · fixed time"
                    else "No start time: placed automatically in your next free slot",
                    color = MaterialTheme.colorScheme.onPrimaryContainer, style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        val selCls = classes.firstOrNull { it.id == task.classificationId }
        Text(
            "Timer: ${timerLabel(timerFor(selCls))} (set per type in Settings → Task types; run it from Focus)",
            style = MaterialTheme.typography.bodySmall, color = DF.tokens.textSecondary,
        )

        if (cfg.features.gymMode && selCls?.category == ClassCategory.GYM && workoutTemplates.isNotEmpty()) {
            Text("Workout routine", style = MaterialTheme.typography.labelLarge)
            androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                item { FilterChip(task.workoutTemplateId == null, { task = task.copy(workoutTemplateId = null) }, label = { Text("None", maxLines = 1, overflow = TextOverflow.Ellipsis) }) }
                items(workoutTemplates, key = { it.id }) { w -> FilterChip(task.workoutTemplateId == w.id, { task = task.copy(workoutTemplateId = w.id, durationMin = w.plannedMin) }, label = { Text(w.name, maxLines = 1, overflow = TextOverflow.Ellipsis) }) }
            }
        }

        TextButton(onClick = { advanced = !advanced }) {
            Icon(if (advanced) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, null)
            Spacer(Modifier.width(4.dp))
            Text(if (advanced) "Fewer options" else "More options (repeat, reminder, checklist…)")
        }
        AnimatedVisibility(advanced) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(task.description, { task = task.copy(description = it) }, label = { Text("Description", maxLines = 1, overflow = TextOverflow.Ellipsis) }, modifier = Modifier.fillMaxWidth(), minLines = 2)
                if (isNew && cfg.features.recurringTasks) {
                    Text("Repeat", style = MaterialTheme.typography.labelLarge)
                    androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        val opts = listOf<Pair<RecurrenceType?, String>>(null to "Never", RecurrenceType.DAILY to "Daily", RecurrenceType.WEEKDAYS to "Weekdays", RecurrenceType.WEEKENDS to "Weekends",
                            RecurrenceType.SELECTED_DAYS to "Pick days", RecurrenceType.WEEKLY to "Weekly", RecurrenceType.MONTHLY to "Monthly", RecurrenceType.EVERY_N_DAYS to "Every N days")
                        items(opts) { (r, l) -> FilterChip(recurrence == r, { recurrence = r }, label = { Text(l, maxLines = 1, overflow = TextOverflow.Ellipsis) }) }
                    }
                    if (recurrence == RecurrenceType.SELECTED_DAYS) WeekdaySelector(recMask, { recMask = it })
                    if (recurrence == RecurrenceType.EVERY_N_DAYS || recurrence == RecurrenceType.WEEKLY) Stepper(if (recurrence == RecurrenceType.WEEKLY) "Every N weeks" else "Every N days", recInterval, { recInterval = it }, min = 1, max = 365)
                    if (recurrence != null) Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Ends: ${recEnd ?: "never"}", Modifier.weight(1f))
                        TextButton(onClick = { recEnd = LocalDate.parse(task.date).plusMonths(1).toString() }) { Text("In a month", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        if (recEnd != null) TextButton(onClick = { recEnd = null }) { Text("Never", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    }
                } else if (task.recurrenceRuleId != null) {
                    Text("Part of a recurring series. You'll choose whether changes apply to this occurrence or the series.", style = MaterialTheme.typography.bodySmall, color = DF.tokens.textSecondary)
                }
                SwitchRow("Reminder", task.notify, { task = task.copy(notify = it) }, "Notify before the start time")
                if (task.notify) Stepper("Remind me before", task.reminderLeadMin ?: cfg.notifications.leadMin, { task = task.copy(reminderLeadMin = it) }, step = 5, min = 0, max = 240, suffix = " min")
                SwitchRow("Lock schedule", task.locked, { task = task.copy(locked = it) }, "Locked tasks are never moved automatically")
                SwitchRow("Counts toward streaks", task.countsForStreak, { task = task.copy(countsForStreak = it) })
                ColorField("Task color", task.colorHex ?: (selCls?.colorHex ?: "#5B85EB"), { task = task.copy(colorHex = it) })
                Text("Icon", style = MaterialTheme.typography.labelLarge)
                androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(IconChoices.take(12), key = { it.first }) { (name, vec) ->
                        FilledTonalIconToggleButton(checked = task.icon == name, onCheckedChange = { on -> task = task.copy(icon = if (on) name else null) }) { Icon(vec, contentDescription = name) }
                    }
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
                    OutlinedTextField(newItem, { newItem = it }, label = { Text("Add checklist item", maxLines = 1, overflow = TextOverflow.Ellipsis) }, singleLine = true, modifier = Modifier.weight(1f))
                    IconButton(onClick = { if (newItem.isNotBlank()) { checklist.add(TaskChecklistItem(taskId = task.id, text = newItem.trim())); newItem = "" } }) { Icon(Icons.Filled.Add, "Add item") }
                }
            }
        }
        Button(onClick = { trySave() }, modifier = Modifier.fillMaxWidth().height(52.dp), shape = MaterialTheme.shapes.medium) {
            Text(if (isNew) "Create task" else "Save changes", style = MaterialTheme.typography.titleSmall)
        }
        Spacer(Modifier.height(24.dp))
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
                    TextButton(onClick = { task = task.copy(date = LocalDate.parse(task.date).plusDays(1).toString()); issues = emptyList() }) { Text("Move to tomorrow", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    TextButton(onClick = { issues = emptyList() }) { Text("Adjust time or duration", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
            },
            confirmButton = { TextButton(onClick = { issues = emptyList(); if (!isNew && task.recurrenceRuleId != null) scopeDialog = true else persist() }) { Text("Save anyway", maxLines = 1, overflow = TextOverflow.Ellipsis) } },
            dismissButton = {},
        )
    }
    if (scopeDialog) {
        AlertDialog(
            onDismissRequest = { scopeDialog = false },
            title = { Text("Edit recurring task") },
            text = {
                Column {
                    TextButton(onClick = { scopeDialog = false; persist(RecurringEditScope.ONLY_THIS) }) { Text("Only this occurrence", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    TextButton(onClick = { scopeDialog = false; persist(RecurringEditScope.THIS_AND_FUTURE) }) { Text("This and future occurrences", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    TextButton(onClick = { scopeDialog = false; persist(RecurringEditScope.TEMPLATE) }) { Text("The whole series (template)") }
                    Text("Completed occurrences are never changed.", style = MaterialTheme.typography.bodySmall, color = DF.tokens.textSecondary)
                }
            },
            confirmButton = {}, dismissButton = { TextButton(onClick = { scopeDialog = false }) { Text("Cancel", maxLines = 1, overflow = TextOverflow.Ellipsis) } },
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
            Spacer(Modifier.weight(1f))
            IconButton(onClick = { nav.navigate("task/${t.id}") }) { Icon(Icons.Filled.Edit, "Edit") }
            IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Filled.Delete, "Delete") }
        }
        val headerCls = classes.firstOrNull { it.id == t.classificationId }
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            CategoryIcon(headerCls, size = 64.dp, iconName = t.icon, colorOverride = t.colorHex?.let { com.dailyfocus.app.ui.theme.hex(it, com.dailyfocus.app.ui.theme.classColor(headerCls)) })
            Spacer(Modifier.height(10.dp))
            Text(t.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(
                (if (t.date == vm.today()) "Today" else t.date) + (t.plannedStartMin?.let { ", " + TimeUtil.formatMinuteOfDay(it, use24) } ?: ""),
                style = MaterialTheme.typography.bodyMedium, color = DF.tokens.textSecondary,
            )
            Spacer(Modifier.height(6.dp))
            StatusChip(t.status)
        }
        val poms = execs.size
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            listOf(
                "Focus time" to "${t.focusMs / 60_000} mins",
                "Start time" to (t.actualStartAt?.let { TimeUtil.formatClock(it, zone, use24) } ?: t.plannedStartMin?.let { TimeUtil.formatMinuteOfDay(it, use24) } ?: "—"),
                "Sessions" to "$poms times",
            ).forEach { (l, v) ->
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(l, style = MaterialTheme.typography.labelMedium, color = DF.tokens.textSecondary)
                    Text(v, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                }
            }
        }
        if (execs.size >= 2) {
            DFCard {
                Text("Productivity", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                LineChart(
                    listOf(LineSeries("Focus minutes", MaterialTheme.colorScheme.primary, execs.map { it.focusMs / 60_000f })),
                    execs.map { TimeUtil.formatClock(it.startedAt, zone, use24) },
                    yFormatter = { "${it.toInt()}m" }, height = 160.dp,
                )
            }
        }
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
            if (t.status == TaskStatus.PENDING || t.status == TaskStatus.PAUSED) Button(onClick = { vm.startTask(t.id) }) { Text("Start", maxLines = 1, overflow = TextOverflow.Ellipsis) }
            if (t.status !in Scheduler.terminal) OutlinedButton(onClick = { vm.completeTask(t.id) }) { Text("Complete", maxLines = 1, overflow = TextOverflow.Ellipsis) }
            if (t.status in setOf(TaskStatus.COMPLETED, TaskStatus.SKIPPED, TaskStatus.MISSED)) OutlinedButton(onClick = { vm.undoComplete(t.id) }) { Text("Undo ${t.status.name.lowercase()}") }
            if (t.status == TaskStatus.PENDING || t.status == TaskStatus.PAUSED) {
                OutlinedButton(onClick = { vm.skipTask(t.id) }) { Text("Skip", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                OutlinedButton(onClick = { reschedule = true }) { Text("Reschedule", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                OutlinedButton(onClick = { splitDialog = true }) { Text("Split", maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
            OutlinedButton(onClick = { scope.launch { vm.tasks.duplicate(t.id); vm.message("Duplicated") } }) { Text("Duplicate", maxLines = 1, overflow = TextOverflow.Ellipsis) }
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
            dismissButton = { TextButton(onClick = { reschedule = false }) { Text("Cancel", maxLines = 1, overflow = TextOverflow.Ellipsis) } },
        ) { DatePicker(state) }
    }
    if (splitDialog) {
        var first by remember { mutableIntStateOf((t.durationMin / 2).coerceAtLeast(5)) }
        AlertDialog(
            onDismissRequest = { splitDialog = false }, title = { Text("Split task") },
            text = { Stepper("First part", first, { first = it }, step = 5, min = 5, max = (t.durationMin - 5).coerceAtLeast(5), suffix = " min") },
            confirmButton = { TextButton(onClick = { splitDialog = false; scope.launch { if (vm.tasks.split(t.id, first) != null) vm.message("Split into two tasks") else vm.message("Can't split this task") } }) { Text("Split", maxLines = 1, overflow = TextOverflow.Ellipsis) } },
            dismissButton = { TextButton(onClick = { splitDialog = false }) { Text("Cancel", maxLines = 1, overflow = TextOverflow.Ellipsis) } },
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
                    if (r.active) TextButton(onClick = { confirm = r }) { Text("Stop", maxLines = 1, overflow = TextOverflow.Ellipsis) }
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
            OutlinedTextField(query, { query = it }, label = { Text("Search", maxLines = 1, overflow = TextOverflow.Ellipsis) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        }
        val shown = tasks.filter { query.isBlank() || it.name.contains(query, true) }
        shown.groupBy { it.date }.forEach { (d, list) ->
            item(key = "h$d") { Text(d, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp)) }
            items(list, key = { it.id }) { t -> TaskRow(t, classes.firstOrNull { it.id == t.classificationId }, settings?.schedule?.use24h ?: false, onClick = { nav.navigate("taskdetail/${t.id}") }) }
        }
    }
}

fun timerLabel(t: TimerType) = when (t) {
    TimerType.POMODORO -> "Pomodoro"
    TimerType.COUNTDOWN -> "Countdown"
    TimerType.STOPWATCH -> "Stopwatch"
    TimerType.WORKOUT -> "Workout"
    TimerType.BREAK -> "Break"
}
