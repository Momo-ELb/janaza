package be.mazipro.janaza.content.rules

import be.mazipro.janaza.content.ActiveContentKeys
import be.mazipro.janaza.content.CallKind
import be.mazipro.janaza.content.CallTarget
import be.mazipro.janaza.content.Document
import be.mazipro.janaza.content.DocumentRole
import be.mazipro.janaza.content.Language
import be.mazipro.janaza.content.SourcedDocuments
import be.mazipro.janaza.content.SourcedText
import be.mazipro.janaza.content.ToVerify
import be.mazipro.janaza.content.view.CallView
import be.mazipro.janaza.content.view.DocumentView
import be.mazipro.janaza.content.view.SourcedDocumentsView
import be.mazipro.janaza.content.view.SourcedTextView
import be.mazipro.janaza.content.view.Text
import be.mazipro.janaza.content.view.ToVerifyView
import org.junit.jupiter.api.Test
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** S5, S6 and S9 of M2-12: freshness of the rules and of the answer, and the call targets resolved in the directory. */
class AnswerBuilderTests {
    private val consulateId = UUID.fromString("0192f0c4-7d1e-7c3a-9b2e-5a1f3c4d5e6f")
    private val keys = ActiveContentKeys(mapOf("consulat-fictif-test" to consulateId), setOf("cimetiere-fictif-test"))

    @Test
    fun `S9 a target without key lets the app choose in the directory`() {
        val answer = answer(keys = keys)

        assertEquals(CallView(CallKind.FUNERAL_HOME, null, null), answer.call(CallTarget(CallKind.FUNERAL_HOME)))
        assertEquals(CallView(CallKind.CEMETERY, null, null), answer.call(CallTarget(CallKind.CEMETERY)))
        assertEquals(emptySet(), answer.missingKeys)
    }

    @Test
    fun `S9 a key names the active organization of its content key, or the active cemetery of its key`() {
        val answer = answer(keys = keys)

        assertEquals(CallView(CallKind.CONSULATE, consulateId, null), answer.call(CallTarget(CallKind.CONSULATE, "consulat-fictif-test")))
        assertEquals(
            CallView(CallKind.CEMETERY, null, "cimetiere-fictif-test"),
            answer.call(CallTarget(CallKind.CEMETERY, "cimetiere-fictif-test")),
        )
        assertEquals(emptySet(), answer.missingKeys)
    }

    @Test
    fun `S9 a key without an active entry resolves to null and is reported to the caller, once`() {
        val answer = answer(keys = keys)

        assertEquals(CallView(CallKind.COMMUNE, null, null), answer.call(CallTarget(CallKind.COMMUNE, "commune-fictif-retiree")))
        assertEquals(CallView(CallKind.CEMETERY, null, null), answer.call(CallTarget(CallKind.CEMETERY, "cimetiere-fictif-retire")))
        // An organization key is never a cemetery, and the reverse.
        assertEquals(CallView(CallKind.CEMETERY, null, null), answer.call(CallTarget(CallKind.CEMETERY, "consulat-fictif-test")))
        answer.call(CallTarget(CallKind.COMMUNE, "commune-fictif-retiree"))

        assertEquals(setOf("commune-fictif-retiree", "cimetiere-fictif-retire", "consulat-fictif-test"), answer.missingKeys)
    }

    @Test
    fun `S9 resolves the target of a rule to verify, and nothing without one`() {
        val answer = answer(keys = keys)

        assertNull(answer.toVerify(null))
        assertEquals(
            ToVerifyView(CallView(CallKind.CONSULATE, consulateId, null)),
            answer.toVerify(ToVerify(CallTarget(CallKind.CONSULATE, "consulat-fictif-test"))),
        )
    }

    @Test
    fun `S5 a rule verified 180 days ago is not stale, 181 days ago it is`() {
        val answer = answer(today = TODAY)

        assertFalse(answer.stale(TODAY.minusDays(180)))
        assertTrue(answer.stale(TODAY.minusDays(181)))
    }

    @Test
    fun `S6 the answer is as old as its oldest rule, and stale when one rule is`() {
        val fresh = answer(today = TODAY)
        fresh.stale(TODAY.minusDays(10))
        fresh.stale(TODAY.minusDays(180))
        fresh.stale(TODAY.minusDays(3))
        assertEquals(TODAY.minusDays(180), fresh.oldestVerifiedAt())
        assertFalse(fresh.anyStale())

        fresh.stale(TODAY.minusDays(181))
        assertEquals(TODAY.minusDays(181), fresh.oldestVerifiedAt())
        assertTrue(fresh.anyStale())
    }

    @Test
    fun `serves a sourced text and sourced documents with their freshness and their target`() {
        val answer = answer(Language.NL, keys = keys)
        val ask = ToVerify(CallTarget(CallKind.CONSULATE, "consulat-fictif-test"))

        assertEquals(
            SourcedTextView(
                Text("Fictief bevoegdheid", Language.NL),
                SOURCES,
                VERIFIED,
                false,
                ToVerifyView(CallView(CallKind.CONSULATE, consulateId, null)),
            ),
            answer.sourcedText(SourcedText(text("Fictif compétence", nl = reviewed("Fictief bevoegdheid")), SOURCES, VERIFIED, ask)),
        )
        assertEquals(
            SourcedDocumentsView(
                listOf(DocumentView(DocumentRole.BRING, Text("Fictif passeport", Language.FR))),
                SOURCES,
                TODAY.minusDays(200),
                true,
                null,
            ),
            answer.sourcedDocuments(
                SourcedDocuments(listOf(Document(DocumentRole.BRING, text("Fictif passeport"))), SOURCES, TODAY.minusDays(200)),
            ),
        )
        assertTrue(answer.fallback)
    }
}
