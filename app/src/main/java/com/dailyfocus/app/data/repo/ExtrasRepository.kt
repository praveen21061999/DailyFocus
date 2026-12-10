package com.dailyfocus.app.data.repo

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import androidx.room.withTransaction
import com.dailyfocus.app.core.TimeSource
import com.dailyfocus.app.core.TimeUtil
import com.dailyfocus.app.data.db.*
import com.dailyfocus.app.data.settings.SettingsStore
import com.dailyfocus.app.domain.DayOutcome
import com.dailyfocus.app.domain.Recurrence
import com.dailyfocus.app.domain.Streaks
import com.dailyfocus.app.domain.TimeAccounting
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.time.LocalDate

data class HabitStats(val current: Int, val longest: Int, val doneToday: Int, val last7: List<Boolean?>)

data class Estimate(val typicalMin: Int, val samples: Int, val avgPlannedMin: Int)

data class CalendarInfo(val id: Long, val name: String, val account: String, val color: Int)

data class Achievement(
    val id: String, val title: String, val description: String, val icon: String,
    val progress: Long, val target: Long,
) {
    val unlocked: Boolean get() = progress >= target
    val fraction: Float get() = if (target <= 0) 1f else (progress.toFloat() / target).coerceIn(0f, 1f)
}

data class WeeklyReview(
    val from: LocalDate,
    val to: LocalDate,
    val focusMs: Long,
    val lastWeekFocusMs: Long,
    val perDayFocus: List<Pair<LocalDate, Long>>,
    val lastWeekPerDayFocus: List<Long>,
    val bestDay: LocalDate?,
    val mostIdleHour: Int?,
    val mostFocusedHour: Int?,
    val completed: Int,
    val eligible: Int,
    val pomodoros: Int,
    val idleMs: Long,
    val breakMs: Long,
    val topTypes: List<Pair<ActivityClassification?, Long>>,
    val estimateRatio: Double?,
    val tips: List<String>,
)

/** Habits, smart estimates, read-only calendar import, achievements and the weekly review. */
class ExtrasRepository(
    private val context: Context,
    private val db: AppDatabase,
    private val settings: SettingsStore,
    private val time: TimeSource,
) {
    // ------------------------------------------------------------------ habits

    fun observeHabits(): Flow<List<Habit>> = db.habits().observeActive()
    fun observeChecks(from: LocalDate, to: LocalDate): Flow<List<HabitCheck>> = db.habits().observeChecks(from.toString(), to.toString())

    suspend fun saveHabit(h: Habit) = db.habits().upsert(if (h.createdAt == 0L) h.copy(createdAt = time.now()) else h)
    suspend fun archiveHabit(h: Habit) = db.habits().upsert(h.copy(archived = true))

    /** Adds (delta = +1) or removes (delta = -1) a check-in for [date]. */
    suspend fun checkIn(habit: Habit, date: LocalDate, delta: Int) {
        db.withTransaction {
            val existing = db.habits().check(habit.id, date.toString())
            val times = ((existing?.times ?: 0) + delta).coerceIn(0, maxOf(habit.targetPerDay, 1) * 3)
            when {
                existing == null && times > 0 -> db.habits().upsertCheck(HabitCheck(habitId = habit.id, date = date.toString(), times = times, at = time.now()))
                existing != null && times == 0 -> db.habits().deleteCheck(existing.id)
                existing != null -> db.habits().upsertCheck(existing.copy(times = times, at = time.now()))
            }
        }
    }

    fun habitStats(habit: Habit, checks: List<HabitCheck>, today: LocalDate): HabitStats {
        val byDate = checks.filter { it.habitId == habit.id }.associateBy { it.date }
        val created = if (habit.createdAt > 0) TimeUtil.dateOf(habit.createdAt, time.zone()) else today
        val first = (byDate.keys.minOfOrNull { LocalDate.parse(it) } ?: created).let { if (it.isBefore(created)) it else created }
        val doneToday = byDate[today.toString()]?.times ?: 0
        val target = maxOf(habit.targetPerDay, 1)
        val outcomes = generateSequence(first) { it.plusDays(1) }.takeWhile { !it.isAfter(today) }.map { d ->
            DayOutcome(d, (byDate[d.toString()]?.times ?: 0) >= target, !Recurrence.maskHas(habit.weekdayMask, d.dayOfWeek))
        }.toList()
        // Today only counts once it's done; an unfinished today never breaks the streak.
        val last = if (doneToday >= target) today else today.minusDays(1)
        val stats = Streaks.compute(outcomes.filter { !it.date.isAfter(last) }, last, true) { !Recurrence.maskHas(habit.weekdayMask, it.dayOfWeek) }
        val last7 = (6 downTo 0).map { i ->
            val d = today.minusDays(i.toLong())
            when {
                !Recurrence.maskHas(habit.weekdayMask, d.dayOfWeek) -> null
                else -> (byDate[d.toString()]?.times ?: 0) >= target
            }
        }
        return HabitStats(stats.current, stats.longest, doneToday, last7)
    }

    // ------------------------------------------------------------------ smart estimates

    /** Typical real duration of tasks with the same name, from completed history. */
    suspend fun estimateFor(name: String): Estimate? {
        val key = name.trim().lowercase()
        if (key.length < 3) return null
        val from = time.today().minusDays(120).toString()
        val past = db.tasks().getRange(from, time.today().toString())
            .filter { it.name.trim().lowercase() == key && it.status == TaskStatus.COMPLETED && it.focusMs > 60_000 }
        if (past.size < 2) return null
        val mins = past.map { (it.focusMs / 60_000L).toInt() }.sorted()
        val median = mins[mins.size / 2]
        return Estimate(((median + 2) / 5 * 5).coerceAtLeast(5), past.size, past.map { it.durationMin }.average().toInt())
    }

    /** Average of actual / planned for completed tasks in a range (1.2 = tasks take 20% longer than planned). */
    suspend fun estimateRatio(from: LocalDate, to: LocalDate): Double? {
        val done = db.tasks().getRange(from.toString(), to.toString()).filter { it.status == TaskStatus.COMPLETED && it.focusMs > 60_000 && it.durationMin > 0 }
        if (done.size < 3) return null
        return done.map { (it.focusMs / 60_000.0) / it.durationMin }.average()
    }

    // ------------------------------------------------------------------ calendar (read-only)

    fun hasCalendarPermission() = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    suspend fun calendars(): List<CalendarInfo> = withContext(Dispatchers.IO) {
        if (!hasCalendarPermission()) return@withContext emptyList()
        val out = mutableListOf<CalendarInfo>()
        runCatching {
            context.contentResolver.query(
                CalendarContract.Calendars.CONTENT_URI,
                arrayOf(CalendarContract.Calendars._ID, CalendarContract.Calendars.CALENDAR_DISPLAY_NAME, CalendarContract.Calendars.ACCOUNT_NAME, CalendarContract.Calendars.CALENDAR_COLOR),
                "${CalendarContract.Calendars.VISIBLE} = 1", null, null,
            )?.use { c -> while (c.moveToNext()) out += CalendarInfo(c.getLong(0), c.getString(1) ?: "Calendar", c.getString(2) ?: "", c.getInt(3)) }
        }
        out
    }

    /**
     * Copies the day's calendar events in as fixed, locked tasks (never writes to the calendar).
     * Idempotent via sourceKey; pending imported tasks whose event disappeared are removed.
     */
    suspend fun importCalendar(date: LocalDate): Int = withContext(Dispatchers.IO) {
        val cfg = settings.current()
        if (!cfg.extras.calendarImport || !hasCalendarPermission()) return@withContext 0
        val zone = time.zone()
        val start = date.atStartOfDay(zone).toInstant().toEpochMilli()
        val end = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also { android.content.ContentUris.appendId(it, start); android.content.ContentUris.appendId(it, end) }.build()
        data class Ev(val id: Long, val title: String, val begin: Long, val end: Long)
        val events = mutableListOf<Ev>()
        runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(CalendarContract.Instances.EVENT_ID, CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN, CalendarContract.Instances.END, CalendarContract.Instances.ALL_DAY, CalendarContract.Instances.CALENDAR_ID),
                null, null, CalendarContract.Instances.BEGIN,
            )?.use { c ->
                while (c.moveToNext()) {
                    if (c.getInt(4) == 1) continue
                    if (cfg.extras.calendarIds.isNotEmpty() && c.getLong(5) !in cfg.extras.calendarIds) continue
                    val b = c.getLong(2)
                    if (TimeUtil.dateOf(b, zone) != date) continue
                    events += Ev(c.getLong(0), c.getString(1)?.ifBlank { null } ?: "Calendar event", b, c.getLong(3))
                }
            }
        }
        val keys = events.map { "cal:${it.id}:${it.begin}" }.toSet()
        var added = 0
        db.withTransaction {
            val now = time.now()
            for (e in events) {
                val s = TimeUtil.minuteOfDay(e.begin, zone, date)
                val dur = ((e.end - e.begin) / 60_000L).toInt().coerceAtLeast(5)
                val row = db.tasks().insertIgnore(
                    TaskEntity(
                        name = e.title, description = "From your calendar", date = date.toString(), classificationId = SystemClassIds.PERSONAL,
                        scheduleType = ScheduleType.FIXED, plannedStartMin = s, plannedEndMin = s + dur, durationMin = dur,
                        timerType = TimerType.STOPWATCH, sourceKey = "cal:${e.id}:${e.begin}", notify = false, locked = true,
                        countsForStreak = false, icon = "laptop", createdAt = now, updatedAt = now,
                    ),
                )
                if (row != -1L) added++
            }
            db.tasks().getByDate(date.toString())
                .filter { it.sourceKey?.startsWith("cal:") == true && it.sourceKey !in keys && it.status == TaskStatus.PENDING && it.focusMs == 0L }
                .forEach { db.tasks().upsert(it.copy(deleted = true, updatedAt = now)) }
        }
        added
    }

    // ------------------------------------------------------------------ achievements

    suspend fun achievements(): List<Achievement> {
        val poms = db.pomodoros().getAll().count { it.completed }.toLong()
        val summaries = db.summaries().getAll()
        val focusH = summaries.sumOf { it.productiveMs } / 3_600_000L
        val daysEnded = db.days().getAll().count { it.state == DayState.ENDED }.toLong()
        val tasksDone = db.statusHistory().getAll().filter { it.toStatus == TaskStatus.COMPLETED }.map { it.taskId }.distinct().size.toLong()
        val perfect = summaries.count { it.eligible > 0 && it.completed >= it.eligible }.toLong()
        val longestStreak = db.streaks().getAll().firstOrNull { it.streakKey == StreakType.DAILY_COMPLETION.name }?.longest?.toLong() ?: 0L
        val early = db.days().getAll().count { d -> d.actualStartAt != null && TimeUtil.minuteOfDay(d.actualStartAt, time.zone(), LocalDate.parse(d.date)) <= d.plannedStartMin }.toLong()
        val workouts = db.workouts().getAllSessions().count { it.completed }.toLong()
        val habitsDone = run {
            val habits = db.habits().getAll().associateBy { it.id }
            db.habits().getAllChecks().count { c -> c.times >= (habits[c.habitId]?.targetPerDay ?: 1) }.toLong()
        }
        val corrections = db.corrections().getAll().size.toLong()
        return listOf(
            Achievement("first_day", "First step", "End your first day", "flag", daysEnded, 1),
            Achievement("streak_7", "On a roll", "Reach a 7-day streak", "fire", longestStreak, 7),
            Achievement("streak_30", "Unstoppable", "Reach a 30-day streak", "fire", longestStreak, 30),
            Achievement("streak_100", "Legend", "Reach a 100-day streak", "crown", longestStreak, 100),
            Achievement("pomo_10", "Tomato starter", "Complete 10 Pomodoros", "timer", poms, 10),
            Achievement("pomo_100", "Focus machine", "Complete 100 Pomodoros", "timer", poms, 100),
            Achievement("pomo_500", "Deep worker", "Complete 500 Pomodoros", "timer", poms, 500),
            Achievement("focus_10h", "10 focused hours", "Log 10 hours of productive time", "bolt", focusH, 10),
            Achievement("focus_100h", "Centurion", "Log 100 hours of productive time", "bolt", focusH, 100),
            Achievement("tasks_50", "Getting things done", "Complete 50 tasks", "check", tasksDone, 50),
            Achievement("tasks_500", "Task master", "Complete 500 tasks", "check", tasksDone, 500),
            Achievement("perfect_day", "Perfect day", "Finish every task of a day", "star", perfect, 1),
            Achievement("perfect_10", "Perfectionist", "Have 10 perfect days", "star", perfect, 10),
            Achievement("early_bird", "Early bird", "Start your day on time 5 times", "sun", early, 5),
            Achievement("gym_10", "Gym regular", "Complete 10 workouts", "gym", workouts, 10),
            Achievement("habit_30", "Habit builder", "Complete 30 habit check-ins", "habit", habitsDone, 30),
            Achievement("honest", "Honest tracker", "Classify idle time 10 times", "eye", corrections, 10),
        )
    }

    /** Returns achievements unlocked since the last check and remembers them. */
    suspend fun newlyUnlocked(): List<Achievement> {
        val cfg = settings.current()
        if (!cfg.features.achievements) return emptyList()
        val all = achievements()
        val known = cfg.extras.unlockedAchievements.toSet()
        val fresh = all.filter { it.unlocked && it.id !in known }
        if (fresh.isNotEmpty()) settings.update { it.copy(extras = it.extras.copy(unlockedAchievements = (known + fresh.map { a -> a.id }).toList())) }
        return fresh
    }

    // ------------------------------------------------------------------ weekly review

    suspend fun weeklyReview(reports: ReportRepository, endDate: LocalDate = time.today()): WeeklyReview {
        val from = endDate.minusDays(6)
        val r = reports.range(from, endDate)
        val prev = reports.range(from.minusDays(7), endDate.minusDays(7))
        val cls = db.classifications().getAll().associateBy { it.id }
        val now = time.now()
        val zone = time.zone()
        val ivs = db.intervals().getByDateRange(from.toString(), endDate.toString())
        val idleByHour = LongArray(24)
        val focusByHour = LongArray(24)
        for (iv in ivs) {
            val isIdle = iv.kind == IntervalKind.IDLE
            val isFocus = iv.kind == IntervalKind.FOCUS && cls[iv.classificationId]?.category == ClassCategory.PRODUCTIVE
            if (!isIdle && !isFocus) continue
            var t = iv.startAt
            val end = iv.endAt ?: now
            while (t < end) {
                val hourEnd = (t / 3_600_000L + 1) * 3_600_000L
                val seg = minOf(end, hourEnd) - t
                val h = java.time.Instant.ofEpochMilli(t).atZone(zone).hour
                if (isIdle) idleByHour[h] += seg else focusByHour[h] += seg
                t += seg
            }
        }
        val perDay = r.perDay.map { it.first to it.second.of(ClassCategory.PRODUCTIVE) }
        val best = perDay.filter { it.second > 0 }.maxByOrNull { it.second }?.first
        val idleHour = idleByHour.indices.maxByOrNull { idleByHour[it] }?.takeIf { idleByHour[it] > 10 * 60_000L }
        val focusHour = focusByHour.indices.maxByOrNull { focusByHour[it] }?.takeIf { focusByHour[it] > 10 * 60_000L }
        val types = r.breakdown.byClassification.entries.filter { cls[it.key]?.category != ClassCategory.IDLE }
            .sortedByDescending { it.value }.take(4).map { cls[it.key] to it.value }
        val ratio = estimateRatio(from, endDate)
        val focus = r.breakdown.of(ClassCategory.PRODUCTIVE)
        val prevFocus = prev.breakdown.of(ClassCategory.PRODUCTIVE)
        val tips = buildList {
            fun hourLabel(h: Int) = "${if (h % 12 == 0) 12 else h % 12} ${if (h < 12) "AM" else "PM"}"
            if (focusHour != null) add("You focus best around ${hourLabel(focusHour)}. Put your hardest task there.")
            if (idleHour != null) add("Most idle time happens around ${hourLabel(idleHour)}. Plan a short, easy task or a real break then.")
            if (ratio != null && ratio > 1.15) add("Tasks took about ${((ratio - 1) * 100).toInt()}% longer than planned. Add a buffer or use the suggested durations.")
            if (ratio != null && ratio < 0.85) add("You finish faster than planned. You can plan a little more per day.")
            if (r.eligibleTasks > 0 && r.completionPct < 60) add("You completed ${r.completionPct.toInt()}% of tasks. Try planning fewer, more important tasks.")
            if (r.excessBreakMs > 30 * 60_000L) add("Breaks ran ${TimeUtil.formatDuration(r.excessBreakMs, false)} over plan. Turn on break-over alerts or shorten them.")
            if (prevFocus > 0 && focus > prevFocus) add("Focus is up ${TimeAccounting.percent(focus - prevFocus, prevFocus).toInt()}% on last week. Keep it going!")
            if (isEmpty()) add("Track a full week to get personalised tips.")
        }
        return WeeklyReview(
            from, endDate, focus, prevFocus, perDay, prev.perDay.map { it.second.of(ClassCategory.PRODUCTIVE) }, best, idleHour, focusHour,
            r.completedTasks, r.eligibleTasks, r.pomodoros, r.breakdown.of(ClassCategory.IDLE), r.breakdown.of(ClassCategory.BREAK), types, ratio, tips,
        )
    }
}
