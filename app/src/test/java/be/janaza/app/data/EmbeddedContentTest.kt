package be.janaza.app.data

import be.janaza.app.data.content.ContentParser
import be.janaza.app.domain.model.BurialPlan
import be.janaza.app.domain.model.ContactCategory
import be.janaza.app.domain.model.DeathPlace
import be.janaza.app.domain.model.GuideAction
import be.janaza.app.domain.model.LocalizedText
import be.janaza.app.domain.model.PersonalGuide
import be.janaza.app.domain.model.Phase
import be.janaza.app.domain.model.Progress
import be.janaza.app.domain.model.Region
import be.janaza.app.domain.model.Situation
import be.janaza.app.domain.model.StepAction
import be.janaza.app.domain.usecase.BuildGuide
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Relit les vrais fichiers du guide : une faute dans le contenu bloque la CI, comme une faute dans le code. */
class EmbeddedContentTest {
    private val guide = ContentParser.parseGuide(asset("guide.json"))
    private val directory = ContentParser.parseContacts(asset("contacts.json"))

    private val situations =
        DeathPlace.entries.flatMap { place ->
            Region.entries.flatMap { region -> BurialPlan.entries.map { Situation(place, region, it) } }
        }

    private fun personal(situation: Situation): PersonalGuide = BuildGuide()(guide, directory, situation, Progress())

    @Test
    fun `identifiers are unique`() {
        listOf(guide.steps.map { it.id }, guide.documents.map { it.id }, guide.sources.map { it.id }, directory.contacts.map { it.id })
            .forEach { ids -> assertEquals(ids.distinct(), ids) }
    }

    @Test
    fun `every reference exists`() {
        val sources = guide.sources.map { it.id }
        val documents = guide.documents.map { it.id }
        guide.steps.forEach { step ->
            assertTrue(step.id, sources.containsAll(step.sourceIds))
            assertTrue(step.id, documents.containsAll(step.documentIds))
            step.actions.forEach { action ->
                when (action) {
                    is StepAction.Call -> assertNotNull(step.id, directory.find(action.contactId)?.phones?.firstOrNull())
                    is StepAction.OpenSource -> assertTrue(step.id, action.sourceId in sources)
                    is StepAction.OpenContacts ->
                        assertTrue(
                            step.id,
                            directory.contacts.any {
                                it.category == action.category && (action.country == null || it.country == action.country)
                            },
                        )
                    is StepAction.Nearby, StepAction.ChangeSituation -> Unit
                }
            }
        }
        directory.contacts.forEach { assertTrue(it.id, it.sourceIds.isNotEmpty() && sources.containsAll(it.sourceIds)) }
    }

    @Test
    fun `every text exists in the three languages`() {
        val texts =
            guide.steps.flatMap { step ->
                listOf(step.title, step.summary) + step.howTo.map { it.text } + step.goodToKnow.map { it.text }
            } + guide.documents.flatMap { listOf(it.title, it.hint) } +
                directory.contacts.flatMap { contact ->
                    listOfNotNull(contact.name, contact.note) + contact.phones.mapNotNull { it.label }
                }
        texts.forEach { text: LocalizedText -> assertTrue(text.fr, text.all.none { it.isBlank() }) }
    }

    @Test
    fun `a step is either sourced or marked as practical advice`() {
        guide.steps.forEach { assertTrue(it.id, it.sourceIds.isNotEmpty() != it.practicalAdvice) }
    }

    @Test
    fun `links are secure and numbers can be dialled`() {
        (guide.sources.map { it.url } + directory.contacts.mapNotNull { it.website }).forEach {
            assertTrue(it, it.startsWith("https://"))
        }
        directory.contacts.flatMap { it.phones }.forEach {
            assertTrue(it.number, Regex("""\+32\d{8,9}|\d{3,4}""").matches(it.number))
        }
    }

    @Test
    fun `only emergency and support lines use short numbers`() {
        directory.contacts
            .filter { contact -> contact.phones.any { it.number.length <= 4 } }
            .forEach { assertTrue(it.id, it.category in setOf(ContactCategory.EMERGENCY, ContactCategory.SUPPORT)) }
    }

    @Test
    fun `every situation has a complete path`() {
        situations.forEach { situation ->
            val personal = personal(situation)
            assertEquals("$situation", Phase.entries, personal.phases.map { it.phase })
            assertTrue("$situation", personal.steps.size in 10..18)
            personal.steps.forEach { assertTrue("$situation ${it.id}", it.howTo.isNotEmpty()) }
            listOf("funeral-home", "declare-death", "washing-and-shroud", "funeral-prayer").forEach { id ->
                assertNotNull("$situation $id", personal.step(id))
            }
        }
    }

    @Test
    fun `every situation starts with the death certificate`() {
        situations.forEach { situation ->
            val first = personal(situation).next!!
            assertTrue("$situation", first.documents.any { it.document.id == "medical-certificate" })
        }
    }

    @Test
    fun `at home, the first button calls a doctor and 112 comes next`() {
        val first = personal(Situation(DeathPlace.HOME, Region.WALLONIA, BurialPlan.MOROCCO)).next!!
        assertEquals(listOf("1733", "112"), first.actions.map { (it as GuideAction.Call).number })
    }

    @Test
    fun `a burial in Belgium needs a permit, a burial abroad needs a transport document`() {
        situations.forEach { situation ->
            val ids = personal(situation).steps.map { it.id }
            val abroad = situation.burial in setOf(BurialPlan.MOROCCO, BurialPlan.TURKEY, BurialPlan.OTHER_COUNTRY)
            assertEquals("$situation", situation.burial == BurialPlan.BELGIUM, "burial-permit" in ids)
            assertEquals("$situation", abroad, "transport-permit" in ids)
            assertEquals("$situation", abroad, "departure-day" in ids)
            assertFalse("$situation", "burial-day" in ids && "departure-day" in ids)
        }
    }

    @Test
    fun `the 24-hour rule is explained in every region`() {
        Region.entries.forEach { region ->
            val permit = personal(Situation(DeathPlace.HOME, region, BurialPlan.BELGIUM)).step("burial-permit")!!
            assertEquals("$region", 1, permit.goodToKnow.count { "24" in it.fr })
        }
    }

    private companion object {
        fun asset(name: String): String = File("src/main/assets/content/$name").readText()
    }
}
