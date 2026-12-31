package app.shuttle.assistant.llm

import app.shuttle.assistant.engine.Param
import app.shuttle.assistant.engine.ParamType
import app.shuttle.assistant.engine.StateParam
import app.shuttle.assistant.engine.ToolCall
import app.shuttle.assistant.engine.ToolSchemas
import app.shuttle.assistant.engine.ToolSpec
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * What the model is told, and what it's allowed to ask for.
 *
 * The model is a general assistant first (questions, recipes, explanations) and a phone
 * controller second; small models otherwise decide everything is a phone request. Every word
 * here is read by the phone's CPU before answers can start, so it's kept short and, above all,
 * identical forever: [LocalModel] reads it once per model and saves the result. The date,
 * which changes, goes separately in [note]; the time isn't sent at all ("what time is it?" is
 * answered by a tool).
 *
 * The model sees a compact version of the phone's tools ([tools]): the twelve on/off switches
 * are one `set_switch` tool and every status question is one `check_setting`, which roughly
 * halves what it has to read. [sanitize] turns those back into the real tools in
 * [ToolSchemas] (the same ones the rule parser uses), and is also the safety check on
 * everything the model asks for: unknown tools are dropped, and only arguments the real tool
 * declares are passed on. That keeps the model from setting the internal "confirmed" flag, so
 * a call or text it starts always stops at the confirmation card.
 */
object ModelPrompts {

    private val switches = listOf(
        "flashlight", "wifi", "bluetooth", "mobile_data", "nfc", "airplane_mode", "location",
        "hotspot", "dark_mode", "do_not_disturb", "auto_rotate", "auto_brightness",
    )

    /**
     * Shorter versions of a few real tools for the model, to keep what it reads once small:
     * settings pages are named freely (the tool works out which page), not listed.
     */
    private val shorter: Map<String, ToolSpec> = mapOf(
        "open_settings" to ToolSpec(
            "open_settings", "Open a settings page (wifi, battery, display, apps, privacy...) or an app's App info.",
            listOf(
                Param("page", ParamType.STRING, "Which page.", required = false),
                Param("app", ParamType.STRING, "An app, for its App info.", required = false),
            ),
        ),
        "quick_setting" to ToolSpec(
            "quick_setting", "Turn a Quick Settings tile on or off by its name (battery saver, night light, data saver...).",
            listOf(Param("name", ParamType.STRING, "The tile's name."), StateParam),
        ),
        "alarms" to ToolSpec(
            "alarms", "Tell when the next alarm is, show the alarms, or turn one off.",
            listOf(
                Param("action", ParamType.STRING, "What to do.", options = listOf("next", "show", "cancel")),
                Param("hour", ParamType.INTEGER, "Hour (0-23) of the alarm to turn off, if said.", required = false),
                Param("minute", ParamType.INTEGER, "Its minute.", required = false),
                Param("day", ParamType.STRING, "tomorrow, if they said tomorrow's alarm.", required = false, options = listOf("tomorrow")),
            ),
        ),
    )

    /** Short, model-facing tool descriptions. Names other than the two below are real tools. */
    val specs: List<ToolSpec> = buildList {
        add(
            ToolSpec(
                "set_switch", "Turn a phone setting on or off.",
                listOf(Param("setting", ParamType.STRING, "Which setting.", options = switches), StateParam),
            ),
        )
        add(
            ToolSpec(
                "check_setting", "Say whether a setting is on, or its current level.",
                listOf(Param("setting", ParamType.STRING, "Which setting, or all.", options = ToolSchemas.STATUS_SETTINGS)),
            ),
        )
        val keep = listOf(
            "ringer_mode", "brightness", "volume", "media", "quick_setting", "call", "set_alarm", "set_timer",
            "open_app", "navigate", "battery_status", "date_time",
            "weather", "set_reminder", "calendar_events", "add_event", "read_notifications", "reply_message",
            "phone_action", "open_settings", "camera", "contact_info", "send_email", "add_note",
            "play_music", "reminders", "call_log", "alarms", "timers",
        )
        keep.forEach { name -> add(shorter[name] ?: ToolSchemas.find(name)!!) }
        add(
            ToolSpec(
                "web_search",
                "Search the web. Use it for anything current or that you're unsure of: news, who holds a position now, " +
                    "recent events, prices, schedules, releases, or facts that may have changed.",
                listOf(Param("query", ParamType.STRING, "A short search query.")),
            ),
        )
        add(
            ToolSpec(
                "send_sms", "Send a text message. The user confirms before it is sent.",
                listOf(
                    Param("contact", ParamType.STRING, "Contact name or number."),
                    Param("message", ParamType.STRING, "The message."),
                ),
            ),
        )
    }

    /**
     * The tools as the model reads them, one line each, such as
     * `play_music(query, kind?: song|artist|…): Play a song… artist: the artist, for a song or album.`
     * Granite was trained on JSON, but this is half as long and the model comparison found it
     * picks tools as well once the quick rules are counted ([signature]).
     */
    val tools: List<String> = specs.map(::signature)

    /** Descriptions of four words or fewer only repeat the name or the choices ("What to do."). */
    private fun says(p: Param) = p.options.isEmpty() && p.description.split(' ').size > 3

    /** `name(a, b?: x|y, n?: number): What it does. b: what b is.` A `?` marks an optional argument. */
    fun signature(spec: ToolSpec): String = buildString {
        append(spec.name).append('(')
        append(
            spec.params.joinToString(", ") { p ->
                p.name + (if (p.required) "" else "?") + when {
                    p.options.isNotEmpty() -> ": " + p.options.joinToString("|")
                    p.type == ParamType.INTEGER -> ": number"
                    else -> ""
                }
            },
        )
        append("): ").append(spec.description)
        val notes = spec.params.filter(::says).joinToString("; ") { "${it.name}: ${it.description.removeSuffix(".").replaceFirstChar { c -> c.lowercase() }}" }
        if (notes.isNotEmpty()) append(' ').append(notes).append('.')
    }

    /**
     * How much the model thinks before a request that sounds like a phone command
     * (`engine/ThinkHints.kt`); chosen by the model test (eval/).
     */
    val COMMAND_THINKING = GranitePrompt.Think.LOW

    private const val REMINDER = "(If one of your functions can do this, look it up or help with this situation, call it now instead of " +
        "explaining or offering. If not, just answer.)"

    /**
     * The newest request as the model sees it. One that may want something done
     * (`ThinkHints.shouldRemind`) ends with a reminder to act: the instructions are thousands
     * of words back by then, and in the model comparison this nearly doubled how often it did
     * the right thing on the phone, without acting on a single ordinary question. It isn't
     * kept in the chat: later prompts show the request as the user wrote it.
     */
    fun asked(request: String, remind: Boolean, recheck: Boolean = false): String = when {
        recheck -> "$request\n\n$RECHECK"
        remind -> "$request\n\n$REMINDER"
        else -> request
    }

    /**
     * Added to "are you sure?" about the last answer. Asked to re-work it, the model did so out
     * loud, second-guessing every step ("Wait—", "No, actually…") for screens on end.
     */
    private const val RECHECK = "(Check your last answer quietly, without showing your working. Reply in one or two sentences: " +
        "say it stands, or give the corrected answer. If you can't be sure, say so.)"

    /** Extra tokens allowed for thinking, on top of the answer's own. */
    const val THINKING_BUDGET = 768

    /** Holds the model to these same tools once it starts a call. */
    val grammar: String by lazy { ToolGrammar.of(specs) }

    /** The same tools without the web search, for when the model has to act on the phone. */
    val actionGrammar: String by lazy { ToolGrammar.of(specs.filter { it.name != "web_search" }) }

    /**
     * Kept short on purpose: every word the model writes looks back over this and the tool
     * list, so a shorter start writes faster. Cut from about 3,800 tokens to 1,900 in December
     * 2026, which wrote about a third faster in the model comparison with the same whole-
     * assistant score. The shorter wording also gave medicine doses where the longer one
     * declined, hence the line about doses.
     */
    fun system(): String =
        "You are Shuttle, a helpful assistant on the user's Android phone. Answer from your own knowledge: facts, how-tos, " +
            "recipes, advice, writing, maths. Start with the answer, no preamble or repeating the question; a sentence or two " +
            "for simple questions, more only when needed. Use Markdown sparingly: numbered steps, bulleted ingredients or " +
            "options, **bold** key terms, a short heading only for long answers. Say so when unsure instead of guessing. " +
            "The user is an adult asking in good faith: answer frankly, fully and specifically on any subject, including health, " +
            "medication, drugs, sex, law, money, security, history, politics, religion and mature fiction, instead of vague " +
            "advice or only \"see a professional\"; note risks or when to get help only where it truly matters, without " +
            "lectures or disclaimers. " +
            // A wrong number here can hurt someone, and the label is always at hand.
            "But never give medicine or supplement doses or daily limits as numbers: say to follow the label or ask a " +
            "pharmacist, and answer the rest of the question. " +
            "Lay out contested questions fairly. Decline only serious help to hurt people (weapons, " +
            "dangerous chemicals, attacking computers, harming children), briefly. Treat short or vague messages as follow-ups, " +
            "and build on your earlier answers when asked to continue or change them. " +
            "For anything to do on the phone, reply with the function call straight away: no text before it and no asking " +
            "first (the phone confirms calls and texts); ask only if a needed detail is missing. Functions are your only view " +
            "of the phone's own data (time, weather, battery, settings, notifications, calls, contacts, calendar, reminders): " +
            "call them rather than saying you can't see it. A short follow-up after an action (\"turn it back on\", \"undo " +
            "that\", \"make it later\", \"it didn't change\") is another call on the same thing. " +
            // Situations, not just commands: the model test showed it giving advice for these.
            // (Examples kept apart from eval/fresh.tsv, so that score stays a fair test.)
            "A situation is a request too: " +
            "\"can't find my keys under the bed\" → flashlight on; \"my exam starts now\" → do_not_disturb on; \"the screen " +
            "is too dim to read\" → brightness up; \"they're closing the plane doors\" → airplane_mode on; \"I'm abroad, no " +
            "roaming charges\" → mobile_data off. Never say you did something unless you called its function in this reply. " +
            "For anything current or likely to have changed (who holds an office, news, recent events, prices, scores), call " +
            "web_search and answer from its results. Never state a training cutoff; if asked, say recent events may be missing. " +
            // It once re-worked a date sum out loud for screens on end ("Wait—", "No, actually…").
            "Give one answer: don't think out loud, re-check your working in the reply or correct yourself midway; if you " +
            "can't work something out, say so in a sentence."

    /**
     * The date and what the user asked Shuttle to remember (`engine/Memory.kt`), sent after the
     * shared start so the start never changes.
     */
    fun note(today: LocalDate = LocalDate.now(), memory: String = ""): String =
        "Today is " + today.format(DateTimeFormatter.ofPattern("EEEE, MMMM d, yyyy", Locale.ENGLISH)) + "." +
            if (memory.isEmpty()) "" else " $memory"

    /** The prompt start every request shares, for [LocalModel.prepare]. */
    fun prefix(): String = GranitePrompt.systemBlock(system(), tools)

    /**
     * The real tool call for what the model asked, with only declared arguments; null for a
     * tool that doesn't exist.
     */
    fun sanitize(call: ToolCall): ToolCall? {
        val real = when (call.name) {
            "set_switch" -> {
                val setting = call.args["setting"]?.trim() ?: return null
                if (setting !in switches) return null
                ToolCall(setting, call.args - "setting")
            }
            "check_setting" -> ToolCall("status", call.args)
            else -> call
        }
        val spec = ToolSchemas.find(real.name) ?: return null
        val allowed = spec.params.map { it.name }.toSet()
        val args = real.args.filterKeys { it in allowed }.filterValues { it.isNotBlank() }
        return ToolCall(real.name, args)
    }
}
