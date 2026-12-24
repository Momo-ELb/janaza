package be.janaza.app.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import be.janaza.app.data.journey.StoredJourneyRepository
import be.janaza.app.data.settings.StoredSettingsRepository
import be.janaza.app.domain.HOME_BRUSSELS_BELGIUM
import be.janaza.app.domain.HOSPITAL_FLANDERS_TURKEY
import be.janaza.app.domain.model.AppSettings
import be.janaza.app.domain.model.Journey
import be.janaza.app.domain.model.ThemeMode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Écrit et relit de vrais fichiers DataStore. */
class StoredRepositoriesTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val scope = TestScope(UnconfinedTestDispatcher())

    private fun TestScope.store(name: String) =
        PreferenceDataStoreFactory.create(scope = backgroundScope) { File(folder.root, "$name.preferences_pb") }

    @Test
    fun `starts without answers`() =
        scope.runTest {
            assertEquals(Journey(), StoredJourneyRepository(store("journey")).journey.first())
        }

    @Test
    fun `keeps the answers and replaces them`() =
        scope.runTest {
            val journeys = StoredJourneyRepository(store("journey"))
            journeys.setSituation(HOME_BRUSSELS_BELGIUM)
            assertEquals(HOME_BRUSSELS_BELGIUM, journeys.journey.first().situation)
            journeys.setSituation(HOSPITAL_FLANDERS_TURKEY)
            assertEquals(HOSPITAL_FLANDERS_TURKEY, journeys.journey.first().situation)
        }

    @Test
    fun `ticks and unticks steps and documents`() =
        scope.runTest {
            val journeys = StoredJourneyRepository(store("journey"))
            journeys.setStepDone("doctor", true)
            journeys.setStepDone("declare", true)
            journeys.setStepDone("doctor", false)
            journeys.setDocumentChecked("card", true)
            val progress = journeys.journey.first().progress
            assertEquals(setOf("declare"), progress.doneSteps)
            assertEquals(setOf("card"), progress.checkedDocuments)
        }

    @Test
    fun `keeps a trimmed name and removes it`() =
        scope.runTest {
            val journeys = StoredJourneyRepository(store("journey"))
            journeys.assign("declare", "  Prénom Fictif ")
            assertEquals(mapOf("declare" to "Prénom Fictif"), journeys.journey.first().progress.assignees)
            journeys.assign("declare", "   ")
            assertEquals(emptyMap<String, String>(), journeys.journey.first().progress.assignees)
        }

    @Test
    fun `erases everything`() =
        scope.runTest {
            val journeys = StoredJourneyRepository(store("journey"))
            journeys.setSituation(HOME_BRUSSELS_BELGIUM)
            journeys.setStepDone("doctor", true)
            journeys.assign("doctor", "Prénom Fictif")
            journeys.clear()
            assertEquals(Journey(), journeys.journey.first())
        }

    @Test
    fun `an unknown stored answer asks the questions again`() =
        scope.runTest {
            val store = store("journey")
            val journeys = StoredJourneyRepository(store)
            journeys.setSituation(HOME_BRUSSELS_BELGIUM)
            store.edit { it[stringPreferencesKey("region")] = "MARS" }
            assertNull(journeys.journey.first().situation)
        }

    @Test
    fun `settings start with the phone's theme and without crash reports`() =
        scope.runTest {
            val settings = StoredSettingsRepository(store("settings"))
            assertEquals(AppSettings(ThemeMode.SYSTEM, crashReports = false), settings.settings.first())
            settings.setTheme(ThemeMode.DARK)
            settings.setCrashReports(true)
            assertEquals(AppSettings(ThemeMode.DARK, crashReports = true), settings.settings.first())
        }
}
