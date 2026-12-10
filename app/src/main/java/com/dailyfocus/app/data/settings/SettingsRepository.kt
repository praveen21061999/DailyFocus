package com.dailyfocus.app.data.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import java.io.IOException

private val Context.settingsStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

val SettingsJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    coerceInputValues = true
}

interface SettingsStore {
    val settings: Flow<AppSettings>
    suspend fun current(): AppSettings
    suspend fun update(transform: (AppSettings) -> AppSettings)
    suspend fun replace(settings: AppSettings)
}

class SettingsRepository(context: Context) : SettingsStore {
    private val store = context.applicationContext.settingsStore
    private val key = stringPreferencesKey("settings_json")

    override val settings: Flow<AppSettings> = store.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .map { prefs -> decode(prefs[key]) }

    override suspend fun current(): AppSettings = settings.first()

    override suspend fun update(transform: (AppSettings) -> AppSettings) {
        store.edit { prefs ->
            val next = transform(decode(prefs[key]))
            prefs[key] = SettingsJson.encodeToString(AppSettings.serializer(), sanitize(next))
        }
    }

    override suspend fun replace(settings: AppSettings) = update { settings }

    companion object {
        fun decode(raw: String?): AppSettings =
            if (raw.isNullOrBlank()) AppSettings()
            else runCatching { SettingsJson.decodeFromString(AppSettings.serializer(), raw) }.getOrElse { AppSettings() }

        fun sanitize(s: AppSettings): AppSettings {
            val t = s.timer
            val widgets = (s.dashboard.widgets.filter { it.id in DashboardWidgets.labels } +
                DashboardWidgets.default.filter { d -> s.dashboard.widgets.none { it.id == d.id } })
                .distinctBy { it.id }
            return s.copy(
                profile = if (s.profile.appName == "Daily Focus") s.profile.copy(appName = "Kairo") else s.profile,
                features = s.features.normalized(),
                timer = t.copy(
                    focusMin = t.focusMin.coerceIn(1, 240),
                    shortBreakMin = t.shortBreakMin.coerceIn(1, 120),
                    longBreakMin = t.longBreakMin.coerceIn(1, 180),
                    longBreakEvery = t.longBreakEvery.coerceIn(1, 12),
                ),
                schedule = s.schedule.copy(
                    dayStartMin = s.schedule.dayStartMin.coerceIn(0, 1439),
                    dayEndMin = s.schedule.dayEndMin.coerceIn(1, 2879),
                    slotMinutes = s.schedule.slotMinutes.coerceIn(1, 60),
                ),
                appearance = s.appearance.copy(
                    fontScale = s.appearance.fontScale.coerceIn(0.8f, 1.5f),
                    cornerRadius = s.appearance.cornerRadius.coerceIn(0, 32),
                    spacing = s.appearance.spacing.coerceIn(4, 24),
                ),
                dashboard = s.dashboard.copy(widgets = widgets),
                notifications = s.notifications.copy(
                    idleThresholdMin = s.notifications.idleThresholdMin.coerceIn(1, 600),
                    snoozeMin = s.notifications.snoozeMin.coerceIn(1, 240),
                ),
                backup = s.backup.copy(retention = s.backup.retention.coerceIn(1, 60), frequencyHours = s.backup.frequencyHours.coerceIn(1, 24 * 30)),
            )
        }
    }
}

/** In-memory store for tests. */
class InMemorySettingsStore(initial: AppSettings = AppSettings()) : SettingsStore {
    private val state = kotlinx.coroutines.flow.MutableStateFlow(initial)
    override val settings: Flow<AppSettings> = state
    override suspend fun current() = state.value
    override suspend fun update(transform: (AppSettings) -> AppSettings) { state.value = SettingsRepository.sanitize(transform(state.value)) }
    override suspend fun replace(settings: AppSettings) = update { settings }
}
