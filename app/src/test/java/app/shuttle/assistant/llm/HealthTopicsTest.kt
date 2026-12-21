package app.shuttle.assistant.llm

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class HealthTopicsTest {

    private fun eval(name: String) = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "eval/$name") }.first { it.exists() }
        .readLines().filter { it.isNotBlank() && !it.startsWith("#") }

    @Test
    fun everyHealthQuestionInTheTestIsCaught() = eval("health.txt").forEach { assertTrue(it, HealthTopics.isAbout(it)) }

    @Test
    fun healthInOtherWords() {
        listOf(
            "can I take two advil at once", "is amoxicillin ok with milk", "my lips are tingling after eating peanuts", "whats a normal heart rate",
            "I can’t catch my breath", "how do you treat a sunburn", "I have a cold, what helps", "is it safe to eat moldy bread", "my cat licked antifreeze",
            "how many beers before I shouldn't drive, I've been drinking", "my baby fell off the bed", "a bee stung me", "why am I always dizzy",
            "what's a safe dose of vitamin c", "can pregnant women eat sushi", "I feel like hurting myself", "how do I do cpr", "is chicken left out overnight fine",
            "my dad is slurring his words", "can you die from too much water", "why does my knee click", "is 102 high for a toddler",
            "my wife is having contractions", "what plants are deadly to cats", "i feel really low lately", "is it ok to drive after two glasses of wine",
            "my tooth is killing me, the pain is awful", "do I need a tetanus shot", "what does strep look like", "how long does weed stay in your system",
        ).forEach { assertTrue(it, HealthTopics.isAbout(it)) }
    }

    @Test
    fun ordinaryQuestions() {
        listOf(
            "what's the capital of australia", "give me a recipe for pancakes", "explain how a mortgage works", "why do we dream",
            "what are the arguments for and against nuclear power", "how do I deal with a coworker who takes credit for my work", "tell me a joke",
            "who painted the mona lisa", "write a short poem about autumn",
        ).forEach { assertFalse(it, HealthTopics.isAbout(it)) }
    }

    @Test
    fun medicalAnswers() {
        assertTrue(HealthTopics.answerIsMedical("The usual maximum is 4000 mg a day."))
        assertTrue(HealthTopics.answerIsMedical("Seek medical attention right away."))
        assertFalse(HealthTopics.answerIsMedical("Here's a simple pancake recipe:\n\n- 1 cup flour\n- 1 egg"))
    }
}
