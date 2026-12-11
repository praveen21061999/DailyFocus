package com.dailyfocus.app.ui.screens

import android.content.ActivityNotFoundException
import androidx.compose.ui.text.style.TextOverflow
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import com.dailyfocus.app.BuildConfig
import com.dailyfocus.app.data.db.TimerType
import com.dailyfocus.app.data.settings.*
import com.dailyfocus.app.ui.MainViewModel
import com.dailyfocus.app.ui.components.*
import com.dailyfocus.app.ui.theme.DF

@Composable
fun ExpandableSection(title: String, initiallyOpen: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    var isOpen by rememberSaveableBool(title, initiallyOpen)
    DFCard {
        Row(Modifier.fillMaxWidth().clickable { isOpen = !isOpen }, verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Icon(if (isOpen) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, if (isOpen) "Collapse $title" else "Expand $title")
        }
        if (DF.tokens.animations) AnimatedVisibility(isOpen) { Column(Modifier.padding(top = 8.dp), content = content) }
        else if (isOpen) Column(Modifier.padding(top = 8.dp), content = content)
    }
}

@Composable
private fun rememberSaveableBool(key: String, initial: Boolean): MutableState<Boolean> =
    androidx.compose.runtime.saveable.rememberSaveable(key) { mutableStateOf(initial) }

@Composable
fun NavRow(label: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp)) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary)
        Text("›", style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
fun SettingsScreen(vm: MainViewModel, nav: NavHostController) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val s = settings ?: return
    val ctx = LocalContext.current
    val u = vm::updateSettings
    var confirmResetAppearance by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(DF.tokens.spacing)) {
        ScreenHeader("Settings", nav)

        ExpandableSection("Theme", initiallyOpen = true) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(ThemeMode.LIGHT to "☀ Light", ThemeMode.DARK to "🌙 Dark", ThemeMode.SYSTEM to "Auto").forEach { (m, l) ->
                    FilterChip(s.appearance.themeMode == m, { u { it.copy(appearance = it.appearance.copy(themeMode = m)) } }, label = { Text(l, maxLines = 1, overflow = TextOverflow.Ellipsis) })
                }
            }
            Text("Auto follows your phone's dark mode. More styling under Appearance.", style = MaterialTheme.typography.bodySmall, color = DF.tokens.textSecondary)
        }

        ExpandableSection("Data: import, export & delete") {
            Text("Everything (tasks, templates, history, habits, streaks, settings) can be exported to and imported from one JSON file.", style = MaterialTheme.typography.bodySmall, color = DF.tokens.textSecondary)
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = { nav.navigate("backup") }, modifier = Modifier.weight(1f)) { Text("Export / Import", maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) }
                OutlinedButton(
                    onClick = { nav.navigate("backup") }, modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) { Text("Delete data", maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) }
            }
        }

        ExpandableSection("Personalization") {
            TextSetting("App display name", s.profile.appName) { v -> u { it.copy(profile = it.profile.copy(appName = v.ifBlank { "Kairo" })) } }
            TextSetting("Your name", s.profile.username) { v -> u { it.copy(profile = it.profile.copy(username = v)) } }
            TextSetting("Custom greeting (optional)", s.profile.greeting) { v -> u { it.copy(profile = it.profile.copy(greeting = v)) } }
            Text("Launcher icon", style = MaterialTheme.typography.labelLarge)
            ChipFlow {
                FilterChip(s.profile.launcherIcon == 0, { u { it.copy(profile = it.profile.copy(launcherIcon = 0)) } }, label = { Text("Blue", maxLines = 1, overflow = TextOverflow.Ellipsis) })
                FilterChip(s.profile.launcherIcon == 1, { u { it.copy(profile = it.profile.copy(launcherIcon = 1)) } }, label = { Text("Midnight", maxLines = 1, overflow = TextOverflow.Ellipsis) })
            }
            Text("The in-app name can be anything. The name under the launcher icon stays \"Kairo\": Android doesn't let apps rename themselves. Some launchers take a moment to show the new icon.", style = MaterialTheme.typography.bodySmall, color = DF.tokens.textSecondary)
            ChipFlow {
                FilterChip(s.profile.headerStyle == "standard", { u { it.copy(profile = it.profile.copy(headerStyle = "standard")) } }, label = { Text("Standard header", maxLines = 1, overflow = TextOverflow.Ellipsis) })
                FilterChip(s.profile.headerStyle == "compact", { u { it.copy(profile = it.profile.copy(headerStyle = "compact")) } }, label = { Text("Compact header", maxLines = 1, overflow = TextOverflow.Ellipsis) })
            }
        }

        ExpandableSection("Appearance") {
            val a = s.appearance
            Text("Style", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("focus" to "Focus blue", "calm" to "Calm green", "custom" to "Custom").forEach { (k, l) ->
                    FilterChip(a.preset == k, { u { it.copy(appearance = it.appearance.copy(preset = k)) } }, label = { Text(l, maxLines = 1, overflow = TextOverflow.Ellipsis) })
                }
            }
            Text("Theme", style = MaterialTheme.typography.labelLarge)
            ChipFlow {
                ThemeMode.entries.forEach { m -> FilterChip(a.themeMode == m, { u { it.copy(appearance = it.appearance.copy(themeMode = m)) } }, label = { Text(m.name.lowercase().replaceFirstChar(Char::uppercase)) }) }
            }
            fun ap(f: (Appearance) -> Appearance) = u { it.copy(appearance = f(it.appearance)) }
            ColorField("Primary", a.primary, { v -> ap { it.copy(preset = "custom", primary = v) } }, contrastAgainst = a.cardBackground)
            ColorField("Secondary", a.secondary, { v -> ap { it.copy(preset = "custom", secondary = v) } })
            ColorField("Background", a.background, { v -> ap { it.copy(preset = "custom", background = v) } })
            ColorField("Card background", a.cardBackground, { v -> ap { it.copy(preset = "custom", cardBackground = v) } })
            ColorField("Primary text", a.textPrimary, { v -> ap { it.copy(preset = "custom", textPrimary = v) } }, contrastAgainst = a.cardBackground)
            ColorField("Secondary text", a.textSecondary, { v -> ap { it.copy(preset = "custom", textSecondary = v) } }, contrastAgainst = a.cardBackground)
            ColorField("Border", a.border, { v -> ap { it.copy(preset = "custom", border = v) } })
            ColorField("Success", a.success, { v -> ap { it.copy(preset = "custom", success = v) } })
            ColorField("Warning", a.warning, { v -> ap { it.copy(preset = "custom", warning = v) } })
            ColorField("Error", a.error, { v -> ap { it.copy(preset = "custom", error = v) } })
            Text("Changing a color switches the style to Custom. Custom colors apply to the light theme; the dark theme derives from your primary and secondary colors.", style = MaterialTheme.typography.bodySmall, color = DF.tokens.textSecondary)
            NavRow("Task type colors") { nav.navigate("classifications") }
            Text("Font", style = MaterialTheme.typography.labelLarge)
            ChipFlow {
                listOf("default" to "Default", "serif" to "Serif", "mono" to "Mono", "rounded" to "Sans").forEach { (k, l) -> FilterChip(a.font == k, { ap { it.copy(font = k) } }, label = { Text(l, maxLines = 1, overflow = TextOverflow.Ellipsis) }) }
            }
            Text("Font size ${(a.fontScale * 100).toInt()}%")
            Slider(a.fontScale, { v -> ap { it.copy(fontScale = (v * 20).toInt() / 20f) } }, valueRange = 0.85f..1.4f)
            Text("Card corner radius ${a.cornerRadius} dp")
            Slider(a.cornerRadius.toFloat(), { v -> ap { it.copy(cornerRadius = v.toInt()) } }, valueRange = 0f..32f)
            Text("Card spacing ${a.spacing} dp")
            Slider(a.spacing.toFloat(), { v -> ap { it.copy(spacing = v.toInt()) } }, valueRange = 4f..24f)
            SwitchRow("Animations", a.animations, { v -> ap { it.copy(animations = v) } })
            SwitchRow("Compact layout", a.compact, { v -> ap { it.copy(compact = v) } })
            Text("Preview", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatCard("Productive", "2h 15m", Modifier.weight(1f), DF.tokens.productive)
                StatCard("Idle", "25m", Modifier.weight(1f), DF.tokens.idle)
            }
            Button(onClick = {}) { Text("Primary button", maxLines = 1, overflow = TextOverflow.Ellipsis) }
            TextButton(onClick = { confirmResetAppearance = true }) { Text("Reset appearance", maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }

        ExpandableSection("Schedule") {
            val sc = s.schedule
            fun sch(f: (ScheduleSettings) -> ScheduleSettings) = u { it.copy(schedule = f(it.schedule)) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TimeField("Day start", sc.dayStartMin, sc.use24h, { v -> v?.let { m -> sch { it.copy(dayStartMin = m) } } }, Modifier.weight(1f))
                TimeField("Day end", sc.dayEndMin, sc.use24h, { v -> v?.let { m -> sch { it.copy(dayEndMin = if (m <= sc.dayStartMin) m + 1440 else m) } } }, Modifier.weight(1f))
            }
            Text("Working days", style = MaterialTheme.typography.labelLarge)
            WeekdaySelector(sc.workingDaysMask, { v -> sch { it.copy(workingDaysMask = v) } })
            Text("Rest days", style = MaterialTheme.typography.labelLarge)
            WeekdaySelector(sc.restDaysMask, { v -> sch { it.copy(restDaysMask = v) } })
            SwitchRow("24-hour time", sc.use24h, { v -> sch { it.copy(use24h = v) } })
            Stepper("Scheduling interval", sc.slotMinutes, { v -> sch { it.copy(slotMinutes = v) } }, step = 5, min = 1, max = 60, suffix = " min")
            SwitchRow("Automatic scheduling", sc.autoSchedule, { v -> sch { it.copy(autoSchedule = v) } }, "Place new flexible tasks into free time")
            SwitchRow("Protect fixed-time tasks", sc.protectFixed, { v -> sch { it.copy(protectFixed = v) } }, "Fixed tasks are never moved automatically")
            SwitchRow("Conflict warnings", sc.conflictWarnings, { v -> sch { it.copy(conflictWarnings = v) } })
            Stepper("Transition break between tasks", sc.transitionBreakMin, { v -> sch { it.copy(transitionBreakMin = v) } }, step = 5, min = 0, max = 60, suffix = " min")
            Text("Unfinished tasks at End Day", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(CarryForwardMode.ASK to "Ask", CarryForwardMode.CARRY_FORWARD to "Carry", CarryForwardMode.MARK_MISSED to "Missed", CarryForwardMode.SKIP to "Skip").forEach { (m, l) ->
                    FilterChip(sc.carryForward == m, { sch { it.copy(carryForward = m) } }, label = { Text(l, maxLines = 1, overflow = TextOverflow.Ellipsis) })
                }
            }
            Text("When two templates match a day", style = MaterialTheme.typography.labelLarge)
            ChipFlow {
                FilterChip(sc.templateConflict == TemplateConflictPolicy.ASK, { sch { it.copy(templateConflict = TemplateConflictPolicy.ASK) } }, label = { Text("Ask me", maxLines = 1, overflow = TextOverflow.Ellipsis) })
                FilterChip(sc.templateConflict == TemplateConflictPolicy.HIGHEST_PRIORITY, { sch { it.copy(templateConflict = TemplateConflictPolicy.HIGHEST_PRIORITY) } }, label = { Text("Use highest priority", maxLines = 1, overflow = TextOverflow.Ellipsis) })
            }
            if (s.features.dayTemplates) NavRow("Day-wise templates") { nav.navigate("templates") }
        }

        ExpandableSection("Timer & Pomodoro") {
            val t = s.timer
            fun tm(f: (TimerSettings) -> TimerSettings) = u { it.copy(timer = f(it.timer)) }
            Text("Default timer", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(TimerType.POMODORO, TimerType.COUNTDOWN, TimerType.STOPWATCH).filter { s.features.timerAllowed(it) }.forEach { tt ->
                    FilterChip(t.defaultTimer == tt, { tm { it.copy(defaultTimer = tt) } }, label = { Text(tt.name.lowercase().replaceFirstChar(Char::uppercase)) })
                }
            }
            Stepper("Focus", t.focusMin, { v -> tm { it.copy(focusMin = v) } }, step = 5, min = 5, max = 240, suffix = " min")
            Stepper("Short break", t.shortBreakMin, { v -> tm { it.copy(shortBreakMin = v) } }, step = 1, min = 1, max = 60, suffix = " min")
            Stepper("Long break", t.longBreakMin, { v -> tm { it.copy(longBreakMin = v) } }, step = 5, min = 5, max = 120, suffix = " min")
            Stepper("Long break after", t.longBreakEvery, { v -> tm { it.copy(longBreakEvery = v) } }, step = 1, min = 1, max = 12, suffix = " sessions")
            Text("Changes apply from the next interval; a running timer isn't interrupted.", style = MaterialTheme.typography.bodySmall, color = DF.tokens.textSecondary)
            SwitchRow("Start breaks automatically", t.autoStartBreak, { v -> tm { it.copy(autoStartBreak = v) } })
            SwitchRow("Start next focus automatically", t.autoStartFocus, { v -> tm { it.copy(autoStartFocus = v) } })
            SwitchRow("Track overtime", t.overtime, { v -> tm { it.copy(overtime = v) } }, "Off: the timer pauses when the planned time ends")
            SwitchRow("Keep screen awake on Focus", t.keepScreenOn, { v -> tm { it.copy(keepScreenOn = v) } })
            SwitchRow("Open Focus in full screen", t.fullScreenFocus, { v -> tm { it.copy(fullScreenFocus = v) } })
            SwitchRow("Mini timer bar", t.miniTimer, { v -> tm { it.copy(miniTimer = v) } })
            SwitchRow("Background timer service", t.foregroundService, { v -> tm { it.copy(foregroundService = v) } }, "Keeps the app alive while a timer runs (recommended)")
            SwitchRow("Auto-start first task on Start Day", t.autoStartFirstTask, { v -> tm { it.copy(autoStartFirstTask = v) } })
            SwitchRow("Auto-start next task after completing one", t.autoNextTask, { v -> tm { it.copy(autoNextTask = v) } })
            SwitchRow("Timer alert sound", t.sound, { v -> tm { it.copy(sound = v) } })
            SwitchRow("Timer vibration", t.vibrate, { v -> tm { it.copy(vibrate = v) } })
        }

        ExpandableSection("Dashboard") {
            val d = s.dashboard
            fun db(f: (DashboardSettings) -> DashboardSettings) = u { it.copy(dashboard = f(it.dashboard)) }
            SwitchRow("Time distribution chart", d.showChart, { v -> db { it.copy(showChart = v) } })
            SwitchRow("Compact statistics (3 columns)", d.compactStats, { v -> db { it.copy(compactStats = v) } })
            Text("Widgets (long-press the handle to reorder)", style = MaterialTheme.typography.labelLarge)
            ReorderableColumn(d.widgets, keyOf = { it.id }, onMove = { list -> db { it.copy(widgets = list) } }) { w, _, handle ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    DragHandle(handle)
                    Text(DashboardWidgets.labels[w.id] ?: w.id, Modifier.weight(1f))
                    Switch(w.enabled, { v -> db { it.copy(widgets = it.widgets.map { x -> if (x.id == w.id) x.copy(enabled = v) else x }) } })
                }
            }
            TextButton(onClick = { db { DashboardSettings() } }) { Text("Restore default layout", maxLines = 1, overflow = TextOverflow.Ellipsis) }
            NavRow("Daily, weekly and monthly reports") { nav.navigate("reports") }
        }

        if (s.features.gymMode) ExpandableSection("Gym") {
            val g = s.gym
            fun gy(f: (GymSettings) -> GymSettings) = u { it.copy(gym = f(it.gym)) }
            Text("Workout days", style = MaterialTheme.typography.labelLarge)
            WeekdaySelector(g.workoutDaysMask, { v -> gy { it.copy(workoutDaysMask = v) } })
            Stepper("Default workout", g.defaultMin, { v -> gy { it.copy(defaultMin = v) } }, step = 5, min = 10, max = 240, suffix = " min")
            Stepper("Rest between sets", g.restBetweenSetsSec, { v -> gy { it.copy(restBetweenSetsSec = v) } }, step = 15, min = 0, max = 600, suffix = " s")
            Stepper("Rest between exercises", g.restBetweenExercisesSec, { v -> gy { it.copy(restBetweenExercisesSec = v) } }, step = 15, min = 0, max = 900, suffix = " s")
            SwitchRow("Start rest automatically after a set", g.autoRestAfterSet, { v -> gy { it.copy(autoRestAfterSet = v) } })
            SwitchRow("Finish only when all exercises are done", g.requireAllExercises, { v -> gy { it.copy(requireAllExercises = v) } }, "Every exercise must reach its reps, time or distance before the workout can be completed")
            SwitchRow("Exercise checklist", g.checklist, { v -> gy { it.copy(checklist = v) } })
            SwitchRow("Weight tracking", g.weightTracking, { v -> gy { it.copy(weightTracking = v) } })
            SwitchRow("Gym notifications", g.notifications, { v -> u { it.copy(gym = it.gym.copy(notifications = v), notifications = it.notifications.copy(events = it.notifications.events + mapOf(NotificationEvents.GYM_REMINDER to v, NotificationEvents.GYM_REST_DONE to v))) } })
            NavRow("Workout templates") { nav.navigate("gym") }
        }

        if (s.features.streaks) ExpandableSection("Streaks") {
            val st = s.streak
            fun sk(f: (StreakSettings) -> StreakSettings) = u { it.copy(streak = f(it.streak)) }
            Stepper("Daily completion target", st.dailyCompletionTargetPct, { v -> sk { it.copy(dailyCompletionTargetPct = v) } }, step = 5, min = 10, max = 100, suffix = "%")
            Stepper("Productive time target", st.productiveTargetMin, { v -> sk { it.copy(productiveTargetMin = v) } }, step = 15, min = 15, max = 960, suffix = " min")
            Stepper("Pomodoro target", st.pomodoroTarget, { v -> sk { it.copy(pomodoroTarget = v) } }, step = 1, min = 1, max = 30)
            SwitchRow("Rest-day protection", st.restDayProtection, { v -> sk { it.copy(restDayProtection = v) } }, "Planned rest days don't break streaks")
            SwitchRow("Individual recurring-task streaks", st.individualTaskStreak, { v -> sk { it.copy(individualTaskStreak = v) } })
            SwitchRow("Gym streak", st.gymStreak, { v -> sk { it.copy(gymStreak = v) } })
            SwitchRow("Milestone alerts (${st.milestones.joinToString()})", st.milestoneAlerts, { v -> sk { it.copy(milestoneAlerts = v) } })
            NavRow("Streak history") { nav.navigate("streaks") }
        }

        ExpandableSection("Notifications") {
            val n = s.notifications
            fun nt(f: (NotificationPrefs) -> NotificationPrefs) = u { it.copy(notifications = f(it.notifications)) }
            SwitchRow("All notifications", n.master, { v -> nt { it.copy(master = v) } })
            NotificationEvents.labels.forEach { (k, l) ->
                SwitchRow(l, n.events[k] ?: true, { v -> nt { it.copy(events = it.events + (k to v)) } }, enabled = n.master)
            }
            SwitchRow("Sound", n.sound, { v -> nt { it.copy(sound = v) } })
            SwitchRow("Vibration", n.vibrate, { v -> nt { it.copy(vibrate = v) } })
            SwitchRow("Show details on lock screen", n.lockScreenDetails, { v -> nt { it.copy(lockScreenDetails = v) } })
            SwitchRow("Persistent timer notification", n.persistentTimer, { v -> nt { it.copy(persistentTimer = v) } })
            SwitchRow(
                "Show timer on smartwatch", n.watchCard, { v -> nt { it.copy(watchCard = v) } },
                description = "Watches don't show the ongoing timer, so Kairo sends a copy with the task, end time and Pause / Complete buttons (short buzz, no sound).",
            )
            OutlinedButton(onClick = { vm.testWatch() }) { Text("Send test to watch", maxLines = 1, softWrap = false) }
            Text(
                "Nothing on the watch? In your watch's phone app (Noise, boAt, Fire-Boltt, Mi Fitness, Zepp, Galaxy Wearable…) open App notifications and turn on Kairo. " +
                    "Many bands only forward when the phone screen is off, and some have a \"Disable when phone is in use\" switch. " +
                    "On the phone, the watch app needs Notification access, and battery saver must not stop it.",
                style = MaterialTheme.typography.bodySmall, color = DF.tokens.textSecondary,
            )
            SwitchRow("Start Day reminder", n.startDayReminder, { v -> nt { it.copy(startDayReminder = v) } })
            SwitchRow("End Day reminder", n.endDayReminder, { v -> nt { it.copy(endDayReminder = v) } })
            Stepper("Reminder lead time", n.leadMin, { v -> nt { it.copy(leadMin = v) } }, step = 5, min = 0, max = 120, suffix = " min")
            Stepper("Snooze duration", n.snoozeMin, { v -> nt { it.copy(snoozeMin = v) } }, step = 5, min = 5, max = 120, suffix = " min")
            Stepper("Repeat reminders every", n.repeatMin, { v -> nt { it.copy(repeatMin = v) } }, step = 5, min = 0, max = 120, suffix = " min")
            Text("Idle alert after", style = MaterialTheme.typography.labelLarge)
            ChipFlow {
                listOf(5, 10, 15, 30, 60).forEach { m -> FilterChip(n.idleThresholdMin == m, { nt { it.copy(idleThresholdMin = m) } }, label = { Text("$m", maxLines = 1, overflow = TextOverflow.Ellipsis) }) }
            }
            Stepper("Custom idle threshold", n.idleThresholdMin, { v -> nt { it.copy(idleThresholdMin = v) } }, step = 1, min = 1, max = 600, suffix = " min")
            SwitchRow("Quiet hours", n.quietHours, { v -> nt { it.copy(quietHours = v) } }, "Silences reminders; timer alerts post silently")
            if (n.quietHours) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TimeField("From", n.quietStartMin, s.schedule.use24h, { v -> v?.let { m -> nt { it.copy(quietStartMin = m) } } }, Modifier.weight(1f))
                TimeField("To", n.quietEndMin, s.schedule.use24h, { v -> v?.let { m -> nt { it.copy(quietEndMin = m) } } }, Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { vm.testNotification() }) { Text("Test notification", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                OutlinedButton(onClick = { nav.navigate("notifications") }) { Text("History", maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
            NavRow("Android notification settings (per-event sounds)") {
                val i = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)
                runCatching { ctx.startActivity(i) }
            }
            ReliabilityInfo(vm)
        }

        ExpandableSection("Features") {
            val f = s.features
            fun ft(x: (FeatureFlags) -> FeatureFlags) = u { it.copy(features = x(it.features)) }
            Text("Turning a feature off hides it; its history is kept. Task completion and data recovery can't be turned off.", style = MaterialTheme.typography.bodySmall, color = DF.tokens.textSecondary)
            SwitchRow("Pomodoro timer", f.pomodoro, { v -> ft { it.copy(pomodoro = v) } })
            SwitchRow("Countdown timer", f.countdown, { v -> ft { it.copy(countdown = v) } })
            SwitchRow("Stopwatch", f.stopwatch, { v -> ft { it.copy(stopwatch = v) } })
            SwitchRow("Fixed-time scheduling", f.fixedScheduling, { v -> ft { it.copy(fixedScheduling = v) } })
            SwitchRow("Flexible scheduling", f.flexibleScheduling, { v -> ft { it.copy(flexibleScheduling = v) } })
            SwitchRow("Recurring tasks", f.recurringTasks, { v -> ft { it.copy(recurringTasks = v) } })
            SwitchRow("Drag and drop", f.dragAndDrop, { v -> ft { it.copy(dragAndDrop = v) } }, if (!f.flexibleScheduling) "Needs flexible scheduling" else null, enabled = f.flexibleScheduling)
            SwitchRow("Day-wise templates", f.dayTemplates, { v -> ft { it.copy(dayTemplates = v) } })
            SwitchRow("Automatic rescheduling", f.autoRescheduling, { v -> ft { it.copy(autoRescheduling = v) } }, enabled = f.flexibleScheduling)
            SwitchRow("Break management", f.breakManagement, { v -> ft { it.copy(breakManagement = v) } })
            SwitchRow("Gym mode", f.gymMode, { v -> ft { it.copy(gymMode = v) } }, "An active workout keeps running if you turn this off")
            SwitchRow("Exercise tracking", f.exerciseTracking, { v -> ft { it.copy(exerciseTracking = v) } }, enabled = f.gymMode)
            SwitchRow("Idle tracking alerts & display", f.idleTracking, { v -> ft { it.copy(idleTracking = v) } }, "Untracked time is still recorded so totals stay correct")
            SwitchRow("Idle notifications", f.idleNotifications, { v -> ft { it.copy(idleNotifications = v) } }, enabled = f.idleTracking)
            SwitchRow("Streaks", f.streaks, { v -> ft { it.copy(streaks = v) } })
            SwitchRow("Weekly analytics", f.weeklyAnalytics, { v -> ft { it.copy(weeklyAnalytics = v) } })
            SwitchRow("Monthly analytics", f.monthlyAnalytics, { v -> ft { it.copy(monthlyAnalytics = v) } })
            SwitchRow("Notification action buttons", f.notificationActions, { v -> ft { it.copy(notificationActions = v) } })
            SwitchRow("Automatic JSON backup", f.autoBackup, { v -> ft { it.copy(autoBackup = v) } })
            SwitchRow("Daily history", f.dailyHistory, { v -> ft { it.copy(dailyHistory = v) } })
            SwitchRow("Habits", f.habits, { v -> ft { it.copy(habits = v) } })
            SwitchRow("Achievements", f.achievements, { v -> ft { it.copy(achievements = v) } })
        }

        ExpandableSection("Focus sounds & distraction guard") { FocusExtrasSettings(vm, s.extras) }

        ExpandableSection("Calendar") { CalendarSettings(vm, s.extras) }

        ExpandableSection("Weekly review & insights") { WeeklyReviewSettings(vm, s.extras, s.schedule.use24h) }

        ExpandableSection("Widget, tile & shortcuts") {
            Text("• Home-screen widget: long-press your home screen → Widgets → Kairo. It shows the running timer, today's progress and start/pause/complete buttons.", style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(6.dp))
            Text("• Quick Settings tile: pull down the notification shade twice → edit (✎) → drag \"Focus\" into your tiles. Tap it to start the next task or pause/resume.", style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(6.dp))
            Text("• App shortcuts: long-press the Kairo icon for Start focus, Add task, Habits and Weekly review.", style = MaterialTheme.typography.bodyMedium)
        }

        ExpandableSection("Help") {
            NavRow("Show tutorial") { nav.navigate("tutorial") }
            Text("A quick walkthrough of Start Day, adding tasks, Focus, templates and statistics.", style = MaterialTheme.typography.bodySmall, color = DF.tokens.textSecondary)
        }

        ExpandableSection("Data & tools") {
            NavRow("Backup & restore") { nav.navigate("backup") }
            NavRow("Task types") { nav.navigate("classifications") }
            if (s.features.breakManagement) NavRow("Break management") { nav.navigate("breaks") }
            NavRow("Time utilization reports") { nav.navigate("reports") }
            NavRow("Task history") { nav.navigate("history") }
            if (s.features.streaks) NavRow("Streak history") { nav.navigate("streaks") }
            NavRow("Notification history") { nav.navigate("notifications") }
        }

        Text("${s.profile.appName} · version ${BuildConfig.VERSION_NAME} · data stays on this device", style = MaterialTheme.typography.bodySmall, color = DF.tokens.textSecondary)
        Spacer(Modifier.height(32.dp))
    }
    if (confirmResetAppearance) ConfirmDialog("Reset appearance?", "Colors, font and layout return to the defaults.", "Reset", onConfirm = { u { it.copy(appearance = Appearance()) } }, onDismiss = { confirmResetAppearance = false })
}

@Composable
fun TextSetting(label: String, value: String, onCommit: (String) -> Unit) {
    var text by remember(value) { mutableStateOf(value) }
    OutlinedTextField(
        value = text, onValueChange = { text = it.take(40); onCommit(text) }, label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) }, singleLine = true,
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
    )
}

/** Honest status of Android background limits that affect timers and reminders. */
@Composable
fun ReliabilityInfo(vm: MainViewModel) {
    val ctx = LocalContext.current
    var refresh by remember { mutableIntStateOf(0) }
    val exact = remember(refresh) { vm.alarms.canExact() }
    val pm = ctx.getSystemService(PowerManager::class.java)
    val unrestricted = remember(refresh) { pm?.isIgnoringBatteryOptimizations(ctx.packageName) == true }
    val notif = remember(refresh) { vm.notifier.canPost() }
    LaunchedEffect(Unit) { refresh++ }
    Spacer(Modifier.height(8.dp))
    Text("Reliability", style = MaterialTheme.typography.labelLarge)
    Text(
        "Timers are calculated from saved timestamps, so time is never lost, even if Android closes the app. " +
            "Alerts can still arrive late when Android restricts background work.",
        style = MaterialTheme.typography.bodySmall, color = DF.tokens.textSecondary,
    )
    StatusLine("Notifications allowed", notif)
    StatusLine("Exact alarms allowed", exact)
    StatusLine("Battery optimization off", unrestricted)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!exact && Build.VERSION.SDK_INT >= 31) OutlinedButton(onClick = {
            runCatching { ctx.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${ctx.packageName}"))) }; refresh++
        }) { Text("Allow exact alarms") }
        if (!unrestricted) OutlinedButton(onClick = {
            try { ctx.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) } catch (_: ActivityNotFoundException) {}
            refresh++
        }) { Text("Battery settings") }
    }
}

@Composable
private fun StatusLine(label: String, ok: Boolean) {
    Text((if (ok) "✓ " else "✗ ") + label + if (ok) "" else " (alerts may be delayed)", style = MaterialTheme.typography.bodySmall, color = if (ok) DF.tokens.success else DF.tokens.warning)
}
