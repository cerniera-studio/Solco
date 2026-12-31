package com.fergusonconsultancy.solco

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Scia (25 Dec 2026): the sun or moon over open water, and the wake of light it lays towards you.
 *
 * Every grain below the horizon is a point of the sea, not a drawn wave. Six trains of waves cross it, each
 * travelling at the speed deep water gives its length (long waves run faster), and the grain rides their
 * height and their to and fro. It is lit when the water under it is tilted just so that it mirrors the light
 * into your eye. The wake is nothing but those glints: narrow on a calm night, broad and broken in a wind,
 * because the real wind outside sets how steep the water is (Cox and Munk's measure of the sea's slope).
 *
 * The wallpaper works each grain out on the graphics chip ([SEA_V]), so the water runs at the screen's own
 * rate and a frame costs the phone only a few numbers. The Settings preview has no such chip to hand and
 * calls [paint]. The two hold the same arithmetic, line for line: change one and change the other.
 *
 * Pure arithmetic, free of Android. Metres in the world: x across, z away from the eye, height up.
 */
class Sea(private val w: Int, private val h: Int, private val dp: Float, cover: Boolean) {
    val horizon: Float = h * (if (cover && h > w) .50f else .47f)
    /** How many pixels a metre fills a metre away: chosen so the nearest water is about five metres off in every shape. */
    val f: Float = when { h > w * 1.3f -> h * .62f; w > h * 1.3f -> h * .85f; else -> min(w, h) * .9f }
    val cx = w * .5f

    /** The sea grains: which of the scene's grains they are, [from] until [to]; the first [line] are the horizon's. */
    var from = 0; private set
    var to = 0; private set
    var line = 0; private set

    /** The light: its place on the glass and its strength (0 with neither sun nor moon up), and the cloud over it, 0 to 1. */
    var lightX = w * .66f; private set
    var lightY = h * .25f; private set
    var strength = 1f; private set
    var veil = 0f

    /** The wind, m/s, eased towards the reading, and which way across the view it blows (-1 to 1, east to the right). */
    var wind = 3f; private set
    private var windTo = 3f

    /** Each wave: how it is headed, how far it has run (radians) and how steep it is. */
    val dirX = FloatArray(WAVES)
    val dirZ = FloatArray(WAVES)
    val run = FloatArray(WAVES)
    val slope = FloatArray(WAVES)

    /** 0 still to 1 under way. The sea gathers way and loses it slowly, so the water never starts or stops with a jolt. */
    var pace = 0f; private set
    private var awake = 0f

    /**
     * A swell passing over the waves. A finger's runs out in rings from where it touched; the fold's runs out
     * from the hinge as two straight fronts, or back in to it. [ax], [az]: whether across and away count.
     */
    private class Swell(val x: Float, val z: Float, val ax: Float, val az: Float, val steep: Float, val len: Float, val speed: Float, val inward: Boolean, val reach: Float, wait: Float) { var age = -wait }
    private val swells = ArrayList<Swell>()
    /** The swells for this frame: x, z, how far the front has run, length; and ax, az, steepness, unused. */
    val swellA = FloatArray(MOST * 4)
    val swellB = FloatArray(MOST * 4)
    var swellN = 0; private set
    /** Whether no swell is passing: only the waves themselves. */
    val quiet get() = swells.isEmpty()

    init {
        for (q in 0 until WAVES) run[q] = wrap(OMEGA[q] * 40f)
        head(.5f); ready()
    }

    private fun depth(y: Float) = EYE * f / (y - horizon).coerceAtLeast(.35f * dp)

    /** The waves run with the wind and towards you, each at its own slant, so no two crests ever line up. */
    private fun head(across: Float) {
        for (q in 0 until WAVES) { val a = across * .75f + SLANT[q]; dirX[q] = tableSin(a); dirZ[q] = -tableSin(a + HALF) }
    }

    /** Lays the sea grains from [k0] into [hx], [hy]; returns the next free place. */
    fun lay(k0: Int, room: Int, hx: FloatArray, hy: FloatArray, col: ByteArray, hash: FloatArray, rng: Rng, mx: Float): Int {
        var k = k0
        val deep = h - horizon
        from = k0
        // The horizon: one fine line of far water
        line = (w / dp * .9f).toInt().coerceAtMost((room - k0) / 8)
        repeat(line) { hx[k] = rng.next() * w; hy[k] = horizon + rng.next() * rng.next() * 2.4f * dp; col[k] = 2; hash[k] = rng.next(); k++ }
        while (k < room) {
            // Thicker where the wake falls, so it has water enough to be bright; the open sea stays quiet.
            // A little past the glass all round, so a swell never bares its edge
            val x: Float; val y: Float
            if (rng.next() < .56f) {
                y = horizon + deep * rng.next().let { it * sqrt(it) } * 1.08f
                val g = (rng.next() + rng.next() + rng.next() - 1.5f) / 1.5f
                x = mx + g * min(w.toFloat(), h * .9f) * (.13f + .34f * (y - horizon) / deep)
            } else { x = (rng.next() * 1.06f - .03f) * w; y = horizon + deep * rng.next() * 1.08f }
            if (x < -.03f * w || x > 1.03f * w) continue
            hx[k] = x; hy[k] = y; col[k] = 2; hash[k] = rng.next(); k++
        }
        to = k
        return k
    }

    /**
     * The real wind: [ms] and the direction it blows from, degrees. As the sea is laid it is taken [atOnce];
     * later its strength eases in and its heading waits for the next laying, since waves can't turn on the spot.
     */
    fun blow(ms: Float, dir: Float, atOnce: Boolean) {
        windTo = ms.coerceIn(0f, 18f)
        if (atOnce) { wind = windTo; head(-sin(Math.toRadians(dir.toDouble())).toFloat()); ready() }
    }

    /** Where the light stands, and how strong it is. */
    fun light(x: Float, y: Float, strong: Float) { lightX = x; lightY = y; strength = strong }

    /** Someone is looking: the water runs for [seconds] more, then slows to stillness. */
    fun wake(seconds: Float) { awake = max(awake, seconds) }

    /** Quiete: the water is left to settle now, once any swell already passing has run out, so none is left standing. */
    fun hush() { awake = min(awake, swells.maxOfOrNull { (it.reach + 1.6f * it.len) / it.speed - it.age }?.coerceAtLeast(0f) ?: 0f) }

    /** A finger on the water at ([x], [y]); returns whether it touched water. */
    fun touch(x: Float, y: Float): Boolean {
        if (y < horizon + 6f * dp) return false
        val z = depth(y)
        add(Swell((x - cx) * z / f, z, 1f, 1f, .34f, (.085f * z).coerceIn(.4f, 3f), (.19f * z).coerceIn(1f, 9f), false, z * 1.25f, 0f))
        return true
    }

    /** The fold: a swell parts from the hinge as the phone opens, and draws back in to it as it closes. [level]: the hinge lies across the view. */
    fun fold(open: Boolean, fast: Boolean, hingeX: Float, level: Boolean) {
        val z = depth(horizon + (h - horizon) * .5f)
        val sp = if (fast) 5.2f else 3.8f
        val st = if (fast) .26f else .19f
        for (i in 0..1) add(Swell((hingeX - cx) * z / f, z, if (level) 0f else 1f, if (level) 1f else 0f, st * (1f - .35f * i), 2.4f - .7f * i, sp * (1f - .15f * i), !open, 13f, .3f * i))
    }

    private fun add(s: Swell) { if (swells.size >= MOST) swells.removeAt(0); swells += s }

    /**
     * Moves the sea on by [dt] seconds. Returns whether it is still running. [always]: on charge it never stops.
     * [real]: how long the frame truly took. A slow frame moves the water no further than a quick one, so it never
     * leaps, but the time it may run is counted on the real clock, so a busy phone is never kept drawing for longer.
     */
    fun step(dt: Float, always: Boolean, real: Float = dt): Boolean {
        if (always) awake = max(awake, 1f)
        awake = max(0f, awake - real)
        val aim = if (awake > 0f) 1f else 0f
        pace += (aim - pace) * (1f - exp(-real / (if (aim > pace) .35f else 1.7f)))
        if (aim == 0f && pace < .012f) pace = 0f
        val d = dt * pace
        for (q in 0 until WAVES) run[q] = wrap(run[q] + OMEGA[q] * d)
        wind += (windTo - wind) * (1f - exp(-d / 2.5f))
        for (s in swells) s.age += d
        swells.removeAll { it.age * it.speed > it.reach + 1.6f * it.len }
        ready()
        return pace > 0f
    }

    /** Works out the numbers every grain shares this frame. */
    private fun ready() {
        // How steep the water is, from the wind
        val mss = .0035f + .0046f * wind
        for (q in 0 until WAVES) slope[q] = sqrt(2f * mss * SHARE[q])
        swellN = 0
        for (s in swells) {
            if (s.age <= 0f) continue
            val far = (s.age * s.speed / s.reach).coerceIn(0f, 1f)
            // Gathers at once from nothing, and spends itself as it goes
            val life = VelaturaRules.ease(far * 9f) * (1f - far) * (if (s.inward) .55f + .9f * far else 1f)
            val i = swellN * 4
            swellA[i] = s.x; swellA[i + 1] = s.z; swellA[i + 2] = if (s.inward) s.reach - s.age * s.speed else s.age * s.speed; swellA[i + 3] = s.len
            swellB[i] = s.ax; swellB[i + 1] = s.az; swellB[i + 2] = s.steep * life; swellB[i + 3] = 0f
            swellN++
        }
    }

    /** The finer ripples no grain can show, which soften each glint; cloud spreads the light, so it softens it more. */
    fun tight() = 1f / (2f * (.0011f + .00062f * wind) * (1f + 5f * VelaturaRules.ease(veil)))
    /** How bright a glint is under the cloud, and the water between the glints. */
    fun glint() = strength * (1f - .66f * VelaturaRules.ease(veil))
    fun face() = (1f - .3f * VelaturaRules.ease(veil)) * (if (strength > 0f) 1f else 1.5f)

    // ---- The same sea by the processor, for the Settings preview ----
    private var phase = Array(0) { FloatArray(0) }
    private var wx = FloatArray(0)
    private var wz = FloatArray(0)

    /** The sea as it stands: each sea grain's offset into [ox], [oy] and its light into [lum], by its place in the scene. */
    fun paint(hx: FloatArray, hy: FloatArray, ox: FloatArray, oy: FloatArray, lum: FloatArray) {
        val n = to - from
        if (wx.size != n) {
            wz = FloatArray(n) { depth(hy[from + it]) }
            wx = FloatArray(n) { (hx[from + it] - cx) * wz[it] / f }
            phase = Array(WAVES) { q -> FloatArray(n) { wrap(K[q] * (wx[it] * dirX[q] + wz[it] * dirZ[q])) } }
        }
        val ax = (lightX - cx) / f; val ay = ((horizon - lightY) / f).coerceAtLeast(.004f)
        val al = 1f / sqrt(ax * ax + ay * ay + 1f)
        val tight = tight(); val glint = glint(); val face = face()
        val side = if (lightX > cx) .8f else -.8f
        for (i in 0 until n) {
            val x = wx[i]; val z = wz[i]
            var sx = 0f; var sz = 0f; var up = 0f; var ux = 0f; var uz = 0f
            for (q in 0 until WAVES) {
                val a = phase[q][i] - run[q]
                val sn = tableSin(a); val cs = tableSin(a + HALF)
                val s = slope[q]; val high = s / K[q]
                sx += s * dirX[q] * cs; sz += s * dirZ[q] * cs
                up += high * sn
                ux += high * dirX[q] * cs; uz += high * dirZ[q] * cs
            }
            for (j in 0 until swellN) {
                val dx = (x - swellA[4 * j]) * swellB[4 * j]; val dz = (z - swellA[4 * j + 1]) * swellB[4 * j + 1]
                val r = sqrt(dx * dx + dz * dz).coerceAtLeast(.02f)
                val len = swellA[4 * j + 3]
                val off = (r - swellA[4 * j + 2]) / len
                if (abs(off) >= 1.6f) continue
                val b = 1f - off * off / 2.56f
                val s = swellB[4 * j + 2] * b * b
                val a = off * TWO_PI
                val cs = tableSin(a + HALF)
                sx += s * dx / r * cs; sz += s * dz / r * cs
                up += s * len / TWO_PI * tableSin(a)
            }
            val k = from + i
            val sc = f / z
            ox[k] = -sc * ux
            // Heaving, and drifting a little nearer and further, both seen in perspective
            oy[k] = (-sc * up + sc * EYE / z * uz).coerceIn(-46f * dp, 46f * dp)
            // The tilt that would mirror the light to the eye, and how near the water comes to it
            val vl = 1f / sqrt(x * x + EYE * EYE + z * z)
            val hhx = ax * al - x * vl; val hhy = ay * al + EYE * vl; val hhz = al - z * vl
            val ex = sx + hhx / hhy; val ez = sz + hhz / hhy
            val m = (ex * ex + ez * ez) * tight
            val shine = if (m > 9f) 0f else expTable[(m * 100f).toInt()] * glint
            // Between glints, water takes the sky's own dim light, more on the faces tilted towards it
            val t = (.42f + 2.1f * sz + side * sx).coerceIn(0f, 1f)
            val calm = if (i < line) .42f else .08f + .60f * t * t * sqrt(t)
            lum[k] = calm * face + shine
        }
    }

    companion object {
        const val WAVES = 6
        /** The most swells at once. */
        const val MOST = 8
        /** How high the eye stands over the water, metres. */
        const val EYE = 3.4f
        /** How long the water runs after you look at it, fold or touch it, before it slows (seconds). */
        const val LOOK = 24f
        private const val TWO_PI = (2 * PI).toFloat()
        private const val HALF = (PI / 2).toFloat()
        private val LENGTH = floatArrayOf(8.4f, 5.1f, 3.05f, 1.83f, 1.08f, .63f)
        val K = FloatArray(WAVES) { TWO_PI / LENGTH[it] }
        /** Deep water: a wave's speed is set by its length alone. */
        private val OMEGA = FloatArray(WAVES) { sqrt(9.81f * K[it]) }
        private val SHARE = floatArrayOf(.07f, .12f, .19f, .22f, .22f, .18f)
        private val SLANT = floatArrayOf(.10f, -.38f, .52f, -.85f, .98f, -.20f)

        private const val SIZE = 4096
        private val sine = FloatArray(SIZE) { sin(it * 2.0 * PI / SIZE).toFloat() }
        private const val TO = SIZE / TWO_PI
        private fun tableSin(a: Float) = sine[(a * TO + 1_048_576f).toInt() and (SIZE - 1)]
        private fun wrap(a: Float): Float { val r = a % TWO_PI; return if (r < 0f) r + TWO_PI else r }
        private val expTable = FloatArray(902) { exp(-it / 100f) }

        /** How much of a grain's colour is the light's own, by how bright it is; the rest is the water's. */
        fun gilt(lum: Float) = VelaturaRules.ease((lum - .18f) / .5f)

        /** [paint], for the graphics chip. aHome: the grain's place at rest. aPos: where the arrival (Alba) has it. */
        const val SEA_V = """
precision highp float;
attribute vec2 aHome;
attribute vec2 aPos;
attribute vec4 aCol;
uniform vec2 uRes;
uniform float uSize;
uniform float uEmpty;
uniform float uAlpha;
uniform float uUp;
uniform vec4 uView;
uniform vec4 uSun;
uniform vec4 uTone;
uniform vec3 uLight;
uniform vec4 uWave[6];
uniform float uRun[6];
uniform vec4 uSwellA[8];
uniform vec4 uSwellB[8];
uniform float uFar;
uniform float uDp;
varying vec4 vC;
void main() {
    float hz = uView.x; float f = uView.y; float eye = uView.w;
    float z = eye * f / max(aHome.y - hz, 0.35 * uDp);
    float x = (aHome.x - uView.z) * z / f;
    vec2 tilt = vec2(0.0); float up = 0.0; vec2 go = vec2(0.0);
    for (int q = 0; q < 6; q++) {
        vec4 wv = uWave[q];
        float a = mod(wv.z * (x * wv.x + z * wv.y), 6.2831853) - uRun[q];
        float sn = sin(a); float cs = cos(a);
        float high = wv.w / wv.z;
        tilt += wv.w * wv.xy * cs;
        up += high * sn;
        go += high * wv.xy * cs;
    }
    for (int j = 0; j < 8; j++) {
        float steep = uSwellB[j].z;
        if (steep > 0.0) {
            vec2 d = (vec2(x, z) - uSwellA[j].xy) * uSwellB[j].xy;
            float r = max(length(d), 0.02);
            float off = (r - uSwellA[j].z) / uSwellA[j].w;
            float b = max(0.0, 1.0 - off * off / 2.56);
            float s = steep * b * b;
            float a = clamp(off, -1.6, 1.6) * 6.2831853;
            tilt += s * d / r * cos(a);
            up += s * uSwellA[j].w / 6.2831853 * sin(a);
        }
    }
    float sc = f / z;
    vec2 move = vec2(-sc * go.x, clamp(-sc * up + sc * eye / z * go.y, -46.0 * uDp, 46.0 * uDp));
    vec2 p = (aPos + move * uUp) / uRes * 2.0 - 1.0;
    gl_Position = vec4(p.x, -p.y, 0.0, 1.0);
    gl_PointSize = uSize;
    vec3 l = normalize(vec3(uSun.xy, 1.0));
    vec3 v = normalize(vec3(-x, eye, -z));
    vec3 hv = l + v;
    vec2 e = tilt + hv.xz / hv.y;
    float shine = exp(-min(dot(e, e) * uSun.z, 9.0)) * uSun.w;
    float t = clamp(0.42 + 2.1 * tilt.y + uTone.y * tilt.x, 0.0, 1.0);
    float calm = aHome.y < uFar ? 0.42 : 0.08 + 0.60 * t * t * sqrt(t);
    float lum = calm * uTone.x + shine;
    float g = clamp((lum - 0.18) / 0.5, 0.0, 1.0); g = g * g * (3.0 - 2.0 * g);
    float a = min(lum, 1.0) * mix(uAlpha, 1.0, g) * uUp;
    if (uEmpty > 0.0) a *= clamp(0.25 + 0.75 * (aCol.a - uEmpty) / 0.08, 0.25, 1.0);
    vC = vec4(min(mix(aCol.rgb, uLight, g) * max(1.0, lum), 1.0) * a, a);
}"""
    }
}
