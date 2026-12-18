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

    @Test
    fun shortStatementsThinkAndRemind() {
        listOf(
            "I'm stepping into a job interview", "I’m heading into a movie", "nobody should be able to reach me until lunch",
            "my battery is dying, help", "this white background is hurting my eyes", "the pasta needs nine minutes",
        ).forEach { assertTrue(it, ThinkHints.shouldThink(it)); assertTrue(it, ThinkHints.shouldRemind(it)) }
    }

    @Test
    fun healthAndAdviceAreAnsweredAsTheyAre() {
        listOf(
            "my dog ate a grape, what should I do", "my dog ate a grape", "my head hurts", "I can’t breathe", "my son has a fever",
            "my coworker takes credit for my work, what should I do", "my soup is too salty, how do I fix it",
        ).forEach { assertFalse(it, ThinkHints.shouldThink(it)); assertFalse(it, ThinkHints.shouldRemind(it)) }
        // Sounds like a phone command, so it still thinks, but isn't pushed towards a tool.
        assertTrue(ThinkHints.shouldThink("who do I call, my dog swallowed a battery"))
        assertFalse(ThinkHints.shouldRemind("who do I call, my dog swallowed a battery"))
    }

    @Test
    fun ordinaryQuestionsArentReminded() {
        listOf("what's the capital of australia", "give me a recipe for pancakes", "the capital of france?")
            .forEach { assertFalse(it, ThinkHints.shouldRemind(it)) }
    }
}
