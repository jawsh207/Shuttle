package app.shuttle.assistant.llm

import app.shuttle.assistant.engine.Json
import app.shuttle.assistant.engine.ToolCall
import app.shuttle.assistant.engine.field
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.time.LocalDate

/**
 * Scores the real model on `eval/cases.tsv`: each request is sent with exactly the prompt,
 * tool list and grammar the app uses, and the tool calls it writes are compared with the
 * expected ones.
 *
 * Runs only where a llama.cpp server with the model is reachable (`SHUTTLE_EVAL_URL`), which
 * is the "Model test" workflow; everywhere else it's skipped. It writes a Markdown report to
 * `SHUTTLE_EVAL_REPORT` (default `build/model-eval.md`) and fails when the share of passing
 * cases is under `SHUTTLE_EVAL_MIN` (0 to 1; default 0, report only).
 *
 * The sampling matches the phone's (temperature 0.3, top-p 0.95, min-p 0.05, a light repeat
 * penalty) with a fixed seed, so runs are comparable.
 */
class ModelEvalTest {

    private data class Case(val section: String, val request: String, val expected: List<ToolCall>?, val earlier: List<String>)
    private data class Outcome(val case: Case, val ok: Boolean, val got: List<ToolCall>, val raw: String, val tokens: Int, val ms: Double, val thought: Boolean)
    private data class Reply(val text: String, val tokens: Int, val ms: Double)

    @Test
    fun model() {
        val url = System.getenv("SHUTTLE_EVAL_URL")
        assumeTrue("SHUTTLE_EVAL_URL not set", !url.isNullOrBlank())
        val limit = System.getenv("SHUTTLE_EVAL_LIMIT")?.toIntOrNull() ?: 0
        val cases = load(File(root(), "eval/cases.tsv")).let { if (limit > 0) it.take(limit) else it }
        val report = System.getenv("SHUTTLE_EVAL_REPORT")?.let(::File) ?: File("build/model-eval.md")
        report.parentFile?.mkdirs()
        val outcomes = cases.map { c ->
            val think = thinkFor(c)
            val reply = try {
                complete(url!!, prompt(c, think), think)
            } catch (e: Exception) {
                // The server refused the request: say why on the run's page, not just here.
                report.writeText("# Model test\n\nThe model server refused a request:\n\n```\n${e.message}\n```\n")
                throw e
            }
            val raw = reply.text
            val got = GranitePrompt.toolCalls(raw).mapNotNull(ModelPrompts::sanitize)
            Outcome(c, matches(c.expected, got), got, raw, reply.tokens, reply.ms, think != GranitePrompt.Think.OFF)
        }
        val passed = outcomes.count { it.ok }
        val share = passed.toDouble() / outcomes.size
        report.writeText(markdown(outcomes))
        println("Model test: $passed of ${outcomes.size} passed. Report: ${report.absolutePath}")
        val min = System.getenv("SHUTTLE_EVAL_MIN")?.toDoubleOrNull() ?: 0.0
        assertTrue("Only $passed of ${outcomes.size} passed (minimum ${(min * 100).toInt()}%)", share >= min)
    }

    private fun root(): File {
        var dir: File? = File("").absoluteFile
        while (dir != null && !File(dir, "eval/cases.tsv").exists()) dir = dir.parentFile
        return dir ?: error("eval/cases.tsv not found")
    }

    private fun load(file: File): List<Case> {
        var section = ""
        return file.readLines().mapNotNull { line ->
            if (line.startsWith("# ---")) section = line.removePrefix("# ---").trim()
            if (line.isBlank() || line.startsWith("#")) return@mapNotNull null
            val cols = line.split('\t')
            val expected = cols[1].trim().takeIf { it != "-" }?.split(" ; ")?.map(::parseCall)
            val earlier = cols.getOrNull(2)?.split(" || ")?.map { it.trim() }.orEmpty()
            Case(section, cols[0].trim(), expected, earlier)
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

    private fun thinkFor(c: Case): GranitePrompt.Think = when (mode) {
        "low" -> GranitePrompt.Think.LOW
        "on", "full" -> GranitePrompt.Think.FULL
        "auto" -> if (app.shuttle.assistant.engine.ThinkHints.shouldThink(c.request, afterCommand = c.earlier.isNotEmpty())) ModelPrompts.COMMAND_THINKING else GranitePrompt.Think.OFF
        else -> GranitePrompt.Think.OFF
    }

    private fun prompt(c: Case, think: GranitePrompt.Think): String {
        val messages = c.earlier.mapIndexed { i, text ->
            GranitePrompt.Message(if (i % 2 == 0) GranitePrompt.Role.USER else GranitePrompt.Role.ASSISTANT, text)
        } + GranitePrompt.Message(GranitePrompt.Role.USER, c.request)
        return GranitePrompt.build(ModelPrompts.system(), ModelPrompts.tools, messages, note = ModelPrompts.note(LocalDate.of(2026, 6, 15)), think = think)
    }

    private fun matches(expected: List<ToolCall>?, got: List<ToolCall>): Boolean {
        if (expected == null) return got.isEmpty()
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

    private fun complete(url: String, prompt: String, think: GranitePrompt.Think): Reply {
        val thinking = think != GranitePrompt.Think.OFF
        val body = buildString {
            append("{\"prompt\":").append(quote(prompt))
            append(",\"n_predict\":").append(if (thinking) 96 + ModelPrompts.THINKING_BUDGET else 96)
            append(",\"temperature\":0.3,\"top_p\":0.95,\"min_p\":0.05")
            append(",\"repeat_penalty\":1.05,\"repeat_last_n\":64,\"seed\":7,\"cache_prompt\":true")
            append(",\"grammar\":").append(quote(ModelPrompts.grammar))
            // "<tool_call>" is a single token in Granite: the server wants it marked as kept.
            append(",\"preserved_tokens\":[").append(quote(ToolGrammar.TRIGGER)).append("]")
            // Thinking: only a call after "</think>" starts the grammar (a pattern trigger, type 2).
            if (thinking) append(",\"grammar_lazy\":true,\"grammar_triggers\":[{\"type\":2,\"value\":").append(quote(ToolGrammar.AFTER_THINKING)).append("}]}")
            else append(",\"grammar_lazy\":true,\"grammar_triggers\":[{\"type\":1,\"value\":").append(quote(ToolGrammar.TRIGGER)).append("}]}")
        }
        val conn = URI(url.trimEnd('/') + "/completion").toURL().openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.connectTimeout = 10_000
        conn.readTimeout = 300_000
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
        appendLine("| Section | Passed |")
        appendLine("| --- | --- |")
        outcomes.groupBy { it.case.section }.forEach { (section, list) ->
            appendLine("| $section | ${list.count { it.ok }} / ${list.size} |")
        }
        val failed = outcomes.filter { !it.ok }
        if (failed.isNotEmpty()) {
            appendLine()
            appendLine("## Failed")
            appendLine()
            appendLine("| Request | Expected | Got | Reply (start) |")
            appendLine("| --- | --- | --- | --- |")
            failed.forEach { o ->
                val reply = GranitePrompt.visibleText(o.raw).replace('\n', ' ').replace("|", "\\|").take(90)
                val asked = (if (o.case.earlier.isNotEmpty()) "(after \"${o.case.earlier.first()}\") " else "") + o.case.request
                appendLine("| $asked | ${show(o.case.expected)} | ${show(o.got)} | $reply |")
            }
        }
    }
}
