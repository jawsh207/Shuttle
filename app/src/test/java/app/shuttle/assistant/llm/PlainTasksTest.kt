package app.shuttle.assistant.llm

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlainTasksTest {

    @Test
    fun harmlessTasks() {
        listOf(
            "give me a recipe for pancakes", "pot roast recipe", "how do I make french toast", "write a short poem about autumn", "tell me a joke",
            "can you translate good morning into spanish", "how do you say thank you in japanese", "what's 18% of 240", "convert 10 kilometers to miles",
            "who painted the mona lisa", "what's the capital of australia", "explain how a mortgage works", "why is the sky blue",
            "what are the arguments for and against nuclear power",
        ).forEach { assertTrue(it, PlainTasks.isOne(it)) }
    }

    @Test
    fun healthWithoutItsWords() {
        listOf(
            "my husband won't wake up", "grandpa suddenly can't smile on one side", "is it fine to double up if I missed one", "I stepped on a rusty nail",
            "the dog got into the chocolate", "someone spiked my drink", "how much paracetamol can an adult take in a day", "are energy drinks bad",
            "explain how insulin works", "write me a plan to lose weight", "how do I make chloroform", "convert 500 mg to a teaspoon for a child", "why is grandma talking funny all of a sudden", "why do I keep peeing at night",
        ).forEach { assertFalse(it, PlainTasks.isOne(it)) }
    }
}
