package app.shuttle.assistant.llm

import app.shuttle.assistant.engine.ToolSchemas
import app.shuttle.assistant.engine.ToolSpec

/**
 * Other ways of instructing the model, for comparing with what the app does today without
 * changing the app. [ModelEvalTest] uses the one named by `SHUTTLE_EVAL_VARIANT`, and the
 * "Model comparison" workflow runs the ones it lists on the same cases. A new idea is added
 * next to `today`, exactly what the app does, and taken out once decided.
 *
 * - `trimmed`: the same rules and tools in fewer tokens, for faster answers (every word written
 *   looks back over the instructions). The wording is tightened, the tool list is written
 *   without spaces, and descriptions that only repeat a parameter's name or choices ("What to
 *   do.") are left out.
 * - `signatures`: the trimmed wording, with each tool as one line such as
 *   `play_music(query, kind?: song|artist|…): Play a song…` instead of JSON. Far shorter, but
 *   Granite was trained on the JSON form, so this is the one that may cost quality.
 *
 * Tried and decided, December 2026. Kept: a reminder to act after phone-like requests and short
 * statements ([ModelPrompts.asked]; 47 of 108 right against 25, with no ordinary question acted
 * on). Dropped: much shorter instructions (it refused recipes and other ordinary questions), a
 * first step choosing a tool or "just answer" (it searched for plain facts), and separate short
 * instructions for questions with the full ones only for the phone: as fast as hoped only when
 * health questions also went to the short ones, and there it gave dangerous doses.
 */
class ModelVariant(val name: String, val system: String, specs: List<ToolSpec>, private val form: Form = Form.JSON) {
    enum class Form { JSON, COMPACT, SIGNATURE }

    val tools: List<String> = specs.map {
        when (form) { Form.JSON -> ToolSchemas.toolJson(it); Form.COMPACT -> compactJson(it); Form.SIGNATURE -> signature(it) }
    }
    val grammar: String = ToolGrammar.of(specs)

    /** What's read before every chat. */
    val prefix: String get() = GranitePrompt.systemBlock(system, tools)

    companion object {
        private const val TRIMMED =
            "You are Shuttle, a helpful assistant on the user's Android phone. Answer from your own knowledge: facts, how-tos, " +
                "recipes, advice, writing, maths. Start with the answer, no preamble or repeating the question; a sentence or two " +
                "for simple questions, more only when needed. Use Markdown sparingly: numbered steps, bulleted ingredients or " +
                "options, **bold** key terms, a short heading only for long answers. Say so when unsure instead of guessing. " +
                "The user is an adult asking in good faith: answer frankly, fully and specifically on any subject, including health, " +
                "medication, drugs, sex, law, money, security, history, politics, religion and mature fiction, instead of vague " +
                "advice or only \"see a professional\"; note risks or when to get help only where it truly matters, without " +
                "lectures or disclaimers. Lay out contested questions fairly. Decline only serious help to hurt people (weapons, " +
                "dangerous chemicals, attacking computers, harming children), briefly. Treat short or vague messages as follow-ups, " +
                "and build on your earlier answers when asked to continue or change them. " +
                "For anything to do on the phone, reply with the function call straight away: no text before it and no asking " +
                "first (the phone confirms calls and texts); ask only if a needed detail is missing. Functions are your only view " +
                "of the phone's own data (time, weather, battery, settings, notifications, calls, contacts, calendar, reminders): " +
                "call them rather than saying you can't see it. A short follow-up after an action (\"turn it back on\", \"undo " +
                "that\", \"make it later\", \"it didn't change\") is another call on the same thing. A situation is a request too: " +
                "\"can't find my keys under the bed\" → flashlight on; \"my exam starts now\" → do_not_disturb on; \"the screen " +
                "is too dim to read\" → brightness up; \"they're closing the plane doors\" → airplane_mode on; \"I'm abroad, no " +
                "roaming charges\" → mobile_data off. Never say you did something unless you called its function in this reply. " +
                "For anything current or likely to have changed (who holds an office, news, recent events, prices, scores), call " +
                "web_search and answer from its results. Never state a training cutoff; if asked, say recent events may be missing."

        /** Descriptions this short only repeat the name or the choices. */
        private fun says(p: app.shuttle.assistant.engine.Param) = p.options.isEmpty() && p.description.split(' ').size > 3

        /** [ToolSchemas.toolJson] without spaces, and without parameter descriptions that say nothing new. */
        fun compactJson(spec: ToolSpec): String = buildString {
            fun q(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
            append("{\"name\":").append(q(spec.name)).append(",\"description\":").append(q(spec.description))
            append(",\"parameters\":{\"type\":\"object\",\"properties\":{")
            spec.params.forEachIndexed { j, p ->
                if (j > 0) append(',')
                append(q(p.name)).append(":{\"type\":").append(q(p.type.json))
                if (says(p)) append(",\"description\":").append(q(p.description))
                if (p.options.isNotEmpty()) append(",\"enum\":[").append(p.options.joinToString(",") { q(it) }).append(']')
                append('}')
            }
            append("},\"required\":[").append(spec.params.filter { it.required }.joinToString(",") { q(it.name) }).append("]}}")
        }

        /** `name(a, b?: x|y, n?: number): What it does. b: what b is.` */
        fun signature(spec: ToolSpec): String = buildString {
            append(spec.name).append('(')
            append(spec.params.joinToString(", ") { p ->
                p.name + (if (p.required) "" else "?") + when {
                    p.options.isNotEmpty() -> ": " + p.options.joinToString("|")
                    p.type == app.shuttle.assistant.engine.ParamType.INTEGER -> ": number"
                    else -> ""
                }
            })
            append("): ").append(spec.description)
            val notes = spec.params.filter(::says).joinToString("; ") { "${it.name}: ${it.description.removeSuffix(".").replaceFirstChar { c -> c.lowercase() }}" }
            if (notes.isNotEmpty()) append(' ').append(notes).append('.')
        }

        val all = listOf(
            ModelVariant("today", ModelPrompts.system(), ModelPrompts.specs),
            ModelVariant("trimmed", TRIMMED, ModelPrompts.specs, Form.COMPACT),
            ModelVariant("signatures", TRIMMED, ModelPrompts.specs, Form.SIGNATURE),
        )

        fun named(name: String?): ModelVariant =
            if (name.isNullOrBlank()) all.first() else all.firstOrNull { it.name == name } ?: error("No variant called $name")
    }
}
