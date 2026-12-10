package com.dailyfocus.app.di

import android.content.Context
import androidx.room.Room
import com.dailyfocus.app.backup.BackupManager
import com.dailyfocus.app.core.SystemTimeSource
import com.dailyfocus.app.core.TimeSource
import com.dailyfocus.app.data.db.AppDatabase
import com.dailyfocus.app.data.repo.ReportRepository
import com.dailyfocus.app.data.repo.TaskRepository
import com.dailyfocus.app.data.settings.SettingsRepository
import com.dailyfocus.app.data.settings.SettingsStore
import com.dailyfocus.app.engine.DayEngine
import com.dailyfocus.app.engine.EngineEffects
import com.dailyfocus.app.service.AlarmScheduler
import com.dailyfocus.app.service.AndroidEffects
import com.dailyfocus.app.service.Notifier
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppModule {
    @Provides @Singleton
    fun database(@ApplicationContext c: Context): AppDatabase =
        Room.databaseBuilder(c, AppDatabase::class.java, AppDatabase.NAME)
            .addMigrations(*AppDatabase.MIGRATIONS)
            .build()

    @Provides @Singleton fun time(): TimeSource = SystemTimeSource()
    @Provides @Singleton fun settings(@ApplicationContext c: Context): SettingsStore = SettingsRepository(c)
    @Provides @Singleton fun scope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @Provides @Singleton fun notifier(@ApplicationContext c: Context, db: AppDatabase, t: TimeSource) = Notifier(c, db, t)
    @Provides @Singleton fun alarms(@ApplicationContext c: Context, db: AppDatabase, s: SettingsStore, t: TimeSource) = AlarmScheduler(c, db, s, t)
    @Provides @Singleton fun sound(scope: CoroutineScope) = com.dailyfocus.app.service.FocusSoundPlayer(scope)
    @Provides @Singleton fun guard(@ApplicationContext c: Context, scope: CoroutineScope) = com.dailyfocus.app.service.FocusGuard(c, scope)
    @Provides @Singleton fun effects(
        @ApplicationContext c: Context, a: AlarmScheduler, n: Notifier,
        s: com.dailyfocus.app.service.FocusSoundPlayer, g: com.dailyfocus.app.service.FocusGuard,
    ): EngineEffects = AndroidEffects(c, a, n, s, g)
    @Provides @Singleton fun extras(@ApplicationContext c: Context, db: AppDatabase, s: SettingsStore, t: TimeSource) = com.dailyfocus.app.data.repo.ExtrasRepository(c, db, s, t)
    @Provides @Singleton fun engine(db: AppDatabase, s: SettingsStore, t: TimeSource, e: EngineEffects) = DayEngine(db, s, t, e)
    @Provides @Singleton fun tasks(db: AppDatabase, s: SettingsStore, t: TimeSource, a: AlarmScheduler) = TaskRepository(db, s, t, a)
    @Provides @Singleton fun reports(db: AppDatabase, t: TimeSource) = ReportRepository(db, t)
    @Provides @Singleton fun backup(@ApplicationContext c: Context, db: AppDatabase, s: SettingsStore, e: DayEngine, a: AlarmScheduler, t: TimeSource) = BackupManager(c, db, s, e, a, t)
}
