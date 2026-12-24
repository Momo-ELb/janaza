package be.janaza.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import be.janaza.app.domain.model.ThemeMode
import be.janaza.app.domain.repository.JourneyRepository
import be.janaza.app.domain.repository.SettingsRepository
import be.janaza.app.ui.common.whileVisible
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

data class MainUiState(
    /** Faux pendant la lecture du téléphone : rien ne s'affiche avant de savoir où ouvrir l'app. */
    val ready: Boolean = false,
    val hasSituation: Boolean = false,
    val theme: ThemeMode = ThemeMode.SYSTEM,
)

@HiltViewModel
class MainViewModel
    @Inject
    constructor(
        journeys: JourneyRepository,
        settings: SettingsRepository,
    ) : ViewModel() {
        val state: StateFlow<MainUiState> =
            combine(journeys.journey, settings.settings) { journey, appSettings ->
                MainUiState(
                    ready = true,
                    hasSituation = journey.situation != null,
                    theme = appSettings.theme,
                )
            }.stateIn(viewModelScope, whileVisible, MainUiState())
    }
