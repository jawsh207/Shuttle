package app.shuttle.assistant.llm

import app.shuttle.assistant.engine.ParamType
import app.shuttle.assistant.engine.ToolSpec

/**
 * A llama.cpp grammar (GBNF) that holds the model to real tool calls once it starts one.
 *
 * The model writes freely until it emits `<tool_call>`; from there the grammar only lets it
 * write the format [GranitePrompt] parses, with a tool name from the list it was given,
 * parameter names that tool has, and, for fixed choices ("on", "off", "toggle"), one of
 * those values. So it can't invent a tool, misspell a setting or leave a call half-formed.
 * The native side applies it lazily (`shuttle_llm.cpp`), so ordinary answers aren't affected,
 * and after the last call the reply has to end. The exception is the second try after a reply
 * that only said it would act: there it applies from the first word, so a call has to follow.
 *
 * Parameters may come in any order and required ones aren't enforced here: the tools
 * themselves ask for anything missing, which reads better than a model forced to guess.
 */
object ToolGrammar {

    /** What the native side watches for before the grammar applies. */
    const val TRIGGER = "<tool_call>"

    /**
     * With thinking on: a regex for a call after the thinking ends; its group is where the
     * grammar starts. A call the model only mentions while thinking doesn't trigger it.
     */
    const val AFTER_THINKING = "</think>[\\s\\S]*?(<tool_call>)"

    /** Instead of a trigger: the whole reply has to be a call ([LocalModel.generate]'s mustCall). */
    const val FROM_START = "^"

    fun of(specs: List<ToolSpec>): String = buildString {
        appendLine("root ::= block (ws block)* ws")
        appendLine("block ::= \"<tool_call>\" ws call ws \"</tool_call>\"")
        appendLine("call ::= " + specs.joinToString(" | ") { "t-${rule(it.name)}" })
        for (spec in specs) {
            val t = rule(spec.name)
            val params = spec.params.joinToString(" | ") { "p-$t-${rule(it.name)}" }
            val body = if (spec.params.isEmpty()) "" else "(($params) ws)* "
            appendLine("t-$t ::= \"<function=${spec.name}>\" ws $body\"</function>\"")
            for (p in spec.params) {
                val value = when {
                    p.options.isNotEmpty() -> "(" + p.options.joinToString(" | ") { lit(it) } + ")"
                    p.type == ParamType.INTEGER -> "int"
                    else -> "text"
                }
                appendLine("p-$t-${rule(p.name)} ::= \"<parameter=${p.name}>\" ws $value ws \"</parameter>\"")
            }
        }
        // Free text can't contain "<", so a value always ends at its closing tag.
        appendLine("text ::= [^<]*")
        appendLine("int ::= \"-\"? [0-9]+")
        appendLine("ws ::= [ \\t\\n]*")
    }

    /** GBNF rule names allow letters, digits and dashes only. */
    private fun rule(name: String) = name.lowercase().replace(Regex("[^a-z0-9]+"), "-")

    private fun lit(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
}
