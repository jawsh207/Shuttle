package app.shuttle.assistant.llm

import org.junit.Assert.assertEquals
import org.junit.Test

/** The comparison's `today` is exactly what the app reads. */
class ModelVariantTest {

    @Test
    fun todayIsTheApp() {
        val today = ModelVariant.named(null)
        assertEquals(ModelPrompts.prefix(), today.prefix)
        assertEquals(ModelPrompts.grammar, today.grammar)
    }
}
