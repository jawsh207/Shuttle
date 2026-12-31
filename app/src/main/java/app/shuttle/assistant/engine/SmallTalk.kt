package app.shuttle.assistant.engine

/**
 * Short replies to the social things people say to an assistant: hello, thanks, "what can you
 * do?", "never mind".
 *
 * These aren't commands, but answering "I can't do that yet" to "thank you" feels broken, and
 * "what can you do?" is the most useful question a new user can ask. Replies are fixed text,
 * so they work with no model. [Reply.close] is set for dismissals ("never mind"), which close
 * the panel.
 */
object SmallTalk {

    data class Reply(val text: String, val close: Boolean = false)

    private fun matches(s: String, vararg patterns: String) = patterns.any { Regex(it).matches(s) }

    const val HELP =
        "I can switch things like Wi-Fi and Quick Settings tiles, play music, set and check alarms, timers and reminders, " +
            "read your calendar, messages and missed calls, check the weather, call, text and email your contacts, " +
            "remember things for you, run your routines, and search the web. You can also share text or a link to me to summarize it. " +
            "Try \"remind me to call Mom at 6\" or \"play some jazz\"."

    fun reply(input: String): Reply? {
        val s = input.lowercase().replace('’', '\'').replace(Regex("[^a-z' ]"), " ").replace(Regex("\\s+"), " ").trim()
            .removePrefix("hey ").removePrefix("ok ").removePrefix("okay ").trim()
        if (s.isEmpty()) return null
        return when {
            matches(s, "(?:hi|hello|hey|hiya|yo|howdy|good (?:morning|afternoon|evening)|shuttle|hey shuttle|hi shuttle)(?: shuttle| there)?") ->
                Reply("Hi! What can I do for you?")
            matches(s, "(?:thanks|thank you|thank you so much|thanks a lot|cheers|ta|nice|great|perfect|awesome|cool|got it)(?: shuttle)?") ->
                Reply("You're welcome.")
            matches(s, "(?:what can you do|what do you do|help|help me|what are your commands|what commands (?:do you know|can i use|are there)|what can i (?:say|ask)|how do (?:you|i use you) work)") ->
                Reply(HELP)
            matches(s, "(?:who are you|what are you|what's your name|whats your name|what is your name)") ->
                Reply("I'm Shuttle, the assistant on your phone. Everything I do happens on this device.")
            matches(s, "(?:good ?night|night night|nighty night|i'm going to (?:bed|sleep)|im going to (?:bed|sleep)|i'm off to bed|im off to bed|time for bed|going to bed)(?: shuttle)?") ->
                Reply("Good night! Say \"do not disturb\" if you'd like the phone quiet.")
            matches(s, "(?:how are you|how's it going|hows it going|how are you doing|what's up|whats up|sup)") ->
                Reply("All good, thanks. What can I do for you?")
            matches(s, "(?:never ?mind|nevermind|forget it|cancel|cancel that|nothing|no|nope|stop|that's all|thats all|that's it|thats it|done|bye|goodbye|see you|go away|close|exit)(?: thanks| thank you)?") ->
                Reply("Okay.", close = true)
            else -> null
        }
    }
}
