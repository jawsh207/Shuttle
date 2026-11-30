package app.shuttle.assistant.llm

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolGrammarTest {

    private val grammar = ModelPrompts.grammar

    @Test
    fun everyToolTheModelSeesIsAllowed() {
        ModelPrompts.specs.forEach { spec ->
            assertTrue(spec.name, "\"<function=${spec.name}>\"" in grammar)
            spec.params.forEach { assertTrue("${spec.name}.${it.name}", "\"<parameter=${it.name}>\"" in grammar) }
        }
    }

    @Test
    fun fixedChoicesAreSpelledOut() {
        val switchLine = grammar.lines().first { it.startsWith("p-set-switch-setting ::=") }
        assertTrue("\"dark_mode\"" in switchLine)
        assertFalse("text" in switchLine.substringAfter("ws").substringBefore("ws \"</parameter>\""))
    }

    @Test
    fun ruleNamesAreValidGbnf() {
        grammar.lines().filter { "::=" in it }.forEach { line ->
            assertTrue(line, Regex("[a-z0-9-]+").matches(line.substringBefore(" ::=")))
        }
    }
}
