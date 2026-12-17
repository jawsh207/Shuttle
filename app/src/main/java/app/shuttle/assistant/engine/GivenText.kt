package app.shuttle.assistant.engine

/**
 * Tells a message that *contains* something to work on (a pasted article, an email, "translate
 * this: …") from one that is itself a question or a command.
 *
 * Every other rule here looks for telltale words, and a long enough text contains them all: an
 * article that mentions a "recent" "price" looked like a question about now, so Shuttle
 * searched the web for the whole article instead of summarizing it. Given text therefore goes
 * straight to the model: no quick rules, no automatic search, no second-guessing of the answer.
 *
 * The one exception is dictation. "Text Sam saying …" followed by a long message is still a
 * command, so [dictated] lets through the few tools whose content is the user's own words.
 * Pure Kotlin, so it's unit-tested.
 */
object GivenText {

    /** Longer than any question or command people say in one go, dictation aside. */
    private const val LONG = 240

    /** With line breaks, shorter text is already more likely pasted than asked. */
    private const val LONG_WITH_LINES = 120

    /** The longest message that may be searched for without the user or the model asking. */
    private const val SHORT_QUESTION = 160

    private const val VERB = "(?:summari[sz]e|sum\\s+up|tl;?dr|translate|rewrite|rephrase|reword|paraphrase|proofread|shorten|simplify|explain|fix|correct|edit|improve)"

    /** "Summarize this: …", "translate the following …", "proofread: …", with the text itself after it. */
    private val aboutText = Regex(
        "^(?:please\\s+|(?:can|could|would)\\s+you\\s+(?:please\\s+)?)?$VERB\\b[^:\\n]{0,60}(?::\\s|\\n)\\s*\\S.*",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )

    fun isGiven(message: String): Boolean {
        val m = message.trim()
        return m.length > LONG || (m.length > LONG_WITH_LINES && '\n' in m) || aboutText.matches(m)
    }

    /** Short enough to be a question in its own right, so it may be searched as it stands. */
    fun isShortQuestion(message: String): Boolean = message.trim().length <= SHORT_QUESTION && !isGiven(message)

    // "Message from John: …" and "Note that …" start a pasted message, not a dictated one.
    private val dictation = Regex(
        "^(?:please\\s+|(?:can|could|would)\\s+you\\s+(?:please\\s+)?)?" +
            "(?:text|message|sms|send|e-?mail|reply|tell|let|note|make|take|add|create|write|jot|remember|remind)\\b(?!\\s+(?:from|that)\\b)",
        RegexOption.IGNORE_CASE,
    )
    private val dictatedTools = setOf("send_sms", "reply_message", "send_email", "add_note", "remember", "set_reminder")

    /** The message, note or reminder a long [message] dictates, or null when it isn't one. */
    fun dictated(message: String): ToolCall? {
        val m = message.trim()
        if (aboutText.matches(m) || !dictation.containsMatchIn(m)) return null
        return CommandParser.parse(m)?.takeIf { it.name in dictatedTools }
    }
}
