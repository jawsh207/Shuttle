package app.shuttle.assistant.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.LocalTime

class RepeatTest {

    // A Tuesday afternoon.
    private val now = LocalDateTime.of(2026, 12, 29, 14, 10)
    private val clock = { t: LocalTime -> t.toString() }

    @Test
    fun howOftenAsSaid() {
        assertEquals(Repeat(everyMinutes = 240), Repeat.parse("every 4 hours", now))
        assertEquals(Repeat(everyMinutes = 30), Repeat.parse("every thirty minutes", now))
        assertEquals(Repeat(everyMinutes = 60), Repeat.parse("hourly", now))
        assertEquals(Repeat(everyMinutes = 2880), Repeat.parse("every other day", now))
        assertEquals(Repeat(days = DayOfWeek.entries.toSet(), times = listOf(LocalTime.of(8, 0))), Repeat.parse("every day at 8am", now))
        assertEquals(Repeat(days = DayOfWeek.entries.toSet(), times = listOf(LocalTime.of(9, 0))), Repeat.parse("every morning", now))
        assertEquals(Repeat(days = DayOfWeek.entries.take(5).toSet(), times = listOf(LocalTime.of(7, 30))), Repeat.parse("every weekday at 7:30am", now))
        assertEquals(Repeat(days = setOf(DayOfWeek.MONDAY, DayOfWeek.THURSDAY), times = listOf(LocalTime.of(18, 0))), Repeat.parse("on mondays and thursdays at 6pm", now))
        assertEquals(setOf(DayOfWeek.FRIDAY), Repeat.parse("every friday", now)?.days)
    }

    @Test
    fun notRepeats() {
        listOf("on friday", "tomorrow at 8", "at 6pm", "every 2 minutes", "every 4 hours at 8", "every blue moon").forEach { assertNull(it, Repeat.parse(it, now)) }
    }

    @Test
    fun whenItGoesOff() {
        assertEquals(LocalDateTime.of(2026, 12, 29, 18, 10), Repeat(everyMinutes = 240).first(now))
        assertEquals(LocalDateTime.of(2026, 12, 30, 8, 0), Repeat.parse("every day at 8am", now)!!.first(now))
        // Wednesday 7:30, the next weekday morning; Friday's comes next, then Monday's.
        val weekdays = Repeat.parse("every weekday at 7:30am", now)!!
        assertEquals(LocalDateTime.of(2026, 12, 30, 7, 30), weekdays.first(now))
        val friday = LocalDateTime.of(2027, 1, 1, 7, 30)
        assertEquals(LocalDateTime.of(2027, 1, 4, 7, 30), weekdays.next(friday, friday))
    }

    @Test
    fun missedOnesAreSkipped() {
        // Phone off overnight: the next one after now, still on the 4-hour beat.
        val previous = LocalDateTime.of(2026, 12, 29, 2, 0)
        assertEquals(LocalDateTime.of(2026, 12, 29, 14, 0).plusHours(4), Repeat(everyMinutes = 240).next(previous, now))
    }

    @Test
    fun keptAndDescribed() {
        listOf("every 4 hours", "every 4 hours around the clock", "twice a day", "every day at 8 and 8", "every day at 8am", "every weekday at 7:30am", "on mondays and thursdays at 6pm", "every other day at 9am").forEach {
            val r = Repeat.parse(it, now)!!
            assertEquals(it, r, Repeat.decode(r.encode()))
        }
        assertEquals("every 4 hours, except from 22:00 to 07:00", Repeat(everyMinutes = 240).describe(clock))
        assertEquals("every 4 hours, day and night", Repeat.parse("every 4 hours even at night", now)!!.describe(clock))
        assertEquals("every day at 09:00 and 21:00", Repeat.parse("twice a day", now)!!.describe(clock))
        assertEquals("every weekday at 07:30", Repeat.parse("every weekday at 7:30am", now)!!.describe(clock))
        assertEquals("every Monday and Thursday at 18:00", Repeat.parse("on mondays and thursdays at 6pm", now)!!.describe(clock))
    }

    @Test
    fun roughAmounts() {
        val day = DayOfWeek.entries.toSet()
        fun at(vararg h: Int) = h.map { LocalTime.of(it, 0) }
        assertEquals(Repeat(days = day, times = at(9, 21)), Repeat.parse("twice a day", now))
        assertEquals(Repeat(days = day, times = at(8, 14, 20)), Repeat.parse("three times daily", now))
        assertEquals(Repeat(days = day, times = at(9)), Repeat.parse("once a day", now))
        assertEquals(Repeat(days = day, times = at(8, 20)), Repeat.parse("every day at 8 and 8", now))
        assertEquals(Repeat(days = day, times = at(7, 13, 19)), Repeat.parse("3 times a day at 7am, 1pm and 7pm", now))
        assertEquals(Repeat(days = day, times = at(9, 20)), Repeat.parse("morning and night", now))
        assertNull(Repeat.parse("ten times a day", now))
        assertNull(Repeat.parse("twice a day at 8", now))
        // Twice a day from 2:10 pm: tonight at 9, then tomorrow at 9.
        val twice = Repeat.parse("twice a day", now)!!
        assertEquals(LocalDateTime.of(2026, 12, 29, 21, 0), twice.first(now))
        assertEquals(LocalDateTime.of(2026, 12, 30, 9, 0), twice.next(twice.first(now), twice.first(now)))
    }

    @Test
    fun quietHours() {
        val four = Repeat(everyMinutes = 240)
        // 6:10 pm, then 10:10 pm is quiet: 7 am, then on the beat from there.
        val evening = LocalDateTime.of(2026, 12, 29, 18, 10)
        assertEquals(LocalDateTime.of(2026, 12, 30, 7, 0), four.next(evening, evening))
        assertEquals(LocalDateTime.of(2026, 12, 30, 11, 0), four.next(LocalDateTime.of(2026, 12, 30, 7, 0), LocalDateTime.of(2026, 12, 30, 7, 0)))
        // Set at 11 pm: the first is at 7 am, not 3 am.
        assertEquals(LocalDateTime.of(2026, 12, 30, 7, 0), four.first(LocalDateTime.of(2026, 12, 29, 23, 0)))
        // Even at night: on the beat.
        val allNight = Repeat.parse("every 4 hours even at night", now)!!
        assertEquals(LocalDateTime.of(2026, 12, 29, 22, 10), allNight.next(evening, evening))
        // A time the user named is kept, quiet hours or not.
        assertEquals(LocalDateTime.of(2026, 12, 29, 23, 0), Repeat.parse("every day at 11pm", now)!!.first(now))
    }
}
