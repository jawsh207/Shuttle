package app.shuttle.assistant.llm

import app.shuttle.assistant.engine.ToolCall

/**
 * Talking to Granite 4.2 in its own format: building the prompt text and reading tool calls
 * out of the reply.
 *
 * This reproduces the model's published chat template (chat_template.jinja in the
 * ibm-granite/granite-4.2-3b repository) with thinking turned off, so answers start straight
 * away instead of after a hidden reasoning pass. Messages are wrapped in `<|im_start|>role` …
 * `<|im_end|>`; tools are listed in the system message one per line inside `<tools>` (the
 * template writes JSON; Shuttle writes a shorter one-line form, see `ModelPrompts.tools`); the model asks for a tool with
 * `<tool_call><function=name><parameter=key>value</parameter></function></tool_call>`; tool
 * results go back as a user message wrapped in `<tool_response>`.
 *
 * Plain Kotlin with no Android types, so the exact text is covered by unit tests. If a future
 * model uses a different format, it gets its own file like this one.
 */
object GranitePrompt {

    enum class Role { USER, ASSISTANT, TOOL }

    data class Message(val role: Role, val content: String)

    private const val TOOL_INSTRUCTIONS =
        "\n\nIf you choose to call a function ONLY reply in the following format with NO suffix:\n\n" +
            "<tool_call>\n<function=example_function_name>\n<parameter=example_parameter_1>\nvalue_1\n</parameter>\n" +
            "<parameter=example_parameter_2>\nThis is the value for the second parameter\nthat can span\nmultiple lines\n" +
            "</parameter>\n</function>\n</tool_call>\n\n<IMPORTANT>\nReminder:\n" +
            "- Function calls MUST follow the specified format: an inner <function=...></function> block must be nested within <tool_call></tool_call> XML tags\n" +
            "- Required parameters MUST be specified\n" +
            "- You may provide optional reasoning for your function call in natural language BEFORE the function call, but NOT after\n" +
            "- If there is no function call available, answer the question like normal with your current knowledge and do not tell the user about function calls\n" +
            "</IMPORTANT>"

    /**
     * The full prompt for the next reply. [tools] are one line each; empty means no tools. [note] is a
     * short extra system message placed after the shared start (the template allows system
     * messages there).
     */
    /**
     * Whether the model thinks before replying. Granite 4.2 is trained to reason about which
     * tool to call before calling it; OFF skips that for speed, LOW asks for brief reasoning
     * (the template's "{reasoning effort: low}" note on the last user message), FULL lets it
     * think as long as it likes.
     */
    enum class Think { OFF, LOW, FULL }

    fun build(system: String, tools: List<String>, messages: List<Message>, note: String = "", think: Think = Think.OFF): String = buildString {
        val lastUser = messages.indexOfLast { it.role == Role.USER }
        append(systemBlock(system, tools))
        // Things that change (the date) go in their own small system turn after the shared
        // start, so the start itself never changes and its saved state stays valid.
        if (note.isNotEmpty()) append("<|im_start|>system\n").append(note).append("<|im_end|>\n")
        var i = 0
        while (i < messages.size) {
            val m = messages[i]
            when (m.role) {
                Role.USER -> {
                    append("<|im_start|>user\n").append(m.content)
                    if (i == lastUser && think == Think.LOW) append("\n\n{reasoning effort: low}")
                    append("<|im_end|>\n")
                }
                Role.ASSISTANT -> append("<|im_start|>assistant\n<think></think>").append(m.content.trim()).append("<|im_end|>\n")
                Role.TOOL -> {
                    // Consecutive tool results share one user turn, as in the template.
                    append("<|im_start|>user\n")
                    while (i < messages.size && messages[i].role == Role.TOOL) {
                        append("<tool_response>\n").append(messages[i].content).append("\n</tool_response>\n")
                        i++
                    }
                    append("<|im_end|>\n")
                    continue
                }
            }
            i++
        }
        // Thinking on: the template opens the thinking block and the model closes it.
        append(if (think == Think.OFF) "<|im_start|>assistant\n<think></think>" else "<|im_start|>assistant\n<think>\n")
    }

    private val trailingAside = Regex("\\s*(?:\\*?\\([^()]*\\)?\\*?|\\{[^{}]*\\}?|\\[[^\\[\\]]*\\]?)\\s*$")

    /**
     * The prompt for a second try when [reply] said it would do something but called nothing:
     * the model's own words again, left open for the call that should have followed them (the
     * template allows a sentence before a call). Asides such as "*(function call)*" are cut off.
     * Nearly all of it has just been read, so this costs very little.
     */
    fun thenCall(prompt: String, reply: String): String {
        val said = if (prompt.endsWith("<think>\n")) reply.removePrefix("<think>\n") else reply
        return prompt + said.trim().replace(trailingAside, "").trimEnd() + "\n"
    }

    /**
     * The system turn on its own: instructions and tools. Every prompt starts with exactly
     * this text, which is what lets the model read it once and reuse it.
     */
    fun systemBlock(system: String, tools: List<String>): String = buildString {
        append("<|im_start|>system\n").append(system)
        if (tools.isNotEmpty()) {
            if (system.isNotEmpty()) append("\n\n")
            append("# Tools\n\nYou have access to the following functions:\n\n<tools>")
            tools.forEach { append('\n').append(it) }
            append("\n</tools>")
            append(TOOL_INSTRUCTIONS)
        }
        append("<|im_end|>\n")
    }

    private val callPattern = Regex("<tool_call>\\s*<function=([^>\\s]+)>(.*?)</function>\\s*</tool_call>", RegexOption.DOT_MATCHES_ALL)
    private val paramPattern = Regex("<parameter=([^>\\s]+)>\\n?(.*?)\\n?</parameter>", RegexOption.DOT_MATCHES_ALL)

    /** Tool calls in a reply, in order. Argument values are trimmed strings. */
    fun toolCalls(reply: String): List<ToolCall> = callPattern.findAll(withoutThinking(reply)).map { m ->
        val args = paramPattern.findAll(m.groupValues[2]).associate { p -> p.groupValues[1] to p.groupValues[2].trim() }
        ToolCall(m.groupValues[1], args)
    }.toList()

    /**
     * What to show the user from a (possibly still streaming) reply: no thinking block (or a
     * stray `</think>`), and nothing from the first tool call on, including a half-written
     * `<tool_call` tag.
     */
    /** The reply without its thinking (a call mentioned while thinking isn't a call). */
    private fun withoutThinking(reply: String): String {
        val s = reply.replace(Regex("<think>.*?</think>", RegexOption.DOT_MATCHES_ALL), "")
        return if (s.contains("</think>")) s.substringAfterLast("</think>") else s.substringBefore("<think>")
    }

    fun visibleText(reply: String): String {
        var s = reply.replace(Regex("<think>.*?</think>", RegexOption.DOT_MATCHES_ALL), "")
        // The prompt already opened and closed the thinking block, but the model sometimes
        // closes it again: keep only what comes after the last stray "</think>".
        if (s.contains("</think>")) s = s.substringAfterLast("</think>")
        s = s.substringBefore("<think>")
        val call = s.indexOf("<tool_call")
        if (call >= 0) s = s.substring(0, call)
        // A tag still being written: "<", "<to", "<tool_c"…
        val lastLt = s.lastIndexOf('<')
        if (lastLt >= 0 && "<tool_call".startsWith(s.substring(lastLt))) s = s.substring(0, lastLt)
        return s.trim()
    }
}
