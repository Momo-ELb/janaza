package be.janaza.app.domain.usecase

import be.janaza.app.domain.HOME_BRUSSELS_BELGIUM
import be.janaza.app.domain.HOSPITAL_FLANDERS_TURKEY
import be.janaza.app.domain.model.Progress
import be.janaza.app.domain.sampleContent
import be.janaza.app.domain.sampleDirectory
import org.junit.Assert.assertEquals
import org.junit.Test

class GuideOutputsTest {
    private val buildGuide = BuildGuide()
    private val labels = ShareLabels(heading = "Démarches", done = "Fait", todo = "À faire", footer = "Fin")

    @Test
    fun `share text lists what is left first, with the names`() {
        val progress = Progress(doneSteps = setOf("doctor"), assignees = mapOf("declare" to "Prénom Fictif"))
        val guide = buildGuide(sampleContent(), sampleDirectory(), HOME_BRUSSELS_BELGIUM, progress)
        assertEquals(
            "Démarches\n\nÀ faire\n• Déclarer (Prénom Fictif)\n\nFait\n✓ Appeler un médecin\n\nFin",
            BuildShareText()(guide, "fr", labels),
        )
    }

    @Test
    fun `share text leaves out empty sections and follows the language`() {
        val guide = buildGuide(sampleContent(), sampleDirectory(), HOME_BRUSSELS_BELGIUM, Progress())
        assertEquals(
            "Démarches\n\nÀ faire\n• Appeler un médecin (nl)\n• Déclarer (nl)\n\nFin",
            BuildShareText()(guide, "nl", labels),
        )
    }

    @Test
    fun `documents appear once and are split by kind`() {
        val guide = buildGuide(sampleContent(), sampleDirectory(), HOSPITAL_FLANDERS_TURKEY, Progress(checkedDocuments = setOf("card")))
        val lists = ListDocuments()(guide)
        assertEquals(listOf("card" to true, "passport" to false), lists.gather.map { it.document.id to it.checked })
        assertEquals(listOf("certificate"), lists.receive.map { it.document.id })
    }
}
