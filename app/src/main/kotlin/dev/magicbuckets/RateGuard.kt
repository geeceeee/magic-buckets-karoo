package dev.magicbuckets

/**
 * Every request to Xert passes through here, so Magic Buckets stays far inside
 * Xert's limits for a client key (60 requests a minute, 1,000 an hour;
 * see https://www.xertonline.com/API.html, "Rate limits").
 *
 * Normal use is about 2 requests an hour (a training-info call every 30
 * minutes; the 7-day token is reused). The caps below are a safety net for
 * bugs or a rider tapping Refresh repeatedly:
 *  - at most [PER_MINUTE] requests in any minute and [PER_HOUR] in any hour;
 *  - after Xert answers 429 (too many requests), nothing until its Retry-After time.
 *
 * The limits are per Xert account, so they're shared with anything else using
 * the same key (e.g. the Xert MCP on your Mac); these caps leave nearly all of it free.
 */
object RateGuard {
    const val PER_MINUTE = 6
    const val PER_HOUR = 30

    private val times = ArrayDeque<Long>()
    private var blockedUntil = 0L

    /** Records a request about to be sent, or returns how many seconds to wait first. */
    @Synchronized
    fun tryAcquire(now: Long = System.currentTimeMillis()): Long? {
        if (now < blockedUntil) return (blockedUntil - now + 999) / 1000
        while (times.isNotEmpty() && now - times.first() >= HOUR) times.removeFirst()
        val lastMinute = times.count { now - it < MINUTE }
        if (lastMinute >= PER_MINUTE) {
            val oldest = times.filter { now - it < MINUTE }.min()
            return (oldest + MINUTE - now + 999) / 1000
        }
        if (times.size >= PER_HOUR) return (times.first() + HOUR - now + 999) / 1000
        times.addLast(now)
        return null
    }

    /** Xert said 429: stop until the Retry-After time (at least a minute). */
    @Synchronized
    fun rateLimited(retryAfterSeconds: Long?, now: Long = System.currentTimeMillis()) {
        val wait = (retryAfterSeconds ?: 60L).coerceIn(60L, 3600L) * 1000L
        blockedUntil = maxOf(blockedUntil, now + wait)
    }

    @Synchronized
    fun reset() {
        times.clear()
        blockedUntil = 0L
    }

    private const val MINUTE = 60_000L
    private const val HOUR = 3_600_000L
}
