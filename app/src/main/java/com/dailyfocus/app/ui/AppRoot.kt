package com.dailyfocus.app.ui

import androidx.compose.foundation.background
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.dailyfocus.app.core.TimeUtil
import com.dailyfocus.app.data.db.*
import com.dailyfocus.app.domain.TimerMath
import com.dailyfocus.app.engine.EndDisposition
import com.dailyfocus.app.ui.screens.*
import com.dailyfocus.app.ui.theme.DF

private data class Tab(val route: String, val label: String, val icon: ImageVector)

private val tabs = listOf(
    Tab("dashboard", "Home", Icons.Filled.Home),
    Tab("tasks", "Tasks", Icons.Filled.Checklist),
    Tab("add", "Add", Icons.Filled.Add),
    Tab("focus", "Focus", Icons.Filled.Timer),
    Tab("reports", "Stats", Icons.Filled.BarChart),
)

@Composable
fun AppRoot(vm: MainViewModel, pendingRoute: MutableState<String?>) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val s = settings ?: return
    if (!s.onboardingDone) {
        OnboardingScreen(vm)
        return
    }
    val nav = rememberNavController()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(Unit) { vm.messages.collect { snackbar.showSnackbar(it) } }
    LaunchedEffect(Unit) { vm.checkAchievements() }
    LaunchedEffect(pendingRoute.value) {
        val r = pendingRoute.value ?: return@LaunchedEffect
        pendingRoute.value = null
        kotlinx.coroutines.delay(150)
        if (r == "endday") { nav.navigate("dashboard") { launchSingleTop = true }; vm.requestEndDay() }
        else if (r == "startnext") { nav.navigateTab("focus"); vm.startNextTask() }
        else if (r == "task/new") nav.navigate("task/new?date=${vm.today()}")
        else {
            // Only known in-app routes are accepted from outside intents (the activity is exported for shortcuts).
            val known = setOf("dashboard", "tasks", "focus", "reports", "settings", "habits", "review", "achievements", "templates", "streaks", "notifications", "backup", "tutorial", "schedule")
            if (r in known || r.startsWith("task/") || r.startsWith("taskdetail/")) runCatching { nav.navigate(r) { launchSingleTop = true } }
        }
    }
    LaunchedEffect(s.tutorialDone) {
        if (!s.tutorialDone) {
            kotlinx.coroutines.delay(300) // let the NavHost attach its graph first
            runCatching { nav.navigate("tutorial") { launchSingleTop = true } }
        }
    }
    val backStack by nav.currentBackStackEntryAsState()
    val current = backStack?.destination?.route
    val timer by vm.timer.collectAsStateWithLifecycle()

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            if (current != "tutorial") Column {
                if (timer.mode != TimerMode.NONE && current != "focus" && s.timer.miniTimer) MiniTimerBar(vm) { nav.navigateTab("focus") }
                NavigationBar(containerColor = MaterialTheme.colorScheme.surface, tonalElevation = 0.dp) {
                    tabs.forEach { t ->
                        if (t.route == "add") {
                            NavigationBarItem(
                                selected = false,
                                onClick = { nav.navigate("task/new?date=${vm.today()}") },
                                icon = {
                                    Box(Modifier.size(48.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary), contentAlignment = Alignment.Center) {
                                        Icon(Icons.Filled.Add, contentDescription = "Add task", tint = MaterialTheme.colorScheme.onPrimary)
                                    }
                                },
                                colors = NavigationBarItemDefaults.colors(indicatorColor = Color.Transparent),
                            )
                        } else {
                            NavigationBarItem(
                                selected = current == t.route || (t.route == "tasks" && current == "schedule"),
                                onClick = { nav.navigateTab(t.route) },
                                icon = { Icon(t.icon, contentDescription = null) },
                                label = { Text(t.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            )
                        }
                    }
                }
            }
        },
    ) { padding ->
        val anim = s.appearance.animations
        val tabRoutes = setOf("dashboard", "tasks", "focus", "reports")
        NavHost(
            nav, startDestination = "dashboard", modifier = Modifier.padding(padding).fillMaxSize().background(MaterialTheme.colorScheme.background),
            enterTransition = {
                if (!anim) EnterTransition.None
                else if (targetState.destination.route in tabRoutes && initialState.destination.route in tabRoutes) fadeIn(tween(220)) + scaleIn(tween(220), initialScale = 0.97f)
                else slideIntoContainer(AnimatedContentTransitionScope.SlideDirection.Start, tween(300)) + fadeIn(tween(300))
            },
            exitTransition = {
                if (!anim) ExitTransition.None
                else if (targetState.destination.route in tabRoutes && initialState.destination.route in tabRoutes) fadeOut(tween(180))
                else slideOutOfContainer(AnimatedContentTransitionScope.SlideDirection.Start, tween(300), targetOffset = { it / 4 }) + fadeOut(tween(300))
            },
            popEnterTransition = {
                if (!anim) EnterTransition.None
                else slideIntoContainer(AnimatedContentTransitionScope.SlideDirection.End, tween(300), initialOffset = { it / 4 }) + fadeIn(tween(300))
            },
            popExitTransition = {
                if (!anim) ExitTransition.None
                else slideOutOfContainer(AnimatedContentTransitionScope.SlideDirection.End, tween(300)) + fadeOut(tween(300))
            },
        ) {
            composable("tutorial") { TutorialScreen(vm, nav) }
            composable("habits") { HabitsScreen(vm, nav) }
            composable("achievements") { AchievementsScreen(vm, nav) }
            composable("review") { WeeklyReviewScreen(vm, nav) }
            composable("dashboard") { DashboardScreen(vm, nav) }
            composable("tasks") { TasksScreen(vm, nav) }
            composable("schedule") { ScheduleScreen(vm, nav) }
            composable("focus") { FocusScreen(vm, nav) }
            composable("settings") { SettingsScreen(vm, nav) }
            composable(
                "task/{id}?date={date}",
                arguments = listOf(navArgument("id") { type = NavType.StringType }, navArgument("date") { type = NavType.StringType; nullable = true; defaultValue = null }),
            ) { e -> TaskEditScreen(vm, nav, e.arguments?.getString("id") ?: "new", e.arguments?.getString("date")) }
            composable("taskdetail/{id}") { e -> TaskDetailScreen(vm, nav, e.arguments?.getString("id").orEmpty()) }
            composable("templates") { TemplatesScreen(vm, nav) }
            composable("template/{id}") { e -> TemplateEditScreen(vm, nav, e.arguments?.getString("id") ?: "new") }
            composable("gym") { GymTemplatesScreen(vm, nav) }
            composable("gymtemplate/{id}") { e -> GymTemplateEditScreen(vm, nav, e.arguments?.getString("id") ?: "new") }
            composable("reports") { ReportsScreen(vm, nav) }
            composable("streaks") { StreaksScreen(vm, nav) }
            composable("notifications") { NotificationHistoryScreen(vm, nav) }
            composable("backup") { BackupScreen(vm, nav) }
            composable("classifications") { ClassificationsScreen(vm, nav) }
            composable("history") { HistoryScreen(vm, nav) }
            composable("breaks") { BreaksScreen(vm, nav) }
            composable("recurring") { RecurringScreen(vm, nav) }
        }
    }
    GlobalDialogs(vm, nav)
}

fun NavHostController.navigateTab(route: String) {
    navigate(route) {
        popUpTo("dashboard") { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

@Composable
fun MiniTimerBar(vm: MainViewModel, onOpen: () -> Unit) {
    val timer by vm.timer.collectAsStateWithLifecycle()
    val task by vm.activeTask.collectAsStateWithLifecycle()
    val now by vm.ticker.collectAsStateWithLifecycle(initialValue = vm.time.now())
    val snap = TimerMath.snapshot(timer, now)
    val label = when (timer.mode) {
        TimerMode.BREAK -> "Break"
        TimerMode.WORKOUT -> if (timer.phase == Phase.WORKOUT_REST) "Rest · ${task?.name.orEmpty()}" else task?.name.orEmpty()
        else -> (if (TimerMath.isBreakPhase(timer.phase)) "Break · " else "") + task?.name.orEmpty()
    }
    val value = when {
        snap.phaseOvertimeMs > 0 -> "+" + TimeUtil.formatDuration(snap.phaseOvertimeMs)
        snap.phaseRemainingMs != null -> TimeUtil.formatDuration(snap.phaseRemainingMs)
        else -> TimeUtil.formatDuration(snap.phaseElapsedMs)
    }
    Surface(
        color = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary,
        shape = androidx.compose.foundation.shape.RoundedCornerShape(18.dp),
        shadowElevation = 6.dp,
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(horizontal = 16.dp, vertical = 8.dp)
                .semantics(mergeDescendants = true) { contentDescription = "Active timer: $label, $value. Open focus screen." },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(if (timer.paused) Icons.Filled.PauseCircle else Icons.Filled.Timer, null)
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1)
                Text(if (timer.paused) "Paused" else if (snap.phaseOvertimeMs > 0) "Overtime" else "Running", style = MaterialTheme.typography.labelSmall)
            }
            Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            IconButton(onClick = { if (timer.paused) vm.resume() else vm.pause() }) {
                Icon(if (timer.paused) Icons.Filled.PlayArrow else Icons.Filled.Pause, if (timer.paused) "Resume" else "Pause")
            }
        }
    }
}

@Composable
fun GlobalDialogs(vm: MainViewModel, nav: NavHostController) {
    val d = vm.dialog ?: return
    val dismiss = { vm.dialog = null }
    val settings by vm.settings.collectAsStateWithLifecycle()
    val use24 = settings?.schedule?.use24h ?: false
    when (d) {
        is UiDialog.SwitchTask -> AlertDialog(
            onDismissRequest = dismiss,
            title = { Text("Another task is running") },
            text = { Text("\"${d.activeName}\" is active. Only one task can run at a time. Pause it and start the new task?") },
            confirmButton = { TextButton(onClick = { dismiss(); vm.startTask(d.requestedTaskId, switch = true) }) { Text("Switch task", maxLines = 1, overflow = TextOverflow.Ellipsis) } },
            dismissButton = { TextButton(onClick = dismiss) { Text("Keep current", maxLines = 1, overflow = TextOverflow.Ellipsis) } },
        )
        UiDialog.ResumeDayFirst -> AlertDialog(
            onDismissRequest = dismiss, title = { Text("Day is paused") },
            text = { Text("Resume the day to continue tracking. Your previous timer state will be restored.") },
            confirmButton = { TextButton(onClick = { dismiss(); vm.resumeDay() }) { Text("Resume Day", maxLines = 1, overflow = TextOverflow.Ellipsis) } },
            dismissButton = { TextButton(onClick = dismiss) { Text("Cancel", maxLines = 1, overflow = TextOverflow.Ellipsis) } },
        )
        is UiDialog.ChooseTemplate -> AlertDialog(
            onDismissRequest = dismiss, title = { Text("Choose a template") },
            text = {
                Column {
                    Text("Several templates are assigned to this day.", style = MaterialTheme.typography.bodyMedium)
                    d.templates.forEach { t ->
                        TextButton(onClick = { dismiss(); vm.startDay(t.id) }) { Text(t.name, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    }
                }
            },
            confirmButton = {}, dismissButton = { TextButton(onClick = dismiss) { Text("Cancel", maxLines = 1, overflow = TextOverflow.Ellipsis) } },
        )
        is UiDialog.EndPreviousDay -> AlertDialog(
            onDismissRequest = dismiss, title = { Text("Previous day still open") },
            text = { Text("The day of ${d.day.date} was never ended. End it now to save its summary, then start today.") },
            confirmButton = { TextButton(onClick = { dismiss(); vm.requestEndDay() }) { Text("End ${d.day.date}", maxLines = 1, overflow = TextOverflow.Ellipsis) } },
            dismissButton = { TextButton(onClick = dismiss) { Text("Cancel", maxLines = 1, overflow = TextOverflow.Ellipsis) } },
        )
        is UiDialog.ReopenDay -> AlertDialog(
            onDismissRequest = dismiss, title = { Text("Day already ended") },
            text = { Text("Today's day was ended. Reopen it to keep tracking? No duplicate day will be created.") },
            confirmButton = { TextButton(onClick = { dismiss(); vm.reopenDay(d.day.date) }) { Text("Reopen", maxLines = 1, overflow = TextOverflow.Ellipsis) } },
            dismissButton = { TextButton(onClick = dismiss) { Text("Cancel", maxLines = 1, overflow = TextOverflow.Ellipsis) } },
        )
        is UiDialog.LateStart -> AlertDialog(
            onDismissRequest = dismiss, title = { Text("You started later than planned") },
            text = {
                Column {
                    Text("Proposed times for flexible tasks (fixed tasks stay put):", style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(8.dp))
                    d.placement.placed.forEach { (id, b) ->
                        Text("• ${d.names[id] ?: "Task"}: ${TimeUtil.formatMinuteOfDay(b.start, use24)}–${TimeUtil.formatMinuteOfDay(b.end, use24)}", style = MaterialTheme.typography.bodySmall)
                    }
                    if (d.placement.overflow.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Text("Won't fit today: " + d.placement.overflow.joinToString { d.names[it] ?: "Task" }, color = DF.tokens.warning, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = { TextButton(onClick = { dismiss(); vm.applyPlacement(d.placement) }) { Text("Apply", maxLines = 1, overflow = TextOverflow.Ellipsis) } },
            dismissButton = { TextButton(onClick = dismiss) { Text("Keep schedule", maxLines = 1, overflow = TextOverflow.Ellipsis) } },
        )
        is UiDialog.EndDay -> EndDayDialog(d.tasks, onDismiss = dismiss) { map -> dismiss(); vm.endDay(map) }
        is UiDialog.Summary -> AlertDialog(
            onDismissRequest = dismiss, title = { Text("Day summary · ${d.summary.date}") },
            text = { DaySummaryContent(d.summary) },
            confirmButton = { TextButton(onClick = { dismiss(); nav.navigate("reports") }) { Text("View report", maxLines = 1, overflow = TextOverflow.Ellipsis) } },
            dismissButton = { TextButton(onClick = dismiss) { Text("Close", maxLines = 1, overflow = TextOverflow.Ellipsis) } },
        )
        is UiDialog.TakeBreak -> BreakPickerDialog(vm, onDismiss = dismiss)
    }
}

@Composable
fun EndDayDialog(tasks: List<TaskEntity>, onDismiss: () -> Unit, onConfirm: (Map<String, EndDisposition>) -> Unit) {
    val choices = remember { mutableStateMapOf<String, EndDisposition>().apply { tasks.forEach { put(it.id, EndDisposition.CARRY_FORWARD) } } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("End Day") },
        text = {
            if (tasks.isEmpty()) Text("All tasks are finished. Active timers will stop and your summary will be saved.")
            else LazyColumn(Modifier.heightIn(max = 380.dp)) {
                item { Text("What should happen to unfinished tasks?", style = MaterialTheme.typography.bodyMedium); Spacer(Modifier.height(8.dp)) }
                items(tasks, key = { it.id }) { t ->
                    Column(Modifier.padding(vertical = 4.dp)) {
                        Text(t.name, style = MaterialTheme.typography.titleSmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            listOf(EndDisposition.CARRY_FORWARD to "Tomorrow", EndDisposition.MISSED to "Missed", EndDisposition.SKIP to "Skip").forEach { (disp, label) ->
                                FilterChip(selected = choices[t.id] == disp, onClick = { choices[t.id] = disp }, label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) })
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(choices.toMap()) }) { Text("End Day", maxLines = 1, overflow = TextOverflow.Ellipsis) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", maxLines = 1, overflow = TextOverflow.Ellipsis) } },
    )
}

@Composable
fun DaySummaryContent(s: DailySummary) {
    val rows = listOf(
        "Tracked" to s.totalTrackedMs, "Productive" to s.productiveMs, "Break" to s.breakMs, "Gym" to s.gymMs,
        "Entertainment" to s.entertainmentMs, "Personal" to s.personalMs, "Idle" to s.idleMs, "Paused (excluded)" to s.excludedMs, "Overtime" to s.overtimeMs,
    )
    Column {
        rows.filter { it.second > 0 || it.first == "Tracked" }.forEach { (l, v) ->
            Row { Text(l, Modifier.weight(1f)); Text(TimeUtil.formatDuration(v, false), fontWeight = FontWeight.Medium) }
        }
        Spacer(Modifier.height(8.dp))
        Text("Tasks: ${s.completed}/${s.eligible} completed · ${s.missed} missed · ${s.skipped} skipped")
        Text("Pomodoros: ${s.pomodoros} · Longest focus ${TimeUtil.formatDuration(s.longestFocusMs, false)}")
    }
}

@Composable
fun BreakPickerDialog(vm: MainViewModel, onDismiss: () -> Unit) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val timer by vm.timer.collectAsStateWithLifecycle()
    var type by remember { mutableStateOf<BreakType?>(null) }
    var minutes by remember { mutableIntStateOf(settings?.timer?.shortBreakMin ?: 5) }
    var autoResume by remember { mutableStateOf(true) }
    val options = buildList {
        if (timer.timerType == TimerType.POMODORO && timer.mode == TimerMode.TASK) add(null)
        addAll(listOf(BreakType.SHORT_POMODORO, BreakType.LONG_POMODORO, BreakType.MEAL, BreakType.BREAKFAST, BreakType.LUNCH, BreakType.DINNER, BreakType.RECOVERY, BreakType.TRANSITION, BreakType.CUSTOM))
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Take a break") },
        text = {
            Column {
                LazyColumn(Modifier.heightIn(max = 240.dp)) {
                    items(options) { o ->
                        Row(Modifier.fillMaxWidth().clickable {
                            type = o
                            minutes = when (o) {
                                BreakType.LONG_POMODORO -> settings?.timer?.longBreakMin ?: 15
                                BreakType.MEAL, BreakType.LUNCH, BreakType.DINNER -> 45
                                BreakType.BREAKFAST -> 20
                                BreakType.TRANSITION -> 5
                                else -> settings?.timer?.shortBreakMin ?: 5
                            }
                        }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = type == o, onClick = null)
                            Spacer(Modifier.width(8.dp))
                            Text(o?.label ?: "Next Pomodoro break (automatic)")
                        }
                    }
                }
                com.dailyfocus.app.ui.components.Stepper("Minutes", minutes, { minutes = it }, step = 5, min = 1, max = 240)
                if (timer.mode == TimerMode.NONE) com.dailyfocus.app.ui.components.SwitchRow("Resume previous task afterwards", autoResume, { autoResume = it })
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onDismiss()
                vm.takeBreak(type, if (type == null) null else minutes, null, autoResume)
            }) { Text("Start break") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", maxLines = 1, overflow = TextOverflow.Ellipsis) } },
    )
}
