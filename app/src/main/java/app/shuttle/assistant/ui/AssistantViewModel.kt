package app.shuttle.assistant.ui

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.text.format.DateFormat
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import app.shuttle.assistant.chats.ChatStore
import app.shuttle.assistant.engine.ActionClaims
import app.shuttle.assistant.engine.HealthSafety
import app.shuttle.assistant.engine.Offers
import app.shuttle.assistant.engine.Replies
import app.shuttle.assistant.engine.CONFIRMED
import app.shuttle.assistant.engine.ChatDigest
import app.shuttle.assistant.engine.CommandParser
import app.shuttle.assistant.engine.FollowUps
import app.shuttle.assistant.engine.GivenText
import app.shuttle.assistant.engine.InstantAnswers
import app.shuttle.assistant.engine.Rambling
import app.shuttle.assistant.engine.Memory
import app.shuttle.assistant.engine.Router
import app.shuttle.assistant.engine.Routines
import app.shuttle.assistant.engine.SearchHints
import app.shuttle.assistant.engine.SearchKinds
import app.shuttle.assistant.engine.SmallTalk
import app.shuttle.assistant.engine.Source
import app.shuttle.assistant.engine.ToolCall
import app.shuttle.assistant.tools.WeatherTool
import app.shuttle.assistant.engine.ToolResult
import app.shuttle.assistant.llm.AnswerService
import app.shuttle.assistant.llm.GranitePrompt
import app.shuttle.assistant.llm.LocalModel
import app.shuttle.assistant.llm.ModelManager
import app.shuttle.assistant.llm.ModelPrompts
import app.shuttle.assistant.search.SearchResult
import app.shuttle.assistant.search.PageText
import app.shuttle.assistant.search.SearchResults
import app.shuttle.assistant.search.WebSearch
import app.shuttle.assistant.tools.Apps
import app.shuttle.assistant.tools.DeviceTools
import app.shuttle.assistant.tools.MemoryStore
import app.shuttle.assistant.tools.QuickTiles
import app.shuttle.assistant.tools.RoutineStore
import java.time.ZonedDateTime
import java.util.concurrent.Executors

/**
 * The conversation in the assistant panel: what the user asked and what came back.
 *
 * Requests go to the rule parser and then to the device tools. Text the parser doesn't
 * recognise gets a short social reply when it's small talk ([SmallTalk]); anything else goes
 * to the on-device model once it's downloaded ([ModelManager], [LocalModel]). The model's
 * reply streams into its card, and any tools it asks for run through the same device tools,
 * so calls and texts still stop at a confirmation card. A web search (asked for outright,
 * requested by the model, for a question plainly about now, or after the model answers "I
 * don't have real-time information": see SearchHints) runs in the background, then the model
 * answers from the results,
 * which are listed as sources under the answer (and can't make it use phone tools); if the search fails, it answers from what it knows
 * and the card says nothing was checked. Without the model, the results are shown. Text given to
 * work on (pasted or shared, see GivenText) is never searched for automatically. Before the model
 * is downloaded, the answer says so and points to Settings.
 * Tools are run with the activity as context so they can open panels and other apps over it.
 *
 * In the launcher's chat, [attach] connects a [ChatStore] and every change is saved straight
 * away (unless saving is turned off in Settings). A chat is only written once it has something
 * in it, and reopened chats come back with every card settled, so nothing old can be sent.
 * The assist panel never attaches a store: its quick commands aren't kept.
 */
class AssistantViewModel : ViewModel() {

    /**
     * One request and its result. [settled] once a confirm card has been answered. [asked] is
     * empty for the second and later results of a multi-part request.
     */
    data class Exchange(
        val id: Int,
        val asked: String,
        val result: ToolResult,
        val settled: Boolean = false,
        /** The model is still writing this reply. */
        val thinking: Boolean = false,
        /** Shown while [thinking] before the first words: "Loading the model…", "Thinking…". */
        val status: String = "",
        /** Written by the model (not a command result or a fixed reply). */
        val fromModel: Boolean = false,
        /**
         * What the model was actually given, when that's more than [asked] shows: shared text
         * or a page ("Summarize: Why the sky is blue" plus the article). Kept for follow-ups in
         * this session, not saved with the chat.
         */
        val fullText: String? = null,
        /** The phone command that gave this result, for follow-ups like "turn it off" (this session only). */
        val call: ToolCall? = null,
        /** How long the model took ("Read 412 tokens in 3.1 s · …"), shown in the debug build only. */
        val timing: String? = null,
    )

    /**
     * Whether the model is writing an answer (in this chat or one the user has left). While it
     * is, a small foreground notification ([AnswerService]) keeps Shuttle running, so the answer
     * finishes and is saved even if the app is closed.
     */
    var thinking: Boolean
        get() = thinkingState
        private set(value) {
            if (value == thinkingState) return
            thinkingState = value
            appContext?.let { if (value) AnswerService.start(it, this) else AnswerService.stop(it, this) }
        }
    private var thinkingState by mutableStateOf(false)

    /** Thinking in the chat on screen (the Stop button); an answer for a chat left behind doesn't count. */
    val thinkingHere: Boolean get() = thinking && parked == null

    /**
     * A chat the user left while its answer was still being written. The answer carries on
     * into it, and it's saved when the answer is done; opening it again shows it as it is.
     */
    private class Parked(val chatId: String?, val created: Long, val list: MutableList<Exchange>)
    private var parked: Parked? by mutableStateOf(null)

    val exchanges = mutableStateListOf<Exchange>()
    private var nextId = 0

    /** Where the earlier chat sent to the model starts (an exchange id); see [conversation]. */
    private var historyFrom = 0

    /** One line for each turn dropped from the model's view of this chat ([ChatDigest]). */
    private val earlier = mutableListOf<String>()

    /**
     * Roughly 3,000 tokens of earlier chat: enough to follow up on a long answer, while leaving
     * room in the 12K context for instructions and the reply.
     */
    private val HISTORY_BUDGET = 12000

    /**
     * True while the user is away in Settings granting a special access, so the assistant
     * panel stays open for them to come back and tap "Try again".
     */
    var awaitingSettings = false

    // --- Saving ----------------------------------------------------------------------------

    private var store: ChatStore? = null
    private var shouldSave: () -> Boolean = { false }
    private var created = 0L

    /** The saved chat this conversation belongs to; null until its first save. */
    var chatId: String? by mutableStateOf(null)
        private set

    private var appContext: Context? = null

    /** The panel keeps only conversations with an answer in them, not quick commands. */
    private var onlyWithAnswers = false

    fun attach(context: Context, store: ChatStore, onlyWithAnswers: Boolean = false, shouldSave: () -> Boolean) {
        appContext = context.applicationContext
        this.onlyWithAnswers = onlyWithAnswers
        this.store = store
        this.shouldSave = shouldSave
    }

    /** Before leaving the chat on screen: if its answer is still coming, keep it going aside. */
    private fun leave() {
        if (thinking && parked == null) {
            ensureChatId()
            parked = Parked(chatId, created, exchanges.toMutableList())
            // Saved now (without the unfinished answer) so it's in the chat list to come back to.
            chatId?.let { save(it, created, exchanges) }
        }
    }

    private var closedMidAnswerAt = 0L

    /** The screen showing this conversation is going away (not just rotating). */
    fun screenClosed() {
        if (thinking) closedMidAnswerAt = System.currentTimeMillis()
    }

    /**
     * Whether a newly opened screen starts a new chat. Not when it was closed mid-answer in the
     * last 15 minutes: then the answer is shown where it was left, finished or still coming.
     */
    fun startFresh(): Boolean {
        val keep = thinking || (closedMidAnswerAt > 0 && System.currentTimeMillis() - closedMidAnswerAt < 15 * 60_000L)
        closedMidAnswerAt = 0
        return !keep
    }

    /** Leaves the current chat (already saved) and starts an empty one. */
    fun newChat() {
        leave()
        exchanges.clear()
        historyFrom = 0
        earlier.clear()
        chatId = null
        awaitingSettings = false
    }

    /** Shows a saved chat; anything said next is added to it. */
    fun open(chat: ChatStore.Chat) {
        // Back to the chat whose answer is still being written: show it as it is now.
        parked?.takeIf { it.chatId != null && it.chatId == chat.id }?.let { p ->
            exchanges.clear()
            exchanges.addAll(p.list)
            historyFrom = 0
            earlier.clear()
            chatId = p.chatId
            created = p.created
            parked = null
            return
        }
        leave()
        exchanges.clear()
        historyFrom = 0
        earlier.clear()
        chat.lines.forEach {
            exchanges += Exchange(nextId++, it.asked, resultOf(it), settled = true, fromModel = it.kind == ChatStore.Kind.MODEL, timing = it.timing)
        }
        chatId = chat.id
        created = chat.created
        awaitingSettings = false
    }

    /** After [id] was deleted: if it's the one on screen, start fresh. */
    fun forget(id: String) {
        if (chatId == id) newChat()
    }

    private fun persist() {
        // A chat left mid-answer is saved once its answer is done.
        parked?.let { p ->
            if (!thinking && p.list.none { it.thinking }) {
                parked = null
                if (p.chatId != null) save(p.chatId, p.created, p.list)
            }
        }
        if (exchanges.isEmpty()) return
        val now = System.currentTimeMillis()
        if (store == null || !shouldSave()) return
        val id = chatId ?: "chat-$now".also { chatId = it; created = now }
        save(id, created, exchanges)
    }

    private fun save(id: String, created: Long, list: List<Exchange>) {
        val s = store ?: return
        if (!shouldSave() || list.isEmpty()) return
        if (onlyWithAnswers && list.none { it.fromModel || it.thinking }) return
        // Only the test build shows timings, so only it keeps them.
        val timings = appContext?.packageName?.endsWith(".debug") == true
        val lines = list.filter { !it.thinking }.map {
            ChatStore.Line(it.asked, if (it.fromModel) ChatStore.Kind.MODEL else kindOf(it.result), it.result.text, it.timing.takeIf { timings })
        }
        if (lines.isEmpty()) return
        runCatching { s.save(ChatStore.Chat(id, ChatStore.titleFor(lines), created, System.currentTimeMillis(), lines)) }
    }

    /** Gives the chat on screen its id now, so an answer that finishes after it's left still knows where it goes. */
    private fun ensureChatId() {
        if (chatId == null && store != null && shouldSave()) {
            val now = System.currentTimeMillis()
            chatId = "chat-$now"
            created = now
        }
    }

    private fun kindOf(result: ToolResult) = when (result) {
        is ToolResult.Done -> ChatStore.Kind.DONE
        is ToolResult.Failed -> ChatStore.Kind.FAILED
        is ToolResult.Confirm -> ChatStore.Kind.CONFIRM
        is ToolResult.NeedsAccess -> ChatStore.Kind.ACCESS
    }

    /** Saved cards come back as plain text; only failures keep their error colour. */
    private fun resultOf(line: ChatStore.Line): ToolResult =
        if (line.kind == ChatStore.Kind.FAILED) ToolResult.Failed(line.text) else ToolResult.Done(line.text)

    /**
     * Runs [text], then calls [after] with whether a result wants the panel closed. Rules,
     * small talk and the "no model yet" answer finish straight away; a model reply calls
     * [after] when it's done writing. "Turn off wifi and bluetooth" runs both, one card each;
     * the first card carries what was asked.
     */
    fun submit(context: Context, text: String, after: (Boolean) -> Unit = {}) {
        val asked = text.trim()
        // Still answering in this chat: wait. (An answer for a chat left behind doesn't block
        // commands here; a question for the model waits for it, below.)
        if (asked.isEmpty() || thinkingHere) return after(false)
        // Something shared into Shuttle is waiting: this is the question about it.
        if (shared != null) return askShared(context, asked, after)
        // A routine's phrase runs its commands.
        Routines.match(asked, RoutineStore.all(context))?.let { routine ->
            val (calls, unknown) = Routines.calls(routine)
            if (calls.isEmpty()) {
                exchanges += Exchange(nextId++, asked, ToolResult.Failed("The routine \"${routine.phrase}\" has no steps I understand. Edit it in Settings › Routines."))
                persist()
                return after(false)
            }
            return runCalls(context, calls, asked) { close ->
                if (unknown.isNotEmpty()) {
                    exchanges += Exchange(nextId++, "", ToolResult.Failed("Skipped steps I didn't understand: ${unknown.joinToString("; ")}."))
                    persist()
                }
                after(close)
            }
        }
        val model = ModelManager.ready
        val recent = exchanges.takeLast(4)
        val last = exchanges.lastOrNull()
        val before = Router.Before(
            lastCall = recent.lastOrNull { it.call != null }?.call,
            lastIsCommand = last?.call != null,
            lastModelText = last?.takeIf { it.fromModel }?.result?.text,
            modelReady = model != null,
            // An instant answer is a fixed reply to its question; working it out again is cheap.
            lastInstantAsked = last?.takeIf { !it.fromModel && it.call == null && it.result is ToolResult.Done }?.asked
                ?.takeIf { InstantAnswers.answer(it, ZonedDateTime.now()) != null },
        )
        // Who handles it is decided in Router, the same way the model test scores it.
        val routed = Router.route(asked, before, ZonedDateTime.now(), DateFormat.is24HourFormat(context))
        // "Run my home server" read as an app no one has: a question for the model instead of
        // "I couldn't find an app called…". A single word ("open spotify") still says so.
        val opensNothing = routed is Router.Route.Run && model != null && routed.calls.singleOrNull()?.takeIf { it.name == "open_app" }
            ?.args?.get("name")?.let { name -> name.trim().contains(' ') && Apps.find(context, name) == null } == true
        when (val route = if (opensNothing) Router.model(asked, before) else routed) {
            is Router.Route.Run -> runCalls(context, route.calls, asked, after = after)
            is Router.Route.Search -> {
                var query = route.query
                // "search it": the question asked before this one.
                if (route.refersBack) {
                    // Not when that was a pasted or shared text: it isn't a search.
                    val previous = exchanges.lastOrNull { it.asked.isNotBlank() }?.takeUnless { isGiven(it) }?.asked
                    if (previous == null) {
                        exchanges += Exchange(nextId++, asked, ToolResult.Failed("Search for what? Say it in a few words and I'll look it up."))
                        persist()
                        return after(false)
                    }
                    query = SearchHints.queryFor(previous)
                }
                if (model != null) askModel(context, asked, model, after, search = query) else searchOnly(asked, query, after)
            }
            is Router.Route.Instant -> {
                exchanges += Exchange(nextId++, asked, ToolResult.Done(route.text))
                persist()
                after(false)
            }
            is Router.Route.Safety -> {
                exchanges += Exchange(nextId++, asked, ToolResult.Done(route.text))
                persist()
                after(false)
            }
            is Router.Route.Chat -> {
                exchanges += Exchange(nextId++, asked, ToolResult.Done(route.reply.text, closePanel = route.reply.close))
                persist()
                after(route.reply.close)
            }
            Router.Route.ModelFollowUp -> askModel(context, asked, model!!, after, decision = Router.model(asked, before))
            Router.Route.NoModel -> {
                exchanges += Exchange(nextId++, asked, ToolResult.Failed(noModelYet()))
                persist()
                after(false)
            }
            is Router.Route.Model -> askModel(context, asked, model!!, after, search = route.presearch, decision = route)
        }
    }

    private var stopped = false
    private val STOPPED = "Stopped."

    /** How the note under an answer starts when its search failed; left out of what the model reads back. */
    private val UNCHECKED = "I couldn't check this online"

    /** Stops the model mid-reply, even while it's still reading; what it wrote so far stays. */
    fun stopThinking() {
        if (thinking) {
            stopped = true
            LocalModel.cancel()
        }
    }

    private fun noModelYet(): String {
        val examples = "Phone commands like \"flashlight on\" or \"timer 5 minutes\" work now; ask \"what can you do?\" for more."
        return when (val s = ModelManager.state) {
            is ModelManager.State.Downloading -> "The model is still downloading (${s.percent}%). Until it's ready I can't chat or answer questions. $examples"
            is ModelManager.State.WaitingForWifi -> "The model download is waiting for Wi-Fi. Until it's ready I can't chat or answer questions. $examples"
            is ModelManager.State.WaitingForNetwork -> "The model download is waiting for a connection. Until it's ready I can't chat or answer questions. $examples"
            ModelManager.State.Checking -> "The model has downloaded and is being checked. Try again in a moment."
            is ModelManager.State.Failed ->
                if (s.networkBlocked) "The model can't download because Shuttle isn't allowed to use the network. Turn on its Network permission in App info, then try again in Settings › Model. $examples"
                else "The model download didn't finish. Try again in Settings › Model. $examples"
            else -> "I need the model for that. Download it in Settings › Model (${ModelManager.current.sizeLabel}, once) so I can chat and answer questions. $examples"
        }
    }

    // --- Shared text ---------------------------------------------------------------------------

    /** Text or a link shared into Shuttle from another app, waiting for "summarize" or a question. */
    data class Shared(val text: String, val subject: String?)

    var shared by mutableStateOf<Shared?>(null)
        private set

    fun share(text: String, subject: String?) {
        if (text.isNotBlank()) shared = Shared(text.trim(), subject?.trim()?.takeIf { it.isNotEmpty() })
    }

    fun dropShared() {
        shared = null
    }

    /**
     * Asks the model about what was shared: [instruction] is a button's ("Summarize") or the
     * user's own question. A shared link is fetched and read first ([WebSearch.page]); text
     * goes as it is, cut to about 8,000 characters to leave room in the model's context.
     */
    fun askShared(context: Context, instruction: String, after: (Boolean) -> Unit = {}, label: String = instruction) {
        val item = shared ?: return after(false)
        shared = null
        val model = ModelManager.ready
        val title = item.subject ?: item.text.lineSequence().first().take(60).let { if (it.length < item.text.length) "$it…" else it }
        val shown = "$label: $title"
        if (model == null) {
            exchanges += Exchange(nextId++, shown, ToolResult.Failed("Download the model in Settings › Model to work with shared text."))
            persist()
            return after(false)
        }
        // Still writing an answer for a chat the user left: one answer at a time.
        if (thinking) {
            shared = item
            exchanges += Exchange(nextId++, shown, ToolResult.Failed("I'm still finishing an answer in another chat. Ask again in a moment."))
            persist()
            return after(false)
        }
        ensureChatId()
        fun ask(body: String, name: String?) {
            val full = "$instruction\n\n---\n" + (name?.let { "$it\n\n" } ?: "") + body.take(8000) + "\n---"
            askModel(context, shown, model, after, fullText = full)
        }
        val link = if (PageText.isLink(item.text)) item.text else null
        if (link == null) return ask(item.text, item.subject)
        val reading = Exchange(nextId++, shown, ToolResult.Done(""), thinking = true, status = "Reading the page…")
        exchanges += reading
        thinking = true
        background.execute {
            val page = runCatching { WebSearch.page(link) }
            mainThread.post {
                thinking = false
                // Left the chat while the page was being read: the request goes with it.
                if (exchanges.none { it.id == reading.id }) {
                    parked?.list?.removeAll { it.id == reading.id }
                    persist()
                    return@post after(false)
                }
                exchanges.removeAll { it.id == reading.id }
                page.fold(
                    onSuccess = { p ->
                        if (p.text.isBlank()) {
                            exchanges += Exchange(nextId++, shown, ToolResult.Failed("I couldn't find readable text on that page. Try sharing the text itself."))
                            persist()
                            after(false)
                        } else {
                            ask(p.text, p.title.ifBlank { null })
                        }
                    },
                    onFailure = { e ->
                        val why = if (e is WebSearch.Blocked) "Shuttle isn't allowed to use the network. Turn on its Network permission in App info."
                        else "I couldn't open that page (${e.message ?: "no connection"})."
                        exchanges += Exchange(nextId++, shown, ToolResult.Failed(why))
                        persist()
                        after(false)
                    },
                )
            }
        }
    }

    // --- The model -------------------------------------------------------------------------

    /**
     * Answers with the model. With [search], the web is searched first and the model answers
     * from the results; otherwise the model may ask for a search itself (once per question).
     */
    private fun askModel(
        context: Context,
        asked: String,
        model: ModelManager.State.Ready,
        after: (Boolean) -> Unit,
        search: String? = null,
        fullText: String? = null,
        /** How to answer, from [Router]; a shared text is answered plainly. */
        decision: Router.Route.Model = Router.Route.Model(null),
    ) {
        // Still writing an answer for a chat the user left: one answer at a time.
        if (thinking) {
            exchanges += Exchange(nextId++, asked, ToolResult.Failed("I'm still finishing an answer in another chat. Ask again in a moment."))
            persist()
            return after(false)
        }
        ensureChatId()
        val messages = conversation() + GranitePrompt.Message(GranitePrompt.Role.USER, fullText ?: asked)
        val placeholder = Exchange(nextId++, asked, ToolResult.Done(""), thinking = true, fullText = fullText)
        exchanges += placeholder
        thinking = true
        stopped = false
        if (search != null) {
            // Asked to search outright: do it, then let the model read the results as if it
            // had asked for them itself.
            searchThenAnswer(context, model, messages, placeholder.id, search, searchCall(search), decision, after)
        } else {
            generateStep(context, asked, model, messages, placeholder.id, round = 0, sources = emptyList(), decision = decision, after = after)
        }
    }

    /** Whether [e] gave the model a text to work on: shared, or pasted into the message. */
    private fun isGiven(e: Exchange) = e.fullText != null || GivenText.isGiven(e.asked)

    private fun searchCall(query: String) =
        "<tool_call>\n<function=web_search>\n<parameter=query>\n$query\n</parameter>\n</function>\n</tool_call>"

    private fun generateStep(
        context: Context,
        asked: String,
        model: ModelManager.State.Ready,
        messages: List<GranitePrompt.Message>,
        placeholderId: Int,
        round: Int,
        sources: List<Source>,
        decision: Router.Route.Model,
        after: (Boolean) -> Unit,
        /** Why nothing could be checked online, when a search failed; shown under the answer. */
        unchecked: String? = null,
    ) {
        // Working on a given text, the answer is about that text: its words don't make it a
        // command, a claim of having done something, or a reason to search.
        val given = listOf(placeholderId).firstOrNull { it.id == placeholderId }?.let(::isGiven) ?: GivenText.isGiven(asked)
        // How to answer was decided in Router. Thinking and the reminder to act are for the
        // request itself: answers to search results don't need them.
        val think = round == 0 && !given && decision.think
        val remind = think && decision.remind
        // Only in this prompt: the search step and later turns use the request as it was written.
        val sent = messages.dropLast(1) + messages.last().let { it.copy(content = ModelPrompts.asked(it.content, remind, recheck = round == 0 && decision.recheck)) }
        val mode = if (think) ModelPrompts.COMMAND_THINKING else GranitePrompt.Think.OFF
        val prompt = GranitePrompt.build(
            ModelPrompts.system(), ModelPrompts.tools, sent,
            note = ModelPrompts.note(memory = Memory.forModel(MemoryStore.facts(context))), think = mode,
        )
        // Before searching, an answer stays hidden until its first sentence is written: one that
        // turns out to be "I don't have real-time information…" is stopped there and replaced by
        // a search, without ever showing.
        // Only for a short question, which can be searched as it stands.
        val mayDefer = round == 0 && !given && decision.mayDefer
        var showing = !mayDefer
        val stopForSearch = { raw: String -> mayDefer && !showing && SearchHints.isDeferralStart(GranitePrompt.visibleText(raw), decision.topic) }
        // Going round in circles ("Wait—", "No, actually…", the same sentence again): stopped
        // at once, and a short note shown instead of the muddle.
        val stopHere = { raw: String -> stopForSearch(raw) || Rambling.circling(GranitePrompt.visibleText(raw)) }
        val thinks = mode != GranitePrompt.Think.OFF
        LocalModel.generate(
            model.file, prompt,
            maxTokens = if (thinks) 1024 + ModelPrompts.THINKING_BUDGET else 1024,
            shouldStop = stopHere, thinking = thinks,
        ) { event ->
            when (event) {
                is LocalModel.Event.Status -> replace(placeholderId) { it.copy(status = if (round > 0 && unchecked == null) "Reading the results…" else event.text) }
                is LocalModel.Event.Text -> {
                    val visible = GranitePrompt.visibleText(event.raw)
                    if (!showing && SearchHints.showable(visible) && !SearchHints.isDeferralStart(visible, decision.topic)) showing = true
                    if (showing) replace(placeholderId) {
                        it.copy(result = ToolResult.Done(HealthSafety.fixNumbers(if (decision.doseNote && !given) HealthSafety.withoutDoses(visible) else visible), sources = sources))
                    }
                }
                is LocalModel.Event.Failed -> {
                    replace(placeholderId) { it.copy(result = ToolResult.Failed(event.message), thinking = false) }
                    thinking = false
                    persist()
                    after(false)
                }
                is LocalModel.Event.Finished -> {
                    val text = GranitePrompt.visibleText(event.raw)
                    val calls = GranitePrompt.toolCalls(event.raw).mapNotNull(ModelPrompts::sanitize)
                    val search = calls.firstOrNull { it.name == "web_search" }
                    // The model's own search words; a given text is never used in their place.
                    val query = search?.args?.get("query")?.takeIf { it.isNotBlank() } ?: if (given) null else SearchHints.queryFor(asked)
                    if (search != null && query != null && round == 0 && !stopped) {
                        return@generate searchThenAnswer(context, model, messages, placeholderId, query, event.raw.trim(), decision, after)
                    }
                    // "I don't have real-time information" or "want me to search?": search now and
                    // answer again, instead of making the user ask twice.
                    if (mayDefer && !stopped && calls.isEmpty() && (SearchHints.isDeferral(text) || (!showing && SearchHints.isDeferralStart(text, decision.topic)) || (decision.topic && SearchHints.isDeferralStart(text, true)))) {
                        val words = SearchHints.queryFor(asked)
                        return@generate searchThenAnswer(context, model, messages, placeholderId, words, searchCall(words), decision, after)
                    }
                    // Nothing on the phone is changed by an answer written from search results:
                    // a web page could contain words meant to make the model do something.
                    val actions = if (round > 0) emptyList() else calls.filter { it.name != "web_search" }
                    // It said it would do it, but called nothing: once more, and this time it has to.
                    if (think && actions.isEmpty() && !stopped && ActionClaims.shouldRetry(asked, text)) {
                        return@generate actOnClaim(context, asked, model, GranitePrompt.thenCall(prompt, event.raw), placeholderId, event.timing, after)
                    }
                    thinking = false
                    if (actions.isEmpty() && !stopped && Rambling.circling(text)) {
                        replace(placeholderId) { it.copy(result = ToolResult.Done(Rambling.NOTE), thinking = false, fromModel = false, timing = event.timing) }
                        persist()
                        return@generate after(false)
                    }
                    if (actions.isEmpty()) {
                        // It sounded like a phone command, nothing was called, yet the reply says
                        // it was done (or is being done), and it wasn't a request to try again
                        // for: don't show that as if it happened.
                        if (think && !stopped && ActionClaims.misleading(text)) {
                            replace(placeholderId) { it.copy(result = ToolResult.Failed(ActionClaims.INSTEAD), thinking = false, timing = event.timing) }
                            persist()
                            return@generate after(false)
                        }
                        // A dose question: no dose numbers from the model, whatever it wrote.
                        val doseless = if (decision.doseNote && !given) HealthSafety.withoutDoses(text) else text
                        val note = unchecked?.takeIf { !stopped }?.let { "\n\n*$it*" }.orEmpty() +
                            (if (decision.doseNote && !given && text.isNotBlank() && !stopped && doseless == text) "\n\n${HealthSafety.DOSE_NOTE}" else "")
                        replace(placeholderId) {
                            it.copy(
                                result = ToolResult.Done(HealthSafety.fixNumbers(doseless.ifBlank { if (stopped) STOPPED else "I don't have an answer for that." }) + note, sources = sources),
                                thinking = false,
                                fromModel = text.isNotBlank(),
                                timing = event.timing,
                            )
                        }
                        persist()
                        return@generate after(false)
                    }
                    // The model asked for phone tools: run them like any other request (calls and
                    // texts still stop at a confirmation card). Only the tools' own results are
                    // shown: the model's words ("Dark mode is now off") were written before
                    // anything ran, and could say the opposite of what happened.
                    runInstead(context, actions, asked, placeholderId, after)
                }
            }
        }
    }

    /** Runs the model's phone tools, their results taking the place of its unfinished reply. */
    private fun runInstead(context: Context, actions: List<ToolCall>, asked: String, placeholderId: Int, after: (Boolean) -> Unit) {
        val target = listOf(placeholderId)
        val i = target.indexOfFirst { it.id == placeholderId }
        if (i >= 0) target.removeAt(i)
        runCalls(context, actions, asked, target, after)
    }

    /**
     * The second try after a reply that only claimed to act ([ActionClaims.shouldRetry]): the
     * model carries on from its own words ([prompt]) and can write nothing but a tool call.
     * Calls and texts still stop at their confirmation card. If it still gives no usable call,
     * the card says plainly that nothing was done.
     */
    private fun actOnClaim(
        context: Context,
        asked: String,
        model: ModelManager.State.Ready,
        prompt: String,
        placeholderId: Int,
        timing: String?,
        after: (Boolean) -> Unit,
    ) {
        // Its words go away at once: they said something was done that wasn't.
        replace(placeholderId) { it.copy(result = ToolResult.Done(""), status = "Thinking…") }
        LocalModel.generate(model.file, prompt, maxTokens = 256, mustCall = ModelPrompts.actionGrammar) { event ->
            val raw = when (event) {
                is LocalModel.Event.Status -> return@generate replace(placeholderId) { it.copy(status = event.text) }
                is LocalModel.Event.Text -> return@generate
                is LocalModel.Event.Failed -> ""
                is LocalModel.Event.Finished -> event.raw
            }
            thinking = false
            val actions = if (stopped) emptyList() else GranitePrompt.toolCalls(raw).mapNotNull(ModelPrompts::sanitize)
            if (actions.isNotEmpty()) return@generate runInstead(context, actions, asked, placeholderId, after)
            val result = if (stopped) ToolResult.Done(STOPPED) else ToolResult.Failed(ActionClaims.INSTEAD)
            replace(placeholderId) { it.copy(result = result, thinking = false, timing = timing) }
            persist()
            after(false)
        }
    }

    /**
     * Searches, then has the model answer from the results (shown as sources under it). When
     * the search fails the model still answers, from what it knows, with the reason noted.
     */
    private fun searchThenAnswer(
        context: Context,
        model: ModelManager.State.Ready,
        messages: List<GranitePrompt.Message>,
        placeholderId: Int,
        query: String,
        call: String,
        decision: Router.Route.Model,
        after: (Boolean) -> Unit,
    ) {
        val asked = exchanges.firstOrNull { it.id == placeholderId }?.asked ?: query
        replace(placeholderId) { it.copy(result = ToolResult.Done(""), status = "Searching the web…") }
        searchWeb(query, readPages = true, onFound = { replace(placeholderId) { it.copy(status = "Reading the top results…") } }) { results, error ->
            if (stopped) {
                replace(placeholderId) { it.copy(result = ToolResult.Done(STOPPED), thinking = false) }
                thinking = false
                persist()
                return@searchWeb after(false)
            }
            val found = results.orEmpty()
            val next = messages +
                GranitePrompt.Message(GranitePrompt.Role.ASSISTANT, call) +
                GranitePrompt.Message(GranitePrompt.Role.TOOL, if (error != null) SearchResults.FAILED else SearchResults.forModel(query, found))
            generateStep(context, asked, model, next, placeholderId, round = 1, sources = found.map { Source(it.title, it.url) }, decision = decision, after = after, unchecked = error)
        }
    }

    /** Before the model is downloaded, a search shows the results themselves. */
    private fun searchOnly(asked: String, query: String, after: (Boolean) -> Unit) {
        // Still writing an answer for a chat the user left: one answer at a time.
        if (thinking) {
            exchanges += Exchange(nextId++, asked, ToolResult.Failed("I'm still finishing an answer in another chat. Ask again in a moment."))
            persist()
            return after(false)
        }
        ensureChatId()
        val placeholder = Exchange(nextId++, asked, ToolResult.Done(""), thinking = true, status = "Searching the web…")
        exchanges += placeholder
        thinking = true
        stopped = false
        searchWeb(query) { results, error ->
            thinking = false
            val result = when {
                stopped -> ToolResult.Done(STOPPED)
                error != null -> ToolResult.Failed(error)
                results.isNullOrEmpty() -> ToolResult.Failed("I couldn't find anything for \"$query\".")
                else -> {
                    val top = results.take(5)
                    ToolResult.Done(
                        "Here's what I found for \"$query\":\n\n" + top.mapIndexed { i, r -> "${i + 1}. ${r.title}: ${r.snippet.take(220)}" }.joinToString("\n\n"),
                        sources = top.map { Source(it.title, it.url) },
                    )
                }
            }
            replace(placeholder.id) { it.copy(result = result, thinking = false) }
            persist()
            after(false)
        }
    }

    private val background = Executors.newSingleThreadExecutor { r -> Thread(r, "shuttle-search") }
    private val mainThread = Handler(Looper.getMainLooper())

    /**
     * Runs [WebSearch] off the main thread; [done] gets results or a message for the user. With
     * [readPages], the top results are also opened and read, after [onFound].
     */
    private fun searchWeb(query: String, readPages: Boolean = false, onFound: () -> Unit = {}, done: (List<SearchResult>?, String?) -> Unit) {
        background.execute {
            val (results, error) = try {
                // Place questions ("is the library open") search near the phone, if it may know where it is.
                val near = if (SearchKinds.kind(query) == SearchKinds.Kind.PLACE) appContext?.let { WeatherTool.approximateLocation(it) } else null
                val found = WebSearch.search(query, near)
                val read = if (readPages && found.isNotEmpty() && !stopped) {
                    mainThread.post(onFound)
                    // Unreadable pages only mean a shorter answer, never a failed search.
                    runCatching { WebSearch.readTop(query, found) }.getOrDefault(found)
                } else {
                    found
                }
                read to null
            } catch (_: WebSearch.Blocked) {
                null to "$UNCHECKED: Shuttle isn't allowed to use the network. Turn on its Network permission in App info."
            } catch (e: Exception) {
                null to "$UNCHECKED: the search didn't work (${e.message ?: "no connection"})."
            }
            mainThread.post { done(results, error) }
        }
    }

    /** The recent conversation as model messages, newest last, within a size budget. */
    private fun conversation(): List<GranitePrompt.Message> {
        // Only real answers are context. Shuttle's own notes (errors, "Stopped.", "the model
        // isn't downloaded") would just be copied into the next reply.
        fun answerOf(e: Exchange) = if (e.result is ToolResult.Failed || e.thinking || e.result.text == STOPPED) "" else e.result.text.substringBefore("\n\n*$UNCHECKED").trim()
        fun cost(e: Exchange) = (e.fullText ?: e.asked).length + answerOf(e).length
        // The window of earlier chat starts at [historyFrom] and only ever moves forward, in
        // big steps: when it outgrows the budget, the oldest turns are dropped until it's down
        // to half. Dropping one turn per question instead would change the start of the
        // prompt every time, and the model would have to re-read the whole chat each time.
        var window = exchanges.filter { it.id >= historyFrom }
        if (window.sumOf(::cost) > HISTORY_BUDGET) {
            var total = window.sumOf(::cost)
            var drop = 0
            while (drop < window.size - 1 && total > HISTORY_BUDGET / 2) total -= cost(window[drop++])
            // What's dropped leaves a line each in the chat's record, so it isn't forgotten.
            earlier += ChatDigest.lines(window.take(drop).map { ChatDigest.Turn(it.fullText ?: it.asked, answerOf(it)) })
            window = window.drop(drop)
            historyFrom = window.first().id
        }
        val messages = ArrayList<GranitePrompt.Message>()
        for (e in window) {
            if (e.asked.isNotBlank()) messages += GranitePrompt.Message(GranitePrompt.Role.USER, e.fullText ?: e.asked)
            val answer = answerOf(e)
            if (answer.isEmpty()) continue
            val prev = messages.lastOrNull()
            // Several results for one request read as one answer.
            if (prev?.role == GranitePrompt.Role.ASSISTANT) {
                messages[messages.size - 1] = prev.copy(content = prev.content + "\n" + answer)
            } else {
                messages += GranitePrompt.Message(GranitePrompt.Role.ASSISTANT, answer)
            }
        }
        // The prompt must start with the user.
        while (messages.firstOrNull()?.role == GranitePrompt.Role.ASSISTANT) messages.removeAt(0)
        // The record of what was dropped leads the window. It only changes when more is
        // dropped, so the start of the prompt (which the model keeps between questions) stays put.
        val digest = ChatDigest.text(earlier)
        if (digest.isNotEmpty() && messages.isNotEmpty()) {
            messages[0] = messages[0].copy(content = digest + "\n\n" + messages[0].content)
        }
        return messages
    }

    /**
     * Runs [calls] one after another, the first card showing [firstAsked]. Quick Settings
     * taps ([QuickTiles]) take a moment, so each shows a card that fills in when it's done,
     * and the next call waits for it; [after] runs once all are finished.
     */
    private fun runCalls(
        context: Context,
        calls: List<ToolCall>,
        firstAsked: String,
        into: MutableList<Exchange> = exchanges,
        after: (Boolean) -> Unit,
    ) {
        var close = false
        fun step(i: Int) {
            if (i == calls.size) {
                persist()
                return after(close)
            }
            // "My wife" → the name a remembered fact gives ("My wife's name is Sam").
            val call = calls[i].let { c ->
                c.args["contact"]?.let { who -> c.with("contact", Memory.resolve(who, MemoryStore.facts(context))) } ?: c
            }
            val askedHere = if (i == 0) firstAsked else ""
            if (QuickTiles.handles(call)) {
                val placeholder = Exchange(nextId++, askedHere, ToolResult.Done(""), thinking = true, status = "Tapping Quick Settings…", call = call)
                into += placeholder
                QuickTiles.run(context, call) { result ->
                    replace(placeholder.id) { it.copy(result = result, thinking = false) }
                    step(i + 1)
                }
            } else if (call.name in DeviceTools.async) {
                // Tools that wait on the network (the weather): same card-then-fill.
                val placeholder = Exchange(nextId++, askedHere, ToolResult.Done(""), thinking = true, status = DeviceTools.asyncStatus(call), call = call)
                into += placeholder
                DeviceTools.async.getValue(call.name)(context, call) { result ->
                    replace(placeholder.id) { it.copy(result = result, thinking = false) }
                    if ((result as? ToolResult.Done)?.closePanel == true) close = true
                    step(i + 1)
                }
            } else {
                val result = DeviceTools.run(context, call)
                into += Exchange(nextId++, askedHere, result, call = call)
                if ((result as? ToolResult.Done)?.closePanel == true) close = true
                step(i + 1)
            }
        }
        step(0)
    }

    private fun replace(id: Int, change: (Exchange) -> Exchange) {
        val i = exchanges.indexOfFirst { it.id == id }
        if (i >= 0) {
            exchanges[i] = change(exchanges[i])
            return
        }
        parked?.list?.let { l ->
            val j = l.indexOfFirst { it.id == id }
            if (j >= 0) l[j] = change(l[j])
        }
    }

    /** The list an exchange is in: the chat on screen, or the one left while it was answering. */
    private fun listOf(id: Int): MutableList<Exchange> =
        if (exchanges.any { it.id == id }) exchanges else parked?.list?.takeIf { l -> l.any { it.id == id } } ?: exchanges

    /** The user tapped Call/Send on a confirm card. */
    fun confirm(context: Context, exchange: Exchange): Boolean {
        val pending = exchange.result as? ToolResult.Confirm ?: return false
        settle(exchange)
        return rerun(context, pending.call.with(CONFIRMED, "true"))
    }

    fun cancel(exchange: Exchange) {
        settle(exchange)
        exchanges += Exchange(nextId++, "", ToolResult.Done("Cancelled."), settled = true)
        persist()
    }

    /** After the user granted an access, run the blocked call again. */
    fun retry(context: Context, exchange: Exchange): Boolean {
        val blocked = exchange.result as? ToolResult.NeedsAccess ?: return false
        awaitingSettings = false
        settle(exchange)
        return rerun(context, blocked.retry)
    }

    /** A follow-up result for the same request, so no new "asked" bubble. */
    private fun rerun(context: Context, call: ToolCall): Boolean {
        if (QuickTiles.handles(call) || call.name in DeviceTools.async) {
            runCalls(context, listOf(call), "") {}
            return false
        }
        val result = DeviceTools.run(context, call)
        exchanges += Exchange(nextId++, "", result)
        persist()
        return (result as? ToolResult.Done)?.closePanel == true
    }

    private fun settle(exchange: Exchange) {
        val i = exchanges.indexOfFirst { it.id == exchange.id }
        if (i >= 0) exchanges[i] = exchanges[i].copy(settled = true)
    }
}
