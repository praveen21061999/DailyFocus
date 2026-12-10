package com.dailyfocus.app.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.dailyfocus.app.core.TimeSource
import com.dailyfocus.app.core.TimeUtil
import com.dailyfocus.app.data.db.*
import com.dailyfocus.app.data.repo.ReminderSync
import com.dailyfocus.app.data.settings.SettingsStore
import com.dailyfocus.app.domain.TimerMath
import java.time.LocalDate

/**
 * AlarmManager scheduling for timer phase ends, idle thresholds and reminders.
 * Exact alarms are used when the user/system allows them; otherwise inexact
 * allow-while-idle alarms are used and the UI explains the possible delay.
 */
class AlarmScheduler(
    private val context: Context,
    private val db: AppDatabase,
    private val settings: SettingsStore,
    private val time: TimeSource,
) : ReminderSync {
    private val am = context.getSystemService(AlarmManager::class.java)
    private val prefs = context.getSharedPreferences("alarms", Context.MODE_PRIVATE)

    companion object {
        const val CODE_PHASE = 1001
        const val CODE_IDLE = 1002
        const val CODE_START_DAY = 1003
        const val CODE_END_DAY = 1004
        const val CODE_OVERTIME = 1005
        const val CODE_WEEKLY = 1006
        private const val KEY_REMINDER_CODES = "reminder_codes"
        private const val KEY_IDLE_NEXT = "idle_next_at"
        private const val KEY_IDLE_FOR = "idle_for"
    }

    fun canExact(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()

    private fun pending(code: Int, build: Intent.() -> Unit): PendingIntent {
        val i = Intent(context, AlarmReceiver::class.java).apply(build)
        return PendingIntent.getBroadcast(context, code, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun setAt(at: Long, pi: PendingIntent) {
        try {
            if (canExact()) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        } catch (_: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        }
    }

    private fun cancel(code: Int, action: String) {
        am.cancel(pending(code) { this.action = action })
    }

    // ---------------------------------------------------------------- timer phase

    fun schedulePhase(state: ActiveTimerState) {
        val endsAt = if (state.phaseAlerted) null else TimerMath.phaseEndsAt(state)
        if (endsAt == null) { cancel(CODE_PHASE, AlarmReceiver.PHASE); return }
        setAt(endsAt, pending(CODE_PHASE) { action = AlarmReceiver.PHASE; putExtra(AlarmReceiver.EXTRA_VERSION, state.version) })
    }

    /** Repeated overtime reminders (Settings → Notifications → repeat interval). */
    suspend fun scheduleOvertime(state: ActiveTimerState) {
        val cfg = settings.current()
        val end = if (state.mode == TimerMode.NONE || state.paused || state.phasePlannedMs <= 0) null
        else state.phaseStartedAt + (state.phasePlannedMs - state.phaseAccumMs)
        val repeat = cfg.notifications.repeatMin
        if (end == null || !state.phaseAlerted || repeat <= 0 || !cfg.notifications.enabled(com.dailyfocus.app.data.settings.NotificationEvents.OVERTIME)) {
            cancel(CODE_OVERTIME, AlarmReceiver.OVERTIME); return
        }
        val now = time.now()
        val step = repeat * 60_000L
        val k = ((now - end) / step) + 1
        setAt(end + k * step, pending(CODE_OVERTIME) { action = AlarmReceiver.OVERTIME; putExtra(AlarmReceiver.EXTRA_VERSION, state.version) })
    }

    // ---------------------------------------------------------------- idle

    suspend fun scheduleIdle(open: TimeInterval?, day: DaySession?) {
        val cfg = settings.current()
        val enabled = cfg.features.idleTracking && cfg.features.idleNotifications && cfg.notifications.enabled(com.dailyfocus.app.data.settings.NotificationEvents.IDLE)
        if (!enabled || open == null || open.kind != IntervalKind.IDLE || day?.state != DayState.ACTIVE) {
            cancel(CODE_IDLE, AlarmReceiver.IDLE); prefs.edit().remove(KEY_IDLE_FOR).remove(KEY_IDLE_NEXT).apply(); return
        }
        val stored = if (prefs.getString(KEY_IDLE_FOR, null) == open.id) prefs.getLong(KEY_IDLE_NEXT, 0L) else 0L
        val at = if (stored > 0) stored else open.startAt + cfg.notifications.idleThresholdMin * 60_000L
        prefs.edit().putString(KEY_IDLE_FOR, open.id).putLong(KEY_IDLE_NEXT, at).apply()
        setAt(maxOf(at, time.now() + 1_000), pending(CODE_IDLE) { action = AlarmReceiver.IDLE; putExtra(AlarmReceiver.EXTRA_INTERVAL, open.id) })
    }

    /** After an idle alert (or snooze), schedule the next one for the same idle period. */
    suspend fun rescheduleIdleAfter(intervalId: String, minutes: Int) {
        if (minutes <= 0) { prefs.edit().putString(KEY_IDLE_FOR, intervalId).putLong(KEY_IDLE_NEXT, Long.MAX_VALUE / 2).apply(); cancel(CODE_IDLE, AlarmReceiver.IDLE); return }
        val at = time.now() + minutes * 60_000L
        prefs.edit().putString(KEY_IDLE_FOR, intervalId).putLong(KEY_IDLE_NEXT, at).apply()
        setAt(at, pending(CODE_IDLE) { action = AlarmReceiver.IDLE; putExtra(AlarmReceiver.EXTRA_INTERVAL, intervalId) })
    }

    // ---------------------------------------------------------------- reminders

    /**
     * Cancels every previously scheduled reminder and schedules the current set for today and
     * tomorrow. Called after task changes, imports, boot and time-zone changes, so deleted or
     * moved tasks never fire outdated reminders and nothing is scheduled twice.
     */
    override suspend fun sync() {
        val cfg = settings.current()
        val old = prefs.getStringSet(KEY_REMINDER_CODES, emptySet()).orEmpty()
        old.forEach { code -> code.toIntOrNull()?.let { cancel(it, AlarmReceiver.REMINDER) } }
        cancel(CODE_START_DAY, AlarmReceiver.START_DAY)
        cancel(CODE_END_DAY, AlarmReceiver.END_DAY)
        cancel(CODE_WEEKLY, AlarmReceiver.WEEKLY)
        if (!cfg.notifications.master) { prefs.edit().putStringSet(KEY_REMINDER_CODES, emptySet()).apply(); return }

        val now = time.now()
        val zone = time.zone()
        val today = time.today()
        val codes = mutableSetOf<String>()
        val tasks = db.tasks().getRemindable(today.toString()).filter { it.date <= today.plusDays(1).toString() }
        for (t in tasks) {
            val start = t.plannedStartMin ?: continue
            val lead = t.reminderLeadMin ?: cfg.notifications.leadMin
            val at = TimeUtil.epochAt(LocalDate.parse(t.date), start - lead, zone)
            if (at <= now) continue
            val code = 10_000 + (t.id.hashCode() and 0x7FFFFF)
            val gym = t.timerType == TimerType.WORKOUT
            setAt(at, pending(code) {
                action = AlarmReceiver.REMINDER
                putExtra(AlarmReceiver.EXTRA_TASK, t.id)
                putExtra(AlarmReceiver.EXTRA_PLANNED, start)
                putExtra(AlarmReceiver.EXTRA_GYM, gym)
            })
            codes += code.toString()
        }
        prefs.edit().putStringSet(KEY_REMINDER_CODES, codes).apply()

        // Start/End Day reminders for the next occurrence.
        val todaySession = db.days().getByDate(today.toString())
        if (cfg.notifications.startDayReminder) {
            val startDate = if (todaySession == null || todaySession.state == DayState.NOT_STARTED) today else today.plusDays(1)
            val at = TimeUtil.epochAt(startDate, cfg.schedule.dayStartMin, zone).let { if (it <= now) TimeUtil.epochAt(startDate.plusDays(1), cfg.schedule.dayStartMin, zone) else it }
            setAt(at, pending(CODE_START_DAY) { action = AlarmReceiver.START_DAY })
        }
        if (cfg.extras.weeklyReview && cfg.notifications.enabled(com.dailyfocus.app.data.settings.NotificationEvents.WEEKLY)) {
            var d = today
            while (d.dayOfWeek.value != cfg.extras.weeklyReviewDay.coerceIn(1, 7)) d = d.plusDays(1)
            var at = TimeUtil.epochAt(d, cfg.extras.weeklyReviewMin, zone)
            if (at <= now) at = TimeUtil.epochAt(d.plusWeeks(1), cfg.extras.weeklyReviewMin, zone)
            setAt(at, pending(CODE_WEEKLY) { action = AlarmReceiver.WEEKLY })
        }
        val open = db.days().getOpen()
        if (cfg.notifications.endDayReminder && open != null) {
            val at = TimeUtil.epochAt(LocalDate.parse(open.date), open.plannedEndMin, zone)
            if (at > now) setAt(at, pending(CODE_END_DAY) { action = AlarmReceiver.END_DAY })
        }
    }

    /** One-off snoozed re-post of a notification. */
    fun snooze(minutes: Int, event: String, title: String, text: String, taskId: String?) {
        val code = 50_000 + ((event + (taskId ?: "")).hashCode() and 0xFFFF)
        setAt(time.now() + minutes * 60_000L, pending(code) {
            action = AlarmReceiver.SNOOZED
            putExtra(AlarmReceiver.EXTRA_EVENT, event)
            putExtra(AlarmReceiver.EXTRA_TITLE, title)
            putExtra(AlarmReceiver.EXTRA_TEXT, text)
            taskId?.let { putExtra(AlarmReceiver.EXTRA_TASK, it) }
        })
    }
}
