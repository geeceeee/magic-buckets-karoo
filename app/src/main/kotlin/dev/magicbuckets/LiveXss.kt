package dev.magicbuckets

import android.content.Context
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
    /** XSS this ride from Xert's engine (or the last ride, until Xert counts it). */
    val xss: Xss = Xss(),
    val recording: Boolean = false,
    /** True when Xert's engine is running for this ride. */
    val live: Boolean = false,
)

/**
 * This ride's Magic Buckets, from Xert's engine. Runs inside the extension service.
 *
 * - Counts only while the Karoo is recording (not paused, not before the start).
 * - A new ride starts from zero. After it ends, its numbers stay on top of
 *   Xert's "completed" until Xert counts the uploaded ride (completed goes up)
 *   or the day changes, so a ride is never counted twice.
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
                    // A new ride: start from zero.
                    s.rideOpen = true
                    s.rideDate = LocalDate.now()
                    s.completedAtRideStart = s.day?.completed?.total ?: 0.0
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
                }
                s.rideOpen = false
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
        // The engine wants one reading per second.
        val sec = System.currentTimeMillis() / 1000
        if (sec == lastSecond) return
        lastSecond = sec
        e.push(sec, watts.coerceAtLeast(0.0))
        save(force = false)
        publish()
    }

    /**
     * New targets from Xert. Once Xert has counted the last ride (its
     * "completed" went up) or it's a new day, that ride's numbers are dropped
     * so they aren't added on top a second time.
     */
    @Synchronized
    fun targetsArrived(day: DayTargets) {
        val s = settings ?: return
        if (s.rideOpen) {
            // Xert can't have counted a ride that's still going, so whatever it
            // says is completed now is the right starting point for this one.
            // (The targets saved when the ride started may have been older,
            // e.g. before Xert counted an earlier ride; keeping that lower
            // figure would make this ride look counted as soon as it ended.)
            s.completedAtRideStart = day.completed.total
            return
        }
        if (carried.total <= 0.0) return
        val counted = day.completed.total > s.completedAtRideStart + 0.05
        val oldRide = s.rideDate != null && s.rideDate!!.isBefore(LocalDate.now())
        if (counted || oldRide) {
            carried = Xss()
            s.rideXss = Xss()
            publish()
        }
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
        _state.value = LiveXssState(current(), recording, live = engine != null)
    }

    private fun save(force: Boolean) {
        val now = System.currentTimeMillis()
        if (!force && now - lastSavedAt < 15_000) return
        lastSavedAt = now
        settings?.rideXss = current()
    }
}
