package be.mazipro.janaza.announcement.feed

import be.mazipro.janaza.MutableClock
import be.mazipro.janaza.PostgisIntegrationTest
import be.mazipro.janaza.TEST_NOW
import be.mazipro.janaza.TestIdToken
import be.mazipro.janaza.api.InvalidParameterException
import be.mazipro.janaza.api.ParameterError
import be.mazipro.janaza.expireInSql
import be.mazipro.janaza.insertAccount
import be.mazipro.janaza.insertAnnouncement
import be.mazipro.janaza.insertOrganization
import be.mazipro.janaza.insertPublisher
import be.mazipro.janaza.withdrawInSql
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpHeaders
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.nio.ByteBuffer
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.util.Base64
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The public feed of the announcements (C3, N5; ADR 0003, point 4 and pre-mortem 4; M2-21 spec, sections 3 and 10;
 * privacy review of the sprint 3 specs, P1): without an account, by commune, position or organization, today's prayers
 * and the later ones only, whatever the cursor, which is encrypted. Never a name, a short id, a publisher, the id of an
 * announcement nor its time of creation. The clock is fixed on Monday 2026-11-02T08:00:00Z; every test is rolled back.
 */
@Transactional
class AnnouncementFeedApiTests
    @Autowired
    constructor(
        private val mockMvc: MockMvc,
        private val jdbc: JdbcTemplate,
        private val jsonMapper: JsonMapper,
        private val repository: AnnouncementFeedRepository,
        private val cursors: FeedCursors,
    ) : PostgisIntegrationTest() {
        private lateinit var mosque: UUID
        private lateinit var funeralHome: UUID
        private lateinit var publisher: UUID
        private lateinit var named: UUID
        private lateinit var fajr: UUID
        private lateinit var later: UUID
        private lateinit var today: UUID
        private lateinit var forTheMosque: UUID

        @BeforeEach
        fun givenAnnouncementsOfAMosqueAndOfAFuneralHome() {
            mosque = jdbc.insertOrganization("Fictif Mosquée du flux", commune = COMMUNE, lat = LAT, lon = LON)
            funeralHome = jdbc.insertOrganization("Fictif Pompes funèbres du flux", type = "FUNERAL_HOME", commune = "21001")
            publisher =
                jdbc.insertPublisher(mosque, accountId = jdbc.insertAccount(UID), testAnnouncementAt = TEST_NOW, trustedAt = TEST_NOW)
            named =
                jdbc.insertAnnouncement(
                    mosque,
                    publisher,
                    SHORT_ID,
                    prayerDate = TOMORROW,
                    estimatedTime = LocalTime.of(13, 30),
                    deceasedDisplay = NAME,
                    createdAt = CREATED,
                )
            fajr = jdbc.insertAnnouncement(mosque, null, "FluxFajr01", prayerDate = TOMORROW, prayer = "FAJR", token = token(1))
            later = jdbc.insertAnnouncement(mosque, null, "FluxAsr001", prayerDate = TOMORROW.plusDays(1), prayer = "ASR", token = token(2))
            today = jdbc.insertAnnouncement(mosque, null, "FluxToday1", prayerDate = TODAY, prayer = "MAGHRIB", token = token(3))
            forTheMosque =
                jdbc.insertAnnouncement(
                    funeralHome,
                    null,
                    "FluxPompes",
                    organizationType = "FUNERAL_HOME",
                    mosqueId = mosque,
                    prayerDate = TOMORROW,
                    prayer = "ISHA",
                    gender = "FEMALE",
                    token = token(4),
                )
            // Never listed: withdrawn, expired, and yesterday's prayer, still live on its page until its end (C5).
            jdbc.withdrawInSql(jdbc.insertAnnouncement(mosque, null, "FluxRetire", prayerDate = TOMORROW, token = token(5)))
            val expired =
                jdbc.insertAnnouncement(
                    mosque,
                    null,
                    "FluxExpire",
                    prayerDate = LocalDate.of(2026, 10, 25),
                    createdAt = TEST_NOW.minusSeconds(10 * DAY),
                    token = token(6),
                )
            jdbc.expireInSql(expired)
            jdbc.insertAnnouncement(
                mosque,
                null,
                "FluxHier01",
                prayerDate = TODAY.minusDays(1),
                createdAt = TEST_NOW.minusSeconds(3 * DAY),
                token = token(7),
            )
        }

        @Test
        fun `C3 N5 public routes never return a name nor a short id`() {
            val feeds =
                listOf(
                    mapOf("commune" to COMMUNE),
                    mapOf("lat" to "$LAT", "lon" to "$LON", "radiusKm" to "1"),
                    mapOf("organizationId" to "$mosque"),
                ).map { params -> get(FEED, params + ("limit" to "1")) }
            // The other public routes, as witnesses.
            val witnesses =
                listOf(
                    get("/api/v1/organizations", mapOf("lang" to "FR", "commune" to COMMUNE)),
                    get("/api/v1/cemeteries", mapOf("lang" to "FR")),
                    get("/api/v1/communes", emptyMap()),
                    get("/api/v1/checklists/BRUSSELS/UNDECIDED", mapOf("lang" to "FR")),
                )
            val secrets =
                listOf(NAME, SHORT_ID, "$publisher", "$named", "$named".replace("-", ""), "2026-11-02T04:42:37", "$UID") +
                    listOf(fajr, later, today, forTheMosque).map(UUID::toString)

            (feeds + witnesses).forEach { body -> secrets.forEach { assertFalse(it in body, "$it in $body") } }
            feeds.forEach { body ->
                val page = jsonMapper.readTree(body)
                assertEquals(setOf("data", "pagination"), page.propertyNames().toSet())
                assertEquals(1, page["data"].size(), body)
                page["data"].values().forEach { item ->
                    assertEquals(ITEM_KEYS, item.propertyNames().toSet(), body)
                    assertEquals(setOf("id", "name", "address", "commune", "location"), item["mosque"].propertyNames().toSet(), body)
                    assertEquals("$mosque", item["mosque"]["id"].asString())
                }
                // P1: the cursor, decoded, holds neither the id of an announcement, as text or as its 16 bytes, nor a time.
                val cursor = Base64.getUrlDecoder().decode(page["pagination"]["nextCursor"].asString())
                val text = String(cursor, Charsets.ISO_8859_1)
                secrets.forEach { assertFalse(it in text, "$it in the cursor") }
                listOf(named, fajr, later, today, forTheMosque).forEach { assertFalse(contains(cursor, bytes(it)), "$it in the cursor") }
            }
        }

        @Test
        fun `C3 by commune, today's prayers and the later ones, by date then prayer of the day, never withdrawn, expired nor past`() {
            val page = page(mapOf("commune" to COMMUNE))

            assertEquals(
                listOf(TODAY to "MAGHRIB", TOMORROW to "FAJR", TOMORROW to "DHUHR", TOMORROW to "ISHA", TOMORROW.plusDays(1) to "ASR"),
                page["data"].values().map { LocalDate.parse(it["prayerDate"].asString()) to it["prayer"].asString() },
            )
            assertFalse(page["pagination"]["hasMore"].asBoolean())
            assertTrue(page["pagination"]["nextCursor"].isNull)
            val dhuhr = page["data"][2]
            assertEquals("MALE", dhuhr["gender"].asString())
            assertEquals("13:30", dhuhr["estimatedTime"].asString())
            assertEquals("2026-11-09T23:00:00Z", dhuhr["expiresAt"].asString())
            assertTrue(dhuhr["distanceM"].isNull)
            assertEquals("Fictif Mosquée du flux", dhuhr["mosque"]["name"].asString())
            assertEquals(mapOf("nisCode" to COMMUNE, "nameFr" to "Ixelles", "nameNl" to "Elsene"), strings(dhuhr["mosque"]["commune"]))
            assertEquals(LAT, dhuhr["mosque"]["location"]["lat"].asDouble(), 1e-9)
            assertEquals("FEMALE", page["data"][3]["gender"].asString())
        }

        @Test
        fun `C3 by position, the mosques in the radius only, with their distance`() {
            // About 33 km north: out of a radius of 2 km, within one of 50 km.
            val far = jdbc.insertOrganization("Fictif Mosquée lointaine", commune = COMMUNE, lat = LAT + 0.3, lon = LON)
            jdbc.insertAnnouncement(far, null, "FluxLoin01", prayerDate = TOMORROW, token = token(8))

            val near = page(mapOf("lat" to "$LAT", "lon" to "${LON + 0.001}", "radiusKm" to "2"))

            assertEquals(5, near["data"].size())
            near["data"].values().forEach {
                assertEquals("$mosque", it["mosque"]["id"].asString())
                assertEquals(70.0, it["distanceM"].asDouble(), 2.0)
            }
            assertEquals(6, page(mapOf("lat" to "$LAT", "lon" to "$LON", "radiusKm" to "50"))["data"].size())
        }

        @Test
        fun `C3 by organization, the announcements whose mosque or publishing organization it is, an unknown one none`() {
            assertEquals(5, page(mapOf("organizationId" to "$mosque"))["data"].size())
            val ofTheFuneralHome = page(mapOf("organizationId" to "$funeralHome"))["data"]
            assertEquals(listOf("ISHA"), ofTheFuneralHome.values().map { it["prayer"].asString() })
            assertEquals("$mosque", ofTheFuneralHome[0]["mosque"]["id"].asString())
            assertEquals(0, page(mapOf("organizationId" to "${UUID.randomUUID()}"))["data"].size())
            assertEquals(0, page(mapOf("commune" to "99999"))["data"].size())
        }

        @Test
        fun `C3 exactly one criterion of place, every invalid parameter reported together`() {
            assertErrors(emptyMap(), listOf(LOCATION))
            assertErrors(mapOf("commune" to COMMUNE, "organizationId" to "$mosque"), listOf(LOCATION))
            assertErrors(mapOf("commune" to COMMUNE, "lat" to "$LAT", "lon" to "$LON"), listOf(LOCATION))
            assertErrors(
                mapOf("commune" to "abc", "organizationId" to "not-a-uuid", "limit" to "0"),
                listOf(
                    ParameterError("commune", "must be a 5-digit NIS code"),
                    ParameterError("organizationId", "must be a UUID"),
                    LOCATION,
                    ParameterError("limit", "must be between 1 and 100"),
                ),
            )
            assertErrors(mapOf("lat" to "$LAT"), listOf(ParameterError("lon", "lat and lon go together")))
            assertErrors(mapOf("radiusKm" to "5"), listOf(ParameterError("radiusKm", "requires lat and lon"), LOCATION))
            assertErrors(
                mapOf("lat" to "$LAT", "lon" to "$LON", "radiusKm" to "0"),
                listOf(ParameterError("radiusKm", "must be greater than 0 and at most 50")),
            )
        }

        @Test
        fun `C3 two pages chained by the cursor, then the end, and a cursor of another search refused`() {
            val first = page(mapOf("commune" to COMMUNE, "limit" to "2"))
            val cursor = first["pagination"]["nextCursor"].asString()
            val second = page(mapOf("commune" to COMMUNE, "limit" to "2", "cursor" to cursor))
            val third = page(mapOf("commune" to COMMUNE, "limit" to "2", "cursor" to second["pagination"]["nextCursor"].asString()))

            assertEquals(listOf("MAGHRIB", "FAJR"), prayers(first))
            assertTrue(first["pagination"]["hasMore"].asBoolean())
            assertEquals(listOf("DHUHR", "ISHA"), prayers(second))
            assertEquals(listOf("ASR"), prayers(third))
            assertFalse(third["pagination"]["hasMore"].asBoolean())
            val mismatch = ParameterError("cursor", "does not match the current search")
            assertErrors(mapOf("organizationId" to "$mosque", "cursor" to cursor), listOf(mismatch))
            assertErrors(mapOf("commune" to "21001", "cursor" to cursor), listOf(mismatch))
            val byPosition = page(mapOf("lat" to "$LAT", "lon" to "$LON", "limit" to "1"))["pagination"]["nextCursor"].asString()
            assertErrors(mapOf("lat" to "$LAT", "lon" to "${LON + 0.01}", "cursor" to byPosition), listOf(mismatch))
            assertEquals(
                1,
                page(mapOf("lat" to "$LAT", "lon" to "$LON", "radiusKm" to "5", "limit" to "1", "cursor" to byPosition))["data"].size(),
            )
        }

        @Test
        fun `P1 two announcements of the same date and prayer are listed in the order of their short ids, not of their creation`() {
            val other = jdbc.insertOrganization("Fictif Mosquée des égalités", commune = "21001")
            // Created first, so with the smaller UUID v7, but with the greater short id; told apart by their time.
            val first =
                jdbc.insertAnnouncement(
                    other,
                    null,
                    "ZzEgalite1",
                    prayerDate = TOMORROW,
                    prayer = "ASR",
                    estimatedTime = FIRST,
                    token = token(8),
                )
            val second =
                jdbc.insertAnnouncement(
                    other,
                    null,
                    "AaEgalite2",
                    prayerDate = TOMORROW,
                    prayer = "ASR",
                    estimatedTime = SECOND,
                    token = token(9),
                )
            assertTrue("$first" < "$second", "the UUID v7 follow the order of creation")

            val both = page(mapOf("organizationId" to "$other"))
            val firstPage = page(mapOf("organizationId" to "$other", "limit" to "1"))
            val nextPage =
                page(
                    mapOf(
                        "organizationId" to "$other",
                        "limit" to "1",
                        "cursor" to firstPage["pagination"]["nextCursor"].asString(),
                    ),
                )

            assertEquals(listOf("15:20", "15:10"), both["data"].values().map { it["estimatedTime"].asString() })
            assertEquals(listOf("15:20"), firstPage["data"].values().map { it["estimatedTime"].asString() })
            assertEquals(listOf("15:10"), nextPage["data"].values().map { it["estimatedTime"].asString() })
            assertFalse(nextPage["pagination"]["hasMore"].asBoolean())
        }

        @Test
        fun `P1 a cursor changed by one character, or taken before a restart of the API, is unknown or corrupted`() {
            val cursor = page(mapOf("commune" to COMMUNE, "limit" to "1"))["pagination"]["nextCursor"].asString()
            val changed = cursor.substring(0, 20) + (if (cursor[20] == 'A') 'B' else 'A') + cursor.substring(21)
            val beforeRestart = FeedCursors().encode(FeedCursor(FeedCriterion.Commune(COMMUNE).search, TOMORROW, 1, "FluxFajr01"))
            val corrupted = ParameterError("cursor", "unknown or corrupted cursor")

            assertErrors(mapOf("commune" to COMMUNE, "cursor" to changed), listOf(corrupted))
            assertErrors(mapOf("commune" to COMMUNE, "cursor" to beforeRestart), listOf(corrupted))
            assertErrors(
                mapOf("commune" to "abc", "cursor" to "x"),
                listOf(ParameterError("commune", "must be a 5-digit NIS code"), corrupted),
            )
        }

        @Test
        fun `C3 at 23h30 UTC it is already the next day in Brussels, yesterday's prayer left out, today's in`() {
            val page = service(MutableClock(Instant.parse("2026-11-02T23:30:00Z"))).search(AnnouncementFeedParams(commune = COMMUNE))

            assertEquals(listOf(TOMORROW, TOMORROW, TOMORROW, TOMORROW.plusDays(1)), page.data.map { it.prayerDate })
        }

        @Test
        fun `C3 pre-mortem 4 a cursor taken the day before never lists yesterday's prayers on the next page`() {
            val clock = MutableClock(Instant.parse("2026-11-03T12:00:00Z"))
            val service = service(clock)
            val first = service.search(AnnouncementFeedParams(commune = COMMUNE, limit = 1))
            assertEquals(listOf(TOMORROW), first.data.map { it.prayerDate })

            // Midnight in Brussels passes between the two pages: the DHUHR and ISHA of the 3rd are now yesterday's.
            clock.now = Instant.parse("2026-11-03T23:30:00Z")
            val next = service.search(AnnouncementFeedParams(commune = COMMUNE, limit = 1, cursor = first.pagination.nextCursor))

            assertEquals(listOf(TOMORROW.plusDays(1) to "ASR"), next.data.map { it.prayerDate to it.prayer.name })
            assertFalse(next.pagination.hasMore)
        }

        @Test
        fun `C3 a search without criterion is refused before any query`() {
            val refused = assertFailsWith<InvalidParameterException> { AnnouncementFeedParams().toQuery(cursors) }

            assertEquals(listOf(LOCATION), refused.errors)
        }

        @Test
        fun `ADR 0004 the feed and its errors are no-store, and a token, even invalid, is ignored`() {
            listOf(mapOf("commune" to COMMUNE), emptyMap()).forEach { params ->
                mockMvc
                    .get(FEED) {
                        params.forEach { (name, value) -> param(name, value) }
                        header(HttpHeaders.AUTHORIZATION, "Bearer not-a-token")
                    }.andExpect {
                        header { string(HttpHeaders.CACHE_CONTROL, NO_STORE) }
                        header { doesNotExist(HttpHeaders.ETAG) }
                    }
            }
            mockMvc
                .get(FEED) {
                    param("commune", COMMUNE)
                    header(HttpHeaders.AUTHORIZATION, TestIdToken(uid = UID).bearer())
                }.andExpect { status { isOk() } }
        }

        private fun service(clock: MutableClock) = AnnouncementFeedService(repository, cursors, clock)

        private fun get(
            path: String,
            params: Map<String, String>,
        ): String =
            mockMvc
                .get(path) { params.forEach { (name, value) -> param(name, value) } }
                .andReturn()
                .response.contentAsString

        private fun page(params: Map<String, String>): JsonNode =
            jsonMapper.readTree(
                mockMvc
                    .get(FEED) { params.forEach { (name, value) -> param(name, value) } }
                    .andExpect { status { isOk() } }
                    .andReturn()
                    .response.contentAsString,
            )

        private fun assertErrors(
            params: Map<String, String>,
            errors: List<ParameterError>,
        ) {
            val body =
                mockMvc
                    .get(FEED) { params.forEach { (name, value) -> param(name, value) } }
                    .andExpect {
                        status { isBadRequest() }
                        jsonPath("$.type") { value("/problems/invalid-parameter") }
                    }.andReturn()
                    .response.contentAsString
            val found =
                jsonMapper
                    .readTree(
                        body,
                    )["errors"]
                    .values()
                    .map { ParameterError(it["parameter"].asString(), it["message"].asString()) }
            assertEquals(errors, found, "$params")
        }

        private fun prayers(page: JsonNode): List<String> = page["data"].values().map { it["prayer"].asString() }

        private fun strings(node: JsonNode): Map<String, String> = node.properties().associate { (name, value) -> name to value.asString() }

        private fun bytes(id: UUID): ByteArray =
            ByteBuffer
                .allocate(UUID_BYTES)
                .putLong(id.mostSignificantBits)
                .putLong(id.leastSignificantBits)
                .array()

        private fun contains(
            haystack: ByteArray,
            needle: ByteArray,
        ): Boolean = (0..haystack.size - needle.size).any { start -> needle.indices.all { haystack[start + it] == needle[it] } }

        /** A withdrawal token of its own for each announcement: the column is unique. */
        private fun token(index: Int): String = "Fictif0Token0Flux0000$index"

        private companion object {
            const val FEED = "/api/v1/announcements"
            const val UID = "test-uid-public-feed"
            const val NAME = "Fictif Porte-Publique"
            const val SHORT_ID = "PortePub01"
            const val COMMUNE = "21009"
            const val LAT = 50.7
            const val LON = 4.6
            const val DAY = 86_400L
            const val UUID_BYTES = 16
            const val NO_STORE = "no-cache, no-store, max-age=0, must-revalidate"
            val TODAY: LocalDate = LocalDate.of(2026, 11, 2)
            val TOMORROW: LocalDate = LocalDate.of(2026, 11, 3)
            val FIRST: LocalTime = LocalTime.of(15, 10)
            val SECOND: LocalTime = LocalTime.of(15, 20)

            /** A creation time that the feed must never show (P1): the UUID v7 of the row holds it too. */
            val CREATED: Instant = Instant.parse("2026-11-02T04:42:37Z")
            val LOCATION = ParameterError("location", "exactly one of commune, lat/lon and organizationId is required")
            val ITEM_KEYS = setOf("gender", "mosque", "prayerDate", "prayer", "estimatedTime", "expiresAt", "distanceM")
        }
    }
