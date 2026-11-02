package be.mazipro.janaza

import be.mazipro.janaza.retention.RetentionCounter
import be.mazipro.janaza.retention.RetentionStep
import be.mazipro.janaza.retention.StepResult
import be.mazipro.janaza.security.InternalToken
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.test.context.TestPropertySource
import org.springframework.test.web.servlet.MockHttpServletRequestDsl
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.put
import java.time.Duration
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * The route of the driven clock as the e2e stack serves it (M2-20 spec, section 8; M2-18 and M2-19 spec, section 7.1;
 * privacy review of the sprint 3 specs, P5): the application in the e2e environment, with Spring Security's chain. Under
 * the internal routes, it answers the 404 of an unknown route without the internal token, with a wrong one or with a
 * Firebase ID token only, and moves nothing. The fixed clock of the tests stays the clock of the application; the
 * driven clock is only moved through its route, then set back to zero. A PUT runs one pass of the hourly job (M2-23 spec,
 * section 2), which a probe step added to the job records.
 */
@TestPropertySource(properties = ["janaza.environment=e2e"])
@Import(TestcontainersConfiguration::class, FixedClockConfiguration::class, TestClockRouteTests.ProbeConfiguration::class)
class TestClockRouteTests
    @Autowired
    constructor(
        private val mockMvc: MockMvc,
        private val clock: OffsetClock,
        private val probe: ProbeStep,
    ) : PostgisIntegrationTest() {
        @AfterEach
        fun backToZero() {
            clock.offset = Duration.ZERO
            probe.passes.clear()
        }

        @Test
        fun `P5 without the internal token, with a wrong one or a Firebase token only, the driven clock is an unknown route`() {
            val unknownGet = unknownRoute { mockMvc.get(it) { header(HttpHeaders.AUTHORIZATION, TestIdToken().bearer()) } }
            val unknownPut = unknownRoute { mockMvc.put(it) { header(HttpHeaders.AUTHORIZATION, TestIdToken().bearer()) } }
            val wrongTokens = listOf(INTERNAL_TOKEN.dropLast(1) + "X", INTERNAL_TOKEN + "X", "")

            val gets =
                listOf(mockMvc.get(PATH), mockMvc.get(PATH) { header(HttpHeaders.AUTHORIZATION, TestIdToken().bearer()) }) +
                    wrongTokens.map { token -> mockMvc.get(PATH) { header(InternalToken.HEADER, token) } }
            val puts =
                listOf(mockMvc.put(PATH) { offset() }, mockMvc.put(PATH) { offset(HttpHeaders.AUTHORIZATION, TestIdToken().bearer()) }) +
                    wrongTokens.map { token -> mockMvc.put(PATH) { offset(InternalToken.HEADER, token) } }

            gets.forEach { assertSameAsUnknownRoute(unknownGet, it.andReturn().response) }
            puts.forEach { assertSameAsUnknownRoute(unknownPut, it.andReturn().response) }
            assertEquals(Duration.ZERO, clock.offset, "a refused request moves nothing")
            assertEquals(emptyList(), probe.passes, "a refused request runs no pass")

            mockMvc.put(PATH) { offset(InternalToken.HEADER, INTERNAL_TOKEN) }.andExpect {
                status { isOk() }
                jsonPath("$.offsetSeconds") { value(OFFSET_SECONDS) }
            }
            mockMvc.get(PATH) { header(InternalToken.HEADER, INTERNAL_TOKEN) }.andExpect {
                status { isOk() }
                header { string(HttpHeaders.CACHE_CONTROL, "no-cache, no-store, max-age=0, must-revalidate") }
                jsonPath("$.offsetSeconds") { value(OFFSET_SECONDS) }
            }
            assertEquals(Duration.ofSeconds(OFFSET_SECONDS), clock.offset)
        }

        @Test
        fun `M2-23 the PUT runs one pass of the application's hourly job at the driven time, and returns its counters`() {
            val result =
                mockMvc
                    .put(PATH) { offset(InternalToken.HEADER, INTERNAL_TOKEN) }
                    .andExpect {
                        status { isOk() }
                        jsonPath("$.offsetSeconds") { value(OFFSET_SECONDS) }
                        // Every step of the application ran, on a database with nothing due.
                        RetentionCounter.entries.forEach { jsonPath("$.pass.${it.label}") { value(0) } }
                        jsonPath("$.pass.skipped") { value(0) }
                        jsonPath("$.pass.failedSteps") { value(0) }
                    }.andReturn()

            val now = Instant.parse(JsonPath.read<String>(result.response.contentAsString, "$.now"))
            assertEquals(listOf(now), probe.passes, "one pass, at the instant returned")
            assertTrue(Duration.between(Instant.now().plusSeconds(OFFSET_SECONDS), now).abs() < Duration.ofMinutes(1))
        }

        /** The 404 of a route that does not exist, to an authenticated request. */
        private fun unknownRoute(request: (String) -> ResultActionsDsl): MockHttpServletResponse =
            request("/api/v1/no-such-route").andReturn().response

        /** A JSON body that would move the clock, with [name] and [value] as a header if given. */
        private fun MockHttpServletRequestDsl.offset(
            name: String? = null,
            value: String = "",
        ) {
            contentType = MediaType.APPLICATION_JSON
            content = """{"offsetSeconds": $OFFSET_SECONDS}"""
            name?.let { header(it, value) }
        }

        private fun assertSameAsUnknownRoute(
            reference: MockHttpServletResponse,
            response: MockHttpServletResponse,
        ) {
            assertEquals(404, response.status, response.contentAsString)
            assertEquals(withoutInstance(reference.contentAsString), withoutInstance(response.contentAsString))
            assertEquals(headers(reference), headers(response))
            assertEquals(null, response.getHeader(HttpHeaders.WWW_AUTHENTICATE))
            assertNotEquals("", response.contentAsString)
        }

        private fun withoutInstance(body: String): String = body.replace(Regex("\"instance\":\"[^\"]*\""), "\"instance\":\"\"")

        /** The response headers but the length of the body. */
        private fun headers(response: MockHttpServletResponse): Map<String, List<String>> =
            (response.headerNames - HttpHeaders.CONTENT_LENGTH).associateWith { response.getHeaderValues(it).map(Any::toString) }

        /** A step added to the application's hourly job, in this test's context only, which records its passes. */
        @TestConfiguration(proxyBeanMethods = false)
        class ProbeConfiguration {
            @Bean
            fun probeStep(): ProbeStep = ProbeStep()
        }

        class ProbeStep : RetentionStep {
            val passes: MutableList<Instant> = CopyOnWriteArrayList()
            override val name = "probe"
            override val order = Int.MAX_VALUE

            override fun run(now: Instant): StepResult {
                passes += now
                return StepResult(emptyMap(), skipped = 0)
            }
        }

        private companion object {
            const val PATH = "/api/v1/internal/test-clock"
            const val INTERNAL_TOKEN = "test-only-internal-token-0123456789abcdef"
            const val OFFSET_SECONDS = 691_200L
        }
    }
