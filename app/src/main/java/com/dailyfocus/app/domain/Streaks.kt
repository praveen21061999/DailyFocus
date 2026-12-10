package com.dailyfocus.app.domain

import java.time.LocalDate

data class DayOutcome(val date: LocalDate, val success: Boolean, val rest: Boolean)

data class StreakStats(
    val current: Int,
    val longest: Int,
    val totalSuccess: Int,
    val missed: Int,
    val restDays: Int,
) {
    val consistencyPct: Double get() = TimeAccounting.percentInt(totalSuccess, totalSuccess + missed)
}

object Streaks {
    /**
     * Computes streak statistics from per-day outcomes. Days without an outcome count as missed
     * unless [isPlannedRestDay] says otherwise. With [restProtection], rest days neither break
     * nor extend a streak. [lastDay] is the most recent day that has been closed (End Day).
     * The calculation is a pure function of the history, so reprocessing never double-counts.
     */
    fun compute(
        outcomes: List<DayOutcome>,
        lastDay: LocalDate?,
        restProtection: Boolean,
        isPlannedRestDay: (LocalDate) -> Boolean,
    ): StreakStats {
        if (outcomes.isEmpty() || lastDay == null) return StreakStats(0, 0, 0, 0, 0)
        val map = outcomes.associateBy { it.date }
        val first = outcomes.minOf { it.date }
        var run = 0
        var longest = 0
        var success = 0
        var missed = 0
        var rest = 0
        var d = first
        while (!d.isAfter(lastDay)) {
            val o = map[d]
            val isRest = o?.rest ?: isPlannedRestDay(d)
            when {
                o?.success == true -> { run++; success++; longest = maxOf(longest, run) }
                isRest && restProtection -> rest++
                isRest -> { rest++; run = 0 }
                else -> { missed++; run = 0 }
            }
            d = d.plusDays(1)
        }
        return StreakStats(run, longest, success, missed, rest)
    }

    fun reachedMilestone(previous: Int, current: Int, milestones: List<Int>): Int? =
        milestones.sorted().lastOrNull { it in (previous + 1)..current }
}
