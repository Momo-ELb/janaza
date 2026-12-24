package be.janaza.app.ui.start

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import be.janaza.app.domain.model.BurialPlan
import be.janaza.app.domain.model.DeathPlace
import be.janaza.app.domain.model.Region
import be.janaza.app.domain.model.Situation
import be.janaza.app.domain.repository.JourneyRepository
import be.janaza.app.ui.navigation.StartRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class StartQuestion { PLACE, REGION, BURIAL }

data class StartUiState(
    val question: StartQuestion = StartQuestion.PLACE,
    val place: DeathPlace? = null,
    val region: Region? = null,
    val burial: BurialPlan? = null,
    /** Vrai quand la famille modifie des réponses déjà données. */
    val editing: Boolean = false,
    /** Vrai une fois les réponses enregistrées : l'écran peut se fermer. */
    val finished: Boolean = false,
)

@HiltViewModel
class StartViewModel
    @Inject
    constructor(
        private val savedState: SavedStateHandle,
        private val journeys: JourneyRepository,
    ) : ViewModel() {
        private val firstQuestion: StartQuestion =
            savedState.get<String>(StartRoute::question.name)?.let(StartQuestion::valueOf) ?: StartQuestion.PLACE

        private val mutableState =
            MutableStateFlow(
                StartUiState(
                    question = savedState[CURRENT] ?: firstQuestion,
                    place = savedState[PLACE],
                    region = savedState[REGION],
                    editing = savedState[StartRoute::editing.name] ?: false,
                ),
            )
        val state: StateFlow<StartUiState> = mutableState.asStateFlow()

        init {
            if (state.value.editing) viewModelScope.launch { fillPreviousAnswers() }
        }

        fun choosePlace(place: DeathPlace) {
            savedState[PLACE] = place
            mutableState.update { it.copy(place = place) }
            show(StartQuestion.REGION)
        }

        fun chooseRegion(region: Region) {
            savedState[REGION] = region
            mutableState.update { it.copy(region = region) }
            show(StartQuestion.BURIAL)
        }

        fun chooseBurial(burial: BurialPlan) {
            val answers = state.value
            val place = answers.place ?: return show(StartQuestion.PLACE)
            val region = answers.region ?: return show(StartQuestion.REGION)
            mutableState.update { it.copy(burial = burial) }
            viewModelScope.launch {
                journeys.setSituation(Situation(place, region, burial))
                mutableState.update { it.copy(finished = true) }
            }
        }

        /** Revient à la question précédente. Faux s'il n'y en a pas : l'écran se ferme alors. */
        fun back(): Boolean {
            val current = state.value.question
            if (current.ordinal <= firstQuestion.ordinal) return false
            show(StartQuestion.entries[current.ordinal - 1])
            return true
        }

        private fun show(question: StartQuestion) {
            savedState[CURRENT] = question
            mutableState.update { it.copy(question = question) }
        }

        private suspend fun fillPreviousAnswers() {
            val previous = journeys.journey.first().situation ?: return
            mutableState.update {
                it.copy(
                    place = it.place ?: previous.place,
                    region = it.region ?: previous.region,
                    burial = it.burial ?: previous.burial,
                )
            }
        }

        private companion object {
            const val CURRENT = "currentQuestion"
            const val PLACE = "place"
            const val REGION = "region"
        }
    }
