package be.mazipro.janaza.content.rules

import be.mazipro.janaza.content.Language
import be.mazipro.janaza.content.Translation
import be.mazipro.janaza.content.TranslationStatus
import be.mazipro.janaza.content.view.Text
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** S3 and S4 of M2-12 (ADR 0008): only a reviewed translation is served, and the answer says when French stands in. */
class LocalizationTests {
    private val mixed =
        text(
            "Fictif texte source",
            nl = reviewed("Fictief brontekst"),
            ar = toReview("Fictif brouillon AR à relire"),
            tr = toTranslate(),
        )

    @Test
    fun `S3 serves the French source when French is asked`() {
        assertEquals(Text("Fictif texte source", Language.FR), localize(mixed, Language.FR))
    }

    @Test
    fun `S3 serves a reviewed translation in its language`() {
        assertEquals(Text("Fictief brontekst", Language.NL), localize(mixed, Language.NL))
        assertEquals(Text("Fictif AR relu", Language.AR), localize(text("Fictif source", ar = reviewed("Fictif AR relu")), Language.AR))
    }

    @Test
    fun `S3 never serves a translation to review, nor one to translate, in any environment`() {
        assertEquals(Text("Fictif texte source", Language.FR), localize(mixed, Language.AR))
        assertEquals(Text("Fictif texte source", Language.FR), localize(mixed, Language.TR))
        assertEquals(Text("Fictif source", Language.FR), localize(text("Fictif source", nl = toReview("Fictief concept")), Language.NL))
        assertEquals(Text("Fictif source", Language.FR), localize(text("Fictif source"), Language.NL))
    }

    @Test
    fun `S3 falls back to French on a reviewed translation without text, which the schema refuses anyway`() {
        val empty = text("Fictif source", tr = Translation(TranslationStatus.REVIEWED))

        assertEquals(Text("Fictif source", Language.FR), localize(empty, Language.TR))
    }

    @Test
    fun `S4 the answer falls back only when a text is served in French for another language`() {
        val dutch = answer(Language.NL)
        dutch.text(mixed)
        assertFalse(dutch.fallback, "every text in Dutch")
        dutch.text(text("Fictif sans traduction"))
        assertTrue(dutch.fallback, "one text in French")
        dutch.text(mixed)
        assertTrue(dutch.fallback, "a fallback is never undone")
    }

    @Test
    fun `S4 never falls back when French is asked`() {
        val french = answer(Language.FR)
        french.text(mixed)
        french.text(text("Fictif sans traduction"))

        assertFalse(french.fallback)
    }
}
