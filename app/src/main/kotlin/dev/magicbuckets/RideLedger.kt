package dev.magicbuckets

import java.time.LocalDate
import kotlin.math.abs

/** A ride that has ended but that Xert hasn't counted yet; [date] is the day it started. */
data class FinishedRide(val xss: Xss, val date: LocalDate)

/** Works out which finished rides Xert has counted, so none is shown twice or lost. */
object RideLedger {
    /**
     * The rides still to be counted after Xert reports [completed] XSS for [date].
     *
     * The rise since the last report ([seen], for [seenDate]) is whatever Xert
     * has counted in between. The rides whose XSS adds up closest to that rise
     * are taken as counted. None are when the rise is nearer to nothing than to
     * any ride, e.g. a short walk. Rides from before [date] no longer matter.
     */
    fun uncounted(
        rides: List<FinishedRide>,
        seen: Double,
        seenDate: LocalDate?,
        completed: Double,
        date: LocalDate,
    ): List<FinishedRide> {
        val left = rides.filter { !it.date.isBefore(date) }.takeLast(MAX_RIDES)
        // Xert's completed total starts again from zero each day.
        val rise = completed - if (seenDate == date) seen else 0.0
        if (rise <= 0.05 || left.isEmpty()) return left
        var best = 0
        var bestGap = rise
        for (set in 1 until (1 shl left.size)) {
            val sum = left.indices.sumOf { i -> if (set and (1 shl i) != 0) left[i].xss.total else 0.0 }
            val gap = abs(sum - rise)
            if (gap < bestGap) { best = set; bestGap = gap }
        }
        return left.filterIndexed { i, _ -> best and (1 shl i) == 0 }
    }

    private const val MAX_RIDES = 8
}
