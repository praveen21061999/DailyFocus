package com.dailyfocus.app.ui.screens

import android.content.Intent
import androidx.compose.ui.text.style.TextOverflow
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import com.dailyfocus.app.backup.*
import com.dailyfocus.app.core.TimeUtil
import com.dailyfocus.app.data.db.*
import com.dailyfocus.app.data.repo.RangeReport
import com.dailyfocus.app.domain.TimeAccounting
import com.dailyfocus.app.ui.MainViewModel
import com.dailyfocus.app.ui.components.*
import com.dailyfocus.app.ui.theme.DF
import com.dailyfocus.app.ui.theme.hex
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

// ------------------------------------------------------------------ reports

@Composable
fun ReportsScreen(vm: MainViewModel, nav: NavHostController) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val cfg = settings ?: return
    var range by remember { mutableIntStateOf(0) } // 0 day, 1 week, 2 month
    var anchor by remember { mutableStateOf(LocalDate.parse(vm.today())) }
    val (from, to) = when (range) {
        1 -> anchor.with(TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY)).let { it to it.plusDays(6) }
        2 -> anchor.withDayOfMonth(1).let { it to it.plusMonths(1).minusDays(1) }
        else -> anchor to anchor
    }
    val report by produceState<RangeReport?>(null, from, to) { value = vm.reports.range(from, to) }
    val day by remember(anchor) { vm.db.days().observeByDate(anchor.toString()) }.collectAsStateWithLifecycle(null)
    var records by remember { mutableStateOf<ClassCategory?>(null) }
    var allRecords by remember { mutableStateOf(false) }
    val t = DF.tokens
    val hourly by produceState(emptyList<Float>(), anchor, report) { value = vm.reports.hourlyFocus(anchor) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Statistics", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                IconButton(onClick = { nav.navigate("review") }) { Icon(Icons.Filled.Insights, "Weekly review") }
                if (cfg.features.achievements) IconButton(onClick = { nav.navigate("achievements") }) { Icon(Icons.Filled.EmojiEvents, "Achievements") }
                IconButton(onClick = { nav.navigate("streaks") }) { Icon(Icons.Filled.LocalFireDepartment, "Streaks") }
                IconButton(onClick = { nav.navigate("settings") }) { Icon(Icons.Filled.Settings, "Settings") }
            }
            ChipFlow {
                FilterChip(range == 0, { range = 0 }, label = { Text("Day", maxLines = 1, overflow = TextOverflow.Ellipsis) })
                if (cfg.features.weeklyAnalytics) FilterChip(range == 1, { range = 1 }, label = { Text("Week", maxLines = 1, overflow = TextOverflow.Ellipsis) })
                if (cfg.features.monthlyAnalytics) FilterChip(range == 2, { range = 2 }, label = { Text("Month", maxLines = 1, overflow = TextOverflow.Ellipsis) })
            }
            DateBar(anchor.toString(), vm.today()) { anchor = LocalDate.parse(it) }
            Text(if (from == to) from.toString() else "$from – $to", color = t.textSecondary)
        }
        val r = report
        if (r == null) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        else {
            item {
                DFCard {
                    Text(if (range == 0) "Focus by hour" else "Focus sessions", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(8.dp))
                    if (range == 0) {
                        val first = hourly.indexOfFirst { it > 0f }.let { if (it < 0) 8 else minOf(it, 8) }
                        val last = hourly.indexOfLast { it > 0f }.let { if (it < 0) 20 else maxOf(it, 20) }
                        val hrs = if (hourly.size == 24) (first..last).toList() else emptyList()
                        LineChart(
                            listOf(LineSeries("Focus minutes", t.productive, hrs.map { hourly[it] })),
                            hrs.map { h -> if ((h - first) % 3 == 0) "${if (h % 12 == 0) 12 else h % 12}${if (h < 12) "a" else "p"}" else "" },
                            yFormatter = { "${it.toInt()}m" },
                        )
                    } else {
                        val labels = r.perDay.map { (d, _) -> if (range == 1) d.dayOfWeek.getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.getDefault()) else if (d.dayOfMonth % 5 == 1) d.dayOfMonth.toString() else "" }
                        LineChart(
                            listOf(
                                LineSeries("Focus", t.productive, r.perDay.map { it.second.of(ClassCategory.PRODUCTIVE) / 3_600_000f }),
                                LineSeries("Idle", t.idle, r.perDay.map { it.second.of(ClassCategory.IDLE) / 3_600_000f }),
                            ),
                            labels,
                            yFormatter = { v -> "%.1fh".format(v).replace(".0h", "h") },
                        )
                    }
                }
            }
            item {
                DFCard {
                    val slices = ClassCategory.entries.map { c -> DonutSlice(c.name, categoryLabel(c), r.breakdown.of(c), categoryColor(c, t)) }.filter { it.value > 0 }
                    if (slices.isEmpty()) Text("No time recorded in this period.", color = t.textSecondary)
                    else {
                        Text("Tracked ${TimeUtil.formatDuration(r.breakdown.trackedMs, false)}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        PieChart(slices, Modifier.fillMaxWidth(0.65f).align(Alignment.CenterHorizontally)) { k ->
                            if (k != null && range == 0) records = ClassCategory.valueOf(k)
                        }
                        Legend(slices, r.breakdown.trackedMs) { if (range == 0) records = ClassCategory.valueOf(it) }
                        if (range == 0) TextButton(onClick = { allRecords = true }) { Text("All records & idle correction", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    }
                }
            }
            item {
                DFCard {
                    SectionTitle("Planned vs actual")
                    val prod = r.breakdown.of(ClassCategory.PRODUCTIVE)
                    val brk = r.breakdown.of(ClassCategory.BREAK)
                    LabeledProgress("Productive", if (r.plannedProductiveMs > 0) prod.toFloat() / r.plannedProductiveMs else 0f, t.productive, "${TimeUtil.formatDuration(prod, false)} / ${TimeUtil.formatDuration(r.plannedProductiveMs, false)}")
                    LabeledProgress("Breaks", if (r.plannedBreakMs > 0) brk.toFloat() / r.plannedBreakMs else 0f, t.breakColor, "${TimeUtil.formatDuration(brk, false)} / ${TimeUtil.formatDuration(r.plannedBreakMs, false)}")
                    val rows = listOf(
                        "Productivity" to "%.0f%%".format(r.breakdown.percentOf(ClassCategory.PRODUCTIVE)),
                        "Idle" to "${TimeUtil.formatDuration(r.breakdown.of(ClassCategory.IDLE), false)} (%.0f%%)".format(r.breakdown.percentOf(ClassCategory.IDLE)),
                        "Excess break" to TimeUtil.formatDuration(r.excessBreakMs, false),
                        "Overtime" to TimeUtil.formatDuration(r.overtimeMs, false),
                        "Gym" to TimeUtil.formatDuration(r.breakdown.of(ClassCategory.GYM), false),
                        "Entertainment" to TimeUtil.formatDuration(r.breakdown.of(ClassCategory.ENTERTAINMENT), false),
                        "Avg daily focus" to TimeUtil.formatDuration(r.avgDailyFocusMs, false),
                        "Longest focus" to TimeUtil.formatDuration(r.longestFocusMs, false),
                        "Pomodoros" to "${r.pomodoros} done · ${r.interruptedPomodoros} interrupted",
                        "Task completion" to "${r.completedTasks}/${r.eligibleTasks} (%.0f%%)".format(r.completionPct),
                        "Paused day time" to TimeUtil.formatDuration(r.breakdown.excludedMs, false),
                    )
                    rows.forEach { (l, v) -> Row(Modifier.padding(vertical = 2.dp)) { Text(l, Modifier.weight(1f)); Text(v, fontWeight = FontWeight.Medium) } }
                }
            }
            if (range != 0) item {
                DFCard {
                    SectionTitle("Per day")
                    val max = r.perDay.maxOfOrNull { it.second.trackedMs }?.coerceAtLeast(1) ?: 1
                    r.perDay.forEach { (d, b) ->
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { anchor = d; range = 0 }.padding(vertical = 2.dp)) {
                            Text(d.dayOfMonth.toString().padStart(2, '0'), Modifier.width(28.dp), style = MaterialTheme.typography.labelMedium)
                            Row(Modifier.weight(1f).height(14.dp).clip(RoundedCornerShape(4.dp)).semantics { contentDescription = "$d: ${TimeUtil.formatDuration(b.trackedMs, false)} tracked" }) {
                                ClassCategory.entries.forEach { c ->
                                    val v = b.of(c)
                                    if (v > 0) Box(Modifier.weight(v.toFloat() / max).fillMaxHeight().background(categoryColor(c, t)))
                                }
                                val rest = max - b.trackedMs
                                if (rest > 0) Spacer(Modifier.weight(rest.toFloat() / max))
                            }
                            Text(TimeUtil.formatDuration(b.of(ClassCategory.PRODUCTIVE), false), Modifier.width(64.dp).padding(start = 6.dp), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }
    }
    val d = day
    if (d != null) {
        records?.let { c -> RecordsSheet(vm, d, c) { records = null } }
        if (allRecords) RecordsSheet(vm, d, null) { allRecords = false }
    }
}

// ------------------------------------------------------------------ streaks

@Composable
fun StreaksScreen(vm: MainViewModel, nav: NavHostController) {
    val streaks by remember { vm.db.streaks().observeAll() }.collectAsStateWithLifecycle(emptyList())
    val history by remember { vm.db.streaks().observeHistory() }.collectAsStateWithLifecycle(emptyList())
    val settings by vm.settings.collectAsStateWithLifecycle()
    var selected by remember { mutableStateOf(StreakType.DAILY_COMPLETION.name) }
    val labels by produceState(emptyMap<String, String>(), streaks) { value = streaks.associate { it.streakKey to vm.engine.streakLabel(it.streakKey) } }
    val t = DF.tokens
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            ScreenHeader("Streaks", nav)
            Text("Streaks update when you end a day, never just by opening the app.", style = MaterialTheme.typography.bodySmall, color = t.textSecondary)
        }
        if (streaks.isEmpty()) item { EmptyState("No streaks yet", "End your first day to start counting.") }
        items(streaks, key = { it.streakKey }) { s ->
            val total = s.totalSuccess + s.missed
            DFCard(onClick = { selected = s.streakKey }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(labels[s.streakKey] ?: s.streakKey, style = MaterialTheme.typography.titleMedium, fontWeight = if (selected == s.streakKey) FontWeight.Bold else FontWeight.Normal)
                        Text("Longest ${s.longest} · ${s.totalSuccess} successful · ${s.missed} missed · ${s.restDays} rest · consistency %.0f%%".format(TimeAccounting.percentInt(s.totalSuccess, total)), style = MaterialTheme.typography.bodySmall, color = t.textSecondary)
                        val next = settings?.streak?.milestones?.sorted()?.firstOrNull { it > s.current }
                        if (next != null) Text("Next milestone: $next days", style = MaterialTheme.typography.bodySmall, color = t.textSecondary)
                    }
                    Text("${s.current}🔥", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                }
            }
        }
        item {
            SectionTitle("Last 12 weeks · ${labels[selected] ?: ""}")
            val map = history.filter { it.streakKey == selected }.associateBy { it.date }
            val today = LocalDate.parse(vm.today())
            val start = today.minusWeeks(11).with(TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY))
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                for (w in 0 until 12) {
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        for (dIdx in 0 until 7) {
                            val date = start.plusDays((w * 7 + dIdx).toLong())
                            val h = map[date.toString()]
                            val color = when {
                                date.isAfter(today) -> MaterialTheme.colorScheme.background
                                h?.success == true -> t.success
                                h?.rest == true -> t.border
                                h != null -> t.error.copy(alpha = 0.6f)
                                else -> MaterialTheme.colorScheme.surfaceVariant
                            }
                            Box(Modifier.size(16.dp).clip(RoundedCornerShape(3.dp)).background(color).semantics {
                                contentDescription = "$date: " + when { h?.success == true -> "success"; h?.rest == true -> "rest day"; h != null -> "missed"; else -> "no record" }
                            })
                        }
                    }
                }
            }
            Text("Green = success · grey = rest day · red = missed", style = MaterialTheme.typography.bodySmall, color = t.textSecondary)
        }
    }
}

// ------------------------------------------------------------------ notifications

@Composable
fun NotificationHistoryScreen(vm: MainViewModel, nav: NavHostController) {
    val records by remember { vm.db.notificationRecords().observeRecent() }.collectAsStateWithLifecycle(emptyList())
    val settings by vm.settings.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item { ScreenHeader("Notification history", nav) { TextButton(onClick = { scope.launch { vm.db.notificationRecords().clear() } }) { Text("Clear", maxLines = 1, overflow = TextOverflow.Ellipsis) } } }
        if (records.isEmpty()) item { EmptyState("No notifications yet", "Alerts and notification actions appear here.") }
        items(records, key = { it.id }) { r ->
            Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Text(r.title, style = MaterialTheme.typography.bodyLarge)
                Text("${TimeUtil.dateOf(r.at, vm.time.zone())} ${TimeUtil.formatClock(r.at, vm.time.zone(), settings?.schedule?.use24h ?: false)} · ${r.event}${r.actionTaken?.let { " · action: $it" } ?: ""} · ${r.text}", style = MaterialTheme.typography.bodySmall, color = DF.tokens.textSecondary)
            }
            HorizontalDivider()
        }
    }
}

// ------------------------------------------------------------------ classifications

@Composable
fun ClassificationsScreen(vm: MainViewModel, nav: NavHostController) {
    val classes by vm.classifications.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<ActivityClassification?>(null) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            ScreenHeader("Task types", nav) {
                TextButton(onClick = { editing = ActivityClassification(id = "cls_" + newId(), name = "", colorHex = "#91A6A0", category = ClassCategory.OTHER, sortOrder = classes.size) }) { Text("Add", maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
            Text("Renaming never changes past statistics: records keep a stable ID. Idle is a system type for untracked time.", style = MaterialTheme.typography.bodySmall, color = DF.tokens.textSecondary)
        }
        items(classes.filter { it.id != SystemClassIds.EXCLUDED }, key = { it.id }) { c ->
            DFCard(onClick = { editing = c }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(20.dp).clip(RoundedCornerShape(50)).background(hex(c.colorHex, DF.tokens.personal)))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(c.name + if (!c.enabled) " (disabled)" else "", style = MaterialTheme.typography.titleMedium)
                        Text("${categoryLabel(c.category)} · ${c.defaultTimer.name.lowercase()} timer${if (c.countsForStreak) " · counts for streaks" else ""}${if (c.isSystem) " · system" else ""}", style = MaterialTheme.typography.bodySmall, color = DF.tokens.textSecondary)
                    }
                }
            }
        }
    }
    editing?.let { c ->
        var e by remember(c.id) { mutableStateOf(c) }
        val scope = rememberCoroutineScope()
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(if (c.name.isBlank()) "New type" else "Edit ${c.name}") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(e.name, { e = e.copy(name = it) }, label = { Text("Name", maxLines = 1, overflow = TextOverflow.Ellipsis) }, singleLine = true)
                    ColorField("Color", e.colorHex, { e = e.copy(colorHex = it) })
                    if (!c.isSystem) {
                        Text("Report group", style = MaterialTheme.typography.labelLarge)
                        ChipFlow {
                            ClassCategory.entries.filter { it != ClassCategory.IDLE }.forEach { cat ->
                                ChoiceChip(e.category == cat, categoryLabel(cat), { e = e.copy(category = cat) })
                            }
                        }
                    }
                    Text("Default timer", style = MaterialTheme.typography.labelLarge)
                    ChipFlow {
                        TimerType.entries.forEach { tt ->
                            val label = when (tt) {
                                TimerType.POMODORO -> "Pomodoro"
                                TimerType.COUNTDOWN -> "Countdown"
                                TimerType.STOPWATCH -> "Stopwatch"
                                else -> tt.name.lowercase().replaceFirstChar(Char::uppercase)
                            }
                            ChoiceChip(e.defaultTimer == tt, label, { e = e.copy(defaultTimer = tt) })
                        }
                    }
                    Text("Icon", style = MaterialTheme.typography.labelLarge)
                    ChipFlow {
                        IconChoices.forEach { (key, icon) ->
                            val sel = e.icon == key
                            val tint = hex(e.colorHex, DF.tokens.personal)
                            Box(
                                Modifier.size(44.dp).clip(RoundedCornerShape(12.dp))
                                    .background(if (sel) tint else tint.copy(alpha = 0.12f))
                                    .clickable { e = e.copy(icon = key) }
                                    .semantics { contentDescription = key + if (sel) ", selected" else "" },
                                contentAlignment = Alignment.Center,
                            ) { Icon(icon, null, tint = if (sel) Color.White else tint, modifier = Modifier.size(22.dp)) }
                        }
                    }
                    if (c.id != SystemClassIds.IDLE) SwitchRow("Enabled", e.enabled, { e = e.copy(enabled = it) })
                    SwitchRow("Counts toward streaks", e.countsForStreak, { e = e.copy(countsForStreak = it) })
                }
            },
            confirmButton = { TextButton(enabled = e.name.isNotBlank(), onClick = { scope.launch { vm.tasks.saveClassification(e) }; editing = null }) { Text("Save", maxLines = 1, overflow = TextOverflow.Ellipsis) } },
            dismissButton = { TextButton(onClick = { editing = null }) { Text("Cancel", maxLines = 1, overflow = TextOverflow.Ellipsis) } },
        )
    }
}

// ------------------------------------------------------------------ breaks

@Composable
fun BreaksScreen(vm: MainViewModel, nav: NavHostController) {
    val day by vm.openDay.collectAsStateWithLifecycle()
    val timer by vm.timer.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val breaks by produceState(emptyList<BreakSession>(), day, timer.version) { value = day?.let { vm.db.breaks().getForDay(it.id) }.orEmpty() }
    val use24 = settings?.schedule?.use24h ?: false
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            ScreenHeader("Breaks", nav)
            Text("Break time is recorded separately from productive time and never counts as idle. Scheduled breaks don't affect streaks.", style = MaterialTheme.typography.bodySmall, color = DF.tokens.textSecondary)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = day != null && timer.mode != TimerMode.BREAK, onClick = { vm.dialog = com.dailyfocus.app.ui.UiDialog.TakeBreak(timer.mode == TimerMode.TASK) }) { Text("Start a break", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                if (timer.mode == TimerMode.BREAK || (timer.mode == TimerMode.TASK && com.dailyfocus.app.domain.TimerMath.isBreakPhase(timer.phase))) {
                    OutlinedButton(onClick = { vm.endBreak(resumePrevious = true) }) { Text("End break", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
            }
            if (day == null) Text("Start the day to take breaks.", color = DF.tokens.textSecondary)
            SectionTitle("Today's breaks")
        }
        if (breaks.isEmpty()) item { Text("No breaks yet.", color = DF.tokens.textSecondary) }
        items(breaks, key = { it.id }) { b ->
            val actual = b.endedAt?.let { it - b.startedAt } ?: (vm.time.now() - b.startedAt)
            val over = (actual - b.plannedMs).coerceAtLeast(0)
            DFCard {
                Text(b.name, style = MaterialTheme.typography.titleMedium)
                Text(
                    "${TimeUtil.formatClock(b.startedAt, vm.time.zone(), use24)} – ${b.endedAt?.let { TimeUtil.formatClock(it, vm.time.zone(), use24) } ?: "now"} · planned ${TimeUtil.formatDuration(b.plannedMs, false)} · actual ${TimeUtil.formatDuration(actual, false)}" +
                        if (over > 60_000) " · over by ${TimeUtil.formatDuration(over, false)}" else "",
                    style = MaterialTheme.typography.bodySmall, color = if (over > 60_000) DF.tokens.warning else DF.tokens.textSecondary,
                )
            }
        }
    }
}

// ------------------------------------------------------------------ backup

@Composable
fun BackupScreen(vm: MainViewModel, nav: NavHostController) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val cfg = settings ?: return
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val sections = remember { mutableStateListOf(*BackupSection.entries.toTypedArray()) }
    var pending by remember { mutableStateOf<BackupFile?>(null) }
    var report by remember { mutableStateOf<ImportReport?>(null) }
    var busy by remember { mutableStateOf(false) }
    var mode by remember { mutableStateOf(RestoreMode.MERGE) }
    var includeSettings by remember { mutableStateOf(true) }
    var confirmFactory by remember { mutableStateOf(false) }
    val toDelete = remember { mutableStateListOf<BackupSection>() }
    var confirmDelete by remember { mutableStateOf(false) }
    val importSections = remember { mutableStateListOf<BackupSection>() }
    var confirmResetSettings by remember { mutableStateOf(false) }
    var historyTick by remember { mutableIntStateOf(0) }
    val history = remember(historyTick) { vm.backup.history() }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            busy = true
            runCatching { vm.backup.writeTo(uri, sections.toSet()) }.onSuccess { vm.message("Backup saved") }.onFailure { vm.message("Backup failed: ${it.message}") }
            busy = false
        }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            busy = true
            val text = runCatching { vm.backup.readUri(uri) }.getOrNull()
            if (text == null) vm.message("Couldn't read that file. Storage may be unavailable.")
            else when (val r = vm.backup.parse(text)) {
                is ParseResult.Invalid -> vm.message("Not imported: ${r.reason} Your data is unchanged.")
                is ParseResult.Ok -> pending = r.file
            }
            busy = false
        }
    }
    val folderLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) {
            runCatching { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
            vm.updateSettings { it.copy(backup = it.backup.copy(treeUri = uri.toString())) }
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ScreenHeader("Data: import, export & delete", nav)
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        DFCard {
            SectionTitle("Export")
            Text("Choose what to include:", style = MaterialTheme.typography.bodySmall)
            BackupSection.entries.forEach { s ->
                Row(Modifier.fillMaxWidth().clickable { if (s in sections) sections.remove(s) else sections.add(s) }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(s in sections, { v -> if (v) sections.add(s) else sections.remove(s) }); Text(s.label)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = sections.isNotEmpty(), onClick = { exportLauncher.launch(vm.backup.fileName()) }) { Text("Export JSON", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                OutlinedButton(onClick = { sections.clear(); sections.add(BackupSection.SETTINGS); exportLauncher.launch(vm.backup.fileName()) }) { Text("Settings only", maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
            OutlinedButton(onClick = { sections.clear(); sections.add(BackupSection.TEMPLATES); exportLauncher.launch(vm.backup.fileName()) }) { Text("Templates only", maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        DFCard {
            SectionTitle("Import")
            Text("A safety backup is always written before restoring. Damaged or unsupported files are rejected without touching your data.", style = MaterialTheme.typography.bodySmall, color = DF.tokens.textSecondary)
            Button(onClick = { importLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) }) { Text("Import JSON file…", maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        DFCard {
            SectionTitle("Automatic backup")
            SwitchRow("Back up automatically", cfg.features.autoBackup, { v -> vm.updateSettings { it.copy(features = it.features.copy(autoBackup = v)) } })
            Stepper("Every", cfg.backup.frequencyHours, { v -> vm.updateSettings { it.copy(backup = it.backup.copy(frequencyHours = v)) } }, step = 6, min = 6, max = 24 * 7, suffix = " h")
            Stepper("Keep", cfg.backup.retention, { v -> vm.updateSettings { it.copy(backup = it.backup.copy(retention = v)) } }, step = 1, min = 1, max = 60, suffix = " backups")
            Text("Backups are stored in app storage" + (if (cfg.backup.treeUri != null) " and copied to your chosen folder." else ". Choose a folder to also keep copies outside the app."), style = MaterialTheme.typography.bodySmall, color = DF.tokens.textSecondary)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { folderLauncher.launch(null) }) { Text(if (cfg.backup.treeUri == null) "Choose folder" else "Change folder") }
                OutlinedButton(onClick = { scope.launch { busy = true; runCatching { vm.backup.writeLocal() }.onSuccess { vm.message("Backup created"); historyTick++ }.onFailure { vm.message("Backup failed: ${it.message}") }; busy = false } }) { Text("Back up now", maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
            cfg.backup.lastBackupAt?.let { Text("Last backup: ${TimeUtil.dateOf(it, vm.time.zone())} ${TimeUtil.formatClock(it, vm.time.zone(), cfg.schedule.use24h)}", style = MaterialTheme.typography.bodySmall) }
        }
        DFCard {
            SectionTitle("Backup history")
            if (history.isEmpty()) Text("No backups in app storage yet.", color = DF.tokens.textSecondary)
            history.take(15).forEach { f ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(f.name, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = {
                        scope.launch {
                            when (val r = vm.backup.parse(f.readText())) {
                                is ParseResult.Ok -> pending = r.file
                                is ParseResult.Invalid -> vm.message(r.reason)
                            }
                        }
                    }) { Text("Restore") }
                }
            }
        }
        DFCard {
            SectionTitle("Delete data")
            Text("Choose what to delete. A safety backup is saved first, so you can restore it from Backup history.", style = MaterialTheme.typography.bodySmall, color = DF.tokens.textSecondary)
            BackupSection.entries.forEach { sct ->
                Row(Modifier.fillMaxWidth().clickable { if (sct in toDelete) toDelete.remove(sct) else toDelete.add(sct) }.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(sct in toDelete, { v -> if (v) toDelete.add(sct) else toDelete.remove(sct) })
                    Column(Modifier.weight(1f)) {
                        Text(if (sct == BackupSection.SETTINGS) "Reset settings to default" else sct.label, style = MaterialTheme.typography.bodyLarge)
                        Text(sct.detail, style = MaterialTheme.typography.bodySmall, color = DF.tokens.textSecondary)
                    }
                }
            }
            if (BackupSection.TASKS in toDelete && BackupSection.HISTORY !in toDelete) {
                Text("Note: deleting tasks also deletes their timer runs; recorded time stays as type totals.", style = MaterialTheme.typography.bodySmall, color = DF.tokens.warning)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    enabled = toDelete.isNotEmpty(), onClick = { confirmDelete = true },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
                    modifier = Modifier.weight(1f),
                ) { Icon(Icons.Filled.Delete, null); Spacer(Modifier.width(6.dp)); Text("Delete selected", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                OutlinedButton(
                    onClick = { confirmFactory = true }, modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) { Text("Delete everything", maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }
        Spacer(Modifier.height(32.dp))
    }

    pending?.let { file ->
        val available = remember(file) { file.contents() }
        LaunchedEffect(file) { importSections.clear(); importSections.addAll(available.keys) }
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text("Import backup") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("From ${file.applicationName}, exported ${file.exportedAt.take(19).replace('T', ' ')} (schema ${file.schemaVersion}, ${file.exportType}).")
                    Text("${file.tasks.size} tasks · ${file.timeIntervals.size} time records · ${file.dailyTemplates.size} templates · ${file.gymTemplates.size} routines", style = MaterialTheme.typography.bodySmall)
                    ChipFlow {
                        FilterChip(mode == RestoreMode.MERGE, { mode = RestoreMode.MERGE }, label = { Text("Merge", maxLines = 1, overflow = TextOverflow.Ellipsis) })
                        FilterChip(mode == RestoreMode.REPLACE, { mode = RestoreMode.REPLACE }, label = { Text("Replace all", maxLines = 1, overflow = TextOverflow.Ellipsis) })
                    }
                    Text(
                        if (mode == RestoreMode.MERGE) "Adds new records and updates older ones. Existing records are never silently overwritten; duplicates are skipped."
                        else "Deletes current data and restores the backup. A safety backup is created first.",
                        style = MaterialTheme.typography.bodySmall, color = if (mode == RestoreMode.REPLACE) MaterialTheme.colorScheme.error else DF.tokens.textSecondary,
                    )
                    Text("Import these parts:", style = MaterialTheme.typography.labelLarge)
                    available.forEach { (sct, count) ->
                        Row(Modifier.fillMaxWidth().clickable { if (sct in importSections) importSections.remove(sct) else importSections.add(sct) }, verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(sct in importSections, { v -> if (v) importSections.add(sct) else importSections.remove(sct) })
                            Text(sct.label + if (sct != BackupSection.SETTINGS) " ($count)" else "", modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (mode == RestoreMode.REPLACE && importSections.isNotEmpty()) Text(
                        "Replace deletes your current " + importSections.joinToString { it.label.lowercase() } + " before importing. Everything else is kept.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
                    )
                    Text("Running timers in the backup are not resumed; open days are closed at export time.", style = MaterialTheme.typography.bodySmall, color = DF.tokens.textSecondary)
                }
            },
            confirmButton = {
                TextButton(enabled = importSections.isNotEmpty(), onClick = {
                    val f = file
                    pending = null
                    scope.launch {
                        busy = true
                        runCatching { vm.backup.restore(f, mode, importSections.toSet()) }
                            .onSuccess { report = it; historyTick++ }
                            .onFailure { vm.message("Restore failed and was rolled back: ${it.message}") }
                        busy = false
                    }
                }) { Text("Restore") }
            },
            dismissButton = { TextButton(onClick = { pending = null }) { Text("Cancel", maxLines = 1, overflow = TextOverflow.Ellipsis) } },
        )
    }
    report?.let { r ->
        AlertDialog(
            onDismissRequest = { report = null },
            title = { Text("Restore finished") },
            text = {
                Column {
                    Text("Added ${r.added} · updated ${r.updated} · skipped ${r.skipped} · failed ${r.failed}")
                    if (r.settingsRestored) Text("Settings restored.")
                    r.safetyBackup?.let { Text("Safety backup: $it", style = MaterialTheme.typography.bodySmall) }
                    Spacer(Modifier.height(6.dp))
                    r.counts.filter { it.value.added + it.value.updated + it.value.skipped + it.value.failed > 0 }.forEach { (k, c) ->
                        Text("$k: +${c.added} ~${c.updated} =${c.skipped} ✗${c.failed}", style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = { TextButton(onClick = { report = null }) { Text("OK", maxLines = 1, overflow = TextOverflow.Ellipsis) } },
        )
    }
    if (confirmResetSettings) ConfirmDialog("Reset settings?", "All preferences return to defaults. Your name, app name and data are kept.", "Reset",
        onConfirm = { scope.launch { vm.backup.resetSettings(); vm.message("Settings reset") } }, onDismiss = { confirmResetSettings = false })
    if (confirmDelete) {
        var typed by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete selected data?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    toDelete.forEach { Text("• " + if (it == BackupSection.SETTINGS) "Reset settings" else it.label) }
                    Text("A safety backup is saved first. Type DELETE to confirm.", style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(typed, { typed = it }, singleLine = true)
                }
            },
            confirmButton = {
                TextButton(enabled = typed.trim().equals("DELETE", ignoreCase = true), onClick = {
                    confirmDelete = false
                    val chosen = toDelete.toSet()
                    scope.launch {
                        busy = true
                        runCatching { vm.backup.deleteData(chosen) }
                            .onSuccess { f -> toDelete.clear(); historyTick++; vm.message("Deleted" + (f?.let { ". Safety backup: ${it.name}" } ?: "")) }
                            .onFailure { vm.message("Delete failed, nothing was changed: ${it.message}") }
                        busy = false
                    }
                }) { Text("Delete", color = MaterialTheme.colorScheme.error, maxLines = 1) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel", maxLines = 1) } },
        )
    }
    if (confirmFactory) {
        var typed by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { confirmFactory = false },
            title = { Text("Factory reset") },
            text = {
                Column {
                    Text("This deletes all tasks, history, templates and settings. A safety backup is saved in app storage first. Type DELETE to confirm.")
                    OutlinedTextField(typed, { typed = it }, singleLine = true)
                }
            },
            confirmButton = {
                TextButton(enabled = typed.trim().equals("DELETE", ignoreCase = true), onClick = {
                    confirmFactory = false
                    scope.launch { val f = vm.backup.factoryReset(); vm.message("All data deleted" + (f?.let { ". Safety backup: ${it.name}" } ?: "")) }
                }) { Text("Delete everything", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmFactory = false }) { Text("Cancel", maxLines = 1, overflow = TextOverflow.Ellipsis) } },
        )
    }
}
