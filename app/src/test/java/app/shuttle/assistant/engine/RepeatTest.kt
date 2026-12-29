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
        assertEquals(Repeat(days = DayOfWeek.entries.toSet(), time = LocalTime.of(8, 0)), Repeat.parse("every day at 8am", now))
        assertEquals(Repeat(days = DayOfWeek.entries.toSet(), time = LocalTime.of(9, 0)), Repeat.parse("every morning", now))
        assertEquals(Repeat(days = DayOfWeek.entries.take(5).toSet(), time = LocalTime.of(7, 30)), Repeat.parse("every weekday at 7:30am", now))
        assertEquals(Repeat(days = setOf(DayOfWeek.MONDAY, DayOfWeek.THURSDAY), time = LocalTime.of(18, 0)), Repeat.parse("on mondays and thursdays at 6pm", now))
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
        listOf("every 4 hours", "every day at 8am", "every weekday at 7:30am", "on mondays and thursdays at 6pm", "every other day at 9am").forEach {
            val r = Repeat.parse(it, now)!!
            assertEquals(it, r, Repeat.decode(r.encode()))
        }
        assertEquals("every 4 hours", Repeat(everyMinutes = 240).describe(clock))
        assertEquals("every weekday at 07:30", Repeat.parse("every weekday at 7:30am", now)!!.describe(clock))
        assertEquals("every Monday and Thursday at 18:00", Repeat.parse("on mondays and thursdays at 6pm", now)!!.describe(clock))
    }
}
