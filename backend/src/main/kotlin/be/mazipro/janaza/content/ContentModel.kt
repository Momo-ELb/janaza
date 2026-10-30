package be.mazipro.janaza.content

import com.fasterxml.jackson.annotation.JsonProperty
import java.time.LocalDate

// The Kotlin model of the four kinds of content files (schemas v1 of content/schema/; ADR 0006 and 0008). Properties
// keep the schema's names in camelCase (snake_case in the YAML) and are required exactly when the schema requires them
// at their level: ContentModelTests compares both, as StageKamp does for its extraction schema (StageKamp ADR 0009).
// A property that the schema requires only under a condition (summary, location of an existing cemetery) is optional.
// Dates are LocalDate: a file reaches the model only once its dates are real dates (rule `date`).

/** One of the four kinds of content files, as the import (M2-12) stores it. */
sealed interface ContentEntry

enum class Region { BRUSSELS, FLANDERS, WALLONIA }

enum class Destination { BURIAL_BE, REPATRIATION_MA, REPATRIATION_TR, REPATRIATION_OTHER, UNDECIDED }

enum class ChecklistStatus { DRAFT, IN_REVIEW, PUBLISHED }

enum class ReviewerType { FUNERAL_HOME, MOSQUE, OTHER }

/** A2: now, within 24 hours, within 72 hours, after. The steps never go back in this order (rule `step-order`). */
enum class Moment { NOW, WITHIN_24H, WITHIN_72H, AFTER }

enum class DeathPlace { HOSPITAL, HOME, OTHER }

enum class CostKind { FREE, RANGE, UNKNOWN }

enum class CallKind { FUNERAL_HOME, MOSQUE, CONSULATE, COMMUNE, INTERCOMMUNALE, CEMETERY }

enum class DocumentRole { BRING, RECEIVE }

/**
 * A language of the app and of its content (ADR 0008), as account.language (ADR 0003): FR is the source, NL, AR and TR
 * are served only once reviewed.
 */
enum class Language { FR, NL, AR, TR }

/** ADR 0008: the only enumeration written in lower case in the YAML. */
enum class TranslationStatus {
    @JsonProperty("a_traduire")
    TO_TRANSLATE,

    @JsonProperty("a_relire")
    TO_REVIEW,

    @JsonProperty("relu")
    REVIEWED,
}

enum class PhoneLabel { MAIN, CIVIL_REGISTRY, CEMETERY, JANAZA, EMERGENCY, CALL_CENTER }

enum class Weekday { MO, TU, WE, TH, FR, SA, SU }

enum class CemeteryStatus { EXISTING, PLANNED }

enum class PlotType { MUSLIM, MULTIFAITH }

enum class ResidentsRule { RESIDENTS_ONLY, OPEN, UNKNOWN }

enum class ConcessionRule { REQUIRED, NOT_REQUIRED, UNKNOWN }

enum class Shroud { ALLOWED, NOT_ALLOWED, UNKNOWN }

enum class Orientation { QIBLA, OTHER, UNKNOWN }

enum class AuthorityType { COMMUNE, INTERCOMMUNALE }

/** A translation of a FR text (ADR 0008): only a `relu` one is ever served. */
data class Translation(
    val status: TranslationStatus,
    val text: String? = null,
    val frHash: String? = null,
    val reviewedBy: String? = null,
    val reviewedAt: LocalDate? = null,
)

/** A text in the four languages, FR being the source (`text` and `short_text` of the schema). */
data class LocalizedText(
    val fr: String,
    val nl: Translation,
    val ar: Translation,
    val tr: Translation,
)

/** An official name, not translated (ADR 0008, amendment of 2026-10-29). */
data class OfficialName(
    val fr: String,
    val nl: String? = null,
)

data class Source(
    val label: String,
    val url: String? = null,
)

/** Whom to call (A5) or to ask (to_verify): without key, the app chooses in the directory. */
data class CallTarget(
    val kind: CallKind,
    val key: String? = null,
)

data class ToVerify(
    val ask: CallTarget,
)

data class Document(
    val role: DocumentRole,
    val text: LocalizedText,
)

data class SourcedText(
    val text: LocalizedText,
    val sources: List<Source>,
    val verifiedAt: LocalDate,
    val toVerify: ToVerify? = null,
)

data class SourcedDocuments(
    val items: List<Document>,
    val sources: List<Source>,
    val verifiedAt: LocalDate,
    val toVerify: ToVerify? = null,
)

data class Location(
    val lat: Double,
    val lon: Double,
)

/** Opening hours as written: `"09:00"`, and `"24:00"` for a closing at midnight. */
data class Opening(
    val days: List<Weekday>,
    val opens: String,
    val closes: String,
)

data class Phone(
    val number: String,
    val label: PhoneLabel,
    val alwaysOpen: Boolean? = null,
    val hours: List<Opening>? = null,
    val timeZone: String? = null,
)

data class Contacts(
    val phones: List<Phone> = emptyList(),
    val email: String? = null,
    val website: String? = null,
    val confirmedPublic: List<String> = emptyList(),
)

/** `content/checklists/<region>-<destination>.yaml`. */
data class Checklist(
    val region: Region,
    val destination: Destination,
    val status: ChecklistStatus,
    val reviewers: List<Reviewer>,
    val retiredStepIds: List<String> = emptyList(),
    val summary: Summary? = null,
    val steps: List<Step>,
) : ContentEntry

/**
 * A review session of a partner (N11), never rewritten once it is in the main branch (rule `reviewer-append-only`), but for
 * [namePublic]: the partner's written consent to be named, which may be given or withdrawn later (ADR 0006, amendment
 * of 2026-10-29).
 */
data class Reviewer(
    val id: String,
    val type: ReviewerType,
    val name: String,
    val reviewedAt: LocalDate,
    val namePublic: Boolean = false,
)

data class Cost(
    val kind: CostKind,
    val minEur: Int? = null,
    val maxEur: Int? = null,
    val note: LocalizedText? = null,
)

data class Step(
    val id: String,
    val moment: Moment,
    val deathPlaces: List<DeathPlace>? = null,
    val title: LocalizedText,
    val details: LocalizedText? = null,
    val who: LocalizedText,
    val where: LocalizedText? = null,
    val documents: List<Document>,
    val cost: Cost,
    val duration: LocalizedText? = null,
    val calls: List<CallTarget> = emptyList(),
    val sources: List<Source>,
    val verifiedAt: LocalDate,
    val toVerify: ToVerify? = null,
    val reviewedBy: List<String>,
)

data class SourcedCost(
    val cost: Cost,
    val sources: List<Source>,
    val verifiedAt: LocalDate,
    val toVerify: ToVerify? = null,
)

/** The destination's summary for the "not decided yet" comparison (A6). */
data class Summary(
    val delay: SourcedText,
    val cost: SourcedCost,
    val documents: SourcedDocuments,
    val attendance: SourcedText,
    val reviewedBy: List<String>,
)

/** `content/directory/cemeteries/<key>.yaml`. */
data class Cemetery(
    val name: OfficialName,
    val commune: String,
    val manager: String,
    val status: CemeteryStatus,
    val plotType: PlotType,
    val address: String? = null,
    val location: Location? = null,
    val conditions: Conditions,
    val places: Places? = null,
    val contacts: Contacts? = null,
    val note: LocalizedText? = null,
    val sources: List<Source>,
    val verifiedAt: LocalDate,
) : ContentEntry

data class Conditions(
    val residents: Residents,
    val concession: Concession,
    val shroud: Shroud,
    val orientation: Orientation,
)

data class Residents(
    val rule: ResidentsRule,
    val communes: List<String>? = null,
)

data class Concession(
    val rule: ConcessionRule,
    val bodies: Int? = null,
    val durationsYears: List<Int>? = null,
)

data class Places(
    val count: Int,
    val sources: List<Source>,
    val verifiedAt: LocalDate,
)

/** `content/directory/consulates/<key>.yaml`. */
data class Consulate(
    val name: OfficialName,
    val country: String,
    val region: Region,
    val commune: String? = null,
    val address: String,
    val location: Location,
    val contacts: Contacts,
    val jurisdiction: SourcedText? = null,
    val documents: SourcedDocuments? = null,
    val note: LocalizedText? = null,
    val sources: List<Source>,
    val verifiedAt: LocalDate,
) : ContentEntry

/** `content/directory/authorities/<key>.yaml`: a commune or an intercommunale. */
data class Authority(
    val type: AuthorityType,
    val name: OfficialName,
    val region: Region,
    val commune: String? = null,
    val address: String,
    val location: Location,
    val contacts: Contacts,
    val note: LocalizedText? = null,
    val sources: List<Source>,
    val verifiedAt: LocalDate,
) : ContentEntry
