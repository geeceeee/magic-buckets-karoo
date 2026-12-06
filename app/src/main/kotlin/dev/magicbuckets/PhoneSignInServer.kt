package dev.magicbuckets

import android.graphics.Bitmap
import android.graphics.Color
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.runBlocking
import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.SecureRandom

/**
 * Receives the end of a phone sign-in.
 *
 * The Karoo shows a QR code for Xert's sign-in page. The rider signs in and
 * approves on their phone; Xert sends the phone to the project's callback page
 * (docs/callback.html on GitHub Pages), which forwards the one-time code here,
 * to the Karoo's address on the same Wi-Fi. The Karoo then swaps the code for
 * tokens itself, using a secret that never left it (PKCE), so the code is
 * useless to anyone else.
 *
 * Only reachable on the local Wi-Fi, only while the sign-in screen is open,
 * and only at a random one-time path.
 *
 * @param onCode checks the state, signs in, and returns null if it worked or a
 *   short problem message.
 */
class PhoneSignInServer(
    private val ip: String,
    private val onCode: suspend (code: String, state: String) -> String?,
    private val todaysTargets: () -> DayTargets?,
) : NanoHTTPD(ip, PORT) {

    private val path: String = buildString {
        val rnd = SecureRandom()
        val chars = "abcdefghjkmnpqrstuvwxyz23456789"
        repeat(10) { append(chars[rnd.nextInt(chars.length)]) }
    }

    /** Where the callback page should send the phone, without the scheme: "ip:port/path". */
    val replyTo: String get() = "$ip:$listeningPort/$path"

    override fun serve(session: IHTTPSession): Response {
        if (session.uri.trimEnd('/') != "/$path/cb") {
            return page(Response.Status.NOT_FOUND, "Not found", "<p>Scan the QR code on your Karoo to sign in.</p>")
        }
        val p = session.parms
        p["error"]?.let { err ->
            val msg = if (err == "access_denied") "You cancelled the sign-in." else "Xert said: ${esc(err)}."
            return page(Response.Status.OK, "Not signed in", "<h1>Not signed in</h1><p>$msg Scan the QR code on your Karoo to try again.</p>")
        }
        val code = p["code"].orEmpty()
        val state = p["state"].orEmpty()
        if (code.isEmpty() || state.isEmpty()) {
            return page(Response.Status.OK, "Not signed in", "<h1>Not signed in</h1><p>The link was incomplete. Scan the QR code on your Karoo to try again.</p>")
        }
        val problem = runBlocking { onCode(code, state) }
        return if (problem == null) {
            val d = todaysTargets()
            val line = if (d == null) "" else
                "<p class=big>Today's targets<br>Low ${fmt(d.daily.low)} · High ${fmt(d.daily.high)} · Peak ${fmt(d.daily.peak)}</p>"
            page(Response.Status.OK, "Signed in", "<h1>Signed in ✓</h1><p>Magic Buckets on your Karoo is connected to Xert.</p>$line<p>You can close this page.</p>")
        } else {
            page(Response.Status.OK, "Not signed in", "<h1>Not signed in</h1><p>${esc(problem)}.</p><p>Scan the QR code on your Karoo to try again.</p>")
        }
    }

    private fun fmt(v: Double) = BucketRenderer.format(v)

    private fun page(status: Response.Status, title: String, body: String): Response {
        val html = """
            <!doctype html><html lang=en><head><meta charset=utf-8>
            <meta name=viewport content="width=device-width,initial-scale=1">
            <title>${esc(title)} · Magic Buckets</title>
            <style>
              body{margin:0;padding:20px 16px 40px;background:#000;color:#fff;font:17px/1.45 -apple-system,system-ui,Roboto,sans-serif}
              h1{font-size:24px;margin:0 0 16px}
              .big{font-size:20px;font-weight:700}
            </style></head><body>$body</body></html>
        """.trimIndent()
        return newFixedLengthResponse(status, "text/html; charset=utf-8", html)
    }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    companion object {
        const val PORT = 8765

        /** The Karoo's IPv4 address on Wi-Fi, or null when it isn't on Wi-Fi. */
        fun wifiAddress(): String? = runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback && it.name.startsWith("wlan") }
                .flatMap { it.inetAddresses.toList() }
                .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }
                ?.hostAddress
        }.getOrNull()

        fun qrCode(text: String, size: Int): Bitmap {
            val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, mapOf(EncodeHintType.MARGIN to 2))
            val px = IntArray(size * size) { i -> if (m[i % size, i / size]) Color.BLACK else Color.WHITE }
            return Bitmap.createBitmap(px, size, size, Bitmap.Config.ARGB_8888)
        }
    }
}
