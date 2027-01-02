package com.fergusonconsultancy.solco

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import kotlin.math.abs
import kotlin.math.hypot

/** One sky over smooth sand (1 Jan 2027): Deserto, Orma and Sentiero. */
class LandTest {
    private val smooth = listOf(Style.DESERTO, Style.ORMA, Style.SENTIERO)
    /** The cover and the main screen both ways round, and an ordinary phone. */
    private val shapes = listOf(1080 to 2520, 2520 to 1080, 2256 to 2504, 2504 to 2256, 1080 to 2316)
    private val walk = FloatArray(1440).also { for (m in 480 until 530) it[m] = 100f }
    private fun scene(st: Style, w: Int, h: Int, sky: SkyState, trail: FloatArray = FloatArray(0), walk: FloatArray = this.walk) =
        Scene(w, h, 2.625f, st, rotation = 1, sky = sky, trail = trail, walk = walk, walkNow = 720, walkDay = 3L)

    /** What Mechack asked for: nothing in the sky ever lands in the sand, at any hour of the year, on any screen. */
    @Test fun nothingInTheSkyLandsInTheSand() {
        var seen = 0
        for (st in smooth) for ((w, h) in shapes) {
            var t = Instant.parse("2027-01-01T00:00:00Z")
            repeat(60) {
                val sky = Sky.now(true, t); val s = scene(st, w, h, sky); val ld = s.land!!
                fun clear(x: Float, y: Float, r: Float, what: String) {
                    assertTrue("$what off the glass, $st ${w}x$h $t: $x $y", x - r >= 0f && x + r <= w && y - r >= 0f)
                    for (i in (x - r).toInt().coerceAtLeast(0)..(x + r).toInt().coerceAtMost(w - 1)) assertTrue("$what in the sand, $st ${w}x$h $t", y + r <= ld.skyline[i])
                }
                if (sky.shown) s.disc(sky).let { clear(it[0], it[1], it[2], if (sky.day) "sun" else "moon") }
                for (p in sky.sparks) { s.spark(p, sky).let { clear(it[0], it[1], 2f, p.name) }; seen++ }
                sky.dayMoon?.let { m -> ld.body(m.az, m.alt, ld.rad).let { clear(it[0], it[1], ld.rad, "day moon") } }
                t = t.plusSeconds((6 * 24 + 5) * 3600L + 1111)
            }
        }
        assertTrue("planets were up to be tested", seen > 100)
    }

    @Test fun eastIsLeftAndHigherIsHigher() {
        for (st in smooth) {
            val ld = scene(st, 2256, 2504, Sky.now(true, Instant.parse("2027-01-16T19:00:00Z"))).land!!
            var last = -1f
            for (az in listOf(50f, 90f, 135f, 180f, 225f, 270f, 310f)) { assertTrue(ld.across(az) > last); last = ld.across(az) }
            assertEquals(2256 / 2f, ld.across(180f), 1f)
            assertTrue(ld.body(180f, .8f, 20f)[1] < ld.body(180f, .2f, 20f)[1])
        }
        // 1 Jan 2027, 10:15 in Leeds: the sun in the south-east, and the last quarter moon to its right in the south-west
        val sky = Sky.now(true, Instant.parse("2027-01-01T10:15:00Z"))
        assertTrue(sky.day && sky.dayMoon != null && sky.dayMoon!!.az > sky.az)
        // That afternoon the moon has set
        assertNull(Sky.now(true, Instant.parse("2027-01-01T14:30:00Z")).dayMoon)
    }

    /** Sand at rest is smooth: after a fold, either way, or a finger, every grain is back where it shows nothing. */
    @Test fun movedSandComesToRest() {
        val sky = Sky.now(true, Instant.parse("2027-01-01T14:30:00Z"))
        for (st in smooth) for (act in listOf(1, -1)) {
            val s = scene(st, 1080, 2520, sky)
            var now = 1000L
            s.stir(act, act > 0, true, now)
            var far = 0f; var ms = 0
            do {
                now += 16; ms += 16
                val on = s.step(now)
                for (i in 0 until s.n) far = maxOf(far, hypot(s.ox[i], s.oy[i]))
            } while (on && ms < 9000)
            assertTrue("$st $act moved", far > 2.625f)
            assertTrue("$st $act came to rest", ms < 9000)
            for (i in 0 until s.n) assertTrue("$st $act home", hypot(s.ox[i], s.oy[i]) < .25f * 2.625f)
        }
    }

    @Test fun aTouchPressesWhereItFellAndTheSkyKeepsNoMark() {
        val sky = Sky.now(true, Instant.parse("2027-01-16T19:00:00Z"))
        for ((w, h) in shapes) {
            val bare = scene(Style.SENTIERO, w, h, sky)
            val x = w * .4f; val y = h * .8f
            val f = bare.glassFrac(x, y); val up = bare.glassFrac(x, h * .1f)
            val s = scene(Style.SENTIERO, w, h, sky, floatArrayOf(f[0], f[1], 0f, 5f, up[0], up[1], 0f, 5f))
            assertTrue("${w}x$h pressed", s.land!!.worn(x, y) < 0f)
            assertTrue("${w}x$h only there", s.land!!.worn(w * .9f, h * .97f) > Land.RINGS)
        }
    }

    @Test fun theWalkStaysOnTheGround() {
        val sky = Sky.now(true, Instant.parse("2027-01-16T19:00:00Z"))
        for ((w, h) in shapes) {
            val s = scene(Style.ORMA, w, h, sky); val ld = s.land!!
            assertTrue("$w x $h has prints", s.prints > 8)
            for (p in ld.prints) { val g = ld.project(p.x, p.z); assertTrue("$w x $h $g", g[0] > 0f && g[0] < w && g[1] > ld.horizon) }
        }
        assertEquals(0, scene(Style.ORMA, 1080, 2520, sky, walk = FloatArray(0)).prints)
    }

    /** Carbonio and Grafite still meet the black round the screen, and every finish paints every style. */
    @Test fun theTopEdgeKeepsTheGround() {
        for (st in smooth) for (f in Finish.values()) for (at in listOf("2027-06-21T12:00:00Z", "2027-01-16T19:00:00Z")) {
            val w = 270; val h = 630
            val px = Scene(w, h, .66f, st, sky = Sky.now(true, Instant.parse(at)), walk = walk, walkNow = 720).land!!.paint(Land.tones(f), .3f)
            for (sh in listOf(16, 8, 0)) for (x in 0 until w step 30) assertTrue("$st $f", abs(((px[x] shr sh) and 255) - ((f.ground shr sh) and 255)) <= 3)
            assertTrue("$st $f is opaque", px.all { it ushr 24 == 255 })
        }
    }

    @Test fun paintedAgainOnlyWhenTheSkyHasMoved() {
        val t = Instant.parse("2027-01-01T12:00:00Z")
        for (st in smooth) {
            val ld = scene(st, 2256, 2504, Sky.now(true, t)).land!!
            assertTrue(!ld.stale(Sky.now(true, t.plusSeconds(60)), .3f, .3f))
            assertTrue(ld.stale(Sky.now(true, t.plusSeconds(1800)), .3f, .3f))
            assertTrue(ld.stale(Sky.now(true, t), .9f, .3f))
        }
    }

    /** Mechack, 2 Jan 2027: "There is still a grain and a noticeable texture." Measured on the night that showed it missing: no sun, no moon. */
    @Test fun sandHasGrainOnAMoonlessNight() {
        val sky = Sky.now(true, java.time.Instant.parse("2027-01-02T02:24:00Z"))
        for (st in listOf(Style.DESERTO, Style.ORMA, Style.SENTIERO)) {
            val s = scene(st, 1080, 1200, sky); val ld = s.land!!
            val px = ld.paint(Land.tones(Finish.TABACCO), .2f)
            fun lum(x: Int, y: Int): Float { val c = px[y * 1080 + x]; return (((c shr 16) and 255) * 3 + ((c shr 8) and 255) * 6 + (c and 255)) / 10f }
            // Everywhere on the ground, grain against grain within a few pixels
            for (gy in 0 until 5) for (gx in 0 until 6) {
                val x0 = 60 + gx * 160; val y0 = (ld.horizon + 50 + (1200 - ld.horizon - 120) * gy / 4f).toInt()
                var m = 0f; var v = 0f
                for (y in y0 until y0 + 12) for (x in x0 until x0 + 12) m += lum(x, y)
                m /= 144f
                for (y in y0 until y0 + 12) for (x in x0 until x0 + 12) { val d = lum(x, y) - m; v += d * d }
                val rough = kotlin.math.sqrt(v / 144f) / m
                assertTrue("$st is flat at $x0, $y0: $rough", rough > .12f)
            }
        }
    }

    /** A finger in the sand: it moves the sand itself, never the sky, is felt, and is gone once the sand has run back. */
    @Test fun aFurrowMovesTheSandAndFillsAgain() {
        val sky = Sky.now(true, java.time.Instant.parse("2027-01-02T02:24:00Z"))
        for (st in listOf(Style.DESERTO, Style.ORMA, Style.SENTIERO)) {
            val s = scene(st, 1080, 1200, sky); val fu = s.furrow!!; val ld = s.land!!
            ld.paint(Land.tones(Finish.TABACCO), .2f)
            s.touch(500f, 60f, true)
            assertTrue("$st: the sky takes no mark", !fu.live)
            s.touch(0f, 0f, false); fu.feel()
            s.touch(200f, 1100f, true)
            var felt = 0
            for (i in 1..40) { s.touch(200f + i * 15f, 1100f - i * 22f, true); if (fu.feel() > .4f) felt++; s.step(1000L + i * 16) }
            assertTrue("$st: the sand does", fu.live)
            assertTrue("$st: no loose grain is thrown over it", !s.adrift)
            assertTrue("$st: its ripples are felt, $felt", felt >= 2)
            val o = IntArray(fu.cols * fu.rows); fu.field(o)
            var moved = 0; var dark = 0; var bright = 0
            for (j in 0 until fu.rows) for (i in 0 until fu.cols) {
                val c = o[j * fu.cols + i]
                if (c == Furrow.STILL) continue
                assertTrue("$st: a mark above the sand", (j + 1) * fu.cell >= ld.skyline[(i * fu.cell).toInt().coerceIn(0, 1079)])
                val dx = ((c shr 8) and 255) - 128; val dy = (c and 255) - 128; val g = (c shr 16) and 255
                if (dx * dx + dy * dy > 400) moved++
                if (g < 70) dark++
                if (g > 120) bright++
                // No grain is fetched from the sky
                val x = (i + .5f) * fu.cell - dx / 127f * fu.reach; val y = (j + .5f) * fu.cell - dy / 127f * fu.reach
                if (dy > 2) assertTrue("$st: sky in the sand", y > ld.skyline[x.toInt().coerceIn(0, 1079)] - ld.dp)
            }
            assertTrue("$st: sand carried, $moved", moved > 150)
            assertTrue("$st: it has depth, $dark dark and $bright bright", dark > 150 && bright > 150)
            s.touch(0f, 0f, false)
            var now = 2000L; var t = 0; while (s.step(now) && t < 600) { now += 16; t++ }
            assertTrue("$st: filled again in ${t * 16} ms", t in 100..420 && !fu.live)
        }
    }
}
