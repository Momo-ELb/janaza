package be.mazipro.janaza.content

import tools.jackson.databind.JsonNode
import tools.jackson.databind.node.ObjectNode

// The rules that compare a checklist with its version in the base branch (M2-11 spec, section 5; N11, A3): a reviewed
// checklist does not change without a new review, and a step id is never reused. They apply to the checklists present
// in both versions, read as trees.

/** The parts of a step or of the summary that a review does not cover: sources, verification dates, reviewers. */
private val NOT_REVIEWED = setOf("sources", "verified_at", "reviewed_by")
private val TRANSLATIONS = setOf("nl", "ar", "tr")

/** The problems of [current] against [base], the same checklist in the base branch. */
fun baseProblems(
    file: String,
    current: JsonNode,
    base: JsonNode,
): List<Problem> = retiredStepProblems(file, current, base) + reviewerProblems(file, current, base) + reviewProblems(file, current, base)

/** `retired-step`: a step of the base is still there or retired, and a retired id stays retired (A3). */
private fun retiredStepProblems(
    file: String,
    current: JsonNode,
    base: JsonNode,
): List<Problem> {
    val ids =
        current
            .path("steps")
            .values()
            .map { it["id"].stringOrNull() }
            .toSet()
    val retired =
        current
            .path("retired_step_ids")
            .values()
            .mapNotNull { it.stringOrNull() }
            .toSet()
    val removed =
        base.path("steps").values().mapIndexedNotNull { index, step ->
            val id = step["id"].stringOrNull()
            "the step /steps/$index of the base version is removed but not retired".takeIf { id !in ids && id !in retired }
        }
    val unretired =
        base.path("retired_step_ids").values().mapIndexedNotNull { index, id ->
            "the id /retired_step_ids/$index of the base version is no longer retired".takeIf { id.stringOrNull() !in retired }
        }
    return (removed + unretired).map { Problem(file, "/retired_step_ids", it, "retired-step") }
}

/**
 * `reviewer-append-only`: a review of the base that is still there is unchanged (N11), but for `name_public`, the partner's
 * consent to be named, which may be given or withdrawn (ADR 0006, amendment of 2026-10-29).
 */
private fun reviewerProblems(
    file: String,
    current: JsonNode,
    base: JsonNode,
): List<Problem> {
    val before = base.path("reviewers").values().associateBy { it["id"].stringOrNull() }
    return current.path("reviewers").values().mapIndexedNotNull { index, reviewer ->
        before[reviewer["id"].stringOrNull()]?.takeIf { withoutConsent(it) != withoutConsent(reviewer) }?.let {
            Problem(
                file,
                pointer("reviewers", index),
                "a review of the base version never changes: add a new entry instead",
                "reviewer-append-only",
            )
        }
    }
}

/** A review session without `name_public`, absent and false alike. */
private fun withoutConsent(reviewer: JsonNode): JsonNode = reviewer.deepCopy().also { if (it is ObjectNode) it.remove(NAME_PUBLIC) }

private const val NAME_PUBLIC = "name_public"

/** `review-after-change`: a new step, or a step or summary whose reviewed content changed, cites no review of the base (N11). */
private fun reviewProblems(
    file: String,
    current: JsonNode,
    base: JsonNode,
): List<Problem> {
    val baseReviews =
        base
            .path("reviewers")
            .values()
            .mapNotNull { it["id"].stringOrNull() }
            .toSet()
    val baseSteps = base.path("steps").values().associateBy { it["id"].stringOrNull() }
    val elements =
        current.path("steps").values().mapIndexed {
            index,
            step,
            ->
            Triple(pointer("steps", index), step, baseSteps[step["id"].stringOrNull()])
        } +
            listOfNotNull(current["summary"]?.let { Triple(pointer("summary"), it, base["summary"]) })
    return elements.mapNotNull { (at, element, before) ->
        val changed = before == null || reviewedContent(element) != reviewedContent(before)
        val citesBase = element.path("reviewed_by").values().any { it.stringOrNull() in baseReviews }
        Problem(
            file,
            at.child("reviewed_by"),
            "the reviewed content is new or changed: cite only reviews added since the base version",
            "review-after-change",
        ).takeIf { changed && citesBase }
    }
}

/**
 * What a review covers in a step or the summary: the FR texts, the structure (moment, places, documents, cost, calls)
 * and to_verify; not the sources, the verification dates, the reviewers nor the translations.
 */
fun reviewedContent(element: JsonNode): JsonNode = element.deepCopy().also { strip(it) }

private fun strip(node: JsonNode) {
    when {
        node.isObject -> {
            node as ObjectNode
            node.remove(NOT_REVIEWED)
            if (isLocalizedText(node)) node.remove(TRANSLATIONS)
            node.values().forEach { strip(it) }
        }

        node.isArray -> {
            node.values().forEach { strip(it) }
        }
    }
}
