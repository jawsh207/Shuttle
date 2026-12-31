package app.shuttle.assistant.engine

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin

/**
 * Sunrise and sunset for a place and day, worked out on the phone with the usual sunrise
 * equation (as NOAA's calculator, to within a minute or two), so it needs no network: the
 * weather services Shuttle uses don't send these. The weather tool runs it for
 * `weather what=sun` ("when is sunset", "sunrise tomorrow in Paris"). Pure Kotlin, unit-tested.
 */
object Sun {

    /** Sunrise and sunset, or null for either when the sun doesn't cross the horizon that day. */
    data class Day(val rise: LocalTime?, val set: LocalTime?, val alwaysUp: Boolean = false)

    private fun rad(d: Double) = Math.toRadians(d)
    private fun deg(r: Double) = Math.toDegrees(r)

    fun times(latitude: Double, longitude: Double, date: LocalDate, zone: ZoneId): Day {
        // Days since noon on January 1, 2000 (J2000).
        val n = date.toEpochDay() - LocalDate.of(2000, 1, 1).toEpochDay() + 0.0008
        val jStar = n - longitude / 360.0
        val m = (357.5291 + 0.98560028 * jStar) % 360
        val c = 1.9148 * sin(rad(m)) + 0.02 * sin(rad(2 * m)) + 0.0003 * sin(rad(3 * m))
        val lambda = (m + c + 180 + 102.9372) % 360
        val transit = 2451545.0 + jStar + 0.0053 * sin(rad(m)) - 0.0069 * sin(rad(2 * lambda))
        val decl = asin(sin(rad(lambda)) * sin(rad(23.4397)))
        // The sun's centre 0.833° below the horizon: refraction and the sun's own size.
        val cosH = (sin(rad(-0.833)) - sin(rad(latitude)) * sin(decl)) / (cos(rad(latitude)) * cos(decl))
        if (cosH < -1) return Day(null, null, alwaysUp = true)
        if (cosH > 1) return Day(null, null)
        val h = deg(acos(cosH))
        fun at(julian: Double): LocalTime {
            val millis = ((julian - 2440587.5) * 86_400_000.0).toLong()
            return Instant.ofEpochMilli(millis).atZone(zone).toLocalTime().withSecond(0).withNano(0)
        }
        return Day(at(transit - h / 360), at(transit + h / 360))
    }

    /** "Sunrise 7:20 AM and sunset 4:38 PM in Boston today (9 hours 18 minutes of daylight)." */
    fun report(day: Day, placeName: String, dayName: String, use24h: Boolean): String {
        val f = DateTimeFormatter.ofPattern(if (use24h) "H:mm" else "h:mm a", Locale.US)
        val where = "in $placeName $dayName".trim()
        if (day.rise == null || day.set == null) {
            return if (day.alwaysUp) "The sun doesn't set $where." else "The sun doesn't rise $where."
        }
        val light = Duration.between(day.rise, day.set).let { if (it.isNegative) it.plusDays(1) else it }
        val h = light.toHours()
        val m = light.toMinutes() % 60
        return "Sunrise **${day.rise.format(f)}** and sunset **${day.set.format(f)}** $where ($h hours $m minutes of daylight)."
    }
}
