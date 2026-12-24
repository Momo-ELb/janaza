package be.janaza.app.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import be.janaza.app.data.content.ContentParser
import be.janaza.app.domain.model.AppSettings
import be.janaza.app.domain.model.BurialPlan
import be.janaza.app.domain.model.ContactCategory
import be.janaza.app.domain.model.DeathPlace
import be.janaza.app.domain.model.PersonalGuide
import be.janaza.app.domain.model.Progress
import be.janaza.app.domain.model.Region
import be.janaza.app.domain.model.Situation
import be.janaza.app.domain.usecase.BuildGuide
import be.janaza.app.domain.usecase.ContactQuery
import be.janaza.app.domain.usecase.ListDocuments
import be.janaza.app.domain.usecase.SearchContacts
import be.janaza.app.ui.components.BottomBar
import be.janaza.app.ui.components.Tab
import be.janaza.app.ui.contacts.ContactActions
import be.janaza.app.ui.contacts.ContactScreen
import be.janaza.app.ui.contacts.ContactUiState
import be.janaza.app.ui.contacts.ContactsActions
import be.janaza.app.ui.contacts.ContactsScreen
import be.janaza.app.ui.contacts.ContactsUiState
import be.janaza.app.ui.documents.DocumentsScreen
import be.janaza.app.ui.guide.GuideActions
import be.janaza.app.ui.guide.GuideScreen
import be.janaza.app.ui.guide.GuideUiState
import be.janaza.app.ui.settings.NeutralityScreen
import be.janaza.app.ui.settings.PrivacyScreen
import be.janaza.app.ui.settings.SettingsActions
import be.janaza.app.ui.settings.SettingsScreen
import be.janaza.app.ui.start.StartActions
import be.janaza.app.ui.start.StartQuestion
import be.janaza.app.ui.start.StartScreen
import be.janaza.app.ui.start.StartUiState
import be.janaza.app.ui.step.StepActions
import be.janaza.app.ui.step.StepScreen
import be.janaza.app.ui.step.StepUiState
import be.janaza.app.ui.theme.JanazaTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Dessine les vrais écrans avec le vrai contenu : thèmes, langues, texte à 200 % et mise en page de droite à gauche. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreenshotTest {
    private val content = ContentParser.parseGuide(File("src/main/assets/content/guide.json").readText())
    private val directory = ContentParser.parseContacts(File("src/main/assets/content/contacts.json").readText())
    private val belgium = Situation(DeathPlace.HOME, Region.BRUSSELS, BurialPlan.BELGIUM)
    private val turkey = Situation(DeathPlace.HOSPITAL, Region.FLANDERS, BurialPlan.TURKEY)

    private val started =
        Progress(
            doneSteps = setOf("doctor-at-home", "insurance-or-fund"),
            checkedDocuments = setOf("medical-certificate", "identity-card"),
            assignees = mapOf("funeral-home" to "Fictif", "declare-death" to "Exemple"),
        )

    private fun guide(
        situation: Situation = belgium,
        progress: Progress = Progress(),
    ): PersonalGuide = BuildGuide()(content, directory, situation, progress)

    @Test
    fun start() {
        shoot("start-place") { Start(StartQuestion.PLACE) }
        shoot("start-region") { Start(StartQuestion.REGION) }
        shoot("start-burial") { Start(StartQuestion.BURIAL) }
        shoot("start-place-dark", dark = true) { Start(StartQuestion.PLACE) }
        shoot("start-place-nl", language = "nl") { Start(StartQuestion.PLACE) }
        shoot("start-burial-font200", fontScale = 2f) { Start(StartQuestion.BURIAL) }
    }

    @Test
    fun guideTab() {
        shoot("guide") { Guide(guide()) }
        shoot("guide-started", height = 2300) { Guide(guide(progress = started)) }
        shoot("guide-started-dark", height = 2300, dark = true) { Guide(guide(progress = started)) }
        shoot("guide-turkey-nl", height = 2300, language = "nl") { Guide(guide(turkey)) }
        shoot("guide-en", language = "en") { Guide(guide()) }
        shoot("guide-font200", fontScale = 2f) { Guide(guide()) }
        shoot("guide-rtl", rtl = true) { Guide(guide(progress = started)) }
        shoot("guide-old") { Guide(guide(), old = true) }
        shoot("guide-finished") { Guide(guide(progress = Progress(doneSteps = content.steps.map { it.id }.toSet()))) }
    }

    @Test
    fun step() {
        shoot("step", height = 2100) { Step("declare-death", started) }
        shoot("step-dark", height = 2100, dark = true) { Step("burial-permit", started) }
        shoot("step-font200", fontScale = 2f) { Step("doctor-at-home", Progress()) }
        shoot("step-rtl", rtl = true) { Step("doctor-at-home", Progress()) }
        shoot("step-nl", height = 1900, language = "nl") { Step("choose-cemetery", Progress()) }
    }

    @Test
    fun documents() {
        val lists = ListDocuments()(guide(progress = started))
        shoot("documents", height = 1200) { InTab(Tab.DOCUMENTS) { DocumentsScreen(lists, { _, _ -> }) } }
        shoot("documents-font200", fontScale = 2f) { InTab(Tab.DOCUMENTS) { DocumentsScreen(lists, { _, _ -> }) } }
    }

    @Test
    fun contacts() {
        shoot("contacts") { Contacts(ContactQuery(region = Region.BRUSSELS)) }
        shoot("contacts-dark", dark = true) { Contacts(ContactQuery(region = Region.BRUSSELS)) }
        shoot("contacts-cemeteries-nl", height = 1700, language = "nl") {
            Contacts(ContactQuery(category = ContactCategory.CEMETERY, region = Region.FLANDERS))
        }
        shoot("contacts-empty") { Contacts(ContactQuery(text = "zzz")) }
        shoot("contacts-font200", fontScale = 2f) { Contacts(ContactQuery()) }
        shoot("contact", height = 1200) { Contact("consulate-turkey-brussels") }
        shoot("contact-unconfirmed", height = 1100) { Contact("cemetery-genk") }
    }

    @Test
    fun settings() {
        shoot("settings") { Settings() }
        shoot("settings-font200", fontScale = 2f) { Settings() }
        shoot("neutrality") { NeutralityScreen(content.sources, {}, {}) }
        shoot("privacy") { PrivacyScreen(crashReportsAvailable = true, onBack = {}) }
        shoot("tablet", width = 840, height = 1100) { Guide(guide(progress = started)) }
    }

    private fun shoot(
        name: String,
        language: String = "fr",
        width: Int = 390,
        height: Int = 844,
        dark: Boolean = false,
        fontScale: Float = 1f,
        rtl: Boolean = false,
        screen: @Composable () -> Unit,
    ) {
        RuntimeEnvironment.setQualifiers("$language-rBE-w${width}dp-h${height}dp-mdpi")
        RuntimeEnvironment.setFontScale(fontScale)
        captureRoboImage("build/outputs/roborazzi/$name.png") {
            JanazaTheme(dark) {
                CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                    Surface(color = MaterialTheme.colorScheme.background) { screen() }
                }
            }
        }
    }

    @Composable
    private fun InTab(
        tab: Tab,
        screen: @Composable () -> Unit,
    ) {
        Column {
            Box(Modifier.weight(1f)) { screen() }
            BottomBar(tab, {})
        }
    }

    @Composable
    private fun Start(question: StartQuestion) {
        StartScreen(StartUiState(question, place = DeathPlace.HOME), StartActions({}, {}, {}, {}, {}, {}))
    }

    @Composable
    private fun Guide(
        guide: PersonalGuide,
        old: Boolean = false,
    ) {
        InTab(Tab.GUIDE) { GuideScreen(GuideUiState(guide, old), GuideActions({}, {}, {}, {}, {})) }
    }

    @Composable
    private fun Step(
        id: String,
        progress: Progress,
    ) {
        val state = StepUiState(guide(progress = progress).step(id), content.verifiedOn, progress.assignees.values.toList())
        StepScreen(state, StepActions({}, {}, {}, { _, _ -> }, {}, {}))
    }

    @Composable
    private fun Contacts(query: ContactQuery) {
        val state = ContactsUiState(true, query.text, query.category, SearchContacts()(directory, query))
        InTab(Tab.CONTACTS) { ContactsScreen(state, ContactsActions(null, {}, {}, {}, {}, {})) }
    }

    @Composable
    private fun Contact(id: String) {
        val contact = directory.find(id)!!
        val sources = content.sources.filter { it.id in contact.sourceIds }
        ContactScreen(ContactUiState(contact, sources, directory.verifiedOn), ContactActions({}, {}, {}, {}, {}))
    }

    @Composable
    private fun Settings() {
        SettingsScreen(AppSettings(), crashReportsAvailable = true, SettingsActions({}, {}, {}, {}, {}, {}, {}))
    }
}
