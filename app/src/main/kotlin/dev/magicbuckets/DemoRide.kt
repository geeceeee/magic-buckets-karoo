package dev.magicbuckets

/**
 * Sample ride for the field picker and the preview screen.
 * Targets are Low 40 / High 10 / Peak 2.5; over [LOOP_SECONDS] the buckets fill
 * to 44 / 15 / 2.7, so High fills first, then Low and Peak, then all show ticks.
 * The ride then holds for a few seconds and starts again.
 */
object DemoRide {
    const val LOOP_SECONDS = 120
    private const val HOLD_SECONDS = 10

    private const val LOW_T = 40.0
    private const val HIGH_T = 10.0
    private const val PEAK_T = 2.5

    fun at(progress: Double): BucketState {
        val f = progress.coerceIn(0.0, 1.0)
        return BucketState(
            low = Bucket(LOW_T, 44.0 * f),
            high = Bucket(HIGH_T, 15.0 * f),
            peak = Bucket(PEAK_T, 2.7 * f),
        )
    }

    /** State for the given number of seconds since the field started. */
    fun atSecond(second: Long): BucketState {
        val cycle = LOOP_SECONDS + HOLD_SECONDS
        val s = (second % cycle).toDouble()
        return at(s / LOOP_SECONDS)
    }

    /** Mid-ride state shown in the Karoo's field picker. */
    val preview: BucketState get() = at(0.7)
}
