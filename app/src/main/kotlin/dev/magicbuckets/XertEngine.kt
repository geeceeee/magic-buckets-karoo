package dev.magicbuckets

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
        !NativeXert.loaded -> "Live fill needs Xert's engine, which Xert hasn't provided to this app yet."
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
}

/**
 * Thin bridge to Xert's C library. The JNI side (src/main/cpp) is built only
 * when Xert's header and library are present; otherwise [loaded] stays false.
 */
private object NativeXert {
    val loaded: Boolean = runCatching { System.loadLibrary("magicbuckets_xert"); true }.getOrDefault(false)

    fun open(licence: String, sig: Signature): RideEngine? {
        if (!loaded || setLicence(licence) != 0) return null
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

    /** 0 when Xert accepts the licence. */
    @JvmStatic private external fun setLicence(licence: String): Int
    @JvmStatic private external fun create(pp: Double, ftp: Double, hieKj: Double): Long
    @JvmStatic private external fun push(handle: Long, epochSec: Long, watts: Double)
    @JvmStatic private external fun metrics(handle: Long, out: DoubleArray)
    @JvmStatic private external fun destroy(handle: Long)
}
