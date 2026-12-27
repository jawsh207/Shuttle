package app.shuttle.assistant.llm

import app.shuttle.assistant.engine.ToolSchemas
import app.shuttle.assistant.engine.ToolSpec

/**
 * Other ways of instructing the model, for comparing with what the app does today without
 * changing the app. [ModelEvalTest] uses the one named by `SHUTTLE_EVAL_VARIANT`, and the
 * "Model comparison" workflow runs the ones it lists on the same cases. Only `today`, exactly
 * what the app does, is here now; a new idea is added next to it and taken out once decided.
 *
 * Tried and decided, December 2026. Kept: a reminder to act after phone-like requests and short
 * statements ([ModelPrompts.asked]; 47 of 108 right against 25, with no ordinary question acted
 * on). Dropped: much shorter instructions (it refused recipes and other ordinary questions), a
 * first step choosing a tool or "just answer" (it searched for plain facts), and separate short
 * instructions for questions with the full ones only for the phone: as fast as hoped only when
 * health questions also went to the short ones, and there it gave dangerous doses.
 */
class ModelVariant(val name: String, val system: String, specs: List<ToolSpec>) {
    val tools: List<String> = specs.map(ToolSchemas::toolJson)
    val grammar: String = ToolGrammar.of(specs)

    /** What's read before every chat. */
    val prefix: String get() = GranitePrompt.systemBlock(system, tools)

    companion object {
        val all = listOf(ModelVariant("today", ModelPrompts.system(), ModelPrompts.specs))

        fun named(name: String?): ModelVariant =
            if (name.isNullOrBlank()) all.first() else all.firstOrNull { it.name == name } ?: error("No variant called $name")
    }
}
