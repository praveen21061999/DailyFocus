package com.dailyfocus.app.data.settings

import com.dailyfocus.app.data.db.TimerType
import kotlinx.serialization.Serializable

/**
 * All user preferences. Stored as one versioned JSON document in Preferences DataStore,
 * which also makes it trivially exportable in the JSON backup.
 */
@Serializable
data class AppSettings(
    val version: Int = 1,
    val onboardingDone: Boolean = false,
    /** False until the in-app tutorial has been seen (or skipped). */
    val tutorialDone: Boolean = false,
    val profile: UserProfile = UserProfile(),
    val appearance: Appearance = Appearance(),
    val schedule: ScheduleSettings = ScheduleSettings(),
    val timer: TimerSettings = TimerSettings(),
    val dashboard: DashboardSettings = DashboardSettings(),
    val gym: GymSettings = GymSettings(),
    val streak: StreakSettings = StreakSettings(),
    val features: FeatureFlags = FeatureFlags(),
    val notifications: NotificationPrefs = NotificationPrefs(),
    val backup: BackupSettings = BackupSettings(),
    val extras: ExtrasSettings = ExtrasSettings(),
)

@Serializable
enum class FocusSound(val label: String) {
    NONE("Off"), WHITE("White noise"), PINK("Pink noise"), BROWN("Brown noise"), RAIN("Rain"), STREAM("Forest stream"),
    OCEAN("Ocean waves"), CAFE("Café"), FAN("Fan"), DEEP("Deep focus 40 Hz"),
}

/** Settings for focus sounds, distraction guard, calendar import, weekly review, estimates and achievements. */
@Serializable
data class ExtrasSettings(
    val focusSound: FocusSound = FocusSound.NONE,
    val soundVolume: Float = 0.5f,
    /** Stop the sound after this many minutes of a focus interval (0 = play for the whole interval). */
    val soundAutoStopMin: Int = 0,
    val dndDuringFocus: Boolean = false,
    val distractionGuard: Boolean = false,
    /** Package names that trigger a "back to focus" nudge. */
    val blockedApps: List<String> = emptyList(),
    val calendarImport: Boolean = false,
    /** Empty = all visible calendars. */
    val calendarIds: List<Long> = emptyList(),
    val weeklyReview: Boolean = true,
    /** java.time.DayOfWeek value (7 = Sunday). */
    val weeklyReviewDay: Int = 7,
    val weeklyReviewMin: Int = 20 * 60,
    val smartEstimates: Boolean = true,
    val unlockedAchievements: List<String> = emptyList(),
)

@Serializable
data class UserProfile(
    val username: String = "",
    val appName: String = "Kairo",
    val greeting: String = "",
    /** 0 = default green icon, 1 = alternate blue icon. */
    val launcherIcon: Int = 0,
    /** "standard" or "compact". */
    val headerStyle: String = "standard",
)

@Serializable
enum class ThemeMode { SYSTEM, LIGHT, DARK }

@Serializable
data class Appearance(
    /** "focus" (blue/navy, default), "calm" (original green) or "custom" (the colors below). */
    val preset: String = "focus",
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val primary: String = "#568B75",
    val secondary: String = "#86B6A0",
    val background: String = "#F4F7F5",
    val cardBackground: String = "#FFFFFF",
    val textPrimary: String = "#25352E",
    val textSecondary: String = "#718078",
    val border: String = "#E0E7E3",
    val success: String = "#478A68",
    val warning: String = "#D6A34F",
    val error: String = "#C96B6B",
    /** "default", "serif", "mono", "rounded". */
    val font: String = "default",
    val fontScale: Float = 1.0f,
    val cornerRadius: Int = 16,
    val spacing: Int = 12,
    val animations: Boolean = true,
    val compact: Boolean = false,
)

@Serializable
enum class CarryForwardMode { ASK, CARRY_FORWARD, MARK_MISSED, SKIP }

@Serializable
enum class TemplateConflictPolicy { ASK, HIGHEST_PRIORITY }

@Serializable
data class ScheduleSettings(
    val dayStartMin: Int = 7 * 60,
    val dayEndMin: Int = 22 * 60,
    /** Bit 0 = Monday … bit 6 = Sunday. */
    val workingDaysMask: Int = 0b0011111,
    val restDaysMask: Int = 0b1000000,
    val use24h: Boolean = false,
    val slotMinutes: Int = 5,
    val autoSchedule: Boolean = true,
    val protectFixed: Boolean = true,
    val conflictWarnings: Boolean = true,
    val transitionBreakMin: Int = 0,
    val carryForward: CarryForwardMode = CarryForwardMode.ASK,
    val templateConflict: TemplateConflictPolicy = TemplateConflictPolicy.HIGHEST_PRIORITY,
)

@Serializable
data class TimerSettings(
    val defaultTimer: TimerType = TimerType.POMODORO,
    val focusMin: Int = 25,
    val shortBreakMin: Int = 5,
    val longBreakMin: Int = 15,
    val longBreakEvery: Int = 4,
    val autoStartBreak: Boolean = false,
    val autoStartFocus: Boolean = false,
    val overtime: Boolean = true,
    val keepScreenOn: Boolean = false,
    val fullScreenFocus: Boolean = false,
    val miniTimer: Boolean = true,
    val foregroundService: Boolean = true,
    val autoStartFirstTask: Boolean = false,
    val autoNextTask: Boolean = false,
    val sound: Boolean = true,
    val vibrate: Boolean = true,
)

@Serializable
data class WidgetPref(val id: String, val enabled: Boolean = true)

object DashboardWidgets {
    const val PLANNED_START = "planned_start"
    const val PLANNED_END = "planned_end"
    const val ACTUAL_START = "actual_start"
    const val ELAPSED = "elapsed"
    const val PRODUCTIVE = "productive"
    const val BREAK = "break"
    const val IDLE = "idle"
    const val GYM = "gym"
    const val ENTERTAINMENT = "entertainment"
    const val PERSONAL = "personal"
    const val REMAINING = "remaining"
    const val COMPLETED = "completed"
    const val PENDING = "pending"
    const val MISSED = "missed"
    const val POMODOROS = "pomodoros"
    const val STREAK = "streak"
    const val LONGEST_STREAK = "longest_streak"

    val labels = linkedMapOf(
        PLANNED_START to "Planned start", PLANNED_END to "Planned end", ACTUAL_START to "Actual start",
        ELAPSED to "Elapsed", PRODUCTIVE to "Productive", BREAK to "Break", IDLE to "Idle", GYM to "Gym",
        ENTERTAINMENT to "Entertainment", PERSONAL to "Personal", REMAINING to "Remaining scheduled",
        COMPLETED to "Completed", PENDING to "Pending", MISSED to "Missed", POMODOROS to "Pomodoros",
        STREAK to "Current streak", LONGEST_STREAK to "Longest streak",
    )
    val default: List<WidgetPref> = labels.keys.map { WidgetPref(it, true) }
}

@Serializable
enum class ReportRange { DAILY, WEEKLY, MONTHLY }

@Serializable
data class DashboardSettings(
    val widgets: List<WidgetPref> = DashboardWidgets.default,
    val showChart: Boolean = true,
    val compactStats: Boolean = false,
    val reportRange: ReportRange = ReportRange.DAILY,
)

@Serializable
data class GymSettings(
    val workoutDaysMask: Int = 0b0010101,
    val defaultMin: Int = 60,
    val restBetweenSetsSec: Int = 90,
    val restBetweenExercisesSec: Int = 120,
    val timerType: TimerType = TimerType.WORKOUT,
    val checklist: Boolean = true,
    val weightTracking: Boolean = true,
    val notifications: Boolean = true,
    val autoRestAfterSet: Boolean = true,
    /** A workout task can only be completed when every exercise has reached its target. */
    val requireAllExercises: Boolean = true,
)

@Serializable
data class StreakSettings(
    val dailyCompletionTargetPct: Int = 80,
    val productiveTargetMin: Int = 120,
    val pomodoroTarget: Int = 4,
    val restDayProtection: Boolean = true,
    val individualTaskStreak: Boolean = true,
    val gymStreak: Boolean = true,
    val milestones: List<Int> = listOf(7, 15, 30, 60, 90, 180, 365),
    val milestoneAlerts: Boolean = true,
)

/** Optional features. Disabling hides UI and stops automation but never deletes history. */
@Serializable
data class FeatureFlags(
    val pomodoro: Boolean = true,
    val countdown: Boolean = true,
    val stopwatch: Boolean = true,
    val fixedScheduling: Boolean = true,
    val flexibleScheduling: Boolean = true,
    val recurringTasks: Boolean = true,
    val dragAndDrop: Boolean = true,
    val dayTemplates: Boolean = true,
    val autoRescheduling: Boolean = true,
    val breakManagement: Boolean = true,
    val gymMode: Boolean = true,
    val exerciseTracking: Boolean = true,
    val idleTracking: Boolean = true,
    val idleNotifications: Boolean = true,
    val streaks: Boolean = true,
    val weeklyAnalytics: Boolean = true,
    val monthlyAnalytics: Boolean = true,
    val notificationActions: Boolean = true,
    val autoBackup: Boolean = false,
    val dailyHistory: Boolean = true,
    val habits: Boolean = true,
    val achievements: Boolean = true,
) {
    /** Enforces dependencies between features. At least one scheduling mode and one timer type stay on. */
    fun normalized(): FeatureFlags {
        var f = this
        if (!f.fixedScheduling && !f.flexibleScheduling) f = f.copy(flexibleScheduling = true)
        if (!f.pomodoro && !f.countdown && !f.stopwatch) f = f.copy(stopwatch = true)
        if (!f.flexibleScheduling) f = f.copy(dragAndDrop = false, autoRescheduling = false)
        if (!f.idleTracking) f = f.copy(idleNotifications = false)
        if (!f.gymMode) f = f.copy(exerciseTracking = false)
        return f
    }

    fun timerAllowed(t: TimerType): Boolean = when (t) {
        TimerType.POMODORO -> pomodoro
        TimerType.COUNTDOWN -> countdown
        TimerType.STOPWATCH -> stopwatch
        TimerType.WORKOUT -> gymMode
        TimerType.BREAK -> breakManagement
    }
}

object NotificationEvents {
    const val START_DAY = "start_day"
    const val UPCOMING = "upcoming_task"
    const val ACTIVE = "active_task"
    const val POMODORO_DONE = "pomodoro_done"
    const val BREAK_DONE = "break_done"
    const val TASK_END = "task_end"
    const val OVERTIME = "overtime"
    const val IDLE = "idle"
    const val GYM_REMINDER = "gym_reminder"
    const val GYM_REST_DONE = "gym_rest_done"
    const val NEXT_TASK = "next_task"
    const val END_DAY = "end_day"
    const val STREAK = "streak"
    const val WEEKLY = "weekly_review"
    const val ACHIEVEMENT = "achievement"
    const val DISTRACTION = "distraction"

    val labels = linkedMapOf(
        START_DAY to "Start Day reminder", UPCOMING to "Upcoming task", ACTIVE to "Active task timer",
        POMODORO_DONE to "Pomodoro completed", BREAK_DONE to "Break completed", TASK_END to "Task end time reached",
        OVERTIME to "Overtime", IDLE to "Idle threshold", GYM_REMINDER to "Gym reminder",
        GYM_REST_DONE to "Gym rest completed", NEXT_TASK to "Next task", END_DAY to "End Day reminder",
        STREAK to "Streak reminder", WEEKLY to "Weekly review", ACHIEVEMENT to "Achievement unlocked", DISTRACTION to "Distraction nudge",
    )
}

@Serializable
data class NotificationPrefs(
    val master: Boolean = true,
    val events: Map<String, Boolean> = NotificationEvents.labels.keys.associateWith { true },
    val sound: Boolean = true,
    val vibrate: Boolean = true,
    val lockScreenDetails: Boolean = true,
    val persistentTimer: Boolean = true,
    /** Extra quiet card for the running timer so smartwatches (which skip ongoing notifications) show it. */
    val watchCard: Boolean = true,
    val leadMin: Int = 5,
    val snoozeMin: Int = 10,
    val quietHours: Boolean = false,
    val quietStartMin: Int = 22 * 60 + 30,
    val quietEndMin: Int = 6 * 60 + 30,
    /** 0 = do not repeat. */
    val repeatMin: Int = 0,
    val idleThresholdMin: Int = 15,
    val startDayReminder: Boolean = true,
    val endDayReminder: Boolean = true,
) {
    fun enabled(event: String) = master && (events[event] ?: true)

    fun inQuietHours(minuteOfDay: Int): Boolean {
        if (!quietHours) return false
        return if (quietStartMin <= quietEndMin) minuteOfDay in quietStartMin until quietEndMin
        else minuteOfDay >= quietStartMin || minuteOfDay < quietEndMin
    }
}

@Serializable
data class BackupSettings(
    val frequencyHours: Int = 24,
    val retention: Int = 7,
    /** Optional SAF tree URI picked by the user for automatic backups. */
    val treeUri: String? = null,
    val lastBackupAt: Long? = null,
)
