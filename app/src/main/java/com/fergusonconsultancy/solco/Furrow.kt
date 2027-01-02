package com.fergusonconsultancy.solco

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * A finger in the sand (2 Jan 2027): it presses a furrow, the sand it moves banks up on either side, and once the
 * finger has gone the walls slump and the furrow fills. It is a low relief laid over [Land]'s picture, lit from the
 * same side, so the sand's own grain shows through it. Nothing above the skyline can be touched.
 *
 * Free of Android. Cells of about 2 dp: soft edges cost nothing under grain this close.
 */
class Furrow(private val land: Land) {
    private val cell = max(2f, 2f * land.dp)
    val cols = ceil(land.w / cell).toInt(); val rows = ceil(land.h / cell).toInt()
    /** How wide and tall the relief is when laid over the picture, in px. */
    val spanX = cols * cell; val spanY = rows * cell
    private val d = FloatArray(cols * rows)
    private val rough = Rng(211).let { r -> FloatArray(4096) { r.next() } }
    private var x0 = cols; private var x1 = -1; private var y0 = rows; private var y1 = -1
    /** Whether anything is pressed in the sand now. */
    val live: Boolean get() = x1 >= x0
    private var px = 0f; private var py = 0f; private var held = false

    /** How wide a fingertip presses there: less the further off the ground is. */
    fun reach(y: Float): Float {
        val low = ((y - land.horizon) / (land.h - land.horizon)).coerceIn(0f, 1f)
        return (8f + 9f * low) * land.dp
    }
    fun sand(x: Float, y: Float, clear: Float): Boolean = y > land.skyline[x.toInt().coerceIn(0, land.w - 1)] + clear

    fun touch(x: Float, y: Float, down: Boolean) {
        if (!down) { held = false; return }
        if (!held) press(x, y) else {
            val far = hypot(x - px, y - py); val n = ceil(far / (reach(y) * .35f)).toInt().coerceIn(1, 400)
            for (i in 1..n) press(px + (x - px) * i / n, py + (y - py) * i / n)
        }
        px = x; py = y; held = true
    }

    private fun press(x: Float, y: Float) {
        val r = reach(y)
        if (!sand(x, y, r * .6f)) return
        val out = r * 1.9f
        val i0 = ((x - out) / cell).toInt().coerceIn(1, cols - 2); val i1 = ((x + out) / cell).toInt().coerceIn(1, cols - 2)
        // The ground lies away from the eye, so what is round on it is drawn shallower than it is wide
        val flat = .72f
        val j0 = ((y - out * flat) / cell).toInt().coerceIn(1, rows - 2); val j1 = ((y + out * flat) / cell).toInt().coerceIn(1, rows - 2)
        for (j in j0..j1) for (i in i0..i1) {
            val cx = (i + .5f) * cell; val cy = (j + .5f) * cell
            if (cy < land.skyline[min(land.w - 1, cx.toInt())]) continue
            val q = hypot(cx - x, (cy - y) / flat) / r + (rough[(j * 61 + i * 17) and 4095] - .5f) * .16f
            val at = j * cols + i
            if (q < 1f) { val k = 1f - q * q; d[at] = min(d[at], -k * (.55f + .45f * k)) }
            else if (q < 1.9f && d[at] > -.06f) { val k = (q - 1f) / .9f; val m = 4f * k * (1f - k) * (1f - k) * 1.69f; d[at] = max(d[at], .42f * m) }
        }
        x0 = min(x0, i0); x1 = max(x1, i1); y0 = min(y0, j0); y1 = max(y1, j1)
    }

    /** The sand slumps back, by [ms]. Returns whether any of the furrow is left. */
    fun step(ms: Float): Boolean {
        if (!live) return false
        if (held) return true
        // Steep walls fall first: each cell gives a little to its neighbours as it sinks back
        val keep = exp(-ms / FILL); val give = min(.24f, ms / 260f)
        var left = 0f
        for (j in y0..y1) for (i in x0..x1) {
            val q = j * cols + i
            val round = (d[q - 1] + d[q + 1] + d[q - cols] + d[q + cols]) * .25f
            val v = (d[q] + (round - d[q]) * give) * keep
            d[q] = if (abs(v) < .004f) 0f else v
            left = max(left, abs(v))
        }
        if (left < .03f) clear()
        return live
    }

    fun clear() {
        if (live) d.fill(0f)
        x0 = cols; x1 = -1; y0 = rows; y1 = -1; held = false
    }

    /** The relief as light and shade to lay over the picture: 0xAARRGGBB, straight alpha, [cols] by [rows]. */
    fun shade(out: IntArray) {
        out.fill(0)
        if (!live) return
        val lit = land.palette[7]; val side = land.side
        // The finish's own shade, deeper
        val p = land.palette[0]; val dark = ((p shr 1) and 0x7F0000) or ((p shr 1) and 0x7F00) or ((p shr 1) and 0x7F)
        for (j in y0..y1) for (i in x0..x1) {
            val q = j * cols + i
            val gx = d[q + 1] - d[q - 1]; val gy = d[q + cols] - d[q - cols]
            // The walls that face the light catch it; the others, and the floor, lie in shade
            val b = (-gx * side * 1.25f - gy * .55f) + min(0f, d[q]) * .34f + max(0f, d[q]) * .22f
            val k = (abs(b) * (if (b > 0f) .62f else .95f) * (.72f + .56f * rough[(j * 61 + i * 17) and 4095])).coerceIn(0f, if (b > 0f) .55f else .72f)
            val a = (k * 255f).toInt()
            if (a > 0) out[q] = (a shl 24) or (if (b > 0f) lit else dark)
        }
    }

    companion object {
        /** How fast a furrow fills once the finger has gone, in ms. */
        const val FILL = 900f
    }
}
