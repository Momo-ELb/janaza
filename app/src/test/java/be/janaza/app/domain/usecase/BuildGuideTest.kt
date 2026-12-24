package be.janaza.app.domain.usecase

import be.janaza.app.domain.HOME_BRUSSELS_BELGIUM
import be.janaza.app.domain.HOSPITAL_FLANDERS_TURKEY
import be.janaza.app.domain.model.ContactCategory
import be.janaza.app.domain.model.GuideAction
import be.janaza.app.domain.model.NearbyPlace
import be.janaza.app.domain.model.Phase
import be.janaza.app.domain.model.Progress
import be.janaza.app.domain.model.Situation
import be.janaza.app.domain.sampleContent
import be.janaza.app.domain.sampleDirectory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BuildGuideTest {
    private val buildGuide = BuildGuide()

    private fun guide(
        situation: Situation = HOME_BRUSSELS_BELGIUM,
        progress: Progress = Progress(),
    ) = buildGuide(sampleContent(), sampleDirectory(), situation, progress)

    @Test
    fun `keeps only the steps of the situation, ordered by phase`() {
        assertEquals(listOf("doctor", "declare"), guide().steps.map { it.id })
        assertEquals(listOf("declare", "consulate"), guide(HOSPITAL_FLANDERS_TURKEY).steps.map { it.id })
    }

    @Test
    fun `leaves out the phases without steps`() {
        assertEquals(listOf(Phase.NOW, Phase.FIRST_DAY), guide().phases.map { it.phase })
        assertEquals(listOf(Phase.FIRST_DAY), guide(HOSPITAL_FLANDERS_TURKEY).phases.map { it.phase })
    }

    @Test
    fun `keeps only the advice of the region`() {
        val brussels = guide().step("declare")!!
        assertEquals(listOf("Allez à la commune"), brussels.howTo.map { it.fr })
        assertEquals(listOf("Deux adultes"), brussels.goodToKnow.map { it.fr })

        val flanders = guide(HOSPITAL_FLANDERS_TURKEY).step("declare")!!
        assertEquals(listOf("Tout est en ligne"), flanders.howTo.map { it.fr })
        assertTrue(flanders.goodToKnow.isEmpty())
    }

    @Test
    fun `next is the first step that is not done`() {
        assertEquals("doctor", guide().next?.id)
        assertEquals("declare", guide(progress = Progress(doneSteps = setOf("doctor"))).next?.id)
        assertEquals("doctor", guide(progress = Progress(doneSteps = setOf("declare"))).next?.id)
        assertNull(guide(progress = Progress(doneSteps = setOf("doctor", "declare"))).next)
    }

    @Test
    fun `resolves calls to a contact and drops the unknown ones`() {
        val actions = guide().step("doctor")!!.actions
        assertEquals(1, actions.size)
        assertEquals("1733", (actions.single() as GuideAction.Call).number)
    }

    @Test
    fun `resolves the other actions`() {
        val declare = guide().step("declare")!!.actions
        assertEquals(GuideAction.Nearby(NearbyPlace.TOWN_HALL), declare[0])
        assertEquals("https://exemple.be", (declare[1] as GuideAction.OpenWebsite).source.url)

        val consulate = guide(HOSPITAL_FLANDERS_TURKEY).step("consulate")!!.actions
        assertEquals(GuideAction.OpenContacts(ContactCategory.CONSULATE, "TR"), consulate[0])
        assertEquals(GuideAction.ChangeSituation, consulate[1])
    }

    @Test
    fun `carries checked documents and names`() {
        val progress = Progress(checkedDocuments = setOf("card"), assignees = mapOf("declare" to "Prénom Fictif"))
        val declare = guide(progress = progress).step("declare")!!
        assertEquals(listOf("card" to true, "certificate" to false), declare.documents.map { it.document.id to it.checked })
        assertEquals("Prénom Fictif", declare.assignee)
        assertEquals(0, declare.documentsToGather)
        assertEquals(1, guide().step("declare")!!.documentsToGather)
    }
}
