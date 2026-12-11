package com.dailyfocus.app

import android.app.Application
import com.dailyfocus.app.backup.BackupManager
import com.dailyfocus.app.core.TimeSource
import com.dailyfocus.app.data.db.AppDatabase
import com.dailyfocus.app.data.db.DefaultClassifications
import com.dailyfocus.app.data.settings.SettingsStore
import com.dailyfocus.app.engine.DayEngine
import com.dailyfocus.app.service.AlarmScheduler
import com.dailyfocus.app.service.Notifier
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltAndroidApp
class DailyFocusApp : Application() {
    @Inject lateinit var db: AppDatabase
    @Inject lateinit var engine: DayEngine
    @Inject lateinit var notifier: Notifier
    @Inject lateinit var alarms: AlarmScheduler
    @Inject lateinit var settings: SettingsStore
    @Inject lateinit var time: TimeSource
    @Inject lateinit var scope: CoroutineScope

    override fun onCreate() {
        super.onCreate()
        notifier.createChannels()
        notifier.cleanupChannels()
        scope.launch {
            if (db.classifications().count() == 0) db.classifications().upsertAll(DefaultClassifications.all(time.now()))
            // Restore and reconcile persisted timer/day state after process death or force-stop.
            engine.reconcile()
            alarms.sync()
            com.dailyfocus.app.service.AppShortcuts.publish(this@DailyFocusApp)
        }
        scope.launch {
            settings.settings.map { it.features.autoBackup to it.backup.frequencyHours }.distinctUntilChanged().collect { (on, hours) ->
                BackupManager.schedule(this@DailyFocusApp, on, hours)
            }
        }
    }
}
