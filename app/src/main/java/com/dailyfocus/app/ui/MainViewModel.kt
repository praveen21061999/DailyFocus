package com.dailyfocus.app.ui

import android.content.Context
import android.content.pm.PackageManager
import android.content.ComponentName
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.dailyfocus.app.backup.BackupManager
import com.dailyfocus.app.core.TimeSource
import com.dailyfocus.app.data.db.*
import com.dailyfocus.app.data.repo.ReportRepository
import com.dailyfocus.app.data.repo.TaskRepository
import com.dailyfocus.app.data.settings.AppSettings
import com.dailyfocus.app.data.settings.SettingsStore
import com.dailyfocus.app.domain.Placement
import com.dailyfocus.app.engine.DayEngine
import com.dailyfocus.app.engine.EndDisposition
import com.dailyfocus.app.engine.OpResult
import com.dailyfocus.app.service.AlarmScheduler
import com.dailyfocus.app.service.Notifier
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

sealed interface UiDialog {
    data class SwitchTask(val requestedTaskId: String, val activeName: String) : UiDialog
    data object ResumeDayFirst : UiDialog
    data class ChooseTemplate(val date: String, val templates: List<DailyTemplate>) : UiDialog
    data class EndPreviousDay(val day: DaySession) : UiDialog
    data class ReopenDay(val day: DaySession) : UiDialog
    data class LateStart(val placement: Placement, val names: Map<String, String>) : UiDialog
    data class EndDay(val tasks: List<TaskEntity>) : UiDialog
    data class Summary(val summary: DailySummary) : UiDialog
    data class TakeBreak(val duringTask: Boolean) : UiDialog
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class MainViewModel @Inject constructor(
    val engine: DayEngine,
    val tasks: TaskRepository,
    val reports: ReportRepository,
    val settingsStore: SettingsStore,
    val backup: BackupManager,
    val notifier: Notifier,
    val alarms: AlarmScheduler,
    val db: AppDatabase,
    val time: TimeSource,
    val extras: com.dailyfocus.app.data.repo.ExtrasRepository,
    val sound: com.dailyfocus.app.service.FocusSoundPlayer,
    val guard: com.dailyfocus.app.service.FocusGuard,
    @ApplicationContext private val context: Context,
) : ViewModel() {

    val settings: StateFlow<AppSettings?> = settingsStore.settings.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val timer: StateFlow<ActiveTimerState> = engine.timerState.stateIn(viewModelScope, SharingStarted.Eagerly, ActiveTimerState())
    val openDay: StateFlow<DaySession?> = engine.openDay.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val activeTask: StateFlow<TaskEntity?> = timer.map { it.taskId }.distinctUntilChanged()
        .flatMapLatest { id -> if (id == null) flowOf(null) else db.tasks().observe(id) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val classifications: StateFlow<List<ActivityClassification>> = db.classifications().observeAll().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** One-second UI clock; only collected while a screen is visible. Values come from the wall clock, not tick counts. */
    val ticker: Flow<Long> = flow { while (true) { emit(time.now()); delay(1000L - (time.now() % 1000L)) } }

    val messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    var dialog by mutableStateOf<UiDialog?>(null)

    fun today(): String = time.today().toString()

    fun message(s: String) { messages.tryEmit(s) }

    fun run(block: suspend () -> OpResult) {
        viewModelScope.launch { handle(block()) }
    }

    private suspend fun handle(r: OpResult) {
        when (r) {
            OpResult.Ok -> Unit
            OpResult.Stale -> message("That action is no longer valid. The screen has been refreshed.")
            OpResult.DayNotStarted -> message("Start the day first.")
            OpResult.DayPaused -> dialog = UiDialog.ResumeDayFirst
            is OpResult.NotAllowed -> message(r.reason)
            is OpResult.Conflict -> message("\"${r.activeName}\" is still running.")
            is OpResult.NeedsTemplateChoice -> dialog = UiDialog.ChooseTemplate(r.date, r.templates)
            is OpResult.OtherDayOpen -> dialog = UiDialog.EndPreviousDay(r.day)
            is OpResult.AlreadyEnded -> dialog = UiDialog.ReopenDay(r.day)
            is OpResult.DayStarted -> {
                if (r.alreadyStarted) message("Your day is already running.")
                else message(if (r.tasksAdded > 0) "Day started · ${r.tasksAdded} tasks loaded" else "Day started")
                r.lateProposal?.let { p ->
                    val names = db.tasks().getByDate(r.day.date).associate { it.id to it.name }
                    dialog = UiDialog.LateStart(p, names)
                }
            }
            is OpResult.DayEnded -> { dialog = UiDialog.Summary(r.summary); checkAchievements() }
            is OpResult.Generated -> message(if (r.added > 0) "${r.added} tasks added${r.template?.let { " from ${it.name}" } ?: ""}" else "No new tasks to add (duplicates are skipped).")
        }
    }

    // ---------------------------------------------------------------- day
    fun startDay(templateId: String? = null) = run {
        runCatching { extras.importCalendar(time.today()) }
        engine.startDay(time.today(), templateId)
    }

    /** Prepares a date for display: recurring occurrences and (if enabled) calendar events. */
    suspend fun ensureDate(date: String) {
        val d = java.time.LocalDate.parse(date)
        tasks.ensureRecurring(d)
        runCatching { extras.importCalendar(d) }
    }

    fun startNextTask() {
        viewModelScope.launch {
            val next = engine.nextPendingTask() ?: tasks.tasksFor(today()).filter { it.status == TaskStatus.PENDING || it.status == TaskStatus.PAUSED }
                .sortedWith(compareBy({ it.plannedStartMin ?: Int.MAX_VALUE }, { it.sortOrder })).firstOrNull()
            if (next == null) message("No pending task. Tap + to add one.") else startTask(next.id)
        }
    }

    /** Checks achievements and celebrates new ones. */
    fun checkAchievements() {
        viewModelScope.launch {
            val fresh = runCatching { extras.newlyUnlocked() }.getOrDefault(emptyList())
            val cfg = settingsStore.current()
            fresh.forEach { a ->
                message("🏆 Achievement unlocked: ${a.title}")
                notifier.postEvent(com.dailyfocus.app.engine.EngineEvent(com.dailyfocus.app.data.settings.NotificationEvents.ACHIEVEMENT, "🏆 ${a.title}", a.description), cfg)
            }
        }
    }
    fun pauseDay() = run { engine.pauseDay() }
    fun resumeDay() = run { engine.resumeDay() }
    fun reopenDay(date: String) = run { engine.reopenDay(java.time.LocalDate.parse(date)) }
    fun requestEndDay() {
        viewModelScope.launch {
            if (openDay.value == null && db.days().getOpen() == null) { message("No day is running."); return@launch }
            dialog = UiDialog.EndDay(engine.unfinishedTasks())
        }
    }
    fun endDay(d: Map<String, EndDisposition>) = run { engine.endDay(d) }
    fun applyTemplate(date: String, templateId: String?) = run { engine.applyTemplate(java.time.LocalDate.parse(date), templateId) }

    // ---------------------------------------------------------------- task timer
    fun startTask(id: String, switch: Boolean = false) {
        viewModelScope.launch {
            when (val r = engine.startTask(id, switch)) {
                is OpResult.Conflict -> dialog = UiDialog.SwitchTask(id, r.activeName)
                else -> handle(r)
            }
        }
    }
    fun pause() = run { engine.pause(timer.value.executionId) }
    fun resume() = run { engine.resume(timer.value.executionId) }
    fun complete() = run { engine.complete(timer.value.executionId) }
    fun completeTask(id: String) = run { engine.completeTask(id).also { checkAchievements() } }
    fun skipTask(id: String) = run { engine.skipTask(id) }
    fun undoComplete(id: String) = run { engine.undoComplete(id) }
    fun takeBreak(type: BreakType? = null, minutes: Int? = null, name: String? = null, autoResume: Boolean = false) = run { engine.takeBreak(type, minutes, name, autoResume) }
    fun endBreak(resumePrevious: Boolean = false) = run { engine.endBreak(resumePrevious) }
    fun extend(min: Int) = run { engine.extend(min, timer.value.executionId) }
    fun restartInterval() = run { engine.restartInterval() }
    fun continueFocus() = run { engine.continueFocus() }
    fun completeSet(reps: Int? = null) = run { engine.completeSet(reps) }
    fun logExercise(id: String, reps: Int? = null, sec: Int? = null, km: Double? = null) = run { engine.logExercise(id, reps, sec, km) }
    fun startRest(sec: Int? = null) = run { engine.startRest(sec) }
    fun completeExercise(id: String) = run { engine.completeExercise(id) }

    fun applyPlacement(p: Placement) = viewModelScope.launch { tasks.applyPlacement(p); message("Schedule adjusted") }

    // ---------------------------------------------------------------- settings
    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch {
            val before = settingsStore.current()
            settingsStore.update(transform)
            val after = settingsStore.current()
            if (before.profile.launcherIcon != after.profile.launcherIcon) applyLauncherIcon(after.profile.launcherIcon)
            if (before.notifications != after.notifications || before.schedule != after.schedule) alarms.sync()
            // Settings never interrupt a running timer; the ongoing notification is refreshed.
            engine.publish(after)
        }
    }

    private fun applyLauncherIcon(index: Int) {
        val pm = context.packageManager
        val pkg = context.packageName
        val aliases = listOf("com.dailyfocus.app.LauncherDefault", "com.dailyfocus.app.LauncherAlt")
        aliases.forEachIndexed { i, name ->
            runCatching {
                pm.setComponentEnabledSetting(
                    ComponentName(pkg, name),
                    if (i == index) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP,
                )
            }
        }
    }

    fun testNotification() = viewModelScope.launch { notifier.test(settingsStore.current()) }
    fun testWatch() = viewModelScope.launch { notifier.testWatch(settingsStore.current()) }
}
