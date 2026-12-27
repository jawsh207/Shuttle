package app.shuttle.assistant.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pasted text, full of the words that set off searches and commands, must reach the model untouched. */
class GivenTextTest {

    private val article = "The city council voted on Tuesday to approve a new bus line connecting the harbor to the " +
        "university. Officials announced that construction will begin in 2027. The old tram has been cancelled, and " +
        "residents said the price of parking had pushed them to public transport. Turn off your phone, they said."

    @Test fun spotsGivenText() {
        assertTrue(GivenText.isGiven(article))
        assertTrue(GivenText.isGiven("Summarize this\n\n$article"))
        assertTrue(GivenText.isGiven("Summarize this: the latest prices rose again today."))
        assertTrue(GivenText.isGiven("can you translate this: turn off the lights"))
        assertTrue(GivenText.isGiven("proofread\nWe has announced a new version"))
    }

    @Test fun questionsAndCommandsArent() {
        listOf(
            "Who is the president?", "Can you summarize the next message I send?", "summarize the latest news",
            "summarize the plot of romeo and juliet", "flashlight on", "edit my alarm to 7:30", "explain how photosynthesis works",
            "turn off wifi and bluetooth and set the brightness to 40 percent and then play some jazz",
        ).forEach { assertFalse(it, GivenText.isGiven(it)) }
    }

    @Test fun givenTextSkipsRulesAndSearch() {
        val on = Router.Before(lastCall = ToolCall("flashlight", mapOf("state" to "on")), lastIsCommand = true)
        for (m in listOf(article, "Summarize this\n\n$article", "Summarize this: the latest prices rose again today.", "translate this: turn off the flashlight")) {
            assertEquals(m, Router.Route.Model(null), Router.route(m, Router.Before()))
            assertEquals(m, Router.Route.Model(null), Router.route(m, on))
            assertFalse(m, ThinkHints.shouldThink(m, afterCommand = true))
        }
        assertEquals(Router.Route.NoModel, Router.route(article, Router.Before(modelReady = false)))
    }

    @Test fun onlyShortQuestionsAreSearchedUnasked() {
        assertEquals("Who is the president", (Router.route("Who is the president?", Router.Before()) as Router.Route.Model).presearch)
        val long = "I was talking with my brother about phones and he thinks the latest ones are not worth it for most people, " +
            "what would you say matters most when choosing one if you keep it for years?"
        assertFalse(GivenText.isGiven(long))
        assertEquals(null, (Router.route(long, Router.Before()) as Router.Route.Model).presearch)
    }

    @Test fun longDictationStillWorks() {
        val message = "I'm going to be late tonight because the train is stuck outside the station and nobody knows when it will move again, " +
            "so please start dinner without me and keep a plate warm, and tell the kids I'll read to them as soon as I get home, I promise"
        val call = GivenText.dictated("text Mom saying $message")
        assertEquals("send_sms", call?.name)
        assertTrue(Router.route("text Mom saying $message", Router.Before()) is Router.Route.Run)
        assertNull(GivenText.dictated(article))
        assertNull(GivenText.dictated("Message from John: $article"))
        assertNull(GivenText.dictated("Note that $article"))
        assertNull(GivenText.dictated("Summarize this: text Mom saying hello"))
    }
}
