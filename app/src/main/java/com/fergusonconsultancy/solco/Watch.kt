package com.fergusonconsultancy.solco

import android.content.Context
import android.os.PowerManager
import com.cerniera.kit.Crash
import com.cerniera.kit.Hinge
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.LocalTime
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * The fold, as the wallpaper sees it. Each surface knows whether it is the tall cover screen or the
 * main one; when the screen that arrives differs from the last one, the phone was folded or opened.
 * Works whether One UI gives each screen its own wallpaper engine or resizes one.
 * Unlocking without folding arrives on the same screen, so it never stirs the grain.
 */
object FoldWatch {
    private var lastTall: Boolean? = null
    /** One hinge for the whole process, from the Kit, heard while any wallpaper engine lives. */
    private var hinge: Hinge? = null
    private var users = 0

    /** True once the main screen was the last to arrive. */
    @JvmStatic val unfolded: Boolean get() = lastTall == false

    /**
     * Cover or main screen, from a surface's shape. The cover is long and narrow either way round
     * (about 2.3 : 1), the main screen nearly square, so turning either screen never reads as a fold.
     */
    @JvmStatic fun tall(w: Int, h: Int) = maxOf(w, h) > minOf(w, h) * 1.5f

    /** Returns 1 for an opening, -1 for a closing, 0 when nothing folded. */
    @JvmStatic @Synchronized fun arrive(tall: Boolean): Int {
        val prev = lastTall
        lastTall = tall
        return if (prev == null || prev == tall) 0 else if (tall) -1 else 1
    }

    /**
     * Starts hearing the hinge, for as long as a wallpaper engine lives: the screen goes dark before
     * the hinge finishes moving, so a listener that ran only while visible never had a fold's
     * readings. The sensor reports only when the hinge moves. Returns whether there is a hinge.
     */
    @JvmStatic @Synchronized fun listen(c: Context): Boolean {
        users++
        val h = hinge ?: Hinge(c.applicationContext, object : Hinge.Listener {
            override fun onAngle(angle: Float) { heard(angle) }
            // The swing is timed the moment the hinge reaches open or closed, while its readings are
            // fresh. The wallpaper may only see the new screen seconds later (folding with an app open,
            // or before unlocking), by when the last 700 ms hold no movement at all.
            override fun onFold(opened: Boolean, fast: Boolean) { swing(hinge?.speed() ?: 0f) }
        }).also { hinge = it; it.start(); startedAt = now(); readings = 0; starts++ }
        return h.present
    }

    @JvmStatic @Synchronized fun unlisten() {
        users = (users - 1).coerceAtLeast(0)
        if (users == 0) { hinge?.stop(); hinge = null }
    }

    // What the hinge has told this process, for the fold log in Diagnostics (13 Nov 2026: folds on the
    // Fold logged "no hinge readings" with the timing fix in place, so the log shows what arrives)
    private fun now() = android.os.SystemClock.elapsedRealtime()
    /** How many times the hinge listener has started in this process: more than 1 means engines came and went. */
    private var starts = 0
    private var startedAt = 0L
    private var readings = 0
    private var lastAngle = Float.NaN
    private var lastAngleAt = 0L

    @Synchronized private fun heard(angle: Float) {
        readings++; lastAngle = angle; lastAngleAt = now()
    }

    /** The last complete swing: its speed and when it ended. */
    private var swingSpeed = 0f
    private var swingAt = 0L

    @Synchronized private fun swing(speed: Float) {
        if (speed <= 0f) return
        swingSpeed = speed; swingAt = android.os.SystemClock.elapsedRealtime()
    }

    /**
     * Whether the hinge swung fast just before the screens switched, by the Kit's measure (degrees a
     * second over 700 ms, fast above [Hinge.FAST]: still an estimate, to be tuned on the Fold).
     * A screen that arrives mid-swing reads the hinge as it moves; one that arrives later (an app was
     * open, or the phone was locked) takes the swing that finished within the last 15 s.
     */
    @JvmStatic @Synchronized fun fast(c: Context): Boolean {
        val live = hinge?.takeIf { it.present }?.speed() ?: 0f
        val recent = swingAt > 0L && android.os.SystemClock.elapsedRealtime() - swingAt < 15_000L
        val speed = if (live > 0f) live else if (recent) swingSpeed else 0f
        val ago = { t: Long -> if (t == 0L) "never" else "%.1f s ago".format((now() - t) / 1000f) }
        Diag.log(c, "live ${live.roundToInt()} °/s; swing " + (if (swingAt > 0L) "${swingSpeed.roundToInt()} °/s ${ago(swingAt)}" else "none") +
            "; last reading " + (if (lastAngle.isNaN()) "none" else "${lastAngle.roundToInt()}° ${ago(lastAngleAt)}") +
            "; $readings readings since listening began ${ago(startedAt)} (start $starts)" + if (hinge == null) " (no hinge listener)" else "")
        swingAt = 0L
        if (speed <= 0f) { Diag.fold(c, -1, false); return false }
        // Brisk or only a flick, as chosen under Concentrato
        val fast = speed > Prefs.trigger(c).above
        Diag.fold(c, speed.roundToInt(), fast)
        return fast
    }
}

/**
 * Crinale's record (Tronco's until 25 Dec 2026): minutes of unfolded use in each hour of each day, sampled once a minute while the screen is on
 * and the main screen was the last to arrive. Kept on the phone, never sent anywhere.
 */
object Growth {
    private const val HOURS = "growth_h"
    private const val START = "growth_start"

    @JvmStatic fun start(c: Context): LocalDate {
        val p = Prefs.of(c)
        val s = p.getString(START, null)
        if (s != null) runCatching { return LocalDate.parse(s) }
        val today = LocalDate.now()
        p.edit().putString(START, today.toString()).apply()
        return today
    }

    @JvmStatic fun tick(c: Context) {
        val pm = c.getSystemService(PowerManager::class.java) ?: return
        if (!pm.isInteractive || !FoldWatch.unfolded) return
        val p = Prefs.of(c)
        val today = LocalDate.now().toString()
        val hrs = readHours(p.getString(HOURS, "") ?: "")
        val day = hrs.getOrPut(today) { IntArray(24) }
        day[LocalTime.now().hour]++
        p.edit().putString(HOURS, writeHours(hrs)).apply()
    }

    /** The last seven days, oldest first and today last: minutes unfolded in each hour. Null for a day with no record. */
    fun week(c: Context): Array<FloatArray?> {
        val today = LocalDate.now()
        val hrs = readHours(Prefs.of(c).getString(HOURS, "") ?: "")
        return Array(Ridges.DAYS) { i -> hrs[today.minusDays((Ridges.DAYS - 1 - i).toLong()).toString()]?.let { a -> FloatArray(24) { a[it].toFloat() } } }
    }

    /** Minutes unfolded so far today. */
    fun today(c: Context): Int = week(c).last()?.sum()?.toInt() ?: 0

    /** For the tile: an invented week, each day with its own morning, lunchtime and evening of use. */
    fun sample(): Array<FloatArray?> {
        val rng = Rng(67)
        return Array(Ridges.DAYS) {
            val at = intArrayOf(7 + (rng.next() * 3).toInt(), 12 + (rng.next() * 3).toInt(), 18 + (rng.next() * 4).toInt())
            val much = FloatArray(3) { 12f + 44f * rng.next() }
            FloatArray(24) { h -> at.indices.maxOf { k -> if (h == at[k]) much[k] else if (h == at[k] + 1) much[k] * .7f else 0f } }
        }
    }

    private fun readHours(s: String): MutableMap<String, IntArray> {
        val m = HashMap<String, IntArray>()
        for (kv in s.split(';')) {
            val i = kv.indexOf('=')
            if (i <= 0) continue
            val v = kv.substring(i + 1).split(',').map { it.toIntOrNull() ?: 0 }
            if (v.size == 24) m[kv.substring(0, i)] = v.toIntArray()
        }
        return m
    }

    private fun writeHours(m: Map<String, IntArray>) =
        m.entries.sortedBy { it.key }.takeLast(420).joinToString(";") { "${it.key}=${it.value.joinToString(",")}" }
}

/** What the wallpaper has seen, shown folded away at the foot of Settings. */
object Diag {
    private fun stamp() = SimpleDateFormat("HH:mm, d MMM", Locale.UK).format(Date())

    @JvmStatic fun seen(c: Context, tall: Boolean, w: Int, h: Int, display: Int) {
        Prefs.of(c).edit().putString(if (tall) "seen_cover" else "seen_main", "$w × $h px, display $display, ${stamp()}").apply()
    }

    @JvmStatic fun hinge(c: Context, present: Boolean) {
        Prefs.of(c).edit().putBoolean("hinge_sensor", present).apply()
    }

    /** The last three fold arrivals, newest first: what the hinge had reported at that moment. */
    fun log(c: Context, line: String) {
        val p = Prefs.of(c)
        val old = (p.getString("fold_log", null) ?: "").split("\n").filter { it.isNotBlank() }.take(2)
        p.edit().putString("fold_log", (listOf("${stamp()}: $line") + old).joinToString("\n")).apply()
    }

    fun fold(c: Context, speed: Int, fast: Boolean) {
        val s = if (speed < 0) "no hinge readings" else "$speed °/s, ${if (fast) "fast" else "slow"}"
        Prefs.of(c).edit().putString("last_fold", "$s, ${stamp()}").apply()
    }
}

/**
 * What the GPU did, for Diagnostics. A failure is also written as a crash report through the Kit,
 * so Settings shows it on the next open with Share, Copy and Try again; the wallpaper falls back
 * to its ground instead of ending.
 */
object Gpu {
    /** The store keeps its old name, so diagnostics already on the phone carry over. */
    private const val NAME = "solco_crash"
    private fun store(c: Context) = c.applicationContext.getSharedPreferences(NAME, Context.MODE_PRIVATE)
    private fun stamp() = SimpleDateFormat("HH:mm:ss, d MMM", Locale.UK).format(Date())

    /** A caught failure: kept as a report by the Kit's Crash, without ending the process. */
    @JvmStatic fun failed(c: Context, where: String, e: Throwable) = runCatching { Crash.save(c, "Solco", where, e) }

    /** GPU facts and the first frame drawn on each screen, for Diagnostics. */
    fun gpu(c: Context, s: String) { store(c).edit().putString("gpu", s).apply() }
    /** A frame drawn means any earlier GPU problem is over. */
    fun drew(c: Context, tall: Boolean, s: String) {
        store(c).edit().putString(if (tall) "drew_cover" else "drew_main", "$s, ${stamp()}").remove("gl_error").apply()
    }
    fun glError(c: Context, s: String) { store(c).edit().putString("gl_error", "$s, ${stamp()}").commit() }
    fun get(c: Context, key: String): String? = store(c).getString(key, null)
}
