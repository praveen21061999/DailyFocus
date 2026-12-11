package com.dailyfocus.app.ui.screens

import com.dailyfocus.app.domain.ExerciseProgress
import androidx.compose.foundation.layout.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import com.dailyfocus.app.core.TimeUtil
import com.dailyfocus.app.data.db.*
import com.dailyfocus.app.domain.Recurrence
import com.dailyfocus.app.ui.MainViewModel
import com.dailyfocus.app.ui.components.*
import com.dailyfocus.app.ui.theme.DF
import kotlinx.coroutines.launch
import java.time.DayOfWeek

@Composable
fun ScreenHeader(title: String, nav: NavHostController, action: (@Composable () -> Unit)? = null) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
        Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        action?.invoke()
    }
}

fun maskLabel(mask: Int): String = if (mask == 0) "Not assigned" else DayOfWeek.entries.filter { Recurrence.maskHas(mask, it) }.joinToString { it.name.take(3).lowercase().replaceFirstChar(Char::uppercase) }

@Composable
fun TemplatesScreen(vm: MainViewModel, nav: NavHostController, embedded: Boolean = false) {
    val templates by remember { vm.tasks.observeTemplates() }.collectAsStateWithLifecycle(emptyList())
    val scope = rememberCoroutineScope()
    var confirm by remember { mutableStateOf<DailyTemplate?>(null) }
    var saveDay by remember { mutableStateOf(false) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            if (!embedded) ScreenHeader("Day templates", nav)
            Button(onClick = { nav.navigate("template/new") }, modifier = Modifier.fillMaxWidth().height(50.dp), shape = MaterialTheme.shapes.medium) {
                Icon(Icons.Filled.Add, null); Spacer(Modifier.width(6.dp)); Text("Create new template")
            }
            Text("Assign templates to weekdays. They load automatically on Start Day. Re-applying never duplicates tasks.", style = MaterialTheme.typography.bodySmall, color = DF.tokens.textSecondary)
            TextButton(onClick = { saveDay = true }) { Text("Save today as a template", maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        if (templates.isEmpty()) item { EmptyState("No templates", "Examples: \"Productive Day + Gym\" for Mon/Wed, \"Study Day\" for Tue, \"Rest Day\" for Sun.") }
        items(templates, key = { it.id }) { t ->
            var menu by remember { mutableStateOf(false) }
            DFCard(onClick = { nav.navigate("template/${t.id}") }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(t.name, style = MaterialTheme.typography.titleMedium)
                        Text("${maskLabel(t.weekdayMask)} · priority ${t.priority}", style = MaterialTheme.typography.bodySmall, color = DF.tokens.textSecondary)
                    }
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "Template actions") }
                        DropdownMenu(menu, { menu = false }) {
                            DropdownMenuItem(text = { Text("Apply to today") }, onClick = { menu = false; vm.applyTemplate(vm.today(), t.id) })
                            DropdownMenuItem(text = { Text("Apply to tomorrow") }, onClick = { menu = false; vm.applyTemplate(java.time.LocalDate.parse(vm.today()).plusDays(1).toString(), t.id) })
                            DropdownMenuItem(text = { Text("Use today instead of the assigned one") }, onClick = { menu = false; vm.startDay(t.id) })
                            DropdownMenuItem(text = { Text("Duplicate") }, onClick = { menu = false; scope.launch { vm.tasks.duplicateTemplate(t.id) } })
                            DropdownMenuItem(text = { Text("Delete", color = MaterialTheme.colorScheme.error) }, onClick = { menu = false; confirm = t })
                        }
                    }
                }
            }
        }
    }
    confirm?.let { t -> ConfirmDialog("Delete \"${t.name}\"?", "Tasks already created from it stay.", "Delete", true, onConfirm = { scope.launch { vm.tasks.deleteTemplate(t.id) } }, onDismiss = { confirm = null }) }
    if (saveDay) {
        var name by remember { mutableStateOf("My day") }
        var mask by remember { mutableIntStateOf(0) }
        AlertDialog(
            onDismissRequest = { saveDay = false }, title = { Text("Save today as template") },
            text = { Column { OutlinedTextField(name, { name = it }, label = { Text("Name", maxLines = 1, overflow = TextOverflow.Ellipsis) }, singleLine = true); Spacer(Modifier.height(8.dp)); WeekdaySelector(mask, { mask = it }) } },
            confirmButton = { TextButton(onClick = { saveDay = false; scope.launch { vm.tasks.saveDayAsTemplate(vm.today(), name.ifBlank { "My day" }, mask); vm.message("Template saved") } }) { Text("Save", maxLines = 1, overflow = TextOverflow.Ellipsis) } },
            dismissButton = { TextButton(onClick = { saveDay = false }) { Text("Cancel", maxLines = 1, overflow = TextOverflow.Ellipsis) } },
        )
    }
}

@Composable
fun TemplateEditScreen(vm: MainViewModel, nav: NavHostController, id: String) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val cfg = settings ?: return
    val classes by vm.classifications.collectAsStateWithLifecycle()
    val workouts by remember { vm.tasks.observeWorkoutTemplates() }.collectAsStateWithLifecycle(emptyList())
    val scope = rememberCoroutineScope()
    var tpl by remember { mutableStateOf(DailyTemplate(name = "", dayStartMin = cfg.schedule.dayStartMin, dayEndMin = cfg.schedule.dayEndMin)) }
    val items = remember { mutableStateListOf<TemplateTask>() }
    var loaded by remember { mutableStateOf(id == "new") }
    var editing by remember { mutableStateOf<TemplateTask?>(null) }
    var advancedTpl by remember { mutableStateOf(false) }
    LaunchedEffect(id) {
        if (id != "new") { vm.tasks.template(id)?.let { tpl = it }; items.clear(); items.addAll(vm.tasks.templateTasks(id)); loaded = true }
    }
    if (!loaded) return
    val use24 = cfg.schedule.use24h
    fun save() = scope.launch { vm.tasks.saveTemplate(tpl.copy(name = tpl.name.trim()), items.toList()); vm.message("Template saved"); nav.popBackStack() }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp).animateContentSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ScreenHeader(if (id == "new") "Create template" else "Edit template", nav)
        OutlinedTextField(tpl.name, { tpl = tpl.copy(name = it) }, label = { Text("Template name", maxLines = 1, overflow = TextOverflow.Ellipsis) }, placeholder = { Text("e.g. Productive day + Gym") }, singleLine = true, modifier = Modifier.fillMaxWidth())

        DFCard {
            Text("Follow this template on", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            WeekdaySelector(tpl.weekdayMask, { tpl = tpl.copy(weekdayMask = it) })
            Spacer(Modifier.height(4.dp))
            Text(if (tpl.weekdayMask == 0) "No days selected: apply it manually from Tasks." else "Loads automatically on Start Day for: ${maskLabel(tpl.weekdayMask)}", style = MaterialTheme.typography.bodySmall, color = DF.tokens.textSecondary)
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TimeField("Day start", tpl.dayStartMin, use24, { it?.let { m -> tpl = tpl.copy(dayStartMin = m) } }, Modifier.weight(1f))
                TimeField("Day end", tpl.dayEndMin, use24, { it?.let { m -> tpl = tpl.copy(dayEndMin = if (m <= tpl.dayStartMin) m + 1440 else m) } }, Modifier.weight(1f))
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Tasks (${items.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text("Total ${minutesLabel(items.sumOf { it.durationMin })} · long-press ⋮⋮ to reorder", style = MaterialTheme.typography.bodySmall, color = DF.tokens.textSecondary)
            }
            FilledTonalButton(onClick = { editing = TemplateTask(templateId = tpl.id, name = "", classificationId = SystemClassIds.PRODUCTIVE, timerType = cfg.timer.defaultTimer, durationMin = 60) }) {
                Icon(Icons.Filled.Add, null); Spacer(Modifier.width(4.dp)); Text("Add task")
            }
        }
        if (items.isEmpty()) BigEmptyState(Icons.Filled.PlaylistAdd, "No tasks yet", "Add tasks with a start time and an estimation. Tasks without a start time fill the free time in order.")
        ReorderableColumn(items.toList(), keyOf = { it.id }, onMove = { list -> items.clear(); items.addAll(list) }) { item, _, handle ->
            val c = classes.firstOrNull { it.id == item.classificationId }
            Card(
                onClick = { editing = item }, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), shape = MaterialTheme.shapes.medium,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), border = androidx.compose.foundation.BorderStroke(1.dp, DF.tokens.border),
            ) {
                Row(Modifier.padding(horizontal = 8.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    DragHandle(handle)
                    CategoryIcon(c, size = 40.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(item.name.ifBlank { "(unnamed)" }, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text(
                            (item.startMin?.let { TimeUtil.formatMinuteOfDay(it, use24) + " – " + TimeUtil.formatMinuteOfDay(it + item.durationMin, use24) } ?: "Any time") +
                                " · " + minutesLabel(item.durationMin) + " · " + (c?.name ?: ""),
                            style = MaterialTheme.typography.bodySmall, color = DF.tokens.textSecondary,
                        )
                    }
                    IconButton(onClick = { items.remove(item) }) { Icon(Icons.Filled.Delete, "Remove ${item.name}", tint = DF.tokens.stop) }
                }
            }
        }
        TextButton(onClick = { advancedTpl = !advancedTpl }) { Text(if (advancedTpl) "Fewer options" else "More options (priority, color)") }
        AnimatedVisibility(advancedTpl) {
            Column {
                Stepper("Priority when days overlap (lower wins)", tpl.priority, { tpl = tpl.copy(priority = it) }, min = 0, max = 99)
                ColorField("Template color", tpl.colorHex, { tpl = tpl.copy(colorHex = it) })
            }
        }
        Button(enabled = tpl.name.isNotBlank(), onClick = { save() }, modifier = Modifier.fillMaxWidth().height(52.dp), shape = MaterialTheme.shapes.medium) {
            Text(if (id == "new") "Create template" else "Save template")
        }
        if (tpl.name.isBlank()) Text("Enter a template name to save.", style = MaterialTheme.typography.bodySmall, color = DF.tokens.textSecondary)
        Spacer(Modifier.height(24.dp))
    }
    editing?.let { e ->
        TemplateTaskDialog(e, classes, workouts, use24, cfg.features.gymMode, onDismiss = { editing = null }) { updated ->
            val idx = items.indexOfFirst { it.id == updated.id }
            if (idx >= 0) items[idx] = updated else items.add(updated)
            editing = null
        }
    }
}

@Composable
private fun TemplateTaskDialog(
    initial: TemplateTask, classes: List<ActivityClassification>, workouts: List<WorkoutTemplate>, use24: Boolean, gym: Boolean,
    onDismiss: () -> Unit, onSave: (TemplateTask) -> Unit,
) {
    var t by remember { mutableStateOf(initial) }
    val isNew = initial.name.isBlank()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isNew) "Add task to template" else "Edit template task") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(t.name, { t = t.copy(name = it) }, label = { Text("Task name", maxLines = 1, overflow = TextOverflow.Ellipsis) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                TypePicker(classes, t.classificationId, onSelect = { c ->
                    t = t.copy(
                        classificationId = c.id, timerType = c.defaultTimer.takeIf { it != TimerType.BREAK } ?: TimerType.COUNTDOWN,
                        breakType = if (c.category == ClassCategory.BREAK) (t.breakType ?: BreakType.CUSTOM) else null,
                        countsForStreak = c.category != ClassCategory.BREAK,
                    )
                })
                TimeField("Start time (optional)", t.startMin, use24, { m ->
                    t = t.copy(startMin = m, scheduleType = if (m != null) ScheduleType.FIXED else ScheduleType.FLEXIBLE)
                }, Modifier.fillMaxWidth(), allowClear = true)
                DurationInput(t.durationMin, { t = t.copy(durationMin = it) }, label = "Estimation")
                Text(
                    t.startMin?.let { "${TimeUtil.formatMinuteOfDay(it, use24)} – ${TimeUtil.formatMinuteOfDay(it + t.durationMin, use24)}" } ?: "No start time: placed in free time, in list order",
                    style = MaterialTheme.typography.bodySmall, color = DF.tokens.textSecondary,
                )
                if (gym && classes.firstOrNull { it.id == t.classificationId }?.category == ClassCategory.GYM && workouts.isNotEmpty()) {
                    Text("Workout routine", style = MaterialTheme.typography.labelLarge)
                    workouts.forEach { w ->
                        FilterChip(t.workoutTemplateId == w.id, {
                            t = if (t.workoutTemplateId == w.id) t.copy(workoutTemplateId = null) else t.copy(workoutTemplateId = w.id, timerType = TimerType.WORKOUT, durationMin = w.plannedMin)
                        }, label = { Text(w.name, maxLines = 1, overflow = TextOverflow.Ellipsis) })
                    }
                }
                SwitchRow("Reminder", t.notify, { t = t.copy(notify = it) })
            }
        },
        confirmButton = { Button(enabled = t.name.isNotBlank(), onClick = { onSave(t.copy(name = t.name.trim())) }) { Text(if (isNew) "Add" else "Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", maxLines = 1, overflow = TextOverflow.Ellipsis) } },
    )
}

// ------------------------------------------------------------------ gym templates

@Composable
fun GymTemplatesScreen(vm: MainViewModel, nav: NavHostController) {
    val templates by remember { vm.tasks.observeWorkoutTemplates() }.collectAsStateWithLifecycle(emptyList())
    val sessions by remember { vm.db.workouts().observeSessions() }.collectAsStateWithLifecycle(emptyList())
    val scope = rememberCoroutineScope()
    var confirm by remember { mutableStateOf<WorkoutTemplate?>(null) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            ScreenHeader("Workout templates", nav) { TextButton(onClick = { nav.navigate("gymtemplate/new") }) { Text("New", maxLines = 1, overflow = TextOverflow.Ellipsis) } }
            Text("Create a task with the Workout timer and pick a routine to use gym mode.", style = MaterialTheme.typography.bodySmall, color = DF.tokens.textSecondary)
        }
        if (templates.isEmpty()) item {
            EmptyState("No routines yet", "Examples: Chest & Triceps, Back & Biceps, Legs & Core, Full Body. Everything is editable.") {
                Button(onClick = { scope.launch { seedExampleWorkouts(vm) } }) { Text("Add example routines", maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }
        items(templates, key = { it.id }) { t ->
            DFCard(onClick = { nav.navigate("gymtemplate/${t.id}") }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(t.name, style = MaterialTheme.typography.titleMedium)
                        Text("${maskLabel(t.weekdayMask)} · ${t.plannedMin} min", style = MaterialTheme.typography.bodySmall, color = DF.tokens.textSecondary)
                    }
                    IconButton(onClick = { scope.launch { vm.tasks.duplicateWorkoutTemplate(t.id) } }) { Icon(Icons.Filled.ContentCopy, "Duplicate ${t.name}") }
                    IconButton(onClick = { confirm = t }) { Icon(Icons.Filled.Delete, "Delete ${t.name}") }
                }
            }
        }
        item { SectionTitle("Workout history") }
        if (sessions.isEmpty()) item { Text("No workouts recorded yet.", color = DF.tokens.textSecondary) }
        items(sessions.take(30), key = { "s" + it.id }) { s ->
            val zone = vm.time.zone()
            Text("${TimeUtil.dateOf(s.startedAt, zone)} · ${s.name} · ${s.endedAt?.let { TimeUtil.formatDuration(it - s.startedAt, false) } ?: "in progress"}${if (s.completed) " ✓" else ""}", style = MaterialTheme.typography.bodyMedium)
        }
    }
    confirm?.let { t -> ConfirmDialog("Delete \"${t.name}\"?", "Workout history is kept.", "Delete", true, onConfirm = { scope.launch { vm.tasks.deleteWorkoutTemplate(t.id) } }, onDismiss = { confirm = null }) }
}

private suspend fun seedExampleWorkouts(vm: MainViewModel) {
    val examples = listOf(
        "Chest and Triceps" to listOf("Bench press", "Incline dumbbell press", "Cable fly", "Triceps pushdown"),
        "Back and Biceps" to listOf("Pull-ups", "Barbell row", "Lat pulldown", "Biceps curl"),
        "Legs and Core" to listOf("Squat", "Romanian deadlift", "Leg press", "Plank"),
        "Full Body" to listOf("Deadlift", "Overhead press", "Lunges", "Push-ups"),
    )
    examples.forEach { (name, ex) ->
        val t = WorkoutTemplate(name = name)
        vm.tasks.saveWorkoutTemplate(t, ex.mapIndexed { i, e -> WorkoutExercise(templateId = t.id, name = e, sortOrder = i) })
    }
}

@Composable
fun GymTemplateEditScreen(vm: MainViewModel, nav: NavHostController, id: String) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val cfg = settings ?: return
    val scope = rememberCoroutineScope()
    var tpl by remember { mutableStateOf(WorkoutTemplate(name = "", plannedMin = cfg.gym.defaultMin, restBetweenSetsSec = cfg.gym.restBetweenSetsSec, restBetweenExercisesSec = cfg.gym.restBetweenExercisesSec)) }
    val exercises = remember { mutableStateListOf<WorkoutExercise>() }
    var loaded by remember { mutableStateOf(id == "new") }
    LaunchedEffect(id) {
        if (id != "new") { vm.tasks.workoutTemplate(id)?.let { tpl = it }; exercises.clear(); exercises.addAll(vm.tasks.exercises(id)); loaded = true }
    }
    if (!loaded) return
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ScreenHeader(if (id == "new") "New routine" else "Edit routine", nav) {
            Button(enabled = tpl.name.isNotBlank(), onClick = { scope.launch { vm.tasks.saveWorkoutTemplate(tpl, exercises.toList()); nav.popBackStack() } }) { Text("Save", maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        OutlinedTextField(tpl.name, { tpl = tpl.copy(name = it) }, label = { Text("Routine name", maxLines = 1, overflow = TextOverflow.Ellipsis) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Text("Days", style = MaterialTheme.typography.labelLarge)
        WeekdaySelector(tpl.weekdayMask, { tpl = tpl.copy(weekdayMask = it) })
        Stepper("Planned duration", tpl.plannedMin, { tpl = tpl.copy(plannedMin = it) }, step = 5, min = 10, max = 240, suffix = " min")
        Stepper("Rest between sets", tpl.restBetweenSetsSec, { tpl = tpl.copy(restBetweenSetsSec = it) }, step = 15, min = 0, max = 600, suffix = " s")
        Stepper("Rest between exercises", tpl.restBetweenExercisesSec, { tpl = tpl.copy(restBetweenExercisesSec = it) }, step = 15, min = 0, max = 900, suffix = " s")
        SectionTitle("Exercises", action = { TextButton(onClick = { exercises.add(WorkoutExercise(templateId = tpl.id, name = "Exercise ${exercises.size + 1}", sortOrder = exercises.size)) }) { Text("Add", maxLines = 1, overflow = TextOverflow.Ellipsis) } })
        exercises.forEachIndexed { i, e ->
            DFCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(e.name, { exercises[i] = e.copy(name = it) }, label = { Text("Exercise", maxLines = 1, overflow = TextOverflow.Ellipsis) }, singleLine = true, modifier = Modifier.weight(1f))
                    IconButton(onClick = { exercises.removeAt(i) }) { Icon(Icons.Filled.Delete, "Remove ${e.name}") }
                }
                Text("Measure by", style = MaterialTheme.typography.labelLarge)
                ChipFlow {
                    ChoiceChip(e.target == ExerciseTarget.REPS, "Reps", { exercises[i] = e.copy(target = ExerciseTarget.REPS, reps = if (e.reps > 0) e.reps else 10) }, Icons.Filled.Repeat)
                    ChoiceChip(e.target == ExerciseTarget.TIME, "Time", { exercises[i] = e.copy(target = ExerciseTarget.TIME, durationSec = e.durationSec ?: 60) }, Icons.Filled.Timer)
                    ChoiceChip(e.target == ExerciseTarget.DISTANCE, "Distance (km)", { exercises[i] = e.copy(target = ExerciseTarget.DISTANCE, sets = 1, distanceKm = e.distanceKm ?: 2.0) }, Icons.Filled.Straighten)
                }
                when (e.target) {
                    ExerciseTarget.REPS -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        NumberField("Sets", e.sets, { exercises[i] = e.copy(sets = it) }, Modifier.weight(1f), min = 1, max = 20)
                        NumberField("Reps", e.reps, { exercises[i] = e.copy(reps = it) }, Modifier.weight(1f), min = 1, max = 500)
                        if (cfg.gym.weightTracking) NumberField("Weight", e.weight?.toInt() ?: 0, { exercises[i] = e.copy(weight = it.toDouble().takeIf { w -> w > 0 }) }, Modifier.weight(1f), min = 0, max = 1000, suffix = "kg")
                    }
                    ExerciseTarget.TIME -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        NumberField("Rounds", e.sets, { exercises[i] = e.copy(sets = it) }, Modifier.weight(1f), min = 1, max = 20)
                        NumberField("Min", (e.durationSec ?: 60) / 60, { m -> exercises[i] = e.copy(durationSec = (m * 60 + (e.durationSec ?: 60) % 60).coerceAtLeast(1)) }, Modifier.weight(1f), min = 0, max = 300)
                        NumberField("Sec", (e.durationSec ?: 60) % 60, { sec -> exercises[i] = e.copy(durationSec = ((e.durationSec ?: 60) / 60 * 60 + sec).coerceAtLeast(1)) }, Modifier.weight(1f), min = 0, max = 59)
                    }
                    ExerciseTarget.DISTANCE -> {
                        var kmText by remember(e.id) { mutableStateOf(e.distanceKm?.let { ExerciseProgress.km(it) } ?: "") }
                        NumberUnitField("Distance", kmText, "km", { v ->
                            val clean = v.replace(',', '.').filter { it.isDigit() || it == '.' }
                            if (clean.count { it == '.' } <= 1) {
                                kmText = clean.take(6)
                                clean.toDoubleOrNull()?.takeIf { it > 0 }?.let { exercises[i] = e.copy(distanceKm = it, sets = 1) }
                            }
                        }, Modifier.fillMaxWidth(), decimal = true)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumberField("Rest/sets", e.restBetweenSetsSec ?: tpl.restBetweenSetsSec, { exercises[i] = e.copy(restBetweenSetsSec = it) }, Modifier.weight(1f), min = 0, max = 900, suffix = "s")
                    NumberField("Rest after", e.restAfterSec ?: tpl.restBetweenExercisesSec, { exercises[i] = e.copy(restAfterSec = it) }, Modifier.weight(1f), min = 0, max = 900, suffix = "s")
                }
                OutlinedTextField(e.notes, { exercises[i] = e.copy(notes = it) }, label = { Text("Notes", maxLines = 1, overflow = TextOverflow.Ellipsis) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
        }
        Spacer(Modifier.height(40.dp))
    }
}
