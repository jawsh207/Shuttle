package app.shuttle.assistant.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** Sunrise and sunset against published times (NOAA's calculator), to within a few minutes. */
class SunTest {

    private fun near(expected: String, got: LocalTime?) {
        val diff = kotlin.math.abs(ChronoUnit.MINUTES.between(LocalTime.parse(expected), got!!))
        assertTrue("expected about $expected, got $got", diff <= 3)
    }

    @Test
    fun bostonInWinterAndSummer() {
        val zone = ZoneId.of("America/New_York")
        val winter = Sun.times(42.36, -71.06, LocalDate.of(2026, 12, 21), zone)
        near("07:11", winter.rise)
        near("16:15", winter.set)
        val summer = Sun.times(42.36, -71.06, LocalDate.of(2026, 6, 21), zone)
        near("05:07", summer.rise)
        near("20:25", summer.set)
    }

    @Test
    fun farNorthAndReport() {
        val tromso = Sun.times(69.65, 18.96, LocalDate.of(2026, 6, 21), ZoneId.of("Europe/Oslo"))
        assertTrue(tromso.alwaysUp)
        assertEquals("The sun doesn't set in Tromsø today.", Sun.report(tromso, "Tromsø", "today", false))
        val polarNight = Sun.times(69.65, 18.96, LocalDate.of(2026, 12, 21), ZoneId.of("Europe/Oslo"))
        assertEquals("The sun doesn't rise in Tromsø today.", Sun.report(polarNight, "Tromsø", "today", false))
        val day = Sun.Day(LocalTime.of(7, 11), LocalTime.of(16, 15))
        assertEquals("Sunrise **7:11 AM** and sunset **4:15 PM** in your area today (9 hours 4 minutes of daylight).", Sun.report(day, "your area", "today", false))
    }
}
