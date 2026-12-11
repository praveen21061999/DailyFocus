package com.dailyfocus.app.ui.screens

import android.app.Activity
import androidx.compose.ui.text.style.TextOverflow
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
import com.dailyfocus.app.ui.theme.classColor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@Composable
fun FocusScreen(vm: MainViewModel, nav: NavHostController) {
    val timer by vm.timer.collectAsStateWithLifecycle()
    val task by vm.activeTask.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val day by vm.openDay.collectAsStateWithLifecycle()
    val classes by vm.classifications.collectAsStateWithLifecycle()
    val now by vm.ticker.collectAsStateWithLifecycle(initialValue = vm.time.now())
    val cfg = settings ?: return
    val t = DF.tokens
    var fullScreen by remember { mutableStateOf(cfg.timer.fullScreenFocus) }
    var confirmComplete by remember { mutableStateOf(false) }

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
    val cls = classes.firstOrNull { it.id == task?.classificationId }
    val isBreak = timer.mode == TimerMode.BREAK || TimerMath.isBreakPhase(timer.phase)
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
        isBreak -> t.go
        timer.mode == TimerMode.WORKOUT -> t.gym
        else -> MaterialTheme.colorScheme.primary
    }
    val sessionsPlanned = if (timer.timerType == TimerType.POMODORO && cfg.timer.focusMin > 0) ((timer.taskPlannedMs / 60_000L + cfg.timer.focusMin - 1) / cfg.timer.focusMin).toInt().coerceAtLeast(1) else 0
    val sessionNow = timer.completedFocusCount + if (timer.phase == Phase.FOCUS) 1 else 0
    val caption = when {
        timer.paused -> "Paused · tap play to continue"
        snap.phaseOvertimeMs > 0 && isBreak -> "Break is over · back to work?"
        snap.phaseOvertimeMs > 0 -> "Planned time reached · overtime is tracked"
        timer.phase == Phase.FOCUS -> "Stay focused for ${cfg.timer.focusMin} minutes"
        timer.phase == Phase.SHORT_BREAK || timer.phase == Phase.LONG_BREAK -> "Take a break for ${TimeUtil.formatDuration(timer.phasePlannedMs, false)}"
        timer.phase == Phase.WORKOUT_REST -> "Rest, then start the next set"
        timer.mode == TimerMode.BREAK -> "Enjoy your break"
        else -> phaseName(timer)
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(t.spacing),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(if (timer.timerType == TimerType.POMODORO) "Pomodoro timer" else if (timer.mode == TimerMode.WORKOUT) "Workout" else "Focus", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            IconButton(onClick = { fullScreen = !fullScreen }) { Icon(if (fullScreen) Icons.Filled.FullscreenExit else Icons.Filled.Fullscreen, if (fullScreen) "Exit full screen" else "Full-screen focus") }
            IconButton(onClick = { nav.navigate("settings") }) { Icon(Icons.Filled.Settings, "Settings") }
        }
        // task header card
        DFCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (timer.mode == TimerMode.BREAK) CategoryIcon(null, size = 42.dp, iconName = "coffee", colorOverride = t.breakColor)
                else CategoryIcon(cls, size = 42.dp, iconName = task?.icon, colorOverride = task?.colorHex?.let { com.dailyfocus.app.ui.theme.hex(it, classColor(cls)) })
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    Text(if (timer.taskPlannedMs > 0) "${timer.taskPlannedMs / 60_000} mins" else phaseName(timer), style = MaterialTheme.typography.bodySmall, color = t.textSecondary)
                }
                if (sessionsPlanned > 0) Column(horizontalAlignment = Alignment.End) {
                    Text("$sessionNow/$sessionsPlanned", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Text("${cfg.timer.focusMin} mins", style = MaterialTheme.typography.bodySmall, color = t.textSecondary)
                }
            }
        }
        // ring with knob
        Box(Modifier.fillMaxWidth(if (fullScreen) 0.92f else 0.72f).aspectRatio(1f), contentAlignment = Alignment.Center) {
            val track = MaterialTheme.colorScheme.surfaceVariant
            val knob = MaterialTheme.colorScheme.surface
            Canvas(Modifier.fillMaxSize()) {
                val stroke = size.minDimension * 0.05f
                val inset = stroke
                val arcSize = Size(size.width - inset * 2, size.height - inset * 2)
                drawArc(track, 0f, 360f, false, Offset(inset, inset), arcSize, style = Stroke(stroke))
                drawArc(ringColor, -90f, 360f * progress, false, Offset(inset, inset), arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
                val angle = Math.toRadians((-90f + 360f * progress).toDouble())
                val r = arcSize.width / 2f
                val k = Offset(center.x + (r * kotlin.math.cos(angle)).toFloat(), center.y + (r * kotlin.math.sin(angle)).toFloat())
                drawCircle(ringColor, radius = stroke * 0.95f, center = k)
                drawCircle(knob, radius = stroke * 0.45f, center = k)
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite; contentDescription = "Timer $big, ${if (timer.paused) "paused" else "running"}" }) {
                Text(big, fontSize = if (fullScreen) 64.sp else 54.sp, fontWeight = FontWeight.Bold, color = if (snap.phaseOvertimeMs > 0) t.warning else MaterialTheme.colorScheme.onBackground)
                Text(if (sessionsPlanned > 0 && !isBreak) "$sessionNow of $sessionsPlanned sessions" else phaseName(timer), color = t.textSecondary, style = MaterialTheme.typography.bodyMedium)
            }
        }
        Text(caption, color = t.textSecondary, style = MaterialTheme.typography.bodyMedium)
        // primary controls: restart · play/pause · complete
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(28.dp)) {
            OutlinedIconButton(onClick = { vm.restartInterval() }, modifier = Modifier.size(52.dp)) { Icon(Icons.Filled.Replay, "Restart interval") }
            RoundAction(
                if (timer.paused) Icons.Filled.PlayArrow else Icons.Filled.Pause, if (timer.paused) "Resume" else "Pause",
                if (timer.paused) t.go else t.stop, { if (timer.paused) vm.resume() else vm.pause() }, size = 76.dp,
            )
            if (timer.mode == TimerMode.BREAK) OutlinedIconButton(onClick = { vm.endBreak(resumePrevious = true) }, modifier = Modifier.size(52.dp)) { Icon(Icons.Filled.Stop, "End break") }
            else OutlinedIconButton(onClick = { confirmComplete = true }, modifier = Modifier.size(52.dp)) { Icon(Icons.Filled.Check, if (timer.mode == TimerMode.WORKOUT) "Finish workout" else "Complete task") }
        }
        if (!fullScreen) {
            TimerControlsRow(vm, compact = false, showPrimary = false)
            if (timer.mode != TimerMode.BREAK) FocusSoundBar(vm, cfg.extras)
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
        if (timer.mode == TimerMode.WORKOUT && cfg.features.exerciseTracking) WorkoutPanel(vm, timer)
        if (!fullScreen && task != null && timer.mode != TimerMode.BREAK) ChecklistPanel(vm, task!!.id)
    }
    if (confirmComplete) ConfirmDialog(
        title = if (timer.mode == TimerMode.WORKOUT) "Finish workout?" else "Complete task?",
        text = "The timer stops and the time is saved to history. You can undo completion from the task page.",
        confirm = "Complete", onConfirm = { vm.complete() }, onDismiss = { confirmComplete = false },
    )
}

@Composable
private fun IdleFocus(vm: MainViewModel, nav: NavHostController, day: DaySession?) {
    val classes by vm.classifications.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val date = day?.date ?: vm.today()
    val tasks by remember(date) { vm.tasks.observeDate(date) }.collectAsStateWithLifecycle(emptyList())
    val pending = tasks.filter { it.status == TaskStatus.PENDING || it.status == TaskStatus.PAUSED }.sortedWith(compareBy({ it.plannedStartMin ?: Int.MAX_VALUE }, { it.sortOrder }))
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Focus", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            IconButton(onClick = { nav.navigate("settings") }) { Icon(Icons.Filled.Settings, "Settings") }
        }
        Text(
            if (day == null) "Start a task to begin. The day starts automatically." else if (day.state == DayState.PAUSED) "The day is paused." else "Nothing is running. Untracked time counts as idle.",
            color = DF.tokens.textSecondary,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (day?.state == DayState.ACTIVE && settings?.features?.breakManagement == true) OutlinedButton(onClick = { vm.dialog = UiDialog.TakeBreak(false) }) { Text("Take a break", maxLines = 1, overflow = TextOverflow.Ellipsis) }
            if (day == null) Button(onClick = { vm.startDay() }) { Text("Start Day", maxLines = 1, overflow = TextOverflow.Ellipsis) }
            if (day?.state == DayState.PAUSED) Button(onClick = { vm.resumeDay() }) { Text("Resume Day", maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        SectionHeader("Start a task")
        if (pending.isEmpty()) BigEmptyState(Icons.Filled.Timer, "Nothing to focus on", "Add a task to start a focus session.") { Button(onClick = { nav.navigate("task/new?date=$date") }) { Text("Add task", maxLines = 1, overflow = TextOverflow.Ellipsis) } }
        pending.forEach { tk ->
            TaskRow(tk, classes.firstOrNull { it.id == tk.classificationId }, settings?.schedule?.use24h ?: false, onClick = { nav.navigate("taskdetail/${tk.id}") }) {
                RoundAction(Icons.Filled.PlayArrow, "Start ${tk.name}", DF.tokens.go, { vm.startTask(tk.id) })
            }
        }
    }
}

/** Context-sensitive timer controls shared by the dashboard card and the focus screen. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TimerControlsRow(vm: MainViewModel, compact: Boolean, showPrimary: Boolean = true) {
    val timer by vm.timer.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val cfg = settings ?: return
    var confirmComplete by remember { mutableStateOf(false) }
    val isBreak = TimerMath.isBreakPhase(timer.phase) || timer.mode == TimerMode.BREAK
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (showPrimary) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (timer.paused) ControlButton(Icons.Filled.PlayArrow, "Resume", { vm.resume() }, Modifier.weight(1f))
            else ControlButton(Icons.Filled.Pause, "Pause", { vm.pause() }, Modifier.weight(1f))
            when {
                timer.mode == TimerMode.BREAK -> ControlButton(Icons.Filled.Stop, "End break", { vm.endBreak(resumePrevious = true) }, Modifier.weight(1f))
                timer.mode == TimerMode.WORKOUT && timer.phase == Phase.WORKOUT_REST -> ControlButton(Icons.Filled.SkipNext, "Skip rest", { vm.endBreak() }, Modifier.weight(1f))
                timer.mode == TimerMode.WORKOUT -> ControlButton(Icons.Filled.DoneAll, "Set done", { vm.completeSet() }, Modifier.weight(1f))
                isBreak -> ControlButton(Icons.Filled.SkipNext, if (timer.timerType == TimerType.POMODORO) "Skip break" else "End break", { vm.endBreak() }, Modifier.weight(1f))
                cfg.features.breakManagement -> ControlButton(Icons.Filled.Coffee, "Break", { vm.dialog = UiDialog.TakeBreak(true) }, Modifier.weight(1f))
            }
            if (timer.mode != TimerMode.BREAK) ControlButton(Icons.Filled.Check, if (timer.mode == TimerMode.WORKOUT) "Finish" else "Done", { confirmComplete = true }, Modifier.weight(1f), primary = true)
        }
        if (!compact) {
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
                run {
                    if (isBreak && timer.mode == TimerMode.TASK) AssistChip(onClick = { vm.endBreak() }, label = { Text("Skip break", maxLines = 1, overflow = TextOverflow.Ellipsis) }, leadingIcon = { Icon(Icons.Filled.SkipNext, null, Modifier.size(18.dp)) })
                    if (!isBreak && timer.mode == TimerMode.TASK && cfg.features.breakManagement) AssistChip(onClick = { vm.dialog = UiDialog.TakeBreak(true) }, label = { Text("Take a break", maxLines = 1, overflow = TextOverflow.Ellipsis) }, leadingIcon = { Icon(Icons.Filled.Coffee, null, Modifier.size(18.dp)) })
                }
                AssistChip(onClick = { vm.extend(5) }, label = { Text("+5 min", maxLines = 1, overflow = TextOverflow.Ellipsis) })
                AssistChip(onClick = { vm.extend(10) }, label = { Text("+10 min", maxLines = 1, overflow = TextOverflow.Ellipsis) })
                if (timer.mode == TimerMode.TASK && timer.timerType == TimerType.POMODORO && timer.phase == Phase.FOCUS && timer.phaseAlerted)
                    AssistChip(onClick = { vm.continueFocus() }, label = { Text("Next focus", maxLines = 1, overflow = TextOverflow.Ellipsis) })
                if (timer.mode == TimerMode.WORKOUT && timer.phase == Phase.WORKOUT) {
                    AssistChip(onClick = { vm.completeSet() }, label = { Text("Set done", maxLines = 1, overflow = TextOverflow.Ellipsis) })
                    AssistChip(onClick = { vm.startRest() }, label = { Text("Start rest", maxLines = 1, overflow = TextOverflow.Ellipsis) })
                }
                if (timer.mode == TimerMode.WORKOUT && timer.phase == Phase.WORKOUT_REST) AssistChip(onClick = { vm.endBreak() }, label = { Text("Skip rest", maxLines = 1, overflow = TextOverflow.Ellipsis) })
                if (timer.mode == TimerMode.TASK && timer.taskId != null) {
                    AssistChip(onClick = { vm.skipTask(timer.taskId!!) }, label = { Text("Skip task", maxLines = 1, overflow = TextOverflow.Ellipsis) })
                    AssistChip(onClick = { vm.run { vm.engine.pause(timer.executionId) }; vm.message("Paused. Reschedule the remaining work from the task's page.") }, label = { Text("Reschedule rest", maxLines = 1, overflow = TextOverflow.Ellipsis) })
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
