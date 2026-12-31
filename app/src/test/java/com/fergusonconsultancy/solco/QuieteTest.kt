package com.fergusonconsultancy.solco

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Quiete (31 Dec 2026): when the wallpaper goes still, and how the water gets there. */
class QuieteTest {
    @Test fun eitherOneStillsIt() {
        assertTrue(QuieteRules.still(on = true, saver = true, lamp = false, plugged = false))
        assertTrue(QuieteRules.still(on = true, saver = false, lamp = true, plugged = false))
        assertFalse(QuieteRules.still(on = true, saver = false, lamp = false, plugged = false))
        // Turned off in Settings, neither does
        assertFalse(QuieteRules.still(on = false, saver = true, lamp = true, plugged = false))
        // On the charger the lamp is out; Battery Saver, if the phone keeps it on, still counts
        assertFalse(QuieteRules.still(on = true, saver = false, lamp = true, plugged = true))
        assertTrue(QuieteRules.still(on = true, saver = true, lamp = false, plugged = true))
    }

    /** Runs the sea at 60 frames a second; returns the seconds until it is still, or [most]. */
    private fun settle(s: Sea, most: Float): Float {
        var t = 0f
        while (t < most) { t += DT; if (!s.step(DT, false)) return t }
        return most
    }

    @Test fun theWaterSlowsRatherThanStops() {
        val s = Sea(1080, 2520, 2.625f, true)
        s.wake(60f); repeat(180) { s.step(DT, false) }
        assertTrue(s.pace > .95f)
        s.hush(); s.step(DT, false)
        assertTrue("cut off", s.pace > .9f)
        val t = settle(s, 30f)
        assertTrue("$t s", t in 3f..12f)
        assertEquals(0f, s.pace, 0f)
        assertFalse(s.step(DT, false))
    }

    @Test fun noSwellIsLeftStanding() {
        val s = Sea(1080, 2520, 2.625f, true)
        s.wake(60f); repeat(120) { s.step(DT, false) }
        s.touch(500f, 2000f); s.fold(true, false, 0f, false)
        repeat(20) { s.step(DT, false) }
        s.hush()
        val t = settle(s, 40f)
        assertTrue("a swell stands in the still water", s.quiet)
        assertTrue("$t s", t < 25f)
    }

    private companion object { const val DT = 1f / 60f }
}
