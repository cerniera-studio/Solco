package com.fergusonconsultancy.solco

import kotlin.math.PI
import kotlin.math.abs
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
 * The grain: where each grain lives, where it has been pushed, and how it springs home.
 * Pure arithmetic, shared by the wallpaper (drawn with the GPU) and the settings preview (drawn
 * with a Canvas). Everything is in surface pixels; [dp] scales distances and speeds.
 *
 * Rings centre on the hinge: the left edge of the tall cover screen, the crease of the main one.
 *
 * Both screens, both ways round (12 Nov 2026). Orbita and Tronco answer to the hinge, which
 * stays where it is on the glass when the phone turns, so they are laid out the right way up for
 * the glass and then turned with it: on the cover held sideways, the hinge runs along the bottom
 * (or the top). Marea answers to gravity, so its water always fills from the bottom of the view.
 */
class Scene(
    val w: Int,
    val h: Int,
    val dp: Float,
    val style: Style,
    private val rings: FloatArray,
    coverOverride: Boolean? = null,
    /** Marea: the battery, 0 to 1, and whether it is charging (the only time its surface moves). */
    val level: Float = 1f,
    charging: Boolean = false,
    /** The display's rotation (Surface.ROTATION_*), to tell which way a sideways surface was turned. */
    rotation: Int = 0,
    /** The sky: the sun or moon that lights Deserto and Orma, and Notturno's night. */
    sky: SkyState? = null,
    /** The weather outside now: Deserto and Orma read its wind. */
    private val weather: Wx? = null,
    /** Stagione: the year's daylight here, one value a day, and today. */
    private val season: Season? = null,
    /** Sentiero: today's touches on this screen, as fractions of the upright glass (see [Trail]). */
    private val trail: FloatArray = FloatArray(0),
    /** Orma: today's steps, one value a minute from midnight (see [Steps]), and the minute it is now. */
    private val walk: FloatArray = FloatArray(0),
    private val walkNow: Int = 0,
    /** Orma: the day, so each day's walk wanders its own way and keeps it all day. */
    private val walkDay: Long = 0L,
    /** Tronco: each ring's day hour by hour, minutes of use (see [Growth.hours]); null keeps the old ring. */
    private val ringHours: Array<FloatArray?> = emptyArray(),
    /** Orma: how hard the real wind worked the sand in each of today's hours (see [Gusts]). */
    private val gusts: FloatArray = FloatArray(0),
) {
    val cover: Boolean = coverOverride ?: FoldWatch.tall(w, h)
    /**
     * Quarter turns from the glass's own upright: 0 upright, 1 turned anticlockwise (the hinge edge at
     * the bottom), 3 turned clockwise. Both screens stand upright taller than wide, so a wider
     * surface is a turned one; the display's rotation says which way. Tiles are never turned.
     */
    val quarter: Int = if (coverOverride != null || w <= h) 0 else if (rotation == 3) 3 else 1
    private val turned = quarter != 0 && style != Style.MAREA && style != Style.DESERTO
    /** The glass's own upright size, in which the hinge styles are laid out before turning. */
    private val gw: Int = if (turned) h else w
    private val gh: Int = if (turned) w else h
    private val gcx: Float = if (cover) 0f else gw / 2f
    private val gcy: Float = gh / 2f
    /** Upright glass to this surface. */
    private fun sx(x: Float, y: Float) = when { !turned -> x; quarter == 1 -> y; else -> gh - y }
    private fun sy(x: Float, y: Float) = when { !turned -> y; quarter == 1 -> gw - x; else -> x }
    val cx: Float = sx(gcx, gcy)
    val cy: Float = sy(gcx, gcy)
    val r: Float = hypot(max(gcx, gw - gcx), max(gcy, gh - gcy))

    /** About one grain per 4.2 dp², the density judged right in the preview, capped for the CPU. */
    val cap: Int = min(140_000, ((w / dp) * (h / dp) / 4.2f).toInt()).coerceAtLeast(1)

    val hx = FloatArray(cap); val hy = FloatArray(cap)
    val ox = FloatArray(cap); val oy = FloatArray(cap)
    private val vx = FloatArray(cap); private val vy = FloatArray(cap)
    private val kick = FloatArray(cap); private val kickAt = LongArray(cap)
    val hash = FloatArray(cap)
    val col = ByteArray(cap)

    /** Concentrato: grains whose hash is below this drop to a quarter. Decays as the grain settles. */
    var empty = 0f
        private set

    private var last = 0L
    private var pressed = false
    private var lastX = 0f
    private var lastY = 0f

    /** Deserto: whether the dune was lit from the left (the morning) and by night, so the renderer knows when to relight it. */
    val litMorning: Boolean = (sky?.minutes ?: 600) < 720
    val atNight: Boolean = sky?.day == false
    /** Stagione: how much of today's daylight the ray was filled to, so the renderer refills it as the day goes. */
    var stagioneFill = -1f
        private set
    /** Deserto: the light's height the dune was lit for, so the renderer relights it as the sun climbs or sinks. */
    val litAlt: Float = sky?.alt ?: -1f
    private val skyAt: SkyState? = sky
    /** Deserto: the skyline, to set the sun or moon above it. Declared before [n], because laying the grain sets it. */
    private var deserSky = FloatArray(0)
    private var deserCell = 1f

    /**
     * Orma: how many steps each print stands for on this screen, and how many prints were laid, for
     * Settings. Declared before [n], because laying the grain sets them.
     */
    var perPrint = 0
        private set
    var prints = 0
        private set

    /**
     * Indole (17 Dec 2026): each style's own fold. Orbita keeps the swirl round the hinge (it is the style
     * that has rings to swirl) and Marea keeps it too, as Mechack chose not to change Marea. The other five
     * fold by their own force; see [stir]. What a grain needs to know for its style's fold, laid with the
     * grain (so declared before [n]): [gp] its place in the gesture's order (0 to 1, or -1 to stay still),
     * and [ga], [gb], [gc] that style's vectors, in the upright glass, turned with [rv] when it moves.
     */
    private val indole = style != Style.ORBITA && style != Style.MAREA
    private val gp = FloatArray(if (indole) cap else 0)
    private val ga = FloatArray(if (indole) cap else 0)
    private val gb = FloatArray(if (indole) cap else 0)
    private val gc = FloatArray(if (indole) cap else 0)
    /** Tronco: the bark's radius, so the growth wave knows how far out the newest ring lies. */
    private var troncoOuter = 1f

    val n: Int = when (style) {
        Style.ORBITA -> genOrbita()
        Style.TRONCO -> genTronco()
        Style.MAREA -> genMarea()
        Style.STAGIONE -> genStagione()
        Style.SENTIERO -> genSentiero()
        Style.DESERTO -> genDeserto()
        Style.ORMA -> genOrma()
    }.also { k ->
        if (turned) for (i in 0 until k) { val x = hx[i]; val y = hy[i]; hx[i] = sx(x, y); hy[i] = sy(x, y) }
    }

    // ---- Marea: grain filled to the battery level, foam at the surface, sediment at the floor ----
    /** Where the surface lies at x: the level, with a slow swell along it. */
    fun surface(x: Float): Float {
        // Full sits a sixth of the way down, empty near the floor: the surface and its foam always show
        val base = h * (1f - (.12f + .70f * level.coerceIn(0f, 1f)))
        return base + 3.2f * dp * sin(x / (w * .23f) + 1.3f) + 1.6f * dp * sin(x / (w * .071f))
    }

    private fun genMarea(): Int {
        val rng = Rng(43)
        var k = 0; var guard = 0
        val foam = 7f * dp
        while (k < cap && guard < cap * 40) {
            guard++
            val x = rng.next() * w; val y = rng.next() * h
            val sy = surface(x)
            if (y < sy - foam * .6f) continue
            val depth = (y - sy) / (h - sy).coerceAtLeast(1f)
            // Dense foam at the surface, a clear band beneath it, then the body thickening to the floor
            val dens: Float; val c: Int
            if (y < sy + foam) { dens = .95f; c = 1 }
            else { dens = .10f + .55f * depth.pow(1.6f) + .25f * (.5f + .5f * sin(y / (11f * dp))) * depth; c = if (depth > .82f) 2 else 0 }
            if (rng.next() > dens) continue
            hx[k] = x; hy[k] = y; col[k] = c.toByte(); hash[k] = rng.next()
            k++
        }
        return k
    }

    /** Marea while charging: the surface breathes. Nothing else ever moves on its own. */
    var breathing = charging && style == Style.MAREA
    private var breathT0 = 0L

    // ---- Orbita (the Solco style until 28 Nov 2026): bands of grain round the hinge, densest towards each band's outer edge ----
    private fun genOrbita(): Int {
        val bands = if (cover) arrayOf(
            floatArrayOf(.40f, .52f, .55f, 0f), floatArrayOf(.58f, .74f, .9f, 1f),
            floatArrayOf(.79f, .86f, .6f, 2f), floatArrayOf(.90f, 1.02f, 1f, 0f))
        else arrayOf(
            floatArrayOf(.40f, .50f, .5f, 0f), floatArrayOf(.55f, .70f, .85f, 1f),
            floatArrayOf(.76f, .84f, .6f, 2f), floatArrayOf(.88f, 1.02f, 1f, 0f))
        var wsum = 0f
        for (b in bands) wsum += (b[1] - b[0]) * b[2]
        val rng = Rng(29)
        var k = 0; var guard = 0
        while (k < cap && guard < cap * 40) {
            guard++
            var u = rng.next() * wsum
            var b = bands[0]
            for (bb in bands) {
                val m = (bb[1] - bb[0]) * bb[2]
                if (u < m) { b = bb; break }
                u -= m
            }
            val t = rng.next()
            if (rng.next() > t.pow(1.8f) * .92f + .08f) continue
            val rad = r * (b[0] + (b[1] - b[0]) * t) + (rng.next() - .5f) * 2f * dp
            val a = rng.next() * 6.2832f
            val x = gcx + cos(a) * rad; val y = gcy + sin(a) * rad
            if (x < 0f || y < 0f || x >= gw || y >= gh) continue
            hx[k] = x; hy[k] = y
            val p = rng.next(); val base = b[3].toInt()
            col[k] = (if (p < .72f) base else if (p < .9f) (base + 1) % 3 else (base + 2) % 3).toByte()
            hash[k] = rng.next()
            k++
        }
        return k
    }

    // ---- Tronco: one ring per day, its width that day's use; the bark closes the newest ring ----
    /**
     * Since 28 Nov 2026 a ring's grain follows its day: across the ring from the inside out runs the
     * day from midnight to midnight (today's, to now), and the grain is dense in the hours the phone
     * was open and pale in the quiet ones, as a busy season lays dense wood. A fine line still closes
     * each ring, so the rings read apart.
     */
    private fun wob(a: Float, rr: Float) =
        1f + .028f * sin(3 * a + rr / (r * .2f)) + .018f * sin(7 * a + 1.7f) + .01f * sin(13 * a + rr / (r * .05f))

    private fun genTronco(): Int {
        val days = if (rings.isEmpty()) floatArrayOf(.3f) else rings
        val unit = r * .032f
        var total = 1.2f
        for (d in days) total += d
        // Rings keep their natural size until a month's worth would overfill the screen
        val sc = min(unit, r * .97f / total)
        val edges = FloatArray(days.size + 1)
        edges[0] = 1.2f * sc
        for (i in days.indices) edges[i + 1] = edges[i] + days[i] * sc
        val outer = edges[days.size]
        val rr0 = outer * 1.06f
        troncoOuter = outer
        val rng = Rng(61)
        var k = 0; var guard = 0
        while (k < cap && guard < cap * 40) {
            guard++
            val a = rng.next() * 6.2832f
            val rr = sqrt(rng.next()) * rr0
            val wb = wob(a, rr)
            val x = gcx + cos(a) * rr * wb; val y = gcy + sin(a) * rr * wb
            if (x < 0f || y < 0f || x >= gw || y >= gh) continue
            var dens: Float; var c: Int
            if (rr < edges[0]) { dens = .55f; c = 2 }
            else if (rr >= outer) { dens = .85f; c = 0 }
            else {
                var lo = 0; var hi = days.size
                while (hi - lo > 1) { val m = (lo + hi) ushr 1; if (edges[m] <= rr) lo = m else hi = m }
                val t = (rr - edges[lo]) / (edges[lo + 1] - edges[lo])
                val hrs = if (rings.isEmpty()) null else ringHours.getOrNull(lo)
                if (hrs != null && hrs.size == 24) {
                    // Today's ring has only reached now; earlier rings span the whole day
                    val span = if (lo == days.size - 1) (java.time.LocalTime.now().toSecondOfDay() / 3600f).coerceAtLeast(.5f) else 24f
                    val hf = (t * span).coerceIn(0f, 23.999f)
                    val h0 = hf.toInt(); val h1 = min(23, h0 + 1); val f = hf - h0
                    var peak = 1f; for (v in hrs) if (v > peak) peak = v
                    // Smoothly between hours, so the wood has no steps
                    val use = ((hrs[h0] * (1f - f) + hrs[h1] * f) / peak).coerceIn(0f, 1f)
                    val close = if (t > .94f) ((t - .94f) / .06f).pow(.7f) else 0f
                    dens = .07f + .62f * use.pow(.8f) + .7f * close
                    c = if (close > .3f || use > .7f) 0 else if (rng.next() < .8f) 1 else 2
                } else {
                    val late = if (t > .8f) ((t - .8f) / .2f).pow(.7f) else 0f
                    dens = .10f + .85f * late
                    c = if (late > .3f) 0 else if (rng.next() < .8f) 1 else 2
                }
            }
            if (rng.next() > dens) continue
            hx[k] = x; hy[k] = y; col[k] = c.toByte(); hash[k] = rng.next()
            k++
        }
        return k
    }

    // ---- Deserto: one great dune ----
    /**
     * Deserto (25 Nov 2026). The dune is a true heightfield seen from a low eye (see [Dune]), cast
     * column by column from near to far, each cell lit by the low sun or moon and exposed for the
     * brightest sand, as a camera would be. Its clock was removed on 28 Nov 2026: the sky above the
     * crest is left empty.
     *
     * Clarity (12 Dec 2026). Before, the shade face fell almost as empty as the sky, so on the glass the
     * dune read as a red line and a scatter of light, and the plain below, as bright as the lit face,
     * took the eye. Now the whole dune stands as one solid form:
     * - the shade face is sand lit by the open sky alone, a clear step above the empty sky and dimmer
     *   than the lit face, so the silhouette is whole whichever side the light is on;
     * - the sky is clean: only a few stars at night, thicker higher up, and no haze along the crest;
     * - the crest is one clean edge, the accent where it is backlit and bright where the light catches it;
     * - the plain below the horizon takes the same light at a lower exposure, eased in over the dune's
     *   foot so nothing breaks, so the lit dune is the brightest sand on the glass and the subject.
     * Tuned on renders of every light from a low dawn to a high noon, cover and main.
     */
    private fun genDeserto(): Int {
        val lay = DesertoLayout(w, h, cover)
        val minutes = skyAt?.minutes ?: 600
        val night = skyAt?.day == false
        // The light's real height: the Sky's 0 to 1 scaled back to degrees for this latitude
        val topDeg = min(90f, 90f - abs(Sky.place.lat.toFloat()) + 23.44f + (if (night) 5f else 0f))
        val dune = Dune(w, h, cover, lay, minutes < 720, (skyAt?.alt ?: .12f).coerceIn(0f, 1f) * topDeg)
        val cell = 2f * dp
        val cw = (w / cell).toInt() + 1; val ch = (h / cell).toInt() + 1
        val light = FloatArray(cw * ch) { -1f }
        val open = FloatArray(cw * ch)
        val great = BooleanArray(cw * ch)
        val skyline = FloatArray(cw)
        for (i in 0 until cw) {
            val x = (i + .5f) * cell
            var ymax = h.toFloat()
            var z = 3f
            while (z < 900f && ymax > 0f) {
                val xw = (x - dune.cx) * z / dune.f
                val hh = dune.height(xw, z)
                val ys = lay.horizon + (dune.eye - hh) * dune.f / z
                if (ys < ymax) {
                    val b = dune.light(xw, z); val o = dune.open
                    val j0 = max(0, (ys / cell).toInt()); val j1 = min(ch, (ymax / cell).toInt() + 1)
                    for (j in j0 until j1) { val q = j * cw + i; if (light[q] < 0f) { light[q] = b; open[q] = o; great[q] = hh > 2f } }
                    ymax = ys
                }
                z *= 1.012f
            }
            skyline[i] = ymax
        }
        // Exposed for the brightest sand of the great dune (its 98th percentile)
        val hist = IntArray(256); var lit = 0
        for (q in light.indices) if (light[q] >= 0f && great[q]) { hist[(light[q] * 255f).toInt().coerceIn(0, 255)]++; lit++ }
        var top = 1f
        if (lit > 0) { var acc = 0; for (b in 0 until 256) { acc += hist[b]; if (acc >= lit * .98f) { top = max(b / 255f, .01f); break } } }
        deserSky = skyline; deserCell = cell
        val rng = Rng(151)
        val budget = (cap * .88f).toInt()
        var k = 0
        val tries = (cap * 2.2f).toInt()
        val fillBase = if (night) .12f else .16f
        // Where the plain's lower exposure eases in: from just above the horizon, over the dune's foot
        val easeTop = lay.horizon - .01f * h; val easeSpan = .07f * h
        val rimTop = .5f * dp; val rimDepth = 2.8f * dp
        for (t in 0 until tries) {
            if (k >= budget) break
            val x = rng.next() * w; val y = rng.next() * h
            val i = (x / cell).toInt().coerceAtMost(cw - 1); val j = (y / cell).toInt().coerceAtMost(ch - 1)
            val q = j * cw + i
            val raw = light[q]
            val sk = skyline[i]
            var dens: Float; var c: Int
            if (raw < 0f) {
                // The sky: clean by day; at night a few stars, more of them higher up
                dens = if (night) .0035f + .006f * (1f - y / max(sk, 1f)).coerceIn(0f, 1f) else .0012f
                c = if (night && rng.next() < .45f) 0 else 2
            } else {
                val b = min(1f, raw / top)
                val key = b * sqrt(b)
                // The shade is sand too, lit by the open sky
                val fill = fillBase * (.5f + .5f * open[q])
                val onDune = fill + .86f * key
                var e = ((y - easeTop) / easeSpan).coerceIn(0f, 1f); e = e * e * (3f - 2f * e)
                dens = onDune * (1f - e) + (fill * .8f + .86f * key * .45f) * e
                c = if (key * (1f - .55f * e) > .2f) 0 else 2
                // The crest: one clean edge, the accent where backlit, bright where the light catches it
                if (great[q] && y - sk >= -rimTop && y - sk < rimDepth) {
                    if (b < .25f) { dens = .95f; c = 1 } else { dens = max(dens, .9f); c = 0 }
                }
            }
            if (rng.next() >= dens) continue
            hx[k] = x; hy[k] = y; col[k] = c.toByte(); hash[k] = rng.next()
            k++
        }
        return k + desertoPlume(k, skyline, cell, cw, lay)
    }

    /**
     * Deserto's plume (28 Nov 2026): the real wind outside, from the weather reading, lifting sand off the
     * crest. Its part across the view sets the side it streams to (east to the right, as on a map) and,
     * past about 5 m/s, when dry sand starts to move, its strength and reach. Stippled from the
     * silhouette downwind, densest at the lip and thinning as it rises and spreads, so the crest
     * smokes the way a real dune does. A calm day, or no reading, leaves the crest clean.
     */
    private fun desertoPlume(from: Int, skyline: FloatArray, cell: Float, cw: Int, lay: DesertoLayout): Int {
        val wx = weather ?: return 0
        if (wx.precip > .2f) return 0 // wet sand does not blow
        val across = -sin(Math.toRadians(wx.dir.toDouble())).toFloat() * wx.wind
        val strength = ((abs(across) - 5f) / 9f).coerceIn(0f, 1f)
        if (strength <= 0f) return 0
        val side = if (across > 0f) 1f else -1f
        val reach = w * (.10f + .30f * strength)
        val rise = 34f * dp * (.5f + strength)
        val rng = Rng(173)
        var k = from
        val room = min(cap, from + (cap * .12f * (.35f + .65f * strength)).toInt())
        var tries = (room - from) * 6
        val span = (lay.horizon - lay.sy).coerceAtLeast(1f)
        while (k < room && tries-- > 0) {
            val x0 = rng.next() * w
            val sk = skyline[(x0 / cell).toInt().coerceIn(0, cw - 1)]
            // Only the dune's upper silhouette smokes, the summit most
            val crest = ((lay.horizon - sk) / span).coerceIn(0f, 1f)
            if (rng.next() > crest * crest) continue
            val t = rng.next().pow(1.5f)
            if (rng.next() > (1f - t) * .8f) continue
            val x = x0 + side * t * reach
            val spread = (2f + 22f * t) * dp
            // Lifted off the lip and carried out level, sagging a little as the wind lets it go
            val y = sk - 1.2f * dp - rise * (1.6f * t - .7f * t * t) + (rng.next() - .5f) * spread
            if (x < 0f || x >= w || y < 0f) continue
            // Above the sand it lands over, never through it
            if (y > skyline[(x / cell).toInt().coerceIn(0, cw - 1)] - .8f * dp) continue
            hx[k] = x; hy[k] = y; col[k] = (if (t < .35f) 0 else 2).toByte(); hash[k] = rng.next()
            k++
        }
        return k - from
    }

    /** Deserto: where the sky meets the sand, column by column, to set the sun or moon above it. */
    private fun skyAtX(x: Float): Float {
        val s = deserSky
        if (s.isEmpty()) return h * .5f
        return s[(x / deserCell).toInt().coerceIn(0, s.size - 1)]
    }

    // ---- Stagione: the year's daylight, one ray a day, fanned from the hinge ----
    /**
     * Stagione (24 Nov 2026). One ray for each day of the year, fanned from the hinge, as long as
     * that day's daylight here: the fan swells to midsummer and pinches at the winter solstice. On
     * the cover the year runs top to bottom round the hinge on the left edge; on the main screen it
     * goes once round the crease, January at the top. Days gone are dense, days to come faint, today's
     * ray is the accent; a hair of bare sand marks each month. Each ray reaches its share of the way
     * to the edge of the glass, so the year fills the screen whatever its shape.
     *
     * Today's ray fills as the real daylight passes (28 Nov 2026): at sunrise only its faint outline
     * is laid, the accent climbs out from the hinge through the day, and at sunset the ray is whole.
     */
    private fun genStagione(): Int {
        val se = season ?: Season.EVEN
        val now = java.time.LocalTime.now().let { it.hour * 60 + it.minute }
        val fill = if (season == null) 1f else se.passed(now)
        stagioneFill = fill
        val days = se.daylight
        val nd = days.size.coerceAtLeast(1)
        var most = 0f
        for (d in days) if (d > most) most = d
        if (most <= 0f) most = 1f
        val share = FloatArray(nd) { days[it] / most }
        val span = if (cover) 3.1416f else 6.2832f
        val a0 = -1.5708f
        val inner = 14f * dp
        // Candidates are drawn only inside the fan: a day chosen by the area of its ray, then a
        // point spread evenly over that ray's wedge (a sixth the work of trying the whole glass)
        // Each ray's length, taken along its middle: within one day the edge of the glass moves by
        // less than a grain, so a grain's density is settled before any trigonometry is done
        val len = FloatArray(nd) { d ->
            val ac = a0 + span * (d + .5f) / nd
            inner + (reach(gcx, gcy, cos(ac), sin(ac)) * .93f - inner) * share[d]
        }
        val cum = FloatArray(nd)
        var acc = 0f
        for (d in 0 until nd) { val far = len[d] + 2f * dp; acc += far * far; cum[d] = acc }
        val rng = Rng(101)
        var k = 0; var guard = 0
        while (k < cap && guard < cap * 40) {
            guard++
            val pick = rng.next() * acc
            var lo = 0; var hi = nd - 1
            while (lo < hi) { val m = (lo + hi) ushr 1; if (cum[m] < pick) lo = m + 1 else hi = m }
            val d = lo
            val fr = rng.next()
            val rr = (len[d] + 2f * dp) * sqrt(rng.next())
            if (rr < inner) continue
            if (d != 0 && d in se.months && fr < .9f) continue
            val t = rr / len[d]
            val tip = rr > len[d] - 5f * dp
            val across = 1f - abs(fr - .5f) * 2f
            // Each day a fine ray with dark sand between, thinning towards the hinge where they crowd
            val a2 = across * across; val a4 = a2 * a2
            val spine = a4 * a4
            val fade = .25f + .75f * t * sqrt(t)
            val dens: Float; val c: Int
            when {
                d == se.today -> {
                    // Lit as far as the day has gone; beyond that, the outline of a day to come
                    if (rr <= inner + (len[d] - inner) * fill) { dens = .95f * (.4f + .6f * across * across); c = 1 }
                    else { dens = .30f * spine * fade + (if (tip) .45f else 0f) * (.3f + .7f * across); c = 1 }
                }
                d < se.today -> { dens = .85f * spine * fade + (if (tip) .55f else 0f) * (.3f + .7f * across); c = if (tip || rng.next() < .85f) 0 else 2 }
                else -> { dens = .30f * spine * fade + (if (tip) .30f else 0f) * (.3f + .7f * across); c = 2 }
            }
            if (rng.next() > dens) continue
            val a = a0 + span * (d + fr) / nd
            val x = gcx + cos(a) * rr; val y = gcy + sin(a) * rr
            if (x < 0f || y < 0f || x >= gw || y >= gh) continue
            hx[k] = x; hy[k] = y; col[k] = c.toByte(); hash[k] = rng.next()
            // Indole: where this grain sits in the year, so the fan can open in the year's order
            gp[k] = (d + fr) / nd; ga[k] = span
            // Posa: how long this grain's ray is, so a lean can fade out by its tip
            gb[k] = len[d]
            k++
        }
        return k
    }

    /** How far from (x, y) along (ux, uy) the glass's edge lies. */
    private fun reach(x: Float, y: Float, ux: Float, uy: Float): Float {
        var t = 1e9f
        if (ux > 1e-5f) t = min(t, (gw - x) / ux)
        if (ux < -1e-5f) t = min(t, -x / ux)
        if (uy > 1e-5f) t = min(t, (gh - y) / uy)
        if (uy < -1e-5f) t = min(t, -y / uy)
        return t
    }

    // ---- Orma: today's steps, a trail of footprints pressed into the sand ----
    /**
     * The walk's line on the upright glass: in from the bottom edge, then sweeping side to side up
     * the glass as a walk along a beach does, each day its own way. Points every dp.
     */
    private fun ormaLine(): Pair<FloatArray, FloatArray> {
        val rng = Rng((walkDay % 2_000_000L).toInt() + 17)
        val top = gh * .07f; val bot = gh * .95f
        val rows = max(2, ((bot - top) / (118f * dp)).toInt())
        val sp = (bot - top) / rows
        var side = if (rng.next() < .5f) 0 else 1
        val px = ArrayList<Float>(); val py = ArrayList<Float>()
        px += gw * (.34f + .32f * rng.next()); py += gh + 30f * dp
        var y = bot
        for (i in 0..rows) {
            // Each sweep reaches its own distance across, so the turns never line up
            val reachOut = .06f + .22f * rng.next()
            px += gw * (if (side == 0) reachOut else 1f - reachOut); py += y + (rng.next() - .5f) * sp * .4f
            if (i < rows) { px += gw * (.36f + .28f * rng.next()); py += y - sp * (.35f + .3f * rng.next()) }
            side = side xor 1; y -= sp
        }
        // Catmull-Rom through the points, sampled about every dp
        val ox = ArrayList<Float>(); val oy = ArrayList<Float>()
        val n = px.size
        for (i in 0 until n - 1) {
            val i0 = max(0, i - 1); val i3 = min(n - 1, i + 2)
            val seg = hypot(px[i + 1] - px[i], py[i + 1] - py[i])
            val k = max(2, (seg / dp).toInt())
            for (q in 0 until k) {
                val t = q / k.toFloat(); val t2 = t * t; val t3 = t2 * t
                fun cr(a: Float, b: Float, c: Float, d: Float) = .5f * (2f * b + (-a + c) * t + (2f * a - 5f * b + 4f * c - d) * t2 + (-a + 3f * b - 3f * c + d) * t3)
                ox += cr(px[i0], px[i], px[i + 1], px[i3]); oy += cr(py[i0], py[i], py[i + 1], py[i3])
            }
        }
        ox += px[n - 1]; oy += py[n - 1]
        return ox.toFloatArray() to oy.toFloatArray()
    }

    /**
     * The hollow of one footprint in its own frame, in units of about a dp: [u] forward, [v] to the
     * right, [out] +1 for a right foot (its outer edge to the right). A heel, a broad ball, the outer
     * edge joining them with the arch lifted on the inside, and five toes, the big toe inside.
     */
    private fun footAt(u: Float, v: Float, out: Float): Float {
        fun ell(cu: Float, cv: Float, ru: Float, rv: Float): Float {
            val a = (u - cu) / ru; val b = (v - cv) / rv
            return ((1f - (a * a + b * b)) * 2.2f).coerceIn(0f, 1f)
        }
        var h = max(ell(-5f, .15f * out, 2.5f, 2.2f), ell(1.2f, -.35f * out, 2.9f, 3f))
        h = max(h, ell(-1.9f, 1.55f * out, 3.6f, .95f))
        h = max(h, .9f * ell(5.15f, -1.75f * out, 1.2f, 1.2f))
        h = max(h, .9f * ell(5.55f, -.25f * out, .78f, .78f))
        h = max(h, .9f * ell(5.3f, .85f * out, .7f, .7f))
        h = max(h, .9f * ell(4.85f, 1.8f * out, .64f, .64f))
        h = max(h, .9f * ell(4.2f, 2.6f * out, .58f, .58f))
        return h
    }

    /**
     * Orma (27 Nov 2026). Today's steps pressed into smooth, wind-rippled sand as a trail of
     * footprints, one print for every [perPrint] steps, laid in the order they were walked along a
     * line that enters at the bottom of the glass and sweeps up it. The stride follows the pace
     * (a stroll short, brisk walking long, a run longest and dug in at the toes); after a quarter of
     * an hour still, the feet stand side by side before the trail goes on. The prints are softened by
     * the real wind (28 Nov 2026): each by as much as today's wind has blown over it since it was made
     * (see [Gusts]), so a still day keeps the morning crisp and a gale fills it in by lunch. The last
     * hour's rims wear the accent, and the low sun lights each hollow's far wall. The trail stops where
     * you are now; ahead of it the sand is untouched.
     */
    private fun genOrma(): Int {
        val (lx, ly) = ormaLine()
        val m = lx.size
        val len = FloatArray(m)
        for (i in 1 until m) len[i] = len[i - 1] + hypot(lx[i] - lx[i - 1], ly[i] - ly[i - 1])
        // Each print: arc length, foot (+1 right, -1 left), age in hours, a run, and whether it stands beside the last
        val ps = ArrayList<FloatArray>()
        fun lay(per: Float): Float {
            ps.clear()
            var acc = 0f; var s = 20f * dp; var last = -999; var foot = 1f
            for (t in walk.indices) {
                val spm = walk[t]
                if (spm <= 0f) continue
                acc += spm
                while (acc >= per) {
                    acc -= per
                    val stride = (if (spm < 60f) 26f else if (spm < 100f) 33f else if (spm < 130f) 37f else 47f) * dp
                    if (last >= 0 && t - last > 15 && ps.isNotEmpty()) {
                        val p = ps[ps.size - 1]
                        ps += floatArrayOf(p[0], -p[1], p[2], 0f, 1f)
                        s += 22f * dp
                    }
                    s += stride
                    ps += floatArrayOf(s, foot, (walkNow - t) / 60f, if (spm >= 130f) 1f else 0f, 0f)
                    foot = -foot; last = t
                }
            }
            return s
        }
        var per = 100f
        if (walk.isNotEmpty()) while (lay(per) > len[m - 1] - 10f * dp && per < 20_000f) per += 50f
        perPrint = per.toInt(); prints = ps.size

        val cell = dp
        val cw = (gw / cell).toInt() + 2; val ch = (gh / cell).toInt() + 2
        val hol = FloatArray(cw * ch); val fresh = FloatArray(cw * ch); val push = FloatArray(cw * ch)
        val big = 2f
        var seg = 0
        // Indole: which print each cell belongs to (its index + 1), over a footprint a quarter larger so
        // the rim goes with its hollow, and where each print's middle lies, for the footfalls' replay
        val owner = IntArray(cw * ch); val ownH = FloatArray(cw * ch)
        val pcx = FloatArray(ps.size); val pcy = FloatArray(ps.size)
        for ((pi, p) in ps.withIndex()) {
            while (seg < m - 2 && len[seg + 1] < p[0]) seg++
            val x = lx[seg]; val y = ly[seg]
            val a = kotlin.math.atan2(ly[seg + 1] - y, lx[seg + 1] - x)
            val foot = p[1]; val age = p[2]; val run = p[3] > .5f
            val depth = .45f + .55f * exp(-blown(walkNow - age * 60f, walkNow.toFloat()))
            val recent = age < 1f
            val ca = cos(a); val sa = sin(a)
            // The foot sits to its own side of the line, turned out a little, as feet are
            val fx = x - sa * 6.5f * dp * foot; val fy = y + ca * 6.5f * dp * foot
            pcx[pi] = fx + ca * 1.5f * dp * big; pcy[pi] = fy + sa * 1.5f * dp * big
            val turn = .09f * foot; val ct = cos(turn); val st = sin(turn)
            val reachR = 9f * big * dp
            val i0 = ((fx - reachR) / cell).toInt().coerceAtLeast(0); val i1 = ((fx + reachR) / cell).toInt().coerceAtMost(cw - 1)
            val j0 = ((fy - reachR) / cell).toInt().coerceAtLeast(0); val j1 = ((fy + reachR) / cell).toInt().coerceAtMost(ch - 1)
            for (j in j0..j1) for (i in i0..i1) {
                val dx = (i + .5f) * cell - fx; val dy = (j + .5f) * cell - fy
                val u0 = (dx * ca + dy * sa) / (dp * big); val v0 = (-dx * sa + dy * ca) / (dp * big)
                val u = u0 * ct + v0 * st; val v = -u0 * st + v0 * ct
                val q = j * cw + i
                val wide = footAt(u * .8f, v * .8f, foot)
                if (wide > ownH[q]) { ownH[q] = wide; owner[q] = pi + 1 }
                var hh = footAt(u, v, foot) * depth
                // A run lands on the forefoot: the heel barely down, sand thrown up behind the ball
                if (run) hh *= ((u + 6f) / 5f).coerceIn(.25f, 1f)
                if (hh <= 0f) continue
                if (hh > hol[q]) hol[q] = hh
                if (recent && hh > fresh[q]) fresh[q] = hh
                val pu = (u + .6f) / 1.6f; val pv = v / 3.6f
                push[q] += exp(-(pu * pu + pv * pv)) * (if (run) .55f else .25f) * depth
            }
        }
        // The rim: a little wider than the hollow, less the hollow itself
        val broad = blur(hol.copyOf(), cw, ch, 1)
        val broadF = blur(fresh.copyOf(), cw, ch, 1)
        // The low light, from the side the sun or moon is on: the hollow's far wall catches it
        val soft = blur(hol.copyOf(), cw, ch, 1)
        val morning = (skyAt?.minutes ?: 600) < 720
        val lxd = if (morning) .8f else -.8f; val lyd = .6f
        val rng = Rng(149)
        var k = 0; var guard = 0
        while (k < cap && guard < cap * 40) {
            guard++
            val x = rng.next() * gw; val y = rng.next() * gh
            val ci = (x / cell).toInt().coerceIn(1, cw - 2); val cj = (y / cell).toInt().coerceIn(1, ch - 2)
            val q = cj * cw + ci
            val ho = hol[q]
            val rim = (broad[q] * 2.4f - ho * 1.5f + push[q] * .4f).coerceIn(0f, 1f)
            val rimF = (broadF[q] * 2.4f - fresh[q] * 1.5f).coerceIn(0f, 1f)
            val gxh = (soft[q + 1] - soft[q - 1]) * .5f; val gyh = (soft[q + cw] - soft[q - cw]) * .5f
            val lit = ((gxh * lxd + gyh * lyd) * 4f).coerceIn(-1f, 1f)
            // The sand itself: fine ripples smoothed by the wind, quiet enough for a print to read
            val ph = ((y + 4f * dp * sin(x / (70f * dp)) + 2f * dp * sin(x / (23f * dp) + 1f)) / (11f * dp)) % 1f
            val ripple = if (ph < .7f) (ph / .7f).pow(1.4f) else (1f - (ph - .7f) / .3f).pow(2.6f)
            val open = 1f - ho
            val dens = (.15f + .11f * ripple) * open * open * open + .015f * ho +
                1.15f * rim * open * (1f - .6f * (-lit).coerceIn(0f, 1f)) + .75f * lit.coerceIn(0f, 1f) * ho
            if (rng.next() > dens) continue
            val c = if (rimF > .2f && lit > -.2f) 1 else if (rim > .2f || lit > .3f || ripple > .75f) 0 else 2
            hx[k] = x; hy[k] = y; col[k] = c.toByte(); hash[k] = rng.next()
            // Indole: a grain in a print is pressed out from the print's middle when its step is replayed;
            // with no steps yet, the untouched ripples lift a breath, the way the walk will come, from the bottom up
            val own = owner[q] - 1
            if (own >= 0) {
                gp[k] = if (ps.size > 1) own / (ps.size - 1f) else 0f
                ga[k] = (x - pcx[own]) * .32f; gb[k] = (y - pcy[own]) * .32f
            } else if (ps.isEmpty()) {
                gp[k] = 1f - y / gh; ga[k] = 0f; gb[k] = -1.6f * dp * ripple
            } else gp[k] = -1f
            k++
        }
        return k
    }

    /** Orma: the wind's work on the sand between two minutes of today, in e-folds (see [Gusts.rate]). */
    private fun blown(fromMin: Float, toMin: Float): Float {
        if (toMin <= fromMin) return 0f
        if (gusts.size < 24) return (toMin - fromMin) / 600f // no record: the old ten-hour softening
        var e = 0f
        var m = fromMin.coerceAtLeast(0f)
        while (m < toMin) {
            val h = (m / 60f).toInt().coerceIn(0, 23)
            val end = min(toMin, (h + 1) * 60f)
            e += gusts[h] * (end - m) / 60f
            m = end
        }
        return e
    }

    // ---- Sentiero: raked gravel, worn by the day's touches ----
    /**
     * Sentiero (24 Nov 2026). Raked gravel, fine level lines across the glass, worn by your hand:
     * every touch on the home screen today presses a hollow with the gravel banked round it, and
     * every swipe drags a path. Where you go often the hollow is deep and bare; the last hour's
     * banks wear the accent. At midnight the garden is raked again. The trail is today's, on this
     * screen, kept on the phone (see [Trail]).
     */
    private fun genSentiero(): Int {
        val cell = 4f * dp
        val cw = (gw / cell).toInt() + 2; val ch = (gh / cell).toInt() + 2
        val wear = FloatArray(cw * ch); val fresh = FloatArray(cw * ch)
        fun splat(x: Float, y: Float, sig: Float, amt: Float, recent: Boolean) {
            val s = sig / cell; val cx0 = x / cell; val cy0 = y / cell
            val rad = (s * 3f).toInt() + 1
            val i0 = (cx0.toInt() - rad).coerceAtLeast(0); val i1 = (cx0.toInt() + rad).coerceAtMost(cw - 1)
            val j0 = (cy0.toInt() - rad).coerceAtLeast(0); val j1 = (cy0.toInt() + rad).coerceAtMost(ch - 1)
            val inv = 1f / (2f * s * s)
            for (j in j0..j1) for (i in i0..i1) {
                val ddx = i - cx0; val ddy = j - cy0
                val v = amt * kotlin.math.exp(-(ddx * ddx + ddy * ddy) * inv)
                wear[j * cw + i] += v
                if (recent) fresh[j * cw + i] += v
            }
        }
        // Each record is fx, fy, kind (0 a tap, 1 a stroke's start, 2 its next point) and age in hours
        val m = trail.size / 4
        var px = 0f; var py = 0f
        for (q in 0 until m) {
            val x = trail[4 * q] * gw; val y = trail[4 * q + 1] * gh
            val kind = trail[4 * q + 2].toInt(); val recent = trail[4 * q + 3] < 1f
            when (kind) {
                0 -> splat(x, y, 9f * dp, .9f, recent)
                1 -> splat(x, y, 5f * dp, .45f, recent)
                else -> {
                    // A swipe is a path, not a row of prints: laid every 3 dp from the last point
                    val seg = hypot(x - px, y - py)
                    val steps = (seg / (3f * dp)).toInt().coerceIn(1, 400)
                    for (st in 1..steps) { val t = st / steps.toFloat(); splat(px + (x - px) * t, py + (y - py) * t, 5f * dp, .45f * 3f * dp / (8f * dp), recent) }
                }
            }
            px = x; py = y
        }
        val hollow = FloatArray(wear.size) { 1f - kotlin.math.exp(-wear[it] * 2.2f) }
        // The bank: a broader spread of the wear, less the hollow itself
        val broad = blur(hollow.copyOf(), cw, ch, 3); val broadF = blur(FloatArray(fresh.size) { 1f - kotlin.math.exp(-fresh[it] * 2.2f) }, cw, ch, 3)
        val rng = Rng(131)
        val rake = 7f * dp
        var k = 0; var guard = 0
        while (k < cap && guard < cap * 40) {
            guard++
            val x = rng.next() * gw; val y = rng.next() * gh
            val q = (y / cell).toInt().coerceIn(0, ch - 1) * cw + (x / cell).toInt().coerceIn(0, cw - 1)
            val ho = hollow[q]
            val rim = (broad[q] * 2.2f - ho * 1.2f).coerceIn(0f, 1f)
            // The lines, with a gentle swell so they read as raked by hand
            val ph = ((y + 3f * dp * sin(x / (90f * dp))) / rake) % 1f
            val line = kotlin.math.exp(-((ph - .5f) / .16f).let { it * it })
            val dens = (.03f + .62f * line * line) * (1f - ho) * (1f - ho) + 1.1f * rim * (1f - ho)
            if (rng.next() > dens) continue
            val c = if (rim > .25f && broadF[q] > broad[q] * .5f) 1 else if (rim > .25f || line > .6f) 0 else 2
            hx[k] = x; hy[k] = y; col[k] = c.toByte(); hash[k] = rng.next()
            // Indole: the rake passes out from the hinge, combing each grain towards its line's middle and
            // heaving it a little ahead of the tines; it lifts round the day's hollows, so the paths stay
            val keep = (1f - ho) * (1f - ho) * (1f - rim)
            gp[k] = if (cover) x / gw else abs(x - gcx) / (gw / 2f)
            ga[k] = 0f; gb[k] = (.5f - ph) * rake * .62f * keep
            gc[k] = (if (cover || x >= gcx) 1f else -1f) * keep
            k++
        }
        return k
    }

    /** Three passes of a box blur of [r] cells each way: near enough a Gaussian. In place; returns [a]. */
    private fun blur(a: FloatArray, cw: Int, ch: Int, r: Int): FloatArray {
        val t = FloatArray(a.size)
        val span = 2 * r + 1f
        repeat(3) {
            for (j in 0 until ch) {
                var acc = 0f
                for (i in -r..r) acc += a[j * cw + i.coerceIn(0, cw - 1)]
                for (i in 0 until cw) {
                    t[j * cw + i] = acc / span
                    acc += a[j * cw + (i + r + 1).coerceAtMost(cw - 1)] - a[j * cw + (i - r).coerceAtLeast(0)]
                }
            }
            for (i in 0 until cw) {
                var acc = 0f
                for (j in -r..r) acc += t[j.coerceIn(0, ch - 1) * cw + i]
                for (j in 0 until ch) {
                    a[j * cw + i] = acc / span
                    acc += t[(j + r + 1).coerceAtMost(ch - 1) * cw + i] - t[(j - r).coerceAtLeast(0) * cw + i]
                }
            }
        }
        return a
    }

    /**
     * Sentiero: where on the upright glass, as fractions of its width and height, a touch at surface
     * x, y lands, so a touch is kept in the same place whichever way the phone is held.
     */
    fun glassFrac(x: Float, y: Float): FloatArray {
        val gx0: Float; val gy0: Float
        when { !turned -> { gx0 = x; gy0 = y }; quarter == 1 -> { gx0 = gw - y; gy0 = x }; else -> { gx0 = y; gy0 = gh - x } }
        return floatArrayOf((gx0 / gw).coerceIn(0f, 1f), (gy0 / gh).coerceIn(0f, 1f))
    }

    // ---- The disc rides a ring round the hinge: low at dawn and dusk, highest at noon ----
    /** x, y and radius of the disc for [sky]. */
    fun disc(sky: SkyState): FloatArray {
        if (style == Style.DESERTO) {
            // Low in the sky on the side the light comes from, always above the sand
            val rad = (if (cover) .07f else .055f) * min(w, h)
            val x = if (sky.minutes < 720) w * (if (cover) .13f else .17f) else w * (if (cover) .87f else .83f)
            val ground = skyAtX(x) - rad - 10f * dp
            val high = h * .10f + rad
            return floatArrayOf(x, ground - (ground - high).coerceAtLeast(0f) * sky.alt.coerceIn(0f, 1f) * .6f, rad)
        }
        val rad = (if (cover) .21f else .11f) * min(w, h)
        val phi = Math.toRadians(-60.0 + 120.0 * sky.alt).toFloat()
        val ring = r * .30f
        // Placed on the upright glass, then turned with it, so the disc keeps its place by the hinge
        val x = gcx + cos(phi) * ring; val y = gcy - sin(phi) * ring
        return floatArrayOf(sx(x, y), sy(x, y), rad)
    }

    /**
     * Notturno: where a planet's spark sits, x, y and drawn width. On the disc's arc by its own
     * height, on a ring nearer the hinge for the east and further out for the west, so the order
     * along the arc is the order of height in the real sky.
     */
    fun spark(p: Spark, sky: SkyState? = null): FloatArray {
        val phi = Math.toRadians(-60.0 + 120.0 * p.alt).toFloat()
        var ring = r * (.22f + .18f * p.west)
        // Never on the moon: a spark that would sit on the disc moves out along its ray, clear of it
        if (sky != null && sky.shown) {
            val d = disc(sky)
            val clear = d[2] + 16f * dp
            repeat(2) {
                val x = gcx + cos(phi) * ring; val y = gcy - sin(phi) * ring
                if (hypot(sx(x, y) - d[0], sy(x, y) - d[1]) < clear) ring = r * .30f + clear * (if (ring >= r * .30f) 1f else -1f)
            }
        }
        val x = gcx + cos(phi) * ring; val y = gcy - sin(phi) * ring
        return floatArrayOf(sx(x, y), sy(x, y), SparkPainter.width(p.size, dp))
    }

    // ---- Forces ----
    /** Concentrato's fill-back: the share of the emptiness left after each frame at rest. */
    private var decay = .95f

    /**
     * Alba (11 Dec 2026): Turno's new pairing rises out of the crease the first time it is seen after
     * sunrise. Every grain starts in a soft band about the hinge line (the main screen's crease, the
     * cover's hinge edge), straight across from its home. It all sets out almost together, the far grain
     * travelling longer, so the pairing grows out of the crease with no seam left behind; the front is
     * uneven (slow swells along the crease, and a little jitter), and each grain lifts on a low arc as it
     * goes and comes down to its place with a soft give (11 Dec, softer). The ground's grooves and the sun
     * come up with it. Under three seconds; nothing runs after.
     */
    var rising = false
        private set
    private var riseT0 = 0L
    /** How far the ground, its grooves and the sun have come up: 0 (the bare ground) to 1 (as built). */
    var risen = 1f
        private set
    /** The crease on this surface: an upright line at [creaseAt] across x, or a level one across y. */
    private val creaseUpright = quarter == 0
    private val creaseAt: Float = when {
        creaseUpright -> if (cover) 0f else w / 2f
        cover -> if (quarter == 1) h.toFloat() else 0f
        else -> h / 2f
    }
    private val creaseFar: Float = if (creaseUpright) max(creaseAt, w - creaseAt) else max(creaseAt, h - creaseAt)

    fun rise(now: Long) {
        if (n == 0) return
        rising = true; riseT0 = now; risen = 0f; empty = 0f; folding = false
        kick.fill(0f); vx.fill(0f); vy.fill(0f)
        settle(now)
    }

    /** One frame of Alba: each grain's offset from home, by when it was let go. */
    private fun settle(now: Long) {
        val el = (now - riseT0).toFloat()
        risen = ((el - RISE_GROUND_FROM) / RISE_GROUND).coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }
        var done = true
        val len = if (creaseUpright) h.toFloat() else w.toFloat()
        for (i in 0 until n) {
            val along = (if (creaseUpright) hy[i] else hx[i]) / len
            val home = if (creaseUpright) hx[i] else hy[i]
            val d = abs(home - creaseAt) / creaseFar
            // A second, independent draw from the grain's hash
            val h2 = (hash[i] * 7.13f + .37f).let { it - floor(it) }
            // The front is uneven: slow swells along the crease, so it arrives as a ragged edge, not a straight one
            val ragged = .5f + .25f * (sin(along * 6.1f + 1.3f) + sin(along * 14.7f + 4.1f))
            // All of it sets out almost together, the far grain travelling longer: it grows out of the crease, leaving no seam
            val t = ((el - d * RISE_SPREAD - ragged * RISE_RAGGED - h2 * RISE_JITTER) / (RISE_EACH + d * RISE_FAR)).coerceIn(0f, 1f)
            if (t < 1f) done = false
            // Ease out with a soft give at the end (a back ease, held small): grain is soft
            val u = t - 1f
            val e = 1f + (RISE_GIVE + 1f) * u * u * u + RISE_GIVE * u * u
            // Waiting in a soft band about the crease, thickest on the line itself, so there is no hard seam
            val c = hash[i] - .5f
            val start = creaseAt + c * abs(c) * 4f * RISE_BAND * dp
            val across = (start - home) * (1f - e)
            // Rising out of the crease: each grain lifts on an arc as it goes out, and comes down to its place
            val lift = if (creaseUpright) -RISE_LIFT * abs(home - start) * (.6f + .8f * h2) * sin(PI.toFloat() * e.coerceIn(0f, 1f)) else 0f
            if (creaseUpright) { ox[i] = across; oy[i] = lift } else { ox[i] = 0f; oy[i] = across }
        }
        if (done) { rising = false; risen = 1f; ox.fill(0f, 0, n); oy.fill(0f, 0, n) }
    }

    /**
     * The fold. [dir] is 1 for opening, -1 for closing. A fast fold with Concentrato on empties the grain
     * for a moment. Orbita and Marea: a tangential push along the swing, outer grain first and furthest.
     * The other five play their own fold (Indole, below).
     */
    fun stir(dir: Int, fast: Boolean, concentrato: Boolean, now: Long, depth: Float = .75f, linger: Float = .95f) {
        if (rising) return
        empty = if (fast && concentrato) depth else 0f
        decay = linger
        if (indole && n > 0) { foldStart(dir, fast, now); return }
        val k0 = (if (fast) 7.5f else 4.2f) * dp * dir
        val spread = if (fast) 260f else 520f
        for (i in 0 until n) {
            val t = hypot(hx[i] - cx, hy[i] - cy) / r
            kick[i] = k0 * (.35f + .65f * t) * (.85f + .3f * hash[i])
            kickAt[i] = now + ((1f - t) * spread).toLong()
        }
    }

    // ---- Indole: each style's own fold (17 Dec 2026) ----
    /**
     * Five styles fold by their own force rather than Orbita's swirl. Each is a short gesture, played out
     * grain by grain from where it lies, that comes to rest exactly as built; opening and closing run
     * opposite ways, and a fast fold is quicker and bolder. Nothing runs after it.
     * - **Stagione:** the fan opens. The year starts gathered on one ray, as a closed fan's ribs lie on
     *   the first, and the days are drawn out in order behind the leading ray: January to December on
     *   opening, December back to January on closing.
     * - **Deserto:** the swing leaves a lip of sand on the crest by the summit, and it breaks and runs down
     *   the face as a tongue: the middle first, the deepest grain furthest, landing with a soft give.
     * - **Tronco:** a growth wave. Each ring swells in turn from the core out to the bark on opening, the
     *   newest ring (still growing) swelling most; on closing the rings draw in from the bark to the core.
     * - **Orma:** the walk is replayed. Each print is pressed again in the order it was walked, its sand
     *   pushed out to the rim and settling back; closing walks it back from now to the morning. Before
     *   the day's first steps, a breath runs up the untouched ripples the way the walk will come.
     * - **Sentiero:** a rake passes. From the hinge out on opening (from the far edge in on closing), the
     *   tines comb the gravel tight onto its lines and heave it a little ahead, lifting round the day's
     *   hollows and paths, and the gravel eases back to its raked rest behind them.
     */
    var folding = false
        private set
    private var foldT0 = 0L
    private var foldDir = 1
    private var foldFast = false
    private var foldEnd = 0f

    /** A vector in the upright glass, turned to this surface (the hinge styles are laid out upright). */
    private fun rvx(x: Float, y: Float) = when { !turned -> x; quarter == 1 -> y; else -> -y }
    private fun rvy(x: Float, y: Float) = when { !turned -> y; quarter == 1 -> -x; else -> x }

    private fun foldStart(dir: Int, fast: Boolean, now: Long) {
        folding = true; foldT0 = now; foldDir = if (dir < 0) -1 else 1; foldFast = fast
        kick.fill(0f, 0, n); vx.fill(0f, 0, n); vy.fill(0f, 0, n); ox.fill(0f, 0, n); oy.fill(0f, 0, n); pressed = false
        foldEnd = when (style) {
            Style.STAGIONE -> (if (fast) FAN_FAST else FAN) + 140f
            Style.DESERTO -> desertoSlip(fast)
            Style.TRONCO -> (if (fast) GROW_FAST else GROW) + (if (fast) RING_FAST else RING) * 1.6f + 80f
            Style.ORMA -> (if (fast) WALK_FAST else WALK) + STEP * 1.25f + 60f
            Style.SENTIERO -> (if (fast) RAKE_FAST else RAKE) + TINES + 80f
            else -> 0f
        }
        fold(now)
    }

    /**
     * Deserto's slip, worked out at the fold from the skyline: the summit, the tongue's span along the
     * crest (to the side the swing went: right on opening, left on closing) and each grain's part in it.
     * [gp] holds when the grain lets go (ms), [gc] how long it runs, [ga] how far it starts above home.
     * Returns how long the slip lasts.
     */
    private fun desertoSlip(fast: Boolean): Float {
        val s = deserSky
        if (s.isEmpty()) { gp.fill(-1f, 0, n); return 0f }
        var top = h.toFloat(); var at = w * .5f
        val a = (s.size * .1f).toInt(); val b = (s.size * .9f).toInt()
        for (i in a until b) if (s[i] < top) { top = s[i]; at = (i + .5f) * deserCell }
        val xc = at + foldDir * w * .05f
        val half = w * (if (fast) .2f else .14f)
        val run = (if (fast) 150f else 100f) * dp
        val lip = .1f
        var last = 0f
        for (i in 0 until n) {
            gp[i] = -1f
            val x = hx[i]; val y = hy[i]
            val across = abs(x - xc) / half
            if (across >= 1f) continue
            val sk = skyAtX(x)
            val down = y - sk
            if (down < -.5f * dp) continue // the sky, the stars and the plume stay put
            val body = cos(across * 1.5708f).let { it * it }
            // A ragged toe: the tongue runs further where the sand is deeper
            val ragged = .85f + .15f * sin(x / (17f * dp) + 1.1f) + .1f * sin(x / (5.3f * dp))
            val reach = run * (.45f + .55f * body) * ragged
            if (down > reach) continue
            val f = (down / reach).coerceIn(0f, 1f)
            ga[i] = -down.coerceAtLeast(0f) * (1f - lip) // bunched on the lip at the start
            gb[i] = (hash[i] - .5f) * 2.4f * dp * f // a little spread as it runs
            gp[i] = SLIP_HOLD + (1f - body) * 140f + hash[i] * 70f
            gc[i] = (if (fast) 360f else 500f) + f * (if (fast) 300f else 420f)
            last = max(last, gp[i] + gc[i])
        }
        return last + 40f
    }

    /** One frame of the style's fold: each grain's offset from home. Ends with every grain at home. */
    private fun fold(now: Long) {
        val el = (now - foldT0).toFloat()
        if (el >= foldEnd) {
            folding = false; ox.fill(0f, 0, n); oy.fill(0f, 0, n); return
        }
        val open = foldDir > 0
        when (style) {
            Style.STAGIONE -> {
                // The leading ray's share of the year, easing out as a fan does when it is flicked open
                val tt = ((el - 40f) / (if (foldFast) FAN_FAST else FAN)).coerceIn(0f, 1f)
                val e = 1f - (1f - tt).let { it * it * it }
                val soft = .035f
                for (i in 0 until n) {
                    val yr = gp[i]
                    // Every day after the leading ray lies gathered on it; the ribs nearest it lag a hair
                    val f = e * (1f + 2.2f * soft) - hash[i] * .01f
                    val pos = if (open) yr else 1f - yr
                    val hh = (.5f + .5f * (f - pos) / soft).coerceIn(0f, 1f)
                    val lies = (f + (pos - f) * hh - soft * hh * (1f - hh)).coerceAtLeast(0f)
                    val target = if (open) lies else 1f - lies
                    val turn = (target - yr) * ga[i]
                    if (turn == 0f) { ox[i] = 0f; oy[i] = 0f; continue }
                    val c = cos(turn); val sn = sin(turn)
                    val dx = hx[i] - cx; val dy = hy[i] - cy
                    ox[i] = dx * c - dy * sn - dx; oy[i] = dx * sn + dy * c - dy
                }
            }
            Style.DESERTO -> {
                for (i in 0 until n) {
                    val at = gp[i]
                    if (at < 0f) continue
                    val t = ((el - at) / gc[i]).coerceIn(0f, 1f)
                    // Sand gathers speed down the face, then lands with a small give: grain is soft
                    val g = t * sqrt(t)
                    val u = g - 1f
                    val e = 1f + (SLIP_GIVE + 1f) * u * u * u + SLIP_GIVE * u * u
                    oy[i] = ga[i] * (1f - e)
                    ox[i] = gb[i] * e * (1f - e) * 4f
                }
            }
            Style.TRONCO -> {
                val across = if (foldFast) GROW_FAST else GROW
                val ring = if (foldFast) RING_FAST else RING
                val amp = (if (foldFast) 5.5f else 3.6f) * dp * (if (open) 1f else -1f)
                val outer = troncoOuter * 1.04f
                for (i in 0 until n) {
                    val dx = hx[i] - cx; val dy = hy[i] - cy
                    val rr = hypot(dx, dy)
                    val rho = (rr / outer).coerceIn(0f, 1.1f)
                    val front = (if (open) rho else 1.1f - rho) / 1.1f * across
                    val ph = (el - front - hash[i] * 40f) / ring
                    if (ph <= 0f || ph >= 1.6f) { ox[i] = 0f; oy[i] = 0f; continue }
                    val g = if (ph < 1f) sin(PI.toFloat() * ph) else -.18f * sin(PI.toFloat() * (ph - 1f) / .6f)
                    // The newest ring, still growing, swells most
                    val bark = ((rho - .84f) / .16f).coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }
                    val a = amp * (.55f + .45f * rho) * (1f + 1.3f * bark) * g
                    val k = if (rr < 1f) 0f else a / rr
                    ox[i] = dx * k; oy[i] = dy * k
                }
            }
            Style.ORMA -> {
                val walk = if (foldFast) WALK_FAST else WALK
                for (i in 0 until n) {
                    val o = gp[i]
                    if (o < 0f) continue
                    val at = (if (open) o else 1f - o) * walk
                    val t = (el - at - hash[i] * 25f) / STEP
                    val p = when {
                        t <= 0f || t >= 1.25f -> 0f
                        // The foot comes down quickly and comes away slowly; the sand gives back a little
                        t < .22f -> (t / .22f).let { it * it * (3f - 2f * it) }
                        t < 1f -> 1f - ((t - .22f) / .78f).let { it * it * (3f - 2f * it) }
                        else -> -.12f * sin(PI.toFloat() * (t - 1f) / .25f)
                    }
                    val push = p * (if (foldFast) 1.25f else 1f)
                    ox[i] = rvx(ga[i], gb[i]) * push; oy[i] = rvy(ga[i], gb[i]) * push
                }
            }
            Style.SENTIERO -> {
                val across = if (foldFast) RAKE_FAST else RAKE
                val heave = (if (foldFast) 2.6f else 1.8f) * dp
                for (i in 0 until n) {
                    val front = (if (open) gp[i] else 1f - gp[i]) * across
                    val t = (el - front - hash[i] * 30f) / TINES
                    if (t <= 0f || t >= 1f) { ox[i] = 0f; oy[i] = 0f; continue }
                    // Combed tight as the tines pass, then easing back to the raked rest
                    val comb = if (t < .3f) (t / .3f).let { it * it * (3f - 2f * it) } else 1f - ((t - .3f) / .7f).let { it * it * (3f - 2f * it) }
                    val push = sin(PI.toFloat() * t) * heave * gc[i] * (if (open) 1f else -1f)
                    val gx = ga[i] * comb + push; val gy = gb[i] * comb
                    ox[i] = rvx(gx, gy); oy[i] = rvy(gx, gy)
                }
            }
            else -> folding = false
        }
    }

    /**
     * Orbita's bow (28 Nov 2026). A held finger draws the nearby rings towards it: each grain within
     * [bowReach] is led along its own ray from the hinge towards the finger's ring, most where it is
     * nearest, so the bands bend round the fingertip rather than parting. Nothing is moved directly:
     * the bow only sets where each grain's spring rests, eased in over about a fifth of a second and
     * out over about a third, and the grain's own soft spring carries it there and back. The bow's
     * centre trails the finger, so a drag sweeps the bend along the rings like a wake.
     */
    private val orbita = style == Style.ORBITA
    private val bowReach = (if (cover) 180f else 230f) * dp
    private var bowHeld = false
    private var bow = 0f
    private var bowX = 0f; private var bowY = 0f
    private var bowTX = 0f; private var bowTY = 0f

    /** A finger: grain yields under it and is dragged a little with it; neighbours follow. */
    fun touch(x: Float, y: Float, down: Boolean) {
        if (rising || folding) { pressed = false; return }
        if (orbita) {
            if (!down) { bowHeld = false; pressed = false; return }
            if (!bowHeld && bow < .02f) { bowX = x; bowY = y }
            bowTX = x; bowTY = y; bowHeld = true
            pressed = true; lastX = x; lastY = y
            return
        }
        if (!down) { pressed = false; return }
        val rho = 64f * dp; val rho2 = rho * rho
        val mvx = if (pressed) x - lastX else 0f
        val mvy = if (pressed) y - lastY else 0f
        for (i in 0 until n) {
            val dx = hx[i] + ox[i] - x; val dy = hy[i] + oy[i] - y
            val d2 = dx * dx + dy * dy
            if (d2 > rho2) continue
            val d = sqrt(d2).coerceAtLeast(1f)
            val f = (1f - d / rho).let { it * it }
            vx[i] += dx / d * f * 2.2f * dp + mvx * f * .18f
            vy[i] += dy / d * f * 2.2f * dp + mvy * f * .18f
        }
        pressed = true; lastX = x; lastY = y
    }

    // ---- Posa: the grain at rest round the home screen's widgets (20 Dec 2026) ----
    /** Whether this style settles round widgets: the two Mechack chose from the preview. */
    val settles = style == Style.TRONCO || style == Style.STAGIONE
    /** Where each grain's spring rests, off its home; null while every grain rests at home. */
    private var restX: FloatArray? = null
    private var restY: FloatArray? = null
    /** The places it is resting round, and whether it is still on its way there. */
    @Volatile var posed: List<PosaRules.Box> = emptyList()
        private set
    var posing = false
        private set

    /** Each grain's resting offset round [boxes]. Reads only what was laid, so any thread may ask. */
    fun rests(boxes: List<PosaRules.Box>): Pair<FloatArray, FloatArray>? {
        if (!settles || boxes.isEmpty() || n == 0) return null
        val x = FloatArray(n); val y = FloatArray(n)
        if (style == Style.TRONCO) PosaRules.knot(hx, hy, n, cx, cy, dp, boxes, x, y)
        else PosaRules.part(hx, hy, n, cx, cy, dp, gb, boxes, x, y)
        return x to y
    }

    /** Rest round [boxes] at the offsets [to] from now on. [atOnce]: be there already, with no movement. */
    fun pose(boxes: List<PosaRules.Box>, to: Pair<FloatArray, FloatArray>?, atOnce: Boolean) {
        posed = boxes; restX = to?.first; restY = to?.second
        if (atOnce) {
            posing = false
            if (rising || folding) return
            vx.fill(0f); vy.fill(0f)
            if (to == null) { ox.fill(0f); oy.fill(0f) } else { to.first.copyInto(ox); to.second.copyInto(oy) }
        } else posing = true
    }

    /**
     * One frame of a soft spring home, with a touch of give, because grain is soft. Returns true
     * while anything still moves; when it returns false the caller stops drawing.
     */
    fun step(now: Long): Boolean {
        val dt = if (last == 0L) 1f else min(2.5f, (now - last) / 16.67f).coerceAtLeast(.1f)
        last = now
        if (rising) { settle(now); if (!rising) last = 0L; return true }
        if (folding) { fold(now); if (!folding) last = 0L; return true }
        val k = .010f * dt
        val damp = .915f.pow(dt)
        var energy = 0f
        val px = restX; val py = restY
        // Orbita's bow: its strength and centre ease towards the finger, never jumping
        val bowing = orbita && (bowHeld || bow > .002f)
        var bowF = 0f; var bowR2 = 1f; var bowRf = 0f
        if (bowing) {
            val inOut = 1f - exp(-dt * 16.67f / (if (bowHeld) 190f else 320f))
            bow += ((if (bowHeld) 1f else 0f) - bow) * inOut
            if (!bowHeld && bow < .002f) bow = 0f
            val follow = 1f - exp(-dt * 16.67f / 70f)
            bowX += (bowTX - bowX) * follow; bowY += (bowTY - bowY) * follow
            // Smoothstep, so the bend gathers and lets go softly at both ends
            bowF = bow * bow * (3f - 2f * bow)
            bowR2 = bowReach * bowReach
            bowRf = hypot(bowX - cx, bowY - cy)
            energy = 1f
        }
        for (i in 0 until n) {
            if (kick[i] != 0f) {
                if (now >= kickAt[i]) {
                    val dx = hx[i] - cx; val dy = hy[i] - cy
                    val rr = hypot(dx, dy).coerceAtLeast(1f)
                    vx[i] += -dy / rr * kick[i]; vy[i] += dx / rr * kick[i]
                    kick[i] = 0f
                }
                energy = 1f
            }
            var tx = if (px != null) px[i] else 0f; var ty = if (py != null) py[i] else 0f
            if (bowF > 0f) {
                val dx = hx[i] - bowX; val dy = hy[i] - bowY
                val d2 = dx * dx + dy * dy
                if (d2 < bowR2) {
                    val q = 1f - d2 / bowR2
                    val rx = hx[i] - cx; val ry = hy[i] - cy
                    val rg = hypot(rx, ry).coerceAtLeast(1f)
                    // Towards the finger's ring, by up to about four fifths of the gap, never more than 56 dp
                    val pull = ((bowRf - rg) * .8f * q * q * bowF).coerceIn(-56f * dp, 56f * dp)
                    tx = rx / rg * pull; ty = ry / rg * pull
                }
            }
            vx[i] = (vx[i] - (ox[i] - tx) * k) * damp
            vy[i] = (vy[i] - (oy[i] - ty) * k) * damp
            ox[i] += vx[i] * dt; oy[i] += vy[i] * dt
            val e = abs(vx[i]) + abs(vy[i]) + (abs(ox[i] - tx) + abs(oy[i] - ty)) * .01f
            if (e > energy) energy = e
        }
        if (empty > 0f) {
            if (energy < 1.2f * dp) empty *= decay.pow(dt)
            if (empty < .01f) empty = 0f
        }
        // Marea on charge: the grain near the surface rises and falls on a slow swell
        if (breathing) {
            if (breathT0 == 0L) breathT0 = now
            val t = (now - breathT0) / 1000f
            val band = 40f * dp
            for (i in 0 until n) {
                val d = hy[i] - surface(hx[i])
                if (d > band) continue
                val f = 1f - (d.coerceAtLeast(0f) / band)
                oy[i] = 2.6f * dp * f * sin(t * 1.1f + hx[i] / (w * .18f)) + oy[i] * .2f
            }
        }
        val moving = energy > .01f * dp || pressed || empty > 0f || breathing
        if (!moving) { last = 0L; posing = false }
        return moving
    }

    companion object {
        /** Alba's timings, in ms: how long each grain takes, the spread from the crease out, and a little jitter. */
        const val RISE_EACH = 1300f
        /** Extra time for the grain furthest from the crease, so it travels further without setting out later. */
        const val RISE_FAR = 500f
        const val RISE_SPREAD = 250f
        /** How far the front runs ahead or behind along the crease, so its edge is uneven. */
        const val RISE_RAGGED = 450f
        const val RISE_JITTER = 300f
        /** The soft band about the crease the grain waits in, in dp either side. */
        const val RISE_BAND = 14f
        /** How high a grain lifts on its way out, as a share of the distance it travels. */
        const val RISE_LIFT = .15f
        /** The ground's grooves and the sun come up from 300 ms in, over 1.6 s. */
        const val RISE_GROUND_FROM = 300f
        const val RISE_GROUND = 1800f
        /** How far a grain gives past home before settling (a back ease's overshoot, kept small). */
        const val RISE_GIVE = .4f

        /** Indole's timings, in ms. Stagione: the fan from first ray to last. */
        const val FAN = 1150f
        const val FAN_FAST = 720f
        /** Deserto: how long the lip holds before it breaks, and the landing's give. */
        const val SLIP_HOLD = 70f
        const val SLIP_GIVE = .22f
        /** Tronco: the wave from core to bark, and how long each ring takes to swell and settle. */
        const val GROW = 950f
        const val GROW_FAST = 620f
        const val RING = 420f
        const val RING_FAST = 320f
        /** Orma: the day's walk, first print to last, and one footfall. */
        const val WALK = 1500f
        const val WALK_FAST = 950f
        const val STEP = 360f
        /** Sentiero: the rake across the glass, and the tines passing a grain. */
        const val RAKE = 950f
        const val RAKE_FAST = 600f
        const val TINES = 380f
    }

    /** Interleaved x, y for every grain. */
    fun positions(out: FloatArray) {
        for (i in 0 until n) { out[2 * i] = hx[i] + ox[i]; out[2 * i + 1] = hy[i] + oy[i] }
    }
}
