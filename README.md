# Kairo (formerly Daily Focus)

An offline-first Android app for planning a day, running one task at a time with Pomodoro / countdown / stopwatch / workout timers, managing breaks, surfacing untracked (idle) time, and building streaks. No account, no network, no cloud.

> **Build status (honest):** this source was written in an environment **without the Android SDK and without access to Google Maven / Maven Central**. It has **not been compiled, run, or tested yet**, and **no APK is included**. The first real build happens when you run the steps below or push the project to GitHub (the included workflow builds the APK and runs the tests). Expect to fix a few compile errors on that first build. See `docs/TESTING.md` and `docs/KNOWN_LIMITATIONS.md`.

## Highlights

Start/End Day tracking · Pomodoro focus ring · fixed & flexible scheduling · day templates · recurring tasks · gym mode · idle tracking & correction · pie/line-chart statistics · weekly review with tips · habits · achievements · smart duration suggestions · read-only calendar import · focus sounds · Do Not Disturb & distraction nudges · home-screen widget · Quick Settings tile · app shortcuts · in-app tutorial · light/dark themes · JSON backup.

## Tech stack

Kotlin 2.0 · Jetpack Compose + Material 3 · MVVM + repositories · Room · Preferences DataStore · Coroutines/Flow · Hilt · AlarmManager + WorkManager · a foreground service for the active timer · kotlinx.serialization (versioned JSON backups).
minSdk 26 (Android 8.0) · compileSdk/targetSdk 35 · AGP 8.7.3 · Gradle 8.11.1.

## Build locally

Requirements: JDK 17, Android SDK Platform 35 + Build-Tools (Android Studio Ladybug or newer installs both).

```bash
# from the project root
./gradlew testDebugUnitTest      # JVM + Robolectric tests
./gradlew assembleDebug          # → app/build/outputs/apk/debug/app-debug.apk
./gradlew connectedDebugAndroidTest   # needs a device/emulator
```

Or open the folder in Android Studio → let Gradle sync → Run ▶.

Install the debug APK on a phone: enable *Developer options → USB debugging*, then `adb install -r app/build/outputs/apk/debug/app-debug.apk` (or copy the APK to the phone and open it, allowing "install unknown apps").

## Build with GitHub Actions (no local SDK needed)

1. Create a GitHub repository and push this folder (`git init && git add . && git commit -m "Daily Focus" && git push`).
2. The workflow `.github/workflows/android.yml` runs on every push: unit + Robolectric tests, `assembleDebug`, lint.
3. Download the APK from the run's **Artifacts → DailyFocus-debug-apk**. Test reports and exported Room schemas are uploaded too.
4. *Actions → Android build → Run workflow* additionally builds a release APK and runs emulator UI tests.

## Release signing

Nothing secret is committed. Either create `keystore.properties` (git-ignored) in the project root:

```
storeFile=/absolute/path/release.jks
storePassword=…
keyAlias=…
keyPassword=…
```

or set `DF_KEYSTORE_PATH`, `DF_KEYSTORE_PASSWORD`, `DF_KEY_ALIAS`, `DF_KEY_PASSWORD`. For CI, add repository secrets `DF_KEYSTORE_BASE64` (base64 of the .jks), `DF_KEYSTORE_PASSWORD`, `DF_KEY_ALIAS`, `DF_KEY_PASSWORD`. Without them, `assembleRelease` produces an unsigned, minified APK.

## Project layout

```
app/src/main/java/com/dailyfocus/app/
  DailyFocusApp.kt            Hilt application; seeds classifications, reconciles state, schedules backups
  core/TimeSource.kt          clock abstraction + time formatting
  data/db/                    Room entities, DAOs, AppDatabase
  data/settings/              AppSettings (all preferences) + DataStore repository
  data/repo/                  TaskRepository (CRUD, scheduling, templates, recurrence, gym), ReportRepository
  domain/                     pure logic: TimeAccounting, TimerMath, Scheduler, Recurrence, Streaks, ColorUtils
  engine/DayEngine.kt         the execution state machine (day, task, Pomodoro, breaks, workouts, idle, summaries, streaks)
  service/                    notifications, alarms, foreground service, broadcast receivers
  backup/BackupManager.kt     JSON export/import, auto-backup worker, resets
  ui/                         Compose screens, theme, components, MainViewModel
app/src/test/                 JVM unit tests + Robolectric engine/backup tests
app/src/androidTest/          Compose UI + DAO instrumented tests
docs/                         architecture, database schema, testing, limitations, JSON backup example
```

Read `docs/ARCHITECTURE.md` first.
