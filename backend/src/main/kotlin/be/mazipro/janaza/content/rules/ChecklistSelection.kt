package be.mazipro.janaza.content.rules

import be.mazipro.janaza.content.ChecklistRecord
import be.mazipro.janaza.content.ChecklistStatus
import be.mazipro.janaza.content.Cost
import be.mazipro.janaza.content.DeathPlace
import be.mazipro.janaza.content.Destination
import be.mazipro.janaza.content.Region
import be.mazipro.janaza.content.Reviewer
import be.mazipro.janaza.content.SourcedCost
import be.mazipro.janaza.content.Step
import be.mazipro.janaza.content.Summary
import be.mazipro.janaza.content.view.ChecklistView
import be.mazipro.janaza.content.view.ComparisonView
import be.mazipro.janaza.content.view.CostView
import be.mazipro.janaza.content.view.ReviewerView
import be.mazipro.janaza.content.view.SourcedCostView
import be.mazipro.janaza.content.view.StepView
import be.mazipro.janaza.content.view.SummaryView

// The selection of a checklist and the composition of its answer (M2-12 spec, section 5, rules S1, S2, S6 to S8 and S10;
// A1, A2, A6, N11, N12). Pure functions: the service only loads the rows and calls them.

/** S8: the destinations the "not decided yet" comparison shows, in this fixed order, never by score (A6, N12). */
private val COMPARED_DESTINATIONS: List<Destination> =
    listOf(Destination.BURIAL_BE, Destination.REPATRIATION_MA, Destination.REPATRIATION_TR, Destination.REPATRIATION_OTHER)

/** S1: not withdrawn, and PUBLISHED, or DRAFT and IN_REVIEW too when drafts are served. */
fun isServable(
    record: ChecklistRecord,
    serveDrafts: Boolean,
): Boolean = record.withdrawnAt == null && (record.status == ChecklistStatus.PUBLISHED || serveDrafts)

/** S1 and S2: the servable checklist of [region] and [destination] among [records], or null whatever the reason. */
fun servableChecklist(
    records: List<ChecklistRecord>,
    region: Region,
    destination: Destination,
    serveDrafts: Boolean,
): ChecklistRecord? = records.firstOrNull { it.region == region && it.destination == destination && isServable(it, serveDrafts) }

/** S8: the servable checklists of the other destinations of [region], in the order of [COMPARED_DESTINATIONS]. */
fun comparedChecklists(
    records: List<ChecklistRecord>,
    region: Region,
    serveDrafts: Boolean,
): List<ChecklistRecord> = COMPARED_DESTINATIONS.mapNotNull { servableChecklist(records, region, it, serveDrafts) }

/**
 * The checklist of [region] and [destination] in the language of [answer], or null when none is servable (S2: 404).
 * [records] are the checklists of the region. UNDECIDED has no summary and a comparison (S8); the others the reverse.
 */
fun checklistView(
    records: List<ChecklistRecord>,
    region: Region,
    destination: Destination,
    serveDrafts: Boolean,
    answer: AnswerBuilder,
): ChecklistView? {
    val record = servableChecklist(records, region, destination, serveDrafts) ?: return null
    val compared = comparedChecklists(records, region, serveDrafts).takeIf { destination == Destination.UNDECIDED }
    val content = record.content
    val steps = content.steps.map { answer.step(it) }
    val summary = content.summary?.let { answer.summary(it) }
    val comparison = compared?.mapNotNull { answer.comparison(it) }
    return ChecklistView(
        region = record.region,
        destination = record.destination,
        revision = record.revision,
        status = record.status,
        lang = answer.lang,
        fallback = answer.fallback,
        // S7: in the order of the file, as the reviewedBy of the steps and of the summary.
        reviewers = content.reviewers.map { reviewerView(it) },
        oldestVerifiedAt = answer.oldestVerifiedAt(),
        stale = answer.anyStale(),
        steps = steps,
        summary = summary,
        comparison = comparison,
    )
}

/** S10: a step in the order of the file; without death places, it applies to all of them (the app filters, A1). */
private fun AnswerBuilder.step(step: Step): StepView =
    StepView(
        id = step.id,
        moment = step.moment,
        deathPlaces = step.deathPlaces ?: DeathPlace.entries,
        title = text(step.title),
        details = step.details?.let { text(it) },
        who = text(step.who),
        where = step.where?.let { text(it) },
        documents = documents(step.documents),
        cost = cost(step.cost),
        duration = step.duration?.let { text(it) },
        calls = step.calls.map { call(it) },
        sources = step.sources,
        verifiedAt = step.verifiedAt,
        stale = stale(step.verifiedAt),
        toVerify = toVerify(step.toVerify),
        reviewedBy = step.reviewedBy,
    )

/** S8: another destination with its revision, status, reviewers and summary; a destination always has a summary. */
private fun AnswerBuilder.comparison(other: ChecklistRecord): ComparisonView? =
    other.content.summary?.let {
        ComparisonView(other.destination, other.revision, other.status, other.content.reviewers.map { reviewerView(it) }, summary(it))
    }

/** S7: a review session, named only with the partner's written consent (ADR 0006, amendment of 2026-10-29). */
fun reviewerView(reviewer: Reviewer): ReviewerView =
    ReviewerView(reviewer.id, reviewer.type, reviewer.name.takeIf { reviewer.namePublic }, reviewer.reviewedAt)

private fun AnswerBuilder.summary(summary: Summary): SummaryView =
    SummaryView(
        delay = sourcedText(summary.delay),
        cost = sourcedCost(summary.cost),
        documents = sourcedDocuments(summary.documents),
        attendance = sourcedText(summary.attendance),
        reviewedBy = summary.reviewedBy,
    )

private fun AnswerBuilder.sourcedCost(rule: SourcedCost): SourcedCostView =
    SourcedCostView(cost(rule.cost), rule.sources, rule.verifiedAt, stale(rule.verifiedAt), toVerify(rule.toVerify))

private fun AnswerBuilder.cost(cost: Cost): CostView = CostView(cost.kind, cost.minEur, cost.maxEur, cost.note?.let { text(it) })
