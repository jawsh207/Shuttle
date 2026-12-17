package app.shuttle.assistant.engine

/**
 * Every tool Shuttle has, described as data, plus the JSON form a tool-calling model reads.
 *
 * The list here is the single source of truth for names and arguments: the rule parser emits
 * calls that match it, the device tools implement it, and [toJson] turns it into the
 * function-calling format used by most local models and by Needle's `--tools tools.json`
 * (an array of `{name, description, parameters}` with a JSON Schema object for parameters).
 * The JSON is written by hand so this file has no Android or library dependencies.
 */
object ToolSchemas {

    /** What phone_action can do (all through the accessibility service). */
    val PHONE_ACTIONS = listOf("screenshot", "lock", "home", "back", "recents", "notifications", "quick_settings", "power_menu", "split_screen")

    /** Settings the status tool can report on. */
    val STATUS_SETTINGS = listOf(
        "wifi", "bluetooth", "mobile_data", "nfc", "airplane_mode", "location", "hotspot", "dark_mode",
        "do_not_disturb", "ringer_mode", "flashlight", "auto_rotate", "auto_brightness", "brightness", "volume", "all",
    )

    private fun switch(name: String, what: String, note: String = "") =
        ToolSpec(name, "Turn $what on or off.$note", listOf(StateParam))

    val all: List<ToolSpec> = listOf(
        switch("flashlight", "the flashlight"),
        switch("wifi", "Wi-Fi", " Opens the Wi-Fi panel for the user to tap."),
        switch("bluetooth", "Bluetooth", " Asks the user to confirm."),
        switch("mobile_data", "mobile data", " Opens the internet panel for the user to tap."),
        switch("nfc", "NFC", " Opens the NFC panel for the user to tap."),
        switch("airplane_mode", "airplane mode", " Opens its settings page."),
        switch("location", "location services", " Opens its settings page."),
        switch("hotspot", "the Wi-Fi hotspot", " Opens its settings page."),
        switch("dark_mode", "dark theme", " Opens its settings page."),
        switch("do_not_disturb", "Do Not Disturb"),
        switch("auto_rotate", "auto-rotate"),
        switch("auto_brightness", "adaptive brightness"),
        ToolSpec(
            "ringer_mode", "Set the phone's ringer to normal, vibrate or silent.",
            listOf(Param("mode", ParamType.STRING, "Ringer mode.", options = listOf("normal", "vibrate", "silent"))),
        ),
        ToolSpec(
            "brightness", "Set the screen brightness.",
            listOf(Param("level", ParamType.STRING, "A percentage from 0 to 100, or up, down, max or min.")),
        ),
        ToolSpec(
            "volume", "Change the media volume.",
            listOf(
                Param("action", ParamType.STRING, "What to do.", options = listOf("up", "down", "set", "mute", "unmute")),
                Param("percent", ParamType.INTEGER, "Volume from 0 to 100, for action=set.", required = false),
            ),
        ),
        ToolSpec(
            "media", "Control whatever music or video is playing.",
            listOf(Param("action", ParamType.STRING, "What to do.", options = listOf("play", "pause", "next", "previous"))),
        ),
        ToolSpec(
            "call", "Phone a contact or number. The user confirms before it dials.",
            listOf(Param("contact", ParamType.STRING, "A contact name or a phone number.")),
        ),
        ToolSpec(
            "send_sms", "Send a text message. The user confirms before it is sent.",
            listOf(
                Param("contact", ParamType.STRING, "A contact name or a phone number.", required = false),
                Param("message", ParamType.STRING, "The message to send.", required = false),
                Param("text", ParamType.STRING, "Recipient and message together, when they could not be split.", required = false),
            ),
        ),
        ToolSpec(
            "set_alarm", "Set an alarm in the clock app.",
            listOf(
                Param("hour", ParamType.INTEGER, "Hour, 0 to 23."),
                Param("minute", ParamType.INTEGER, "Minute, 0 to 59.", required = false),
                Param("label", ParamType.STRING, "Alarm label.", required = false),
            ),
        ),
        ToolSpec(
            "set_timer", "Start a countdown timer in the clock app.",
            listOf(
                Param("seconds", ParamType.INTEGER, "Length of the timer in seconds."),
                Param("label", ParamType.STRING, "Timer label.", required = false),
            ),
        ),
        ToolSpec(
            "open_app", "Open an installed app by name.",
            listOf(Param("name", ParamType.STRING, "The app's name as shown in the launcher.")),
        ),
        ToolSpec(
            "navigate", "Get directions to a place in the maps app.",
            listOf(Param("destination", ParamType.STRING, "Place name or address.")),
        ),
        ToolSpec(
            "quick_setting",
            "Turn a Quick Settings tile on or off, or tap it, by the name shown on it (battery saver, night light, " +
                "extra dim, data saver, screen record and so on). Needs phone control turned on.",
            listOf(Param("name", ParamType.STRING, "The tile's name."), StateParam),
        ),
        ToolSpec(
            "set_reminder", "Remind the user of something at a time, with a notification.",
            listOf(
                Param("text", ParamType.STRING, "What to remind them of."),
                Param("when", ParamType.STRING, "When, as said: in 20 minutes, at 6pm, tomorrow at 9."),
            ),
        ),
        ToolSpec(
            "calendar_events", "Tell what's on the calendar for a day, or the coming week.",
            listOf(Param("day", ParamType.STRING, "Today, tomorrow, a weekday, a date, or week.", required = false)),
        ),
        ToolSpec(
            "add_event", "Add an event to the calendar app; the user saves it there.",
            listOf(
                Param("title", ParamType.STRING, "What the event is."),
                Param("when", ParamType.STRING, "Day and time, as said: Friday at 3, tomorrow.", required = false),
            ),
        ),
        ToolSpec(
            "read_notifications", "Read out recent notifications and messages, optionally only from one app or person.",
            listOf(Param("from", ParamType.STRING, "An app or person to read from.", required = false)),
        ),
        ToolSpec(
            "reply_message", "Reply to a message notification, through the app it came from. The user confirms first.",
            listOf(
                Param("contact", ParamType.STRING, "Who to reply to; empty for the latest message.", required = false),
                Param("message", ParamType.STRING, "The reply."),
            ),
        ),
        ToolSpec(
            "phone_action", "Take a screenshot, lock the phone, or go home, back, to recent apps, the notifications or the power menu.",
            listOf(Param("action", ParamType.STRING, "Which action.", options = PHONE_ACTIONS)),
        ),
        ToolSpec(
            "weather", "Tell the weather now, for a day, or for the week, here or in a named place.",
            listOf(
                Param("place", ParamType.STRING, "A city or place; empty for where the phone is.", required = false),
                Param("day", ParamType.STRING, "Today, tomorrow, a weekday, a date, or week.", required = false),
            ),
        ),
        ToolSpec(
            "open_settings", "Open a settings page, or an app's App info page.",
            listOf(
                Param("page", ParamType.STRING, "Which page.", required = false, options = SettingsPages.keys),
                Param("app", ParamType.STRING, "An app, for its App info page.", required = false),
            ),
        ),
        ToolSpec(
            "camera", "Open the camera to take a photo, a selfie, or a video.",
            listOf(Param("mode", ParamType.STRING, "What to take.", options = listOf("photo", "selfie", "video"))),
        ),
        ToolSpec(
            "contact_info", "Tell a contact's phone number, email, address or birthday.",
            listOf(
                Param("contact", ParamType.STRING, "The contact's name."),
                Param("field", ParamType.STRING, "What to tell.", required = false, options = listOf("phone", "email", "address", "birthday", "all")),
            ),
        ),
        ToolSpec(
            "send_email", "Start an email in the email app; the user sends it there.",
            listOf(
                Param("contact", ParamType.STRING, "A contact name or email address."),
                Param("subject", ParamType.STRING, "The subject.", required = false),
                Param("message", ParamType.STRING, "The body.", required = false),
            ),
        ),
        ToolSpec(
            "add_note", "Save a note or list item in the notes app.",
            listOf(Param("text", ParamType.STRING, "The note.")),
        ),
        ToolSpec(
            "play_music", "Play a song, artist, album, playlist or genre in the music app.",
            listOf(
                Param("query", ParamType.STRING, "What to play."),
                Param("kind", ParamType.STRING, "What it is.", required = false, options = listOf("song", "artist", "album", "playlist", "genre", "any")),
                Param("artist", ParamType.STRING, "The artist, for a song or album.", required = false),
                Param("app", ParamType.STRING, "A music app to play it in.", required = false),
            ),
        ),
        ToolSpec(
            "alarms", "Tell when the next alarm is, show the alarms, or turn one off.",
            listOf(
                Param("action", ParamType.STRING, "What to do.", options = listOf("next", "show", "cancel")),
                Param("hour", ParamType.INTEGER, "The alarm's hour (0-23), to turn off a particular one.", required = false),
                Param("minute", ParamType.INTEGER, "Its minute.", required = false),
                Param("day", ParamType.STRING, "tomorrow, to turn off the next alarm only if it's tomorrow's.", required = false, options = listOf("tomorrow")),
                Param("ambiguous", ParamType.STRING, "true when am or pm wasn't said.", required = false, options = listOf("true", "false")),
            ),
        ),
        ToolSpec(
            "timers", "Tell how long is left on a timer, or show or cancel the timers.",
            listOf(Param("action", ParamType.STRING, "What to do.", options = listOf("check", "show", "cancel"))),
        ),
        ToolSpec(
            "reminders", "List the reminders, or cancel one or all of them.",
            listOf(
                Param("action", ParamType.STRING, "What to do.", options = listOf("list", "cancel")),
                Param("which", ParamType.STRING, "Words from the reminder to cancel, or all.", required = false),
            ),
        ),
        ToolSpec(
            "call_log", "Tell who called: missed or recent calls.",
            listOf(Param("filter", ParamType.STRING, "Which calls.", required = false, options = listOf("missed", "recent"))),
        ),
        ToolSpec("call_back", "Call back the last person who called. The user confirms first."),
        ToolSpec(
            "remember", "Remember a fact about the user for later.",
            listOf(Param("fact", ParamType.STRING, "What to remember.")),
        ),
        ToolSpec(
            "forget", "Forget something remembered, or everything.",
            listOf(Param("what", ParamType.STRING, "Words from what to forget, or all.")),
        ),
        ToolSpec("recall", "Say what Shuttle remembers about the user."),
        ToolSpec("battery_status", "Report the battery level and whether the phone is charging."),
        ToolSpec(
            "web_search", "Search the web and read the top results.",
            listOf(Param("query", ParamType.STRING, "What to search for.")),
        ),
        ToolSpec(
            "status", "Tell whether a setting is on, or its current level. Offers to switch it.",
            listOf(Param("setting", ParamType.STRING, "Which setting, or all for a summary.", options = STATUS_SETTINGS)),
        ),
        ToolSpec(
            "date_time", "Tell the current time or date.",
            listOf(Param("what", ParamType.STRING, "Which one.", options = listOf("time", "date"))),
        ),
    )

    fun find(name: String): ToolSpec? = all.firstOrNull { it.name == name }

    /** The tool list as a JSON array in the common function-calling format. */
    fun toJson(specs: List<ToolSpec> = all): String =
        specs.joinToString(separator = ",\n", prefix = "[\n", postfix = "\n]\n") { "  " + toolJson(it) }

    /** One tool as a single-line JSON object: `{"name": …, "description": …, "parameters": …}`. */
    fun toolJson(spec: ToolSpec): String = buildString {
        append("{\"name\": ").append(quote(spec.name))
        append(", \"description\": ").append(quote(spec.description))
        append(", \"parameters\": {\"type\": \"object\", \"properties\": {")
        spec.params.forEachIndexed { j, p ->
            if (j > 0) append(", ")
            append(quote(p.name)).append(": {\"type\": ").append(quote(p.type.json))
            append(", \"description\": ").append(quote(p.description))
            if (p.options.isNotEmpty()) {
                append(", \"enum\": [").append(p.options.joinToString(", ") { quote(it) }).append("]")
            }
            append("}")
        }
        append("}, \"required\": [")
        append(spec.params.filter { it.required }.joinToString(", ") { quote(it.name) })
        append("]}}")
    }

    private fun quote(s: String): String = buildString {
        append('"')
        for (c in s) when (c) {
            '"' -> append("\\\"")
            '\\' -> append("\\\\")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> if (c < ' ') append("\\u%04x".format(c.code)) else append(c)
        }
        append('"')
    }
}
