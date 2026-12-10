# Testing

## Execution status

**No test has been executed yet.** The project was written in an environment without an Android SDK or access to Maven repositories, so nothing could be compiled or run. All results below are **NOT RUN**. Run `./gradlew testDebugUnitTest` locally or push to GitHub (the workflow runs them and uploads reports), then replace this section with the real results.

## Suites

| Suite | Location | Runner | What it covers |
|---|---|---|---|
| Domain unit tests | `app/src/test/.../DomainTests.kt` | JUnit (JVM) | Time accounting, timer math, scheduler, validation, recurrence, streaks, settings sanitising, HEX/contrast |
| Engine & backup tests | `app/src/test/.../EngineTests.kt` | Robolectric + in-memory Room | Day lifecycle, timers, Pomodoro, breaks, idle, corrections, generation, workouts, process death, clock changes, JSON backup |
| UI / DAO tests | `app/src/androidTest/.../UiAndDaoTests.kt` | Compose test rule on device/emulator | Status text (not color only), dark theme rendering, accessible stepper, unique occurrence index |

## Functional test matrix

| Test case | Expected result | Automated test | Result |
|---|---|---|---|
| Create task | Task saved and displayed | `addTask` helpers in all engine tests; UI manual | NOT RUN |
| Invalid time range | Validation error displayed | `SchedulerTest.detectsOverlapInvalidAndPastEnd`; editor blocks save (manual) | NOT RUN |
| Overlapping fixed tasks | Conflict warning displayed | `SchedulerTest.detectsOverlapInvalidAndPastEnd` | NOT RUN |
| Drag task | Order and schedule updated | `SchedulerTest.flexibleTasksAvoidFixedBlocks` (logic); drag gesture manual | NOT RUN |
| Start Day | Actual timestamp recorded | `DayLifecycleTest.startDayTwiceCreatesOneSession` | NOT RUN |
| Start Day twice | No duplicate day session | `DayLifecycleTest.startDayTwiceCreatesOneSession` | NOT RUN |
| Start task | Persistent timer activated | `TimerTest.onlyOneTaskCanRun` | NOT RUN |
| Start another task | Conflict handled safely | `TimerTest.onlyOneTaskCanRun` | NOT RUN |
| Minimize application | Timer state preserved | `TimerTest.timerSurvivesProcessDeath` (state is DB-only) | NOT RUN |
| Reopen application | Correct timer restored | `TimerTest.timerSurvivesProcessDeath` | NOT RUN |
| Pomodoro ends | Correct break transition | `TimerTest.pomodoroCycleRecordsSessionsAndBreaksSeparately`, `autoBreakAndAutoFocus` | NOT RUN |
| Break ends | Correct focus transition | same | NOT RUN |
| Countdown reaches zero | Overtime begins | `TimerTest.countdownGoesIntoOvertimeAndDoesNotComplete` | NOT RUN |
| Complete task | Timer stops and history saved | `DayLifecycleTest.idleTrackedAfterStartDayAndTimeAddsUp` | NOT RUN |
| Pause task | Focus time stops increasing | `TimerTest.pausedTaskCountsAsIdleNotFocus` | NOT RUN |
| Start break | Break time tracked separately | `DayLifecycleTest.idleTrackedAfterStartDayAndTimeAddsUp` | NOT RUN |
| No active task | Idle tracking activated | same | NOT RUN |
| Reclassify idle | Totals updated without overlap | `IdleCorrectionTest.*` | NOT RUN |
| Notification Pause | Application state updated | Receivers call the same engine methods as the UI; device test manual | NOT RUN |
| Notification Complete | Correct task completed once | `TimerTest.staleOrRepeatedCompleteIsIgnored` | NOT RUN |
| Recurring task generation | No duplicate occurrences | `GenerationTest.recurringAndTemplateNeverDuplicate`, `DaoTest` | NOT RUN |
| Apply template | Correct day schedule generated | `GenerationTest.recurringAndTemplateNeverDuplicate` | NOT RUN |
| Reapply template | Duplicate prevention works | same | NOT RUN |
| Start workout | Workout timer activates | `GenerationTest.workoutSetStartsRest` | NOT RUN |
| Complete gym set | Rest timer starts if enabled | same | NOT RUN |
| Change theme | All relevant screens update | `ComponentUiTest.darkThemeRendersChart`; manual | NOT RUN |
| Rename application | In-app name updates | manual | NOT RUN |
| Disable feature | UI hidden and history preserved | `SettingsAndColorTest.featureDependencies`; manual | NOT RUN |
| Export JSON | Valid backup generated | `BackupTest.exportParseAndRestoreRoundTrip` | NOT RUN |
| Import JSON | Data restored correctly | same | NOT RUN |
| Import corrupted JSON | Existing data remains safe | `BackupTest.corruptedOrFutureBackupsAreRejected` | NOT RUN |
| End Day | Daily summary and streak updated | `DayLifecycleTest.endDayHandlesUnfinishedAndIsNotRepeated` | NOT RUN |
| Planned rest day | Streak preserved when enabled | `DayLifecycleTest.streakUpdatedOnceAndRestDayPreserved`, `StreaksTest.restDayProtection` | NOT RUN |

Additional edge cases covered: Pause Day exclusion (`pauseDayExcludesTimeAndResumeRestoresTimer`), late start proposal without moving fixed tasks (`lateStartProposesButDoesNotMoveFixed`), clock moved backwards (`clockMovedBackwardsIsClamped`), stale alarm versions, carry-forward at End Day, open day/timer in a restored backup (`openDayInBackupIsClosedNotResumed`), zero denominators, month-end recurrence.

## Manual checklist (device)

1. Notification permission denied → app works, Settings → Notifications shows "✗ Notifications allowed".
2. Exact alarms off (Android 12+) → reminders still fire, possibly late; status shown in Settings.
3. Start a task, swipe the app away, lock the phone 10 min → notification chronometer still correct; reopen → same time.
4. Reboot during a running task → after unlock, reopen: elapsed time includes the reboot period; the missed phase alert fires once.
5. Change time zone / set the clock back → no negative or overlapping records (Reports → All records).
6. Day crossing midnight → End Day after midnight closes the previous date's session.
7. TalkBack: bottom bar, timer (live region), steppers, weekday chips and chart are announced.
8. Landscape and a tablet: dashboard switches to 4 columns, chart and legend side by side.
