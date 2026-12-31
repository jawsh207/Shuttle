package app.shuttle.assistant.engine

/**
 * When to search the web without being told to. The model is meant to call web_search for
 * anything current, but a small model sometimes answers instead with "I don't have
 * real-time information" or "would you like me to search?". So Shuttle searches first for
 * questions that are plainly about now ([isCurrent]), and when an answer turns out to be one
 * of those deferrals ([isDeferral]) it searches and asks again rather than making the user
 * repeat themselves. Neither applies to text given to work on ([GivenText]), and no search is
 * ever longer than [cap] allows, so a pasted message can't be sent out whole. Pure Kotlin, so
 * it's unit-tested.
 */
object SearchHints {

    private const val CURRENCY = "usd|us dollars?|dollars?|bucks|eur|euros?|gbp|pounds? sterling|quid|jpy|yen|cad|canadian dollars?|" +
        "aud|australian dollars?|mxn|pesos?|inr|rupees?|cny|rmb|yuan|chf|swiss francs?|francs?|krw|won|bitcoins?|btc|eth|ethereum"

    private val currentPatterns = listOf(
        "\\b(?:latest|newest|most recent|current(?:ly)?|right now|nowadays|these days|this (?:week|month|year|season|weekend))\\b",
        "\\b(?:today'?s|tonight'?s|yesterday'?s|recent(?:ly)?|news|headlines|breaking)\\b",
        "\\b(?:score|scores|standings|who won|who is winning|who's winning|final score|game last night|playoffs?)\\b",
        "\\b(?:price of|prices?|cost of|how much (?:is|does|are) .+ (?:cost|worth)|stock|share price|exchange rate|bitcoin|mortgage rates?)\\b",
        "\\b(?:release date|released|come out|came out|coming out|launch(?:ed|es)?|new version|announced)\\b",
        "\\b(?:still (?:alive|open|available|running|the)|is .+ still)\\b",
        "\\bwho (?:is|'s) the (?:current )?(?:president|prime minister|ceo|mayor|governor|king|queen|pope|chancellor|leader|head coach|coach|owner|champion)\\b",
        "\\b(?:election|polls?|inflation|interest rates?|unemployment rate|gas prices?)\\b",
        // Money from one currency to another: rates change daily, so never from memory.
        "\\b(?:$CURRENCY)\\s+(?:in|to|into|as)\\s+(?:$CURRENCY|pounds)\\b|\\bhow many (?:$CURRENCY|pounds) (?:is|are|for|in)\\s+\\$?\\d",
        "\\$\\d+(?:\\.\\d+)?\\s+(?:in|to|into)\\s+(?:$CURRENCY|pounds)\\b",
        "\\b20(?:2[4-9]|3\\d)\\b",
        "\\b(?:open|close|opening hours|hours) (?:today|tonight|now|on)\\b",
        "\\bwhen (?:does|is|do|will) .+ (?:start|open|close|air|premiere|play|come out|release)\\b",
    ).map { Regex(it, RegexOption.IGNORE_CASE) }

    /** Whether a question is about now: news, scores, prices, who holds an office, new releases. */
    fun isCurrent(question: String): Boolean = currentPatterns.any { it.containsMatchIn(question) }

    /** Phrases that mean "I can't know that, go and look" rather than an answer. */
    private val offers = listOf(
        "would you like me to search", "want me to search", "shall i search", "should i search", "i can search",
        "i can look it up", "i can look that up", "like me to look", "want me to look it up", "search the web for you",
    )
    private val deferrals = listOf(
        "real-time", "real time", "up-to-date information", "up to date information", "current information",
        "latest information", "current data", "live data", "knowledge cutoff", "knowledge cut-off", "as of my last",
        "my last update", "my training data", "my training", "trained on data", "don't have access to the internet",
        "do not have access to the internet", "can't browse", "cannot browse", "unable to browse", "can't access the internet",
        "cannot access the internet", "don't have the ability to browse", "i recommend checking", "i'd recommend checking",
        "please check", "check a reliable", "check the latest", "check official", "for the most current",
        "for the most up-to-date", "for the latest", "don't have current", "do not have current", "beyond my knowledge",
        "i'm not aware of any", "i don't have information about", "i do not have information about", "may have changed since",
    )

    /**
     * Whether [answer] is a deferral rather than an answer: an offer to search, or a short
     * reply saying it can't know. A full answer that only ends with "check the latest
     * figures" doesn't count.
     */
    fun isDeferral(answer: String): Boolean {
        val a = answer.lowercase().replace('’', '\'')
        if (offers.any { it in a }) return true
        return a.length < 500 && deferrals.any { it in a }
    }

    /** Strong signs of "I can't know that", safe to act on before the answer is finished. */
    private val earlyDeferrals = listOf(
        "real-time", "real time", "up-to-date information", "up to date information", "current information",
        "latest information", "current data", "live data", "knowledge cutoff", "knowledge cut-off", "as of my last",
        "my last update", "my training data", "don't have access to the internet", "do not have access to the internet",
        "can't browse", "cannot browse", "unable to browse", "can't access the internet", "cannot access the internet",
        "don't have current", "do not have current", "beyond my knowledge", "don't have the ability to browse",
    )
    private val apology = Regex(
        "^(?:i'm sorry|i am sorry|sorry|i apologi[sz]e|unfortunately|as of)[^.!?]{0,90}?" +
            "(?:don't have|do not have|can't|cannot|unable|not able|no access|last update|knowledge|aware of)",
    )

    /**
     * Whether an answer that's still being written is turning out to be a deferral, judged on
     * its first few hundred characters only. Stricter than [isDeferral]: advice like "check
     * with your doctor" early in a real answer doesn't count.
     */
    fun isDeferralStart(partial: String, topic: Boolean = false): Boolean {
        val a = partial.take(400).lowercase().replace('’', '\'').trim()
        if (a.isEmpty()) return false
        return offers.any { it in a } || earlyDeferrals.any { it in a } || apology.containsMatchIn(a) ||
            (topic && unsure.containsMatchIn(a))
    }

    /**
     * "I don't have enough information to understand…", "Could you clarify…", "I'm not familiar
     * with…": the model not knowing a topic, said its own way. A search, but only for a topic
     * ([isTopic]); asked to clarify a phone request, it may really need to know more.
     */
    private val unsure = Regex(
        "^(?:i'm sorry,?\\s+|sorry,?\\s+)?(?:i\\s+(?:don't|do not)\\s+have\\s+(?:enough|any|much|specific|detailed)\\s+information|" +
            "i\\s+(?:don't|do not)\\s+(?:know|recogni[sz]e|understand)\\s+(?:what|the\\s+term|this|that|\"|which)|" +
            "i'm\\s+not\\s+(?:familiar|sure\\s+what|aware\\s+of|certain\\s+what)|i\\s+am\\s+not\\s+(?:familiar|sure\\s+what|aware)|" +
            "could\\s+you\\s+(?:please\\s+)?(?:clarify|provide\\s+more|give\\s+(?:me\\s+)?more|tell\\s+me\\s+more|explain\\s+what)|" +
            "can\\s+you\\s+(?:please\\s+)?(?:clarify|provide\\s+more|give\\s+(?:me\\s+)?more)|it(?:'s|\\s+is)\\s+(?:not\\s+clear|unclear)\\s+what)",
    )

    private val notTopic = Regex(
        "\\b(?:i|i'm|im|i've|me|my|mine|we|us|our|you|your|it|this|that|please|thanks|thank|" +
            "what|who|whom|whose|why|how|when|where|which|is|are|was|were|am|be|do|does|did|can|could|should|would|will|shall|may|might|" +
            "tell|explain|write|make|give|show|help|find|turn|set|open|play|call|text|send|remind|translate|summari[sz]e|compare|list|" +
            "describe|draft|create|suggest|recommend|let's|lets|hi|hello|hey|ok|okay|lol|haha|cool|nice|great|yes|no|yeah|yep|nope|" +
            "sure|wow|hmm|bye|goodbye|morning|night|sorry|" +
            // Verbs that make it a sentence, not a topic: "the eggs need boiling".
            "need|needs|want|wants|like|likes|love|hate|feel|feels|think|know|going|gonna|got|get|have|has|had|keep|keeps|" +
            "won't|can't|don't|doesn't|isn't|aren't|wasn't)\\b",
    )

    /**
     * A bare topic typed as into a search engine: "serverless nostr relay", "james webb
     * telescope". Up to six words with no question, request or person in them. Searched first,
     * since the model often doesn't know a niche topic and says so, or asks what's meant.
     */
    fun isBareTopic(asked: String): Boolean {
        val s = asked.trim().lowercase().replace('’', '\'').removeSuffix("?").removeSuffix(".").trim()
        if (s.isEmpty() || s.length > 60 || Regex("[0-9=+*/^%$]").containsMatchIn(s)) return false
        val words = s.split(Regex("\\s+"))
        if (words.size > 6 || words.any { !it.matches(Regex("[\\p{L}'&-]+")) }) return false
        return !notTopic.containsMatchIn(s)
    }

    /**
     * A question about a thing, rather than a request or a chat: a bare topic, or "what is X",
     * "who is X", "tell me about X", "explain X". When the model doesn't know one, it's searched.
     */
    fun isTopic(asked: String): Boolean {
        val s = asked.trim().lowercase().replace('’', '\'')
        if (isBareTopic(s)) return true
        return s.split(Regex("\\s+")).size <= 12 &&
            Regex("^(?:what(?:'s|\\s+is|\\s+are|\\s+was)|whats|who(?:'s|\\s+is|\\s+was|\\s+are)|tell\\s+me\\s+about|explain|define|what\\s+does\\s+.+\\s+mean|have\\s+you\\s+heard\\s+of|do\\s+you\\s+know\\s+(?:about|what))\\b").containsMatchIn(s) &&
            !Regex("\\b(?:my|me|i|you|your)\\b").containsMatchIn(s.replace(Regex("^(?:tell\\s+me|do\\s+you\\s+know|have\\s+you\\s+heard)"), ""))
    }

    /**
     * Whether enough of an answer has been written to start showing it: a whole first sentence
     * (or line), or a good stretch without one. Until then it might still turn out to be a
     * deferral, which is replaced by a search without ever showing.
     */
    fun showable(partial: String): Boolean {
        val t = partial.trim()
        if (t.length >= 220) return true
        if (t.length < 30) return false
        return Regex("[.!?:](\\s|$)|\n").containsMatchIn(t.substring(25))
    }

    /** "search it", "look that up": a search for the question before, not for the word "it". */
    fun refersBack(query: String): Boolean =
        query.trim().lowercase().removeSuffix("?").removeSuffix(".").trim() in
            setOf("it", "that", "this", "for it", "for that", "for this", "it up", "that up", "that for me", "it for me", "for me")

    private const val MAX_QUERY = 120

    /**
     * Search words cut to a sensible length, at a word. Applied to every search just before it's
     * sent (`search/WebSearch.kt`), whoever wrote it.
     */
    fun cap(query: String): String {
        val q = query.replace(Regex("\\s+"), " ").trim()
        if (q.length <= MAX_QUERY) return q
        val cut = q.take(MAX_QUERY)
        return if (q[MAX_QUERY] == ' ') cut else cut.substringBeforeLast(' ', cut)
    }

    /** The question as a search: without "can you tell me", "hey shuttle" and the like. */
    fun queryFor(question: String): String = question.trim()
        .replace(Regex("^(?:hey|hi|ok|okay)?\\s*shuttle[,!.]?\\s*", RegexOption.IGNORE_CASE), "")
        .replace(Regex("^(?:(?:can|could) you (?:please )?(?:tell me|find out|check|look up)|do you know|please tell me|tell me|i want to know|i'd like to know)\\s+", RegexOption.IGNORE_CASE), "")
        .trimEnd('?', '.', '!', ' ')
}
