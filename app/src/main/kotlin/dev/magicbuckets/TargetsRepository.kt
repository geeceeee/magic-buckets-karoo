package dev.magicbuckets

import android.content.Context
import io.hammerhead.karooext.KarooSystemService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalDate

/** What the field should show about today's targets. */
data class TargetsState(
    val signedIn: Boolean,
    /** Last targets fetched, possibly from an earlier day; null if never fetched. */
    val day: DayTargets?,
    val forToday: Boolean,
    val fetching: Boolean = false,
    /** Last problem, if the most recent fetch failed. */
    val problem: String? = null,
)

/**
 * Single source of today's targets for the field and the sign-in screen
 * (both run in the same app process, so they share this). Also keeps Xert's
 * engine licence topped up while online.
 */
object TargetsRepository {
    private val _state = MutableStateFlow(TargetsState(signedIn = false, day = null, forToday = false))
    val state: StateFlow<TargetsState> = _state.asStateFlow()
    private val lock = Mutex()

    /** Loads whatever is saved, without going online. */
    fun load(context: Context) {
        val s = Settings(context)
        _state.value = TargetsState(signedIn = s.signedIn, day = s.day, forToday = s.targetsDate == LocalDate.now())
    }

    fun lastFetchedAt(context: Context): Long = Settings(context).targetsFetchedAt

    /** When the last fetch was tried, successful or not (epoch ms, this app run only). */
    @Volatile
    var lastAttemptAt: Long = 0L
        private set

    /** Fetches today's targets from Xert. Returns the problem message, or null if it worked. */
    suspend fun refresh(context: Context, karoo: KarooSystemService): String? = lock.withLock {
        val s = Settings(context)
        load(context)
        if (!s.signedIn) return "Not signed in to Xert"
        lastAttemptAt = System.currentTimeMillis()
        _state.value = _state.value.copy(fetching = true)
        val client = XertClient(karoo, s)
        return try {
            val (day, sig) = client.fetchToday()
            s.day = day
            if (sig != null) s.signature = sig
            s.targetsDate = LocalDate.now()
            s.targetsFetchedAt = System.currentTimeMillis()
            LiveXss.targetsArrived(day)
            _state.value = TargetsState(signedIn = true, day = day, forToday = true)
            topUpLicence(client, s)
            null
        } catch (e: XertException) {
            if (e.signedOut) load(context)
            _state.value = _state.value.copy(fetching = false, problem = e.message, signedIn = s.signedIn)
            e.message
        }
    }

    /** Asks for a new engine licence when there's none or a week or less is left (Xert's advice). */
    private suspend fun topUpLicence(client: XertClient, s: Settings) {
        val now = System.currentTimeMillis()
        val lic = s.licence
        val due = lic == null || lic.expiresAt - now < 7 * DAY
        // When Xert hasn't enabled the engine yet, only ask again once an hour.
        if (!due || (s.engineNotEnabled && now - s.licenceCheckedAt < HOUR)) return
        runCatching { client.fetchLicence() }.onSuccess { l ->
            s.licenceCheckedAt = now
            s.engineNotEnabled = l == null
            if (l != null) {
                s.licence = l
                LiveXss.licenceChanged()
            }
        }
    }

    private const val HOUR = 60 * 60 * 1000L
    private const val DAY = 24 * HOUR
}
