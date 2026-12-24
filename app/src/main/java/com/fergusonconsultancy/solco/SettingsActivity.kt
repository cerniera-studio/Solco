package com.fergusonconsultancy.solco

import android.app.Activity
import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorManager
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.cerniera.kit.Card
import com.cerniera.kit.Crash
import com.cerniera.kit.Fold
import com.cerniera.kit.Kit
import com.cerniera.kit.Row
import com.cerniera.kit.Screen
import com.cerniera.kit.Tier
import com.cerniera.kit.Toggle
import com.cerniera.kit.endValue
import com.cerniera.kit.eyebrow
import com.cerniera.kit.primary
import com.cerniera.kit.px
import com.cerniera.kit.rounded
import com.cerniera.kit.text
import kotlin.math.abs

/**
 * Solco's one screen, on the Kit. The wallpaper live with its one main action, choices as painted
 * tiles, two switches. Options appear only where they apply; How it works folds
 * under the one line, diagnostics at the foot. Laid out for every shape of the phone by [Stage].
 */
class SettingsActivity : Activity() {

    private lateinit var preview: PreviewView
    private val styleTiles = ArrayList<Pair<Style, PictureTile>>()
    private val finishTiles = ArrayList<Pair<Finish, PictureTile>>()
    private val dayTiles = ArrayList<Pair<java.time.DayOfWeek, PictureTile>>()
    private lateinit var weekStrip: View
    private lateinit var weekLine: TextView
    private lateinit var styleName: TextView
    private lateinit var styleNote: TextView
    private lateinit var placeRow: Row
    private lateinit var placeValue: TextView
    private lateinit var troncoCard: View
    private lateinit var posaCard: View
    private lateinit var posaRow: Row
    private lateinit var troncoCount: TextView
    private lateinit var ormaCard: View
    private lateinit var ormaRow: Row
    private lateinit var ormaValue: TextView
    private lateinit var lunaNote: TextView
    private lateinit var action: TextView
    private lateinit var diag: TextView

    /** One column or two panes, as built. */
    private var builtWide: Boolean? = null
    private var builtShort = false

    /**
     * Resizing a pop-up or split-screen window doesn't rebuild the activity, so it would keep the
     * layout it was built with (seen in the windows test, 19 Nov 2026). Rebuild when the window
     * crosses between one column and two panes; the settings keep their place (the Kit's Screen id).
     */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        val was = builtWide ?: return
        if (Stage.wideFor(newConfig) != was || Stage.shortFor(newConfig) != builtShort) recreate()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A crash from the last run is shown first, with Share, Copy and Try again
        if (Crash.show(this, "Solco")) return
        // For the emulator walk: draw the previews at a given moment (Notturno at night)
        intent?.getStringExtra("night")?.let { v -> runCatching { Notturno.fixed = java.time.Instant.parse(v) } }
        // Turno: Settings opens on the day being worn
        Turno.editing = null
        // Solco's settings stay in Visconti, whatever the phone's light: the wallpaper is its own light
        Kit.dark = true

        val screen = Screen(this, "Solco", "Live wallpaper")
        screen.add(text("Grain and light that move only when something moves them.", 14.5f, Kit.MUTED).apply {
            setPadding(px(4), px(8), 0, px(14))
        })
        val stage = Stage(this, screen)
        builtWide = stage.wide
        builtShort = Stage.shortFor(resources.configuration)

        // The wallpaper, live, in this screen's own shape (turned, if the screen is)
        val bounds = windowManager.currentWindowMetrics.bounds
        val aspect = bounds.height().toFloat() / bounds.width().coerceAtLeast(1)
        preview = PreviewView(this, aspect, display?.rotation ?: 0)
        stage.add(preview)
        stage.add(text("Touch the grain.", 12.5f, Kit.MUTED).apply { gravity = Gravity.CENTER_HORIZONTAL }, px(12))
        // What the chosen style shows, straight under the picture of it (3 Dec 2026): the name, then
        // what puts the grain where it is. Held at the tallest style's height, so choosing another
        // never makes the wallpaper or its action jump.
        styleName = text(Prefs.shownStyle(this).title, 15f, Kit.CHAMPAGNE, 500).apply { gravity = Gravity.CENTER_HORIZONTAL }
        styleNote = StyleNote(this, Prefs.shownStyle(this).note)
        if (builtShort) {
            // The cover turned: beside the wallpaper, at the head of the other pane
            styleName.gravity = Gravity.START
            styleName.setPadding(px(4), 0, 0, 0)
            styleNote.gravity = Gravity.START
            styleNote.setPadding(px(4), 0, px(4), 0)
            screen.add(styleName, px(4))
            screen.add(styleNote, px(4))
        } else {
            stage.add(styleName, px(16), fill = true)
            stage.add(styleNote, px(4), fill = true)
        }
        // The one main action, under the wallpaper it sets, so it is in reach in every shape
        action = primary("Set as wallpaper") { setWallpaper() }
        stage.add(action, px(18), fill = true)
        val root = stage.build()

        // Style: each one a different force. Rows of two, each large enough to read its grain
        // How it works (30 Nov 2026): folded, first under the preview and its action, which must stay
        // in view in every window (above them, it pushed the action out of a narrow pop-up). It used
        // to sit at the foot inside the doctrine card; the doctrine now lives on the site only.
        screen.add(howItWorks("The grain, a fast fold, and what you can read in it", DOCTRINE_NOTES), px(22))

        // Turno (8 Dec 2026): a style and finish for each day of the week, arriving at dawn. On, the week
        // shows as seven small wallpapers; the one picked is the day the tiles below choose for.
        screen.section("Turno", Tier.APP)
        screen.add(Card(this).apply {
            row(Row(this@SettingsActivity, "A pairing for each day", "Choose a style and finish for each day. Each day's arrives at dawn and rises out of the crease the first time you see it. Every Monday each day's style and finish both move on, so no day repeats last week's style or finish.",
                Toggle(this@SettingsActivity, Turno.on(this@SettingsActivity)) { pickTurno(it) }))
        })
        val strip = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val days = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        java.time.DayOfWeek.values().forEachIndexed { i, d ->
            val t = PictureTile(this, d.getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.getDefault()), false, 88,
                { cv, w, h -> Turno.of(this, d).let { (st, fi) -> paintStill(this, cv, w, h, st, fi) } }) { pickDay(d) }
            dayTiles += d to t
            days.addView(t, LinearLayout.LayoutParams(0, -2, 1f).apply { if (i > 0) leftMargin = px(6) })
        }
        strip.addView(days)
        weekLine = text("", 13f, Kit.MUTED).apply { setPadding(px(4), px(10), 0, 0) }
        strip.addView(weekLine)
        // Alba (11 Dec 2026): plays the dawn arrival on the wallpaper above, for the day shown
        strip.addView(primary("Show me the dawn", filled = false) { showOnPreview { preview.rise() } },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(12) })
        weekStrip = strip
        screen.add(strip, px(14))

        screen.section("Style", Tier.APP)
        Style.values().sortedBy { it.title }.chunked(2).forEachIndexed { r, pair ->
            val styleRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            pair.forEachIndexed { i, s ->
                val t = PictureTile(this, s.title, Prefs.shownStyle(this) == s, 168,
                    { cv, w, h -> paintStill(this, cv, w, h, s, Prefs.shownFinish(this)) }) { pickStyle(s) }
                styleTiles += s to t
                styleRow.addView(t, LinearLayout.LayoutParams(0, -2, 1f).apply { if (i > 0) leftMargin = px(12) })
            }
            // Seven styles, two by two, in alphabetical order: the last row keeps the tile's width
            if (pair.size < 2) styleRow.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f).apply { leftMargin = px(12) })
            screen.add(styleRow, if (r > 0) px(14) else 0)
        }

        // Tronco's record, only when Tronco is chosen
        troncoCount = endValue("", Kit.CHAMPAGNE)
        troncoCard = Card(this).apply {
            row(Row(this@SettingsActivity, "Rings so far", "One a day, from the day Solco was first set. Today's is still growing.", troncoCount))
        }
        screen.add(troncoCard, px(16))

        // Posa (20 Dec 2026), only for the two styles that settle: on unless turned off, and what it is waiting for
        posaRow = Row(this, "Settles round your widgets", "", Toggle(this, Posa.on(this)) { Posa.setOn(this, it); syncPosa() })
        posaCard = Card(this).apply { row(posaRow) }
        screen.add(posaCard, px(16))

        // Orma's steps, only when Orma is chosen: allow the counter, then today's count and what a print stands for
        ormaValue = endValue("", Kit.CHAMPAGNE)
        ormaRow = Row(this, "Today's steps", "", ormaValue) { askSteps() }
        ormaCard = Card(this).apply { row(ormaRow) }
        screen.add(ormaCard, px(16))

        // The sky: the moon, the night and where they are read for
        screen.section("Sky", Tier.APP)
        lunaNote = text("", 13f, Kit.MUTED)
        screen.add(Card(this).apply {
            row(Row(this@SettingsActivity, "True moon phase", "At night the disc shows tonight's moon instead of a full circle.",
                Toggle(this@SettingsActivity, Prefs.luna(this@SettingsActivity)) { Prefs.setLuna(this@SettingsActivity, it); repaintAll() }))
            row(Row(this@SettingsActivity, "Notturno", "After dusk, the real night: the moon where it is and tilted as it is, gone when it has set, and the bright planets as sparks.",
                Toggle(this@SettingsActivity, Prefs.notturno(this@SettingsActivity)) { Prefs.setNotturno(this@SettingsActivity, it); repaintAll(); showNight() }))
            // Velatura (24 Dec 2026): on for every style unless turned off
            row(Row(this@SettingsActivity, "Velatura", "The sun and moon dim and soften under the real cloud, on every style, and the planets fade with them. They lift again when the sky clears.",
                Toggle(this@SettingsActivity, Velatura.on(this@SettingsActivity)) { Velatura.setOn(this@SettingsActivity, it); preview.cloud(); fillDiag() }))
            velaturaShow(this) { showOnPreview(hold = SHOW_CLOUD + 200L) { preview.showCloud() } }
        })
        screen.add(lunaNote.apply { setPadding(px(4), px(10), 0, 0) })
        // Where the sun and moon are read for: the phone's place, or Leeds until location is allowed
        placeValue = endValue("", Kit.CHAMPAGNE)
        placeRow = Row(this, "Sky over", "", placeValue) { askPlace() }
        screen.add(Card(this).apply { row(placeRow) }, px(16))
        // Sipario, the second wallpaper in this app
        screen.section("Also here", Tier.APP)
        screen.add(Card(this).apply {
            row(Row(this@SettingsActivity, "Sipario", "Five scenes. Folded, a quiet one; unfold, and the rest of the story.",
                endValue("Open", Kit.CHAMPAGNE)) { startActivity(Intent(this@SettingsActivity, SiparioActivity::class.java)) })
        })

        // Copertina (26 Nov 2026): the sleeve's colours while music plays; Show me plays five made-up sleeves
        screen.section("Copertina", Tier.FAMILY)
        screen.add(copertinaCard { showSleeves() })


        // Finish: rows of three
        screen.section("Finish", Tier.LOOK)
        Finish.values().sortedBy { it.title }.chunked(3).forEachIndexed { r, trio ->
            val finishRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            trio.forEachIndexed { i, f ->
                val t = PictureTile(this, f.title, Prefs.shownFinish(this) == f, 132,
                    { cv, w, h -> paintStill(this, cv, w, h, Prefs.shownStyle(this), f) }) { pickFinish(f) }
                finishTiles += f to t
                finishRow.addView(t, LinearLayout.LayoutParams(0, -2, 1f).apply { if (i > 0) leftMargin = px(10) })
            }
            // Seven finishes, in alphabetical order: the last row keeps the tiles' width
            repeat(3 - trio.size) { finishRow.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f).apply { leftMargin = px(10) }) }
            screen.add(finishRow, if (r > 0) px(12) else 0)
        }


        // Concentrato and its choices; Show me plays a fast fold on the wallpaper above
        screen.section("Motion", Tier.LOOK)
        screen.add(concentratoCard("A fast fold leaves the bands emptier for a moment, then they fill back in.") { showFlick() })

        // Diagnostics (technical), folded away at the foot
        diag = text("", 12.5f, Kit.MUTED)
        screen.order.at("Diagnostics", Tier.TECHNICAL)
        screen.add(Fold(this, "Diagnostics", "What the wallpaper has seen on this phone").apply { body.addView(diag) }, px(30))

        setContentView(root)
        window.decorView.setBackgroundColor(Kit.GROUND)
        stage.record(root, preview, action)
        syncWeek()
        syncTronco()
        syncPosa()
        syncOrma()
    }

    override fun onResume() {
        super.onResume()
        if (!::action.isInitialized) return
        val ours = runCatching { WallpaperManager.getInstance(this).wallpaperInfo?.packageName == packageName }.getOrDefault(false)
        action.text = if (ours) "Solco is your wallpaper" else "Set as wallpaper"
        action.background = if (ours) rounded(0, px(28).toFloat(), Kit.HAIRLINE, px(1)) else rounded(Kit.CHAMPAGNE, px(28).toFloat())
        action.setTextColor(if (ours) Kit.INK else Kit.GROUND)
        showNight()
        showPlace()
        if (Sky.hasLocation(this)) Sky.follow(this) { moved -> showPlace(); if (moved) repaintAll() }
        syncWeek()
        syncTronco()
        syncPosa()
        syncOrma()
        fillDiag()
    }

    private fun showPlace() {
        val d = Sky.day()
        val fmt = java.time.format.DateTimeFormatter.ofPattern("HH:mm")
        fun t(i: java.time.Instant?) = i?.atZone(java.time.ZoneId.systemDefault())?.format(fmt) ?: "none"
        val today = "Sunrise ${t(d.sunrise)}, sunset ${t(d.sunset)} today."
        if (Sky.hasLocation(this)) {
            placeValue.text = Sky.place.name
            placeRow.setSub(if (Sky.placeAt == 0L) "Finding where you are. $today" else "From your location. $today")
        } else {
            placeValue.text = "Use my location"
            placeRow.setSub("Leeds until location is allowed. $today")
        }
    }

    private fun askPlace() {
        if (Sky.hasLocation(this)) { Sky.follow(this) { moved -> showPlace(); if (moved) repaintAll() }; return }
        requestPermissions(arrayOf(android.Manifest.permission.ACCESS_COARSE_LOCATION), REQ_PLACE)
    }

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_PLACE) { showPlace(); Sky.follow(this) { moved -> showPlace(); if (moved) repaintAll() } }
        // The wallpaper starts counting the next time it comes into view
        if (requestCode == REQ_STEPS) { syncOrma(); preview.rebuild() }
    }

    private val version by lazy { runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() ?: "?" }

    /**
     * Every Show me plays on the live wallpaper at the top of the page (12 Dec 2026). On the cover, and
     * in any one-column window, the button that asks is often a screen or more below it, so the dawn,
     * the fast fold or the sleeves played where nobody could see them, or with only the foot of the
     * picture in view. Now the page glides up until the whole wallpaper is on the glass, the moment
     * plays once it has arrived, and when the grain comes to rest (or [hold] ms have passed) the page
     * glides back to the button, unless you have scrolled in the meantime, which leaves it where you
     * put it. Where the wallpaper has its own pane (the main screen, the cover turned) it is always in
     * view, and the moment simply plays.
     */
    private fun showOnPreview(hold: Long? = null, play: () -> Unit) {
        var v: View = preview
        var top = 0
        while (v.parent is View && v.parent !is android.widget.ScrollView) { top += v.top; v = v.parent as View }
        val sv = v.parent as? android.widget.ScrollView
        if (sv == null || sv.height <= 0) { play(); return }
        // The part of the page on the glass, clear of the status bar and the gesture bar
        val bars = sv.rootWindowInsets?.getInsets(android.view.WindowInsets.Type.systemBars())
        val seenTop = sv.scrollY + (bars?.top ?: 0) + px(12)
        val seenBottom = sv.scrollY + sv.height - (bars?.bottom ?: 0) - px(12)
        val bottom = top + preview.height
        if (top >= seenTop && bottom <= seenBottom) { play(); return }
        // The whole picture, its top a little below the status bar; never past either end of the page
        val room = sv.height - (bars?.top ?: 0) - (bars?.bottom ?: 0)
        val to = (if (preview.height + px(24) <= room) top - (bars?.top ?: 0) - (room - preview.height) / 3
                  else top - (bars?.top ?: 0) - px(12))
            .coerceIn(0, ((sv.getChildAt(0)?.height ?: 0) - sv.height).coerceAtLeast(0))
        val from = sv.scrollY
        glide(sv, from, to) {
            play()
            fun back() {
                // Only if the page is still where the glide left it: a scroll of your own wins
                if (abs(sv.scrollY - to) <= px(2)) glide(sv, sv.scrollY, from) {}
            }
            if (hold != null) preview.postDelayed({ back() }, hold)
            else preview.whenStill = { preview.postDelayed({ back() }, 650L) }
        }
    }

    /** The page's own glide: eased out, longer for a longer way, and stopped by a touch. */
    private fun glide(sv: android.widget.ScrollView, from: Int, to: Int, then: () -> Unit) {
        if (from == to) { then(); return }
        val far = abs(to - from).toFloat() / sv.height.coerceAtLeast(1)
        android.animation.ValueAnimator.ofInt(from, to).apply {
            duration = (380 + 260 * far.coerceAtMost(1.6f)).toLong()
            interpolator = android.view.animation.PathInterpolator(.2f, 0f, 0f, 1f)
            addUpdateListener { sv.scrollTo(0, it.animatedValue as Int) }
            val stop = View.OnTouchListener { _, _ -> cancel(); false }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationStart(a: android.animation.Animator) { sv.setOnTouchListener(stop) }
                override fun onAnimationCancel(a: android.animation.Animator) { cancelled = true }
                override fun onAnimationEnd(a: android.animation.Animator) {
                    sv.setOnTouchListener(null)
                    if (!cancelled) sv.postDelayed({ then() }, 90L)
                }
            })
            start()
        }
    }

    /** Plays a fast fold on the live wallpaper, bringing it into view first (see [showOnPreview]). */
    private fun showFlick() = showOnPreview { preview.flick() }

    /** Five made-up sleeves on the preview, 2.4 s each, then back to what is really playing. */
    private fun showSleeves() {
        val step = 2400L
        showOnPreview(hold = Copertina.SAMPLES.size * step + 600L) {
            Copertina.SAMPLES.forEachIndexed { i, pal ->
                preview.postDelayed({
                    Copertina.sample = pal
                    Copertina.until = System.currentTimeMillis() + step + 200L
                    preview.rebuild()
                }, i * step)
            }
            preview.postDelayed({ Copertina.sample = null; preview.rebuild() }, Copertina.SAMPLES.size * step + 250L)
        }
    }

    private fun pickStyle(s: Style) {
        if (Prefs.shownStyle(this) == s) return
        Prefs.setStyle(this, s)
        repaintDay()
        styleTiles.forEach { (k, t) -> t.refresh(k == s, false) }
        finishTiles.forEach { (_, t) -> t.refresh(t.chosen, true) }
        styleName.text = s.title
        styleNote.text = s.note
        syncTronco()
        syncPosa()
        syncOrma()
        // Orma needs the step counter: ask the first time it is chosen
        if (s == Style.ORMA && !Steps.allowed(this) && Steps.sensor(this) != null) askSteps()
        preview.rebuild(); preview.stir(1)
    }

    private fun pickFinish(f: Finish) {
        if (Prefs.shownFinish(this) == f) return
        Prefs.setFinish(this, f)
        repaintDay()
        finishTiles.forEach { (k, t) -> t.refresh(k == f, false) }
        styleTiles.forEach { (_, t) -> t.refresh(t.chosen, true) }
        preview.rebuild()
    }

    /** Turno on or off. On the first time, the week is laid out from today's choice (see [Turno.setOn]). */
    private fun pickTurno(on: Boolean) {
        Turno.setOn(this, on)
        Turno.editing = null
        showShown()
    }

    /** A day picked in the week: the tiles and the wallpaper above now show and choose for that day. */
    private fun pickDay(d: java.time.DayOfWeek) {
        if (Turno.shownDay() == d) return
        Turno.editing = d
        showShown()
        preview.stir(1)
    }

    /** Everything that shows the style and finish, after the day shown (or Turno itself) changed. */
    private fun showShown() {
        val s = Prefs.shownStyle(this); val f = Prefs.shownFinish(this)
        // Only the tiles whose picture changed are painted again: the styles are drawn in the finish,
        // the finishes in the style, and each still takes a moment
        val styleWas = styleTiles.firstOrNull { it.second.chosen }?.first
        val finishWas = finishTiles.firstOrNull { it.second.chosen }?.first
        styleTiles.forEach { (k, t) -> t.refresh(k == s, f != finishWas) }
        finishTiles.forEach { (k, t) -> t.refresh(k == f, s != styleWas) }
        styleName.text = s.title
        styleNote.text = s.note
        syncWeek()
        syncTronco()
        syncPosa()
        syncOrma()
        preview.rebuild()
    }

    /**
     * The small wallpapers whose pairing changed: the picked day's, and the day it swapped with when the
     * style or finish chosen was that day's (every day wears its own).
     */
    private fun repaintDay() {
        if (!Turno.on(this)) return
        val d = Turno.shownDay()
        dayTiles.forEach { (k, t) -> if (k == d || k == Turno.swapped) t.refresh(k == d, true) }
        syncWeek()
    }

    private fun syncWeek() {
        val on = Turno.on(this)
        weekStrip.visibility = if (on) View.VISIBLE else View.GONE
        if (!on) return
        val shown = Turno.shownDay()
        dayTiles.forEach { (k, t) -> t.refresh(k == shown, false) }
        val worn = Turno.wornDay().dayOfWeek
        fun name(d: java.time.DayOfWeek) = d.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.getDefault())
        val (s, f) = Turno.of(this, shown)
        val pairing = "${name(shown)}: ${s.title} in ${f.title}"
        val next = Turno.nextDawn()?.atZone(java.time.ZoneId.systemDefault())
        val arrives = next?.let { "${name(worn.plus(1))}'s arrives at dawn, ${it.format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))}." }
            ?: "${name(worn.plus(1))}'s arrives at midnight, with no sunrise here."
        val swap = Turno.swapped?.let { o -> Turno.of(this, o).let { (os, of) -> " ${name(o)} takes ${os.title} in ${of.title}, so no two days match." } } ?: ""
        Turno.swapped = null
        weekLine.text = (if (shown == worn) "$pairing, worn now. $arrives" else "$pairing, from that day's dawn.") + swap
    }

    private fun showNight() { lunaNote.text = runCatching { Notturno.describe(Prefs.notturno(this)) }.getOrDefault("") }

    private fun repaintAll() {
        dayTiles.forEach { (_, t) -> t.refresh(t.chosen, true) }
        styleTiles.forEach { (_, t) -> t.refresh(t.chosen, true) }
        finishTiles.forEach { (_, t) -> t.refresh(t.chosen, true) }
        preview.rebuild()
    }

    private fun syncTronco() {
        val on = Prefs.shownStyle(this) == Style.TRONCO
        troncoCard.visibility = if (on) View.VISIBLE else View.GONE
        if (on) { val n = Growth.days(this); troncoCount.text = if (n == 1) "1 day" else "$n days" }
    }

    private fun syncPosa() {
        val s = Prefs.shownStyle(this)
        val on = s == Style.TRONCO || s == Style.STAGIONE
        posaCard.visibility = if (on) View.VISIBLE else View.GONE
        if (!on) return
        val how = if (s == Style.TRONCO) "Rings rise past each Cerniera widget like wood past a knot, and keep their width."
            else "Rays part round each Cerniera widget and close by their tips, and keep their length."
        val seen = Posa.read(this, 0, 0)
        posaRow.setSub(when {
            !Posa.on(this) -> how
            seen == null -> "$how Needs the latest Fold Widgets on this phone."
            !seen.live -> "$how Waiting for Live mode, which is off in Fold Widgets."
            else -> how
        })
    }

    private fun syncOrma() {
        val on = Prefs.shownStyle(this) == Style.ORMA
        ormaCard.visibility = if (on) View.VISIBLE else View.GONE
        if (!on) return
        when {
            Steps.sensor(this) == null -> { ormaValue.text = "No counter"; ormaRow.setSub("This phone has no step counter, so the sand stays smooth. The picture above is a sample day.") }
            !Steps.allowed(this) -> { ormaValue.text = "Allow"; ormaRow.setSub("Allow physical activity so your steps can press the sand. Counted on the phone by its own step counter; nothing leaves it. Until then the picture above is a sample day.") }
            else -> {
                val n = Steps.count(this)
                ormaValue.text = "%,d".format(n)
                fun say(per: Int) = ormaRow.setSub(if (n == 0) "Counting from when it was allowed; the trail begins with your next steps. Until then the picture above is a sample day."
                    else "Each print is about $per steps on this screen. Counted as long as Solco is your wallpaper, whichever style is showing.")
                say(100)
                if (n > 0) {
                    // What a print stands for depends on how much of the walk fits this screen: worked out away from the screen's thread
                    val b = windowManager.currentWindowMetrics.bounds
                    val dp = resources.displayMetrics.density
                    Thread {
                        val per = runCatching {
                            Scene(b.width(), b.height(), dp, Style.ORMA, FloatArray(0), walk = Steps.today(this),
                                walkNow = Steps.nowMinute(), walkDay = java.time.LocalDate.now().toEpochDay()).perPrint
                        }.getOrDefault(100)
                        runOnUiThread { if (Prefs.shownStyle(this) == Style.ORMA && Steps.allowed(this)) say(per) }
                    }.start()
                }
            }
        }
    }

    private fun askSteps() {
        if (Steps.allowed(this) || Steps.sensor(this) == null) return
        requestPermissions(arrayOf(android.Manifest.permission.ACTIVITY_RECOGNITION), REQ_STEPS)
    }

    private fun fillDiag() {
        val p = Prefs.of(this)
        val hinge = p.contains("hinge_sensor").let { has ->
            if (!has) (getSystemService(SENSOR_SERVICE) as? SensorManager)?.getDefaultSensor(Sensor.TYPE_HINGE_ANGLE) != null
            else p.getBoolean("hinge_sensor", false)
        }
        diag.text = listOf(
            "Cover screen: " + (p.getString("seen_cover", null) ?: "not drawn yet"),
            "Main screen: " + (p.getString("seen_main", null) ?: "not drawn yet"),
            "Hinge sensor: " + if (hinge) "present" else "absent",
            "Last fold: " + (p.getString("last_fold", null) ?: "none yet"),
            "Fold log (newest first):\n" + (p.getString("fold_log", null) ?: "nothing yet"),
            "Drawn on the cover: " + (Gpu.get(this, "drew_cover") ?: "never"),
            "Drawn on the main screen: " + (Gpu.get(this, "drew_main") ?: "never"),
            "GPU: " + (Gpu.get(this, "gpu") ?: "not seen yet"),
            "GPU problem: " + (Gpu.get(this, "gl_error") ?: "none"),
            "Widgets seen: " + Posa.read(this, windowManager.currentWindowMetrics.bounds.width(), windowManager.currentWindowMetrics.bounds.height()).let {
                if (it == null) "Fold Widgets can't say" else if (!it.live) "Live mode off" else "${it.places.size} on this screen's last page" },
            "Cloud over ${Sky.place.name}: " + Velatura.describe(this),
            "Tronco record began: " + Growth.start(this),
            "Step counter: " + (if (Steps.sensor(this) == null) "absent" else if (Steps.allowed(this)) "allowed, ${Steps.count(this)} steps today" else "present, not allowed"),
            "Version: $version",
        ).joinToString("\n")
    }

    private fun setWallpaper() {
        try {
            startActivity(Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).putExtra(
                WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT, ComponentName(this, SolcoWallpaperService::class.java)))
        } catch (e: Exception) {
            runCatching { startActivity(Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER)) }
        }
    }

    companion object {
        private const val REQ_PLACE = 7
        private const val REQ_STEPS = 8
        /** How it works, folded under the one line at the top of Settings. */
        val DOCTRINE_NOTES = listOf(
            "One body of grain" to "The grain is one body: a finger pushes the grain under it, and the grain around it yields and follows, then everything springs home.",
            "A fast fold" to "A fast fold leaves the bands emptier for a moment, so only the swing's trajectory reads; they fill back in as the grain settles.",
            "Nothing to press" to "Nothing on the wallpaper is a control. The sun or moon, the battery's tide and the day's ring are read from the grain itself.",
            "Round your widgets" to "In Tronco and Stagione the grain settles round Cerniera's widgets when a page comes to rest, and flows home on a page without them. The day's rings keep their width and the year's rays their length. It needs Live mode in Fold Widgets.",
            "Under the cloud" to "The sun and moon wear the cloud that is really over you: a thin veil softens them, an overcast greys them and all but hides the planets, and they lift when it clears. While Solco is on screen it asks Open-Meteo at most every 20 minutes, sending only your place to about a kilometre.",
            "Nothing moves at rest" to "Frames are drawn only when a fold, a finger, a page, the minute, the battery, the weather or a step moves something.",
        )
    }
}

/** How it works (30 Nov 2026): a folded card of plain notes, near the top of the page. */
fun android.content.Context.howItWorks(sub: String, notes: List<Pair<String, String>>): android.view.View =
    com.cerniera.kit.Fold(this, "How it works", sub).apply {
        val ctx = this@howItWorks
        notes.forEachIndexed { i, (name, words) ->
            body.addView(ctx.text(name, 15f, Kit.INK, 500), android.widget.LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.px(if (i == 0) 2 else 14) })
            body.addView(ctx.text(words, 13.5f, Kit.MUTED, 400), android.widget.LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.px(3) })
        }
    }

/**
 * The chosen style's note under the live wallpaper (3 Dec 2026). Centred like the picture above it and
 * kept to a readable measure; always as tall as the longest note at this width, so the wallpaper and
 * Set as wallpaper stay where they are whichever style is chosen. In a window too short for it (a small
 * pop-up), it steps aside so the action stays in view; the style's name stays.
 */
class StyleNote(c: android.content.Context, note: String) : TextView(c), Yields {
    init {
        text = note
        textSize = 13.5f
        setTextColor(Kit.MUTED)
        gravity = Gravity.CENTER_HORIZONTAL
        setLineSpacing(0f, 1.12f)
        val side = c.px(6)
        setPadding(side, 0, side, 0)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val avail = MeasureSpec.getSize(widthMeasureSpec)
        val cap = context.px(420)
        val w = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED) cap else minOf(avail, cap)
        val inner = (w - paddingLeft - paddingRight).coerceAtLeast(1)
        val tallest = Style.values().maxOf { s ->
            android.text.StaticLayout.Builder.obtain(s.note, 0, s.note.length, paint, inner)
                .setLineSpacing(lineSpacingExtra, lineSpacingMultiplier).setIncludePad(includeFontPadding).build().height
        }
        super.onMeasure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), heightMeasureSpec)
        setMeasuredDimension(w, maxOf(measuredHeight, tallest + paddingTop + paddingBottom))
    }
}
