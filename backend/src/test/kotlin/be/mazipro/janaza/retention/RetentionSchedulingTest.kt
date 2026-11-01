package be.mazipro.janaza.retention

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.context.ApplicationContext
import org.springframework.context.annotation.Configuration
import org.springframework.core.env.StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME
import org.springframework.core.env.SystemEnvironmentPropertySource
import org.springframework.scheduling.annotation.EnableScheduling
import org.springframework.scheduling.config.FixedDelayTask
import org.springframework.scheduling.config.ScheduledTaskHolder
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.CopyOnWriteArrayList
import java.util.function.Supplier
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The scheduled pass of the hourly job (M2-20 spec, sections 2 and 5; StageKamp's AlertSchedulingTest, ADR 0001): its
 * interval, its first pass at startup, its switch, and its error log. RetentionScheduling is wiring, out of the coverage
 * rule: this test covers it.
 */
class RetentionSchedulingTest {
    /** As on the application: scheduling on. */
    @Configuration(proxyBeanMethods = false)
    @EnableScheduling
    class Scheduling

    private val clock = Clock.fixed(NOW, ZoneOffset.UTC)
    private val passes = CopyOnWriteArrayList<Instant>()

    private val runner =
        ApplicationContextRunner()
            .withUserConfiguration(Scheduling::class.java, RetentionConfiguration::class.java, RetentionScheduling::class.java)
            .withBean(RetentionPass::class.java, Supplier { RetentionPass(listOf(RecordingStep(passes))) })
            .withBean(Clock::class.java, Supplier { clock })

    @Test
    fun `runs a pass every hour by default, the first one at startup with the injected clock`() {
        runner.run { context ->
            assertNull(context.startupFailure)
            val task = passTask(context)
            assertEquals(Duration.ofHours(1), task.intervalDuration)
            assertEquals(Duration.ZERO, task.initialDelayDuration)
            val deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos()
            while (passes.isEmpty() && System.nanoTime() < deadline) Thread.onSpinWait()
            assertEquals(NOW, passes.firstOrNull(), "the first pass runs at startup")
        }
    }

    @Test
    fun `reads the interval from JANAZA_RETENTION_PASS_INTERVAL`() {
        runner
            .withInitializer { context ->
                val environment = mapOf<String, Any>("JANAZA_RETENTION_PASS_INTERVAL" to "PT2S")
                context.environment.propertySources.replace(
                    SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                    SystemEnvironmentPropertySource(SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, environment),
                )
            }.run { context ->
                assertEquals(Duration.ofSeconds(2), context.getBean(RetentionProperties::class.java).passInterval)
                assertEquals(Duration.ofSeconds(2), passTask(context).intervalDuration)
            }
    }

    @Test
    fun `switched off, as in the backend tests, schedules no pass`() {
        runner.withPropertyValues("janaza.retention.scheduling-enabled=false").run { context ->
            assertNull(context.startupFailure)
            assertTrue(context.getBeansOfType(RetentionScheduling::class.java).isEmpty())
            assertFalse(context.getBean(RetentionProperties::class.java).schedulingEnabled)
            assertEquals(emptyList(), context.getBean(ScheduledTaskHolder::class.java).scheduledTasks.toList())
        }
    }

    @Test
    fun `refuses an interval that is not positive`() {
        listOf("0s", "-PT1H").forEach { interval ->
            runner.withPropertyValues("janaza.retention.pass-interval=$interval").run { assertNotNull(it.startupFailure, interval) }
        }
    }

    @Test
    fun `logs a failure outside the steps without its message, and lets the next pass start`() {
        val failing =
            object : RetentionPass(emptyList()) {
                override fun runPass(now: Instant): PassResult = throw IllegalStateException("$COMMENT_MARKER quoted by a bug")
            }
        val events = ListAppender<ILoggingEvent>().apply { start() }
        val logger = LoggerFactory.getLogger(RetentionScheduling::class.java) as Logger
        logger.addAppender(events)
        try {
            RetentionScheduling(failing, RetentionProperties(), clock).runPass()
        } finally {
            logger.detachAppender(events)
        }

        val event = events.list.single()
        assertEquals(Level.ERROR, event.level)
        assertTrue(event.formattedMessage.startsWith("retention.pass failed: java.lang.IllegalStateException, at "), event.formattedMessage)
        assertFalse(COMMENT_MARKER in event.formattedMessage)
        assertNull(event.throwableProxy, "the message of the exception could quote a row")
    }

    private fun passTask(context: ApplicationContext): FixedDelayTask =
        context
            .getBean(ScheduledTaskHolder::class.java)
            .scheduledTasks
            .map { it.task }
            .filterIsInstance<FixedDelayTask>()
            .single()

    /** A step that records the instant of each pass. */
    private class RecordingStep(
        private val passes: MutableList<Instant>,
    ) : RetentionStep {
        override val name = "recording"
        override val order = 0

        override fun run(now: Instant): StepResult {
            passes += now
            return StepResult(emptyMap(), 0)
        }
    }

    private companion object {
        val NOW: Instant = Instant.parse("2027-04-02T22:00:00Z")
    }
}
