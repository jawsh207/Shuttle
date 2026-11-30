package app.shuttle.assistant.engine

/**
 * Reads an offer in the model's reply ("I'll turn off cellular data to save data. Would you
 * like me to go ahead?"), so a plain "yes" carries out exactly that, instantly, instead of
 * going back to the model to guess what it meant.
 *
 * The offered action is taken from the reply's own words ("turn off cellular data") and
 * understood by [CommandParser], so it's only acted on when it's something the quick rules
 * know; otherwise the "yes" goes to the model as before (with a moment of thought).
 */
object Offers {

    private val lead = Regex(
        "(?:would\\s+you\\s+like\\s+me\\s+to|do\\s+you\\s+want\\s+me\\s+to|want\\s+me\\s+to|shall\\s+i|should\\s+i|" +
            "i\\s+can|i'll|i\\s+will|i'm\\s+going\\s+to|i\\s+am\\s+going\\s+to|let\\s+me)\\s+(.+?)" +
            "(?=[.?!,;:(]|\\s+(?:to\\s+help|so\\s+that|so\\s+you|so\\s+it|which|because|for\\s+you|now|first|then|if\\s+you)\\b|$)",
        RegexOption.IGNORE_CASE,
    )

    /** Whether [reply] ends by asking the user something, as an offer does. */
    fun isOffer(reply: String): Boolean =
        reply.trim().trimEnd('*', ')', ' ').endsWith("?") && lead.containsMatchIn(reply)

    /** The phone action [reply] offers, if it offers one the quick rules understand. */
    fun call(reply: String): ToolCall? {
        if (!isOffer(reply)) return null
        val text = reply.replace('’', '\'')
        return lead.findAll(text).firstNotNullOfOrNull { m -> CommandParser.parse(m.groupValues[1].trim()) }
    }
}
