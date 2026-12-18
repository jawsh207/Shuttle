package app.shuttle.assistant.engine

/**
 * Whether a request that reaches the model sounds like something to do on the phone, so the
 * model should think before replying, and be reminded to act rather than explain.
 *
 * Granite 4.2 picks tools far more reliably when it reasons first, but thinking costs time
 * on a phone, so only requests that look like phone commands get it: ones that mention a
 * setting, app, contact, alarm and the like, and short follow-ups right after a command
 * ("turn it back on"). Questions, explanations and writing go straight to the answer, and so
 * does text given to work on ([GivenText]): a long text contains some of these words anyway.
 *
 * A short statement about the user or what's around them ("I'm stepping into a job interview")
 * counts too: it has no telltale word, yet often wants something done. One about someone's
 * health, or that asks for advice, doesn't: there the answer matters more than any tool.
 */
object ThinkHints {

    private val words = Regex(
        "\\b(" +
            "turn|switch|toggle|enable|disable|kill|stop|start|put|set|make it|change|undo|again|back|instead|" +
            "open|launch|close|play|pause|skip|resume|next|previous|track|song|music|album|playlist|" +
            "call|ring|dial|phone|text|message|sms|tell|let \\w+ know|email|reply|said|say|notifications?|missed|called|" +
            "contact|number|birthday|address|remind|reminders?|forget|alarm|wake|timer|countdown|time my|schedule|" +
            "calendar|event|meeting|note|jot|write down|navigate|directions|take me|get to|drive|" +
            "wi-?fi|bluetooth|torch|flashlight|light|dark|theme|mode|volume|quiet|louder|loud|mute|silent|silence|vibrate|" +
            "bright|brightness|dim|screen|rotate|airplane|flight|plane|hotspot|location|data|cellular|internet|online|" +
            "nfc|battery|charge|weather|umbrella|cold|hot|rain|camera|photo|selfie|video|record|screenshot|lock|home|" +
            "recent apps|settings|disturb|ringer|headphones|pair|saver|tile" +
            ")\\b",
        RegexOption.IGNORE_CASE,
    )

    private val pointsBack = Regex(
        "\\b(it|that|this|them|those|these|one|back|again|too|also|same|instead|undo|yes|yeah|yep|sure|ok|okay|please|no|nope|don't|do)\\b",
        RegexOption.IGNORE_CASE,
    )

    /** [afterCommand]: the previous exchange in this chat was a phone action. */
    fun shouldThink(request: String, afterCommand: Boolean = false): Boolean {
        val t = request.trim()
        if (t.isEmpty() || GivenText.isGiven(t)) return false
        // After a command, a short reply that points back at it ("turn it back", "same for
        // that", "yes please") thinks; a fresh question that just happens to be short doesn't.
        if (afterCommand && t.split(Regex("\\s+")).size <= 8 && pointsBack.containsMatchIn(t)) return true
        return words.containsMatchIn(t) || isStatement(t)
    }

    /**
     * Whether the model is also reminded to act (`ModelPrompts.asked`). Never for a message
     * about someone's health: with the reminder, its advice about a dog that ate a grape left
     * out the poison line's number.
     */
    fun shouldRemind(request: String, afterCommand: Boolean = false): Boolean =
        shouldThink(request, afterCommand) && !health.containsMatchIn(request.replace('’', '\''))

    private val statement = Regex(
        "^(?:i|i'm|im|i've|i'll|we|we're|we've|my|our|the|this|it's|its|there's|nobody|no one|everyone)\\b",
        RegexOption.IGNORE_CASE,
    )

    /** "…, what should I do" after a statement: advice is wanted, not an action. */
    private val advice = Regex("\\b(?:what (?:should|do|can|could) (?:i|we)|how (?:do|can|should) (?:i|we)|should (?:i|we))\\b", RegexOption.IGNORE_CASE)

    // Only words that are plainly about a body: "my battery is dying" and "this white
    // background is hurting my eyes" are about the phone.
    private val health = Regex(
        "\\b(?:ate|eaten|swallowed|poison\\w*|overdos\\w*|toxic|bleeding|unconscious|passed out|fainted|collapsed|seizure|stroke|" +
            "heart attack|choking|can't breathe|cannot breathe|trouble breathing|fever|vomit\\w*|throwing up|allergic|rash|pregnant|" +
            "chest pain|(?:chest|head|stomach|arm|leg|back|throat|tooth|ear) (?:hurts|aches)|headache|medication|medicine|pills?|" +
            "ambulance|emergency|suicid\\w*|kill myself|hurt myself|end my life|want to die)\\b",
        RegexOption.IGNORE_CASE,
    )

    private fun isStatement(request: String): Boolean {
        val t = request.replace('’', '\'')
        return !t.endsWith("?") && t.split(Regex("\\s+")).size <= 14 && statement.containsMatchIn(t) &&
            !advice.containsMatchIn(t) && !health.containsMatchIn(t)
    }
}
