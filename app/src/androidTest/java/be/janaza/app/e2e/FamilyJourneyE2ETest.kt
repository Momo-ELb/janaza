package be.janaza.app.e2e

import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.os.LocaleListCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import be.janaza.app.MainActivity
import be.janaza.app.R
import be.janaza.app.testing.AppRobot
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Parcours complets sur un vrai Android, avec le vrai contenu et le vrai stockage. */
@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
class FamilyJourneyE2ETest {
    @get:Rule(order = 0)
    val hilt = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    /** Les textes suivent la langue affichée : le robot est recréé après un changement de langue. */
    private val robot get() = AppRobot(compose, compose.activity)

    @After
    fun backToPhoneLanguage() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            AppCompatDelegate.setApplicationLocales(LocaleListCompat.getEmptyLocaleList())
        }
    }

    @Test
    fun familyPreparesABurialInBelgium() {
        robot.answer(R.string.place_home, R.string.region_brussels, R.string.burial_belgium)
        robot.sees("Call a doctor to certify the death")

        robot.openStep("Call a doctor to certify the death")
        robot.scrollAndTap("Medical death certificate")
        robot.tap(R.string.step_mark_done)
        robot.tapIcon(R.string.back)
        robot.sees("Look for insurance or a funeral fund")

        robot.openStep("Declare the death to the municipality")
        robot.scrollAndTap(robot.string(R.string.step_add_name))
        robot.type(R.string.step_name_label, "Fictif")
        robot.tap(R.string.save)
        robot.tapIcon(R.string.back)
        robot.scrollGuideTo("Fictif")

        robot.tap(R.string.nav_documents)
        robot.isTicked("Medical death certificate")

        robot.tap(R.string.nav_contacts)
        robot.type(R.string.contacts_search, "evere")
        robot.scrollContactsTo("Multi-faith cemetery")
        robot.tap("Multi-faith cemetery")
        robot.sees("+32 2 726 33 43")
    }

    @Test
    fun answersAreKeptWhenAndroidRecreatesTheScreen() {
        robot.answer(R.string.place_hospital, R.string.region_flanders, R.string.burial_turkey)
        compose.activityRule.scenario.recreate()
        robot.sees(R.string.situation_turkey)
        robot.openStep("Get the approval of the Turkish consulate")
        robot.scrollAndTap(robot.string(R.string.action_see_consulates))
        robot.scrollContactsTo("Consulate General of Turkey, Antwerp")
    }

    @Test
    fun languageCanBeChangedFromTheFirstScreen() {
        robot.sees("Where did the death occur?")
        robot.tapIcon(R.string.change_language)
        robot.tap("Nederlands")
        robot.sees("Waar is de persoon overleden?")
        robot.answer(R.string.place_home, R.string.region_wallonia, R.string.burial_morocco)
        robot.sees("Een arts bellen om het overlijden vast te stellen")
    }

    @Test
    fun everythingCanBeErased() {
        robot.answer(R.string.place_care_home, R.string.region_wallonia, R.string.burial_undecided)
        robot.tapIcon(R.string.settings)
        robot.tap(R.string.theme_dark)
        robot.scrollAndTap(robot.string(R.string.settings_erase))
        robot.tapExactly(R.string.settings_erase_confirm)
        robot.sees(R.string.start_place_title)
    }
}
