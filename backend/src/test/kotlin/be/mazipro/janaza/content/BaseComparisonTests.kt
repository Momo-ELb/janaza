package be.mazipro.janaza.content

import be.mazipro.janaza.content.CaseFiles.CHECKLIST
import be.mazipro.janaza.content.ContentRulesTests.Companion.FIRST_STEP_REVIEWS
import be.mazipro.janaza.content.ContentRulesTests.Companion.VALID
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.Arguments.arguments
import org.junit.jupiter.params.provider.MethodSource
import kotlin.test.assertEquals

/**
 * The rules that compare a checklist with the base branch (M2-11 spec, sections 5 and 8.3; N11, A3): the base is the
 * valid case, a PUBLISHED checklist reviewed by a funeral home and a mosque; each case is the next version of it.
 */
class BaseComparisonTests {
    @ParameterizedTest(name = "{0}")
    @MethodSource("versions")
    fun `N11 A3 the next version of a reviewed checklist is compared with the base branch`(
        case: String,
        current: ContentCase,
        base: ContentCase,
        expected: List<Triple<String, String, String>>,
    ) {
        assertEquals(expected, errorsOf(current.validate(base = base)), case)
    }

    companion object {
        private const val REVIEWS = "reviewed_by: [pf-fictif-2026-10, mosquee-fictif-2026-10]"
        private const val SECOND_STEP_REVIEWS = "$REVIEWS\n  - id: fictif-inhumation"
        private const val RETIRED = "retired_step_ids: [fictif-etape-retiree]"

        /** Two review sessions added after the base version, a funeral home and a mosque. */
        private const val NEW_REVIEWS =
            "  - id: pf-fictif-2026-11\n    type: FUNERAL_HOME\n    name: Pompes funèbres Fictif\n    reviewed_at: 2026-11-01\n" +
                "  - id: mosquee-fictif-2026-11\n    type: MOSQUE\n    name: Mosquée Fictif\n    reviewed_at: 2026-11-01\n$RETIRED"

        private val NEW_STEP =
            """
            |  - id: fictif-apres
            |    moment: AFTER
            |    title:
            |      fr: "Fictif : demander les certificats"
            |      nl: { status: a_traduire }
            |      ar: { status: a_traduire }
            |      tr: { status: a_traduire }
            |    who:
            |      fr: Fictif famille.
            |      nl: { status: a_traduire }
            |      ar: { status: a_traduire }
            |      tr: { status: a_traduire }
            |    documents: []
            |    cost:
            |      kind: FREE
            |    sources:
            |      - label: Commune Fictif, appel
            |    verified_at: 2026-10-30
            |
            """.trimMargin()

        private fun lastStepRemoved(): ContentCase {
            val text = VALID.text(CHECKLIST)
            return VALID.with(CHECKLIST, text.substringBefore("  - id: fictif-inhumation"))
        }

        private fun error(
            pointer: String,
            rule: String,
        ) = Triple(CHECKLIST, pointer, rule)

        private fun case(
            name: String,
            current: ContentCase,
            vararg expected: Triple<String, String, String>,
        ): Arguments = arguments(name, current, VALID, expected.toList())

        @JvmStatic
        fun versions(): List<Arguments> =
            listOf(
                case("unchanged", VALID),
                case("retired-step: a step removed without retiring its id", lastStepRemoved(), error("/retired_step_ids", "retired-step")),
                case(
                    "retired-step: a step removed with its id retired",
                    lastStepRemoved().edit(CHECKLIST, RETIRED, "retired_step_ids: [fictif-etape-retiree, fictif-inhumation]"),
                ),
                case(
                    "retired-step: a retired id that comes back, as a new step",
                    VALID
                        .edit(CHECKLIST, RETIRED, "retired_step_ids: [fictif-inhumation]")
                        .edit(CHECKLIST, "id: fictif-inhumation", "id: fictif-etape-retiree"),
                    error("/retired_step_ids", "retired-step"),
                    error("/steps/2/reviewed_by", "review-after-change"),
                ),
                case(
                    "retired-step: a retired id no longer retired",
                    VALID.edit(CHECKLIST, RETIRED, "retired_step_ids: []"),
                    error("/retired_step_ids", "retired-step"),
                ),
            ) + reviewVersions()

        /** The versions that change what a review covers, or the reviews themselves. */
        private fun reviewVersions(): List<Arguments> =
            listOf(
                case(
                    "review-after-change: a FR title changed under the reviews of the base",
                    VALID.edit(CHECKLIST, "le décès à la commune", "le décès à l'état civil"),
                    error("/steps/1/reviewed_by", "review-after-change"),
                ),
                case(
                    "review-after-change: the same change with new reviews only",
                    VALID
                        .edit(CHECKLIST, "le décès à la commune", "le décès à l'état civil")
                        .edit(CHECKLIST, RETIRED, NEW_REVIEWS)
                        .edit(CHECKLIST, SECOND_STEP_REVIEWS, SECOND_STEP_REVIEWS.replace("2026-10", "2026-11")),
                ),
                case(
                    "review-after-change: a to_verify lifted under the reviews of the base",
                    VALID.edit(
                        CHECKLIST,
                        "    to_verify:\n      ask:\n        kind: INTERCOMMUNALE\n        key: intercommunale-fictif-test\n",
                        "",
                    ),
                    error("/steps/1/reviewed_by", "review-after-change"),
                ),
                case(
                    "review-after-change: the summary changed under the reviews of the base",
                    VALID.edit(CHECKLIST, "Fictif délai habituel", "Fictif délai le plus court"),
                    error("/summary/reviewed_by", "review-after-change"),
                ),
                case(
                    "review-after-change: a re-verification, a new source and a NL translation need no review",
                    VALID
                        .edit(
                            CHECKLIST,
                            "verified_at: 2026-10-28\n    $FIRST_STEP_REVIEWS",
                            "verified_at: 2026-11-01\n    $FIRST_STEP_REVIEWS",
                        ).edit(
                            CHECKLIST,
                            "label: Ordonnance Fictif du 29/11/2018, art. 3",
                            "label: Ordonnance Fictif du 29/11/2018, art. 4",
                        ).edit(
                            CHECKLIST,
                            "het overlijden laten vaststellen door een arts",
                            "het overlijden door een arts laten vaststellen",
                        ),
                ),
            ) + newStepVersions()

        /** The versions with a new step, and those that change the list of reviews. */
        private fun newStepVersions(): List<Arguments> =
            listOf(
                case(
                    "review-after-change: a new step that cites a review of the base",
                    VALID.with(CHECKLIST, VALID.text(CHECKLIST) + NEW_STEP + "    $REVIEWS\n"),
                    error("/steps/3/reviewed_by", "review-after-change"),
                ),
                case(
                    "review-after-change: a new step reviewed by new sessions",
                    VALID
                        .edit(CHECKLIST, RETIRED, NEW_REVIEWS)
                        .let {
                            it.with(
                                CHECKLIST,
                                it.text(CHECKLIST) + NEW_STEP + "    reviewed_by: [pf-fictif-2026-11, mosquee-fictif-2026-11]\n",
                            )
                        },
                ),
                case(
                    "reviewer-append-only: the date of a review of the base changed",
                    VALID.edit(
                        CHECKLIST,
                        "name: Pompes funèbres Fictif\n    reviewed_at: 2026-10-28",
                        "name: Pompes funèbres Fictif\n    reviewed_at: 2026-10-27",
                    ),
                    error("/reviewers/0", "reviewer-append-only"),
                ),
                case(
                    "reviewer-append-only: the funeral home withdraws its consent to be named",
                    VALID.edit(CHECKLIST, "    name_public: true\n", "    name_public: false\n"),
                ),
                case(
                    "reviewer-append-only: the funeral home's consent removed, as if never given",
                    VALID.edit(CHECKLIST, "    name_public: true\n", ""),
                ),
                case(
                    "reviewer-append-only: the mosque gives its consent to be named",
                    VALID.edit(CHECKLIST, "    name: Mosquée Fictif\n", "    name: Mosquée Fictif\n    name_public: true\n"),
                ),
                case(
                    "reviewer-append-only: the name of a review of the base changed with its consent",
                    VALID.edit(
                        CHECKLIST,
                        "    name: Pompes funèbres Fictif\n    reviewed_at: 2026-10-28\n    # Accord",
                        "    name: Pompes funèbres Fictif bis\n    reviewed_at: 2026-10-28\n    # Accord",
                    ),
                    error("/reviewers/0", "reviewer-append-only"),
                ),
                case(
                    "reviewer-append-only: a review of the base that no step cites removed",
                    VALID.edit(
                        CHECKLIST,
                        "  - id: association-fictif-2026-09\n    type: OTHER\n    name: Association Fictif\n    reviewed_at: 2026-09-15\n",
                        "",
                    ),
                ),
                // A checklist new in this version: every step is new and cites its reviews, compared with nothing.
                arguments("a checklist absent from the base", VALID, VALID.without(CHECKLIST), emptyList<Triple<String, String, String>>()),
            )
    }
}
