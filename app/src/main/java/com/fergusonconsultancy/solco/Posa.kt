package com.fergusonconsultancy.solco

import android.content.Context
import android.net.Uri
import kotlin.math.abs
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Posa (20 Dec 2026): the grain settles round the widgets on the home screen. "Posa" is how a thing is
 * laid to rest. Two styles only, by Mechack's choice from the browser preview: Tronco and Stagione.
 *
 * The places come from Fold Widgets' Live mode, which sees Cerniera's widgets in the launcher's own
 * layout once a page is at rest. Without Live mode, or on a page with no Cerniera widgets, there is
 * nothing to settle round and every grain lies at home.
 */
object Posa {
    const val CHANGED = "com.cerniera.WIDGET_PLACES"
    const val KEY = "posa"
    private val URI: Uri = Uri.parse("content://com.fergusonconsultancy.foldwidgets.look/places")

    /** What Fold Widgets last saw: whether its eyes are open, and the places on a page of this size. */
    class Seen(val live: Boolean, val places: List<PosaRules.Box>)

    @JvmStatic fun on(c: Context) = Prefs.of(c).getBoolean(KEY, true)
    fun setOn(c: Context, on: Boolean) = Prefs.of(c).edit().putBoolean(KEY, on).apply()

    /** Null when Fold Widgets isn't installed, or is a build from before Posa. */
    fun read(c: Context, w: Int, h: Int): Seen? = runCatching {
        c.contentResolver.query(URI, null, null, null, null)?.use { cur ->
            // An older Fold Widgets answers every path with the look itself, which has no places in it
            val l = cur.getColumnIndex("left")
            if (l < 0) return@use null
            val t = cur.getColumnIndexOrThrow("top"); val bw = cur.getColumnIndexOrThrow("width"); val bh = cur.getColumnIndexOrThrow("height")
            val sw = cur.getColumnIndexOrThrow("screen_w"); val sh = cur.getColumnIndexOrThrow("screen_h")
            val out = ArrayList<PosaRules.Box>()
            while (cur.moveToNext()) {
                // Places measured on the other screen, or the other way up, are not this page's
                if (abs(cur.getInt(sw) - w) > 2 || abs(cur.getInt(sh) - h) > 2) continue
                out += PosaRules.Box(cur.getFloat(l), cur.getFloat(t), cur.getFloat(bw), cur.getFloat(bh))
            }
            Seen(cur.extras?.getBoolean("live") == true, out)
        }
    }.getOrNull()
}

/**
 * Where each grain rests for a page's widgets, free of Android so it can be tested off the phone.
 * Both styles record something, so each yields only in the direction that leaves its record true.
 */
object PosaRules {
    /** A widget's place on the glass, px. */
    data class Box(val x: Float, val y: Float, val w: Float, val h: Float)

    /** How far the grain yields, dp: "Clear" in the preview. */
    const val YIELD = 24f

    private fun smooth(v: Float): Float { val t = v.coerceIn(0f, 1f); return t * t * (3f - 2f * t) }

    /**
     * Tronco, a knot in wood. Rings nearer the hinge than the widget stay put; beyond it they all rise
     * together, by an amount that depends only on the angle. The stretch lies wholly beneath the widget,
     * so every ring past it keeps its width, which is that day's use.
     */
    fun knot(hx: FloatArray, hy: FloatArray, n: Int, cx: Float, cy: Float, dp: Float, boxes: List<Box>, tx: FloatArray, ty: FloatArray) {
        val most = YIELD * 1.7f * dp
        for (b in boxes) {
            val x1 = b.x + b.w; val y1 = b.y + b.h
            for (i in 0 until n) {
                val dx = hx[i] - cx; val dy = hy[i] - cy
                val r = max(1f, hypot(dx, dy)); val ux = dx / r; val uy = dy / r
                var t0 = 0f; var t1 = 1e9f
                if (abs(ux) < 1e-6f) { if (cx < b.x || cx > x1) continue } else {
                    val p = (b.x - cx) / ux; val q = (x1 - cx) / ux
                    t0 = max(t0, min(p, q)); t1 = min(t1, max(p, q))
                }
                if (abs(uy) < 1e-6f) { if (cy < b.y || cy > y1) continue } else {
                    val p = (b.y - cy) / uy; val q = (y1 - cy) / uy
                    t0 = max(t0, min(p, q)); t1 = min(t1, max(p, q))
                }
                if (t1 <= t0 || r < t0) continue
                val seg = t1 - t0
                val m = most * smooth(seg / (YIELD * 5f * dp)) * smooth((r - t0) / seg)
                tx[i] += ux * m; ty[i] += uy * m
            }
        }
    }

    /**
     * Stagione, light parting. Each grain turns about the hinge and never moves nearer or further, so a
     * ray keeps its length, which is that day's daylight. The lean fades by the ray's tip ([len], px from
     * the hinge), so every tip stays on its own day.
     */
    fun part(hx: FloatArray, hy: FloatArray, n: Int, cx: Float, cy: Float, dp: Float, len: FloatArray, boxes: List<Box>, tx: FloatArray, ty: FloatArray) {
        if (boxes.isEmpty()) return
        for (i in 0 until n) {
            val dx = hx[i] - cx; val dy = hy[i] - cy
            val r = max(1f, hypot(dx, dy))
            val keep = (1f - smooth((r / max(1f, len[i]) - .82f) / .16f)) * smooth(r / (90f * dp))
            if (keep <= 0f) continue
            var along = 0f
            for (b in boxes) {
                val a = b.w / 2f; val h = b.h / 2f
                val most = min(YIELD * dp, .4f * min(a, h)); val fade = most * 3.6f
                val ex = (hx[i] - b.x - a) / a; val ey = (hy[i] - b.y - h) / h
                val q = abs(ex * ex * ex) + abs(ey * ey * ey)
                if (q < 1e-9f) continue
                val f = cbrt(q); val k = 1f / (f * f)
                var nx = ex * abs(ex) * k / a; var ny = ey * abs(ey) * k / h
                val g = hypot(nx, ny); nx /= g; ny /= g
                val m = if (f < 1f) most * f * f else most * exp(-(f - 1f) / g / fade)
                along += m * (-nx * dy + ny * dx) / r
            }
            val turn = along * keep / r
            if (abs(turn * r) < .05f * dp) continue
            val c = cos(turn); val s = sin(turn)
            tx[i] = dx * c - dy * s - dx; ty[i] = dx * s + dy * c - dy
        }
    }
}
