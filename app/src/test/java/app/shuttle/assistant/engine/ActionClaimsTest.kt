package app.shuttle.assistant.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ActionClaimsTest {

    @Test
    fun claimsWithoutACallAreCaught() {
        // Real replies from the model test where no tool was called.
        listOf(
            "Dark mode is now on.",
            "Flashlight turned off.",
            "Bluetooth off.",
            "Alarm set for 9:00 AM.",
            "I'll set a reminder for you to take out the trash tonight.  *(Reminder set)*",
            "I'll set the screen to dark mode, which should make it less bright.  *(setting dark_mode to on)*",
            "I'll call Dave for you.",
            "I'll enable the phone's automatic brightness control so it adjusts based on lighting conditions.",
        ).forEach { assertTrue(it, ActionClaims.misleading(it)) }
    }

    @Test
    fun onlyRequestsAreTriedAgain() {
        val claim = "I'll turn off your Wi\u2011Fi right away.  *(function call)*"
        listOf("get off the wifi, it's terrible", "can you kill the wifi", "do not disturb on please", "could you please switch wifi off").forEach {
            assertTrue(it, ActionClaims.shouldRetry(it, claim))
        }
        listOf(
            "why did my wifi turn off", "how do I turn off wifi", "what's switched on", "is the wifi on", "do I need wifi for calls",
            "can you tell me how to turn off wifi", "translate this: turn off the wifi",
        ).forEach { assertFalse(it, ActionClaims.shouldRetry(it, claim)) }
        assertFalse(ActionClaims.shouldRetry("text Dave", "What should the message to Dave say?"))
    }

    @Test
    fun honestRepliesAndQuestionsStay() {
        listOf(
            "Who should I text? Give me a name or number.",
            "I'll send a text to John saying you'll be home soon. Which John do you mean?",
            "To share your phone's internet with your laptop, open Settings and turn on the hotspot.",
            "I don't have a way to view or access content under the couch.",
            "The capital of Australia is Canberra.",
            "Open Settings, then Location (on newer phones it's under Privacy), and switch it off there.",
        ).forEach { assertFalse(it, ActionClaims.misleading(it)) }
    }
}
