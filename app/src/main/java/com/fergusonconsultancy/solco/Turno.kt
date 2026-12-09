package com.fergusonconsultancy.solco

import android.content.Context
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Turno (8 Dec 2026): a style and a finish for each day of the week, and the day's pairing arrives
 * at dawn. Seven styles and seven finishes since Delta was retired (5 Dec), so a week can wear every
 * style and every finish once.
 *
 * The day changes at the real sunrise for the sky's place (the Kit's, as the disc uses), not at
 * midnight: before dawn the wallpaper still wears yesterday's pairing, as the night still belongs to
 * yesterday. Where there is no sunrise (polar night or day) it changes at midnight.
 *
 * The week turns (9 Dec 2026): each Monday at dawn every day's finish moves on to the next in Settings'
 * order, while its style stays. No day wears last week's pairing, and over seven weeks each style wears
 * all seven finishes, so all 49 pairings come round before a week repeats.
 *
 * Kept as "turno" (on or off), "turno_week" (seven STYLE:FINISH pairs from Monday, as they stood in the
 * anchor week) and "turno_anchor" (that week's Monday, as an epoch day). All are look keys, so a change
 * in Settings redraws the wallpaper at once. What Settings shows and edits is always this week's.
 */
object Turno {
    const val ON = "turno"
    const val WEEK = "turno_week"
    const val ANCHOR = "turno_anchor"
    private val FINISHES get() = Finish.values().sortedBy { it.title }

    /** The day Settings is showing, or null for the day being worn. Settings only: the wallpaper never reads it. */
    @Volatile var editing: DayOfWeek? = null

    fun on(c: Context) = Prefs.of(c).getBoolean(ON, false)

    /** The day being worn at [at]: today once the sun has risen, yesterday before. */
    fun wornDay(at: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): LocalDate {
        val today = at.atZone(zone).toLocalDate()
        val rise = Sky.day(today, zone).sunrise ?: return today
        return if (at.isBefore(rise)) today.minusDays(1) else today
    }

    /** When the next pairing arrives: the next sunrise, or null where there is none in the coming day. */
    fun nextDawn(at: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): Instant? {
        val today = at.atZone(zone).toLocalDate()
        Sky.day(today, zone).sunrise?.let { if (it.isAfter(at)) return it }
        return Sky.day(today.plusDays(1), zone).sunrise
    }

    /** The Monday of the week being worn: a week begins at Monday's dawn. */
    private fun monday(): LocalDate = wornDay().let { it.minusDays((it.dayOfWeek.value - 1).toLong()) }

    /** How many places the finishes have moved on since the anchor week, 0 to 6. */
    private fun turn(c: Context): Int {
        val p = Prefs.of(c)
        val now = monday().toEpochDay()
        if (!p.contains(ANCHOR)) { p.edit().putLong(ANCHOR, now).apply(); return 0 }
        return Math.floorMod(Math.floorDiv(now - p.getLong(ANCHOR, now), 7L), 7L).toInt()
    }

    /** A finish moved on (or back, for a negative [by]) by [by] places in Settings' order. */
    private fun move(f: Finish, by: Int) = FINISHES.let { l -> l[Math.floorMod(l.indexOf(f) + by, l.size)] }

    /** This week, Monday first: the anchor week's styles, with the finishes moved on by the weeks since. */
    fun week(c: Context): List<Pair<Style, Finish>> {
        val k = turn(c)
        return anchorWeek(c).map { (s, f) -> s to move(f, k) }
    }

    /** The anchor week as saved. Unset days are filled from the single choice. */
    private fun anchorWeek(c: Context): List<Pair<Style, Finish>> {
        val base = Prefs.single(c)
        val saved = (Prefs.of(c).getString(WEEK, null) ?: "").split(";")
        return (0 until 7).map { i ->
            val a = saved.getOrNull(i)?.split(":")
            val s = a?.getOrNull(0)?.let { runCatching { Style.valueOf(Prefs.carry(it)) }.getOrNull() } ?: base.first
            val f = a?.getOrNull(1)?.let { runCatching { Finish.valueOf(it) }.getOrNull() } ?: base.second
            s to f
        }
    }

    fun of(c: Context, d: DayOfWeek) = week(c)[d.value - 1]

    /** What the wallpaper wears now. */
    fun worn(c: Context) = of(c, wornDay().dayOfWeek)

    /** The day Settings shows: the one being edited, else the one being worn. */
    fun shownDay(): DayOfWeek = editing ?: wornDay().dayOfWeek

    /** Sets a day's pairing for this week; the weeks after turn on from it. */
    fun set(c: Context, d: DayOfWeek, s: Style? = null, f: Finish? = null) {
        val k = turn(c)
        val w = anchorWeek(c).toMutableList()
        val (s0, f0) = w[d.value - 1]
        w[d.value - 1] = (s ?: s0) to (f?.let { move(it, -k) } ?: f0)
        save(c, w)
    }

    private fun save(c: Context, w: List<Pair<Style, Finish>>) =
        Prefs.of(c).edit().putString(WEEK, w.joinToString(";") { "${it.first.name}:${it.second.name}" }).apply()

    /**
     * Turns Turno on or off. The first time, the week is laid out from today's choice: today keeps it,
     * and each day after takes the next style and the next finish in Settings' order, so the week
     * wears every style and every finish once. Turned off, the wallpaper keeps today's pairing.
     */
    fun setOn(c: Context, want: Boolean) {
        val p = Prefs.of(c)
        if (want && !p.contains(WEEK)) {
            val styles = Style.values().sortedBy { it.title }
            val finishes = FINISHES
            p.edit().putLong(ANCHOR, monday().toEpochDay()).apply()
            val (s, f) = Prefs.single(c)
            val today = wornDay().dayOfWeek.value - 1
            val si = styles.indexOf(s); val fi = finishes.indexOf(f)
            save(c, (0 until 7).map { i ->
                val k = (i - today + 7) % 7
                styles[(si + k) % styles.size] to finishes[(fi + k) % finishes.size]
            })
        }
        if (!want && on(c)) {
            val (s, f) = worn(c)
            p.edit().putString("style", s.name).putString("finish", f.name).apply()
        }
        p.edit().putBoolean(ON, want).apply()
    }

    /** A key for the pairing worn now, so the engine can tell when dawn has brought another. */
    @JvmStatic fun wornKey(c: Context): String = if (!on(c)) "" else worn(c).let { "${it.first.name}:${it.second.name}" }
}
