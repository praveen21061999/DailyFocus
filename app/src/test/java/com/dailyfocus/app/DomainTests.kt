package com.dailyfocus.app

import com.dailyfocus.app.data.db.*
import com.dailyfocus.app.data.settings.AppSettings
import com.dailyfocus.app.data.settings.FeatureFlags
import com.dailyfocus.app.data.settings.NotificationPrefs
import com.dailyfocus.app.data.settings.SettingsRepository
import com.dailyfocus.app.domain.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

private val classes = DefaultClassifications.all(0).associateBy { it.id }

private fun iv(start: Long, end: Long?, cls: String, kind: IntervalKind = IntervalKind.FOCUS, id: String = newId()) =
    TimeInterval(id = id, daySessionId = "d", date = "2026-01-01", startAt = start, endAt = end, classificationId = cls, kind = kind)

class TimeAccountingTest {
    @Test fun everyMillisecondCountedOnce() {
        val list = listOf(
            iv(0, 1000, SystemClassIds.PRODUCTIVE),
            iv(1000, 1500, SystemClassIds.BREAK, IntervalKind.TASK_BREAK),
            iv(1500, 2000, SystemClassIds.IDLE, IntervalKind.IDLE),
            iv(2000, 2600, SystemClassIds.EXCLUDED, IntervalKind.EXCLUDED),
            iv(2600, null, SystemClassIds.GYM, IntervalKind.WORKOUT),
        )
        val b = TimeAccounting.breakdown(list, classes, now = 3000)
        assertEquals(1000L, b.of(ClassCategory.PRODUCTIVE))
        assertEquals(500L, b.of(ClassCategory.BREAK))
        assertEquals(500L, b.of(ClassCategory.IDLE))
        assertEquals(400L, b.of(ClassCategory.GYM))
        assertEquals(600L, b.excludedMs)
        assertEquals(2400L, b.trackedMs)
        assertEquals(3000L, b.elapsedMs)
        assertEquals(500L, b.taskBreakMs)
    }

    @Test fun overlappingRecordsAreNeverDoubleCounted() {
        val list = listOf(iv(0, 1000, SystemClassIds.PRODUCTIVE), iv(500, 1500, SystemClassIds.BREAK, IntervalKind.BREAK))
        val b = TimeAccounting.breakdown(list, classes, now = 2000)
        assertEquals(1500L, b.trackedMs)
        assertFalse(TimeAccounting.isNonOverlapping(list, 2000))
    }

    @Test fun zeroDenominatorsAreSafe() {
        assertEquals(0.0, TimeAccounting.percent(10, 0), 0.0)
        assertEquals(0.0, TimeAccounting.percentInt(3, 0), 0.0)
        assertEquals(0.0, TimeBreakdown.EMPTY.percentOf(ClassCategory.PRODUCTIVE), 0.0)
    }

    @Test fun correctionSplitsWithoutOverlap() {
        val original = iv(0, 10_000, SystemClassIds.IDLE, IntervalKind.IDLE, id = "orig")
        val split = TimeAccounting.splitForCorrection(original, 2_000, 6_000, SystemClassIds.PERSONAL, IntervalKind.MANUAL, { newId() }, 0)
        assertEquals(3, split.pieces.size)
        assertEquals("orig", split.pieces[0].id)
        assertEquals(SystemClassIds.PERSONAL, split.corrected.classificationId)
        assertTrue(TimeAccounting.isNonOverlapping(split.pieces, 10_000))
        assertEquals(10_000L, split.pieces.sumOf { TimeAccounting.span(it, 10_000) })
    }

    @Test fun correctionAtStartKeepsOriginalId() {
        val original = iv(0, 10_000, SystemClassIds.IDLE, IntervalKind.IDLE, id = "orig")
        val split = TimeAccounting.splitForCorrection(original, 0, 4_000, SystemClassIds.BREAK, IntervalKind.BREAK, { newId() }, 0)
        assertEquals(2, split.pieces.size)
        assertEquals(0, split.correctedIndex)
        assertEquals("orig", split.corrected.id)
    }
}

class TimerMathTest {
    private val base = ActiveTimerState(mode = TimerMode.TASK, phase = Phase.FOCUS, timerType = TimerType.POMODORO, phaseStartedAt = 1_000, phasePlannedMs = 25 * 60_000L, taskStartedAt = 1_000)

    @Test fun remainingFromTimestamps() {
        val s = TimerMath.snapshot(base, 1_000 + 60_000)
        assertEquals(60_000L, s.phaseElapsedMs)
        assertEquals(24 * 60_000L, s.phaseRemainingMs)
        assertEquals(0L, s.phaseOvertimeMs)
    }

    @Test fun overtimeAfterCountdownEnds() {
        val s = TimerMath.snapshot(base, 1_000 + 26 * 60_000L)
        assertEquals(60_000L, s.phaseOvertimeMs)
    }

    @Test fun pausedTimeDoesNotAccrue() {
        val paused = base.copy(paused = true, pausedAt = 61_000, phaseAccumMs = 60_000)
        assertEquals(60_000L, TimerMath.snapshot(paused, 999_999).phaseElapsedMs)
        assertNull(TimerMath.phaseEndsAt(paused))
    }

    @Test fun phaseEndAccountsForAccumulated() {
        val resumed = base.copy(phaseStartedAt = 100_000, phaseAccumMs = 60_000)
        assertEquals(100_000 + 24 * 60_000L, TimerMath.phaseEndsAt(resumed))
    }

    @Test fun longBreakEveryN() {
        assertEquals(Phase.SHORT_BREAK, TimerMath.breakAfter(1, 4))
        assertEquals(Phase.SHORT_BREAK, TimerMath.breakAfter(3, 4))
        assertEquals(Phase.LONG_BREAK, TimerMath.breakAfter(4, 4))
        assertEquals(Phase.LONG_BREAK, TimerMath.breakAfter(8, 4))
    }

    @Test fun stopwatchHasNoRemaining() {
        val sw = base.copy(timerType = TimerType.STOPWATCH, phase = Phase.RUNNING, phasePlannedMs = 0)
        assertNull(TimerMath.snapshot(sw, 50_000).phaseRemainingMs)
        assertNull(TimerMath.phaseEndsAt(sw))
    }
}

class SchedulerTest {
    @Test fun flexibleTasksAvoidFixedBlocks() {
        val fixed = listOf(Block("gym", 7 * 60, 8 * 60), Block("lunch", 13 * 60, 14 * 60))
        val p = Scheduler.placeFlexible(7 * 60, 22 * 60, 7 * 60, fixed, listOf(FlexItem("study", 90), FlexItem("code", 240), FlexItem("read", 30)))
        assertEquals(Block("study", 480, 570), p.placed["study"])
        // 570 + 240 = 810 > 780 (lunch) → after lunch
        assertEquals(Block("code", 840, 1080), p.placed["code"])
        assertEquals(Block("read", 1080, 1110), p.placed["read"])
        assertTrue(p.overflow.isEmpty())
        p.placed.values.forEach { b -> fixed.forEach { f -> assertFalse(b.overlaps(f)) } }
    }

    @Test fun lateStartPushesFlexibleAndReportsOverflow() {
        val p = Scheduler.placeFlexible(7 * 60, 12 * 60, 11 * 60, emptyList(), listOf(FlexItem("a", 30), FlexItem("b", 60)))
        assertEquals(660, p.placed["a"]!!.start)
        assertEquals(listOf("b"), p.overflow)
    }

    @Test fun gapAndSlotRounding() {
        val p = Scheduler.placeFlexible(0, 1440, 7 * 60 + 3, emptyList(), listOf(FlexItem("a", 25), FlexItem("b", 25)), gapMin = 5, slotMin = 15)
        assertEquals(435, p.placed["a"]!!.start)
        assertEquals(465, p.placed["b"]!!.start)
    }

    private fun task(id: String, start: Int?, end: Int?, type: ScheduleType = ScheduleType.FIXED, dur: Int = 60, timer: TimerType = TimerType.COUNTDOWN) =
        TaskEntity(id = id, name = id, date = "2026-01-01", classificationId = SystemClassIds.PRODUCTIVE, scheduleType = type, plannedStartMin = start, plannedEndMin = end, durationMin = dur, timerType = timer)

    @Test fun detectsOverlapInvalidAndPastEnd() {
        val issues = Scheduler.validate(
            listOf(task("a", 600, 700), task("b", 650, 760), task("c", 900, 850), task("d", 1300, 1400)),
            420, 1320, 25, 5, 15, 4,
        )
        assertTrue(issues.any { it.type == IssueType.OVERLAP && it.taskIds.containsAll(listOf("a", "b")) })
        assertTrue(issues.any { it.type == IssueType.INVALID_RANGE && it.taskIds == listOf("c") })
        assertTrue(issues.any { it.type == IssueType.PAST_DAY_END && it.taskIds == listOf("d") })
    }

    @Test fun insufficientTime() {
        val issues = Scheduler.validate(listOf(task("f", null, null, ScheduleType.FLEXIBLE, dur = 600)), 600, 900, 25, 5, 15, 4)
        assertTrue(issues.any { it.type == IssueType.INSUFFICIENT_TIME })
    }

    @Test fun pomodoroBreaksOverflowingNextFixedTask() {
        val issues = Scheduler.validate(
            listOf(task("p", 600, 700, dur = 100, timer = TimerType.POMODORO), task("x", 700, 760)), 420, 1320, 25, 5, 15, 4,
        )
        assertTrue(issues.any { it.type == IssueType.POMODORO_OVERFLOW })
        assertEquals(115, Scheduler.pomodoroWallMinutes(100, 25, 5, 15, 4))
    }

    @Test fun freeGaps() {
        val g = Scheduler.freeGaps(0, 100, listOf(Block("a", 10, 20), Block("b", 15, 30), Block("c", 50, 60)))
        assertEquals(listOf(Block("gap", 0, 10), Block("gap", 30, 50), Block("gap", 60, 100)), g)
    }
}

class RecurrenceTest {
    private fun rule(type: RecurrenceType, start: String = "2026-01-05", mask: Int = 0, n: Int = 1, end: String? = null) =
        RecurrenceRule(id = "r", type = type, daysOfWeekMask = mask, intervalDays = n, startDate = start, endDate = end, name = "x", classificationId = SystemClassIds.PRODUCTIVE)

    @Test fun patterns() {
        val mon = LocalDate.parse("2026-01-05")
        val sat = LocalDate.parse("2026-01-10")
        assertTrue(Recurrence.occursOn(rule(RecurrenceType.DAILY), sat))
        assertTrue(Recurrence.occursOn(rule(RecurrenceType.WEEKDAYS), mon))
        assertFalse(Recurrence.occursOn(rule(RecurrenceType.WEEKDAYS), sat))
        assertTrue(Recurrence.occursOn(rule(RecurrenceType.WEEKENDS), sat))
        val monWed = Recurrence.bit(java.time.DayOfWeek.MONDAY) or Recurrence.bit(java.time.DayOfWeek.WEDNESDAY)
        assertTrue(Recurrence.occursOn(rule(RecurrenceType.SELECTED_DAYS, mask = monWed), mon.plusDays(2)))
        assertFalse(Recurrence.occursOn(rule(RecurrenceType.SELECTED_DAYS, mask = monWed), mon.plusDays(1)))
        assertTrue(Recurrence.occursOn(rule(RecurrenceType.WEEKLY), mon.plusWeeks(3)))
        assertFalse(Recurrence.occursOn(rule(RecurrenceType.WEEKLY, n = 2), mon.plusWeeks(3)))
        assertTrue(Recurrence.occursOn(rule(RecurrenceType.EVERY_N_DAYS, n = 3), mon.plusDays(6)))
        assertFalse(Recurrence.occursOn(rule(RecurrenceType.EVERY_N_DAYS, n = 3), mon.plusDays(4)))
    }

    @Test fun monthlyClampsToMonthEnd() {
        val r = rule(RecurrenceType.MONTHLY, start = "2026-01-31")
        assertTrue(Recurrence.occursOn(r, LocalDate.parse("2026-02-28")))
        assertFalse(Recurrence.occursOn(r, LocalDate.parse("2026-02-27")))
    }

    @Test fun startAndEndBounds() {
        val r = rule(RecurrenceType.DAILY, start = "2026-01-05", end = "2026-01-07")
        assertFalse(Recurrence.occursOn(r, LocalDate.parse("2026-01-04")))
        assertTrue(Recurrence.occursOn(r, LocalDate.parse("2026-01-07")))
        assertFalse(Recurrence.occursOn(r, LocalDate.parse("2026-01-08")))
    }
}

class StreaksTest {
    private val d0 = LocalDate.parse("2026-03-02") // Monday
    private fun o(i: Long, s: Boolean, rest: Boolean = false) = DayOutcome(d0.plusDays(i), s, rest)

    @Test fun restDayProtection() {
        val out = listOf(o(0, true), o(1, true), o(2, false, rest = true), o(3, true))
        val protected = Streaks.compute(out, d0.plusDays(3), true) { false }
        assertEquals(3, protected.current)
        assertEquals(1, protected.restDays)
        val unprotected = Streaks.compute(out, d0.plusDays(3), false) { false }
        assertEquals(1, unprotected.current)
        assertEquals(2, unprotected.longest)
    }

    @Test fun missingDaysBreakUnlessPlannedRest() {
        val out = listOf(o(0, true), o(2, true))
        assertEquals(1, Streaks.compute(out, d0.plusDays(2), true) { false }.current)
        assertEquals(2, Streaks.compute(out, d0.plusDays(2), true) { it == d0.plusDays(1) }.current)
    }

    @Test fun recomputationIsIdempotent() {
        val out = listOf(o(0, true), o(1, true))
        assertEquals(Streaks.compute(out, d0.plusDays(1), true) { false }, Streaks.compute(out + out, d0.plusDays(1), true) { false })
    }

    @Test fun milestones() {
        assertEquals(7, Streaks.reachedMilestone(6, 7, listOf(7, 15, 30)))
        assertNull(Streaks.reachedMilestone(7, 8, listOf(7, 15, 30)))
    }
}

class SettingsAndColorTest {
    @Test fun featureDependencies() {
        val f = FeatureFlags(flexibleScheduling = false, fixedScheduling = false, idleTracking = false, gymMode = false, pomodoro = false, countdown = false, stopwatch = false).normalized()
        assertTrue(f.flexibleScheduling)
        assertTrue(f.stopwatch)
        assertFalse(f.idleNotifications)
        assertFalse(f.exerciseTracking)
    }

    @Test fun sanitizeClampsAndRestoresWidgets() {
        val raw = AppSettings().let { it.copy(timer = it.timer.copy(focusMin = 0), dashboard = it.dashboard.copy(widgets = emptyList())) }
        val s = SettingsRepository.sanitize(raw)
        assertEquals(1, s.timer.focusMin)
        assertEquals(com.dailyfocus.app.data.settings.DashboardWidgets.default.size, s.dashboard.widgets.size)
    }

    @Test fun corruptSettingsFallBackToDefaults() {
        assertEquals(AppSettings(), SettingsRepository.decode("{not json"))
    }

    @Test fun quietHoursAcrossMidnight() {
        val n = NotificationPrefs(quietHours = true, quietStartMin = 22 * 60, quietEndMin = 6 * 60)
        assertTrue(n.inQuietHours(23 * 60))
        assertTrue(n.inQuietHours(5 * 60))
        assertFalse(n.inQuietHours(12 * 60))
    }

    @Test fun hexValidationAndContrast() {
        assertTrue(ColorUtils.isValidHex("#568B75"))
        assertFalse(ColorUtils.isValidHex("#56B75"))
        assertFalse(ColorUtils.isValidHex("green"))
        val white = ColorUtils.parse("#FFFFFF")!!
        val black = ColorUtils.parse("#000000")!!
        assertEquals(21.0, ColorUtils.contrast(white, black), 0.01)
        assertTrue(ColorUtils.meetsAA(ColorUtils.parse("#25352E")!!, white))
        assertFalse(ColorUtils.meetsAA(ColorUtils.parse("#E0E7E3")!!, white))
    }
}


class ExerciseProgressTest {
    private fun ex(target: ExerciseTarget, sets: Int = 3, reps: Int = 10, sec: Int = 0, km: Double = 0.0) =
        ExerciseExecution(sessionId = "s", exerciseId = null, name = "e", setsPlanned = sets, reps = reps, target = target, targetSec = sec, targetKm = km)

    @Test fun repsCountSetsAndCompletion() {
        var e = ex(ExerciseTarget.REPS)
        e = ExerciseProgress.addSet(e); e = ExerciseProgress.addSet(e, reps = 8)
        assertEquals(18, e.repsDone); assertEquals(1, e.setsDone); assertFalse(e.completed)
        e = ExerciseProgress.withProgress(e, reps = 30)
        assertEquals(3, e.setsDone); assertTrue(e.completed)
    }

    @Test fun timeAndDistance() {
        val t = ExerciseProgress.withProgress(ex(ExerciseTarget.TIME, sets = 2, sec = 60), sec = 119)
        assertFalse(t.completed); assertEquals(1, t.setsDone)
        assertTrue(ExerciseProgress.withProgress(t, sec = 120).completed)
        val d = ExerciseProgress.withProgress(ex(ExerciseTarget.DISTANCE, sets = 1, km = 2.5), km = 2.499)
        assertTrue(d.completed) // rounded to 2.50
        assertFalse(ExerciseProgress.withProgress(d, km = 2.4).completed)
        assertEquals("2.4 / 2.5 km", ExerciseProgress.label(ExerciseProgress.withProgress(d, km = 2.4)))
    }
}
