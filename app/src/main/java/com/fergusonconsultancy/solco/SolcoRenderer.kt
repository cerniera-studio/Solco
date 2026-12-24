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
 * which is both the look and the battery policy.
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
    private val vbo = IntArray(2)
    private val tex = IntArray(5)
    private var progGlaze = 0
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
        GLES20.glGenBuffers(2, vbo, 0)
        progGlaze = program(GLAZE_V, GLAZE_F)
        GLES20.glGenTextures(5, tex, 0)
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
        pose()
        val s = scene ?: return
        if (s.style == Style.TRONCO && (LocalDate.now() != builtDay || SystemClock.elapsedRealtime() - builtAt > 15 * 60_000L)) dirtyBuild = true
        // Stagione moves on a day at midnight; Sentiero is raked again then, and relaid as the trail grows
        if ((s.style == Style.STAGIONE || s.style == Style.SENTIERO) && LocalDate.now() != builtDay) dirtyBuild = true
        // Stagione: today's ray refilled each time another 2% of the daylight has passed (about every quarter hour)
        if (s.style == Style.STAGIONE && s.stagioneFill >= 0f) {
            val m = java.time.LocalTime.now().let { it.hour * 60 + it.minute }
            if (kotlin.math.abs(Seasons.now().passed(m) - s.stagioneFill) > .02f) dirtyBuild = true
        }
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
        // Deserto and Orma: a new reading of the weather
        if (s.style.readsWeather && (Weather.now(ctx)?.at ?: 0L) != builtWx) dirtyBuild = true
        // Copertina: the sleeve's colours (or the strength) changed since the grain was coloured
        if (Copertina.read(ctx) != builtCopertina) { dirtyBuild = true; dirtySky = true }
    }

    fun stir(dir: Int, fast: Boolean) { pendingStir = dir; pendingFast = fast }

    /** The display's rotation, set by the engine before a new size arrives, so a turned screen lays out the right way. */
    @Volatile var rotation = 0

    /** Sentiero: whether a finger is down, where it was last kept, and whether it has become a swipe. */
    private var tracking = false
    private var swiped = false
    private var lastTx = 0f
    private var lastTy = 0f

    fun touch(x: Float, y: Float, down: Boolean) {
        val s = scene
        s?.touch(x, y, down)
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

    /**
     * The battery changed: Marea refills when the level moves a whole percent, and breathes only on
     * charge.
     */
    fun power(level: Float, charging: Boolean) {
        val s = scene ?: return
        when (s.style) {
            Style.MAREA -> {
                if (kotlin.math.abs(level - builtLevel) >= .01f) dirtyBuild = true
                s.breathing = charging
            }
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
        val was = locked
        locked = v
        if (was != v) Log.i(TAG, if (v) "Posa: locked, the grain lies at home" else "Posa: unlocked")
        // Posa: there are no widgets on the lock screen, so the grain lies at home there (laid unseen, as
        // the screen comes on) and settles round them once the home screen is back
        if (v) { scene?.takeIf { it.posed.isNotEmpty() }?.pose(emptyList(), null, atOnce = true) } else if (was) pose()
    }

    // ---- Posa: the grain settles round the widgets on the page at rest (20 Dec 2026) ----
    private class Pose(val scene: Scene, val boxes: List<PosaRules.Box>, val to: Pair<FloatArray, FloatArray>?)
    @Volatile private var asked: Pose? = null
    /** Pages whose own still has been saved since the grain was laid, by their widgets' places. */
    private val stilled = HashSet<List<PosaRules.Box>>()

    /** Asks Fold Widgets where the widgets are, away from the GL thread, and settles round them if they moved. */
    fun pose() {
        val s = scene ?: return
        if (!s.settles || preview || locked) return
        worker.execute {
            val boxes = if (Posa.on(ctx)) Posa.read(ctx, s.w, s.h)?.places ?: emptyList() else emptyList()
            if (boxes == s.posed) return@execute
            asked = Pose(s, boxes, s.rests(boxes))
            wake.run()
        }
    }

    /** On the GL thread: the grain sets out for its new rest, unless it is there or on its way already. */
    private fun takePose(s: Scene) {
        val p = asked ?: return
        asked = null
        if (p.scene !== s || locked || p.boxes == s.posed) return
        s.pose(p.boxes, p.to, atOnce = false)
        Log.i(TAG, "Posa: ${s.style.name} settles round ${p.boxes.size} on ${w}x$h: " + p.boxes.joinToString(" ") { "${it.x.toInt()},${it.y.toInt()},${it.w.toInt()},${it.h.toInt()}" })
    }

    /** What the last build was laid from: the weather reading and Sentiero's trail. */
    @Volatile private var builtWx = 0L
    @Volatile private var builtTrail = -1
    @Volatile private var builtSteps = -1

    /** Everything a look needs, made away from the GL thread so the first frame never waits for it. */
    private class Prepared(val w: Int, val h: Int, val scene: Scene, val finish: Finish, val cols: FloatArray, val back: Bitmap, val ms: Long)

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
        // Posa: the same style laid afresh (a ray refilled, a new hour's ring) is already at rest round its widgets
        val before = scene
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
                val rg = if (style == Style.TRONCO) Growth.rings(ctx) else FloatArray(0)
                val sc = Scene(bw, bh, dp, style, rg, level = lvl, charging = chg, rotation = rotation,
                    ringHours = if (style == Style.TRONCO) Growth.hours(ctx, rg.size) else emptyArray(),
                    sky = if (style == Style.DESERTO || style == Style.ORMA) Sky.now(Prefs.notturno(ctx)) else null,
                    weather = wx, season = if (style == Style.STAGIONE) Seasons.now() else null,
                    trail = if (style == Style.SENTIERO) Trail.points(ctx, FoldWatch.tall(bw, bh)) else FloatArray(0),
                    walk = if (style == Style.ORMA) Steps.today(ctx) else FloatArray(0), walkNow = Steps.nowMinute(), walkDay = LocalDate.now().toEpochDay(),
                    gusts = if (style == Style.ORMA) Gusts.today(ctx) else FloatArray(0))
                val cols = FloatArray(sc.n * 4)
                for (i in 0 until sc.n) {
                    val c = Copertina.grain(f, sc.col[i].toInt())
                    cols[4 * i] = ((c shr 16) and 0xFF) / 255f
                    cols[4 * i + 1] = ((c shr 8) and 0xFF) / 255f
                    cols[4 * i + 2] = (c and 0xFF) / 255f
                    cols[4 * i + 3] = sc.hash[i]
                }
                if (before != null && before.style == style && before.w == bw && before.h == bh && before.posed.isNotEmpty() && Posa.on(ctx))
                    sc.pose(before.posed, sc.rests(before.posed), atOnce = true)
                val back = Backdrop.paint(sc, f)
                ready = Prepared(bw, bh, sc, f, cols, back, SystemClock.elapsedRealtime() - t0)
            } catch (t: Throwable) {
                Gpu.failed(ctx, "Building the wallpaper (${bw}x$bh)", t)
                Gpu.glError(ctx, "Build failed: $t")
                Log.e(TAG, "build failed", t)
            } finally {
                building = false
            }
            wake.run()
        }
    }

    /** On the GL thread: hand a finished build to the GPU. */
    private fun install(p: Prepared) {
        ready = null
        if (p.w != w || p.h != h) { p.back.recycle(); dirtyBuild = true; return }   // the screen changed meanwhile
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
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        upload(tex[0], p.back)
        p.back.recycle()
        // A stir asked for while the grain was being made applies to the new grain
        scene = s
        builtAt = SystemClock.elapsedRealtime()
        builtDay = LocalDate.now()
        dirtySky = true
        reported = false
        lastBuildMs = p.ms
        stillDue = true
        stilled.clear()
        if (locked && s.posed.isNotEmpty()) s.pose(emptyList(), null, atOnce = true)
        pose()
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
    /** When the glaze set out to change (0 at rest), and the size of the disc it left. */
    private var glazeAt = 0L
    private var wasSize = 0
    private var wasVeil = 0f

    private fun paintSky() {
        val s = scene ?: return
        val sky = Sky.now(Prefs.notturno(ctx))
        // Deserto: relit when the light crosses to the other side at noon, or night falls or lifts
        if (s.style == Style.DESERTO && ((sky.minutes < 720) != s.litMorning || !sky.day != s.atNight)) dirtyBuild = true
        // Deserto: relit as the light climbs or sinks, so the shade draws in towards noon and lengthens after
        if (s.style == Style.DESERTO && kotlin.math.abs(sky.alt - s.litAlt) > .05f) dirtyBuild = true
        // Orma: the prints are lit from the other side once the sun passes noon
        if (s.style == Style.ORMA && (sky.minutes < 720) != s.litMorning) dirtyBuild = true
        disc = s.disc(sky)
        // A disc of grain lies on whole pixels, so its grains are as sharp as the rest
        if (s.style.sandDisc) { disc[0] = disc[0].roundToInt().toFloat(); disc[1] = disc[1].roundToInt().toFloat() }
        shown = sky.shown
        val v = Velatura.veil(ctx)
        // Velatura: the cloud has thickened or thinned over the same sun or moon, in sight: the disc as it was
        // is kept, and the glaze glides from it to the new one
        val of = Triple(finish, sky.day, shown)
        if (visible && of == discOf && kotlin.math.abs(v - discVeil) >= .02f) {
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
        ready?.let { install(it) }
        if (dirtyBuild) startBuild()
        veil?.let { if (dirtyBuild || building || ready != null) { clearTo(it); return } }
        val s = scene?.takeIf { it.w == w && it.h == h } ?: run { clearToGround(); return }
        if (dirtySky) paintSky()
        val now = SystemClock.uptimeMillis()
        // Alba: the day's first sight of Turno's new pairing, which rises out of the crease
        if (albaCheck && visible && !dirtyBuild && !building && ready == null) {
            albaCheck = false
            if (!preview && Alba.due(ctx, s.style, finish)) {
                s.rise(now); Alba.seen(ctx)
                Log.d(TAG, "Alba: ${s.style.name} ${finish.name} rises out of the crease")
            }
            veil = null
        }
        if (pendingStir != 0) {
            s.stir(pendingStir, pendingFast, Prefs.concentrato(ctx), now, Prefs.depth(ctx).grain, Prefs.linger(ctx).decay)
            pendingStir = 0
        }
        takePose(s)
        val posing = s.posing
        val moving = s.step(now)
        if (posing && !s.posing) Log.i(TAG, "Posa: at rest")
        // Alba: the grooves and the sun come up from the bare ground as the grain rises
        val up = s.risen

        if (up < 1f) {
            clearToGround()
            GLES20.glEnable(GLES20.GL_BLEND)
            GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
            drawQuad(tex[0], 0f, 0f, w.toFloat(), h.toFloat(), up)
        } else {
            GLES20.glDisable(GLES20.GL_BLEND)
            drawQuad(tex[0], 0f, 0f, w.toFloat(), h.toFloat())
        }

        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        val pb = posBuf
        if (s.n > 0 && pb != null) {
            s.positions(posArr)
            pb.position(0); pb.put(posArr, 0, s.n * 2); pb.position(0)
            GLES20.glUseProgram(progPts)
            val aPos = GLES20.glGetAttribLocation(progPts, "aPos")
            val aCol = GLES20.glGetAttribLocation(progPts, "aCol")
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vbo[0])
            GLES20.glBufferSubData(GLES20.GL_ARRAY_BUFFER, 0, s.n * 8, pb)
            GLES20.glEnableVertexAttribArray(aPos)
            GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 0, 0)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vbo[1])
            GLES20.glEnableVertexAttribArray(aCol)
            GLES20.glVertexAttribPointer(aCol, 4, GLES20.GL_FLOAT, false, 0, 0)
            GLES20.glUniform2f(GLES20.glGetUniformLocation(progPts, "uRes"), w.toFloat(), h.toFloat())
            GLES20.glUniform1f(GLES20.glGetUniformLocation(progPts, "uSize"), dot)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(progPts, "uEmpty"), s.empty)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(progPts, "uAlpha"), finish.grainA)
            GLES20.glDrawArrays(GLES20.GL_POINTS, 0, s.n)
            GLES20.glDisableVertexAttribArray(aPos)
            GLES20.glDisableVertexAttribArray(aCol)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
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
        if (!locked && !preview && !dirtyBuild && !building && !s.rising && !s.folding && !s.posing && !gliding) {
            // Posa: the grain lies differently on each page, so each page's glass needs a still of its own, once
            // for each laying. Only that page's widgets redraw over it. A still for every widget starts the pages again.
            val page = !stillDue && s.posed.isNotEmpty() && s.posed !in stilled
            runCatching {
                if (Still.maybe(ctx, w, h, s.cover, fresh = stillDue || page, page = page)) { if (!page) stilled.clear(); stilled += s.posed }
            }.onFailure { Log.w(TAG, "still", it) }
            stillDue = false
        }
        if (!reported) {
            reported = true
            val err = GLES20.glGetError()
            if (err != GLES20.GL_NO_ERROR) Gpu.glError(ctx, "GL error 0x${Integer.toHexString(err)} on the first frame, ${w}x$h")
            Gpu.drew(ctx, s.cover, "${w}x$h, ${s.n} grains, built in $lastBuildMs ms")
        }
        if (moving || gliding) wake.run()
    }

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
