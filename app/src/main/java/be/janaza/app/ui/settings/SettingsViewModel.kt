package be.janaza.app.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import be.janaza.app.domain.model.AppSettings
import be.janaza.app.domain.model.Source
import be.janaza.app.domain.model.ThemeMode
import be.janaza.app.domain.repository.ContentRepository
import be.janaza.app.domain.repository.CrashReporter
import be.janaza.app.domain.repository.JourneyRepository
import be.janaza.app.domain.repository.SettingsRepository
import be.janaza.app.ui.common.whileVisible
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel
    @Inject
    constructor(
        private val settingsRepository: SettingsRepository,
        private val journeys: JourneyRepository,
        content: ContentRepository,
        crashReporter: CrashReporter,
    ) : ViewModel() {
        val settings: StateFlow<AppSettings> =
            settingsRepository.settings.stateIn(viewModelScope, whileVisible, AppSettings())

        val sources: StateFlow<List<Source>> =
            flow { emit(content.guide().sources) }.stateIn(viewModelScope, whileVisible, emptyList())

        val crashReportsAvailable: Boolean = crashReporter.available

        fun setTheme(theme: ThemeMode) {
            viewModelScope.launch { settingsRepository.setTheme(theme) }
        }

        fun setCrashReports(enabled: Boolean) {
            viewModelScope.launch { settingsRepository.setCrashReports(enabled) }
        }

        /** Efface les réponses, les cases et les prénoms, puis prévient l'écran. */
        fun eraseJourney(onErased: () -> Unit) {
            viewModelScope.launch {
                journeys.clear()
                onErased()
            }
        }
    }
