package app.shuttle.assistant.llm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The comparison's `today` is exactly what the app reads. */
class ModelVariantTest {

    @Test
    fun todayIsTheApp() {
        val today = ModelVariant.named(null)
        assertEquals(ModelPrompts.prefix(), today.prefix)
        assertEquals(ModelPrompts.grammar, today.grammar)
    }

    @Test
    fun trimmedIsShorterAndStillJson() {
        val trimmed = ModelVariant.named("trimmed")
        assertTrue("${trimmed.prefix.length}", trimmed.prefix.length < ModelPrompts.prefix().length * 9 / 10)
        val signatures = ModelVariant.named("signatures")
        assertTrue("${signatures.prefix.length}", signatures.prefix.length < ModelPrompts.prefix().length * 6 / 10)
        assertEquals(ModelPrompts.grammar, signatures.grammar)
        assertEquals(ModelPrompts.grammar, trimmed.grammar)
        trimmed.tools.forEach { assertTrue(it, app.shuttle.assistant.engine.Json.parse(it) is Map<*, *>) }
        println("PREFIX today ${ModelPrompts.prefix().length} trimmed ${trimmed.prefix.length} signatures ${signatures.prefix.length}")
        println("SIG " + signatures.tools.first { it.startsWith("play_music") })
    }
}
