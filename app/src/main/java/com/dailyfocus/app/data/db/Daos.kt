package com.dailyfocus.app.data.db

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface ClassificationDao {
    @Query("SELECT * FROM classifications ORDER BY sortOrder, name")
    fun observeAll(): Flow<List<ActivityClassification>>

    @Query("SELECT * FROM classifications ORDER BY sortOrder, name")
    suspend fun getAll(): List<ActivityClassification>

    @Query("SELECT * FROM classifications WHERE id = :id")
    suspend fun get(id: String): ActivityClassification?

    @Upsert
    suspend fun upsert(item: ActivityClassification)

    @Upsert
    suspend fun upsertAll(items: List<ActivityClassification>)

    @Query("SELECT COUNT(*) FROM classifications")
    suspend fun count(): Int
}

@Dao
interface TaskDao {
    @Query("SELECT * FROM tasks WHERE date = :date AND deleted = 0 ORDER BY COALESCE(plannedStartMin, 100000), sortOrder, createdAt")
    fun observeByDate(date: String): Flow<List<TaskEntity>>

    @Query("SELECT * FROM tasks WHERE date = :date AND deleted = 0 ORDER BY COALESCE(plannedStartMin, 100000), sortOrder, createdAt")
    suspend fun getByDate(date: String): List<TaskEntity>

    @Query("SELECT * FROM tasks WHERE date BETWEEN :from AND :to AND deleted = 0 ORDER BY date, COALESCE(plannedStartMin, 100000), sortOrder")
    suspend fun getRange(from: String, to: String): List<TaskEntity>

    @Query("SELECT * FROM tasks WHERE date BETWEEN :from AND :to AND deleted = 0 ORDER BY date DESC, COALESCE(plannedStartMin, 100000)")
    fun observeRange(from: String, to: String): Flow<List<TaskEntity>>

    @Query("SELECT * FROM tasks WHERE id = :id")
    suspend fun get(id: String): TaskEntity?

    @Query("SELECT * FROM tasks WHERE id = :id")
    fun observe(id: String): Flow<TaskEntity?>

    @Query("SELECT * FROM tasks WHERE recurrenceRuleId = :ruleId AND date >= :fromDate AND deleted = 0")
    suspend fun getForRuleFrom(ruleId: String, fromDate: String): List<TaskEntity>

    @Query("SELECT * FROM tasks WHERE date = :date AND sourceKey = :sourceKey LIMIT 1")
    suspend fun getBySource(date: String, sourceKey: String): TaskEntity?

    @Query("SELECT * FROM tasks")
    suspend fun getAllIncludingDeleted(): List<TaskEntity>

    @Query("SELECT * FROM tasks WHERE date >= :fromDate AND deleted = 0 AND status IN ('PENDING','PAUSED') AND notify = 1")
    suspend fun getRemindable(fromDate: String): List<TaskEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(task: TaskEntity)

    /** Returns -1 when the (date, sourceKey) pair already exists: duplicate generation is ignored. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(task: TaskEntity): Long

    @Upsert
    suspend fun upsert(task: TaskEntity)

    @Upsert
    suspend fun upsertAll(tasks: List<TaskEntity>)
}

@Dao
interface ChecklistDao {
    @Query("SELECT * FROM task_checklist WHERE taskId = :taskId ORDER BY sortOrder")
    fun observe(taskId: String): Flow<List<TaskChecklistItem>>

    @Query("SELECT * FROM task_checklist WHERE taskId = :taskId ORDER BY sortOrder")
    suspend fun get(taskId: String): List<TaskChecklistItem>

    @Query("SELECT * FROM task_checklist")
    suspend fun getAll(): List<TaskChecklistItem>

    @Upsert
    suspend fun upsert(item: TaskChecklistItem)

    @Upsert
    suspend fun upsertAll(items: List<TaskChecklistItem>)

    @Delete
    suspend fun delete(item: TaskChecklistItem)

    @Query("DELETE FROM task_checklist WHERE taskId = :taskId")
    suspend fun deleteForTask(taskId: String)
}

@Dao
interface StatusHistoryDao {
    @Insert
    suspend fun insert(change: TaskStatusChange)

    @Query("SELECT * FROM task_status_history WHERE taskId = :taskId ORDER BY at")
    fun observe(taskId: String): Flow<List<TaskStatusChange>>

    @Query("SELECT * FROM task_status_history")
    suspend fun getAll(): List<TaskStatusChange>

    @Upsert
    suspend fun upsertAll(items: List<TaskStatusChange>)
}

@Dao
interface RecurrenceDao {
    @Query("SELECT * FROM recurrence_rules ORDER BY name")
    fun observeAll(): Flow<List<RecurrenceRule>>

    @Query("SELECT * FROM recurrence_rules WHERE active = 1")
    suspend fun getActive(): List<RecurrenceRule>

    @Query("SELECT * FROM recurrence_rules")
    suspend fun getAll(): List<RecurrenceRule>

    @Query("SELECT * FROM recurrence_rules WHERE id = :id")
    suspend fun get(id: String): RecurrenceRule?

    @Upsert
    suspend fun upsert(rule: RecurrenceRule)

    @Upsert
    suspend fun upsertAll(rules: List<RecurrenceRule>)
}

@Dao
interface TemplateDao {
    @Query("SELECT * FROM daily_templates WHERE deleted = 0 ORDER BY priority, name")
    fun observeAll(): Flow<List<DailyTemplate>>

    @Query("SELECT * FROM daily_templates WHERE deleted = 0 ORDER BY priority, name")
    suspend fun getActive(): List<DailyTemplate>

    @Query("SELECT * FROM daily_templates")
    suspend fun getAll(): List<DailyTemplate>

    @Query("SELECT * FROM daily_templates WHERE id = :id")
    suspend fun get(id: String): DailyTemplate?

    @Upsert
    suspend fun upsert(t: DailyTemplate)

    @Upsert
    suspend fun upsertAll(t: List<DailyTemplate>)

    @Query("SELECT * FROM template_tasks WHERE templateId = :templateId ORDER BY sortOrder")
    suspend fun getTasks(templateId: String): List<TemplateTask>

    @Query("SELECT * FROM template_tasks WHERE templateId = :templateId ORDER BY sortOrder")
    fun observeTasks(templateId: String): Flow<List<TemplateTask>>

    @Query("SELECT * FROM template_tasks")
    suspend fun getAllTasks(): List<TemplateTask>

    @Upsert
    suspend fun upsertTask(t: TemplateTask)

    @Upsert
    suspend fun upsertTasks(t: List<TemplateTask>)

    @Delete
    suspend fun deleteTask(t: TemplateTask)
}

@Dao
interface DaySessionDao {
    @Query("SELECT * FROM day_sessions WHERE date = :date")
    suspend fun getByDate(date: String): DaySession?

    @Query("SELECT * FROM day_sessions WHERE date = :date")
    fun observeByDate(date: String): Flow<DaySession?>

    @Query("SELECT * FROM day_sessions WHERE state IN ('ACTIVE','PAUSED') ORDER BY date DESC LIMIT 1")
    suspend fun getOpen(): DaySession?

    @Query("SELECT * FROM day_sessions WHERE state IN ('ACTIVE','PAUSED') ORDER BY date DESC LIMIT 1")
    fun observeOpen(): Flow<DaySession?>

    @Query("SELECT * FROM day_sessions WHERE id = :id")
    suspend fun get(id: String): DaySession?

    @Query("SELECT * FROM day_sessions ORDER BY date")
    suspend fun getAll(): List<DaySession>

    @Upsert
    suspend fun upsert(s: DaySession)

    @Upsert
    suspend fun upsertAll(s: List<DaySession>)
}

@Dao
interface ExecutionDao {
    @Upsert
    suspend fun upsert(e: TaskExecution)

    @Upsert
    suspend fun upsertAll(e: List<TaskExecution>)

    @Query("SELECT * FROM task_executions WHERE id = :id")
    suspend fun get(id: String): TaskExecution?

    @Query("SELECT * FROM task_executions WHERE taskId = :taskId ORDER BY startedAt")
    fun observeForTask(taskId: String): Flow<List<TaskExecution>>

    @Query("SELECT * FROM task_executions")
    suspend fun getAll(): List<TaskExecution>

    @Query("SELECT * FROM task_executions WHERE endedAt IS NULL")
    suspend fun getOpen(): List<TaskExecution>
}

@Dao
interface ActiveTimerDao {
    @Query("SELECT * FROM active_timer WHERE id = 1")
    fun observe(): Flow<ActiveTimerState?>

    @Query("SELECT * FROM active_timer WHERE id = 1")
    suspend fun get(): ActiveTimerState?

    @Upsert
    suspend fun upsert(s: ActiveTimerState)
}

@Dao
interface PomodoroDao {
    @Upsert
    suspend fun upsert(p: PomodoroSession)

    @Upsert
    suspend fun upsertAll(p: List<PomodoroSession>)

    @Query("SELECT * FROM pomodoro_sessions WHERE id = :id")
    suspend fun get(id: String): PomodoroSession?

    @Query("SELECT * FROM pomodoro_sessions WHERE startedAt BETWEEN :from AND :to ORDER BY startedAt")
    suspend fun getBetween(from: Long, to: Long): List<PomodoroSession>

    @Query("SELECT * FROM pomodoro_sessions")
    suspend fun getAll(): List<PomodoroSession>

    @Query("SELECT COUNT(*) FROM pomodoro_sessions WHERE executionId = :executionId")
    suspend fun countForExecution(executionId: String): Int
}

@Dao
interface IntervalDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(i: TimeInterval)

    @Upsert
    suspend fun upsert(i: TimeInterval)

    @Upsert
    suspend fun upsertAll(i: List<TimeInterval>)

    @Query("SELECT * FROM time_intervals WHERE endAt IS NULL")
    suspend fun getOpen(): List<TimeInterval>

    @Query("SELECT * FROM time_intervals WHERE daySessionId = :daySessionId ORDER BY startAt")
    suspend fun getForDay(daySessionId: String): List<TimeInterval>

    @Query("SELECT * FROM time_intervals WHERE daySessionId = :daySessionId ORDER BY startAt")
    fun observeForDay(daySessionId: String): Flow<List<TimeInterval>>

    @Query("SELECT * FROM time_intervals WHERE (endAt IS NULL OR endAt > :from) AND startAt < :to ORDER BY startAt")
    suspend fun getOverlapping(from: Long, to: Long): List<TimeInterval>

    @Query("SELECT * FROM time_intervals WHERE date BETWEEN :from AND :to ORDER BY startAt")
    suspend fun getByDateRange(from: String, to: String): List<TimeInterval>

    @Query("SELECT * FROM time_intervals WHERE id = :id")
    suspend fun get(id: String): TimeInterval?

    @Query("SELECT * FROM time_intervals")
    suspend fun getAll(): List<TimeInterval>

    @Query("DELETE FROM time_intervals WHERE id = :id")
    suspend fun delete(id: String)
}

@Dao
interface BreakDao {
    @Upsert
    suspend fun upsert(b: BreakSession)

    @Upsert
    suspend fun upsertAll(b: List<BreakSession>)

    @Query("SELECT * FROM break_sessions WHERE id = :id")
    suspend fun get(id: String): BreakSession?

    @Query("SELECT * FROM break_sessions WHERE daySessionId = :daySessionId ORDER BY startedAt")
    suspend fun getForDay(daySessionId: String): List<BreakSession>

    @Query("SELECT * FROM break_sessions")
    suspend fun getAll(): List<BreakSession>
}

@Dao
interface CorrectionDao {
    @Insert
    suspend fun insert(c: TimeCorrection)

    @Upsert
    suspend fun upsertAll(c: List<TimeCorrection>)

    @Query("SELECT * FROM time_corrections ORDER BY correctedAt DESC")
    fun observeAll(): Flow<List<TimeCorrection>>

    @Query("SELECT * FROM time_corrections")
    suspend fun getAll(): List<TimeCorrection>
}

@Dao
interface WorkoutDao {
    @Query("SELECT * FROM workout_templates WHERE deleted = 0 ORDER BY name")
    fun observeTemplates(): Flow<List<WorkoutTemplate>>

    @Query("SELECT * FROM workout_templates WHERE deleted = 0 ORDER BY name")
    suspend fun getTemplates(): List<WorkoutTemplate>

    @Query("SELECT * FROM workout_templates")
    suspend fun getAllTemplates(): List<WorkoutTemplate>

    @Query("SELECT * FROM workout_templates WHERE id = :id")
    suspend fun getTemplate(id: String): WorkoutTemplate?

    @Upsert
    suspend fun upsertTemplate(t: WorkoutTemplate)

    @Upsert
    suspend fun upsertTemplates(t: List<WorkoutTemplate>)

    @Query("SELECT * FROM workout_exercises WHERE templateId = :templateId ORDER BY sortOrder")
    suspend fun getExercises(templateId: String): List<WorkoutExercise>

    @Query("SELECT * FROM workout_exercises WHERE templateId = :templateId ORDER BY sortOrder")
    fun observeExercises(templateId: String): Flow<List<WorkoutExercise>>

    @Query("SELECT * FROM workout_exercises")
    suspend fun getAllExercises(): List<WorkoutExercise>

    @Upsert
    suspend fun upsertExercise(e: WorkoutExercise)

    @Upsert
    suspend fun upsertExercises(e: List<WorkoutExercise>)

    @Delete
    suspend fun deleteExercise(e: WorkoutExercise)

    @Upsert
    suspend fun upsertSession(s: WorkoutSession)

    @Upsert
    suspend fun upsertSessions(s: List<WorkoutSession>)

    @Query("SELECT * FROM workout_sessions WHERE id = :id")
    suspend fun getSession(id: String): WorkoutSession?

    @Query("SELECT * FROM workout_sessions WHERE id = :id")
    fun observeSession(id: String): Flow<WorkoutSession?>

    @Query("SELECT * FROM workout_sessions ORDER BY startedAt DESC")
    fun observeSessions(): Flow<List<WorkoutSession>>

    @Query("SELECT * FROM workout_sessions")
    suspend fun getAllSessions(): List<WorkoutSession>

    @Query("SELECT * FROM exercise_executions WHERE sessionId = :sessionId ORDER BY sortOrder")
    suspend fun getExecutions(sessionId: String): List<ExerciseExecution>

    @Query("SELECT * FROM exercise_executions WHERE sessionId = :sessionId ORDER BY sortOrder")
    fun observeExecutions(sessionId: String): Flow<List<ExerciseExecution>>

    @Query("SELECT * FROM exercise_executions")
    suspend fun getAllExecutions(): List<ExerciseExecution>

    @Upsert
    suspend fun upsertExecution(e: ExerciseExecution)

    @Upsert
    suspend fun upsertExecutions(e: List<ExerciseExecution>)
}

@Dao
interface StreakDao {
    @Query("SELECT * FROM streaks ORDER BY streakKey")
    fun observeAll(): Flow<List<StreakEntity>>

    @Query("SELECT * FROM streaks")
    suspend fun getAll(): List<StreakEntity>

    @Upsert
    suspend fun upsert(s: StreakEntity)

    @Upsert
    suspend fun upsertAll(s: List<StreakEntity>)

    @Query("SELECT * FROM streak_history WHERE streakKey = :key ORDER BY date")
    suspend fun history(key: String): List<StreakHistory>

    @Query("SELECT * FROM streak_history ORDER BY date")
    fun observeHistory(): Flow<List<StreakHistory>>

    @Query("SELECT * FROM streak_history")
    suspend fun getAllHistory(): List<StreakHistory>

    /** Replaces the record for (streakKey, date): reprocessing a day never double-counts. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putHistory(h: StreakHistory)

    @Upsert
    suspend fun upsertHistory(h: List<StreakHistory>)
}

@Dao
interface NotificationRecordDao {
    @Insert
    suspend fun insert(r: NotificationRecord)

    @Upsert
    suspend fun upsertAll(r: List<NotificationRecord>)

    @Query("SELECT * FROM notification_records ORDER BY at DESC LIMIT 300")
    fun observeRecent(): Flow<List<NotificationRecord>>

    @Query("SELECT * FROM notification_records")
    suspend fun getAll(): List<NotificationRecord>

    @Query("DELETE FROM notification_records")
    suspend fun clear()
}

@Dao
interface SummaryDao {
    @Upsert
    suspend fun upsert(s: DailySummary)

    @Upsert
    suspend fun upsertAll(s: List<DailySummary>)

    @Query("SELECT * FROM daily_summaries WHERE date BETWEEN :from AND :to ORDER BY date")
    suspend fun getRange(from: String, to: String): List<DailySummary>

    @Query("SELECT * FROM daily_summaries ORDER BY date")
    fun observeAll(): Flow<List<DailySummary>>

    @Query("SELECT * FROM daily_summaries")
    suspend fun getAll(): List<DailySummary>
}

@Dao
interface HabitDao {
    @Query("SELECT * FROM habits WHERE archived = 0 ORDER BY sortOrder, name")
    fun observeActive(): Flow<List<Habit>>

    @Query("SELECT * FROM habits")
    suspend fun getAll(): List<Habit>

    @Query("SELECT * FROM habits WHERE id = :id")
    suspend fun get(id: String): Habit?

    @Upsert
    suspend fun upsert(h: Habit)

    @Upsert
    suspend fun upsertAll(h: List<Habit>)

    @Query("SELECT * FROM habit_checks WHERE date BETWEEN :from AND :to")
    fun observeChecks(from: String, to: String): Flow<List<HabitCheck>>

    @Query("SELECT * FROM habit_checks WHERE habitId = :habitId ORDER BY date")
    suspend fun checksFor(habitId: String): List<HabitCheck>

    @Query("SELECT * FROM habit_checks WHERE habitId = :habitId AND date = :date LIMIT 1")
    suspend fun check(habitId: String, date: String): HabitCheck?

    @Query("SELECT * FROM habit_checks")
    suspend fun getAllChecks(): List<HabitCheck>

    @Upsert
    suspend fun upsertCheck(c: HabitCheck)

    @Upsert
    suspend fun upsertChecks(c: List<HabitCheck>)

    @Query("DELETE FROM habit_checks WHERE id = :id")
    suspend fun deleteCheck(id: String)
}
