package com.dailyfocus.app.data.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration

@Database(
    entities = [
        ActivityClassification::class, TaskEntity::class, TaskChecklistItem::class, TaskStatusChange::class,
        RecurrenceRule::class, DailyTemplate::class, TemplateTask::class, DaySession::class,
        TaskExecution::class, ActiveTimerState::class, PomodoroSession::class, TimeInterval::class,
        BreakSession::class, TimeCorrection::class, WorkoutTemplate::class, WorkoutExercise::class,
        WorkoutSession::class, ExerciseExecution::class, StreakEntity::class, StreakHistory::class,
        NotificationRecord::class, DailySummary::class,
    ],
    version = AppDatabase.VERSION,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun classifications(): ClassificationDao
    abstract fun tasks(): TaskDao
    abstract fun checklist(): ChecklistDao
    abstract fun statusHistory(): StatusHistoryDao
    abstract fun recurrence(): RecurrenceDao
    abstract fun templates(): TemplateDao
    abstract fun days(): DaySessionDao
    abstract fun executions(): ExecutionDao
    abstract fun activeTimer(): ActiveTimerDao
    abstract fun pomodoros(): PomodoroDao
    abstract fun intervals(): IntervalDao
    abstract fun breaks(): BreakDao
    abstract fun corrections(): CorrectionDao
    abstract fun workouts(): WorkoutDao
    abstract fun streaks(): StreakDao
    abstract fun notificationRecords(): NotificationRecordDao
    abstract fun summaries(): SummaryDao

    companion object {
        const val VERSION = 1
        const val NAME = "daily_focus.db"

        /**
         * Explicit migrations are registered here as the schema evolves
         * (exported schemas live in app/schemas). Destructive fallback is NOT enabled:
         * user data must never be dropped silently.
         */
        val MIGRATIONS: Array<Migration> = emptyArray()
    }
}

object DefaultClassifications {
    fun all(now: Long): List<ActivityClassification> = listOf(
        ActivityClassification(SystemClassIds.PRODUCTIVE, "Productive", "#639C80", "work", ClassCategory.PRODUCTIVE, TimerType.POMODORO, countsForStreak = true, isSystem = false, sortOrder = 0, createdAt = now, updatedAt = now),
        ActivityClassification(SystemClassIds.BREAK, "Break", "#D7B363", "coffee", ClassCategory.BREAK, TimerType.COUNTDOWN, sortOrder = 1, isSystem = true, createdAt = now, updatedAt = now),
        ActivityClassification(SystemClassIds.GYM, "Gym", "#789CC9", "gym", ClassCategory.GYM, TimerType.WORKOUT, countsForStreak = true, sortOrder = 2, createdAt = now, updatedAt = now),
        ActivityClassification(SystemClassIds.ENTERTAINMENT, "Entertainment", "#AE93C6", "movie", ClassCategory.ENTERTAINMENT, TimerType.COUNTDOWN, sortOrder = 3, createdAt = now, updatedAt = now),
        ActivityClassification(SystemClassIds.PERSONAL, "Personal", "#91A6A0", "person", ClassCategory.PERSONAL, TimerType.STOPWATCH, sortOrder = 4, createdAt = now, updatedAt = now),
        ActivityClassification(SystemClassIds.ROUTINE, "Daily Routine", "#C4A25E", "routine", ClassCategory.ROUTINE, TimerType.COUNTDOWN, sortOrder = 5, createdAt = now, updatedAt = now),
        ActivityClassification(SystemClassIds.IDLE, "Idle", "#D18A80", "idle", ClassCategory.IDLE, TimerType.STOPWATCH, isSystem = true, sortOrder = 6, createdAt = now, updatedAt = now),
        ActivityClassification(SystemClassIds.EXCLUDED, "Paused day", "#B8C2BD", "pause", ClassCategory.OTHER, TimerType.STOPWATCH, enabled = false, isSystem = true, sortOrder = 99, createdAt = now, updatedAt = now),
    )
}
