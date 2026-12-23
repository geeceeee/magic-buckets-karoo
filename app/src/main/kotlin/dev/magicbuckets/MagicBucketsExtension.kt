package dev.magicbuckets

import io.hammerhead.karooext.KarooSystemService
import io.hammerhead.karooext.extension.DataTypeImpl
import io.hammerhead.karooext.extension.KarooExtension
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class MagicBucketsExtension : KarooExtension("magic-buckets", BuildConfig.VERSION_NAME) {
    private lateinit var karoo: KarooSystemService
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val wake = Channel<Unit>(Channel.CONFLATED)
    /**
     * Fetch fresh targets even if the saved ones are recent: set when the
     * extension starts (the Karoo was turned on) and when a ride starts, like
     * Xert's EBC app, which fetches when opened and at ride start.
     */
    @Volatile private var forceFetch = true
    private var forcedTries = 0
    /**
     * Set once targets (and an engine licence) have been fetched during this ride. The regular checks
     * then wait until the ride ends: renewing the Xert sign-in on patchy phone
     * coverage can lose it.
     */
    @Volatile private var fetchedThisRide = false

    override val types: List<DataTypeImpl> by lazy {
        listOf(BucketsDataType(extension) { wake.trySend(Unit) })
    }

    override fun onCreate() {
        super.onCreate()
        // The earlier personal-key version kept a Xert key and secret here; remove them.
        deleteSharedPreferences("simple_mb")
        TargetsRepository.load(this)
        // The app's context, so the connection can outlive the service (see onDestroy).
        karoo = KarooSystemService(applicationContext)
        karoo.connect { connected -> if (connected) wake.trySend(Unit) }
        LiveXss.start(this, karoo) {
            forceFetch = true
            forcedTries = 0
            fetchedThisRide = false
            wake.trySend(Unit)
        }
        scope.launch { refreshLoop() }
    }

    override fun onDestroy() {
        LiveXss.stop(karoo)
        // A sign-in renewal under way finishes first: it needs the connection for Xert's reply.
        val work = scope.coroutineContext.job
        scope.cancel()
        work.invokeOnCompletion { karoo.disconnect() }
        super.onDestroy()
    }

    /**
     * Keeps today's targets fresh: fetches when the Karoo starts and when a ride starts, when they're
     * from an earlier day or more than [REFRESH_MS] old, checks again every few
     * minutes, and retries sooner after a failure. During a ride, one successful
     * fetch is enough. Well inside Xert's limit of 60 requests a minute.
     */
    private suspend fun refreshLoop() {
        var retryAfter = CHECK_MS
        while (scope.isActive) {
            withTimeoutOrNull(retryAfter) { wake.receive() }
            retryAfter = CHECK_MS
            TargetsRepository.checkDay(this)
            val st = TargetsRepository.state.value
            if (!XertClient.configured || !st.signedIn || !karoo.connected) {
                TargetsRepository.load(this)
                continue
            }
            val now = System.currentTimeMillis()
            val saved = Settings(this)
            val haveSig = saved.signature != null
            val riding = saved.rideOpen
            val fetch = shouldFetch(
                forced = forceFetch,
                forToday = st.forToday && st.day != null,
                haveSignature = haveSig,
                fetchedThisRide = riding && fetchedThisRide,
                ageMs = now - TargetsRepository.lastFetchedAt(this),
                sinceLastAttemptMs = now - TargetsRepository.lastAttemptAt,
            )
            if (!fetch) continue
            val problem = TargetsRepository.refresh(this, karoo)
            // Without an engine licence there's no live fill, so that needs
            // retrying too, even though the targets arrived.
            if (problem == null && saved.licenceSettled) {
                if (riding) fetchedThisRide = true
                forceFetch = false
                forcedTries = 0
            } else {
                retryAfter = RETRY_MS
                // Give a start-up or ride-start fetch a few tries, then fall back
                // to the usual schedule rather than retrying all ride without internet.
                if (forceFetch && ++forcedTries >= FORCED_TRIES) {
                    forceFetch = false
                    forcedTries = 0
                }
            }
            delay(1000)
        }
    }

    companion object {
        /**
         * Whether to ask Xert for targets now: when the Karoo has just started
         * or a ride has just started ([forced], so it begins with Xert's latest), when the saved targets are from an
         * earlier day or over [REFRESH_MS] old (unless already fetched during
         * the ride under way), or when there's no signature yet
         * (Xert's engine needs it). Never within [RETRY_MS] of the last try, so
         * a failure isn't retried on every page swipe; a forced fetch then
         * waits for the next check.
         */
        fun shouldFetch(
            forced: Boolean,
            forToday: Boolean,
            haveSignature: Boolean,
            fetchedThisRide: Boolean,
            ageMs: Long,
            sinceLastAttemptMs: Long,
        ): Boolean {
            if (sinceLastAttemptMs < RETRY_MS) return false
            return forced || !forToday || !haveSignature || (ageMs >= REFRESH_MS && !fetchedThisRide)
        }

        const val REFRESH_MS = 30 * 60 * 1000L
        private const val CHECK_MS = 5 * 60 * 1000L
        const val RETRY_MS = 2 * 60 * 1000L
        private const val FORCED_TRIES = 3
    }
}
