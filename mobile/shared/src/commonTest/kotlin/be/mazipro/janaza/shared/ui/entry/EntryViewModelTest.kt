package be.mazipro.janaza.shared.ui.entry

import be.mazipro.janaza.shared.domain.journey.Destination
import be.mazipro.janaza.shared.domain.journey.JourneyAnswers
import be.mazipro.janaza.shared.domain.journey.PlaceOfDeath
import be.mazipro.janaza.shared.domain.journey.Region
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class EntryViewModelTest {
    @Test
    fun `A1 starts with no answer`() {
        val viewModel = EntryViewModel()

        assertEquals(EntryState(), viewModel.state.value)
        assertNull(viewModel.state.value.answers)
    }

    @Test
    fun `A1 gives no answers while a question is still open`() {
        val viewModel = EntryViewModel()

        viewModel.onIntent(EntryIntent.ChooseRegion(Region.BRUSSELS))
        viewModel.onIntent(EntryIntent.ChooseDestination(Destination.UNDECIDED))

        assertNull(viewModel.state.value.answers)
    }

    @Test
    fun `A1 gives the answers once region, place and destination are chosen`() {
        val viewModel = EntryViewModel()

        viewModel.onIntent(EntryIntent.ChooseRegion(Region.FLANDERS))
        viewModel.onIntent(EntryIntent.ChoosePlace(PlaceOfDeath.HOME))
        viewModel.onIntent(EntryIntent.ChooseDestination(Destination.REPATRIATION_TURKEY))

        assertEquals(
            JourneyAnswers(Region.FLANDERS, PlaceOfDeath.HOME, Destination.REPATRIATION_TURKEY),
            viewModel.state.value.answers,
        )
    }

    @Test
    fun `A1 a new choice replaces the previous one of the same question only`() {
        val viewModel = EntryViewModel()
        viewModel.onIntent(EntryIntent.ChooseRegion(Region.BRUSSELS))
        viewModel.onIntent(EntryIntent.ChoosePlace(PlaceOfDeath.HOSPITAL))
        viewModel.onIntent(EntryIntent.ChooseDestination(Destination.BURIAL_BELGIUM))

        viewModel.onIntent(EntryIntent.ChooseDestination(Destination.UNDECIDED))
        viewModel.onIntent(EntryIntent.ChooseRegion(Region.WALLONIA))

        assertEquals(
            EntryState(Region.WALLONIA, PlaceOfDeath.HOSPITAL, Destination.UNDECIDED),
            viewModel.state.value,
        )
    }
}
