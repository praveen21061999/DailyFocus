# Known limitations

## Delivery

* **Not compiled, no APK.** The code was written without an Android SDK or Maven access. The first build will likely surface a handful of compile errors (typos, API signatures) that must be fixed. No test has been run. Use the GitHub Actions workflow or Android Studio to build.
* Dependency versions are pinned to a known-compatible set (AGP 8.7.3, Kotlin 2.0.21, Compose BOM 2024.12.01, compile/target SDK 35). Moving to SDK 36 needs AGP ≥ 8.9 and a dependency refresh.

## Android platform limits (by design, stated honestly)

* Android does not guarantee uninterrupted background execution. Time is never lost (it is derived from stored timestamps), but **alerts can be delayed** by Doze, battery optimisation, OEM task killers or when exact alarms are not allowed. After a force-stop, Android cancels all alarms until the app is opened again; after a reboot they are restored on `BOOT_COMPLETED`.
* The foreground service uses type `specialUse`. Google Play requires a declaration for this type; sideloaded builds are unaffected.
* Exact alarms need the user's "Alarms & reminders" permission on Android 12+ (`SCHEDULE_EXACT_ALARM`). Without it, inexact allow-while-idle alarms are used.
* The launcher label under the icon stays "Daily Focus"; only the in-app name is fully customisable. Two launcher icons are offered via activity aliases; some launchers refresh slowly.
* Per-event custom sounds are configured in Android's notification channel settings (linked from Settings), because apps cannot change a channel's sound after creating it.

## Functional simplifications

* **Schedule resizing** is done in a block editor (start time + duration stepper), not by dragging block edges. Drag-and-drop reordering is supported for flexible tasks and dashboard widgets.
* Phase transitions processed late (e.g. alarm delayed by Doze while auto-break is on) start the break at processing time; the extra minutes count as focus overtime rather than being back-dated.
* Custom dark-theme colors: the dark palette is derived from your primary/secondary colors; background/card/text color overrides apply to the light theme.
* Icons for tasks/classifications are stored as names and shown as labels (no icon picker artwork).
* Idle tracking cannot be fully switched off: untracked time is always recorded (so totals stay correct); the switch hides idle UI and alerts.
* Merge restore updates a record only when the backup's copy is newer (`updatedAt`); records without timestamps are added if missing and otherwise skipped.
* Restoring a backup never resumes a running timer; days that were open in the backup are closed at the export time (use "Reopen" on the dashboard if needed).
* Streaks count from the first evaluated day; days without an End Day count as missed unless they are planned rest days.
* Weekly/monthly reports aggregate by day-session date (a day crossing midnight counts toward the date it started).
* Instrumented UI tests cover components only; full end-to-end UI flows are a manual checklist (`docs/TESTING.md`).

## v4 features

* **Distraction guard is a nudge, not a block.** Android does not let ordinary apps block other apps (that needs an Accessibility service, which Google Play restricts). With *Usage access* granted, Kairo checks the foreground app every 4 s *only while a focus interval runs* and posts a "back to focus" notification, at most once a minute per app.
* **Do Not Disturb during focus** needs the user's *Do Not Disturb access*; the previous mode is restored afterwards.
* **Focus sounds** are generated on the device (no audio files); they are ambient textures, not recordings.
* **Calendar import is read-only** (READ_CALENDAR). All-day events are skipped. Events moved or deleted in the calendar update pending imported tasks the next time the day is opened.
* **Wear OS companion is not included yet.** It needs a separate watch module and Google Play services (Data Layer API) and must be tested on a watch or emulator; it is planned as a separate step.
* Database schema is now **version 2** (habits). The migration from version 1 is explicit; no data is dropped.

## Smartwatches (v5.2)
- Alerts (Pomodoro done, break over, upcoming task, idle, end day...) are normal notifications, so any watch that mirrors phone notifications shows them. Buttons appear on Wear OS / Galaxy Watch; most fitness bands show text only.
- Watches skip ongoing notifications, so the running timer is mirrored as a second quiet card ("Smartwatch timer card" channel). It shows the task, phase and end *clock time* (watches can't run a live countdown from a phone notification). It is reposted only on start, pause, resume, phase change or extend. Turn it off in Settings → Notifications → Show timer on smartwatch.
- The watch's own companion app (Mi Fitness, Zepp, Galaxy Wearable, NoiseFit...) must have Kairo enabled for notifications.

## Exercise targets (v6, database v3)
- Each exercise is measured by reps (sets × reps), time (rounds × duration) or distance (km). Progress is logged per exercise; a workout task completes only when every exercise reaches its target (Settings → Gym → "Finish only when all exercises are done").
- "Stop (not completed)" ends a workout as Skipped. Distance is entered manually: the app does not use GPS or step sensors (no location permission).
- Database migration 2 → 3 adds columns only; existing workouts are kept and old completed exercises count as fully done.
