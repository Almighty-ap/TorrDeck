package io.github.almightymutsum1.torrdeck.e2e.harness

import java.time.Instant
import java.util.concurrent.atomic.AtomicReference

/**
 * Deterministic controllable clock for testing endpoint cooldowns, speed history coalescing,
 * and polling/widget snapshot throttling without wall-clock flakiness.
 */
class FakeClock(
    initial: Instant = Instant.ofEpochSecond(1_760_000_000L)
) {
    private val initialInstant = initial
    private val current = AtomicReference(initial)

    val now: Instant
        get() = current.get()

    operator fun invoke(): Instant = current.get()

    fun advanceMillis(millis: Long): Instant {
        val next = current.updateAndGet { it.plusMillis(millis) }
        return next
    }

    fun advanceSeconds(seconds: Double): Instant {
        val millis = (seconds * 1000.0).toLong()
        return advanceMillis(millis)
    }

    fun set(instant: Instant) {
        current.set(instant)
    }

    fun reset(to: Instant = initialInstant) {
        current.set(to)
    }
}
