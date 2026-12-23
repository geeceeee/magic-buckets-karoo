package dev.magicbuckets

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class RideLedgerTest {
    private val today = LocalDate.of(2026, 12, 23)
    private fun ride(low: Double, date: LocalDate = today) = FinishedRide(Xss(low = low), date)
    private val first = ride(60.0)
    private val second = ride(50.0)

    private fun left(rides: List<FinishedRide>, seen: Double, completed: Double, seenDate: LocalDate? = today) =
        RideLedger.uncounted(rides, seen, seenDate, completed, today)

    @Test fun nothingNewKeepsEverything() = assertEquals(listOf(first), left(listOf(first), 0.0, 0.0))

    @Test fun countedRideIsDropped() = assertEquals(emptyList<FinishedRide>(), left(listOf(first), 20.0, 80.4))

    /** Xert counted the first ride while the second was under way. */
    @Test fun secondRideSurvivesTheFirstBeingCounted() =
        assertEquals(listOf(second), left(listOf(first, second), 0.0, 60.3))

    @Test fun ridesCanBeCountedInAnyOrderOrTogether() {
        assertEquals(listOf(first), left(listOf(first, second), 0.0, 49.0))
        assertEquals(emptyList<FinishedRide>(), left(listOf(first, second), 0.0, 111.0))
    }

    @Test fun aSmallOtherActivityDropsNothing() = assertEquals(listOf(first), left(listOf(first), 0.0, 12.0))

    @Test fun yesterdaysTotalIsNotTheStartingPoint() =
        assertEquals(emptyList<FinishedRide>(), left(listOf(first), 100.0, 60.0, seenDate = today.minusDays(1)))

    @Test fun yesterdaysRidesNoLongerMatter() =
        assertEquals(listOf(second), left(listOf(ride(60.0, today.minusDays(1)), second), 0.0, 0.0))
}
