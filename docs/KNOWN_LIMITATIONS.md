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
