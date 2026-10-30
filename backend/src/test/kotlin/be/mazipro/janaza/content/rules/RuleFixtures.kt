package be.mazipro.janaza.content.rules

import be.mazipro.janaza.content.ActiveContentKeys
import be.mazipro.janaza.content.CallKind
import be.mazipro.janaza.content.CallTarget
import be.mazipro.janaza.content.Checklist
import be.mazipro.janaza.content.ChecklistRecord
import be.mazipro.janaza.content.ChecklistStatus
import be.mazipro.janaza.content.Cost
import be.mazipro.janaza.content.CostKind
import be.mazipro.janaza.content.DeathPlace
import be.mazipro.janaza.content.Destination
import be.mazipro.janaza.content.Document
import be.mazipro.janaza.content.DocumentRole
import be.mazipro.janaza.content.Language
import be.mazipro.janaza.content.LocalizedText
import be.mazipro.janaza.content.Moment
import be.mazipro.janaza.content.Region
import be.mazipro.janaza.content.Reviewer
import be.mazipro.janaza.content.ReviewerType
import be.mazipro.janaza.content.Source
import be.mazipro.janaza.content.SourcedCost
import be.mazipro.janaza.content.SourcedDocuments
import be.mazipro.janaza.content.SourcedText
import be.mazipro.janaza.content.Step
import be.mazipro.janaza.content.Summary
import be.mazipro.janaza.content.ToVerify
import be.mazipro.janaza.content.Translation
import be.mazipro.janaza.content.TranslationStatus
import be.mazipro.janaza.content.view.ReviewerView
import java.time.Instant
import java.time.LocalDate

// Model objects for the unit tests of content.rules, built in Kotlin so that each test shows the one value it sets.
// Fictitious texts only (CLAUDE.md).

/** The day of the tests in Brussels, as TEST_NOW. */
val TODAY: LocalDate = LocalDate.of(2026, 11, 2)

val VERIFIED: LocalDate = LocalDate.of(2026, 10, 28)

val NO_KEYS = ActiveContentKeys(emptyMap(), emptySet())

fun toTranslate() = Translation(TranslationStatus.TO_TRANSLATE)

fun toReview(text: String) = Translation(TranslationStatus.TO_REVIEW, text, "0123456789abcdef")

fun reviewed(text: String) = Translation(TranslationStatus.REVIEWED, text, "0123456789abcdef", "Relecteur Fictif", VERIFIED)

/** A FR text whose translations are still to be written, unless given. */
fun text(
    fr: String,
    nl: Translation = toTranslate(),
    ar: Translation = toTranslate(),
    tr: Translation = toTranslate(),
) = LocalizedText(fr, nl, ar, tr)

val SOURCES = listOf(Source("Page Fictif", "https://www.example.org/fictif"))

/** The funeral home agreed in writing to be named, the mosque did not (ADR 0006, amendment of 2026-10-29). */
val REVIEWERS =
    listOf(
        Reviewer("pf-fictif-2026-10", ReviewerType.FUNERAL_HOME, "Pompes funèbres Fictif", VERIFIED, namePublic = true),
        Reviewer("mosquee-fictif-2026-10", ReviewerType.MOSQUE, "Mosquée Fictif", VERIFIED),
    )

/** [REVIEWERS] as the API serves them: the mosque without its name. */
val REVIEWER_VIEWS =
    listOf(
        ReviewerView("pf-fictif-2026-10", ReviewerType.FUNERAL_HOME, "Pompes funèbres Fictif", VERIFIED),
        ReviewerView("mosquee-fictif-2026-10", ReviewerType.MOSQUE, null, VERIFIED),
    )

val REVIEWED_BY = REVIEWERS.map { it.id }

fun step(
    id: String,
    verifiedAt: LocalDate = VERIFIED,
    title: LocalizedText = text("Fictif titre $id"),
    deathPlaces: List<DeathPlace>? = null,
    calls: List<CallTarget> = emptyList(),
    toVerify: ToVerify? = null,
    optionalTexts: Boolean = false,
) = Step(
    id = id,
    moment = Moment.NOW,
    deathPlaces = deathPlaces,
    title = title,
    details = text("Fictif détail").takeIf { optionalTexts },
    who = text("Fictif proche"),
    where = text("Fictif lieu").takeIf { optionalTexts },
    documents = listOf(Document(DocumentRole.BRING, text("Fictif pièce d'identité"))),
    cost = if (optionalTexts) Cost(CostKind.RANGE, 0, 100, text("Fictif note de coût")) else Cost(CostKind.FREE),
    duration = text("Fictif durée").takeIf { optionalTexts },
    calls = calls,
    sources = SOURCES,
    verifiedAt = verifiedAt,
    toVerify = toVerify,
    reviewedBy = REVIEWED_BY,
)

fun summary(
    verifiedAt: LocalDate = VERIFIED,
    delay: LocalizedText = text("Fictif délai"),
) = Summary(
    delay = SourcedText(delay, SOURCES, verifiedAt),
    cost = SourcedCost(Cost(CostKind.UNKNOWN, note = text("Fictif coût")), SOURCES, verifiedAt),
    documents = SourcedDocuments(listOf(Document(DocumentRole.RECEIVE, text("Fictif permis"))), SOURCES, verifiedAt),
    attendance = SourcedText(text("Fictif présence"), SOURCES, verifiedAt, ToVerify(CallTarget(CallKind.MOSQUE))),
    reviewedBy = REVIEWED_BY,
)

/** A checklist of [destination]: a summary unless UNDECIDED, as the schema requires. */
fun record(
    destination: Destination,
    status: ChecklistStatus = ChecklistStatus.PUBLISHED,
    region: Region = Region.BRUSSELS,
    withdrawnAt: Instant? = null,
    revision: Int = 1,
    steps: List<Step> = listOf(step("fictif-${destination.name.lowercase()}")),
    summary: Summary? = summary().takeUnless { destination == Destination.UNDECIDED },
) = ChecklistRecord(
    region = region,
    destination = destination,
    status = status,
    revision = revision,
    content = Checklist(region, destination, status, REVIEWERS, emptyList(), summary, steps),
    withdrawnAt = withdrawnAt,
)

fun answer(
    lang: Language = Language.FR,
    today: LocalDate = TODAY,
    keys: ActiveContentKeys = NO_KEYS,
) = AnswerBuilder(lang, today, keys)
