package com.fergusonconsultancy.solco

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max

/** Crinale and Scia (25 Dec 2026): the week's ridges, and the water that lays the light's wake. */
class CrinaleSciaTest {
    private val dp = 2.625f
    private fun day(vararg at: Pair<Int, Float>) = FloatArray(24) { h -> at.firstOrNull { it.first == h }?.second ?: 0f }

    @Test fun oneStyleForEachDay() {
        assertEquals(7, Style.values().size)
        assertEquals(Style.values().map { it.title }.sorted(), Style.values().map { it.title })
        // What was chosen before still opens: the ridge keeps Tronco's record, the wake keeps Stagione's light
        assertEquals("CRINALE", Prefs.carry("TRONCO")); assertEquals("SCIA", Prefs.carry("STAGIONE")); assertEquals("SCIA", Prefs.carry("NEBULOSA"))
        for (old in listOf("TRONCO", "STAGIONE", "NEBULOSA", "DUNA", "POLVERE", "SOLCO", "PIOGGIA", "DELTA")) Style.valueOf(Prefs.carry(old))
    }

    @Test fun ridgesRiseWhereThePhoneWasOpen() {
        val week = arrayOf<FloatArray?>(day(6 to 60f), null, null, null, null, null, null)
        val r = Ridges(2256, 2504, dp, week, 12f, true)
        // The oldest day stands furthest back, so its morning is the skyline there
        assertTrue(r.skyline(2256 * 6.5f / 24) < r.skyline(2256 * 18f / 24) - 100)
    }

    @Test fun theWeekRisesAndStands() {
        val week = Array<FloatArray?>(7) { day(8 to 40f, 20 to 55f) }
        val r = Ridges(1080, 2520, dp, week, 22f, true)
        val cap = 60_000; val x = FloatArray(cap); val y = FloatArray(cap); val c = ByteArray(cap); val h = FloatArray(cap); val d = FloatArray(cap); val oy = FloatArray(cap)
        val n = r.lay(cap, true, x, y, c, h, d)
        assertTrue(n in 20_000..cap)
        for (open in listOf(true, false)) for (fast in listOf(true, false)) {
            assertTrue(r.rise(0f, open, fast, n, x, y, d, oy))
            // From level ground nothing stands above where it will, but for the last of its roughness
            for (i in 0 until n) assertTrue(oy[i] >= -12f)
            assertFalse(r.rise(3000f, open, fast, n, x, y, d, oy))
        }
    }

    @Test fun theWaterNeverJoltsAndComesToRest() {
        val s = Sea(1080, 2520, dp, true)
        val cap = 20_000; val x = FloatArray(cap); val y = FloatArray(cap); val ox = FloatArray(cap); val oy = FloatArray(cap); val l = FloatArray(cap)
        val n = s.lay(0, cap, x, y, ByteArray(cap), FloatArray(cap), Rng(3), 700f)
        s.blow(6f, 250f, true); s.light(700f, 700f, 1f)
        val px = FloatArray(cap); val py = FloatArray(cap)
        s.paint(x, y, px, py, l)
        assertFalse("still until it is looked at", s.step(.016f, false))
        s.wake(3f)
        var most = 0f; var frames = 0
        while (s.step(.008f, false) && frames < 5000) {
            if (frames == 40) s.fold(true, true, 0f, false)
            if (frames == 160) s.touch(500f, 2100f)
            s.paint(x, y, ox, oy, l)
            for (i in 0 until n) { most = max(most, hypot(ox[i] - px[i], oy[i] - py[i])); px[i] = ox[i]; py[i] = oy[i] }
            frames++
        }
        // At 120 frames a second no grain ever leaps: the water flows
        assertTrue("a grain moved $most px in one frame", most < 9f * dp)
        // Three seconds, then a slow stop within twelve more
        assertTrue("ran for $frames frames", frames in 400..1900)
    }

    @Test fun slowFramesNeverKeepItRunning() {
        val s = Sea(1080, 2520, dp, true)
        s.wake(Sea.LOOK)
        var t = 0f
        while (s.step(.04f, false, .25f) && t < 200f) t += .25f
        assertTrue("ran for $t s", t in 20f..40f)
    }

    @Test fun theWakeLiesUnderTheLightAndWidensWithTheWind() {
        fun spread(ms: Float, cloud: Float = 0f): Pair<Float, Float> {
            val s = Sea(2256, 2504, dp, false)
            val cap = 60_000; val x = FloatArray(cap); val y = FloatArray(cap); val l = FloatArray(cap)
            s.lay(0, cap, x, y, ByteArray(cap), FloatArray(cap), Rng(3), 1489f)
            s.blow(ms, 250f, true); s.light(1489f, 600f, 1f); s.veil = cloud
            s.paint(x, y, FloatArray(cap), FloatArray(cap), l)
            var w = 0f; var off = 0f; var bright = 0f
            for (i in 0 until cap) if (l[i] > .6f) { w += 1; off += abs(x[i] - 1489f) }
            for (i in 0 until cap) bright = max(bright, l[i])
            return off / max(1f, w) to bright
        }
        val calm = spread(1f); val windy = spread(12f)
        assertTrue("calm ${calm.first}, windy ${windy.first}", windy.first > calm.first * 1.3f)
        assertTrue(spread(4f, 1f).second < spread(4f).second * .8f)
    }
}
