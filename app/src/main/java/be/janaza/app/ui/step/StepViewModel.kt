package be.janaza.app.ui.step

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import be.janaza.app.domain.model.PersonalStep
import be.janaza.app.domain.repository.JourneyRepository
import be.janaza.app.domain.usecase.ObserveGuide
import be.janaza.app.ui.common.whileVisible
import be.janaza.app.ui.navigation.StepRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import javax.inject.Inject

data class StepUiState(
    val step: PersonalStep? = null,
    val verifiedOn: LocalDate? = null,
    /** Prénoms déjà utilisés pour d'autres étapes. */
    val names: List<String> = emptyList(),
    /** Vrai quand l'étape ne fait plus partie du guide, après un changement de réponse. */
    val gone: Boolean = false,
)

@HiltViewModel
class StepViewModel
    @Inject
    constructor(
        savedState: SavedStateHandle,
        observeGuide: ObserveGuide,
        private val journeys: JourneyRepository,
    ) : ViewModel() {
        private val stepId: String = checkNotNull(savedState[StepRoute::stepId.name])

        val state: StateFlow<StepUiState> =
            observeGuide()
                .map { guide ->
                    val step = guide?.step(stepId)
                    StepUiState(
                        step = step,
                        verifiedOn = guide?.verifiedOn,
                        names = guide?.steps.orEmpty().mapNotNull { it.assignee }.distinct(),
                        gone = step == null,
                    )
                }.stateIn(viewModelScope, whileVisible, StepUiState())

        fun setDone(done: Boolean) {
            viewModelScope.launch { journeys.setStepDone(stepId, done) }
        }

        fun setDocumentChecked(
            documentId: String,
            checked: Boolean,
        ) {
            viewModelScope.launch { journeys.setDocumentChecked(documentId, checked) }
        }

        fun assign(name: String?) {
            viewModelScope.launch { journeys.assign(stepId, name) }
        }
    }
