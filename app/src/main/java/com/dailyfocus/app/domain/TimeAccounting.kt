package com.dailyfocus.app.domain

import com.dailyfocus.app.data.db.ActivityClassification
import com.dailyfocus.app.data.db.ClassCategory
import com.dailyfocus.app.data.db.IntervalKind
import com.dailyfocus.app.data.db.TimeInterval

/** Result of accounting a set of non-overlapping intervals. Every millisecond is in exactly one bucket. */
data class TimeBreakdown(
    val byCategory: Map<ClassCategory, Long>,
    val byClassification: Map<String, Long>,
    /** Paused-day time: part of elapsed day time but not of tracked time. */
    val excludedMs: Long,
    /** Workout rest, reported separately but already contained in GYM. */
    val workoutRestMs: Long,
    /** Pomodoro breaks inside task executions, already contained in BREAK. */
    val taskBreakMs: Long,
) {
    val trackedMs: Long get() = byCategory.values.sum()
    val elapsedMs: Long get() = trackedMs + excludedMs
    fun of(c: ClassCategory): Long = byCategory[c] ?: 0L
    fun percentOf(c: ClassCategory): Double = TimeAccounting.percent(of(c), trackedMs)

    companion object {
        val EMPTY = TimeBreakdown(emptyMap(), emptyMap(), 0, 0, 0)
    }
}

object TimeAccounting {

    fun percent(part: Long, whole: Long): Double = if (whole <= 0L) 0.0 else part.toDouble() * 100.0 / whole.toDouble()

    fun percentInt(part: Int, whole: Int): Double = if (whole <= 0) 0.0 else part.toDouble() * 100.0 / whole.toDouble()

    /** Effective [start, end) of an interval, clipped to the window; open intervals run until [now]. */
    fun span(i: TimeInterval, now: Long, windowStart: Long = Long.MIN_VALUE, windowEnd: Long = Long.MAX_VALUE): Long {
        val s = maxOf(i.startAt, windowStart)
        val e = minOf(i.endAt ?: now, windowEnd)
        return (e - s).coerceAtLeast(0L)
    }

    fun breakdown(
        intervals: List<TimeInterval>,
        classifications: Map<String, ActivityClassification>,
        now: Long,
        windowStart: Long = Long.MIN_VALUE,
        windowEnd: Long = Long.MAX_VALUE,
    ): TimeBreakdown {
        val byCat = HashMap<ClassCategory, Long>()
        val byCls = HashMap<String, Long>()
        var excluded = 0L
        var rest = 0L
        var taskBreak = 0L
        for (i in normalize(intervals, now)) {
            val d = span(i, now, windowStart, windowEnd)
            if (d == 0L) continue
            if (i.kind == IntervalKind.EXCLUDED) { excluded += d; continue }
            val cat = when (i.kind) {
                IntervalKind.IDLE -> ClassCategory.IDLE
                else -> classifications[i.classificationId]?.category ?: ClassCategory.OTHER
            }
            byCat[cat] = (byCat[cat] ?: 0L) + d
            byCls[i.classificationId] = (byCls[i.classificationId] ?: 0L) + d
            if (i.kind == IntervalKind.WORKOUT_REST) rest += d
            if (i.kind == IntervalKind.TASK_BREAK) taskBreak += d
        }
        return TimeBreakdown(byCat, byCls, excluded, rest, taskBreak)
    }

    /**
     * Defensive normalisation: sorts by start and trims any overlap so that a corrupted record
     * (e.g. after a device clock change) can never be counted twice. Later intervals are trimmed.
     */
    fun normalize(intervals: List<TimeInterval>, now: Long): List<TimeInterval> {
        val sorted = intervals.sortedWith(compareBy<TimeInterval> { it.startAt }.thenBy { it.endAt ?: Long.MAX_VALUE })
        val out = ArrayList<TimeInterval>(sorted.size)
        var cursor = Long.MIN_VALUE
        for (i in sorted) {
            val end = i.endAt ?: now
            val start = maxOf(i.startAt, cursor)
            if (end <= start) continue
            out += if (start != i.startAt) i.copy(startAt = start) else i
            cursor = end
        }
        return out
    }

    /** True when no two intervals overlap. */
    fun isNonOverlapping(intervals: List<TimeInterval>, now: Long): Boolean {
        val sorted = intervals.sortedBy { it.startAt }
        for (k in 1 until sorted.size) {
            val prevEnd = sorted[k - 1].endAt ?: now
            if (sorted[k].startAt < prevEnd) return false
        }
        return true
    }

    /**
     * Splits [original] so that [from, to) becomes a new interval of [newClassificationId].
     * Returns the replacement intervals (1–3) in chronological order. The first piece keeps the
     * original id; [CorrectionSplit.correctedIndex] points at the corrected piece.
     */
    fun splitForCorrection(
        original: TimeInterval,
        from: Long,
        to: Long,
        newClassificationId: String,
        newKind: IntervalKind,
        idFactory: () -> String,
        now: Long,
    ): CorrectionSplit {
        val end = original.endAt ?: throw IllegalArgumentException("Cannot correct an open interval")
        require(from >= original.startAt && to <= end && to > from) { "Correction must lie inside the original interval" }
        val pieces = mutableListOf<TimeInterval>()
        if (from > original.startAt) pieces += original.copy(endAt = from)
        val correctedIndex = pieces.size
        pieces += original.copy(startAt = from, endAt = to, classificationId = newClassificationId, kind = newKind, note = "Reclassified", createdAt = now)
        if (to < end) pieces += original.copy(startAt = to, endAt = end, createdAt = now)
        val withIds = pieces.mapIndexed { idx, p -> if (idx == 0) p.copy(id = original.id) else p.copy(id = idFactory()) }
        return CorrectionSplit(withIds, correctedIndex)
    }
}

data class CorrectionSplit(val pieces: List<TimeInterval>, val correctedIndex: Int) {
    val corrected: TimeInterval get() = pieces[correctedIndex]
}
