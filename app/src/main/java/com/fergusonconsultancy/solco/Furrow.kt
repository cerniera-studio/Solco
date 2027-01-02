package com.fergusonconsultancy.solco

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * A finger in the sand (2 Jan 2027, Job 49). Mechack: "ensure there's a fluidity, depth and clarity to the grain and I
 * want the user to 'feel' it."
 *
 * The sand itself moves; nothing is laid over it. Each cell of about 2 dp keeps how high it stands, how far its sand has been
 * carried, and how far it has been turned over. From those the picture of the sand is drawn again where the finger has been:
 * every grain is taken from where it lay and set down where it was pushed to ([FIELD] holds the move), the ripples are gone
 * where it was turned, and what stands is lit from the scene's own side, with the shadow it throws.
 *
 * A finger ploughs: sand heaps ahead of it and banks up on both sides. Behind it the walls hold for a moment, run down where they
 * are too steep to stand, and the wind's ripples come back. So a stroke closes from its far end, following the finger, and is
 * never wiped away at once.
 *
 * Free of Android. [feel] says what a fingertip would have met, for the phone to answer with.
 */
class Furrow(private val land: Land) {
    /** One cell, in px; [Land.even] is laid on the same cells. */
    val cell = land.touchCell
    val cols = land.touchCols; val rows = land.touchRows
    /** How far sand can be carried, in px: what a full channel of the field stands for. */
    val reach = 26f * land.dp

    private val n = cols * rows
    private val d = FloatArray(n)          // height, -1 the floor of a furrow
    private val turned = FloatArray(n)     // 0 as the wind left it, 1 turned over
    private val mx = FloatArray(n); private val my = FloatArray(n)   // how far its sand was carried, px
    private val age = FloatArray(n)        // ms since the finger was here
    private val run = FloatArray(n)        // how much sand is running through it now
    private val give = FloatArray(n)
    /** How much of this may show: none above the skyline, and little right under it. */
    private val open = FloatArray(n) {
        val i = it % cols; val j = it / cols
        val a = ((i * cell).toInt()).coerceIn(0, land.w - 1); val b = (((i + 1) * cell).toInt()).coerceIn(0, land.w - 1)
        ease((((j * cell) - max(land.skyline[a], land.skyline[b]) - 2f * land.dp) / (12f * land.dp)).coerceIn(0f, 1f))
    }
    private val rough = Rng(211).let { r -> FloatArray(4096) { r.next() } }
    private var tick = 0

    private var x0 = cols; private var x1 = -1; private var y0 = rows; private var y1 = -1
    /** Whether any of the sand is out of its place now. */
    val live: Boolean get() = x1 >= x0
    /** What is to be drawn again, in px. */
    val left: Float get() = (x0 - 1).coerceAtLeast(0) * cell
    val right: Float get() = min(land.w.toFloat(), (x1 + 2) * cell)
    val top: Float get() = (y0 - 1).coerceAtLeast(0) * cell
    val bottom: Float get() = min(land.h.toFloat(), (y1 + 2) * cell)

    private var px = 0f; private var py = 0f; private var held = false
    private var wayX = 0f; private var wayY = 0f

    /** How wide a fingertip presses there: less the further off the ground is. */
    fun span(y: Float): Float {
        val low = ((y - land.horizon) / (land.h - land.horizon)).coerceIn(0f, 1f)
        return (9f + 9f * low) * land.dp
    }
    fun sand(x: Float, y: Float, clear: Float): Boolean = y > land.skyline[x.toInt().coerceIn(0, land.w - 1)] + clear

    // ---- What the fingertip meets ----
    private var met = 0f; private var ridge = false; private var since = 0f
    /** The strongest thing met since last asked, 0 to 1: a little for the grain, more for a ripple's crest or a raked line. */
    fun feel(): Float { val q = met; met = 0f; return q }

    fun touch(x: Float, y: Float, down: Boolean) {
        if (!down) { held = false; return }
        if (!held) {
            wayX = 0f; wayY = 0f; since = 0f
            press(x, y, 0f)
            if (sand(x, y, 0f)) met = max(met, .5f)
        } else {
            val far = hypot(x - px, y - py)
            if (far < .5f) { press(x, y, 0f); return }
            // The way it is going, a little behind the finger, so a turn sweeps and never snaps
            val ease = min(1f, far / (10f * land.dp))
            wayX += ((x - px) / far - wayX) * ease; wayY += ((y - py) / far - wayY) * ease
            val k = ceil(far / (span(y) * .22f)).toInt().coerceIn(1, 400)
            for (i in 1..k) { val u = px + (x - px) * i / k; val v = py + (y - py) * i / k; press(u, v, far / k); meet(u, v, far / k) }
        }
        px = x; py = y; held = true
    }

    private fun meet(x: Float, y: Float, moved: Float) {
        if (!sand(x, y, 0f)) return
        since += moved
        val q = (y / cell).toInt().coerceIn(0, rows - 1) * cols + (x / cell).toInt().coerceIn(0, cols - 1)
        val g = land.even?.get(q) ?: 1f
        if (!ridge && g < .93f) { ridge = true; met = max(met, .72f); since = 0f }
        else if (ridge && g > 1.06f) ridge = false
        if (since > 7f * land.dp) { since = 0f; met = max(met, .24f) }
    }

    private fun press(x: Float, y: Float, moved: Float) {
        val r = span(y)
        if (!sand(x, y, r * .5f)) return
        val out = r * 2.3f
        // The ground lies away from the eye, so what is round on it is drawn shallower than it is wide
        val flat = .74f
        val i0 = ((x - out) / cell).toInt().coerceIn(2, cols - 3); val i1 = ((x + out) / cell).toInt().coerceIn(2, cols - 3)
        val j0 = ((y - out * flat) / cell).toInt().coerceIn(2, rows - 3); val j1 = ((y + out * flat) / cell).toInt().coerceIn(2, rows - 3)
        val way = hypot(wayX, wayY)
        for (j in j0..j1) for (i in i0..i1) {
            val at = j * cols + i
            val dx = (i + .5f) * cell - x; val dy = ((j + .5f) * cell - y) / flat
            val far = hypot(dx, dy)
            val q = far / r + (rough[(j * 61 + i * 17) and 4095] - .5f) * .07f
            if (q >= 2.3f) continue
            val ux = if (far > .01f) dx / far else 0f; val uy = if (far > .01f) dy / far else 0f
            val ahead = if (way > .05f) (ux * wayX + uy * wayY).coerceIn(-1f, 1f) else 0f
            if (q < 1f) {
                // The fingertip: round, and steep at its rim
                val k = 1f - q * q; val to = -sqrt(k) * (.55f + .45f * k)
                if (d[at] > to) d[at] += (to - d[at]) * .62f
            } else if (d[at] > -.10f) {
                // What it displaced: heaped ahead of it, banked beside it, nothing behind
                val k = (q - 1f) / 1.3f; val m = 6.75f * k * (1f - k) * (1f - k) * (if (k < .12f) .7f + 2.5f * k else 1f)
                val to = m * (.50f + .38f * ahead)
                if (d[at] < to) d[at] += (to - d[at]) * (if (moved > 0f) .5f else .35f)
            }
            turned[at] = max(turned[at], ease(((1.75f - q) / .75f).coerceIn(0f, 1f)))
            // The sand under it goes with it; the sand beside it is shouldered aside
            val s = 1f - q / 2.3f; val grip = s * s * (3f - 2f * s)
            val aside = r * .55f * q * grip * 1.5f
            val wantX = ux * aside; val wantY = uy * aside * flat
            mx[at] += (wantX - mx[at]) * .10f + wayX * moved * grip * .62f
            my[at] += (wantY - my[at]) * .10f + wayY * moved * grip * .62f
            val m = hypot(mx[at], my[at]); val most = r * 1.15f
            if (m > most) { mx[at] *= most / m; my[at] *= most / m }
            age[at] = 0f
            if (moved > 0f) run[at] = max(run[at], grip * min(1f, moved / (r * .12f)) * .8f)
        }
        x0 = min(x0, i0); x1 = max(x1, i1); y0 = min(y0, j0); y1 = max(y1, j1)
    }

    /** The sand moves on by [ms]. Returns whether any of it is still out of its place. */
    fun step(ms: Float): Boolean {
        if (!live) return false
        tick++
        if (held) press(px, py, 0f)
        // Running sand can spread a cell a frame
        val a0 = max(2, x0 - 1); val a1 = min(cols - 3, x1 + 1); val b0 = max(2, y0 - 1); val b1 = min(rows - 3, y1 + 1)
        for (j in b0..b1) give.fill(0f, j * cols + a0, j * cols + a1 + 2)
        give.fill(0f, (b1 + 1) * cols + a0, (b1 + 1) * cols + a1 + 2)
        val t = min(1f, ms / 16.67f)
        for (j in b0..b1) for (i in a0..a1) {
            val q = j * cols + i
            // A wall stands while it is fresh, then can hold less and less
            val stands = STEEP * (1f - .62f * loosed(age[q]))
            for (s in 0..1) {
                val o = if (s == 0) q + 1 else q + cols
                val diff = d[q] - d[o]; val over = abs(diff) - stands * (.75f + .5f * rough[(q * 7 + s) and 4095])
                if (over > 0f) {
                    val m = over * .22f * t * (if (diff > 0f) 1f else -1f)
                    give[q] -= m; give[o] += m
                    run[q] = min(1f, run[q] + abs(m) * 9f); run[o] = min(1f, run[o] + abs(m) * 9f)
                }
            }
        }
        val calm = exp(-ms / 130f)
        var m0 = cols; var m1 = -1; var n0 = rows; var n1 = -1
        for (j in b0..b1) for (i in a0..a1) {
            val q = j * cols + i
            age[q] += ms
            val w = loosed(age[q]) * ms
            val fill = exp(-w / 620f); val back = exp(-w / 760f)
            d[q] = (d[q] + give[q]) * fill
            turned[q] *= back
            mx[q] *= back; my[q] *= back
            run[q] *= calm
            if (abs(d[q]) < .006f && turned[q] < .02f && abs(mx[q]) + abs(my[q]) < .25f) { d[q] = 0f; turned[q] = 0f; mx[q] = 0f; my[q] = 0f; run[q] = 0f }
            else { if (i < m0) m0 = i; if (i > m1) m1 = i; if (j < n0) n0 = j; if (j > n1) n1 = j }
        }
        x0 = m0; x1 = m1; y0 = n0; y1 = n1
        if (!live && !held) clear()
        return live
    }

    /** How far sand left alone this long has let go, 0 to 1. */
    private fun loosed(ms: Float) = ease(((ms - HOLD) / 800f).coerceIn(0f, 1f))

    fun clear() {
        if (live) { d.fill(0f); turned.fill(0f); mx.fill(0f); my.fill(0f); run.fill(0f) }
        x0 = cols; x1 = -1; y0 = rows; y1 = -1; held = false
    }

    /**
     * The field, one value a cell, opaque: red, how much lighter or darker its sand now is (102 as it was); green and blue, how
     * far its sand was carried across and down ([reach] either way of 128). The picture is read back through it.
     */
    fun field(out: IntArray) {
        out.fill(STILL)
        if (!live) return
        val even = land.even; val side = land.side; val dir = if (side > 0f) 1 else -1
        for (j in max(2, y0 - 1)..min(rows - 3, y1 + 1)) {
            // How deep the finger went here, in cells
            val deep = span((j + .5f) * cell) * .52f / cell
            for (i in max(8, x0 - 1)..min(cols - 9, x1 + 1)) {
                val q = j * cols + i; val o = open[q]
                if (o <= 0f) continue
                val h = d[q]
                val gx = (d[q + 1] - d[q - 1] + .5f * (d[q + 1 - cols] - d[q - 1 - cols] + d[q + 1 + cols] - d[q - 1 + cols])) * .25f * deep
                val gy = (d[q + cols] - d[q - cols] + .5f * (d[q + cols - 1] - d[q - cols - 1] + d[q + cols + 1] - d[q - cols + 1])) * .25f * deep
                if (h == 0f && turned[q] < .01f && mx[q] == 0f && my[q] == 0f && gx == 0f && gy == 0f) continue
                var lit = (-gx * side * ACROSS + LOW + gy * AWAY) / (LOW * sqrt(1f + gx * gx + gy * gy))
                // What stands between it and the light throws its shadow here
                var shade = 0f
                for (k in 1..7) shade = max(shade, (d[q + dir * k] - h) * deep - k * .46f)
                lit = max(0f, lit) * (1f - .72f * min(1f, shade * 1.1f)) + .10f
                lit *= 1f + .22f * min(0f, h) + .10f * max(0f, h)
                var gain = lit.coerceIn(.05f, 4f).let { sqrt(it) }.coerceIn(.26f, 1.62f)
                // Where it has been turned the ripples are gone
                if (even != null && turned[q] > 0f) {
                    val si = (i - mx[q] / cell).toInt().coerceIn(0, cols - 1); val sj = (j - my[q] / cell).toInt().coerceIn(0, rows - 1)
                    gain *= 1f + (even[sj * cols + si] - 1f) * turned[q] * .92f
                }
                // and its grains lie as they fell; those still running catch the light and lose it
                val grain = rough[(j * 131 + i * 37) and 4095] - .5f
                gain *= 1f + grain * .16f * turned[q]
                val runs = run[q]
                var rx = mx[q]; var ry = my[q]
                if (runs > .02f) {
                    val a = rough[(j * 197 + i * 53 + tick * 811) and 4095] - .5f; val b = rough[(j * 89 + i * 211 + tick * 1361) and 4095] - .5f
                    gain *= 1f + a * .34f * runs
                    rx += a * 1.5f * land.dp * runs; ry += b * 1.5f * land.dp * runs
                }
                // Nothing may be fetched from the sky
                var hold = o
                val fromY = (j + .5f) * cell - ry * o
                if (fromY < land.skyline[((i + .5f) * cell - rx * o).toInt().coerceIn(0, land.w - 1)] + land.dp) hold = 0f
                val c = ((1f + (gain - 1f) * o) * 102f + .5f).toInt().coerceIn(0, 255)
                val u = (rx * hold / reach * 127f + 128.5f).toInt().coerceIn(1, 255); val v = (ry * hold / reach * 127f + 128.5f).toInt().coerceIn(1, 255)
                out[q] = (0xFF shl 24) or (c shl 16) or (u shl 8) or v
            }
        }
    }

    /** The same as plain light and shade, for an Android too old to read the picture through the field: 0xAARRGGBB, straight alpha. */
    fun shade(out: IntArray) {
        field(out)
        val lit = land.palette[7]; val p = land.palette[0]; val dark = (p shr 1) and 0x7F7F7F
        for (q in out.indices) {
            val b = ((out[q] shr 16) and 255) / 102f - 1f
            val a = (abs(b) * 255f * .8f).toInt().coerceIn(0, 200)
            out[q] = if (a == 0) 0 else (a shl 24) or (if (b > 0f) lit else dark)
        }
    }

    companion object {
        /** A cell with nothing to say: as light as it was, and carried nowhere. */
        const val STILL = (0xFF shl 24) or (102 shl 16) or (128 shl 8) or 128
        /** How long a wall of sand holds before it lets go, in ms. */
        private const val HOLD = 420f
        /** The steepest it stands when fresh, between one cell and the next. */
        private const val STEEP = .34f
        // The light on it: always low enough to model it, and from the scene's own side
        private const val ACROSS = .74f
        private const val LOW = .46f
        private const val AWAY = .34f
        private fun ease(x: Float) = x * x * (3f - 2f * x)
    }
}
