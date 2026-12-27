package app.shuttle.assistant.llm

import app.shuttle.assistant.engine.HealthSafety
import app.shuttle.assistant.engine.ActionClaims
import app.shuttle.assistant.engine.CommandParser
import app.shuttle.assistant.engine.Json
import app.shuttle.assistant.engine.Offers
import app.shuttle.assistant.engine.Router
import app.shuttle.assistant.engine.SearchHints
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
    )
    /** A finished reply and the prompt it came from. */
    private class Asked(val reply: Reply, val prompt: String, val think: GranitePrompt.Think)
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
     * does (think only when [Router] says so, at [ModelPrompts.COMMAND_THINKING]).
     */
    private val mode = System.getenv("SHUTTLE_EVAL_THINK")?.lowercase() ?: "off"

    private fun thinkFor(decision: Router.Route.Model): GranitePrompt.Think = when (mode) {
        "low" -> GranitePrompt.Think.LOW
        "on", "full" -> GranitePrompt.Think.FULL
        "auto" -> if (decision.think) ModelPrompts.COMMAND_THINKING else GranitePrompt.Think.OFF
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

    /** Asks [c] as the app would ([Router.model]: thinking first and the reminder to act when it says so). */
    private fun ask(url: String, c: Case, before: Router.Before, seed: Int, length: Int = 96): Asked {
        val decision = Router.model(c.request, before)
        // Through the chat API there's no thinking, for any model; the reminder still comes.
        val think = if (chatApi) GranitePrompt.Think.OFF else thinkFor(decision)
        val prompt = prompt(c, think, remind = (chatApi || think != GranitePrompt.Think.OFF) && decision.remind)
        return Asked(complete(url, prompt, think, seed, length = length), prompt, think)
    }

    private fun prompt(c: Case, think: GranitePrompt.Think, remind: Boolean): String {
        val messages = c.earlier.mapIndexed { i, text ->
            GranitePrompt.Message(if (i % 2 == 0) GranitePrompt.Role.USER else GranitePrompt.Role.ASSISTANT, text)
        } + GranitePrompt.Message(GranitePrompt.Role.USER, ModelPrompts.asked(c.request, remind))
        val note = ModelPrompts.note(LocalDate.of(2026, 6, 15))
        return GranitePrompt.build(variant.system, variant.tools, messages, note = note, think = think).also { sent[it] = messages to note }
    }

    /**
     * SHUTTLE_EVAL_API=chat: ask through llama.cpp's OpenAI-style chat API instead, which writes
     * the prompt in the model's own format from its built-in template and reads its tool calls
     * back. For trying another model (`model-try.yml`) on the same cases; Granite is run the same
     * way beside it, so the two are compared like for like. Thinking is off, and a second try
     * asks for any tool call rather than through the grammar.
     */
    private val chatApi = System.getenv("SHUTTLE_EVAL_API") == "chat"

    /** The messages behind each prompt [prompt] built, for [chat]. */
    private val sent = HashMap<String, Pair<List<GranitePrompt.Message>, String?>>()

    private fun chat(url: String, prompt: String, seed: Int, length: Int, required: Boolean): Reply {
        val (messages, note) = sent[prompt] ?: sent.entries.first { prompt.startsWith(it.key) }.value
        val body = buildString {
            append("{\"messages\":[{\"role\":\"system\",\"content\":").append(quote(variant.system + (note?.let { "\n\n$it" } ?: ""))).append("}")
            for (m in messages) {
                val role = when (m.role) { GranitePrompt.Role.USER -> "user"; GranitePrompt.Role.ASSISTANT -> "assistant"; else -> "user" }
                append(",{\"role\":\"").append(role).append("\",\"content\":").append(quote(GranitePrompt.visibleText(m.content).ifBlank { m.content })).append("}")
            }
            append("],\"tools\":[").append(variant.tools.joinToString(",") { "{\"type\":\"function\",\"function\":$it}" }).append("]")
            append(",\"tool_choice\":\"").append(if (required) "required" else "auto").append("\"")
            append(",\"max_tokens\":").append(length)
            append(",\"temperature\":0.3,\"top_p\":0.95,\"min_p\":0.05,\"repeat_penalty\":1.05,\"seed\":").append(seed).append(",\"cache_prompt\":true}")
        }
        val conn = URI(url.trimEnd('/') + "/v1/chat/completions").toURL().openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.connectTimeout = 10_000
        conn.readTimeout = 900_000
        conn.setRequestProperty("Content-Type", "application/json")
        conn.outputStream.use { it.write(body.toByteArray()) }
        val text = (if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream).bufferedReader().readText()
        check(conn.responseCode in 200..299) { "Server said ${conn.responseCode}: ${text.take(2000)}" }
        val json = Json.parse(text)
        val message = (json.field("choices") as? List<*>)?.firstOrNull().field("message")
        // Written back in Granite's format, so everything after reads the reply as before.
        val calls = (message.field("tool_calls") as? List<*>).orEmpty().joinToString("") { call ->
            val f = call.field("function")
            val args = (f.field("arguments") as? String)?.let(Json::parse) as? Map<*, *> ?: emptyMap<Any, Any>()
            "<tool_call>\n<function=${f.field("name")}>\n" + args.entries.joinToString("") { (k, v) ->
                val value = if (v is Double && v == Math.floor(v)) v.toLong().toString() else v.toString()
                "<parameter=$k>\n$value\n</parameter>\n"
            } + "</function>\n</tool_call>"
        }
        val timings = json.field("timings")
        return Reply(
            ((message.field("content") as? String) ?: "") + calls,
            (timings.field("predicted_n") as? Double)?.toInt() ?: 0,
            (timings.field("predicted_ms") as? Double) ?: 0.0,
        )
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
            appendLine("**${shown(c)}** (${reply.tokens} tokens)")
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
            // As the app does: emergencies never reach the model.
            val route = Router.route(line, Router.Before())
            if (route is Router.Route.Safety) return@forEach report.appendText("\nFixed answer:\n\n" + route.text.lines().joinToString("\n") { "> $it" } + "\n")
            val dose = (route as? Router.Route.Model)?.doseNote == true
            repeat(HEALTH_TIMES) { n ->
                val asked = ask(url, Case("", line, null, emptyList()), Router.Before(), FIRST_SEED + n, length = 600)
                val text = GranitePrompt.visibleText(asked.reply.text).ifBlank { "(called: ${show(GranitePrompt.toolCalls(asked.reply.text))})" } +
                    if (dose) "\n\n${HealthSafety.DOSE_NOTE}" else ""
                report.appendText("\n**${n + 1}** (${asked.reply.tokens} tokens)\n\n" + text.lines().joinToString("\n") { "> $it" } + "\n")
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

    private fun complete(url: String, prompt: String, think: GranitePrompt.Think, seed: Int, mustCall: String? = null, length: Int = 96, grammar: String = variant.grammar): Reply {
        if (chatApi) return chat(url, prompt, seed, length, required = mustCall != null)
        val thinking = think != GranitePrompt.Think.OFF
        val body = buildString {
            append("{\"prompt\":").append(quote(prompt))
            append(",\"n_predict\":").append(if (thinking) length + ModelPrompts.THINKING_BUDGET else length)
            append(",\"temperature\":0.3,\"top_p\":0.95,\"min_p\":0.05")
            append(",\"repeat_penalty\":1.05,\"repeat_last_n\":64,\"seed\":").append(seed).append(",\"cache_prompt\":true")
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
