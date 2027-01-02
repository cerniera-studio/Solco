package com.fergusonconsultancy.solco

import java.util.stream.IntStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * One sky over real sand (1 and 2 Jan 2027, Jobs 46 to 48, then the second round): Deserto, Orma and Sentiero.
 *
 * Mechack: "there's too much grain, at times the planets appear to be part of the grain, when in reality,
 * they should have a closer relationship to the Sun and moon in the sky". So the sand of these three is a
 * painted surface, not stipple, and above it hangs the one real sky: east on the left, south in the middle,
 * west on the right, each body in its true direction and as high as it really stands, measured up from the
 * skyline so that nothing ever hides in the sand. The sun, the moon and the planets share that one map.
 *
 * The first round painted that surface smooth, and he would not have it: "Although 'smooth', sand is still sand.
 * There is still a grain and a noticeable texture." So every grain is drawn and lit on its own ([Grit]), over
 * ripples, flutes, prints and furrows with real relief, and it is judged at the phone's own pixels and on a
 * moonless night, not only under a flattering sun.
 *
 * The loose grains of [Scene] show only while they are off their places (a fold, a finger, the dawn), and
 * vanish into the surface as they land: see [Scene.land]. A finger's own mark is a [Furrow].
 *
 * Free of Android, so it is drawn and timed off the phone. Everything here is arithmetic on one picture.
 */
class Land(
    val w: Int, val h: Int, val dp: Float, val style: Style, val cover: Boolean,
    val sky: SkyState?, private val weather: Wx?, private val south: Boolean,
    /** The highest the sun (by day) or moon (by night) climbs here, in degrees: what a height of 1 stands for. */
    private val topDeg: Float,
) {
    private val wide = w > h
    /** Where the level ground ends. */
    val horizon: Float = h * when (style) {
        Style.DESERTO -> if (wide) .64f else if (cover) .57f else .60f
        Style.ORMA -> if (wide) .44f else .40f
        else -> if (wide) .40f else .36f
    }
    /** The eye: its focal length in px, and its height in metres. */
    val f: Float = if (style == Style.DESERTO) (if (cover && !wide) h else w) * .9f else .6f * h
    val eye: Float = if (style == Style.DESERTO) 1.6f else {
        // A footprint at the foot of the glass is about as long as a thumb is wide, whatever the screen
        val print = if (max(w, h) < 420f * dp) .19f * h else min(60f * dp, .098f * h)
        FOOT * (h - horizon) / print
    }
    val cx = w * .5f
    /** A tile in Settings: too small to hold the whole view, so it stands closer, and its grain and marks are drawn larger. */
    private val tile = max(w, h) < 420f * dp
    private val dune: GreatDune? = if (style == Style.DESERTO) GreatDune() else null

    /** The sky's map. 0 due south (north, south of the equator), -1 due east, 1 due west, on round to the back. */
    private fun round(az: Float): Float {
        var d = if (south) -az else az - 180f
        while (d > 180f) d -= 360f
        while (d < -180f) d += 360f
        val u = d / 90f
        return if (abs(u) <= 1f) u * .38f else (if (u < 0) -1f else 1f) * (.38f + .07f * (abs(u) - 1f))
    }
    fun across(az: Float) = w * (.5f + round(az))

    // ---- For the finger ([Furrow]) ----
    val touchCell = max(2f, 2f * dp)
    val touchCols = kotlin.math.ceil(w / touchCell).toInt(); val touchRows = kotlin.math.ceil(h / touchCell).toInt()
    /**
     * How much lighter or darker each cell would be if the ripples on it were smoothed away: 1 on level sand, under 1 on a crest.
     * Worked out from the finished picture; null until there is one.
     */
    @Volatile var even: FloatArray? = null

    private fun level(px: IntArray): FloatArray {
        val cw = touchCols; val ch = touchRows; val l = FloatArray(cw * ch); val on = FloatArray(cw * ch)
        IntStream.range(0, ch).parallel().forEach { j ->
            for (i in 0 until cw) {
                val xa = (i * touchCell).toInt(); val xb = min(w, ((i + 1) * touchCell).toInt()); val ya = (j * touchCell).toInt(); val yb = min(h, ((j + 1) * touchCell).toInt())
                var s = 0; var n = 0
                for (y in ya until yb) for (x in xa until xb) if (y > skyline[x] + 1f) { val c = px[y * w + x]; s += ((c shr 16) and 255) * 3 + ((c shr 8) and 255) * 6 + (c and 255); n++ }
                if (n > 0) { l[j * cw + i] = s / (10f * n); on[j * cw + i] = 1f }
            }
        }
        fun blur(a: FloatArray, r: Int): FloatArray {
            val t = FloatArray(a.size); val o = FloatArray(a.size)
            IntStream.range(0, ch).parallel().forEach { j -> var s = 0f; val b = j * cw
                for (i in -r..r) if (i in 0 until cw) s += a[b + i]
                for (i in 0 until cw) { t[b + i] = s; if (i + r + 1 < cw) s += a[b + i + r + 1]; if (i - r >= 0) s -= a[b + i - r] } }
            IntStream.range(0, cw).parallel().forEach { i -> var s = 0f
                for (j in -r..r) if (j in 0 until ch) s += t[j * cw + i]
                for (j in 0 until ch) { o[j * cw + i] = s; if (j + r + 1 < ch) s += t[(j + r + 1) * cw + i]; if (j - r >= 0) s -= t[(j - r) * cw + i] } }
            return o
        }
        fun part(a: FloatArray, n: FloatArray) = FloatArray(a.size) { if (n[it] > 1e-3f) a[it] / n[it] else 0f }
        val here = part(blur(l, 1), blur(on, 1))
        val wide = part(blur(blur(l, 17), 9), blur(blur(on, 17), 9)); val close = part(blur(blur(l, 4), 2), blur(blur(on, 4), 2))
        return FloatArray(cw * ch) {
            if (on[it] == 0f || here[it] < 1f) return@FloatArray 1f
            // Underfoot the ripples are broad; further off they are fine, and a broad change there is the dune's own light and shade, which stays
            val near = ease((((it / cw + .5f) * touchCell - horizon) / (.45f * (h - horizon))).coerceIn(0f, 1f))
            val g = (close[it] + (wide[it] - close[it]) * near) / here[it]
            g.coerceIn(.72f - .27f * near, 1.35f + 1.05f * near)
        }
    }

    /** Where the sand meets the sky, column by column. */
    val skyline = FloatArray(w)

    /** x, y of a body in direction [az], [alt] of the way to the highest it could stand, drawn with radius [r]. */
    fun body(az: Float, alt: Float, r: Float, clear: Float = 8f * dp): FloatArray {
        val x = across(az)
        var g = h.toFloat()
        for (i in max(0, (x - r).toInt())..min(w - 1, (x + r).toInt())) g = min(g, skyline[i])
        g -= r + clear
        val high = h * (if (wide) .07f else .085f) + r
        return floatArrayOf(x, g - max(0f, g - high) * alt.coerceIn(0f, 1f).pow(.8f))
    }

    val rad: Float = (if (cover) .07f else .055f) * min(w, h)
    private val up = sky != null && sky.shown
    private val day = sky?.day ?: true
    /** Where the light hangs, or the middle when there is none. */
    val lightX: Float
    private val lightY: Float
    /** Which side the light falls from: -1 the left, 1 the right, never straight down the middle. */
    val side: Float
    /** The light's height in degrees, held where sand still shows its shape. */
    private val elev: Float

    // ---- Orma's walk, and Sentiero's wear, laid by [Scene] before painting ----
    /** One print: where it lies, the way it points, its foot (+1 right), its depth after the wind, whether it ran, and whether it is of the last hour. */
    class Print(val x: Float, val z: Float, val turn: Float, val foot: Float, val depth: Float, val run: Boolean, val recent: Boolean)
    var prints: List<Print> = emptyList()
    /** Sentiero: how far each cell of ground lies from the nearest hollow, in metres (negative within it), and from the last hour's. */
    private var near: FloatArray? = null
    private var fresh: FloatArray? = null
    private val cell = max(2, (1.5f * dp).toInt())
    private val gw = w / cell + 2
    private val gh = h / cell + 2

    init {
        for (x in 0 until w) skyline[x] = horizon
        // The skyline is needed to hang the light, and the light to draw the sand
        IntStream.range(0, w).parallel().forEach { skyline[it] = crest(it + .5f) }
        val b = if (sky != null) body(sky.az, sky.alt, rad) else floatArrayOf(cx, horizon * .5f)
        lightX = if (up) b[0] else cx
        lightY = b[1]
        // With no light up, the glow of the sky falls from where the sun last was
        val from = if (up) b[0] else across(sky?.sunAz ?: 250f)
        side = if (from < cx) -1f else 1f
        elev = if (up) ((sky?.alt ?: .2f) * topDeg).coerceIn(7f, 30f) else 9f
    }

    // ---- The ground ----
    /** The ground at the pixel [x], [y] below the horizon, as metres across and away. */
    fun ground(x: Float, y: Float): FloatArray { val z = f * eye / max(1f, y - horizon); return floatArrayOf((x - cx) * z / f, z) }
    fun project(x: Float, z: Float) = floatArrayOf(cx + x * f / z, horizon + f * eye / z)

    private fun rise(x: Float, z: Float): Float = dune?.height(x, z) ?: far(x, z)

    /** Orma and Sentiero: three ranks of dunes standing back to the horizon, each with a long face to the wind and a steep one in its lee. */
    private fun far(x: Float, z: Float): Float {
        if (z < 72f) return 0f
        var top = 0f
        for (i in 0..2) {
            val at = RANK[i]; val l = at * .30f
            val u = x / l + RANK[i + 3]
            // The crest line swings near and far, and rises to summits that are sharp on one side
            val a = .5f + .5f * s(u); val b = .5f + .5f * s(u * 2.3f + 1.7f)
            val hc = RANK[i + 6] * (.22f + .78f * a * sqrt(a)) * (.72f + .28f * b)
            val dz = z - (at + at * .16f * s(u * .9f + 2f) + .10f * x)
            val q = if (dz < 0f) 1f + dz / (hc * 3.0f + at * .20f) else 1f - dz / (hc * 1.6f)
            if (q > 0f) {
                // Where one rank runs up against the next, sand has filled the join
                val a1 = hc * (if (dz < 0f) p135(min(1f, q)) else q); val fill = max(0f, 1f - abs(top - a1) / 4f)
                top = max(top, a1) + fill * fill * min(1f, min(top, a1) * .5f)
            }
        }
        return top * ease(min(1f, (z - 72f) / 46f))
    }

    /** The highest point of the sand in a column, to a fraction of a pixel. */
    private fun crest(x: Float): Float {
        val k = (x - cx) / f
        fun yAt(z: Float) = horizon + (eye - rise(k * z, z)) * f / z
        var z = if (dune != null) 12f else 70f
        var best = horizon; var at = 0f
        while (z < 700f) { val y = yAt(z); if (y < best) { best = y; at = z }; z *= if (dune != null) 1.03f else 1.01f }
        if (at == 0f) return horizon
        var a = at / 1.035f; var b = at * 1.035f
        repeat(19) { val p = a + (b - a) * .382f; val q = a + (b - a) * .618f; if (yAt(p) < yAt(q)) b = q else a = p }
        return min(best, yAt((a + b) / 2))
    }

    /**
     * Deserto's dune: the summit on the crease, its flanks falling away in hollow curves as wind leaves them,
     * its crest running obliquely so one face takes the light and the other the shade. It stands still; only
     * the light goes round it.
     */
    private inner class GreatDune {
        private val z0 = 60f
        private val sy = h * (if (wide) (if (cover) .30f else .25f) else if (cover) .325f else .235f)
        val tall = eye + (horizon - sy) * z0 / f
        private val lx = z0 * (w * (if (cover && !wide) .55f else .40f)) / f
        private val slope = min(tall * 2f, z0 * .7f)

        fun height(x: Float, z: Float): Float {
            // The spine comes down the face in a slow S, as a crest does where two winds have shaped it
            val u = (x + 2.4f * s((z0 - z) * .125f) * ((z0 - z) / 22f).coerceIn(0f, 1f)) / lx
            val hc = tall * e(-(sqrt(u * u + .00022f) - .0148f) * 1.35f) * (1f + .10f * s(u * 3.1f) * min(1f, abs(u)))
            val dz = z - (z0 + .85f * x * lean + 6f * u * u + 1.5f * s(u * 2.7f))
            val ff = if (dz < 0f) { val q = 1f + dz / slope; if (q <= 0f) 0f else p135(min(1f, q)) } else max(0f, 1f - dz / (tall * 1.48f))
            val lie = max(0f, .9f * s(x / 23f + z / 41f) + .6f * s(x / 9.7f - z / 17f) + .4f * s(z / 7.3f + x / 31f)) * min(1f, z / 120f)
            val a = hc * ff
            val d = max(0f, .5f - abs(a - lie)) * 2f
            val near = max(a, lie) + d * d * .125f
            // Beyond it the sand sea goes on, rank behind rank
            return if (z > 110f) max(near, far(x + 60f, z) * .62f) else near
        }
    }
    /** Which way the crest leans: with the light behind its far side, so its near faces always part into light and shade. */
    private val lean: Float get() = LEAN

    /**
     * Wind ripples, [lam] metres apart, where a pixel covers [fine] metres of them: a long slope to the wind and a
     * short lee, their crests wandering, forking and dying out as real ones do, and stronger in some places than others.
     */
    private fun ripple(x: Float, z: Float, lam: Float, steep: Float, fine: Float, slant: Float = .40f): Float {
        val keep = (1.2f - fine / lam * 2.6f).coerceIn(0f, 1f)
        if (keep <= 0f) return 0f
        val u = x / lam; val v = z / lam
        val warp = 1.5f * noise(u * .13f + 3f, v * .21f) + .62f * noise(u * .41f, v * .55f + 9f) + .20f * noise(u * 1.3f + 5f, v * 1.1f)
        val p = v - u * slant + warp
        val q = p - floor(p)
        val am = (.30f + 1.15f * noise(u * .09f + 7f, v * .13f + 2f)) * (.80f + .40f * noise(u * .7f, v * .5f + 31f))
        val r = if (q < LEE) p135(q / LEE) else { val b = 1f - (q - LEE) / (1f - LEE); b * b * (3f - 2f * b) }
        return am * keep * lam * steep * r
    }

    // ---- Sentiero: the wear of the day's touches, as a distance from the nearest hollow ----
    /** [pts]: x, y, kind (0 tap, 1 a stroke's start, 2 its next point) on this surface in px, and the hours since. */
    fun wear(pts: FloatArray) {
        val n = FloatArray(gw * gh) { 9f }; val fr = FloatArray(gw * gh) { 9f }
        fun stamp(ax: Float, az: Float, bx: Float, bz: Float, r: Float, recent: Boolean) {
            val reach = r + RINGS + .1f
            val z0 = max(.3f, min(az, bz) - reach); val z1 = max(az, bz) + reach
            val j0 = ((horizon + f * eye / z1) / cell).toInt().coerceIn(0, gh - 1); val j1 = ((horizon + f * eye / z0) / cell + 1).toInt().coerceIn(0, gh - 1)
            val dx = bx - ax; val dz = bz - az; val l2 = dx * dx + dz * dz
            for (j in j0..j1) {
                val y = j * cell.toFloat()
                if (y <= horizon + 1f) continue
                val z = f * eye / (y - horizon)
                val i0 = ((cx + (min(ax, bx) - reach) * f / z) / cell).toInt().coerceIn(0, gw - 1)
                val i1 = ((cx + (max(ax, bx) + reach) * f / z) / cell + 1).toInt().coerceIn(0, gw - 1)
                for (i in i0..i1) {
                    val x = (i * cell - cx) * z / f
                    val t = if (l2 <= 0f) 0f else (((x - ax) * dx + (z - az) * dz) / l2).coerceIn(0f, 1f)
                    val d = hypot(x - ax - t * dx, z - az - t * dz) - r
                    val q = j * gw + i
                    // Hollows that meet run together, and a place touched often wears a little wider, never more than the blend
                    n[q] = join(n[q], d)
                    if (recent) fr[q] = join(fr[q], d)
                }
            }
        }
        var px = 0f; var pz = 0f; var had = false
        for (q in 0 until pts.size / 4) {
            val y = pts[4 * q + 1]
            // A touch in the sky has no gravel to press
            if (y < horizon + 6f * dp) { had = false; continue }
            val g = ground(pts[4 * q], y); val kind = pts[4 * q + 2].toInt(); val recent = pts[4 * q + 3] < 1f
            when {
                kind == 0 -> stamp(g[0], g[1], g[0], g[1], .15f, recent)
                kind == 1 || !had -> stamp(g[0], g[1], g[0], g[1], .07f, recent)
                else -> stamp(px, pz, g[0], g[1], .07f, recent)
            }
            px = g[0]; pz = g[1]; had = true
        }
        near = n; fresh = fr
    }

    private fun join(a: Float, b: Float): Float { val k = max(0f, .11f - abs(a - b)) / .11f; return min(a, b) - k * k * .11f * .25f }

    private fun read(a: FloatArray?, x: Float, y: Float): Float {
        a ?: return 9f
        val u = x / cell; val v = y / cell
        val i = u.toInt().coerceIn(0, gw - 2); val j = v.toInt().coerceIn(0, gh - 2)
        val fx = u - i; val fy = v - j; val q = j * gw + i
        return (a[q] * (1 - fx) + a[q + 1] * fx) * (1 - fy) + (a[q + gw] * (1 - fx) + a[q + gw + 1] * fx) * fy
    }

    /** Sentiero: how far the ground at a pixel lies from the nearest hollow. */
    fun worn(x: Float, y: Float) = read(near, x, y)
    /** Sentiero: where between two raked lines a spot lies, 0 to 1, .5 on the crown of a line. Every line runs to the foot of the light. */
    fun rake(x: Float, z: Float): Float { val p = (x - (lightX - cx) / f * z) / TINE + .5f; return p - floor(p) }

    /** What the painter needs to know of a spot on the raked ground: its height, how deep in a furrow it lies, and how deep in a hollow. */
    private fun gravel(x: Float, y: Float, z: Float, fine: Float, out: FloatArray) {
        val gx = (x - cx) * z / f
        // No hand rakes a perfect line: the tines wander a little and the crowns crumble
        val stray = (noise(gx * 2.1f + 40f, z * .9f) - .5f) * .030f + (noise(gx * 9f, z * 7f + 3f) - .5f) * .016f
        val crumble = .66f + .62f * noise(gx * 13f + 11f, z * 9f)
        val d = worn(x, y) + stray
        val wideNow = z / f
        // Lines too fine to draw settle into the tone they have together, so the rake never stops at an edge
        val off = gx - (lightX - cx) / f * z
        val fade = ease((1.25f - max(wideNow * 4.8f, abs(off) / z * fine * 3.2f) / TINE).coerceIn(0f, 1f))
        fun crown(ph: Float): Float { val c = .5f + .5f * s(ph * TAU + QUARTER); return c * sqrt(sqrt(c)) }
        // Rings round a hollow, lines beyond, one raked into the other over a hand's breadth
        val o = ((d - RINGS) / .05f + 1f).coerceIn(0f, 1f)
        var line = 0f
        if (o < 1f) line += crown(d / TINE) * (1f - o)
        if (o > 0f) line += crown((gx + stray - (lightX - cx) / f * z) / TINE + .5f) * o
        line = (line * crumble).coerceIn(0f, 1.1f)
        val amp = fade * (if (o < 1f) (1.2f - fine * 2.4f / TINE).coerceIn(o, 1f) else 1f)
        if (d < 0f) {
            val q = ease(min(1f, -d / .12f))
            out[0] = -.045f * q + .045f * (1 - q) * amp; out[1] = .30f * q; out[2] = q
        } else { out[0] = .045f * line * amp; out[1] = (1f - line) * amp + .58f * (1f - amp); out[2] = 0f }
    }

    /** Orma: the height one print gives the sand at [x], [z] (metres), and its rim and hollow. */
    private fun tread(p: Print, x: Float, z: Float, out: FloatArray) {
        val dx = x - p.x; val dz = z - p.z
        val ca = cos(p.turn + p.foot * .09f); val sa = sin(p.turn + p.foot * .09f)
        val u = (dz * ca + dx * sa) / UNIT; val v = (dx * ca - dz * sa) / UNIT
        if (u < -10f || u > 9.5f || abs(v) > 6.5f) { out[0] = 0f; out[1] = 0f; out[2] = 0f; return }
        var hollow = foot(u, v, p.foot, 0f)
        // The sand it pushed aside, banked just outside it
        val rim = max(0f, foot(u, v, p.foot, 1.15f) - hollow)
        // A run lands on the forefoot: the heel barely down
        if (p.run) hollow *= ((u + 6f) / 5f).coerceIn(.25f, 1f)
        out[0] = (-.036f * hollow + .015f * rim) * p.depth; out[1] = rim * p.depth; out[2] = hollow * p.depth
    }

    /** A bare foot in its own frame, [u] forward and [v] to the right, in units of a toe's breadth: heel, ball, outer edge, five toes. */
    private fun foot(u: Float, v: Float, out: Float, wider: Float): Float {
        fun ell(cu: Float, cv: Float, ru: Float, rv: Float): Float { val a = (u - cu) / (ru + wider); val b = (v - cv * out) / (rv + wider); return ((1f - a * a - b * b) * 1.25f).coerceIn(0f, 1f) }
        // The sole is one hollow, the arch a little shallower; the toes stand clear of it
        fun both(a: Float, b: Float) = a + b - a * b
        val sole = both(both(ell(-5f, .15f, 2.9f, 2.5f), ell(1.3f, -.25f, 3.1f, 3.3f)), .85f * ell(-1.9f, 1.0f, 4.4f, 1.75f))
        var k = max(sole, .9f * ell(5.45f, -1.8f, 1.3f, 1.25f)); k = max(k, .85f * ell(5.95f, -.2f, .9f, .78f))
        k = max(k, .85f * ell(5.6f, .95f, .8f, .72f)); k = max(k, .85f * ell(5.0f, 1.95f, .74f, .68f)); k = max(k, .85f * ell(4.2f, 2.8f, .68f, .64f))
        return ease(k)
    }

    // ---- The picture ----
    /** The sand's own colours, light to shade, and the sky's low down. All 0xRRGGBB. */
    class Tones(val ground: Int, val low: Int, val lit: Int, val mid: Int, val shade: Int, val sun: Int, val moon: Int, val accent: Int)

    /** The colours the moving grains take, from shade to light. */
    val palette = IntArray(8)

    /** How bright the scene's light is, 0 to 1: the sun whole, the moon by its phase, and the stars alone faint. */
    private val dusk = ((sky?.sunAlt ?: -30f) + 14f).coerceIn(0f, 14f) / 14f
    private val full = (1f - cos(2 * PI * (sky?.phase ?: .5f)).toFloat()) / 2f
    private val power = if (day) 1f else if (up) max(.42f + .40f * full, .7f * dusk) else .34f + .3f * dusk

    /** Gives the moving grains the sand's colours, without painting. */
    fun dress(t: Tones) {
        val sh = lin(t.shade); val mid = lin(t.mid); val lit = lin(t.lit)
        for (i in 0 until 8) { val k = .18f + .82f * i / 7f; palette[i] = srgb(ramp(k, sh, mid, lit), (.6f + .4f * power) * (1.1f + .35f * i / 7f)) }
    }

    /**
     * The whole scene as one opaque picture, the sky and the sand, but not the sun, moon or planets, which hang
     * over it and move on their own. [cloud]: the share of the sky covered, 0 to 1. [stop]: asked as it goes, so a
     * screen that has changed need not wait for a picture of the last one; what is returned then is unfinished.
     */
    fun paint(t: Tones, cloud: Float, stop: () -> Boolean = { false }): IntArray {
        val out = IntArray(w * h)
        val v = ease(cloud.coerceIn(0f, 1f))
        val el = Math.toRadians(elev.toDouble()); val ce = cos(el).toFloat(); val se = sin(el).toFloat()
        val lx: Float; val lz: Float
        if (dune != null) { lx = side * .97f * ce; lz = -.22f * ce } else { lx = side * .80f * ce; lz = .45f * ce }
        val top = if (dune != null) exposure(lx, se, lz) else se * 2.1f
        val cg = lin(t.ground); val cl = lin(t.low); val cLit = lin(t.lit); val cMid = lin(t.mid); val cSh = lin(t.shade)
        val cBody = lin(if (day) t.sun else t.moon); val cSun = lin(t.sun); val cAcc = lin(t.accent)
        dress(t)
        val smoke = plume()
        val day2 = sky?.dayMoon
        val m2 = day2?.let { body(it.az, it.alt, rad * .86f) }
        val dayGlow = if (day) 1f else .55f + .45f * dusk
        val sunX = across(sky?.sunAz ?: 250f)
        val strips = 48
        IntStream.range(0, strips).parallel().forEach { st ->
            if (stop()) return@forEach
            val a = w * st / strips; val b = w * (st + 1) / strips
            var z0 = FloatArray(h); var h0 = FloatArray(h); var z1 = FloatArray(h); var h1 = FloatArray(h)
            val aux1 = FloatArray(h); val aux2 = FloatArray(h); val aux3 = FloatArray(h); val tmp = FloatArray(3); val c = FloatArray(3)
            val sl = FloatArray(2)
            /** The slope of the great forms at a column and distance, across and away. */
            fun slope(x: Int, z: Float) {
                val xw = (x + .5f - cx) * z / f; val q = max(.05f, z * .0012f); val r0 = rise(xw, z)
                sl[0] = (rise(xw + q, z) - r0) / q; sl[1] = (rise(xw, z + q) - r0) / q
            }
            fun slopeAt(x: Int, y: Int, zs: FloatArray) { if (dune != null || zs[y] > 60f) slope(x, zs[y]) else { sl[0] = 0f; sl[1] = 0f } }
            column(max(0, a - 1), z0, h0, aux1, aux2, aux3, tmp)
            for (x in a until b) {
                val line = skyline[x]
                val first = floor(line).toInt().coerceIn(0, h - 1)
                column(x, z1, h1, aux1, aux2, aux3, tmp)
                // The sky, down to and behind the skyline
                for (y in 0..first) {
                    air(x + .5f, y + .5f, v, full, dusk, dayGlow, sunX, cg, cl, cBody, cSun, c)
                    if (m2 != null) dayMoon(x + .5f, y + .5f, m2, rad * .86f, day2, 1f - .9f * v, c)
                    if (smoke != null) { val q = smoke.at(x.toFloat(), y.toFloat()) * (.35f + .65f * power); for (i in 0..2) c[i] += (cLit[i] * .9f - c[i]) * q }
                    out[y * w + x] = pack(c, x, y, .004f)
                }
                var upTo = -1; var from = -1; var lowX = 0f; var lowZ = 0f; var highX = 0f; var highZ = 0f; var sharp = false
                for (y in first until h) {
                    val z = z1[y]
                    val step = z / f
                    val xw = (x + .5f - cx) * step
                    // The lie of the small relief, from the pixel beside and the pixel above
                    var gx = if (x > a || a > 0) (h1[y] - h0[y]) / step else 0f
                    if (abs(z1[y] - z0[y]) > z * .03f) gx = 0f
                    val yb = if (y > first) y - 1 else min(h - 1, y + 1)
                    val dz = z1[yb] - z
                    var gz = if (abs(dz) > 1e-6f && abs(dz) < z * .25f) (h1[yb] - h1[y]) / dz else 0f
                    if (dune != null || z > 60f) {
                        // The great slopes turn slowly, so they are worked out every third row and read between, except
                        // where they turn sharply, as at a crest
                        if (y >= upTo) {
                            lowX = highX; lowZ = highZ; from = upTo
                            upTo = min(h - 1, y + 3)
                            if (from < first || from > y) { from = y; slope(x, z); lowX = sl[0]; lowZ = sl[1] }
                            slopeAt(x, upTo, z1); highX = sl[0]; highZ = sl[1]
                            sharp = abs(highX - lowX) + abs(highZ - lowZ) > .06f || y < first + 2 * dp
                        }
                        if (sharp) { slope(x, z); gx += sl[0]; gz += sl[1] }
                        else { val q = if (upTo > from) (y - from).toFloat() / (upTo - from) else 0f; gx += lowX + (highX - lowX) * q; gz += lowZ + (highZ - lowZ) * q }
                    }
                    val n = 1f / sqrt(gx * gx + 1f + gz * gz)
                    var k = (max(0f, (-gx * lx + se - gz * lz) * n) / top).coerceIn(0f, 1f)
                    if (style == Style.SENTIERO) k = (k * (1f - .75f * aux1[y]) + .10f * (1f - aux1[y])).coerceIn(0f, 1f)
                    // With the light gone or behind cloud, the open sky lights the sand alone and its faces draw together
                    val direct = if (up || day) 1f - .45f * v else .80f
                    k = k * direct + (1f - direct) * .50f * n
                    // The grain itself: each one catches the light its own way, and stands out of the dark between
                    val g = grit.at(x, y, size(z, y), noise(x / (9f * dp) + 60f, y / (7f * dp)))
                    val lean = (g and 0xFF) / 127.5f - 1f; val tip = ((g shr 8) and 0xFF) / 127.5f - 1f
                    val kind = (g shr 16) and 0xFF; val proud = (g ushr 24) / 255f
                    val facet = (lean * side * .62f - tip * .48f)
                    k = (k + facet * (.13f + .30f * k)).coerceIn(0f, 1.15f)
                    ramp(k, cSh, cMid, cLit, c)
                    var lum = (.55f + .45f * power) * (.50f + .66f * proud)
                    // Sand is never one colour: mostly its own, a few dark heavy grains, a few clear ones
                    lum *= .80f + .44f * ((kind * 37) and 0xFF) / 255f
                    if (kind < 14) lum *= .42f
                    else if (kind > 244) for (i in 0..2) c[i] += (cLit[i] * 1.05f + .06f - c[i]) * (.18f + .34f * k)
                    // and here and there one turns a face straight to the light
                    if (kind in 120..123 && facet > .10f) { val q = (if (up || day) 1f - .8f * v else .30f) * (.25f + .75f * k) * .9f; for (i in 0..2) c[i] += cBody[i] * q }
                    // The hollow of a ripple keeps the dark, whatever the light; its crest is swept clean
                    if (style != Style.SENTIERO) lum *= .78f + .42f * aux1[y]
                    // Wind sorts it: darker, finer sand lies in drifts and streaks along the ground
                    lum *= .80f + .40f * (.65f * noise(xw * DRIFT + 17f, z * DRIFT * .62f) + .35f * noise(xw * DRIFT * 4.3f, z * DRIFT * 3.1f + 5f))
                    if (dune != null) {
                        lum *= 1f - .22f * ease(((y - horizon) / (.34f * h)).coerceIn(0f, 1f))
                        // The crest against the light: one fine bright edge where the far face catches it
                        val edge = y - line
                        if (k < .3f && edge < 1.5f * dp && horizon - line > .03f * h && up) { val q = (1f - edge / (1.5f * dp)).coerceIn(0f, 1f) * .75f * (1f - v); for (i in 0..2) c[i] += (cLit[i] - c[i]) * q }
                    } else {
                        val low = ((y - horizon) / (h - horizon)).coerceIn(0f, 1f)
                        lum *= 1f - .45f * low * sqrt(low)
                        lum *= 1f - (if (style == Style.ORMA) .40f + .25f * (1f - k) else .5f * (1f - k)) * aux3[y]
                        // The last hour's rims wear the accent
                        val q = aux2[y] * (if (style == Style.ORMA) .55f else .42f)
                        if (q > 0f) for (i in 0..2) c[i] += (cAcc[i] * (.5f + .7f * k) - c[i]) * q
                    }
                    lum *= 1f + .10f * (hash(x, y) - .5f)
                    for (i in 0..2) c[i] *= lum
                    if (dune == null || z > 100f) {
                        // Each rank of dunes stands further into the air than the one before it
                        val air = (1f - e(-max(0f, z - (if (dune == null) 30f else 90f)) / 420f)) * .80f
                        for (i in 0..2) c[i] += ((cg[i] * .25f + cl[i] * .75f) * dayGlow - c[i]) * air
                    }
                    val p = pack(c, x, y, .003f)
                    val cov = (y + 1 - line).coerceIn(0f, 1f)
                    out[y * w + x] = if (cov >= 1f) p else mix(out[y * w + x], p, cov)
                }
                var s1 = z0; z0 = z1; z1 = s1; s1 = h0; h0 = h1; h1 = s1
            }
        }
        if (!stop()) even = level(out)
        if (!day || (sky?.sunAlt ?: 0f) < -4f) stars(out, (1f - .95f * v) * (1f - dusk * .8f))
        return out
    }

    /** How large the grain is to the eye there, 0 the largest to 2 the finest: coarse at your feet, fine far off. */
    private fun size(z: Float, y: Int): Float {
        val low = ((y - horizon) / (h - horizon)).coerceIn(0f, 1f)
        return 2f * (1f - low).let { it * sqrt(it) }
    }
    private val grit = Grit.of(dp * (if (style == Style.SENTIERO) 1.25f else 1f) * (if (tile) 1.5f else 1f))

    /** One column of ground from the skyline to the foot of the glass: how far off each pixel lies, its small relief, and the style's own marks. */
    private fun column(x: Int, z: FloatArray, rel: FloatArray, a1: FloatArray, a2: FloatArray, a3: FloatArray, t: FloatArray) {
        val xp = x + .5f; val k = (xp - cx) / f
        val line = skyline[x]; val first = floor(line).toInt().coerceIn(0, h - 1)
        // From the near ground out: each pixel keeps the first ground that covers it
        var y = h - 1
        val far = if (dune != null) 0f else 69f
        while (y >= first) { val d = y + .5f - horizon; val zz = if (d > 0f) f * eye / d else 1e9f; if (zz > far) break; z[y] = zz; y-- }
        if (y >= first) {
            var zp = if (dune == null && y < h - 1) min(z[y + 1], far) else .6f * f * eye / (h - horizon)
            var yp = horizon + (eye - rise(k * zp, zp)) * f / zp
            var zq = zp
            while (y >= first && zq < 800f) {
                zq *= if (zq > 35f && zq < 110f) 1.007f else 1.015f
                val yq = horizon + (eye - rise(k * zq, zq)) * f / zq
                if (yq < yp) {
                    while (y >= first && y + .5f >= yq) { z[y] = zp + (zq - zp) * ((yp - y - .5f) / (yp - yq)).coerceIn(0f, 1f); y-- }
                    yp = yq; zp = zq
                } else zp = zq
            }
            // The last sliver, where the skyline falls between two steps
            while (y >= first) { z[y] = if (y < h - 1) z[y + 1] else zp; y-- }
            // A sliver of a dune far behind, a pixel or two of it over a near crest, would only glitter: the near one takes it
            val under = min(h - 1, first + 3)
            if (z[first] > z[under] * 1.25f) for (j in first until under) if (z[j] > z[under] * 1.25f) z[j] = z[under]
        }
        when (style) {
            Style.DESERTO -> for (j in first until h) {
                // How much ground this pixel covers, as the slope really lies: a face turned to the eye shows its ripples far off
                val zz = z[j]; val q = if (j > first) z[j - 1] - zz else z[min(h - 1, j + 1)] - zz
                val fine = abs(q).coerceAtLeast(zz / f)
                // Underfoot the ripples stand taller, and lie across the light
                val by = ((30f - zz) / 16f).coerceIn(0f, 1f)
                val small = ripple(k * zz, zz, .34f, .088f + .020f * by, fine, SLANT) + (if (by > 0f) ripple(k * zz + 9f, zz, 1.15f, .052f * by, fine, SLANT) else 0f)
                val large = if (zz > 22f) ripple(k * zz + 50f, zz, .95f, .034f, fine, SLANT) * min(1f, (zz - 22f) / 14f) else 0f
                // Where the face stands steep, loose sand has run down it and left flutes
                val flute = if (zz > 34f) (noise(k * zz * .9f + 20f + 1.2f * noise(k * zz * .4f, zz * .35f), zz * .16f) + .6f * noise(k * zz * 2.6f + .8f * noise(k * zz, zz * .9f), zz * .4f) + .4f * noise(k * zz * 6f, zz * 1.1f) - 1f) * .085f * min(1f, (zz - 34f) / 8f) else 0f
                rel[j] = small + large + flute
                a1[j] = ((small / (.34f * .088f) + large / (.95f * .034f)) * .9f).coerceIn(0f, 1f)
            }
            Style.ORMA -> {
                for (j in first until h) { val zz = z[j]; val fine = if (zz < 69f) zz * zz / (f * eye) else max(zz / f, abs((if (j > first) z[j - 1] else zz) - zz))
                    val small = ripple(k * zz, zz, .17f, .080f, fine)
                    a1[j] = (small / (.17f * .080f)).coerceIn(0f, 1f)
                    rel[j] = small + (if (zz < 69f) ripple(k * zz + 31f, zz, .62f, .030f, fine) else ripple(k * zz + 31f, zz, 1.7f, .030f, fine)); a2[j] = 0f; a3[j] = 0f }
                for (p in prints) {
                    val reach = UNIT * 11f
                    val zn = max(.3f, p.z - reach); val near = f / zn
                    if (abs(cx + p.x * f / p.z - xp) > reach * near * 1.15f + 2f) continue
                    val j0 = (horizon + f * eye / (p.z + reach)).toInt().coerceIn(first, h - 1); val j1 = (horizon + f * eye / zn + 1).toInt().coerceIn(first, h - 1)
                    for (j in j0..j1) {
                        tread(p, k * z[j], z[j], t)
                        if (t[1] == 0f && t[2] == 0f) continue
                        rel[j] = rel[j] * (1f - min(1f, t[2] * 1.4f)) + t[0]
                        a3[j] = max(a3[j], t[2])
                        if (p.recent) a2[j] = max(a2[j], t[1])
                    }
                }
            }
            else -> for (j in first until h) {
                val zz = z[j]
                gravel(xp, j + .5f, zz, zz * zz / (f * eye), t)
                rel[j] = t[0]; a1[j] = t[1]; a3[j] = t[2]
                val fr = read(fresh, xp, j + .5f) / .05f
                a2[j] = if (abs(fr) < 3f) e(-fr * fr) else 0f
            }
        }
    }

    /** Deserto's exposure, as a camera's: for the brightest sand of the great dune. */
    private fun exposure(lx: Float, ly: Float, lz: Float): Float {
        val d = dune!!; val v = ArrayList<Float>()
        for (i in -24..24) for (j in 0..24) {
            val x = i / 24f * 30f; val z = 34f + j * 1.2f
            val y = d.height(x, z)
            if (y < 2f) continue
            val gx = (d.height(x + .05f, z) - y) / .05f; val gz = (d.height(x, z + .05f) - y) / .05f
            if (gz < 0f) continue // the far face is out of sight
            v += max(0f, (-gx * lx + ly - gz * lz) / sqrt(gx * gx + 1f + gz * gz))
        }
        if (v.isEmpty()) return .5f
        v.sort()
        return v[(v.size * .96f).toInt()].coerceAtLeast(.05f)
    }

    // ---- The air ----
    private fun air(x: Float, y: Float, v: Float, full: Float, dusk: Float, lift: Float, sunX: Float,
                    cg: FloatArray, cl: FloatArray, cb: FloatArray, cs: FloatArray, c: FloatArray) {
        val t = (y / horizon).coerceIn(0f, 1f)
        val g = p26(t) * lift
        // The top edge keeps the finish's own ground, so a black finish still meets the black round the screen
        var edge = (y / (.13f * h)).coerceIn(0f, 1f); edge = ease(edge)
        val up0 = ((horizon - y) / horizon)
        val k = max(up0, .012f)
        // Cloud, drawn out level as it nears the horizon, and lit where it passes the light
        val cu = (x - cx) / max(w, h / 2) / k * .55f; val cv = .55f / k
        var nn = 0f; var am = 1f; var q = .8f
        for (o in 0 until 6) { nn += am * noise(cu * q + 13 * o, cv * q * 1.9f + 7 * o); am *= .52f; q *= 2f }
        nn /= 2.0427f
        var cloud = ((nn - (.62f - .36f * v)) / .17f).coerceIn(0f, 1f)
        cloud = ease(cloud) * (k * 7f).coerceAtMost(1f) * (.25f + .75f * min(1f, v * 2.2f))
        val dx = x - lightX; val dy = y - lightY
        val r = sqrt(dx * dx + dy * dy)
        val lit = if (up) 1f else 0f
        val halo = lit * (if (day) .30f else .16f * (.4f + full)) * (.75f * e(-p125(r / (rad * 2.1f))) + .25f * e(-r / (rad * 6f))) * (1f - .75f * v)
        val near = lit * r.let { val m = it / (.28f * min(w, h)); e(-m * m) }
        val cc = cloud * (.16f + .5f * near) * (if (day) 1f else .3f * (.4f + (if (up) full else 0f)) + .3f * dusk) * (1f + .5f * v)
        // After the sun has gone, and before it comes, its light lies along the horizon where it is
        val dusky = if (day) 0f else { val m = (x - sunX) / (.34f * w); dusk * dusk * .34f * e(-m * m) * p26(t) }
        for (i in 0..2) {
            val base = cg[i] * (1f - g) + cl[i] * g
            val s = base + halo * cb[i] + cc * (cl[i] * 1.1f + .10f * cb[i]) + dusky * cs[i]
            c[i] = cg[i] + (s - cg[i]) * edge
        }
    }

    /** The moon when it is up by day: pale, its lit side to the sun. */
    private fun dayMoon(x: Float, y: Float, at: FloatArray, r: Float, m: DayMoon, seen: Float, c: FloatArray) {
        val dx = x - at[0]; val dy = y - at[1]
        val d = sqrt(dx * dx + dy * dy)
        if (d > r + 1f) return
        val a = Math.toRadians((if (m.limb.isNaN()) 90f else m.limb).toDouble())
        val ux = (dx * sin(a) - dy * cos(a)).toFloat() / r; val uy = (dx * cos(a) + dy * sin(a)).toFloat() / r
        val edge = (1f - 2f * m.lit) * sqrt(max(0f, 1f - uy * uy))
        val k = (r - d + .5f).coerceIn(0f, 1f) * ((ux - edge) * r * .5f + .5f).coerceIn(0f, 1f) * .30f * seen
        for (i in 0..2) c[i] += (.82f - c[i]) * k
    }

    /** Stars: points of light, never beneath the moon or near the sand. The same stars every night. */
    private fun stars(out: IntArray, seen: Float) {
        if (seen <= .02f) return
        val rng = Rng(151)
        var n = (w / dp * horizon / dp * .0042f).toInt()
        while (n-- > 0) {
            val x = rng.next() * w; val y = rng.next() * horizon; val m = rng.next().let { it * it * it }; val keep = rng.next()
            if (keep < .6f * y / horizon) continue
            val r = (.28f + .42f * m) * dp; val a = (.13f + .62f * m) * seen
            val i0 = (x - 3 * r).toInt(); val j0 = (y - 3 * r).toInt(); val i1 = (x + 3 * r).toInt() + 1; val j1 = (y + 3 * r).toInt() + 1
            if (i0 < 0 || j0 < 0 || i1 >= w || j1 >= h || y > skyline[x.toInt().coerceIn(0, w - 1)] - 5f * dp) continue
            if (up && hypot(x - lightX, y - lightY) < rad * 1.12f) continue
            for (j in j0..j1) for (i in i0..i1) {
                val dx = i + .5f - x; val dy = j + .5f - y
                val k = a * e(-(dx * dx + dy * dy) / (2 * r * r))
                if (k > .01f) out[j * w + i] = mix(out[j * w + i], 0xFFF6F2E8.toInt(), k)
            }
        }
    }

    /** Deserto's plume: the real wind lifting sand off the crest, as a soft smoke. Null when it is calm or the sand is wet. */
    private inner class Smoke(val a: FloatArray, val sw: Int, val sh: Int, val s: Int) {
        fun at(x: Float, y: Float): Float {
            val u = x / s; val v = y / s; val i = u.toInt(); val j = v.toInt()
            if (i < 0 || j < 0 || i >= sw - 1 || j >= sh - 1) return 0f
            val fx = u - i; val fy = v - j; val q = j * sw + i
            return ((a[q] * (1 - fx) + a[q + 1] * fx) * (1 - fy) + (a[q + sw] * (1 - fx) + a[q + sw + 1] * fx) * fy).let { q -> q / (1f + 1.6f * q) }
        }
    }
    private fun plume(): Smoke? {
        val wx = weather ?: return null
        if (dune == null || wx.precip > .2f) return null // wet sand does not blow
        val wind = -sin(Math.toRadians(wx.dir.toDouble())).toFloat() * wx.wind * (if (south) -1f else 1f)
        val strength = ((abs(wind) - 5f) / 9f).coerceIn(0f, 1f)
        if (strength <= 0f) return null
        val way = if (wind > 0f) 1f else -1f
        val s = max(2, (1.4f * dp).toInt()); val sw = w / s + 2; val sh = h / s + 2
        val a = FloatArray(sw * sh)
        val rng = Rng(173)
        val reach = min(w, h) * (.14f + .42f * strength); val lift = 30f * dp * (.5f + strength)
        val span = (horizon - skyline.min()).coerceAtLeast(1f)
        val n = sw * 700
        val each = .028f * (.4f + .6f * strength)
        repeat(n) {
            val x0 = rng.next() * w; val t = rng.next().pow(1.5f); val j = rng.next() + rng.next() - 1f; val k = rng.next()
            val sk = skyline[x0.toInt().coerceIn(0, w - 1)]
            val crest = ((horizon - sk) / span).coerceIn(0f, 1f)
            if (k > crest * crest) return@repeat
            val x = x0 + way * t * reach
            val y = sk - lift * (1.3f * t - .7f * t * t) + j * (2f + 20f * t) * dp
            if (x < 0f || x >= w || y < 0f) return@repeat
            a[(y / s).toInt() * sw + (x / s).toInt()] += each * (1f - t) * (1f - t) * min(1f, t * 30f)
        }
        soften(a, sw, sh, 3)
        return Smoke(a, sw, sh, s)
    }
    private fun soften(a: FloatArray, sw: Int, sh: Int, r: Int) {
        val t = FloatArray(a.size); val span = 2 * r + 1f
        repeat(2) {
            for (j in 0 until sh) for (i in 0 until sw) { var v = 0f; for (q in -r..r) v += a[j * sw + (i + q).coerceIn(0, sw - 1)]; t[j * sw + i] = v / span }
            for (j in 0 until sh) for (i in 0 until sw) { var v = 0f; for (q in -r..r) v += t[(j + q).coerceIn(0, sh - 1) * sw + i]; a[j * sw + i] = v / span }
        }
    }

    /** Whether the sky has moved on enough since this was painted to paint it again. */
    fun stale(now: SkyState, cloud: Float, was: Float): Boolean {
        val s = sky ?: return true
        if (s.day != now.day || s.shown != now.shown || abs(cloud - was) >= .08f) return true
        if (now.shown && (abs(across(now.az) - across(s.az)) > w * .008f || abs(now.alt - s.alt) > .025f)) return true
        // Dusk and dawn: the glow along the horizon changes by the minute
        return !now.day && max(now.sunAlt, s.sunAlt) > -14f && abs(now.sunAlt - s.sunAlt) > 1.2f
    }

    companion object {
        /** The dunes behind Orma and Sentiero: how far off, where along, and how high, in metres. */
        private val RANK = floatArrayOf(112f, 205f, 360f, .6f, 2.9f, 4.4f, 11f, 23f, 42f)
        /** How closely the sorted streaks lie, to a metre. */
        private const val DRIFT = .55f
        /** How far Deserto's ripples turn from level, towards the light. */
        private const val SLANT = .62f
        /** Where a ripple's crest stands between one hollow and the next. */
        private const val LEE = .62f
        const val FOOT = .40f
        /** A toe's breadth, the footprint's unit, in metres. */
        const val UNIT = .031f
        /** Sentiero: between two lines of the rake, and how far its rings run out round a hollow, in metres. */
        const val TINE = .15f
        const val RINGS = .45f
        private const val LEAN = -1f
        private const val TAU = 6.2831853f
        private const val QUARTER = 1.5707963f

        // Sines, exponentials and powers from tables: a picture takes hundreds of millions of them
        private const val SN = 4096
        private val SIN = FloatArray(SN + 1) { sin(it * 2 * PI / SN).toFloat() }
        private fun s(x: Float): Float { val p = x * (1f / TAU); val q = (p - floor(p)) * SN; val i = q.toInt(); return SIN[i] + (SIN[min(SN, i + 1)] - SIN[i]) * (q - i) }
        private val EXP = FloatArray(1025) { exp(-it / 64.0).toFloat() }
        private fun e(x: Float): Float { val q = -x * 64f; if (q >= 1023f) return 0f; if (q <= 0f) return if (q == 0f) 1f else exp(x); val i = q.toInt(); return EXP[i] + (EXP[i + 1] - EXP[i]) * (q - i) }
        private fun table(p: Double) = FloatArray(1026) { (it / 1024.0).pow(p).toFloat() }
        private val P135 = table(1.35); private val P26 = table(2.6)
        private fun look(t: FloatArray, x: Float): Float { val q = x.coerceIn(0f, 1f) * 1024f; val i = q.toInt(); return t[i] + (t[i + 1] - t[i]) * (q - i) }
        private fun p135(x: Float) = look(P135, x)
        private fun p26(x: Float) = look(P26, x)
        private fun p125(x: Float) = x * sqrt(sqrt(x))
        private fun ease(x: Float) = x * x * (3f - 2f * x)

        private val LATTICE = Rng(97).let { r -> FloatArray(128 * 128) { r.next() } }
        private fun noise(x: Float, y: Float): Float {
            val fx0 = floor(x); val fy0 = floor(y); val i = fx0.toInt() and 127; val j = fy0.toInt() and 127
            val fx = x - fx0; val fy = y - fy0; val i1 = (i + 1) and 127; val j1 = (j + 1) and 127
            val a = LATTICE[j * 128 + i]; val b = LATTICE[j * 128 + i1]; val c = LATTICE[j1 * 128 + i]; val d = LATTICE[j1 * 128 + i1]
            return (a + (b - a) * fx) * (1 - fy) + (c + (d - c) * fx) * fy
        }
        /** A fixed speckle, 0 to 1, for each pixel. */
        private fun hash(x: Int, y: Int): Float { var q = x * 374761393 + y * 668265263; q = (q xor (q ushr 13)) * 1274126177; return ((q xor (q ushr 16)) and 0xFFFF) / 65535f }

        private fun lin(c: Int) = FloatArray(3) { ((c shr (16 - 8 * it)) and 0xFF).toFloat().div(255f).pow(2.2f) }
        private val OUT = FloatArray(4097) { (it / 4096f).pow(2f / 2.2f) * 255f } // read at the square root, where the dark has room
        private fun tone(v: Float): Float = OUT[(sqrt(v.coerceIn(0f, 1f)) * 4096f).toInt()]
        private fun pack(c: FloatArray, x: Int, y: Int, grit: Float): Int {
            val n = hash(x + 7919, y) - .5f // breaks the bands a slow gradient would show
            fun ch(i: Int) = (tone(c[i]) + n + .5f).toInt().coerceIn(0, 255)
            return (0xFF shl 24) or (ch(0) shl 16) or (ch(1) shl 8) or ch(2)
        }
        private fun mix(a: Int, b: Int, k: Float): Int {
            fun ch(s: Int): Int { val p = (a shr s) and 0xFF; return (p + (((b shr s) and 0xFF) - p) * k + .5f).toInt() }
            return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
        }
        private fun ramp(k: Float, sh: FloatArray, mid: FloatArray, lit: FloatArray, c: FloatArray = FloatArray(3)): FloatArray {
            val a = (k * 2f).coerceIn(0f, 1f); val b = (k * 2f - 1f).coerceIn(0f, 1f)
            for (i in 0..2) { val m = sh[i] + (mid[i] - sh[i]) * a; c[i] = m + (lit[i] - m) * b }
            return c
        }
        private fun srgb(c: FloatArray, k: Float): Int {
            fun ch(i: Int) = tone(c[i] * k).toInt().coerceIn(0, 255)
            return (ch(0) shl 16) or (ch(1) shl 8) or ch(2)
        }

        /** The sand and sky of each finish, taken from Mechack's seven Deserto pictures. The ground is the finish's own. */
        fun tones(f: Finish, tint: (Int, Int) -> Int = { c, _ -> c }, sun: Int = f.discDay, moon: Int = f.discNight): Tones {
            val (low, lit, mid, shade) = when (f) {
                Finish.BRONZO -> listOf(0x3A2416, 0xF0A85A, 0xB8622C, 0x2A140B)
                Finish.CARBONIO -> listOf(0x23262C, 0xC42A20, 0x6E1210, 0x0C0B0C)
                Finish.GRAFITE -> listOf(0x2E3136, 0xDDDFE2, 0x85898F, 0x1B1C1F)
                Finish.NOTTE -> listOf(0x1B2747, 0xCFCBD6, 0x77738C, 0x151A3A)
                Finish.TABACCO -> listOf(0x4A3626, 0xDDB469, 0xA9723A, 0x2B1A12)
                Finish.VERDERAME -> listOf(0x2F5F5B, 0xE0A05C, 0xA85E2C, 0x0E2620)
                Finish.VISCONTI -> listOf(0x2C3A33, 0xEBD3A2, 0xA98B5C, 0x1C2019)
            }
            return Tones(f.ground, tint(low, 1), tint(lit, 0), tint(mid, 0), tint(shade, 1), sun, moon, tint(f.grain[1], 1))
        }
    }
}

/**
 * Sand, grain by grain: packed grains of every shape, each with the way it leans, what it is made of, and how proud
 * it stands of its neighbours. Three sizes, drawn once and laid without a seam, so a picture costs no more for them.
 */
class Grit private constructor(dp: Float) {
    private val tiles = Array(3) { lay(dp * floatArrayOf(1.36f, 1.02f, .74f)[it], 31 + it) }

    /** The grain under a pixel: lean and tip (the way it faces, 0 to 255 about 128), kind, and how proud it stands. */
    fun at(x: Int, y: Int, size: Float, mix: Float): Int = tiles[min(2, (size + mix).toInt())][(y and (N - 1)) * N + (x and (N - 1))]

    private fun lay(across: Float, seed: Int): IntArray {
        val cells = (N / max(1.25f, across)).toInt(); val c = N / cells.toFloat()
        val rng = Rng(seed); val n = cells * cells
        val px = FloatArray(n) { rng.next() }; val py = FloatArray(n) { rng.next() }
        val kind = IntArray(n) { (rng.next() * 256f).toInt().coerceAtMost(255) }
        val fx = FloatArray(n) { rng.next() * 2f - 1f }; val fy = FloatArray(n) { rng.next() * 2f - 1f }
        // No two grains are of a size: the larger ones crowd out the small
        val big = FloatArray(n) { val q = rng.next(); .78f + .5f * q * q }
        val out = IntArray(N * N)
        IntStream.range(0, N).parallel().forEach { y ->
            for (x in 0 until N) {
                val u = (x + .5f) / c; val v = (y + .5f) / c; val i0 = u.toInt(); val j0 = v.toInt()
                var a = 9f; var b = 9f; var at = 0; var ax = 0f; var ay = 0f
                for (j in j0 - 1..j0 + 1) for (i in i0 - 1..i0 + 1) {
                    val q = (j + cells) % cells * cells + (i + cells) % cells
                    val dx = u - i - px[q]; val dy = v - j - py[q]
                    val d = sqrt(dx * dx + dy * dy) / big[q]
                    if (d < a) { b = a; a = d; at = q; ax = dx; ay = dy } else if (d < b) b = d
                }
                // Rounded towards its rim, over a face of its own
                val lean = (ax * 1.1f + fx[at] * .62f).coerceIn(-1f, 1f); val tip = (ay * 1.1f + fy[at] * .62f).coerceIn(-1f, 1f)
                val gap = ((b - a) / .42f).coerceIn(0f, 1f); val proud = gap * (2f - gap)
                out[y * N + x] = ((proud * 255f).toInt() shl 24) or (kind[at] shl 16) or (((tip + 1f) * 127.5f).toInt() shl 8) or ((lean + 1f) * 127.5f).toInt()
            }
        }
        return out
    }

    companion object {
        private const val N = 512
        private val made = HashMap<Int, Grit>()
        fun of(dp: Float): Grit = synchronized(made) { made.getOrPut((dp * 20f).toInt()) { if (made.size > 5) made.clear(); Grit(dp) } }
    }
}
