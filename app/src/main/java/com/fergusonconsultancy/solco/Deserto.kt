package com.fergusonconsultancy.solco

import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Deserto (25 Nov 2026): one great dune, its summit on the crease. From claude/deserto-design.md,
 * where the seven HD images were drawn the same way. Its own lock-screen clock, standing in the sky
 * behind the crest, was removed on 28 Nov 2026; the summit keeps the place the clock's band gave it.
 */

/** Where the dune rises, in view pixels: the summit sits where the old clock band ended. */
class DesertoLayout(w: Int, h: Int, cover: Boolean) {
    /** The old clock band's digit height, top, lines and height, kept only to place the summit as before. */
    val digit: Float
    val top: Float
    val lines: Int
    val height: Float
    /** The summit, and the horizon behind it. */
    val sx: Float = w * .5f
    val sy: Float
    val horizon: Float = h * (if (cover) .57f else .60f)

    init {
        if (cover) {
            digit = .30f * w; top = .12f * h; lines = 2; height = digit * 2 * 1.02f
            sy = top + height - digit * .45f
        } else {
            digit = .19f * w; top = .13f * h; lines = 1; height = digit * 1.02f
            sy = top + height - digit * .42f
        }
    }
}

/**
 * The dune in the world: X across, Z away from the eye, height up, in metres. A barchan whose crest
 * summit projects to the layout's summit, its crest running obliquely so one face takes the light
 * and the other the shade, the slip face at sand's angle of repose, wind ripples on the windward
 * face, low swells beyond, and a ripple field underfoot.
 */
class Dune(w: Int, h: Int, cover: Boolean, val lay: DesertoLayout, morning: Boolean, elevDeg: Float = 7f) {
    val f = (if (cover) h else w) * .9f
    val eye = 1.6f
    private val z0 = 60f
    val cx = lay.sx
    val hd = eye + (lay.horizon - lay.sy) * z0 / f
    private val lx = z0 * (w * (if (cover) .55f else .40f)) / f
    private val wind = if (morning) 1f else -1f
    /**
     * The light: from the left in the morning and the right after noon, a little towards us, at the
     * sun's (or moon's) real height (28 Nov 2026). A low light throws the slip face's shade long across
     * the sand; as it climbs the shade draws in under the crest. Held between 4° and 32°: below 4° the
     * dune would be all shade, and above about 32° the faces no longer read apart (checked on the JVM).
     */
    private val lgx: Float; private val lgy: Float; private val lgz: Float

    init {
        val e = Math.toRadians(elevDeg.coerceIn(4f, 32f).toDouble())
        val hx0 = if (morning) -.97f else .97f; val hz0 = -.22f
        val hn = sqrt(hx0 * hx0 + hz0 * hz0)
        val c = kotlin.math.cos(e).toFloat()
        lgx = hx0 / hn * c; lgy = kotlin.math.sin(e).toFloat(); lgz = hz0 / hn * c
    }

    fun height(x: Float, z: Float): Float {
        val u = x / lx
        val hc = hd * exp(-(u * u) * 1.15f)
        val zc = z0 + .85f * x * wind + 6f * u * u + 1.5f * sin(u * 2.7f)
        val dz = z - zc
        val wlen = min(hd * 2f, z0 * .7f)
        var ff: Float; var rip = 0f
        if (dz < 0f) {
            ff = max(0f, 1f + dz / wlen)
            ff = Math.pow(ff.toDouble(), 1.35).toFloat()
            rip = .035f * sin(z * 1.9f + x * .55f) * min(1f, (1f - ff) * 5f) * ff
        } else {
            ff = max(0f, 1f - dz / (hd * 1.48f))
        }
        val main = hc * ff + rip * hc
        val far = .9f * sin(x / 23f + z / 41f) + .6f * sin(x / 9.7f - z / 17f) + .4f * sin(z / 7.3f + x / 31f)
        val floor = max(0f, far) * min(1f, z / 120f) + .05f * sin(z * 2.3f + x * .45f + sin(x * .3f)) * exp(-z / 40f)
        val nz = (z - 9f) / 4.5f
        val near = 1.1f * max(0f, sin(x / 6.5f + 1.3f) * exp(-nz * nz))
        return max(main, max(floor, near))
    }

    /**
     * How open the sand at the last [light] call is to the sky, 0 to 1 (the up part of its normal): the
     * shade face is lit by the open sky alone (12 Dec 2026), so a flatter shaded slope reads a little
     * lighter than a steep one.
     */
    var open = 1f
        private set

    fun light(x: Float, z: Float): Float {
        val e = .05f
        val hx = (height(x + e, z) - height(x - e, z)) / (2 * e)
        val hz = (height(x, z + e) - height(x, z - e)) / (2 * e)
        val n = sqrt(hx * hx + 1f + hz * hz)
        open = 1f / n
        return max(0f, (-hx * lgx + lgy - hz * lgz) / n)
    }
}
