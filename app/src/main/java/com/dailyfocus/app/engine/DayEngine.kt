package com.dailyfocus.app.engine

import androidx.room.withTransaction
import com.dailyfocus.app.core.TimeSource
import com.dailyfocus.app.core.TimeUtil
import com.dailyfocus.app.data.db.*
import com.dailyfocus.app.data.settings.AppSettings
import com.dailyfocus.app.data.settings.CarryForwardMode
import com.dailyfocus.app.data.settings.NotificationEvents
import com.dailyfocus.app.data.settings.SettingsStore
import com.dailyfocus.app.data.settings.TemplateConflictPolicy
import com.dailyfocus.app.domain.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalDate

/** Side effects of engine changes (alarms, ongoing notification, event notifications). */
interface EngineEffects {
    suspend fun onStateChanged(state: ActiveTimerState, day: DaySession?, openInterval: TimeInterval?, settings: AppSettings)
    suspend fun onEvent(event: EngineEvent, settings: AppSettings)
}

object NoEffects : EngineEffects {
    override suspend fun onStateChanged(state: ActiveTimerState, day: DaySession?, openInterval: TimeInterval?, settings: AppSettings) {}
    override suspend fun onEvent(event: EngineEvent, settings: AppSettings) {}
}

data class EngineEvent(
    val event: String,
    val title: String,
    val text: String,
    val taskId: String? = null,
    val executionId: String? = null,
    val version: Long = 0,
)

sealed interface OpResult {
    data object Ok : OpResult
    data object Stale : OpResult
    data object DayNotStarted : OpResult
    data object DayPaused : OpResult
    data class NotAllowed(val reason: String) : OpResult
    data class Conflict(val activeTaskId: String?, val activeName: String) : OpResult
    data class NeedsTemplateChoice(val date: String, val templates: List<DailyTemplate>) : OpResult
    data class OtherDayOpen(val day: DaySession) : OpResult
    data class AlreadyEnded(val day: DaySession) : OpResult
    data class DayStarted(val day: DaySession, val tasksAdded: Int, val lateProposal: Placement?, val alreadyStarted: Boolean) : OpResult
    data class DayEnded(val summary: DailySummary) : OpResult
    data class Generated(val added: Int, val template: DailyTemplate?) : OpResult
}

enum class EndDisposition { SKIP, MISSED, CARRY_FORWARD }

/**
 * Single source of truth for day/task/timer execution. All mutations are serialised by a mutex
 * and run inside a Room transaction, so notification actions, alarms and UI taps can never
 * interleave. Every second of an active day belongs to exactly one [TimeInterval]: opening a new
 * interval always closes the previous one at the same instant.
 */
class DayEngine(
    private val db: AppDatabase,
    private val settings: SettingsStore,
    private val time: TimeSource,
    private val effects: EngineEffects,
) {
    private val mutex = Mutex()

    val timerState: Flow<ActiveTimerState> = db.activeTimer().observe().map { it ?: ActiveTimerState() }
    val openDay: Flow<DaySession?> = db.days().observeOpen()

    // ------------------------------------------------------------------ infrastructure

    private inner class Tx(val now: Long, val cfg: AppSettings) {
        val events = mutableListOf<EngineEvent>()
        val zone get() = time.zone()

        suspend fun state(): ActiveTimerState = db.activeTimer().get() ?: ActiveTimerState()

        suspend fun save(s: ActiveTimerState): ActiveTimerState {
            val current = db.activeTimer().get()
            val next = s.copy(id = 1, version = (current?.version ?: s.version) + 1, updatedAt = now)
            db.activeTimer().upsert(next)
            return next
        }

        suspend fun closeOpen() {
            for (i in db.intervals().getOpen()) db.intervals().upsert(i.copy(endAt = maxOf(i.startAt, now)))
        }

        suspend fun switchInterval(
            day: DaySession, kind: IntervalKind, cls: String,
            taskId: String? = null, executionId: String? = null, breakId: String? = null, workoutId: String? = null,
        ) {
            closeOpen()
            db.intervals().insert(
                TimeInterval(
                    daySessionId = day.id, date = day.date, startAt = now, classificationId = cls, kind = kind,
                    taskId = taskId, executionId = executionId, breakSessionId = breakId, workoutSessionId = workoutId, createdAt = now,
                ),
            )
        }

        suspend fun openIdle(day: DaySession, taskId: String? = null, executionId: String? = null) =
            switchInterval(day, IntervalKind.IDLE, SystemClassIds.IDLE, taskId, executionId)

        suspend fun setStatus(task: TaskEntity, status: TaskStatus, note: String = "", mutate: (TaskEntity) -> TaskEntity = { it }): TaskEntity {
            val updated = mutate(task).copy(status = status, updatedAt = now)
            db.tasks().upsert(updated)
            if (task.status != status) db.statusHistory().insert(TaskStatusChange(taskId = task.id, fromStatus = task.status, toStatus = status, at = now, note = note))
            return updated
        }

        fun event(e: String, title: String, text: String, s: ActiveTimerState? = null, taskId: String? = s?.taskId) {
            events += EngineEvent(e, title, text, taskId, s?.executionId, s?.version ?: 0)
        }
    }

    private suspend fun <T> op(block: suspend Tx.() -> T): T {
        val cfg = settings.current()
        val (result, events) = mutex.withLock {
            db.withTransaction {
                val tx = Tx(time.now(), cfg)
                val r = tx.block()
                r to tx.events.toList()
            }
        }
        publish(cfg)
        events.forEach { effects.onEvent(it, cfg) }
        return result
    }

    suspend fun publish(cfg: AppSettings? = null) {
        val c = cfg ?: settings.current()
        val s = db.activeTimer().get() ?: ActiveTimerState()
        effects.onStateChanged(s, db.days().getOpen(), db.intervals().getOpen().lastOrNull(), c)
    }

    private fun Tx.intervalFor(s: ActiveTimerState, task: TaskEntity?): Pair<IntervalKind, String> = when (s.mode) {
        TimerMode.TASK -> if (TimerMath.isBreakPhase(s.phase)) IntervalKind.TASK_BREAK to SystemClassIds.BREAK
        else IntervalKind.FOCUS to (task?.classificationId ?: SystemClassIds.PRODUCTIVE)
        TimerMode.WORKOUT -> (if (s.phase == Phase.WORKOUT_REST) IntervalKind.WORKOUT_REST else IntervalKind.WORKOUT) to (task?.classificationId ?: SystemClassIds.GYM)
        TimerMode.BREAK -> IntervalKind.BREAK to SystemClassIds.BREAK
        TimerMode.NONE -> IntervalKind.IDLE to SystemClassIds.IDLE
    }

    private suspend fun Tx.openPhaseInterval(day: DaySession, s: ActiveTimerState) {
        val task = s.taskId?.let { db.tasks().get(it) }
        val (kind, cls) = intervalFor(s, task)
        switchInterval(day, kind, cls, s.taskId, s.executionId, s.breakSessionId, s.workoutSessionId)
    }

    private fun effectiveTimer(t: TimerType, cfg: AppSettings): TimerType =
        if (cfg.features.timerAllowed(t)) t else when {
            cfg.features.countdown -> TimerType.COUNTDOWN
            cfg.features.stopwatch -> TimerType.STOPWATCH
            else -> TimerType.POMODORO
        }

    // ------------------------------------------------------------------ generation & templates

    private sealed interface TemplatePick {
        data class Picked(val template: DailyTemplate?) : TemplatePick
        data class Ask(val options: List<DailyTemplate>) : TemplatePick
    }

    private suspend fun Tx.pickTemplate(date: LocalDate, override: String?, allowAsk: Boolean): TemplatePick {
        if (!cfg.features.dayTemplates) return TemplatePick.Picked(null)
        if (override != null) return TemplatePick.Picked(db.templates().get(override))
        val assigned = db.templates().getActive().filter { Recurrence.maskHas(it.weekdayMask, date.dayOfWeek) }
        return when {
            assigned.isEmpty() -> TemplatePick.Picked(null)
            assigned.size == 1 -> TemplatePick.Picked(assigned.first())
            allowAsk && cfg.schedule.templateConflict == TemplateConflictPolicy.ASK -> TemplatePick.Ask(assigned)
            else -> TemplatePick.Picked(assigned.minByOrNull { it.priority })
        }
    }

    /** Creates template and recurring occurrences for [date]. Duplicates are prevented by the (date, sourceKey) unique index. */
    private suspend fun Tx.generate(date: LocalDate, template: DailyTemplate?): Int {
        val ds = date.toString()
        var added = 0
        var order = db.tasks().getByDate(ds).maxOfOrNull { it.sortOrder } ?: 0
        if (template != null) {
            for (tt in db.templates().getTasks(template.id)) {
                val start = if (tt.scheduleType == ScheduleType.FIXED) tt.startMin else null
                val row = db.tasks().insertIgnore(
                    TaskEntity(
                        name = tt.name, date = ds, classificationId = tt.classificationId, scheduleType = tt.scheduleType,
                        plannedStartMin = start, plannedEndMin = start?.plus(tt.durationMin), durationMin = tt.durationMin,
                        timerType = tt.timerType, templateId = template.id, sourceKey = "tpl:${tt.id}", notify = tt.notify,
                        sortOrder = ++order, colorHex = tt.colorHex, countsForStreak = tt.countsForStreak,
                        workoutTemplateId = tt.workoutTemplateId, breakType = tt.breakType, createdAt = now, updatedAt = now,
                    ),
                )
                if (row != -1L) added++
            }
        }
        if (cfg.features.recurringTasks) {
            for (rule in db.recurrence().getActive()) {
                if (!Recurrence.occursOn(rule, date)) continue
                val start = if (rule.scheduleType == ScheduleType.FIXED) rule.startMin else null
                val row = db.tasks().insertIgnore(
                    TaskEntity(
                        name = rule.name, description = rule.description, date = ds, classificationId = rule.classificationId,
                        scheduleType = rule.scheduleType, plannedStartMin = start, plannedEndMin = start?.plus(rule.durationMin),
                        durationMin = rule.durationMin, timerType = rule.timerType, recurrenceRuleId = rule.id,
                        sourceKey = Recurrence.sourceKey(rule), notify = rule.notify, reminderLeadMin = rule.reminderLeadMin,
                        sortOrder = ++order, colorHex = rule.colorHex, icon = rule.icon, countsForStreak = rule.countsForStreak,
                        workoutTemplateId = rule.workoutTemplateId, createdAt = now, updatedAt = now,
                    ),
                )
                if (row != -1L) added++
            }
        }
        if (cfg.schedule.autoSchedule && cfg.features.flexibleScheduling) {
            val dayStart = template?.dayStartMin ?: cfg.schedule.dayStartMin
            val dayEnd = template?.dayEndMin ?: cfg.schedule.dayEndMin
            placeUnscheduled(ds, dayStart, dayEnd, dayStart)
        }
        return added
    }

    /** Gives flexible tasks without a start time a slot after the already-scheduled ones. */
    private suspend fun Tx.placeUnscheduled(date: String, dayStart: Int, dayEnd: Int, earliest: Int) {
        val tasks = db.tasks().getByDate(date).filter { it.status !in Scheduler.terminal }
        val busy = tasks.mapNotNull { Scheduler.blockOf(it) }
        val todo = tasks.filter { it.scheduleType == ScheduleType.FLEXIBLE && it.plannedStartMin == null }.sortedBy { it.sortOrder }
        if (todo.isEmpty()) return
        val placement = Scheduler.placeFlexible(dayStart, dayEnd, earliest, busy, todo.map { FlexItem(it.id, it.durationMin) }, cfg.schedule.transitionBreakMin, cfg.schedule.slotMinutes)
        for (t in todo) {
            val b = placement.placed[t.id] ?: continue
            db.tasks().upsert(t.copy(plannedStartMin = b.start, plannedEndMin = b.end, updatedAt = now))
        }
    }

    suspend fun applyTemplate(date: LocalDate, templateId: String?): OpResult = op {
        when (val pick = pickTemplate(date, templateId, allowAsk = templateId == null)) {
            is TemplatePick.Ask -> OpResult.NeedsTemplateChoice(date.toString(), pick.options)
            is TemplatePick.Picked -> {
                val added = generate(date, pick.template)
                db.days().getByDate(date.toString())?.let { d ->
                    if (pick.template != null && d.state == DayState.NOT_STARTED) db.days().upsert(d.copy(templateId = pick.template.id, plannedStartMin = pick.template.dayStartMin, plannedEndMin = pick.template.dayEndMin, updatedAt = now))
                }
                OpResult.Generated(added, pick.template)
            }
        }
    }

    // ------------------------------------------------------------------ day lifecycle

    suspend fun startDay(date: LocalDate = time.today(), templateId: String? = null): OpResult = op { startDayTx(date, templateId, allowAsk = true) }

    private suspend fun Tx.startDayTx(date: LocalDate, templateId: String?, allowAsk: Boolean): OpResult {
        val ds = date.toString()
        val existing = db.days().getByDate(ds)
        if (existing != null && (existing.state == DayState.ACTIVE || existing.state == DayState.PAUSED)) {
            return OpResult.DayStarted(existing, 0, null, alreadyStarted = true)
        }
        db.days().getOpen()?.let { other -> if (other.date != ds) return OpResult.OtherDayOpen(other) }
        if (existing?.state == DayState.ENDED) return OpResult.AlreadyEnded(existing)

        val template = when (val pick = pickTemplate(date, templateId ?: existing?.templateId, allowAsk)) {
            is TemplatePick.Ask -> return OpResult.NeedsTemplateChoice(ds, pick.options)
            is TemplatePick.Picked -> pick.template
        }
        val added = generate(date, template)
        val day = (existing ?: DaySession(date = ds, plannedStartMin = cfg.schedule.dayStartMin, plannedEndMin = cfg.schedule.dayEndMin, createdAt = now)).copy(
            state = DayState.ACTIVE,
            actualStartAt = now,
            templateId = template?.id ?: existing?.templateId,
            plannedStartMin = template?.dayStartMin ?: existing?.plannedStartMin ?: cfg.schedule.dayStartMin,
            plannedEndMin = template?.dayEndMin ?: existing?.plannedEndMin ?: cfg.schedule.dayEndMin,
            updatedAt = now,
        )
        db.days().upsert(day)
        openIdle(day)

        // Late start: propose (never force) a new placement for pending flexible tasks.
        val nowMin = TimeUtil.minuteOfDay(now, zone, date)
        var proposal: Placement? = null
        if (cfg.features.flexibleScheduling && nowMin > day.plannedStartMin + 5) {
            proposal = proposeReflow(ds, day, nowMin)
        }
        if (cfg.timer.autoStartFirstTask) {
            nextPending(ds)?.let { beginTask(day, it) }
        }
        return OpResult.DayStarted(day, added, proposal, alreadyStarted = false)
    }

    private suspend fun Tx.proposeReflow(date: String, day: DaySession, earliestMin: Int): Placement? {
        val tasks = db.tasks().getByDate(date).filter { it.status !in Scheduler.terminal }
        val fixed = tasks.filter { it.scheduleType == ScheduleType.FIXED || it.locked || it.status == TaskStatus.IN_PROGRESS || it.status == TaskStatus.ON_BREAK }.mapNotNull { Scheduler.blockOf(it) }
        val flex = tasks.filter { it.scheduleType == ScheduleType.FLEXIBLE && !it.locked && it.status in setOf(TaskStatus.PENDING, TaskStatus.PAUSED) }.sortedWith(compareBy({ it.sortOrder }, { it.plannedStartMin ?: 0 }))
        if (flex.isEmpty()) return null
        val p = Scheduler.placeFlexible(day.plannedStartMin, day.plannedEndMin, earliestMin, fixed, flex.map { FlexItem(it.id, it.durationMin) }, cfg.schedule.transitionBreakMin, cfg.schedule.slotMinutes)
        val changed = flex.any { t -> p.placed[t.id]?.let { it.start != t.plannedStartMin } ?: true }
        return if (changed) p else null
    }

    suspend fun reopenDay(date: LocalDate): OpResult = op {
        val day = db.days().getByDate(date.toString()) ?: return@op OpResult.DayNotStarted
        if (day.state != DayState.ENDED) return@op OpResult.Ok
        db.days().getOpen()?.let { return@op OpResult.OtherDayOpen(it) }
        val reopened = day.copy(state = DayState.ACTIVE, actualEndAt = null, updatedAt = now)
        db.days().upsert(reopened)
        openIdle(reopened)
        OpResult.Ok
    }

    suspend fun pauseDay(): OpResult = op {
        val day = db.days().getOpen() ?: return@op OpResult.DayNotStarted
        if (day.state == DayState.PAUSED) return@op OpResult.Ok
        var s = state()
        if (s.mode != TimerMode.NONE && !s.paused) {
            s = save(s.copy(paused = true, pausedAt = now, pausedByDay = true, phaseAccumMs = TimerMath.phaseElapsed(s, now)))
            s.taskId?.let { id -> db.tasks().get(id)?.let { setStatus(it, TaskStatus.PAUSED, "Day paused") } }
        }
        val paused = day.copy(state = DayState.PAUSED, pausedAt = now, updatedAt = now)
        db.days().upsert(paused)
        switchInterval(paused, IntervalKind.EXCLUDED, SystemClassIds.EXCLUDED)
        OpResult.Ok
    }

    suspend fun resumeDay(): OpResult = op {
        val day = db.days().getOpen() ?: return@op OpResult.DayNotStarted
        if (day.state != DayState.PAUSED) return@op OpResult.Ok
        val active = day.copy(state = DayState.ACTIVE, pausedAt = null, updatedAt = now)
        db.days().upsert(active)
        val s = state()
        when {
            s.mode != TimerMode.NONE && s.pausedByDay -> {
                val ns = save(s.copy(paused = false, pausedAt = null, pausedByDay = false, phaseStartedAt = now))
                ns.taskId?.let { id -> db.tasks().get(id)?.let { setStatus(it, if (TimerMath.isBreakPhase(ns.phase)) TaskStatus.ON_BREAK else TaskStatus.IN_PROGRESS, "Day resumed") } }
                openPhaseInterval(active, ns)
            }
            s.mode != TimerMode.NONE && s.paused -> openIdle(active, s.taskId, s.executionId)
            else -> openIdle(active)
        }
        OpResult.Ok
    }

    /** Tasks that End Day must ask about. */
    suspend fun unfinishedTasks(): List<TaskEntity> {
        val day = db.days().getOpen() ?: return emptyList()
        return db.tasks().getByDate(day.date).filter { it.status in setOf(TaskStatus.PENDING, TaskStatus.PAUSED, TaskStatus.IN_PROGRESS, TaskStatus.ON_BREAK) }
    }

    suspend fun endDay(dispositions: Map<String, EndDisposition> = emptyMap()): OpResult = op {
        val day = db.days().getOpen() ?: return@op OpResult.NotAllowed("No open day to end")
        val s = state()
        if (s.mode != TimerMode.NONE) stopActive(s, "day_ended", TaskStatus.PAUSED)
        closeOpen()
        val date = LocalDate.parse(day.date)
        val default = when (cfg.schedule.carryForward) {
            CarryForwardMode.CARRY_FORWARD -> EndDisposition.CARRY_FORWARD
            CarryForwardMode.SKIP -> EndDisposition.SKIP
            else -> EndDisposition.MISSED
        }
        for (t in db.tasks().getByDate(day.date).filter { it.status in setOf(TaskStatus.PENDING, TaskStatus.PAUSED, TaskStatus.IN_PROGRESS, TaskStatus.ON_BREAK) }) {
            when (dispositions[t.id] ?: default) {
                EndDisposition.SKIP -> setStatus(t, TaskStatus.SKIPPED, "End Day")
                EndDisposition.MISSED -> setStatus(t, TaskStatus.MISSED, "End Day")
                EndDisposition.CARRY_FORWARD -> carryForward(t, date.plusDays(1))
            }
        }
        val ended = day.copy(state = DayState.ENDED, actualEndAt = now, updatedAt = now)
        db.days().upsert(ended)
        val summary = computeSummary(ended)
        db.summaries().upsert(summary)
        updateStreaks(ended, summary)
        OpResult.DayEnded(summary)
    }

    private suspend fun Tx.carryForward(t: TaskEntity, to: LocalDate) {
        val copy = t.copy(
            id = newId(), date = to.toString(), status = TaskStatus.PENDING, sourceKey = null, actualStartAt = null, actualEndAt = null,
            plannedStartMin = if (t.scheduleType == ScheduleType.FIXED) t.plannedStartMin else null,
            plannedEndMin = if (t.scheduleType == ScheduleType.FIXED) t.plannedEndMin else null,
            durationMin = maxOf(5, t.durationMin - (t.focusMs / 60000).toInt()).let { if (t.timerType == TimerType.STOPWATCH) t.durationMin else it },
            focusMs = 0, carriedFromId = t.id, createdAt = now, updatedAt = now,
        )
        db.tasks().insert(copy)
        db.checklist().get(t.id).filter { !it.done }.forEach { db.checklist().upsert(it.copy(id = newId(), taskId = copy.id)) }
        setStatus(t, TaskStatus.RESCHEDULED, "Carried forward to $to")
    }

    // ------------------------------------------------------------------ task timer

    private suspend fun Tx.nextPending(date: String, excluding: String? = null): TaskEntity? =
        db.tasks().getByDate(date).filter { it.id != excluding && (it.status == TaskStatus.PENDING || it.status == TaskStatus.PAUSED) }
            .sortedWith(compareBy({ it.plannedStartMin ?: Int.MAX_VALUE }, { it.sortOrder })).firstOrNull()

    suspend fun nextPendingTask(): TaskEntity? {
        val day = db.days().getOpen() ?: return null
        return db.tasks().getByDate(day.date).filter { it.status == TaskStatus.PENDING || it.status == TaskStatus.PAUSED }
            .sortedWith(compareBy({ it.plannedStartMin ?: Int.MAX_VALUE }, { it.sortOrder })).firstOrNull()
    }

    suspend fun startTask(taskId: String, switchFromActive: Boolean = false): OpResult = op {
        val task = db.tasks().get(taskId) ?: return@op OpResult.NotAllowed("Task not found")
        if (task.deleted || task.status in Scheduler.terminal) return@op OpResult.NotAllowed("This task is ${task.status.name.lowercase()}.")
        val day: DaySession = db.days().getOpen() ?: when (val r = startDayTx(time.today(), null, allowAsk = false)) {
            is OpResult.DayStarted -> r.day
            else -> return@op r
        }
        if (day.state == DayState.PAUSED) return@op OpResult.DayPaused
        val s = state()
        if (s.mode != TimerMode.NONE) {
            if (s.taskId == taskId && s.mode != TimerMode.BREAK) return@op OpResult.Ok
            if (!switchFromActive) {
                val name = s.taskId?.let { db.tasks().get(it)?.name } ?: "a break"
                return@op OpResult.Conflict(s.taskId, name)
            }
            if (s.mode == TimerMode.BREAK) endStandaloneBreak(s, day) else stopActive(s, "switched", TaskStatus.PAUSED)
        }
        beginTask(day, task)
        OpResult.Ok
    }

    private suspend fun Tx.beginTask(day: DaySession, task: TaskEntity) {
        val old = state()
        val isWorkout = task.timerType == TimerType.WORKOUT && cfg.features.gymMode
        val exec = TaskExecution(taskId = task.id, daySessionId = day.id, startedAt = now)
        db.executions().upsert(exec)
        if (isWorkout) { beginWorkout(day, task, exec, old); return }

        val type = effectiveTimer(if (task.timerType == TimerType.WORKOUT) TimerType.COUNTDOWN else task.timerType, cfg)
        val remaining = (task.durationMin * 60_000L - task.focusMs).coerceAtLeast(1L)
        val (phase, planned) = when (type) {
            TimerType.POMODORO -> Phase.FOCUS to cfg.timer.focusMin * 60_000L
            TimerType.STOPWATCH -> Phase.RUNNING to 0L
            else -> Phase.RUNNING to remaining
        }
        var pomodoroId: String? = null
        if (type == TimerType.POMODORO) {
            val p = PomodoroSession(executionId = exec.id, taskId = task.id, seq = 1, startedAt = now, plannedMs = planned)
            db.pomodoros().upsert(p)
            pomodoroId = p.id
        }
        val s = save(
            ActiveTimerState(
                version = old.version, mode = TimerMode.TASK, taskId = task.id, executionId = exec.id, timerType = type,
                phase = phase, phaseStartedAt = now, phasePlannedMs = planned, pomodoroSessionId = pomodoroId,
                previousTaskId = old.previousTaskId, taskPlannedMs = task.durationMin * 60_000L, taskStartedAt = now,
            ),
        )
        setStatus(task, TaskStatus.IN_PROGRESS, "Started") { it.copy(actualStartAt = it.actualStartAt ?: now) }
        openPhaseInterval(day, s)
    }

    /** Stops whatever runs for the current task and finalises its execution record. Caller opens the next interval. */
    private suspend fun Tx.stopActive(s: ActiveTimerState, reason: String, newStatus: TaskStatus) {
        closeOpen()
        finishPomodoro(s)
        s.breakSessionId?.let { id -> db.breaks().get(id)?.let { b -> if (b.endedAt == null) db.breaks().upsert(b.copy(endedAt = now, actualMs = now - b.startedAt)) } }
        s.workoutSessionId?.let { id -> db.workouts().getSession(id)?.let { w -> db.workouts().upsertSession(w.copy(endedAt = now, resting = false, restEndsAt = null, completed = newStatus == TaskStatus.COMPLETED)) } }
        val task = s.taskId?.let { db.tasks().get(it) }
        val exec = s.executionId?.let { db.executions().get(it) }
        if (exec != null && exec.endedAt == null) {
            val ivs = exec.daySessionId?.let { db.intervals().getForDay(it) }.orEmpty().filter { it.executionId == exec.id }
            fun sum(vararg k: IntervalKind) = ivs.filter { it.kind in k }.sumOf { TimeAccounting.span(it, now) }
            val focus = sum(IntervalKind.FOCUS, IntervalKind.WORKOUT, IntervalKind.WORKOUT_REST)
            val planned = (task?.durationMin ?: 0) * 60_000L
            val before = task?.focusMs ?: 0L
            val overtime = (maxOf(0L, before + focus - planned) - maxOf(0L, before - planned)).coerceAtLeast(0L)
            db.executions().upsert(exec.copy(endedAt = now, endReason = reason, focusMs = focus, breakMs = sum(IntervalKind.TASK_BREAK), idleMs = sum(IntervalKind.IDLE), overtimeMs = overtime))
            if (task != null) {
                setStatus(task, newStatus, reason) {
                    it.copy(focusMs = it.focusMs + focus, actualEndAt = if (newStatus == TaskStatus.COMPLETED) now else it.actualEndAt)
                }
            }
        } else if (task != null) {
            setStatus(task, newStatus, reason)
        }
        save(ActiveTimerState(version = s.version, mode = TimerMode.NONE, previousTaskId = s.taskId ?: s.previousTaskId))
    }

    private suspend fun Tx.finishPomodoro(s: ActiveTimerState) {
        val id = s.pomodoroSessionId ?: return
        val p = db.pomodoros().get(id) ?: return
        if (p.endedAt != null) return
        val focusElapsed = if (s.phase == Phase.FOCUS) TimerMath.phaseElapsed(s, now) else p.actualMs
        val completed = p.completed || focusElapsed >= p.plannedMs
        db.pomodoros().upsert(p.copy(endedAt = now, actualMs = focusElapsed, completed = completed, interrupted = !completed))
    }

    private fun stale(s: ActiveTimerState, expectedExecutionId: String?) =
        expectedExecutionId != null && expectedExecutionId != s.executionId

    suspend fun pause(expectedExecutionId: String? = null): OpResult = op {
        val s = state()
        if (s.mode == TimerMode.NONE || stale(s, expectedExecutionId)) return@op OpResult.Stale
        if (s.paused) return@op OpResult.Ok
        val day = db.days().getOpen() ?: return@op OpResult.DayNotStarted
        val ns = save(s.copy(paused = true, pausedAt = now, phaseAccumMs = TimerMath.phaseElapsed(s, now)))
        ns.taskId?.let { id -> db.tasks().get(id)?.let { setStatus(it, TaskStatus.PAUSED, "Paused") } }
        // A paused task without an active break is untracked (idle) time.
        openIdle(day, ns.taskId, ns.executionId)
        OpResult.Ok
    }

    suspend fun resume(expectedExecutionId: String? = null): OpResult = op {
        val s = state()
        if (s.mode == TimerMode.NONE || stale(s, expectedExecutionId)) return@op OpResult.Stale
        if (!s.paused) return@op OpResult.Ok
        val day = db.days().getOpen() ?: return@op OpResult.DayNotStarted
        if (day.state == DayState.PAUSED) return@op OpResult.DayPaused
        val ns = save(s.copy(paused = false, pausedAt = null, pausedByDay = false, phaseStartedAt = now))
        ns.taskId?.let { id -> db.tasks().get(id)?.let { setStatus(it, if (TimerMath.isBreakPhase(ns.phase) && ns.mode == TimerMode.TASK) TaskStatus.ON_BREAK else TaskStatus.IN_PROGRESS, "Resumed") } }
        openPhaseInterval(day, ns)
        OpResult.Ok
    }

    suspend fun complete(expectedExecutionId: String? = null): OpResult = op {
        val s = state()
        if (s.mode == TimerMode.NONE || stale(s, expectedExecutionId)) return@op OpResult.Stale
        val day = db.days().getOpen()
        if (s.mode == TimerMode.BREAK) {
            if (day != null) endStandaloneBreak(s, day)
            return@op OpResult.Ok
        }
        if (s.mode == TimerMode.WORKOUT) workoutBlock(s.workoutSessionId, null)?.let { return@op OpResult.NotAllowed(it) }
        val taskName = s.taskId?.let { db.tasks().get(it)?.name }.orEmpty()
        stopActive(s, "completed", TaskStatus.COMPLETED)
        afterTaskEnded(day, s.taskId, taskName)
        OpResult.Ok
    }

    private suspend fun Tx.afterTaskEnded(day: DaySession?, endedTaskId: String?, endedName: String) {
        if (day == null) return
        if (day.state == DayState.ACTIVE) openIdle(day)
        val next = nextPending(day.date, endedTaskId) ?: return
        if (cfg.timer.autoNextTask && day.state == DayState.ACTIVE) {
            beginTask(day, next)
        } else {
            event(NotificationEvents.NEXT_TASK, "Next: ${next.name}", if (endedName.isNotBlank()) "\"$endedName\" done. Ready for the next task?" else "Ready for the next task?", taskId = next.id)
        }
    }

    /** Marks a task completed. If it is the active task, the timer is stopped first. */
    suspend fun completeTask(taskId: String): OpResult {
        val s = db.activeTimer().get()
        if (s != null && s.taskId == taskId && s.mode != TimerMode.NONE && s.mode != TimerMode.BREAK) return complete(s.executionId)
        return op {
            val t = db.tasks().get(taskId) ?: return@op OpResult.NotAllowed("Task not found")
            if (t.status == TaskStatus.COMPLETED) return@op OpResult.Ok
            val lastSession = db.workouts().getAllSessions().filter { it.taskId == t.id }.maxByOrNull { it.startedAt }
            workoutBlock(lastSession?.id, t)?.let { return@op OpResult.NotAllowed(it) }
            setStatus(t, TaskStatus.COMPLETED, "Marked done") { it.copy(actualEndAt = now) }
            OpResult.Ok
        }
    }

    suspend fun skipTask(taskId: String): OpResult = op {
        val t = db.tasks().get(taskId) ?: return@op OpResult.NotAllowed("Task not found")
        val s = state()
        if (s.taskId == taskId && s.mode != TimerMode.NONE && s.mode != TimerMode.BREAK) {
            stopActive(s, "skipped", TaskStatus.SKIPPED)
            afterTaskEnded(db.days().getOpen(), taskId, t.name)
        } else if (t.status !in Scheduler.terminal) {
            setStatus(t, TaskStatus.SKIPPED, "Skipped")
        }
        OpResult.Ok
    }

    /** Reverts an accidental completion. Recorded time stays untouched. */
    suspend fun undoComplete(taskId: String): OpResult = op {
        val t = db.tasks().get(taskId) ?: return@op OpResult.NotAllowed("Task not found")
        if (t.status !in setOf(TaskStatus.COMPLETED, TaskStatus.SKIPPED, TaskStatus.MISSED)) return@op OpResult.Ok
        setStatus(t, if (t.focusMs > 0) TaskStatus.PAUSED else TaskStatus.PENDING, "Undo") { it.copy(actualEndAt = null) }
        OpResult.Ok
    }

    // ------------------------------------------------------------------ phases, Pomodoro and breaks

    /** Alarm callback when a planned phase reaches zero. Ignored when stale. */
    suspend fun onPhaseDue(version: Long): OpResult = op {
        val s = state()
        if (s.version != version || s.mode == TimerMode.NONE || s.paused || s.phaseAlerted) return@op OpResult.Stale
        val end = TimerMath.phaseEndsAt(s) ?: return@op OpResult.Stale
        if (now < end - 1_000) return@op OpResult.Stale
        handlePhaseEnd(s)
        OpResult.Ok
    }

    private suspend fun Tx.handlePhaseEnd(s: ActiveTimerState) {
        val day = db.days().getOpen() ?: return
        val task = s.taskId?.let { db.tasks().get(it) }
        val name = task?.name ?: "Break"
        when {
            s.mode == TimerMode.TASK && s.phase == Phase.FOCUS -> {
                s.pomodoroSessionId?.let { id -> db.pomodoros().get(id)?.let { db.pomodoros().upsert(it.copy(completed = true, actualMs = it.plannedMs)) } }
                val count = s.completedFocusCount + 1
                val next = TimerMath.breakAfter(count, cfg.timer.longBreakEvery)
                val counted = save(s.copy(completedFocusCount = count, phaseAlerted = true))
                if (cfg.timer.autoStartBreak && cfg.features.breakManagement) {
                    startTaskBreak(counted, day, if (next == Phase.LONG_BREAK) BreakType.LONG_POMODORO else BreakType.SHORT_POMODORO, null, null)
                } else if (!cfg.timer.overtime) {
                    pauseInTx(counted, day)
                    event(NotificationEvents.POMODORO_DONE, "Focus session $count done", "$name: timer paused. Start a break or continue.", counted)
                } else {
                    event(NotificationEvents.POMODORO_DONE, "Focus session $count done", "$name: time for a ${if (next == Phase.LONG_BREAK) "long" else "short"} break.", counted)
                }
            }
            s.mode == TimerMode.TASK && TimerMath.isBreakPhase(s.phase) -> {
                val ns = save(s.copy(phaseAlerted = true))
                if (cfg.timer.autoStartFocus) endTaskBreak(ns, day)
                else event(NotificationEvents.BREAK_DONE, "Break over", "Back to \"$name\"?", ns)
            }
            s.mode == TimerMode.TASK -> {
                val ns = save(s.copy(phaseAlerted = true))
                if (!cfg.timer.overtime) pauseInTx(ns, day)
                event(NotificationEvents.TASK_END, "Planned time reached", if (cfg.timer.overtime) "\"$name\" is now in overtime." else "\"$name\" paused at its planned time.", ns)
            }
            s.mode == TimerMode.BREAK -> {
                val ns = save(s.copy(phaseAlerted = true))
                val b = s.breakSessionId?.let { db.breaks().get(it) }
                if (b?.autoResume == true && s.previousTaskId != null) {
                    val prev = db.tasks().get(s.previousTaskId)
                    endStandaloneBreak(ns, day)
                    if (prev != null && prev.status !in Scheduler.terminal) beginTask(day, prev)
                } else {
                    event(NotificationEvents.BREAK_DONE, "${b?.name ?: "Break"} over", "Break time is up.", ns)
                }
            }
            s.mode == TimerMode.WORKOUT && s.phase == Phase.WORKOUT_REST -> {
                val ns = save(s.copy(phaseAlerted = true))
                event(NotificationEvents.GYM_REST_DONE, "Rest complete", "Next set of $name.", ns)
            }
            s.mode == TimerMode.WORKOUT -> {
                val ns = save(s.copy(phaseAlerted = true))
                event(NotificationEvents.TASK_END, "Planned workout time reached", "\"$name\" is now in overtime.", ns)
            }
        }
    }

    private suspend fun Tx.pauseInTx(s: ActiveTimerState, day: DaySession) {
        val ns = save(s.copy(paused = true, pausedAt = now, phaseAccumMs = TimerMath.phaseElapsed(s, now)))
        ns.taskId?.let { id -> db.tasks().get(id)?.let { setStatus(it, TaskStatus.PAUSED, "Auto-paused") } }
        openIdle(day, ns.taskId, ns.executionId)
    }

    /**
     * Take a break. During a task this becomes a break inside the same execution (the task is
     * remembered and resumed afterwards); otherwise a standalone break starts.
     */
    suspend fun takeBreak(type: BreakType? = null, minutes: Int? = null, name: String? = null, autoResume: Boolean = false): OpResult = op {
        val day = db.days().getOpen() ?: return@op OpResult.DayNotStarted
        if (day.state == DayState.PAUSED) return@op OpResult.DayPaused
        val s = state()
        when (s.mode) {
            TimerMode.TASK -> {
                if (TimerMath.isBreakPhase(s.phase)) return@op OpResult.NotAllowed("Already on a break")
                startTaskBreak(s, day, type, minutes, name)
            }
            TimerMode.WORKOUT -> startRestTx(s, day, minutes?.times(60))
            TimerMode.BREAK -> return@op OpResult.NotAllowed("Already on a break")
            TimerMode.NONE -> {
                val bt = type ?: BreakType.CUSTOM
                val ms = (minutes ?: cfg.timer.shortBreakMin) * 60_000L
                val b = BreakSession(daySessionId = day.id, taskId = s.previousTaskId, breakType = bt, name = name ?: bt.label, plannedMs = ms, startedAt = now, autoResume = autoResume)
                db.breaks().upsert(b)
                val ns = save(ActiveTimerState(version = s.version, mode = TimerMode.BREAK, timerType = TimerType.BREAK, phase = Phase.BREAK, phaseStartedAt = now, phasePlannedMs = ms, breakSessionId = b.id, previousTaskId = s.previousTaskId, taskStartedAt = now, taskPlannedMs = ms))
                openPhaseInterval(day, ns)
            }
        }
        OpResult.Ok
    }

    private suspend fun Tx.startTaskBreak(s: ActiveTimerState, day: DaySession, type: BreakType?, minutes: Int?, name: String?) {
        var count = s.completedFocusCount
        if (s.timerType == TimerType.POMODORO && s.phase == Phase.FOCUS) {
            val p = s.pomodoroSessionId?.let { db.pomodoros().get(it) }
            val elapsed = TimerMath.phaseElapsed(s, now)
            if (p != null && p.endedAt == null) {
                val completed = p.completed || elapsed >= p.plannedMs
                if (completed && !p.completed) count += 1
                db.pomodoros().upsert(p.copy(endedAt = now, actualMs = elapsed, completed = completed, interrupted = !completed))
            }
        }
        val pomodoroBreak = TimerMath.breakAfter(count, cfg.timer.longBreakEvery)
        val bt = type ?: if (s.timerType == TimerType.POMODORO) (if (pomodoroBreak == Phase.LONG_BREAK) BreakType.LONG_POMODORO else BreakType.SHORT_POMODORO) else BreakType.CUSTOM
        val phase = when (bt) {
            BreakType.LONG_POMODORO -> Phase.LONG_BREAK
            BreakType.SHORT_POMODORO -> Phase.SHORT_BREAK
            else -> Phase.BREAK
        }
        val mins = minutes ?: when (bt) {
            BreakType.LONG_POMODORO -> cfg.timer.longBreakMin
            else -> cfg.timer.shortBreakMin
        }
        val ms = mins * 60_000L
        val b = BreakSession(daySessionId = day.id, executionId = s.executionId, taskId = s.taskId, breakType = bt, name = name ?: bt.label, plannedMs = ms, startedAt = now)
        db.breaks().upsert(b)
        val keepMain = s.timerType != TimerType.POMODORO
        val ns = save(
            s.copy(
                phase = phase, phaseStartedAt = now, phaseAccumMs = 0, phasePlannedMs = ms, paused = false, pausedAt = null,
                phaseAlerted = false, breakSessionId = b.id, completedFocusCount = count, pomodoroSessionId = null,
                savedPhase = if (keepMain) s.phase else null,
                savedAccumMs = if (keepMain) TimerMath.phaseElapsed(s, now) else 0,
                savedPlannedMs = if (keepMain) s.phasePlannedMs else 0,
            ),
        )
        ns.taskId?.let { id -> db.tasks().get(id)?.let { setStatus(it, TaskStatus.ON_BREAK, bt.label) } }
        openPhaseInterval(day, ns)
    }

    /** End the current break: resumes the task (task break) or returns to idle (standalone break). */
    suspend fun endBreak(resumePrevious: Boolean = false): OpResult = op {
        val day = db.days().getOpen() ?: return@op OpResult.DayNotStarted
        val s = state()
        when {
            s.mode == TimerMode.TASK && TimerMath.isBreakPhase(s.phase) -> endTaskBreak(s, day)
            s.mode == TimerMode.WORKOUT && s.phase == Phase.WORKOUT_REST -> endRestTx(s, day)
            s.mode == TimerMode.BREAK -> {
                val prev = s.previousTaskId?.let { db.tasks().get(it) }
                endStandaloneBreak(s, day)
                if (resumePrevious && prev != null && prev.status !in Scheduler.terminal) beginTask(day, prev)
            }
            else -> return@op OpResult.NotAllowed("No break is running")
        }
        OpResult.Ok
    }

    private suspend fun Tx.closeBreakSession(s: ActiveTimerState) {
        s.breakSessionId?.let { id -> db.breaks().get(id)?.let { b -> db.breaks().upsert(b.copy(endedAt = now, actualMs = TimerMath.phaseElapsed(s, now))) } }
    }

    private suspend fun Tx.endTaskBreak(s: ActiveTimerState, day: DaySession) {
        closeBreakSession(s)
        val ns = if (s.timerType == TimerType.POMODORO) {
            val p = PomodoroSession(executionId = s.executionId!!, taskId = s.taskId!!, seq = db.pomodoros().countForExecution(s.executionId) + 1, startedAt = now, plannedMs = cfg.timer.focusMin * 60_000L)
            db.pomodoros().upsert(p)
            s.copy(phase = Phase.FOCUS, phaseStartedAt = now, phaseAccumMs = 0, phasePlannedMs = p.plannedMs, pomodoroSessionId = p.id)
        } else {
            s.copy(phase = s.savedPhase ?: Phase.RUNNING, phaseStartedAt = now, phaseAccumMs = s.savedAccumMs, phasePlannedMs = s.savedPlannedMs)
        }
        val saved = save(ns.copy(paused = false, pausedAt = null, phaseAlerted = false, breakSessionId = null, savedPhase = null, savedAccumMs = 0, savedPlannedMs = 0))
        saved.taskId?.let { id -> db.tasks().get(id)?.let { setStatus(it, TaskStatus.IN_PROGRESS, "Break ended") } }
        openPhaseInterval(day, saved)
    }

    private suspend fun Tx.endStandaloneBreak(s: ActiveTimerState, day: DaySession) {
        closeBreakSession(s)
        save(ActiveTimerState(version = s.version, mode = TimerMode.NONE, previousTaskId = s.previousTaskId))
        if (day.state == DayState.ACTIVE) openIdle(day)
    }

    /** "Continue" after a finished focus session: skip the break and start the next focus session. */
    suspend fun continueFocus(): OpResult = op {
        val day = db.days().getOpen() ?: return@op OpResult.DayNotStarted
        val s = state()
        if (s.mode != TimerMode.TASK) return@op OpResult.Stale
        if (TimerMath.isBreakPhase(s.phase)) { endTaskBreak(s, day); return@op OpResult.Ok }
        if (s.timerType == TimerType.POMODORO && s.phase == Phase.FOCUS) {
            finishPomodoro(s)
            val p = PomodoroSession(executionId = s.executionId!!, taskId = s.taskId!!, seq = db.pomodoros().countForExecution(s.executionId) + 1, startedAt = now, plannedMs = cfg.timer.focusMin * 60_000L)
            db.pomodoros().upsert(p)
            val ns = save(s.copy(phaseStartedAt = now, phaseAccumMs = 0, phasePlannedMs = p.plannedMs, pomodoroSessionId = p.id, phaseAlerted = false, paused = false, pausedAt = null))
            if (s.paused) { db.tasks().get(ns.taskId!!)?.let { setStatus(it, TaskStatus.IN_PROGRESS, "Continue") }; openPhaseInterval(day, ns) }
        } else {
            // countdown overtime: acknowledge and keep tracking
            save(s.copy(phaseAlerted = true))
        }
        OpResult.Ok
    }

    /** Adds [minutes] to the current phase. In overtime the extension counts from now. */
    suspend fun extend(minutes: Int, expectedExecutionId: String? = null): OpResult = op {
        val s = state()
        if (s.mode == TimerMode.NONE || stale(s, expectedExecutionId)) return@op OpResult.Stale
        val elapsed = TimerMath.phaseElapsed(s, now)
        val base = if (s.phasePlannedMs <= 0) elapsed else maxOf(s.phasePlannedMs, elapsed)
        val ns = save(s.copy(phasePlannedMs = base + minutes * 60_000L, phaseAlerted = false))
        ns.breakSessionId?.let { id -> db.breaks().get(id)?.let { db.breaks().upsert(it.copy(plannedMs = ns.phasePlannedMs)) } }
        ns.pomodoroSessionId?.let { id -> db.pomodoros().get(id)?.let { if (!it.completed) db.pomodoros().upsert(it.copy(plannedMs = ns.phasePlannedMs)) } }
        if (ns.mode == TimerMode.WORKOUT && ns.phase == Phase.WORKOUT_REST) ns.workoutSessionId?.let { id -> db.workouts().getSession(id)?.let { db.workouts().upsertSession(it.copy(restEndsAt = now + (ns.phasePlannedMs - elapsed))) } }
        OpResult.Ok
    }

    suspend fun restartInterval(): OpResult = op {
        val s = state()
        if (s.mode == TimerMode.NONE) return@op OpResult.Stale
        var ns = s.copy(phaseAccumMs = 0, phaseStartedAt = now, pausedAt = if (s.paused) now else null, phaseAlerted = false)
        if (s.timerType == TimerType.POMODORO && s.phase == Phase.FOCUS && s.pomodoroSessionId != null) {
            finishPomodoro(s.copy(phaseAccumMs = 0, phaseStartedAt = now)) // marks the abandoned session interrupted
            val p = PomodoroSession(executionId = s.executionId!!, taskId = s.taskId!!, seq = db.pomodoros().countForExecution(s.executionId) + 1, startedAt = now, plannedMs = cfg.timer.focusMin * 60_000L)
            db.pomodoros().upsert(p)
            ns = ns.copy(pomodoroSessionId = p.id, phasePlannedMs = p.plannedMs)
        }
        save(ns)
        OpResult.Ok
    }

    // ------------------------------------------------------------------ workouts

    private suspend fun Tx.beginWorkout(day: DaySession, task: TaskEntity, exec: TaskExecution, old: ActiveTimerState) {
        val tpl = task.workoutTemplateId?.let { db.workouts().getTemplate(it) }
        val session = WorkoutSession(taskId = task.id, templateId = tpl?.id, executionId = exec.id, name = tpl?.name ?: task.name, startedAt = now)
        db.workouts().upsertSession(session)
        val exercises = tpl?.let { db.workouts().getExercises(it.id) }.orEmpty()
        db.workouts().upsertExecutions(exercises.mapIndexed { i, e ->
            ExerciseExecution(
                sessionId = session.id, exerciseId = e.id, name = e.name, setsPlanned = e.sets, reps = e.reps, weight = e.weight,
                restBetweenSetsSec = e.restBetweenSetsSec ?: tpl?.restBetweenSetsSec ?: cfg.gym.restBetweenSetsSec,
                restAfterSec = e.restAfterSec ?: tpl?.restBetweenExercisesSec ?: cfg.gym.restBetweenExercisesSec, sortOrder = i, notes = e.notes,
                target = e.target, targetSec = if (e.target == ExerciseTarget.TIME) (e.durationSec ?: 60) else (e.durationSec ?: 0),
                targetKm = e.distanceKm ?: 0.0,
            )
        })
        val planned = (tpl?.plannedMin ?: task.durationMin) * 60_000L
        val s = save(
            ActiveTimerState(
                version = old.version, mode = TimerMode.WORKOUT, taskId = task.id, executionId = exec.id, timerType = TimerType.WORKOUT,
                phase = Phase.WORKOUT, phaseStartedAt = now, phasePlannedMs = planned, workoutSessionId = session.id,
                previousTaskId = old.previousTaskId, taskPlannedMs = planned, taskStartedAt = now,
            ),
        )
        setStatus(task, TaskStatus.IN_PROGRESS, "Workout started") { it.copy(actualStartAt = it.actualStartAt ?: now) }
        openPhaseInterval(day, s)
    }

    suspend fun completeSet(reps: Int? = null): OpResult = op {
        val day = db.days().getOpen() ?: return@op OpResult.DayNotStarted
        val s = state()
        if (s.mode != TimerMode.WORKOUT) return@op OpResult.Stale
        val ws = s.workoutSessionId?.let { db.workouts().getSession(it) } ?: return@op OpResult.Stale
        val list = db.workouts().getExecutions(ws.id)
        val cur = list.getOrNull(ws.currentExerciseIndex) ?: return@op OpResult.NotAllowed("All exercises are done")
        val upd = ExerciseProgress.addSet(cur, reps)
        val done = upd.setsDone
        val finished = upd.completed
        db.workouts().upsertExecution(upd)
        val nextIndex = if (finished) (ws.currentExerciseIndex + 1 until list.size).firstOrNull { !list[it].completed } ?: list.size else ws.currentExerciseIndex
        db.workouts().upsertSession(ws.copy(currentExerciseIndex = nextIndex, currentSet = if (finished) 1 else done + 1))
        val restSec = if (finished) cur.restAfterSec else cur.restBetweenSetsSec
        if (cfg.gym.autoRestAfterSet && restSec > 0 && nextIndex < list.size && s.phase == Phase.WORKOUT && !s.paused) startRestTx(s, day, restSec)
        OpResult.Ok
    }

    suspend fun completeExercise(executionId: String): OpResult = op {
        val s = state()
        val ws = s.workoutSessionId?.let { db.workouts().getSession(it) } ?: return@op OpResult.Stale
        val list = db.workouts().getExecutions(ws.id)
        val ex = list.firstOrNull { it.id == executionId } ?: return@op OpResult.Stale
        db.workouts().upsertExecution(ExerciseProgress.fillToGoal(ex))
        val updated = db.workouts().getExecutions(ws.id)
        val next = updated.indexOfFirst { !it.completed }.let { if (it < 0) updated.size else it }
        db.workouts().upsertSession(ws.copy(currentExerciseIndex = next, currentSet = 1))
        OpResult.Ok
    }

    /**
     * Records how much of an exercise was actually done (totals: reps, seconds, km). Works during the
     * workout and also for a finished session, so numbers can be corrected afterwards.
     */
    suspend fun logExercise(executionId: String, reps: Int? = null, sec: Int? = null, km: Double? = null): OpResult = op {
        val ex = db.workouts().getAllExecutions().firstOrNull { it.id == executionId } ?: return@op OpResult.Stale
        db.workouts().upsertExecution(ExerciseProgress.withProgress(ex, reps, sec, km))
        db.workouts().getSession(ex.sessionId)?.let { ws ->
            val updated = db.workouts().getExecutions(ws.id)
            val next = updated.indexOfFirst { !it.completed }.let { if (it < 0) updated.size else it }
            val cur = updated.getOrNull(next)
            db.workouts().upsertSession(ws.copy(currentExerciseIndex = next, currentSet = ((cur?.setsDone ?: 0) + 1).coerceAtMost(cur?.setsPlanned ?: 1)))
        }
        OpResult.Ok
    }

    /** Null when the workout may be completed, otherwise the reason it may not. */
    private suspend fun Tx.workoutBlock(sessionId: String?, task: TaskEntity?): String? {
        if (!cfg.gym.requireAllExercises || !cfg.features.gymMode) return null
        if (sessionId == null) {
            // Marking a never-started workout as done from the list.
            val tplId = task?.workoutTemplateId
            if (task != null && task.timerType == TimerType.WORKOUT && tplId != null && db.workouts().getExercises(tplId).isNotEmpty())
                return "Start the workout and finish every exercise to complete \"${task.name}\"."
            return null
        }
        val list = db.workouts().getExecutions(sessionId)
        if (list.isEmpty() || list.all { it.completed }) return null
        return ExerciseProgress.remainingSummary(list) + ". Log them or tick them done to finish."
    }

    suspend fun startRest(seconds: Int? = null): OpResult = op {
        val day = db.days().getOpen() ?: return@op OpResult.DayNotStarted
        val s = state()
        if (s.mode != TimerMode.WORKOUT) return@op OpResult.Stale
        startRestTx(s, day, seconds)
        OpResult.Ok
    }

    private suspend fun Tx.startRestTx(s: ActiveTimerState, day: DaySession, seconds: Int?) {
        if (s.phase == Phase.WORKOUT_REST) return
        val sec = seconds ?: cfg.gym.restBetweenSetsSec
        val ns = save(
            s.copy(
                phase = Phase.WORKOUT_REST, phaseStartedAt = now, phaseAccumMs = 0, phasePlannedMs = sec * 1000L, paused = false, pausedAt = null, phaseAlerted = false,
                savedPhase = Phase.WORKOUT, savedAccumMs = TimerMath.phaseElapsed(s, now), savedPlannedMs = s.phasePlannedMs,
            ),
        )
        ns.workoutSessionId?.let { id -> db.workouts().getSession(id)?.let { db.workouts().upsertSession(it.copy(resting = true, restEndsAt = now + sec * 1000L)) } }
        openPhaseInterval(day, ns)
    }

    private suspend fun Tx.endRestTx(s: ActiveTimerState, day: DaySession) {
        val ns = save(s.copy(phase = Phase.WORKOUT, phaseStartedAt = now, phaseAccumMs = s.savedAccumMs, phasePlannedMs = s.savedPlannedMs, savedPhase = null, savedAccumMs = 0, savedPlannedMs = 0, phaseAlerted = false, paused = false, pausedAt = null))
        ns.workoutSessionId?.let { id -> db.workouts().getSession(id)?.let { db.workouts().upsertSession(it.copy(resting = false, restEndsAt = null)) } }
        openPhaseInterval(day, ns)
    }

    // ------------------------------------------------------------------ idle & corrections

    suspend fun onIdleAlarm(intervalId: String): EngineEvent? {
        val cfg = settings.current()
        if (!cfg.features.idleTracking || !cfg.features.idleNotifications) return null
        val open = db.intervals().getOpen().lastOrNull() ?: return null
        if (open.id != intervalId || open.kind != IntervalKind.IDLE) return null
        val day = db.days().getOpen() ?: return null
        if (day.state != DayState.ACTIVE) return null
        val mins = ((time.now() - open.startAt) / 60_000L).toInt()
        return EngineEvent(NotificationEvents.IDLE, "Idle for $mins min", "No task, break or workout is running.", open.taskId)
            .also { effects.onEvent(it, cfg) }
    }

    /**
     * Reclassifies [from, to) of an idle interval. The original interval is split so that the
     * result never overlaps another record; a [TimeCorrection] keeps the history.
     */
    suspend fun reclassifyIdle(intervalId: String, from: Long, to: Long, classificationId: String, note: String = ""): OpResult = op {
        var iv = db.intervals().get(intervalId) ?: return@op OpResult.NotAllowed("Record not found")
        if (iv.kind != IntervalKind.IDLE) return@op OpResult.NotAllowed("Only idle time can be reclassified")
        val cls = db.classifications().get(classificationId) ?: return@op OpResult.NotAllowed("Unknown classification")
        if (cls.category == ClassCategory.IDLE) return@op OpResult.NotAllowed("Choose a different classification")
        if (iv.endAt == null) {
            // Split the running idle interval at now: correct the closed part, keep tracking idle.
            val closed = iv.copy(endAt = now)
            db.intervals().upsert(closed)
            db.intervals().insert(iv.copy(id = newId(), startAt = now, endAt = null, createdAt = now))
            iv = closed
        }
        val end = iv.endAt!!
        val f = from.coerceIn(iv.startAt, end)
        val t = to.coerceIn(iv.startAt, end)
        if (t <= f) return@op OpResult.NotAllowed("Choose a time range inside the idle period")
        val others = db.intervals().getOverlapping(f, t).filter { it.id != iv.id }
        if (others.isNotEmpty()) return@op OpResult.NotAllowed("That range overlaps other records")
        val kind = when (cls.category) {
            ClassCategory.BREAK -> IntervalKind.BREAK
            ClassCategory.GYM -> IntervalKind.WORKOUT
            else -> IntervalKind.MANUAL
        }
        val split = TimeAccounting.splitForCorrection(iv, f, t, classificationId, kind, ::newId, now)
        split.pieces.forEachIndexed { idx, p ->
            val piece = if (idx == split.correctedIndex) p.copy(taskId = null, executionId = null, note = note.ifBlank { p.note }) else p
            db.intervals().upsert(piece)
        }
        db.corrections().insert(TimeCorrection(intervalId = iv.id, newIntervalId = split.corrected.id, fromClassificationId = iv.classificationId, toClassificationId = classificationId, startAt = f, endAt = t, correctedAt = now, note = note))
        db.days().get(iv.daySessionId)?.let { d -> if (d.state == DayState.ENDED) db.summaries().upsert(computeSummary(d)) }
        OpResult.Ok
    }

    // ------------------------------------------------------------------ summaries & streaks

    private suspend fun Tx.computeSummary(day: DaySession): DailySummary = buildSummary(day, now)

    suspend fun buildSummary(day: DaySession, now: Long = time.now()): DailySummary {
        val cls = db.classifications().getAll().associateBy { it.id }
        val ivs = db.intervals().getForDay(day.id)
        val b = TimeAccounting.breakdown(ivs, cls, now)
        val tasks = db.tasks().getByDate(day.date)
        val eligible = tasks.filter { it.countsForStreak && cls[it.classificationId]?.category != ClassCategory.BREAK && it.status != TaskStatus.RESCHEDULED }
        val execIds = ivs.mapNotNull { it.executionId }.toSet()
        val start = day.actualStartAt ?: ivs.minOfOrNull { it.startAt } ?: now
        val end = day.actualEndAt ?: now
        val poms = db.pomodoros().getBetween(start - 86_400_000L, end).filter { it.executionId in execIds }
        val overtime = db.executions().getAll().filter { it.daySessionId == day.id }.sumOf { it.overtimeMs }
        val longest = ivs.filter { it.kind == IntervalKind.FOCUS && cls[it.classificationId]?.category == ClassCategory.PRODUCTIVE }
            .maxOfOrNull { TimeAccounting.span(it, now) } ?: 0L
        return DailySummary(
            date = day.date, daySessionId = day.id, totalTrackedMs = b.trackedMs, excludedMs = b.excludedMs,
            productiveMs = b.of(ClassCategory.PRODUCTIVE), breakMs = b.of(ClassCategory.BREAK), gymMs = b.of(ClassCategory.GYM),
            entertainmentMs = b.of(ClassCategory.ENTERTAINMENT), personalMs = b.of(ClassCategory.PERSONAL), routineMs = b.of(ClassCategory.ROUTINE),
            otherMs = b.of(ClassCategory.OTHER), idleMs = b.of(ClassCategory.IDLE), overtimeMs = overtime,
            completed = eligible.count { it.status == TaskStatus.COMPLETED },
            pending = tasks.count { it.status in setOf(TaskStatus.PENDING, TaskStatus.PAUSED, TaskStatus.IN_PROGRESS, TaskStatus.ON_BREAK) },
            missed = tasks.count { it.status == TaskStatus.MISSED }, skipped = tasks.count { it.status == TaskStatus.SKIPPED },
            eligible = eligible.size, pomodoros = poms.count { it.completed }, longestFocusMs = longest, computedAt = now,
        )
    }

    private suspend fun Tx.updateStreaks(day: DaySession, summary: DailySummary) {
        if (!cfg.features.streaks) return
        val date = LocalDate.parse(day.date)
        val restDay = Recurrence.maskHas(cfg.schedule.restDaysMask, date.dayOfWeek)
        val st = cfg.streak
        val outcomes = mutableMapOf<String, Pair<Boolean, Boolean>>() // key -> (success, rest)
        val completionPct = TimeAccounting.percentInt(summary.completed, summary.eligible)
        outcomes[StreakType.DAILY_COMPLETION.name] = (summary.eligible > 0 && completionPct >= st.dailyCompletionTargetPct) to restDay
        outcomes[StreakType.PRODUCTIVE_TIME.name] = (summary.productiveMs >= st.productiveTargetMin * 60_000L) to restDay
        if (cfg.features.pomodoro) outcomes[StreakType.POMODORO.name] = (summary.pomodoros >= st.pomodoroTarget) to restDay
        if (st.gymStreak && cfg.features.gymMode) {
            val gymDone = db.tasks().getByDate(day.date).any { t -> t.status == TaskStatus.COMPLETED && (t.timerType == TimerType.WORKOUT || db.classifications().get(t.classificationId)?.category == ClassCategory.GYM) }
            outcomes[StreakType.GYM.name] = gymDone to !Recurrence.maskHas(cfg.gym.workoutDaysMask, date.dayOfWeek)
        }
        if (st.individualTaskStreak && cfg.features.recurringTasks) {
            for (t in db.tasks().getByDate(day.date).filter { it.recurrenceRuleId != null }) {
                outcomes["TASK:${t.recurrenceRuleId}"] = (t.status == TaskStatus.COMPLETED) to false
            }
        }
        val milestones = mutableListOf<Pair<String, Int>>()
        for ((key, o) in outcomes) {
            val (success, rest) = o
            db.streaks().putHistory(StreakHistory(streakKey = key, date = day.date, success = success, rest = rest && !success, computedAt = now))
            val previous = db.streaks().getAll().firstOrNull { it.streakKey == key }?.current ?: 0
            val stats = recomputeStreak(key, date)
            if (st.milestoneAlerts) Streaks.reachedMilestone(previous, stats.current, st.milestones)?.let { milestones += key to it }
        }
        milestones.forEach { (key, m) ->
            event(NotificationEvents.STREAK, "$m-day streak!", "${streakLabel(key)}: $m days in a row.")
        }
    }

    private suspend fun Tx.recomputeStreak(key: String, lastDate: LocalDate): StreakStats {
        val hist = db.streaks().history(key)
        val rule = key.removePrefix("TASK:").takeIf { key.startsWith("TASK:") }?.let { db.recurrence().get(it) }
        val stats = Streaks.compute(
            hist.map { DayOutcome(LocalDate.parse(it.date), it.success, it.rest) }, lastDate,
            restProtection = cfg.streak.restDayProtection || rule != null,
        ) { d ->
            when {
                rule != null -> !Recurrence.occursOn(rule, d)
                key == StreakType.GYM.name -> !Recurrence.maskHas(cfg.gym.workoutDaysMask, d.dayOfWeek)
                else -> Recurrence.maskHas(cfg.schedule.restDaysMask, d.dayOfWeek)
            }
        }
        db.streaks().upsert(StreakEntity(key, stats.current, stats.longest, stats.totalSuccess, stats.missed, stats.restDays, lastDate.toString(), now))
        return stats
    }

    /** Rebuilds summaries and streaks from raw history (after import or corrections). Idempotent. */
    suspend fun recomputeDerived(): OpResult = op {
        for (d in db.days().getAll().filter { it.state == DayState.ENDED }) db.summaries().upsert(buildSummary(d, now))
        val lastEnded = db.days().getAll().filter { it.state == DayState.ENDED }.maxOfOrNull { LocalDate.parse(it.date) }
        for (key in db.streaks().getAllHistory().map { it.streakKey }.distinct()) {
            recomputeStreak(key, lastEnded ?: time.today())
        }
        OpResult.Ok
    }

    suspend fun streakLabel(key: String): String = when {
        key.startsWith("TASK:") -> db.recurrence().get(key.removePrefix("TASK:"))?.name ?: "Recurring task"
        else -> when (runCatching { StreakType.valueOf(key) }.getOrNull()) {
            StreakType.DAILY_COMPLETION -> "Daily completion"
            StreakType.PRODUCTIVE_TIME -> "Productive time"
            StreakType.POMODORO -> "Pomodoro"
            StreakType.GYM -> "Gym"
            else -> key
        }
    }

    // ------------------------------------------------------------------ recovery

    /**
     * Repairs state after process death, reboot, force-stop or clock changes: fires missed phase
     * transitions once, guarantees exactly one open interval during an open day, and clamps
     * intervals the clock moved backwards over.
     */
    suspend fun reconcile(): OpResult = op {
        val day = db.days().getOpen()
        val openIvs = db.intervals().getOpen().sortedBy { it.startAt }
        // more than one open interval: close all but the latest
        openIvs.dropLast(1).forEach { db.intervals().upsert(it.copy(endAt = maxOf(it.startAt, openIvs.last().startAt))) }
        var current = openIvs.lastOrNull()
        if (current != null && current.startAt > now) {
            // device clock moved backwards
            current = current.copy(startAt = now, note = "Clock changed")
            db.intervals().upsert(current)
        }
        var s = state()
        if (s.mode != TimerMode.NONE && !s.paused && s.phaseStartedAt > now) s = save(s.copy(phaseStartedAt = now))
        if (s.mode != TimerMode.NONE && s.executionId != null && db.executions().get(s.executionId!!)?.endedAt != null) {
            s = save(ActiveTimerState(version = s.version, previousTaskId = s.taskId))
        }
        if (day == null) {
            if (current != null) db.intervals().upsert(current.copy(endAt = maxOf(current.startAt, now)))
            if (s.mode != TimerMode.NONE) save(ActiveTimerState(version = s.version, previousTaskId = s.taskId))
            return@op OpResult.Ok
        }
        if (current == null) {
            // fill a gap left by an interrupted write with idle (or excluded when paused)
            val last = db.intervals().getForDay(day.id).maxOfOrNull { it.endAt ?: it.startAt } ?: day.actualStartAt ?: now
            db.intervals().insert(
                TimeInterval(daySessionId = day.id, date = day.date, startAt = minOf(last, now),
                    classificationId = if (day.state == DayState.PAUSED) SystemClassIds.EXCLUDED else SystemClassIds.IDLE,
                    kind = if (day.state == DayState.PAUSED) IntervalKind.EXCLUDED else IntervalKind.IDLE, createdAt = now),
            )
        }
        if (s.mode != TimerMode.NONE && !s.paused && !s.phaseAlerted) {
            val end = TimerMath.phaseEndsAt(s)
            if (end != null && now >= end) handlePhaseEnd(s)
        }
        OpResult.Ok
    }
}
