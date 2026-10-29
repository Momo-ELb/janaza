package be.mazipro.janaza.shared.ui.entry

import androidx.lifecycle.ViewModel
import be.mazipro.janaza.shared.domain.journey.Destination
import be.mazipro.janaza.shared.domain.journey.JourneyAnswers
import be.mazipro.janaza.shared.domain.journey.PlaceOfDeath
import be.mazipro.janaza.shared.domain.journey.Region
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** State of the entry screen (A1): the answers chosen so far. */
data class EntryState(
    val region: Region? = null,
    val placeOfDeath: PlaceOfDeath? = null,
    val destination: Destination? = null,
) {
    /** The answers once both questions are answered, `null` before. */
    val answers: JourneyAnswers?
        get() =
            if (region != null && placeOfDeath != null && destination != null) {
                JourneyAnswers(region, placeOfDeath, destination)
            } else {
                null
            }
}

/** What the person does on the entry screen. */
sealed interface EntryIntent {
    data class ChooseRegion(
        val region: Region,
    ) : EntryIntent

    data class ChoosePlace(
        val placeOfDeath: PlaceOfDeath,
    ) : EntryIntent

    data class ChooseDestination(
        val destination: Destination,
    ) : EntryIntent
}

/**
 * Entry screen of the 72-hour journey (A1), MVI: one state, intents in.
 *
 * The answers stay in memory on the phone (N6); nothing is sent anywhere.
 */
class EntryViewModel : ViewModel() {
    private val mutableState = MutableStateFlow(EntryState())
    val state: StateFlow<EntryState> = mutableState.asStateFlow()

    fun onIntent(intent: EntryIntent) {
        mutableState.update { state ->
            when (intent) {
                is EntryIntent.ChooseRegion -> state.copy(region = intent.region)
                is EntryIntent.ChoosePlace -> state.copy(placeOfDeath = intent.placeOfDeath)
                is EntryIntent.ChooseDestination -> state.copy(destination = intent.destination)
            }
        }
    }
}
