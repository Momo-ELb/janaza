package be.mazipro.janaza.directory

import be.mazipro.janaza.PostgisIntegrationTest
import be.mazipro.janaza.insertCemetery
import be.mazipro.janaza.insertOrganization
import org.hamcrest.Matchers.contains
import org.hamcrest.Matchers.containsInAnyOrder
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.BeforeEach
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

/** GET /api/v1/cemeteries and /cemeteries/{key} (M2-13 spec, sections 1, 3, 5 and 9), rows inserted in SQL. */
@Transactional
class CemeteryApiTests
    @Autowired
    constructor(
        private val mockMvc: MockMvc,
        private val jdbc: JdbcTemplate,
        private val json: JsonMapper,
    ) : PostgisIntegrationTest() {
        private lateinit var manager: UUID

        @BeforeEach
        fun givenManager() {
            manager = jdbc.insertOrganization("Fictif Intercommunale", type = "INTERCOMMUNALE", commune = "21004", contentKey = MANAGER)
        }

        @Test
        fun `M2-13 B1 lists the existing cemeteries by default, a planned plot only on request`() {
            jdbc.insertCemetery("fictif-existant", "Fictif Existant", MANAGER)
            jdbc.insertCemetery("fictif-prevu", "Fictif Prévu", MANAGER, status = "PLANNED", lat = null, lon = null)
            jdbc.insertCemetery("fictif-retire", "Fictif Retiré", MANAGER, withdrawn = true)

            assertEquals(listOf("fictif-existant"), keys("/api/v1/cemeteries?lang=FR"))
            assertEquals(listOf("fictif-prevu"), keys("/api/v1/cemeteries?lang=FR&status=PLANNED"))
            assertEquals(listOf("fictif-existant", "fictif-prevu"), keys("/api/v1/cemeteries?lang=FR&status=EXISTING&status=PLANNED"))
        }

        @Test
        fun `M2-13 residentOf leaves out only the cemeteries known to take the residents of other communes`() {
            jdbc.insertCemetery(
                "fictif-anderlecht",
                "Fictif A Anderlecht",
                MANAGER,
                residents = "RESIDENTS_ONLY",
                residentCommunes = listOf("21001"),
            )
            jdbc.insertCemetery("fictif-inconnu", "Fictif B Inconnu", MANAGER, residents = "UNKNOWN")
            jdbc.insertCemetery("fictif-ouvert", "Fictif C Ouvert", MANAGER, residents = "OPEN")

            assertEquals(listOf("fictif-inconnu", "fictif-ouvert"), keys("/api/v1/cemeteries?lang=FR&residentOf=21012"))
            assertEquals(
                listOf("fictif-anderlecht", "fictif-inconnu", "fictif-ouvert"),
                keys("/api/v1/cemeteries?lang=FR&residentOf=21001"),
            )
        }

        @Test
        fun `M2-13 shroudAllowed leaves out only the cemeteries known to refuse a shroud`() {
            jdbc.insertCemetery("fictif-autorise", "Fictif A Autorisé", MANAGER, shroud = "ALLOWED")
            jdbc.insertCemetery("fictif-refuse", "Fictif B Refusé", MANAGER, shroud = "NOT_ALLOWED")
            jdbc.insertCemetery("fictif-inconnu", "Fictif C Inconnu", MANAGER, shroud = "UNKNOWN")

            assertEquals(listOf("fictif-autorise", "fictif-inconnu"), keys("/api/v1/cemeteries?lang=FR&shroudAllowed=true"))
            assertEquals(3, keys("/api/v1/cemeteries?lang=FR").size)
        }

        @Test
        fun `M2-13 B5 filters by plot type, commune and region, and by radius where a planned plot without position never is`() {
            jdbc.insertCemetery(
                "fictif-musulman",
                "Fictif A Musulman",
                MANAGER,
                plotType = "MUSLIM",
                commune = "21012",
                lat = 50.85,
                lon = 4.32,
            )
            jdbc.insertCemetery("fictif-multi", "Fictif B Multi", MANAGER, lat = 50.80, lon = 4.30)
            jdbc.insertCemetery("fictif-prevu", "Fictif C Prévu", MANAGER, status = "PLANNED", lat = null, lon = null)

            assertEquals(listOf("fictif-musulman"), keys("/api/v1/cemeteries?lang=FR&plotType=MUSLIM"))
            assertEquals(listOf("fictif-musulman", "fictif-multi"), keys("/api/v1/cemeteries?lang=FR&plotType=MUSLIM&plotType=MULTIFAITH"))
            assertEquals(listOf("fictif-musulman"), keys("/api/v1/cemeteries?lang=FR&commune=21012"))
            assertEquals(listOf("fictif-musulman", "fictif-multi"), keys("/api/v1/cemeteries?lang=FR&region=BRUSSELS"))
            assertEquals(emptyList(), keys("/api/v1/cemeteries?lang=FR&region=FLANDERS"))
            val around = page("/api/v1/cemeteries?lang=FR&status=PLANNED&status=EXISTING&lat=50.80&lon=4.30&radiusKm=50")
            assertEquals(listOf("fictif-multi", "fictif-musulman"), around["data"].values().map { it["key"].asString() })
            assertEquals(0.0, around["data"][0]["distanceM"].asDouble())
            assertTrue(around["data"][1]["distanceM"].asDouble() > 5_000)
            assertEquals(emptyList(), keys("/api/v1/cemeteries?lang=FR&lat=50.80&lon=4.30&radiusKm=0.5&plotType=MUSLIM"))
        }

        @Test
        fun `B1 B5 a cemetery that a Brussels commune manages in Flanders is FLANDERS, served without a region filter`() {
            jdbc.insertOrganization("Fictif Commune de Forest", type = "COMMUNE", commune = "21007", contentKey = "commune-fictif-forest")
            jdbc.insertCemetery("fictif-beersel", "Fictif A Beersel", "commune-fictif-forest", commune = "23003", lat = 50.76, lon = 4.30)
            jdbc.insertCemetery("fictif-bruxelles", "Fictif B Bruxelles", MANAGER)

            assertEquals(listOf("fictif-beersel"), keys("/api/v1/cemeteries?lang=FR&region=FLANDERS"))
            assertEquals(listOf("fictif-bruxelles"), keys("/api/v1/cemeteries?lang=FR&region=BRUSSELS"))
            assertEquals(listOf("fictif-beersel", "fictif-bruxelles"), keys("/api/v1/cemeteries?lang=FR"))
            mockMvc.get("/api/v1/cemeteries/fictif-beersel?lang=FR").andExpect {
                status { isOk() }
                jsonPath("$.commune.nisCode") { value("23003") }
                jsonPath("$.commune.nameFr") { value("Beersel") }
                jsonPath("$.region") { value("FLANDERS") }
                jsonPath("$.manager.key") { value("commune-fictif-forest") }
                jsonPath("$.manager.type") { value("COMMUNE") }
                jsonPath("$.manager.commune.nisCode") { value("21007") }
                jsonPath("$.manager.commune.nameFr") { value("Forest") }
                jsonPath("$.manager.commune.nameNl") { value("Vorst") }
                jsonPath("$.manager.region") { value("BRUSSELS") }
            }
        }

        @Test
        fun `B1 the manager's commune is null when the manager has none`() {
            jdbc.insertOrganization(
                "Fictif Intercommunale sans siège",
                type = "INTERCOMMUNALE",
                commune = null,
                contentKey = "fictif-sans-siege",
            )
            jdbc.insertCemetery("fictif-sans-siege", "Fictif Sans siège", "fictif-sans-siege")

            mockMvc.get("/api/v1/cemeteries/fictif-sans-siege?lang=FR").andExpect {
                status { isOk() }
                jsonPath("$.manager.commune") { value(nullValue()) }
                jsonPath("$.manager.region") { value("BRUSSELS") }
            }
        }

        @Test
        fun `M2-13 pages by name and by distance without gap nor duplicate`() {
            listOf("a", "b", "c", "d", "e").forEachIndexed { index, suffix ->
                jdbc.insertCemetery(
                    "fictif-page-$suffix",
                    "Fictif Page ${if (index == 2) "b" else suffix}",
                    MANAGER,
                    lat =
                        50.80 + index * 0.01,
                )
            }

            listOf("/api/v1/cemeteries?lang=FR&limit=2", "/api/v1/cemeteries?lang=FR&limit=2&lat=50.80&lon=4.284").forEach { search ->
                val pages = allPages(search)
                assertEquals(3, pages.size, search)
                val listed = pages.flatMap { page -> page["data"].values().map { it["key"].asString() } }
                assertEquals(listOf("fictif-page-a", "fictif-page-b", "fictif-page-c", "fictif-page-d", "fictif-page-e"), listed, search)
            }
        }

        @Test
        fun `M2-13 B1 N10 serves the manager, the named communes of residence and the conditions as published`() {
            jdbc.insertCemetery(
                "fictif-complet",
                "Fictif Complet",
                MANAGER,
                residents = "RESIDENTS_ONLY",
                residentCommunes = listOf("21001", "21012"),
                places = 120,
                placesVerifiedAt = LocalDate.of(2026, 5, 5),
            )

            mockMvc.get("/api/v1/cemeteries/fictif-complet?lang=AR").andExpect {
                status { isOk() }
                jsonPath("$.key") { value("fictif-complet") }
                jsonPath("$.status") { value("EXISTING") }
                jsonPath("$.plotType") { value("MULTIFAITH") }
                jsonPath("$.commune.nisCode") { value("21001") }
                jsonPath("$.commune.nameNl") { value("Anderlecht") }
                jsonPath("$.region") { value("BRUSSELS") }
                jsonPath("$.manager.id") { value(manager.toString()) }
                jsonPath("$.manager.key") { value(MANAGER) }
                jsonPath("$.manager.type") { value("INTERCOMMUNALE") }
                jsonPath("$.manager.name") { value("Fictif Intercommunale") }
                jsonPath("$.manager.commune.nisCode") { value("21004") }
                jsonPath("$.manager.commune.nameNl") { value("Brussel") }
                jsonPath("$.manager.region") { value("BRUSSELS") }
                jsonPath("$.location.lat") { value(50.818) }
                jsonPath("$.distanceM") { value(nullValue()) }
                jsonPath("$.conditions.residents.rule") { value("RESIDENTS_ONLY") }
                jsonPath("$.conditions.residents.communes[*].nameFr") { value(contains("Anderlecht", "Molenbeek-Saint-Jean")) }
                jsonPath("$.conditions.residents.communes[1].nameNl") { value("Sint-Jans-Molenbeek") }
                jsonPath("$.conditions.concession.rule") { value("REQUIRED") }
                jsonPath("$.conditions.concession.bodies") { value(3) }
                jsonPath("$.conditions.concession.durationsYears") { value(contains(30, 50)) }
                jsonPath("$.conditions.shroud") { value("UNKNOWN") }
                jsonPath("$.conditions.orientation") { value("UNKNOWN") }
                // The places have their own freshness: verified 181 days ago.
                jsonPath("$.places.available") { value(120) }
                jsonPath("$.places.sources[0].label") { value("Page Fictif") }
                jsonPath("$.places.verifiedAt") { value("2026-05-05") }
                jsonPath("$.places.stale") { value(true) }
                jsonPath("$.phones[0].label") { value("CEMETERY") }
                jsonPath("$.phones[0].timeZone") { value("Europe/Brussels") }
                jsonPath("$.note") { value(nullValue()) }
                jsonPath("$.verifiedAt") { value("2026-10-28") }
                jsonPath("$.stale") { value(false) }
            }
            jdbc.insertCemetery("fictif-sans-places", "Fictif Sans places", MANAGER)
            mockMvc.get("/api/v1/cemeteries/fictif-sans-places?lang=FR").andExpect { jsonPath("$.places") { value(nullValue()) } }
        }

        @Test
        fun `M2-13 S3 serves the note of a cemetery in its language, else in French`() {
            jdbc.insertCemetery("fictif-note", "Fictif Note", MANAGER)
            jdbc.update(
                """UPDATE cemetery SET note = CAST(? AS jsonb) WHERE key = 'fictif-note'""",
                """{"fr": "Fictif note", "nl": {"status": "a_traduire"}, "ar": {"status": "a_traduire"}, "tr": {"status": "a_traduire"}}""",
            )

            mockMvc.get("/api/v1/cemeteries?lang=TR").andExpect {
                jsonPath("$.data[0].note.text") { value("Fictif note") }
                jsonPath("$.data[0].note.lang") { value("FR") }
            }
        }

        @Test
        fun `M2-13 the detail answers a planned plot, 404 on an unknown or withdrawn cemetery, 400 on a malformed key`() {
            jdbc.insertCemetery("fictif-prevu", "Fictif Prévu", MANAGER, status = "PLANNED", lat = null, lon = null)
            jdbc.insertCemetery("fictif-retire", "Fictif Retiré", MANAGER, withdrawn = true)

            mockMvc.get("/api/v1/cemeteries/fictif-prevu?lang=FR").andExpect {
                status { isOk() }
                jsonPath("$.status") { value("PLANNED") }
                jsonPath("$.location") { value(nullValue()) }
            }
            listOf("fictif-inconnu", "fictif-retire").forEach {
                mockMvc.get("/api/v1/cemeteries/$it?lang=FR").andExpect {
                    status { isNotFound() }
                    jsonPath("$.detail") { value("No cemetery with this key") }
                }
            }
            listOf("Bad_Key", "a".repeat(61)).forEach { assertInvalid("/api/v1/cemeteries/$it?lang=FR", "key" to "invalid value") }
        }

        @ParameterizedTest(name = "{0}")
        @CsvSource(
            delimiter = '|',
            value = [
                "? | lang | is required",
                "?lang=FR&status=OPEN | status | must be one of EXISTING, PLANNED",
                "?lang=FR&plotType=CHRISTIAN | plotType | must be one of MUSLIM, MULTIFAITH",
                "?lang=FR&region=EU | region | must be one of BRUSSELS, FLANDERS, WALLONIA",
                "?lang=FR&commune=abcde | commune | must be a 5-digit NIS code",
                "?lang=FR&residentOf=210012 | residentOf | must be a 5-digit NIS code",
                "?lang=FR&shroudAllowed=false | shroudAllowed | must be true when present",
                "?lang=FR&shroudAllowed=on | shroudAllowed | must be true when present",
                "?lang=FR&cursor=bnxNfHg | cursor | unknown or corrupted cursor",
            ],
        )
        fun `M2-13 answers 400 on each invalid parameter`(
            query: String,
            parameter: String,
            message: String,
        ) {
            assertInvalid("/api/v1/cemeteries$query", parameter to message)
        }

        @Test
        fun `M2-13 N4 revalidates the list and the detail with their ETag`() {
            jdbc.insertCemetery("fictif-cache", "Fictif Cache", MANAGER)

            listOf("/api/v1/cemeteries?lang=FR", "/api/v1/cemeteries/fictif-cache?lang=FR").forEach { path ->
                val etag =
                    mockMvc
                        .get(path)
                        .andExpect { header { string(HttpHeaders.CACHE_CONTROL, "no-cache") } }
                        .andReturn()
                        .response
                        .getHeader(HttpHeaders.ETAG)
                mockMvc.get(path) { header(HttpHeaders.IF_NONE_MATCH, checkNotNull(etag)) }.andExpect { status { isNotModified() } }
            }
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

        private fun keys(path: String): List<String> = page(path)["data"].values().map { it["key"].asString() }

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
                jsonPath("$.errors[*].parameter") { value(containsInAnyOrder(*errors.map { it.first }.toTypedArray())) }
                jsonPath("$.errors[*].message") { value(containsInAnyOrder(*errors.map { it.second }.toTypedArray())) }
            }
        }

        private companion object {
            const val MANAGER = "intercommunale-fictif-test"
        }
    }
