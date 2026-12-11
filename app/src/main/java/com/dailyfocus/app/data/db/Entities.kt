package com.dailyfocus.app.data.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable
import java.util.UUID

fun newId(): String = UUID.randomUUID().toString()

// ---------------------------------------------------------------- enums

/** Reporting bucket. A classification's id is stable; its name and color may change freely. */
@Serializable
enum class ClassCategory { PRODUCTIVE, BREAK, GYM, ENTERTAINMENT, PERSONAL, ROUTINE, IDLE, OTHER }

@Serializable
enum class TimerType { POMODORO, COUNTDOWN, STOPWATCH, WORKOUT, BREAK }

@Serializable
enum class ScheduleType { FIXED, FLEXIBLE }

@Serializable
enum class TaskStatus { PENDING, IN_PROGRESS, PAUSED, ON_BREAK, COMPLETED, SKIPPED, MISSED, RESCHEDULED }

/** What a time interval represents. Exactly one interval is open at a time during an active day. */
@Serializable
enum class IntervalKind { FOCUS, TASK_BREAK, BREAK, IDLE, WORKOUT, WORKOUT_REST, EXCLUDED, MANUAL }

@Serializable
enum class DayState { NOT_STARTED, ACTIVE, PAUSED, ENDED }

@Serializable
enum class BreakType(val label: String) {
    SHORT_POMODORO("Short break"), LONG_POMODORO("Long break"), MEAL("Meal break"),
    BREAKFAST("Breakfast"), LUNCH("Lunch"), DINNER("Dinner"), RECOVERY("Recovery break"),
    TRANSITION("Transition break"), GYM_REST("Gym rest"), CUSTOM("Break")
}

@Serializable
enum class RecurrenceType { DAILY, WEEKDAYS, WEEKENDS, SELECTED_DAYS, WEEKLY, MONTHLY, EVERY_N_DAYS }

@Serializable
enum class TimerMode { NONE, TASK, BREAK, WORKOUT }

@Serializable
enum class Phase { FOCUS, SHORT_BREAK, LONG_BREAK, RUNNING, BREAK, WORKOUT, WORKOUT_REST }

@Serializable
/** What an exercise is measured by: reps per set, time per set, or a total distance. */
enum class ExerciseTarget { REPS, TIME, DISTANCE }

enum class StreakType { DAILY_COMPLETION, PRODUCTIVE_TIME, POMODORO, GYM, TASK }

// ---------------------------------------------------------------- classification

@Serializable
@Entity(tableName = "classifications")
data class ActivityClassification(
    @PrimaryKey val id: String,
    val name: String,
    val colorHex: String,
    val icon: String = "circle",
    val category: ClassCategory,
    val defaultTimer: TimerType = TimerType.COUNTDOWN,
    val enabled: Boolean = true,
    val countsForStreak: Boolean = false,
    val isSystem: Boolean = false,
    val sortOrder: Int = 0,
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
)

object SystemClassIds {
    const val PRODUCTIVE = "cls_productive"
    const val BREAK = "cls_break"
    const val GYM = "cls_gym"
    const val ENTERTAINMENT = "cls_entertainment"
    const val PERSONAL = "cls_personal"
    const val ROUTINE = "cls_routine"
    const val IDLE = "cls_idle"
    const val EXCLUDED = "cls_excluded"
}

// ---------------------------------------------------------------- tasks

@Serializable
@Entity(
    tableName = "tasks",
    indices = [
        Index(value = ["date", "sourceKey"], unique = true),
        Index("date"), Index("status"), Index("recurrenceRuleId"),
    ],
)
data class TaskEntity(
    @PrimaryKey val id: String = newId(),
    val name: String,
    val description: String = "",
    /** ISO date yyyy-MM-dd. */
    val date: String,
    val classificationId: String,
    val scheduleType: ScheduleType = ScheduleType.FLEXIBLE,
    /** Minutes after midnight of [date]; may exceed 1440 for tasks that cross midnight. */
    val plannedStartMin: Int? = null,
    val plannedEndMin: Int? = null,
    val durationMin: Int = 30,
    val timerType: TimerType = TimerType.POMODORO,
    val recurrenceRuleId: String? = null,
    val templateId: String? = null,
    /** Generation key ("rule:<id>" / "tpl:<templateTaskId>"); unique per date to prevent duplicates. */
    val sourceKey: String? = null,
    val notify: Boolean = true,
    val reminderLeadMin: Int? = null,
    val sortOrder: Int = 0,
    val colorHex: String? = null,
    val icon: String? = null,
    val locked: Boolean = false,
    val countsForStreak: Boolean = true,
    val status: TaskStatus = TaskStatus.PENDING,
    val actualStartAt: Long? = null,
    val actualEndAt: Long? = null,
    val focusMs: Long = 0,
    val carriedFromId: String? = null,
    val notes: String = "",
    val workoutTemplateId: String? = null,
    val breakType: BreakType? = null,
    val autoResumeAfterBreak: Boolean = false,
    val deleted: Boolean = false,
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
)

@Serializable
@Entity(
    tableName = "task_checklist",
    foreignKeys = [ForeignKey(entity = TaskEntity::class, parentColumns = ["id"], childColumns = ["taskId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("taskId")],
)
data class TaskChecklistItem(
    @PrimaryKey val id: String = newId(),
    val taskId: String,
    val text: String,
    val done: Boolean = false,
    val sortOrder: Int = 0,
)

@Serializable
@Entity(
    tableName = "task_status_history",
    foreignKeys = [ForeignKey(entity = TaskEntity::class, parentColumns = ["id"], childColumns = ["taskId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("taskId")],
)
data class TaskStatusChange(
    @PrimaryKey val id: String = newId(),
    val taskId: String,
    val fromStatus: TaskStatus?,
    val toStatus: TaskStatus,
    val at: Long,
    val note: String = "",
)

@Serializable
@Entity(tableName = "recurrence_rules")
data class RecurrenceRule(
    @PrimaryKey val id: String = newId(),
    val type: RecurrenceType,
    /** Bit 0 = Monday … bit 6 = Sunday. */
    val daysOfWeekMask: Int = 0,
    val intervalDays: Int = 1,
    val dayOfMonth: Int? = null,
    val startDate: String,
    val endDate: String? = null,
    val name: String,
    val description: String = "",
    val classificationId: String,
    val scheduleType: ScheduleType = ScheduleType.FLEXIBLE,
    val startMin: Int? = null,
    val durationMin: Int = 30,
    val timerType: TimerType = TimerType.POMODORO,
    val notify: Boolean = true,
    val reminderLeadMin: Int? = null,
    val colorHex: String? = null,
    val icon: String? = null,
    val countsForStreak: Boolean = true,
    val workoutTemplateId: String? = null,
    val active: Boolean = true,
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
)

// ---------------------------------------------------------------- templates

@Serializable
@Entity(tableName = "daily_templates")
data class DailyTemplate(
    @PrimaryKey val id: String = newId(),
    val name: String,
    val colorHex: String = "#568B75",
    val icon: String = "calendar",
    val weekdayMask: Int = 0,
    val dayStartMin: Int = 7 * 60,
    val dayEndMin: Int = 22 * 60,
    /** Lower value wins when several templates are assigned to the same weekday. */
    val priority: Int = 0,
    val deleted: Boolean = false,
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
)

@Serializable
@Entity(
    tableName = "template_tasks",
    foreignKeys = [ForeignKey(entity = DailyTemplate::class, parentColumns = ["id"], childColumns = ["templateId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("templateId")],
)
data class TemplateTask(
    @PrimaryKey val id: String = newId(),
    val templateId: String,
    val name: String,
    val classificationId: String,
    val scheduleType: ScheduleType = ScheduleType.FLEXIBLE,
    val startMin: Int? = null,
    val durationMin: Int = 30,
    val timerType: TimerType = TimerType.POMODORO,
    val sortOrder: Int = 0,
    val breakType: BreakType? = null,
    val workoutTemplateId: String? = null,
    val notify: Boolean = true,
    val countsForStreak: Boolean = true,
    val colorHex: String? = null,
)

// ---------------------------------------------------------------- day execution

@Serializable
@Entity(tableName = "day_sessions", indices = [Index(value = ["date"], unique = true)])
data class DaySession(
    @PrimaryKey val id: String = newId(),
    val date: String,
    val state: DayState = DayState.NOT_STARTED,
    val plannedStartMin: Int,
    val plannedEndMin: Int,
    val actualStartAt: Long? = null,
    val actualEndAt: Long? = null,
    val templateId: String? = null,
    val pausedAt: Long? = null,
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
)

@Serializable
@Entity(
    tableName = "task_executions",
    foreignKeys = [ForeignKey(entity = TaskEntity::class, parentColumns = ["id"], childColumns = ["taskId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("taskId"), Index("daySessionId")],
)
data class TaskExecution(
    @PrimaryKey val id: String = newId(),
    val taskId: String,
    val daySessionId: String?,
    val startedAt: Long,
    val endedAt: Long? = null,
    val endReason: String? = null,
    val focusMs: Long = 0,
    val breakMs: Long = 0,
    val idleMs: Long = 0,
    val overtimeMs: Long = 0,
)

/** Singleton row (id = 1) holding the one active timer. Persisted on every change. */
@Serializable
@Entity(tableName = "active_timer")
data class ActiveTimerState(
    @PrimaryKey val id: Int = 1,
    /** Incremented on every change; notification actions carry it to reject stale taps. */
    val version: Long = 0,
    val mode: TimerMode = TimerMode.NONE,
    val taskId: String? = null,
    val executionId: String? = null,
    val timerType: TimerType = TimerType.STOPWATCH,
    val phase: Phase = Phase.RUNNING,
    /** Wall-clock start of the current running segment. */
    val phaseStartedAt: Long = 0,
    /** Planned phase length; 0 = open-ended (stopwatch). */
    val phasePlannedMs: Long = 0,
    /** Phase time accrued before the current running segment (pauses split segments). */
    val phaseAccumMs: Long = 0,
    val paused: Boolean = false,
    val pausedAt: Long? = null,
    val completedFocusCount: Int = 0,
    val breakSessionId: String? = null,
    val pomodoroSessionId: String? = null,
    val previousTaskId: String? = null,
    val workoutSessionId: String? = null,
    val taskPlannedMs: Long = 0,
    val taskStartedAt: Long = 0,
    /** Phase-end alert already delivered for this phase. */
    val phaseAlerted: Boolean = false,
    /** Timer was paused by Pause Day (Resume Day restores it). */
    val pausedByDay: Boolean = false,
    /** Main phase saved while a break or workout rest runs, restored afterwards. */
    val savedPhase: Phase? = null,
    val savedAccumMs: Long = 0,
    val savedPlannedMs: Long = 0,
    val updatedAt: Long = 0,
)

@Serializable
@Entity(
    tableName = "pomodoro_sessions",
    foreignKeys = [ForeignKey(entity = TaskExecution::class, parentColumns = ["id"], childColumns = ["executionId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("executionId"), Index("startedAt")],
)
data class PomodoroSession(
    @PrimaryKey val id: String = newId(),
    val executionId: String,
    val taskId: String,
    val seq: Int,
    val startedAt: Long,
    val endedAt: Long? = null,
    val plannedMs: Long,
    val actualMs: Long = 0,
    val completed: Boolean = false,
    val interrupted: Boolean = false,
)

@Serializable
@Entity(tableName = "time_intervals", indices = [Index("daySessionId"), Index("startAt"), Index("date"), Index("taskId")])
data class TimeInterval(
    @PrimaryKey val id: String = newId(),
    val daySessionId: String,
    val date: String,
    val startAt: Long,
    /** Null while open. */
    val endAt: Long? = null,
    val classificationId: String,
    val kind: IntervalKind,
    val taskId: String? = null,
    val executionId: String? = null,
    val breakSessionId: String? = null,
    val workoutSessionId: String? = null,
    val note: String = "",
    val createdAt: Long = 0,
)

@Serializable
@Entity(tableName = "break_sessions", indices = [Index("daySessionId"), Index("executionId")])
data class BreakSession(
    @PrimaryKey val id: String = newId(),
    val daySessionId: String?,
    val executionId: String? = null,
    val taskId: String? = null,
    val breakType: BreakType,
    val name: String,
    val plannedMs: Long,
    val startedAt: Long,
    val endedAt: Long? = null,
    val actualMs: Long = 0,
    val notify: Boolean = true,
    val autoResume: Boolean = false,
)

@Serializable
@Entity(tableName = "time_corrections", indices = [Index("intervalId")])
data class TimeCorrection(
    @PrimaryKey val id: String = newId(),
    val intervalId: String,
    val newIntervalId: String,
    val fromClassificationId: String,
    val toClassificationId: String,
    val startAt: Long,
    val endAt: Long,
    val correctedAt: Long,
    val note: String = "",
)

// ---------------------------------------------------------------- gym

@Serializable
@Entity(tableName = "workout_templates")
data class WorkoutTemplate(
    @PrimaryKey val id: String = newId(),
    val name: String,
    val weekdayMask: Int = 0,
    val colorHex: String = "#789CC9",
    val plannedMin: Int = 60,
    val restBetweenSetsSec: Int = 90,
    val restBetweenExercisesSec: Int = 120,
    val deleted: Boolean = false,
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
)

@Serializable
@Entity(
    tableName = "workout_exercises",
    foreignKeys = [ForeignKey(entity = WorkoutTemplate::class, parentColumns = ["id"], childColumns = ["templateId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("templateId")],
)
data class WorkoutExercise(
    @PrimaryKey val id: String = newId(),
    val templateId: String,
    val name: String,
    val sets: Int = 3,
    val reps: Int = 10,
    val weight: Double? = null,
    val durationSec: Int? = null,
    val restBetweenSetsSec: Int? = null,
    val restAfterSec: Int? = null,
    val notes: String = "",
    val sortOrder: Int = 0,
    val target: ExerciseTarget = ExerciseTarget.REPS,
    /** Total distance to cover, for [ExerciseTarget.DISTANCE]. */
    val distanceKm: Double? = null,
)

@Serializable
@Entity(tableName = "workout_sessions", indices = [Index("taskId"), Index("startedAt")])
data class WorkoutSession(
    @PrimaryKey val id: String = newId(),
    val taskId: String?,
    val templateId: String?,
    val executionId: String?,
    val name: String,
    val startedAt: Long,
    val endedAt: Long? = null,
    val currentExerciseIndex: Int = 0,
    val currentSet: Int = 1,
    val resting: Boolean = false,
    val restEndsAt: Long? = null,
    val completed: Boolean = false,
)

@Serializable
@Entity(
    tableName = "exercise_executions",
    foreignKeys = [ForeignKey(entity = WorkoutSession::class, parentColumns = ["id"], childColumns = ["sessionId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("sessionId")],
)
data class ExerciseExecution(
    @PrimaryKey val id: String = newId(),
    val sessionId: String,
    val exerciseId: String?,
    val name: String,
    val setsPlanned: Int,
    val setsDone: Int = 0,
    val reps: Int = 0,
    val weight: Double? = null,
    val restBetweenSetsSec: Int = 90,
    val restAfterSec: Int = 120,
    val completed: Boolean = false,
    val notes: String = "",
    val sortOrder: Int = 0,
    val target: ExerciseTarget = ExerciseTarget.REPS,
    /** Seconds per set for TIME exercises. */
    val targetSec: Int = 0,
    /** Total km for DISTANCE exercises. */
    val targetKm: Double = 0.0,
    /** Logged progress: total reps, total seconds and total km actually done. */
    val repsDone: Int = 0,
    val secDone: Int = 0,
    val kmDone: Double = 0.0,
)

// ---------------------------------------------------------------- streaks, notifications, summaries

@Serializable
@Entity(tableName = "streaks")
data class StreakEntity(
    /** StreakType name, or "TASK:<recurrenceRuleId>" for individual recurring-task streaks. */
    @PrimaryKey val streakKey: String,
    val current: Int = 0,
    val longest: Int = 0,
    val totalSuccess: Int = 0,
    val missed: Int = 0,
    val restDays: Int = 0,
    val lastDate: String? = null,
    val updatedAt: Long = 0,
)

@Serializable
@Entity(tableName = "streak_history", indices = [Index(value = ["streakKey", "date"], unique = true)])
data class StreakHistory(
    @PrimaryKey val id: String = newId(),
    val streakKey: String,
    val date: String,
    val success: Boolean,
    val rest: Boolean,
    val value: Long = 0,
    val computedAt: Long = 0,
)

@Serializable
@Entity(tableName = "notification_records", indices = [Index("at")])
data class NotificationRecord(
    @PrimaryKey val id: String = newId(),
    val event: String,
    val title: String,
    val text: String,
    val at: Long,
    val taskId: String? = null,
    val actionTaken: String? = null,
)

@Serializable
@Entity(tableName = "daily_summaries")
data class DailySummary(
    @PrimaryKey val date: String,
    val daySessionId: String,
    val totalTrackedMs: Long,
    val excludedMs: Long,
    val productiveMs: Long,
    val breakMs: Long,
    val gymMs: Long,
    val entertainmentMs: Long,
    val personalMs: Long,
    val routineMs: Long,
    val otherMs: Long,
    val idleMs: Long,
    val overtimeMs: Long,
    val completed: Int,
    val pending: Int,
    val missed: Int,
    val skipped: Int,
    val eligible: Int,
    val pomodoros: Int,
    val longestFocusMs: Long,
    val computedAt: Long,
)

// ---------------------------------------------------------------- habits (schema v2)

@Serializable
@Entity(tableName = "habits")
data class Habit(
    @PrimaryKey val id: String = newId(),
    val name: String,
    val icon: String = "routine",
    val colorHex: String = "#4CC38A",
    /** Check-ins needed per day (e.g. 8 glasses of water). */
    val targetPerDay: Int = 1,
    /** Days the habit is due; bit 0 = Monday … bit 6 = Sunday. */
    val weekdayMask: Int = 0b1111111,
    val archived: Boolean = false,
    val sortOrder: Int = 0,
    val createdAt: Long = 0,
)

@Serializable
@Entity(
    tableName = "habit_checks",
    foreignKeys = [ForeignKey(entity = Habit::class, parentColumns = ["id"], childColumns = ["habitId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index(value = ["habitId", "date"], unique = true)],
)
data class HabitCheck(
    @PrimaryKey val id: String = newId(),
    val habitId: String,
    val date: String,
    val times: Int,
    val at: Long,
)
