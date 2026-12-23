package dev.magicbuckets

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/** XSS split the way Xert's Magic Buckets are. */
data class Xss(val low: Double = 0.0, val high: Double = 0.0, val peak: Double = 0.0) {
    val total: Double get() = low + high + peak
    operator fun plus(o: Xss) = Xss(low + o.low, high + o.high, peak + o.peak)
}

/** A rider's Xert fitness signature (what Xert's engine needs to start). */
data class Signature(
    /** Threshold power, W (Xert's "ftp"). */
    val tp: Double,
    /** High intensity energy, kJ. */
    val hieKj: Double,
    /** Peak power, W. */
    val pp: Double,
) {
    val valid: Boolean get() = tp > 50 && pp > tp && hieKj > 0
}

/** Today's Magic Buckets from Xert: the day's targets and what's already been done. */
data class DayTargets(
    val daily: Xss,
    val completed: Xss,
    val remaining: Xss,
    /** False when Xert didn't say what's completed, so [completed] is only a placeholder. */
    val completedKnown: Boolean = true,
)

/** Xert's licence for its ride engine, which works offline until it expires. */
data class EngineLicence(val licence: String, val expiresAt: Long)

/**
 * Everything Magic Buckets Data Field remembers, in the app's private storage
 * on the Karoo (other apps can't read it): the rider's Xert sign-in tokens,
 * the last targets fetched so the field works offline, and the current ride.
 * No password, key or secret is ever stored.
 */
class Settings(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences("magic_buckets", Context.MODE_PRIVATE)

    // ---- Xert sign-in ---------------------------------------------------------

    /** Lets the app get new access tokens without the rider signing in again. */
    val refreshToken: String? get() = prefs.getString(REFRESH, null)

    val accessToken: String? get() = prefs.getString(ACCESS, null)

    /** When the access token stops working, epoch ms. */
    val accessExpiresAt: Long get() = prefs.getLong(ACCESS_EXPIRES, 0L)

    /**
     * How many times in a row Xert has refused to renew the sign-in. At
     * [MAX_REFUSALS] the rider has to sign in again; targets, signature, licence
     * and the current ride are all kept, so the field carries on until then.
     */
    var refusals: Int
        get() = prefs.getInt(REFUSALS, 0)
        set(v) = prefs.edit().putInt(REFUSALS, v).apply()

    val signedIn: Boolean get() = !refreshToken.isNullOrBlank() && refusals < MAX_REFUSALS

    /**
     * Saves new tokens in one go, on disk before returning: Xert has already
     * cancelled the old refresh token, so losing the new one means signing in again.
     */
    fun saveTokens(access: String, expiresAt: Long, refresh: String?) {
        val e = prefs.edit().putString(ACCESS, access).putLong(ACCESS_EXPIRES, expiresAt).remove(REFUSALS)
        if (refresh != null) e.putString(REFRESH, refresh)
        e.commit()
    }

    // ---- Targets ---------------------------------------------------------------

    var day: DayTargets?
        get() {
            val d = xss(D_DAILY) ?: return null
            return DayTargets(d, xss(D_DONE) ?: Xss(), xss(D_LEFT) ?: d)
        }
        set(v) {
            val e = prefs.edit()
            if (v == null) listOf(D_DAILY, D_DONE, D_LEFT).forEach { removeXss(e, it) }
            else { putXss(e, D_DAILY, v.daily); putXss(e, D_DONE, v.completed); putXss(e, D_LEFT, v.remaining) }
            e.apply()
        }

    /** Local date the targets are for, e.g. 2026-12-06. */
    var targetsDate: LocalDate?
        get() = prefs.getString(T_DATE, null)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        set(v) = prefs.edit().putString(T_DATE, v?.toString()).apply()

    var targetsFetchedAt: Long
        get() = prefs.getLong(T_FETCHED, 0L)
        set(v) = prefs.edit().putLong(T_FETCHED, v).apply()

    var signature: Signature?
        get() {
            if (!prefs.contains(SIG_TP)) return null
            return Signature(
                prefs.getFloat(SIG_TP, 0f).toDouble(),
                prefs.getFloat(SIG_HIE, 0f).toDouble(),
                prefs.getFloat(SIG_PP, 0f).toDouble(),
            ).takeIf { it.valid }
        }
        set(v) {
            val e = prefs.edit()
            if (v == null) e.remove(SIG_TP).remove(SIG_HIE).remove(SIG_PP)
            else e.putFloat(SIG_TP, v.tp.toFloat()).putFloat(SIG_HIE, v.hieKj.toFloat()).putFloat(SIG_PP, v.pp.toFloat())
            e.apply()
        }

    // ---- Engine licence --------------------------------------------------------

    var licence: EngineLicence?
        get() {
            val l = prefs.getString(LIC, null) ?: return null
            return EngineLicence(l, prefs.getLong(LIC_EXPIRES, 0L))
        }
        set(v) {
            val e = prefs.edit()
            if (v == null) e.remove(LIC).remove(LIC_EXPIRES) else e.putString(LIC, v.licence).putLong(LIC_EXPIRES, v.expiresAt)
            e.apply()
        }

    /** True once Xert has said this app isn't enabled for the engine yet (403). */
    var engineNotEnabled: Boolean
        get() = prefs.getBoolean(ENGINE_OFF, false)
        set(v) = prefs.edit().putBoolean(ENGINE_OFF, v).apply()

    var licenceCheckedAt: Long
        get() = prefs.getLong(LIC_CHECKED, 0L)
        set(v) = prefs.edit().putLong(LIC_CHECKED, v).apply()

    /** Whether there's nothing more to ask Xert about the engine for now: a working licence, or a clear no. */
    val licenceSettled: Boolean
        get() = engineNotEnabled || (licence?.let { it.expiresAt > System.currentTimeMillis() } ?: false)

    /** Whether anything from Xert is saved, so the rider can delete it even after Xert ended the sign-in. */
    val hasXertData: Boolean
        get() = refreshToken != null || day != null || signature != null || licence != null

    // ---- Current ride ----------------------------------------------------------

    /** XSS so far in the current (or last) ride, so it survives the app restarting mid-ride. */
    var rideXss: Xss
        get() = xss(RIDE) ?: Xss()
        set(v) = prefs.edit().also { putXss(it, RIDE, v) }.apply()

    /** True between a ride starting to record and it ending. */
    var rideOpen: Boolean
        get() = prefs.getBoolean(RIDE_OPEN, false)
        set(v) = prefs.edit().putBoolean(RIDE_OPEN, v).apply()

    /** Rides that have ended but that Xert hasn't counted yet. */
    var finishedRides: List<FinishedRide>
        get() {
            val saved = prefs.getString(FINISHED, null)
            if (saved == null) {
                // Up to 1.0.2 only the last ride was kept, in [rideXss].
                val last = rideXss
                val date = rideDate
                return if (rideOpen || date == null || last.total <= 0.0) emptyList() else listOf(FinishedRide(last, date))
            }
            return runCatching {
                val a = JSONArray(saved)
                (0 until a.length()).map { i ->
                    val o = a.getJSONObject(i)
                    FinishedRide(Xss(o.getDouble("low"), o.getDouble("high"), o.getDouble("peak")), LocalDate.parse(o.getString("date")))
                }
            }.getOrDefault(emptyList())
        }
        set(v) = prefs.edit().putString(FINISHED, json(v)).apply()

    /** Closes the current ride and saves it among [finished] in one go, so it can't be counted twice or lost. */
    fun endRide(finished: List<FinishedRide>) =
        prefs.edit().putString(FINISHED, json(finished)).putBoolean(RIDE_OPEN, false).apply()

    private fun json(rides: List<FinishedRide>) = JSONArray(
        rides.map {
            JSONObject().put("date", it.date.toString()).put("low", it.xss.low).put("high", it.xss.high).put("peak", it.xss.peak)
        },
    ).toString()

    /** Xert's "completed" total when it last reported one; a rise since then means it has counted something. */
    val completedSeen: Double get() = prefs.getFloat(RIDE_BASE, 0f).toDouble()

    /** The day [completedSeen] is for. (Up to 1.0.2 it was set at the ride's start.) */
    val completedSeenDate: LocalDate?
        get() = prefs.getString(SEEN_DATE, null)?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: rideDate

    fun saveCompletedSeen(total: Double, date: LocalDate) =
        prefs.edit().putFloat(RIDE_BASE, total.toFloat()).putString(SEEN_DATE, date.toString()).apply()

    /** Date the last ride started. */
    var rideDate: LocalDate?
        get() = prefs.getString(RIDE_DATE, null)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        set(v) = prefs.edit().putString(RIDE_DATE, v?.toString()).apply()

    /** Deletes everything saved, except the running totals of a ride that's still going. */
    fun signOut() {
        val open = rideOpen
        val ride = rideXss
        val date = rideDate
        val e = prefs.edit().clear()
        if (open) {
            e.putBoolean(RIDE_OPEN, true).putString(RIDE_DATE, date?.toString())
            putXss(e, RIDE, ride)
        }
        e.commit()
    }

    private fun xss(key: String): Xss? {
        if (!prefs.contains("${key}_low")) return null
        return Xss(
            prefs.getFloat("${key}_low", 0f).toDouble(),
            prefs.getFloat("${key}_high", 0f).toDouble(),
            prefs.getFloat("${key}_peak", 0f).toDouble(),
        )
    }

    private fun putXss(e: SharedPreferences.Editor, key: String, v: Xss) {
        e.putFloat("${key}_low", v.low.toFloat()).putFloat("${key}_high", v.high.toFloat()).putFloat("${key}_peak", v.peak.toFloat())
    }

    private fun removeXss(e: SharedPreferences.Editor, key: String) {
        e.remove("${key}_low").remove("${key}_high").remove("${key}_peak")
    }

    companion object {
        const val MAX_REFUSALS = 2

        private const val REFRESH = "refresh_token"
        private const val ACCESS = "access_token"
        private const val ACCESS_EXPIRES = "access_expires_at"
        private const val REFUSALS = "sign_in_refusals"
        private const val D_DAILY = "daily"
        private const val D_DONE = "completed"
        private const val D_LEFT = "remaining"
        private const val T_DATE = "targets_date"
        private const val T_FETCHED = "targets_fetched_at"
        private const val SIG_TP = "sig_tp"
        private const val SIG_HIE = "sig_hie_kj"
        private const val SIG_PP = "sig_pp"
        private const val LIC = "engine_licence"
        private const val LIC_EXPIRES = "engine_licence_expires_at"
        private const val LIC_CHECKED = "engine_licence_checked_at"
        private const val ENGINE_OFF = "engine_not_enabled"
        private const val RIDE = "ride"
        private const val RIDE_OPEN = "ride_open"
        private const val RIDE_BASE = "ride_completed_base"
        private const val RIDE_DATE = "ride_date"
        private const val SEEN_DATE = "completed_seen_date"
        private const val FINISHED = "finished_rides"
    }
}
