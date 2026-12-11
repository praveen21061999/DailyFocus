package com.dailyfocus.app

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.dailyfocus.app.backup.BackupManager
import com.dailyfocus.app.backup.ParseResult
import com.dailyfocus.app.backup.RestoreMode
import com.dailyfocus.app.core.TimeSource
import com.dailyfocus.app.data.db.*
import com.dailyfocus.app.data.repo.ReminderSync
import com.dailyfocus.app.data.repo.TaskRepository
import com.dailyfocus.app.data.settings.AppSettings
import com.dailyfocus.app.data.settings.InMemorySettingsStore
import com.dailyfocus.app.domain.TimeAccounting
import com.dailyfocus.app.domain.TimerMath
import com.dailyfocus.app.engine.DayEngine
import com.dailyfocus.app.engine.EndDisposition
import com.dailyfocus.app.engine.NoEffects
import com.dailyfocus.app.engine.OpResult
import com.dailyfocus.app.service.AlarmScheduler
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

class FakeTime(var nowMs: Long) : TimeSource {
    override fun now() = nowMs
    override fun elapsedRealtime() = nowMs
    override fun zone(): ZoneId = ZoneOffset.UTC
    fun advanceMin(m: Int) { nowMs += m * 60_000L }
    fun advanceSec(s: Int) { nowMs += s * 1_000L }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
abstract class EngineTestBase {
    protected lateinit var db: AppDatabase
    protected lateinit var engine: DayEngine
    protected lateinit var repo: TaskRepository
    protected val settings = InMemorySettingsStore(AppSettings(onboardingDone = true))
    // 2026-03-02 (Monday) 08:00 UTC
    protected val clock = FakeTime(LocalDate.parse("2026-03-02").atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() + 8 * 3_600_000L)
    protected val today get() = clock.today().toString()

    @Before fun setUp() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(ctx, AppDatabase::class.java).allowMainThreadQueries().build()
        runBlocking { db.classifications().upsertAll(DefaultClassifications.all(0)) }
        engine = DayEngine(db, settings, clock, NoEffects)
        repo = TaskRepository(db, settings, clock, ReminderSync { })
    }

    @After fun tearDown() { db.close() }

    protected fun addTask(name: String, minutes: Int = 60, timer: TimerType = TimerType.COUNTDOWN, start: Int? = null, cls: String = SystemClassIds.PRODUCTIVE): TaskEntity = runBlocking {
        repo.saveTask(TaskEntity(name = name, date = today, classificationId = cls, durationMin = minutes, timerType = timer, plannedStartMin = start, scheduleType = if (start != null) ScheduleType.FIXED else ScheduleType.FLEXIBLE))
    }

    protected fun state() = runBlocking { db.activeTimer().get() ?: ActiveTimerState() }
    protected fun intervals() = runBlocking { db.intervals().getAll() }
    protected fun task(id: String) = runBlocking { db.tasks().get(id)!! }
}

class DayLifecycleTest : EngineTestBase() {
    @Test fun startDayTwiceCreatesOneSession() = runBlocking {
        val first = engine.startDay()
        assertTrue(first is OpResult.DayStarted && !first.alreadyStarted)
        clock.advanceMin(1)
        val second = engine.startDay()
        assertTrue(second is OpResult.DayStarted && second.alreadyStarted)
        assertEquals(1, db.days().getAll().size)
        assertEquals(1, db.intervals().getOpen().size)
    }

    @Test fun idleTrackedAfterStartDayAndTimeAddsUp() = runBlocking {
        engine.startDay()
        val start = clock.now()
        clock.advanceMin(10)
        val t = addTask("Write")
        engine.startTask(t.id)
        clock.advanceMin(30)
        engine.pause()
        clock.advanceMin(5)
        engine.takeBreak(BreakType.CUSTOM, 10)
        clock.advanceMin(10)
        engine.endBreak()
        clock.advanceMin(15)
        engine.complete()
        clock.advanceMin(3)
        val all = intervals()
        assertTrue("intervals must not overlap", TimeAccounting.isNonOverlapping(all, clock.now()))
        val b = TimeAccounting.breakdown(all, DefaultClassifications.all(0).associateBy { it.id }, clock.now())
        assertEquals(clock.now() - start, b.elapsedMs)
        assertEquals((10 + 5 + 3) * 60_000L, b.of(ClassCategory.IDLE))
        assertEquals(10 * 60_000L, b.of(ClassCategory.BREAK))
        assertEquals(45 * 60_000L, b.of(ClassCategory.PRODUCTIVE))
        assertEquals(TaskStatus.COMPLETED, task(t.id).status)
        assertEquals(45 * 60_000L, task(t.id).focusMs)
    }

    @Test fun pauseDayExcludesTimeAndResumeRestoresTimer() = runBlocking {
        engine.startDay()
        val t = addTask("Deep work", timer = TimerType.STOPWATCH)
        engine.startTask(t.id)
        clock.advanceMin(20)
        engine.pauseDay()
        assertTrue(state().paused)
        clock.advanceMin(30)
        engine.resumeDay()
        assertFalse(state().paused)
        clock.advanceMin(10)
        val snap = TimerMath.snapshot(state(), clock.now())
        assertEquals(30 * 60_000L, snap.phaseElapsedMs)
        val b = TimeAccounting.breakdown(intervals(), DefaultClassifications.all(0).associateBy { it.id }, clock.now())
        assertEquals(30 * 60_000L, b.excludedMs)
        assertEquals(30 * 60_000L, b.of(ClassCategory.PRODUCTIVE))
    }

    @Test fun endDayHandlesUnfinishedAndIsNotRepeated() = runBlocking {
        engine.startDay()
        val a = addTask("A")
        val b = addTask("B")
        val c = addTask("C")
        engine.startTask(a.id)
        clock.advanceMin(60)
        engine.complete()
        val r = engine.endDay(mapOf(b.id to EndDisposition.CARRY_FORWARD, c.id to EndDisposition.MISSED))
        assertTrue(r is OpResult.DayEnded)
        assertEquals(TaskStatus.RESCHEDULED, task(b.id).status)
        assertEquals(TaskStatus.MISSED, task(c.id).status)
        val tomorrow = db.tasks().getByDate(LocalDate.parse(today).plusDays(1).toString())
        assertEquals(listOf("B"), tomorrow.map { it.name })
        assertEquals(b.id, tomorrow.single().carriedFromId)
        assertTrue(engine.endDay() is OpResult.NotAllowed)
        assertEquals(1, db.summaries().getAll().size)
        assertTrue(db.intervals().getOpen().isEmpty())
        val again = engine.startDay()
        assertTrue(again is OpResult.AlreadyEnded)
    }

    @Test fun streakUpdatedOnceAndRestDayPreserved() = runBlocking {
        val tuesday = 1 shl 1
        settings.update { it.copy(streak = it.streak.copy(dailyCompletionTargetPct = 100), schedule = it.schedule.copy(restDaysMask = tuesday)) }
        // Monday: everything completed
        engine.startDay(); val t = addTask("Daily"); engine.completeTask(t.id); engine.endDay()
        val key = StreakType.DAILY_COMPLETION.name
        assertEquals(1, db.streaks().getAll().first { it.streakKey == key }.current)
        // reprocessing the same history never double counts
        engine.recomputeDerived()
        assertEquals(1, db.streaks().getAll().first { it.streakKey == key }.current)
        // Tuesday: planned rest day, nothing done
        clock.nowMs += 86_400_000L
        engine.startDay(); engine.endDay()
        // Wednesday: completed again
        clock.nowMs += 86_400_000L
        engine.startDay(); val t3 = addTask("Daily 3"); engine.completeTask(t3.id); engine.endDay()
        val s = db.streaks().getAll().first { it.streakKey == key }
        assertEquals(2, s.current)
        assertEquals(1, s.restDays)
        assertEquals(0, s.missed)
        // without rest-day protection the rest day breaks the streak
        settings.update { it.copy(streak = it.streak.copy(restDayProtection = false)) }
        engine.recomputeDerived()
        assertEquals(1, db.streaks().getAll().first { it.streakKey == key }.current)
    }
}

class TimerTest : EngineTestBase() {
    @Test fun onlyOneTaskCanRun() = runBlocking {
        engine.startDay()
        val a = addTask("A"); val b = addTask("B")
        engine.startTask(a.id)
        assertTrue(engine.startTask(b.id) is OpResult.Conflict)
        assertEquals(a.id, state().taskId)
        engine.startTask(b.id, switchFromActive = true)
        assertEquals(b.id, state().taskId)
        assertEquals(TaskStatus.PAUSED, task(a.id).status)
        assertEquals(TaskStatus.IN_PROGRESS, task(b.id).status)
        assertEquals(1, db.executions().getOpen().size)
    }

    @Test fun staleOrRepeatedCompleteIsIgnored() = runBlocking {
        engine.startDay()
        val a = addTask("A"); val b = addTask("B")
        engine.startTask(a.id)
        val oldExec = state().executionId
        engine.complete(oldExec)
        engine.startTask(b.id)
        // an old notification for A must not complete B
        assertEquals(OpResult.Stale, engine.complete(oldExec))
        assertEquals(TaskStatus.IN_PROGRESS, task(b.id).status)
        engine.complete(state().executionId)
        assertEquals(OpResult.Stale, engine.complete(null))
        val completions = db.statusHistory().getAll().count { it.toStatus == TaskStatus.COMPLETED }
        assertEquals(2, completions)
    }

    @Test fun countdownGoesIntoOvertimeAndDoesNotComplete() = runBlocking {
        engine.startDay()
        val a = addTask("A", minutes = 30)
        engine.startTask(a.id)
        val v = state().version
        clock.advanceMin(31)
        engine.onPhaseDue(v)
        val s = state()
        assertTrue(s.phaseAlerted)
        assertEquals(60_000L, TimerMath.snapshot(s, clock.now()).phaseOvertimeMs)
        assertEquals(TaskStatus.IN_PROGRESS, task(a.id).status)
        // a stale alarm version is ignored
        assertEquals(OpResult.Stale, engine.onPhaseDue(v))
    }

    @Test fun pomodoroCycleRecordsSessionsAndBreaksSeparately() = runBlocking {
        engine.startDay()
        val a = addTask("Study", minutes = 120, timer = TimerType.POMODORO)
        engine.startTask(a.id)
        clock.advanceMin(25)
        engine.onPhaseDue(state().version)
        assertEquals(1, state().completedFocusCount)
        engine.takeBreak()
        assertEquals(Phase.SHORT_BREAK, state().phase)
        assertEquals(TaskStatus.ON_BREAK, task(a.id).status)
        clock.advanceMin(5)
        engine.endBreak()
        assertEquals(Phase.FOCUS, state().phase)
        clock.advanceMin(10)
        engine.complete()
        val poms = db.pomodoros().getAll().sortedBy { it.seq }
        assertEquals(2, poms.size)
        assertTrue(poms[0].completed)
        assertTrue(poms[1].interrupted)
        assertEquals(10 * 60_000L, poms[1].actualMs)
        val e = db.executions().getAll().single()
        assertEquals(35 * 60_000L, e.focusMs)
        assertEquals(5 * 60_000L, e.breakMs)
        assertEquals(TaskStatus.COMPLETED, task(a.id).status)
    }

    @Test fun autoBreakAndAutoFocus() = runBlocking {
        settings.update { it.copy(timer = it.timer.copy(autoStartBreak = true, autoStartFocus = true, longBreakEvery = 1)) }
        engine.startDay()
        val a = addTask("Study", minutes = 120, timer = TimerType.POMODORO)
        engine.startTask(a.id)
        clock.advanceMin(25); engine.onPhaseDue(state().version)
        assertEquals(Phase.LONG_BREAK, state().phase)
        clock.advanceMin(15); engine.onPhaseDue(state().version)
        assertEquals(Phase.FOCUS, state().phase)
    }

    @Test fun pausedTaskCountsAsIdleNotFocus() = runBlocking {
        engine.startDay()
        val a = addTask("A", timer = TimerType.STOPWATCH)
        engine.startTask(a.id)
        clock.advanceMin(10); engine.pause()
        clock.advanceMin(20)
        assertEquals(10 * 60_000L, TimerMath.snapshot(state(), clock.now()).phaseElapsedMs)
        val open = db.intervals().getOpen().single()
        assertEquals(IntervalKind.IDLE, open.kind)
        assertEquals(state().executionId, open.executionId)
    }

    @Test fun timerSurvivesProcessDeath() = runBlocking {
        engine.startDay()
        val a = addTask("A", minutes = 50)
        engine.startTask(a.id)
        clock.advanceMin(12)
        // new engine instance = app restarted; state comes from the database only
        val restarted = DayEngine(db, settings, clock, NoEffects)
        restarted.reconcile()
        val s = db.activeTimer().get()!!
        assertEquals(a.id, s.taskId)
        assertEquals(38 * 60_000L, TimerMath.snapshot(s, clock.now()).phaseRemainingMs)
        // missed alarm while dead is processed once on reconcile
        clock.advanceMin(40)
        restarted.reconcile()
        assertTrue(db.activeTimer().get()!!.phaseAlerted)
    }

    @Test fun clockMovedBackwardsIsClamped() = runBlocking {
        engine.startDay()
        clock.advanceMin(10)
        clock.nowMs -= 30 * 60_000L
        engine.reconcile()
        assertTrue(TimeAccounting.isNonOverlapping(intervals(), clock.now()))
        assertTrue(intervals().all { (it.endAt ?: clock.now()) >= it.startAt })
    }

    @Test fun undoCompletion() = runBlocking {
        engine.startDay()
        val a = addTask("A")
        engine.completeTask(a.id)
        engine.undoComplete(a.id)
        assertEquals(TaskStatus.PENDING, task(a.id).status)
    }
}

class IdleCorrectionTest : EngineTestBase() {
    @Test fun reclassifyIdleUpdatesTotalsWithoutOverlap() = runBlocking {
        engine.startDay()
        val dayStart = clock.now()
        clock.advanceMin(60)
        val t = addTask("A")
        engine.startTask(t.id)
        clock.advanceMin(30)
        engine.complete()
        val idle = db.intervals().getAll().first { it.kind == IntervalKind.IDLE && it.endAt != null }
        val r = engine.reclassifyIdle(idle.id, dayStart + 10 * 60_000L, dayStart + 40 * 60_000L, SystemClassIds.PERSONAL, "Breakfast")
        assertEquals(OpResult.Ok, r)
        val all = intervals()
        assertTrue(TimeAccounting.isNonOverlapping(all, clock.now()))
        val b = TimeAccounting.breakdown(all, DefaultClassifications.all(0).associateBy { it.id }, clock.now())
        assertEquals(30 * 60_000L, b.of(ClassCategory.PERSONAL))
        assertEquals(30 * 60_000L, b.of(ClassCategory.IDLE))
        assertEquals(1, db.corrections().getAll().size)
        // correcting a non-idle record is refused
        val focus = all.first { it.kind == IntervalKind.FOCUS }
        assertTrue(engine.reclassifyIdle(focus.id, focus.startAt, focus.endAt!!, SystemClassIds.BREAK) is OpResult.NotAllowed)
    }

    @Test fun reclassifyRunningIdleKeepsTracking() = runBlocking {
        engine.startDay()
        val start = clock.now()
        clock.advanceMin(20)
        val open = db.intervals().getOpen().single()
        engine.reclassifyIdle(open.id, start, start + 20 * 60_000L, SystemClassIds.ENTERTAINMENT)
        assertEquals(IntervalKind.IDLE, db.intervals().getOpen().single().kind)
        assertTrue(TimeAccounting.isNonOverlapping(intervals(), clock.now()))
    }
}

class GenerationTest : EngineTestBase() {
    @Test fun recurringAndTemplateNeverDuplicate() = runBlocking {
        db.recurrence().upsert(RecurrenceRule(type = RecurrenceType.DAILY, startDate = today, name = "Read", classificationId = SystemClassIds.PERSONAL, durationMin = 30))
        val tpl = DailyTemplate(name = "Work day", weekdayMask = 0b1111111)
        db.templates().upsert(tpl)
        db.templates().upsertTasks(listOf(
            TemplateTask(templateId = tpl.id, name = "Gym", classificationId = SystemClassIds.GYM, scheduleType = ScheduleType.FIXED, startMin = 7 * 60, durationMin = 60),
            TemplateTask(templateId = tpl.id, name = "Study", classificationId = SystemClassIds.PRODUCTIVE, durationMin = 90),
        ))
        val r = engine.startDay() as OpResult.DayStarted
        assertEquals(3, r.tasksAdded)
        assertEquals(OpResult.Generated(0, tpl), engine.applyTemplate(LocalDate.parse(today), tpl.id))
        repo.ensureRecurring(LocalDate.parse(today))
        assertEquals(3, db.tasks().getByDate(today).size)
        // fixed time preserved; flexible placed after it
        val tasks = db.tasks().getByDate(today).associateBy { it.name }
        assertEquals(7 * 60, tasks["Gym"]!!.plannedStartMin)
        assertTrue(tasks["Study"]!!.plannedStartMin!! >= 8 * 60)
    }

    @Test fun lateStartProposesButDoesNotMoveFixed() = runBlocking {
        settings.update { it.copy(schedule = it.schedule.copy(dayStartMin = 6 * 60)) }
        val fixed = addTask("Class", start = 9 * 60)
        val flex = addTask("Study", minutes = 60)
        runBlocking { repo.setTime(flex.id, 6 * 60, 60) }
        val r = engine.startDay() as OpResult.DayStarted
        assertNotNull(r.lateProposal)
        assertEquals(8 * 60, r.lateProposal!!.placed[flex.id]!!.start)
        assertEquals(9 * 60, task(fixed.id).plannedStartMin)
        assertEquals(6 * 60, task(flex.id).plannedStartMin) // not applied until the user accepts
    }

    @Test fun workoutSetStartsRest() = runBlocking {
        val w = WorkoutTemplate(name = "Legs")
        repo.saveWorkoutTemplate(w, listOf(WorkoutExercise(templateId = w.id, name = "Squat", sets = 2, restBetweenSetsSec = 60)))
        engine.startDay()
        val t = runBlocking { repo.saveTask(TaskEntity(name = "Gym", date = today, classificationId = SystemClassIds.GYM, timerType = TimerType.WORKOUT, workoutTemplateId = w.id)) }
        engine.startTask(t.id)
        assertEquals(TimerMode.WORKOUT, state().mode)
        clock.advanceMin(2)
        engine.completeSet()
        assertEquals(Phase.WORKOUT_REST, state().phase)
        clock.advanceSec(60)
        engine.endBreak()
        assertEquals(Phase.WORKOUT, state().phase)
        // One of two sets left: finishing is refused until the exercise reaches its target.
        assertTrue(engine.complete() is OpResult.NotAllowed)
        assertEquals(TimerMode.WORKOUT, state().mode)
        engine.completeSet()
        assertEquals(OpResult.Ok, engine.complete())
        assertEquals(TaskStatus.COMPLETED, task(t.id).status)
        val b = TimeAccounting.breakdown(intervals(), DefaultClassifications.all(0).associateBy { it.id }, clock.now())
        assertEquals(3 * 60_000L, b.of(ClassCategory.GYM))
        assertEquals(60_000L, b.workoutRestMs)
    }
}

class ExerciseTargetTest : EngineTestBase() {
    @Test fun distanceAndTimeMustBeLoggedBeforeFinishing() = runBlocking {
        val w = WorkoutTemplate(name = "Cardio")
        repo.saveWorkoutTemplate(w, listOf(
            WorkoutExercise(templateId = w.id, name = "Run", sets = 1, target = ExerciseTarget.DISTANCE, distanceKm = 3.0),
            WorkoutExercise(templateId = w.id, name = "Plank", sets = 2, target = ExerciseTarget.TIME, durationSec = 60),
        ))
        engine.startDay()
        val t = runBlocking { repo.saveTask(TaskEntity(name = "Cardio", date = today, classificationId = SystemClassIds.GYM, timerType = TimerType.WORKOUT, workoutTemplateId = w.id)) }
        engine.startTask(t.id)
        val sid = state().workoutSessionId!!
        val list = db.workouts().getExecutions(sid)
        val run = list.first { it.name == "Run" }
        val plank = list.first { it.name == "Plank" }
        engine.logExercise(run.id, km = 1.5)
        assertFalse(db.workouts().getExecutions(sid).first { it.id == run.id }.completed)
        assertTrue(engine.complete() is OpResult.NotAllowed)
        engine.logExercise(run.id, km = 3.0)
        engine.logExercise(plank.id, sec = 90)
        assertTrue(engine.complete() is OpResult.NotAllowed) // 90 s of 120 s
        engine.logExercise(plank.id, sec = 120)
        assertEquals(OpResult.Ok, engine.complete())
        assertEquals(TaskStatus.COMPLETED, task(t.id).status)
    }

    @Test fun cannotTickUnstartedWorkoutDone() = runBlocking {
        val w = WorkoutTemplate(name = "Legs")
        repo.saveWorkoutTemplate(w, listOf(WorkoutExercise(templateId = w.id, name = "Squat", sets = 3, reps = 10)))
        engine.startDay()
        val t = runBlocking { repo.saveTask(TaskEntity(name = "Legs", date = today, classificationId = SystemClassIds.GYM, timerType = TimerType.WORKOUT, workoutTemplateId = w.id)) }
        assertTrue(engine.completeTask(t.id) is OpResult.NotAllowed)
        settings.update { it.copy(gym = it.gym.copy(requireAllExercises = false)) }
        assertEquals(OpResult.Ok, engine.completeTask(t.id))
    }
}

class BackupTest : EngineTestBase() {
    private fun manager() = BackupManager(
        ApplicationProvider.getApplicationContext(), db, settings, engine,
        AlarmScheduler(ApplicationProvider.getApplicationContext(), db, settings, clock), clock,
    )

    @Test fun exportParseAndRestoreRoundTrip() = runBlocking {
        engine.startDay()
        val a = addTask("A")
        engine.startTask(a.id); clock.advanceMin(20); engine.complete()
        engine.endDay()
        val m = manager()
        val json = m.exportJson()
        val parsed = m.parse(json)
        assertTrue(parsed is ParseResult.Ok)
        val file = (parsed as ParseResult.Ok).file
        assertEquals("1.0", file.schemaVersion)
        val beforeIntervals = db.intervals().getAll().size

        // merging the same backup changes nothing
        val merge = m.restore(file, RestoreMode.MERGE, includeSettings = false)
        assertEquals(0, merge.added)
        assertEquals(beforeIntervals, db.intervals().getAll().size)

        // replace restores identical content
        val rep = m.restore(file, RestoreMode.REPLACE, includeSettings = true)
        assertEquals(0, rep.failed)
        assertEquals(beforeIntervals, db.intervals().getAll().size)
        assertEquals(TaskStatus.COMPLETED, db.tasks().get(a.id)!!.status)
        assertNotNull(rep.safetyBackup)
    }

    @Test fun selectiveDeleteAndImportTouchOnlyChosenParts() = runBlocking {
        engine.startDay()
        val a = addTask("Keep me")
        val tpl = DailyTemplate(name = "Work day")
        repo.saveTemplate(tpl, listOf(TemplateTask(templateId = tpl.id, name = "Study", classificationId = SystemClassIds.PRODUCTIVE)))
        db.habits().upsert(Habit(name = "Read"))
        val m = manager()
        val backup = (m.parse(m.exportJson()) as ParseResult.Ok).file

        m.deleteData(setOf(com.dailyfocus.app.backup.BackupSection.TEMPLATES, com.dailyfocus.app.backup.BackupSection.HABITS))
        assertTrue(db.templates().getActive().isEmpty())
        assertTrue(db.habits().getAll().isEmpty())
        assertNotNull(db.tasks().get(a.id))

        val rep = m.restore(backup, RestoreMode.REPLACE, setOf(com.dailyfocus.app.backup.BackupSection.TEMPLATES))
        assertEquals(1, db.templates().getActive().size)
        assertTrue(db.habits().getAll().isEmpty()) // not selected → not imported
        assertNotNull(db.tasks().get(a.id))        // not selected → not replaced
        assertEquals(0, rep.failed)
    }

    @Test fun corruptedOrFutureBackupsAreRejected() = runBlocking {
        val m = manager()
        assertTrue(m.parse("{ broken") is ParseResult.Invalid)
        assertTrue(m.parse("""{"applicationName":"x"}""") is ParseResult.Invalid)
        assertTrue(m.parse("""{"schemaVersion":"2.0"}""") is ParseResult.Invalid)
        assertTrue(m.parse("""{"schemaVersion":"1.0","tasks":[{"bad":true}]}""") is ParseResult.Invalid)
    }

    @Test fun openDayInBackupIsClosedNotResumed() = runBlocking {
        engine.startDay()
        val a = addTask("A"); engine.startTask(a.id); clock.advanceMin(5)
        val m = manager()
        val file = (m.parse(m.exportJson()) as ParseResult.Ok).file
        m.restore(file, RestoreMode.REPLACE, includeSettings = false)
        assertEquals(TimerMode.NONE, db.activeTimer().get()!!.mode)
        assertNull(db.days().getOpen())
        assertTrue(db.intervals().getOpen().isEmpty())
    }
}
