package be.mazipro.janaza.content.view

import be.mazipro.janaza.content.CallKind
import be.mazipro.janaza.content.ChecklistStatus
import be.mazipro.janaza.content.CostKind
import be.mazipro.janaza.content.DeathPlace
import be.mazipro.janaza.content.Destination
import be.mazipro.janaza.content.DocumentRole
import be.mazipro.janaza.content.Language
import be.mazipro.janaza.content.Moment
import be.mazipro.janaza.content.Region
import be.mazipro.janaza.content.ReviewerType
import be.mazipro.janaza.content.Source
import io.swagger.v3.oas.annotations.media.Schema
import java.time.LocalDate
import java.util.UUID

// The content as the API serves it (M2-12 spec, section 4; M2-13 spec, sections 2 and 3), built by content.rules from
// the validated files. JSON in camelCase; official names, addresses and source labels are never translated.

internal const val TEXT_DESCRIPTION =
    "A text of the content in one language: the requested one when its translation is reviewed, else the French source"
internal const val STALE_DESCRIPTION =
    "Verified more than 180 days ago in Brussels time (N10): shown with a warning. The app computes it again offline."
internal const val TO_VERIFY_DESCRIPTION = "Whom to ask when the rule is still to be confirmed (N10); null when it is not"

@Schema(description = TEXT_DESCRIPTION)
data class Text(
    val text: String,
    @Schema(
        description =
            "The language actually served: a text whose language differs from the interface is isolated in the reading " +
                "direction (FSI/PDI, ADR 0008)",
    )
    val lang: Language,
)

/** Whom to call (A5) or to ask (to_verify). */
@Schema(
    description =
        "Whom to call or to ask. Without organizationId nor cemeteryKey, the app lets the family choose in the directory " +
            "(kind gives the type of entry).",
)
data class CallView(
    val kind: CallKind,
    @Schema(description = "The organization to call (GET /organizations/{id}); null when the app chooses in the directory")
    val organizationId: UUID?,
    @Schema(description = "The cemetery to call (GET /cemeteries/{key}); null unless kind is CEMETERY and a cemetery is named")
    val cemeteryKey: String?,
)

data class ToVerifyView(
    val ask: CallView,
)

data class DocumentView(
    val role: DocumentRole,
    val text: Text,
)

data class CostView(
    val kind: CostKind,
    @Schema(description = "Lowest indicative cost in euros, for a RANGE")
    val minEur: Int?,
    @Schema(description = "Highest indicative cost in euros, for a RANGE")
    val maxEur: Int?,
    val note: Text?,
)

/** A sourced text: a summary criterion (A6), the jurisdiction of a consulate (B4). */
data class SourcedTextView(
    val text: Text,
    val sources: List<Source>,
    val verifiedAt: LocalDate,
    @Schema(description = STALE_DESCRIPTION)
    val stale: Boolean,
    @Schema(description = TO_VERIFY_DESCRIPTION)
    val toVerify: ToVerifyView?,
)

data class SourcedCostView(
    val cost: CostView,
    val sources: List<Source>,
    val verifiedAt: LocalDate,
    @Schema(description = STALE_DESCRIPTION)
    val stale: Boolean,
    @Schema(description = TO_VERIFY_DESCRIPTION)
    val toVerify: ToVerifyView?,
)

data class SourcedDocumentsView(
    val items: List<DocumentView>,
    val sources: List<Source>,
    val verifiedAt: LocalDate,
    @Schema(description = STALE_DESCRIPTION)
    val stale: Boolean,
    @Schema(description = TO_VERIFY_DESCRIPTION)
    val toVerify: ToVerifyView?,
)

/** The summary of a destination, for the "not decided yet" comparison (A6). */
data class SummaryView(
    val delay: SourcedTextView,
    val cost: SourcedCostView,
    val documents: SourcedDocumentsView,
    val attendance: SourcedTextView,
    @Schema(description = "Ids of the review sessions (reviewers) that reviewed the summary (N11)")
    val reviewedBy: List<String>,
)

/** A step of the 72 hours (A1, A2). */
data class StepView(
    @Schema(description = "Stable id, never reused: the app keeps the state of the step under it (A3)")
    val id: String,
    val moment: Moment,
    @Schema(description = "Places of death the step applies to; the app filters on them (A1)")
    val deathPlaces: List<DeathPlace>,
    val title: Text,
    val details: Text?,
    val who: Text,
    val where: Text?,
    val documents: List<DocumentView>,
    val cost: CostView,
    val duration: Text?,
    @Schema(description = "Whom to call for this step (A5)")
    val calls: List<CallView>,
    val sources: List<Source>,
    val verifiedAt: LocalDate,
    @Schema(description = STALE_DESCRIPTION)
    val stale: Boolean,
    @Schema(description = TO_VERIFY_DESCRIPTION)
    val toVerify: ToVerifyView?,
    @Schema(description = "Ids of the review sessions (reviewers) that reviewed the step (N11)")
    val reviewedBy: List<String>,
)

/** A review session of a partner (N11), named only with its written consent (ADR 0006, amendment of 2026-10-29). */
data class ReviewerView(
    @Schema(description = "Id of the review session, cited by the reviewedBy of the steps and of the summary")
    val id: String,
    val type: ReviewerType,
    @Schema(
        description =
            "Name of the partner organization, only when it agreed in writing to be named; null otherwise, and the app " +
                "says \"reviewed by a partner mosque and funeral home\"",
    )
    val name: String?,
    val reviewedAt: LocalDate,
)

/** Another destination of the region, for the "not decided yet" comparison (A6): no ranking, no recommendation (N12). */
data class ComparisonView(
    val destination: Destination,
    val revision: Int,
    val status: ChecklistStatus,
    val reviewers: List<ReviewerView>,
    val summary: SummaryView,
)

/** The checklist of a region and a destination, in one language (M2-12 spec, section 4). */
data class ChecklistView(
    val region: Region,
    val destination: Destination,
    @Schema(description = "Revision of the checklist: any other value than the one kept offline is new content (N4)")
    val revision: Int,
    @Schema(description = "Anything but PUBLISHED is shown with a \"being reviewed\" banner (ADR 0006, amendment of 2026-10-29)")
    val status: ChecklistStatus,
    @Schema(description = "The requested language")
    val lang: Language,
    @Schema(description = "True when the language is not FR and at least one text of the answer is served in French")
    val fallback: Boolean,
    @Schema(description = "Review sessions of the partners, in the order of the file (N11)")
    val reviewers: List<ReviewerView>,
    @Schema(description = "Oldest verification date of the rules of the answer (steps, summary, comparison)")
    val oldestVerifiedAt: LocalDate,
    @Schema(description = "True when at least one rule of the answer is stale")
    val stale: Boolean,
    @Schema(description = "Steps in the order of the file")
    val steps: List<StepView>,
    @Schema(description = "Summary of the destination; null for UNDECIDED")
    val summary: SummaryView?,
    @Schema(
        description =
            "UNDECIDED only: the other servable destinations of the region, in the fixed order BURIAL_BE, " +
                "REPATRIATION_MA, REPATRIATION_TR, REPATRIATION_OTHER. Null for the other destinations.",
    )
    val comparison: List<ComparisonView>?,
)
