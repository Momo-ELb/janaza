package be.mazipro.janaza.content.export

import be.mazipro.janaza.content.Checklist
import be.mazipro.janaza.content.Reviewer
import be.mazipro.janaza.content.Summary

// The review page of a checklist (sprint 3 spec, part D.3; ADR 0006, point 4; N10, N11): one self-contained HTML page,
// in French only, print-ready on A4 (the partner prints it or saves it as a PDF from the browser). No script and no
// external resource (font, image, style sheet): the Content-Security-Policy of the page forbids them too.

/** The review page of [checklist], read from the file that [context] describes. */
fun reviewPage(
    checklist: Checklist,
    context: ReviewContext,
): String {
    val title = checklistTitle(checklist.region, checklist.destination)
    val reviewers = checklist.reviewers.associateBy { it.id }
    val html = Html()
    html.markup("<!DOCTYPE html>\n")
    html.element("html", "lang" to "fr") {
        element("head") { head(title) }
        element("body") {
            header(checklist, context, title)
            element("main") {
                checklist.summary?.let { summary(it, reviewers, context) }
                element("section", "class" to "steps") {
                    element("h2", "Étapes (${checklist.steps.size})")
                    checklist.steps.forEachIndexed { index, step -> step(index + 1, step, reviewers, context) }
                }
                approval(context)
            }
        }
    }
    return html.toString()
}

private fun Html.head(title: String) {
    void("meta", "charset" to "utf-8")
    void("meta", "http-equiv" to "Content-Security-Policy", "content" to "default-src 'none'; style-src 'unsafe-inline'")
    void("meta", "name" to "referrer", "content" to "no-referrer")
    void("meta", "name" to "robots", "content" to "noindex")
    void("meta", "name" to "viewport", "content" to "width=device-width, initial-scale=1")
    element("title", "Relecture — $title")
    element("style") { markup(STYLE) }
}

private fun Html.header(
    checklist: Checklist,
    context: ReviewContext,
    title: String,
) {
    element("header") {
        element("p", "Janaza — relecture d'une checklist", "class" to "kicker")
        element("h1", title)
        element("p", "Statut du fichier : ${statusWords(checklist.status)}")
        element("dl", "class" to "version") {
            field("Version à relire") {
                text("empreinte ")
                element("code", context.sha256)
            }
            field("Fichier") { element("code", "content/${context.path}") }
            context.commit?.let { commit -> field("Commit") { element("code", commit) } }
            field("Générée le") { text(frenchDateTime(context.generatedAt)) }
        }
        element("p", INTRO, "class" to "intro")
        element("p", "Seul le texte français est à relire : les traductions seront faites après votre relecture.")
    }
}

private fun Html.summary(
    summary: Summary,
    reviewers: Map<String, Reviewer>,
    context: ReviewContext,
) {
    element("section", "class" to "summary") {
        element("h2", "Résumé")
        element(
            "p",
            "Il sert à comparer les destinations quand la famille n'a pas encore décidé : délais, coût, documents, qui peut assister.",
        )
        element("h3", "Délais")
        element("dl") {
            field("Texte") { textBlock(summary.delay.text.fr) }
            provenance(summary.delay.sources, summary.delay.verifiedAt, summary.delay.toVerify, context)
        }
        element("h3", "Coût")
        element("dl") {
            field("Coût") { cost(summary.cost.cost) }
            provenance(summary.cost.sources, summary.cost.verifiedAt, summary.cost.toVerify, context)
        }
        element("h3", "Documents")
        element("dl") {
            field("Documents") { documents(summary.documents.items) }
            provenance(summary.documents.sources, summary.documents.verifiedAt, summary.documents.toVerify, context)
        }
        element("h3", "Qui peut assister")
        element("dl") {
            field("Texte") { textBlock(summary.attendance.text.fr) }
            provenance(summary.attendance.sources, summary.attendance.verifiedAt, summary.attendance.toVerify, context)
            field("Relectures précédentes du résumé") { reviews(summary.reviewedBy, reviewers, participle = "Relu") }
        }
        remarks()
    }
}

/** The approval to fill in by hand: the organisation and the function of the person who reviews, never a name (N7). */
private fun Html.approval(context: ReviewContext) {
    element("section", "class" to "approval") {
        element("h2", "Accord")
        element("p", "À remplir par l'organisation qui relit, puis à renvoyer à l'équipe Janaza.")
        element("dl", "class" to "form") {
            field("Version relue") { element("code", context.sha256) }
            field("Organisation") { blank() }
            field("Type") {
                choice("Mosquée")
                choice("Pompe funèbre")
            }
            field("Fonction de la personne qui relit (pas son nom)") { blank() }
            field("Date") { blank() }
            field("Étapes relues") {
                choice("Toutes")
                choice("Les étapes :")
                blank()
            }
            field("Le nom de l'organisation peut-il être affiché dans l'application (« Relu par … ») ?") {
                choice("Oui")
                choice("Non")
            }
        }
    }
}

private fun Html.choice(label: String) {
    element("span", "class" to "choice") {
        element("span", "class" to "box")
        text(label)
    }
}

private fun Html.blank() = element("div", "class" to "blank")

private const val INTRO =
    "Merci de vérifier chaque étape. Notez vos remarques dans la case prévue. Ce document est relu par une mosquée et une pompe " +
        "funèbre avant publication dans l'application."

/** A4, 12 pt at least, black on white, system fonts only. */
private val STYLE =
    """
    @page { size: A4; margin: 16mm 15mm 18mm; }
    * { box-sizing: border-box; }
    html { color: #000; background: #fff; }
    body { font-family: "DejaVu Sans", Arial, Helvetica, sans-serif; font-size: 13pt; line-height: 1.45; max-width: 180mm;
           margin: 0 auto; padding: 8mm 4mm; }
    h1 { font-size: 22pt; margin: 0 0 3mm; }
    h2 { font-size: 18pt; margin: 10mm 0 4mm; border-bottom: 2px solid #000; break-after: avoid; }
    h3 { font-size: 15pt; margin: 3mm 0 1mm; break-after: avoid; }
    p { margin: 1mm 0; }
    .kicker, .step-id { font-size: 12pt; }
    .step-id { font-family: "DejaVu Sans Mono", "Courier New", monospace; margin: 0; }
    .step { border-top: 1px solid #000; margin-top: 6mm; padding-top: 3mm; }
    .moment { font-weight: bold; }
    dl { margin: 2mm 0; }
    dt { font-weight: bold; margin-top: 2mm; break-after: avoid; }
    dd { margin: 0 0 0 6mm; }
    ul { margin: 1mm 0; padding-left: 6mm; }
    .text { white-space: pre-line; }
    .warning { font-weight: bold; border: 2px solid #000; padding: 1mm 2mm; }
    a { color: #000; overflow-wrap: anywhere; }
    code { font-family: "DejaVu Sans Mono", "Courier New", monospace; font-size: 12pt; overflow-wrap: anywhere; }
    .remarks { border: 2px solid #000; min-height: 35mm; margin-top: 4mm; padding: 2mm 3mm; break-inside: avoid; }
    .remarks p { font-weight: bold; }
    .approval { break-inside: avoid; }
    .choice { display: inline-block; margin-right: 8mm; }
    .box { display: inline-block; width: 5mm; height: 5mm; border: 2px solid #000; margin-right: 2mm; vertical-align: middle; }
    .blank { border-bottom: 1px solid #000; min-height: 10mm; }
    """.trimIndent()
