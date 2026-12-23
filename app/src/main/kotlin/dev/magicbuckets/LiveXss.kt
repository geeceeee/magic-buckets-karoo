package dev.magicbuckets

import android.content.Context
import android.os.SystemClock
import io.hammerhead.karooext.KarooSystemService
import io.hammerhead.karooext.models.DataType
import io.hammerhead.karooext.models.OnStreamState
import io.hammerhead.karooext.models.RideState
import io.hammerhead.karooext.models.StreamState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.LocalDate

data class LiveXssState(
    /** XSS to add to Xert's "completed": this ride, and finished ones Xert hasn't counted yet. */
    val xss: Xss = Xss(),
    /** XSS in this ride alone (or the last one, between rides). */
    val ride: Xss = Xss(),
    /** True from the start of a ride to its end, including pauses. */
    val rideOpen: Boolean = false,
    val recording: Boolean = false,
    /** True when Xert's engine is running for this ride. */
    val live: Boolean = false,
)

/**
 * This ride's Magic Buckets, from Xert's engine. Runs inside the extension service.
 *
 * - Counts only while the Karoo is recording (not paused, not before the start).
 * - A new ride starts from zero. After it ends, its numbers stay on top of
 *   Xert's "completed" until Xert counts the uploaded ride (see [RideLedger])
 *   or the day changes, even if another ride starts meanwhile.
 * - Without Xert's engine nothing is added: the field shows Xert's targets and
 *   what Xert has already counted today.
 * - Saves progress every 15 s so an app restart mid-ride keeps what was done.
 */
object LiveXss {
    private val _state = MutableStateFlow(LiveXssState())
    val state: StateFlow<LiveXssState> = _state.asStateFlow()

    private var settings: Settings? = null
    private var engine: RideEngine? = null
    /** XSS from before the engine (re)started this ride, e.g. after an app restart. */
    private var carried = Xss()
    /** Rides that have ended but that Xert hasn't counted yet. */
    private var finished = emptyList<FinishedRide>()
    private var recording = false
    private var lastSecond = 0L
    private var lastSavedAt = 0L
    private val consumers = mutableListOf<String>()
    private var onRideStart: () -> Unit = {}

    /** [onRideStart] runs when a new ride starts recording, so fresh targets can be fetched. */
    @Synchronized
    fun start(context: Context, karoo: KarooSystemService, onRideStart: () -> Unit = {}) {
        val s = Settings(context)
        settings = s
        this.onRideStart = onRideStart
        carried = s.rideXss
        finished = s.finishedRides
        publish()
        consumers += karoo.addConsumer<RideState> { rs -> onRideState(rs) }
        consumers += karoo.addConsumer(OnStreamState.StartStreaming(DataType.Type.POWER)) { e: OnStreamState ->
            onPower(e.state)
        }
    }

    @Synchronized
    fun stop(karoo: KarooSystemService) {
        consumers.forEach { karoo.removeConsumer(it) }
        consumers.clear()
        save(force = true)
        closeEngine()
    }

    private fun current(): Xss = carried + (engine?.metrics()?.xss ?: Xss())

    @Synchronized
    private fun onRideState(rs: RideState) {
        val s = settings ?: return
        when (rs) {
            is RideState.Recording -> {
                if (!s.rideOpen) {
                    // A new ride: start from zero, and keep today's earlier rides.
                    val today = LocalDate.now()
                    finished = finished.filter { !it.date.isBefore(today) }
                    s.finishedRides = finished
                    s.rideOpen = true
                    s.rideDate = today
                    closeEngine()
                    carried = Xss()
                    s.rideXss = Xss()
                    onRideStart()
                }
                recording = true
                if (engine == null) engine = XertEngine.create(s)
            }
            is RideState.Paused -> recording = false
            is RideState.Idle -> {
                recording = false
                if (s.rideOpen) {
                    carried = current()
                    closeEngine()
                    if (carried.total > 0.0) finished = finished + FinishedRide(carried, s.rideDate ?: LocalDate.now())
                    s.endRide(finished)
                }
            }
            else -> Unit
        }
        save(force = true)
        publish()
    }

    @Synchronized
    private fun onPower(st: StreamState) {
        if (!recording) return
        val e = engine ?: return
        val watts = (st as? StreamState.Streaming)?.dataPoint?.singleValue ?: return
        if (watts.isNaN()) return
        // The engine wants one reading per second, always moving forward, so use
        // time since the Karoo started: its clock can be corrected mid-ride.
        val sec = SystemClock.elapsedRealtime() / 1000
        if (sec == lastSecond) return
        lastSecond = sec
        e.push(sec, watts.coerceAtLeast(0.0))
        save(force = false)
        publish()
    }

    /**
     * New targets from Xert, for today. Finished rides that Xert has now counted
     * are dropped, so they aren't added on top a second time. A ride that's
     * still going can't have been counted. [saved] is used when the extension
     * isn't running and only the setup screen is open.
     */
    @Synchronized
    fun targetsArrived(day: DayTargets, saved: Settings) {
        val s = settings ?: saved.also { finished = it.finishedRides }
        if (!day.completedKnown) return
        val today = LocalDate.now()
        val total = day.completed.total
        finished = RideLedger.uncounted(finished, s.completedSeen, s.completedSeenDate, total, today)
        s.finishedRides = finished
        s.saveCompletedSeen(total, today)
        if (settings != null) publish()
    }

    /** The rider signed out: forget finished rides, keep the one that's going. */
    @Synchronized
    fun forgetFinished() {
        finished = emptyList()
        if (settings?.rideOpen != true) carried = Xss()
        publish()
    }

    /** A licence arrived: start the engine if a ride is already under way. */
    @Synchronized
    fun licenceChanged() {
        val s = settings ?: return
        if (recording && engine == null) {
            engine = XertEngine.create(s)
            publish()
        }
    }

    private fun closeEngine() {
        engine?.close()
        engine = null
    }

    private fun publish() {
        val open = settings?.rideOpen ?: false
        _state.value = LiveXssState(
            xss = finished.fold(if (open) current() else Xss()) { sum, r -> sum + r.xss },
            ride = current(),
            rideOpen = open,
            recording = recording,
            live = engine != null,
        )
    }

    private fun save(force: Boolean) {
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastSavedAt < 15_000) return
        lastSavedAt = now
        settings?.rideXss = current()
    }
}
