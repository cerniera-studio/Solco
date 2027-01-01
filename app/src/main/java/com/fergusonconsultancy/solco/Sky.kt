package com.fergusonconsultancy.solco

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import com.cerniera.kit.Sky as KitSky
import com.cerniera.kit.moonAt
import com.cerniera.kit.planets

/**
 * The disc's force: the real sky, read from the Kit's [KitSky] for the phone's place.
 *
 * By day the disc follows the sun's true altitude. 0 is the horizon, and 1 is the highest the sun
 * ever climbs at this latitude (midsummer noon), so the season shows: in a Leeds December the disc
 * stays low all day, in June it rides high. By night it is the moon, riding an arc from sunset to
 * the next sunrise. Sunrise and sunset are the real ones, not 06:00 and 18:00.
 */
data class SkyState(
    val day: Boolean, val alt: Float, val phase: Float, val minutes: Int,
    /** Notturno: false while the real moon is below the horizon, so no disc is drawn. */
    val shown: Boolean = true,
    /** Notturno: which way the moon's lit side faces, degrees clockwise from up; NaN draws it lit to the side as before. */
    val limb: Float = Float.NaN,
    /** Notturno: the bright planets up after civil dusk. */
    val sparks: List<Spark> = emptyList(),
    /** Which way the sun or moon stands, degrees clockwise from north (1 Jan 2027, for the one sky of Deserto, Orma and Sentiero). */
    val az: Float = 180f,
    /** The sun itself, up or down: its height in degrees and its direction, for the glow it leaves along the horizon. */
    val sunAlt: Float = if (day) 20f else -30f,
    val sunAz: Float = az,
    /** The moon when it shares the day with the sun; null when it is down, too thin to see or too near the sun. */
    val dayMoon: DayMoon? = null,
)

/** The moon by day: where it stands, as [SkyState.alt] and [SkyState.az], how much is lit, and which way that faces. */
data class DayMoon(val alt: Float, val az: Float, val lit: Float, val limb: Float)

/**
 * A planet as a spark of light (Notturno). [alt] is scaled as the disc's is (0 the horizon, 1 the
 * highest it could climb here); [west] 0 for due east to 1 for due west; [size] 0 to 1 by brightness.
 */
data class Spark(val name: String, val alt: Float, val west: Float, val size: Float, val az: Float = 90f + 180f * west)

object Sky {

    /** Where the sky is read from: the phone's last place, or Leeds until there has been one. */
    @Volatile var place: KitSky.Place = KitSky.Place.LEEDS
        private set
    /** When [place] came from the phone, epoch ms; 0 for the Leeds fallback. */
    @Volatile var placeAt = 0L
        private set

    /** Loads the kept place. Called once from [SolcoApp]. */
    fun load(c: Context) {
        val p = Prefs.of(c)
        val name = p.getString("sky_name", null) ?: return
        place = KitSky.Place(name, p.getFloat("sky_lat", 0f).toDouble(), p.getFloat("sky_lon", 0f).toDouble())
        placeAt = p.getLong("sky_at", 0L)
    }

    fun hasLocation(c: Context) = c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /**
     * Takes the phone's place, only while Settings is open (Solco never reads location in the
     * background). Coarse location only: a few kilometres moves sunrise by seconds. Asks for a
     * fresh fix when there is no recent one, and calls [done] with true if the place changed.
     */
    fun follow(c: Context, done: (Boolean) -> Unit) {
        if (!hasLocation(c)) { done(false); return }
        val lm = c.getSystemService(LocationManager::class.java) ?: run { done(false); return }
        // Naming the place can touch the network, so it is done off the main thread
        fun finish(loc: Location?) = Thread {
            val moved = loc?.let { runCatching { keep(c, it) }.getOrDefault(false) } ?: false
            c.mainExecutor.execute { done(moved) }
        }.start()
        val last = listOf(LocationManager.FUSED_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)
            .mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .maxByOrNull { it.time }
        if (last != null && System.currentTimeMillis() - last.time < 6 * 3_600_000L) { finish(last); return }
        val provider = listOf(LocationManager.FUSED_PROVIDER, LocationManager.NETWORK_PROVIDER)
            .firstOrNull { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) }
        if (provider == null) { finish(last); return }
        runCatching { lm.getCurrentLocation(provider, null, c.mainExecutor) { loc -> finish(loc ?: last) } }
            .onFailure { finish(last) }
    }

    private fun keep(c: Context, loc: Location): Boolean {
        val name = runCatching {
            @Suppress("DEPRECATION")
            android.location.Geocoder(c).getFromLocation(loc.latitude, loc.longitude, 1)
                ?.firstOrNull()?.let { it.locality ?: it.subAdminArea ?: it.adminArea }
        }.getOrNull() ?: "Here"
        val moved = abs(loc.latitude - place.lat) > 0.01 || abs(loc.longitude - place.lon) > 0.01 || placeAt == 0L
        // Another town has its own weather; a few streets do not
        val far = abs(loc.latitude - place.lat) > 0.1 || abs(loc.longitude - place.lon) > 0.1
        placeAt = System.currentTimeMillis()
        if (!moved) return false
        place = KitSky.Place(name, loc.latitude, loc.longitude)
        synchronized(days) { days.clear() }
        if (far) Weather.moved(c)
        // "sky_at" is a look key: writing it redraws the wallpaper with the new sky, so only on a move
        Prefs.of(c).edit().putString("sky_name", name).putFloat("sky_lat", loc.latitude.toFloat())
            .putFloat("sky_lon", loc.longitude.toFloat()).putLong("sky_at", placeAt).apply()
        return true
    }

    // One SunDay per local date and place: Sipario asks every frame.
    private val days = HashMap<String, KitSky.SunDay>()

    fun day(date: LocalDate = LocalDate.now(), zone: ZoneId = ZoneId.systemDefault()): KitSky.SunDay {
        val p = place
        val key = "$date|${p.lat}|${p.lon}|$zone"
        synchronized(days) {
            days[key]?.let { return it }
            if (days.size > 8) days.clear()
            return KitSky.day(p, date, zone).also { days[key] = it }
        }
    }

    /**
     * The sky now. With [notturno] on, the night is the real one (19 Nov 2026): the disc is the
     * moon at its true height, phase and tilt, absent while it is set, and after civil dusk the
     * bright planets come out as sparks. Off, the moon rides the old arc from sunset to sunrise.
     */
    fun now(notturno: Boolean = false, at: Instant = Instant.now()): SkyState {
        val zone = ZoneId.systemDefault()
        val local = at.atZone(zone)
        val minutes = local.hour * 60 + local.minute
        val sun = KitSky.sun(place, at)
        val phase = KitSky.moon(at).fraction.toFloat()
        if (sun.up) {
            // Highest the sun climbs here all year: midsummer noon, never above the zenith
            val top = min(90.0, 90 - abs(place.lat) + 23.44)
            val a = (sin(Math.toRadians(sun.altitude.coerceAtLeast(0.0))) / sin(Math.toRadians(top))).coerceIn(0.0, 1.0)
            return SkyState(true, a.toFloat(), phase, minutes, az = sun.azimuth.toFloat(), sunAlt = sun.altitude.toFloat(),
                dayMoon = if (notturno) byDay(at, sun.azimuth, sun.altitude) else null)
        }
        if (notturno) return night(at, sun.altitude, sun.azimuth, minutes)
        // Night: the moon's arc from the last sunset to the next sunrise
        val today = local.toLocalDate()
        val before = if (local.hour < 12) day(today.minusDays(1), zone).sunset else day(today, zone).sunset
        val after = if (local.hour < 12) day(today, zone).sunrise else day(today.plusDays(1), zone).sunrise
        val prog = if (before != null && after != null && after.isAfter(before))
            ((at.toEpochMilli() - before.toEpochMilli()).toDouble() / (after.toEpochMilli() - before.toEpochMilli())).coerceIn(0.0, 1.0)
        else .5 // polar night or day: no sunset or sunrise to measure from
        return SkyState(false, sin(PI * prog).toFloat(), phase, minutes, az = (90 + 180 * prog).toFloat(),
            sunAlt = sun.altitude.toFloat(), sunAz = sun.azimuth.toFloat())
    }

    /** The moon in daylight, when there is enough of it to see and it stands clear of the sun. */
    private fun byDay(at: Instant, sunAz: Double, sunAlt: Double): DayMoon? {
        val m = KitSky.moonAt(place, at)
        if (!m.up || m.illumination < .08) return null
        val apart = sin(Math.toRadians(sunAlt)) * sin(Math.toRadians(m.altitude)) +
            cos(Math.toRadians(sunAlt)) * cos(Math.toRadians(m.altitude)) * cos(Math.toRadians(sunAz - m.azimuth))
        if (apart > .82) return null
        // On the sun's own scale, so the two stand to one another as they do outside
        val top = min(90.0, 90 - abs(place.lat) + 23.44)
        return DayMoon((sin(Math.toRadians(m.altitude)) / sin(Math.toRadians(top))).coerceIn(0.0, 1.0).toFloat(), m.azimuth.toFloat(), m.illumination.toFloat(), m.brightLimb.toFloat())
    }

    /** A moon's or planet's height as a share of the highest the moon can climb here: the sun's midsummer height plus the moon's 5 degree tilt. */
    private fun moonHeight(alt: Double): Float {
        val top = min(90.0, 90 - abs(place.lat) + 28.6)
        return (sin(Math.toRadians(alt.coerceAtLeast(0.0))) / sin(Math.toRadians(top))).coerceIn(0.0, 1.0).toFloat()
    }

    private fun night(at: Instant, sunAlt: Double, sunAz: Double, minutes: Int): SkyState {
        val m = KitSky.moonAt(place, at)
        fun scaled(alt: Double) = moonHeight(alt)
        // The phase the painter draws (0 new, 0.5 full), from the moon's true lit share
        val base = (acos((1 - 2 * m.illumination).coerceIn(-1.0, 1.0)) / (2 * PI)).toFloat()
        val phase = if (m.waxing) base else 1f - base
        val sparks = if (sunAlt > KitSky.CIVIL) emptyList() else KitSky.planets(place, at).filter { it.visible }.map {
            Spark(it.name, scaled(it.altitude), ((it.azimuth - 90.0) / 180.0).coerceIn(0.0, 1.0).toFloat(),
                ((2.5 - it.magnitude) / 6.5).coerceIn(0.0, 1.0).toFloat(), it.azimuth.toFloat())
        }
        return SkyState(false, scaled(m.altitude), phase, minutes, shown = m.up, limb = m.brightLimb.toFloat(), sparks = sparks,
            az = m.azimuth.toFloat(), sunAlt = sunAlt.toFloat(), sunAz = sunAz.toFloat())
    }

    /** 0 is new, 0.5 full. From the Kit (the mean month, good to about a day). */
    fun moonPhase(ms: Long): Float = KitSky.moon(Instant.ofEpochMilli(ms)).fraction.toFloat()

    fun phaseName(p: Float): String = KitSky.MoonPhase(p.toDouble(), (1 - kotlin.math.cos(2 * PI * p)) / 2).label
}
