package app.shuttle.assistant.engine

import java.time.ZonedDateTime

/**
 * Decides who handles a request: the quick rules, a follow-up to the last command, a "yes" to
 * the model's offer, a search, an instant answer, small talk, or the model. Text given to work
 * on ([GivenText]) skips all of that and goes to the model.
 *
 * Pure, so the app (`AssistantViewModel.submit`) and the model test (`ModelEvalTest`) take
 * exactly the same path: the test's whole-assistant score is the app's real behaviour, not a
 * copy of it. Shared text and routines are handled before this, in the app.
 */
object Router {

    /** What came just before, in this chat. */
    data class Before(
        /** The most recent phone command in the last few exchanges. */
        val lastCall: ToolCall? = null,
        /** Whether the very last exchange was a phone command. */
        val lastIsCommand: Boolean = false,
        /** The model's last reply, when the last exchange was one. */
        val lastModelText: String? = null,
        val modelReady: Boolean = true,
        /** What the user asked last time, for "and for a child?" after a dose question. */
        val lastAsked: String? = null,
    )

    sealed interface Route {
        /** Phone commands to run. */
        data class Run(val calls: List<ToolCall>) : Route
        /** A search ("search for…", "look up…"); [refersBack] means "search it": the previous question. */
        data class Search(val query: String, val refersBack: Boolean) : Route
        data class Instant(val text: String) : Route
        data class Chat(val reply: SmallTalk.Reply) : Route
        /** Someone took or swallowed too much: fixed text, never the model ([HealthSafety]). */
        data class Safety(val text: String) : Route
        /** How much of a medicine is safe: search results shown as they are, never the model. */
        data class Dose(val query: String) : Route
        /** The model, after a search for [presearch] when the question is plainly about now. */
        data class Model(val presearch: String?) : Route
        /** "Continue", "next": carry on with the model's answer. */
        data object ModelFollowUp : Route
        /** The model would answer, but it isn't downloaded yet. */
        data object NoModel : Route
    }

    fun route(asked: String, before: Before, now: ZonedDateTime = ZonedDateTime.now(), use24h: Boolean = false): Route {
        // Pasted text goes straight to the model: the words in it aren't a command or a search.
        if (GivenText.isGiven(asked)) {
            GivenText.dictated(asked)?.let { return Route.Run(listOf(it)) }
            return if (before.modelReady) Route.Model(null) else Route.NoModel
        }
        // Where a wrong answer can hurt someone, the model doesn't write it, with or without a model.
        HealthSafety.emergency(asked)?.let { return Route.Safety(it) }
        if (HealthSafety.isDoseQuestion(asked)) return Route.Dose(SearchHints.queryFor(asked))
        if (before.lastAsked != null && HealthSafety.isDoseQuestion(before.lastAsked) && HealthSafety.asksAmount(asked)) {
            return Route.Dose(SearchHints.queryFor("${before.lastAsked} $asked"))
        }
        // "Yes" to the model offering a phone action: exactly that, when the quick rules know it.
        if (before.lastModelText != null && Replies.yesNo(asked) == Replies.Answer.YES) {
            Offers.call(before.lastModelText)?.let { return Route.Run(listOf(it)) }
        }
        // "Turn it off", "it's still on", "try again": the last phone command, done properly,
        // never left to the model, which might only say it had done it. A bare "again" after a
        // model answer is about that answer instead.
        FollowUps.resolve(asked, before.lastCall)?.let { call ->
            val retryOnly = call.args == (before.lastCall!!.args - CONFIRMED)
            if (!retryOnly || before.lastIsCommand) return Route.Run(listOf(call))
        }
        // Mid-conversation with the model, "continue" or "next" means go on with that answer.
        val inModelChat = before.modelReady && before.lastModelText != null
        if (inModelChat && CommandParser.isFollowUp(asked)) return Route.ModelFollowUp
        val calls = CommandParser.parseAll(asked)
        calls.singleOrNull()?.takeIf { it.name == "web_search" }?.let { search ->
            val query = search.args["query"] ?: asked
            return Route.Search(query, SearchHints.refersBack(query))
        }
        if (calls.isNotEmpty()) return Route.Run(calls)
        // Sums, conversions and the time elsewhere: on the spot, even mid-chat.
        InstantAnswers.answer(asked, now, use24h)?.let { return Route.Instant(it) }
        if (!inModelChat) SmallTalk.reply(asked)?.let { return Route.Chat(it) }
        if (!before.modelReady) return Route.NoModel
        // Plainly about now (news, scores, prices, who holds an office): search first rather
        // than let the model guess from what it learned in training. Only short questions: for a
        // longer message the model decides, and writes the search words itself.
        return Route.Model(if (GivenText.isShortQuestion(asked) && SearchHints.isCurrent(asked)) SearchHints.queryFor(asked) else null)
    }
}
