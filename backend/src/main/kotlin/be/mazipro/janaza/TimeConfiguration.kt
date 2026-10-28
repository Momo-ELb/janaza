package be.mazipro.janaza

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import java.time.Clock
import java.time.ZoneId

/** Every date rule (prayer times, expiry at prayer + 7 days, purges) is computed in Belgian time. */
val BRUSSELS: ZoneId = ZoneId.of("Europe/Brussels")

/** Instants are UTC; code that needs "now" injects this [Clock], so that tests can drive time. */
@Configuration(proxyBeanMethods = false)
class TimeConfiguration {
    @Bean
    fun clock(): Clock = Clock.systemUTC()
}
