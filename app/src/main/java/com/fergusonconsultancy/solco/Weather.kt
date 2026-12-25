package com.fergusonconsultancy.solco

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * The weather outside now: precipitation (mm in the last hour), snowfall (cm), the WMO weather code,
 * cloud cover (%), wind at 10 m (m/s) and the direction it blows from (degrees). [today] is the rain
 * fallen here since midnight, mm. Scia, Deserto and Orma read the wind (Deserto's plume stays down in rain);
 * the rest is still read and stored so the reading keeps its shape.
 */
data class Wx(
    val precip: Float, val snow: Float, val code: Int, val cloud: Float,
    val wind: Float, val dir: Float, val at: Long, val today: Float = 0f,
) {
    companion object {
        /** Before the first reading, or when it is too old to trust: a plain overcast sky. */
        val OVERCAST = Wx(0f, 0f, 3, 80f, 0f, 270f, 0L)
        /** For the tile: steady rain on a south-westerly, a Leeds afternoon. */
        val SAMPLE = Wx(2.2f, 0f, 63, 95f, 7f, 250f, 0L, 6f)
    }
}

/**
 * The weather's source (24 Nov 2026): Open-Meteo's current conditions for the sky's place, the same
 * no-key service Cielo reads. Asked only while the wallpaper (or Settings' preview) is on screen, for
 * Velatura's cloud on every style and for Scia's, Deserto's and Orma's wind, at most every 20 minutes (the
 * service updates every 15), and kept on the phone so a fold never waits for the network. Nothing is sent but the place's latitude and longitude, rounded to two places.
 */
object Weather {
    private const val KEY = "wx"
    /** Velatura: today's and tomorrow's cloud by the hour, "first hour (epoch s)|%,%,…", for when the last reading has aged. */
    private const val CLOUD = "wx_cloud"
    private const val EVERY = 20 * 60_000L
    /** Older than this, a reading no longer says what is falling now. */
    private const val STALE = 3 * 3_600_000L

    @Volatile private var lastTry = 0L
    @Volatile private var busy = false

    fun now(c: Context): Wx? {
        val s = Prefs.of(c).getString(KEY, null) ?: return null
        val a = s.split(":").mapNotNull { it.toDoubleOrNull() }
        // Seven numbers before 28 Nov 2026; the eighth is today's rain so far
        if (a.size != 7 && a.size != 8) return null
        val at = a[6].toLong() * 1000L
        if (System.currentTimeMillis() - at > STALE) return null
        // Today's rain belongs to the day it was read on
        val sameDay = java.time.Instant.ofEpochMilli(at).atZone(java.time.ZoneId.systemDefault()).toLocalDate() == java.time.LocalDate.now()
        val today = if (a.size == 8 && sameDay) a[7].toFloat() else 0f
        return Wx(a[0].toFloat(), a[1].toFloat(), a[2].toInt(), a[3].toFloat(), a[4].toFloat(), a[5].toFloat(), at, today)
    }

    /** The kept forecast of cloud: when its first hour starts (epoch ms), and each hour's cover in %. */
    fun cloudHours(c: Context): Pair<Long, FloatArray> {
        val p = (Prefs.of(c).getString(CLOUD, null) ?: "").split("|")
        val from = p.getOrNull(0)?.toLongOrNull() ?: return 0L to FloatArray(0)
        val hours = p.getOrNull(1)?.split(",")?.map { it.toFloatOrNull() ?: Float.NaN }?.toFloatArray() ?: FloatArray(0)
        return from * 1000L to hours
    }

    /** Whether anything on screen reads the weather: Velatura on any style, or a style that reads the wind. */
    @JvmStatic fun wanted(c: Context, s: Style) = s.readsWeather || Velatura.on(c)

    /** The sky's place has moved to another town: what was read for the last one no longer holds. */
    fun moved(c: Context) {
        Prefs.of(c).edit().remove(KEY).remove(CLOUD).apply()
        lastTry = 0L
    }

    /** True if a new reading should be asked for. */
    fun due(c: Context): Boolean {
        val t = System.currentTimeMillis()
        if (busy || t - lastTry < EVERY) return false
        val have = now(c)
        return have == null || t - have.at >= EVERY
    }

    /** Asks for the weather off the main thread, then calls [done] with true if what is falling changed. */
    fun fetch(c: Context, done: (Boolean) -> Unit) {
        if (busy) return
        busy = true
        lastTry = System.currentTimeMillis()
        val app = c.applicationContext
        Thread {
            var changed = false
            try {
                val p = Sky.place
                val url = URL("https://api.open-meteo.com/v1/forecast?latitude=%.2f&longitude=%.2f".format(java.util.Locale.ROOT, p.lat, p.lon) +
                    "&current=precipitation,snowfall,weather_code,cloud_cover,wind_speed_10m,wind_direction_10m&wind_speed_unit=ms" +
                    "&hourly=precipitation,cloud_cover&timezone=auto&forecast_days=2")
                val conn = (url.openConnection() as HttpURLConnection).apply { connectTimeout = 10_000; readTimeout = 10_000 }
                try {
                    if (conn.responseCode == 200) {
                        val root = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                        val cur = root.getJSONObject("current")
                        // Today's rain so far: the place's hours from midnight up to now (local times, so they compare as text)
                        var today = 0.0
                        runCatching {
                            val now = cur.getString("time")
                            val hr = root.getJSONObject("hourly")
                            val times = hr.getJSONArray("time"); val mm = hr.getJSONArray("precipitation")
                            for (i in 0 until times.length()) if (times.getString(i) <= now) today += mm.optDouble(i, 0.0)
                        }
                        // Velatura: the cloud hour by hour from the place's midnight
                        val cloud = runCatching {
                            val hr = root.getJSONObject("hourly")
                            val from = java.time.LocalDateTime.parse(hr.getJSONArray("time").getString(0)).toEpochSecond(java.time.ZoneOffset.UTC) - root.optLong("utc_offset_seconds", 0L)
                            val cc = hr.getJSONArray("cloud_cover")
                            "$from|" + (0 until cc.length()).joinToString(",") { cc.optDouble(it, Double.NaN).toString() }
                        }.getOrNull()
                        val wx = Wx(
                            cur.optDouble("precipitation", 0.0).toFloat(), cur.optDouble("snowfall", 0.0).toFloat(),
                            cur.optInt("weather_code", 3), cur.optDouble("cloud_cover", 80.0).toFloat(),
                            cur.optDouble("wind_speed_10m", 0.0).toFloat(), cur.optDouble("wind_direction_10m", 270.0).toFloat(),
                            System.currentTimeMillis(), today.toFloat(),
                        )
                        // Orma's record of the day's wind, kept whichever weather style asked
                        Gusts.record(app, wx.wind)
                        val was = now(app)
                        changed = was == null || was.copy(at = 0L) != wx.copy(at = 0L)
                        // Kept as plain numbers; "wx" is not a look key, so the renderer picks it up on its own refresh
                        Prefs.of(app).edit().putString(KEY, listOf(wx.precip, wx.snow, wx.code, wx.cloud, wx.wind, wx.dir, wx.at / 1000L, wx.today).joinToString(":")).putString(CLOUD, cloud).apply()
                    }
                } finally {
                    conn.disconnect()
                }
            } catch (_: Throwable) {
                // Offline, or the service is away: the last reading stands until it grows stale
            } finally {
                busy = false
            }
            done(changed)
        }.start()
    }
}
