package app.shuttle.assistant.engine

/**
 * A short written record of the part of a long chat the model no longer sees, so it still
 * knows what was asked and answered earlier ("the restaurant I mentioned", "what did you say
 * about the second one?").
 *
 * The model's memory holds only so much of a chat, so the oldest turns are dropped in big
 * steps (see `conversation()` in AssistantViewModel). Rather than lose them, each dropped turn
 * leaves one line here: the question and the first sentence of the answer. It's built without
 * the model, instantly, so a long chat never waits for a summary to be written. The newest
 * lines are kept when there are too many.
 */
object ChatDigest {

    data class Turn(val asked: String, val answer: String)

    /** One line per turn. */
    fun lines(turns: List<Turn>): List<String> = turns.filter { it.asked.isNotBlank() }.map { t ->
        val asked = short(t.asked, 100)
        val answer = firstSentence(plain(t.answer), 160)
        if (answer.isEmpty()) "- I asked \"$asked\"" else "- I asked \"$asked\"; you said: $answer"
    }

    /** The record as it's given to the model, at most about [budget] characters; empty if none. */
    fun text(lines: List<String>, budget: Int = 1600): String {
        if (lines.isEmpty()) return ""
        val kept = ArrayDeque<String>()
        var size = 0
        for (line in lines.asReversed()) {
            if (size + line.length + 1 > budget && kept.isNotEmpty()) break
            kept.addFirst(line)
            size += line.length + 1
        }
        val skipped = if (kept.size < lines.size) " (only the most recent part)" else ""
        return "Earlier in this chat, which you no longer see in full$skipped:\n" + kept.joinToString("\n")
    }

    private fun plain(s: String) = s
        .replace(Regex("```.*?```", RegexOption.DOT_MATCHES_ALL), " ")
        .replace(Regex("[*_#`>]+"), "")
        .replace(Regex("\\[([^\\]]*)]\\([^)]*\\)"), "$1")
        .replace(Regex("\\s+"), " ")
        .trim()

    private fun firstSentence(s: String, max: Int): String {
        val end = Regex("(?<=[.!?])\\s").find(s)?.range?.first ?: s.length
        return short(s.substring(0, end), max)
    }

    private fun short(s: String, max: Int): String {
        val t = s.replace(Regex("\\s+"), " ").trim()
        return if (t.length <= max) t else t.take(max - 1).substringBeforeLast(' ') + "…"
    }
}
