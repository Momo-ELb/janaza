package be.janaza.app.ui.guide

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import be.janaza.app.domain.ContentAge
import be.janaza.app.domain.model.PersonalGuide
import be.janaza.app.domain.usecase.BuildShareText
import be.janaza.app.domain.usecase.ObserveGuide
import be.janaza.app.domain.usecase.ShareLabels
import be.janaza.app.ui.common.whileVisible
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import java.time.Clock
import java.time.LocalDate
import javax.inject.Inject

data class GuideUiState(
    val guide: PersonalGuide? = null,
    val informationIsOld: Boolean = false,
)

@HiltViewModel
class GuideViewModel
    @Inject
    constructor(
        observeGuide: ObserveGuide,
        private val buildShareText: BuildShareText,
        clock: Clock,
    ) : ViewModel() {
        val state: StateFlow<GuideUiState> =
            observeGuide()
                .filterNotNull()
                .map { GuideUiState(it, ContentAge.isOld(it.verifiedOn, LocalDate.now(clock))) }
                .stateIn(viewModelScope, whileVisible, GuideUiState())

        fun shareText(
            language: String,
            labels: ShareLabels,
        ): String? = state.value.guide?.let { buildShareText(it, language, labels) }
    }
