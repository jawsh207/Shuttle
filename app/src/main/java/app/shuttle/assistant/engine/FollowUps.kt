package app.shuttle.assistant.engine

/**
 * Commands that only make sense after the one before: "turn it off", "switch it back on",
 * "it's still on", "that didn't work", "try again", "undo that", "same for Bluetooth",
 * "leave it off", for an alarm "make it 9 instead", and after a timer, alarm or reminder
 * "cancel it" or "never mind", which cancels that one. They act on the last command the user
 * gave, so "Flashlight on" then "turn it off" turns the flashlight off, and "it's still on"
 * after "turn the flashlight off" tries turning it off again.
 *
 * Handled here, not by the model: a small model may answer "Flashlight off." without
 * actually doing it. Pure Kotlin, so it's unit-tested.
 */
object FollowUps {

    private fun clean(s: String) = s.lowercase().replace('’', '\'').replace(Regex("[^a-z0-9:' ]+"), " ").replace(Regex("\\s+"), " ").trim()
        .removePrefix("please ").removePrefix("ok ").removePrefix("okay ").removePrefix("now ").removeSuffix(" please").removeSuffix(" now").trim()

    private const val IT = "(?:it|that|this|them|the light|the thing)"

    /** "turn it off", "switch that back on", "off again", "back on". */
    private val setState = listOf(
        Regex("(?:turn|switch|shut|put|flip|set|get)\\s+$IT\\s+(?:back\\s+)?(on|off)(?:\\s+again)?"),
        Regex("(?:turn|switch|shut)\\s+(on|off)\\s+$IT(?:\\s+again)?"),
        Regex("$IT\\s+(?:back\\s+)?(on|off)(?:\\s+again)?"),
        Regex("(?:and\\s+)?(?:back\\s+)?(on|off)\\s+again|back\\s+(on|off)"),
        Regex("(?:shut|switch|turn)\\s+(off)"),
        Regex("(?:kill|stop)\\s+$IT()"),
        Regex("(?:actually\\s+|just\\s+)?(?:leave|keep)\\s+$IT\\s+(on|off)"),
    )

    /** "switch it back", "undo that", "change it back": the opposite of what was just set. */
    private val undo = Regex(
        "(?:actually\\s+)?(?:undo|reverse|revert)(?:\\s+(?:it|that|this))?|(?:switch|turn|change|put|set|flip)\\s+(?:it|that|this)\\s+back|go\\s+back|never\\s+mind\\s+(?:turn|switch)\\s+it\\s+back",
    )

    /** "same for bluetooth", "and the hotspot too", "bluetooth too": the same switch for another feature. */
    private val sameFor = listOf(
        Regex("(?:do\\s+)?(?:the\\s+)?same\\s+(?:for|with)\\s+(?:the\\s+)?(.+)"),
        Regex("(?:and\\s+)?(?:the\\s+|my\\s+)?(.+?)\\s+(?:too|as\\s+well|also)"),
        Regex("(?:and\\s+)?also\\s+(?:the\\s+|my\\s+)?(.+)"),
    )

    /** "cancel it", "stop that", "never mind": after a timer, alarm or reminder, cancel it. */
    private val cancel = Regex(
        "(?:cancel|stop|delete|remove|clear|kill|end|scrap|undo|dismiss|turn\\s+off|get\\s+rid\\s+of)(?:\\s+$IT)?(?:\\s+(?:one|timer|alarm|reminder))?|" +
            "(?:turn|switch|shut)\\s+$IT\\s+off|never\\s*mind|nevermind|forget\\s+(?:it|that|about\\s+it)|i\\s+don'?t\\s+need\\s+(?:it|that)(?:\\s+anymore)?",
    )

    /** "make it 9 instead", "change it to 7:30": a new time for the alarm just set. */
    private val newTime = Regex("(?:make|change|move|set)\\s+it\\s+(?:to\\s+|for\\s+)?(.+?)(?:\\s+instead)?|(.+?)\\s+instead")

    /** "it's still on" → off; "it's still off" / "it's not on" → on; "it didn't turn off" → off. */
    private val stillState = listOf(
        Regex("(?:it'?s|it is|that'?s|that is|it was|its|they'?re|they are)\\s+still\\s+(on|off)"),
        Regex("still\\s+(on|off)"),
    )
    private val notState = listOf(
        Regex("(?:it'?s|it is|that'?s|its|it'?s still|it is still)\\s+not\\s+(on|off)"),
        Regex("(?:it|that)\\s+(?:didn'?t|did not|won'?t|wouldn'?t|doesn'?t)\\s+(?:turn|go|switch|come)\\s+(on|off)"),
    )

    /** "that didn't work", "try again", "do it again", "nothing happened". */
    private val retry = Regex(
        "(?:it|that|this)?\\s*(?:didn'?t|did not|doesn'?t|does not)\\s+work|try\\s+(?:it\\s+|that\\s+)?again|do\\s+(?:it|that)\\s+again|" +
            "nothing\\s+happened|it\\s+didn'?t\\s+do\\s+anything|that\\s+didn'?t\\s+do\\s+anything|again|one\\s+more\\s+time",
    )

    /** Tools a follow-up can act on: things that are switched on or off, or simply redone. */
    private fun hasState(call: ToolCall) = ToolSchemas.find(call.name)?.params?.any { it.name == "state" } == true

    /**
     * The command [said] means, given the [last] one, or null when it isn't such a follow-up
     * (or there's nothing to follow up on).
     */
    fun resolve(said: String, last: ToolCall?): ToolCall? {
        if (last == null) return null
        val s = clean(said)
        if (s.isEmpty()) return null
        val base = last.args - CONFIRMED
        // Before the on/off rules: "turn it off" after a timer means cancel it, not a switch.
        if (cancel.matches(s)) cancelled(last, base)?.let { return it }
        fun withState(state: String) = if (hasState(last)) ToolCall(last.name, base + ("state" to state)) else null
        for (r in stillState) r.matchEntire(s)?.let { m -> return withState(if (m.groupValues[1] == "on") "off" else "on") }
        for (r in notState) r.matchEntire(s)?.let { m -> return withState(m.groupValues[1]) }
        for (r in setState) r.matchEntire(s)?.let { m ->
            val state = m.groupValues.drop(1).firstOrNull { it.isNotEmpty() } ?: "off"
            return withState(state)
        }
        if (undo.matches(s)) {
            when (base["state"]) {
                "on" -> return withState("off")
                "off" -> return withState("on")
            }
        }
        // The same switch for another feature: understood by naming it with the last state.
        base["state"]?.takeIf { it == "on" || it == "off" }?.let { state ->
            for (r in sameFor) r.matchEntire(s)?.let { m ->
                val other = CommandParser.parse("turn $state ${m.groupValues[1]}")
                if (other != null && other.name != last.name && hasState(other)) return other
            }
        }
        if (last.name == "set_alarm") newTime.matchEntire(s)?.let { m ->
            val time = m.groupValues.drop(1).first { it.isNotEmpty() }
            CommandParser.parse("set an alarm for $time")?.takeIf { it.name == "set_alarm" }?.let { return it }
        }
        if (retry.matches(s)) return ToolCall(last.name, base)
        return null
    }

    /** What cancels the timer, alarm or reminder just set; null for anything else. */
    private fun cancelled(last: ToolCall, args: Map<String, String>): ToolCall? = when (last.name) {
        "set_timer" -> ToolCall("timers", mapOf("action" to "cancel"))
        "set_alarm" -> ToolCall("alarms", buildMap {
            put("action", "cancel")
            args["hour"]?.let { put("hour", it) }
            args["minute"]?.let { put("minute", it) }
        })
        "set_reminder" -> ToolCall("reminders", mapOf("action" to "cancel", "which" to (args["text"] ?: "next")))
        else -> null
    }
}
