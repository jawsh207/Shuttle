package app.shuttle.assistant.engine

/**
 * Which source a search should start with, so the general web search is the last resort
 * rather than the first.
 *
 * - [Kind.PLACE]: opening hours and nearby places ("is the library open on Sunday", "nearest
 *   pharmacy"). OpenStreetMap knows these, near where the phone is.
 * - [Kind.REFERENCE]: settled facts ("who was Ada Lovelace", "what is a black hole"). Wikipedia.
 * - [Kind.GENERAL]: news, prices, scores and anything current: the web search, then Wikipedia.
 *
 * Wikipedia and OpenStreetMap both allow reuse with credit, which every answer gives in its
 * sources; that keeps most lookups off the general web search.
 */
object SearchKinds {

    enum class Kind { PLACE, REFERENCE, GENERAL }

    private const val IC = "(?i)"
    private const val DAY = "(?:monday|tuesday|wednesday|thursday|friday|saturday|sunday)s?|weekends?|today|tonight|tomorrow"
    private const val WHEN = "(?:\\s+(?:on\\s+\\w+|$DAY|now|right\\s+now|this\\s+\\w+|late|early|at\\s+\\S+|on\\s+the\\s+\\w+))*"

    private val place = listOf(
        Regex("${IC}^(?:is|are)\\s+(?:the\\s+)?(.+?)\\s+(?:still\\s+)?open$WHEN\\??$"),
        Regex("${IC}^(?:what\\s+time|when)\\s+(?:does|do|will)\\s+(?:the\\s+)?(.+?)\\s+(?:open|close|shut)$WHEN\\??$"),
        Regex("${IC}^(?:what\\s+are\\s+)?(?:the\\s+)?(?:opening\\s+)?hours\\s+(?:for|of|at)\\s+(?:the\\s+)?(.+?)$WHEN\\??$"),
        Regex("${IC}^(?:what\\s+are\\s+)?(?:the\\s+)?(.+?)(?:'s)?\\s+(?:opening\\s+)?hours$WHEN\\??$"),
        Regex("${IC}^(?:where(?:'s|\\s+is)\\s+)?(?:the\\s+)?(?:nearest|closest)\\s+(.+?)\\??$"),
        Regex("${IC}^(?:find\\s+(?:me\\s+)?|where(?:'s|\\s+is)\\s+)?(?:an?\\s+|the\\s+)?(.+?)\\s+(?:near\\s+me|nearby|around\\s+here|close\\s+by)\\??$"),
    )

    private val current = Regex(
        "${IC}\\b(today|tonight|now|current|currently|latest|recent|this\\s+(?:week|year|month|season|weekend)|news|price|cost|score|won|winning|playing|weather|forecast|stock|release|come\\s+out)\\b",
    )
    private val reference = Regex(
        "${IC}^(?:who|what)\\s+(?:is|was|were|are)\\s+(?:a|an|the)?\\s*\\S.*|^(?:tell\\s+me\\s+about|history\\s+of|meaning\\s+of|define|definition\\s+of)\\s+\\S.*",
    )

    fun kind(query: String): Kind {
        val q = query.trim()
        if (placeName(q) != null) return Kind.PLACE
        if (reference.matches(q) && !current.containsMatchIn(q)) return Kind.REFERENCE
        return Kind.GENERAL
    }

    /** The place asked about ("library" from "is the library open on Sunday"), if it's a place question. */
    fun placeName(query: String): String? {
        val q = query.trim().replace('’', '\'')
        if (Regex("${IC}\\bopen\\s+source\\b").containsMatchIn(q)) return null
        return place.firstNotNullOfOrNull { it.find(q)?.groupValues?.get(1) }
            // Search words like "library Sunday hours" keep the day in the name: take it out.
            ?.replace(Regex("$IC\\b(?:$DAY)\\b"), " ")?.replace(Regex("\\s+"), " ")
            ?.trim()?.removePrefix("my ")?.trim()
            ?.takeIf { it.isNotEmpty() && it.length <= 60 }
    }
}
