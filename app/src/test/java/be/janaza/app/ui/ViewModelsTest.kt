package be.janaza.app.ui

import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import be.janaza.app.MainUiState
import be.janaza.app.MainViewModel
import be.janaza.app.domain.HOME_BRUSSELS_BELGIUM
import be.janaza.app.domain.HOSPITAL_FLANDERS_TURKEY
import be.janaza.app.domain.VERIFIED_ON
import be.janaza.app.domain.model.BurialPlan
import be.janaza.app.domain.model.ContactCategory
import be.janaza.app.domain.model.DeathPlace
import be.janaza.app.domain.model.Journey
import be.janaza.app.domain.model.Progress
import be.janaza.app.domain.model.Region
import be.janaza.app.domain.model.Situation
import be.janaza.app.domain.model.ThemeMode
import be.janaza.app.domain.usecase.BuildGuide
import be.janaza.app.domain.usecase.BuildShareText
import be.janaza.app.domain.usecase.ListDocuments
import be.janaza.app.domain.usecase.ObserveGuide
import be.janaza.app.domain.usecase.SearchContacts
import be.janaza.app.domain.usecase.ShareLabels
import be.janaza.app.ui.contacts.ContactViewModel
import be.janaza.app.ui.contacts.ContactsViewModel
import be.janaza.app.ui.documents.DocumentsViewModel
import be.janaza.app.ui.guide.GuideViewModel
import be.janaza.app.ui.settings.SettingsViewModel
import be.janaza.app.ui.start.StartQuestion
import be.janaza.app.ui.start.StartViewModel
import be.janaza.app.ui.step.StepViewModel
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneOffset

class ViewModelsTest {
    @get:Rule
    val main = MainDispatcherRule()

    private val journeys = FakeJourneys(Journey(HOME_BRUSSELS_BELGIUM))

    private fun observeGuide() = ObserveGuide(FakeContent(), journeys, BuildGuide())

    private fun clockOn(date: LocalDate) = Clock.fixed(date.atStartOfDay().toInstant(ZoneOffset.UTC), ZoneOffset.UTC)

    @Test
    fun `main opens on the questions, then on the guide`() =
        runTest {
            journeys.clear()
            val settings = FakeSettings()
            MainViewModel(journeys, settings).state.test {
                assertEquals(MainUiState(ready = true, hasSituation = false), expectMostRecentItem())
                journeys.setSituation(HOME_BRUSSELS_BELGIUM)
                assertTrue(awaitItem().hasSituation)
                settings.setTheme(ThemeMode.DARK)
                assertEquals(ThemeMode.DARK, awaitItem().theme)
            }
        }

    @Test
    fun `start asks three questions then saves the answers`() =
        runTest {
            journeys.clear()
            val start = StartViewModel(SavedStateHandle(), journeys)
            assertEquals(StartQuestion.PLACE, start.state.value.question)
            start.choosePlace(DeathPlace.CARE_HOME)
            assertEquals(StartQuestion.REGION, start.state.value.question)
            start.chooseRegion(Region.WALLONIA)
            assertEquals(StartQuestion.BURIAL, start.state.value.question)
            assertFalse(start.state.value.finished)
            start.chooseBurial(BurialPlan.MOROCCO)
            assertTrue(start.state.value.finished)
            assertEquals(
                Situation(DeathPlace.CARE_HOME, Region.WALLONIA, BurialPlan.MOROCCO),
                journeys.journey.value.situation,
            )
        }

    @Test
    fun `start goes back one question at a time`() {
        val start = StartViewModel(SavedStateHandle(), journeys)
        assertFalse(start.back())
        start.choosePlace(DeathPlace.HOME)
        start.chooseRegion(Region.BRUSSELS)
        assertTrue(start.back())
        assertEquals(StartQuestion.REGION, start.state.value.question)
        assertTrue(start.back())
        assertEquals(StartQuestion.PLACE, start.state.value.question)
        assertFalse(start.back())
    }

    @Test
    fun `start survives when Android closes the app`() {
        val saved = SavedStateHandle()
        StartViewModel(saved, journeys).choosePlace(DeathPlace.HOSPITAL)
        val restored = StartViewModel(saved, journeys).state.value
        assertEquals(StartQuestion.REGION, restored.question)
        assertEquals(DeathPlace.HOSPITAL, restored.place)
    }

    @Test
    fun `editing shows the previous answers and can open on one question`() {
        val saved = SavedStateHandle(mapOf("editing" to true, "question" to "BURIAL"))
        val start = StartViewModel(saved, journeys)
        assertEquals(StartQuestion.BURIAL, start.state.value.question)
        assertEquals(BurialPlan.BELGIUM, start.state.value.burial)
        assertFalse(start.back())
        start.chooseBurial(BurialPlan.TURKEY)
        assertEquals(HOME_BRUSSELS_BELGIUM.copy(burial = BurialPlan.TURKEY), journeys.journey.value.situation)
    }

    @Test
    fun `guide warns only when the information is old`() =
        runTest {
            GuideViewModel(observeGuide(), BuildShareText(), clockOn(VERIFIED_ON)).state.test {
                val state = expectMostRecentItem()
                assertEquals("doctor", state.guide?.next?.id)
                assertFalse(state.informationIsOld)
            }
            GuideViewModel(observeGuide(), BuildShareText(), clockOn(VERIFIED_ON.plusYears(1))).state.test {
                assertTrue(expectMostRecentItem().informationIsOld)
            }
        }

    @Test
    fun `guide shares nothing before it is loaded, then the list`() =
        runTest {
            val guide = GuideViewModel(observeGuide(), BuildShareText(), clockOn(VERIFIED_ON))
            val labels = ShareLabels("Démarches", "Fait", "À faire", "Fin")
            assertNull(guide.shareText("fr", labels))
            guide.state.test {
                expectMostRecentItem()
                assertTrue(guide.shareText("fr", labels)!!.contains("• Appeler un médecin"))
            }
        }

    @Test
    fun `step keeps its state, its documents and its name`() =
        runTest {
            val step = StepViewModel(SavedStateHandle(mapOf("stepId" to "declare")), observeGuide(), journeys)
            step.state.test {
                assertFalse(expectMostRecentItem().step!!.done)
                step.setDone(true)
                assertTrue(awaitItem().step!!.done)
                step.setDocumentChecked("card", true)
                assertTrue(awaitItem().step!!.documents.first { it.document.id == "card" }.checked)
                step.assign("Prénom Fictif")
                val named = awaitItem()
                assertEquals("Prénom Fictif", named.step!!.assignee)
                assertEquals(listOf("Prénom Fictif"), named.names)
            }
        }

    @Test
    fun `step closes when a new answer removes it from the guide`() =
        runTest {
            journeys.setSituation(HOSPITAL_FLANDERS_TURKEY)
            val step = StepViewModel(SavedStateHandle(mapOf("stepId" to "consulate")), observeGuide(), journeys)
            step.state.test {
                assertFalse(expectMostRecentItem().gone)
                journeys.setSituation(HOME_BRUSSELS_BELGIUM)
                assertTrue(awaitItem().gone)
            }
        }

    @Test
    fun `documents follow the boxes ticked elsewhere`() =
        runTest {
            val documents = DocumentsViewModel(observeGuide(), ListDocuments(), journeys)
            documents.state.test {
                assertFalse(expectMostRecentItem()!!.gather.single().checked)
                documents.setChecked("card", true)
                assertTrue(awaitItem()!!.gather.single().checked)
                assertEquals(Progress(checkedDocuments = setOf("card")), journeys.journey.value.progress)
            }
        }

    @Test
    fun `contacts open filtered from a step and the filter can be removed`() =
        runTest {
            journeys.setSituation(HOSPITAL_FLANDERS_TURKEY)
            val saved = SavedStateHandle(mapOf("category" to "CONSULATE", "country" to "TR"))
            val contacts = ContactsViewModel(saved, FakeContent(), journeys, SearchContacts())
            contacts.state.test {
                val opened = expectMostRecentItem()
                assertEquals(ContactCategory.CONSULATE, opened.category)
                assertEquals(listOf("consulate-antwerp"), opened.contacts.map { it.id })
                contacts.show(ContactCategory.CONSULATE)
                assertEquals(listOf("consulate-antwerp", "consulate-liege"), expectMostRecentItem().contacts.map { it.id })
                contacts.show(null)
                assertEquals(4, expectMostRecentItem().contacts.size)
                contacts.search("evere")
                assertEquals(listOf("cemetery-brussels"), expectMostRecentItem().contacts.map { it.id })
            }
        }

    @Test
    fun `contact shows its details`() =
        runTest {
            ContactViewModel(SavedStateHandle(mapOf("contactId" to "consulate-liege")), FakeContent()).state.test {
                val state = expectMostRecentItem()
                assertEquals("Liège", state.contact?.city)
                assertEquals(VERIFIED_ON, state.verifiedOn)
            }
        }

    @Test
    fun `settings change the theme, the crash reports and erase the journey`() =
        runTest {
            val stored = FakeSettings()
            val settings = SettingsViewModel(stored, journeys, FakeContent(), FakeCrashReporter())
            settings.setTheme(ThemeMode.LIGHT)
            settings.setCrashReports(true)
            assertEquals(ThemeMode.LIGHT, stored.settings.value.theme)
            assertTrue(stored.settings.value.crashReports)

            var erased = false
            settings.eraseJourney { erased = true }
            assertTrue(erased)
            assertEquals(Journey(), journeys.journey.value)
        }
}
