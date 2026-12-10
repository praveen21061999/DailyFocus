# Architecture

## Layers

| Layer | Responsibility | Key types |
|---|---|---|
| UI (Compose, MVVM) | Screens, dialogs, mini timer bar, theme tokens | `MainActivity`, `AppRoot`, `MainViewModel`, `ui/screens/*` |
| Domain (pure Kotlin) | Time accounting, timer math, scheduling, recurrence, streaks, color/contrast | `domain/*` (no Android imports, fully unit tested) |
| Engine | The only writer of execution state (days, executions, intervals, timer) | `DayEngine` |
| Data | Room database, DataStore settings, repositories | `AppDatabase`, `SettingsRepository`, `TaskRepository`, `ReportRepository` |
| Platform | Notifications, alarms, foreground service, receivers, WorkManager backup | `Notifier`, `AlarmScheduler`, `TimerService`, `ActionReceiver`, `AlarmReceiver`, `SystemEventReceiver`, `BackupWorker` |

Dependency injection: Hilt (`di/AppModule.kt`). Receivers, the service and the worker obtain dependencies through a Hilt `@EntryPoint` (`ServiceEntryPoint`), which avoids Hilt's abstract-`onReceive` limitation for receivers.

## Single source of truth

Everything the dashboard, focus screen, notification and mini timer bar show is derived from **persisted** rows:

* `active_timer` (one row) — what runs now, phase, timestamps, version
* `time_intervals` — non-overlapping `[startAt, endAt)` records of the active day
* `tasks`, `task_executions`, `pomodoro_sessions`, `break_sessions`, `workout_sessions`

`DayEngine` serialises every mutation with a `Mutex` **and** runs it inside a Room transaction. UI taps, notification actions, alarm callbacks and boot recovery all call the same engine methods, so they can never interleave or disagree.

## Time model

* Wall-clock epoch millis are stored; displayed values are computed as `accumulated + (now − segmentStart)`. No tick counting → no drift, and a killed process loses nothing.
* **Interval invariant:** during an open day exactly one interval is open. Opening a new interval closes the previous one at the same millisecond (`Tx.switchInterval`). `TimeAccounting.normalize` additionally trims any overlap (e.g. after a clock change), so a millisecond can never be counted twice.
* Interval kinds: `FOCUS`, `TASK_BREAK` (Pomodoro/manual break inside a task execution), `BREAK` (standalone), `IDLE`, `WORKOUT`, `WORKOUT_REST`, `EXCLUDED` (Pause Day), `MANUAL` (reclassified idle).
* Totals: *tracked* = Σ non-excluded intervals; *elapsed* = tracked + excluded. Overtime is an attribute of executions/phases and is never added to elapsed time.
* Reporting groups use each classification's stable `id` → `category`; renaming a classification never changes history.

## Timer state machine

```
                ┌──────────── Start Day ───────────┐
 NOT_STARTED ──►│ ACTIVE  ◄── Resume Day ── PAUSED  │──► ENDED (End Day; Reopen allowed, no duplicate day)
                └──────────── Pause Day ───────────┘
                       (Pause Day pauses the timer; paused time = EXCLUDED)

TimerMode.NONE (IDLE interval) ──startTask──► TASK
TASK phases:
  POMODORO:  FOCUS ──(phase end alarm)──► alerted ──Start break / auto──► SHORT_BREAK | LONG_BREAK ──end/auto──► FOCUS …
  COUNTDOWN: RUNNING ──(planned end)──► overtime (keeps counting until the user acts)
  STOPWATCH: RUNNING (open-ended)
  any phase ──pause──► paused (IDLE interval, linked to the execution) ──resume──► same phase
  any phase ──take break──► break phase (main phase saved and restored for countdown/stopwatch)
  ──complete / skip / switch──► NONE (execution closed, totals computed from its intervals)
WORKOUT: WORKOUT ⇄ WORKOUT_REST (set done → rest if enabled) ──finish──► NONE
BREAK (standalone): BREAK ──end──► NONE (optionally resumes the previous task)
```

Rules enforced in the engine: one primary task at a time (`Conflict` result → "switch task?" dialog); a task is completed **only** by an explicit action; countdown/Pomodoro expiry never completes a task; breaks are never idle; settings changes apply from the next phase and never interrupt a running timer.

### Stale actions

Every state change increments `active_timer.version`. Notification actions carry the `executionId` (and alarms the `version`). The engine rejects mismatches with `OpResult.Stale`, so an old notification can never complete a different task, and double taps are idempotent.

## Background execution

* `TimerService` is a `specialUse` foreground service that only holds the ongoing notification. It runs no loop: the notification uses Android's chronometer (`setWhen` + `setUsesChronometer`, count-down where applicable).
* Phase ends, idle thresholds, overtime repeats and reminders are `AlarmManager` alarms (exact when permitted, otherwise inexact allow-while-idle).
* `SystemEventReceiver` handles boot, app update, time and time-zone changes: `DayEngine.reconcile()` fires missed transitions once, guarantees exactly one open interval, and clamps intervals if the clock moved backwards; reminders are re-synced.
* If starting the foreground service is not permitted, a plain ongoing notification is posted instead.

## Scheduling

`Scheduler.placeFlexible` places flexible tasks in their user order into gaps around fixed/locked/active tasks, respecting the scheduling interval and transition break; tasks that do not fit before the day end are reported as overflow, never silently dropped. `Scheduler.validate` reports overlaps, invalid ranges, past-day-end, insufficient time, Pomodoro breaks that push past the next fixed activity, and duplicates; the UI offers resolutions (move to free slot, move to tomorrow, adjust, split, save anyway). Late Start Day produces a *proposal* the user can accept.

## Generation & duplicates

Recurring occurrences and template tasks carry a `sourceKey` (`rule:<id>` / `tpl:<id>`). The unique index `(date, sourceKey)` plus `INSERT OR IGNORE` makes generation idempotent across repeated Start Day, re-applied templates and repeated screen visits. Day sessions are unique per date.

## Navigation

Bottom bar: Dashboard · Tasks · Schedule · Focus · Settings. Secondary routes: `task/{id}`, `taskdetail/{id}`, `templates`, `template/{id}`, `gym`, `gymtemplate/{id}`, `reports`, `streaks`, `notifications`, `backup`, `classifications`, `history`, `breaks`, `recurring`. The mini timer bar sits above the bottom bar whenever a task, break or workout is active.

## Settings

All preferences live in one versioned `AppSettings` JSON document in Preferences DataStore (`SettingsRepository`), sanitised on write (ranges clamped, feature dependencies normalised). Colors are theme tokens (`DFTokens` + Material color scheme); no component hardcodes the palette.
