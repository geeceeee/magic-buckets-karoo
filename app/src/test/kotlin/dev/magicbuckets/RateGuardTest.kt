package dev.magicbuckets

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Checks Magic Buckets can never exceed Xert's limits (60/min, 1,000/hour per key). */
class RateGuardTest {
    @Before fun reset() = RateGuard.reset()

    @Test fun capsRequestsPerMinute() {
        val t0 = 1_000_000L
        repeat(RateGuard.PER_MINUTE) { assertNull(RateGuard.tryAcquire(t0 + it)) }
        assertNotNull("7th request in a minute is refused", RateGuard.tryAcquire(t0 + 100))
        assertNull("allowed again a minute later", RateGuard.tryAcquire(t0 + 60_001))
    }

    @Test fun hammeringForAnHourStaysFarBelowXertLimits() {
        // Try a request every second for 3 hours (far more than the app ever would).
        val t0 = 5_000_000L
        val sent = mutableListOf<Long>()
        for (s in 0 until 3 * 3600) {
            val now = t0 + s * 1000L
            if (RateGuard.tryAcquire(now) == null) sent += now
        }
        // Worst minute and worst hour, checked over every window.
        val worstMinute = sent.maxOf { start -> sent.count { it in start until start + 60_000 } }
        val worstHour = sent.maxOf { start -> sent.count { it in start until start + 3_600_000 } }
        println("  worst minute: $worstMinute requests (Xert allows 60); worst hour: $worstHour (Xert allows 1,000)")
        assertTrue(worstMinute <= RateGuard.PER_MINUTE)
        assertTrue(worstHour <= RateGuard.PER_HOUR)
    }

    @Test fun respectsRetryAfterFrom429() {
        val t0 = 9_000_000L
        RateGuard.rateLimited(120, t0)
        assertEquals(120L, RateGuard.tryAcquire(t0))
        assertNotNull(RateGuard.tryAcquire(t0 + 119_000))
        assertNull(RateGuard.tryAcquire(t0 + 120_001))
    }
}
