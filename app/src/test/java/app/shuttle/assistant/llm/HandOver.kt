package app.shuttle.assistant.llm

/**
 * Spots an answer from the chat instructions that says it can't see something the phone can
 * ("I don't have information about who called earlier"), so the request can be asked again
 * with the phone's tools. The model never called a tool made for this (0 of 96 replies in the
 * comparison of 18 December 2026), but it says so plainly every time, usually in its first words.
 *
 * Only for the comparison ([ModelVariant]) so far. It looks for two things close together near
 * the start: "I can't / don't have", and something that is the phone's to know. "I don't have
 * real-time stock prices" has only the first, and stays a web search.
 */
object HandOver {

    private val denial = Regex(
        "\\b(?:i (?:don't|do not|can't|cannot|am unable|am not able|have no|currently don't)|i'm (?:unable|not able)|unable to|no access)\\b[^.!?\\n]{0,160}",
    )

    private val phones = Regex(
        "\\b(?:your (?:\\w+ ){0,2}(?:phone|device|schedule|calendar|plans|activities|appointments?|events?|meetings?|agenda|messages?|texts?|" +
            "emails?|inbox|notifications?|calls?|contacts?|alarms?|timers?|reminders?|battery|location|settings?)|" +
            "weather|forecast|notifications?|appointments?|missed calls?|call (?:log|history)|who (?:\\w+ )?(?:called|texted|messaged)|" +
            "messages|calls? (?:on|from|you)|reminders?|alarms?|timers?)\\b",
    )

    fun needsPhone(answer: String): Boolean {
        val start = answer.take(300).lowercase().replace('’', '\'')
        return denial.findAll(start).any { phones.containsMatchIn(it.value) }
    }
}
