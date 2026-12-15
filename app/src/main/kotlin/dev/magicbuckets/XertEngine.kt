package dev.magicbuckets

import android.util.Log

/** Live ride numbers from Xert's engine. */
data class EngineMetrics(val xss: Xss, val mpa: Double?)

/** Xert's real-time ride engine: power in once a second, Magic Buckets out. */
interface RideEngine {
    /** One power reading; [epochSec] is the Unix time of the reading. */
    fun push(epochSec: Long, watts: Double)
    fun metrics(): EngineMetrics
    fun close()
}

/**
 * Finds Xert's native engine (`libxertengine.so`, which Xert provides to
 * registered partner apps) and starts it for a ride.
 *
 * Until Xert enables the engine for this app and the library is added to the
 * build, [create] returns null and the field shows targets without live fill.
 * Nothing here calculates strain itself.
 */
object XertEngine {
    /** Why live fill isn't available, for the setup screen; null when it is. */
    fun unavailableReason(settings: Settings): String? = when {
        !NativeXert.loaded -> "Live fill needs Xert's engine, which isn't in this build."
        settings.engineNotEnabled -> "Xert hasn't enabled its engine for this app yet."
        settings.licence == null -> "Waiting for Xert's engine licence (needs internet once)."
        settings.licence!!.expiresAt < System.currentTimeMillis() -> "Xert's engine licence has run out. Connect to the internet to renew it."
        settings.signature == null -> "Waiting for your fitness signature from Xert."
        else -> null
    }

    fun create(settings: Settings): RideEngine? {
        if (unavailableReason(settings) != null) return null
        val sig = settings.signature ?: return null
        val lic = settings.licence ?: return null
        return NativeXert.open(lic.licence, sig)
    }

    /**
     * Checks the engine really runs, for the setup screen: starts it with the
     * rider's signature, rides a minute at threshold and expects some XSS.
     * Null when it works, otherwise what went wrong.
     */
    fun selfCheck(settings: Settings): String? {
        unavailableReason(settings)?.let { return it }
        val sig = settings.signature ?: return "Waiting for your fitness signature from Xert."
        val e = create(settings) ?: return when (NativeXert.lastLicenceCode) {
            LICENCE_EXPIRED -> "Xert's engine licence has run out. Connect to the internet to renew it."
            LICENCE_OTHER_APP -> "Xert's engine licence is for a different app than this copy of the engine."
            LICENCE_INVALID -> "Xert's engine didn't accept the licence."
            else -> "Xert's engine didn't start."
        }
        return try {
            for (t in 1L..60L) e.push(t, sig.tp)
            val xss = e.metrics().xss
            Log.i(TAG, "Engine check: a minute at threshold gives XSS ${"%.2f".format(xss.total)}")
            if (xss.total > 0.0) null else "Xert's engine started but gave no XSS."
        } finally {
            e.close()
        }
    }

    private const val TAG = "MagicBuckets"
}

/** xert_engine.h's XERT_LICENCE_* codes. */
internal const val LICENCE_OK = 1
internal const val LICENCE_INVALID = -1
internal const val LICENCE_EXPIRED = -2
internal const val LICENCE_OTHER_APP = -3

/**
 * Thin bridge to Xert's C library. The JNI side (src/main/cpp) is built only
 * when Xert's header and library are present; otherwise [loaded] stays false.
 */
private object NativeXert {
    val loaded: Boolean = runCatching { System.loadLibrary("magicbuckets_xert"); true }.getOrDefault(false)

    /** What the engine said about the last licence set; 0 before any. */
    @Volatile var lastLicenceCode = 0
        private set

    fun open(licence: String, sig: Signature): RideEngine? {
        if (!loaded) return null
        lastLicenceCode = setLicence(licence)
        if (lastLicenceCode != LICENCE_OK) return null
        val h = create(sig.pp, sig.tp, sig.hieKj)
        if (h == 0L) return null
        return object : RideEngine {
            private val out = DoubleArray(5)
            private var handle = h
            override fun push(epochSec: Long, watts: Double) { if (handle != 0L) push(handle, epochSec, watts) }
            override fun metrics(): EngineMetrics {
                if (handle == 0L) return EngineMetrics(Xss(), null)
                metrics(handle, out) // [total, low, high, peak, mpa]; NaN when unknown
                fun v(i: Int) = out[i].takeIf { !it.isNaN() } ?: 0.0
                return EngineMetrics(Xss(v(1), v(2), v(3)), out[4].takeIf { !it.isNaN() })
            }
            override fun close() { if (handle != 0L) destroy(handle); handle = 0L }
        }
    }

    /** One of xert_engine.h's XERT_LICENCE_* codes; [LICENCE_OK] when the engine accepts it. */
    @JvmStatic private external fun setLicence(licence: String): Int
    @JvmStatic private external fun create(pp: Double, ftp: Double, hieKj: Double): Long
    @JvmStatic private external fun push(handle: Long, epochSec: Long, watts: Double)
    @JvmStatic private external fun metrics(handle: Long, out: DoubleArray)
    @JvmStatic private external fun destroy(handle: Long)
}
