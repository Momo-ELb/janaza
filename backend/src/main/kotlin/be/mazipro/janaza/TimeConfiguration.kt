package be.mazipro.janaza

import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.boot.autoconfigure.condition.NoneNestedConditions
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Conditional
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.ConfigurationCondition
import java.time.Clock
import java.time.Duration
import java.time.ZoneId

/** Every date rule (prayer times, expiry at prayer + 7 days, purges) is computed in Belgian time. */
val BRUSSELS: ZoneId = ZoneId.of("Europe/Brussels")

/** The precision of a PostgreSQL timestamptz: a microsecond. */
val DATABASE_TICK: Duration = Duration.ofNanos(1_000)

/**
 * The system clock in UTC, truncated to the microsecond (D-S3-1): an instant the API computes, writes and returns at once
 * equals the same instant read back from PostgreSQL, which keeps microseconds.
 */
fun systemDatabaseClock(): Clock = Clock.tick(Clock.systemUTC(), DATABASE_TICK)

/**
 * Instants are UTC, to the microsecond; code that needs "now" injects this [Clock], so that tests can drive time. In the
 * e2e environment only, the clock is an [OffsetClock] that the e2e moves forward (M2-20 spec, section 8); everywhere else,
 * the system clock.
 */
@Configuration(proxyBeanMethods = false)
class TimeConfiguration {
    @Bean
    @Conditional(NotE2eEnvironment::class)
    fun clock(): Clock = systemDatabaseClock()

    /**
     * The driven clock of the e2e stack. The deployment has checked that an e2e backend runs with a test Firebase project
     * and serves its public pages on localhost (privacy review P4): a deployed host can never have it.
     */
    @Bean
    @ConditionalOnProperty(name = ["janaza.environment"], havingValue = "e2e")
    fun testClock(deployment: Deployment): OffsetClock {
        require(deployment.environment == JanazaEnvironment.E2E) { "the test clock exists in the e2e environment only" }
        LoggerFactory.getLogger(TimeConfiguration::class.java).warn("test clock enabled (e2e environment)")
        // The route sets whole seconds: the driven clock keeps the microsecond precision of its base.
        return OffsetClock(systemDatabaseClock())
    }
}

/** Any environment but e2e (JANAZA_ENVIRONMENT, case-insensitive as its binding). */
class NotE2eEnvironment : NoneNestedConditions(ConfigurationCondition.ConfigurationPhase.REGISTER_BEAN) {
    @ConditionalOnProperty(name = ["janaza.environment"], havingValue = "e2e")
    class E2eEnvironment
}
