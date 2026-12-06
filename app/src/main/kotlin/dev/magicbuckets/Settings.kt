package dev.magicbuckets

import android.content.Context
import android.content.SharedPreferences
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
data class DayTargets(val daily: Xss, val completed: Xss, val remaining: Xss)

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
    var refreshToken: String?
        get() = prefs.getString(REFRESH, null)
        set(v) = prefs.edit().putString(REFRESH, v).apply()

    val signedIn: Boolean get() = !refreshToken.isNullOrBlank()

    var accessToken: String?
        get() = prefs.getString(ACCESS, null)
        set(v) = prefs.edit().putString(ACCESS, v).apply()

    /** When the access token stops working, epoch ms. */
    var accessExpiresAt: Long
        get() = prefs.getLong(ACCESS_EXPIRES, 0L)
        set(v) = prefs.edit().putLong(ACCESS_EXPIRES, v).apply()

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

    // ---- Current ride ----------------------------------------------------------

    /** XSS so far in the current (or last) ride, so it survives the app restarting mid-ride. */
    var rideXss: Xss
        get() = xss(RIDE) ?: Xss()
        set(v) = prefs.edit().also { putXss(it, RIDE, v) }.apply()

    /** True between a ride starting to record and it ending. */
    var rideOpen: Boolean
        get() = prefs.getBoolean(RIDE_OPEN, false)
        set(v) = prefs.edit().putBoolean(RIDE_OPEN, v).apply()

    /** Xert's "completed" total when the last ride started; once it rises, that ride has been uploaded. */
    var completedAtRideStart: Double
        get() = prefs.getFloat(RIDE_BASE, 0f).toDouble()
        set(v) = prefs.edit().putFloat(RIDE_BASE, v.toFloat()).apply()

    /** Date the last ride started. */
    var rideDate: LocalDate?
        get() = prefs.getString(RIDE_DATE, null)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        set(v) = prefs.edit().putString(RIDE_DATE, v?.toString()).apply()

    /** Forgets the Xert connection and everything fetched with it; keeps the current ride. */
    fun signOut() {
        val ride = rideXss
        val open = rideOpen
        val base = completedAtRideStart
        val date = rideDate
        prefs.edit().clear().apply()
        rideXss = ride
        rideOpen = open
        completedAtRideStart = base
        rideDate = date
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

    private companion object {
        const val REFRESH = "refresh_token"
        const val ACCESS = "access_token"
        const val ACCESS_EXPIRES = "access_expires_at"
        const val D_DAILY = "daily"
        const val D_DONE = "completed"
        const val D_LEFT = "remaining"
        const val T_DATE = "targets_date"
        const val T_FETCHED = "targets_fetched_at"
        const val SIG_TP = "sig_tp"
        const val SIG_HIE = "sig_hie_kj"
        const val SIG_PP = "sig_pp"
        const val LIC = "engine_licence"
        const val LIC_EXPIRES = "engine_licence_expires_at"
        const val LIC_CHECKED = "engine_licence_checked_at"
        const val ENGINE_OFF = "engine_not_enabled"
        const val RIDE = "ride"
        const val RIDE_OPEN = "ride_open"
        const val RIDE_BASE = "ride_completed_base"
        const val RIDE_DATE = "ride_date"
    }
}
