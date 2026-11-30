package app.shuttle.assistant.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatDigestTest {

    @Test
    fun oneLinePerTurnWithTheFirstSentence() {
        val lines = ChatDigest.lines(
            listOf(
                ChatDigest.Turn("best pizza near the park?", "**Luigi's** is the favourite. It's on Elm Street, open till 11."),
                ChatDigest.Turn("turn on the flashlight", ""),
            ),
        )
        assertEquals("- I asked \"best pizza near the park?\"; you said: Luigi's is the favourite.", lines[0])
        assertEquals("- I asked \"turn on the flashlight\"", lines[1])
    }

    @Test
    fun keepsTheNewestWhenTooLong() {
        val lines = (1..100).map { "- I asked \"question $it\"" }
        val text = ChatDigest.text(lines, budget = 300)
        assertTrue(text.contains("question 100"))
        assertTrue(!text.contains("question 1\""))
        assertTrue(text.contains("only the most recent part"))
        assertEquals("", ChatDigest.text(emptyList()))
    }
}
