package app.shuttle.assistant.llm

import app.shuttle.assistant.engine.GivenText
import app.shuttle.assistant.engine.ThinkHints

/**
 * Other ways of instructing the model, for comparing with what the app does today without
 * changing the app. [ModelEvalTest] uses the one named by `SHUTTLE_EVAL_VARIANT`, and the
 * "Model comparison" workflow runs them all on the same cases.
 *
 * - `today`: the app's own instructions.
 * - `remind`: the same, with a short reminder to act added after a message that sounds like a
 *   phone command ([ThinkHints], which the app already uses to decide when to think first).
 *   Ordinary questions are sent exactly as today.
 * - `remind-wide`: also after a short statement about the user or what's around them ("I'm
 *   stepping into a job interview"), which then thinks first too.
 *
 * Tried before, on 17 December 2026, and dropped: much shorter instructions with phone actions first (right
 * twice as often, but the model then refused recipes and other ordinary questions), and
 * making it choose a tool or "just answer" first (it searched for plain facts and started
 * timers when asked about them).
 */
class ModelVariant(val name: String, private val reminds: (request: String, commandLike: Boolean) -> Boolean, private val wide: Boolean = false) {

    /** The request as the model sees it; [commandLike] is the app's own judgement. */
    fun request(request: String, commandLike: Boolean): String =
        if (!GivenText.isGiven(request) && reminds(request, commandLike)) "$request\n\n$REMINDER" else request

    /** Whether the model thinks first. */
    fun thinks(request: String, commandLike: Boolean): Boolean = commandLike || (wide && isStatement(request))

    companion object {
        const val REMINDER = "(If one of your functions can do this, look it up or help with this situation, call it now instead of " +
            "explaining or offering. If not, just answer.)"

        private val statement = Regex("^(?:i|i'm|im|i've|i'll|we|we're|we've|my|our|the|this|it's|its|there's|nobody|no one|everyone)\\b", RegexOption.IGNORE_CASE)

        fun isStatement(request: String): Boolean {
            val t = request.trim().replace('’', '\'')
            return !t.endsWith("?") && t.split(Regex("\\s+")).size <= 14 && !GivenText.isGiven(t) && statement.containsMatchIn(t)
        }

        val all = listOf(
            ModelVariant("today", { _, _ -> false }),
            ModelVariant("remind", { _, commandLike -> commandLike }),
            ModelVariant("remind-wide", { request, commandLike -> commandLike || isStatement(request) }, wide = true),
        )

        fun named(name: String?): ModelVariant =
            if (name.isNullOrBlank()) all.first() else all.firstOrNull { it.name == name } ?: error("No variant called $name")
    }
}
