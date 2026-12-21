package app.shuttle.assistant.llm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The comparison's variants are what they say: `today` is the app, and the chat set is small and has no phone tools. */
class ModelVariantTest {

    @Test
    fun todayIsTheApp() {
        val today = ModelVariant.named(null)
        assertEquals(ModelPrompts.prefix(), today.phone.prefix)
        assertEquals(ModelPrompts.grammar, today.phone.grammar)
        assertFalse(today.startsInChat("give me a recipe for pancakes", false))
    }

    @Test
    fun theChatSetIsSmall() {
        val v = ModelVariant.named("two-sets")
        assertEquals(1, v.chat!!.tools.size)
        assertTrue("${v.chat.prefix.length}", v.chat.prefix.length < ModelPrompts.prefix().length * 2 / 5)
        assertFalse("set_switch" in v.chat.prefix)
    }

    @Test
    fun questionsStartInTheChatSet() {
        val v = ModelVariant.named("two-sets")
        listOf("give me a recipe for pancakes", "why do we dream").forEach { assertTrue(it, v.startsInChat(it, false)) }
        assertFalse(v.startsInChat("my dog ate a grape, what should I do", false))
        assertFalse(v.startsInChat("and how much for a child", false, listOf("how much paracetamol can I take", "4 grams a day")))
        listOf("I'm stepping into a job interview", "turn the torch on").forEach { assertFalse(it, v.startsInChat(it, false)) }
        assertFalse(v.startsInChat("undo that", true))
    }
}
