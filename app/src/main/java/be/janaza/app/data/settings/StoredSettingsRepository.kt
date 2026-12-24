package be.janaza.app.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import be.janaza.app.di.SettingsStore
import be.janaza.app.domain.model.AppSettings
import be.janaza.app.domain.model.ThemeMode
import be.janaza.app.domain.repository.SettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class StoredSettingsRepository
    @Inject
    constructor(
        @param:SettingsStore private val store: DataStore<Preferences>,
    ) : SettingsRepository {
        override val settings: Flow<AppSettings> =
            store.data.map { preferences ->
                AppSettings(
                    theme = ThemeMode.entries.firstOrNull { it.name == preferences[THEME] } ?: ThemeMode.SYSTEM,
                    crashReports = preferences[CRASH_REPORTS] ?: false,
                )
            }

        override suspend fun setTheme(theme: ThemeMode) {
            store.edit { it[THEME] = theme.name }
        }

        override suspend fun setCrashReports(enabled: Boolean) {
            store.edit { it[CRASH_REPORTS] = enabled }
        }

        private companion object {
            val THEME = stringPreferencesKey("theme")
            val CRASH_REPORTS = booleanPreferencesKey("crash_reports")
        }
    }
