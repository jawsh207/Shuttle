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
 *   instructions; everything else gets much shorter ones, with the web search as the only real
 *   tool. Every word written looks back over the instructions, so short ones make answers
 *   faster. If the chat set turns out to need the phone it calls [USE_PHONE], and the request
 *   is asked again with the phone set.
 * - `two-sets-act`: the same, but the phone set's instructions are shorter too, with acting
 *   first. On their own these acted twice as often and refused recipes; here recipes no longer
 *   reach them.
 *
 * Tried on 17 December 2026. Kept: a reminder to act after phone-like requests and short
 * statements ([ModelPrompts.asked]; 47 of 108 right against 25, and no ordinary question acted
 * on). Dropped: much shorter instructions for everything, and making it choose a tool or
 * "just answer" first (it searched for plain facts and started timers when asked about them).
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
        /** How the chat set hands a request over to the phone set. */
        const val USE_PHONE = "use_phone"

        private val usePhone = ToolSpec(
            USE_PHONE,
            "Hand the request to the phone's controls. Use it when the user wants something done on the phone, or asks about " +
                "their own weather, messages, calls, calendar, alarms, timers, battery, contacts or settings.",
        )

        /** The app's own words for answering, without those for the phone, so the answers stay the same. */
        private val chatSystem: String = ModelPrompts.system().let { all ->
            val phone = "You control the phone with the functions below."
            val current = "Your own knowledge may be out of date"
            check(phone in all && current in all)
            all.substringBefore(phone) +
                "You can't see or change anything on the phone yourself: for that, call $USE_PHONE straight away, with no text before it. " +
                current + all.substringAfter(current)
        }

        private const val ACT =
            "You are Shuttle, an assistant that controls the user's Android phone and answers questions. " +
                "When a message asks for something on the phone, or describes a situation the phone can help with, call the function " +
                "instead of explaining how or offering to: \"can't find my keys under the bed\" → flashlight on; " +
                "\"my exam starts now\" → do_not_disturb on; \"they're closing the plane doors\" → airplane_mode on, and off again " +
                "once they've landed. Short follow-ups (\"turn it back on\", \"make it later\") are about the last action. " +
                "Functions are your only view of the phone (time, weather, battery, timers, messages, calendar): call them, " +
                "never say you can't see it. The phone confirms calls and texts itself; ask only when a needed detail is missing. " +
                "Never say you did something unless you called its function. " +
                "For news, prices, scores, who holds an office and anything else that changes, call web_search. " +
                "Everything else, answer from your own knowledge: the answer first, as short as the question allows, with little Markdown. " +
                "Say when you aren't sure, and never state a training cutoff. The user is an adult: be frank and specific on any " +
                "subject, without lectures or disclaimers, and fair on contested ones. Decline only serious help with hurting people."

        private val today = Instructions(ModelPrompts.system(), ModelPrompts.specs)
        private val chat = Instructions(chatSystem, ModelPrompts.specs.filter { it.name == "web_search" } + usePhone)

        val all = listOf(
            ModelVariant("today", today),
            ModelVariant("two-sets", today, chat),
            ModelVariant("two-sets-act", Instructions(ACT, ModelPrompts.specs), chat),
        )

        fun named(name: String?): ModelVariant =
            if (name.isNullOrBlank()) all.first() else all.firstOrNull { it.name == name } ?: error("No variant called $name")
    }
}
