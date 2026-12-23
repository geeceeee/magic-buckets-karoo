package dev.magicbuckets

import dev.magicbuckets.MagicBucketsExtension.Companion.REFRESH_MS
import dev.magicbuckets.MagicBucketsExtension.Companion.RETRY_MS
import dev.magicbuckets.MagicBucketsExtension.Companion.shouldFetch
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShouldFetchTest {
    private val minute = 60_000L

    private fun fetch(
        forced: Boolean = false,
        forToday: Boolean = true,
        haveSignature: Boolean = true,
        fetchedThisRide: Boolean = false,
        ageMs: Long = 5 * minute,
        sinceLastAttemptMs: Long = 10 * minute,
    ) = shouldFetch(forced, forToday, haveSignature, fetchedThisRide, ageMs, sinceLastAttemptMs)

    @Test fun recentTargetsForTodayAreKept() = assertFalse(fetch())

    @Test fun forcedFetchHappensEvenWhenRecent() = assertTrue(fetch(forced = true))

    @Test fun newDayFetches() = assertTrue(fetch(forToday = false))

    @Test fun oldTargetsFetch() = assertTrue(fetch(ageMs = REFRESH_MS))

    @Test fun oldTargetsWaitOnceFetchedThisRide() {
        assertFalse(fetch(ageMs = 3 * REFRESH_MS, fetchedThisRide = true))
        assertTrue(fetch(forToday = false, fetchedThisRide = true))
    }

    @Test fun missingSignatureFetches() = assertTrue(fetch(haveSignature = false))

    @Test fun noRetryRightAfterAnAttempt() {
        assertFalse(fetch(forced = true, sinceLastAttemptMs = RETRY_MS - 1))
        assertFalse(fetch(forToday = false, sinceLastAttemptMs = 30_000L))
        assertTrue(fetch(forced = true, sinceLastAttemptMs = RETRY_MS))
    }
}
