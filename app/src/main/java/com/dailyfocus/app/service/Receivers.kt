package com.dailyfocus.app.service

import android.app.Notification
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.dailyfocus.app.core.TimeSource
import com.dailyfocus.app.data.db.*
import com.dailyfocus.app.data.settings.AppSettings
import com.dailyfocus.app.data.settings.NotificationEvents
import com.dailyfocus.app.data.settings.SettingsStore
import com.dailyfocus.app.engine.DayEngine
import com.dailyfocus.app.engine.EngineEffects
import com.dailyfocus.app.engine.EngineEvent
import com.dailyfocus.app.ui.MainActivity
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@EntryPoint
@InstallIn(SingletonComponent::class)
interface ServiceEntryPoint {
    fun engine(): DayEngine
    fun alarms(): AlarmScheduler
    fun notifier(): Notifier
    fun settings(): SettingsStore
    fun db(): AppDatabase
    fun time(): TimeSource
    fun scope(): CoroutineScope
    fun backup(): com.dailyfocus.app.backup.BackupManager
    fun sound(): FocusSoundPlayer
    fun guard(): FocusGuard
}

fun Context.entryPoint(): ServiceEntryPoint = EntryPointAccessors.fromApplication(applicationContext, ServiceEntryPoint::class.java)

/** Runs suspend work from a receiver without blocking the main thread. */
private fun BroadcastReceiver.async(context: Context, block: suspend ServiceEntryPoint.() -> Unit) {
    val ep = context.entryPoint()
    val pending = goAsync()
    ep.scope().launch {
        try { ep.block() } finally { pending.finish() }
    }
}

/** Connects engine changes to alarms, the ongoing notification and the foreground service. */
class AndroidEffects(
    private val context: Context,
    private val alarms: AlarmScheduler,
    private val notifier: Notifier,
    private val sound: FocusSoundPlayer,
    private val guard: FocusGuard,
) : EngineEffects {

    override suspend fun onStateChanged(state: ActiveTimerState, day: DaySession?, openInterval: TimeInterval?, settings: AppSettings) {
        runCatching { sound.update(state, settings, System.currentTimeMillis()) }
        runCatching { guard.update(state, settings) }
        runCatching { WidgetUpdater.refresh(context) }
        FocusTileService.requestUpdate(context)
        alarms.schedulePhase(state)
        alarms.scheduleOvertime(state)
        alarms.scheduleIdle(openInterval, day)
        runCatching { notifier.syncWatch(state, settings) }
        if (state.mode == TimerMode.NONE || !settings.notifications.persistentTimer || !settings.notifications.enabled(NotificationEvents.ACTIVE)) {
            TimerService.latest = null
            if (TimerService.running) runCatching { context.startService(Intent(context, TimerService::class.java).setAction(TimerService.STOP)) }
            notifier.cancelTimer()
            return
        }
        val n = notifier.buildTimer(state, settings)
        TimerService.latest = n
        if (settings.timer.foregroundService) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, TimerService::class.java))
            } catch (e: Exception) {
                // Background start not permitted (Android 12+ restrictions): fall back to a plain ongoing notification.
                notifier.showTimer(n)
            }
        } else {
            notifier.showTimer(n)
        }
    }

    override suspend fun onEvent(event: EngineEvent, settings: AppSettings) {
        notifier.postEvent(event, settings)
    }
}

/**
 * Foreground service that only holds the ongoing timer notification so Android keeps the
 * process alive while a timer runs. It runs no loops: time is derived from persisted timestamps
 * and the notification chronometer is rendered by the system.
 */
class TimerService : Service() {
    companion object {
        const val STOP = "com.dailyfocus.app.STOP_TIMER_SERVICE"
        @Volatile var latest: Notification? = null
        @Volatile var running = false
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            stopNow()
            return START_NOT_STICKY
        }
        val n = latest
        if (n == null) {
            // startForegroundService() obliges us to call startForeground() before stopping.
            startFg(androidx.core.app.NotificationCompat.Builder(this, Channels.TIMER).setSmallIcon(com.dailyfocus.app.R.drawable.ic_notification).setContentTitle("Kairo").setSilent(true).build())
            stopNow()
            return START_NOT_STICKY
        }
        startFg(n)
        running = true
        return START_NOT_STICKY
    }

    private fun stopNow() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        running = false
        stopSelf()
    }

    private fun startFg(n: Notification) {
        try {
            ServiceCompat.startForeground(
                this, NotificationIds.TIMER, n,
                if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0,
            )
        } catch (e: Exception) {
            entryPoint().notifier().showTimer(n)
        }
    }

    override fun onDestroy() {
        running = false
        super.onDestroy()
    }
}

/** Handles notification action buttons. Every action is validated against current state. */
class ActionReceiver : BroadcastReceiver() {
    companion object {
        const val PAUSE = "com.dailyfocus.app.action.PAUSE"
        const val RESUME = "com.dailyfocus.app.action.RESUME"
        const val COMPLETE = "com.dailyfocus.app.action.COMPLETE"
        const val BREAK = "com.dailyfocus.app.action.BREAK"
        const val END_BREAK = "com.dailyfocus.app.action.END_BREAK"
        const val EXTEND = "com.dailyfocus.app.action.EXTEND"
        const val CONTINUE = "com.dailyfocus.app.action.CONTINUE"
        const val START_TASK = "com.dailyfocus.app.action.START_TASK"
        const val SKIP_TASK = "com.dailyfocus.app.action.SKIP_TASK"
        const val START_NEXT = "com.dailyfocus.app.action.START_NEXT"
        const val START_DAY = "com.dailyfocus.app.action.START_DAY"
        const val OPEN_END_DAY = "com.dailyfocus.app.action.OPEN_END_DAY"
        const val OPEN_DASHBOARD = "com.dailyfocus.app.action.OPEN_DASHBOARD"
        const val RESCHEDULE = "com.dailyfocus.app.action.RESCHEDULE"
        const val SNOOZE = "com.dailyfocus.app.action.SNOOZE"
        const val DISMISS = "com.dailyfocus.app.action.DISMISS"
        const val NEXT_SET = "com.dailyfocus.app.action.NEXT_SET"
        const val COMPLETE_SET = "com.dailyfocus.app.action.COMPLETE_SET"

        const val EXTRA_EXECUTION = "execution"
        const val EXTRA_VERSION = "version"
        const val EXTRA_TASK = "task"
        const val EXTRA_EVENT = "event"
        const val EXTRA_TITLE = "title"
        const val EXTRA_TEXT = "text"
        const val EXTRA_NOTIFICATION_ID = "notification_id"
    }

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val exec = intent.getStringExtra(EXTRA_EXECUTION)
        val taskId = intent.getStringExtra(EXTRA_TASK)
        val notificationId = intent.getIntExtra(EXTRA_NOTIFICATION_ID, -1)

        // Actions that need the UI open an activity (allowed from a notification tap).
        when (action) {
            OPEN_END_DAY, OPEN_DASHBOARD, RESCHEDULE -> {
                val route = when (action) { OPEN_END_DAY -> "endday"; RESCHEDULE -> taskId?.let { "task/$it" } ?: "tasks"; else -> "dashboard" }
                context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra(MainActivity.EXTRA_ROUTE, route))
                if (notificationId >= 0) context.entryPoint().notifier().cancel(notificationId)
                return
            }
        }

        async(context) {
            val e = engine()
            when (action) {
                PAUSE -> e.pause(exec)
                RESUME -> e.resume(exec)
                COMPLETE -> e.complete(exec)
                BREAK -> {
                    val s = db().activeTimer().get()
                    if (exec == null || s?.executionId == exec) e.takeBreak()
                }
                END_BREAK -> {
                    val s = db().activeTimer().get()
                    if (exec == null || s?.executionId == exec || s?.mode == TimerMode.BREAK) e.endBreak(resumePrevious = true)
                }
                EXTEND -> e.extend(5, exec)
                CONTINUE -> {
                    val s = db().activeTimer().get()
                    if (exec == null || s?.executionId == exec) e.continueFocus()
                }
                NEXT_SET -> {
                    val s = db().activeTimer().get()
                    if (s?.mode == TimerMode.WORKOUT && (exec == null || s.executionId == exec)) {
                        if (s.phase == Phase.WORKOUT_REST) e.endBreak() else e.completeSet()
                    }
                }
                COMPLETE_SET -> {
                    val s = db().activeTimer().get()
                    if (s?.mode == TimerMode.WORKOUT && (exec == null || s.executionId == exec)) e.completeSet()
                }
                START_TASK -> if (taskId != null) {
                    val t = db().tasks().get(taskId)
                    if (t != null && (t.status == TaskStatus.PENDING || t.status == TaskStatus.PAUSED)) e.startTask(taskId, switchFromActive = false)
                }
                SKIP_TASK -> if (taskId != null) {
                    val t = db().tasks().get(taskId)
                    if (t != null && t.status == TaskStatus.PENDING) e.skipTask(taskId)
                }
                START_NEXT -> e.nextPendingTask()?.let { e.startTask(it.id) }
                START_DAY -> e.startDay()
                SNOOZE -> {
                    val cfg = settings().current()
                    val event = intent.getStringExtra(EXTRA_EVENT).orEmpty()
                    if (event == NotificationEvents.IDLE) {
                        db().intervals().getOpen().lastOrNull()?.let { alarms().rescheduleIdleAfter(it.id, cfg.notifications.snoozeMin) }
                    } else {
                        alarms().snooze(cfg.notifications.snoozeMin, event, intent.getStringExtra(EXTRA_TITLE).orEmpty(), intent.getStringExtra(EXTRA_TEXT).orEmpty(), taskId)
                    }
                }
                DISMISS -> Unit
            }
            if (notificationId >= 0) notifier().cancel(notificationId)
            db().notificationRecords().insert(NotificationRecord(event = intent.getStringExtra(EXTRA_EVENT) ?: "timer", title = "Action", text = action.substringAfterLast('.'), at = time().now(), taskId = taskId, actionTaken = action.substringAfterLast('.')))
        }
    }
}

/** Alarm callbacks: phase ends, idle thresholds, reminders. */
class AlarmReceiver : BroadcastReceiver() {
    companion object {
        const val PHASE = "com.dailyfocus.app.alarm.PHASE"
        const val IDLE = "com.dailyfocus.app.alarm.IDLE"
        const val REMINDER = "com.dailyfocus.app.alarm.REMINDER"
        const val START_DAY = "com.dailyfocus.app.alarm.START_DAY"
        const val END_DAY = "com.dailyfocus.app.alarm.END_DAY"
        const val SNOOZED = "com.dailyfocus.app.alarm.SNOOZED"
        const val OVERTIME = "com.dailyfocus.app.alarm.OVERTIME"
        const val WEEKLY = "com.dailyfocus.app.alarm.WEEKLY"
        const val EXTRA_VERSION = "version"
        const val EXTRA_INTERVAL = "interval"
        const val EXTRA_TASK = "task"
        const val EXTRA_PLANNED = "planned"
        const val EXTRA_GYM = "gym"
        const val EXTRA_EVENT = "event"
        const val EXTRA_TITLE = "title"
        const val EXTRA_TEXT = "text"
    }

    override fun onReceive(context: Context, intent: Intent) {
        async(context) {
            val cfg = settings().current()
            when (intent.action) {
                PHASE -> engine().onPhaseDue(intent.getLongExtra(EXTRA_VERSION, -1))
                WEEKLY -> {
                    notifier().postEvent(EngineEvent(NotificationEvents.WEEKLY, "Your weekly review is ready", "See your best day, focus trend and tips for next week."), cfg)
                    alarms().sync()
                }
                OVERTIME -> {
                    val s = db().activeTimer().get() ?: return@async
                    if (s.version != intent.getLongExtra(EXTRA_VERSION, -1) || s.mode == TimerMode.NONE || s.paused) return@async
                    val snap = com.dailyfocus.app.domain.TimerMath.snapshot(s, time().now())
                    if (snap.phaseOvertimeMs <= 0) return@async
                    val name = s.taskId?.let { db().tasks().get(it)?.name } ?: "Break"
                    notifier().postEvent(EngineEvent(NotificationEvents.OVERTIME, "Overtime: ${com.dailyfocus.app.core.TimeUtil.formatDuration(snap.phaseOvertimeMs, false)}", "\"$name\" is past its planned time.", s.taskId, s.executionId, s.version), cfg)
                    alarms().scheduleOvertime(s)
                }
                IDLE -> {
                    val id = intent.getStringExtra(EXTRA_INTERVAL) ?: return@async
                    if (engine().onIdleAlarm(id) != null) alarms().rescheduleIdleAfter(id, cfg.notifications.repeatMin)
                }
                REMINDER -> {
                    val id = intent.getStringExtra(EXTRA_TASK) ?: return@async
                    val t = db().tasks().get(id) ?: return@async
                    // validate: still pending, same planned time, not deleted
                    if (t.deleted || t.status !in setOf(TaskStatus.PENDING, TaskStatus.PAUSED) || t.plannedStartMin != intent.getIntExtra(EXTRA_PLANNED, -1)) return@async
                    val gym = intent.getBooleanExtra(EXTRA_GYM, false)
                    val time = com.dailyfocus.app.core.TimeUtil.formatMinuteOfDay(t.plannedStartMin!!, cfg.schedule.use24h)
                    notifier().postEvent(
                        EngineEvent(if (gym) NotificationEvents.GYM_REMINDER else NotificationEvents.UPCOMING, if (gym) "Workout at $time" else "Up next at $time", t.name, taskId = t.id), cfg,
                    )
                }
                START_DAY -> {
                    val today = time().today().toString()
                    val day = db().days().getByDate(today)
                    if (day == null || day.state == DayState.NOT_STARTED) notifier().postEvent(EngineEvent(NotificationEvents.START_DAY, "Ready to start your day?", "Tap Start Day to begin tracking."), cfg)
                    alarms().sync()
                }
                END_DAY -> {
                    if (db().days().getOpen()?.state == DayState.ACTIVE) notifier().postEvent(EngineEvent(NotificationEvents.END_DAY, "Planned day end reached", "End the day to save your summary, or keep going."), cfg)
                }
                SNOOZED -> notifier().postEvent(
                    EngineEvent(intent.getStringExtra(EXTRA_EVENT).orEmpty(), intent.getStringExtra(EXTRA_TITLE).orEmpty(), intent.getStringExtra(EXTRA_TEXT).orEmpty(), intent.getStringExtra(EXTRA_TASK)), cfg,
                )
            }
        }
    }
}

/** Boot, app update, clock and time-zone changes: reconcile persisted state and restore alarms. */
class SystemEventReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED, Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED, "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED" -> async(context) {
                engine().reconcile()
                alarms().sync()
            }
        }
    }
}
