package com.fergusonconsultancy.solco

import android.content.Context
import java.time.LocalDate

/**
 * Alba (11 Dec 2026): the first time the wallpaper is seen after sunrise, Turno's new pairing rises out
 * of the crease. Before it, the day's pairing simply built, usually while the wallpaper was hidden, so
 * the change was never seen. Now the dawn is the moment it arrives, and it is seen arriving.
 *
 * Once a day, on whichever screen is seen first (the cover or the main screen), and only for the day
 * being worn: before sunrise the wallpaper still wears yesterday's pairing, which has already arrived.
 * Never in the system's preview, and not when Turno is off (there is no new pairing to bring).
 *
 * Kept in its own small file ("alba", the day last seen as an epoch day), not among the look keys, so
 * marking the day seen never redraws the wallpaper.
 */
object Alba {
    private const val FILE = "alba"
    private const val SEEN = "seen"

    private fun prefs(c: Context) = c.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** Whether a scene built in [style] and [finish] should rise: the day's first sight of its new pairing. */
    fun due(c: Context, style: Style, finish: Finish): Boolean {
        if (!Turno.on(c)) return false
        val day = Turno.wornDay()
        // Before sunrise the day being worn is yesterday, whose pairing has already arrived
        if (day != LocalDate.now()) return false
        if (prefs(c).getLong(SEEN, Long.MIN_VALUE) >= day.toEpochDay()) return false
        return Turno.worn(c) == (style to finish)
    }

    /** Today's pairing has been seen arriving. */
    fun seen(c: Context) {
        prefs(c).edit().putLong(SEEN, Turno.wornDay().toEpochDay()).apply()
    }
}
