@file:Suppress("MissingPermission") // every notify() is guarded by canPost() / a permission check and wrapped in runCatching
package com.dailyfocus.app.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.dailyfocus.app.R
import com.dailyfocus.app.core.TimeSource
import com.dailyfocus.app.core.TimeUtil
import com.dailyfocus.app.data.db.*
import com.dailyfocus.app.data.settings.AppSettings
import com.dailyfocus.app.data.settings.NotificationEvents
import com.dailyfocus.app.domain.TimerMath
import com.dailyfocus.app.engine.EngineEvent
import com.dailyfocus.app.ui.MainActivity

object Channels {
    const val TIMER = "df_timer"
    const val REMINDERS = "df_reminders"
    const val FOCUS = "df_focus"
    const val GYM = "df_gym"
    const val IDLE = "df_idle"
    const val WATCH = "df_watch_v2"
    const val WATCH_OLD = "df_watch"
}

object NotificationIds {
    const val TIMER = 1
    const val WATCH = 2
    const val EVENT_BASE = 100
    fun forEvent(event: String) = EVENT_BASE + (event.hashCode() and 0x3FF)
    fun forTask(event: String, taskId: String) = 2000 + ((event + taskId).hashCode() and 0xFFFF)
}

/** Builds and posts notifications. Every notification reflects persisted engine state. */
class Notifier(
    private val context: Context,
    private val db: AppDatabase,
    private val time: TimeSource,
) {
    private val manager = NotificationManagerCompat.from(context)

    fun createChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannels(
            listOf(
                NotificationChannel(Channels.TIMER, "Active timer", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Ongoing task, break and workout timer"; setShowBadge(false)
                },
                NotificationChannel(Channels.REMINDERS, "Reminders", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Start Day, upcoming tasks, End Day and streak reminders"
                },
                NotificationChannel(Channels.FOCUS, "Focus alerts", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Pomodoro, break and overtime alerts"; enableVibration(true)
                },
                NotificationChannel(Channels.GYM, "Gym alerts", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Workout reminders and rest timers"; enableVibration(true)
                },
                NotificationChannel(Channels.IDLE, "Idle alerts", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "Untracked time alerts"
                },
                NotificationChannel(Channels.WATCH, "Smartwatch timer card", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    // Many band/watch apps skip notifications that don't alert, so this one buzzes briefly (no sound).
                    description = "Copy of the running timer for smartwatches (watches skip ongoing notifications)"
                    setSound(null, null); enableVibration(true); vibrationPattern = longArrayOf(0, 180); setShowBadge(false)
                },
            ),
        )
    }

    /** Removes channels replaced by newer versions (channel importance can't change after creation). */
    fun cleanupChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        runCatching { context.getSystemService(NotificationManager::class.java).deleteNotificationChannel(Channels.WATCH_OLD) }
    }

    fun canPost(): Boolean {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return false
        return manager.areNotificationsEnabled()
    }

    private fun openApp(route: String? = null, requestCode: Int = 0): PendingIntent {
        val i = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            route?.let { putExtra(MainActivity.EXTRA_ROUTE, it) }
        }
        return PendingIntent.getActivity(context, requestCode, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    fun action(action: String, label: String, extras: Map<String, String?> = emptyMap(), notificationId: Int? = null): NotificationCompat.Action {
        val i = Intent(context, ActionReceiver::class.java).apply {
            this.action = action
            extras.forEach { (k, v) -> if (v != null) putExtra(k, v) }
            notificationId?.let { putExtra(ActionReceiver.EXTRA_NOTIFICATION_ID, it) }
        }
        val code = (action + extras.values.joinToString() + (notificationId ?: 0)).hashCode()
        val pi = PendingIntent.getBroadcast(context, code, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return NotificationCompat.Action.Builder(0, label, pi).build()
    }

    // ---------------------------------------------------------------- ongoing timer

    suspend fun buildTimer(state: ActiveTimerState, cfg: AppSettings): Notification {
        val now = time.now()
        val task = state.taskId?.let { db.tasks().get(it) }
        val snap = TimerMath.snapshot(state, now)
        val title = when (state.mode) {
            TimerMode.BREAK -> state.breakSessionId?.let { db.breaks().get(it)?.name } ?: "Break"
            else -> task?.name ?: "Task"
        }
        val phaseLabel = when (state.phase) {
            Phase.FOCUS -> "Focus ${state.completedFocusCount + 1}"
            Phase.SHORT_BREAK -> "Short break"
            Phase.LONG_BREAK -> "Long break"
            Phase.BREAK -> "Break"
            Phase.WORKOUT -> "Workout"
            Phase.WORKOUT_REST -> "Rest"
            Phase.RUNNING -> if (state.timerType == TimerType.STOPWATCH) "Stopwatch" else "Countdown"
        }
        val status = when {
            state.paused -> "Paused"
            snap.phaseOvertimeMs > 0 -> "Overtime"
            else -> "Running"
        }
        val endText = task?.plannedEndMin?.let { " · ends ${TimeUtil.formatMinuteOfDay(it, cfg.schedule.use24h)}" }.orEmpty()
        val text = buildString {
            append(phaseLabel).append(" · ").append(status)
            if (state.paused) append(" · ").append(TimeUtil.formatDuration(snap.phaseElapsedMs))
            if (state.mode != TimerMode.BREAK) append(" · elapsed ").append(TimeUtil.formatDuration(snap.taskElapsedMs, withSeconds = false))
            append(endText)
        }
        val b = NotificationCompat.Builder(context, Channels.TIMER)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("${cfg.profile.appName}: $title")
            .setContentText(text)
            .setSubText(phaseLabel)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_STOPWATCH)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setVisibility(if (cfg.notifications.lockScreenDetails) NotificationCompat.VISIBILITY_PUBLIC else NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(openApp("focus", 1))
        // Chronometer is rendered by the system from a timestamp: no per-second updates, no drift.
        if (!state.paused) {
            val endsAt = TimerMath.phaseEndsAt(state)
            b.setShowWhen(true).setUsesChronometer(true)
            if (endsAt != null && now < endsAt) {
                b.setWhen(endsAt).setChronometerCountDown(true)
            } else if (endsAt != null) {
                b.setWhen(endsAt) // counts up: overtime since the planned end
            } else {
                b.setWhen(now - snap.phaseElapsedMs)
            }
        } else {
            b.setShowWhen(false)
        }
        timerActions(state, cfg, snap.phaseOvertimeMs > 0).forEach { b.addAction(it) }
        b.setLocalOnly(true) // the watch gets its own card, see syncWatch()
        return b.build()
    }


    private fun timerActions(state: ActiveTimerState, cfg: AppSettings, overtime: Boolean): List<NotificationCompat.Action> {
        if (!cfg.features.notificationActions) return emptyList()
        val ex = mapOf(ActionReceiver.EXTRA_EXECUTION to state.executionId, ActionReceiver.EXTRA_VERSION to state.version.toString())
        val pr = if (state.paused) action(ActionReceiver.RESUME, "Resume", ex) else action(ActionReceiver.PAUSE, "Pause", ex)
        return when (state.mode) {
            TimerMode.TASK -> listOfNotNull(
                pr,
                when {
                    TimerMath.isBreakPhase(state.phase) -> action(ActionReceiver.END_BREAK, "Resume task", ex)
                    overtime -> action(ActionReceiver.EXTEND, "+5 min", ex)
                    cfg.features.breakManagement -> action(ActionReceiver.BREAK, "Break", ex)
                    else -> null
                },
                action(ActionReceiver.COMPLETE, "Complete", ex),
            )
            TimerMode.BREAK -> listOf(pr, action(ActionReceiver.EXTEND, "+5 min", ex), action(ActionReceiver.END_BREAK, "End break", ex))
            TimerMode.WORKOUT -> listOf(
                pr,
                if (state.phase == Phase.WORKOUT_REST) action(ActionReceiver.NEXT_SET, "Next set", ex) else action(ActionReceiver.COMPLETE_SET, "Set done", ex),
                action(ActionReceiver.COMPLETE, "Finish", ex),
            )
            TimerMode.NONE -> emptyList()
        }
    }

    // ---------------------------------------------------------------- smartwatch card

    @Volatile private var watchKey: String? = null

    /**
     * Wear OS and fitness bands (Mi, Amazfit, Noise, boAt, Galaxy Watch...) do not mirror ongoing
     * notifications, so the running timer gets a second, quiet, dismissible card with the same
     * title, status, end time and buttons. Reposted only when the timer meaningfully changes
     * (start, pause, resume, phase change, extend), so the watch is not spammed.
     */
    suspend fun syncWatch(state: ActiveTimerState, cfg: AppSettings) {
        val n = cfg.notifications
        if (state.mode == TimerMode.NONE || !n.watchCard || !n.enabled(NotificationEvents.ACTIVE)) {
            manager.cancel(NotificationIds.WATCH); watchKey = null
            return
        }
        val endsAt = TimerMath.phaseEndsAt(state)
        val key = listOf(state.executionId, state.mode, state.phase, state.paused, state.completedFocusCount, endsAt?.div(60_000)).joinToString("|")
        if (key == watchKey) return
        watchKey = key
        val now = time.now()
        val snap = TimerMath.snapshot(state, now)
        val use24 = cfg.schedule.use24h
        val task = state.taskId?.let { db.tasks().get(it) }
        val name = when (state.mode) {
            TimerMode.BREAK -> state.breakSessionId?.let { db.breaks().get(it)?.name } ?: "Break"
            else -> task?.name ?: "Task"
        }
        val phase = when (state.phase) {
            Phase.FOCUS -> "Focus ${state.completedFocusCount + 1}"
            Phase.SHORT_BREAK -> "Short break"
            Phase.LONG_BREAK -> "Long break"
            Phase.BREAK -> "Break"
            Phase.WORKOUT -> "Workout"
            Phase.WORKOUT_REST -> "Rest"
            Phase.RUNNING -> if (state.timerType == TimerType.STOPWATCH) "Stopwatch" else "Timer"
        }
        val text = when {
            state.paused -> "$phase · Paused" + (snap.phaseRemainingMs?.takeIf { it > 0 }?.let { " · ${TimeUtil.formatDuration(it, false)} left" } ?: "")
            endsAt != null && now < endsAt -> "$phase · ends ${TimeUtil.formatClock(endsAt, time.zone(), use24)}"
            endsAt != null -> "$phase · overtime since ${TimeUtil.formatClock(endsAt, time.zone(), use24)}"
            else -> "$phase · started ${TimeUtil.formatClock(now - snap.phaseElapsedMs, time.zone(), use24)}"
        }
        val icon = if (state.paused) "⏸" else "▶"
        val actions = timerActions(state, cfg, snap.phaseOvertimeMs > 0)
        val b = NotificationCompat.Builder(context, Channels.WATCH)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("$icon $name")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setSilent(false)
            .setOnlyAlertOnce(false)
            .setAutoCancel(false)
            .setLocalOnly(false)
            .setShowWhen(true).setWhen(now)
            .setVisibility(if (n.lockScreenDetails) NotificationCompat.VISIBILITY_PUBLIC else NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(openApp("focus", 2))
        b.setVibrate(longArrayOf(0, 180))
        actions.forEach { b.addAction(it) }
        b.extend(NotificationCompat.WearableExtender().addActions(actions))
        if (canPost()) runCatching { manager.notify(NotificationIds.WATCH, b.build()) }
    }

    fun cancelWatch() { manager.cancel(NotificationIds.WATCH); watchKey = null }

    fun showTimer(n: Notification) {
        if (canPost()) runCatching { manager.notify(NotificationIds.TIMER, n) }
    }

    fun cancelTimer() = manager.cancel(NotificationIds.TIMER)

    fun cancel(id: Int) = manager.cancel(id)

    // ---------------------------------------------------------------- events

    private fun channelFor(event: String) = when (event) {
        NotificationEvents.POMODORO_DONE, NotificationEvents.BREAK_DONE, NotificationEvents.TASK_END, NotificationEvents.OVERTIME -> Channels.FOCUS
        NotificationEvents.GYM_REMINDER, NotificationEvents.GYM_REST_DONE -> Channels.GYM
        NotificationEvents.IDLE -> Channels.IDLE
        else -> Channels.REMINDERS
    }

    /** Posts an event notification if the user enabled it, outside quiet hours. Records it in history. */
    suspend fun postEvent(e: EngineEvent, cfg: AppSettings, extraTaskName: String? = null) {
        val n = cfg.notifications
        if (!n.enabled(e.event)) return
        val minute = TimeUtil.minuteOfDay(time.now(), time.zone())
        // Quiet hours silence reminders; timer-driven alerts still post but without sound.
        val quiet = n.inQuietHours(minute)
        val isReminder = channelFor(e.event) == Channels.REMINDERS
        if (quiet && isReminder) return
        val id = if (e.taskId != null && (e.event == NotificationEvents.UPCOMING || e.event == NotificationEvents.GYM_REMINDER)) NotificationIds.forTask(e.event, e.taskId) else NotificationIds.forEvent(e.event)
        val ex = mapOf(
            ActionReceiver.EXTRA_EXECUTION to e.executionId, ActionReceiver.EXTRA_VERSION to e.version.toString(),
            ActionReceiver.EXTRA_TASK to e.taskId, ActionReceiver.EXTRA_EVENT to e.event,
            ActionReceiver.EXTRA_TITLE to e.title, ActionReceiver.EXTRA_TEXT to e.text,
        )
        val b = NotificationCompat.Builder(context, channelFor(e.event))
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(e.title)
            .setContentText(e.text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(e.text))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(if (n.lockScreenDetails) NotificationCompat.VISIBILITY_PUBLIC else NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(openApp(routeFor(e), id))
            .setSilent(quiet || (!n.sound && !n.vibrate) || (!cfg.timer.sound && channelFor(e.event) == Channels.FOCUS))
        if (n.sound || n.vibrate) b.setDefaults((if (n.sound) Notification.DEFAULT_SOUND else 0) or (if (n.vibrate) Notification.DEFAULT_VIBRATE else 0))
        val acts = if (cfg.features.notificationActions) actionsFor(e.event, ex, id) else emptyList()
        acts.forEach { b.addAction(it) }
        // Same card on a smartwatch: buttons appear on Wear OS, and bands show title + text.
        b.setLocalOnly(false).setCategory(NotificationCompat.CATEGORY_REMINDER)
            .extend(NotificationCompat.WearableExtender().addActions(acts))
        if (canPost()) runCatching { manager.notify(id, b.build()) }
        db.notificationRecords().insert(NotificationRecord(event = e.event, title = e.title, text = e.text, at = time.now(), taskId = e.taskId))
    }

    private fun routeFor(e: EngineEvent) = when (e.event) {
        NotificationEvents.IDLE -> "reports"
        NotificationEvents.END_DAY, NotificationEvents.STREAK -> "dashboard"
        NotificationEvents.WEEKLY -> "review"
        NotificationEvents.ACHIEVEMENT -> "achievements"
        NotificationEvents.UPCOMING, NotificationEvents.NEXT_TASK -> "tasks"
        else -> "focus"
    }

    private fun actionsFor(event: String, ex: Map<String, String?>, id: Int): List<NotificationCompat.Action> = when (event) {
        NotificationEvents.START_DAY -> listOf(action(ActionReceiver.START_DAY, "Start Day", ex, id), action(ActionReceiver.SNOOZE, "Snooze", ex, id))
        NotificationEvents.UPCOMING -> listOf(action(ActionReceiver.START_TASK, "Start now", ex, id), action(ActionReceiver.SNOOZE, "Snooze", ex, id), action(ActionReceiver.RESCHEDULE, "Reschedule", ex, id))
        NotificationEvents.POMODORO_DONE -> listOf(action(ActionReceiver.BREAK, "Start break", ex, id), action(ActionReceiver.CONTINUE, "Continue", ex, id))
        NotificationEvents.BREAK_DONE -> listOf(action(ActionReceiver.END_BREAK, "Resume task", ex, id), action(ActionReceiver.EXTEND, "Extend break", ex, id))
        NotificationEvents.TASK_END -> listOf(action(ActionReceiver.COMPLETE, "Complete", ex, id), action(ActionReceiver.CONTINUE, "Continue", ex, id), action(ActionReceiver.EXTEND, "Extend", ex, id))
        NotificationEvents.OVERTIME -> listOf(action(ActionReceiver.COMPLETE, "Complete", ex, id), action(ActionReceiver.CONTINUE, "Continue", ex, id), action(ActionReceiver.RESCHEDULE, "Reschedule", ex, id))
        NotificationEvents.IDLE -> listOf(action(ActionReceiver.START_NEXT, "Start task", ex, id), action(ActionReceiver.BREAK, "Take break", ex, id), action(ActionReceiver.SNOOZE, "Snooze", ex, id))
        NotificationEvents.GYM_REMINDER -> listOf(action(ActionReceiver.START_TASK, "Start workout", ex, id), action(ActionReceiver.SNOOZE, "Snooze", ex, id))
        NotificationEvents.GYM_REST_DONE -> listOf(action(ActionReceiver.NEXT_SET, "Next set", ex, id), action(ActionReceiver.EXTEND, "Extend rest", ex, id))
        NotificationEvents.NEXT_TASK -> listOf(action(ActionReceiver.START_TASK, "Start", ex, id), action(ActionReceiver.SKIP_TASK, "Skip", ex, id))
        NotificationEvents.END_DAY -> listOf(action(ActionReceiver.OPEN_END_DAY, "End Day", ex, id), action(ActionReceiver.DISMISS, "Continue", ex, id))
        NotificationEvents.STREAK -> listOf(action(ActionReceiver.OPEN_DASHBOARD, "View dashboard", ex, id), action(ActionReceiver.DISMISS, "Dismiss", ex, id))
        else -> emptyList()
    }

    /**
     * Posts an alerting notification shaped like a phone message (HIGH importance, sound + vibration,
     * message category, not ongoing, not grouped) so the user can check that the watch app forwards Kairo.
     */
    suspend fun testWatch(cfg: AppSettings) {
        val title = "${cfg.profile.appName}: watch test"
        val text = "If this shows on your watch, Kairo alerts and the timer card will too."
        if (canPost()) {
            val ex = mapOf<String, String?>()
            val ok = action(ActionReceiver.DISMISS, "OK", ex, NotificationIds.forEvent("watch_test"))
            val n = NotificationCompat.Builder(context, Channels.REMINDERS)
                .setSmallIcon(R.drawable.ic_notification).setContentTitle(title).setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setPriority(NotificationCompat.PRIORITY_HIGH).setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setDefaults(Notification.DEFAULT_ALL).setAutoCancel(true).setLocalOnly(false)
                .addAction(ok).extend(NotificationCompat.WearableExtender().addAction(ok))
                .build()
            runCatching { manager.notify(NotificationIds.forEvent("watch_test"), n) }
        }
        db.notificationRecords().insert(NotificationRecord(event = "test", title = title, text = text, at = time.now()))
    }

    suspend fun test(cfg: AppSettings) {
        val e = EngineEvent("test", "${cfg.profile.appName} test", "Notifications are working.")
        if (canPost()) {
            val n = NotificationCompat.Builder(context, Channels.REMINDERS)
                .setSmallIcon(R.drawable.ic_notification).setContentTitle(e.title).setContentText(e.text).setAutoCancel(true).build()
            runCatching { manager.notify(NotificationIds.forEvent("test"), n) }
        }
        db.notificationRecords().insert(NotificationRecord(event = "test", title = e.title, text = e.text, at = time.now()))
    }
}
