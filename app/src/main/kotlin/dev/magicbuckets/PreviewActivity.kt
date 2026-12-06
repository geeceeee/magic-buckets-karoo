package dev.magicbuckets

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup.LayoutParams
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Opening the app shows the field at Karoo 3 sizes: animated full width,
 * half width, then the main states, in dark and light.
 * Not used during rides; it's for checking how the field looks.
 */
class PreviewActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var live: ImageView
    private var second = 0L

    private val tick = object : Runnable {
        override fun run() {
            live.setImageBitmap(BucketRenderer.render(478, 148, DemoRide.atSecond(second), true))
            second++
            handler.postDelayed(this, 250)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#9AA0A6"))
        }
        fun label(text: String) = col.addView(TextView(this).apply {
            this.text = text
            setTextColor(Color.BLACK)
            textSize = 12f
            setPadding(12, 16, 12, 6)
        })
        // Show bitmaps at 1:1 screen pixels, like the Karoo draws them.
        fun image(w: Int, h: Int, state: BucketState?, dark: Boolean): ImageView {
            val v = ImageView(this)
            v.layoutParams = LinearLayout.LayoutParams(w, h)
            if (state != null) v.setImageBitmap(BucketRenderer.render(w, h, state, dark))
            col.addView(v)
            return v
        }

        // Sizes the Karoo 3 actually gives: full-width row 478x148, half-width 238x126.
        label("Live demo, full width (4x speed)")
        live = image(478, 148, null, true)
        label("Half width, mid-ride")
        image(238, 126, DemoRide.preview, true)
        for (dark in listOf(true, false)) {
            label(if (dark) "Dark" else "Light")
            listOf(0.0, 0.7, 1.0).forEach { image(478, 148, DemoRide.at(it), dark) }
            image(478, 148, BucketState(Bucket(15.0, 9.6), Bucket(0.0, 0.4), Bucket(0.0, 0.0)), dark)
            image(238, 126, DemoRide.at(1.0), dark)
        }

        setContentView(ScrollView(this).apply {
            addView(col, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        })
    }

    override fun onResume() {
        super.onResume()
        handler.post(tick)
    }

    override fun onPause() {
        handler.removeCallbacks(tick)
        super.onPause()
    }
}
