package app.shuttle.assistant.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OffersTest {

    @Test
    fun offersBecomeTheirAction() {
        assertEquals(
            ToolCall("mobile_data", mapOf("state" to "off")),
            Offers.call("I'll turn off cellular data to help you save data and reduce usage. Would you like me to go ahead?"),
        )
        assertEquals(
            ToolCall("do_not_disturb", mapOf("state" to "on")),
            Offers.call("Would you like me to turn on Do Not Disturb?"),
        )
        assertEquals("set_alarm", Offers.call("I can set an alarm for 6:30 am. Want me to do that?")?.name)
    }

    @Test
    fun nothingWithoutAnOfferOrAKnownAction() {
        // Not a question: nothing to say yes to.
        assertNull(Offers.call("I'll turn off cellular data."))
        // A question, but not about something the quick rules know.
        assertNull(Offers.call("I can explain how hotspots work. Would you like that?"))
        assertNull(Offers.call("What's the capital of Australia?"))
    }
}
