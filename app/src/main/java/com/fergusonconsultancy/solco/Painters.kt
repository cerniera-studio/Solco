package com.fergusonconsultancy.solco

import com.cerniera.kit.withAlpha
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * What lies under the grain: the ground, and for Orbita the fine grooves of the inner field, kept faint so widgets
 * stay legible. For Deserto, Orma and Sentiero it is the whole scene, sand and sky (see [Land]), under [veil] of cloud;
 * [tint]: it takes Copertina's colours, as the grain does.
 */
object Backdrop {
    fun paint(s: Scene, f: Finish, veil: Float = 0f, tint: Boolean = false): Bitmap {
        s.land?.let { return land(s, it, f, veil, tint) }
        val b = Bitmap.createBitmap(s.w, s.h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(f.ground or 0xFF000000.toInt())
        if (s.style == Style.ORBITA) {
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = max(1f, .6f * s.dp) }
            val rng = Rng(11)
            var rr = s.r * .06f
            while (rr < s.r * .40f) {
                val t = ((rr / s.r - .06f) / .34f).coerceIn(0f, 1f)   // the first groove can land a hair below zero
                p.color = withAlpha(f.groove, f.grooveA * (.35f + .65f * t.pow(1.4f)))
                c.drawCircle(s.cx, s.cy, rr, p)
                rr += (3.2f + rng.next() * 2.4f) * s.dp
            }
        }
        return b
    }

    /** The sand's colours in [f], or in the sleeve's while music plays. */
    private fun tones(f: Finish, tint: Boolean): Land.Tones {
        val sleeve = (if (tint) Copertina.colours else null) ?: return Land.tones(f)
        return Land.tones(f, { c, i -> CopertinaRules.tint(c, sleeve[i], Copertina.amount) }, Copertina.disc(f.discDay, true), Copertina.disc(f.discNight, false))
    }

    private fun land(s: Scene, ld: Land, f: Finish, veil: Float, tint: Boolean): Bitmap = land(ld, f, veil, tint) { false }.also { dress(s, f, it, tint) }

    fun land(ld: Land, f: Finish, veil: Float, tint: Boolean, stop: () -> Boolean): Bitmap =
        Bitmap.createBitmap(ld.paint(tones(f, tint), veil, stop), ld.w, ld.h, Bitmap.Config.ARGB_8888)

    /** Each loose grain takes the tone of the sand it lies in, so it is that sand that is seen to move. [b] may be a smaller picture of the same scene. */
    fun dress(s: Scene, f: Finish, b: Bitmap, tint: Boolean) {
        val ld = s.land ?: return
        ld.dress(tones(f, tint))
        fun light(c: Int) = ((c shr 16) and 0xFF) * 3 + ((c shr 8) and 0xFF) * 6 + (c and 0xFF)
        val steps = IntArray(8) { light(ld.palette[it]) }
        val kx = b.width / s.w.toFloat(); val ky = b.height / s.h.toFloat()
        val px = IntArray(b.width * b.height); b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
        for (i in 0 until s.n) {
            val l = light(px[(s.hy[i] * ky).toInt().coerceIn(0, b.height - 1) * b.width + (s.hx[i] * kx).toInt().coerceIn(0, b.width - 1)])
            var n = 0
            for (q in 1 until 8) if (abs(steps[q] - l) < abs(steps[n] - l)) n = q
            s.tone[i] = min(7, n + 1).toByte() // one step up, as it catches the light
        }
    }
}

/**
 * The sun or the moon. Cooler and brighter by day, warmer and dimmer at night; with Luna on, the
 * moon shows tonight's phase. Its own fine grain, and one soft highlight upper left falling off
 * like light on a curved surface.
 */
object DiscPainter {
    /** The sun's or moon's own colour under the cloud, and so the colour of the light it lays on Scia's water. */
    fun light(f: Finish, day: Boolean, veil: Float, tint: Boolean): Int {
        val own = VelaturaRules.glaze(if (day) f.discDay else f.discNight, f.ground, VelaturaRules.ease(veil), day)
        return if (tint) Copertina.disc(own, day) else own
    }

    /** [tint]: the live wallpaper and its preview take Copertina's colours; the Settings tiles never do. */
    /**
     * [veil]: Velatura, the real cloud over the disc, 0 clear to 1 overcast. The colour greys and sinks towards
     * the ground, the rim softens, the speckle and highlight go, and the cloud holds a halo of its light.
     * [sand]: where the style's grain runs under the disc, cloud turns the disc itself to grain instead: no blur and
     * no halo, only grains that lie packed within and scatter at the rim, on the ground they have cleared.
     */
    fun paint(f: Finish, sky: SkyState, luna: Boolean, rad: Float, dp: Float, tint: Boolean = false, veil: Float = 0f, sand: Boolean = false): Bitmap {
        val e = VelaturaRules.ease(veil)
        val soft = rad * VelaturaRules.soft(e)
        // Copertina: a lens of the sleeve's colour round the disc, out to 1.7 radii (the picture grows to hold it;
        // it is drawn centred on the disc, so nothing else moves)
        val glow = if (tint) Copertina.glow() else null
        val lens = 1.7f
        val reach = max(if (glow != null) lens else 1f, if (e > 0f) 1.9f else 1f)
        // Grain sits on the same whole pixels as the wallpaper's own, so its picture is a whole, even number of them
        val cell = max(1, (dp * 1.05f).roundToInt())
        val s = ceil(rad * 2 * reach + 4).toInt().coerceAtLeast(4).let { if (sand) (it + 2 * cell - 1) / (2 * cell) * (2 * cell) else it }
        val b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val g = Canvas(b)
        val k = s / 2f
        if (glow != null) {
            // 27 Nov: the moon's lens was too bright at night; it glows at about half the sun's
            val a = Copertina.amount * (if (sky.day) .62f else .28f) * (1f - .7f * e)
            val R = rad * lens
            val edge = rad / R
            g.drawCircle(k, k, R, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                // Clear inside the disc, so a crescent moon's unlit side stays dark; brightest at the rim, gone by 1.7 radii
                shader = RadialGradient(k, k, R, intArrayOf(withAlpha(glow, 0f), withAlpha(glow, 0f), withAlpha(glow, a), withAlpha(glow, a * .35f), withAlpha(glow, 0f)),
                    floatArrayOf(0f, edge * .97f, edge, edge + (1f - edge) * .35f, 1f), Shader.TileMode.CLAMP)
            })
        }
        val col = light(f, sky.day, veil, tint)
        val grained = sand && e > 0f
        if (e > 0f && !grained) {
            // The light the cloud scatters, falling away softly from the rim
            val a = VelaturaRules.halo(e, sky.day) * if (sky.day || !luna) 1f else (.3f + .7f * (1f - cos(2 * PI * sky.phase).toFloat()) / 2f)
            val R = rad * 1.85f
            val p0 = .8f / 1.85f
            val stops = FloatArray(8) { if (it == 0) 0f else p0 + (1f - p0) * (it - 1) / 6f }
            val cols = IntArray(8) { withAlpha(col, a * (if (it == 0) 1f else (1f - (it - 1) / 6f).pow(2.2f))) }
            g.drawCircle(k, k, R, Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply { shader = RadialGradient(k, k, R, cols, stops, Shader.TileMode.CLAMP) })
        }
        val grains = if (grained) Sand(sky, luna, rad, soft, s, cell, e, col, f.ground) else null
        grains?.under(g)
        val film = if (grained) VelaturaRules.film(e) else 1f
        val dim = (if (sky.day) 1f else .82f) * film
        val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        if (soft > .5f) fill.maskFilter = BlurMaskFilter(soft, BlurMaskFilter.Blur.NORMAL)
        shape(g, sky, luna, k, rad, col, dim, .13f * film, fill)
        grains?.over(g)
        g.save()
        g.clipPath(Path().apply { addCircle(k, k, max(1f, rad - soft), Path.Direction.CW) })
        val rng = Rng(101)
        val count = min(40_000, (rad * rad / (5f * dp)).toInt())
        val buckets = Array(6) { FloatArray(count * 2) }
        val nb = IntArray(6)
        repeat(count) {
            val a = rng.next() * 6.283f
            val r = sqrt(rng.next()) * rad
            val white = rng.next() < .5f
            val bi = (if (white) 3 else 0) + min(2, (rng.next() * 3).toInt())
            buckets[bi][nb[bi]++] = k + cos(a) * r
            buckets[bi][nb[bi]++] = k + sin(a) * r
        }
        val sp = Paint().apply { strokeWidth = max(1f, dp); strokeCap = Paint.Cap.SQUARE }
        for (bi in 0 until 6) {
            if (nb[bi] == 0) continue
            sp.color = withAlpha(if (bi >= 3) 0xFFFFFF else f.speck, (.05f + (bi % 3 + .5f) / 3f * .10f) * (1f - e))
            g.drawPoints(buckets[bi], 0, nb[bi], sp)
        }
        val hl = RadialGradient(k - rad * .45f, k - rad * .5f, rad * 1.1f,
            withAlpha(0xFFFAF0, (if (sky.day) .16f else .08f) * (1f - e)), withAlpha(0xFFFAF0, 0f), Shader.TileMode.CLAMP)
        g.drawRect(0f, 0f, s.toFloat(), s.toFloat(), Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = hl })
        g.restore()
        // The lens's rim: a fine line of the sleeve's colour where the lamp meets the glass
        if (glow != null) g.drawCircle(k, k, rad, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = max(1f, 1.4f * dp); color = withAlpha(glow, (if (sky.day) .55f else .32f) * Copertina.amount * (1f - e))
        })
        return b
    }

    /** The lit shape: the whole sun, or the moon's phase over its unlit limb. */
    private fun shape(g: Canvas, sky: SkyState, luna: Boolean, k: Float, rad: Float, col: Int, dim: Float, limb: Float, fill: Paint) {
        val circle = RectF(k - rad, k - rad, k + rad, k + rad)
        if (!sky.day && luna) {
            // The unlit limb, then the lit part bounded by the terminator, a half ellipse
            fill.color = withAlpha(col, limb)
            g.drawCircle(k, k, rad, fill)
            val p = sky.phase
            // Notturno: turn the lit side to face the way it really does tonight (drawn lit right when waxing, left when waning)
            g.save()
            if (!sky.limb.isNaN()) g.rotate(sky.limb - if (p < .5f) 90f else 270f, k, k)
            val rx = max(.01f, rad * abs(cos(2 * PI * p)).toFloat())
            val ell = RectF(k - rx, k - rad, k + rx, k + rad)
            val path = Path()
            if (p < .5f) {
                path.arcTo(circle, -90f, 180f, true)
                if (p < .25f) path.arcTo(ell, 90f, -180f) else path.arcTo(ell, 90f, 180f)
            } else {
                path.arcTo(circle, 90f, 180f, true)
                if (p > .75f) path.arcTo(ell, 270f, -180f) else path.arcTo(ell, -90f, 180f)
            }
            path.close()
            fill.color = withAlpha(col, dim)
            g.drawPath(path, fill)
            g.restore()
        } else {
            fill.color = withAlpha(col, dim)
            g.drawCircle(k, k, rad, fill)
        }
    }

    /**
     * Velatura's grain: one pixel for each grain's place, drawn up to the wallpaper's grain size. [under] clears the
     * style's grain with the ground's own colour, grain by grain, so there is no edge; [over] lays the disc's grain.
     * The places are the same at every thickness of cloud, so a glide adds and takes grains and never reshuffles them.
     */
    private class Sand(sky: SkyState, luna: Boolean, rad: Float, soft: Float, private val s: Int, cell: Int, e: Float, col: Int, ground: Int) {
        private val n = s / cell
        private val lower = IntArray(n * n)
        private val upper = IntArray(n * n)
        private val plain = Paint().apply { isFilterBitmap = false; isAntiAlias = false }
        private val all = RectF(0f, 0f, s.toFloat(), s.toFloat())

        init {
            // The disc's light at each place, its rim softened by the cloud
            val map = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
            val r = rad / cell
            shape(Canvas(map), sky, luna, n / 2f, r, 0xFFFFFF, 1f, .13f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                if (soft / cell > .5f) maskFilter = BlurMaskFilter(soft / cell, BlurMaskFilter.Blur.NORMAL)
            })
            val px = IntArray(n * n)
            map.getPixels(px, 0, n, 0, 0, n, n); map.recycle()
            val rng = Rng(103)
            val bright = VelaturaRules.lit(e, sky.day)
            for (j in 0 until n) for (i in 0 until n) {
                val a = rng.next(); val b = rng.next(); val t = rng.next()
                val k = (px[j * n + i] ushr 24) / 255f
                if (k <= 0f) continue
                if (a < VelaturaRules.clears(k, e)) lower[j * n + i] = ground or 0xFF000000.toInt()
                if (b < VelaturaRules.sand(k, e)) {
                    // Lit from the upper left, as the smooth disc's highlight is, each grain a little lighter or darker
                    val far = (hypot(i + .5f - n / 2f + .35f * r, j + .5f - n / 2f + .4f * r) / (1.5f * r)).coerceIn(0f, 1f)
                    val v = (1f - e) + e * bright * (.62f + .38f * t) * (1f - .28f * far)
                    fun ch(sh: Int) = (((col shr sh) and 0xFF) * v + .5f).toInt().coerceIn(0, 255)
                    upper[j * n + i] = (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
                }
            }
        }

        private fun lay(g: Canvas, px: IntArray) {
            val b = Bitmap.createBitmap(px, n, n, Bitmap.Config.ARGB_8888)
            g.drawBitmap(b, null, all, plain)
            b.recycle()
        }

        fun under(g: Canvas) = lay(g, lower)
        fun over(g: Canvas) = lay(g, upper)
    }
}

/**
 * Notturno's planets: a point of light with a soft halo, in the finish's night disc colour. One
 * small picture, drawn at each planet's size. The core is solid, so a spark reads as grain that
 * happens to be lit rather than as an icon.
 */
object SparkPainter {
    const val PX = 48
    fun paint(f: Finish): Bitmap {
        val b = Bitmap.createBitmap(PX, PX, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val k = PX / 2f
        val halo = RadialGradient(k, k, k, intArrayOf(withAlpha(f.discNight, .55f), withAlpha(f.discNight, .12f), withAlpha(f.discNight, 0f)),
            floatArrayOf(0f, .35f, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(k, k, k, Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = halo })
        c.drawCircle(k, k, PX * .09f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = withAlpha(0xFFFAF0, 1f) })
        return b
    }

    /** The drawn width of a spark, px: its halo grows with brightness (Venus widest). */
    fun width(size: Float, dp: Float) = (10f + 14f * size) * dp
}

/** Concentrato on smooth sand: how far the scene falls into the dark when all its grain would have gone. */
const val SAND_FALL = .6f

/** The picture of the sand read back through a [Furrow]'s field, for Settings' live view; the wallpaper does the same in [SolcoRenderer]. */
@android.annotation.TargetApi(33)
private class Ploughed {
    private val shader = android.graphics.RuntimeShader("""
uniform shader sand;
uniform shader press;
uniform float cell;
uniform float reach;
uniform float a;
half4 main(float2 p) {
    float4 m = float4(press.eval(p / cell));
    float2 went = (m.gb * 255.0 - 128.0) / 127.0 * reach;
    half3 c = min(sand.eval(p - went).rgb * half(m.r * 2.5), half3(1.0));
    return half4(c * half(a), half(a));
}""")
    private val paint = Paint().apply { shader = this@Ploughed.shader }
    private var of: Bitmap? = null
    fun draw(cv: Canvas, sand: Bitmap, field: Bitmap, fu: Furrow, alpha: Float) {
        fun read(b: Bitmap) = android.graphics.BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { filterMode = android.graphics.BitmapShader.FILTER_MODE_LINEAR }
        if (of !== sand) { shader.setInputShader("sand", read(sand)); of = sand }
        // Numbers, not colours: read as they were written
        shader.setInputBuffer("press", read(field))
        shader.setFloatUniform("cell", fu.cell); shader.setFloatUniform("reach", fu.reach); shader.setFloatUniform("a", alpha)
        paint.shader = shader
        cv.drawRect(fu.left, fu.top, fu.right, fu.bottom, paint)
    }
}

/** Draws a scene with a Canvas, for the settings preview and its tiles. The wallpaper uses the GPU. */
class ScenePainter {
    private var buf = Array(6) { FloatArray(0) }
    private val cnt = IntArray(6)
    private val paint = Paint().apply { strokeCap = Paint.Cap.SQUARE }
    private val veilPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val sparkPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    /** Adds, so the two discs' shares always make one whole disc. */
    private val glazePaint = Paint(Paint.FILTER_BITMAP_FLAG).apply { xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.ADD) }

    fun draw(cv: Canvas, s: Scene, f: Finish, back: Bitmap, disc: Bitmap?, dx: Float, dy: Float, dot: Float,
             sparks: List<FloatArray> = emptyList(), spark: Bitmap? = null, tint: Boolean = false,
             was: Bitmap? = null, k: Float = 1f, seen: Float = 1f, light: Int = f.discDay, wasBack: Bitmap? = null) {
        // Alba: while the grain rises, the grooves and the sun come up from the bare ground
        val up = s.risen
        val veil = if (up < 1f) veilPaint.apply { alpha = (up * 255).toInt() } else null
        if (veil != null) cv.drawColor(f.ground or 0xFF000000.toInt())
        if (s.land != null) {
            // Concentrato: a fast fold lets the whole scene fall towards the dark, and it fills back in
            val held = up * (1f - SAND_FALL * s.empty)
            if (held < 1f) { cv.drawColor(f.ground or 0xFF000000.toInt()); landPaint.alpha = (held * 255).toInt() } else landPaint.alpha = 255
            if (wasBack != null && k < 1f) { cv.drawBitmap(wasBack, 0f, 0f, null); landPaint.alpha = (k * 255).toInt() }
            cv.drawBitmap(back, 0f, 0f, landPaint)
            s.furrow?.let { fu ->
                if (!fu.live) return@let
                // Two, turn about: the one on the glass is never written to
                turn = 1 - turn
                val b = pressed[turn]?.takeIf { it.width == fu.cols && it.height == fu.rows } ?: Bitmap.createBitmap(fu.cols, fu.rows, Bitmap.Config.ARGB_8888).also { pressed[turn] = it }
                if (relief.size != fu.cols * fu.rows) relief = IntArray(fu.cols * fu.rows)
                if (android.os.Build.VERSION.SDK_INT >= 33 && cv.isHardwareAccelerated) {
                    fu.field(relief)
                    b.setPixels(relief, 0, fu.cols, 0, 0, fu.cols, fu.rows)
                    (ploughed ?: Ploughed().also { ploughed = it }).draw(cv, back, b, fu, landPaint.alpha / 255f)
                } else {
                    fu.shade(relief)
                    b.setPixels(relief, 0, fu.cols, 0, 0, fu.cols, fu.rows)
                    cv.drawBitmap(b, null, RectF(0f, 0f, fu.cols * fu.cell, fu.rows * fu.cell), pressPaint)
                }
            }
            if (s.adrift) loose(cv, s, dot)
        } else cv.drawBitmap(back, 0f, 0f, veil)
        if (buf[0].size < s.n * 2) buf = Array(6) { FloatArray(s.n * 2) }
        cnt.fill(0)
        val e = s.empty
        val se = s.sea
        for (i in 0 until (if (s.land != null) 0 else se?.from ?: s.n)) {
            val faded = e > 0f && s.hash[i] < e + .04f
            val bi = s.col[i] * 2 + (if (faded) 1 else 0)
            buf[bi][cnt[bi]++] = s.hx[i] + s.ox[i]
            buf[bi][cnt[bi]++] = s.hy[i] + s.oy[i]
        }
        paint.strokeWidth = dot
        for (bi in 0 until 6) {
            if (cnt[bi] == 0) continue
            paint.color = withAlpha(if (tint) Copertina.grain(f, bi / 2) else f.grain[bi / 2], f.grainA * (if (bi % 2 == 1) .25f else 1f))
            cv.drawPoints(buf[bi], 0, cnt[bi], paint)
        }
        if (se != null) water(cv, s, se, f, light, up)
        if (k < 1f) {
            // Velatura: the glaze thickening or lifting, from the disc it [was] to the disc it is ([k] of the way)
            val half = max(was?.width ?: 0, disc?.width ?: 0) / 2f
            val layer = cv.saveLayer(dx - half, dy - half, dx + half, dy + half, veil)
            was?.let { glazePaint.alpha = ((1f - k) * 255).toInt(); cv.drawBitmap(it, dx - it.width / 2f, dy - it.height / 2f, glazePaint) }
            disc?.let { glazePaint.alpha = 255 - ((1f - k) * 255).toInt(); cv.drawBitmap(it, dx - it.width / 2f, dy - it.height / 2f, glazePaint) }
            cv.restoreToCount(layer)
        } else if (disc != null) cv.drawBitmap(disc, dx - disc.width / 2f, dy - disc.height / 2f, veil)
        // [seen]: how much of the planets' light comes through the cloud
        if (spark != null) for (p in sparks) {
            val hw = p[2] / 2f
            sparkPaint.alpha = (up.coerceIn(0f, 1f) * seen * 255).toInt()
            cv.drawBitmap(spark, null, RectF(p[0] - hw, p[1] - hw, p[0] + hw, p[1] + hw), sparkPaint)
        }
    }

    private val landPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    /** A finger's furrow, as light and shade over the sand. */
    private val pressed = arrayOfNulls<Bitmap>(2)
    private var turn = 0
    private var ploughed: Ploughed? = null
    private var relief = IntArray(0)
    private val pressPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private var flown = Array(0) { FloatArray(0) }
    private val fn = IntArray(24)

    /** Deserto, Orma and Sentiero: the sand that is off its place, in its own tone, clearer the further it has gone. */
    private fun loose(cv: Canvas, s: Scene, dot: Float) {
        val ld = s.land ?: return
        fn.fill(0)
        if (flown.isEmpty()) flown = Array(24) { FloatArray(512) }
        for (i in 0 until s.n) {
            val off = hypot(s.ox[i], s.oy[i])
            if (off < .35f * s.dp || (s.empty > 0f && s.hash[i] < s.empty)) continue
            val b = s.tone[i] * 3 + (if (off < 1.2f * s.dp) 0 else if (off < 2.4f * s.dp) 1 else 2)
            if (fn[b] + 2 > flown[b].size) flown[b] = flown[b].copyOf(flown[b].size * 2)
            flown[b][fn[b]++] = s.hx[i] + s.ox[i]; flown[b][fn[b]++] = s.hy[i] + s.oy[i]
        }
        paint.strokeWidth = max(1f, dot * .76f)
        for (b in 0 until 24) if (fn[b] > 0) {
            paint.color = withAlpha(ld.palette[b / 3], .28f + .3f * (b % 3))
            cv.drawPoints(flown[b], 0, fn[b], paint)
        }
    }

    // Scia: the sea by the processor, its grains gathered into sixteen steps of light and drawn a step at a time
    private var sx = FloatArray(0)
    private var sy = FloatArray(0)
    private var lum = FloatArray(0)
    private val steps = 16
    private var pts = Array(steps) { FloatArray(0) }
    private val held = IntArray(steps)

    private fun water(cv: Canvas, s: Scene, se: Sea, f: Finish, light: Int, up: Float) {
        if (lum.size < s.n) { sx = FloatArray(s.n); sy = FloatArray(s.n); lum = FloatArray(s.n) }
        se.paint(s.hx, s.hy, sx, sy, lum)
        held.fill(0)
        val e = s.empty; val u = up.coerceIn(0f, 1f)
        for (i in se.from until se.to) {
            val l = lum[i] * (if (e > 0f && s.hash[i] < e + .04f) .25f else 1f)
            val b = (l * (steps - 1) / 1.2f).toInt().coerceIn(0, steps - 1)
            if (held[b] + 2 > pts[b].size) pts[b] = pts[b].copyOf(max(1024, pts[b].size * 2))
            pts[b][held[b]++] = s.hx[i] + s.ox[i] + sx[i] * u
            pts[b][held[b]++] = s.hy[i] + s.oy[i] + sy[i] * u
        }
        val grain = Copertina.grain(f, 2)
        for (b in 0 until steps) {
            if (held[b] == 0) continue
            val l = (b + .5f) * 1.2f / (steps - 1); val g = Sea.gilt(l)
            fun ch(sh: Int) = ((((grain shr sh) and 0xFF) * (1f - g) + ((light shr sh) and 0xFF) * g) * max(1f, l)).toInt().coerceIn(0, 255)
            paint.color = withAlpha((ch(16) shl 16) or (ch(8) shl 8) or ch(0), min(l, 1f) * (f.grainA + (1f - f.grainA) * g) * u)
            cv.drawPoints(pts[b], 0, held[b], paint)
        }
    }
}
