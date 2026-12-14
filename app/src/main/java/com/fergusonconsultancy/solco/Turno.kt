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
 * The week turns (9 Dec 2026; styles too since 14 Dec): each Monday at dawn every day's style moves on
 * one place in Settings' order and its finish moves on two. So each day's style and its finish both
 * differ from the same day last week and next week. The steps differ so the pairings themselves change,
 * not just slide along a day: each style meets a new finish every week, and all 49 pairings come round
 * over seven weeks.
 *
 * Every day its own (10 Dec 2026): the week wears each of the seven styles once and each of the seven
 * finishes once, so no two days share a style or a finish. Choosing a style or finish another day has
 * swaps the two days' (that day takes the one given up), and a week saved with repeats is mended the
 * first time it is read: the day being worn keeps its pairing, and from it round the week each repeat
 * takes the next style or finish not yet worn. The Monday turn moves every style on by one step and
 * every finish on by two, so the week stays all different.
 *
 * Kept as "turno" (on or off), "turno_week" (seven STYLE:FINISH pairs from Monday, as they stood in the
 * anchor week) and "turno_anchor" (that week's Monday, as an epoch day). All are look keys, so a change
 * in Settings redraws the wallpaper at once. What Settings shows and edits is always this week's.
 */
object Turno {
    const val ON = "turno"
    const val WEEK = "turno_week"
    const val ANCHOR = "turno_anchor"
    /** Set once the week turns styles as well as finishes (14 Dec 2026); see [styleTurn]. */
    private const val STYLES_TURN = "turno_styles_turn"
    /** Places a finish moves on each Monday; a style moves on one. 2 and 1 differ and neither is 0 mod 7. */
    private const val FINISH_STEP = 2
    private val FINISHES get() = Finish.values().sortedBy { it.title }

    private val STYLES get() = Style.values().sortedBy { it.title }

    /** The day Settings is showing, or null for the day being worn. Settings only: the wallpaper never reads it. */
    @Volatile var editing: DayOfWeek? = null

    /** The other day a choice in Settings swapped with, so Settings can say so. Settings only. */
    @Volatile var swapped: DayOfWeek? = null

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

    /** How many weeks the pairings have turned since the anchor week, 0 to 6. */
    private fun turn(c: Context): Int {
        val p = Prefs.of(c)
        val now = monday().toEpochDay()
        if (!p.contains(ANCHOR)) { p.edit().putLong(ANCHOR, now).putBoolean(STYLES_TURN, true).apply(); return 0 }
        styleTurn(c)
        return Math.floorMod(Math.floorDiv(now - p.getLong(ANCHOR, now), 7L), 7L).toInt()
    }

    /**
     * A week saved while only finishes turned is carried over once: last week, as it was worn under the
     * old turn, becomes the anchor week. This week is then the first to turn under the new rule, so it
     * already differs from last week in both style and finish.
     */
    private fun styleTurn(c: Context) {
        val p = Prefs.of(c)
        if (p.getBoolean(STYLES_TURN, false)) return
        val now = monday().toEpochDay()
        val k = Math.floorMod(Math.floorDiv(now - p.getLong(ANCHOR, now), 7L), 7L).toInt()
        if (k > 0 && p.contains(WEEK)) {
            save(c, anchorWeek(c).map { (s, f) -> s to move(f, k - 1) })
            p.edit().putLong(ANCHOR, now - 7).apply()
        }
        p.edit().putBoolean(STYLES_TURN, true).apply()
    }

    /** A finish moved on (or back, for a negative [by]) by [by] places in Settings' order. */
    private fun move(f: Finish, by: Int) = FINISHES.let { l -> l[Math.floorMod(l.indexOf(f) + by, l.size)] }

    /** A style moved on (or back) by [by] places in Settings' order. */
    private fun move(s: Style, by: Int) = STYLES.let { l -> l[Math.floorMod(l.indexOf(s) + by, l.size)] }

    /** This week, Monday first: the anchor week with each style moved on one and each finish two per week since. */
    fun week(c: Context): List<Pair<Style, Finish>> {
        val k = turn(c)
        return anchorWeek(c).map { (s, f) -> move(s, k) to move(f, FINISH_STEP * k) }
    }

    /** The anchor week as saved, every day its own style and finish (mended and saved if it was not). */
    private fun anchorWeek(c: Context): List<Pair<Style, Finish>> {
        val base = Prefs.single(c)
        val saved = (Prefs.of(c).getString(WEEK, null) ?: "").split(";")
        val w = (0 until 7).map { i ->
            val a = saved.getOrNull(i)?.split(":")
            val s = a?.getOrNull(0)?.let { runCatching { Style.valueOf(Prefs.carry(it)) }.getOrNull() } ?: base.first
            val f = a?.getOrNull(1)?.let { runCatching { Finish.valueOf(it) }.getOrNull() } ?: base.second
            s to f
        }
        val mended = distinct(w, wornDay().dayOfWeek.value - 1)
        if (mended != w) save(c, mended)
        return mended
    }

    /**
     * The week with no style and no finish worn twice. The day at [keep] keeps its pairing; from it round
     * the week, a day whose style (or finish) an earlier day already wears takes the next one after it in
     * Settings' order that no day has yet. Days that are already their own are left as they are.
     */
    internal fun distinct(w: List<Pair<Style, Finish>>, keep: Int): List<Pair<Style, Finish>> {
        fun <T> mend(xs: List<T>, all: List<T>): List<T> {
            val out = xs.toMutableList()
            val order = (0 until 7).map { (keep + it) % 7 }
            val seen = mutableSetOf<T>()
            val repeats = mutableListOf<Int>()
            order.forEach { i -> if (!seen.add(out[i])) repeats += i }
            val free = all.filter { it !in seen }.toMutableList()
            repeats.forEach { i ->
                val at = all.indexOf(out[i])
                val pick = (1..all.size).map { all[(at + it) % all.size] }.first { it in free }
                free.remove(pick); out[i] = pick
            }
            return out
        }
        val styles = mend(w.map { it.first }, STYLES)
        val finishes = mend(w.map { it.second }, FINISHES)
        return styles.zip(finishes)
    }

    fun of(c: Context, d: DayOfWeek) = week(c)[d.value - 1]

    /** What the wallpaper wears now. */
    fun worn(c: Context) = of(c, wornDay().dayOfWeek)

    /** The day Settings shows: the one being edited, else the one being worn. */
    fun shownDay(): DayOfWeek = editing ?: wornDay().dayOfWeek

    /**
     * Sets a day's pairing for this week; the weeks after turn on from it. A style or finish another day
     * already wears is swapped: that day takes the one this day gives up, so every day stays its own.
     */
    fun set(c: Context, d: DayOfWeek, s: Style? = null, f: Finish? = null) {
        val k = turn(c)
        val w = anchorWeek(c).toMutableList()
        val i = d.value - 1
        val (s0, f0) = w[i]
        swapped = null
        if (s != null) {
            val sa = move(s, -k)
            if (sa != s0) {
                val j = w.indexOfFirst { it.first == sa }
                if (j >= 0 && j != i) { w[j] = s0 to w[j].second; swapped = DayOfWeek.of(j + 1) }
                w[i] = sa to w[i].second
            }
        }
        if (f != null) {
            val fa = move(f, -FINISH_STEP * k)
            if (fa != f0) {
                val j = w.indexOfFirst { it.second == fa }
                if (j >= 0 && j != i) { w[j] = w[j].first to f0; swapped = DayOfWeek.of(j + 1) }
                w[i] = w[i].first to fa
            }
        }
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
            val styles = STYLES
            val finishes = FINISHES
            p.edit().putLong(ANCHOR, monday().toEpochDay()).putBoolean(STYLES_TURN, true).apply()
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
