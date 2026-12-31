package app.shuttle.assistant.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

/** Calendar sums, through [InstantAnswers] as the app asks them. */
class DateMathTest {

    private val now = ZonedDateTime.of(2026, 12, 30, 22, 0, 0, 0, ZoneId.of("America/New_York"))
    private fun ask(q: String) = InstantAnswers.answer(q, now)

    @Test
    fun daysAfterADate() {
        // The question the model got wrong (it said December 17).
        assertEquals("30 days after Saturday, November 28, 2026 is **Monday, December 28, 2026**.", ask("30 days after 11/28/2026"))
        assertEquals(ask("30 days after 11/28/2026"), ask("What's 30 days after November 28, 2026?"))
        assertEquals(ask("30 days after 11/28/2026"), ask("what date is thirty days after 11/28/26"))
        assertEquals("90 days before Monday, March 1, 2027 is **Tuesday, December 1, 2026**.", ask("90 days before march 1"))
        assertEquals("2 weeks after Sunday, January 10, 2027 is **Sunday, January 24, 2027**.", ask("2 weeks from jan 10"))
        assertEquals("1 month after Saturday, January 31, 2026 is **Saturday, February 28, 2026**.", ask("1 month after 1/31/2026"))
        assertEquals("10 days after Thursday, December 31, 2026 is **Sunday, January 10, 2027**.", ask("december 31 plus 10 days"))
    }

    @Test
    fun fromToday() {
        assertEquals("2 weeks after today (Wednesday, December 30, 2026) is **Wednesday, January 13, 2027**.", ask("what's the date 2 weeks from today"))
        assertEquals(ask("what's the date 2 weeks from today"), ask("2 weeks from now"))
        assertEquals("14 days after today (Wednesday, December 30, 2026) is **Wednesday, January 13, 2027**.", ask("what date is it in 14 days"))
        assertEquals("10 days before today (Wednesday, December 30, 2026) is **Sunday, December 20, 2026**.", ask("10 days ago"))
    }

    @Test
    fun daysUntilAndSince() {
        assertEquals("**360 days** (51 weeks and 3 days) until Saturday, December 25, 2027.", ask("how many days until christmas"))
        assertEquals("**2 days** until Friday, January 1, 2027.", ask("how many days until new year's"))
        assertEquals("**74 days** (10 weeks and 4 days) from Tuesday, January 5, 2027 to Saturday, March 20, 2027.", ask("days between 1/5 and 3/20"))
        assertEquals("**30 days** (4 weeks and 2 days) from Saturday, November 28, 2026 to Monday, December 28, 2026.", ask("how many days between 11/28/2026 and 12/28/2026"))
        assertEquals("**37 days** (5 weeks and 2 days) since Monday, November 23, 2026.", ask("how many days since november 23"))
        assertEquals("**34 days** (4 weeks and 6 days) since Thursday, November 26, 2026.", ask("how many days since thanksgiving"))
    }

    @Test
    fun dayOfTheWeek() {
        assertEquals("July 4, 2027 is a **Sunday**.", ask("what day of the week is july 4 2027"))
        assertEquals("November 28, 2026 was a **Saturday**.", ask("what day was 11/28/2026"))
        assertEquals("December 25, 2027 is a **Saturday**.", ask("what day does christmas fall on"))
    }

    @Test
    fun leavesEverythingElse() {
        assertNull(ask("remind me in 30 days to renew my passport"))
        assertNull(ask("what happened 30 days after the moon landing"))
        assertNull(ask("how many days in a leap year"))
        assertNull(ask("what's the best day to fly"))
        assertNull(ask("28 days later"))
        // Sums still work.
        assertEquals(InstantAnswers.answer("12 times 7", now), ask("12 times 7"))
    }

    @Test
    fun checkingShowsTheWorking() {
        val again = InstantAnswers.recheck("30 days after 11/28/2026", now)!!
        assertTrue(again, again.startsWith("Checked against the calendar, so it's exact: 30 days after Saturday, November 28, 2026 is **Monday, December 28, 2026**."))
        assertTrue(again, again.endsWith("- 2 days to Monday, November 30, 2026\n- 28 days to Monday, December 28, 2026"))
        assertEquals("Worked out exactly, not guessed: ${ask("15% of 80")}", InstantAnswers.recheck("15% of 80", now))
    }
}
