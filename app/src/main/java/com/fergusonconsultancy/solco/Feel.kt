package com.fergusonconsultancy.solco

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import kotlin.math.hypot

/**
 * The sand under the fingertip (2 Jan 2027). Mechack: "I want the user to 'feel' it." The phone's own touch motor answers what
 * [Furrow.feel] says the finger met: the faintest of its ticks for the grain, a firmer one for the crest of a ripple or a raked
 * line, so the ground is felt as it is seen. It follows the phone's own touch vibration setting, and [Prefs.feel] turns it off.
 *
 * On the home screen a finger is mostly on its way to another page, so there a flick passes in silence: only a finger that stays
 * and draws is answered.
 */
class Feel(private val c: Context, private val home: Boolean) {
    private val motor: Vibrator? = (c.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator?.takeIf { it.hasVibrator() }
    private val fine = motor?.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, VibrationEffect.Composition.PRIMITIVE_TICK) == true
    private val dp = c.resources.displayMetrics.density
    private var last = 0L
    private var downAt = 0L; private var x0 = 0f; private var y0 = 0f; private var t0 = 0L; private var pace = 0f

    /** The finger is at [x], [y], having met [met]. */
    fun touch(x: Float, y: Float, down: Boolean, met: Float) {
        val now = SystemClock.uptimeMillis()
        if (!down) { downAt = 0L; return }
        if (downAt == 0L) { downAt = now; pace = 0f }
        else if (now > t0) pace += (hypot(x - x0, y - y0) / dp / (now - t0) * 1000f - pace) * .4f
        x0 = x; y0 = y; t0 = now
        if (met <= 0f || motor == null || !Prefs.feel(c)) return
        if (home && (now - downAt < 160L || pace > 700f)) return
        val crest = met > .4f
        // No faster than a fingertip can tell apart; a crest is never lost behind a grain
        if (now - last < (if (crest) 26L else 42L)) return
        last = now
        runCatching { play(met, crest) }
    }

    private fun play(met: Float, crest: Boolean) {
        val e = if (fine) VibrationEffect.startComposition().addPrimitive(
            if (crest) VibrationEffect.Composition.PRIMITIVE_TICK else VibrationEffect.Composition.PRIMITIVE_LOW_TICK, (if (crest) met * .62f else met * 1.3f).coerceIn(.05f, 1f)).compose()
            // A motor without the fine ticks answers the crests alone: its one tick at every grain would only buzz
            else if (crest) VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK) else return
        if (Build.VERSION.SDK_INT >= 33) motor!!.vibrate(e, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH))
        else @Suppress("DEPRECATION") motor!!.vibrate(e, android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_ASSISTANCE_SONIFICATION).build())
    }
}
