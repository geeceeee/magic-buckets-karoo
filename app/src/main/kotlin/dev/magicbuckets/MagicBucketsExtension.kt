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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class MagicBucketsExtension : KarooExtension("magic-buckets", BuildConfigVersion.NAME) {
    private lateinit var karoo: KarooSystemService
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val wake = Channel<Unit>(Channel.CONFLATED)

    override val types: List<DataTypeImpl> by lazy {
        listOf(BucketsDataType(extension) { wake.trySend(Unit) })
    }

    override fun onCreate() {
        super.onCreate()
        // The earlier personal-key version kept a Xert key and secret here; remove them.
        deleteSharedPreferences("simple_mb")
        TargetsRepository.load(this)
        karoo = KarooSystemService(this)
        karoo.connect { connected -> if (connected) wake.trySend(Unit) }
        LiveXss.start(this, karoo)
        scope.launch { refreshLoop() }
    }

    override fun onDestroy() {
        scope.cancel()
        LiveXss.stop(karoo)
        karoo.disconnect()
        super.onDestroy()
    }

    /**
     * Keeps today's targets fresh: fetches when they're from an earlier day or
     * more than [REFRESH_MS] old, checks again every few minutes, and retries
     * sooner after a failure. Well inside Xert's limit of 60 requests a minute.
     */
    private suspend fun refreshLoop() {
        var retryAfter = CHECK_MS
        while (scope.isActive) {
            withTimeoutOrNull(retryAfter) { wake.receive() }
            retryAfter = CHECK_MS
            val st = TargetsRepository.state.value
            if (!XertClient.configured || !st.signedIn || !karoo.connected) {
                TargetsRepository.load(this)
                continue
            }
            val now = System.currentTimeMillis()
            val age = now - TargetsRepository.lastFetchedAt(this)
            // Also fetch if there's no signature yet (Xert's engine needs it).
            val haveSig = Settings(this).signature != null
            if (st.forToday && st.day != null && haveSig && age < REFRESH_MS) continue
            // After a failed try, don't try again on every page swipe: wait RETRY_MS.
            if (now - TargetsRepository.lastAttemptAt < RETRY_MS) continue
            if (TargetsRepository.refresh(this, karoo) != null) retryAfter = RETRY_MS
            delay(1000)
        }
    }

    private companion object {
        const val REFRESH_MS = 30 * 60 * 1000L
        const val CHECK_MS = 5 * 60 * 1000L
        const val RETRY_MS = 2 * 60 * 1000L
    }
}

/** Kept separate so the extension version matches versionName in one place. */
object BuildConfigVersion {
    const val NAME = "0.7.0"
}
