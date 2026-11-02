package be.mazipro.janaza

import be.mazipro.janaza.api.InvalidParameterException
import be.mazipro.janaza.retention.RetentionPass
import io.swagger.v3.oas.annotations.Hidden
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicReference

/**
 * The clock of the e2e stack only (M2-20 spec, section 8): [base] plus an offset that the e2e moves, from zero to
 * [MAX_OFFSET]. Everything that reads the injected clock moves with it: validations, views, the hourly job, rate limits
 * and the checks of the Firebase ID tokens. The database's clock does not move.
 */
class OffsetClock private constructor(
    private val base: Clock,
    private val shift: AtomicReference<Duration>,
) : Clock() {
    constructor(base: Clock) : this(base, AtomicReference(Duration.ZERO))

    /** The offset, from zero to [MAX_OFFSET]; anything else is refused. */
    var offset: Duration
        get() = shift.get()
        set(value) {
            require(!value.isNegative && value <= MAX_OFFSET) { "the offset must be between 0 and $MAX_OFFSET" }
            shift.set(value)
        }

    override fun getZone(): ZoneId = base.zone

    /** The same driven clock in [zone]: it shares the offset. */
    override fun withZone(zone: ZoneId): Clock = OffsetClock(base.withZone(zone), shift)

    override fun instant(): Instant = base.instant().plus(shift.get())

    companion object {
        /** 400 days: beyond the 12 months of the private log and of the audit trail (M2-23). */
        val MAX_OFFSET: Duration = Duration.ofDays(400)
    }
}

/** The driven clock as the e2e reads it. */
data class TestClockView(
    val now: Instant,
    val offsetSeconds: Long,
)

/**
 * The driven clock once set, and what the pass of the hourly job run at [now] did (M2-23 spec, section 2): every counter
 * of the line `retention.pass` by its label, then `skipped` and `failedSteps`. Numbers only.
 */
data class TestClockMove(
    val now: Instant,
    val offsetSeconds: Long,
    val pass: Map<String, Int>,
)

/** A new offset of the driven clock, in seconds. */
data class TestClockRequest(
    val offsetSeconds: Long? = null,
)

/**
 * The driven clock of the e2e (M2-20 spec, section 8): created in the e2e environment only, hidden from the OpenAPI
 * document, under the internal routes, which the internal token guards (M2-18-M2-19 spec, section 7.1).
 */
@Hidden
@RestController
@RequestMapping("/api/v1/internal/test-clock")
@ConditionalOnProperty(name = ["janaza.environment"], havingValue = "e2e")
class TestClockController(
    private val clock: OffsetClock,
    private val retention: RetentionPass,
) {
    @GetMapping
    fun read(): TestClockView = TestClockView(clock.instant(), clock.offset.seconds)

    /**
     * Sets the offset, from 0 to 400 days in seconds (400 outside these bounds), then runs one pass of the hourly job at the
     * new time, synchronously, and returns its counters (M2-23 spec, section 2; lead's decision of 2026-11-02): the e2e
     * neither polls nor waits, and no pass in the background purges rows during the other projects. The same offset again
     * runs a pass without moving time. The pass is the scheduled one's, with its advisory lock, one pass at a time.
     */
    @PutMapping
    fun move(
        @RequestBody request: TestClockRequest,
    ): TestClockMove {
        val seconds = request.offsetSeconds
        if (seconds == null || seconds !in 0..OffsetClock.MAX_OFFSET.seconds) {
            throw InvalidParameterException("offsetSeconds", "must be between 0 and ${OffsetClock.MAX_OFFSET.seconds}")
        }
        clock.offset = Duration.ofSeconds(seconds)
        LoggerFactory.getLogger(TestClockController::class.java).info("test clock offset set to {} s", seconds)
        val now = clock.instant()
        val pass = retention.runPass(now)
        val counters =
            pass.counts.mapKeys { (counter, _) -> counter.label } + mapOf("skipped" to pass.skipped, "failedSteps" to pass.failedSteps)
        return TestClockMove(now, seconds, counters)
    }
}
