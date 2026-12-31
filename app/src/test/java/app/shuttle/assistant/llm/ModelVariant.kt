package app.shuttle.assistant.llm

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
 *
 * Also December 2026, for speed (`SHUTTLE_EVAL_ONLY=speed` times written answers). Kept: tighter
 * wording with each tool as one line instead of JSON, about half the tokens and a third faster,
 * whole assistant 215 of 243 against 216; it gave doses the longer wording declined, so it gained
 * a line about doses. Dropped: the same wording with JSON written without spaces (6% faster but
 * longer answers), guessing ahead from repeated words (no guess accepted), and a small helper
 * model (Granite 4.0 350M: llama.cpp refuses it, its vocabulary differs from Granite 4.2's).
 */
class ModelVariant(val name: String, val system: String, specs: List<ToolSpec>, val think: String? = null) {
    val tools: List<String> = specs.map(ModelPrompts::signature)
    val grammar: String = ToolGrammar.of(specs)

    /** What's read before every chat. */
    val prefix: String get() = GranitePrompt.systemBlock(system, tools)

    companion object {
        private const val LENGTH = "a sentence or two for simple questions, more only when needed."

        /** Tools the quick rules rarely leave to the model: the rest are dropped in `fewer`. */
        private val core = setOf(
            "set_switch", "check_setting", "web_search", "set_timer", "set_alarm", "set_reminder", "call", "send_sms",
            "weather", "play_music", "calendar_events", "read_notifications", "open_app", "navigate", "volume", "brightness",
        )

        val all = listOf(
            ModelVariant("today", ModelPrompts.system(), ModelPrompts.specs),
            // Shorter answers: every word written costs the same, so fewer words is the surest saving.
            ModelVariant(
                "shorter",
                ModelPrompts.system().also { require(LENGTH in it) }.replace(
                    LENGTH,
                    "a sentence or two for simple questions; keep longer answers to about 100 words, the key points only, " +
                        "unless asked for detail.",
                ),
                ModelPrompts.specs,
            ),
            // Fewer tools: the quick rules now catch most commands, and the list is most of what's read.
            ModelVariant("fewer", ModelPrompts.system(), ModelPrompts.specs.filter { it.name in core }),
            // No thinking first, even for requests that sound like the phone.
            ModelVariant("nothink", ModelPrompts.system(), ModelPrompts.specs, think = "off"),
            // All three together.
            ModelVariant(
                "combo",
                ModelPrompts.system().replace(
                    LENGTH,
                    "a sentence or two for simple questions; keep longer answers to about 100 words, the key points only, " +
                        "unless asked for detail.",
                ),
                ModelPrompts.specs.filter { it.name in core },
                think = "off",
            ),
        )

        fun named(name: String?): ModelVariant =
            if (name.isNullOrBlank()) all.first() else all.firstOrNull { it.name == name } ?: error("No variant called $name")
    }
}
