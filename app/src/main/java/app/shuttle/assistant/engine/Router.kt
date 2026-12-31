package app.shuttle.assistant.engine

import java.time.ZonedDateTime

/**
 * The one place that decides what a message does. In this order, and the first that applies
 * wins:
 *
 * 1. Text given to work on ([GivenText]): the model, unless it's dictated into a message or note.
 * 2. A follow-up: "yes" to the model's offer of a phone action, "turn it off" after a command,
 *    "continue" mid-answer.
 * 3. Phone commands and outright searches ([CommandParser]), however the rest is worded.
 * 4. Instant answers ([InstantAnswers]): sums, conversions, the time elsewhere.
 * 5. Emergencies ([HealthSafety]): fixed text, never the model, even before it's downloaded.
 * 6. Small talk ([SmallTalk]), outside a chat with the model.
 * 7. The model, with how it should answer decided here too ([Route.Model]): search first, think
 *    first, a reminder to act, or a search if it answers "I don't have real-time information".
 *
 * Pure, so the app (`AssistantViewModel.submit`) and the model test (`ModelEvalTest`) take
 * exactly the same path. `eval/routes.tsv` holds messages with where they must, and mustn't,
 * end up; `RouterExamplesTest` checks every rule against all of them, so a new rule can't
 * quietly break an old one. Shared text and routines are handled before this, in the app.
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
        /** The question, when the last exchange was an instant answer. */
        val lastInstantAsked: String? = null,
    ) {
        /** The last exchange was a phone command, or the model offering one. */
        val afterCommand: Boolean get() = lastIsCommand || lastModelText?.let(Offers::isOffer) == true
    }

    sealed interface Route {
        /** Phone commands to run. */
        data class Run(val calls: List<ToolCall>) : Route
        /** A search ("search for…", "look up…"); [refersBack] means "search it": the previous question. */
        data class Search(val query: String, val refersBack: Boolean) : Route
        data class Instant(val text: String) : Route
        data class Chat(val reply: SmallTalk.Reply) : Route
        /** Someone took or swallowed something harmful: fixed text, never the model ([HealthSafety]). */
        data class Safety(val text: String) : Route
        /**
         * The model. [presearch]: search for this first, the question being plainly about now.
         * [think]: think briefly first, the request sounding like the phone ([ThinkHints]), and
         * [remind]: with the reminder to act. [mayDefer]: a short question, searched instead if
         * the answer starts "I don't have real-time information". [doseNote]: [HealthSafety.DOSE_NOTE] goes under it.
         * [topic]: a question about a thing, so "I'm not familiar with…" or "could you clarify"
         * also means search ([SearchHints.isDeferralStart]). [recheck]: "are you sure?" about its last answer, asked to check it quietly and reply
         * in a sentence or two ([ModelPrompts.asked]).
         */
        data class Model(
            val presearch: String?,
            val think: Boolean = false,
            val remind: Boolean = false,
            val mayDefer: Boolean = false,
            val doseNote: Boolean = false,
            val recheck: Boolean = false,
            val topic: Boolean = false,
        ) : Route
        /** "Continue", "next": carry on with the model's answer. */
        data object ModelFollowUp : Route
        /** The model would answer, but it isn't downloaded yet. */
        data object NoModel : Route
    }

    private val doubt = Regex(
        "^(?:(?:please |can you |could you )?(?:double|re)[- ]?check(?: (?:that|it|your answer|the answer|your math|the math))?|" +
            "(?:are )?you (?:sure|certain)(?: about (?:that|it|this))?|is that (?:right|correct|true)|really|" +
            "(?:no,? )?(?:i think )?(?:you'?re|that'?s|you are|that is|that looks|that seems) (?:wrong|incorrect|off|not right)|" +
            "that'?s not right|that (?:can'?t|doesn'?t|does not) (?:be|look|seem) right|check (?:that |it )?again|recheck|try again)[.!?]*$",
        RegexOption.IGNORE_CASE,
    )

    fun route(asked: String, before: Before, now: ZonedDateTime = ZonedDateTime.now(), use24h: Boolean = false): Route {
        // 1. Pasted text goes straight to the model: the words in it aren't a command or a search.
        if (GivenText.isGiven(asked)) {
            GivenText.dictated(asked)?.let { return Route.Run(listOf(it)) }
            return if (before.modelReady) Route.Model(null) else Route.NoModel
        }
        // 2. "Yes" to the model offering a phone action: exactly that, when the quick rules know it.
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
        // 3. Phone commands, whatever else the message says.
        val calls = CommandParser.parseAll(asked)
        calls.singleOrNull()?.takeIf { it.name == "web_search" }?.let { search ->
            val query = search.args["query"] ?: asked
            return Route.Search(query, SearchHints.refersBack(query))
        }
        if (calls.isNotEmpty()) return Route.Run(calls)
        // 4. Sums, conversions, dates and the time elsewhere: on the spot, even mid-chat.
        InstantAnswers.answer(asked, now, use24h)?.let { return Route.Instant(it) }
        // "Are you sure?" after one: the same exact answer, with its working where there is
        // some, not the model second-guessing a sum it can't do.
        if (before.lastInstantAsked != null && doubt.containsMatchIn(asked.trim())) {
            InstantAnswers.recheck(before.lastInstantAsked, now, use24h)?.let { return Route.Instant(it) }
        }
        // The same after one of the model's answers: asked to re-work it, the model does so out
        // loud and in circles, so it's asked to check quietly and say briefly what it finds.
        if (before.lastModelText != null && before.modelReady && doubt.containsMatchIn(asked.trim())) {
            return model(asked, before).copy(recheck = true, presearch = null, think = false, remind = false, mayDefer = false)
        }
        // 5. Where a wrong answer can hurt someone, the model doesn't write it.
        HealthSafety.emergency(asked)?.let { return Route.Safety(it) }
        // 6.
        if (!inModelChat) SmallTalk.reply(asked)?.let { return Route.Chat(it) }
        if (!before.modelReady) return Route.NoModel
        return model(asked, before)
    }

    /** 7. How the model answers [asked]; also for "continue", which goes on with the last answer. */
    fun model(asked: String, before: Before): Route.Model {
        val think = ThinkHints.shouldThink(asked, before.afterCommand)
        val short = GivenText.isShortQuestion(asked)
        return Route.Model(
            // Plainly about now (news, scores, prices, who holds an office): search first rather
            // than let the model guess. Only short questions: for a longer message the model
            // decides, and writes the search words itself.
            // A bare topic ("serverless nostr relay") is searched too: typed like that, it's a
            // search, and the model often doesn't know a niche one.
            presearch = if (short && (SearchHints.isCurrent(asked) || SearchHints.isBareTopic(asked))) SearchHints.queryFor(asked) else null,
            think = think,
            remind = think && ThinkHints.shouldRemind(asked, before.afterCommand),
            mayDefer = short,
            doseNote = HealthSafety.isDoseQuestion(asked),
            topic = SearchHints.isTopic(asked),
        )
    }
}
