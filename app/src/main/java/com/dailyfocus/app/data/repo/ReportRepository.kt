package com.dailyfocus.app.data.repo

import com.dailyfocus.app.core.TimeSource
import com.dailyfocus.app.data.db.*
import com.dailyfocus.app.domain.TimeAccounting
import com.dailyfocus.app.domain.TimeBreakdown
import java.time.LocalDate

data class RangeReport(
    val from: LocalDate,
    val to: LocalDate,
    val breakdown: TimeBreakdown,
    val perDay: List<Pair<LocalDate, TimeBreakdown>>,
    val plannedProductiveMs: Long,
    val plannedBreakMs: Long,
    val overtimeMs: Long,
    val pomodoros: Int,
    val interruptedPomodoros: Int,
    val longestFocusMs: Long,
    val activeDays: Int,
    val completedTasks: Int,
    val eligibleTasks: Int,
) {
    val excessBreakMs: Long get() = (breakdown.of(ClassCategory.BREAK) - plannedBreakMs).coerceAtLeast(0)
    val avgDailyFocusMs: Long get() = if (activeDays == 0) 0 else breakdown.of(ClassCategory.PRODUCTIVE) / activeDays
    val completionPct: Double get() = TimeAccounting.percentInt(completedTasks, eligibleTasks)
}

data class IntervalRow(val interval: TimeInterval, val classification: ActivityClassification?, val taskName: String?, val durationMs: Long)

class ReportRepository(private val db: AppDatabase, private val time: TimeSource) {

    suspend fun classificationMap() = db.classifications().getAll().associateBy { it.id }

    suspend fun dayBreakdown(day: DaySession?): TimeBreakdown {
        if (day == null) return TimeBreakdown.EMPTY
        return TimeAccounting.breakdown(db.intervals().getForDay(day.id), classificationMap(), time.now())
    }

    suspend fun range(from: LocalDate, to: LocalDate): RangeReport {
        val now = time.now()
        val cls = classificationMap()
        val ivs = db.intervals().getByDateRange(from.toString(), to.toString())
        val byDate = ivs.groupBy { it.date }
        val perDay = generateSequence(from) { it.plusDays(1) }.takeWhile { !it.isAfter(to) }
            .map { d -> d to TimeAccounting.breakdown(byDate[d.toString()].orEmpty(), cls, now) }.toList()
        val tasks = db.tasks().getRange(from.toString(), to.toString())
        val plannedProd = tasks.filter { cls[it.classificationId]?.category == ClassCategory.PRODUCTIVE && it.status != TaskStatus.RESCHEDULED }.sumOf { it.durationMin * 60_000L }
        val plannedBreak = tasks.filter { cls[it.classificationId]?.category == ClassCategory.BREAK && it.status != TaskStatus.RESCHEDULED }.sumOf { it.durationMin * 60_000L }
        val dayIds = db.days().getAll().filter { it.date >= from.toString() && it.date <= to.toString() }.map { it.id }.toSet()
        val execs = db.executions().getAll().filter { it.daySessionId in dayIds }
        val execIds = execs.map { it.id }.toSet()
        val start = ivs.minOfOrNull { it.startAt } ?: now
        val end = ivs.maxOfOrNull { it.endAt ?: now } ?: now
        val poms = db.pomodoros().getBetween(start - 86_400_000L, end).filter { it.executionId in execIds }
        val eligible = tasks.filter { it.countsForStreak && cls[it.classificationId]?.category != ClassCategory.BREAK && it.status != TaskStatus.RESCHEDULED }
        return RangeReport(
            from, to, TimeAccounting.breakdown(ivs, cls, now), perDay, plannedProd, plannedBreak,
            overtimeMs = execs.sumOf { it.overtimeMs },
            pomodoros = poms.count { it.completed }, interruptedPomodoros = poms.count { it.interrupted },
            longestFocusMs = ivs.filter { it.kind == IntervalKind.FOCUS && cls[it.classificationId]?.category == ClassCategory.PRODUCTIVE }.maxOfOrNull { TimeAccounting.span(it, now) } ?: 0,
            activeDays = perDay.count { it.second.trackedMs > 0 },
            completedTasks = eligible.count { it.status == TaskStatus.COMPLETED }, eligibleTasks = eligible.size,
        )
    }

    /** Records behind one doughnut segment. */
    suspend fun intervalsFor(day: DaySession, category: ClassCategory?): List<IntervalRow> {
        val now = time.now()
        val cls = classificationMap()
        val tasks = db.tasks().getByDate(day.date).associateBy { it.id }
        return db.intervals().getForDay(day.id)
            .filter { iv ->
                category == null || when (iv.kind) {
                    IntervalKind.IDLE -> category == ClassCategory.IDLE
                    IntervalKind.EXCLUDED -> false
                    else -> (cls[iv.classificationId]?.category ?: ClassCategory.OTHER) == category
                }
            }
            .map { IntervalRow(it, cls[it.classificationId], it.taskId?.let { id -> tasks[id]?.name }, TimeAccounting.span(it, now)) }
            .sortedByDescending { it.interval.startAt }
    }

    /** Productive minutes per clock hour (0–23) for one day session date. */
    suspend fun hourlyFocus(date: LocalDate): List<Float> {
        val now = time.now()
        val cls = classificationMap()
        val zone = time.zone()
        val ivs = db.intervals().getByDateRange(date.toString(), date.toString())
            .filter { it.kind == IntervalKind.FOCUS && cls[it.classificationId]?.category == ClassCategory.PRODUCTIVE }
        val out = FloatArray(24)
        val dayStart = date.atStartOfDay(zone).toInstant().toEpochMilli()
        for (h in 0 until 24) {
            val ws = dayStart + h * 3_600_000L
            out[h] = ivs.sumOf { TimeAccounting.span(it, now, ws, ws + 3_600_000L) } / 60_000f
        }
        return out.toList()
    }

    suspend fun pomodorosToday(day: DaySession?): Int {
        if (day == null) return 0
        val execIds = db.intervals().getForDay(day.id).mapNotNull { it.executionId }.toSet()
        val start = day.actualStartAt ?: return 0
        return db.pomodoros().getBetween(start - 86_400_000L, time.now()).count { it.executionId in execIds && it.completed }
    }
}
