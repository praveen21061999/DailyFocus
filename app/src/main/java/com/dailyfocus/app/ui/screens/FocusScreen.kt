package com.dailyfocus.app.ui.screens

import android.app.Activity
import android.view.WindowManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import com.dailyfocus.app.core.TimeUtil
import com.dailyfocus.app.data.db.*
import com.dailyfocus.app.domain.TimerMath
import com.dailyfocus.app.ui.MainViewModel
import com.dailyfocus.app.ui.UiDialog
import com.dailyfocus.app.ui.components.*
import com.dailyfocus.app.ui.theme.DF
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@Composable
fun FocusScreen(vm: MainViewModel, nav: NavHostController) {
    val timer by vm.timer.collectAsStateWithLifecycle()
    val task by vm.activeTask.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val day by vm.openDay.collectAsStateWithLifecycle()
    val now by vm.ticker.collectAsStateWithLifecycle(initialValue = vm.time.now())
    val cfg = settings ?: return
    val t = DF.tokens
    var fullScreen by remember { mutableStateOf(cfg.timer.fullScreenFocus) }

    // Keep the screen awake while a timer runs, if enabled.
    val activity = LocalContext.current as? Activity
    DisposableEffect(cfg.timer.keepScreenOn, timer.mode) {
        if (cfg.timer.keepScreenOn && timer.mode != TimerMode.NONE) activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }

    if (timer.mode == TimerMode.NONE) {
        IdleFocus(vm, nav, day)
        return
    }
    val snap = TimerMath.snapshot(timer, now)
    val breakSession by produceState<BreakSession?>(null, timer.breakSessionId) { value = timer.breakSessionId?.let { vm.db.breaks().get(it) } }
    val title = when (timer.mode) {
        TimerMode.BREAK -> breakSession?.name ?: "Break"
        else -> task?.name ?: ""
    }
    val big = when {
        snap.phaseOvertimeMs > 0 -> "+" + TimeUtil.formatDuration(snap.phaseOvertimeMs)
        snap.phaseRemainingMs != null -> TimeUtil.formatDuration(snap.phaseRemainingMs)
        else -> TimeUtil.formatDuration(snap.phaseElapsedMs)
    }
    val progress = if (timer.phasePlannedMs > 0) (snap.phaseElapsedMs.toFloat() / timer.phasePlannedMs).coerceIn(0f, 1f) else ((snap.phaseElapsedMs / 1000) % 60) / 60f
    val ringColor = when {
        snap.phaseOvertimeMs > 0 -> t.warning
        TimerMath.isBreakPhase(timer.phase) || timer.mode == TimerMode.BREAK -> t.breakColor
        timer.mode == TimerMode.WORKOUT -> t.gym
        else -> MaterialTheme.colorScheme.primary
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(t.spacing),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                Text(phaseName(timer), color = t.textSecondary)
            }
            IconButton(onClick = { fullScreen = !fullScreen }) { Icon(if (fullScreen) Icons.Filled.FullscreenExit else Icons.Filled.Fullscreen, if (fullScreen) "Exit full screen" else "Full-screen focus") }
        }
        Box(Modifier.fillMaxWidth(if (fullScreen) 0.95f else 0.75f).aspectRatio(1f), contentAlignment = Alignment.Center) {
            val track = MaterialTheme.colorScheme.surfaceVariant
            Canvas(Modifier.fillMaxSize()) {
                val stroke = size.minDimension * 0.06f
                val inset = stroke / 2
                drawArc(track, 0f, 360f, false, Offset(inset, inset), Size(size.width - stroke, size.height - stroke), style = Stroke(stroke))
                drawArc(ringColor, -90f, 360f * progress, false, Offset(inset, inset), Size(size.width - stroke, size.height - stroke), style = Stroke(stroke, cap = StrokeCap.Round))
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite; contentDescription = "Timer $big, ${if (timer.paused) "paused" else "running"}" }) {
                Text(big, fontSize = if (fullScreen) 64.sp else 52.sp, fontWeight = FontWeight.Bold, color = if (snap.phaseOvertimeMs > 0) t.warning else MaterialTheme.colorScheme.onBackground)
                Text(if (timer.paused) "Paused" else if (snap.phaseOvertimeMs > 0) "Overtime" else if (snap.phaseRemainingMs != null) "remaining" else "elapsed", color = t.textSecondary)
            }
        }
        if (!fullScreen) {
            // Detail metrics
            val focusSoFar = (task?.focusMs ?: 0)
            DFCard {
                val rows = buildList {
                    add("Task elapsed" to TimeUtil.formatDuration(snap.taskElapsedMs))
                    if (timer.mode != TimerMode.BREAK) add("Focus recorded earlier" to TimeUtil.formatDuration(focusSoFar, false))
                    add("Current interval" to TimeUtil.formatDuration(snap.phaseElapsedMs))
                    if (timer.phasePlannedMs > 0) add("Interval planned" to TimeUtil.formatDuration(timer.phasePlannedMs, false))
                    if (timer.taskPlannedMs > 0 && timer.mode != TimerMode.BREAK) add("Task planned" to TimeUtil.formatDuration(timer.taskPlannedMs, false))
                    if (snap.pauseMs > 0) add("Paused for" to TimeUtil.formatDuration(snap.pauseMs))
                    if (timer.taskStartedAt > 0) add("Started at" to TimeUtil.formatClock(timer.taskStartedAt, vm.time.zone(), cfg.schedule.use24h))
                    if (timer.timerType == TimerType.POMODORO) add("Pomodoros completed" to timer.completedFocusCount.toString())
                    if (snap.phaseOvertimeMs > 0) add("Overtime" to TimeUtil.formatDuration(snap.phaseOvertimeMs))
                }
                rows.chunked(2).forEach { pair ->
                    Row(Modifier.fillMaxWidth()) {
                        pair.forEach { (l, v) ->
                            Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
                                Text(l, style = MaterialTheme.typography.labelSmall, color = t.textSecondary)
                                Text(v, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                            }
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
        TimerControlsRow(vm, compact = false)
        if (timer.mode == TimerMode.WORKOUT && cfg.features.exerciseTracking) WorkoutPanel(vm, timer)
        if (!fullScreen && task != null && timer.mode != TimerMode.BREAK) ChecklistPanel(vm, task!!.id)
    }
}

@Composable
private fun IdleFocus(vm: MainViewModel, nav: NavHostController, day: DaySession?) {
    val classes by vm.classifications.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val date = day?.date ?: vm.today()
    val tasks by remember(date) { vm.tasks.observeDate(date) }.collectAsStateWithLifecycle(emptyList())
    val pending = tasks.filter { it.status == TaskStatus.PENDING || it.status == TaskStatus.PAUSED }.sortedWith(compareBy({ it.plannedStartMin ?: Int.MAX_VALUE }, { it.sortOrder }))
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Focus", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        Text(
            if (day == null) "Start a task to begin. The day starts automatically." else if (day.state == DayState.PAUSED) "The day is paused." else "Nothing is running. Untracked time counts as idle.",
            color = DF.tokens.textSecondary,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (day?.state == DayState.ACTIVE && settings?.features?.breakManagement == true) OutlinedButton(onClick = { vm.dialog = UiDialog.TakeBreak(false) }) { Text("Take a break") }
            if (day == null) Button(onClick = { vm.startDay() }) { Text("Start Day") }
            if (day?.state == DayState.PAUSED) Button(onClick = { vm.resumeDay() }) { Text("Resume Day") }
        }
        SectionTitle("Start a task")
        if (pending.isEmpty()) EmptyState("No pending tasks", "Add a task to get started.") { Button(onClick = { nav.navigate("task/new?date=$date") }) { Text("Add task") } }
        pending.forEach { tk ->
            TaskRow(tk, classes.firstOrNull { it.id == tk.classificationId }, settings?.schedule?.use24h ?: false, onClick = { nav.navigate("taskdetail/${tk.id}") }) {
                FilledTonalIconButton(onClick = { vm.startTask(tk.id) }) { Icon(Icons.Filled.PlayArrow, "Start ${tk.name}") }
            }
        }
    }
}

/** Context-sensitive timer controls shared by the dashboard card and the focus screen. */
@Composable
fun TimerControlsRow(vm: MainViewModel, compact: Boolean) {
    val timer by vm.timer.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val cfg = settings ?: return
    var confirmComplete by remember { mutableStateOf(false) }
    val isBreak = TimerMath.isBreakPhase(timer.phase) || timer.mode == TimerMode.BREAK
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (timer.paused) Button(onClick = { vm.resume() }, Modifier.weight(1f)) { Icon(Icons.Filled.PlayArrow, null); Spacer(Modifier.width(4.dp)); Text("Resume") }
            else OutlinedButton(onClick = { vm.pause() }, Modifier.weight(1f)) { Icon(Icons.Filled.Pause, null); Spacer(Modifier.width(4.dp)); Text("Pause") }
            when {
                timer.mode == TimerMode.BREAK -> Button(onClick = { vm.endBreak(resumePrevious = true) }, Modifier.weight(1f)) { Text("End break") }
                timer.mode == TimerMode.WORKOUT && timer.phase == Phase.WORKOUT_REST -> Button(onClick = { vm.endBreak() }, Modifier.weight(1f)) { Text("Skip rest") }
                timer.mode == TimerMode.WORKOUT -> Button(onClick = { vm.completeSet() }, Modifier.weight(1f)) { Text("Set done") }
                isBreak -> Button(onClick = { vm.endBreak() }, Modifier.weight(1f)) { Text(if (timer.timerType == TimerType.POMODORO) "Skip break" else "End break") }
                cfg.features.breakManagement -> OutlinedButton(onClick = { vm.dialog = UiDialog.TakeBreak(true) }, Modifier.weight(1f)) { Icon(Icons.Filled.Coffee, null); Spacer(Modifier.width(4.dp)); Text("Break") }
            }
            if (timer.mode != TimerMode.BREAK) Button(onClick = { confirmComplete = true }, Modifier.weight(1f)) { Icon(Icons.Filled.Check, null); Spacer(Modifier.width(4.dp)); Text(if (timer.mode == TimerMode.WORKOUT) "Finish" else "Complete") }
        }
        if (!compact) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AssistChip(onClick = { vm.extend(5) }, label = { Text("+5 min") })
                AssistChip(onClick = { vm.extend(10) }, label = { Text("+10 min") })
                AssistChip(onClick = { vm.restartInterval() }, label = { Text("Restart interval") })
                if (timer.mode == TimerMode.TASK && timer.timerType == TimerType.POMODORO && timer.phase == Phase.FOCUS && timer.phaseAlerted)
                    AssistChip(onClick = { vm.continueFocus() }, label = { Text("Next focus") })
            }
            if (timer.mode == TimerMode.WORKOUT && timer.phase == Phase.WORKOUT) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AssistChip(onClick = { vm.startRest() }, label = { Text("Start rest") })
            }
            if (timer.mode == TimerMode.TASK && timer.taskId != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { vm.skipTask(timer.taskId!!) }) { Text("Skip task") }
                    TextButton(onClick = { vm.run { vm.engine.pause(timer.executionId) }; vm.message("Paused. Reschedule the remaining work from the task's page.") }) { Text("Reschedule remaining…") }
                }
            }
        }
    }
    if (confirmComplete) ConfirmDialog(
        title = if (timer.mode == TimerMode.WORKOUT) "Finish workout?" else "Complete task?",
        text = "The timer stops and the time is saved to history. You can undo completion from the task page.",
        confirm = "Complete", onConfirm = { vm.complete() }, onDismiss = { confirmComplete = false },
    )
}

@Composable
private fun WorkoutPanel(vm: MainViewModel, timer: ActiveTimerState) {
    val id = timer.workoutSessionId ?: return
    val session by remember(id) { vm.db.workouts().observeSession(id) }.collectAsStateWithLifecycle(null)
    val exercises by remember(id) { vm.db.workouts().observeExecutions(id) }.collectAsStateWithLifecycle(emptyList())
    val t = DF.tokens
    val ws = session ?: return
    DFCard {
        SectionTitle("Workout")
        val cur = exercises.getOrNull(ws.currentExerciseIndex)
        if (cur != null) {
            Text("Current: ${cur.name}", style = MaterialTheme.typography.titleMedium)
            Text("Set ${minOf(ws.currentSet, cur.setsPlanned)} of ${cur.setsPlanned} · ${cur.reps} reps${cur.weight?.let { " · $it kg" } ?: ""} · ${cur.setsPlanned - cur.setsDone} sets left", color = t.textSecondary)
        } else if (exercises.isNotEmpty()) {
            Text("All exercises done. Finish the workout when ready.", color = t.success)
        } else {
            Text("No exercise list for this workout. Track it as a timed session.", color = t.textSecondary)
        }
        Spacer(Modifier.height(8.dp))
        exercises.forEach { e ->
            Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = e.completed, onCheckedChange = { if (!e.completed) vm.completeExercise(e.id) })
                Column(Modifier.weight(1f)) {
                    Text(e.name, style = MaterialTheme.typography.bodyLarge)
                    Text("${e.setsDone}/${e.setsPlanned} sets · ${e.reps} reps", style = MaterialTheme.typography.bodySmall, color = t.textSecondary)
                }
            }
        }
    }
}

@Composable
fun ChecklistPanel(vm: MainViewModel, taskId: String) {
    val items by remember(taskId) { vm.tasks.observeChecklist(taskId) }.collectAsStateWithLifecycle(emptyList())
    if (items.isEmpty()) return
    val scope = rememberCoroutineScope()
    DFCard {
        SectionTitle("Checklist")
        items.forEach { c ->
            Row(Modifier.fillMaxWidth().clickable { scope.launchSafe { vm.tasks.setChecklistItem(c.copy(done = !c.done)) } }, verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = c.done, onCheckedChange = { v -> scope.launchSafe { vm.tasks.setChecklistItem(c.copy(done = v)) } })
                Text(c.text)
            }
        }
    }
}

fun CoroutineScope.launchSafe(block: suspend () -> Unit) = launch { runCatching { block() } }
