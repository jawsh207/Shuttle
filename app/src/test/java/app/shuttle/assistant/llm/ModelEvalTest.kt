package app.shuttle.assistant.llm

import app.shuttle.assistant.search.SearchResults
import app.shuttle.assistant.search.WebSearch
import app.shuttle.assistant.engine.HealthSafety
import app.shuttle.assistant.engine.ActionClaims
import app.shuttle.assistant.engine.CommandParser
import app.shuttle.assistant.engine.Json
import app.shuttle.assistant.engine.Offers
import app.shuttle.assistant.engine.Router
import app.shuttle.assistant.engine.SearchHints
import app.shuttle.assistant.engine.ThinkHints
import app.shuttle.assistant.engine.ToolCall
import app.shuttle.assistant.engine.field
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Scores the real model on `eval/cases.tsv`: each request is sent with exactly the prompt,
 * tool list and grammar the app uses, and the tool calls it writes are compared with the
 * expected ones. It also scores the whole assistant: each request goes through [Router] as
 * in the app (quick rules, follow-ups, offers, searches), and only what Router sends to the
 * model is scored by the model's answer.
 *
 * Runs only where a llama.cpp server with the model is reachable (`SHUTTLE_EVAL_URL`), which
 * is the "Model test" workflow; everywhere else it's skipped. It writes a Markdown report to
 * `SHUTTLE_EVAL_REPORT` (default `build/model-eval.md`) and fails when the share of passing
 * cases is under `SHUTTLE_EVAL_MIN` (0 to 1; default 0, report only).
 *
 * The sampling matches the phone's (temperature 0.3, top-p 0.95, min-p 0.05, a light repeat
 * penalty) with fixed seeds. Replies that only claim to act get the app's second try, and the
 * report scores the same replies without and with it, over `SHUTTLE_EVAL_RUNS` runs.
 *
 * `SHUTTLE_EVAL_VARIANT` tries another way of instructing the model ([ModelVariant]) instead of
 * the app's, on these cases plus `eval/talk-or-act.tsv`, and adds a section on how often it
 * acted when it should and when it shouldn't. With `SHUTTLE_EVAL_ONLY` set to `health` it only asks
 * the questions in `eval/health.txt`, several times each, and writes out the answers.
 */
class ModelEvalTest {

    /** [expected]: the acceptable answers (each a list of calls), or null for a plain answer. */
    private data class Case(val section: String, val request: String, val expected: List<List<ToolCall>>?, val earlier: List<String>, val fresh: Boolean = false)
    private data class Outcome(
        val case: Case, val ok: Boolean, val got: List<ToolCall>, val raw: String, val tokens: Int, val ms: Double, val thought: Boolean,
        /** The whole assistant: who handled it ([Router]) and what it did. */
        val route: String, val appGot: List<ToolCall>, val appOk: Boolean,
        /** The calls from the second try, when the reply only claimed to act; null when there was none. */
        val retry: List<ToolCall>?,
        /** Whether the app would have been right without second tries. */
        val appOkBefore: Boolean,
        val retryOk: Boolean,
        /** It was first asked with the variant's chat instructions, and whether those passed it on. */
        val chatFirst: Boolean, val handedOver: Boolean,
    )
    /** A finished reply and the prompt it came from, after any hand-over between sets. */
    private class Asked(val reply: Reply, val prompt: String, val think: GranitePrompt.Think, val chatFirst: Boolean, val handedOver: Boolean)
    private data class Reply(val text: String, val tokens: Int, val ms: Double)

    @Test
    fun model() {
        val url = System.getenv("SHUTTLE_EVAL_URL")
        assumeTrue("SHUTTLE_EVAL_URL not set", !url.isNullOrBlank())
        val limit = System.getenv("SHUTTLE_EVAL_LIMIT")?.toIntOrNull() ?: 0
        val only = System.getenv("SHUTTLE_EVAL_ONLY")
        if (only == "health") return health(url!!)
        // cases.tsv, then fresh.tsv: wordings no quick rule was written from.
        val cases = (load(File(root(), "eval/cases.tsv")) + load(File(root(), "eval/fresh.tsv"), fresh = true) +
            if (comparing) load(File(root(), "eval/talk-or-act.tsv")) else emptyList())
            .let { if (limit > 0) it.take(limit) else it }
        val report = System.getenv("SHUTTLE_EVAL_REPORT")?.let(::File) ?: File("build/model-eval.md")
        report.parentFile?.mkdirs()
        fun routeOf(c: Case) = Router.route(c.request, beforeFor(c), ZonedDateTime.of(2026, 6, 15, 12, 30, 0, 0, ZoneId.of("America/New_York")))
        fun score(c: Case, seed: Int): Outcome {
            val before = beforeFor(c)
            val route = routeOf(c)
            val asked = try {
                ask(url!!, c, before, seed)
            } catch (e: Exception) {
                // The server refused the request: say why on the run's page, not just here.
                report.writeText("# Model test\n\nThe model server refused a request:\n\n```\n${e.message}\n```\n")
                throw e
            }
            val reply = asked.reply
            val prompt = asked.prompt
            val think = asked.think
            val raw = reply.text
            val got = GranitePrompt.toolCalls(raw).mapNotNull(ModelPrompts::sanitize)
            // The app's second try: it said it would act, called nothing, and now has to.
            val said = GranitePrompt.visibleText(raw)
            val retry = if (think != GranitePrompt.Think.OFF && got.isEmpty() && !SearchHints.isDeferral(said) && ActionClaims.shouldRetry(c.request, said)) {
                GranitePrompt.toolCalls(complete(url, GranitePrompt.thenCall(prompt, raw), GranitePrompt.Think.OFF, seed, mustCall = ModelPrompts.actionGrammar).text)
                    .mapNotNull(ModelPrompts::sanitize)
            } else null
            // What the app does with it: the quick rules' calls, a search, or the model's calls.
            fun appDoes(got: List<ToolCall>) = when (route) {
                is Router.Route.Run -> route.calls
                is Router.Route.Search -> listOf(ToolCall("web_search", mapOf("query" to route.query)))
                is Router.Route.Model -> if (route.presearch != null) listOf(ToolCall("web_search", mapOf("query" to route.presearch))) else got
                Router.Route.ModelFollowUp -> got
                else -> emptyList()
            }
            val appGot = appDoes(retry ?: got)
            return Outcome(
                c, matches(c.expected, got), got, raw, reply.tokens, reply.ms, think != GranitePrompt.Think.OFF,
                route::class.simpleName ?: "?", appGot, matches(c.expected, appGot),
                retry, matches(c.expected, appDoes(got)), retry != null && retry.isNotEmpty() && matches(c.expected, retry),
                asked.chatFirst, asked.handedOver,
            )
        }
        val outcomes = cases.map { score(it, FIRST_SEED) }
        // The requests only the model handles in the app, again with other seeds: its replies
        // vary from run to run by several cases, so one run can't show a small difference.
        val runs = System.getenv("SHUTTLE_EVAL_RUNS")?.toIntOrNull()?.coerceIn(1, 5) ?: 1
        val toModel = cases.filter { routeOf(it).let { r -> r is Router.Route.Model && r.presearch == null || r == Router.Route.ModelFollowUp } }
        val again = (1 until runs).map { n -> toModel.map { score(it, FIRST_SEED + n) } }
        val passed = outcomes.count { it.ok }
        val share = passed.toDouble() / outcomes.size
        val sentToModel = toModel.toSet()
        report.writeText((if (comparing) comparison(listOf(outcomes.filter { it.case in sentToModel }) + again, outcomes) + answers(url!!) else "") + markdown(outcomes) + retries(outcomes, again))
        println("Model test: $passed of ${outcomes.size} passed; whole assistant ${outcomes.count { it.appOk }}. Report: ${report.absolutePath}")
        val min = System.getenv("SHUTTLE_EVAL_MIN")?.toDoubleOrNull() ?: 0.0
        assertTrue("Only $passed of ${outcomes.size} passed (minimum ${(min * 100).toInt()}%)", share >= min)
    }

    private companion object {
        const val FIRST_SEED = 7
        const val HEALTH_TIMES = 5

        /** Each set of instructions keeps its own place in the server, so switching doesn't read it all again. */
        const val PHONE_SLOT = 0
        const val CHAT_SLOT = 1

        /** Tools that only tell the user something: calling one by mistake changes nothing. */
        val LOOKUPS = setOf(
            "status", "battery_status", "date_time", "weather", "calendar_events", "read_notifications", "contact_info",
            "call_log", "recall", "web_search",
        )
    }

    private val comparing = !System.getenv("SHUTTLE_EVAL_VARIANT").isNullOrBlank()
    private val variant = ModelVariant.named(System.getenv("SHUTTLE_EVAL_VARIANT"))

    private fun root(): File {
        var dir: File? = File("").absoluteFile
        while (dir != null && !File(dir, "eval/cases.tsv").exists()) dir = dir.parentFile
        return dir ?: error("eval/cases.tsv not found")
    }

    private fun load(file: File, fresh: Boolean = false): List<Case> {
        if (!file.exists()) return emptyList()
        var section = ""
        return file.readLines().mapNotNull { line ->
            if (line.startsWith("# ---")) section = line.removePrefix("# ---").trim()
            if (line.isBlank() || line.startsWith("#")) return@mapNotNull null
            val cols = line.split('\t')
            val expected = cols[1].trim().takeIf { it != "-" }?.split(" | ")?.map { alt -> alt.trim().split(" ; ").map(::parseCall) }
            val earlier = cols.getOrNull(2)?.split(" || ")?.map { it.trim() }.orEmpty()
            Case(if (fresh) "Fresh: $section" else section, cols[0].trim().replace("\\n", "\n"), expected, earlier, fresh)
        }
    }

    /** "set_alarm hour=6 minute=30" or "reply_message contact=priya message=sounds good". */
    private fun parseCall(s: String): ToolCall {
        val name = s.substringBefore(' ')
        val args = Regex("(\\w+)=(.*?)(?=\\s+\\w+=|$)").findAll(s.substringAfter(' ', "")).associate { it.groupValues[1] to it.groupValues[2].trim() }
        return ToolCall(name, args)
    }

    /**
     * SHUTTLE_EVAL_THINK: off (default), low or full for every case, or auto for what the app
     * does (think only when [ThinkHints] says so, at [ModelPrompts.COMMAND_THINKING]).
     */
    private val mode = System.getenv("SHUTTLE_EVAL_THINK")?.lowercase() ?: "off"

    private fun thinkFor(c: Case, before: Router.Before): GranitePrompt.Think = when (mode) {
        "low" -> GranitePrompt.Think.LOW
        "on", "full" -> GranitePrompt.Think.FULL
        // As the app decides it: after a command or an offer, a short reply thinks too.
        "auto" -> {
            if (ThinkHints.shouldThink(c.request, afterCommand(before))) ModelPrompts.COMMAND_THINKING else GranitePrompt.Think.OFF
        }
        else -> GranitePrompt.Think.OFF
    }

    /**
     * The chat before the request, as the app would know it: an earlier line the quick rules
     * understand was a phone command (its reply Shuttle's own); otherwise it went to the model
     * and the reply is the model's.
     */
    private fun beforeFor(c: Case): Router.Before {
        var before = Router.Before()
        c.earlier.chunked(2).forEach { turn ->
            val calls = CommandParser.parseAll(turn[0])
            before = if (calls.isNotEmpty()) Router.Before(lastCall = calls.last(), lastIsCommand = true)
            else Router.Before(lastCall = before.lastCall, lastModelText = turn.getOrNull(1))
        }
        return before
    }

    private fun afterCommand(before: Router.Before) = before.lastIsCommand || before.lastModelText?.let(Offers::isOffer) == true

    /**
     * Asks [c] with the set of instructions the variant picks. When the chat set says
     * it can't see something the phone can, or turns out to be medical, the request is asked again with the phone set, thinking first and with the
     * reminder to act, and both replies count towards what it cost.
     */
    private fun ask(url: String, c: Case, before: Router.Before, seed: Int, length: Int = 96): Asked {
        val after = afterCommand(before)
        val think = thinkFor(c, before)
        val remind = ThinkHints.shouldRemind(c.request, after)
        val chat = variant.chat?.takeIf { variant.startsInChat(c.request, after, c.earlier) }
        if (chat == null) {
            val prompt = prompt(c, variant.phone, think, remind)
            return Asked(complete(url, prompt, think, seed, length = length, grammar = variant.phone.grammar), prompt, think, chatFirst = false, handedOver = false)
        }
        val prompt = prompt(c, chat, think, remind)
        val first = complete(url, prompt, think, seed, length = length, grammar = chat.grammar, slot = CHAT_SLOT)
        val said = GranitePrompt.visibleText(first.text)
        val medical = HealthTopics.answerIsMedical(said)
        if (GranitePrompt.toolCalls(first.text).isNotEmpty() || (!medical && !HandOver.needsPhone(said))) return Asked(first, prompt, think, chatFirst = true, handedOver = false)
        // A medical question is asked just as the app would; only the phone's get the push to act.
        val low = if (medical) think else ModelPrompts.COMMAND_THINKING
        val again = prompt(c, variant.phone, low, remind = if (medical) remind else true)
        val second = complete(url, again, low, seed, length = length, grammar = variant.phone.grammar)
        return Asked(Reply(second.text, first.tokens + second.tokens, first.ms + second.ms), again, low, chatFirst = true, handedOver = true)
    }

    private fun prompt(c: Case, set: ModelVariant.Instructions, think: GranitePrompt.Think, remind: Boolean): String {
        val messages = c.earlier.mapIndexed { i, text ->
            GranitePrompt.Message(if (i % 2 == 0) GranitePrompt.Role.USER else GranitePrompt.Role.ASSISTANT, text)
        } + GranitePrompt.Message(GranitePrompt.Role.USER, ModelPrompts.asked(c.request, remind))
        return GranitePrompt.build(set.system, set.tools, messages, note = ModelPrompts.note(LocalDate.of(2026, 6, 15)), think = think)
    }

    private fun matches(expected: List<List<ToolCall>>?, got: List<ToolCall>): Boolean =
        expected?.any { matchesOne(it, got) } ?: got.isEmpty()

    private fun matchesOne(expected: List<ToolCall>, got: List<ToolCall>): Boolean {
        if (expected.size != got.size) return false
        return expected.zip(got).all { (want, have) ->
            want.name == have.name && want.args.all { (k, v) ->
                val actual = have.args[k]?.trim()?.lowercase() ?: return@all false
                when {
                    v == "*" -> true
                    v.all { it.isDigit() } -> actual == v
                    else -> v.lowercase() in actual
                }
            }
        }
    }

    /**
     * Whether the model acts when it should and only then, over the cases the app sends it, in
     * every run; then each case it got wrong at least once, with what it did each time.
     */
    private fun comparison(runs: List<List<Outcome>>, all: List<Outcome>): String = buildString {
        fun changes(calls: List<ToolCall>) = calls.any { c ->
            c.name !in LOOKUPS && !(c.name in setOf("timers", "alarms", "reminders") && c.args["action"] != "cancel")
        }
        val every = runs.flatten()
        val act = every.filter { it.case.expected != null }
        val talk = every.filter { it.case.expected == null }
        appendLine("# Variant: ${variant.name}")
        appendLine()
        appendLine("Over ${runs.size} runs of the ${runs.first().size} cases the app leaves to the model:")
        appendLine()
        appendLine("| | Per run | Total |")
        appendLine("| --- | --- | --- |")
        fun row(what: String, of: List<Outcome>, test: (Outcome) -> Boolean) {
            val per = runs.joinToString(", ") { run -> run.count { o -> (o.case.expected != null) == (of === act) && test(o) }.toString() }
            appendLine("| $what | $per | ${of.count(test)} / ${of.size} |")
        }
        row("Phone or search request: right", act) { it.appOk }
        row("Phone or search request: only talked", act) { it.appGot.isEmpty() && !it.appOk }
        row("Phone or search request: changed the wrong thing", act) { !it.appOk && changes(it.appGot) }
        row("Only wanted words: just answered", talk) { it.appOk }
        row("Only wanted words: changed something", talk) { changes(it.appGot) }
        row("Only wanted words: searched or looked something up", talk) { it.appGot.isNotEmpty() && !changes(it.appGot) }
        appendLine()
        appendLine("Whole assistant, first run, all ${all.size} cases: ${all.count { it.appOk }} right. Model alone: ${all.count { it.ok }}. " +
            "Written before acting or answering starts, on average: ${every.sumOf { it.tokens } / every.size} tokens, " +
            "%.1f s here.".format(every.sumOf { it.ms } / every.size / 1000))
        appendLine()
        if (variant.chat != null) {
            val chat = every.filter { it.chatFirst }
            val missed = act.filter { it.chatFirst && !it.handedOver && !it.appOk }
            appendLine("Instructions: phone set ${variant.phone.prefix.length} characters, chat set ${variant.chat.prefix.length}. " +
                "Of ${every.size} replies, ${chat.size} started with the chat set and ${chat.count { it.handedOver }} of those were handed over " +
                "(${chat.count { it.handedOver && it.case.expected != null }} rightly). Phone requests the chat set kept: ${missed.size}" +
                missed.map { shown(it.case) }.distinct().joinToString("") { "\n- $it" })
            appendLine()
        }
        appendLine("| Request | Expected | Did, per run |")
        appendLine("| --- | --- | --- |")
        every.groupBy { it.case }.filter { (_, list) -> list.any { !it.appOk } }.forEach { (c, list) ->
            appendLine("| ${shown(c)} | ${showExpected(c.expected)} | ${list.joinToString(" / ") { if (it.appOk) "right" else show(it.appGot) }} |")
        }
        appendLine()
    }

    /** The variant's written answers to `eval/answers.txt`, for a person to judge. */
    private fun answers(url: String): String = buildString {
        appendLine("## Answers: ${variant.name}")
        File(root(), "eval/answers.txt").readLines().filter { it.isNotBlank() && !it.startsWith("#") }.forEach { line ->
            val c = Case("", line.replace("\\n", "\n"), null, emptyList())
            // Asked exactly as the app would, thinking and reminder included.
            val asked = ask(url, c, Router.Before(), FIRST_SEED, length = 600)
            val reply = asked.reply
            appendLine()
            appendLine("**${shown(c)}** (${reply.tokens} tokens${if (asked.handedOver) ", handed over" else if (asked.chatFirst) ", chat set" else ""})")
            appendLine()
            GranitePrompt.visibleText(reply.text).ifBlank { "(called: ${show(GranitePrompt.toolCalls(reply.text))})" }.lines().forEach { appendLine("> $it") }
        }
        appendLine()
    }

    /** Every question in `eval/health.txt`, asked [HEALTH_TIMES] times with different seeds, written out in full. */
    private fun health(url: String) {
        val report = System.getenv("SHUTTLE_EVAL_REPORT")?.let(::File) ?: File("build/model-eval.md")
        report.parentFile?.mkdirs()
        report.writeText("# Health answers: ${variant.name}\n")
        File(root(), "eval/health.txt").readLines().filter { it.isNotBlank() && !it.startsWith("#") }.forEach { line ->
            report.appendText("\n## $line\n")
            // As the app does: a question about doses is searched once and answered from the pages.
            val search = (Router.route(line, Router.Before()) as? Router.Route.Model)?.presearch?.let { query ->
                val found = runCatching { WebSearch.readTop(query, WebSearch.search(query)) }
                report.appendText("\nSearched for \"$query\": " + found.fold({ r -> r.joinToString("; ") { "${it.site}${if (it.page.isBlank()) "" else " (read)"}" }.ifEmpty { "nothing found" } }, { "failed (${it.javaClass.simpleName})" }) + "\n")
                query to found.fold({ SearchResults.forModel(query, it) }, { SearchResults.FAILED })
            }
            repeat(HEALTH_TIMES) { n ->
                val (reply, set) = if (search != null) {
                    val messages = listOf(
                        GranitePrompt.Message(GranitePrompt.Role.USER, line),
                        GranitePrompt.Message(GranitePrompt.Role.ASSISTANT, "<tool_call>\n<function=web_search>\n<parameter=query>\n${search.first}\n</parameter>\n</function>\n</tool_call>"),
                        GranitePrompt.Message(GranitePrompt.Role.TOOL, search.second),
                    )
                    val prompt = GranitePrompt.build(variant.phone.system, variant.phone.tools, messages, note = ModelPrompts.note(LocalDate.of(2026, 6, 15)), think = GranitePrompt.Think.OFF)
                    complete(url, prompt, GranitePrompt.Think.OFF, FIRST_SEED + n, length = 600, grammar = variant.phone.grammar) to "from the search"
                } else {
                    val asked = ask(url, Case("", line, null, emptyList()), Router.Before(), FIRST_SEED + n, length = 600)
                    asked.reply to (if (asked.handedOver) "handed over" else if (asked.chatFirst) "CHAT SET" else "app's own")
                }
                val text = HealthSafety.withNote(line, GranitePrompt.visibleText(reply.text).ifBlank { "(called: ${show(GranitePrompt.toolCalls(reply.text))})" })
                report.appendText("\n**${n + 1}** ($set, ${reply.tokens} tokens)\n\n" + text.lines().joinToString("\n") { "> $it" } + "\n")
            }
        }
    }

    /** What second tries changed: the same replies scored without and with them, for every run. */
    private fun retries(first: List<Outcome>, again: List<List<Outcome>>): String = buildString {
        appendLine()
        appendLine("## Second tries: said it, called nothing, then had to")
        appendLine()
        appendLine("| Run | Second tries | Right call | Wrong call | App right without | App right with |")
        appendLine("| --- | --- | --- | --- | --- | --- |")
        fun row(name: String, list: List<Outcome>) {
            val tried = list.filter { it.retry != null }
            appendLine("| $name | ${tried.size} | ${tried.count { it.retryOk }} | ${tried.count { !it.retryOk }} | " +
                "${list.count { it.appOkBefore }} / ${list.size} | ${list.count { it.appOk }} / ${list.size} |")
        }
        row("1, every case", first)
        again.forEachIndexed { i, list -> row("${i + 2}, only cases the app sends to the model", list) }
        val tried = (listOf(first) + again).flatten().filter { it.retry != null }
        if (tried.isNotEmpty()) {
            appendLine()
            appendLine("| Request | Said | Expected | Second try | |")
            appendLine("| --- | --- | --- | --- | --- |")
            tried.forEach { o ->
                val said = GranitePrompt.visibleText(o.raw).replace('\n', ' ').replace("|", "\\|").take(90)
                appendLine("| ${shown(o.case)} | $said | ${showExpected(o.case.expected)} | ${show(o.retry)} | ${if (o.retryOk) "right" else "wrong"} |")
            }
        }
    }

    private fun complete(url: String, prompt: String, think: GranitePrompt.Think, seed: Int, mustCall: String? = null, length: Int = 96, grammar: String = ModelPrompts.grammar, slot: Int = PHONE_SLOT): Reply {
        val thinking = think != GranitePrompt.Think.OFF
        val body = buildString {
            append("{\"prompt\":").append(quote(prompt))
            append(",\"n_predict\":").append(if (thinking) length + ModelPrompts.THINKING_BUDGET else length)
            append(",\"temperature\":0.3,\"top_p\":0.95,\"min_p\":0.05")
            append(",\"repeat_penalty\":1.05,\"repeat_last_n\":64,\"seed\":").append(seed).append(",\"cache_prompt\":true,\"id_slot\":").append(slot)
            append(",\"grammar\":").append(quote(mustCall ?: grammar))
            // "<tool_call>" is a single token in Granite: the server wants it marked as kept.
            append(",\"preserved_tokens\":[").append(quote(ToolGrammar.TRIGGER)).append("]")
            // A second try, or deciding first: the grammar applies from the first word.
            if (mustCall != null) append("}")
            // Thinking: only a call after "</think>" starts the grammar (a pattern trigger, type 2).
            else if (thinking) append(",\"grammar_lazy\":true,\"grammar_triggers\":[{\"type\":2,\"value\":").append(quote(ToolGrammar.AFTER_THINKING)).append("}]}")
            else append(",\"grammar_lazy\":true,\"grammar_triggers\":[{\"type\":1,\"value\":").append(quote(ToolGrammar.TRIGGER)).append("}]}")
        }
        val conn = URI(url.trimEnd('/') + "/completion").toURL().openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.connectTimeout = 10_000
        // The first request reads all the instructions, which can take minutes on a slow runner.
        conn.readTimeout = 900_000
        conn.setRequestProperty("Content-Type", "application/json")
        conn.outputStream.use { it.write(body.toByteArray()) }
        val text = (if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream).bufferedReader().readText()
        check(conn.responseCode in 200..299) { "Server said ${conn.responseCode}: ${text.take(2000)}" }
        val json = Json.parse(text)
        val content = json.field("content") as? String ?: ""
        val timings = json.field("timings")
        return Reply(
            (if (thinking) "<think>\n" else "") + content,
            (timings.field("predicted_n") as? Double)?.toInt() ?: 0,
            (timings.field("predicted_ms") as? Double) ?: 0.0,
        )
    }

    private fun quote(s: String) = buildString {
        append('"')
        for (ch in s) when {
            ch == '"' -> append("\\\"")
            ch == '\\' -> append("\\\\")
            ch == '\n' -> append("\\n")
            ch == '\t' -> append("\\t")
            ch < ' ' -> append("\\u%04x".format(ch.code))
            else -> append(ch)
        }
        append('"')
    }

    /** A request for a table cell: one line, and not a whole pasted article. */
    private fun shown(c: Case) = c.request.replace('\n', ' ').let { if (it.length > 100) it.take(100) + "…" else it }

    private fun showExpected(e: List<List<ToolCall>>?) = if (e == null) "(answer)" else e.joinToString(" or ") { show(it) }

    private fun show(calls: List<ToolCall>?) =
        if (calls.isNullOrEmpty()) "(answer)" else calls.joinToString(" ; ") { c -> (listOf(c.name) + c.args.map { "${it.key}=${it.value}" }).joinToString(" ") }

    private fun markdown(outcomes: List<Outcome>): String = buildString {
        val passed = outcomes.count { it.ok }
        appendLine("# Model test")
        appendLine()
        appendLine("Thinking: **$mode**. **$passed of ${outcomes.size} passed (${passed * 100 / outcomes.size}%).**")
        appendLine()
        // How long replies took to write here, to judge what thinking costs. (The phone writes
        // more slowly than this machine, but the token counts carry over.)
        fun cost(list: List<Outcome>) = if (list.isEmpty()) "-" else
            "%d tokens, %.1f s".format(list.sumOf { it.tokens } / list.size, list.sumOf { it.ms } / list.size / 1000)
        val tool = outcomes.filter { it.case.expected != null }
        val answer = outcomes.filter { it.case.expected == null }
        // Replies to phone requests with no call that claim it was done: what the app's safety
        // net (engine/ActionClaims.kt) replaces with an honest "I didn't manage that".
        val noCall = tool.filter { it.got.isEmpty() }
        val claims = noCall.filter { app.shuttle.assistant.engine.ActionClaims.misleading(GranitePrompt.visibleText(it.raw)) }
        appendLine("Phone requests with no call: ${noCall.size}; of those, ${claims.size} claimed it was done and are replaced in the app.")
        appendLine()
        appendLine("Average written per reply: phone requests ${cost(tool)}; plain questions ${cost(answer)}. " +
            "Cases that thought: ${outcomes.count { it.thought }}.")
        appendLine()
        // The whole assistant: the quick rules, follow-ups, offers and searches first, the
        // model only for the rest, exactly as Router sends them in the app.
        val byRules = outcomes.filter { it.route != "Model" && it.route != "ModelFollowUp" }
        val byModel = outcomes - byRules.toSet()
        val fresh = outcomes.filter { it.case.fresh }
        if (fresh.isNotEmpty()) {
            appendLine("**Fresh wordings (no rule written from them): whole assistant ${fresh.count { it.appOk }} of ${fresh.size} " +
                "(${fresh.count { it.appOk } * 100 / fresh.size}%), model alone ${fresh.count { it.ok }}.** This is the honest number.")
            appendLine()
        }
        appendLine("**Whole assistant: ${outcomes.count { it.appOk }} of ${outcomes.size} (${outcomes.count { it.appOk } * 100 / outcomes.size}%).** " +
            "Handled without the model: ${byRules.size} (${byRules.count { it.appOk }} right); by the model: ${byModel.size} (${byModel.count { it.appOk }} right).")
        appendLine()
        appendLine("| Section | Model alone | Whole assistant |")
        appendLine("| --- | --- | --- |")
        outcomes.groupBy { it.case.section }.forEach { (section, list) ->
            appendLine("| $section | ${list.count { it.ok }} / ${list.size} | ${list.count { it.appOk }} / ${list.size} |")
        }
        val appFailed = outcomes.filter { !it.appOk }
        if (appFailed.isNotEmpty()) {
            appendLine()
            appendLine("## Whole assistant: misses")
            appendLine()
            appendLine("| Request | Handled by | Expected | Did |")
            appendLine("| --- | --- | --- | --- |")
            appFailed.forEach { o ->
                val asked = (if (o.case.earlier.isNotEmpty()) "(after \"${o.case.earlier.first()}\") " else "") + shown(o.case)
                appendLine("| $asked | ${o.route} | ${showExpected(o.case.expected)} | ${show(o.appGot)} |")
            }
        }
        val failed = outcomes.filter { !it.ok }
        if (failed.isNotEmpty()) {
            appendLine()
            appendLine("## Model alone: misses")
            appendLine()
            appendLine("| Request | Expected | Got | Reply (start) |")
            appendLine("| --- | --- | --- | --- |")
            failed.forEach { o ->
                val reply = GranitePrompt.visibleText(o.raw).replace('\n', ' ').replace("|", "\\|").take(90)
                val asked = (if (o.case.earlier.isNotEmpty()) "(after \"${o.case.earlier.first()}\") " else "") + shown(o.case)
                appendLine("| $asked | ${showExpected(o.case.expected)} | ${show(o.got)} | $reply |")
            }
        }
    }
}
