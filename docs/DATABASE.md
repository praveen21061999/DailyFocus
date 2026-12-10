# Database schema (Room, version 1)

File: `daily_focus.db`. Exported schema JSON is generated at build time into `app/schemas/` (and uploaded by CI). Migrations are registered in `AppDatabase.MIGRATIONS`; destructive fallback is deliberately **not** enabled.

IDs are UUID strings (except the singleton `active_timer.id = 1` and `daily_summaries.date`). Dates are ISO `yyyy-MM-dd`; times of day are minutes after midnight (values ≥ 1440 cross midnight); instants are epoch millis. Enums are stored by name.

| Table | Purpose | Keys / indexes / FKs |
|---|---|---|
| `classifications` | Activity classifications (stable id → category, color, default timer, streak flag, system flag) | PK id |
| `tasks` | Task occurrences: planned vs actual, schedule type, timer type, recurrence/template origin, reminder, lock, status, soft delete | PK id; **unique (date, sourceKey)**; idx date, status, recurrenceRuleId |
| `task_checklist` | Checklist items | FK taskId → tasks (cascade) |
| `task_status_history` | Every status transition with timestamp and note | FK taskId → tasks (cascade) |
| `recurrence_rules` | Daily/weekdays/weekends/selected days/weekly/monthly/every-N, start/end dates, task template fields | PK id |
| `daily_templates` | Day-wise templates: weekdays mask, planned day start/end, priority, soft delete | PK id |
| `template_tasks` | Template items (fixed time or flexible order, breaks, gym routine) | FK templateId → daily_templates (cascade) |
| `day_sessions` | Planned/actual day start and end, state, template used | PK id; **unique date** |
| `task_executions` | One start→stop run of a task: focus, break, idle (pause) and overtime totals | FK taskId → tasks; idx daySessionId |
| `active_timer` | Singleton persisted timer state with version counter | PK id = 1 |
| `pomodoro_sessions` | Focus sessions: planned/actual, completed vs interrupted | FK executionId → task_executions |
| `time_intervals` | Non-overlapping time records of a day (kind + classification) | idx daySessionId, startAt, date, taskId |
| `break_sessions` | Breaks: type, planned/actual, auto-resume | idx daySessionId, executionId |
| `time_corrections` | Idle reclassification history (original → new interval) | idx intervalId |
| `workout_templates` / `workout_exercises` | Gym routines and exercises (sets, reps, weight, duration, rests) | FK templateId (cascade) |
| `workout_sessions` / `exercise_executions` | Workout runs and per-exercise progress | FK sessionId (cascade) |
| `streaks` | Current/longest/success/missed/rest per streak key (`DAILY_COMPLETION`, `PRODUCTIVE_TIME`, `POMODORO`, `GYM`, `TASK:<ruleId>`) | PK streakKey |
| `streak_history` | Per-day outcome per streak key | **unique (streakKey, date)** (re-processing replaces, never double counts) |
| `notification_records` | Notification and action history | idx at |
| `daily_summaries` | Final day totals written at End Day (recomputable) | PK date |

### Stored in DataStore instead of Room

`UserProfile`, application settings, theme/appearance, feature flags and notification preferences are fields of `AppSettings` (one JSON document). This keeps them atomic and makes backup trivial; they appear as `userProfile`, `settings`, `appearance`, `featureFlags`, `notificationPreferences` in the backup. "DailySchedule" is derived (tasks of a date ordered by time) and exported as `dailySchedules`; "IdleRecord" is a `time_intervals` row with kind `IDLE`, exported additionally as `idleRecords`.

### Integrity rules

* Soft delete for tasks, templates and workout templates so history keeps its references.
* Transactions around every engine operation, restore and multi-row edit.
* The engine guarantees at most one open interval; `reconcile()` repairs violations after crashes or clock changes.
