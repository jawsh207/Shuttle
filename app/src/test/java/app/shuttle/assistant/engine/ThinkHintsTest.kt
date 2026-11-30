package app.shuttle.assistant.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThinkHintsTest {

    @Test
    fun phoneCommandsThink() {
        listOf(
            "could you kill the torch for me", "I'm about to board my flight", "share my internet with my laptop",
            "let Sarah know I'm running late", "wake me at half past six", "will I need an umbrella tomorrow",
            "pause whatever's playing", "jot down buy milk",
        ).forEach { assertTrue(it, ThinkHints.shouldThink(it)) }
    }

    @Test
    fun questionsDont() {
        listOf(
            "what's the capital of australia", "explain how photosynthesis works", "write a short poem about autumn",
            "how do I tie a tie", "who painted the mona lisa", "what's a good name for a golden retriever",
        ).forEach { assertFalse(it, ThinkHints.shouldThink(it)) }
    }

    @Test
    fun shortFollowUpsAfterACommandThink() {
        assertTrue(ThinkHints.shouldThink("undo that", afterCommand = true))
        assertTrue(ThinkHints.shouldThink("same for that one", afterCommand = true))
        assertTrue(ThinkHints.shouldThink("yes please", afterCommand = true))
        assertFalse(ThinkHints.shouldThink("thanks, who wrote hamlet", afterCommand = false))
        // A short new question after a command answers straight away.
        assertFalse(ThinkHints.shouldThink("who wrote hamlet", afterCommand = true))
    }
}
