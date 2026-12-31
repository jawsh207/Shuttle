package app.shuttle.assistant.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Going round in circles, and ordinary answers that only look a little like it. */
class RamblingTest {

    // What the model wrote when asked to double-check 30 days after 11/28/2026 (shortened).
    private val circles = """
        I'll double-check the calculation:
        - Start date: 11/28/2026
        - Add 30 days: November has 30 days, so from 11/28 to 11/30 is 2 days. We need 30 total days.
        Actually, simpler: from 11/28, adding 30 days lands on 12/17/2026.
        Let me verify with a quick mental check:
        - Days from 11/28 to 12/28 would be 31 days (since November has 30 days after the 28th? Wait—better to count day-by-day).
        Alternative: Use known calendar facts.
        Better method:
        - So from 11/28 to 12/28 is 2 (Nov) + 31 (Dec) = 33 days? No—actually, the number of days between two dates is calculated by adding full months.
    """.trimIndent()

    @Test
    fun catchesReworkingOutLoud() {
        assertTrue(Rambling.circling(circles))
        // Caught early, after the third restart, not at the end.
        assertTrue(Rambling.circling(circles.substringBefore("Better method")))
    }

    @Test
    fun catchesTheSameSentenceAgain() {
        val loop = "Here is the plan for the week. " + List(3) { "Make sure you drink plenty of water every day. " }.joinToString("") +
            "That covers the basics for staying healthy and rested."
        assertTrue(Rambling.circling(loop))
    }

    @Test
    fun leavesOrdinaryAnswersAlone() {
        val recipe = """
            1. Whisk the flour, sugar, baking powder and salt.
            2. Add the milk, egg and melted butter; stir until just combined.
            3. Heat a lightly oiled pan over medium heat. Pour in a quarter cup of batter.
            4. Wait until bubbles form on the surface, about 2 minutes, then flip.
            5. Cook another minute until golden. Actually, a little butter in the pan helps them brown.
            Serve warm with maple syrup or fruit.
        """.trimIndent()
        assertFalse(Rambling.circling(recipe))
        val explanation = "A mortgage is a loan used to buy a home, with the home as security. You borrow the price minus your " +
            "down payment and repay it monthly over 15 to 30 years. Each payment covers interest and some of the balance. " +
            "Early on, most of it is interest; later, most of it goes to the balance. If you stop paying, the lender can take " +
            "the home. Rates can be fixed for the whole term or adjustable."
        assertFalse(Rambling.circling(explanation))
        assertFalse(Rambling.circling("Wait—what? No, that's fine."))
    }
}
