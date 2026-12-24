package be.janaza.app.spec

import android.content.Intent
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import be.janaza.app.MainActivity
import be.janaza.app.R
import be.janaza.app.domain.repository.JourneyRepository
import be.janaza.app.testing.AppRobot
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import javax.inject.Inject

/**
 * Ce que le milestone 1 promet à une famille, vérifié dans l'app complète (vrai contenu, vrai stockage).
 * Chaque test est une règle de docs/MILESTONES.md.
 */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
class FirstMilestoneSpec {
    @get:Rule(order = 0)
    val hilt = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    @Inject
    lateinit var journeys: JourneyRepository

    private val robot by lazy { AppRobot(compose, compose.activity) }

    @Before
    fun inject() = hilt.inject()

    private fun nextIntent(): Intent = shadowOf(compose.activity).nextStartedActivity

    @Test
    fun `S1 - after three answers, one tap prepares the call to the doctor on duty`() {
        robot.answer(R.string.place_home, R.string.region_brussels, R.string.burial_belgium)
        robot.sees(R.string.guide_now)
        robot.sees("Appeler un médecin pour constater le décès")
        robot.tap("1733")
        val intent = nextIntent()
        // ACTION_DIAL : le numéro est composé, la personne appuie elle-même sur « Appeler ».
        assertEquals(Intent.ACTION_DIAL, intent.action)
        assertEquals("tel:1733", intent.dataString)
    }

    @Test
    fun `S2 - a phone number can be reached before any answer`() {
        robot.tap(R.string.start_call_first)
        robot.scrollContactsTo("Médecin de garde")
        robot.tapIcon(R.string.back)
        robot.sees(R.string.start_place_title)
    }

    @Test
    fun `S3 - a finished step gives way to the next one, even after closing the screen`() {
        robot.answer(R.string.place_hospital, R.string.region_wallonia, R.string.burial_belgium)
        robot.openStep("Voir avec l’hôpital")
        robot.tap(R.string.step_mark_done)
        robot.sees(R.string.step_mark_todo)
        robot.tapIcon(R.string.back)
        robot.sees("Chercher une assurance ou un fonds funéraire")
        compose.activityRule.scenario.recreate()
        robot.sees("Chercher une assurance ou un fonds funéraire")
        robot.openStep("Voir avec l’hôpital")
        robot.sees(R.string.step_mark_todo)
    }

    @Test
    fun `S4 - a document ticked in a step is ticked in the documents list`() {
        robot.answer(R.string.place_home, R.string.region_flanders, R.string.burial_belgium)
        robot.openStep("Choisir une pompe funèbre")
        robot.scrollAndTap("Carte d’identité de la personne décédée")
        robot.tapIcon(R.string.back)
        robot.openStep("Déclarer le décès")
        robot.isTicked("Carte d’identité de la personne décédée")
        robot.tapIcon(R.string.back)
        robot.tap(R.string.nav_documents)
        robot.isTicked("Carte d’identité de la personne décédée")
    }

    @Test
    fun `S5 - a step given to a relative shows the name in the guide and in the shared list`() {
        robot.answer(R.string.place_home, R.string.region_brussels, R.string.burial_belgium)
        // La saisie du prénom est testée sur émulateur : Robolectric se bloque sur un champ dans une boîte de dialogue.
        runBlocking { journeys.assign("declare-death", "Fictif") }
        robot.openStep("Déclarer le décès")
        robot.sees("Fictif")
        robot.tapIcon(R.string.back)
        robot.scrollGuideTo(robot.string(R.string.step_assigned, "Fictif"))
        robot.scrollGuideTo(robot.string(R.string.guide_share))
        robot.tap(R.string.guide_share)
        @Suppress("DEPRECATION")
        val sent = nextIntent().getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        val text = sent.getStringExtra(Intent.EXTRA_TEXT)!!
        assertTrue(text, text.contains("• Déclarer le décès à la commune (Fictif)"))
    }

    @Test
    fun `S6 - an undecided family can choose later and the guide follows`() {
        robot.answer(R.string.place_home, R.string.region_brussels, R.string.burial_undecided)
        robot.openStep("Décider où enterrer la personne")
        robot.scrollAndTap(robot.string(R.string.action_choose_destination))
        robot.sees(R.string.start_burial_title)
        robot.scrollAndTap(robot.string(R.string.burial_turkey))
        robot.sees(R.string.situation_turkey)
        robot.scrollGuideTo("Demander l’accord du consulat de Turquie")
    }

    @Test
    fun `S7 - a burial in Turkey opens the Turkish consulates only`() {
        robot.answer(R.string.place_hospital, R.string.region_flanders, R.string.burial_turkey)
        robot.openStep("Demander l’accord du consulat de Turquie")
        robot.scrollAndTap(robot.string(R.string.action_see_consulates))
        robot.scrollContactsTo("Consulat général de Turquie, Anvers")
        robot.scrollContactsTo("Consulat général de Turquie, Bruxelles")
        robot.doesNotSee("Consulat général du Maroc")
    }

    @Test
    fun `S8 - the rules shown are those of the region`() {
        robot.answer(R.string.place_home, R.string.region_flanders, R.string.burial_belgium)
        robot.openStep("Déclarer le décès")
        robot.sees("eLys")
        robot.doesNotSee("deux personnes majeures")
    }

    @Test
    fun `S9 - contacts are found without accents, and unconfirmed details say so`() {
        robot.answer(R.string.place_home, R.string.region_wallonia, R.string.burial_morocco)
        robot.tap(R.string.nav_contacts)
        robot.type(R.string.contacts_search, "liege")
        robot.scrollContactsTo("Consulat général du Maroc, Liège")
        robot.tap("Consulat général du Maroc, Liège")
        robot.sees(R.string.contact_unconfirmed)
        robot.sees("+32 4 259 98 30")
    }

    @Test
    fun `S10 - erasing everything brings back the first question`() {
        robot.answer(R.string.place_home, R.string.region_brussels, R.string.burial_belgium)
        robot.tapIcon(R.string.settings)
        robot.scrollAndTap(robot.string(R.string.settings_erase))
        robot.tapExactly(R.string.settings_erase_confirm)
        robot.sees(R.string.start_place_title)
    }

    @Test
    fun `S11 - each step says where its information comes from`() {
        robot.answer(R.string.place_home, R.string.region_brussels, R.string.burial_belgium)
        robot.openStep("Obtenir l’autorisation d’enterrer")
        robot.scrollAndTap("be.brussels")
        assertEquals("be.brussels", nextIntent().data?.host)
        robot.tapIcon(R.string.back)
        robot.openStep("Fixer la prière funéraire")
        robot.sees(R.string.step_practical_advice)
    }
}
