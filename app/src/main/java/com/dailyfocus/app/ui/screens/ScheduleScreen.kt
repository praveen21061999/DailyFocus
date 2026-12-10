package com.dailyfocus.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import com.dailyfocus.app.core.TimeUtil
import com.dailyfocus.app.data.db.*
import com.dailyfocus.app.data.repo.ScheduleSnapshot
import com.dailyfocus.app.domain.ScheduleIssue
import com.dailyfocus.app.domain.Scheduler
import com.dailyfocus.app.ui.MainViewModel
import com.dailyfocus.app.ui.components.*
import com.dailyfocus.app.ui.theme.DF
import com.dailyfocus.app.ui.theme.classColor
import com.dailyfocus.app.ui.theme.hex
import kotlinx.coroutines.launch

@Composable
fun ScheduleScreen(vm: MainViewModel, nav: NavHostController, externalDate: String? = null) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val cfg = settings ?: return
    var localDate by rememberSaveable { mutableStateOf(vm.today()) }
    val date = externalDate ?: localDate
    val embedded = externalDate != null
    var arrange by rememberSaveable { mutableStateOf(false) }
    val tasks by remember(date) { vm.tasks.observeDate(date) }.collectAsStateWithLifecycle(emptyList())
    val day by remember(date) { vm.db.days().observeByDate(date) }.collectAsStateWithLifecycle(null)
    val classes by vm.classifications.collectAsStateWithLifecycle()
    val now by vm.ticker.collectAsStateWithLifecycle(initialValue = vm.time.now())
    val scope = rememberCoroutineScope()
    val undo = remember { mutableStateListOf<List<ScheduleSnapshot>>() }
    var editing by remember { mutableStateOf<TaskEntity?>(null) }
    val issues by produceState<List<ScheduleIssue>>(emptyList(), tasks) { value = vm.tasks.validateDay(date) }
    val use24 = cfg.schedule.use24h
    val dayStart = day?.plannedStartMin ?: cfg.schedule.dayStartMin
    val dayEnd = day?.plannedEndMin ?: cfg.schedule.dayEndMin
    val isToday = date == vm.today()
    val nowMin = TimeUtil.minuteOfDay(now, vm.time.zone())

    fun pushUndo() { undo.add(vm.tasks.snapshot(tasks)); if (undo.size > 20) undo.removeAt(0) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(if (embedded) 0.dp else 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (!embedded) Text("Schedule", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            else Spacer(Modifier.weight(1f))
            IconButton(enabled = undo.isNotEmpty(), onClick = { val snap = undo.removeAt(undo.lastIndex); scope.launch { vm.tasks.restore(snap); vm.message("Change undone") } }) {
                Icon(Icons.AutoMirrored.Filled.Undo, "Undo schedule change")
            }
        }
        if (!embedded) DateBar(date, vm.today()) { localDate = it }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            FilterChip(!arrange, { arrange = false }, label = { Text("Timeline", maxLines = 1, overflow = TextOverflow.Ellipsis) })
            if (cfg.features.dragAndDrop && cfg.features.flexibleScheduling) FilterChip(arrange, { arrange = true }, label = { Text("Arrange flexible", maxLines = 1, overflow = TextOverflow.Ellipsis) })
            Spacer(Modifier.weight(1f))
            if (cfg.features.flexibleScheduling && cfg.features.autoRescheduling) TextButton(onClick = {
                pushUndo(); scope.launch { val p = vm.tasks.reflow(date); vm.message(if (p?.overflow?.isNotEmpty() == true) "${p.overflow.size} task(s) don't fit before day end" else "Flexible tasks rescheduled") }
            }) { Text(if (isToday) "Reflow from now" else "Reflow") }
        }
        Text("Day ${TimeUtil.formatMinuteOfDay(dayStart, use24)} – ${TimeUtil.formatMinuteOfDay(dayEnd, use24)}", style = MaterialTheme.typography.bodySmall, color = DF.tokens.textSecondary)

        if (issues.isNotEmpty() && cfg.schedule.conflictWarnings) {
            Card(colors = CardDefaults.cardColors(containerColor = DF.tokens.warning.copy(alpha = 0.12f))) {
                Column(Modifier.padding(12.dp)) {
                    Text("⚠ ${issues.size} schedule issue(s)", fontWeight = FontWeight.SemiBold)
                    issues.take(5).forEach { Text("• ${it.message}", style = MaterialTheme.typography.bodySmall) }
                    Text("Tap a task to change its time or duration, move it, or reschedule it.", style = MaterialTheme.typography.bodySmall, color = DF.tokens.textSecondary)
                }
            }
        }

        if (arrange) {
            val movable = tasks.filter { it.scheduleType == ScheduleType.FLEXIBLE && !it.locked && (it.status == TaskStatus.PENDING || it.status == TaskStatus.PAUSED) }.sortedBy { it.sortOrder }
            Text("Long-press a task and drag to change the order. Times are recalculated around fixed and locked tasks; active and finished tasks never move.", style = MaterialTheme.typography.bodySmall, color = DF.tokens.textSecondary)
            if (movable.isEmpty()) EmptyState("Nothing to arrange", "Only pending flexible tasks that aren't locked can be reordered.")
            ReorderableColumn(movable, keyOf = { it.id }, onMove = { newOrder ->
                pushUndo()
                scope.launch {
                    val p = vm.tasks.reorderFlexible(date, newOrder.map { it.id })
                    if (p?.overflow?.isNotEmpty() == true) vm.message("${p.overflow.size} task(s) no longer fit before day end")
                }
            }) { item, dragging, handle ->
                Box(Modifier.padding(vertical = 4.dp)) {
                    TaskRow(item, classes.firstOrNull { it.id == item.classificationId }, use24, onClick = { editing = item }, leading = { DragHandle(handle) })
                }
            }
        } else {
            val open = tasks.filter { it.status != TaskStatus.RESCHEDULED }
            val scheduled = open.filter { it.plannedStartMin != null }.sortedBy { it.plannedStartMin }
            val unscheduled = open.filter { it.plannedStartMin == null }
            var cursor = dayStart
            var nowShown = !isToday
            scheduled.forEach { t ->
                val s = t.plannedStartMin!!
                val e = t.plannedEndMin ?: (s + t.durationMin)
                if (!nowShown && nowMin < s) { NowMarker(nowMin, use24); nowShown = true }
                if (s > cursor) FreeGap(cursor, s, use24)
                TimelineBlock(t, classes.firstOrNull { it.id == t.classificationId }, use24, highlight = isToday && nowMin in s until e) { editing = t }
                cursor = maxOf(cursor, e)
            }
            if (!nowShown) NowMarker(nowMin, use24)
            if (cursor < dayEnd) FreeGap(cursor, dayEnd, use24)
            if (unscheduled.isNotEmpty()) {
                SectionTitle("Unscheduled")
                unscheduled.forEach { t -> TaskRow(t, classes.firstOrNull { it.id == t.classificationId }, use24, onClick = { editing = t }) }
            }
            if (open.isEmpty()) EmptyState("Empty day", "Add tasks or apply a day template.") { Button(onClick = { nav.navigate("task/new?date=$date") }) { Text("Add task", maxLines = 1, overflow = TextOverflow.Ellipsis) } }
        }
        Spacer(Modifier.height(48.dp))
    }

    editing?.let { t -> BlockEditor(vm, t, onBefore = { pushUndo() }) { editing = null } }
}

@Composable
private fun NowMarker(nowMin: Int, use24: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text("Now ${TimeUtil.formatMinuteOfDay(nowMin, use24)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
        Spacer(Modifier.width(6.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.error, thickness = 2.dp)
    }
}

@Composable
private fun FreeGap(from: Int, to: Int, use24: Boolean) {
    if (to - from < 5) return
    Row(Modifier.fillMaxWidth().padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Free · ${TimeUtil.formatMinuteOfDay(from, use24)}–${TimeUtil.formatMinuteOfDay(to, use24)} (${minutesLabel(to - from)})", style = MaterialTheme.typography.labelMedium, color = DF.tokens.textSecondary)
    }
}

@Composable
private fun TimelineBlock(t: TaskEntity, cls: ActivityClassification?, use24: Boolean, highlight: Boolean, onClick: () -> Unit) {
    val color = t.colorHex?.let { hex(it, classColor(cls)) } ?: classColor(cls)
    val s = t.plannedStartMin!!
    val e = t.plannedEndMin ?: (s + t.durationMin)
    val height = (e - s).coerceIn(30, 180).dp * 0.6f + 36.dp
    Row(Modifier.fillMaxWidth().height(height)) {
        Column(Modifier.width(64.dp)) {
            Text(TimeUtil.formatMinuteOfDay(s, use24), style = MaterialTheme.typography.labelMedium)
            Spacer(Modifier.weight(1f))
            Text(TimeUtil.formatMinuteOfDay(e, use24), style = MaterialTheme.typography.labelSmall, color = DF.tokens.textSecondary)
        }
        Card(
            onClick = onClick, modifier = Modifier.fillMaxSize(),
            colors = CardDefaults.cardColors(containerColor = color.copy(alpha = if (t.status in Scheduler.terminal) 0.12f else 0.22f)),
            border = if (highlight) androidx.compose.foundation.BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
        ) {
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.width(5.dp).fillMaxHeight().clip(RoundedCornerShape(2.dp)).background(color))
                Column(Modifier.padding(10.dp).weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(t.name, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f, fill = false))
                        if (t.scheduleType == ScheduleType.FIXED) Icon(Icons.Filled.PushPin, "Fixed", Modifier.size(14.dp).padding(start = 4.dp))
                        if (t.locked) Icon(Icons.Filled.Lock, "Locked", Modifier.size(14.dp).padding(start = 4.dp))
                    }
                    Text("${minutesLabel(e - s)} · ${cls?.name ?: ""}", style = MaterialTheme.typography.bodySmall)
                    StatusChip(t.status)
                }
            }
        }
    }
}

/** Move / resize / lock a block. Fixed tasks need confirmation and conflict checks. */
@Composable
private fun BlockEditor(vm: MainViewModel, t: TaskEntity, onBefore: () -> Unit, onDismiss: () -> Unit) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val use24 = settings?.schedule?.use24h ?: false
    val scope = rememberCoroutineScope()
    var start by remember { mutableStateOf(t.plannedStartMin) }
    var duration by remember { mutableIntStateOf(t.durationMin) }
    var conflicts by remember { mutableStateOf<List<TaskEntity>?>(null) }
    var confirmFixed by remember { mutableStateOf(false) }
    val editable = t.status !in Scheduler.terminal && t.status != TaskStatus.IN_PROGRESS && t.status != TaskStatus.ON_BREAK

    fun apply() {
        scope.launch {
            onBefore()
            if (vm.tasks.setTime(t.id, start, duration)) vm.message("Updated") else vm.message("Active or finished tasks can't be moved.")
            onDismiss()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t.name) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!editable) Text("This task is ${t.status.name.lowercase().replace('_', ' ')} and can't be moved.", color = DF.tokens.textSecondary)
                else {
                    if (t.scheduleType == ScheduleType.FIXED) Text("Fixed task: moving it needs confirmation.", style = MaterialTheme.typography.bodySmall, color = DF.tokens.warning)
                    TimeField("Start", start, use24, { start = it }, allowClear = t.scheduleType == ScheduleType.FLEXIBLE)
                    Stepper("Duration", duration, { duration = it }, step = 5, min = 5, max = 24 * 60, suffix = " min")
                    SwitchRow("Locked", t.locked, { v -> scope.launch { vm.tasks.setLocked(t.id, v) } })
                    conflicts?.let { c ->
                        if (c.isNotEmpty()) Text("Overlaps: " + c.joinToString { it.name }, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        },
        confirmButton = {
            if (editable) TextButton(onClick = {
                scope.launch {
                    val s = start
                    val c = if (s != null) vm.tasks.conflictsAt(t.id, t.date, s, duration) else emptyList()
                    val acknowledged = conflicts?.isNotEmpty() == true
                    conflicts = c
                    if (t.scheduleType == ScheduleType.FIXED && (s != t.plannedStartMin || duration != t.durationMin)) confirmFixed = true
                    else if (c.isEmpty() || acknowledged) apply()
                }
            }) { Text(if (conflicts?.isNotEmpty() == true) "Save anyway" else "Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close", maxLines = 1, overflow = TextOverflow.Ellipsis) } },
    )
    if (confirmFixed) ConfirmDialog(
        "Move fixed task?",
        "\"${t.name}\" is a fixed-time task." + (conflicts?.takeIf { it.isNotEmpty() }?.let { " It will overlap: ${it.joinToString { x -> x.name }}." } ?: ""),
        "Move", onConfirm = { apply() }, onDismiss = { confirmFixed = false },
    )
}
