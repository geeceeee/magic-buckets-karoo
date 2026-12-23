package dev.magicbuckets

import android.net.Uri
import android.util.Base64
import io.hammerhead.karooext.KarooSystemService
import io.hammerhead.karooext.models.HttpResponseState
import io.hammerhead.karooext.models.OnHttpResponse
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** A problem talking to Xert, with a short message fit for the Karoo screen. */
class XertException(message: String, val signedOut: Boolean = false) : Exception(message)

/** One sign-in attempt: the secret half stays on the Karoo, the challenge goes to Xert. */
class PkceRequest(val verifier: String, val state: String, val authorizeUrl: String)

/**
 * Talks to Xert's API (https://www.xertonline.com/API.html) as a registered
 * partner app, through the Karoo's own internet connection (Wi-Fi, or the
 * phone via the Hammerhead companion app).
 *
 * Sign-in is OAuth authorization code with PKCE (no client secret): the rider
 * approves on Xert's own page on their phone, and only a one-time code comes
 * back to the Karoo. Access tokens last an hour; the refresh token gets a new
 * one, and Xert replaces the refresh token each time.
 */
class XertClient(
    private val karoo: KarooSystemService,
    private val settings: Settings,
) {
    // ---- Sign-in ---------------------------------------------------------------

    /** Swaps the one-time code from Xert's sign-in page for tokens. */
    suspend fun exchangeCode(code: String, verifier: String) = withContext(NonCancellable) {
        // The code only works once, so closing the screen mustn't drop the reply.
        tokenLock.withLock {
            val res = request(
                post(
                    "/oauth/token",
                    "grant_type" to "authorization_code",
                    "client_id" to CLIENT_ID,
                    "code" to code,
                    "redirect_uri" to REDIRECT_URI,
                    "code_verifier" to verifier,
                ),
                TOKEN_TIMEOUT_MS,
            )
            if (res.statusCode != 200) throw XertException(
                if (res.statusCode == 400) "Xert didn't accept the sign-in, please try again" else httpProblem(res),
            )
            saveTokens(parse(res))
        }
    }

    /**
     * Tells Xert to forget this Karoo's sign-in, then forgets it here too. Waits
     * for a renewal under way, which would otherwise save new tokens afterwards.
     */
    suspend fun signOut() = withContext(NonCancellable) {
        tokenLock.withLock {
            val rt = settings.refreshToken
            if (rt != null) runCatching {
                request(post("/oauth/revoke", "client_id" to CLIENT_ID, "token" to rt, "token_type_hint" to "refresh_token"))
            }
            settings.signOut()
        }
    }

    // ---- Data ------------------------------------------------------------------

    /** Today's daily / completed / remaining targets, and the fitness signature. */
    suspend fun fetchToday(): Pair<DayTargets, Signature?> {
        val targets = get("/oauth/v2/training/targets")
        val info = get("/oauth/v2/training_info")
        val day = parseDay(targets, info)
        val sig = info.optJSONObject("signature")?.let {
            Signature(tp = it.optDouble("ftp", 0.0), hieKj = it.optDouble("hie", 0.0), pp = it.optDouble("pp", 0.0))
        }?.takeIf { it.valid }
        return day to sig
    }

    /**
     * Xert's licence for its ride engine (works offline for 30 days).
     * Returns null if Xert hasn't enabled the engine for this app yet.
     */
    suspend fun fetchLicence(): EngineLicence? {
        val json = try {
            get("/oauth/v2/sdk/licence")
        } catch (e: ForbiddenException) {
            return null
        }
        val lic = json.optString("licence").takeIf { it.isNotEmpty() } ?: throw XertException("Xert sent no engine licence")
        val expires = runCatching { Instant.parse(json.optString("expires_at")).toEpochMilli() }
            .getOrDefault(System.currentTimeMillis() + 7 * DAY)
        return EngineLicence(lic, expires)
    }

    // ---- Tokens ----------------------------------------------------------------

    private suspend fun accessToken(forceNew: Boolean): String = tokenLock.withLock {
        val cached = settings.accessToken
        if (!forceNew && cached != null && settings.accessExpiresAt - System.currentTimeMillis() > 2 * MINUTE) {
            return cached
        }
        val rt = settings.refreshToken ?: throw XertException("Not signed in to Xert", signedOut = true)
        // Once Xert gets this request the old refresh token is dead, so nothing
        // here (such as leaving the setup screen) may drop the reply.
        withContext(NonCancellable) {
            val res = request(
                post("/oauth/token", "grant_type" to "refresh_token", "refresh_token" to rt, "client_id" to CLIENT_ID),
                TOKEN_TIMEOUT_MS,
            )
            if (isRefusal(res.statusCode, res.body)) {
                // Revoked on Xert's site, or a new token got lost on a poor
                // connection. Only believe it the second time in a row, and keep
                // everything but the sign-in so the field carries on.
                settings.refusals += 1
                if (settings.signedIn) throw XertException("Xert didn't accept the sign-in, trying again soon")
                throw XertException("Xert signed this Karoo out. Open Magic Buckets to sign in again.", signedOut = true)
            }
            if (res.statusCode != 200) throw XertException(
                // A 400 or 401 that isn't Xert's own came from the connection.
                if (res.statusCode == 400 || res.statusCode == 401) "No internet connection" else httpProblem(res),
            )
            saveTokens(parse(res))
        }
        settings.accessToken!!
    }

    private fun saveTokens(json: JSONObject) {
        val access = json.optString("access_token").takeIf { it.isNotEmpty() } ?: throw XertException("Xert sent no token")
        settings.saveTokens(
            access = access,
            expiresAt = System.currentTimeMillis() + json.optLong("expires_in", 3600L) * 1000L,
            refresh = json.optString("refresh_token").takeIf { it.isNotEmpty() },
        )
    }

    private class ForbiddenException : Exception()

    private suspend fun get(path: String): JSONObject {
        var retried = false
        while (true) {
            val token = accessToken(forceNew = retried)
            val res = request(
                OnHttpResponse.MakeHttpRequest(
                    method = "GET",
                    url = BASE + path,
                    headers = mapOf("Authorization" to "Bearer $token", "Accept" to "application/json"),
                    waitForConnection = false,
                ),
            )
            when (res.statusCode) {
                200 -> return parse(res)
                401 -> when {
                    // Not from Xert, so the sign-in is still good: don't renew it.
                    !isRefusal(res.statusCode, res.body) -> throw XertException("No internet connection")
                    !retried -> { retried = true; continue }
                    else -> throw XertException("Xert didn't accept the sign-in")
                }
                403 -> if (path.contains("/sdk/")) throw ForbiddenException()
                       else throw XertException("Xert didn't allow this app to read your training")
                429 -> throw XertException("Xert rate limit, retrying later")
                else -> throw XertException(httpProblem(res))
            }
        }
    }

    private fun post(path: String, vararg form: Pair<String, String>) = OnHttpResponse.MakeHttpRequest(
        method = "POST",
        url = BASE + path,
        headers = mapOf("Content-Type" to "application/x-www-form-urlencoded", "Accept" to "application/json"),
        body = form.joinToString("&") { (k, v) -> "$k=${enc(v)}" }.toByteArray(),
        waitForConnection = false,
    )

    private fun parse(res: HttpResponseState.Complete): JSONObject =
        runCatching { JSONObject(String(res.body ?: ByteArray(0))) }
            .getOrElse { throw XertException("Xert sent something unexpected") }

    private fun httpProblem(res: HttpResponseState.Complete): String =
        if (res.statusCode <= 0 || res.error != null) "No internet connection" else "Xert error ${res.statusCode}"

    /**
     * Sends one request through the Karoo and waits for its final response.
     * Every request is counted by [RateGuard] first; a 429 pauses all requests
     * for as long as Xert's Retry-After header asks.
     */
    private suspend fun request(
        req: OnHttpResponse.MakeHttpRequest,
        timeoutMs: Long = 30_000L,
    ): HttpResponseState.Complete {
        RateGuard.tryAcquire()?.let { wait -> throw XertException("Waiting ${wait}s before asking Xert again") }
        val res = send(req, timeoutMs)
        if (res.statusCode == 429) {
            val retryAfter = res.headers.entries
                .firstOrNull { it.key.equals("Retry-After", ignoreCase = true) }
                ?.value?.trim()?.toLongOrNull()
            RateGuard.rateLimited(retryAfter)
        }
        return res
    }

    private suspend fun send(req: OnHttpResponse.MakeHttpRequest, timeoutMs: Long): HttpResponseState.Complete =
        try {
            withTimeout(timeoutMs) {
                suspendCancellableCoroutine { cont ->
                    var id = ""
                    id = karoo.addConsumer(
                        req,
                        onError = { msg -> if (cont.isActive) cont.resumeWithException(IOException(msg)) },
                    ) { event: OnHttpResponse ->
                        val state = event.state
                        if (state is HttpResponseState.Complete) {
                            karoo.removeConsumer(id)
                            if (cont.isActive) cont.resume(state)
                        }
                    }
                    cont.invokeOnCancellation { karoo.removeConsumer(id) }
                }
            }
        } catch (e: IOException) {
            throw XertException("No internet connection")
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            throw XertException("Xert didn't answer in time")
        }

    companion object {
        const val BASE = "https://www.xertonline.com"
        /** Xert's app ID for Magic Buckets Data Field, from the build (see README). */
        val CLIENT_ID: String = BuildConfig.XERT_CLIENT_ID
        const val REDIRECT_URI = "https://geeceeee.github.io/magic-buckets-karoo/callback"
        const val SCOPES = "profile training:read"
        private const val MINUTE = 60_000L
        /** Longer than the Karoo's own 60 s limit, so a slow reply with new tokens is never missed. */
        private const val TOKEN_TIMEOUT_MS = 90_000L
        private const val DAY = 24 * 60 * MINUTE

        /** Only one token refresh at a time: Xert replaces the refresh token on every use. */
        private val tokenLock = Mutex()

        val configured: Boolean get() = CLIENT_ID.isNotBlank()

        /**
         * Whether Xert itself refused a sign-in: a 400 or 401 with OAuth's JSON
         * error, e.g. {"error":"invalid_grant"}. The same codes without it come
         * from something in between, such as the phone or a Wi-Fi login page.
         */
        fun isRefusal(statusCode: Int, body: ByteArray?): Boolean {
            if (statusCode != 400 && statusCode != 401) return false
            val json = runCatching { JSONObject(String(body ?: ByteArray(0))) }.getOrNull() ?: return false
            return json.optString("error").isNotBlank()
        }

        /**
         * Starts a sign-in. [replyTo] is where the callback page should send the
         * phone back to on this Karoo (e.g. "192.168.1.20:8765/k7x2m9pq"); it
         * travels inside Xert's `state` along with a random value.
         */
        fun newSignIn(replyTo: String): PkceRequest {
            val rnd = SecureRandom()
            val verifier = b64(ByteArray(48).also { rnd.nextBytes(it) })
            val challenge = b64(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))
            val state = "$replyTo~" + b64(ByteArray(12).also { rnd.nextBytes(it) })
            val url = Uri.parse("$BASE/oauth/authorize").buildUpon()
                .appendQueryParameter("client_id", CLIENT_ID)
                .appendQueryParameter("redirect_uri", REDIRECT_URI)
                .appendQueryParameter("response_type", "code")
                .appendQueryParameter("scope", SCOPES)
                .appendQueryParameter("state", state)
                .appendQueryParameter("code_challenge", challenge)
                .appendQueryParameter("code_challenge_method", "S256")
                .build().toString()
            return PkceRequest(verifier, state, url)
        }

        private fun b64(bytes: ByteArray) = Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)

        private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

        /**
         * Reads today from the Daily Summary (`days[]` with `today: true`). Accepts
         * v2 XSS objects ({low, high, peak}) and v1 ones ({xlss, xhss, xpss}).
         * If there's no Daily Summary entry for today, falls back to
         * training_info's remaining targets with nothing completed.
         */
        fun parseDay(targets: JSONObject, info: JSONObject): DayTargets {
            val days = targets.optJSONArray("days") ?: JSONArray()
            val today = (0 until days.length()).mapNotNull { days.optJSONObject(it) }.firstOrNull { it.optBoolean("today") }
            if (today != null) {
                val daily = xss(today.optJSONObject("daily"))
                if (daily != null) {
                    val done = xss(today.optJSONObject("completed")) ?: Xss()
                    val left = xss(today.optJSONObject("remaining")) ?: Xss(
                        (daily.low - done.low).coerceAtLeast(0.0),
                        (daily.high - done.high).coerceAtLeast(0.0),
                        (daily.peak - done.peak).coerceAtLeast(0.0),
                    )
                    return DayTargets(daily, done, left)
                }
            }
            val left = xss(info.optJSONObject("target_xss")) ?: xss(info.optJSONObject("targetXSS"))
                ?: throw XertException("Xert sent no targets")
            return DayTargets(left, Xss(), left, completedKnown = false)
        }

        private fun xss(o: JSONObject?): Xss? {
            if (o == null) return null
            fun v(vararg names: String) = names.firstNotNullOfOrNull { n -> o.optDouble(n).takeIf { !it.isNaN() } }
            val low = v("low", "xlss") ?: return null
            return Xss(
                low.coerceAtLeast(0.0),
                (v("high", "xhss") ?: 0.0).coerceAtLeast(0.0),
                (v("peak", "xpss") ?: 0.0).coerceAtLeast(0.0),
            )
        }
    }
}
