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
 * Both screens, both ways round (12 Nov 2026). Orbita answers to the hinge, which
 * stays where it is on the glass when the phone turns, so they are laid out the right way up for
 * the glass and then turned with it: on the cover held sideways, the hinge runs along the bottom
 * (or the top). Every other style answers to gravity, so water and ground always lie at the foot of the view.
 */
class Scene(
    val w: Int,
    val h: Int,
    val dp: Float,
    val style: Style,
    coverOverride: Boolean? = null,
    /** Marea: the battery, 0 to 1, and whether it is charging (the only time its surface moves). On charge Scia's water never stops. */
    val level: Float = 1f,
    var charging: Boolean = false,
    /** The display's rotation (Surface.ROTATION_*), to tell which way a sideways surface was turned. */
    rotation: Int = 0,
    /** The sky: the sun or moon that lights Scia, Crinale, Deserto, Orma and Sentiero, and Notturno's night. */
    sky: SkyState? = null,
    /** The weather outside now: Scia, Deserto and Orma read its wind. */
    private val weather: Wx? = null,
    /** Sentiero: today's touches on this screen, as fractions of the upright glass (see [Trail]). */
    private val trail: FloatArray = FloatArray(0),
    /** Orma: today's steps, one value a minute from midnight (see [Steps]), and the minute it is now. */
    private val walk: FloatArray = FloatArray(0),
    private val walkNow: Int = 0,
    /** Orma: the day, so each day's walk wanders its own way and keeps it all day. */
    private val walkDay: Long = 0L,
    /** Crinale: the last seven days, oldest first, minutes of use in each hour (see [Growth.week]); and the hour it is now. */
    private val week: Array<FloatArray?> = emptyArray(),
    private val weekNow: Float = 24f,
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
    private val turned = quarter != 0 && style == Style.ORBITA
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

    /** Deserto, Scia and Crinale: whether the ground was lit from the left (the morning) and by night, so the renderer knows when to relight it. */
    val litMorning: Boolean = (sky?.minutes ?: 600) < 720
    val atNight: Boolean = sky?.day == false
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
     * that has rings to swirl) and Marea keeps it too, as Mechack chose not to change Marea. The others
     * fold by their own force; see [stir]. What a grain needs to know for its style's fold, laid with the
     * grain (so declared before [n]): [gp] its place in the gesture's order (0 to 1, or -1 to stay still),
     * and [ga], [gb], [gc] that style's vectors, in the upright glass, turned with [rv] when it moves.
     */
    private val indole = style != Style.ORBITA && style != Style.MAREA && style != Style.SCIA
    private val gp = FloatArray(if (indole) cap else 0)
    private val ga = FloatArray(if (indole) cap else 0)
    private val gb = FloatArray(if (indole) cap else 0)
    private val gc = FloatArray(if (indole) cap else 0)
    /** Scia: the sea, which moves its own grain; and Crinale's ridges. Null on every other style. */
    var sea: Sea? = null
        private set
    private var ridges: Ridges? = null
    /**
     * Deserto, Orma and Sentiero: smooth sand under the one sky (see [Land]). Their grains are the sand's own, and
     * are seen only while they are off their places: at rest the surface is whole and nothing of them shows.
     */
    var land: Land? = null
        private set
    /** Whole sand with every loose grain home: nothing but the finger's furrow is worked out until a fold or the dawn. */
    private var asleep = false
    /** Whether any loose grain is off its place, so there is something to draw over whole sand. */
    var adrift = false
        private set
    /** Where a finger has pressed that sand, until it fills again. */
    var furrow: Furrow? = null
        private set
    /** Which of the sand's tones each of those grains takes, read from the picture beneath it (see [Backdrop]). */
    var tone = ByteArray(0)

    val n: Int = when (style) {
        Style.ORBITA -> genOrbita()
        Style.CRINALE -> genCrinale()
        Style.MAREA -> genMarea()
        Style.SCIA -> genScia()
        Style.SENTIERO -> genSentiero()
        Style.DESERTO -> genDeserto()
        Style.ORMA -> genOrma()
    }.also { k ->
        if (turned) for (i in 0 until k) { val x = hx[i]; val y = hy[i]; hx[i] = sx(x, y); hy[i] = sy(x, y) }
    }

    init { stow() }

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

    // ---- Crinale: the last seven days as seven ridges, today's nearest (see [Ridges]) ----
    private fun genCrinale(): Int {
        val rd = Ridges(w, h, dp, week, weekNow, lightRight = !litMorning)
        ridges = rd
        return rd.lay(cap, atNight, hx, hy, col, hash, gp)
    }

    /** Crinale at rest: the rock behind a nearer ridge waits off the glass. */
    private fun stow() {
        val rd = ridges ?: return
        for (i in 0 until n) oy[i] = if (rd.hidden(gp[i])) Ridges.AWAY else 0f
    }

    // ---- Scia: the wake of light the sun or moon lays over open water (see [Sea]) ----
    private fun genScia(): Int {
        val se = Sea(w, h, dp, cover)
        sea = se
        se.blow(weather?.wind ?: 3f, weather?.dir ?: 250f, atOnce = true)
        val rng = Rng(211)
        // The stars first, so the sea's grains lie together at the end
        var k = 0
        var stars = (w / dp * h / dp * (if (atNight) .0016f else .0002f)).toInt()
        while (stars-- > 0) {
            val x = rng.next() * w; val y = rng.next() * (se.horizon - 8f * dp)
            if (rng.next() < .8f * y / se.horizon) continue
            hx[k] = x; hy[k] = y; hash[k] = rng.next(); col[k] = (if (rng.next() < .45f) 0 else 2).toByte(); k++
        }
        k = se.lay(k, (cap * .97f).toInt(), hx, hy, col, hash, rng, w * side())
        skyAt?.let { shine(it) }
        return k
    }

    /** Scia and Crinale: where across the view the sun or moon hangs, on the left before noon and the right after. */
    private fun side() = if (litMorning) (if (style == Style.SCIA) .34f else .26f) else (if (style == Style.SCIA) .66f else .74f)

    /** Scia: the light as it now stands. A thin moon lays less of it than a full one. */
    fun shine(sky: SkyState) {
        val se = sea ?: return
        val d = disc(sky)
        val moon = if (sky.day) 1f else .45f + .55f * (1f - cos(2 * PI * sky.phase).toFloat()) / 2f
        se.light(d[0], d[1], if (sky.shown) moon else 0f)
    }

    // ---- Deserto, Orma and Sentiero: smooth sand under one sky (see [Land]) ----
    private fun lie(): Land {
        val lat = Sky.place.lat.toFloat()
        val top = min(90f, 90f - abs(lat) + (if (skyAt?.day == false) 28.6f else 23.44f))
        return Land(w, h, dp, style, cover, skyAt, weather, lat < 0f, top).also { land = it; tone = ByteArray(cap); furrow = Furrow(it) }
    }
    /** As many grains as the moving sand needs: fine, and never the whole surface. */
    private val loose: Int get() = (cap * .5f).toInt()

    /** Deserto: the sand that can slip or be stirred lies anywhere on the dune and the plain. */
    private fun genDeserto(): Int {
        val ld = lie()
        deserSky = ld.skyline; deserCell = 1f
        val rng = Rng(151)
        var k = 0
        // Half of it lies about the summit, where the fold shakes a slip loose; the rest waits for a finger
        val top = ld.skyline.indices.minByOrNull { ld.skyline[it] } ?: (w / 2)
        while (k < loose) {
            val slip = k < loose / 2
            val x = if (slip) top + (rng.next() - .5f) * w * .52f else rng.next() * w
            if (x < 0f || x >= w) continue
            val sk = ld.skyline[x.toInt().coerceIn(0, w - 1)]
            hx[k] = x; hy[k] = (sk + (if (slip) min(160f * dp, h - sk) else h - sk) * rng.next()).coerceAtMost(h - 1f); hash[k] = rng.next(); k++
        }
        return k
    }

    /** Deserto: where the sky meets the sand, column by column, to set the sun or moon above it. */
    private fun skyAtX(x: Float): Float {
        val s = deserSky
        if (s.isEmpty()) return h * .5f
        return s[(x / deserCell).toInt().coerceIn(0, s.size - 1)]
    }

    // ---- Orma: today's steps, walking away across the sand ----
    /**
     * Orma. Today's steps as prints in the sand, one for every [perPrint] steps, laid in the order they were
     * walked: in at the foot of the glass and away towards the horizon, wandering as a walk does, each day its own
     * way. The stride follows the pace (a stroll short, a run longest and dug in at the toes); after a quarter of an
     * hour still, the feet stand side by side before the trail goes on. Each print is softened by as much as
     * today's real wind has blown over it since (see [Gusts]), and the last hour's wear the accent. The trail
     * stops where you are now; ahead of it the sand is untouched.
     */
    private fun genOrma(): Int {
        val ld = lie()
        val rng = Rng((walkDay % 2_000_000L).toInt() + 17)
        val near = ld.f * ld.eye / (h - ld.horizon)
        // The line of the walk, by how far off it is: it sweeps from side to side of what the eye can see there
        val reach = min(w * .5f / ld.f, .5f) * .92f
        val turns = 2.5f + 1.1f * rng.next(); val at = 6.283f * rng.next(); val at2 = 6.283f * rng.next()
        fun lineAt(z: Float): Float { val q = kotlin.math.ln(z / near); return reach * z * (.56f * sin(turns * q + at) + .17f * sin(turns * 2.3f * q + at2)) }
        val m = 2400; val far = near * 11f
        val lz = FloatArray(m) { near * 1.02f * (far / near).pow(it / (m - 1f)) }; val lx = FloatArray(m) { lineAt(lz[it]) }
        val len = FloatArray(m)
        for (i in 1 until m) len[i] = len[i - 1] + hypot(lx[i] - lx[i - 1], lz[i] - lz[i - 1])
        // Each print: how far along, foot (+1 right, -1 left), age in hours, and whether it ran
        val ps = ArrayList<FloatArray>()
        fun lay(per: Float): Float {
            ps.clear()
            var acc = 0f; var s = -.3f; var last = -999; var foot = 1f
            for (t in walk.indices) {
                val spm = walk[t]
                if (spm <= 0f) continue
                acc += spm
                while (acc >= per) {
                    acc -= per
                    if (last >= 0 && t - last > 15 && ps.isNotEmpty()) {
                        val p = ps[ps.size - 1]
                        ps += floatArrayOf(p[0], -p[1], p[2], 0f)
                        s += .45f
                    }
                    s += if (spm < 60f) .62f else if (spm < 100f) .76f else if (spm < 130f) .86f else 1.08f
                    ps += floatArrayOf(s, foot, (walkNow - t) / 60f, if (spm >= 130f) 1f else 0f)
                    foot = -foot; last = t
                }
            }
            return s
        }
        var per = 100f
        if (walk.isNotEmpty()) while (lay(per) > len[m - 1] - .3f && per < 20_000f) per += 50f
        perPrint = per.toInt(); prints = ps.size
        var seg = 0
        val out = ArrayList<Land.Print>(ps.size)
        for (p in ps) {
            while (seg < m - 2 && len[seg + 1] < p[0]) seg++
            val turn = kotlin.math.atan2(lx[seg + 1] - lx[seg], lz[seg + 1] - lz[seg])
            // Each foot to its own side of the line, turned out a little, as feet are
            out += Land.Print(lx[seg] + p[1] * .14f * cos(turn), lz[seg] - p[1] * .14f * sin(turn), turn, p[1],
                .45f + .55f * exp(-blown(walkNow - p[2] * 60f, walkNow.toFloat())), p[3] > .5f, p[2] < 1f)
        }
        ld.prints = out
        // The sand of the prints, which the fold presses again in the order they were walked, and the rest
        val gr = Rng(149)
        var k = 0
        val own = if (out.isEmpty()) 0 else (loose * .55f).toInt()
        // More of it where a print is larger to the eye
        val share = FloatArray(out.size); var sum = 0f
        for ((i, p) in out.withIndex()) { sum += 1f / (p.z * p.z); share[i] = sum }
        for (q in 0 until own) {
            val at0 = gr.next() * sum
            val i = share.indexOfFirst { it >= at0 }.coerceAtLeast(0); val p = out[i]
            val u = (gr.next() * 17f - 8.5f) * Land.UNIT; val v = (gr.next() * 11f - 5.5f) * Land.UNIT
            val g = ld.project(p.x + v * cos(p.turn) + u * sin(p.turn), p.z - v * sin(p.turn) + u * cos(p.turn))
            if (g[0] < 0f || g[0] >= w || g[1] >= h || g[1] < ld.horizon) continue
            val c = ld.project(p.x, p.z)
            hx[k] = g[0]; hy[k] = g[1]; hash[k] = gr.next()
            gp[k] = if (out.size > 1) i / (out.size - 1f) else 0f
            ga[k] = (g[0] - c[0]) * .36f; gb[k] = (g[1] - c[1]) * .36f
            k++
        }
        while (k < loose) {
            val x = gr.next() * w; val y = ld.horizon + (h - ld.horizon) * gr.next()
            hx[k] = x; hy[k] = y; hash[k] = gr.next()
            // With no steps yet, a breath runs up the untouched sand, the way the walk will go
            if (out.isEmpty()) { gp[k] = (h - y) / (h - ld.horizon); ga[k] = 0f; gb[k] = -2.2f * dp * hash[k] } else gp[k] = -1f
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
     * Sentiero. Raked gravel running away to the horizon, its lines meeting at the foot of the sun or moon, worn
     * by your hand: every touch on the home screen today presses a hollow where it fell, with the gravel raked in
     * rings round it, and every swipe drags a path. The last hour's rims wear the accent. At midnight the garden
     * is raked again. A touch in the sky finds no gravel and leaves no mark. The trail is today's, on this
     * screen, kept on the phone (see [Trail]).
     */
    private fun genSentiero(): Int {
        val ld = lie()
        // The trail is kept as places on the upright glass; on this surface they lie where the finger fell
        val uw = if (quarter == 0) w else h; val uh = if (quarter == 0) h else w
        val pts = trail.copyOf()
        for (q in 0 until pts.size / 4) {
            val x = trail[4 * q] * uw; val y = trail[4 * q + 1] * uh
            when (quarter) { 0 -> { pts[4 * q] = x; pts[4 * q + 1] = y }; 1 -> { pts[4 * q] = y; pts[4 * q + 1] = uw - x }; else -> { pts[4 * q] = uh - y; pts[4 * q + 1] = x } }
        }
        ld.wear(pts)
        val rng = Rng(131)
        for (k in 0 until loose) {
            val x = rng.next() * w; val y = ld.horizon + (h - ld.horizon) * rng.next()
            hx[k] = x; hy[k] = y; hash[k] = rng.next()
            // Indole: the rake passes out from the hinge, combing each grain towards its line's crown and heaving it
            // a little ahead of the tines; it lifts round the day's hollows, so the paths stay
            val g = ld.ground(x, y)
            val keep = ((ld.worn(x, y) - Land.RINGS) / .08f).coerceIn(0f, 1f)
            val along = when (quarter) { 0 -> if (cover) x / w else abs(x - w / 2f) / (w / 2f)
                1 -> if (cover) (h - y) / h else abs(y - h / 2f) / (h / 2f); else -> if (cover) y / h else abs(y - h / 2f) / (h / 2f) }
            gp[k] = along
            val tine = Land.TINE * ld.f / g[1]
            ga[k] = ((.5f - ld.rake(g[0], g[1])) * tine * .5f).coerceIn(-7f * dp, 7f * dp) * keep; gb[k] = 0f
            gc[k] = (if (quarter != 0 || cover || x >= w / 2f) 1f else -1f) * keep
        }
        return loose
    }

    /**
     * Sentiero: where on the upright glass, as fractions of its width and height, a touch at surface
     * x, y lands, so a touch is kept in the same place whichever way the phone is held.
     */
    fun glassFrac(x: Float, y: Float): FloatArray {
        val gx0: Float; val gy0: Float
        val uw = if (quarter == 0) w else h; val uh = if (quarter == 0) h else w
        when (quarter) { 0 -> { gx0 = x; gy0 = y }; 1 -> { gx0 = uw - y; gy0 = x }; else -> { gx0 = y; gy0 = uh - x } }
        return floatArrayOf((gx0 / uw).coerceIn(0f, 1f), (gy0 / uh).coerceIn(0f, 1f))
    }

    // ---- The disc rides a ring round the hinge: low at dawn and dusk, highest at noon ----
    /** x, y and radius of the disc for [sky]. */
    fun disc(sky: SkyState): FloatArray {
        // One sky: in its true direction, as high as it stands
        land?.let { val b = it.body(sky.az, sky.alt, it.rad); return floatArrayOf(b[0], b[1], it.rad) }
        if (style == Style.SCIA || style == Style.CRINALE) {
            // In the open sky, on the side the light comes from: just clear of the horizon as it rises, high at its highest
            val rad = (if (cover) .07f else .055f) * min(w, h)
            val x = w * side()
            var ground = sea?.horizon ?: h.toFloat()
            ridges?.let { for (i in -2..2) ground = min(ground, it.skyline(x + i * rad * .5f)) }
            val low = ground - rad - (if (style == Style.SCIA) 3f else 12f) * dp
            val high = h * .11f + rad
            return floatArrayOf(x, low - (low - high).coerceAtLeast(0f) * sky.alt.coerceIn(0f, 1f).pow(.8f), rad)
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
        land?.let {
            // On the same map as the sun and moon, so the way they stand to one another is the real one
            val b = it.body(p.az, p.alt, 3f * dp, 10f * dp)
            if (sky != null && sky.shown) {
                // Only where the drawn moon, larger than life, would cover it: out past the rim, the way it lies
                val d = disc(sky); val clear = d[2] + 9f * dp; val dx = b[0] - d[0]; val dy = b[1] - d[1]; val r = hypot(dx, dy)
                if (r < clear) { b[0] = d[0] + (if (r < 1f) clear else dx / r * clear); b[1] = d[1] + (if (r < 1f) 0f else dy / r * clear) }
            }
            return floatArrayOf(b[0], b[1], SparkPainter.width(p.size, dp) * 1.35f)
        }
        if (style == Style.SCIA || style == Style.CRINALE) {
            // Over open sky: from east on the left to west on the right, as high as each really stands
            var x = w * (.08f + .84f * p.west)
            val ground = (sea?.horizon ?: ridges?.skyline(x) ?: h * .5f) - 14f * dp
            val y = ground - (ground - h * .09f) * p.alt.coerceIn(0f, 1f)
            if (sky != null && sky.shown) {
                val d = disc(sky); val clear = d[2] + 16f * dp
                if (hypot(x - d[0], y - d[1]) < clear) x = d[0] + (if (x < d[0]) -clear else clear)
            }
            return floatArrayOf(x, y, SparkPainter.width(p.size, dp))
        }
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
        asleep = false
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
        ridges?.let { for (i in 0 until n) if (it.hidden(gp[i])) oy[i] = Ridges.AWAY }
    }

    /**
     * The fold. [dir] is 1 for opening, -1 for closing. A fast fold with Concentrato on empties the grain
     * for a moment. Orbita and Marea: a tangential push along the swing, outer grain first and furthest.
     * On Scia a swell parts from the hinge. The others play their own fold (Indole, below).
     */
    fun stir(dir: Int, fast: Boolean, concentrato: Boolean, now: Long, depth: Float = .75f, linger: Float = .95f) {
        asleep = false
        if (rising) return
        empty = if (fast && concentrato) depth else 0f
        decay = linger
        sea?.let { it.wake(Sea.LOOK); it.fold(dir > 0, fast, if (creaseUpright) creaseAt else w / 2f, level = !creaseUpright); return }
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
     * Four styles fold by their own force rather than Orbita's swirl. Each is a short gesture, played out
     * grain by grain from where it lies, that comes to rest exactly as built; opening and closing run
     * opposite ways, and a fast fold is quicker and bolder. Nothing runs after it.
     * - **Crinale:** the week rises. Each ridge comes up out of its own level ground, the oldest day first on
     *   opening and today first on closing, and hides whatever stands behind it on the way (see [Ridges.rise]).
     * - **Deserto:** the swing leaves a lip of sand on the crest by the summit, and it breaks and runs down
     *   the face as a tongue: the middle first, the deepest grain furthest, landing with a soft give.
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
            Style.CRINALE -> 1e9f // until the last ridge stands
            Style.DESERTO -> desertoSlip(fast)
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
            Style.CRINALE -> if (ridges?.rise(el, open, foldFast, n, hx, hy, gp, oy) != true) { folding = false; stow() }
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
        sea?.let {
            // The water: a ring runs out from where the finger lands, and another every 26 dp it is drawn along
            if (down && !rising && (!pressed || hypot(x - lastX, y - lastY) > 26f * dp)) { it.touch(x, y); it.wake(Sea.LOOK); lastX = x; lastY = y }
            pressed = down && !rising
            return
        }
        if (rising || folding) { pressed = false; return }
        if (orbita) {
            if (!down) { bowHeld = false; pressed = false; return }
            if (!bowHeld && bow < .02f) { bowX = x; bowY = y }
            bowTX = x; bowTY = y; bowHeld = true
            pressed = true; lastX = x; lastY = y
            return
        }
        val fu = furrow
        fu?.touch(x, y, down)
        if (!down) { pressed = false; return }
        // On whole sand it is the surface itself that moves, grain and all; no loose grain is thrown over it
        if (fu != null) { pressed = true; lastX = x; lastY = y; return }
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

    /**
     * One frame of a soft spring home, with a touch of give, because grain is soft. Returns true
     * while anything still moves; when it returns false the caller stops drawing.
     */
    fun step(now: Long): Boolean {
        val dt = if (last == 0L) 1f else min(2.5f, (now - last) / 16.67f).coerceAtLeast(.1f)
        // The true time since the last frame, for Scia; half a second at most, so a screen that was off isn't counted
        val real = if (last == 0L) .01667f else ((now - last) / 1000f).coerceIn(.001f, .5f)
        last = now
        if (rising || folding) { adrift = true; furrow?.step(dt * 16.67f) }
        if (rising) { settle(now); if (!rising) last = 0L; return true }
        if (folding) { fold(now); if (!folding) last = 0L; return true }
        sea?.let {
            val under = it.step(dt * .01667f, charging, real)
            if (empty > 0f) { empty *= decay.pow(dt); if (empty < .01f) empty = 0f }
            if (!under && empty == 0f) last = 0L
            return under || empty > 0f
        }
        val k = .010f * dt
        val damp = .915f.pow(dt)
        var energy = 0f
        // Smooth sand shows a grain until it is all but home, so there it is followed closer in
        val near = if (land != null) .05f else .01f
        val behind = ridges != null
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
        // Whole sand with no grain off its place has none to look at: the finger moves the surface, not these
        for (i in 0 until (if (asleep) 0 else n)) {
            if (kick[i] != 0f) {
                if (now >= kickAt[i]) {
                    val dx = hx[i] - cx; val dy = hy[i] - cy
                    val rr = hypot(dx, dy).coerceAtLeast(1f)
                    vx[i] += -dy / rr * kick[i]; vy[i] += dx / rr * kick[i]
                    kick[i] = 0f
                }
                energy = 1f
            }
            var tx = 0f; var ty = 0f
            if (behind && gp[i] >= Ridges.HIDDEN) continue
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
            val e = abs(vx[i]) + abs(vy[i]) + (abs(ox[i] - tx) + abs(oy[i] - ty)) * near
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
        val filling = furrow?.step(dt * 16.67f) == true
        adrift = energy > .01f * dp || empty > 0f
        if (land != null && !adrift && !asleep) { ox.fill(0f, 0, n); oy.fill(0f, 0, n); vx.fill(0f, 0, n); vy.fill(0f, 0, n); asleep = true }
        val moving = energy > .01f * dp || pressed || empty > 0f || breathing || filling
        if (!moving) { last = 0L; if (land != null) { ox.fill(0f, 0, n); oy.fill(0f, 0, n) } }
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

        /** Indole's timings, in ms. Deserto: how long the lip holds before it breaks, and the landing's give. */
        const val SLIP_HOLD = 70f
        const val SLIP_GIVE = .22f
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
