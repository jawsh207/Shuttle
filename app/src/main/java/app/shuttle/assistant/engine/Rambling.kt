package app.shuttle.assistant.engine

/**
 * Notices when the model is going round in circles: re-working an answer out loud ("Wait—",
 * "No, actually", "Let me recount", "Better method:") or writing the same sentence over and
 * over. Asked to double-check a date sum, it once filled the screen with that.
 *
 * The app checks the visible answer as it's written and stops the model as soon as this says
 * so, and shows [NOTE] instead of the muddle. A single "actually" doesn't count: it takes
 * several restarts, or a sentence written three times. Pure Kotlin, unit-tested.
 */
object Rambling {

    const val NOTE = "I started going round in circles on this one, so I stopped rather than give you a muddled answer. " +
        "Asking it a different way may help; sums, dates and conversions asked directly (\"30 days after 11/28/2026\") " +
        "are worked out exactly."

    /** Phrases that start the answer over. Each counts once wherever it appears. */
    private val restarts = Regex(
        "(?:^|[\\s(.,;:!?*-])(?:" +
            "wait\\s*[—–-]|wait[,.!:]|wait\\s*\\.\\.\\.|hmm+|" +
            "no\\s*[—–,]\\s*(?:actually|wait|that|let|i)|\\?\\s*no\\b|" +
            "actually\\s*[,—–:]|actually,?\\s+simpler|on\\s+second\\s+thought|scratch\\s+that|correction\\s*:|" +
            "let\\s+me\\s+(?:re-?check|recount|recalculate|re-?verify|verify|double[- ]?check|re-?do|try\\s+again|count\\s+again|think\\s+again|start\\s+over|re-?think)|" +
            "let's\\s+(?:recount|recalculate|re-?do|try\\s+again|start\\s+over|re-?check|count\\s+(?:again|day[- ]by[- ]day)|do\\s+(?:this|it)\\s+(?:again|properly|precisely)|do\\s+precise)|" +
            "better\\s+method|another\\s+(?:way|approach|method)\\s*:|alternative(?:ly)?\\s*:|simpler\\s*:|i'll\\s+use\\s+a\\s+(?:reliable|different|better)\\s+(?:approach|method)|" +
            "i\\s+made\\s+(?:a|an)\\s+(?:mistake|error)|that's\\s+(?:not\\s+right|wrong|incorrect)|that\\s+(?:can't|doesn't)\\s+be\\s+right" +
            ")",
        RegexOption.IGNORE_CASE,
    )

    /** Whether [text] (the visible answer so far) is going round in circles. */
    fun circling(text: String): Boolean {
        if (text.length < 200) return false
        if (restarts.findAll(text).count() >= 3) return true
        // The same sentence of six words or more, three times.
        val sentences = text.lowercase().split(Regex("(?<=[.!?])\\s+|\\n+"))
            .map { it.replace(Regex("[^a-z0-9 ]"), "").replace(Regex("\\s+"), " ").trim() }
            .filter { it.split(' ').size >= 6 }
        return sentences.groupingBy { it }.eachCount().values.any { it >= 3 }
    }
}
