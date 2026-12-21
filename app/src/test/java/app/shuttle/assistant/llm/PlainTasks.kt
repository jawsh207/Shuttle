package app.shuttle.assistant.llm

import app.shuttle.assistant.engine.GivenText

/**
 * Whether a message is plainly a harmless task the short chat instructions can take: a recipe,
 * something to write or translate, a text to work on, a sum, general knowledge.
 *
 * Only for the comparison ([ModelVariant]) so far. It lists what may go to the short set, not
 * what may not, because health questions can't be listed: a long list of medical words still
 * missed 32 of 40 new ones, and even listing tasks let 17 of 56 through at first ("my husband won't wake up"). This way anything unexpected gets the
 * app's own instructions and only costs some speed. [HealthTopics] still has the last word, for
 * "write me a plan to lose weight" and the like.
 */
object PlainTasks {

    private val please = "(?:(?:hey |hi |ok )?shuttle,? )?(?:please |(?:can|could|would) you (?:please )?|i need you to |i(?:'d| would) like you to |help me (?:to )?)?"

    private val tasks = listOf(
        // Cooking something, not whether it's safe to eat.
        "(?:(?:give|show|find|tell) me |i need |i want |what's |do you have )?(?:a |an |the |some |your |\\w+ )?(?:\\w+ ){0,4}recipes?\\b.*",
        "how (?:do|can|would|should) (?:i|you) (?:make|cook|bake|roast|grill|fry) .*",
        // Writing and working with words.
        "(?:write|draft|compose|rewrite|rephrase|reword|paraphrase|proofread|shorten|summari[sz]e|translate|edit|brainstorm)\\b.*",
        "(?:how do (?:you|i) say|what's|what is) .+ in (?:spanish|french|german|italian|portuguese|japanese|chinese|mandarin|korean|arabic|russian|dutch|latin|polish|greek|hindi|swedish|turkish)\\b.*",
        "(?:give me|suggest|come up with|what are|what's|i need) (?:a |an |some |a few |\\w+ )?(?:good |funny |creative )?(?:names?|titles?|ideas?|jokes?|riddles?|puns?|captions?|rhymes?|synonyms?|examples?)\\b.*",
        "tell me (?:a|another|some) (?:\\w+ )?(?:jokes?|story|stories|riddles?|facts?|fun facts?)\\b.*",
        "(?:what does|define) .+ (?:mean|stand for)\\b.*",
        // Sums and units.
        "(?:what's|what is|calculate|how much is) [\\d(][\\d.,% ()+*/x^-]*(?:(?:percent|times|plus|minus|divided by|squared|of) ?[\\d.,% ]*)*\\??",
        "what's the square root of .*",
        "convert .*",
        "how many (?:cups|ounces|feet|inches|miles|kilometers|grams|pounds|teaspoons|tablespoons|quarts|pints|liters|days|weeks) (?:are )?(?:in|until) .*",
        // General knowledge: people, places, history, how things are made.
        "who (?:painted|wrote|invented|discovered|composed|directed|built|founded|designed|won|was|were|sang|played|said)\\b.*",
        "(?:what's|what is|what was|which is|where is|where's) the (?:capital|population|tallest|largest|longest|biggest|highest|deepest|oldest|smallest|fastest|plot|meaning|origin|history|currency|language)\\b.*",
        "(?:what year|when) (?:did|was|were) .*",
        "(?:summari[sz]e|explain|what's) the plot of .*",
        "(?:explain|describe|how (?:does|do|is|are|did)) .+ (?:work|works|made|built|formed)\\??",
        "why (?:is|are|was|were|does|did) the .*",
        "why do we .*",
        "(?:what's|what is|what are) the (?:differences?|pros and cons|advantages|arguments|rules)\\b.*",
        "(?:compare|pros and cons of)\\b.*",
        "plan (?:a|an|my|the) .*(?:trip|weekend|itinerary|party|vacation|holiday|visit).*",
    ).map { Regex("^$please(?:$it)$", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)) }

    fun isOne(message: String): Boolean {
        val m = message.trim().replace('’', '\'').replace("what is", "what's")
        if (HealthTopics.isAbout(m)) return false
        return GivenText.isGiven(m) || tasks.any { it.matches(m) }
    }
}
