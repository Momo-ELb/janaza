package be.mazipro.janaza

import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Primary
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

// Shared test fixtures. Only obviously fictitious names and data (CLAUDE.md).

/** "Now" in integration tests: Monday 2 November 2026, 09:00 in Brussels. */
val TEST_NOW: Instant = Instant.parse("2026-11-02T08:00:00Z")

@TestConfiguration(proxyBeanMethods = false)
class FixedClockConfiguration {
    @Bean
    @Primary
    fun fixedClock(): Clock = Clock.fixed(TEST_NOW, ZoneOffset.UTC)
}

/** A clock that tests move by hand. */
class MutableClock(
    var now: Instant,
) : Clock() {
    override fun getZone(): ZoneId = ZoneOffset.UTC

    override fun withZone(zone: ZoneId): Clock = throw UnsupportedOperationException()

    override fun instant(): Instant = now
}
