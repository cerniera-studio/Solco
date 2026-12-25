package com.fergusonconsultancy.solco

import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Crinale (25 Dec 2026): the last seven days as seven ridges, one behind another. Across each runs its day,
 * midnight at the left to midnight at the right, and it rises where the phone was open. Today's stands
 * nearest and grows as the day goes; the hours still to come are level ground.
 *
 * All seven are drawn to one scale, the week's busiest hour, so a full day stands above a quiet one. A ridge
 * takes the light on the side that faces the sun or moon, and hides what stands behind it.
 *
 * Pure arithmetic, free of Android.
 */
class Ridges(private val w: Int, private val h: Int, private val dp: Float, days: Array<FloatArray?>, private val now: Float, private val lightRight: Boolean) {
    private val step = 2f * dp
    private val cols = (w / step).toInt() + 2
    /** Each ridge's level ground and its crest, column by column; 0 is the oldest and furthest. */
    private val ground = Array(DAYS) { FloatArray(cols) }
    private val crest = Array(DAYS) { FloatArray(cols) }

    init {
        // Never drawn against less than a third of an hour, so a stray minute isn't a mountain
        var most = 20f
        for (d in days) if (d != null) for (v in d) if (v > most) most = v
        for (d in 0 until DAYS) {
            val day = days.getOrNull(d + days.size - DAYS)
            val base = h * (TOP + SPAN * d); val amp = h * (.135f + .017f * d)
            // Rock, not a chart: each day's own roughness, finer and finer, more of it where the ridge is high
            val s = 31 * d + 7
            for (i in 0 until cols) {
                val x = i * step / w
                val use = if (day == null) 0f else (use(day, x * 24f, if (d == DAYS - 1) now else 24f) / most).pow(.8f)
                val broad = noise(x * 3.3f, s) * .65f + noise(x * 7.3f, s + 3) * .35f
                val fine = noise(x * 19f, s + 5) * .5f + noise(x * 47f, s + 8) * .20f
                ground[d][i] = base - amp * .13f * broad
                crest[d][i] = ground[d][i] - amp * (use + (.030f + .09f * use) * fine)
            }
        }
    }

    /** Minutes of use about hour [t] of the day, run together smoothly so an hour's edge is a slope, not a step; none after [until]. */
    private fun use(day: FloatArray, t: Float, until: Float): Float {
        var acc = 0f; var all = 0f
        val part = until - floor(until)
        // Each hour's minutes stand at its middle and spread about an hour and a quarter either way: the
        // day's shape, not its minutes, with no step where one hour meets the next
        for (hr in -4 until 28) {
            val off = hr + .5f - t
            val g = exp(-off * off / 3.1f)
            all += g
            if (hr !in 0..23) continue
            // This hour has only been part lived, so its minutes stand on the part that has passed
            acc += g * when { hr > until -> 0f; hr + 1 > until -> min(60f, day[hr] / part.coerceAtLeast(.34f)); else -> day[hr] }
        }
        return acc / all
    }

    private fun noise(x: Float, seed: Int): Float {
        val i = floor(x).toInt(); val f = x - i; val u = f * f * (3f - 2f * f)
        fun v(n: Int): Float { var q = n * 374761393 + seed * 668265263; q = (q xor (q ushr 13)) * 1274126177; return ((q xor (q ushr 16)) and 0xFFFF) / 32767.5f - 1f }
        return v(i) + (v(i + 1) - v(i)) * u
    }

    private fun at(a: FloatArray, x: Float): Float {
        val p = (x / step).coerceIn(0f, cols - 1.001f); val i = p.toInt()
        return a[i] + (a[i + 1] - a[i]) * (p - i)
    }

    /** The skyline at [x], to set the sun or moon above it. */
    fun skyline(x: Float): Float { var y = h.toFloat(); for (c in crest) y = min(y, at(c, x)); return y }

    /** Whether a grain lies at (x, y) on ridge [d]: thick on its crest and lit face, thinning into its own shade below. */
    private fun stone(x: Float, y: Float, d: Int, rng: Rng): Boolean {
        val c = crest[d]
        val below = y - at(c, x)
        // The face towards the light: a crest falling to the right faces right
        val run = 9f * dp
        tilt = (at(c, x + run) - at(c, x - run)) / (2f * run)
        if (!lightRight) tilt = -tilt
        // Gullies down the face, leaning the way the slope falls
        val gully = .5f + .5f * noise((x - tilt * below * .7f) / (13f * dp), 90 + d)
        lit = .30f + .70f * VelaturaRules.ease((tilt + .38f) / .85f)
        val deep = h * (.030f + .0085f * d)
        val rise = ((at(ground[d], x) - at(c, x)) / (h * .08f)).coerceIn(0f, 1f)
        val face = lit * (.84f + .16f * gully) * exp(-below / (deep * (.72f + .5f * rise)))
        rim = below < 1.7f * dp
        return rng.next() <= (if (rim) .55f + .4f * lit else .76f * face + .012f)
    }
    private var tilt = 0f
    private var lit = 0f
    private var rim = false

    private fun put(k: Int, x: Float, y: Float, d: Int, hash: FloatArray, hx: FloatArray, hy: FloatArray, col: ByteArray, day: FloatArray, rng: Rng) {
        hx[k] = x; hy[k] = y; hash[k] = rng.next(); day[k] = d.toFloat()
        col[k] = when {
            d == DAYS - 1 && rim -> if (x < w * now / 24f) 1 else 2
            // The two nearest in the finish's own grain, the days behind them in its shade
            d >= DAYS - 2 -> 0
            else -> if (rng.next() < .035f * d * lit) 0 else 2
        }.toByte()
    }

    /** Whether grain of ridge [day] lies out of sight behind a nearer one at rest. */
    fun hidden(day: Float) = day >= HIDDEN

    /** Lays the ridges, and at night the stars. [day] takes each grain's ridge, plus [HIDDEN] if a nearer one hides it at rest, or -1 for the sky. Returns how many. */
    fun lay(cap: Int, night: Boolean, hx: FloatArray, hy: FloatArray, col: ByteArray, hash: FloatArray, day: FloatArray): Int {
        val rng = Rng(191)
        val budget = (cap * .97f).toInt()
        val top = h * .30f
        var k = 0
        val span = h - top
        val sky = FloatArray(cols) { skyline(it * step) }
        var tries = (cap * 5f).toInt()
        while (k < budget && tries-- > 0) {
            val x = rng.next() * w; val y = top + rng.next() * span
            var d = DAYS - 1
            while (d >= 0 && at(crest[d], x) > y) d--
            if (d < 0) continue
            if (stone(x, y, d, rng)) { put(k, x, y, d, hash, hx, hy, col, day, rng); k++ }
            // The rock a nearer ridge hides, wherever the fold will bare it: laid now, shown only then
            var bare = 1e9f
            for (b in d - 1 downTo 0) {
                bare = min(bare, at(ground[b + 1], x))
                if (y > bare + 2f * dp) break
                if (k >= budget || at(crest[b], x) > y || !stone(x, y, b, rng)) continue
                put(k, x, y, b, hash, hx, hy, col, day, rng); day[k] = day[k] + HIDDEN; k++
            }
        }
        // The sky: a few stars at night, thicker higher up; almost nothing by day
        var stars = (w / dp * h / dp * (if (night) .0016f else .0002f)).toInt()
        while (stars-- > 0 && k < cap) {
            val x = rng.next() * w; val y = rng.next() * h * .5f
            if (y > sky[(x / step).toInt()] - 6f * dp || rng.next() < y / h) continue
            hx[k] = x; hy[k] = y; hash[k] = rng.next(); col[k] = (if (rng.next() < .45f) 0 else 2).toByte(); day[k] = -1f
            k++
        }
        return k
    }

    private val front = FloatArray(cols)
    private val stand = Array(DAYS) { FloatArray(cols) }

    /**
     * The fold, [el] ms in: the week rises out of the ground, the oldest day first as the phone opens, today
     * first as it closes. A ridge standing hides whatever is behind it, all the way up. Returns false once all stand.
     */
    fun rise(el: Float, open: Boolean, fast: Boolean, n: Int, hx: FloatArray, hy: FloatArray, day: FloatArray, oy: FloatArray): Boolean {
        val each = if (fast) EACH_FAST else EACH; val lag = if (fast) LAG_FAST else LAG
        if (el >= each + lag * (DAYS - 1)) return false
        front.fill(1e9f)
        for (d in DAYS - 1 downTo 0) {
            val t = ((el - lag * (if (open) d else DAYS - 1 - d)) / each).coerceIn(0f, 1f)
            // Up quickly, a little past, and down to rest: grain is soft
            val u = t - 1f
            val s = 1f + (GIVE + 1f) * u * u * u + GIVE * u * u
            for (i in 0 until cols) {
                val y = ground[d][i] + (crest[d][i] - ground[d][i]) * s
                stand[d][i] = front[i] // the nearest crest in front of this day
                front[i] = min(front[i], y)
            }
            sunk[d] = 1f - s
        }
        for (i in 0 until n) {
            val d = day[i].toInt() % HIDDEN.toInt()
            if (d < 0) { oy[i] = 0f; continue }
            val down = (at(ground[d], hx[i]) - at(crest[d], hx[i])) * sunk[d]
            oy[i] = if (hy[i] + down > at(stand[d], hx[i]) + .5f * dp) AWAY else down
        }
        return true
    }
    private val sunk = FloatArray(DAYS)

    companion object {
        const val DAYS = 7
        private const val TOP = .465f
        private const val SPAN = .083f
        /** How long each ridge takes to stand, and how long after the last the next sets out, ms. */
        const val EACH = 760f
        const val EACH_FAST = 520f
        const val LAG = 105f
        const val LAG_FAST = 62f
        const val GIVE = .9f
        const val HIDDEN = 10f
        /** Off the glass: where a grain waits while a nearer ridge hides it. */
        const val AWAY = 1e5f

        /** The hour it is, 0 to 24, for how far today's ridge has come. */
        fun now(): Float = java.time.LocalTime.now().toSecondOfDay() / 3600f
    }
}
