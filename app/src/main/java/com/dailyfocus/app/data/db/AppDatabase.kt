package com.dailyfocus.app.data.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        ActivityClassification::class, TaskEntity::class, TaskChecklistItem::class, TaskStatusChange::class,
        RecurrenceRule::class, DailyTemplate::class, TemplateTask::class, DaySession::class,
        TaskExecution::class, ActiveTimerState::class, PomodoroSession::class, TimeInterval::class,
        BreakSession::class, TimeCorrection::class, WorkoutTemplate::class, WorkoutExercise::class,
        WorkoutSession::class, ExerciseExecution::class, StreakEntity::class, StreakHistory::class,
        NotificationRecord::class, DailySummary::class, Habit::class, HabitCheck::class,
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
    abstract fun habits(): HabitDao

    companion object {
        const val VERSION = 3
        const val NAME = "daily_focus.db"

        /**
         * Explicit migrations are registered here as the schema evolves
         * (exported schemas live in app/schemas). Destructive fallback is NOT enabled:
         * user data must never be dropped silently.
         */
        /** v1 → v2: habits and habit check-ins. SQL mirrors Room's generated schema exactly. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `habits` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `icon` TEXT NOT NULL, `colorHex` TEXT NOT NULL, " +
                        "`targetPerDay` INTEGER NOT NULL, `weekdayMask` INTEGER NOT NULL, `archived` INTEGER NOT NULL, `sortOrder` INTEGER NOT NULL, " +
                        "`createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `habit_checks` (`id` TEXT NOT NULL, `habitId` TEXT NOT NULL, `date` TEXT NOT NULL, `times` INTEGER NOT NULL, " +
                        "`at` INTEGER NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`habitId`) REFERENCES `habits`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_habit_checks_habitId_date` ON `habit_checks` (`habitId`, `date`)")
            }
        }

        /** v2 → v3: exercise targets (reps / time / distance) and logged progress. */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `workout_exercises` ADD COLUMN `target` TEXT NOT NULL DEFAULT 'REPS'")
                db.execSQL("ALTER TABLE `workout_exercises` ADD COLUMN `distanceKm` REAL")
                db.execSQL("ALTER TABLE `exercise_executions` ADD COLUMN `target` TEXT NOT NULL DEFAULT 'REPS'")
                db.execSQL("ALTER TABLE `exercise_executions` ADD COLUMN `targetSec` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `exercise_executions` ADD COLUMN `targetKm` REAL NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `exercise_executions` ADD COLUMN `repsDone` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `exercise_executions` ADD COLUMN `secDone` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `exercise_executions` ADD COLUMN `kmDone` REAL NOT NULL DEFAULT 0")
                // Workouts already finished before this update count as fully done.
                db.execSQL("UPDATE `exercise_executions` SET `repsDone` = `setsDone` * `reps` WHERE `completed` = 1")
            }
        }

        val MIGRATIONS: Array<Migration> = arrayOf(MIGRATION_1_2, MIGRATION_2_3)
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
