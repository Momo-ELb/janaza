package be.mazipro.janaza.content.rules

import be.mazipro.janaza.content.ActiveContentKeys
import be.mazipro.janaza.content.CallKind
import be.mazipro.janaza.content.CallTarget
import be.mazipro.janaza.content.Document
import be.mazipro.janaza.content.Language
import be.mazipro.janaza.content.LocalizedText
import be.mazipro.janaza.content.SourcedDocuments
import be.mazipro.janaza.content.SourcedText
import be.mazipro.janaza.content.ToVerify
import be.mazipro.janaza.content.view.CallView
import be.mazipro.janaza.content.view.DocumentView
import be.mazipro.janaza.content.view.SourcedDocumentsView
import be.mazipro.janaza.content.view.SourcedTextView
import be.mazipro.janaza.content.view.Text
import be.mazipro.janaza.content.view.ToVerifyView
import java.time.LocalDate

/**
 * Builds the views of one answer of the API in [lang], on [today] in Brussels (M2-12 spec, section 5): its texts (S3)
 * and whether one fell back to French (S4), the freshness of each rule (S5) and of the whole answer (S6), and its call
 * targets (S9) with the keys that no active entry has, which the caller logs.
 */
class AnswerBuilder(
    val lang: Language,
    private val today: LocalDate,
    private val keys: ActiveContentKeys,
) {
    /** S4: [lang] is not FR and at least one text of the answer is served in French. */
    var fallback: Boolean = false
        private set

    private val verifiedDates = mutableListOf<LocalDate>()
    private val missing = linkedSetOf<String>()

    /** S9: the keys of the call targets that no active organization or cemetery has, in the order met. */
    val missingKeys: Set<String> get() = missing.toSet()

    /** S3 and S4: [text] in the language of the answer. */
    fun text(text: LocalizedText): Text = localize(text, lang).also { if (it.lang != lang) fallback = true }

    /** S5: whether a rule verified on [verifiedAt] is stale; the date counts for the freshness of the answer (S6). */
    fun stale(verifiedAt: LocalDate): Boolean {
        verifiedDates += verifiedAt
        return isStale(verifiedAt, today)
    }

    /** S6: the oldest verification date of the rules met so far. An answer always has at least one rule (a step). */
    fun oldestVerifiedAt(): LocalDate = verifiedDates.min()

    /** S6: at least one rule met so far is stale, that is, the oldest one is. */
    fun anyStale(): Boolean = isStale(oldestVerifiedAt(), today)

    /**
     * S9: without key, the app chooses in the directory. With a key, the active organization of this content key, or the
     * active cemetery of this key for a CEMETERY target; null when the entry no longer exists, and the key is missing.
     */
    fun call(target: CallTarget): CallView {
        val key = target.key
        val cemetery = target.kind == CallKind.CEMETERY
        val organizationId = key?.takeUnless { cemetery }?.let { keys.organizationIds[it] }
        val cemeteryKey = key?.takeIf { cemetery && it in keys.cemeteryKeys }
        if (key != null && organizationId == null && cemeteryKey == null) missing += key
        return CallView(target.kind, organizationId, cemeteryKey)
    }

    fun toVerify(toVerify: ToVerify?): ToVerifyView? = toVerify?.let { ToVerifyView(call(it.ask)) }

    fun documents(documents: List<Document>): List<DocumentView> = documents.map { DocumentView(it.role, text(it.text)) }

    fun sourcedText(rule: SourcedText): SourcedTextView =
        SourcedTextView(text(rule.text), rule.sources, rule.verifiedAt, stale(rule.verifiedAt), toVerify(rule.toVerify))

    fun sourcedDocuments(rule: SourcedDocuments): SourcedDocumentsView =
        SourcedDocumentsView(documents(rule.items), rule.sources, rule.verifiedAt, stale(rule.verifiedAt), toVerify(rule.toVerify))
}
