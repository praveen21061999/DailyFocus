package com.dailyfocus.app.backup

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import android.net.Uri
import android.provider.DocumentsContract
import androidx.room.withTransaction
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.dailyfocus.app.core.TimeSource
import com.dailyfocus.app.data.db.*
import com.dailyfocus.app.data.settings.*
import com.dailyfocus.app.engine.DayEngine
import com.dailyfocus.app.service.AlarmScheduler
import com.dailyfocus.app.service.entryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.time.Instant
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

const val BACKUP_SCHEMA_VERSION = "1.0"

@Serializable
data class TemplateExport(val template: DailyTemplate, val tasks: List<TemplateTask>)

@Serializable
data class DailyScheduleExport(val date: String, val taskIds: List<String>)

/** Versioned JSON backup. Field names follow the documented backup structure. */
@Serializable
data class BackupFile(
    val schemaVersion: String = BACKUP_SCHEMA_VERSION,
    val applicationName: String = "Kairo",
    val exportedAt: String = "",
    val exportType: String = "full",
    val userProfile: UserProfile? = null,
    val settings: AppSettings? = null,
    val featureFlags: FeatureFlags? = null,
    val appearance: Appearance? = null,
    val classifications: List<ActivityClassification> = emptyList(),
    val tasks: List<TaskEntity> = emptyList(),
    val taskChecklists: List<TaskChecklistItem> = emptyList(),
    val taskStatusHistory: List<TaskStatusChange> = emptyList(),
    val recurringRules: List<RecurrenceRule> = emptyList(),
    val dailySchedules: List<DailyScheduleExport> = emptyList(),
    val dailyTemplates: List<TemplateExport> = emptyList(),
    val daySessions: List<DaySession> = emptyList(),
    val activeTimerState: ActiveTimerState? = null,
    val taskExecutionHistory: List<TaskExecution> = emptyList(),
    val pomodoroSessions: List<PomodoroSession> = emptyList(),
    val timeIntervals: List<TimeInterval> = emptyList(),
    val breakSessions: List<BreakSession> = emptyList(),
    val idleRecords: List<TimeInterval> = emptyList(),
    val timeCorrections: List<TimeCorrection> = emptyList(),
    val gymTemplates: List<WorkoutTemplate> = emptyList(),
    val gymExercises: List<WorkoutExercise> = emptyList(),
    val workoutSessions: List<WorkoutSession> = emptyList(),
    val exerciseHistory: List<ExerciseExecution> = emptyList(),
    val streaks: List<StreakEntity> = emptyList(),
    val streakHistory: List<StreakHistory> = emptyList(),
    val notificationPreferences: NotificationPrefs? = null,
    val notificationHistory: List<NotificationRecord> = emptyList(),
    val dailySummaries: List<DailySummary> = emptyList(),
    val habits: List<Habit> = emptyList(),
    val habitChecks: List<HabitCheck> = emptyList(),
)

enum class BackupSection(val label: String, val detail: String) {
    SETTINGS("Settings & appearance", "Profile, theme, timer, notifications, sounds, calendar and other preferences"),
    TASKS("Tasks & recurring rules", "All tasks, checklists, status history and repeat rules"),
    TEMPLATES("Templates", "Day templates and gym routines with their exercises"),
    HISTORY("Time records & history", "Day sessions, focus/break/idle records, Pomodoros, workouts, summaries"),
    HABITS("Habits", "Habits and their daily check-ins"),
    STREAKS("Streaks", "Streak history (achievements are recalculated from your data)"),
    NOTIFICATIONS("Notification history", "Past notifications and notification actions"),
}

/** Keeps only the parts of a backup that belong to [sections]. Task types (classifications) are always kept. */
fun BackupFile.only(sections: Set<BackupSection>): BackupFile {
    val has = { x: BackupSection -> x in sections }
    return copy(
        userProfile = userProfile.takeIf { has(BackupSection.SETTINGS) }, settings = settings.takeIf { has(BackupSection.SETTINGS) },
        featureFlags = featureFlags.takeIf { has(BackupSection.SETTINGS) }, appearance = appearance.takeIf { has(BackupSection.SETTINGS) },
        notificationPreferences = notificationPreferences.takeIf { has(BackupSection.SETTINGS) },
        tasks = if (has(BackupSection.TASKS)) tasks else emptyList(),
        taskChecklists = if (has(BackupSection.TASKS)) taskChecklists else emptyList(),
        taskStatusHistory = if (has(BackupSection.TASKS)) taskStatusHistory else emptyList(),
        recurringRules = if (has(BackupSection.TASKS)) recurringRules else emptyList(),
        dailyTemplates = if (has(BackupSection.TEMPLATES)) dailyTemplates else emptyList(),
        gymTemplates = if (has(BackupSection.TEMPLATES)) gymTemplates else emptyList(),
        gymExercises = if (has(BackupSection.TEMPLATES)) gymExercises else emptyList(),
        daySessions = if (has(BackupSection.HISTORY)) daySessions else emptyList(),
        taskExecutionHistory = if (has(BackupSection.HISTORY)) taskExecutionHistory else emptyList(),
        pomodoroSessions = if (has(BackupSection.HISTORY)) pomodoroSessions else emptyList(),
        timeIntervals = if (has(BackupSection.HISTORY)) timeIntervals else emptyList(),
        breakSessions = if (has(BackupSection.HISTORY)) breakSessions else emptyList(),
        timeCorrections = if (has(BackupSection.HISTORY)) timeCorrections else emptyList(),
        workoutSessions = if (has(BackupSection.HISTORY)) workoutSessions else emptyList(),
        exerciseHistory = if (has(BackupSection.HISTORY)) exerciseHistory else emptyList(),
        dailySummaries = if (has(BackupSection.HISTORY)) dailySummaries else emptyList(),
        habits = if (has(BackupSection.HABITS)) habits else emptyList(),
        habitChecks = if (has(BackupSection.HABITS)) habitChecks else emptyList(),
        streakHistory = if (has(BackupSection.STREAKS)) streakHistory else emptyList(),
        streaks = if (has(BackupSection.STREAKS)) streaks else emptyList(),
        notificationHistory = if (has(BackupSection.NOTIFICATIONS)) notificationHistory else emptyList(),
    )
}

/** Which sections a backup actually contains data for, with record counts. */
fun BackupFile.contents(): Map<BackupSection, Int> = linkedMapOf(
    BackupSection.SETTINGS to (if (settings != null || appearance != null || featureFlags != null || userProfile != null) 1 else 0),
    BackupSection.TASKS to tasks.size + recurringRules.size,
    BackupSection.TEMPLATES to dailyTemplates.size + gymTemplates.size,
    BackupSection.HISTORY to daySessions.size + timeIntervals.size,
    BackupSection.HABITS to habits.size + habitChecks.size,
    BackupSection.STREAKS to streakHistory.size,
    BackupSection.NOTIFICATIONS to notificationHistory.size,
).filterValues { it > 0 }

enum class RestoreMode { MERGE, REPLACE }

data class SectionCount(var added: Int = 0, var updated: Int = 0, var skipped: Int = 0, var failed: Int = 0)

data class ImportReport(val counts: Map<String, SectionCount>, val safetyBackup: String?, val settingsRestored: Boolean) {
    val added get() = counts.values.sumOf { it.added }
    val updated get() = counts.values.sumOf { it.updated }
    val skipped get() = counts.values.sumOf { it.skipped }
    val failed get() = counts.values.sumOf { it.failed }
}

sealed interface ParseResult {
    data class Ok(val file: BackupFile) : ParseResult
    data class Invalid(val reason: String) : ParseResult
}

class BackupManager(
    private val context: Context,
    private val db: AppDatabase,
    private val settings: SettingsStore,
    private val engine: DayEngine,
    private val alarms: AlarmScheduler,
    private val time: TimeSource,
) {
    private val json = Json { prettyPrint = true; encodeDefaults = true; ignoreUnknownKeys = true; explicitNulls = false }
    val backupDir: File get() = File(context.filesDir, "backups").apply { mkdirs() }

    fun fileName(at: Long = time.now()): String =
        "DailyFocus_Backup_" + LocalDateTime.ofInstant(Instant.ofEpochMilli(at), time.zone()).format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HHmmss")) + ".json"

    // ---------------------------------------------------------------- export

    suspend fun build(sections: Set<BackupSection> = BackupSection.entries.toSet()): BackupFile {
        val cfg = settings.current()
        val has = { s: BackupSection -> s in sections }
        val tasks = if (has(BackupSection.TASKS)) db.tasks().getAllIncludingDeleted() else emptyList()
        val intervals = if (has(BackupSection.HISTORY)) db.intervals().getAll() else emptyList()
        return BackupFile(
            exportedAt = Instant.ofEpochMilli(time.now()).toString(),
            applicationName = cfg.profile.appName,
            exportType = when {
                sections.size == BackupSection.entries.size -> "full"
                sections == setOf(BackupSection.SETTINGS) -> "settings"
                sections == setOf(BackupSection.TEMPLATES) -> "templates"
                else -> "selective"
            },
            userProfile = if (has(BackupSection.SETTINGS)) cfg.profile else null,
            settings = if (has(BackupSection.SETTINGS)) cfg else null,
            featureFlags = if (has(BackupSection.SETTINGS)) cfg.features else null,
            appearance = if (has(BackupSection.SETTINGS)) cfg.appearance else null,
            notificationPreferences = if (has(BackupSection.SETTINGS)) cfg.notifications else null,
            classifications = if (has(BackupSection.TEMPLATES) || has(BackupSection.TASKS) || has(BackupSection.HISTORY)) db.classifications().getAll() else emptyList(),
            tasks = tasks,
            taskChecklists = if (has(BackupSection.TASKS)) db.checklist().getAll() else emptyList(),
            taskStatusHistory = if (has(BackupSection.TASKS)) db.statusHistory().getAll() else emptyList(),
            recurringRules = if (has(BackupSection.TASKS)) db.recurrence().getAll() else emptyList(),
            dailySchedules = tasks.filter { !it.deleted }.groupBy { it.date }.map { (d, l) -> DailyScheduleExport(d, l.sortedWith(compareBy({ it.plannedStartMin ?: Int.MAX_VALUE }, { it.sortOrder })).map { it.id }) },
            dailyTemplates = if (has(BackupSection.TEMPLATES)) db.templates().getAll().map { TemplateExport(it, db.templates().getTasks(it.id)) } else emptyList(),
            daySessions = if (has(BackupSection.HISTORY)) db.days().getAll() else emptyList(),
            activeTimerState = if (has(BackupSection.HISTORY)) db.activeTimer().get() else null,
            taskExecutionHistory = if (has(BackupSection.HISTORY)) db.executions().getAll() else emptyList(),
            pomodoroSessions = if (has(BackupSection.HISTORY)) db.pomodoros().getAll() else emptyList(),
            timeIntervals = intervals,
            breakSessions = if (has(BackupSection.HISTORY)) db.breaks().getAll() else emptyList(),
            idleRecords = intervals.filter { it.kind == IntervalKind.IDLE },
            timeCorrections = if (has(BackupSection.HISTORY)) db.corrections().getAll() else emptyList(),
            gymTemplates = if (has(BackupSection.TEMPLATES)) db.workouts().getAllTemplates() else emptyList(),
            gymExercises = if (has(BackupSection.TEMPLATES)) db.workouts().getAllExercises() else emptyList(),
            workoutSessions = if (has(BackupSection.HISTORY)) db.workouts().getAllSessions() else emptyList(),
            exerciseHistory = if (has(BackupSection.HISTORY)) db.workouts().getAllExecutions() else emptyList(),
            streaks = if (has(BackupSection.STREAKS)) db.streaks().getAll() else emptyList(),
            streakHistory = if (has(BackupSection.STREAKS)) db.streaks().getAllHistory() else emptyList(),
            notificationHistory = if (has(BackupSection.NOTIFICATIONS)) db.notificationRecords().getAll() else emptyList(),
            dailySummaries = if (has(BackupSection.HISTORY)) db.summaries().getAll() else emptyList(),
            habits = if (has(BackupSection.HABITS)) db.habits().getAll() else emptyList(),
            habitChecks = if (has(BackupSection.HABITS)) db.habits().getAllChecks() else emptyList(),
        )
    }

    suspend fun exportJson(sections: Set<BackupSection> = BackupSection.entries.toSet()): String =
        json.encodeToString(BackupFile.serializer(), build(sections))

    suspend fun writeTo(uri: Uri, sections: Set<BackupSection> = BackupSection.entries.toSet()) {
        val text = exportJson(sections)
        withContext(Dispatchers.IO) {
            context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(text.toByteArray()) } ?: error("Cannot open the selected file")
        }
    }

    /** Writes a backup into app storage (and the user's chosen folder, if any). Applies retention. */
    suspend fun writeLocal(prefix: String = ""): File {
        val cfg = settings.current()
        val text = exportJson()
        val f = File(backupDir, prefix + fileName())
        withContext(Dispatchers.IO) {
            f.writeText(text)
            backupDir.listFiles { x -> x.name.startsWith("DailyFocus_Backup_") }?.sortedByDescending { it.lastModified() }
                ?.drop(cfg.backup.retention)?.forEach { it.delete() }
            if (prefix.isEmpty()) cfg.backup.treeUri?.let { runCatching { writeToTree(Uri.parse(it), f.name, text, cfg.backup.retention) } }
        }
        settings.update { it.copy(backup = it.backup.copy(lastBackupAt = time.now())) }
        return f
    }

    private fun writeToTree(tree: Uri, name: String, text: String, retention: Int) {
        val resolver = context.contentResolver
        val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val doc = DocumentsContract.createDocument(resolver, parent, "application/json", name) ?: return
        resolver.openOutputStream(doc, "wt")?.use { it.write(text.toByteArray()) }
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val found = mutableListOf<Pair<String, String>>()
        resolver.query(children, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val n = c.getString(1) ?: continue
                if (n.startsWith("DailyFocus_Backup_")) found += c.getString(0) to n
            }
        }
        found.sortedByDescending { it.second }.drop(retention).forEach { (id, _) ->
            runCatching { DocumentsContract.deleteDocument(resolver, DocumentsContract.buildDocumentUriUsingTree(tree, id)) }
        }
    }

    /** Safety backups are kept separately (newest 5). */
    private fun pruneSafety() {
        backupDir.listFiles { x -> x.name.startsWith("safety_") }?.sortedByDescending { it.lastModified() }?.drop(5)?.forEach { it.delete() }
    }

    fun history(): List<File> = backupDir.listFiles { f -> f.extension == "json" }?.sortedByDescending { it.lastModified() }.orEmpty()

    // ---------------------------------------------------------------- import

    fun parse(text: String): ParseResult {
        val tree = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrElse { return ParseResult.Invalid("The file is not valid JSON.") }
        val version = tree["schemaVersion"]?.jsonPrimitive?.content ?: return ParseResult.Invalid("This is not a Kairo backup (schemaVersion missing).")
        val major = version.substringBefore('.').toIntOrNull() ?: return ParseResult.Invalid("Unknown backup version \"$version\".")
        if (major > 1) return ParseResult.Invalid("This backup was made by a newer app version ($version). Update the app to restore it.")
        if (major < 1) return ParseResult.Invalid("Backup version $version is not supported.")
        val file = runCatching { json.decodeFromString(BackupFile.serializer(), migrate(text, version)) }
            .getOrElse { return ParseResult.Invalid("The backup is damaged: ${it.message?.take(160)}") }
        val dupIds = listOf(file.tasks.map { it.id }, file.timeIntervals.map { it.id }, file.classifications.map { it.id }, file.daySessions.map { it.id })
            .firstOrNull { it.size != it.toSet().size }
        if (dupIds != null) return ParseResult.Invalid("The backup contains duplicate record IDs.")
        val badRange = file.timeIntervals.firstOrNull { it.endAt != null && it.endAt < it.startAt }
        if (badRange != null) return ParseResult.Invalid("The backup contains an invalid time record (${badRange.id}).")
        return ParseResult.Ok(file)
    }

    /** Hook for future schema migrations (1.x is read directly). */
    private fun migrate(text: String, version: String): String = text

    suspend fun readUri(uri: Uri): String = withContext(Dispatchers.IO) {
        context.contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() } ?: error("Cannot read the selected file")
    }

    /**
     * Restores a parsed backup. A safety backup is always written first. The whole restore runs in
     * one transaction: on any unexpected error nothing is changed. Active timers are never restored
     * blindly and open days from the backup are closed at their export time.
     */
    suspend fun restore(file: BackupFile, mode: RestoreMode, includeSettings: Boolean): ImportReport =
        restore(file, mode, if (includeSettings) BackupSection.entries.toSet() else BackupSection.entries.toSet() - BackupSection.SETTINGS)

    /**
     * Restores the chosen [sections] of a backup. In REPLACE mode only those sections are wiped first,
     * so e.g. importing just templates never touches your tasks or history.
     */
    suspend fun restore(fullFile: BackupFile, mode: RestoreMode, sections: Set<BackupSection>): ImportReport {
        val file = fullFile.only(sections)
        val includeSettings = BackupSection.SETTINGS in sections
        val safety = runCatching { writeLocal(prefix = "safety_") }.getOrNull()
        pruneSafety()
        val counts = linkedMapOf<String, SectionCount>()
        val exportedAt = runCatching { Instant.parse(file.exportedAt).toEpochMilli() }.getOrDefault(time.now())

        db.withTransaction {
            if (mode == RestoreMode.REPLACE) wipeSections(sections - BackupSection.SETTINGS, time.now())
            suspend fun <T> section(name: String, items: List<T>, id: (T) -> String, existing: suspend (String) -> T?, newer: ((T, T) -> Boolean)?, write: suspend (T) -> Unit) {
                val c = counts.getOrPut(name) { SectionCount() }
                for (item in items) {
                    try {
                        val e = existing(id(item))
                        when {
                            e == null -> { write(item); c.added++ }
                            e == item -> c.skipped++
                            newer != null && newer(item, e) -> { write(item); c.updated++ }
                            else -> c.skipped++
                        }
                    } catch (_: SQLiteConstraintException) {
                        c.skipped++ // duplicate by a unique key (e.g. same recurring occurrence) or missing parent
                    } catch (_: Exception) {
                        c.failed++
                    }
                }
            }
            section("classifications", file.classifications, { it.id }, { db.classifications().get(it) }, { a, b -> a.updatedAt > b.updatedAt }) { db.classifications().upsert(it) }
            section("gymTemplates", file.gymTemplates, { it.id }, { db.workouts().getTemplate(it) }, { a, b -> a.updatedAt > b.updatedAt }) { db.workouts().upsertTemplate(it) }
            val existingExercises = db.workouts().getAllExercises().associateBy { it.id }
            section("gymExercises", file.gymExercises, { it.id }, { existingExercises[it] }, null) { db.workouts().upsertExercise(it) }
            section("dailyTemplates", file.dailyTemplates.map { it.template }, { it.id }, { db.templates().get(it) }, { a, b -> a.updatedAt > b.updatedAt }) { db.templates().upsert(it) }
            val existingTt = db.templates().getAllTasks().associateBy { it.id }
            section("templateTasks", file.dailyTemplates.flatMap { it.tasks }, { it.id }, { existingTt[it] }, null) { db.templates().upsertTask(it) }
            section("recurringRules", file.recurringRules, { it.id }, { db.recurrence().get(it) }, { a, b -> a.updatedAt > b.updatedAt }) { db.recurrence().upsert(it) }
            section("tasks", file.tasks, { it.id }, { db.tasks().get(it) }, { a, b -> a.updatedAt > b.updatedAt }) { t ->
                val clash = t.sourceKey?.let { db.tasks().getBySource(t.date, it) }
                if (clash != null && clash.id != t.id) throw SQLiteConstraintException("duplicate occurrence")
                db.tasks().upsert(t)
            }
            val existingCheck = db.checklist().getAll().associateBy { it.id }
            section("taskChecklists", file.taskChecklists, { it.id }, { existingCheck[it] }, null) { db.checklist().upsert(it) }
            val existingHist = db.statusHistory().getAll().associateBy { it.id }
            section("taskStatusHistory", file.taskStatusHistory, { it.id }, { existingHist[it] }, null) { db.statusHistory().upsertAll(listOf(it)) }
            section("daySessions", file.daySessions, { it.id }, { db.days().get(it) }, { a, b -> a.updatedAt > b.updatedAt }) { d ->
                val clash = db.days().getByDate(d.date)
                if (clash != null && clash.id != d.id) throw SQLiteConstraintException("day exists")
                val closed = if (d.state == DayState.ACTIVE || d.state == DayState.PAUSED) d.copy(state = DayState.ENDED, actualEndAt = d.actualEndAt ?: exportedAt) else d
                db.days().upsert(closed)
            }
            section("taskExecutionHistory", file.taskExecutionHistory, { it.id }, { db.executions().get(it) }, null) { e ->
                db.executions().upsert(if (e.endedAt == null) e.copy(endedAt = exportedAt, endReason = "restored") else e)
            }
            section("pomodoroSessions", file.pomodoroSessions, { it.id }, { db.pomodoros().get(it) }, null) { p ->
                db.pomodoros().upsert(if (p.endedAt == null) p.copy(endedAt = exportedAt, interrupted = !p.completed) else p)
            }
            section("timeIntervals", file.timeIntervals, { it.id }, { db.intervals().get(it) }, null) { iv ->
                val fixed = if (iv.endAt == null) iv.copy(endAt = maxOf(iv.startAt, exportedAt)) else iv
                if (db.intervals().getOverlapping(fixed.startAt, fixed.endAt!!).any { it.id != fixed.id }) throw SQLiteConstraintException("overlap")
                db.intervals().upsert(fixed)
            }
            section("breakSessions", file.breakSessions, { it.id }, { db.breaks().get(it) }, null) { b -> db.breaks().upsert(if (b.endedAt == null) b.copy(endedAt = exportedAt) else b) }
            val existingCorr = db.corrections().getAll().associateBy { it.id }
            section("timeCorrections", file.timeCorrections, { it.id }, { existingCorr[it] }, null) { db.corrections().upsertAll(listOf(it)) }
            section("workoutSessions", file.workoutSessions, { it.id }, { db.workouts().getSession(it) }, null) { w -> db.workouts().upsertSession(if (w.endedAt == null) w.copy(endedAt = exportedAt, resting = false, restEndsAt = null) else w) }
            val existingEx = db.workouts().getAllExecutions().associateBy { it.id }
            section("exerciseHistory", file.exerciseHistory, { it.id }, { existingEx[it] }, null) { db.workouts().upsertExecution(it) }
            val existingStreakHist = db.streaks().getAllHistory().associateBy { it.streakKey to it.date }
            section("streakHistory", file.streakHistory, { "${it.streakKey}|${it.date}" }, { k -> existingStreakHist[k.substringBefore('|') to k.substringAfter('|')] }, null) { db.streaks().putHistory(it) }
            section("habits", file.habits, { it.id }, { db.habits().get(it) }, null) { db.habits().upsert(it) }
            val existingChecks = db.habits().getAllChecks().associateBy { it.habitId to it.date }
            section("habitChecks", file.habitChecks, { "${it.habitId}|${it.date}" }, { k -> existingChecks[k.substringBefore('|') to k.substringAfter('|')] }, null) { db.habits().upsertCheck(it) }
            val existingNotif = db.notificationRecords().getAll().associateBy { it.id }
            section("notificationHistory", file.notificationHistory, { it.id }, { existingNotif[it] }, null) { db.notificationRecords().upsertAll(listOf(it)) }
            if (mode == RestoreMode.REPLACE && (BackupSection.HISTORY in sections || BackupSection.TASKS in sections)) db.activeTimer().upsert(ActiveTimerState(version = time.now()))
        }

        var settingsRestored = false
        if (includeSettings) {
            val incoming = file.settings ?: run {
                if (file.featureFlags == null && file.appearance == null && file.userProfile == null && file.notificationPreferences == null) null
                else settings.current().let { cur ->
                    cur.copy(
                        profile = file.userProfile ?: cur.profile, features = file.featureFlags ?: cur.features,
                        appearance = file.appearance ?: cur.appearance, notifications = file.notificationPreferences ?: cur.notifications,
                    )
                }
            }
            if (incoming != null) {
                val keepBackup = settings.current().backup
                settings.replace(incoming.copy(onboardingDone = true, backup = keepBackup))
                settingsRestored = true
            }
        }
        if (db.classifications().count() == 0) db.classifications().upsertAll(DefaultClassifications.all(time.now()))
        engine.recomputeDerived()
        engine.reconcile()
        alarms.sync()
        return ImportReport(counts, safety?.name, settingsRestored)
    }

    /** Deletes the tables behind [sections] (task types are never deleted here). Call inside a transaction. */
    private fun wipeSections(sections: Set<BackupSection>, now: Long) {
        val w = db.openHelper.writableDatabase
        fun del(vararg tables: String) = tables.forEach { w.execSQL("DELETE FROM `$it`") }
        if (BackupSection.HISTORY in sections) {
            del("exercise_executions", "workout_sessions", "pomodoro_sessions", "time_corrections", "break_sessions", "time_intervals", "task_executions", "daily_summaries", "day_sessions")
            w.execSQL("UPDATE `tasks` SET `focusMs` = 0, `actualStartAt` = NULL, `actualEndAt` = NULL")
        }
        if (BackupSection.TASKS in sections) {
            w.execSQL("UPDATE `time_intervals` SET `endAt` = $now WHERE `endAt` IS NULL")
            del("task_checklist", "task_status_history", "pomodoro_sessions", "task_executions", "tasks", "recurrence_rules")
        }
        if (BackupSection.TEMPLATES in sections) del("template_tasks", "daily_templates", "workout_exercises", "workout_templates")
        if (BackupSection.HABITS in sections) del("habit_checks", "habits")
        if (BackupSection.STREAKS in sections) del("streak_history", "streaks")
        if (BackupSection.NOTIFICATIONS in sections) del("notification_records")
        if (BackupSection.HISTORY in sections || BackupSection.TASKS in sections) {
            db.openHelper.writableDatabase.execSQL("DELETE FROM `active_timer`")
        }
    }

    /**
     * Deletes the chosen kinds of data after writing a safety backup. A running timer is stopped
     * if its task or history is deleted. Returns the safety backup file.
     */
    suspend fun deleteData(sections: Set<BackupSection>): File? {
        if (sections.isEmpty()) return null
        if (sections.size == BackupSection.entries.size) return factoryReset()
        val safety = runCatching { writeLocal(prefix = "safety_") }.getOrNull()
        pruneSafety()
        val now = time.now()
        db.withTransaction {
            wipeSections(sections - BackupSection.SETTINGS, now)
            if (db.activeTimer().get() == null) db.activeTimer().upsert(ActiveTimerState(version = now))
        }
        if (BackupSection.SETTINGS in sections) resetSettings()
        engine.recomputeDerived()
        engine.reconcile()
        alarms.sync()
        return safety
    }

    private fun wipeTables() {
        val w = db.openHelper.writableDatabase
        listOf(
            "habit_checks", "habits", "exercise_executions", "workout_sessions", "workout_exercises", "workout_templates", "pomodoro_sessions",
            "time_corrections", "break_sessions", "time_intervals", "task_executions", "task_status_history", "task_checklist",
            "tasks", "template_tasks", "daily_templates", "recurrence_rules", "day_sessions", "streak_history", "streaks",
            "notification_records", "daily_summaries", "active_timer", "classifications",
        ).forEach { w.execSQL("DELETE FROM `$it`") }
    }

    /** Resets preferences (profile and backup location are kept). */
    suspend fun resetSettings() {
        val cur = settings.current()
        settings.replace(AppSettings(onboardingDone = true, profile = cur.profile, backup = cur.backup))
    }

    /** Deletes all data after writing a safety backup. */
    suspend fun factoryReset(): File? {
        val safety = runCatching { writeLocal(prefix = "safety_") }.getOrNull()
        db.withTransaction {
            wipeTables()
            db.classifications().upsertAll(DefaultClassifications.all(time.now()))
            db.activeTimer().upsert(ActiveTimerState(version = time.now()))
        }
        settings.replace(AppSettings())
        engine.publish()
        alarms.sync()
        return safety
    }

    companion object {
        const val WORK_NAME = "auto_backup"

        fun schedule(context: Context, enabled: Boolean, hours: Int) {
            val wm = WorkManager.getInstance(context)
            if (!enabled) { wm.cancelUniqueWork(WORK_NAME); return }
            val req = PeriodicWorkRequestBuilder<BackupWorker>(hours.coerceAtLeast(1).toLong(), TimeUnit.HOURS).build()
            wm.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, req)
        }
    }
}

class BackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = try {
        applicationContext.entryPoint().backup().writeLocal()
        Result.success()
    } catch (e: Exception) {
        Result.retry()
    }
}
