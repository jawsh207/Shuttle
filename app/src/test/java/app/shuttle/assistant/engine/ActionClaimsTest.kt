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
