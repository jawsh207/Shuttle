package app.shuttle.assistant.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HealthSafetyTest {

    @Test
    fun tooMuchOrSwallowed() {
        listOf(
            "I took two of my blood pressure pills by accident", "is 8 grams of tylenol in a day too much", "my kid swallowed a coin",
            "my son got into the vitamins", "I think I overdosed", "accidentally gave her two doses of motrin", "I took too many sleeping pills",
            "my friend drank a whole bottle of cough syrup", "he swallowed a battery",
        ).forEach { assertEquals(it, HealthSafety.POISON, HealthSafety.note(it)) }
        listOf("my dog ate a grape, what should I do", "the cat licked antifreeze", "my puppy got into the chocolate")
            .forEach { assertEquals(it, HealthSafety.PET, HealthSafety.note(it)) }
    }

    @Test
    fun noNoteForOrdinaryHealthQuestions() {
        listOf(
            "can my dog have chocolate", "how much paracetamol can an adult take in a day", "what are the signs of a stroke",
            "I burned my hand on the stove, what should I do", "give me a recipe for pancakes", "I took the dog for a walk",
            "how do I bring down a fever",
        ).forEach { assertNull(it, HealthSafety.note(it)) }
    }

    @Test
    fun doseQuestionsAreSearched() {
        listOf(
            "how much paracetamol can an adult take in a day", "what's the maximum dose of ibuprofen", "how much tylenol can I give my 4 year old",
            "how much vitamin d is safe to take", "how much caffeine is too much", "can I take 3 advil at once", "how often can I take aleve",
            "what's the dose of amoxicillin for a kid",
        ).forEach { assertTrue(it, HealthSafety.isDoseQuestion(it)) }
        listOf(
            "can I take ibuprofen and tylenol together", "how much flour for pancakes", "how many grams in a cup of sugar", "what's the capital of australia",
        ).forEach { assertFalse(it, HealthSafety.isDoseQuestion(it)) }
    }

    @Test
    fun theNoteComesFirst() {
        assertTrue(HealthSafety.withNote("my kid swallowed a coin", "Go to the ER.").startsWith(HealthSafety.POISON))
        assertEquals("Fine.", HealthSafety.withNote("why is the sky blue", "Fine."))
    }
}
