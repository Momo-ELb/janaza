package be.mazipro.janaza.content

import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.Arguments.arguments
import org.junit.jupiter.params.provider.EnumSource
import org.junit.jupiter.params.provider.MethodSource
import tools.jackson.databind.JsonNode
import tools.jackson.databind.node.ArrayNode
import tools.jackson.databind.node.JsonNodeFactory
import tools.jackson.databind.node.ObjectNode
import kotlin.io.path.readBytes
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * The schemas v1 of content/schema/ (M2-11 spec, section 8.1): the four examples are valid, and the 31 mutations that
 * the architect checked with ajv 8.20 on 2026-10-29 give the same result here, with the 3 of the reviewers' consent
 * (`name_public`, ADR 0006 amendment of the same day).
 */
class ContentSchemaTests {
    private val schemas = ContentSchemas(REPOSITORY_SCHEMAS)

    @ParameterizedTest
    @EnumSource(ContentKind::class)
    fun `A2 N10 the example of each schema is valid`(kind: ContentKind) {
        assertEquals(emptyList(), schemas.validate(kind, example(kind)))
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("mutations")
    fun `A2 N10 N11 a mutation of an example gives the result checked with ajv`(
        case: String,
        kind: ContentKind,
        mutation: (ObjectNode) -> Unit,
        refusedAt: String?,
    ) {
        val problems = schemas.validate(kind, example(kind).also(mutation))

        if (refusedAt == null) {
            assertEquals(emptyList(), problems, case)
        } else {
            assertTrue(problems.any { it.pointer == refusedAt }, "$case: $problems")
        }
    }

    @Test
    fun `schema says each problem plainly, without the value found`() {
        val consulate = example(ContentKind.CONSULATE)
        consulate.objectAt("contacts", "phones", 0).put("number", "02 548 93 40")
        consulate.put("country", "mar")
        consulate.put("unexpected", "Fictif")
        consulate.put("Fictif Valeur", 1)
        consulate.remove("address")

        assertEquals(
            listOf(
                SchemaProblem("/<key>", "is not allowed here"),
                SchemaProblem("/address", "is required"),
                SchemaProblem("/contacts/phones/0/number", "must match ^\\+[1-9][0-9]{6,14}\$"),
                SchemaProblem("/country", "must match ^[A-Z]{2}\$"),
                SchemaProblem("/unexpected", "is not allowed here"),
            ),
            schemas.validate(ContentKind.CONSULATE, consulate),
        )
    }

    @Test
    fun `B2 schema says that a forbidden property is not allowed, and that two exclusive ones are not both`() {
        val checklist = example(ContentKind.CHECKLIST)
        checklist.put("destination", "UNDECIDED")
        checklist.objectAt("steps", 1, "cost").put("min_eur", 10).put("max_eur", 20)
        checklist.objectAt("steps", 0, "title", "nl").put("reviewed_at", "2026-10-28")
        checklist.objectAt("steps", 0, "calls", 0).put("kind", "FUNERAL_HOME").put("key", "pompes-funebres-fictif")
        val consulate = example(ContentKind.CONSULATE)
        consulate.objectAt("contacts", "phones", 0).put("always_open", true)

        assertEquals(
            listOf(
                SchemaProblem("/steps/0/calls/0/key", "is not allowed here"),
                SchemaProblem("/steps/0/title/nl/reviewed_at", "is not allowed here"),
                SchemaProblem("/steps/1/cost/max_eur", "is not allowed here"),
                SchemaProblem("/steps/1/cost/min_eur", "is not allowed here"),
                SchemaProblem("/summary", "is not allowed here"),
            ),
            schemas.validate(ContentKind.CHECKLIST, checklist),
        )
        assertEquals(
            listOf(SchemaProblem("/contacts/phones/0", "must not have always_open and hours together")),
            schemas.validate(ContentKind.CONSULATE, consulate),
        )
    }

    @Test
    fun `C a fingerprint read as a number is refused with the advice to write it between quotes`() {
        val checklist = example(ContentKind.CHECKLIST)
        checklist.objectAt("steps", 0, "title", "nl").put("fr_hash", 1234567890123456L)

        assertEquals(
            listOf(SchemaProblem("/steps/0/title/nl/fr_hash", "must be string: write it between quotes")),
            schemas.validate(ContentKind.CHECKLIST, checklist),
        )
    }

    @Test
    fun `schema names the reviewer type a PUBLISHED checklist misses`() {
        val checklist = example(ContentKind.CHECKLIST)
        (checklist["reviewers"] as ArrayNode).remove(1)

        assertEquals(
            listOf(SchemaProblem("/reviewers", "must contain an item whose type is MOSQUE")),
            schemas.validate(ContentKind.CHECKLIST, checklist),
        )
    }

    @Test
    fun `schema refuses a schema with a keyword that 2020-12 does not know`() {
        val common = REPOSITORY_SCHEMAS.single { it.path.endsWith("common.schema.json") }
        val typo =
            ContentFile(
                common.path,
                common.bytes
                    .decodeToString()
                    .replaceFirst("\"required\"", "\"requried\"")
                    .toByteArray(),
            )

        assertFailsWith<Exception> { ContentSchemas(REPOSITORY_SCHEMAS - common + typo) }
    }

    @Test
    fun `schema refuses to start without the schema of a kind`() {
        assertFailsWith<IllegalArgumentException> {
            ContentSchemas(
                REPOSITORY_SCHEMAS.filterNot { it.path.endsWith("cemetery.schema.json") },
            )
        }
    }

    companion object {
        private val nodes = JsonNodeFactory.instance

        private val EXAMPLE_FILES =
            mapOf(
                ContentKind.CHECKLIST to "checklist.yaml",
                ContentKind.CEMETERY to "cemetery.yaml",
                ContentKind.CONSULATE to "consulate.yaml",
                ContentKind.AUTHORITY to "authority.yaml",
            )

        fun example(kind: ContentKind): ObjectNode {
            val bytes = REPOSITORY_CONTENT.resolve("schema/examples/${EXAMPLE_FILES.getValue(kind)}").readBytes()
            return (readYaml(bytes) as YamlResult.Read).tree as ObjectNode
        }

        private fun JsonNode.objectAt(vararg path: Any): ObjectNode =
            path.fold(this) { node, key -> if (key is Int) node[key] else node[key as String] } as ObjectNode

        private fun translation(vararg fields: Pair<String, String>): ObjectNode =
            nodes.objectNode().also { node -> fields.forEach { (name, value) -> node.put(name, value) } }

        private fun case(
            name: String,
            kind: ContentKind,
            refusedAt: String?,
            mutation: (ObjectNode) -> Unit,
        ): Arguments = arguments(name, kind, mutation, refusedAt)

        @JvmStatic
        fun mutations(): List<Arguments> =
            listOf(
                case("checklist: the MOSQUE reviewer removed from a PUBLISHED checklist", ContentKind.CHECKLIST, "/reviewers") {
                    (it["reviewers"] as ArrayNode).remove(1)
                },
                case("checklist: DRAFT without reviewers", ContentKind.CHECKLIST, null) {
                    it.put("status", "DRAFT").set("reviewers", nodes.arrayNode())
                },
                case("checklist: UNDECIDED with a summary", ContentKind.CHECKLIST, "/summary") { it.put("destination", "UNDECIDED") },
                case("checklist: BURIAL_BE without a summary", ContentKind.CHECKLIST, "/summary") { it.remove("summary") },
                case("checklist: UNDECIDED without a summary", ContentKind.CHECKLIST, null) {
                    it.put("destination", "UNDECIDED").remove("summary")
                },
                case("checklist: an ar translation a_traduire with a text", ContentKind.CHECKLIST, "/steps/0/title/ar") {
                    it.objectAt("steps", 0, "title").set("ar", translation("status" to "a_traduire", "text" to "Fictif"))
                },
                case("checklist: relu without reviewer", ContentKind.CHECKLIST, "/steps/0/title/nl/reviewed_by") {
                    it.objectAt("steps", 0, "title", "nl").put("status", "relu")
                },
                // Since the rewrite for the strict mode of ajv (sprint 3, part B), a forbidden property is refused at its
                // own location, no longer at its parent's: still refused, as ajv refuses it.
                case("checklist: a_relire with a reviewer", ContentKind.CHECKLIST, "/steps/0/title/nl/reviewed_by") {
                    it.objectAt("steps", 0, "title", "nl").put("reviewed_by", "Traducteur Fictif")
                },
                case(
                    "checklist: a text without tr",
                    ContentKind.CHECKLIST,
                    "/steps/0/title/tr",
                ) { it.objectAt("steps", 0, "title").remove("tr") },
                case("checklist: a RANGE cost without max_eur", ContentKind.CHECKLIST, "/steps/0/cost/max_eur") {
                    it.objectAt("steps", 0, "cost").remove("max_eur")
                },
                case("checklist: a FREE cost with min_eur", ContentKind.CHECKLIST, "/steps/1/cost/min_eur") {
                    it.objectAt("steps", 1, "cost").put("min_eur", 10)
                },
                case("checklist: a MOSQUE call with a key", ContentKind.CHECKLIST, "/steps/0/calls/0/key") {
                    it.objectAt("steps", 0, "calls", 0).put("kind", "MOSQUE").put("key", "mosquee-fictif")
                },
                case(
                    "checklist: an unknown moment",
                    ContentKind.CHECKLIST,
                    "/steps/0/moment",
                ) { it.objectAt("steps", 0).put("moment", "LATER") },
                case("checklist: an http source", ContentKind.CHECKLIST, "/steps/0/sources/0/url") {
                    it.objectAt("steps", 0, "sources", 0).put("url", "http://www.example.org/texte-legal")
                },
                case("checklist: the step id Constat_Medical", ContentKind.CHECKLIST, "/steps/0/id") {
                    it.objectAt("steps", 0).put("id", "Constat_Medical")
                },
                case("checklist: a title of 121 characters", ContentKind.CHECKLIST, "/steps/0/title/fr") {
                    it.objectAt("steps", 0, "title").put("fr", "Fictif " + "x".repeat(114))
                },
                case(
                    "checklist: an unknown property",
                    ContentKind.CHECKLIST,
                    "/steps/0/photo",
                ) { it.objectAt("steps", 0).put("photo", "Fictif") },
                case("checklist: the date 28/10/2026", ContentKind.CHECKLIST, "/steps/0/verified_at") {
                    it.objectAt("steps", 0).put("verified_at", "28/10/2026")
                },
            ) + reviewerMutations() + directoryMutations()

        /** The consent of a reviewer to be named (ADR 0006, amendment of 2026-10-29): a boolean, false when absent. */
        private fun reviewerMutations(): List<Arguments> =
            listOf(
                case("checklist: name_public written as text", ContentKind.CHECKLIST, "/reviewers/0/name_public") {
                    it.objectAt("reviewers", 0).put("name_public", "oui")
                },
                case("checklist: name_public false on the mosque", ContentKind.CHECKLIST, null) {
                    it.objectAt("reviewers", 1).put("name_public", false)
                },
                case("checklist: name_public null", ContentKind.CHECKLIST, "/reviewers/0/name_public") {
                    it.objectAt("reviewers", 0).putNull("name_public")
                },
            )

        /** The mutations of the directory examples: cemetery, consulate, authority. */
        private fun directoryMutations(): List<Arguments> =
            listOf(
                case("cemetery: EXISTING without location", ContentKind.CEMETERY, "/location") { it.remove("location") },
                case("cemetery: PLANNED without location nor address", ContentKind.CEMETERY, null) {
                    it.put("status", "PLANNED").remove(listOf("location", "address"))
                },
                case("cemetery: RESIDENTS_ONLY without communes", ContentKind.CEMETERY, "/conditions/residents/communes") {
                    it.objectAt("conditions", "residents").put("rule", "RESIDENTS_ONLY").remove("communes")
                },
                case("cemetery: shroud false, as YAML 1.1 reads NO", ContentKind.CEMETERY, "/conditions/shroud") {
                    it.objectAt("conditions").put("shroud", false)
                },
                case("cemetery: latitude and longitude swapped", ContentKind.CEMETERY, "/location/lat") {
                    it.objectAt("location").put("lat", 4.284).put("lon", 50.818)
                },
                case("cemetery: places without sources", ContentKind.CEMETERY, "/places/sources") {
                    it.set("places", nodes.objectNode().put("count", 120).put("verified_at", "2026-10-28"))
                },
                case("cemetery: an hour read as an integer", ContentKind.CEMETERY, "/contacts/phones/0/hours/0/opens") {
                    it.objectAt("contacts", "phones", 0, "hours", 0).put("opens", 540)
                },
                case("consulate: always_open and hours together", ContentKind.CONSULATE, "/contacts/phones/0") {
                    it.objectAt("contacts", "phones", 0).put("always_open", true)
                },
                case("consulate: the country mar", ContentKind.CONSULATE, "/country") { it.put("country", "mar") },
                case("consulate: the number 02 548 93 40", ContentKind.CONSULATE, "/contacts/phones/0/number") {
                    it.objectAt("contacts", "phones", 0).put("number", "02 548 93 40")
                },
                case("authority: COMMUNE without commune", ContentKind.AUTHORITY, "/commune") { it.remove("commune") },
                case("authority: INTERCOMMUNALE without commune", ContentKind.AUTHORITY, null) {
                    it.put("type", "INTERCOMMUNALE").remove("commune")
                },
                case("authority: empty contacts", ContentKind.AUTHORITY, null) { it.set("contacts", nodes.objectNode()) },
            )
    }
}
