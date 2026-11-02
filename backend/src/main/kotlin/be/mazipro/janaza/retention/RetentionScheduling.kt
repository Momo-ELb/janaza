package be.mazipro.janaza.retention

import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.annotation.SchedulingConfigurer
import org.springframework.scheduling.config.ScheduledTaskRegistrar
import java.time.Clock
import java.time.Duration

/** Settings of the hourly expiry and purge job (M2-20 spec, section 2). */
@ConfigurationProperties("janaza.retention")
data class RetentionProperties(
    /**
     * JANAZA_RETENTION_PASS_INTERVAL: from the end of a pass to the start of the next. PT1H in the e2e stack too, which runs
     * its own passes through the route of the driven clock (M2-23 spec, section 2).
     */
    val passInterval: Duration = Duration.ofHours(1),
    /** JANAZA_RETENTION_SCHEDULING_ENABLED: false in the backend tests, which run the passes themselves. */
    val schedulingEnabled: Boolean = true,
) {
    init {
        require(passInterval.isPositive) { "janaza.retention.pass-interval (JANAZA_RETENTION_PASS_INTERVAL) must be positive" }
    }
}

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(RetentionProperties::class)
class RetentionConfiguration

/**
 * Runs a [RetentionPass] every [RetentionProperties.passInterval], the first one at startup, when the task is registered
 * (StageKamp's AlertScheduling, ADR 0001). Scheduling itself is enabled on the application. Wiring only, out of the
 * coverage rule: RetentionSchedulingTest checks it.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnBooleanProperty("janaza.retention.scheduling-enabled", matchIfMissing = true)
class RetentionScheduling(
    private val pass: RetentionPass,
    private val properties: RetentionProperties,
    private val clock: Clock,
) : SchedulingConfigurer {
    override fun configureTasks(registrar: ScheduledTaskRegistrar) {
        // No initial delay: the first pass runs as soon as the scheduler starts.
        registrar.addFixedDelayTask(::runPass, properties.passInterval)
    }

    /** A pass at the injected clock's time. A failure outside the steps is logged without its message; the next pass starts again. */
    @Suppress("TooGenericExceptionCaught") // Any failure, a bug included, must be logged without its message.
    fun runPass() {
        try {
            pass.runPass(clock.instant())
        } catch (exception: Exception) {
            LoggerFactory.getLogger(RetentionScheduling::class.java).error("retention.pass failed: {}", diagnosis(exception))
        }
    }
}
