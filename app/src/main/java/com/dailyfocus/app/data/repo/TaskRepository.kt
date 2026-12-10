package com.dailyfocus.app.data.repo

import androidx.room.withTransaction
import com.dailyfocus.app.core.TimeSource
import com.dailyfocus.app.data.db.*
import com.dailyfocus.app.data.settings.SettingsStore
import com.dailyfocus.app.domain.Block
import com.dailyfocus.app.domain.FlexItem
import com.dailyfocus.app.domain.Placement
import com.dailyfocus.app.domain.Recurrence
import com.dailyfocus.app.domain.ScheduleIssue
import com.dailyfocus.app.domain.Scheduler
import kotlinx.coroutines.flow.Flow
import java.time.LocalDate

/** Called after any change that may affect scheduled reminders. */
fun interface ReminderSync { suspend fun sync() }

enum class RecurringEditScope { ONLY_THIS, THIS_AND_FUTURE, TEMPLATE }

/** Snapshot used for schedule undo. */
data class ScheduleSnapshot(val id: String, val start: Int?, val end: Int?, val order: Int, val duration: Int, val date: String)

class TaskRepository(
    private val db: AppDatabase,
    private val settings: SettingsStore,
    private val time: TimeSource,
    private val reminders: ReminderSync,
) {
    private fun now() = time.now()

    // ------------------------------------------------------------ reads

    fun observeDate(date: String): Flow<List<TaskEntity>> = db.tasks().observeByDate(date)
    fun observeTask(id: String): Flow<TaskEntity?> = db.tasks().observe(id)
    fun observeRange(from: String, to: String) = db.tasks().observeRange(from, to)
    fun observeChecklist(taskId: String) = db.checklist().observe(taskId)
    fun observeStatusHistory(taskId: String) = db.statusHistory().observe(taskId)
    fun observeExecutions(taskId: String) = db.executions().observeForTask(taskId)
    fun observeClassifications() = db.classifications().observeAll()
    fun observeRules() = db.recurrence().observeAll()
    fun observeTemplates() = db.templates().observeAll()
    fun observeTemplateTasks(id: String) = db.templates().observeTasks(id)
    fun observeWorkoutTemplates() = db.workouts().observeTemplates()
    fun observeExercises(templateId: String) = db.workouts().observeExercises(templateId)
    suspend fun task(id: String) = db.tasks().get(id)
    suspend fun tasksFor(date: String) = db.tasks().getByDate(date)
    suspend fun checklist(taskId: String) = db.checklist().get(taskId)
    suspend fun rule(id: String) = db.recurrence().get(id)
    suspend fun template(id: String) = db.templates().get(id)
    suspend fun templateTasks(id: String) = db.templates().getTasks(id)
    suspend fun workoutTemplate(id: String) = db.workouts().getTemplate(id)
    suspend fun exercises(id: String) = db.workouts().getExercises(id)

    /** Creates recurring occurrences for a date being viewed (idempotent). Past dates are left untouched. */
    suspend fun ensureRecurring(date: LocalDate) {
        val cfg = settings.current()
        if (!cfg.features.recurringTasks || date.isBefore(time.today())) return
        var added = false
        db.withTransaction {
            var order = db.tasks().getByDate(date.toString()).maxOfOrNull { it.sortOrder } ?: 0
            for (rule in db.recurrence().getActive()) {
                if (!Recurrence.occursOn(rule, date)) continue
                val start = if (rule.scheduleType == ScheduleType.FIXED) rule.startMin else null
                val r = db.tasks().insertIgnore(
                    TaskEntity(
                        name = rule.name, description = rule.description, date = date.toString(), classificationId = rule.classificationId,
                        scheduleType = rule.scheduleType, plannedStartMin = start, plannedEndMin = start?.plus(rule.durationMin),
                        durationMin = rule.durationMin, timerType = rule.timerType, recurrenceRuleId = rule.id, sourceKey = Recurrence.sourceKey(rule),
                        notify = rule.notify, reminderLeadMin = rule.reminderLeadMin, sortOrder = ++order, colorHex = rule.colorHex, icon = rule.icon,
                        countsForStreak = rule.countsForStreak, workoutTemplateId = rule.workoutTemplateId, createdAt = now(), updatedAt = now(),
                    ),
                )
                if (r != -1L) added = true
            }
        }
        if (added) reminders.sync()
    }

    // ------------------------------------------------------------ validation

    suspend fun validate(candidate: TaskEntity): List<ScheduleIssue> {
        val cfg = settings.current()
        val others = db.tasks().getByDate(candidate.date).filter { it.id != candidate.id }
        val day = db.days().getByDate(candidate.date)
        val issues = Scheduler.validate(
            others + candidate, day?.plannedStartMin ?: cfg.schedule.dayStartMin, day?.plannedEndMin ?: cfg.schedule.dayEndMin,
            cfg.timer.focusMin, cfg.timer.shortBreakMin, cfg.timer.longBreakMin, cfg.timer.longBreakEvery,
        )
        return issues.filter { candidate.id in it.taskIds }
    }

    suspend fun validateDay(date: String): List<ScheduleIssue> {
        val cfg = settings.current()
        val day = db.days().getByDate(date)
        return Scheduler.validate(
            db.tasks().getByDate(date), day?.plannedStartMin ?: cfg.schedule.dayStartMin, day?.plannedEndMin ?: cfg.schedule.dayEndMin,
            cfg.timer.focusMin, cfg.timer.shortBreakMin, cfg.timer.longBreakMin, cfg.timer.longBreakEvery,
        )
    }

    // ------------------------------------------------------------ task CRUD

    suspend fun saveTask(task: TaskEntity, checklist: List<TaskChecklistItem>? = null): TaskEntity {
        val existing = db.tasks().get(task.id)
        val normalized = task.copy(
            plannedEndMin = task.plannedStartMin?.let { s -> task.plannedEndMin?.takeIf { it > s } ?: (s + task.durationMin) },
            durationMin = task.plannedStartMin?.let { s -> task.plannedEndMin?.takeIf { it > s }?.let { it - s } } ?: task.durationMin,
            createdAt = existing?.createdAt ?: now(), updatedAt = now(),
        )
        db.withTransaction {
            val order = if (existing == null) (db.tasks().getByDate(task.date).maxOfOrNull { it.sortOrder } ?: 0) + 1 else normalized.sortOrder
            db.tasks().upsert(normalized.copy(sortOrder = order))
            if (existing == null) db.statusHistory().insert(TaskStatusChange(taskId = task.id, fromStatus = null, toStatus = normalized.status, at = now(), note = "Created"))
            if (checklist != null) {
                db.checklist().deleteForTask(task.id)
                db.checklist().upsertAll(checklist.mapIndexed { i, c -> c.copy(taskId = task.id, sortOrder = i) })
            }
            if (existing == null && normalized.scheduleType == ScheduleType.FLEXIBLE && normalized.plannedStartMin == null) {
                val cfg = settings.current()
                if (cfg.schedule.autoSchedule) autoPlace(normalized.date, normalized.id)
            }
        }
        reminders.sync()
        return db.tasks().get(task.id) ?: normalized
    }

    private suspend fun autoPlace(date: String, id: String) {
        val cfg = settings.current()
        val tasks = db.tasks().getByDate(date).filter { it.status !in Scheduler.terminal }
        val t = tasks.firstOrNull { it.id == id } ?: return
        val busy = tasks.filter { it.id != id }.mapNotNull { Scheduler.blockOf(it) }
        val day = db.days().getByDate(date)
        val dayStart = day?.plannedStartMin ?: cfg.schedule.dayStartMin
        val dayEnd = day?.plannedEndMin ?: cfg.schedule.dayEndMin
        val earliest = if (date == time.today().toString()) maxOf(dayStart, com.dailyfocus.app.core.TimeUtil.minuteOfDay(now(), time.zone())) else dayStart
        val slot = Scheduler.firstFreeSlot(earliest, dayEnd, busy, t.durationMin) ?: return
        db.tasks().upsert(t.copy(plannedStartMin = slot, plannedEndMin = slot + t.durationMin, updatedAt = now()))
    }

    suspend fun setChecklistItem(item: TaskChecklistItem) = db.checklist().upsert(item)
    suspend fun deleteChecklistItem(item: TaskChecklistItem) = db.checklist().delete(item)

    /** Soft delete keeps executions and intervals that reference the task. */
    suspend fun deleteTask(id: String) {
        val t = db.tasks().get(id) ?: return
        db.tasks().upsert(t.copy(deleted = true, updatedAt = now()))
        reminders.sync()
    }

    suspend fun restoreTask(id: String) {
        val t = db.tasks().get(id) ?: return
        db.tasks().upsert(t.copy(deleted = false, updatedAt = now()))
        reminders.sync()
    }

    suspend fun duplicate(id: String, toDate: String? = null): TaskEntity? {
        val t = db.tasks().get(id) ?: return null
        val copy = t.copy(
            id = newId(), name = t.name + (if (toDate == null) " (copy)" else ""), date = toDate ?: t.date, sourceKey = null,
            recurrenceRuleId = null, status = TaskStatus.PENDING, actualStartAt = null, actualEndAt = null, focusMs = 0,
            plannedStartMin = if (t.scheduleType == ScheduleType.FIXED) t.plannedStartMin else null,
            plannedEndMin = if (t.scheduleType == ScheduleType.FIXED) t.plannedEndMin else null,
            carriedFromId = null, createdAt = now(), updatedAt = now(),
        )
        val items = db.checklist().get(id).map { it.copy(id = newId(), taskId = copy.id, done = false) }
        return saveTask(copy, items)
    }

    /** Moves an unfinished task to another day; the original becomes RESCHEDULED so history is kept. */
    suspend fun rescheduleToDate(id: String, date: String, startMin: Int? = null): TaskEntity? {
        val t = db.tasks().get(id) ?: return null
        if (t.status in setOf(TaskStatus.COMPLETED, TaskStatus.IN_PROGRESS, TaskStatus.ON_BREAK)) return null
        val moved = t.copy(
            id = newId(), date = date, status = TaskStatus.PENDING, sourceKey = null, plannedStartMin = startMin,
            plannedEndMin = startMin?.plus(t.durationMin), carriedFromId = t.id, focusMs = 0, actualStartAt = null, actualEndAt = null,
            createdAt = now(), updatedAt = now(),
        )
        db.withTransaction {
            db.tasks().upsert(t.copy(status = TaskStatus.RESCHEDULED, updatedAt = now()))
            db.statusHistory().insert(TaskStatusChange(taskId = t.id, fromStatus = t.status, toStatus = TaskStatus.RESCHEDULED, at = now(), note = "Moved to $date"))
            db.tasks().insert(moved)
            db.checklist().get(t.id).forEach { db.checklist().upsert(it.copy(id = newId(), taskId = moved.id)) }
        }
        reminders.sync()
        return moved
    }

    // ------------------------------------------------------------ schedule editing

    fun snapshot(tasks: List<TaskEntity>) = tasks.map { ScheduleSnapshot(it.id, it.plannedStartMin, it.plannedEndMin, it.sortOrder, it.durationMin, it.date) }

    suspend fun restore(snapshot: List<ScheduleSnapshot>) {
        db.withTransaction {
            for (s in snapshot) {
                val t = db.tasks().get(s.id) ?: continue
                if (t.status in Scheduler.terminal || t.status == TaskStatus.IN_PROGRESS) continue
                db.tasks().upsert(t.copy(plannedStartMin = s.start, plannedEndMin = s.end, sortOrder = s.order, durationMin = s.duration, updatedAt = now()))
            }
        }
        reminders.sync()
    }

    /** Conflicts a fixed task would have at [startMin]..[startMin]+duration with other open tasks. */
    suspend fun conflictsAt(id: String, date: String, startMin: Int, durationMin: Int): List<TaskEntity> {
        val probe = Block(id, startMin, startMin + durationMin)
        return db.tasks().getByDate(date).filter { it.id != id && it.status !in Scheduler.terminal }
            .filter { o -> Scheduler.blockOf(o)?.overlaps(probe) == true }
    }

    /** Moves/resizes one task. Completed and active tasks are never moved. Caller confirms fixed moves first. */
    suspend fun setTime(id: String, startMin: Int?, durationMin: Int): Boolean {
        val t = db.tasks().get(id) ?: return false
        if (t.status in Scheduler.terminal || t.status == TaskStatus.IN_PROGRESS || t.status == TaskStatus.ON_BREAK) return false
        val dur = durationMin.coerceIn(1, 24 * 60)
        db.tasks().upsert(t.copy(plannedStartMin = startMin, plannedEndMin = startMin?.plus(dur), durationMin = dur, updatedAt = now()))
        reminders.sync()
        return true
    }

    suspend fun setLocked(id: String, locked: Boolean) {
        val t = db.tasks().get(id) ?: return
        db.tasks().upsert(t.copy(locked = locked, updatedAt = now()))
    }

    /**
     * Applies a new order to the pending flexible tasks of [date] and recalculates their times.
     * Fixed, locked, active and finished tasks are left exactly where they are.
     */
    suspend fun reorderFlexible(date: String, orderedIds: List<String>): Placement? {
        val cfg = settings.current()
        var placement: Placement? = null
        db.withTransaction {
            val tasks = db.tasks().getByDate(date)
            val byId = tasks.associateBy { it.id }
            orderedIds.forEachIndexed { i, id -> byId[id]?.let { db.tasks().upsert(it.copy(sortOrder = i, updatedAt = now())) } }
            placement = reflowTx(date, cfg.schedule.transitionBreakMin, cfg.schedule.slotMinutes)
        }
        reminders.sync()
        return placement
    }

    /** Recomputes flexible placement from now (today) or day start. */
    suspend fun reflow(date: String): Placement? {
        val cfg = settings.current()
        var p: Placement? = null
        db.withTransaction { p = reflowTx(date, cfg.schedule.transitionBreakMin, cfg.schedule.slotMinutes) }
        reminders.sync()
        return p
    }

    private suspend fun reflowTx(date: String, gap: Int, slot: Int): Placement {
        val cfg = settings.current()
        val tasks = db.tasks().getByDate(date)
        val open = tasks.filter { it.status !in Scheduler.terminal }
        val movable = open.filter { it.scheduleType == ScheduleType.FLEXIBLE && !it.locked && (it.status == TaskStatus.PENDING || it.status == TaskStatus.PAUSED) }
            .sortedBy { it.sortOrder }
        val fixed = open.filter { it !in movable }.mapNotNull { Scheduler.blockOf(it) }
        val day = db.days().getByDate(date)
        val dayStart = day?.plannedStartMin ?: cfg.schedule.dayStartMin
        val dayEnd = day?.plannedEndMin ?: cfg.schedule.dayEndMin
        val earliest = if (date == time.today().toString()) maxOf(dayStart, com.dailyfocus.app.core.TimeUtil.minuteOfDay(now(), time.zone())) else dayStart
        val p = Scheduler.placeFlexible(dayStart, dayEnd, earliest, fixed, movable.map { FlexItem(it.id, it.durationMin) }, gap, slot)
        for (t in movable) {
            val b = p.placed[t.id]
            db.tasks().upsert(t.copy(plannedStartMin = b?.start, plannedEndMin = b?.end, updatedAt = now()))
        }
        return p
    }

    suspend fun applyPlacement(p: Placement) {
        db.withTransaction {
            for ((id, b) in p.placed) {
                val t = db.tasks().get(id) ?: continue
                if (t.scheduleType == ScheduleType.FIXED || t.status in Scheduler.terminal || t.status == TaskStatus.IN_PROGRESS) continue
                db.tasks().upsert(t.copy(plannedStartMin = b.start, plannedEndMin = b.end, updatedAt = now()))
            }
        }
        reminders.sync()
    }

    /** Splits a task into two parts of [firstMin] and the remainder. */
    suspend fun split(id: String, firstMin: Int): TaskEntity? {
        val t = db.tasks().get(id) ?: return null
        if (firstMin <= 0 || firstMin >= t.durationMin || t.status in Scheduler.terminal) return null
        val rest = t.copy(
            id = newId(), name = "${t.name} (part 2)", durationMin = t.durationMin - firstMin, plannedStartMin = null, plannedEndMin = null,
            sourceKey = null, status = TaskStatus.PENDING, focusMs = 0, actualStartAt = null, actualEndAt = null, sortOrder = t.sortOrder + 1,
            createdAt = now(), updatedAt = now(), scheduleType = ScheduleType.FLEXIBLE,
        )
        db.withTransaction {
            db.tasks().upsert(t.copy(durationMin = firstMin, plannedEndMin = t.plannedStartMin?.plus(firstMin), updatedAt = now()))
            db.tasks().insert(rest)
        }
        reminders.sync()
        return rest
    }

    // ------------------------------------------------------------ recurrence

    suspend fun createRecurring(rule: RecurrenceRule) {
        db.recurrence().upsert(rule.copy(createdAt = now(), updatedAt = now()))
        ensureRecurring(LocalDate.parse(rule.startDate).let { if (it.isBefore(time.today())) time.today() else it })
        reminders.sync()
    }

    /** Edits a recurring task according to [scope]. Completed occurrences are never changed. */
    suspend fun editRecurring(occurrence: TaskEntity, scope: RecurringEditScope) {
        val rule = occurrence.recurrenceRuleId?.let { db.recurrence().get(it) }
        if (rule == null || scope == RecurringEditScope.ONLY_THIS) { saveTask(occurrence); return }
        val fromDate = if (scope == RecurringEditScope.TEMPLATE) time.today().toString() else occurrence.date
        val updatedFields: (RecurrenceRule) -> RecurrenceRule = { r ->
            r.copy(
                name = occurrence.name, description = occurrence.description, classificationId = occurrence.classificationId,
                scheduleType = occurrence.scheduleType, startMin = if (occurrence.scheduleType == ScheduleType.FIXED) occurrence.plannedStartMin else null,
                durationMin = occurrence.durationMin, timerType = occurrence.timerType, notify = occurrence.notify,
                reminderLeadMin = occurrence.reminderLeadMin, colorHex = occurrence.colorHex, icon = occurrence.icon,
                countsForStreak = occurrence.countsForStreak, workoutTemplateId = occurrence.workoutTemplateId, updatedAt = now(),
            )
        }
        db.withTransaction {
            val target: RecurrenceRule = if (scope == RecurringEditScope.THIS_AND_FUTURE && occurrence.date > rule.startDate) {
                db.recurrence().upsert(rule.copy(endDate = LocalDate.parse(occurrence.date).minusDays(1).toString(), updatedAt = now()))
                updatedFields(rule).copy(id = newId(), startDate = occurrence.date, createdAt = now()).also { db.recurrence().upsert(it) }
            } else updatedFields(rule).also { db.recurrence().upsert(it) }
            for (t in db.tasks().getForRuleFrom(rule.id, fromDate)) {
                if (t.status != TaskStatus.PENDING || t.focusMs > 0) continue
                val start = if (target.scheduleType == ScheduleType.FIXED) target.startMin else t.plannedStartMin.takeIf { t.id == occurrence.id && occurrence.scheduleType == ScheduleType.FLEXIBLE }
                db.tasks().upsert(
                    t.copy(
                        name = target.name, description = target.description, classificationId = target.classificationId, scheduleType = target.scheduleType,
                        plannedStartMin = start, plannedEndMin = start?.plus(target.durationMin), durationMin = target.durationMin, timerType = target.timerType,
                        notify = target.notify, reminderLeadMin = target.reminderLeadMin, colorHex = target.colorHex, icon = target.icon,
                        countsForStreak = target.countsForStreak, workoutTemplateId = target.workoutTemplateId,
                        recurrenceRuleId = target.id, sourceKey = Recurrence.sourceKey(target), updatedAt = now(),
                    ),
                )
            }
        }
        reminders.sync()
    }

    /** Stops a recurring series. Pending future occurrences are removed; history stays. */
    suspend fun deleteRecurring(ruleId: String, fromDate: String = time.today().toString()) {
        val rule = db.recurrence().get(ruleId) ?: return
        db.withTransaction {
            db.recurrence().upsert(rule.copy(active = false, endDate = LocalDate.parse(fromDate).minusDays(1).toString(), updatedAt = now()))
            db.tasks().getForRuleFrom(ruleId, fromDate).filter { it.status == TaskStatus.PENDING && it.focusMs == 0L }
                .forEach { db.tasks().upsert(it.copy(deleted = true, updatedAt = now())) }
        }
        reminders.sync()
    }

    // ------------------------------------------------------------ classifications

    suspend fun saveClassification(c: ActivityClassification) {
        val existing = db.classifications().get(c.id)
        val safe = if (existing?.isSystem == true) c.copy(category = existing.category, isSystem = true, enabled = if (existing.id == SystemClassIds.IDLE) true else c.enabled) else c
        db.classifications().upsert(safe.copy(createdAt = existing?.createdAt ?: now(), updatedAt = now()))
    }

    // ------------------------------------------------------------ day templates

    suspend fun saveTemplate(t: DailyTemplate, tasks: List<TemplateTask>? = null) {
        db.withTransaction {
            val existing = db.templates().get(t.id)
            db.templates().upsert(t.copy(createdAt = existing?.createdAt ?: now(), updatedAt = now()))
            if (tasks != null) {
                db.templates().getTasks(t.id).filter { old -> tasks.none { it.id == old.id } }.forEach { db.templates().deleteTask(it) }
                db.templates().upsertTasks(tasks.mapIndexed { i, x -> x.copy(templateId = t.id, sortOrder = i) })
            }
        }
    }

    suspend fun duplicateTemplate(id: String) {
        val t = db.templates().get(id) ?: return
        val copy = t.copy(id = newId(), name = "${t.name} (copy)", weekdayMask = 0)
        saveTemplate(copy, db.templates().getTasks(id).map { it.copy(id = newId(), templateId = copy.id) })
    }

    suspend fun deleteTemplate(id: String) {
        val t = db.templates().get(id) ?: return
        db.templates().upsert(t.copy(deleted = true, weekdayMask = 0, updatedAt = now()))
    }

    /** Saves the tasks of [date] as a reusable template. */
    suspend fun saveDayAsTemplate(date: String, name: String, weekdayMask: Int): DailyTemplate {
        val cfg = settings.current()
        val day = db.days().getByDate(date)
        val tpl = DailyTemplate(name = name, weekdayMask = weekdayMask, dayStartMin = day?.plannedStartMin ?: cfg.schedule.dayStartMin, dayEndMin = day?.plannedEndMin ?: cfg.schedule.dayEndMin)
        val tasks = db.tasks().getByDate(date).filter { it.status != TaskStatus.RESCHEDULED }.mapIndexed { i, t ->
            TemplateTask(
                templateId = tpl.id, name = t.name, classificationId = t.classificationId, scheduleType = t.scheduleType,
                startMin = if (t.scheduleType == ScheduleType.FIXED) t.plannedStartMin else null, durationMin = t.durationMin,
                timerType = t.timerType, sortOrder = i, breakType = t.breakType, workoutTemplateId = t.workoutTemplateId,
                notify = t.notify, countsForStreak = t.countsForStreak, colorHex = t.colorHex,
            )
        }
        saveTemplate(tpl, tasks)
        return tpl
    }

    // ------------------------------------------------------------ gym templates

    suspend fun saveWorkoutTemplate(t: WorkoutTemplate, exercises: List<WorkoutExercise>? = null) {
        db.withTransaction {
            val existing = db.workouts().getTemplate(t.id)
            db.workouts().upsertTemplate(t.copy(createdAt = existing?.createdAt ?: now(), updatedAt = now()))
            if (exercises != null) {
                db.workouts().getExercises(t.id).filter { old -> exercises.none { it.id == old.id } }.forEach { db.workouts().deleteExercise(it) }
                db.workouts().upsertExercises(exercises.mapIndexed { i, e -> e.copy(templateId = t.id, sortOrder = i) })
            }
        }
    }

    suspend fun duplicateWorkoutTemplate(id: String) {
        val t = db.workouts().getTemplate(id) ?: return
        val copy = t.copy(id = newId(), name = "${t.name} (copy)", weekdayMask = 0)
        saveWorkoutTemplate(copy, db.workouts().getExercises(id).map { it.copy(id = newId(), templateId = copy.id) })
    }

    suspend fun deleteWorkoutTemplate(id: String) {
        val t = db.workouts().getTemplate(id) ?: return
        db.workouts().upsertTemplate(t.copy(deleted = true, updatedAt = now()))
    }
}
