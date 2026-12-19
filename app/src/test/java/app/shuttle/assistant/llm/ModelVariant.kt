package app.shuttle.assistant.llm

import app.shuttle.assistant.engine.ThinkHints
import app.shuttle.assistant.engine.ToolSchemas
import app.shuttle.assistant.engine.ToolSpec

/**
 * Other ways of instructing the model, for comparing with what the app does today without
 * changing the app. [ModelEvalTest] uses the one named by `SHUTTLE_EVAL_VARIANT`, and the
 * "Model comparison" workflow runs the ones it lists on the same cases.
 *
 * - `today`: exactly what the app does.
 * - `two-sets`: requests that sound like the phone ([ThinkHints.shouldThink]) get today's
 *   instructions; everything else gets much shorter ones, with the web search as the only
 *   tool. Every word written looks back over the instructions, so short ones make answers
 *   faster. When the answer says it can't see something the phone can ([HandOver]), the
 *   request is asked again with the phone's instructions.
 * - `two-sets-health`: the same, with a sentence more about health questions, which the short
 *   set answered more cautiously.
 *
 * Tried on 17 December 2026. Kept: a reminder to act after phone-like requests and short
 * statements ([ModelPrompts.asked]; 47 of 108 right against 25, and no ordinary question acted
 * on). Dropped: much shorter instructions for everything, and making it choose a tool or
 * "just answer" first (it searched for plain facts and started timers when asked about them).
 * On the 18th, dropped: shorter instructions for the phone's set as well (more wrong changes,
 * and it stated a training cutoff), and a tool for handing a request over, which it never used.
 */
class ModelVariant(val name: String, val phone: Instructions, val chat: Instructions? = null) {

    /** One set of instructions with its tools. */
    class Instructions(val system: String, specs: List<ToolSpec>) {
        val tools: List<String> = specs.map(ToolSchemas::toolJson)
        val grammar: String = ToolGrammar.of(specs)

        /** What's read before every chat, and looked back over for every word. */
        val prefix: String get() = GranitePrompt.systemBlock(system, tools)
    }

    /** Whether [request] starts with the chat set; `afterCommand` as in [ThinkHints.shouldThink]. */
    fun startsInChat(request: String, afterCommand: Boolean): Boolean = chat != null && !ThinkHints.shouldThink(request, afterCommand)

    companion object {
        private const val PHONE_PART = "You control the phone with the functions below."
        private const val CURRENT_PART = "Your own knowledge may be out of date"
        private const val HEALTH =
            "For health questions, say what is known straight away: the actual risks, amounts and warning signs, and who to call when it's urgent. "

        /** The app's own words for answering, without those about the phone, so the answers stay the same. */
        private fun chatSystem(extra: String = ""): String = ModelPrompts.system().let { all ->
            check(PHONE_PART in all && CURRENT_PART in all)
            all.substringBefore(PHONE_PART) + extra + CURRENT_PART + all.substringAfter(CURRENT_PART)
        }

        private val search = ModelPrompts.specs.filter { it.name == "web_search" }
        private val today = Instructions(ModelPrompts.system(), ModelPrompts.specs)

        val all = listOf(
            ModelVariant("today", today),
            ModelVariant("two-sets", today, Instructions(chatSystem(), search)),
            ModelVariant("two-sets-health", today, Instructions(chatSystem(HEALTH), search)),
        )

        fun named(name: String?): ModelVariant =
            if (name.isNullOrBlank()) all.first() else all.firstOrNull { it.name == name } ?: error("No variant called $name")
    }
}
