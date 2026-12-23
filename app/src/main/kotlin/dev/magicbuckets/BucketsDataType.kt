package dev.magicbuckets

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.widget.RemoteViews
import io.hammerhead.karooext.extension.DataTypeImpl
import io.hammerhead.karooext.internal.Emitter
import io.hammerhead.karooext.internal.ViewEmitter
import io.hammerhead.karooext.models.DataPoint
import io.hammerhead.karooext.models.DataType
import io.hammerhead.karooext.models.StreamState
import io.hammerhead.karooext.models.UpdateGraphicConfig
import io.hammerhead.karooext.models.ViewConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch

/**
 * The Magic Buckets data field.
 *
 * Each bucket's target is today's daily Low / High / Peak from Xert, and its
 * fill is what Xert has already counted today plus this ride from Xert's
 * engine ([LiveXss]), the same way Xert's own Karoo app fills its buckets.
 * The field draws its own "MAGIC BUCKETS" header, so the Karoo's is turned off.
 *
 * @param onViewStarted asks the extension to fetch targets if they're out of date.
 */
class BucketsDataType(
    extension: String,
    private val onViewStarted: () -> Unit,
) : DataTypeImpl(extension, "buckets") {

    /** Numeric value (this ride's total XSS) for anywhere the Karoo wants a single number. */
    override fun startStream(emitter: Emitter<StreamState>) {
        val job = CoroutineScope(Dispatchers.IO).launch {
            LiveXss.state.collect { live ->
                emitter.onNext(
                    StreamState.Streaming(DataPoint(dataTypeId, values = mapOf(DataType.Field.SINGLE to live.ride.total))),
                )
                delay(1000)
            }
        }
        emitter.setCancellable { job.cancel() }
    }

    override fun startView(context: Context, config: ViewConfig, emitter: ViewEmitter) {
        emitter.onNext(UpdateGraphicConfig(showHeader = false))

        val (w, h) = config.viewSize
        val dark = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

        fun push(bitmap: Bitmap, description: String) {
            val views = RemoteViews(context.packageName, R.layout.bucket_view)
            views.setImageViewBitmap(R.id.bucket_image, bitmap)
            views.setContentDescription(R.id.bucket_image, description)
            emitter.updateView(views)
        }

        // The Karoo's field picker: show a filled-in example.
        if (config.preview) {
            val demo = DemoRide.preview
            push(BucketRenderer.render(w, h, demo, dark), BucketRenderer.describe(demo))
            emitter.setCancellable { }
            return
        }

        onViewStarted()
        val job = CoroutineScope(Dispatchers.IO).launch {
            // ViewEmitter drops updates sent less than ~1 s apart, so wait a
            // second after each one; a StateFlow only hands over the newest state.
            combine(TargetsRepository.state, LiveXss.state) { st, live -> st to live }.conflate().collect { (st, live) ->
                val day = st.day
                when {
                    !XertClient.configured -> push(
                        BucketRenderer.renderMessage(w, h, "Waiting for Xert to approve this app", dark),
                        "Waiting for Xert approval",
                    )
                    // Mid-ride, or with today's targets saved, keep showing and
                    // filling them: signing in needs Wi-Fi.
                    !st.signedIn && (day == null || !(live.rideOpen || st.forToday)) -> push(
                        BucketRenderer.renderMessage(w, h, "Open Magic Buckets on the Karoo to sign in to Xert", dark),
                        "Not signed in to Xert",
                    )
                    day == null -> push(
                        BucketRenderer.renderMessage(
                            w, h,
                            if (st.problem != null) "No targets yet: ${st.problem}" else "Getting today's targets from Xert…",
                            dark,
                        ),
                        "Waiting for targets",
                    )
                    else -> {
                        val d = live.xss
                        val done = day.completed
                        val state = BucketState(
                            Bucket(day.daily.low, done.low + d.low),
                            Bucket(day.daily.high, done.high + d.high),
                            Bucket(day.daily.peak, done.peak + d.peak),
                        )
                        val note = when {
                            !st.signedIn -> if (st.forToday) "SIGN IN" else "SIGN IN · OLD"
                            !st.forToday -> "OLD TARGETS"
                            live.recording && !live.live -> "NO LIVE FILL"
                            // Xert set no targets today; say so, so three
                            // full buckets don't look like a finished day.
                            day.daily.total <= 0.0 -> "REST DAY"
                            else -> null
                        }
                        push(BucketRenderer.render(w, h, state, dark, note), BucketRenderer.describe(state))
                    }
                }
                delay(1000)
            }
        }
        emitter.setCancellable { job.cancel() }
    }
}
