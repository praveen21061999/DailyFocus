package com.dailyfocus.app.ui.screens

import android.Manifest
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import com.dailyfocus.app.core.TimeUtil
import com.dailyfocus.app.data.db.Habit
import com.dailyfocus.app.data.repo.Achievement
import com.dailyfocus.app.data.repo.CalendarInfo
import com.dailyfocus.app.data.repo.WeeklyReview
import com.dailyfocus.app.data.settings.ExtrasSettings
import com.dailyfocus.app.data.settings.FocusSound
import com.dailyfocus.app.domain.TimeAccounting
import com.dailyfocus.app.ui.MainViewModel
import com.dailyfocus.app.ui.components.*
import com.dailyfocus.app.ui.theme.DF
import com.dailyfocus.app.ui.theme.hex
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

// ============================================================================ Habits

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun HabitsScreen(vm: MainViewModel, nav: NavHostController) {
    val today = LocalDate.parse(vm.today())
    val habits by remember { vm.extras.observeHabits() }.collectAsStateWithLifecycle(emptyList())
    val checks by remember(today) { vm.extras.observeChecks(today.minusDays(400), today) }.collectAsStateWithLifecycle(emptyList())
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf<Habit?>(null) }
    val t = DF.tokens
    LazyColumn(Modifier.fillMaxSize().animateContentSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            ScreenHeader("Habits", nav) { IconButton(onClick = { editing = Habit(name = "") }) { Icon(Icons.Filled.Add, "Add habit") } }
            Text("Tap a habit to check it in, long-press to undo. Each habit keeps its own streak.", style = MaterialTheme.typography.bodySmall, color = t.textSecondary)
        }
        if (habits.isEmpty()) item {
            BigEmptyState(Icons.Filled.SelfImprovement, "Build small daily habits", "Drink water, read 10 pages, meditate… Add one and check it in each day.") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { editing = Habit(name = "") }) { Text("Add habit", maxLines = 1) }
                    OutlinedButton(onClick = {
                        scope.launch {
                            vm.extras.saveHabit(Habit(name = "Drink water", icon = "coffee", colorHex = "#2DB3C5", targetPerDay = 8, sortOrder = 0))
                            vm.extras.saveHabit(Habit(name = "Read", icon = "book", colorHex = "#8B6CF2", sortOrder = 1))
                            vm.extras.saveHabit(Habit(name = "Meditate", icon = "person", colorHex = "#4CC38A", sortOrder = 2))
                        }
                    }) { Text("Add examples", maxLines = 1) }
                }
            }
        }
        items(habits, key = { it.id }) { h ->
            val stats = remember(h, checks) { vm.extras.habitStats(h, checks, today) }
            val color = hex(h.colorHex, t.go)
            val target = maxOf(h.targetPerDay, 1)
            val done = stats.doneToday >= target
            Card(
                shape = MaterialTheme.shapes.medium,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = androidx.compose.foundation.BorderStroke(1.dp, t.border),
                modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).combinedClickable(
                    onClick = { scope.launch { vm.extras.checkIn(h, today, +1); vm.checkAchievements() } },
                    onLongClick = { scope.launch { vm.extras.checkIn(h, today, -1) } },
                ),
            ) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    ProgressRing((stats.doneToday.toFloat() / target), color, Modifier.size(52.dp), stroke = 5.dp) {
                        if (done) Icon(Icons.Filled.Check, "Done", tint = color)
                        else Icon(iconFor(h.icon), null, tint = color, modifier = Modifier.size(22.dp))
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(h.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            (if (target > 1) "${stats.doneToday}/$target today" else if (done) "Done today" else "Not yet today") + " · 🔥 ${stats.current}",
                            style = MaterialTheme.typography.bodySmall, color = t.textSecondary, maxLines = 1,
                        )
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            stats.last7.forEach { ok ->
                                Box(
                                    Modifier.size(14.dp).clip(CircleShape).background(
                                        when (ok) { true -> color; false -> t.border; null -> Color.Transparent },
                                    ),
                                )
                            }
                        }
                    }
                    IconButton(onClick = { editing = h }) { Icon(Icons.Filled.Edit, "Edit ${h.name}", tint = t.textSecondary) }
                }
            }
        }
    }
    editing?.let { h ->
        HabitDialog(h, onDismiss = { editing = null }, onDelete = { scope.launch { vm.extras.archiveHabit(h) }; editing = null }) { saved ->
            scope.launch { vm.extras.saveHabit(saved) }
            editing = null
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HabitDialog(initial: Habit, onDismiss: () -> Unit, onDelete: () -> Unit, onSave: (Habit) -> Unit) {
    var h by remember { mutableStateOf(initial) }
    val isNew = initial.name.isBlank()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isNew) "New habit" else "Edit habit") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(h.name, { h = h.copy(name = it) }, label = { Text("Habit") }, placeholder = { Text("e.g. Drink water") }, singleLine = true)
                Text("Icon", style = MaterialTheme.typography.labelLarge)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(IconChoices.take(12), key = { it.first }) { (name, vec) ->
                        FilledTonalIconToggleButton(checked = h.icon == name, onCheckedChange = { h = h.copy(icon = name) }) { Icon(vec, name) }
                    }
                }
                Text("Color", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("#5B85EB", "#4CC38A", "#F2545B", "#F7C244", "#F5953A", "#8B6CF2", "#2DB3C5").forEach { c ->
                        Box(
                            Modifier.size(34.dp).clip(CircleShape).background(hex(c, Color.Gray)).clickable { h = h.copy(colorHex = c) }
                                .semantics { contentDescription = "Color $c" },
                            contentAlignment = Alignment.Center,
                        ) { if (h.colorHex.equals(c, true)) Icon(Icons.Filled.Check, null, tint = Color.White, modifier = Modifier.size(18.dp)) }
                    }
                }
                Stepper("Times per day", h.targetPerDay, { h = h.copy(targetPerDay = it) }, min = 1, max = 30)
                Text("Days", style = MaterialTheme.typography.labelLarge)
                WeekdaySelector(h.weekdayMask, { h = h.copy(weekdayMask = it) })
                if (!isNew) TextButton(onClick = onDelete) { Text("Delete habit", color = MaterialTheme.colorScheme.error, maxLines = 1) }
            }
        },
        confirmButton = { Button(enabled = h.name.isNotBlank() && h.weekdayMask != 0, onClick = { onSave(h.copy(name = h.name.trim())) }) { Text("Save", maxLines = 1) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", maxLines = 1) } },
    )
}

/** Compact habits strip for the dashboard. */
@Composable
fun HabitsStrip(vm: MainViewModel, nav: NavHostController) {
    val today = LocalDate.parse(vm.today())
    val habits by remember { vm.extras.observeHabits() }.collectAsStateWithLifecycle(emptyList())
    val checks by remember(today) { vm.extras.observeChecks(today.minusDays(400), today) }.collectAsStateWithLifecycle(emptyList())
    val scope = rememberCoroutineScope()
    val t = DF.tokens
    val due = habits.filter { com.dailyfocus.app.domain.Recurrence.maskHas(it.weekdayMask, today.dayOfWeek) }
    SectionHeader("Habits", if (habits.isEmpty()) "Add" else "Manage") { nav.navigate("habits") }
    if (due.isEmpty()) {
        Text(if (habits.isEmpty()) "Track small daily habits like water, reading or meditation." else "No habits due today.", style = MaterialTheme.typography.bodySmall, color = t.textSecondary)
        return
    }
    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(due, key = { it.id }) { h ->
            val stats = remember(h, checks) { vm.extras.habitStats(h, checks, today) }
            val color = hex(h.colorHex, t.go)
            val target = maxOf(h.targetPerDay, 1)
            Column(
                Modifier.width(72.dp).clip(RoundedCornerShape(12.dp)).clickable { scope.launch { vm.extras.checkIn(h, today, +1); vm.checkAchievements() } }.padding(4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                ProgressRing(stats.doneToday.toFloat() / target, color, Modifier.size(56.dp), stroke = 5.dp) {
                    if (stats.doneToday >= target) Icon(Icons.Filled.Check, "Done", tint = color)
                    else Icon(iconFor(h.icon), null, tint = color, modifier = Modifier.size(22.dp))
                }
                Spacer(Modifier.height(4.dp))
                Text(h.name, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
            }
        }
    }
}

// ============================================================================ Achievements

private fun achievementIcon(key: String): ImageVector = when (key) {
    "flag" -> Icons.Filled.Flag
    "fire" -> Icons.Filled.LocalFireDepartment
    "crown" -> Icons.Filled.WorkspacePremium
    "timer" -> Icons.Filled.Timer
    "bolt" -> Icons.Filled.Bolt
    "check" -> Icons.Filled.TaskAlt
    "star" -> Icons.Filled.Star
    "sun" -> Icons.Filled.WbSunny
    "gym" -> Icons.Filled.FitnessCenter
    "habit" -> Icons.Filled.SelfImprovement
    "eye" -> Icons.Filled.Visibility
    else -> Icons.Filled.EmojiEvents
}

@Composable
fun AchievementsScreen(vm: MainViewModel, nav: NavHostController) {
    val list by produceState<List<Achievement>>(emptyList()) { value = vm.extras.achievements() }
    val t = DF.tokens
    val unlocked = list.count { it.unlocked }
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        ScreenHeader("Achievements", nav)
        Box(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(t.corner)).background(Brush.linearGradient(listOf(t.heroStart, t.heroEnd))).padding(18.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.EmojiEvents, null, tint = Color(0xFFFFC94A), modifier = Modifier.size(44.dp))
                Spacer(Modifier.width(14.dp))
                Column {
                    Text("$unlocked of ${list.size} unlocked", color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text("Keep focusing to collect them all", color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        LazyVerticalGrid(GridCells.Adaptive(150.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(list, key = { it.id }) { a ->
                Card(
                    shape = MaterialTheme.shapes.medium,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = androidx.compose.foundation.BorderStroke(1.dp, if (a.unlocked) t.breakColor else t.border),
                ) {
                    Column(Modifier.padding(14.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            Modifier.size(56.dp).clip(CircleShape).background(
                                if (a.unlocked) Brush.linearGradient(listOf(Color(0xFFFFC94A), Color(0xFFF5953A)))
                                else Brush.linearGradient(listOf(t.border, t.border)),
                            ),
                            contentAlignment = Alignment.Center,
                        ) { Icon(achievementIcon(a.icon), null, tint = if (a.unlocked) Color.White else t.textSecondary, modifier = Modifier.size(28.dp)) }
                        Spacer(Modifier.height(8.dp))
                        Text(a.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(a.description, style = MaterialTheme.typography.bodySmall, color = t.textSecondary, textAlign = TextAlign.Center, minLines = 2, maxLines = 2)
                        Spacer(Modifier.height(8.dp))
                        if (a.unlocked) Text("Unlocked ✓", style = MaterialTheme.typography.labelMedium, color = t.success)
                        else {
                            LinearProgressIndicator(progress = { a.fraction }, modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape), trackColor = t.border)
                            Text("${a.progress.coerceAtMost(a.target)} / ${a.target}", style = MaterialTheme.typography.labelSmall, color = t.textSecondary)
                        }
                    }
                }
            }
        }
    }
}

// ============================================================================ Weekly review

@Composable
fun WeeklyReviewScreen(vm: MainViewModel, nav: NavHostController) {
    var end by remember { mutableStateOf(LocalDate.parse(vm.today())) }
    val review by produceState<WeeklyReview?>(null, end) { value = vm.extras.weeklyReview(vm.reports, end) }
    val t = DF.tokens
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            ScreenHeader("Weekly review", nav)
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { end = end.minusWeeks(1) }) { Icon(Icons.Filled.ChevronLeft, "Previous week") }
                Text("${end.minusDays(6).format(java.time.format.DateTimeFormatter.ofPattern("d MMM"))} – ${end.format(java.time.format.DateTimeFormatter.ofPattern("d MMM"))}", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f), textAlign = TextAlign.Center)
                IconButton(enabled = end.isBefore(LocalDate.parse(vm.today())), onClick = { end = end.plusWeeks(1) }) { Icon(Icons.Filled.ChevronRight, "Next week") }
            }
        }
        val r = review
        if (r == null) { item { LinearProgressIndicator(Modifier.fillMaxWidth()) }; return@LazyColumn }
        item {
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(t.corner)).background(Brush.linearGradient(listOf(t.heroStart, t.heroEnd))).padding(18.dp)) {
                Column {
                    Text("Focus this week", color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.labelLarge)
                    Text(TimeUtil.formatDuration(r.focusMs, false), color = Color.White, style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
                    val delta = if (r.lastWeekFocusMs > 0) TimeAccounting.percent(r.focusMs - r.lastWeekFocusMs, r.lastWeekFocusMs) else null
                    Text(
                        delta?.let { (if (it >= 0) "▲ " else "▼ ") + "${kotlin.math.abs(it).toInt()}% vs last week" } ?: "First tracked week",
                        color = Color.White, style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
        item {
            DFCard {
                Text("Focus per day", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                LineChart(
                    listOf(
                        LineSeries("This week", t.productive, r.perDayFocus.map { it.second / 3_600_000f }),
                        LineSeries("Last week", t.textSecondary.copy(alpha = 0.6f), r.lastWeekPerDayFocus.map { it / 3_600_000f }),
                    ),
                    r.perDayFocus.map { it.first.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault()) },
                    yFormatter = { v -> "%.1fh".format(v).replace(".0h", "h") },
                )
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MetricTile("Best day", r.bestDay?.dayOfWeek?.getDisplayName(TextStyle.FULL, Locale.getDefault()) ?: "—", Icons.Filled.Star, t.breakColor, Modifier.weight(1f))
                    MetricTile("Tasks done", "${r.completed}/${r.eligible}", Icons.Filled.TaskAlt, t.go, Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MetricTile("Pomodoros", r.pomodoros.toString(), Icons.Filled.Timer, t.stop, Modifier.weight(1f))
                    MetricTile("Idle", TimeUtil.formatDuration(r.idleMs, false), Icons.Filled.HourglassEmpty, t.idle, Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MetricTile("Peak focus", r.mostFocusedHour?.let { hourName(it) } ?: "—", Icons.Filled.Bolt, t.productive, Modifier.weight(1f))
                    MetricTile("Most idle", r.mostIdleHour?.let { hourName(it) } ?: "—", Icons.Filled.Snooze, t.warning, Modifier.weight(1f))
                }
            }
        }
        if (r.topTypes.isNotEmpty()) item {
            DFCard {
                Text("Where the time went", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                val max = r.topTypes.maxOf { it.second }.coerceAtLeast(1)
                r.topTypes.forEach { (c, ms) ->
                    LabeledProgress(c?.name ?: "Other", ms.toFloat() / max, com.dailyfocus.app.ui.theme.classColor(c), TimeUtil.formatDuration(ms, false))
                }
            }
        }
        item {
            DFCard {
                Text("Tips for next week", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                r.tips.forEach { tip ->
                    Row(Modifier.padding(vertical = 4.dp)) {
                        Text("💡", Modifier.padding(end = 8.dp))
                        Text(tip, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}

private fun hourName(h: Int) = "${if (h % 12 == 0) 12 else h % 12} ${if (h < 12) "AM" else "PM"}"

// ============================================================================ Settings sections

@Composable
fun FocusExtrasSettings(vm: MainViewModel, ex: ExtrasSettings) {
    val ctx = LocalContext.current
    val t = DF.tokens
    fun upd(f: (ExtrasSettings) -> ExtrasSettings) = vm.updateSettings { it.copy(extras = f(it.extras)) }
    var refresh by remember { mutableIntStateOf(0) }
    val dndOk = remember(refresh) { vm.guard.hasDndAccess() }
    val usageOk = remember(refresh) { vm.guard.hasUsageAccess() }
    var picker by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { refresh++ }

    Text("Focus sound", style = MaterialTheme.typography.labelLarge)
    ChipFlow {
        FocusSound.entries.forEach { s -> ChoiceChip(ex.focusSound == s, s.label, { upd { it.copy(focusSound = s) } }) }
    }
    if (ex.focusSound != FocusSound.NONE) {
        Text("Volume ${(ex.soundVolume * 100).toInt()}%", style = MaterialTheme.typography.bodyMedium)
        Slider(ex.soundVolume, { v -> upd { it.copy(soundVolume = v) } }, valueRange = 0.05f..1f)
        Stepper("Stop after (0 = whole interval)", ex.soundAutoStopMin, { v -> upd { it.copy(soundAutoStopMin = v) } }, step = 5, min = 0, max = 120, suffix = " min")
        OutlinedButton(onClick = { vm.sound.preview(ex.focusSound, ex.soundVolume) }) { Icon(Icons.Filled.PlayArrow, null); Text("Preview 5 s", maxLines = 1) }
        Text("Sounds play only during focus intervals and stop for breaks and pauses.", style = MaterialTheme.typography.bodySmall, color = t.textSecondary)
    }
    HorizontalDivider(Modifier.padding(vertical = 8.dp))
    SwitchRow("Do Not Disturb while focusing", ex.dndDuringFocus, { v ->
        upd { it.copy(dndDuringFocus = v) }
        if (v && !dndOk) runCatching { ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)) }
    }, if (dndOk) "Only priority interruptions during focus; restored afterwards" else "Needs Do Not Disturb access. Tap to grant.")
    SwitchRow("Distraction guard", ex.distractionGuard, { v ->
        upd { it.copy(distractionGuard = v) }
        if (v && !usageOk) runCatching { ctx.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
    }, if (usageOk) "Nudges you back when you open a chosen app during focus" else "Needs Usage access to see which app is open. Tap to grant.")
    if (ex.distractionGuard) {
        OutlinedButton(onClick = { picker = true }) { Text(if (ex.blockedApps.isEmpty()) "Choose distracting apps" else "${ex.blockedApps.size} apps chosen · edit", maxLines = 1, overflow = TextOverflow.Ellipsis) }
        Text("Android doesn't let apps block other apps; Kairo reminds you instead, at most once a minute per app.", style = MaterialTheme.typography.bodySmall, color = t.textSecondary)
    }
    TextButton(onClick = { refresh++ }) { Text("Refresh permission status", maxLines = 1) }
    if (picker) AppPickerDialog(vm, ex.blockedApps, onDismiss = { picker = false }) { list -> upd { it.copy(blockedApps = list) }; picker = false }
}

@Composable
private fun AppPickerDialog(vm: MainViewModel, selected: List<String>, onDismiss: () -> Unit, onSave: (List<String>) -> Unit) {
    val apps by produceState(emptyList<Pair<String, String>>()) { value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { vm.guard.launchableApps() } }
    val chosen = remember { mutableStateListOf<String>().apply { addAll(selected) } }
    var query by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Distracting apps") },
        text = {
            Column {
                OutlinedTextField(query, { query = it }, label = { Text("Search") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(apps.filter { query.isBlank() || it.first.contains(query, true) }, key = { it.second }) { (label, pkg) ->
                        Row(Modifier.fillMaxWidth().clickable { if (pkg in chosen) chosen.remove(pkg) else chosen.add(pkg) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(pkg in chosen, { v -> if (v) chosen.add(pkg) else chosen.remove(pkg) })
                            Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        },
        confirmButton = { Button(onClick = { onSave(chosen.toList()) }) { Text("Save", maxLines = 1) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", maxLines = 1) } },
    )
}

@Composable
fun CalendarSettings(vm: MainViewModel, ex: ExtrasSettings) {
    val t = DF.tokens
    var granted by remember { mutableStateOf(vm.extras.hasCalendarPermission()) }
    var calendars by remember { mutableStateOf<List<CalendarInfo>>(emptyList()) }
    val scope = rememberCoroutineScope()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        granted = ok
        if (ok) vm.updateSettings { it.copy(extras = it.extras.copy(calendarImport = true)) }
    }
    LaunchedEffect(granted) { if (granted) calendars = vm.extras.calendars() }
    SwitchRow("Show calendar events as tasks", ex.calendarImport && granted, { v ->
        if (v && !granted) launcher.launch(Manifest.permission.READ_CALENDAR)
        else vm.updateSettings { it.copy(extras = it.extras.copy(calendarImport = v)) }
    }, "Read-only: meetings appear as fixed, locked tasks. Kairo never changes your calendar.")
    if (ex.calendarImport && granted && calendars.isNotEmpty()) {
        Text("Calendars (none selected = all)", style = MaterialTheme.typography.labelLarge)
        calendars.forEach { c ->
            Row(Modifier.fillMaxWidth().clickable {
                val now = if (c.id in ex.calendarIds) ex.calendarIds - c.id else ex.calendarIds + c.id
                vm.updateSettings { it.copy(extras = it.extras.copy(calendarIds = now)) }
            }.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(c.id in ex.calendarIds, null)
                Box(Modifier.size(10.dp).clip(CircleShape).background(Color(c.color)))
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(c.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(c.account, style = MaterialTheme.typography.bodySmall, color = t.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        OutlinedButton(onClick = { scope.launch { val n = vm.extras.importCalendar(LocalDate.parse(vm.today())); vm.message(if (n > 0) "$n events added to today" else "Today's events are up to date") } }) {
            Text("Import today now", maxLines = 1)
        }
    }
}

@Composable
fun WeeklyReviewSettings(vm: MainViewModel, ex: ExtrasSettings, use24: Boolean) {
    SwitchRow("Weekly review reminder", ex.weeklyReview, { v -> vm.updateSettings { it.copy(extras = it.extras.copy(weeklyReview = v)) } })
    if (ex.weeklyReview) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(java.time.DayOfWeek.entries) { d ->
                FilterChip(ex.weeklyReviewDay == d.value, { vm.updateSettings { it.copy(extras = it.extras.copy(weeklyReviewDay = d.value)) } },
                    label = { Text(d.getDisplayName(TextStyle.SHORT, Locale.getDefault()), maxLines = 1) })
            }
        }
        TimeField("Time", ex.weeklyReviewMin, use24, { m -> m?.let { v -> vm.updateSettings { it.copy(extras = it.extras.copy(weeklyReviewMin = v)) } } }, Modifier.fillMaxWidth())
    }
    SwitchRow("Smart duration suggestions", ex.smartEstimates, { v -> vm.updateSettings { it.copy(extras = it.extras.copy(smartEstimates = v)) } }, "Suggest durations from how long similar tasks really took")
}


// ============================================================================ Focus-screen sound bar

/** One-tap focus sound control on the Focus screen: shows the current sound, opens a picker with volume. */
@Composable
fun FocusSoundBar(vm: MainViewModel, ex: ExtrasSettings) {
    var open by remember { mutableStateOf(false) }
    val on = ex.focusSound != FocusSound.NONE
    AssistChip(
        onClick = { open = true },
        label = { Text(if (on) "Sound: ${ex.focusSound.label}" else "Focus sound: Off", maxLines = 1, softWrap = false) },
        leadingIcon = { Icon(if (on) Icons.Filled.Headphones else Icons.Filled.VolumeOff, null, Modifier.size(18.dp)) },
    )
    if (open) {
        fun upd(f: (ExtrasSettings) -> ExtrasSettings) = vm.updateSettings { it.copy(extras = f(it.extras)) }
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text("Focus sound") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Plays while you focus, pauses on breaks. Made on the phone, works offline.", style = MaterialTheme.typography.bodySmall, color = DF.tokens.textSecondary)
                    ChipFlow {
                        FocusSound.entries.forEach { s -> ChoiceChip(ex.focusSound == s, s.label, { upd { it.copy(focusSound = s) } }) }
                    }
                    if (on) {
                        Text("Volume ${(ex.soundVolume * 100).toInt()}%", style = MaterialTheme.typography.bodyMedium)
                        Slider(ex.soundVolume, { v -> upd { it.copy(soundVolume = v) } }, valueRange = 0.05f..1f)
                    }
                }
            },
            confirmButton = { TextButton(onClick = { open = false }) { Text("Done", maxLines = 1) } },
            dismissButton = if (on) ({ TextButton(onClick = { vm.sound.preview(ex.focusSound, ex.soundVolume) }) { Text("Preview", maxLines = 1) } }) else null,
        )
    }
}
