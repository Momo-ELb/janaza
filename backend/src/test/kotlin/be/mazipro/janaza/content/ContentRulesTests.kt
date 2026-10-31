package be.mazipro.janaza.content

import be.mazipro.janaza.content.CaseFiles.CEMETERY
import be.mazipro.janaza.content.CaseFiles.CHECKLIST
import be.mazipro.janaza.content.CaseFiles.COMMUNE
import be.mazipro.janaza.content.CaseFiles.CONSULATE
import be.mazipro.janaza.content.CaseFiles.INTERCOMMUNALE
import be.mazipro.janaza.content.rules.brusselsToday
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.Arguments.arguments
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.MethodSource
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The deterministic rules of validateContent (M2-11 spec, sections 4 and 8.2): the valid case passes every rule, then
 * each case breaks one rule with one edit and gets exactly the expected errors (file, JSON pointer, rule).
 */
class ContentRulesTests {
    @Test
    fun `A2 N10 N11 the complete valid case has no error and no warning`() {
        val report = VALID.validate()

        assertEquals(emptyList(), report.problems)
        assertEquals(6, report.fileCount)
        assertEquals(
            listOf("Checklist", "Checklist", "Authority", "Authority", "Cemetery", "Consulate"),
            report.documents.map { it.entry::class.simpleName },
        )
    }

    @Test
    fun `A2 N10 the examples of content-schema-examples, laid out as content files, pass every rule`() {
        val report = ContentCase.examples().validate()

        assertEquals(emptyList(), report.errors)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("brokenCases")
    fun `each rule refuses its case with exactly the expected errors`(
        case: String,
        content: ContentCase,
        expected: List<Triple<String, String, String>>,
    ) {
        assertEquals(expected, errorsOf(content.validate()), case)
    }

    @Test
    fun `date accepts today and refuses tomorrow, at 23 30 UTC on the eve of a new day in Brussels`() {
        val today = brusselsToday(Clock.fixed(Instant.parse("2026-11-01T23:30:00Z"), ZoneOffset.UTC))

        assertEquals(emptyList(), errorsOf(VALID.edit(CEMETERY, PLACES_VERIFIED, "verified_at: 2026-11-02").validate(today)))
        assertEquals(
            listOf(Triple(CEMETERY, "/places/verified_at", "date")),
            errorsOf(VALID.edit(CEMETERY, PLACES_VERIFIED, "verified_at: 2026-11-03").validate(today)),
        )
    }

    @Test
    fun `translation-hash gives the expected fingerprint of the new FR text`() {
        val changed = "Fictif : faire constater le décès par le médecin"
        val report = VALID.edit(CHECKLIST, "fr: \"$TITLE_WITH_DRAFT\"", "fr: \"$changed\"").validate()

        assertEquals(
            listOf("FR text changed: update the translation, set status a_relire, fr_hash \"${frHash(changed)}\""),
            report.errors.map { it.message },
        )
        assertEquals("fedc910fb0532be4", frHash(TITLE_WITH_DRAFT))
    }

    @ParameterizedTest(name = "verified {0} days ago: {1}")
    @CsvSource("90, ", "91, reverify", "180, reverify", "181, stale")
    fun `reverify and stale warn beyond 90 and 180 days, without failing`(
        days: Long,
        warning: String?,
    ) {
        val verifiedAt = TEST_TODAY.minusDays(days)
        val report = VALID.edit(COMMUNE, "verified_at: 2026-10-28", "verified_at: $verifiedAt").validate()

        assertTrue(report.isValid)
        assertEquals(listOfNotNull(warning?.let { Triple(COMMUNE, "/verified_at", it) }), warningsOf(report))
        warning?.let {
            assertTrue(
                report.warnings
                    .single()
                    .message
                    .startsWith("verified $days days ago"),
                report.warnings.single().message,
            )
        }
    }

    @Test
    fun `personal-data never copies the number it found into its message`() {
        val report = VALID.edit(CHECKLIST, WHO_OF_FIRST_STEP, "fr: Fictif proche qui appelle le 02 515 69 09.").validate()

        assertEquals(listOf(Triple(CHECKLIST, "/steps/0/who/fr", "personal-data")), errorsOf(report))
        report.problems.forEach { assertTrue("515" !in it.line(), it.line()) }
    }

    companion object {
        val VALID: ContentCase = ContentCase.load("valid")

        const val TITLE_WITH_DRAFT = "Fictif : faire constater le décès par un médecin"
        const val PLACES_VERIFIED = "verified_at: 2026-10-20"
        const val NL_DRAFT = "text: \"Fictief: het overlijden laten vaststellen door een arts\""
        const val WHO_OF_FIRST_STEP = "fr: Fictif proche qui fait la démarche."
        private const val REVIEWS = "reviewed_by: [pf-fictif-2026-10, mosquee-fictif-2026-10]"

        /** The reviewers of the first step, and of the summary: the same line ends each step. */
        const val FIRST_STEP_REVIEWS = "$REVIEWS\n  - id: fictif-declaration"
        const val SUMMARY_REVIEWS = "$REVIEWS\nsteps:"

        private fun error(
            file: String,
            pointer: String,
            rule: String,
        ) = Triple(file, pointer, rule)

        private fun case(
            name: String,
            content: ContentCase,
            vararg expected: Triple<String, String, String>,
        ): Arguments = arguments(name, content, expected.toList())

        @JvmStatic
        fun brokenCases(): List<Arguments> = layoutAndYaml() + names() + references() + checklists() + values() + personalData()

        private fun layoutAndYaml(): List<Arguments> =
            listOf(
                "directory/mosques/mosquee-fictif.yaml",
                "checklists/bxl-inhumation.yml",
                "checklists/archive/bxl-inhumation.yaml",
                "directory/cemeteries/notes.txt",
            ).map { path -> case("layout: $path", VALID.with(path, VALID.text(INTERCOMMUNALE)), error(path, "", "layout")) } +
                listOf(
                    case(
                        "yaml: a duplicate key",
                        VALID.with(COMMUNE, VALID.text(COMMUNE) + "region: BRUSSELS\n"),
                        error(COMMUNE, "", "yaml"),
                    ),
                    case(
                        "yaml: an anchor and an alias",
                        VALID.edit(COMMUNE, "lat: 50.836", "lat: &lat 50.836\n  copy: *lat"),
                        error(COMMUNE, "", "yaml"),
                        error(COMMUNE, "", "yaml"),
                    ),
                    case(
                        "yaml: a Latin-1 file",
                        VALID.with(COMMUNE, VALID.text(COMMUNE).toByteArray(Charsets.ISO_8859_1)),
                        error(COMMUNE, "", "yaml"),
                    ),
                    case(
                        "schema: shroud YES",
                        VALID.edit(CEMETERY, "shroud: UNKNOWN", "shroud: YES"),
                        error(CEMETERY, "/conditions/shroud", "schema"),
                    ),
                    case(
                        "schema: shroud NO, a string in YAML 1.2",
                        VALID.edit(CEMETERY, "shroud: UNKNOWN", "shroud: NO"),
                        error(CEMETERY, "/conditions/shroud", "schema"),
                    ),
                )

        private fun names(): List<Arguments> {
            val wrongChecklist = "checklists/bxl-rapatriement-ma.yaml"
            val badKey = "directory/authorities/Intercommunale_Fictive.yaml"
            val longKey = "directory/authorities/${"a".repeat(61)}.yaml"
            val sameKey = "directory/cemeteries/intercommunale-fictif-test.yaml"
            return listOf(
                case(
                    "file-name: a checklist under another destination",
                    VALID.without(CHECKLIST).with(wrongChecklist, VALID.text(CHECKLIST)),
                    error(wrongChecklist, "", "file-name"),
                ),
                case(
                    "file-name: a key with capitals and an underscore",
                    VALID.with(badKey, VALID.text(INTERCOMMUNALE)),
                    error(badKey, "", "file-name"),
                ),
                case("file-name: a key of 61 characters", VALID.with(longKey, VALID.text(INTERCOMMUNALE)), error(longKey, "", "file-name")),
                case(
                    "unique-key: a cemetery with the key of an authority",
                    VALID.with(sameKey, VALID.text(CEMETERY)),
                    error(INTERCOMMUNALE, "", "unique-key"),
                    error(sameKey, "", "unique-key"),
                ),
            )
        }

        private fun references(): List<Arguments> =
            listOf(
                case(
                    "reference: an unknown manager",
                    VALID.edit(CEMETERY, "manager: intercommunale-fictif-test", "manager: intercommunale-inconnue"),
                    error(CEMETERY, "/manager", "reference"),
                ),
                case(
                    "reference: an unknown consulate",
                    VALID.edit(CHECKLIST, "key: consulat-fictif-test", "key: consulat-inconnu"),
                    error(CHECKLIST, "/steps/1/calls/2/key", "reference"),
                ),
                case(
                    "reference: a COMMUNE call to an intercommunale",
                    VALID.edit(CHECKLIST, "key: commune-fictif-anderlecht", "key: intercommunale-fictif-test"),
                    error(CHECKLIST, "/steps/1/calls/1/key", "reference"),
                ),
                case(
                    "reference: an INTERCOMMUNALE to_verify to a commune",
                    VALID.edit(CHECKLIST, "key: intercommunale-fictif-test", "key: commune-fictif-anderlecht"),
                    error(CHECKLIST, "/steps/1/to_verify/ask/key", "reference"),
                ),
                case(
                    "reference: an unknown cemetery to ask",
                    VALID.edit(
                        CHECKLIST,
                        "ask:\n        kind: CEMETERY\n        key: cimetiere-fictif-test",
                        "ask:\n        kind: CEMETERY\n        key: cimetiere-inconnu",
                    ),
                    error(CHECKLIST, "/summary/attendance/to_verify/ask/key", "reference"),
                ),
                case(
                    "reference: a consulate that asks an unknown consulate",
                    VALID.edit(CONSULATE, "key: consulat-fictif-test", "key: consulat-inconnu"),
                    error(CONSULATE, "/documents/to_verify/ask/key", "reference"),
                ),
                case(
                    "commune: an unknown REFNIS code",
                    VALID.edit(CEMETERY, "commune: \"21001\"", "commune: \"99999\""),
                    error(CEMETERY, "/commune", "commune"),
                ),
                case(
                    "commune: a region that is not the commune's",
                    VALID.edit(CONSULATE, "region: BRUSSELS", "region: FLANDERS"),
                    error(CONSULATE, "/region", "commune"),
                ),
                case(
                    "commune: an unknown resident commune",
                    VALID.edit(CEMETERY, "communes: [\"21001\", \"21012\"]", "communes: [\"21001\", \"99999\"]"),
                    error(CEMETERY, "/conditions/residents/communes/1", "commune"),
                ),
                case(
                    "commune: two COMMUNE authorities for one commune",
                    VALID.with("directory/authorities/commune-fictif-bis.yaml", VALID.text(COMMUNE)),
                    error(COMMUNE, "/commune", "commune"),
                    error("directory/authorities/commune-fictif-bis.yaml", "/commune", "commune"),
                ),
            )

        private fun checklists(): List<Arguments> =
            listOf(
                case(
                    "step-id: a repeated step id",
                    VALID.edit(CHECKLIST, "id: fictif-declaration", "id: fictif-constat"),
                    error(CHECKLIST, "/steps/1/id", "step-id"),
                ),
                case(
                    "step-id: a retired step id in use",
                    VALID.edit(
                        CHECKLIST,
                        "retired_step_ids: [fictif-etape-retiree]",
                        "retired_step_ids: [fictif-etape-retiree, fictif-inhumation]",
                    ),
                    error(CHECKLIST, "/steps/2/id", "step-id"),
                ),
                case(
                    "step-id: a repeated reviewer id",
                    VALID.edit(
                        CHECKLIST,
                        "retired_step_ids:",
                        "  - id: association-fictif-2026-09\n    type: OTHER\n    name: Association Fictif\n" +
                            "    reviewed_at: 2026-09-15\nretired_step_ids:",
                    ),
                    error(CHECKLIST, "/reviewers/3/id", "step-id"),
                ),
                case(
                    "step-order: a step NOW after WITHIN_24H",
                    VALID.edit(CHECKLIST, "moment: WITHIN_72H", "moment: NOW"),
                    error(CHECKLIST, "/steps/2/moment", "step-order"),
                ),
                case(
                    "reviewed-by: an unknown reviewer",
                    VALID.edit(CHECKLIST, FIRST_STEP_REVIEWS, FIRST_STEP_REVIEWS.replace("]", ", relecture-inconnue]")),
                    error(CHECKLIST, "/steps/0/reviewed_by/2", "reviewed-by"),
                ),
                case(
                    "published-review: a step without a mosque review",
                    VALID.edit(CHECKLIST, FIRST_STEP_REVIEWS, FIRST_STEP_REVIEWS.replace(", mosquee-fictif-2026-10", "")),
                    error(CHECKLIST, "/steps/0/reviewed_by", "published-review"),
                ),
                case(
                    "published-review: a summary without a funeral home review",
                    VALID.edit(CHECKLIST, SUMMARY_REVIEWS, SUMMARY_REVIEWS.replace("pf-fictif-2026-10", "association-fictif-2026-09")),
                    error(CHECKLIST, "/summary/reviewed_by", "published-review"),
                ),
            )

        private fun values(): List<Arguments> =
            listOf(
                case(
                    "date: 30 February",
                    VALID.edit(CEMETERY, PLACES_VERIFIED, "verified_at: 2026-02-30"),
                    error(CEMETERY, "/places/verified_at", "date"),
                ),
                case(
                    "date: before 2000",
                    VALID.edit(CHECKLIST, "reviewed_at: 2026-09-15", "reviewed_at: 1999-12-31"),
                    error(CHECKLIST, "/reviewers/2/reviewed_at", "date"),
                ),
                case(
                    "hours: closing before opening",
                    VALID.edit(COMMUNE, "closes: \"12:00\"", "closes: \"08:00\""),
                    error(COMMUNE, "/contacts/phones/0/hours/0/closes", "hours"),
                ),
                case(
                    "hours: closing when opening",
                    VALID.edit(COMMUNE, "closes: \"12:00\"", "closes: \"08:30\""),
                    error(COMMUNE, "/contacts/phones/0/hours/0/closes", "hours"),
                ),
                case(
                    "hours: an unknown time zone",
                    VALID.edit(CONSULATE, "time_zone: Africa/Casablanca", "time_zone: Africa/Atlantis"),
                    error(CONSULATE, "/contacts/phones/2/time_zone", "hours"),
                ),
                case(
                    "cost-range: a minimum above the maximum",
                    VALID.edit(CHECKLIST, "min_eur: 0\n      max_eur: 100", "min_eur: 100\n      max_eur: 50"),
                    error(CHECKLIST, "/steps/0/cost/max_eur", "cost-range"),
                ),
            ) + texts()

        /** The rules on the texts themselves: fingerprints of translations and stray characters. */
        private fun texts(): List<Arguments> =
            listOf(
                case(
                    "translation-hash: the FR text changed under an a_relire translation",
                    VALID.edit(CHECKLIST, "fr: \"$TITLE_WITH_DRAFT\"", "fr: \"Fictif : faire constater le décès\""),
                    error(CHECKLIST, "/steps/0/title/nl/fr_hash", "translation-hash"),
                ),
                case(
                    "translation-hash: a relu translation of another FR text",
                    VALID.edit(
                        CHECKLIST,
                        "status: a_relire\n        $NL_DRAFT\n        fr_hash: \"fedc910fb0532be4\"",
                        "status: relu\n        $NL_DRAFT\n        fr_hash: \"abcdef0123456789\"\n" +
                            "        reviewed_by: Traducteur natif Fictif\n        reviewed_at: 2026-10-29",
                    ),
                    error(CHECKLIST, "/steps/0/title/nl/fr_hash", "translation-hash"),
                ),
                case(
                    "trimmed: a leading space",
                    VALID.edit(
                        CHECKLIST,
                        "fr: \"Fictif : déclarer le décès à la commune\"",
                        "fr: \" Fictif : déclarer le décès à la commune\"",
                    ),
                    error(CHECKLIST, "/steps/1/title/fr", "trimmed"),
                ),
                case(
                    "trimmed: a tab in a source label",
                    VALID.edit(CEMETERY, "label: Rapport annuel Fictif", "label: \"Rapport annuel\\tFictif\""),
                    error(CEMETERY, "/places/sources/0/label", "trimmed"),
                ),
                case(
                    "trimmed: a line break in an official name",
                    VALID.edit(INTERCOMMUNALE, "fr: Intercommunale Fictif d'inhumation", "fr: \"Intercommunale Fictif\\nd'inhumation\""),
                    error(INTERCOMMUNALE, "/name/fr", "trimmed"),
                ),
                case(
                    "trimmed: a NUL",
                    VALID.edit(CEMETERY, "label: Rapport annuel Fictif", "label: \"Rapport annuel Fictif\\0\""),
                    error(CEMETERY, "/places/sources/0/label", "trimmed"),
                ),
                case(
                    "trimmed: an unpaired surrogate",
                    VALID.edit(CEMETERY, "label: Rapport annuel Fictif", "label: \"Rapport annuel Fictif \\uD800\""),
                    error(CEMETERY, "/places/sources/0/label", "trimmed"),
                ),
            )

        private fun personalData(): List<Arguments> =
            listOf(
                case(
                    "personal-data: a phone number in a text",
                    VALID.edit(CHECKLIST, WHO_OF_FIRST_STEP, "fr: Fictif proche qui appelle le +32 2 515 69 09."),
                    error(CHECKLIST, "/steps/0/who/fr", "personal-data"),
                ),
                case(
                    "personal-data: an e-mail address in a source label",
                    VALID.edit(CEMETERY, "label: Page Fictif du gestionnaire", "label: Page Fictif, contact.fictif@example.org"),
                    error(CEMETERY, "/sources/0/label", "personal-data"),
                ),
                case(
                    "personal-data: a masked e-mail address in a reviewer name",
                    VALID.edit(CHECKLIST, "name: Association Fictif", "name: Association Fictif, fictif (at) example (dot) org"),
                    error(CHECKLIST, "/reviewers/2/name", "personal-data"),
                ),
                case(
                    "personal-data: a Belgian mobile number not confirmed public",
                    VALID.edit(CONSULATE, "confirmed_public: [\"+32400000003\"]", "confirmed_public: []"),
                    error(CONSULATE, "/contacts/phones/1/number", "personal-data"),
                ),
                case(
                    "personal-data: a firstname.lastname address not confirmed public",
                    VALID.edit(CONSULATE, "email: consulat@example.org", "email: prenom.fictif@example.org"),
                    error(CONSULATE, "/contacts/email", "personal-data"),
                ),
                case(
                    "personal-data: an entry of confirmed_public that matches nothing",
                    VALID.edit(CONSULATE, "confirmed_public: [\"+32400000003\"]", "confirmed_public: [\"+32400000003\", \"+32400000009\"]"),
                    error(CONSULATE, "/contacts/confirmed_public/1", "personal-data"),
                ),
            )
    }
}
