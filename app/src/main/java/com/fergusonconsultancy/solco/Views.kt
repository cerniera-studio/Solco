package com.fergusonconsultancy.solco

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.cerniera.kit.Card
import com.cerniera.kit.Kit
import com.cerniera.kit.Row
import com.cerniera.kit.Segmented
import com.cerniera.kit.Toggle
import com.cerniera.kit.primary
import com.cerniera.kit.Screen
import com.cerniera.kit.px
import com.cerniera.kit.text
import kotlin.math.max
import kotlin.math.min

private fun View.roundClip(radiusDp: Float) {
    clipToOutline = true
    outlineProvider = object : ViewOutlineProvider() {
        override fun getOutline(v: View, o: Outline) = o.setRoundRect(0, 0, v.width, v.height, radiusDp * v.resources.displayMetrics.density)
    }
}

/**
 * The wallpaper itself, live, in the shape of the screen Settings is open on: tall on the cover,
 * near square on the main screen, wide when either is turned. Touch moves the grain exactly as on
 * the home screen. [rotation] is the display's, so a turned preview lies as the wallpaper will.
 */
class PreviewView(c: Context, private val aspect: Float, private val rotation: Int = 0) : View(c), Fits {
    override var maxH = c.px(460)
    private var scene: Scene? = null
    private var back: Bitmap? = null
    /** Smooth sand: the scene as it was while the cloud comes over it. */
    private var wasBack: Bitmap? = null
    private var disc: Bitmap? = null
    private var dpos = FloatArray(3)
    private var spark: Bitmap? = null
    private var sparks: List<FloatArray> = emptyList()
    private var finish = Finish.VISCONTI
    /** The finish of the scene now up, which may be the one before while the next is painted. */
    private var shownFinish = finish
    private val painter = ScenePainter()
    private val feel by lazy { Feel(c, home = false) }
    // Velatura: the disc as it was while the glaze glides, the sky it hangs in, and the cloud it is under
    private var was: Bitmap? = null
    private var glazeAt = 0L
    private var sky: SkyState? = null
    private var veil = 0f
    private var wasVeil = 0f
    private var showing = 0
    /** The latest picture asked for, of a new scene and of a new sky: an earlier one is dropped when it arrives. */
    @Volatile private var laying = 0
    @Volatile private var glazing = 0
    /** Whether a scene is on the bench, and what was asked of it meanwhile. */
    private var waiting = false
    private var then: ((Scene) -> Unit)? = null

    init { roundClip(22f) }

    /** Where the disc sits; one of grain lies on whole pixels, so its grains stay sharp. */
    private fun place(s: Scene, sky: SkyState): FloatArray = s.disc(sky).also {
        if (s.style.sandDisc) { it[0] = kotlin.math.round(it[0]); it[1] = kotlin.math.round(it[1]) }
    }

    /** Lays the glaze to [to] over 2.4 s. [under]: the sky to hang the disc in, null for none. */
    private fun glaze(to: Float, under: SkyState?) {
        val s = scene ?: return
        val ld = s.land ?: return glaze(s, to, under, null)
        // Sand under a changed sky is a new picture: painted away from the page, and the glaze sets out when it is ready
        val mine = ++glazing; val f = finish
        Bench.preview {
            if (mine != glazing || scene !== s) return@preview
            val b = Backdrop.land(ld, f, to, true) { mine != glazing }
            post { if (mine == glazing && scene === s) glaze(s, to, under, b) else b.recycle() }
        }
    }

    private fun glaze(s: Scene, to: Float, under: SkyState?, laid: Bitmap?) {
        if (was !== disc) was?.recycle()
        was = disc
        wasVeil = veil
        veil = to
        if (laid != null) { if (wasBack !== back) wasBack?.recycle(); wasBack = back; back = laid }
        if (under != null) dpos = place(s, under)
        disc = under?.let { DiscPainter.paint(finish, it, Prefs.luna(context), dpos[2], s.dp, tint = true, veil = to, sand = s.style.sandDisc) }
        glazeAt = SystemClock.uptimeMillis()
        invalidate()
    }

    /** The real sky's cloud, gliding there if it has changed. */
    fun cloud() {
        val now = Velatura.veil(context)
        if (showing == 0 && kotlin.math.abs(now - veil) >= .02f) glaze(now, sky?.takeIf { it.shown })
    }

    /**
     * Show me: the cloud comes over and lifts again (on an overcast day it clears, then closes). With the moon
     * down there is no disc to veil, so the noon sun stands in and leaves with the cloud.
     */
    fun showCloud() {
        val turn = ++showing
        val real = sky?.takeIf { it.shown }
        fun at(ms: Long, f: () -> Unit) = postDelayed({ if (showing == turn) f() }, ms)
        fun end() { showing = 0 }
        if (real != null) {
            glaze(if (Velatura.veil(context) > .5f) 0f else 1f, real)
            at(SHOW_TURN) { glaze(Velatura.veil(context), real) }
        } else {
            // On smooth sand the night's own sky clouds over: a noon sun would hang above a moonlit dune
            val noon = if (scene?.land != null) null else SkyState(true, .5f, 0f, 720)
            glaze(0f, noon)
            at(SHOW_CLOUD / 3) { glaze(1f, noon) }
            at(SHOW_CLOUD * 2 / 3) { glaze(Velatura.veil(context), null) }
        }
        at(SHOW_CLOUD) { end() }
    }

    /**
     * Called once, the next time the grain comes to rest after a Show me (12 Dec 2026), so Settings can
     * take the page back to where it was.
     */
    var whenStill: (() -> Unit)? = null

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val avail = MeasureSpec.getSize(widthMeasureSpec)
        val hh = min(maxH.toFloat(), avail * aspect)
        setMeasuredDimension((hh / aspect).toInt(), hh.toInt())
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        rebuild()
        postDelayed({ stir(1) }, 350)
    }

    fun rebuild() {
        if (width <= 0 || height <= 0) return
        // Settings' preview shows the day it is showing (Turno), which may not be the day being worn
        val style = Prefs.shownStyle(context)
        finish = Prefs.shownFinish(context)
        val dp = resources.displayMetrics.density
        val (lvl, chg) = Power.read(context)
        val sky = Sky.now(Prefs.notturno(context), Notturno.previewAt).also { this.sky = it }
        val w = width; val h = height
        fun lay() = Scene(w, h, dp, style, level = lvl, charging = chg, rotation = rotation,
            week = if (style == Style.CRINALE) Growth.week(context) else emptyArray(), weekNow = Ridges.now(),
            sky = sky,
            weather = if (style.readsWeather) Weather.now(context) else null,
            trail = if (style == Style.SENTIERO) Trail.points(context, FoldWatch.tall(width, height)) else FloatArray(0),
            // Orma: today's steps so far; before any are counted, the sample day, so the style can be seen
            walk = if (style == Style.ORMA) ormaWalk(context) else FloatArray(0),
            walkNow = if (style == Style.ORMA && Steps.count(context) == 0) Steps.SAMPLE_NOW else Steps.nowMinute(),
            walkDay = java.time.LocalDate.now().toEpochDay(),
            gusts = if (style == Style.ORMA) (if (Steps.count(context) == 0) Gusts.sample() else Gusts.today(context)) else FloatArray(0))
        // A fresh reading if one is due: Deserto and Orma are laid again for the wind; on any style the cloud glides over
        if (Weather.wanted(context, style) && Weather.due(context)) Weather.fetch(context) { post {
            // Scia takes the wind up as it runs; Deserto and Orma are laid again for it
            val se = scene?.sea
            if (se != null) { Weather.now(context)?.let { se.blow(it.wind, it.dir, atOnce = false) }; cloud() }
            else if (Prefs.shownStyle(context).readsWeather) rebuild() else cloud()
        } }
        val v = Velatura.veil(context)
        Copertina.read(context)
        val mine = ++laying; val f = finish
        glazing++
        then = null
        if (!style.smooth) { waiting = false; val s = lay(); install(s, Backdrop.paint(s, f, v, tint = true), sky, v, style); return }
        // Sand is painted away from the page; what was showing stays up until it is ready
        waiting = true
        invalidate()
        Bench.preview {
            if (mine != laying) return@preview
            val s = lay(); val ld = s.land ?: return@preview
            val b = Backdrop.land(ld, f, v, true) { mine != laying }
            if (mine != laying) { b.recycle(); return@preview }
            Backdrop.dress(s, f, b, true)
            post {
                if (mine != laying) { b.recycle(); return@post }
                waiting = false
                install(s, b, sky, v, style)
                then?.let { then = null; it(s); invalidate() }
            }
        }
    }

    private fun install(s: Scene, laid: Bitmap, sky: SkyState, v: Float, style: Style) {
        val dp = s.dp
        back?.recycle(); disc?.recycle(); spark?.recycle(); was?.recycle()
        was = null; glazeAt = 0L; showing = 0
        veil = v
        shownFinish = finish
        if (wasBack !== back) wasBack?.recycle()
        wasBack = null
        back = laid
        dpos = place(s, sky)
        disc = if (sky.shown) DiscPainter.paint(finish, sky, Prefs.luna(context), dpos[2], dp, tint = true, veil = veil, sand = style.sandDisc) else null
        sparks = sky.sparks.map { s.spark(it, sky) }
        spark = if (sparks.isNotEmpty()) SparkPainter.paint(finish) else null
        s.sea?.wake(Sea.LOOK)
        scene = s
        // What is chosen here is painted for the whole screen too, so the wallpaper opens on it and never on bare ground
        if (s.land != null) SolcoRenderer.warm(context, rotation)
        invalidate()
    }

    /** Sets the scene going, or the one on the bench as soon as it is up. */
    private fun act(f: (Scene) -> Unit) { if (waiting) then = f else scene?.let(f) }

    fun stir(dir: Int) {
        act { it.stir(dir, false, false, SystemClock.uptimeMillis()) }
        invalidate()
    }

    /** Alba: plays the dawn arrival, the pairing shown rising out of the crease. */
    fun rise() {
        act { it.rise(SystemClock.uptimeMillis()) }
        invalidate()
    }

    /** Plays a fast fold with Concentrato as chosen, so it can be seen without flicking the phone. */
    fun flick() {
        act { it.stir(1, true, true, SystemClock.uptimeMillis(), Prefs.depth(context).grain, Prefs.linger(context).decay) }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val s = scene; val b = back
        if (s == null || b == null) { canvas.drawColor(finish.ground or 0xFF000000.toInt()); return }
        if (b.width != width || b.height != height) canvas.drawColor(shownFinish.ground or 0xFF000000.toInt())
        val moving = s.step(SystemClock.uptimeMillis())
        val gone = SystemClock.uptimeMillis() - glazeAt
        val gliding = glazeAt > 0L && gone < Velatura.GLIDE
        val k = if (gliding) VelaturaRules.ease(gone.toFloat() / Velatura.GLIDE) else 1f
        // Scia's wake thins and greys as the glaze glides over its light; under Show me's stand-in sun, it is the sun's
        val v = wasVeil * (1f - k) + veil * k
        s.sea?.veil = v
        painter.draw(canvas, s, shownFinish, b, disc, dpos[0], dpos[1], max(1f, s.dp * 1.05f), sparks, spark, tint = true,
            was = was, k = k, seen = VelaturaRules.spark(wasVeil) * (1f - k) + VelaturaRules.spark(veil) * k,
            light = DiscPainter.light(shownFinish, sky?.day != false, v, tint = true), wasBack = wasBack)
        if (moving || gliding) postInvalidateOnAnimation()
        // Scia's water runs on, so there the show is over once its swells have passed
        if (!waiting && (!moving || s.sea?.quiet == true && !s.rising && s.empty == 0f) && !gliding) whenStill?.let { f -> whenStill = null; post { f() } }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val s = scene ?: return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { parent?.requestDisallowInterceptTouchEvent(true); s.touch(e.x, e.y, true) }
            // Every place the finger has been since the last frame, so a quick curve stays a curve
            MotionEvent.ACTION_MOVE -> { if (s.furrow != null) for (i in 0 until e.historySize) s.touch(e.getHistoricalX(i), e.getHistoricalY(i), true); s.touch(e.x, e.y, true) }
            else -> { s.touch(e.x, e.y, false); parent?.requestDisallowInterceptTouchEvent(false) }
        }
        s.furrow?.let { feel.touch(e.x, e.y, e.actionMasked == MotionEvent.ACTION_DOWN || e.actionMasked == MotionEvent.ACTION_MOVE, it.feel()) }
        invalidate()
        return true
    }
}

/** Show me the cloud: how long it stays before it turns, and the whole of it. */
private const val SHOW_TURN = 3400L
const val SHOW_CLOUD = 7600L

/** A choice shown as a painted picture of itself, the chosen one ringed in champagne. */
class PictureTile(
    c: Context,
    title: String,
    var chosen: Boolean,
    picHeightDp: Int,
    private val paintPicture: (Canvas, Int, Int) -> Unit,
    /** Painted away from the page; false for a picture that must be made on it. */
    private val bench: Boolean = true,
    onPick: () -> Unit,
) : LinearLayout(c) {
    private var cache: Bitmap? = null
    /** Whether [cache] is out of date or not yet made, and the latest picture asked for. */
    private var stale = true
    @Volatile private var asked = 0
    private var coming = false

    private fun make(w: Int, h: Int) = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { paintPicture(Canvas(it), w, h) }

    /** The picture, or the one before it while the next is made. */
    private fun picture(w: Int, h: Int): Bitmap? {
        if (!stale && cache?.width == w && cache?.height == h) return cache
        if (!bench) { cache?.recycle(); cache = make(w, h); stale = false; return cache }
        if (!coming) {
            coming = true
            val mine = ++asked
            Bench.tile {
                if (mine != asked) return@tile
                val b = runCatching { make(w, h) }.onFailure { android.util.Log.w("Solco", "tile", it) }.getOrNull()
                post {
                    if (mine != asked) { b?.recycle(); return@post }
                    coming = false; stale = false
                    if (b != null) { cache?.recycle(); cache = b; picture.invalidate() }
                }
            }
        }
        return cache
    }
    private val name: TextView
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Kit.CHAMPAGNE }

    private val picture = object : View(c) {
        override fun onDraw(canvas: Canvas) {
            if (width <= 0 || height <= 0) return
            val b = picture(width, height)
            if (b != null) canvas.drawBitmap(b, 0f, 0f, null) else canvas.drawColor(0xFF15130F.toInt())
            if (chosen) {
                val d = resources.displayMetrics.density
                ring.strokeWidth = 2f * d
                canvas.drawRoundRect(RectF(d, d, width - d, height - d), 15f * d, 15f * d, ring)
            }
        }
    }.apply { roundClip(16f) }

    init {
        orientation = VERTICAL
        addView(picture, LayoutParams(-1, c.px(picHeightDp)))
        name = c.text(title, 13f, if (chosen) Kit.CHAMPAGNE else Kit.MUTED, 500).apply { setPadding(c.px(2), c.px(9), 0, 0) }
        addView(name)
        setOnClickListener { onPick() }
    }

    fun refresh(isChosen: Boolean, repaint: Boolean) {
        chosen = isChosen
        name.setTextColor(if (chosen) Kit.CHAMPAGNE else Kit.MUTED)
        if (repaint) { stale = true; coming = false; asked++ }
        picture.invalidate()
    }
}

/** Orma's preview: today's steps, or the sample day until the counter has counted any. */
fun ormaWalk(c: Context): FloatArray = if (Steps.count(c) > 0) Steps.today(c) else Steps.sample()

/** A still of a style in a finish, as a miniature of the cover screen, for the tiles. */
fun paintStill(c: Context, cv: Canvas, w: Int, h: Int, style: Style, f: Finish) {
    val dp = c.resources.displayMetrics.density * .5f
    val sky = Sky.now(Prefs.notturno(c), Notturno.previewAt)
    val s = Scene(w, h, dp, style, coverOverride = true, level = Power.read(c).first,
        week = if (style == Style.CRINALE) Growth.sample() else emptyArray(), weekNow = 21f,
        sky = sky,
        // The tiles show a plausible case of each force
        weather = if (style.readsWeather) Wx.SAMPLE else null,
        trail = if (style == Style.SENTIERO) Trail.sample() else FloatArray(0),
        walk = if (style == Style.ORMA) Steps.sample() else FloatArray(0), walkNow = Steps.SAMPLE_NOW, walkDay = 3L,
        gusts = if (style == Style.ORMA) Gusts.sample() else FloatArray(0))
    val back = Backdrop.paint(s, f)
    val d = s.disc(sky)
    val disc = if (sky.shown) DiscPainter.paint(f, sky, Prefs.luna(c), d[2], dp) else null
    val sp = sky.sparks.map { s.spark(it, sky) }
    val spark = if (sp.isNotEmpty()) SparkPainter.paint(f) else null
    ScenePainter().draw(cv, s, f, back, disc, d[0], d[1], max(1f, dp * 1.05f * 1.6f), sp, spark, light = DiscPainter.light(f, sky.day, 0f, tint = false))
    back.recycle(); disc?.recycle(); spark?.recycle()
}

/** A live view that keeps its own shape and is told how tall it may grow. */
interface Fits { var maxH: Int }

/**
 * Settings in every shape of the phone (12 Nov 2026). Upright on the cover: one scrolling column,
 * the live wallpaper and its main action first, the choices after. Anywhere wider (the cover
 * turned, the main screen either way round): the wallpaper stands in a pane of its own, as tall as
 * the screen allows, with its action beneath, and the choices scroll beside it. Either way the
 * wallpaper and the action are in view at rest; only the choices sit below the fold.
 */
/** Under the live view, something that steps aside in a window too short to keep the main action in view. */
interface Yields

class Stage(private val a: Activity, val screen: Screen) {
    val wide: Boolean = wideFor(a.resources.configuration)

    companion object {
        fun wideFor(c: android.content.res.Configuration) = c.screenWidthDp > c.screenHeightDp || c.smallestScreenWidthDp >= 600
        /**
         * Two panes too short for the wallpaper, a description and the action together: the cover turned
         * (411 dp). The description goes to the top of the other pane, so the action is never squeezed
         * out of view (18 Dec 2026: Indole's longer notes had pushed it off the glass).
         */
        fun shortFor(c: android.content.res.Configuration) = wideFor(c) && c.screenHeightDp < 560
    }

    /** Holds the live view and what goes under it; in a wide shape it fits them to the pane's height. */
    val stage = object : LinearLayout(a) {
        override fun onMeasure(ws: Int, hs: Int) {
            if (MeasureSpec.getMode(hs) != MeasureSpec.UNSPECIFIED) {
                var used = paddingTop + paddingBottom
                var fits: Fits? = null
                for (i in 0 until childCount) {
                    val v = getChildAt(i)
                    if (v is Fits) { fits = v; continue }
                    if (v.visibility == GONE) continue
                    measureChild(v, ws, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
                    val lp = v.layoutParams as LayoutParams
                    used += v.measuredHeight + lp.topMargin + lp.bottomMargin
                }
                fits?.maxH = (MeasureSpec.getSize(hs) - used).coerceAtLeast(a.px(120))
            }
            super.onMeasure(ws, hs)
        }
    }.apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }

    fun add(v: View, top: Int = 0, fill: Boolean = false) =
        stage.addView(v, LinearLayout.LayoutParams(if (fill) -1 else -2, -2).apply { topMargin = top; gravity = Gravity.CENTER_HORIZONTAL })

    /**
     * One column in a short window (a pop-up window, a split): if the main action would end below
     * the view at rest, the live view gives up just that much height (adaptive quality, 19 Nov 2026).
     */
    private fun keepActionInView() {
        val root = screen.root
        root.viewTreeObserver.addOnGlobalLayoutListener {
            val fits = (0 until stage.childCount).map { stage.getChildAt(it) }.firstOrNull { it is Fits } as? Fits ?: return@addOnGlobalLayoutListener
            val last = (0 until stage.childCount).map { stage.getChildAt(it) }.lastOrNull { it.visibility != View.GONE } ?: return@addOnGlobalLayoutListener
            if (root.height <= 0 || root.scrollY != 0) return@addOnGlobalLayoutListener
            val p = IntArray(2); val r = IntArray(2)
            last.getLocationInWindow(p); root.getLocationInWindow(r)
            val bars = root.rootWindowInsets?.getInsets(WindowInsets.Type.systemBars())?.bottom ?: 0
            val limit = r[1] + root.height - maxOf(root.paddingBottom, bars) - a.px(8)
            val over = p[1] + last.height - limit
            // From the live view's height as drawn (often set by the width, under its cap)
            val now = (fits as View).height
            if (over <= 0) return@addOnGlobalLayoutListener
            // The live view itself must ask: the stage's request alone measures it again from its cache (3 Dec 2026)
            if (now - over >= a.px(120)) { fits.maxH = now - over; (fits as View).requestLayout(); return@addOnGlobalLayoutListener }
            // The live view can't give enough without becoming too small: what may step aside does (3 Dec 2026)
            val step = (0 until stage.childCount).map { stage.getChildAt(it) }.firstOrNull { it is Yields && it.visibility != View.GONE }
            if (step != null) { step.visibility = View.GONE; stage.requestLayout() }
            else if (now > a.px(120)) { fits.maxH = a.px(120); (fits as View).requestLayout() }
        }
    }

    /** Call once everything is added: returns the Activity's content. */
    fun build(): View {
        if (!wide) { screen.add(stage, a.px(6)); keepActionInView(); return screen.root }
        // The panes keep clear of the bars and the camera on every side, so nothing hides under them
        val row = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Kit.GROUND)
            setOnApplyWindowInsetsListener { v, i ->
                val b = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                v.setPadding(b.left, b.top, b.right, b.bottom)
                WindowInsets.CONSUMED
            }
        }
        stage.setPadding(a.px(24), a.px(20), a.px(8), a.px(20))
        stage.gravity = Gravity.CENTER
        row.addView(stage, LinearLayout.LayoutParams(0, -1, 1f))
        row.addView(screen.root, LinearLayout.LayoutParams(0, -1, 1f))
        return row
    }

    /**
     * Records where the live view and the main action ended up, for the launch test: both must be
     * in view at rest, in every shape. Written to files/layout.json once laid out.
     */
    fun record(root: View, live: View, action: View) {
        root.viewTreeObserver.addOnScrollChangedListener { write(root, live, action) }
        root.viewTreeObserver.addOnGlobalLayoutListener(object : android.view.ViewTreeObserver.OnGlobalLayoutListener {
            override fun onGlobalLayout() { write(root, live, action) }
        })
    }

    private fun write(root: View, live: View, action: View) {
                if (live.height <= 0 || root.height <= 0) return
                fun box(v: View): String { val p = IntArray(2); v.getLocationInWindow(p); return "[${p[0]}, ${p[1]}, ${p[0] + v.width}, ${p[1] + v.height}]" }
                val inset = root.rootWindowInsets?.getInsets(WindowInsets.Type.systemBars())
                val o = IntArray(2).also { root.getLocationInWindow(it) }
                val json = "{\"wide\": $wide, \"origin\": [${o[0]}, ${o[1]}], \"view\": [${root.width}, ${root.height}], \"insets\": [${inset?.left ?: 0}, ${inset?.top ?: 0}, ${inset?.right ?: 0}, ${inset?.bottom ?: 0}], " +
                    "\"live\": ${box(live)}, \"action\": ${box(action)}, " +
                    // Where the settings are scrolled to, for the windows test's turn
                    "\"scroll\": ${root.findViewById<View>(com.cerniera.kit.R.id.kit_screen)?.scrollY ?: -1}}"
                runCatching { java.io.File(a.filesDir, "layout.json").writeText(json) }
    }
}

/**
 * Concentrato and its choices (13 Nov 2026), the same card in Solco's and Sipario's settings: the
 * switch, then, only while it is on (Giulietta), what counts as fast, how empty, how long it
 * lingers, and Show me, which plays a fast fold on the live wallpaper above.
 */
fun Activity.concentratoCard(note: String, show: () -> Unit): View {
    val a = this
    val card = Card(a)
    val more = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; visibility = if (Prefs.concentrato(a)) View.VISIBLE else View.GONE }
    card.row(Row(a, "Concentrato", note, Toggle(a, Prefs.concentrato(a)) { on ->
        Prefs.setConcentrato(a, on)
        (card.parent as? android.view.ViewGroup)?.let { android.transition.TransitionManager.beginDelayedTransition(it) }
        more.visibility = if (on) View.VISIBLE else View.GONE
    }))
    fun hairline() = more.addView(View(a).apply { setBackgroundColor(Kit.HAIRLINE) },
        LinearLayout.LayoutParams(-1, a.px(1)).apply { marginStart = a.px(18); marginEnd = a.px(18) })
    fun choice(title: String, sub: String, options: List<String>, selected: Int, picked: (Int) -> Unit) {
        hairline()
        more.addView(LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(a.px(18), a.px(14), a.px(18), a.px(16))
            addView(a.text(title, 16f, Kit.INK, 450))
            addView(a.text(sub, 13f, Kit.MUTED).apply { tag = com.cerniera.kit.SECONDARY }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = a.px(3) })
            addView(Segmented(a, options, selected, picked), LinearLayout.LayoutParams(-1, -2).apply { topMargin = a.px(12) })
        })
    }
    choice("What counts as fast", "Your hinge reads a swing in two steps: brisk folds, or only the quickest flicks.",
        Trigger.values().map { it.title }, Prefs.trigger(a).ordinal) { Prefs.setTrigger(a, Trigger.values()[it]) }
    choice("How empty", "How much of the grain falls away. In Sipario, how much of the ornament.",
        Depth.values().map { it.title }, Prefs.depth(a).ordinal) { Prefs.setDepth(a, Depth.values()[it]) }
    choice("How long it lingers", "How slowly Solco's grain fills back in.",
        Linger.values().map { it.title }, Prefs.linger(a).ordinal) { Prefs.setLinger(a, Linger.values()[it]) }
    hairline()
    more.addView(FrameLayout(a).apply {
        setPadding(a.px(18), a.px(14), a.px(18), a.px(18))
        addView(a.primary("Show me", filled = false) { show() }, FrameLayout.LayoutParams(-1, -2))
    })
    card.addView(more, LinearLayout.LayoutParams(-1, -2))
    return card
}
