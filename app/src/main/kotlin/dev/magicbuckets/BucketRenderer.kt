package dev.magicbuckets

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Today's target and what has been done so far, for one bucket, in XSS. */
data class Bucket(val target: Double, val done: Double) {
    /** How full to draw it, 0 to 1. With no target there's nothing left to do, so it's full, as in Xert's EBC app. */
    val fill: Double get() = if (target > 0) (done / target).coerceIn(0.0, 1.0) else 1.0

    /** Whether it gets a tick. A bucket with no target keeps its label, as in EBC. */
    val complete: Boolean get() = target > 0 && done >= target
}

data class BucketState(val low: Bucket, val high: Bucket, val peak: Bucket) {
    val totalDone: Double get() = low.done + high.done + peak.done
}

/**
 * Draws the Magic Buckets field into a bitmap, following the agreed mockup:
 * three rounded buckets (Low / High / Peak) that fill from the bottom in
 * dark blue, orange and purple, target on top, done at the bottom, and a tick in
 * place of the label once a bucket's target is met.
 */
object BucketRenderer {

    private data class Colors(
        val bg: Int, val cell: Int, val text: Int, val muted: Int,
    )

    private val LIGHT = Colors(
        bg = Color.parseColor("#FFFFFF"),
        cell = Color.parseColor("#E6E7E9"),
        text = Color.parseColor("#202020"),
        muted = Color.parseColor("#5F6368"),
    )
    private val DARK = Colors(
        bg = Color.parseColor("#000000"), // Karoo 3 ride screen in dark mode
        cell = Color.parseColor("#2A2A2A"),
        text = Color.parseColor("#FFFFFF"),
        muted = Color.parseColor("#A8A8A8"),
    )

    // Only colours the Karoo itself uses: Low in the Karoo's dark blue (its
    // page tab and route line, sampled from Hammerhead's product image, so
    // approximate); High in power Zone 5 orange; Peak in Zone 7 purple (sprint).
    private val FILL = intArrayOf(
        Color.parseColor("#0C5293"),
        Color.parseColor("#F06020"),
        Color.parseColor("#9020A0"),
    )
    // Text colour once the fill has risen behind a line of text.
    private val ON_FILL = intArrayOf(Color.WHITE, Color.WHITE, Color.WHITE)
    private val LABELS = arrayOf("LOW", "HIGH", "PEAK")

    private val TICK_BG = Color.WHITE
    private val TICK_FG = Color.parseColor("#202020")

    private fun weight(w: Int, fallbackBold: Boolean): Typeface =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            Typeface.create(Typeface.SANS_SERIF, w, false)
        } else {
            if (fallbackBold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }

    private val numberFace by lazy { weight(900, true) }
    private val labelFace by lazy { weight(500, false) }
    private val headerFace by lazy { weight(700, true) }

    fun format(v: Double): String =
        if (v < 99.95) String.format(Locale.US, "%.1f", v) else v.roundToInt().toString()

    private fun clamp(v: Float, lo: Float, hi: Float) = max(lo, min(hi, v))

    /**
     * @param headerNote short status shown at the right of the header, e.g. "OFFLINE".
     */
    fun render(width: Int, height: Int, state: BucketState, dark: Boolean, headerNote: String? = null): Bitmap {
        val w = max(width, 60)
        val h = max(height, 40)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        draw(Canvas(bmp), w.toFloat(), h.toFloat(), state, dark, headerNote)
        return bmp
    }

    /** The field with a message instead of buckets, e.g. before connecting to Xert. */
    fun renderMessage(width: Int, height: Int, message: String, dark: Boolean): Bitmap {
        val w = max(width, 60)
        val h = max(height, 40)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val c = if (dark) DARK else LIGHT
        canvas.drawColor(c.bg)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val showHeader = h >= 120
        val headerH = if (showHeader) 24f else 0f
        if (showHeader) {
            paint.color = c.muted
            paint.typeface = headerFace
            paint.textSize = if (w < 300) 13f else 16f
            paint.letterSpacing = 0.06f
            drawCentred(canvas, paint, "MAGIC BUCKETS", (if (w < 300) 4f else 6f) + 4f, headerH / 2f)
        }
        paint.color = c.text
        paint.typeface = labelFace
        paint.letterSpacing = 0f
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = clamp(min(h * 0.16f, w * 0.06f), 12f, 24f)
        // Wrap onto as many lines as needed to fit the width.
        val lines = mutableListOf<String>()
        var line = ""
        for (word in message.split(" ")) {
            val next = if (line.isEmpty()) word else "$line $word"
            if (paint.measureText(next) > w - 24f && line.isNotEmpty()) {
                lines += line; line = word
            } else line = next
        }
        if (line.isNotEmpty()) lines += line
        val lh = paint.textSize * 1.25f
        val top = headerH + (h - headerH - lh * lines.size) / 2f + lh / 2f
        lines.forEachIndexed { i, l -> drawCentred(canvas, paint, l, w / 2f, top + i * lh) }
        return bmp
    }

    fun draw(canvas: Canvas, w: Float, h: Float, state: BucketState, dark: Boolean, headerNote: String? = null) {
        val c = if (dark) DARK else LIGHT
        // The Karoo 3 gives a full-width 60x15 field 478x148 px; keep the header there.
        val showHeader = h >= 120f

        val pad = if (w < 300f) 4f else 6f
        val gap = pad
        // Sized up after seeing it on a Karoo 3, so the text sits closer to the Karoo's own fields.
        val headerH = if (showHeader) (if (h < 150f) 24f else 28f) else 0f
        val headerFont = if (w < 300f) 13f else if (h < 150f) 16f else 17f
        val bw = (w - 2 * pad - 2 * gap) / 3f
        val bh = h - headerH - pad - (if (showHeader) 0f else pad)
        val big = clamp(min(bh * 0.28f, bw * 0.31f), 13f, 46f).roundToInt().toFloat()
        val labelFont = clamp(min(bh * 0.15f, bw * 0.17f), 10f, 22f).roundToInt().toFloat()
        val tick = clamp(min(bh * 0.26f, bw * 0.4f), 16f, 44f).roundToInt().toFloat()
        val radius = clamp(bw * 0.12f, 6f, 16f).roundToInt().toFloat()
        val innerPad = clamp(bh * 0.07f, 4f, 12f).roundToInt().toFloat()

        canvas.drawColor(c.bg)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        if (showHeader) {
            paint.color = c.muted
            paint.typeface = headerFace
            paint.textSize = headerFont
            paint.letterSpacing = 0.06f
            paint.textAlign = Paint.Align.LEFT
            drawCentred(canvas, paint, "MAGIC BUCKETS", pad + 4f, headerH / 2f)
            if (headerNote != null) {
                paint.textAlign = Paint.Align.RIGHT
                drawCentred(canvas, paint, headerNote, w - pad - 4f, headerH / 2f)
            }
        }

        val top = if (showHeader) headerH else pad
        val buckets = arrayOf(state.low, state.high, state.peak)

        for (i in 0 until 3) {
            val b = buckets[i]
            val t = max(0.0, b.target)
            val d = max(0.0, b.done)
            val fillH = b.fill.toFloat() * bh

            val left = pad + i * (bw + gap)
            val rect = RectF(left, top, left + bw, top + bh)
            val clip = Path().apply { addRoundRect(rect, radius, radius, Path.Direction.CW) }

            canvas.save()
            canvas.clipPath(clip)
            paint.style = Paint.Style.FILL
            paint.color = c.cell
            canvas.drawRect(rect, paint)
            if (fillH > 0f) {
                paint.color = FILL[i]
                canvas.drawRect(left, top + bh - fillH, left + bw, top + bh, paint)
            }
            canvas.restore()

            fun lineColor(centreFromTop: Float): Int =
                if (fillH >= bh - centreFromTop) ON_FILL[i] else c.text

            val cx = left + bw / 2f
            val topCentre = innerPad + big / 2f
            val midCentre = bh / 2f
            val botCentre = bh - innerPad - big / 2f

            paint.textAlign = Paint.Align.CENTER
            paint.typeface = numberFace
            paint.textSize = big
            paint.letterSpacing = 0f
            paint.color = lineColor(topCentre)
            drawCentred(canvas, paint, format(t), cx, top + topCentre)
            paint.color = lineColor(botCentre)
            drawCentred(canvas, paint, format(d), cx, top + botCentre)

            if (b.complete) {
                drawTick(canvas, paint, cx, top + midCentre, tick)
            } else {
                paint.typeface = labelFace
                paint.textSize = labelFont
                paint.letterSpacing = 0.05f
                paint.color = lineColor(midCentre)
                drawCentred(canvas, paint, LABELS[i], cx, top + midCentre)
            }
        }
    }

    /** Draws text with its visual centre on [cy]. */
    private fun drawCentred(canvas: Canvas, paint: Paint, text: String, x: Float, cy: Float) {
        val fm = paint.fontMetrics
        canvas.drawText(text, x, cy - (fm.ascent + fm.descent) / 2f, paint)
    }

    /** White disc with a dark check mark, drawn on a 24-unit grid like the mockup's SVG. */
    private fun drawTick(canvas: Canvas, paint: Paint, cx: Float, cy: Float, size: Float) {
        val s = size / 24f
        val ox = cx - size / 2f
        val oy = cy - size / 2f
        paint.style = Paint.Style.FILL
        paint.color = TICK_BG
        canvas.drawCircle(cx, cy, 11.5f * s, paint)

        val check = Path().apply {
            moveTo(ox + 6.8f * s, oy + 12.6f * s)
            lineTo(ox + 10.2f * s, oy + 16f * s)
            lineTo(ox + 17.4f * s, oy + 8.8f * s)
        }
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2.6f * s
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        paint.color = TICK_FG
        canvas.drawPath(check, paint)
        paint.style = Paint.Style.FILL
    }

    fun describe(state: BucketState): String =
        listOf("Low" to state.low, "High" to state.high, "Peak" to state.peak).joinToString(", ") { (n, b) ->
            "$n ${format(b.done)} of ${format(b.target)}" + if (b.complete) " done" else ""
        }
}
