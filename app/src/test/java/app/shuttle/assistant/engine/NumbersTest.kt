package app.shuttle.assistant.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** Shares, fractions, Roman numerals, loans and chance, through [InstantAnswers]. */
class NumbersTest {

    private fun ask(q: String) = InstantAnswers.answer(q)

    @Test
    fun shares() {
        listOf("what percent is 30 of 120", "what's 30 out of 120 as a percentage", "30 is what percent of 120", "what percentage of 120 is 30")
            .forEach { assertEquals(it, "30 is **25%** of 120.", ask(it)) }
        assertEquals("175", ask("what's half of 350"))
        assertEquals("30", ask("what's a third of 90"))
        assertEquals("60", ask("two thirds of 90"))
        assertEquals("90", ask("double 45"))
        assertEquals("$17.50", ask("half of $35"))
        assertEquals("1,024", ask("what's 2 to the 10th"))
    }

    @Test
    fun countingAndRounding() {
        assertEquals("7! = **5,040**", ask("what is 7 factorial"))
        assertEquals("The average is **18** (108 ÷ 6).", ask("average of 4 8 15 16 23 42"))
        assertEquals("The median is **3**.", ask("median of 1 7 3"))
        assertEquals("The sum is **15**.", ask("sum of 4, 5 and 6"))
        assertEquals("**3.14**", ask("round 3.14159 to 2 decimal places"))
        assertEquals("**1,200**", ask("round 1234 to the nearest hundred"))
        assertEquals("**8**", ask("round 7.5"))
    }

    @Test
    fun fractionsAndNumerals() {
        assertEquals("0.75 = **3/4**", ask("what's 0.75 as a fraction"))
        assertEquals("3/8 = **0.375**", ask("what's 3/8 as a decimal"))
        assertEquals("3/8 = **37.5%**", ask("3/8 as a percentage"))
        assertEquals("6/8 = **3/4**", ask("simplify 6/8"))
        assertEquals("2026 is **MMXXVI** in Roman numerals.", ask("what is 2026 in roman numerals"))
        assertEquals("XIV is **14**.", ask("what's xiv in roman numerals"))
        assertEquals("MMXXVI is **2026**.", ask("what number is mmxxvi"))
        assertNull(ask("what number is iiii"))
    }

    @Test
    fun letters() {
        assertEquals("\"supercalifragilistic\" has **20 letters**.", ask("how many letters in supercalifragilistic"))
        // The classic one small models miss.
        assertEquals("\"strawberry\" has **3** \"r\"s.", ask("how many r's in strawberry"))
    }

    @Test
    fun loans() {
        assertTrue(ask("monthly payment on a 300000 mortgage at 6% for 30 years")!!.startsWith("**$1,798.65** a month for 360 months: $647,514.57 in all, $347,514.57 of it interest."))
        assertTrue(ask("payment on a $25,000 loan at 7% for 5 years")!!.startsWith("**$495.03** a month for 60 months"))
        assertEquals("$1,000.00 at 5% for 10 years, compounded yearly, grows to **$1,628.89**: $628.89 of interest.", ask("compound interest on 1000 at 5% for 10 years"))
    }

    @Test
    fun chance() {
        Numbers.random = Random(7)
        try {
            assertTrue(ask("flip a coin") in setOf("**Heads**.", "**Tails**."))
            assertTrue(ask("roll a die")!!.matches(Regex("You rolled \\*\\*[1-6]\\*\\*\\.")))
            assertTrue(ask("roll 2 dice")!!.matches(Regex("You rolled [1-6], [1-6]: \\*\\*\\d+\\*\\* in all\\.")))
            val n = ask("pick a random number between 1 and 100")!!.trim('*').toInt()
            assertTrue(n in 1..100)
            // Not the same side every time.
            assertEquals(2, List(40) { ask("heads or tails") }.toSet().size)
        } finally {
            Numbers.random = Random.Default
        }
    }

    @Test
    fun conversions() {
        assertEquals("5 ft 10 in is 177.8 cm.", ask("5'10 in cm"))
        assertEquals("5 ft 10 in is 177.8 cm.", ask("convert 5 feet 10 inches to cm"))
        assertEquals("180 cm is 5 ft 10.9 in.", ask("how tall is 180 cm in feet"))
        assertEquals("1 year is 31,536,000 seconds (a 365-day year).", ask("how many seconds in a year"))
        assertEquals("1 KB is 1,000 bytes (computers often count 1,024 bytes to a KB).", ask("how many bytes in a kilobyte"))
        assertEquals("30 mpg (US) is 7.8 L/100 km.", ask("30 mpg to l/100km"))
        assertEquals("A 5k is 5 km (3.107 miles).", ask("how far is a 5k in miles"))
    }

    @Test
    fun leavesEverythingElse() {
        assertEquals("**N-E-C-E-S-S-A-R-Y** (9 letters)", ask("how do you spell necessary"))
        assertNull(ask("how many grams in a cup of flour"))
        assertNull(ask("what's the average salary in the us"))
        assertNull(ask("double check"))
        assertNull(ask("roll the window down"))
    }
}
