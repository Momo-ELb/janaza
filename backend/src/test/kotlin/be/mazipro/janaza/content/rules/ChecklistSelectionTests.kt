package be.mazipro.janaza.content.rules

import be.mazipro.janaza.content.ActiveContentKeys
import be.mazipro.janaza.content.CallKind
import be.mazipro.janaza.content.CallTarget
import be.mazipro.janaza.content.ChecklistStatus
import be.mazipro.janaza.content.CostKind
import be.mazipro.janaza.content.DeathPlace
import be.mazipro.janaza.content.Destination
import be.mazipro.janaza.content.Language
import be.mazipro.janaza.content.Region
import be.mazipro.janaza.content.view.CallView
import be.mazipro.janaza.content.view.Text
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The selection of a checklist and the composition of its answer (M2-12 spec, section 5: S1, S2, S4 and S6 to S10). */
class ChecklistSelectionTests {
    private val instant = Instant.parse("2026-10-30T10:00:00Z")

    @ParameterizedTest(name = "{0}, withdrawn {1}, serve drafts {2}: {3}")
    @CsvSource(
        "PUBLISHED, false, false, true",
        "PUBLISHED, false, true, true",
        "DRAFT, false, false, false",
        "DRAFT, false, true, true",
        "IN_REVIEW, false, false, false",
        "IN_REVIEW, false, true, true",
        "PUBLISHED, true, false, false",
        "PUBLISHED, true, true, false",
        "DRAFT, true, true, false",
    )
    fun `S1 a checklist is servable when not withdrawn, and published or drafts served`(
        status: ChecklistStatus,
        withdrawn: Boolean,
        serveDrafts: Boolean,
        servable: Boolean,
    ) {
        val record = record(Destination.BURIAL_BE, status, withdrawnAt = instant.takeIf { withdrawn })

        assertEquals(servable, isServable(record, serveDrafts))
    }

    @Test
    fun `S2 no servable checklist for the region and destination answers nothing, whatever the reason`() {
        val records =
            listOf(
                record(Destination.BURIAL_BE, ChecklistStatus.DRAFT),
                record(Destination.REPATRIATION_MA, withdrawnAt = instant),
                record(Destination.REPATRIATION_TR, region = Region.WALLONIA),
            )

        listOf(Destination.BURIAL_BE, Destination.REPATRIATION_MA, Destination.REPATRIATION_TR, Destination.UNDECIDED).forEach {
            assertNull(servableChecklist(records, Region.BRUSSELS, it, serveDrafts = false), "$it")
            assertNull(checklistView(records, Region.BRUSSELS, it, serveDrafts = false, answer()), "$it")
        }
        assertNotNull(servableChecklist(records, Region.BRUSSELS, Destination.BURIAL_BE, serveDrafts = true))
    }

    @Test
    fun `S8 compares the other servable destinations of the region, in the fixed order, without the drafts`() {
        val records =
            listOf(
                record(Destination.REPATRIATION_OTHER),
                record(Destination.UNDECIDED),
                record(Destination.REPATRIATION_TR, ChecklistStatus.IN_REVIEW),
                record(Destination.BURIAL_BE),
                record(Destination.REPATRIATION_MA, withdrawnAt = instant),
                record(Destination.REPATRIATION_MA, region = Region.WALLONIA),
            )

        assertEquals(
            listOf(Destination.BURIAL_BE, Destination.REPATRIATION_OTHER),
            comparedChecklists(records, Region.BRUSSELS, serveDrafts = false).map { it.destination },
        )
        assertEquals(
            listOf(Destination.BURIAL_BE, Destination.REPATRIATION_TR, Destination.REPATRIATION_OTHER),
            comparedChecklists(records, Region.BRUSSELS, serveDrafts = true).map { it.destination },
        )
        assertEquals(emptyList(), comparedChecklists(listOf(record(Destination.UNDECIDED)), Region.BRUSSELS, serveDrafts = true))
    }

    @Test
    fun `S8 the not decided yet checklist has the comparison and no summary, the others the reverse`() {
        val records =
            listOf(
                record(Destination.UNDECIDED, revision = 4),
                record(Destination.REPATRIATION_MA, ChecklistStatus.DRAFT, revision = 2),
                record(Destination.BURIAL_BE, revision = 3),
            )

        val undecided = checkNotNull(checklistView(records, Region.BRUSSELS, Destination.UNDECIDED, serveDrafts = true, answer()))
        assertNull(undecided.summary)
        val comparison = checkNotNull(undecided.comparison)
        assertEquals(listOf(Destination.BURIAL_BE, Destination.REPATRIATION_MA), comparison.map { it.destination })
        assertEquals(listOf(3, 2), comparison.map { it.revision })
        assertEquals(listOf(ChecklistStatus.PUBLISHED, ChecklistStatus.DRAFT), comparison.map { it.status })
        assertEquals(REVIEWER_VIEWS, comparison.first().reviewers)
        assertEquals(
            Text("Fictif délai", Language.FR),
            comparison
                .first()
                .summary.delay.text,
        )

        val burial = checkNotNull(checklistView(records, Region.BRUSSELS, Destination.BURIAL_BE, serveDrafts = true, answer()))
        assertNull(burial.comparison)
        assertEquals(REVIEWED_BY, checkNotNull(burial.summary).reviewedBy)
        assertEquals(4, undecided.revision)
    }

    @Test
    fun `S8 an empty comparison when no other destination is servable, and a destination without summary is left out`() {
        val alone = listOf(record(Destination.UNDECIDED), record(Destination.BURIAL_BE, ChecklistStatus.DRAFT))
        assertEquals(emptyList(), checkNotNull(checklistView(alone, Region.BRUSSELS, Destination.UNDECIDED, false, answer())).comparison)

        // The schema requires a summary on every destination but UNDECIDED: a checklist without one is skipped.
        val withoutSummary = listOf(record(Destination.UNDECIDED), record(Destination.BURIAL_BE, summary = null))
        assertEquals(
            emptyList(),
            checkNotNull(checklistView(withoutSummary, Region.BRUSSELS, Destination.UNDECIDED, false, answer())).comparison,
        )
    }

    @Test
    fun `S6 the checklist is as old as its oldest rule, steps, summary and comparison, and stale when one rule is`() {
        val oldStep = listOf(step("fictif-un"), step("fictif-ancien", verifiedAt = TODAY.minusDays(181)))
        val stale =
            checkNotNull(
                checklistView(
                    listOf(record(Destination.BURIAL_BE, steps = oldStep)),
                    Region.BRUSSELS,
                    Destination.BURIAL_BE,
                    false,
                    answer(),
                ),
            )
        assertEquals(TODAY.minusDays(181), stale.oldestVerifiedAt)
        assertTrue(stale.stale)
        assertEquals(listOf(false, true), stale.steps.map { it.stale })

        val oldSummary = record(Destination.BURIAL_BE, summary = summary(verifiedAt = TODAY.minusDays(180)))
        val fresh = checkNotNull(checklistView(listOf(oldSummary), Region.BRUSSELS, Destination.BURIAL_BE, false, answer()))
        assertEquals(TODAY.minusDays(180), fresh.oldestVerifiedAt)
        assertFalse(fresh.stale)

        val oldComparison =
            listOf(record(Destination.UNDECIDED), record(Destination.REPATRIATION_TR, summary = summary(verifiedAt = TODAY.minusDays(200))))
        val compared = checkNotNull(checklistView(oldComparison, Region.BRUSSELS, Destination.UNDECIDED, false, answer()))
        assertEquals(TODAY.minusDays(200), compared.oldestVerifiedAt)
        assertTrue(compared.stale)
        assertTrue(
            checkNotNull(compared.comparison)
                .single()
                .summary.delay.stale,
        )
    }

    @ParameterizedTest(name = "now {0}, verified {1}: stale {2}")
    @CsvSource(
        // Already 27 April in Brussels: 180 days after 29 October 2026, then 181 days.
        "2027-04-26T22:30:00Z, 2026-10-29, false",
        "2027-04-26T22:30:00Z, 2026-10-28, true",
        // The night of the change to winter time: 31 October 2027 in Brussels.
        "2027-10-30T23:30:00Z, 2027-05-04, false",
        "2027-10-30T23:30:00Z, 2027-05-03, true",
        "2027-10-31T23:30:00Z, 2027-05-04, true",
    )
    fun `S5 the freshness uses the date in Brussels of the injected clock`(
        now: String,
        verifiedAt: String,
        stale: Boolean,
    ) {
        val today = brusselsToday(Clock.fixed(Instant.parse(now), ZoneOffset.UTC))
        val records =
            listOf(
                record(
                    Destination.BURIAL_BE,
                    steps = listOf(step("fictif", verifiedAt = java.time.LocalDate.parse(verifiedAt))),
                    summary = summary(verifiedAt = today),
                ),
            )

        val view = checkNotNull(checklistView(records, Region.BRUSSELS, Destination.BURIAL_BE, false, answer(today = today)))

        assertEquals(stale, view.stale)
        assertEquals(stale, view.steps.single().stale)
    }

    @Test
    fun `S7 N11 the reviewers in the order of the file, named only with their consent, and the reviewedBy as they are`() {
        val view =
            checkNotNull(checklistView(listOf(record(Destination.BURIAL_BE)), Region.BRUSSELS, Destination.BURIAL_BE, false, answer()))

        assertEquals(REVIEWER_VIEWS, view.reviewers)
        assertEquals(REVIEWED_BY, view.steps.single().reviewedBy)
        assertEquals(REVIEWED_BY, checkNotNull(view.summary).reviewedBy)
    }

    @Test
    fun `S10 the steps in the order of the file, all places of death by default, the optional texts when present`() {
        val steps =
            listOf(
                step("fictif-c", deathPlaces = listOf(DeathPlace.HOSPITAL), optionalTexts = true),
                step("fictif-a"),
                step("fictif-b", deathPlaces = listOf(DeathPlace.HOME, DeathPlace.OTHER)),
            )

        val view =
            checkNotNull(
                checklistView(
                    listOf(record(Destination.BURIAL_BE, steps = steps)),
                    Region.BRUSSELS,
                    Destination.BURIAL_BE,
                    false,
                    answer(),
                ),
            )

        assertEquals(listOf("fictif-c", "fictif-a", "fictif-b"), view.steps.map { it.id })
        assertEquals(
            listOf(listOf(DeathPlace.HOSPITAL), DeathPlace.entries, listOf(DeathPlace.HOME, DeathPlace.OTHER)),
            view.steps.map { it.deathPlaces },
        )
        val full = view.steps.first()
        assertEquals(Text("Fictif détail", Language.FR), full.details)
        assertEquals(Text("Fictif lieu", Language.FR), full.where)
        assertEquals(Text("Fictif durée", Language.FR), full.duration)
        assertEquals(CostKind.RANGE, full.cost.kind)
        assertEquals(Text("Fictif note de coût", Language.FR), full.cost.note)
        val bare = view.steps[1]
        assertNull(bare.details)
        assertNull(bare.where)
        assertNull(bare.duration)
        assertNull(bare.cost.note)
    }

    @Test
    fun `S9 the calls and the rule to verify of a step are resolved in the directory`() {
        val consulate = UUID.fromString("0192f0c4-7d1e-7c3a-9b2e-5a1f3c4d5e6f")
        val keys = ActiveContentKeys(mapOf("consulat-fictif-test" to consulate), emptySet())
        val calls = listOf(CallTarget(CallKind.COMMUNE), CallTarget(CallKind.CONSULATE, "consulat-fictif-test"))
        val toVerify =
            be.mazipro.janaza.content
                .ToVerify(CallTarget(CallKind.CEMETERY, "cimetiere-fictif-retire"))
        val answer = answer(keys = keys)

        val view =
            checklistView(
                listOf(record(Destination.BURIAL_BE, steps = listOf(step("fictif", calls = calls, toVerify = toVerify)))),
                Region.BRUSSELS,
                Destination.BURIAL_BE,
                false,
                answer,
            )

        val step = checkNotNull(view).steps.single()
        assertEquals(listOf(CallView(CallKind.COMMUNE, null, null), CallView(CallKind.CONSULATE, consulate, null)), step.calls)
        assertEquals(CallView(CallKind.CEMETERY, null, null), checkNotNull(step.toVerify).ask)
        assertEquals(setOf("cimetiere-fictif-retire"), answer.missingKeys)
    }

    @Test
    fun `S4 the language and the fallback of the answer, the comparison included`() {
        val dutch = text("Fictif titre", nl = reviewed("Fictieve titel"))
        val records =
            listOf(
                record(Destination.UNDECIDED, steps = listOf(step("fictif", title = dutch))),
                record(Destination.BURIAL_BE),
            )

        val view = checkNotNull(checklistView(records, Region.BRUSSELS, Destination.UNDECIDED, false, answer(Language.NL)))
        assertEquals(Language.NL, view.lang)
        assertEquals(Text("Fictieve titel", Language.NL), view.steps.single().title)
        // The other texts of the step, and those of the comparison, are only in French.
        assertTrue(view.fallback)

        val french = checkNotNull(checklistView(records, Region.BRUSSELS, Destination.UNDECIDED, false, answer(Language.FR)))
        assertEquals(Language.FR, french.lang)
        assertFalse(french.fallback)
    }
}
