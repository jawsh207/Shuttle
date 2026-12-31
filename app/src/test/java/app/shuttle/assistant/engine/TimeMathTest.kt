package app.shuttle.assistant.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

/** Clock sums and time zones, through [InstantAnswers] as the app asks them. */
class TimeMathTest {

    private val now = ZonedDateTime.of(2026, 12, 30, 22, 0, 0, 0, ZoneId.of("America/New_York"))
    private fun ask(q: String) = InstantAnswers.answer(q, now)

    @Test
    fun laterFromNow() {
        assertEquals("In 1 hour 30 minutes it'll be **11:30 PM**.", ask("what time will it be in 90 minutes"))
        assertEquals("In 4 hours it'll be **2:00 AM** tomorrow.", ask("what's 4 hours from now"))
        assertEquals("In 30 minutes it'll be **10:30 PM**.", ask("what time will it be in half an hour"))
        // Still the time elsewhere when it's a place.
        assertEquals("It's 12:00 PM Thursday in Tokyo.", ask("what time is it in tokyo"))
    }

    @Test
    fun sumsOnAClock() {
        assertEquals("3 hours after 2:00 PM is **5:00 PM**.", ask("what's 3 hours after 2pm"))
        assertEquals("20 minutes before 8:00 is **7:40**.", ask("what's 20 minutes before 8"))
        assertEquals("45 minutes after 11:30 PM is **12:15 AM**.", ask("11:30pm plus 45 minutes"))
    }

    @Test
    fun untilAndBetween() {
        assertEquals("**19 hours** until 5:00 PM.", ask("how long until 5pm"))
        assertEquals("**2 hours** until midnight.", ask("how many hours until midnight"))
        // Without am or pm, whichever comes first.
        assertEquals("**30 minutes** until 10:30 PM.", ask("how long till 10:30"))
        assertEquals("**8 hours 30 minutes**.", ask("how many hours between 9am and 5:30pm"))
        assertEquals("**8 hours**.", ask("how long from 9 to 5"))
        assertEquals("**8 hours**.", ask("how many hours from 10pm to 6am"))
    }

    @Test
    fun zones() {
        assertEquals("3:00 PM Eastern is **8:00 PM** in London.", ask("what time is 3pm eastern in london"))
        assertEquals("9:00 AM PST is **12:00 PM** in New York.", ask("what's 9am pst in new york"))
        assertEquals("9:00 PM here is **11:00 AM** the next day in Tokyo.", ask("9pm here in tokyo"))
        assertEquals("New York is **14 hours behind** Tokyo right now.", ask("what's the time difference between new york and tokyo"))
        assertEquals("London is **5 hours ahead of** you right now.", ask("how many hours ahead is london"))
        assertEquals("India is **10 hours 30 minutes ahead of** you right now.", ask("time difference with india"))
        assertEquals("It's 2:00 PM Thursday in Sydney.", ask("what's the time in sydney right now"))
    }

    @Test
    fun leavesEverythingElse() {
        assertNull(ask("set a timer for 90 minutes"))
        assertNull(ask("remind me in 2 hours to call mom"))
        assertNull(ask("what's the time"))
        assertNull(ask("how long until the game starts"))
        assertNull(ask("how long to boil an egg"))
    }
}
