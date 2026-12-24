package com.fergusonconsultancy.solco

import android.app.Activity
import android.content.Context
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.cerniera.kit.Card
import com.cerniera.kit.primary
import com.cerniera.kit.px

/**
 * Velatura (24 Dec 2026): a glaze, a thin veil of colour laid over a painting. The sun and moon on every
 * style dim and soften under the real cloud, as Cielo's own sun does, and lift again when the sky clears.
 * Notturno's planets fade with them (Mechack's yes, the same day).
 *
 * The cloud is the share of the sky covered, 0 to 1, from the reading [Weather] keeps for the sky's place:
 * measured while it is under an hour and a half old (Cielo's own limit), then the forecast for the hour on
 * the clock. With neither, nothing is known and the disc is left clear.
 */
object Velatura {
    const val KEY = "velatura"
    /** How long the glaze takes to thicken or lift while it is being watched. */
    const val GLIDE = 2400L

    @JvmStatic fun on(c: Context) = Prefs.of(c).getBoolean(KEY, true)
    fun setOn(c: Context, on: Boolean) = Prefs.of(c).edit().putBoolean(KEY, on).apply()

    /** The cloud over the sky's place now, or null when it isn't known. */
    fun cloud(c: Context, now: Long = System.currentTimeMillis()): Float? {
        val wx = Weather.now(c)
        val (from, hours) = Weather.cloudHours(c)
        return VelaturaRules.cloud(now, wx?.at ?: 0L, wx?.cloud ?: 0f, from, hours)
    }

    /** How thick the glaze lies: 0 clear to 1 overcast. */
    fun veil(c: Context): Float = if (on(c)) cloud(c) ?: 0f else 0f

    /** For Diagnostics. */
    fun describe(c: Context): String {
        val v = cloud(c) ?: return "not known"
        val wx = Weather.now(c)
        val measured = wx != null && System.currentTimeMillis() - wx.at in 0..VelaturaRules.FRESH
        return "${(v * 100).toInt()}%, " + (if (measured) "read ${java.text.SimpleDateFormat("HH:mm", java.util.Locale.UK).format(java.util.Date(wx!!.at))}" else "from the hour's forecast") +
            if (on(c)) "" else " (Velatura off)"
    }
}

/** The glaze itself, free of Android so it can be checked off the phone. */
object VelaturaRules {
    const val FRESH = 90 * 60_000L
    private const val HOUR = 3_600_000L

    /** Measured cloud while fresh, else the kept forecast's for this hour, else null. [hours] in %, the first starting at [from]. */
    fun cloud(now: Long, at: Long, measured: Float, from: Long, hours: FloatArray): Float? {
        if (at > 0L && now - at in 0..FRESH) return (measured / 100f).coerceIn(0f, 1f)
        if (from <= 0L || now < from) return null
        val h = hours.getOrNull(((now - from) / HOUR).toInt()) ?: return null
        return if (h.isNaN()) null else (h / 100f).coerceIn(0f, 1f)
    }

    /** A little cloud barely shows and the last of it adds little: the change lies in the middle. */
    fun ease(veil: Float): Float { val v = veil.coerceIn(0f, 1f); return v * v * (3f - 2f * v) }

    /** How far the rim softens, as a share of the disc's radius. */
    fun soft(e: Float) = .42f * e

    /** Light the cloud scatters round the disc: strongest through thin cloud, faint and even under thick. */
    fun halo(e: Float, day: Boolean) = if (e <= 0f) 0f else (if (day) .96f else .70f) * e * (1f - e) + (if (day) .10f else .07f) * e

    // The disc made of grain (Style.sandDisc). [k] is how much of the disc lies at a spot, its rim already softened.
    private fun step(a: Float, b: Float, x: Float) = ease((x - a) / (b - a))

    /** The share of the style's own grain that gives way to the disc: all of it within, from the first thin cloud. */
    fun clears(k: Float, e: Float) = step(.05f, .6f, k) * (5f * e).coerceAtMost(1f)

    /** The share of spots that hold a grain of the disc's own: packed within, scattered at the rim. */
    fun sand(k: Float, e: Float) = .8f * ease(k) * (1.6f * e).coerceAtMost(1f)

    /** What is left of the smooth disc behind its grain: all of it under a clear sky, none under an overcast. */
    fun film(e: Float) = 1f - e

    /** The grains are lit a little brighter than the smooth disc, since black shows between them. */
    fun lit(e: Float, day: Boolean) = 1f + (if (day) .42f else .55f) * e

    /** A planet's light through the cloud: a point has no rim to soften, so it only fades, almost out under an overcast. */
    fun spark(veil: Float) = 1f - .92f * ease(veil)

    /** The disc's colour under the glaze: most of its warmth goes to grey, then it sinks towards the finish's own ground. */
    fun glaze(col: Int, ground: Int, e: Float, day: Boolean): Int {
        if (e <= 0f) return col
        fun ch(c: Int, s: Int) = ((c shr s) and 0xFF).toFloat()
        val l = .299f * ch(col, 16) + .587f * ch(col, 8) + .114f * ch(col, 0)
        val sink = (if (day) .44f else .26f) * e
        fun mix(s: Int, cool: Float): Int {
            val grey = ch(col, s) + (l * cool - ch(col, s)) * .8f * e
            return (grey + (ch(ground, s) - grey) * sink + .5f).toInt().coerceIn(0, 255)
        }
        return (mix(16, .985f) shl 16) or (mix(8, 1f) shl 8) or mix(0, 1.025f)
    }
}

/** Settings, under the Sky card's switches: the cloud coming over the sun on the preview, whatever the day. */
fun Activity.velaturaShow(card: Card, show: () -> Unit) {
    card.addView(FrameLayout(this).apply {
        setPadding(px(18), px(4), px(18), px(18))
        addView(primary("Show me the cloud", filled = false) { show() }, FrameLayout.LayoutParams(-1, -2))
    }, LinearLayout.LayoutParams(-1, -2))
}
