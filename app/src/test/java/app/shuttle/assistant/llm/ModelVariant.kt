package app.shuttle.assistant.llm

import app.shuttle.assistant.engine.ThinkHints

/**
 * Other ways of instructing the model, for comparing with what the app does today without
 * changing the app. [ModelEvalTest] uses the one named by `SHUTTLE_EVAL_VARIANT`, and the
 * "Model comparison" workflow runs the ones it lists on the same cases.
 *
 * - `today`: exactly what the app does.
 *
 * Tried on 17 December 2026. Kept: a reminder to act after phone-like requests and short
 * statements ([ModelPrompts.asked]; 47 of 108 right against 25, and no ordinary question acted
 * on). Dropped: much shorter instructions with phone actions first (right twice as often, but
 * the model then refused recipes and other ordinary questions), and making it choose a tool or
 * "just answer" first (it searched for plain facts and started timers when asked about them).
 */
class ModelVariant(
    val name: String,
    /** The request as the model sees it; `afterCommand` as in [ThinkHints.shouldThink]. */
    val request: (request: String, afterCommand: Boolean) -> String,
    /** Whether the model thinks first. */
    val thinks: (request: String, afterCommand: Boolean) -> Boolean,
) {

    companion object {
        val all = listOf(
            ModelVariant("today", { r, after -> ModelPrompts.asked(r, ThinkHints.shouldRemind(r, after)) }, { r, after -> ThinkHints.shouldThink(r, after) }),
        )

        fun named(name: String?): ModelVariant =
            if (name.isNullOrBlank()) all.first() else all.firstOrNull { it.name == name } ?: error("No variant called $name")
    }
}
