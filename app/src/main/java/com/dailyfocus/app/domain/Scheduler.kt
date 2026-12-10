package com.dailyfocus.app.domain

import com.dailyfocus.app.data.db.ScheduleType
import com.dailyfocus.app.data.db.TaskEntity
import com.dailyfocus.app.data.db.TaskStatus
import com.dailyfocus.app.data.db.TimerType

/** A block of minutes [start, end) relative to midnight of the schedule date. */
data class Block(val id: String, val start: Int, val end: Int) {
    val length get() = end - start
    fun overlaps(o: Block) = start < o.end && o.start < end
}

data class FlexItem(val id: String, val durationMin: Int)

data class Placement(val placed: Map<String, Block>, val overflow: List<String>)

enum class IssueType { INVALID_RANGE, OVERLAP, FIXED_CONFLICT, PAST_DAY_END, INSUFFICIENT_TIME, POMODORO_OVERFLOW, DUPLICATE }

data class ScheduleIssue(val type: IssueType, val taskIds: List<String>, val message: String)

/** Suggested ways to resolve a conflict; the UI offers these and never applies them silently. */
enum class Resolution { ADJUST_DURATION, CHANGE_START, SPLIT, MOVE_TO_FREE_SLOT, RESCHEDULE_OTHER_DAY, ACKNOWLEDGE }

object Scheduler {

    val terminal = setOf(TaskStatus.COMPLETED, TaskStatus.SKIPPED, TaskStatus.MISSED, TaskStatus.RESCHEDULED)

    fun blockOf(t: TaskEntity): Block? {
        val s = t.plannedStartMin ?: return null
        val e = t.plannedEndMin ?: (s + t.durationMin)
        return Block(t.id, s, e)
    }

    /** Free gaps between [busy] blocks within [dayStart, dayEnd). */
    fun freeGaps(dayStart: Int, dayEnd: Int, busy: List<Block>): List<Block> {
        val gaps = mutableListOf<Block>()
        var cursor = dayStart
        for (b in busy.sortedBy { it.start }) {
            if (b.end <= cursor) continue
            if (b.start > cursor) gaps += Block("gap", cursor, minOf(b.start, dayEnd))
            cursor = maxOf(cursor, b.end)
            if (cursor >= dayEnd) break
        }
        if (cursor < dayEnd) gaps += Block("gap", cursor, dayEnd)
        return gaps.filter { it.length > 0 }
    }

    /**
     * Places flexible items in their given order into time not occupied by [fixed] blocks,
     * starting no earlier than [earliest]. Fixed blocks are never moved. Items that would end
     * after [dayEnd] are reported in [Placement.overflow] and left unscheduled.
     */
    fun placeFlexible(
        dayStart: Int,
        dayEnd: Int,
        earliest: Int,
        fixed: List<Block>,
        items: List<FlexItem>,
        gapMin: Int = 0,
        slotMin: Int = 1,
    ): Placement {
        val sortedFixed = fixed.sortedBy { it.start }
        val placed = LinkedHashMap<String, Block>()
        val overflow = mutableListOf<String>()
        var cursor = roundUp(maxOf(dayStart, earliest), slotMin)
        for (item in items) {
            val dur = item.durationMin.coerceAtLeast(1)
            var start = cursor
            while (true) {
                val candidate = Block(item.id, start, start + dur)
                val clash = sortedFixed.firstOrNull { it.overlaps(candidate) } ?: break
                start = roundUp(clash.end + gapMin, slotMin)
            }
            if (start + dur > dayEnd) {
                overflow += item.id
                continue
            }
            placed[item.id] = Block(item.id, start, start + dur)
            cursor = roundUp(start + dur + gapMin, slotMin)
        }
        return Placement(placed, overflow)
    }

    private fun roundUp(v: Int, slot: Int): Int = if (slot <= 1) v else ((v + slot - 1) / slot) * slot

    /** Validates the open (non-terminal) tasks of a day. */
    fun validate(
        tasks: List<TaskEntity>,
        dayStart: Int,
        dayEnd: Int,
        focusMin: Int,
        shortBreakMin: Int,
        longBreakMin: Int,
        longEvery: Int,
    ): List<ScheduleIssue> {
        val issues = mutableListOf<ScheduleIssue>()
        val openTasks = tasks.filter { it.status !in terminal && !it.deleted }
        val blocks = openTasks.mapNotNull { t -> blockOf(t)?.let { t to it } }

        for ((t, b) in blocks) {
            if (b.end <= b.start) issues += ScheduleIssue(IssueType.INVALID_RANGE, listOf(t.id), "\"${t.name}\" ends before it starts.")
            else if (b.end > dayEnd) issues += ScheduleIssue(IssueType.PAST_DAY_END, listOf(t.id), "\"${t.name}\" runs past the planned day end.")
        }
        for (i in blocks.indices) for (j in i + 1 until blocks.size) {
            val (a, ab) = blocks[i]
            val (c, cb) = blocks[j]
            if (ab.end > ab.start && cb.end > cb.start && ab.overlaps(cb)) {
                val type = if (a.scheduleType == ScheduleType.FIXED && c.scheduleType == ScheduleType.FIXED) IssueType.OVERLAP else IssueType.FIXED_CONFLICT
                issues += ScheduleIssue(type, listOf(a.id, c.id), "\"${a.name}\" overlaps \"${c.name}\".")
            }
        }
        // duplicates: same name at the same start time
        openTasks.groupBy { it.name.trim().lowercase() to it.plannedStartMin }.values.filter { it.size > 1 && it.first().plannedStartMin != null }
            .forEach { dup -> issues += ScheduleIssue(IssueType.DUPLICATE, dup.map { it.id }, "\"${dup.first().name}\" appears ${dup.size} times at the same time.") }

        // capacity
        val fixedBusy = blocks.filter { it.first.scheduleType == ScheduleType.FIXED }.map { it.second }
        val free = freeGaps(dayStart, dayEnd, fixedBusy).sumOf { it.length }
        val flexNeed = openTasks.filter { it.scheduleType == ScheduleType.FLEXIBLE }.sumOf { it.durationMin }
        if (flexNeed > free) issues += ScheduleIssue(IssueType.INSUFFICIENT_TIME, openTasks.filter { it.scheduleType == ScheduleType.FLEXIBLE }.map { it.id },
            "Flexible tasks need ${flexNeed} min but only ${free} min are free.")

        // Pomodoro breaks pushing past the next fixed block or the day end
        for ((t, b) in blocks) {
            if (t.timerType != TimerType.POMODORO) continue
            val wall = pomodoroWallMinutes(t.durationMin, focusMin, shortBreakMin, longBreakMin, longEvery)
            val limit = blocks.filter { it.first.id != t.id && it.second.start >= b.start && it.first.scheduleType == ScheduleType.FIXED }
                .minOfOrNull { it.second.start } ?: dayEnd
            if (b.start + wall > limit && b.end <= limit) {
                issues += ScheduleIssue(IssueType.POMODORO_OVERFLOW, listOf(t.id),
                    "With Pomodoro breaks \"${t.name}\" needs about ${wall} min and would run past ${if (limit == dayEnd) "the day end" else "the next fixed activity"}.")
            }
        }
        return issues
    }

    /** Wall-clock minutes needed for [focusTotal] minutes of focus including the breaks between sessions. */
    fun pomodoroWallMinutes(focusTotal: Int, focusMin: Int, shortMin: Int, longMin: Int, longEvery: Int): Int {
        if (focusMin <= 0) return focusTotal
        val sessions = (focusTotal + focusMin - 1) / focusMin
        var wall = focusTotal
        for (k in 1 until sessions) wall += if (longEvery > 0 && k % longEvery == 0) longMin else shortMin
        return wall
    }

    fun resolutionsFor(issue: ScheduleIssue): List<Resolution> = when (issue.type) {
        IssueType.INVALID_RANGE -> listOf(Resolution.ADJUST_DURATION, Resolution.CHANGE_START)
        IssueType.OVERLAP, IssueType.FIXED_CONFLICT -> listOf(Resolution.CHANGE_START, Resolution.MOVE_TO_FREE_SLOT, Resolution.ADJUST_DURATION, Resolution.RESCHEDULE_OTHER_DAY, Resolution.ACKNOWLEDGE)
        IssueType.PAST_DAY_END -> listOf(Resolution.ADJUST_DURATION, Resolution.SPLIT, Resolution.RESCHEDULE_OTHER_DAY, Resolution.ACKNOWLEDGE)
        IssueType.INSUFFICIENT_TIME -> listOf(Resolution.ADJUST_DURATION, Resolution.RESCHEDULE_OTHER_DAY, Resolution.ACKNOWLEDGE)
        IssueType.POMODORO_OVERFLOW -> listOf(Resolution.ADJUST_DURATION, Resolution.SPLIT, Resolution.ACKNOWLEDGE)
        IssueType.DUPLICATE -> listOf(Resolution.ACKNOWLEDGE)
    }

    /** First free slot of at least [durationMin] at or after [from]. */
    fun firstFreeSlot(from: Int, dayEnd: Int, busy: List<Block>, durationMin: Int): Int? =
        freeGaps(from, dayEnd, busy).firstOrNull { it.length >= durationMin }?.start
}
