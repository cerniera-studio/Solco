package com.fergusonconsultancy.solco

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import com.cerniera.kit.Card
import com.cerniera.kit.Row
import com.cerniera.kit.Toggle
import java.util.concurrent.Executors

/** When the wallpaper goes still. Pure, so it can be tested. */
object QuieteRules {
    /** On the charger the reserve lamp is out by its own rule, even if word of that hasn't come yet. */
    fun still(on: Boolean, saver: Boolean, lamp: Boolean, plugged: Boolean) = on && (saver || lamp && !plugged)
}

/**
 * Quiete, stillness (31 Dec 2026): "when Battery Saver is on, or Riserva's reserve lamp lights, the
 * wallpaper goes still". Everything stops, on Solco and on Sipario: the fold's gesture, the answer to a
 * finger, Scia's water, Marea's swell, the dawn's arrival. What was moving comes to rest by its own
 * motion, never cut off; and the sun and moon keep their true place, redrawn once a minute as ever.
 *
 * Battery Saver is Android's own word, sent as it changes. The lamp is Riserva's: it says when the lamp
 * lights or goes out ([CHANGED]) and answers at [LAMP] when Solco starts. Both are heard for as long as
 * a wallpaper is set, since they mostly change out of its sight; each is a broadcast or two a day.
 *
 * Main thread throughout, but for the one question put to Riserva.
 */
object Quiete {
    const val KEY = "quiete"
    /** The lamp as last heard, so a restarted wallpaper doesn't stir before Riserva has answered. */
    private const val KEPT = "quiete_lamp"
    const val CHANGED = "com.cerniera.RESERVE_CHANGED"
    private val LAMP: Uri = Uri.parse("content://com.cerniera.riserva.lamp/now")
    private const val ASK_AGAIN = 10 * 60_000L

    fun interface Heard { fun quiete(still: Boolean) }

    /** Whether the wallpaper is to be still now. */
    @Volatile @JvmStatic var now = false
        private set

    private val heard = ArrayList<Heard>()
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private var app: Context? = null
    private var askedAt = 0L

    /**
     * Whether the plug is in. Android says it went in or came out a moment before the battery's own state shows it,
     * so a plug's word is taken as it stands and the state is read again shortly after (31 Dec 2026: on Android 13
     * the state read on that word still said unplugged, and the wallpaper stayed still on the charger).
     */
    private var plug = false
    private val settled = Runnable { app?.let { plug = plugged(it); check(it) } }

    fun on(c: Context) = Prefs.of(c).getBoolean(KEY, true)
    fun setOn(c: Context, v: Boolean) { Prefs.of(c).edit().putBoolean(KEY, v).apply(); check(c) }

    private fun saver(c: Context) = c.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true
    private fun lamp(c: Context) = Prefs.of(c).getBoolean(KEPT, false)
    private fun plugged(c: Context) = runCatching {
        c.applicationContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.let { it.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0 } ?: false
    }.getOrDefault(false)

    private val word = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (i.action == Intent.ACTION_POWER_CONNECTED || i.action == Intent.ACTION_POWER_DISCONNECTED) {
                plug = i.action == Intent.ACTION_POWER_CONNECTED
                main.removeCallbacks(settled); main.postDelayed(settled, 2000L)
            }
            check(c)
            if (i.action == CHANGED || i.action == Intent.ACTION_POWER_DISCONNECTED) ask(c)
        }
    }

    /** Hears both from now on, until [unlisten]. [now] is right as soon as this returns, by the lamp as last heard. */
    @JvmStatic fun listen(c: Context, h: Heard) {
        val a = c.applicationContext
        heard += h
        if (app == null) {
            app = a
            plug = plugged(a)
            val f = IntentFilter().apply {
                addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
                addAction(Intent.ACTION_POWER_CONNECTED)
                addAction(Intent.ACTION_POWER_DISCONNECTED)
                // Riserva is another app, so this is exported; it only ever sets off a question
                addAction(CHANGED)
            }
            if (Build.VERSION.SDK_INT >= 33) a.registerReceiver(word, f, Context.RECEIVER_EXPORTED) else a.registerReceiver(word, f)
            ask(a)
        }
        check(a)
    }

    @JvmStatic fun unlisten(h: Heard) {
        heard -= h
        if (heard.isEmpty()) app?.let { a -> runCatching { a.unregisterReceiver(word) }; app = null }
    }

    /** The wallpaper has come into view: a last look before anything on it moves. */
    @JvmStatic fun look(c: Context) {
        plug = plugged(c)
        check(c)
        if (SystemClock.elapsedRealtime() - askedAt > ASK_AGAIN) ask(c)
    }

    private fun check(c: Context) {
        val s = saver(c)
        val still = QuieteRules.still(on(c), s, lamp(c), plug)
        if (still == now) return
        now = still
        Log.i(SolcoRenderer.TAG, if (still) "Quiete: still, for ${if (s) "Battery Saver" else "the reserve lamp"}" else "Quiete: moving again")
        for (h in heard.toList()) h.quiete(still)
    }

    /** Asks Riserva, away from the screen's thread: it may have to start first. Without Riserva the lamp is out. */
    private fun ask(c: Context) {
        askedAt = SystemClock.elapsedRealtime()
        val a = c.applicationContext
        io.execute {
            val lit = runCatching {
                a.contentResolver.query(LAMP, null, null, null, null)?.use { it.moveToFirst() && it.getInt(it.getColumnIndexOrThrow("lit")) == 1 }
            }.getOrNull() ?: false
            main.post {
                if (lamp(a) != lit) Prefs.of(a).edit().putBoolean(KEPT, lit).apply()
                check(a)
            }
        }
    }

    /** What Settings says: when it goes still, and why it is still now if it is. */
    fun words(c: Context): String = when {
        !now -> "The wallpaper goes still while Power saving is on, or Riserva's reserve lamp is lit. The sun and moon keep their place."
        saver(c) -> "Still now, because Power saving is on. The sun and moon keep their place."
        else -> "Still now, because Riserva's reserve lamp is lit. The sun and moon keep their place."
    }
}

/**
 * Quiete's switch, in Solco's Settings and Sipario's: shared, as Concentrato is. The pictures at the head
 * of both pages go on moving, so a style can still be tried. [heard] keeps its words true while the page is open.
 */
class QuieteCard(private val a: Activity) : Quiete.Heard {
    private val row = Row(a, "Quiete", Quiete.words(a), Toggle(a, Quiete.on(a)) { Quiete.setOn(a, it) })
    val view = Card(a).apply { row(row) }

    fun open() { Quiete.listen(a, this); quiete(Quiete.now) }
    fun close() = Quiete.unlisten(this)
    override fun quiete(still: Boolean) = row.setSub(Quiete.words(a))
}
