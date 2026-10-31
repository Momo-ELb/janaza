package be.mazipro.janaza.content.export

import be.mazipro.janaza.content.CallTarget
import be.mazipro.janaza.content.Cost
import be.mazipro.janaza.content.Document
import be.mazipro.janaza.content.Reviewer
import be.mazipro.janaza.content.Source
import be.mazipro.janaza.content.Step
import be.mazipro.janaza.content.ToVerify
import be.mazipro.janaza.content.rules.isStale
import java.time.LocalDate

// The blocks of a review page (sprint 3 spec, part D.3): a step, and what a step and the summary share. Only the FR of
// each text: no NL, AR or TR line on the page.

/** Step [number] of the file, in its order: what the family reads, where it comes from, who reviewed it, a box for remarks. */
internal fun Html.step(
    number: Int,
    step: Step,
    reviewers: Map<String, Reviewer>,
    context: ReviewContext,
) {
    element("article", "class" to "step") {
        element("p", "Étape $number · ${step.id}", "class" to "step-id")
        element("h3", step.title.fr)
        element("p", momentWords(step.moment), "class" to "moment")
        element("dl") {
            step.details?.let { field("Détails") { textBlock(it.fr) } }
            field("Qui") { textBlock(step.who.fr) }
            step.where?.let { field("Où") { textBlock(it.fr) } }
            step.deathPlaces?.let { places -> field("Seulement pour un décès") { text(places.joinToString(", ") { deathPlaceWords(it) }) } }
            field("Documents") { documents(step.documents) }
            field("Coût") { cost(step.cost) }
            step.duration?.let { field("Durée indicative") { text(it.fr) } }
            if (step.calls.isNotEmpty()) {
                field("Boutons « Appeler » de l'étape") { text(step.calls.joinToString(" ; ") { context.whom(it) }) }
            }
            provenance(step.sources, step.verifiedAt, step.toVerify, context)
            field("Relectures précédentes") { reviews(step.reviewedBy, reviewers, participle = "Relue") }
        }
        remarks()
    }
}

/** A term and its description in a `dl`. */
internal fun Html.field(
    label: String,
    content: Html.() -> Unit,
) {
    element("dt", label)
    element("dd", content = content)
}

/** A text shown to families, its line breaks kept. */
internal fun Html.textBlock(fr: String) = element("p", fr, "class" to "text")

internal fun Html.documents(documents: List<Document>) {
    if (documents.isEmpty()) {
        text("Aucun")
    } else {
        element("ul") { documents.forEach { element("li", "${documentRoleWords(it.role)} : ${it.text.fr}") } }
    }
}

internal fun Html.cost(cost: Cost) {
    element("p", costWords(cost))
    cost.note?.let { textBlock(it.fr) }
}

/** The sources with their full URL (readable on paper), the verification date with its 180-day warning (N10), whom to ask. */
internal fun Html.provenance(
    sources: List<Source>,
    verifiedAt: LocalDate,
    toVerify: ToVerify?,
    context: ReviewContext,
) {
    field("Sources") {
        element("ul") {
            sources.forEach { source ->
                element("li") {
                    text(source.label)
                    source.url?.let { url ->
                        void("br")
                        element("a", url, "href" to url)
                    }
                }
            }
        }
    }
    field("Vérifiée le") {
        text(frenchDate(verifiedAt))
        if (isStale(verifiedAt, context.today)) element("p", "Attention : vérifiée il y a plus de 180 jours.", "class" to "warning")
    }
    toVerify?.let { field("À vérifier auprès de") { text(context.whom(it.ask)) } }
}

/**
 * The review sessions that [ids] cite: `Relue par une mosquée partenaire le 28 octobre 2026`, the organisation's name
 * only with its consent (`name_public`, ADR 0006, amendment of 2026-10-29).
 */
internal fun Html.reviews(
    ids: List<String>,
    reviewers: Map<String, Reviewer>,
    participle: String,
) {
    val sessions = ids.mapNotNull { reviewers[it] }
    if (sessions.isEmpty()) {
        text("Pas encore ${participle.lowercase()}.")
    } else {
        element("ul") {
            sessions.forEach { session ->
                val by = if (session.namePublic) "${session.name}, ${reviewerWords(session.type)}," else reviewerWords(session.type)
                element("li", "$participle par $by le ${frenchDate(session.reviewedAt)}")
            }
        }
    }
}

/** An empty box for the partner's remarks, printable. */
internal fun Html.remarks() = element("div", "class" to "remarks") { element("p", "Remarques") }

/** The directory entry of [target], by its official name, or the kind of entry the app chooses. */
internal fun ReviewContext.whom(target: CallTarget): String = target.key?.let { directoryNames[it] ?: it } ?: callKindWords(target.kind)
