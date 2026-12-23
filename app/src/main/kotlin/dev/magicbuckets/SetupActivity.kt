package dev.magicbuckets

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import io.hammerhead.karooext.KarooSystemService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The screen you get when opening Magic Buckets on the Karoo.
 *
 * Not signed in: shows a QR code for Xert's sign-in page. The rider signs in
 * and approves on their phone, which must be on the same Wi-Fi as the Karoo;
 * the one-time code comes back to [PhoneSignInServer].
 * Signed in: shows today's targets and whether live fill is available, with
 * refresh, preview and sign out.
 */
class SetupActivity : Activity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var karoo: KarooSystemService
    private lateinit var settings: Settings

    private lateinit var status: TextView
    private lateinit var qrImage: ImageView
    private lateinit var qrHint: TextView
    private lateinit var signOutButton: Button
    private var job: Job? = null
    private var server: PhoneSignInServer? = null
    /** A server that has done its job but is still sending the phone its last page. */
    private var closing: PhoneSignInServer? = null
    private var pending: PkceRequest? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = Settings(this)
        karoo = KarooSystemService(applicationContext) // can outlive this screen, see onDestroy
        karoo.connect()
        buildUi()
        render()
        // Opening the screen only asks Xert if the saved targets are over 10 minutes old.
        val age = System.currentTimeMillis() - settings.targetsFetchedAt
        if (settings.signedIn && (settings.day == null || age > 10 * 60_000L)) refresh()
    }

    override fun onResume() {
        super.onResume()
        startPhoneSignIn()
    }

    override fun onPause() {
        stopPhoneSignIn()
        super.onPause()
    }

    override fun onDestroy() {
        stopPhoneSignIn()
        // A sign-in renewal under way finishes first: it needs the connection for Xert's reply.
        // Waits for everything started here, including work a newer job replaced.
        val work = scope.coroutineContext.job
        scope.cancel()
        work.invokeOnCompletion { karoo.disconnect() }
        super.onDestroy()
    }

    // ---- Phone sign-in -------------------------------------------------------

    /** Starts listening for the phone and shows the QR code, if not signed in and on Wi-Fi. */
    private fun startPhoneSignIn() {
        if (settings.signedIn || server != null || !XertClient.configured) {
            render(); return
        }
        closing?.stop()
        closing = null
        val ip = PhoneSignInServer.wifiAddress()
        if (ip != null) {
            val s = PhoneSignInServer(ip, ::signInFromPhone) { settings.day }
            if (runCatching { s.start(5000, true) }.isSuccess) {
                server = s
                val req = XertClient.newSignIn(s.replyTo)
                pending = req
                val size = (resources.displayMetrics.widthPixels * 0.72f).toInt()
                qrImage.setImageBitmap(PhoneSignInServer.qrCode(req.authorizeUrl, size))
                qrImage.layoutParams = LinearLayout.LayoutParams(size, size).apply { gravity = Gravity.CENTER_HORIZONTAL }
            }
        }
        render()
    }

    private fun stopPhoneSignIn() {
        server?.stop()
        server = null
        closing?.stop()
        closing = null
        pending = null
    }

    /** Ends a phone sign-in that worked, leaving a moment for the phone to get its "Signed in" page. */
    private fun finishPhoneSignIn() {
        val s = server ?: return
        server = null
        pending = null
        closing = s
        scope.launch {
            delay(3000)
            if (closing === s) { s.stop(); closing = null }
        }
    }

    /** Called from the web server's thread when the phone brings back Xert's one-time code. */
    private suspend fun signInFromPhone(code: String, state: String): String? {
        val req = pending
        if (req == null || state != req.state) return "That sign-in has expired"
        // Run as this screen's own work, so closing the screen waits for the tokens.
        val signIn = scope.async {
            job?.cancel()
            status.text = "Signing in to Xert…"
            val problem = withContext(Dispatchers.IO) {
                try {
                    XertClient(karoo, settings).exchangeCode(code, req.verifier)
                    TargetsRepository.refresh(this@SetupActivity, karoo)
                } catch (e: XertException) {
                    e.message
                } catch (e: CancellationException) {
                    // The screen closed; let the field know if the sign-in still worked.
                    TargetsRepository.load(this@SetupActivity)
                    throw e
                }
            }
            if (settings.signedIn) finishPhoneSignIn()
            render(if (settings.signedIn) problem else problem ?: "Sign-in failed")
            problem
        }
        val problem = try {
            signIn.await()
        } catch (e: CancellationException) {
            "The sign-in screen on your Karoo was closed"
        }
        // Signed in but targets failed still counts as signed in.
        return if (settings.signedIn) null else problem
    }

    private fun refresh() {
        job?.cancel()
        status.text = "Getting today's targets from Xert…"
        job = scope.launch {
            val problem = withContext(Dispatchers.IO) { TargetsRepository.refresh(this@SetupActivity, karoo) }
            if (!settings.signedIn) startPhoneSignIn()
            render(problem)
        }
    }

    // ---- Screen ----------------------------------------------------------------

    private fun render(problem: String? = null) {
        val signedIn = settings.signedIn
        val showQr = !signedIn && server != null
        qrImage.visibility = if (showQr) View.VISIBLE else View.GONE
        qrHint.visibility = qrImage.visibility
        signOutButton.visibility = if (signedIn || settings.hasXertData) View.VISIBLE else View.GONE

        val d = settings.day
        val engine = if (signedIn) XertEngine.selfCheck(settings) else null
        status.text = when {
            !XertClient.configured -> "This build has no Xert app ID yet. It's added once Xert approves Magic Buckets as a partner app."
            !signedIn && problem != null -> "Couldn't sign in: $problem.\n\n" + signInHelp(showQr)
            !signedIn && d != null -> "Xert needs you to sign in again. Until then, your buckets use the last targets saved.\n\n" + signInHelp(showQr)
            !signedIn -> "Not signed in to Xert.\n\n" + signInHelp(showQr)
            problem != null && d != null -> "Signed in, but couldn't update: $problem.\n\nLast targets:\n${lines(d)}"
            problem != null -> "Signed in, but couldn't get targets: $problem."
            d != null -> "Signed in to Xert.\n\n${lines(d)}" + (engine?.let { "\n\n$it" } ?: "\n\nLive fill: on (Xert's engine).")
            else -> "Signed in to Xert."
        }
    }

    private fun signInHelp(showQr: Boolean) =
        if (showQr) "Scan this code with your phone and sign in to Xert there. Your phone needs to be on the same Wi-Fi as this Karoo."
        else "To sign in with your phone, connect this Karoo to Wi-Fi, then reopen Magic Buckets."

    private fun lines(d: DayTargets) =
        "Today's targets: Low ${f(d.daily.low)} · High ${f(d.daily.high)} · Peak ${f(d.daily.peak)}\n" +
            "Done so far: Low ${f(d.completed.low)} · High ${f(d.completed.high)} · Peak ${f(d.completed.peak)}"

    private fun f(v: Double) = BucketRenderer.format(v)

    private fun buildUi() {
        val pad = (16 * resources.displayMetrics.density).toInt()
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            setBackgroundColor(Color.BLACK)
        }
        col.addView(TextView(this).apply {
            text = getString(R.string.app_name)
            textSize = 24f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.WHITE)
        })
        // Opened from the Karoo's Extensions screen, people may expect the
        // buckets here; they live in a data field on a ride page.
        col.addView(TextView(this).apply {
            text = "This is a data field. To see your buckets while riding, add it to a ride page: " +
                "Profiles › choose a profile › edit a page › Add Field › Magic Buckets Data Field › Magic Buckets."
            textSize = 14f
            setTextColor(Color.rgb(0xB0, 0xB0, 0xB0))
            setPadding(0, pad / 2, 0, 0)
        })
        status = TextView(this).apply {
            textSize = 16f
            setTextColor(Color.WHITE)
            setPadding(0, pad / 2, 0, pad / 2)
        }
        col.addView(status)

        qrImage = ImageView(this)
        col.addView(qrImage)
        qrHint = TextView(this).apply {
            text = "Opens Xert's own sign-in page. Your password only goes to Xert."
            textSize = 12f
            setTextColor(Color.GRAY)
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, pad / 4, 0, pad)
        }
        col.addView(qrHint)

        col.addView(Button(this).apply {
            text = "Refresh"
            setOnClickListener { if (settings.signedIn) refresh() else { stopPhoneSignIn(); startPhoneSignIn() } }
        })
        col.addView(Button(this).apply {
            text = "Preview the field"
            setOnClickListener { startActivity(Intent(this@SetupActivity, PreviewActivity::class.java)) }
        })
        signOutButton = Button(this).apply {
            text = "Sign out of Xert"
            setOnClickListener {
                job?.cancel()
                stopPhoneSignIn()
                status.text = "Signing out of Xert…"
                job = scope.launch {
                    withContext(Dispatchers.IO) { TargetsRepository.signOut(this@SetupActivity, karoo) }
                    startPhoneSignIn()
                }
            }
        }
        col.addView(signOutButton)

        setContentView(ScrollView(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(col, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        })
    }
}
