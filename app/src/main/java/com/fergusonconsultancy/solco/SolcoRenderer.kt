package com.fergusonconsultancy.solco

import android.content.Context
import android.graphics.Bitmap
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import android.os.SystemClock
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.time.LocalDate
import java.util.concurrent.Executors
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Draws the wallpaper: the ground and grooves as one picture, the grain as points, the disc on top.
 * Frames are drawn only on request and only while something moves. At rest nothing is drawn,
 * which is both the look and the battery policy. Scia's water runs for as long as it is being looked at, up to
 * [Sea.LOOK] seconds from the last look, fold or touch, then slows to stillness; on charge it runs on.
 *
 * Every method runs on the GL thread; the engine reaches it through queueEvent.
 */
class SolcoRenderer(private val ctx: Context, private val wake: Runnable) : GLSurfaceView.Renderer {

    private var scene: Scene? = null
    private var w = 0
    private var h = 0
    private var finish = Finish.VISCONTI
    private var dirtyBuild = true
    private var dirtySky = true
    private var builtAt = 0L
    private var builtDay: LocalDate? = null
    private var pendingStir = 0
    private var pendingFast = false

    private var progPts = 0
    private var progTex = 0
    private val vbo = IntArray(3)
    private val tex = IntArray(7)
    private var progGlaze = 0
    /** Scia's water, worked out grain by grain on the graphics chip (see [Sea]). */
    private var progSea = 0
    /** Deserto, Orma and Sentiero: the sand that moves, seen only while it is off its place. */
    private var progSand = 0
    private var progPress = 0
    /** Smooth sand: when a new picture began to melt in over the last (0 at rest), whether a picture is up, and the cloud it was painted under. */
    private var meltAt = 0L
    private var pictured = false
    /** Smooth sand: whether the picture up is the finished one, which is the one the family's glass should see. */
    private var whole = true
    @Volatile private var builtVeil = 0f
    /** Whether Scia was in sight on the last frame, so its water sets off when you look; and whether its grain has been handed over. */
    private var seen = false
    private var seaLaid = false
    /** Notturno's planets for the current sky: x, y, width. */
    private var sparks: List<FloatArray> = emptyList()
    private var shown = true
    private var posArr = FloatArray(0)
    private var posBuf: FloatBuffer? = null
    private val quad: FloatBuffer = ByteBuffer.allocateDirect(16 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
    private var disc = FloatArray(3)
    private var discSize = 0
    private var dot = 1f

    private var failed = false
    private var reported = false

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        runCatching {
            val range = FloatArray(2); GLES20.glGetFloatv(GLES20.GL_ALIASED_POINT_SIZE_RANGE, range, 0)
            val maxTex = IntArray(1); GLES20.glGetIntegerv(GLES20.GL_MAX_TEXTURE_SIZE, maxTex, 0)
            Gpu.gpu(ctx, "${GLES20.glGetString(GLES20.GL_RENDERER)}, ${GLES20.glGetString(GLES20.GL_VERSION)}, " +
                "points ${range[0].roundToInt()} to ${range[1].roundToInt()} px, textures to ${maxTex[0]} px")
        }
        finish = Prefs.finish(ctx)
        progPts = program(PTS_V, PTS_F)
        progTex = program(TEX_V, TEX_F)
        GLES20.glGenBuffers(3, vbo, 0)
        progGlaze = program(GLAZE_V, GLAZE_F)
        progSea = program(Sea.SEA_V, PTS_F)
        progSand = program(SAND_V, PTS_F)
        progPress = program(PRESS_V, PRESS_F)
        meltAt = 0L; pictured = false
        GLES20.glGenTextures(7, tex, 0); pressedAt = 0
        discOf = null
        glowLevel = -1
        dirtyBuild = true
        dirtySky = true
        failed = false
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES20.glViewport(0, 0, width, height)
        if (width != w || height != h) dirtyBuild = true
        w = width; h = height
        dirtySky = true
    }

    /** The look changed in Settings. */
    fun rebuild() { dirtyBuild = true; failed = false }

    /** The minute changed, or the wallpaper came back into view. */
    fun refresh() {
        dirtySky = true
        val s = scene ?: return
        // Crinale: today's ridge grows through the day, and the week moves on at midnight
        if (s.style == Style.CRINALE && (LocalDate.now() != builtDay || SystemClock.elapsedRealtime() - builtAt > 15 * 60_000L)) dirtyBuild = true
        // Sentiero is raked again at midnight, and relaid as the trail grows
        if (s.style == Style.SENTIERO && LocalDate.now() != builtDay) dirtyBuild = true
        if (s.style == Style.SENTIERO && Trail.version != builtTrail && !tracking) dirtyBuild = true
        // Orma: a new day smooths the sand; new steps press new prints (relaid on the minute, never mid-step)
        if (s.style == Style.ORMA && (LocalDate.now() != builtDay || Steps.count(ctx) / 25 != builtSteps / 25)) dirtyBuild = true
        // Turno: dawn has brought the next day's pairing. Alba: if it is yet to be seen arriving, yesterday's
        // grain is not shown again while today's is made; the bare new ground waits for it to rise
        if (Turno.on(ctx)) Turno.worn(ctx).let { (ws, wf) ->
            if (ws != s.style || wf != finish) {
                dirtyBuild = true
                veil = if (visible && !preview && Alba.due(ctx, ws, wf)) wf.ground else null
            }
        }
        albaCheck = true
        // Scia: a new reading of the wind, taken up by the water as it runs; it is never laid again for it
        s.sea?.let { se -> Weather.now(ctx)?.let { if (it.at != builtWx) { builtWx = it.at; se.blow(it.wind, it.dir, atOnce = false) } } }
        // Deserto and Orma: a new reading of the weather
        if (s.style.readsWeather && s.sea == null && (Weather.now(ctx)?.at ?: 0L) != builtWx) dirtyBuild = true
        // Copertina: the sleeve's colours (or the strength) changed since the grain was coloured
        if (Copertina.read(ctx) != builtCopertina) { dirtyBuild = true; dirtySky = true }
    }

    fun stir(dir: Int, fast: Boolean) { pendingStir = dir; pendingFast = fast }

    /** The display's rotation, set by the engine before a new size arrives, so a turned screen lays out the right way. */
    @Volatile var rotation = 0

    private val feel by lazy { Feel(ctx, home = true) }

    /** Sentiero: whether a finger is down, where it was last kept, and whether it has become a swipe. */
    private var tracking = false
    private var swiped = false
    private var lastTx = 0f
    private var lastTy = 0f

    fun touch(x: Float, y: Float, down: Boolean) {
        val s = scene
        // Quiete: the grain gives no answer, but Sentiero still keeps the day's touches, laid on the minute
        if (!quiet) { s?.touch(x, y, down); s?.furrow?.let { feel.touch(x, y, down, it.feel()) } }
        // Sentiero keeps where the finger went down, and a swipe's path every 16 dp
        if (s == null || s.style != Style.SENTIERO || !down) { tracking = false; return }
        val f = s.glassFrac(x, y)
        if (!tracking) {
            tracking = true; swiped = false; lastTx = x; lastTy = y
            Trail.add(ctx, s.cover, f[0], f[1], 0)
            return
        }
        if (kotlin.math.hypot(x - lastTx, y - lastTy) >= 16f * s.dp) {
            if (!swiped) { Trail.becomeStroke(s.cover); swiped = true }
            Trail.add(ctx, s.cover, f[0], f[1], 2)
            lastTx = x; lastTy = y
        }
    }

    @Volatile private var builtLevel = -1f

    /** Quiete (31 Dec 2026): nothing on the wallpaper is to move. */
    @Volatile private var quiet = false

    /** Quiete begins or ends. What is moving comes to rest by its own motion; afterwards nothing sets off. */
    fun hush(on: Boolean) {
        if (on == quiet) return
        quiet = on
        scene?.let { calm(it) }
    }

    /** Brings [s] into line with [quiet]: the finger let go, the swell and the water left to settle, or set going again. */
    private fun calm(s: Scene) {
        val chg = Power.read(ctx).second && !quiet
        s.charging = chg
        if (s.style == Style.MAREA) s.breathing = chg
        if (quiet) { s.touch(0f, 0f, false); s.sea?.hush() }
        else if (visible) s.sea?.wake(Sea.LOOK)
    }

    /**
     * The battery changed: Marea refills when the level moves a whole percent, and breathes only on
     * charge.
     */
    fun power(level: Float, charging: Boolean) {
        val s = scene ?: return
        when (s.style) {
            Style.MAREA -> {
                if (kotlin.math.abs(level - builtLevel) >= .01f) dirtyBuild = true
                s.breathing = charging && !quiet
            }
            // On charge the water never stops
            Style.SCIA -> s.charging = charging && !quiet
            else -> {}
        }
    }

    /** Whether the wallpaper is in view (set by the engine): Alba rises only where it can be seen. */
    @Volatile var visible = false

    /** Alba: look whether today's pairing is yet to be seen arriving, once the scene for it is in. */
    private var albaCheck = true
    /** Alba: the new finish's ground, shown bare while today's grain is made (null: draw as usual). */
    private var veil: Int? = null

    /** Whether the phone is locked, or this is the system's preview: the family's still is taken at neither. */
    @Volatile var locked = false
    @Volatile var preview = false
    fun locked(v: Boolean) {
        locked = v
    }

    /** What the last build was laid from: the weather reading and Sentiero's trail. */
    @Volatile private var builtWx = 0L
    @Volatile private var builtTrail = -1
    @Volatile private var builtSteps = -1

    /** Everything a look needs, made away from the GL thread so the first frame never waits for it. */
    private class Prepared(val w: Int, val h: Int, val scene: Scene, val finish: Finish, val cols: FloatArray, val back: Bitmap, val ms: Long,
        /** Smooth sand: false for a rough or an earlier picture, which the finished one will melt in over. */
        val whole: Boolean = true)

    /** Smooth sand: the finished picture for a scene already up. */
    private class Picture(val scene: Scene, val back: Bitmap, val cols: FloatArray)
    @Volatile private var picture: Picture? = null

    /**
     * Smooth sand: the last picture painted for each screen, kept so that an unfold meets the scene and not bare ground,
     * and painted again only once the sky or the day's marks have moved on.
     */
    private class Kept(val back: Bitmap, val land: Land, val finish: Finish, val sleeve: String, val veil: Float, val marks: String)

    private val worker = Executors.newSingleThreadExecutor()
    @Volatile private var ready: Prepared? = null
    @Volatile private var building = false

    /**
     * Starts building the look for the current size on a worker thread. Android holds the system's
     * thread until the first frame is drawn, so the GL thread shows the plain ground at once and
     * the grain arrives when it is ready, a fraction of a second later.
     */
    private fun startBuild() {
        if (w <= 0 || h <= 0 || building) return
        building = true
        dirtyBuild = false
        val bw = w; val bh = h
        worker.execute {
            try {
                val t0 = SystemClock.elapsedRealtime()
                val style = Prefs.style(ctx)
                val f = Prefs.finish(ctx)
                val dp = ctx.resources.displayMetrics.density
                val (lvl, chg) = Power.read(ctx)
                builtLevel = lvl
                val wx = if (style.readsWeather) Weather.now(ctx) else null
                builtWx = wx?.at ?: 0L
                builtTrail = Trail.version
                builtSteps = if (style == Style.ORMA) Steps.count(ctx) else -1
                builtCopertina = Copertina.read(ctx)
                val sky = if (style.smooth || style == Style.SCIA || style == Style.CRINALE) Sky.now(Prefs.notturno(ctx)) else null
                fun lay(k: Int) = scene(ctx, bw, bh, k, style, lvl, chg && !quiet, rotation, sky, wx)
                val sc = lay(1)
                sc.land?.let { paintLand(sc, it, f, sky!!, t0) { lay(3) }; return@execute }
                val back = Backdrop.paint(sc, f)
                val cols = FloatArray(sc.n * 4)
                for (i in 0 until sc.n) {
                    val c = Copertina.grain(f, sc.col[i].toInt())
                    cols[4 * i] = ((c shr 16) and 0xFF) / 255f
                    cols[4 * i + 1] = ((c shr 8) and 0xFF) / 255f
                    cols[4 * i + 2] = (c and 0xFF) / 255f
                    cols[4 * i + 3] = sc.hash[i]
                }
                ready = Prepared(bw, bh, sc, f, cols, back, SystemClock.elapsedRealtime() - t0)
            } catch (t: Throwable) {
                Gpu.failed(ctx, "Building the wallpaper (${bw}x$bh)", t)
                Gpu.glError(ctx, "Build failed: $t")
                Log.e(TAG, "build failed", t)
            } finally {
                building = false
                wake.run()
            }
        }
    }

    /** The loose grains' colours, and the share of them each one is (Concentrato). */
    private fun sandCols(s: Scene, ld: Land): FloatArray {
        val cols = FloatArray(s.n * 4)
        for (i in 0 until s.n) {
            val c = ld.palette[s.tone[i].toInt()]
            cols[4 * i] = ((c shr 16) and 0xFF) / 255f; cols[4 * i + 1] = ((c shr 8) and 0xFF) / 255f; cols[4 * i + 2] = (c and 0xFF) / 255f
            cols[4 * i + 3] = s.hash[i]
        }
        return cols
    }

    /**
     * Smooth sand, on the worker. A whole painting takes a moment, so where nothing of this scene is up yet the scene goes up
     * at once over the last picture painted for this screen, or a rough one a third of the size; the sun, the planets
     * and the fold are all there from the first, and the finished picture melts in behind them.
     */
    private fun paintLand(sc: Scene, ld: Land, f: Finish, sky: SkyState, t0: Long, small: () -> Scene) {
        val veil = Velatura.veil(ctx)
        val sleeve = builtCopertina
        val marks = marks(sc.style, builtTrail, builtSteps, builtWx)
        val key = sc.w.toLong() shl 32 or sc.h.toLong()
        val kept = synchronized(album) { album[key] }?.takeIf { it.land.style == sc.style && it.finish == f && it.sleeve == sleeve }
        val fresh = kept != null && kept.marks == marks && !kept.land.stale(sky, veil, kept.veil)
        builtVeil = if (fresh) kept!!.veil else veil
        val up = scene?.let { it.land != null && it.style == sc.style && it.w == sc.w && it.h == sc.h } == true && finish == f
        fun took() = SystemClock.elapsedRealtime() - t0
        if (fresh || !up) {
            // What the finger needs to know of a kept picture was worked out when it was painted
            if (kept != null) ld.even = kept.land.even
            val first = kept?.back ?: small().let { Backdrop.land(it.land!!, f, veil, true) { false } }
            Backdrop.dress(sc, f, first, true)
            Log.d(TAG, "${if (fresh) "the kept picture, still true" else if (kept != null) "the kept picture first" else "a rough picture first"}, ${took()} ms")
            ready = Prepared(sc.w, sc.h, sc, f, sandCols(sc, ld), first, took(), whole = fresh)
            if (fresh) return
            wake.run()
        }
        val gone = { w != sc.w || h != sc.h }
        val back = Backdrop.land(ld, f, veil, true, gone)
        if (gone()) return // the screen changed while it was being painted
        synchronized(album) { album[key] = Kept(back, ld, f, sleeve, veil, marks) }
        Backdrop.dress(sc, f, back, true)
        val cols = sandCols(sc, ld)
        if (up) ready = Prepared(sc.w, sc.h, sc, f, cols, back, took()) else picture = Picture(sc, back, cols)
        Log.d(TAG, "painted ${sc.style.name} ${f.name} ${sc.w}x${sc.h} in ${took()} ms")
    }

    /** On the GL thread: the finished picture for the scene that is up, melting in over the first. */
    private fun finishPicture(p: Picture) {
        picture = null
        if (scene !== p.scene) return
        melt(p.back)
        val cb = ByteBuffer.allocateDirect(p.cols.size.coerceAtLeast(1) * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        cb.put(p.cols).position(0)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vbo[1])
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, p.cols.size * 4, cb, GLES20.GL_STATIC_DRAW)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        whole = true
        stillDue = true
    }

    /** Puts [b] up, melting in over the picture there now where that can be seen. */
    private fun melt(b: Bitmap) {
        if (visible && !quiet) { val t = tex[0]; tex[0] = tex[5]; tex[5] = t; meltAt = SystemClock.uptimeMillis() }
        else if (meltAt > 0L) { meltAt = 0L; release(tex[5]) }
        upload(tex[0], b)
    }

    /** On the GL thread: hand a finished build to the GPU. */
    private fun install(p: Prepared) {
        ready = null
        if (p.w != w || p.h != h) { if (p.scene.land == null) p.back.recycle(); dirtyBuild = true; return }   // the screen changed meanwhile
        val s = p.scene
        finish = p.finish
        dot = max(1f, (s.dp * 1.05f).roundToInt().toFloat())
        val cb = ByteBuffer.allocateDirect(p.cols.size.coerceAtLeast(1) * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        cb.put(p.cols).position(0)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vbo[1])
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, p.cols.size * 4, cb, GLES20.GL_STATIC_DRAW)
        posArr = FloatArray(s.n * 2)
        posBuf = ByteBuffer.allocateDirect(posArr.size.coerceAtLeast(1) * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vbo[0])
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, posArr.size * 4, null, GLES20.GL_DYNAMIC_DRAW)
        if (s.land != null) {
            // Where each grain belongs: the chip shows it only by how far it is from there
            val home = ByteBuffer.allocateDirect(s.n.coerceAtLeast(1) * 8).order(ByteOrder.nativeOrder()).asFloatBuffer()
            for (i in 0 until s.n) { home.put(s.hx[i]); home.put(s.hy[i]) }
            home.position(0)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vbo[2])
            GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, s.n * 8, home, GLES20.GL_STATIC_DRAW)
        }
        s.sea?.let { se ->
            // The places the sea's grains hold at rest, from which the chip works out where each one floats
            val home = ByteBuffer.allocateDirect(s.n * 8).order(ByteOrder.nativeOrder()).asFloatBuffer()
            for (i in 0 until s.n) { home.put(s.hx[i]); home.put(s.hy[i]) }
            home.position(0)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vbo[2])
            GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, s.n * 8, home, GLES20.GL_STATIC_DRAW)
            if (visible && !quiet) se.wake(Sea.LOOK)
        }
        seaLaid = false
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        // Smooth sand: the sky has moved on, or the day's marks have, and the new picture melts in over the last
        val over = s.land != null && pictured && scene?.let { it.land != null && it.style == s.style && it.w == s.w && it.h == s.h } == true
        if (over) melt(p.back) else {
            if (meltAt > 0L) { meltAt = 0L; release(tex[5]) }
            upload(tex[0], p.back)
        }
        pictured = s.land != null
        whole = p.whole
        if (s.land == null) p.back.recycle() // smooth sand's is kept for the next time this screen opens
        // Quiete may have begun or ended while the grain was being made
        calm(s)
        // A stir asked for while the grain was being made applies to the new grain
        scene = s
        builtAt = SystemClock.elapsedRealtime()
        builtDay = LocalDate.now()
        dirtySky = true
        reported = false
        lastBuildMs = p.ms
        stillDue = true
        veil = null
        albaCheck = true
        Log.d(TAG, "built ${s.style.name} ${finish.name} ${w}x$h, ${s.n} grains in ${p.ms} ms, cover=${s.cover}")
    }

    private var lastBuildMs = 0L
    /** A scene was just installed: save a new still on the next frame. */
    private var stillDue = true

    /** The sleeve the grain was last coloured for ("" for the finish's own). */
    @Volatile private var builtCopertina = ""

    /** Sveglia's dawn glow, repainted only when its level moves a fortieth (40 steps over the dawn). */
    private var glowLevel = -1

    private fun drawGlow(s: Scene) {
        val q = DawnGlow.now()
        if (q < 0f) { glowLevel = -1; return }
        val level = (q * 40).toInt()
        if (level != glowLevel) {
            val b = DawnGlow.paint(w, h, s.cx, s.cy, s.r, q)
            upload(tex[2], b); b.recycle()
            glowLevel = level
        }
        drawQuad(tex[2], 0f, 0f, w.toFloat(), h.toFloat())
    }

    // ---- Velatura: the glaze over the sun and moon (24 Dec 2026) ----
    /** The cloud the disc is painted under, and which disc it is (the finish, sun or moon, and whether it is up); null before the first. */
    private var discVeil = 0f
    private var discOf: Triple<Finish, Boolean, Boolean>? = null
    /** Whether the light is the sun: Scia's wake is its colour. */
    private var lightDay = true
    /** When the glaze set out to change (0 at rest), and the size of the disc it left. */
    private var glazeAt = 0L
    private var wasSize = 0
    private var wasVeil = 0f

    private fun paintSky() {
        val s = scene ?: return
        val sky = Sky.now(Prefs.notturno(ctx))
        // Deserto, Orma and Sentiero: painted again once the light has moved, the cloud has changed, or night falls or lifts
        if (s.land?.stale(sky, Velatura.veil(ctx), builtVeil) == true) dirtyBuild = true
        // Crinale: relit from the other side at noon, and the stars come and go with the night. Scia: the wake crosses over
        if ((s.style == Style.CRINALE || s.style == Style.SCIA) && ((sky.minutes < 720) != s.litMorning || !sky.day != s.atNight)) dirtyBuild = true
        disc = s.disc(sky)
        s.shine(sky)
        lightDay = sky.day
        // A disc of grain lies on whole pixels, so its grains are as sharp as the rest
        if (s.style.sandDisc) { disc[0] = disc[0].roundToInt().toFloat(); disc[1] = disc[1].roundToInt().toFloat() }
        shown = sky.shown
        val v = Velatura.veil(ctx)
        // Velatura: the cloud has thickened or thinned over the same sun or moon, in sight: the disc as it was
        // is kept, and the glaze glides from it to the new one
        val of = Triple(finish, sky.day, shown)
        if (visible && !quiet && of == discOf && kotlin.math.abs(v - discVeil) >= .02f) {
            val t = tex[1]; tex[1] = tex[4]; tex[4] = t
            wasSize = discSize
            wasVeil = discVeil
            glazeAt = SystemClock.uptimeMillis()
            Log.i(TAG, "Velatura: cloud ${(discVeil * 100).roundToInt()}% to ${(v * 100).roundToInt()}% over the ${if (sky.day) "sun" else "moon"}")
            discVeil = v
        } else if (of != discOf || glazeAt == 0L) { glazeAt = 0L; discVeil = v }
        discOf = of
        val bmp = DiscPainter.paint(finish, sky, Prefs.luna(ctx), disc[2], s.dp, tint = true, veil = discVeil, sand = s.style.sandDisc)
        discSize = bmp.width
        upload(tex[1], bmp)
        bmp.recycle()
        sparks = sky.sparks.map { s.spark(it, sky) }
        if (sparks.isNotEmpty()) SparkPainter.paint(finish).let { upload(tex[3], it); it.recycle() }
        dirtySky = false
    }

    override fun onDrawFrame(gl: GL10?) {
        if (failed) { clearToGround(); return }
        try {
            frame()
        } catch (t: Throwable) {
            // Never take the process down: record what failed and show the plain ground instead
            failed = true
            Gpu.failed(ctx, "Drawing the wallpaper (${w}x$h)", t)
            Gpu.glError(ctx, t.toString())
            Log.e(TAG, "frame failed", t)
            clearToGround()
        }
    }

    private fun clearToGround() = clearTo(finish.ground)

    private fun clearTo(g: Int) {
        GLES20.glClearColor(((g shr 16) and 0xFF) / 255f, ((g shr 8) and 0xFF) / 255f, (g and 0xFF) / 255f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
    }

    private fun frame() {
        // Smooth sand: a fold already running is let finish before the scene beneath it is changed
        ready?.let { p -> if (!(p.whole && p.scene.land != null && scene?.let { it.style == p.scene.style && it.w == w && it.h == h && (it.folding || it.rising) } == true)) install(p) }
        picture?.let { finishPicture(it) }
        if (dirtyBuild) startBuild()
        veil?.let { if (dirtyBuild || building || ready != null) { clearTo(it); return } }
        val s = scene?.takeIf { it.w == w && it.h == h } ?: run { clearToGround(); return }
        if (dirtySky) paintSky()
        val now = SystemClock.uptimeMillis()
        // Alba: the day's first sight of Turno's new pairing, which rises out of the crease
        if (albaCheck && visible && !dirtyBuild && !building && ready == null) {
            albaCheck = false
            if (!preview && Alba.due(ctx, s.style, finish)) {
                // Quiete: the day's pairing is simply there, and has been seen
                if (!quiet) s.rise(now)
                Alba.seen(ctx)
                Log.d(TAG, "Alba: ${s.style.name} ${finish.name} " + if (quiet) "is there, in stillness" else "rises out of the crease")
            }
            veil = null
        }
        if (pendingStir != 0) {
            if (quiet) Log.i(TAG, "Quiete: the fold passes in stillness")
            else s.stir(pendingStir, pendingFast, Prefs.concentrato(ctx), now, Prefs.depth(ctx).grain, Prefs.linger(ctx).decay)
            pendingStir = 0
        }
        // Scia: the water sets off when it comes into sight
        if (visible && !seen && !quiet) s.sea?.wake(Sea.LOOK)
        seen = visible
        val rose = s.rising
        val moving = s.step(now)
        // Alba: the grooves and the sun come up from the bare ground as the grain rises
        val up = s.risen
        // Concentrato on smooth sand: the scene falls towards the dark and fills back in
        val held = if (s.land != null) up * (1f - SAND_FALL * s.empty) else up
        val melt = if (meltAt > 0L) ((now - meltAt) / MELT).coerceIn(0f, 1f) else 1f
        if (meltAt > 0L && melt >= 1f) { meltAt = 0L; release(tex[5]); stillDue = true }

        if (held < 1f) {
            clearToGround()
            GLES20.glEnable(GLES20.GL_BLEND)
            GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
            drawQuad(tex[0], 0f, 0f, w.toFloat(), h.toFloat(), held)
        } else if (melt < 1f) {
            GLES20.glDisable(GLES20.GL_BLEND)
            drawQuad(tex[5], 0f, 0f, w.toFloat(), h.toFloat())
            GLES20.glEnable(GLES20.GL_BLEND)
            GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
            drawQuad(tex[0], 0f, 0f, w.toFloat(), h.toFloat(), melt * melt * (3f - 2f * melt))
        } else {
            GLES20.glDisable(GLES20.GL_BLEND)
            drawQuad(tex[0], 0f, 0f, w.toFloat(), h.toFloat())
        }

        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        val pb = posBuf
        if (s.land != null) {
            s.furrow?.let { if (it.live) drawFurrow(it, held) }
            // At rest the surface is whole and there is nothing to draw
            if (moving && s.adrift && pb != null && s.n > 0) { s.positions(posArr); pb.position(0); pb.put(posArr, 0, s.n * 2); pb.position(0); drawSand(s, pb) }
        } else if (s.n > 0 && pb != null) {
            val se = s.sea
            // Scia's grain is handed over once: from then on the chip moves it, and only the dawn's arrival needs it again
            val hand = se == null || !seaLaid || rose
            if (hand) { s.positions(posArr); pb.position(0); pb.put(posArr, 0, s.n * 2); pb.position(0) }
            seaLaid = true
            GLES20.glUseProgram(progPts)
            val aPos = GLES20.glGetAttribLocation(progPts, "aPos")
            val aCol = GLES20.glGetAttribLocation(progPts, "aCol")
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vbo[0])
            if (hand) GLES20.glBufferSubData(GLES20.GL_ARRAY_BUFFER, 0, s.n * 8, pb)
            GLES20.glEnableVertexAttribArray(aPos)
            GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 0, 0)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vbo[1])
            GLES20.glEnableVertexAttribArray(aCol)
            GLES20.glVertexAttribPointer(aCol, 4, GLES20.GL_FLOAT, false, 0, 0)
            GLES20.glUniform2f(GLES20.glGetUniformLocation(progPts, "uRes"), w.toFloat(), h.toFloat())
            GLES20.glUniform1f(GLES20.glGetUniformLocation(progPts, "uSize"), dot)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(progPts, "uEmpty"), s.empty)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(progPts, "uAlpha"), finish.grainA)
            GLES20.glDrawArrays(GLES20.GL_POINTS, 0, se?.from ?: s.n)
            GLES20.glDisableVertexAttribArray(aPos)
            GLES20.glDisableVertexAttribArray(aCol)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
            if (se != null) {
                // The wake thins and greys as the glaze glides over its light
                val k = if (glazeAt > 0L) VelaturaRules.ease((now - glazeAt).toFloat() / Velatura.GLIDE) else 1f
                se.veil = wasVeil * (1f - k) + discVeil * k
                drawSea(s, se, up)
            }
        }
        // Sveglia's dawn, when its alarm screen is see-through over Solco: over the grain, under the sun
        drawGlow(s)
        val gliding = glazeAt > 0L && now - glazeAt < Velatura.GLIDE
        if (glazeAt > 0L && !gliding) { glazeAt = 0L; stillDue = true }   // the family's glass sees the sky as it now is
        if (shown && gliding) drawGlaze(VelaturaRules.ease((now - glazeAt).toFloat() / Velatura.GLIDE), up)
        else if (shown) { val half = discSize / 2f; drawQuad(tex[1], disc[0] - half, disc[1] - half, disc[0] + half, disc[1] + half, up) }
        // The planets fade under the same cloud, over the same glide
        val clear = VelaturaRules.spark(discVeil)
        val seen = if (!gliding) clear else VelaturaRules.spark(wasVeil).let { it + (clear - it) * VelaturaRules.ease((now - glazeAt).toFloat() / Velatura.GLIDE) }
        for (p in sparks) { val hw = p[2] / 2f; drawQuad(tex[3], p[0] - hw, p[1] - hw, p[0] + hw, p[1] + hw, up * seen) }

        // A still for the family's glass (27 Nov 2026): after a build, then now and then; never while locked
        if (!locked && !preview && !dirtyBuild && !building && !s.rising && !s.folding && !gliding && meltAt == 0L && whole && !(s.land != null && moving) && (stillDue || s.sea?.pace.let { it == null || it == 0f })) {
            runCatching { Still.maybe(ctx, w, h, s.cover, fresh = stillDue) }.onFailure { Log.w(TAG, "still", it) }
            stillDue = false
        }
        if (!reported) {
            reported = true
            val err = GLES20.glGetError()
            if (err != GLES20.GL_NO_ERROR) Gpu.glError(ctx, "GL error 0x${Integer.toHexString(err)} on the first frame, ${w}x$h")
            Gpu.drew(ctx, s.cover, "${w}x$h, ${s.n} grains, built in $lastBuildMs ms")
        }
        if (moving || gliding || meltAt > 0L) wake.run()
    }

    /** The sand that is moving, over the smooth surface it came from. */
    private fun drawSand(s: Scene, pb: FloatBuffer) {
        GLES20.glUseProgram(progSand)
        fun u(n: String) = GLES20.glGetUniformLocation(progSand, n)
        val aHome = GLES20.glGetAttribLocation(progSand, "aHome")
        val aPos = GLES20.glGetAttribLocation(progSand, "aPos")
        val aCol = GLES20.glGetAttribLocation(progSand, "aCol")
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vbo[0])
        GLES20.glBufferSubData(GLES20.GL_ARRAY_BUFFER, 0, s.n * 8, pb)
        for ((a, b, n) in listOf(Triple(aHome, vbo[2], 2), Triple(aPos, vbo[0], 2), Triple(aCol, vbo[1], 4))) {
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, b)
            GLES20.glEnableVertexAttribArray(a)
            GLES20.glVertexAttribPointer(a, n, GLES20.GL_FLOAT, false, 0, 0)
        }
        GLES20.glUniform2f(u("uRes"), w.toFloat(), h.toFloat())
        GLES20.glUniform1f(u("uSize"), max(1f, (s.dp * .8f).roundToInt().toFloat()))
        GLES20.glUniform1f(u("uEmpty"), s.empty)
        GLES20.glUniform1f(u("uDp"), s.dp)
        GLES20.glDrawArrays(GLES20.GL_POINTS, 0, s.n)
        for (a in intArrayOf(aHome, aPos, aCol)) GLES20.glDisableVertexAttribArray(a)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
    }

    /** A finger's furrow: where each grain under it went, and how the light falls there now, handed over each frame it is there. */
    private var pressed: Bitmap? = null
    private var relief = IntArray(0)
    /** The size of the furrow's texture as last made, 0 before the first. */
    private var pressedAt = 0
    private fun drawFurrow(fu: Furrow, alpha: Float) {
        val b = pressed?.takeIf { it.width == fu.cols && it.height == fu.rows } ?: run {
            pressed?.recycle(); pressedAt = 0; relief = IntArray(fu.cols * fu.rows)
            Bitmap.createBitmap(fu.cols, fu.rows, Bitmap.Config.ARGB_8888).also { pressed = it }
        }
        fu.field(relief)
        b.setPixels(relief, 0, fu.cols, 0, 0, fu.cols, fu.rows)
        if (pressedAt != relief.size) { upload(tex[6], b); pressedAt = relief.size }
        else { GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex[6]); GLUtils.texSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, b) }
        val x0 = fu.left; val y0 = fu.top; val x1 = fu.right; val y1 = fu.bottom
        quad.position(0)
        quad.put(floatArrayOf(x0, y0, x0 / w, y0 / h, x1, y0, x1 / w, y0 / h, x0, y1, x0 / w, y1 / h, x1, y1, x1 / w, y1 / h))
        GLES20.glUseProgram(progPress)
        fun u(n: String) = GLES20.glGetUniformLocation(progPress, n)
        val aPos = GLES20.glGetAttribLocation(progPress, "aPos")
        val aUv = GLES20.glGetAttribLocation(progPress, "aUv")
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        quad.position(0)
        GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 16, quad)
        quad.position(2)
        GLES20.glVertexAttribPointer(aUv, 2, GLES20.GL_FLOAT, false, 16, quad)
        GLES20.glEnableVertexAttribArray(aPos)
        GLES20.glEnableVertexAttribArray(aUv)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex[6])
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex[0])
        GLES20.glUniform1i(u("uSand"), 0)
        GLES20.glUniform1i(u("uPress"), 1)
        GLES20.glUniform2f(u("uRes"), w.toFloat(), h.toFloat())
        GLES20.glUniform2f(u("uSpan"), fu.cols * fu.cell, fu.rows * fu.cell)
        GLES20.glUniform2f(u("uReach"), fu.reach / w, fu.reach / h)
        GLES20.glUniform1f(u("uA"), alpha)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(aPos)
        GLES20.glDisableVertexAttribArray(aUv)
    }

    /** Gives back a picture's memory. */
    private fun release(t: Int) {
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, t)
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, 1, 1, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
    }

    /** Scia's water: the numbers this frame's sea is made of, and one call; the chip does the rest. */
    private fun drawSea(s: Scene, se: Sea, up: Float) {
        GLES20.glUseProgram(progSea)
        fun u(n: String) = GLES20.glGetUniformLocation(progSea, n)
        val aHome = GLES20.glGetAttribLocation(progSea, "aHome")
        val aPos = GLES20.glGetAttribLocation(progSea, "aPos")
        val aCol = GLES20.glGetAttribLocation(progSea, "aCol")
        for ((a, b, n) in listOf(Triple(aHome, vbo[2], 2), Triple(aPos, vbo[0], 2), Triple(aCol, vbo[1], 4))) {
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, b)
            GLES20.glEnableVertexAttribArray(a)
            GLES20.glVertexAttribPointer(a, n, GLES20.GL_FLOAT, false, 0, 0)
        }
        GLES20.glUniform2f(u("uRes"), w.toFloat(), h.toFloat())
        GLES20.glUniform1f(u("uSize"), dot)
        GLES20.glUniform1f(u("uEmpty"), s.empty)
        GLES20.glUniform1f(u("uAlpha"), finish.grainA)
        GLES20.glUniform1f(u("uUp"), up)
        GLES20.glUniform1f(u("uDp"), s.dp)
        GLES20.glUniform1f(u("uFar"), se.horizon + 2.4f * s.dp)
        GLES20.glUniform4f(u("uView"), se.horizon, se.f, se.cx, Sea.EYE)
        GLES20.glUniform4f(u("uSun"), (se.lightX - se.cx) / se.f, ((se.horizon - se.lightY) / se.f).coerceAtLeast(.004f), se.tight(), se.glint())
        GLES20.glUniform4f(u("uTone"), se.face(), if (se.lightX > se.cx) .8f else -.8f, 0f, 0f)
        val c = DiscPainter.light(finish, lightDay, se.veil, tint = true)
        GLES20.glUniform3f(u("uLight"), ((c shr 16) and 0xFF) / 255f, ((c shr 8) and 0xFF) / 255f, (c and 0xFF) / 255f)
        for (q in 0 until Sea.WAVES) { wave[4 * q] = se.dirX[q]; wave[4 * q + 1] = se.dirZ[q]; wave[4 * q + 2] = Sea.K[q]; wave[4 * q + 3] = se.slope[q] }
        GLES20.glUniform4fv(u("uWave"), Sea.WAVES, wave, 0)
        GLES20.glUniform1fv(u("uRun"), Sea.WAVES, se.run, 0)
        // A swell that has gone still holds its place, with no height
        for (j in se.swellN until Sea.MOST) { se.swellA[4 * j + 3] = 1f; se.swellB[4 * j + 2] = 0f }
        GLES20.glUniform4fv(u("uSwellA"), Sea.MOST, se.swellA, 0)
        GLES20.glUniform4fv(u("uSwellB"), Sea.MOST, se.swellB, 0)
        GLES20.glDrawArrays(GLES20.GL_POINTS, se.from, se.to - se.from)
        for (a in intArrayOf(aHome, aPos, aCol)) GLES20.glDisableVertexAttribArray(a)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
    }
    private val wave = FloatArray(Sea.WAVES * 4)

    /** The disc [k] of the way from the one it was (tex 4) to the one it is (tex 1), mixed as one picture. */
    private fun drawGlaze(k: Float, alpha: Float) {
        val size = max(discSize, wasSize).toFloat()
        val x0 = disc[0] - size / 2f; val y0 = disc[1] - size / 2f
        quad.position(0)
        quad.put(floatArrayOf(x0, y0, 0f, 0f, x0 + size, y0, 1f, 0f, x0, y0 + size, 0f, 1f, x0 + size, y0 + size, 1f, 1f))
        GLES20.glUseProgram(progGlaze)
        fun u(n: String) = GLES20.glGetUniformLocation(progGlaze, n)
        val aPos = GLES20.glGetAttribLocation(progGlaze, "aPos")
        val aUv = GLES20.glGetAttribLocation(progGlaze, "aUv")
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        quad.position(0)
        GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 16, quad)
        quad.position(2)
        GLES20.glVertexAttribPointer(aUv, 2, GLES20.GL_FLOAT, false, 16, quad)
        GLES20.glEnableVertexAttribArray(aPos)
        GLES20.glEnableVertexAttribArray(aUv)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex[4])
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex[1])
        GLES20.glUniform1i(u("uIs"), 0)
        GLES20.glUniform1i(u("uWas"), 1)
        GLES20.glUniform1f(u("uK"), k)
        GLES20.glUniform1f(u("uA"), alpha)
        GLES20.glUniform2f(u("uScale"), size / discSize.coerceAtLeast(1), size / wasSize.coerceAtLeast(1))
        GLES20.glUniform2f(u("uRes"), w.toFloat(), h.toFloat())
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(aPos)
        GLES20.glDisableVertexAttribArray(aUv)
    }

    private fun drawQuad(t: Int, x0: Float, y0: Float, x1: Float, y1: Float, alpha: Float = 1f) {
        quad.position(0)
        quad.put(floatArrayOf(x0, y0, 0f, 0f, x1, y0, 1f, 0f, x0, y1, 0f, 1f, x1, y1, 1f, 1f))
        GLES20.glUseProgram(progTex)
        val aPos = GLES20.glGetAttribLocation(progTex, "aPos")
        val aUv = GLES20.glGetAttribLocation(progTex, "aUv")
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        quad.position(0)
        GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 16, quad)
        quad.position(2)
        GLES20.glVertexAttribPointer(aUv, 2, GLES20.GL_FLOAT, false, 16, quad)
        GLES20.glEnableVertexAttribArray(aPos)
        GLES20.glEnableVertexAttribArray(aUv)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, t)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(progTex, "uTex"), 0)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(progTex, "uA"), alpha)
        GLES20.glUniform2f(GLES20.glGetUniformLocation(progTex, "uRes"), w.toFloat(), h.toFloat())
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(aPos)
        GLES20.glDisableVertexAttribArray(aUv)
    }

    private fun upload(t: Int, b: Bitmap) {
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, t)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, b, 0)
    }

    private fun program(vs: String, fs: String): Int {
        fun shader(type: Int, src: String): Int {
            val s = GLES20.glCreateShader(type)
            GLES20.glShaderSource(s, src)
            GLES20.glCompileShader(s)
            val ok = IntArray(1)
            GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0)
            if (ok[0] == 0) { val log = GLES20.glGetShaderInfoLog(s); Log.e(TAG, "shader: $log"); Gpu.glError(ctx, "Shader did not compile: $log") }
            return s
        }
        val p = GLES20.glCreateProgram()
        GLES20.glAttachShader(p, shader(GLES20.GL_VERTEX_SHADER, vs))
        GLES20.glAttachShader(p, shader(GLES20.GL_FRAGMENT_SHADER, fs))
        GLES20.glLinkProgram(p)
        val ok = IntArray(1)
        GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, ok, 0)
        if (ok[0] == 0) { val log = GLES20.glGetProgramInfoLog(p); Log.e(TAG, "link: $log"); Gpu.glError(ctx, "Program did not link: $log") }
        return p
    }

    companion object {
        const val TAG = "Solco"
        private val album = HashMap<Long, Kept>()

        private fun marks(style: Style, trail: Int, steps: Int, wx: Long) = "${LocalDate.now()}|${if (style == Style.SENTIERO) trail else 0}|$steps|$wx"

        /** A style laid out for a screen [bw] by [bh], or for one [k] times smaller. */
        private fun scene(ctx: Context, bw: Int, bh: Int, k: Int, style: Style, level: Float, charging: Boolean, rotation: Int, sky: SkyState?, wx: Wx?): Scene {
            val dp = ctx.resources.displayMetrics.density
            return Scene(bw / k, bh / k, dp / k, style, level = level, charging = charging, rotation = rotation,
                week = if (style == Style.CRINALE) Growth.week(ctx) else emptyArray(), weekNow = Ridges.now(),
                sky = sky,
                weather = wx,
                trail = if (style == Style.SENTIERO) Trail.points(ctx, FoldWatch.tall(bw, bh)) else FloatArray(0),
                walk = if (style == Style.ORMA) Steps.today(ctx) else FloatArray(0), walkNow = Steps.nowMinute(), walkDay = LocalDate.now().toEpochDay(),
                gusts = if (style == Style.ORMA) Gusts.today(ctx) else FloatArray(0))
        }

        private val warmer = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "solco-warm").apply { priority = Thread.MIN_PRIORITY; isDaemon = true } }
        @Volatile private var warming = 0

        /**
         * Smooth sand chosen in Settings is painted for the whole screen while it is being looked at, so that the
         * system's preview, and the way home, open on the finished picture. Only the last choice made is painted.
         */
        fun warm(c: Context, rotation: Int) {
            val ctx = c.applicationContext
            val b = (c.getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager).maximumWindowMetrics.bounds
            val bw = b.width(); val bh = b.height(); val mine = ++warming
            warmer.schedule({
                runCatching {
                    val style = Prefs.style(ctx)
                    if (mine != warming || !style.smooth || bw <= 0 || bh <= 0) return@runCatching
                    val t0 = SystemClock.elapsedRealtime()
                    val f = Prefs.finish(ctx); val sleeve = Copertina.read(ctx); val veil = Velatura.veil(ctx)
                    val wx = if (style.readsWeather) Weather.now(ctx) else null
                    val sky = Sky.now(Prefs.notturno(ctx))
                    val marks = marks(style, Trail.version, if (style == Style.ORMA) Steps.count(ctx) else -1, wx?.at ?: 0L)
                    val key = bw.toLong() shl 32 or bh.toLong()
                    val kept = synchronized(album) { album[key] }
                    if (kept != null && kept.land.style == style && kept.finish == f && kept.sleeve == sleeve && kept.marks == marks && !kept.land.stale(sky, veil, kept.veil)) return@runCatching
                    val (lvl, _) = Power.read(ctx)
                    val ld = scene(ctx, bw, bh, 1, style, lvl, false, rotation, sky, wx).land ?: return@runCatching
                    var laid: Bitmap? = null
                    Bench.quietly { laid = Backdrop.land(ld, f, veil, true) { mine != warming } }
                    val back = laid ?: return@runCatching
                    if (mine != warming) return@runCatching
                    synchronized(album) { album[key] = Kept(back, ld, f, sleeve, veil, marks) }
                    Log.d(TAG, "ready for the whole screen: ${style.name} ${f.name} ${bw}x$bh in ${SystemClock.elapsedRealtime() - t0} ms")
                }.onFailure { Log.w(TAG, "warm", it) }
            }, 900, java.util.concurrent.TimeUnit.MILLISECONDS)
        }

        // Pixels in, y down. A grain whose hash falls below uEmpty drops to a quarter (Concentrato).
        private const val PTS_V = """
attribute vec2 aPos;
attribute vec4 aCol;
uniform vec2 uRes;
uniform float uSize;
uniform float uEmpty;
uniform float uAlpha;
varying vec4 vC;
void main() {
    vec2 p = aPos / uRes * 2.0 - 1.0;
    gl_Position = vec4(p.x, -p.y, 0.0, 1.0);
    gl_PointSize = uSize;
    float a = 1.0;
    if (uEmpty > 0.0) a = clamp(0.25 + 0.75 * (aCol.a - uEmpty) / 0.08, 0.25, 1.0);
    a *= uAlpha;
    vC = vec4(aCol.rgb * a, a);
}"""
        /** How long a new picture takes to melt in over the last, ms. */
        private const val MELT = 900f

        // Smooth sand: a grain is clear on its place and solid a few dp off it, so sand at rest has no grain
        private const val SAND_V = """
attribute vec2 aHome;
attribute vec2 aPos;
attribute vec4 aCol;
uniform vec2 uRes;
uniform float uSize;
uniform float uEmpty;
uniform float uDp;
varying vec4 vC;
void main() {
    vec2 p = aPos / uRes * 2.0 - 1.0;
    float a = smoothstep(0.25, 2.8, length(aPos - aHome) / uDp) * 0.88;
    if (uEmpty > 0.0) a *= clamp((aCol.a - uEmpty) / 0.08, 0.0, 1.0);
    gl_Position = a > 0.004 ? vec4(p.x, -p.y, 0.0, 1.0) : vec4(2.0, 2.0, 0.0, 1.0);
    gl_PointSize = uSize;
    vC = vec4(aCol.rgb * a, a);
}"""
        // A finger in whole sand: each pixel is fetched from where its grain lay before it was pushed, and lit as it stands now
        private const val PRESS_V = """
attribute vec2 aPos;
attribute vec2 aUv;
uniform vec2 uRes;
uniform vec2 uSpan;
varying highp vec2 vUv;
varying highp vec2 vAt;
void main() {
    vec2 p = aPos / uRes * 2.0 - 1.0;
    gl_Position = vec4(p.x, -p.y, 0.0, 1.0);
    vUv = aUv;
    vAt = aPos / uSpan;
}"""
        private const val PRESS_F = """
precision highp float;
uniform sampler2D uSand;
uniform sampler2D uPress;
uniform vec2 uReach;
uniform float uA;
varying highp vec2 vUv;
varying highp vec2 vAt;
void main() {
    vec4 m = texture2D(uPress, vAt);
    vec2 went = (m.gb * 255.0 - 128.0) / 127.0 * uReach;
    gl_FragColor = vec4(min(texture2D(uSand, vUv - went).rgb * m.r * 2.5, vec3(1.0)) * uA, uA);
}"""
        private const val PTS_F = """
precision mediump float;
varying vec4 vC;
void main() { gl_FragColor = vC; }"""

        // Velatura: two discs of different sizes on one square, each at its own size (their edges are clear)
        private const val GLAZE_V = """
attribute vec2 aPos;
attribute vec2 aUv;
uniform vec2 uRes;
uniform vec2 uScale;
varying vec2 vIs;
varying vec2 vWas;
void main() {
    vec2 p = aPos / uRes * 2.0 - 1.0;
    gl_Position = vec4(p.x, -p.y, 0.0, 1.0);
    vIs = (aUv - 0.5) * uScale.x + 0.5;
    vWas = (aUv - 0.5) * uScale.y + 0.5;
}"""
        private const val GLAZE_F = """
precision mediump float;
uniform sampler2D uIs;
uniform sampler2D uWas;
uniform float uK;
uniform float uA;
varying vec2 vIs;
varying vec2 vWas;
void main() { gl_FragColor = mix(texture2D(uWas, vWas), texture2D(uIs, vIs), uK) * uA; }"""

        private const val TEX_V = """
attribute vec2 aPos;
attribute vec2 aUv;
uniform vec2 uRes;
varying vec2 vUv;
void main() {
    vec2 p = aPos / uRes * 2.0 - 1.0;
    gl_Position = vec4(p.x, -p.y, 0.0, 1.0);
    vUv = aUv;
}"""
        private const val TEX_F = """
precision mediump float;
uniform sampler2D uTex;
uniform float uA;
varying vec2 vUv;
void main() { gl_FragColor = texture2D(uTex, vUv) * uA; }"""
    }
}
