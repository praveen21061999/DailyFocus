package com.dailyfocus.app.service

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.os.SystemClock
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.view.View
import android.widget.RemoteViews
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.dailyfocus.app.R
import com.dailyfocus.app.core.TimeUtil
import com.dailyfocus.app.data.db.*
import com.dailyfocus.app.data.settings.AppSettings
import com.dailyfocus.app.domain.TimerMath
import com.dailyfocus.app.ui.MainActivity
import kotlinx.coroutines.launch

/** Home-screen widget: current timer (system-rendered chronometer), today's progress and quick actions. */
class TimerWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        val ep = context.entryPoint()
        val pending = goAsync()
        ep.scope().launch {
            try { WidgetUpdater.refresh(context) } finally { pending.finish() }
        }
    }
}

object WidgetUpdater {
    private fun ids(context: Context): IntArray =
        AppWidgetManager.getInstance(context).getAppWidgetIds(ComponentName(context, TimerWidget::class.java))

    /** Rebuilds the widget from persisted state. Cheap: called on every engine state change. */
    suspend fun refresh(context: Context) {
        val widgetIds = ids(context)
        if (widgetIds.isEmpty()) return
        val ep = context.entryPoint()
        val db = ep.db()
        val time = ep.time()
        val cfg = ep.settings().current()
        val state = db.activeTimer().get() ?: ActiveTimerState()
        val task = state.taskId?.let { db.tasks().get(it) }
        val day = db.days().getOpen()
        val date = day?.date ?: time.today().toString()
        val tasks = db.tasks().getByDate(date)
        val eligible = tasks.filter { it.countsForStreak && it.status != TaskStatus.RESCHEDULED }
        val done = eligible.count { it.status == TaskStatus.COMPLETED }
        val next = tasks.filter { it.status == TaskStatus.PENDING || it.status == TaskStatus.PAUSED }
            .sortedWith(compareBy({ it.plannedStartMin ?: Int.MAX_VALUE }, { it.sortOrder })).firstOrNull()
        val views = build(context, state, task, next, done, eligible.size, cfg, time.now())
        AppWidgetManager.getInstance(context).updateAppWidget(widgetIds, views)
    }

    private fun broadcast(context: Context, action: String, code: Int, extras: Map<String, String?> = emptyMap()): PendingIntent {
        val i = Intent(context, ActionReceiver::class.java).setAction(action)
        extras.forEach { (k, v) -> if (v != null) i.putExtra(k, v) }
        return PendingIntent.getBroadcast(context, code, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun build(
        context: Context, s: ActiveTimerState, task: TaskEntity?, next: TaskEntity?, done: Int, total: Int, cfg: AppSettings, now: Long,
    ): RemoteViews {
        val v = RemoteViews(context.packageName, R.layout.widget_timer)
        val open = PendingIntent.getActivity(
            context, 90, Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_ROUTE, if (s.mode == TimerMode.NONE) "dashboard" else "focus")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        v.setOnClickPendingIntent(R.id.widget_root, open)
        v.setProgressBar(R.id.widget_progress, 100, if (total == 0) 0 else done * 100 / total, false)
        val progressText = if (total == 0) "No tasks yet" else "$done of $total done today"
        if (s.mode == TimerMode.NONE) {
            v.setTextViewText(R.id.widget_title, cfg.profile.appName)
            v.setViewVisibility(R.id.widget_chrono, View.GONE)
            v.setViewVisibility(R.id.widget_idle_text, View.VISIBLE)
            v.setTextViewText(R.id.widget_idle_text, next?.name ?: "All clear")
            v.setTextViewText(R.id.widget_subtitle, (if (next != null) "Up next · " else "") + progressText)
            v.setImageViewResource(R.id.widget_main, R.drawable.ic_w_play)
            v.setInt(R.id.widget_main, "setBackgroundResource", R.drawable.widget_btn_go)
            v.setOnClickPendingIntent(R.id.widget_main, broadcast(context, ActionReceiver.START_NEXT, 91))
            v.setViewVisibility(R.id.widget_done, View.GONE)
            return v
        }
        val snap = TimerMath.snapshot(s, now)
        val title = if (s.mode == TimerMode.BREAK) "Break" else task?.name ?: "Task"
        v.setTextViewText(R.id.widget_title, title)
        v.setViewVisibility(R.id.widget_idle_text, View.GONE)
        v.setViewVisibility(R.id.widget_chrono, View.VISIBLE)
        val elapsedNow = SystemClock.elapsedRealtime()
        val countDown = snap.phaseRemainingMs != null && snap.phaseRemainingMs > 0
        val base = when {
            countDown -> elapsedNow + snap.phaseRemainingMs!!
            snap.phaseRemainingMs != null -> elapsedNow - snap.phaseOvertimeMs
            else -> elapsedNow - snap.phaseElapsedMs
        }
        v.setChronometer(R.id.widget_chrono, base, if (!countDown && snap.phaseOvertimeMs > 0) "+%s" else null, !s.paused)
        v.setChronometerCountDown(R.id.widget_chrono, countDown)
        val phase = when (s.phase) {
            Phase.FOCUS -> "Focus ${s.completedFocusCount + 1}"
            Phase.SHORT_BREAK, Phase.LONG_BREAK, Phase.BREAK -> "Break"
            Phase.WORKOUT -> "Workout"
            Phase.WORKOUT_REST -> "Rest"
            Phase.RUNNING -> if (s.timerType == TimerType.STOPWATCH) "Stopwatch" else "Countdown"
        }
        v.setTextViewText(R.id.widget_subtitle, (if (s.paused) "Paused · " else "") + "$phase · " + progressText)
        val ex = mapOf(ActionReceiver.EXTRA_EXECUTION to s.executionId)
        v.setImageViewResource(R.id.widget_main, if (s.paused) R.drawable.ic_w_play else R.drawable.ic_w_pause)
        v.setInt(R.id.widget_main, "setBackgroundResource", if (s.paused) R.drawable.widget_btn_go else R.drawable.widget_btn_stop)
        v.setOnClickPendingIntent(R.id.widget_main, broadcast(context, if (s.paused) ActionReceiver.RESUME else ActionReceiver.PAUSE, 92, ex))
        if (s.mode == TimerMode.BREAK) {
            v.setViewVisibility(R.id.widget_done, View.GONE)
        } else {
            v.setViewVisibility(R.id.widget_done, View.VISIBLE)
            v.setOnClickPendingIntent(R.id.widget_done, broadcast(context, ActionReceiver.COMPLETE, 93, ex))
        }
        return v
    }
}

/** Quick Settings tile: shows the running timer state; tap to pause/resume, or start the next task. */
class FocusTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        refresh()
    }

    override fun onClick() {
        super.onClick()
        val ep = applicationContext.entryPoint()
        ep.scope().launch {
            val e = ep.engine()
            val s = ep.db().activeTimer().get() ?: ActiveTimerState()
            when {
                s.mode == TimerMode.NONE -> e.nextPendingTask()?.let { e.startTask(it.id) } ?: run {
                    val day = ep.db().days().getOpen()
                    val date = day?.date ?: ep.time().today().toString()
                    ep.db().tasks().getByDate(date).firstOrNull { it.status == TaskStatus.PENDING || it.status == TaskStatus.PAUSED }?.let { e.startTask(it.id) }
                }
                s.paused -> e.resume(s.executionId)
                else -> e.pause(s.executionId)
            }
            refresh()
        }
    }

    private fun refresh() {
        val ep = applicationContext.entryPoint()
        ep.scope().launch(kotlinx.coroutines.Dispatchers.Main) {
            val s = ep.db().activeTimer().get() ?: ActiveTimerState()
            val name = s.taskId?.let { ep.db().tasks().get(it)?.name }
            val tile = qsTile ?: return@launch
            when {
                s.mode == TimerMode.NONE -> { tile.state = Tile.STATE_INACTIVE; tile.label = "Start focus" }
                s.paused -> { tile.state = Tile.STATE_INACTIVE; tile.label = "Resume" }
                else -> { tile.state = Tile.STATE_ACTIVE; tile.label = if (s.mode == TimerMode.BREAK) "On break" else "Focusing" }
            }
            if (Build.VERSION.SDK_INT >= 29) tile.subtitle = name ?: if (s.mode == TimerMode.NONE) "Next task" else ""
            tile.icon = Icon.createWithResource(this@FocusTileService, R.drawable.ic_tile)
            tile.updateTile()
        }
    }

    companion object {
        fun requestUpdate(context: Context) {
            runCatching { requestListeningState(context, ComponentName(context, FocusTileService::class.java)) }
        }
    }
}

/** Launcher long-press shortcuts. */
object AppShortcuts {
    fun publish(context: Context) {
        fun intent(route: String) = Intent(context, MainActivity::class.java).setAction(Intent.ACTION_VIEW).putExtra(MainActivity.EXTRA_ROUTE, route)
        val list = listOf(
            ShortcutInfoCompat.Builder(context, "start_focus").setShortLabel("Start focus").setLongLabel("Start next task")
                .setIcon(IconCompat.createWithResource(context, R.drawable.ic_w_play)).setIntent(intent("startnext")).build(),
            ShortcutInfoCompat.Builder(context, "add_task").setShortLabel("Add task")
                .setIcon(IconCompat.createWithResource(context, R.drawable.ic_w_check)).setIntent(intent("task/new")).build(),
            ShortcutInfoCompat.Builder(context, "habits").setShortLabel("Habits")
                .setIcon(IconCompat.createWithResource(context, R.drawable.ic_tile)).setIntent(intent("habits")).build(),
            ShortcutInfoCompat.Builder(context, "review").setShortLabel("Weekly review")
                .setIcon(IconCompat.createWithResource(context, R.drawable.ic_tile)).setIntent(intent("review")).build(),
        )
        runCatching { ShortcutManagerCompat.setDynamicShortcuts(context, list) }
    }
}
