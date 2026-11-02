package be.mazipro.janaza

import be.mazipro.janaza.api.ApiExceptionHandler
import be.mazipro.janaza.retention.RetentionCounter
import be.mazipro.janaza.retention.RetentionPass
import be.mazipro.janaza.retention.RetentionStep
import be.mazipro.janaza.retention.StepResult
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.context.ApplicationContext
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.put
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerAdapter
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.function.Supplier
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * The driven clock of the e2e (M2-20 spec, section 8; privacy review P4): an offset from 0 to 400 days over the system
 * clock, created with its hidden route in the e2e environment only, never under test, local, staging or production. Each
 * PUT runs one pass of the hourly job at the new time (M2-23 spec, section 2).
 */
@ExtendWith(OutputCaptureExtension::class)
class TestClockTests
    @Autowired
    constructor(
        private val mockMvc: MockMvc,
        private val context: ApplicationContext,
        private val jdbc: JdbcTemplate,
        handler: ApiExceptionHandler,
        @Qualifier("requestMappingHandlerAdapter") adapter: RequestMappingHandlerAdapter,
    ) : PostgisIntegrationTest() {
        private val base = Clock.fixed(BASE, ZoneOffset.UTC)
        private val clock = OffsetClock(base)

        /** A step of the hourly job that records the instants of its passes and counts one name ended each time. */
        private val step = RecordingStep()

        /** The route as the e2e stack serves it, with the application's errors and JSON settings. */
        private val e2e: MockMvc =
            MockMvcBuilders
                .standaloneSetup(TestClockController(clock, RetentionPass(listOf(step))))
                .setControllerAdvice(handler)
                .setMessageConverters(*adapter.messageConverters.toTypedArray())
                .build()

        @Test
        fun `M2-20 an offset clock moves by its offset, within 0 and 400 days, and comes back to 0`() {
            assertEquals(BASE, clock.instant())
            assertEquals(ZoneOffset.UTC, clock.zone)

            clock.offset = Duration.ofDays(8)
            assertEquals(BASE.plus(Duration.ofDays(8)), clock.instant())
            val brussels = clock.withZone(BRUSSELS)
            assertEquals(BRUSSELS, brussels.zone)
            clock.offset = OffsetClock.MAX_OFFSET
            assertEquals(BASE.plus(Duration.ofDays(400)), brussels.instant(), "a clock in another zone shares the offset")

            listOf(Duration.ofSeconds(-1), OffsetClock.MAX_OFFSET.plusSeconds(1)).forEach {
                assertFailsWith<IllegalArgumentException> { clock.offset = it }
            }
            assertEquals(OffsetClock.MAX_OFFSET, clock.offset)
            clock.offset = Duration.ZERO
            assertEquals(BASE, clock.instant())
        }

        @Test
        fun `M2-23 each PUT runs one pass of the hourly job at the new time and returns its counters, the same offset too`() {
            e2e
                .put(PATH) {
                    contentType = MediaType.APPLICATION_JSON
                    content = """{"offsetSeconds": 691200}"""
                }.andExpect {
                    status { isOk() }
                    jsonPath("$.now") { value("2027-04-10T22:00:00Z") }
                    jsonPath("$.offsetSeconds") { value(691200) }
                    jsonPath("$.pass.namesEnded") { value(1) }
                    jsonPath("$.pass.expired") { value(0) }
                    jsonPath("$.pass.notificationsDeleted") { value(0) }
                    jsonPath("$.pass.skipped") { value(0) }
                    jsonPath("$.pass.failedSteps") { value(0) }
                    jsonPath("$.pass.length()") { value(RetentionCounter.entries.size + 2) }
                }
            assertEquals(listOf(BASE.plus(Duration.ofDays(8))), step.passes)

            // The same offset: a pass without moving time.
            e2e
                .put(PATH) {
                    contentType = MediaType.APPLICATION_JSON
                    content = """{"offsetSeconds": 691200}"""
                }.andExpect {
                    status { isOk() }
                    jsonPath("$.now") { value("2027-04-10T22:00:00Z") }
                    jsonPath("$.pass.namesEnded") { value(1) }
                }
            assertEquals(listOf(BASE.plus(Duration.ofDays(8)), BASE.plus(Duration.ofDays(8))), step.passes)

            // A refused offset runs no pass; reading the clock neither.
            e2e
                .put(PATH) {
                    contentType = MediaType.APPLICATION_JSON
                    content = """{"offsetSeconds": -1}"""
                }.andExpect { status { isBadRequest() } }
            e2e.get(PATH).andExpect { jsonPath("$.pass") { doesNotExist() } }
            assertEquals(2, step.passes.size)
        }

        @Test
        fun `M2-20 reads and moves the driven clock, and refuses an offset out of bounds`() {
            e2e.get(PATH).andExpect {
                status { isOk() }
                jsonPath("$.now") { value("2027-04-02T22:00:00Z") }
                jsonPath("$.offsetSeconds") { value(0) }
            }
            e2e
                .put(PATH) {
                    contentType = MediaType.APPLICATION_JSON
                    content = """{"offsetSeconds": 691200}"""
                }.andExpect {
                    status { isOk() }
                    jsonPath("$.now") { value("2027-04-10T22:00:00Z") }
                    jsonPath("$.offsetSeconds") { value(691200) }
                }
            assertEquals(BASE.plus(Duration.ofDays(8)), clock.instant())

            listOf("""{"offsetSeconds": -1}""", """{"offsetSeconds": 34560001}""", "{}").forEach { body ->
                e2e
                    .put(PATH) {
                        contentType = MediaType.APPLICATION_JSON
                        content = body
                    }.andExpect {
                        status { isBadRequest() }
                        content { contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON) }
                        jsonPath("$.errors[0].parameter") { value("offsetSeconds") }
                        jsonPath("$.errors[0].message") { value("must be between 0 and 34560000") }
                    }
            }
            assertEquals(Duration.ofDays(8), clock.offset, "a refused offset changes nothing")
            e2e
                .put(PATH) {
                    contentType = MediaType.APPLICATION_JSON
                    content = """{"offsetSeconds": 0}"""
                }.andExpect { jsonPath("$.offsetSeconds") { value(0) } }
            assertEquals(BASE, clock.instant())
        }

        @Test
        fun `P4 under test, neither the driven clock nor its route exist`() {
            assertTrue(context.getBeansOfType(OffsetClock::class.java).isEmpty())
            assertTrue(context.getBeansOfType(TestClockController::class.java).isEmpty())
            mockMvc.get(PATH).andExpect { status { isNotFound() } }
        }

        @Test
        fun `P4 the e2e environment alone gets the driven clock, its route and a warning`(output: CapturedOutput) {
            runner.withPropertyValues("janaza.environment=e2e").withBean(Deployment::class.java, Supplier { e2eDeployment }).run {
                assertTrue(it.startupFailure == null, "${it.startupFailure}")
                assertSame(it.getBean(OffsetClock::class.java), it.getBean(Clock::class.java), "the only clock is the driven one")
                assertEquals(1, it.getBeansOfType(TestClockController::class.java).size)
            }
            assertTrue(output.out.lines().any { " WARN " in it && "test clock enabled (e2e environment)" in it }, output.out)

            listOf("local", "test", "staging", "production", "").forEach { environment ->
                runner.withPropertyValues("janaza.environment=$environment").run {
                    assertTrue(it.startupFailure == null, "${it.startupFailure}")
                    assertEquals(systemDatabaseClock(), it.getBean(Clock::class.java), environment)
                    assertTrue(it.getBeansOfType(TestClockController::class.java).isEmpty(), environment)
                }
            }
        }

        @Test
        fun `D-S3-1 the application's clock, driven or not, ticks in microseconds as PostgreSQL keeps them`() {
            val system = TimeConfiguration().clock()
            val driven = TimeConfiguration().testClock(e2eDeployment).apply { offset = Duration.ofDays(1) }

            listOf(system, driven).forEach { clock ->
                assertEquals(ZoneOffset.UTC, clock.zone)
                repeat(1_000) {
                    val now = clock.instant()
                    assertEquals(0, now.nano % 1_000, "$now has a precision finer than a microsecond")
                }
                val now = clock.instant()
                val stored = jdbc.queryForObject("SELECT CAST(? AS timestamptz)", OffsetDateTime::class.java, now.atOffset(ZoneOffset.UTC))
                assertEquals(now, stored?.toInstant(), "the instant read back from PostgreSQL is the one the API returns")
            }
            assertEquals(Duration.ofNanos(1_000), DATABASE_TICK)
        }

        @Test
        fun `P4 refuses the driven clock to a deployment that is not e2e`() {
            val local = Deployment.check(JanazaEnvironment.LOCAL, TestFirebase.PROJECT_ID, LOCAL_URL)

            val refused = assertFailsWith<IllegalArgumentException> { TimeConfiguration().testClock(local) }

            assertEquals("the test clock exists in the e2e environment only", refused.message)
        }

        private val runner =
            ApplicationContextRunner()
                .withUserConfiguration(TimeConfiguration::class.java, TestClockController::class.java)
                .withBean(RetentionPass::class.java, Supplier { RetentionPass(emptyList()) })

        private val e2eDeployment = Deployment.check(JanazaEnvironment.E2E, TestFirebase.PROJECT_ID, LOCAL_URL)

        private companion object {
            const val PATH = "/api/v1/internal/test-clock"
            const val LOCAL_URL = "http://localhost:4321"
            val BASE: Instant = Instant.parse("2027-04-02T22:00:00Z")
        }
    }

/** A step of the hourly job that records the instant of each pass, and ends one name each time. */
private class RecordingStep : RetentionStep {
    val passes = mutableListOf<Instant>()
    override val name = "recording"
    override val order = 1

    override fun run(now: Instant): StepResult {
        passes += now
        return StepResult(mapOf(RetentionCounter.NAMES_ENDED to 1), skipped = 0)
    }
}
