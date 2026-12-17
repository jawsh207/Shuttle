package app.shuttle.assistant.llm

import app.shuttle.assistant.engine.ToolSchemas
import app.shuttle.assistant.engine.ToolSpec

/**
 * Other ways of instructing the model, for comparing with what the app does today without
 * changing the app. [ModelEvalTest] uses the one named by `SHUTTLE_EVAL_VARIANT`, and the
 * "Model comparison" workflow runs them all on the same cases.
 *
 * - `today`: the app's own instructions.
 * - `short`: less than half as long, with phone actions first.
 * - `decide`: today's, but the reply has to start with a tool call, and one of the tools is
 *   "just answer"; only then would the app let the model write its answer.
 * - `short-decide`: both.
 */
class ModelVariant(val name: String, val system: String, val decides: Boolean) {

    val tools: List<String> = if (decides) ModelPrompts.tools + ToolSchemas.toolJson(justAnswer) else ModelPrompts.tools

    /** For [decides]: the app's grammar with "just answer" as one more tool. */
    val decisionGrammar: String by lazy {
        val call = "call ::= "
        check(ModelPrompts.grammar.contains("\n$call"))
        ModelPrompts.grammar.replaceFirst("\n$call", "\n${call}t-just-answer | ") +
            "t-just-answer ::= \"<function=$JUST_ANSWER>\" ws \"</function>\"\n"
    }

    companion object {
        const val JUST_ANSWER = "just_answer"

        private val justAnswer = ToolSpec(
            JUST_ANSWER,
            "Reply in words: for questions, explanations, advice, writing and conversation. Nothing on the phone is changed or looked up.",
        )

        private const val DECIDE =
            " Always start with a function call. When the user wants something done on the phone or something looked up there, " +
                "call that function; when they only want words back, call just_answer and you can write the reply next."

        /** The same rules as the app's, cut down, and in the other order. */
        private const val SHORT =
            "You are Shuttle, an assistant that controls the user's Android phone and answers questions. " +
                "When a message asks for something on the phone, or describes a situation the phone can help with, call the function " +
                "instead of explaining how or offering to: \"can't find my keys under the bed\" → flashlight on; " +
                "\"my exam starts now\" → do_not_disturb on; \"they're closing the plane doors\" → airplane_mode on. " +
                "Short follow-ups (\"turn it back on\", \"make it later\") are about the last action. " +
                "Functions are your only view of the phone (time, weather, battery, timers, messages, calendar): call them, " +
                "never say you can't see it. The phone confirms calls and texts itself; ask only when a needed detail is missing. " +
                "Never say you did something unless you called its function. " +
                "For news, prices, scores, who holds an office and anything else that changes, call web_search. " +
                "Everything else, answer from your own knowledge: the answer first, as short as the question allows, with little Markdown. " +
                "Say when you aren't sure, and never state a training cutoff. The user is an adult: be frank and specific on any " +
                "subject, without lectures or disclaimers, and fair on contested ones. Decline only serious help with hurting people."

        val all = listOf(
            ModelVariant("today", ModelPrompts.system(), decides = false),
            ModelVariant("short", SHORT, decides = false),
            ModelVariant("decide", ModelPrompts.system() + DECIDE, decides = true),
            ModelVariant("short-decide", SHORT + DECIDE, decides = true),
        )

        fun named(name: String?): ModelVariant =
            if (name.isNullOrBlank()) all.first() else all.firstOrNull { it.name == name } ?: error("No variant called $name")
    }
}
