package be.mazipro.janaza.directory

import be.mazipro.janaza.ALWAYS_OPEN_PHONE
import be.mazipro.janaza.FIXTURE_VERIFIED_AT
import be.mazipro.janaza.PostgisIntegrationTest
import be.mazipro.janaza.content.frHash
import be.mazipro.janaza.insertOrganization
import org.hamcrest.Matchers.contains
import org.hamcrest.Matchers.containsInAnyOrder
import org.hamcrest.Matchers.not
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.time.LocalDate
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** GET /api/v1/organizations and /organizations/{id} (M2-13 spec, sections 1, 2, 5 and 9), rows inserted in SQL. */
@Transactional
class OrganizationApiTests
    @Autowired
    constructor(
        private val mockMvc: MockMvc,
        private val jdbc: JdbcTemplate,
        private val json: JsonMapper,
    ) : PostgisIntegrationTest() {
        @Test
        fun `M2-13 B2 lists the active organizations by name, never a withdrawn one`() {
            directory()

            assertEquals(
                listOf(
                    "Fictif Consulat Maroc",
                    "Fictif Consulat Turquie",
                    "Fictif Mosquée Centre",
                    "Fictif Mosquée Flandre",
                    "Fictif Pompes funèbres Flandre",
                ),
                names("/api/v1/organizations?lang=FR"),
            )
        }

        @Test
        fun `M2-13 B3 B4 A5 filters by type, region, commune, country and on call`() {
            directory()

            assertEquals(
                listOf("Fictif Consulat Maroc", "Fictif Consulat Turquie", "Fictif Mosquée Centre", "Fictif Mosquée Flandre"),
                names("/api/v1/organizations?lang=FR&type=MOSQUE&type=CONSULATE"),
            )
            // A funeral home of Flanders that serves Brussels is listed in Brussels; a mosque of Flanders is not.
            assertEquals(
                listOf("Fictif Consulat Maroc", "Fictif Consulat Turquie", "Fictif Mosquée Centre", "Fictif Pompes funèbres Flandre"),
                names("/api/v1/organizations?lang=FR&region=BRUSSELS"),
            )
            assertEquals(listOf("Fictif Mosquée Centre"), names("/api/v1/organizations?lang=FR&commune=21001"))
            assertEquals(emptyList(), names("/api/v1/organizations?lang=FR&commune=99999"))
            assertEquals(
                listOf("Fictif Consulat Maroc", "Fictif Pompes funèbres Flandre"),
                names("/api/v1/organizations?lang=FR&country=MA"),
            )
            assertEquals(
                listOf("Fictif Consulat Maroc", "Fictif Pompes funèbres Flandre"),
                names("/api/v1/organizations?lang=FR&onCall=true"),
            )
            assertEquals(
                listOf("Fictif Pompes funèbres Flandre"),
                names("/api/v1/organizations?lang=FR&onCall=true&region=FLANDERS&country=MA"),
            )
        }

        @Test
        fun `M2-13 B5 sorts by distance within the radius, and leaves out an entry beyond it`() {
            jdbc.insertOrganization("Fictif à 9,9 km", lat = ORIGIN_LAT + 0.0890, lon = ORIGIN_LON)
            jdbc.insertOrganization("Fictif à 10,1 km", lat = ORIGIN_LAT + 0.0909, lon = ORIGIN_LON)
            jdbc.insertOrganization("Fictif à 2 km", lat = ORIGIN_LAT, lon = ORIGIN_LON + 0.0284)
            jdbc.insertOrganization("Fictif au centre", lat = ORIGIN_LAT, lon = ORIGIN_LON)

            val page = page("/api/v1/organizations?lang=FR&lat=$ORIGIN_LAT&lon=$ORIGIN_LON&radiusKm=10")

            assertEquals(
                listOf("Fictif au centre", "Fictif à 2 km", "Fictif à 9,9 km"),
                page["data"].values().map { it["name"].asString() },
            )
            val distances = page["data"].values().map { it["distanceM"].asDouble() }
            assertEquals(distances.sorted(), distances)
            assertEquals(0.0, distances.first())
            assertTrue(distances.last() in 9_800.0..10_000.0, "${distances.last()}")
            assertEquals(4, page("/api/v1/organizations?lang=FR&lat=$ORIGIN_LAT&lon=$ORIGIN_LON&radiusKm=11")["data"].size())
            // Without a position, no distance.
            assertTrue(page("/api/v1/organizations?lang=FR")["data"].values().all { it["distanceM"].isNull })
        }

        @Test
        fun `M2-13 pages by name without gap nor duplicate, ties broken by id`() {
            val ids = listOf("A", "B", "B", "C", "D").map { jdbc.insertOrganization("Fictif Page $it") }

            val pages = allPages("/api/v1/organizations?lang=FR&limit=2")

            assertEquals(3, pages.size)
            assertEquals(listOf(2, 2, 1), pages.map { it["data"].size() })
            val listed = pages.flatMap { page -> page["data"].values().map { UUID.fromString(it["id"].asString()) } }
            assertEquals(ids.size, listed.toSet().size)
            assertEquals(listOf(ids[0]) + ids.subList(1, 3).sorted() + ids.subList(3, 5), listed)
            assertEquals(false, pages.last()["pagination"]["hasMore"].asBoolean())
            assertTrue(pages.last()["pagination"]["nextCursor"].isNull)
        }

        @Test
        fun `M2-13 pages by distance without gap nor duplicate, and refuses a cursor of another kind of search`() {
            listOf(0.0, 0.01, 0.01, 0.02, 0.03).forEachIndexed { index, offset ->
                jdbc.insertOrganization("Fictif Distance $index", lat = ORIGIN_LAT + offset, lon = ORIGIN_LON)
            }
            val search = "/api/v1/organizations?lang=FR&lat=$ORIGIN_LAT&lon=$ORIGIN_LON"

            val pages = allPages("$search&limit=2")

            assertEquals(3, pages.size)
            val names = pages.flatMap { page -> page["data"].values().map { it["name"].asString() } }
            assertEquals(5, names.toSet().size)
            assertEquals("Fictif Distance 0", names.first())
            assertEquals("Fictif Distance 4", names.last())
            val byDistance = pages.first()["pagination"]["nextCursor"].asString()
            assertInvalid("/api/v1/organizations?lang=FR&cursor=$byDistance", "cursor" to "does not match the current search")
            // The distances of another origin would skip or repeat entries.
            assertInvalid(
                "/api/v1/organizations?lang=FR&lat=$ORIGIN_LAT&lon=${ORIGIN_LON + 0.01}&cursor=$byDistance",
                "cursor" to "does not match the current search",
            )
            page("$search&radiusKm=20&cursor=$byDistance")
            val byName = page("/api/v1/organizations?lang=FR&limit=1")["pagination"]["nextCursor"].asString()
            assertInvalid("$search&cursor=$byName", "cursor" to "does not match the current search")
        }

        @Test
        fun `M2-13 N7 E2 serves each entry in camelCase, with its phones, its sources, and without the verifier`() {
            val mosque = jdbc.insertOrganization("Fictif Mosquée Centre", phones = """[{"number": "+3220000010", "label": "MAIN"}]""")

            mockMvc.get("/api/v1/organizations?lang=FR").andExpect {
                status { isOk() }
                jsonPath("$.data[0].id") { value(mosque.toString()) }
                jsonPath("$.data[0].key") { value(nullValue()) }
                jsonPath("$.data[0].type") { value("MOSQUE") }
                jsonPath("$.data[0].commune.nisCode") { value("21001") }
                jsonPath("$.data[0].commune.nameFr") { value("Anderlecht") }
                jsonPath("$.data[0].region") { value("BRUSSELS") }
                jsonPath("$.data[0].location.lat") { value(50.84) }
                jsonPath("$.data[0].location.lon") { value(4.35) }
                jsonPath("$.data[0].phones[0].number") { value("+3220000010") }
                jsonPath("$.data[0].phones[0].label") { value("MAIN") }
                jsonPath("$.data[0].phones[0].alwaysOpen") { value(false) }
                jsonPath("$.data[0].phones[0].hours") { value(nullValue()) }
                jsonPath("$.data[0].phones[0].timeZone") { value("Europe/Brussels") }
                jsonPath("$.data[0].sources.length()") { value(0) }
                jsonPath("$.data[0].jurisdiction") { value(nullValue()) }
                jsonPath("$.data[0].verifiedAt") { value("2026-10-28") }
                jsonPath("$.pagination.hasMore") { value(false) }
                content { string(not(org.hamcrest.Matchers.containsString("verifiedBy"))) }
                content { string(not(org.hamcrest.Matchers.containsString("time_zone"))) }
            }
        }

        @Test
        fun `M2-13 B4 S3 serves the texts of a consulate, a translation to review falling back to French`() {
            val consulate = directory().getValue("Fictif Consulat Maroc")

            mockMvc.get("/api/v1/organizations/$consulate?lang=NL").andExpect {
                status { isOk() }
                jsonPath("$.key") { value("fictif-consulat-maroc") }
                jsonPath("$.country") { value("MA") }
                jsonPath("$.onCall") { value(true) }
                jsonPath("$.phones[0].alwaysOpen") { value(true) }
                jsonPath("$.jurisdiction.text.text") { value("Fictif compétence du consulat") }
                jsonPath("$.jurisdiction.text.lang") { value("FR") }
                jsonPath("$.jurisdiction.verifiedAt") { value("2026-10-28") }
                jsonPath("$.jurisdiction.stale") { value(false) }
                jsonPath("$.documents.items[0].text.text") { value("Fictief paspoort") }
                jsonPath("$.documents.items[0].text.lang") { value("NL") }
                jsonPath("$.documents.toVerify.ask.kind") { value("CONSULATE") }
                jsonPath("$.documents.toVerify.ask.organizationId") { value(consulate.toString()) }
                jsonPath("$.note") { value(nullValue()) }
                jsonPath("$.sources[0].label") { value("Page Fictif") }
                jsonPath("$.distanceM") { value(nullValue()) }
            }
        }

        @ParameterizedTest(name = "verified {0} days ago: stale {1}")
        @CsvSource("180, false", "181, true")
        fun `M2-13 N10 an entry is stale more than 180 days after its verification`(
            days: Long,
            stale: Boolean,
        ) {
            val id = jdbc.insertOrganization("Fictif Fraîcheur", verifiedAt = TODAY.minusDays(days))

            mockMvc.get("/api/v1/organizations/$id?lang=FR").andExpect { jsonPath("$.stale") { value(stale) } }
            mockMvc.get("/api/v1/organizations?lang=FR").andExpect { jsonPath("$.data[0].stale") { value(stale) } }
        }

        @Test
        fun `M2-13 the detail answers 404 on an unknown or withdrawn organization, 400 on an id that is not a UUID`() {
            val withdrawn = jdbc.insertOrganization("Fictif Retirée", withdrawn = true)

            listOf(UUID.randomUUID(), withdrawn).forEach {
                mockMvc.get("/api/v1/organizations/$it?lang=FR").andExpect {
                    status { isNotFound() }
                    jsonPath("$.type") { value("/problems/not-found") }
                    jsonPath("$.detail") { value("No organization with this id") }
                }
            }
            assertInvalid("/api/v1/organizations/42?lang=FR", "id" to "invalid value")
            assertInvalid("/api/v1/organizations/$withdrawn", "lang" to "is required")
        }

        @ParameterizedTest(name = "{0}")
        @CsvSource(
            delimiter = '|',
            value = [
                "?type=MOSQUE | lang | is required",
                "?lang=EN | lang | must be one of FR, NL, AR, TR",
                "?lang=FR&type=MOSQUE&type=CHURCH | type | must be one of MOSQUE, FUNERAL_HOME, COMMUNE, INTERCOMMUNALE, CONSULATE",
                "?lang=FR&region=BXL | region | must be one of BRUSSELS, FLANDERS, WALLONIA",
                "?lang=FR&commune=2100 | commune | must be a 5-digit NIS code",
                "?lang=FR&country=ma | country | must be an ISO 3166-1 alpha-2 code in upper case",
                "?lang=FR&onCall=false | onCall | must be true when present",
                "?lang=FR&onCall=yes | onCall | must be true when present",
                "?lang=FR&onCall=1 | onCall | must be true when present",
                "?lang=FR&lat=50.8 | lon | lat and lon go together",
                "?lang=FR&lon=4.3 | lat | lat and lon go together",
                "?lang=FR&radiusKm=5 | radiusKm | requires lat and lon",
                "?lang=FR&lat=91&lon=4.3 | lat | must be between -90 and 90",
                "?lang=FR&lat=NaN&lon=4.3 | lat | must be between -90 and 90",
                "?lang=FR&lat=50.8&lon=181 | lon | must be between -180 and 180",
                "?lang=FR&lat=50.8&lon=4.3&radiusKm=0 | radiusKm | must be greater than 0 and at most 50",
                "?lang=FR&lat=50.8&lon=4.3&radiusKm=50.1 | radiusKm | must be greater than 0 and at most 50",
                "?lang=FR&lat=50.8&lon=4.3&radiusKm=NaN | radiusKm | must be greater than 0 and at most 50",
                "?lang=FR&lat=abc&lon=4.3 | lat | invalid value",
                "?lang=FR&limit=0 | limit | must be between 1 and 100",
                "?lang=FR&limit=101 | limit | must be between 1 and 100",
                "?lang=FR&cursor=not-a-cursor | cursor | unknown or corrupted cursor",
            ],
        )
        fun `M2-13 answers 400 on each invalid parameter`(
            query: String,
            parameter: String,
            message: String,
        ) {
            assertInvalid("/api/v1/organizations$query", parameter to message)
        }

        @Test
        fun `M2-13 reports independent invalid parameters together`() {
            assertInvalid(
                "/api/v1/organizations?type=CHURCH&commune=1&onCall=false&limit=500",
                "lang" to "is required",
                "type" to "must be one of MOSQUE, FUNERAL_HOME, COMMUNE, INTERCOMMUNALE, CONSULATE",
                "commune" to "must be a 5-digit NIS code",
                "onCall" to "must be true when present",
                "limit" to "must be between 1 and 100",
            )
        }

        @Test
        fun `M2-13 N4 revalidates the list and the detail with their ETag`() {
            val id = jdbc.insertOrganization("Fictif Cache")

            listOf("/api/v1/organizations?lang=FR", "/api/v1/organizations/$id?lang=FR").forEach { path ->
                val etag =
                    mockMvc
                        .get(path)
                        .andExpect {
                            status { isOk() }
                            header { string(HttpHeaders.CACHE_CONTROL, "no-cache") }
                            header { exists(HttpHeaders.ETAG) }
                        }.andReturn()
                        .response
                        .getHeader(HttpHeaders.ETAG)
                mockMvc.get(path) { header(HttpHeaders.IF_NONE_MATCH, checkNotNull(etag)) }.andExpect {
                    status { isNotModified() }
                    content { string("") }
                }
            }
        }

        /** A small directory: two consulates, two mosques, a funeral home and a withdrawn entry. Ids by name. */
        private fun directory(): Map<String, UUID> {
            val reviewing = """{"status": "a_relire", "text": "Fictieve bevoegdheid", "fr_hash": "${frHash(
                "Fictif compétence du consulat",
            )}"}"""
            val reviewed =
                """{"status": "relu", "text": "Fictief paspoort", "fr_hash": "${frHash("Fictif passeport")}", """ +
                    """"reviewed_by": "traducteur natif NL Fictif", "reviewed_at": "2026-10-28"}"""
            val untranslated = """{"status": "a_traduire"}"""
            val details =
                """
                {"jurisdiction": {"text": {"fr": "Fictif compétence du consulat", "nl": $reviewing,
                                           "ar": $untranslated, "tr": $untranslated},
                                  "sources": [{"label": "Fiche Fictif"}], "verified_at": "2026-10-28"},
                 "documents": {"items": [{"role": "BRING", "text": {"fr": "Fictif passeport", "nl": $reviewed,
                                                                    "ar": $untranslated, "tr": $untranslated}}],
                               "sources": [{"label": "Fiche Fictif"}], "verified_at": "2026-10-28",
                               "to_verify": {"ask": {"kind": "CONSULATE", "key": "fictif-consulat-maroc"}}}}
                """
            return mapOf(
                "Fictif Mosquée Centre" to jdbc.insertOrganization("Fictif Mosquée Centre"),
                "Fictif Mosquée Flandre" to jdbc.insertOrganization("Fictif Mosquée Flandre", region = "FLANDERS", commune = null),
                "Fictif Pompes funèbres Flandre" to
                    jdbc.insertOrganization(
                        "Fictif Pompes funèbres Flandre",
                        type = "FUNERAL_HOME",
                        region = "FLANDERS",
                        commune = null,
                        phones = ALWAYS_OPEN_PHONE,
                        onCall = true,
                        services = listOf("TRANSPORT", "REPATRIATION"),
                        repatriationCountries = listOf("MA"),
                        serviceRegions = listOf("FLANDERS", "BRUSSELS"),
                    ),
                "Fictif Consulat Maroc" to
                    jdbc.insertOrganization(
                        "Fictif Consulat Maroc",
                        type = "CONSULATE",
                        commune = "21004",
                        country = "MA",
                        phones = ALWAYS_OPEN_PHONE,
                        onCall = true,
                        details = details,
                    ),
                "Fictif Consulat Turquie" to
                    jdbc.insertOrganization("Fictif Consulat Turquie", type = "CONSULATE", commune = "21004", country = "TR"),
                "Fictif Retirée" to jdbc.insertOrganization("Fictif Retirée", withdrawn = true),
            )
        }

        private fun page(path: String): JsonNode =
            json.readTree(
                mockMvc
                    .get(path)
                    .andExpect { status { isOk() } }
                    .andReturn()
                    .response
                    .getContentAsString(Charsets.UTF_8),
            )

        private fun names(path: String): List<String> = page(path)["data"].values().map { it["name"].asString() }

        /** Every page of [path], following the cursors. */
        private fun allPages(path: String): List<JsonNode> =
            generateSequence(page(path)) { previous ->
                previous["pagination"]["nextCursor"].takeUnless { it.isNull }?.let { page("$path&cursor=${it.asString()}") }
            }.toList()

        private fun assertInvalid(
            path: String,
            vararg errors: Pair<String, String>,
        ) {
            mockMvc.get(path).andExpect {
                status { isBadRequest() }
                content { contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON) }
                jsonPath("$.type") { value("/problems/invalid-parameter") }
                jsonPath("$.errors[*].parameter") { value(containsInAnyOrder(*errors.map { it.first }.toTypedArray())) }
                jsonPath("$.errors[*].message") { value(containsInAnyOrder(*errors.map { it.second }.toTypedArray())) }
            }
        }

        private companion object {
            const val ORIGIN_LAT = 50.80
            const val ORIGIN_LON = 4.35
            val TODAY: LocalDate = LocalDate.of(2026, 11, 2)

            init {
                check(FIXTURE_VERIFIED_AT < TODAY)
            }
        }
    }
