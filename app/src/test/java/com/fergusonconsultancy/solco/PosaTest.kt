package com.fergusonconsultancy.solco

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.random.Random

/** Posa's promises: a ring keeps its width, a ray keeps its length, and no dark strip is left round a widget. */
class PosaTest {
    private val w = 411f; private val h = 960f
    private val boxes = listOf(PosaRules.Box(25f, 77f, 362f, 182f), PosaRules.Box(25f, 629f, 255f, 202f))
    private val n = 120_000
    private val rnd = Random(4)
    private val hx = FloatArray(n) { rnd.nextFloat() * w }
    private val hy = FloatArray(n) { rnd.nextFloat() * h }

    private fun knot(x: FloatArray, y: FloatArray, b: List<PosaRules.Box> = boxes): Pair<FloatArray, FloatArray> {
        val tx = FloatArray(x.size); val ty = FloatArray(x.size)
        PosaRules.knot(x, y, x.size, 0f, h / 2, 1f, b, tx, ty); return tx to ty
    }

    private fun part(x: FloatArray, y: FloatArray, len: FloatArray): Pair<FloatArray, FloatArray> {
        val tx = FloatArray(x.size); val ty = FloatArray(x.size)
        PosaRules.part(x, y, x.size, 0f, h / 2, 1f, len, boxes, tx, ty); return tx to ty
    }

    @Test fun ringsKeepTheirWidthPastTheWidget() {
        // Two points on one ray, 20 px apart, both beyond the first widget's far edge
        for (deg in -80..-60 step 2) {
            val a = Math.toRadians(deg.toDouble()); val c = Math.cos(a).toFloat(); val s = Math.sin(a).toFloat()
            val far = (h / 2 - 77f) / -s + 4f
            val (tx, ty) = knot(floatArrayOf(c * far, c * (far + 20f)), floatArrayOf(h / 2 + s * far, h / 2 + s * (far + 20f)), boxes.take(1))
            assertEquals(hypot(tx[0], ty[0]), hypot(tx[1], ty[1]), .01f)
        }
    }

    @Test fun ringsNearerTheHingeStayPut() {
        val (tx, ty) = knot(floatArrayOf(60f, 100f), floatArrayOf(480f, 400f))
        assertTrue(tx.all { it == 0f } && ty.all { it == 0f })
    }

    @Test fun raysKeepTheirLength() {
        val len = FloatArray(n) { 520f }
        val (tx, ty) = part(hx, hy, len)
        var moved = 0
        for (i in 0 until n) {
            val was = hypot(hx[i], hy[i] - h / 2); val now = hypot(hx[i] + tx[i], hy[i] + ty[i] - h / 2)
            assertEquals(was, now, .05f)
            if (hypot(tx[i], ty[i]) > 4f) moved++
        }
        assertTrue("nothing parted", moved > n / 20)
    }

    @Test fun raysAreHomeAtTheirTips() {
        val len = FloatArray(n) { hypot(hx[it], hy[it] - h / 2) / .99f }
        val (tx, ty) = part(hx, hy, len)
        assertTrue((0 until n).all { hypot(tx[it], ty[it]) < .06f })
    }

    @Test fun noDarkStripRoundAWidget() {
        val len = FloatArray(n) { 2000f }
        for ((name, t) in listOf("Tronco" to knot(hx, hy), "Stagione" to part(hx, hy, len))) for (b in boxes) {
            fun near(x: Float, y: Float): Boolean {
                val d = hypot(maxOf(b.x - x, 0f, x - b.x - b.w), maxOf(b.y - y, 0f, y - b.y - b.h)); return d > 0f && d < 16f
            }
            val was = (0 until n).count { near(hx[it], hy[it]) }
            val now = (0 until n).count { near(hx[it] + t.first[it], hy[it] + t.second[it]) }
            assertTrue("$name: $now of $was grains left round $b", now > was * .86f)
        }
    }

    @Test fun nothingToSettleRound() {
        val (tx, ty) = knot(hx, hy, emptyList())
        assertTrue(tx.all { it == 0f } && ty.all { it == 0f })
        assertTrue(abs(tx.sum() + ty.sum()) == 0f)
    }
}
