package com.fergusonconsultancy.solco

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Velatura's promises: the cloud is the real one or none, and thicker cloud is always dimmer, greyer and softer. */
class VelaturaTest {
    private val hour = 3_600_000L
    private val from = 1_798_070_400_000L
    private val hours = FloatArray(48) { if (it == 5) Float.NaN else it * 2f }

    @Test fun measuredWhileFresh() = assertEquals(.9f, VelaturaRules.cloud(from + 2 * hour, from + hour, 90f, from, hours)!!, .001f)

    @Test fun thenTheHoursForecast() {
        assertEquals(.20f, VelaturaRules.cloud(from + 10 * hour + 5, from + hour, 90f, from, hours)!!, .001f)
        // Tomorrow's hours are kept too
        assertEquals(.60f, VelaturaRules.cloud(from + 30 * hour, from + hour, 90f, from, hours)!!, .001f)
    }

    @Test fun unknownIsNotGuessed() {
        assertNull(VelaturaRules.cloud(from + 60 * hour, from, 90f, from, hours))
        assertNull(VelaturaRules.cloud(from + 5 * hour, 0L, 0f, from, hours))
        assertNull(VelaturaRules.cloud(from, 0L, 0f, 0L, FloatArray(0)))
        assertNull(VelaturaRules.cloud(from - hour, 0L, 0f, from, hours))
    }

    private fun light(c: Int) = .299f * ((c shr 16) and 255) + .587f * ((c shr 8) and 255) + .114f * (c and 255)
    private fun colour(c: Int): Int { val a = listOf((c shr 16) and 255, (c shr 8) and 255, c and 255); return a.max() - a.min() }

    @Test fun everyFinishDimsAndGreysAndStaysInSight() {
        for (f in Finish.values()) for (day in listOf(true, false)) {
            val own = if (day) f.discDay else f.discNight
            assertEquals(own, VelaturaRules.glaze(own, f.ground, 0f, day))
            var last = light(own)
            for (i in 1..10) {
                val l = light(VelaturaRules.glaze(own, f.ground, VelaturaRules.ease(i / 10f), day))
                assertTrue("${f.title} at $i", l <= last + .6f); last = l
            }
            val grey = VelaturaRules.glaze(own, f.ground, 1f, day)
            assertTrue("${f.title} dims", light(grey) < .8f * light(own))
            assertTrue("${f.title} still seen", light(grey) > light(f.ground) + 45f)
            if (colour(own) > 40) assertTrue("${f.title} greys", colour(grey) < colour(own) / 2)
        }
    }

    @Test fun planetsFadeWithTheCloud() {
        assertEquals(1f, VelaturaRules.spark(0f), 0f)
        assertTrue(VelaturaRules.spark(.5f) in .4f..(.7f))
        assertTrue(VelaturaRules.spark(1f) in .01f..(.1f))
    }

    @Test fun theDiscOfGrain() {
        assertEquals(listOf(Style.MAREA), Style.values().filter { it.sandDisc })
        for (i in 1..10) {
            val e = VelaturaRules.ease(i / 10f)
            // Nothing of the style's grain is left to show through the middle once the smooth disc starts to go
            if (i >= 4) assertEquals(1f, VelaturaRules.clears(1f, e), 0f)
            assertTrue(VelaturaRules.sand(1f, e) + VelaturaRules.film(e) > .7f)
            assertEquals(0f, VelaturaRules.sand(0f, e), 0f)
        }
        assertEquals(1f, VelaturaRules.film(0f), 0f)
        assertEquals(0f, VelaturaRules.film(1f), 0f)
        // The rim scatters: fewer grains the further out
        assertTrue(VelaturaRules.sand(.3f, 1f) < VelaturaRules.sand(.6f, 1f))
    }

    @Test fun softerUnderThickerCloud() {
        assertEquals(0f, VelaturaRules.soft(VelaturaRules.ease(0f)), 0f)
        assertTrue(VelaturaRules.soft(VelaturaRules.ease(1f)) > VelaturaRules.soft(VelaturaRules.ease(.5f)))
        assertEquals(0f, VelaturaRules.halo(0f, true), 0f)
    }
}
