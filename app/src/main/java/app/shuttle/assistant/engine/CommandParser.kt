package app.shuttle.assistant.engine

/**
 * The fast path: turns everyday phrasings into [ToolCall]s with plain pattern rules, no model.
 *
 * It answers instantly, works with nothing downloaded, and behaves the same way every time,
 * so the things people say most ("flashlight on", "call Mom", "wake me up at 7") never depend
 * on a model getting them right. People say the same thing many ways ("kill the wifi", "shut
 * off wifi", "wifi off"), and speech recognisers add "um"s and "please"s, so each command has
 * several patterns and polite or filler words are trimmed first. Anything it doesn't
 * recognise returns null and goes to the model (once there is one).
 *
 * Rules are tried in order and each must match the whole command, so "start a timer for 5
 * minutes" is a timer, not "open app 'a timer…'", and "turn on wifi hotspot" is the hotspot,
 * not Wi-Fi. Names and message text keep the user's capitalisation, and message rules see the
 * words exactly as said, so "text Sam saying thanks" doesn't lose its "thanks" to filler
 * trimming.
 *
 * [parseAll] also splits "turn off wifi and bluetooth" or "set an alarm for 7 and a timer for
 * 10 minutes" into one call each, but only when every part is understood.
 */
object CommandParser {

    private val IC = setOf(RegexOption.IGNORE_CASE)

    /** [verbatim] rules (texts) match the command with only leading filler removed. */
    private class Rule(pattern: String, val verbatim: Boolean = false, val build: (MatchResult) -> ToolCall?) {
        val regex = Regex(pattern, IC)
    }

    /** One command, or null if it isn't one the fast path knows. */
    fun parse(input: String): ToolCall? {
        val text = normalize(input)
        if (text.isEmpty()) return null
        val asSaid = trimLead(input)
        // Speech recognisers put commas where people pause ("set a timer for, five minutes").
        val noCommas = text.replace(Regex("\\s*,\\s*"), " ")
        for (rule in rules) {
            val m = (if (rule.verbatim) rule.regex.matchEntire(asSaid) else null)
                ?: rule.regex.matchEntire(text)
                ?: (if (noCommas != text) rule.regex.matchEntire(noCommas) else null)
                ?: continue
            rule.build(m)?.let { return it }
        }
        return null
    }

    /**
     * Words that are phone commands on their own but, right after the model has answered,
     * almost always mean "carry on with that answer": "continue" after a reply that stopped
     * short shouldn't start the music. The assistant sends these to the model in that case.
     */
    private val followUps = setOf(
        "continue", "go on", "keep going", "next", "go back", "previous", "again", "more", "skip", "resume",
    )

    fun isFollowUp(input: String): Boolean = normalize(input).lowercase() in followUps

    private val joiners = Regex("\\s*,?\\s+(?:and then|and also|and|then|also|plus)\\s+|\\s*[,;]\\s*", IC)

    /**
     * One or more commands. A whole-sentence match always wins (so "text Sam saying hi and
     * bye" stays one text). Otherwise the sentence is split on "and"/"then"/commas, and a part
     * missing its verb borrows it from the part before ("turn off wifi and bluetooth"). If any
     * part isn't understood, nothing is returned, rather than doing only half of what was said.
     */
    fun parseAll(input: String): List<ToolCall> {
        val parts = normalize(input).split(joiners).map { it.trim() }.filter { it.isNotEmpty() }
        // "I need to leave in 25 minutes, let me know": a reminder of the first part, at its
        // time. Checked first, or "call mom at 6, remind me" would call "mom at 6, remind me".
        if (parts.size == 2 && askToBeTold.matches(parts[1])) {
            Regex("^(?:i\\s+(?:need|have|want)\\s+to|i've\\s+got\\s+to|i\\s+gotta|i\\s+must)?\\s*(.+?)\\s+((?:in|at|by)\\s+.+)$", IC).matchEntire(parts[0])?.let { m ->
                reminder(m.groupValues[1], m.groupValues[2])?.let { return listOf(it) }
            }
        }
        parse(input)?.let { return listOf(it) }
        dndFor(normalize(input))?.let { return it }
        // A situation ("it's pitch black in here") or loose wording: the plain command it means.
        Situations.command(normalize(input))?.let { cmd -> (parse(cmd)?.let { listOf(it) } ?: dndFor(normalize(cmd)))?.let { return it } }
        // "I'm tired please turn airplane mode on": a remark, then the request, with no comma.
        Regex("^(.+?)\\s+(?:so\\s+|and\\s+)?(?:please|can\\s+you|could\\s+you|would\\s+you)\\s+(.+)$", IC).matchEntire(normalize(input))?.let { m ->
            if (remark.containsMatchIn(m.groupValues[1]) && parse(m.groupValues[1]) == null) parse(m.groupValues[2])?.let { return listOf(it) }
        }
        if (parts.size < 2 || parts.size > 4) return emptyList()
        // "It's way too bright in here, make the screen dark": a remark, then the request.
        if (parts.size == 2 && remark.containsMatchIn(parts[0]) && parse(parts[0]) == null) {
            parse(parts[1])?.let { return listOf(it) }
        }
        // "Set a timer for 5 minutes, the kids ate already": the request, then a remark.
        if (parts.size == 2 && remark.containsMatchIn(parts[1]) && parse(parts[1]) == null) {
            parse(parts[0])?.let { return listOf(it) }
        }
        val calls = mutableListOf<ToolCall>()
        for (part in parts) {
            // A comma inside one request ("set a timer, 10 minutes, for the pasta"): read it whole.
            val call = parse(part) ?: calls.lastOrNull()?.let { borrowVerb(it, part) }
                ?: return listOfNotNull(parse(parts.joinToString(" ")))
            calls += call
        }
        return calls
    }

    private val askToBeTold = Regex("(?:please\\s+)?(?:let\\s+me\\s+know|remind\\s+me|tell\\s+me|ping\\s+me|alert\\s+me|give\\s+me\\s+a\\s+heads\\s+up)", IC)

    // Something said before (or after) the request, about the speaker or what's around them.
    private val remark = Regex(
        "^(?:it's|its|it\\s+is|i'm|im|i\\s+am|i\\s+had|i've|i\\s+have|i\\s+just|i\\s+was|i\\s+feel|i\\s+think|we're|we\\s+are|we\\s+had|we've|" +
            "my|our|the|this|that's|there's|there\\s+is|he's|she's|they're|ugh|wow|man|ok|okay|alright|thanks|so)\\b",
        IC,
    )

    /**
     * "Do not disturb for an hour", "DND until 3": Android lets an app turn Do Not Disturb on but
     * not for a while, so it's turned on with a reminder to turn it off.
     */
    private fun dndFor(s: String): List<ToolCall>? {
        val m = Regex("^(?:(?:turn\\s+on|put\\s+on|switch\\s+on|enable|start|set)\\s+)?(?:do\\s+not\\s+disturb|dnd)(?:\\s+mode)?(?:\\s+on)?\\s+(?:for\\s+(.+)|until\\s+(.+)|till\\s+(.+))$", IC)
            .matchEntire(s) ?: return null
        val `when` = m.groupValues[1].takeIf { it.isNotBlank() }?.let { "in $it" } ?: "at ${m.groupValues[2].ifBlank { m.groupValues[3] }}"
        val reminder = reminder("turn off Do Not Disturb", `when`) ?: return null
        return listOf(switchCall("do_not_disturb", "on"), reminder)
    }

    private fun borrowVerb(previous: ToolCall, part: String): ToolCall? {
        previous.args["state"]?.let { state ->
            val verb = if (state == "toggle") "toggle" else "turn $state"
            return parse("$verb $part")
        }
        return parse("set $part")
    }

    // --- Clean-up -------------------------------------------------------------------------

    private val leadingFillers = Regex(
        "^(?:(?:hey|ok|okay|hi|yo)\\s+shuttle|shuttle|um+|uh+|erm|hmm+|so|okay so|ok so|alright|all right|" +
            "oh|hey|yo|actually|maybe|quickly|kindly|just|please|" +
            "can you please|could you please|would you please|will you please|please could you|" +
            "can you|could you|would you|will you|would you mind|do you mind|can i get you to|" +
            "i want you to|i'd like you to|i need you to|i wanna|i want to|i'd like to|i would like to|" +
            "i need to|i have to|i gotta|let's|lets|let me(?!\\s+know)|go ahead and|try to|help me)[,\\s]+",
        IC,
    )
    private val trailingFillers = Regex(
        "[,\\s]+(?:please|for me|now|right now|at the moment|currently|thanks|thank you|thanks a lot|real quick|quickly|asap|" +
            "if you can|if you could|if you don't mind|would you|could you|will you|okay|ok|already)$",
        IC,
    )

    /** Only leading filler removed: how message rules see the command. */
    private fun trimLead(input: String): String {
        var s = input.trim().replace('’', '\'').replace(Regex("\\s+"), " ")
        while (true) {
            val next = s.replace(leadingFillers, "")
            if (next == s) return s
            s = next
        }
    }

    private const val NUMBER_WORD = "(?:twenty|thirty|forty|fifty|sixty|seventy|eighty|ninety)(?:[\\s-](?:one|two|three|four|five|six|seven|eight|nine))?|" +
        "ten|eleven|twelve|thirteen|fourteen|fifteen|sixteen|seventeen|eighteen|nineteen|one|two|three|four|five|six|seven|eight|nine|zero"

    /** "fifty percent" → "50 percent", for brightness and volume. "a hundred percent" too. */
    private val percentWords = Regex("\\b($NUMBER_WORD|(?:a|one) hundred)\\s+percent\\b", IC)

    /** Trims punctuation and polite filler, and spells feature names one way ("wifi"). */
    fun normalize(input: String): String {
        var s = input.trim()
            .replace('’', '\'')
            .replace(Regex("\\bwi[\\s-]?fi\\b", IC), "wifi")
            .replace(Regex("\\bflash\\s+light\\b", IC), "flashlight")
            .replace(Regex("\\bblue\\s+tooth\\b", IC), "bluetooth")
            .replace(Regex("\\bd\\s?n\\s?d\\b", IC), "dnd")
            .replace(Regex("\\bn\\s?f\\s?c\\b", IC), "nfc")
            .replace(Regex("\\bauto\\s+rotate\\b", IC), "auto-rotate")
            .replace(percentWords) { m -> Quantities.wordsToDigits(m.groupValues[1]).replace(" ", "") + " percent" }
            // "at half five": half past, as said in Britain.
            .replace(Regex("\\b(at|by|until|till|for|past)\\s+half\\s+($NUMBER_WORD|\\d{1,2})\\b(?!\\s+(?:an?\\s+)?(?:hour|minute))", IC)) { m ->
                "${m.groupValues[1]} ${Quantities.wordsToDigits(m.groupValues[2])}:30"
            }
            // Hesitations anywhere, and "like"/"you know" set off by commas.
            .replace(Regex(",?\\s*\\b(?:um+|uh+|uhm|erm)\\b,?", IC), " ")
            .replace(Regex(",\\s*(?:like|you know|i mean|sort of|kind of)\\s*,", IC), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .trimEnd('.', '!', '?', ' ')
        while (true) {
            val next = s.replace(leadingFillers, "").replace(trailingFillers, "").trimEnd('.', '!', '?', ',', ' ')
            if (next == s) break
            s = next
        }
        return s.trim()
    }

    // --- Building blocks ------------------------------------------------------------------

    /** "the", "my", "my phone's", "the phone's" before a feature name. */
    private const val ART = "(?:(?:the|my|your)\\s+)?(?:phone'?s\\s+)?"

    private const val ON_VERBS = "turn on|switch on|flip on|put on|power on|enable|activate|start|start up|fire up"
    private const val OFF_VERBS = "turn off|switch off|flip off|shut off|shut down|power off|kill|cut|cut off|disable|deactivate|stop|end"
    private const val SPLIT_VERBS = "turn|switch|flip|put|power|get|shut|set"

    private fun switchCall(tool: String, state: String) = ToolCall(tool, mapOf("state" to state))

    /** All the ways to switch a feature: "turn on X", "kill the X", "X off", "toggle X"… */
    private fun switchRules(
        tool: String,
        aliases: String,
        aloneToggles: Boolean = false,
        call: (String) -> ToolCall = { state -> switchCall(tool, state) },
    ): List<Rule> {
        val a = "$ART(?:$aliases)(?:\\s+mode)?"
        return buildList {
            add(Rule("(?:$ON_VERBS)\\s+$a") { call("on") })
            add(Rule("(?:$OFF_VERBS)\\s+$a") { call("off") })
            add(Rule("(?:$SPLIT_VERBS)\\s+$a\\s+(?:back\\s+)?on") { call("on") })
            add(Rule("(?:$SPLIT_VERBS)\\s+$a\\s+(?:back\\s+)?(?:off|down)") { call("off") })
            add(Rule("$a\\s+(?:back\\s+)?(on|off)") { call(it.groupValues[1].lowercase()) })
            add(Rule("(?:toggle|flip)\\s+$a") { call("toggle") })
            if (aloneToggles) add(Rule(a) { call("toggle") })
        }
    }

    private fun tileCall(name: String, state: String) = ToolCall("quick_setting", mapOf("name" to name, "state" to state))

    /**
     * Quick Settings tiles with no switch of their own, by what people call them. Keys are the
     * names in [QuickTileNames.known].
     */
    private val TILE_ALIASES: Map<String, String> = linkedMapOf(
        "Battery Saver" to "battery saver|battery saving|power saver|power saving|low power|battery saver mode",
        "Night Light" to "night light|nightlight|night shift|blue light filter|eye comfort",
        "Extra dim" to "extra dim|extra dark|extra dimming",
        "Data Saver" to "data saver|data saving",
        "Color inversion" to "colou?r inversion|invert(?:ed)? colou?rs",
        "Color correction" to "colou?r correction|gr[ae]yscale",
        "Bedtime mode" to "bedtime",
        "Screen record" to "screen record|screen recording|screen recorder",
        "Live Caption" to "live captions?",
        "One-handed mode" to "one[- ]?handed|one hand",
        "Camera access" to "camera access",
        "Microphone access" to "mic access|microphone access",
        "Screen cast" to "screen cast|screencast|casting|screen mirroring|cast",
        "Work apps" to "work apps|work profile",
        "Quick Share" to "quick share|nearby share",
    )

    /** "turn on the X tile", "X in quick settings off", "tap the X tile": any tile by name. */
    private fun tileRules(): List<Rule> = buildList {
        val tail = "(?:\\s+(?:tile|quick setting|quick settings tile|toggle)|\\s+(?:in|from|on)\\s+(?:the\\s+)?quick\\s+settings?)"
        val name = "(?:the\\s+)?(.+?)$tail"
        add(Rule("(?:$ON_VERBS)\\s+$name") { tileCall(it.groupValues[1], "on") })
        add(Rule("(?:$OFF_VERBS)\\s+$name") { tileCall(it.groupValues[1], "off") })
        add(Rule("(?:$SPLIT_VERBS)\\s+$name\\s+(on|off)") { tileCall(it.groupValues[1], it.groupValues[2].lowercase()) })
        add(Rule("$name\\s+(on|off)") { tileCall(it.groupValues[1], it.groupValues[2].lowercase()) })
        add(Rule("(?:toggle|flip|tap|press|hit|click)\\s+(?:on\\s+)?$name") { tileCall(it.groupValues[1], "toggle") })
    }

    /**
     * What people call each switchable feature. Shared by the switch rules and the status
     * rules, so "kill the wifi" and "is the wifi on?" always agree on what "wifi" means.
     * Hotspot comes first so "wifi hotspot" is the hotspot.
     */
    private val ALIASES: Map<String, String> = linkedMapOf(
        "hotspot" to "hotspot|wifi hotspot|mobile hotspot|personal hotspot|tethering",
        "flashlight" to "flashlight|torch|flash|light|lights|torch light",
        "wifi" to "wifi|wireless|wlan|wifi connection",
        "bluetooth" to "bluetooth|bt",
        "mobile_data" to "mobile data|cellular data|cell data|cellular|data|mobile network|internet|mobile internet",
        "nfc" to "nfc|tap to pay|contactless",
        "airplane_mode" to "airplane|aeroplane|flight|plane",
        "location" to "location|location services|gps|location tracking",
        "dark_mode" to "dark|dark theme|night|dark display",
        "do_not_disturb" to "do not disturb|dnd|focus|quiet|quiet hours|focus time",
        "auto_rotate" to "auto-rotate|auto[- ]?rotation|screen rotation|rotation|rotate|screen rotate",
        "auto_brightness" to "auto[- ]?brightness|adaptive brightness|automatic brightness",
    )

    private fun status(setting: String) = ToolCall("status", mapOf("setting" to setting))

    /** "is wifi on?", "do I have bluetooth on?", "check location", "am I on wifi?" */
    private fun statusRules(): List<Rule> = buildList {
        for ((tool, aliases) in ALIASES) {
            val a = "$ART(?:$aliases)(?:\\s+mode)?"
            val state = "(?:\\s+(?:actually\\s+|really\\s+|currently\\s+)?(?:on|off|enabled|disabled|active|turned on|turned off|switched on|switched off|working|still on|on right now|on now))?"
            add(Rule("(?:is|are)\\s+$a$state") { status(tool) })
            add(Rule("(?:do|have)\\s+i\\s+(?:got\\s+|have\\s+)?$a\\s+(?:on|turned on|enabled|switched on)") { status(tool) })
            add(Rule("(?:check|what's|whats|what is)\\s+(?:the\\s+)?(?:status of\\s+)?$a(?:\\s+status)?|$a\\s+status") { status(tool) })
            add(Rule("am\\s+i\\s+(?:on|using|in|connected to)\\s+$a") { status(tool) })
        }
    }

    /**
     * Requests that describe the situation instead of the setting ("I'm about to board my
     * flight", "share my internet with my laptop", "stop the screen spinning"). The model
     * test (eval/) found the model often answers these with advice instead of acting, so
     * the common ones are handled here, instantly.
     */
    private fun intentRules(): List<Rule> = buildList {
        val screen = "(?:the\\s+)?(?:screen|phone|display|it)"
        add(Rule("(?:make|turn|switch|set|put|change)\\s+$screen\\s+(?:go\\s+|to\\s+|over\\s+to\\s+|into\\s+)?(?:the\\s+)?(dark|light)(?:\\s+(?:themed|theme|mode|look|colou?rs?))?") {
            switchCall("dark_mode", if (it.groupValues[1].lowercase() == "dark") "on" else "off")
        })
        add(Rule("(?:i\\s+(?:need|want)\\s+to\\s+)?see\\s+(?:under|behind|inside|in|into)\\s+.+|(?:i\\s+need|give\\s+me)\\s+(?:some\\s+)?light|it's\\s+(?:too\\s+|so\\s+)?dark\\s+(?:in\\s+)?here|i\\s+can't\\s+see(?:\\s+anything)?(?:\\s+in\\s+here)?") {
            switchCall("flashlight", "on")
        })
        add(Rule("(?:i'm\\s+|i\\s+am\\s+|we're\\s+|we\\s+are\\s+)?(?:about\\s+to\\s+|getting\\s+ready\\s+to\\s+)?(?:board|boarding|get\\s+on|getting\\s+on|take\\s+off|taking\\s+off)\\s+(?:my\\s+|our\\s+|a\\s+|the\\s+)?(?:flight|plane)") {
            switchCall("airplane_mode", "on")
        })
        add(Rule("(?:we\\s+|i\\s+|we've\\s+|i've\\s+|just\\s+)?(?:just\\s+)?landed(?:[,\\s].*)?") { switchCall("airplane_mode", "off") })
        // Said as a whole, so "I'm off the plane and starving" or a story about a flight isn't it.
        // The model tends to hear "plane" and turn airplane mode on.
        add(Rule("(?:(?:i'm|i\\s+am|we're|we\\s+are)\\s+)?(?:just\\s+|finally\\s+)?(?:got\\s+)?(?:off|out\\s+of)\\s+(?:the|my|our)\\s+(?:plane|flight)|(?:the|my|our)\\s+(?:plane|flight)(?:\\s+has|'s)?\\s+(?:just\\s+)?landed") {
            switchCall("airplane_mode", "off")
        })
        add(Rule("stop\\s+$screen\\s+from\\s+(?:spinning|rotating|flipping|turning)(?:\\s+(?:the\\s+)?screen)?(?:\\s+around)?|stop\\s+(?:the\\s+)?screen\\s+(?:from\\s+)?(?:spinning|rotating|flipping)(?:\\s+around)?|(?:lock|keep)\\s+(?:the\\s+)?screen\\s+(?:upright|in\\s+portrait|from\\s+rotating)") {
            switchCall("auto_rotate", "off")
        })
        add(Rule("(?:don't|do\\s+not)\\s+let\\s+(?:anyone|anybody|people|anything)\\s+(?:disturb|bother|interrupt)\\s+me(?:\\s+.*)?|i\\s+(?:don't|do\\s+not)\\s+want\\s+to\\s+be\\s+(?:disturbed|bothered|interrupted)(?:\\s+.*)?|hold\\s+(?:all\\s+)?(?:my\\s+)?(?:calls|notifications)") {
            switchCall("do_not_disturb", "on")
        })
        add(Rule("(?:let|allow)\\s+(?:my\\s+)?(?:notifications|calls|alerts)\\s+(?:through|in)(?:\\s+again)?") { switchCall("do_not_disturb", "off") })
        add(Rule("share\\s+(?:my\\s+|the\\s+)?(?:internet|connection|data|wifi)(?:\\s+with\\s+.+)?|(?:get|let)\\s+my\\s+(?:laptop|computer|tablet|ipad|pc)\\s+(?:online|on\\s+the\\s+internet|connected)") {
            switchCall("hotspot", "on")
        })
        add(Rule("i\\s+(?:don't|do\\s+not)\\s+want\\s+(?:apps|anyone|anybody|people)\\s+(?:knowing|to\\s+know|seeing|tracking)\\s+where\\s+i\\s+am|stop\\s+(?:tracking|sharing)\\s+my\\s+location|stop\\s+(?:apps\\s+)?(?:from\\s+)?tracking\\s+me") {
            switchCall("location", "off")
        })
        add(Rule("connect\\s+(?:me\\s+)?to\\s+(?:the\\s+)?wifi") { switchCall("wifi", "on") })
        add(Rule("(?:get|go)\\s+(?:me\\s+)?off\\s+(?:the\\s+)?wifi(?:[,\\s].*)?|disconnect\\s+(?:me\\s+)?from\\s+(?:the\\s+)?wifi(?:[,\\s].*)?") { switchCall("wifi", "off") })
        add(Rule("(?:stop|quit)\\s+using\\s+(?:cellular|mobile)(?:\\s+data)?|(?:save\\s+(?:my\\s+)?data,?\\s+)(?:stop|quit)\\s+using\\s+(?:cellular|mobile)(?:\\s+data)?") { switchCall("mobile_data", "off") })
        // Android doesn't let apps pair a device; turning Bluetooth on is the part it allows.
        add(Rule("(?:pair|connect)\\s+(?:to\\s+)?(?:my\\s+|the\\s+)?(?:headphones|earbuds|earphones|headset|bluetooth\\s+speaker|airpods|buds)") { switchCall("bluetooth", "on") })
        add(Rule("let\\s+(?:the\\s+)?(?:phone|it)\\s+(?:pick|choose|set|decide|handle|adjust)\\s+(?:the\\s+)?brightness(?:\\s+.*)?") { switchCall("auto_brightness", "on") })
        add(Rule("silence\\s+everything|(?:i'm|i\\s+am|we're)\\s+in\\s+(?:a\\s+|the\\s+)?(?:library|meeting|class|church|movie|cinema|theater|theatre)(?:[,\\s].*)?") { ringer("silent") })
        add(Rule("make\\s+$screen\\s+half\\s+as\\s+bright") { brightness("50") })
        add(Rule("(?:turn\\s+|set\\s+|put\\s+)?(?:the\\s+)?(?:screen\\s+)?brightness\\s+(all\\s+the\\s+way\\s+up|all\\s+the\\s+way\\s+down|up\\s+all\\s+the\\s+way|down\\s+all\\s+the\\s+way)") { brightness(level(it.groupValues[1])) })
        add(Rule("pause\\s+(?:whatever's|whatever\\s+is|what's|what\\s+is)\\s+playing") { media("pause") })
        add(Rule("go\\s+back\\s+to\\s+(?:the\\s+)?(?:previous|last)\\s+(?:track|song)|(?:the\\s+)?previous\\s+(?:track|song)") { media("previous") })
        // Other ways of asking for things the rules below already understand: reworded and
        // handed to them.
        add(Rule("(?:i\\s+need|i\\s+want|get\\s+me|give\\s+me)\\s+an?\\s+alarm\\s+(.+)") { parse("set an alarm ${it.groupValues[1]}") })
        // "Be up by half past five", "don't let me sleep past 8" ("I have to" is already trimmed).
        add(Rule("(?:i've\\s+got\\s+to\\s+|i\\s+must\\s+)?(?:be\\s+up|be\\s+awake|wake\\s+up|get\\s+up)\\s+(?:by|at|before)\\s+(.+)|(?:don't|do\\s+not)\\s+let\\s+me\\s+(?:sleep(?:\\s+in)?|oversleep)\\s+(?:past|after|later\\s+than)\\s+(.+)") { m ->
            alarm(m.groupValues[1].ifBlank { m.groupValues[2] })
        })
        add(Rule("(?:set|start)\\s+(?:something|it|one)\\s+to\\s+(?:go\\s+off|ring|beep|buzz)\\s+in\\s+(.+)|(?:beep|buzz)\\s+(?:me\\s+)?in\\s+(.+)") { m ->
            Quantities.parseDuration(m.groupValues[1].ifBlank { m.groupValues[2] })?.let { timer("$it seconds") }
        })
        add(Rule("time\\s+(?:my|the)\\s+.+?\\s+for\\s+(.+)") { parse("set a timer for ${it.groupValues[1]}") })
        add(Rule("(?:don't|do\\s+not)\\s+let\\s+me\\s+forget\\s+(?:to\\s+|about\\s+)?(.+)", verbatim = true) { parse("remind me to ${it.groupValues[1]}") })
        add(Rule("make\\s+sure\\s+(?:that\\s+)?i\\s+(?:remember|don't\\s+forget)\\s+(?:to\\s+|about\\s+)?(.+)", verbatim = true) { parse("remind me to ${it.groupValues[1]}") })
        add(Rule("do\\s+i\\s+have\\s+(?:anything|something|any\\s+plans|plans|any\\s+meetings|meetings|any\\s+events|events)(?:\\s+(?:planned|scheduled|on))?\\s*(.*)") {
            parse("what's on my calendar ${it.groupValues[1]}".trim())
        })
        // "Put on Taylor Swift" is music; "put on airplane mode" isn't (the switch rules have it).
        add(Rule("put\\s+on\\s+(?:some\\s+)?(.+)|(?:throw|stick|chuck)\\s+on\\s+some\\s+(.+)|(?:put|throw|stick|chuck)\\s+some\\s+(.+?)\\s+on") { m ->
            val what = m.groupValues.drop(1).first { it.isNotBlank() }
            if (Regex("\\b(mode|lights?|clothes|shoes|jacket|coat|alarm|timer|reminder|wifi|bluetooth|data|hotspot|location|dnd|disturb|saver|vibrate|silent|speaker|flashlight|torch)\\b", IC).containsMatchIn(what)) null
            else parse("play $what")
        })
    }

    private fun media(action: String) = ToolCall("media", mapOf("action" to action))
    private fun volume(action: String, percent: String? = null) =
        ToolCall("volume", buildMap { put("action", action); percent?.let { put("percent", it) } })
    private fun brightness(level: String) = ToolCall("brightness", mapOf("level" to level))
    private fun ringer(mode: String) = ToolCall("ringer_mode", mapOf("mode" to mode))

    private fun level(word: String): String = when (word.lowercase().trim()) {
        "max", "maximum", "full", "highest", "all the way up", "up all the way" -> "max"
        "min", "minimum", "lowest", "all the way down", "down all the way" -> "min"
        "half", "halfway", "medium", "middle" -> "50"
        else -> word
    }

    private val alarmLabel = Regex("\\s+(?:labeled|labelled|called|named|that\\s+says|saying)\\s+(.+)$", IC)

    /** "7:30", or "5 pm labeled pick up kids" (the label goes on the alarm). */
    private fun alarm(timeText: String): ToolCall? {
        val label = alarmLabel.find(timeText)?.groupValues?.get(1)?.trim()
        val clock = Quantities.parseClock(if (label != null) timeText.replace(alarmLabel, "") else timeText) ?: return null
        return ToolCall(
            "set_alarm",
            buildMap {
                put("hour", clock.hour.toString())
                put("minute", clock.minute.toString())
                if (!clock.meridiemGiven) put("ambiguous", "true")
                label?.takeIf { it.isNotEmpty() }?.let { put("label", it) }
            },
        )
    }

    /** A timer from a duration; a bare number ("timer for 5") means minutes. */
    private fun timer(durationText: String): ToolCall? {
        val seconds = Quantities.parseDuration(durationText)
            ?: Quantities.wordsToDigits(durationText.trim()).toIntOrNull()?.takeIf { it in 1..999 }?.let { it * 60 }
            ?: return null
        return ToolCall("set_timer", mapOf("seconds" to seconds.toString()))
    }

    /**
     * "my mom" → "mom", "Sam's cell" → "Sam", "Jo on her mobile" → "Jo", "Sam back" → "Sam":
     * contacts are saved by name, not by how people refer to them.
     */
    private fun person(raw: String): String = raw.trim()
        .replace(Regex("^(?:my|our)\\s+", IC), "")
        .replace(Regex("'s\\s+(?:cell|cell phone|mobile|phone|number|work phone|work|home phone|home)$", IC), "")
        .replace(Regex("\\s+(?:on|at)\\s+(?:his|her|their|the|my)\\s+(?:cell|cell phone|mobile|phone|work phone|work|home phone|home|number)$", IC), "")
        .replace(Regex("\\s+(?:back|up)$", IC), "")
        .trim()

    /** Name and message still together: only "my" comes off, the message is left alone. */
    private fun together(raw: String): String = raw.trim().replace(Regex("^(?:my|our)\\s+", IC), "")

    private fun callTo(raw: String): ToolCall? =
        person(raw).takeIf { it.isNotEmpty() }?.let { ToolCall("call", mapOf("contact" to it)) }

    private fun sms(to: String, body: String) =
        ToolCall("send_sms", mapOf("contact" to person(to), "message" to body.trim()))

    private const val MUSIC = "(?:music|song|track|playback|audio|media|video|podcast|it|this|that)"
    private const val PERCENT = "(\\d{1,3})\\s*(?:%|percent)?"


    // --- Reminders, calendar, messages, weather and other assistant tools ---------------------

    private val WHEN = "(?:in|after)\\s+.+|at\\s+.+|on\\s+.+|by\\s+.+|tomorrow.*|tonight.*|today.*|this\\s+(?:morning|afternoon|evening).*|next\\s+.+|" +
        "(?:mon|tues|wednes|thurs|fri|satur|sun)day.*|(?:jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*\\s+\\d.*|noon|midnight"

    /** A reminder, only when [whenText] really is a time ("remind me to call at the office" isn't). */
    /** A repeating reminder ([Repeat]); `repeat` is only for these rules, so the model never sees it. */
    private fun repeating(text: String, repeatText: String): ToolCall? {
        val (said, allNight) = Repeat.splitAllNight(text.trim().trimEnd('.', ','))
        val t = said.removePrefix("to ").trim()
        val repeat = Repeat.parse(if (allNight) "$repeatText even at night" else repeatText, java.time.LocalDateTime.now()) ?: return null
        if (t.isEmpty()) return null
        return ToolCall("set_reminder", mapOf("text" to t, "repeat" to repeat.encode()))
    }

    private fun reminder(text: String, whenText: String): ToolCall? {
        val t = text.trim().trimEnd('.', ',').removePrefix("to ").trim()
        val w = whenText.trim().trimEnd('.', '?')
        if (t.isEmpty() || When.parse(w, java.time.LocalDateTime.now()) == null) return null
        return ToolCall("set_reminder", mapOf("text" to t, "when" to w))
    }

    /** "today", "tomorrow", "friday", "this week" → the day argument. */
    private fun dayArg(raw: String?): String {
        val d = raw.orEmpty().trim().removePrefix("for ").removePrefix("on ").trim()
        return when {
            d.isEmpty() || d == "now" || d == "right now" || d == "outside" -> "today"
            Regex("(?:this|the|next)\\s+week|week|weekend|this weekend|the weekend|next few days|coming days").matches(d) -> "week"
            else -> d.removePrefix("the ")
        }
    }

    private const val DAY_WORDS = "today|tonight|tomorrow|this week|next week|the week|this weekend|the weekend|week|weekend|" +
        "(?:on\\s+|this\\s+|next\\s+)?(?:mon|tues|wednes|thurs|fri|satur|sun)day|right now|now|later|this (?:morning|afternoon|evening)"

    /** "in Paris tomorrow" / "tomorrow in Paris" / "" → weather(place, day). */
    private fun weatherCall(rest: String): ToolCall? {
        var r = rest.trim().removeSuffix("outside").trim()
        var day: String? = null
        Regex("^(?:for\\s+|on\\s+)?($DAY_WORDS)\\b\\s*(.*)$").find(r)?.let { day = it.groupValues[1]; r = it.groupValues[2] }
        Regex("^(.*?)\\s*\\b(?:for\\s+|on\\s+)?($DAY_WORDS)$").find(r)?.let { if (day == null) { day = it.groupValues[2]; r = it.groupValues[1] } }
        r = r.trim()
        val place = Regex("^(?:in|for|at|near|around)\\s+(.+)$").find(r)?.groupValues?.get(1)?.trim()
        if (r.isNotEmpty() && place == null && r !in setOf("like", "here", "outside", "today")) return null
        return ToolCall("weather", buildMap {
            place?.takeIf { it !in setOf("here", "my area", "my location", "town") }?.let { put("place", it) }
            put("day", dayArg(day?.let { if (it == "tonight" || it.startsWith("this ") && !it.endsWith("week") && !it.endsWith("weekend")) "today" else it }))
        })
    }

    private fun contactInfo(who: String, what: String): ToolCall? {
        val field = when {
            Regex("(?:phone\\s+)?(?:number|phone|cell|mobile)").matches(what) -> "phone"
            Regex("e-?mail(?:\\s+address)?").matches(what) -> "email"
            Regex("(?:home\\s+)?address").matches(what) -> "address"
            what == "birthday" -> "birthday"
            Regex("contact(?:\\s+info(?:rmation)?|\\s+details)?|details|info").matches(what) -> "all"
            else -> return null
        }
        return person(who).takeIf { it.isNotEmpty() }?.let { ToolCall("contact_info", mapOf("contact" to it, "field" to field)) }
    }

    private fun phoneAction(a: String) = ToolCall("phone_action", mapOf("action" to a))

    /** Words that mean "the music", not a name to search for. */
    private val notAName = Regex("(?i)(?:it|that|this|something|anything|music|a song|some music|the radio|the next one|again)")

    private fun music(query: String, kind: String, artist: String, app: String): ToolCall? {
        val q = query.trim().trimEnd('.', '!').removePrefix("some ").trim()
        if (q.isEmpty() || notAName.matches(q)) return null
        return ToolCall("play_music", buildMap {
            put("query", q)
            put("kind", kind)
            artist.trim().takeIf { it.isNotEmpty() }?.let { put("artist", it) }
            app.trim().takeIf { it.isNotEmpty() }?.let { put("app", it) }
        })
    }

    private fun alarmsCall(action: String, timeText: String? = null): ToolCall? {
        val clock = timeText?.takeIf { it.isNotBlank() }?.let { Quantities.parseClock(it) ?: return null }
        return ToolCall("alarms", buildMap {
            put("action", action)
            clock?.let {
                put("hour", it.hour.toString())
                put("minute", it.minute.toString())
                if (!it.meridiemGiven) put("ambiguous", "true")
            }
        })
    }

    private fun assistantRules(): List<Rule> = buildList {
        // Alarms, timers and reminders: checking and cancelling (setting is further down).
        val my = "(?:my\\s+|the\\s+)?"
        add(Rule("(?:what|which)\\s+alarms?\\s+(?:do\\s+i\\s+have|are\\s+(?:set|on))(?:\\s+set)?|(?:when|what\\s+time)\\s+is\\s+my\\s+(?:next\\s+)?alarm(?:\\s+set\\s+for)?|(?:is|are)\\s+(?:there\\s+)?(?:an?\\s+|any\\s+)?alarms?\\s+(?:set|on)|(?:(?:what's|whats|what\\s+is)\\s+)?(?:my\\s+)?next\\s+alarm|do\\s+i\\s+have\\s+(?:an?\\s+|any\\s+)?alarms?(?:\\s+set)?(?:\\s+(?:for\\s+)?(?:tomorrow|tonight))?") { alarmsCall("next") })
        add(Rule("(?:show|open|list|see)\\s+(?:me\\s+)?$my(?:all\\s+)?alarms|(?:my|all)\\s+alarms") { alarmsCall("show") })
        add(Rule("(?:cancel|delete|remove|turn\\s+off|disable|dismiss|stop|skip|clear)\\s+$my(?:next\\s+)?(?:(.+?)\\s+)?alarm(?:\\s+(?:for|at)\\s+(.+))?") { m ->
            val time = m.groupValues[1].ifBlank { m.groupValues[2] }
            // "Tomorrow's alarm" has no time to look for: the clock tool checks the next one is tomorrow's.
            if (Regex("tomorrow(?:\\s+morning)?(?:'s)?", IC).matches(time)) alarmsCall("cancel")?.with("day", "tomorrow")
            else if (time.isBlank()) alarmsCall("cancel") else alarmsCall("cancel", time.removePrefix("the "))
        })
        // "The alarm I've got in the morning": the next one, if it's tomorrow's (the clock tool checks).
        add(Rule("(?:cancel|delete|remove|turn\\s+off|disable|kill|scrap|skip|switch\\s+off|get\\s+rid\\s+of)\\s+$my(?:morning\\s+alarm|alarm\\s+(?:(?:i've|i\\s+have|i'd)\\s+(?:got\\s+|set\\s+)?|i\\s+set\\s+|that's\\s+set\\s+|set\\s+)?(?:for\\s+|in\\s+)?(?:the|tomorrow)\\s+morning)") {
            alarmsCall("cancel")?.with("day", "tomorrow")
        })
        add(Rule("(?:kill|scrap|switch\\s+off|get\\s+rid\\s+of)\\s+$my(?:next\\s+)?(?:(.+?)\\s+)?alarm(?:\\s+(?:for|at)\\s+(.+))?") { m ->
            val time = m.groupValues[1].ifBlank { m.groupValues[2] }
            if (Regex("tomorrow(?:\\s+morning)?(?:'s)?", IC).matches(time)) alarmsCall("cancel")?.with("day", "tomorrow")
            else if (time.isBlank()) alarmsCall("cancel") else alarmsCall("cancel", time.removePrefix("the "))
        })
        // Android has no way for an app to turn every alarm off, so they're shown with a note
        // (`all` is only for these rules: the model's tool list doesn't offer it).
        add(Rule("(?:cancel|delete|remove|turn\\s+off|disable|clear|kill|scrap|switch\\s+off|get\\s+rid\\s+of)\\s+(?:all\\s+(?:of\\s+)?)?(?:my\\s+|the\\s+)?alarms") {
            ToolCall("alarms", mapOf("action" to "show", "all" to "true"))
        })
        // Snoozing the alarm that's ringing (also only for these rules).
        add(Rule("snooze(?:\\s+(?:it|that|this|$my\\s*alarm))?(?:\\s+(?:for\\s+)?(\\d+)\\s*(?:more\\s+)?(?:minutes?|mins?))?") { m ->
            ToolCall("alarms", buildMap { put("action", "snooze"); m.groupValues[1].takeIf { it.isNotBlank() }?.let { put("minutes", it) } })
        })
        add(Rule("(?:how\\s+(?:much|long)\\s+(?:time\\s+)?(?:is\\s+)?(?:left|remaining)(?:\\s+on\\s+(?:my|the)\\s+timer)?|how\\s+long\\s+until\\s+(?:my|the)\\s+timer(?:\\s+(?:goes\\s+off|ends|is\\s+done|rings))?|(?:check|what's|whats|what\\s+is)\\s+(?:on\\s+)?$my\\s*timers?|time\\s+left(?:\\s+on\\s+(?:my|the)\\s+timer)?)") { ToolCall("timers", mapOf("action" to "check")) })
        // "How much longer on the timer", "how long has my egg timer got left", "is the timer nearly done".
        val timer = "(?:(?:my|the|that)\\s+)?(?:[\\w-]+\\s+){0,2}?timer"
        add(Rule("how\\s+(?:much\\s+(?:longer|time|more\\s+time)|many\\s+(?:more\\s+)?minutes|long)(?:\\s+(?:is|are|do\\s+i\\s+have|have\\s+i\\s+got))?(?:\\s+(?:left|remaining))?\\s+(?:on|for|until|till|before)\\s+$timer(?:\\s+(?:goes\\s+off|ends|is\\s+(?:done|up)|rings|finishes))?|" +
            "how\\s+(?:long|much(?:\\s+time)?)\\s+(?:has|does|is)\\s+$timer\\s+(?:(?:got|have)(?:\\s+(?:left|to\\s+go))?|left)|" +
            "(?:has|does)\\s+$timer\\s+(?:got|have)\\s+(?:long|much(?:\\s+time)?)(?:\\s+(?:left|to\\s+go))?|" +
            "is\\s+$timer\\s+(?:nearly|almost|about)\\s+(?:done|finished|up|over)|" +
            "when\\s+(?:does|will|is)\\s+$timer\\s+(?:go\\s+off|going\\s+off|end|finish|ring|done|up)") { ToolCall("timers", mapOf("action" to "check")) })
        add(Rule("(?:show|open|see)\\s+(?:me\\s+)?$my\\s*timers?") { ToolCall("timers", mapOf("action" to "show")) })
        // "That timer" too: left to the model, "cancel that timer" once set a new 7-second one.
        add(Rule("(?:cancel|stop|delete|remove|end|clear|turn\\s+off|dismiss|kill)\\s+(?:my\\s+|the\\s+|that\\s+|this\\s+|our\\s+)?(?:all\\s+(?:my\\s+|the\\s+)?)?(?:\\w+\\s+)?timers?") { ToolCall("timers", mapOf("action" to "cancel")) })
        add(Rule("(?:what|which)\\s+reminders\\s+(?:do\\s+i\\s+have|are\\s+set)|(?:show|list|read|check|what\\s+are)\\s+(?:me\\s+)?$my\\s*reminders|(?:my|any)\\s+reminders|do\\s+i\\s+have\\s+any\\s+reminders") { ToolCall("reminders", mapOf("action" to "list")) })
        add(Rule("(?:cancel|delete|remove|clear)\\s+(?:all\\s+)?(?:of\\s+)?$my\\s*reminders", verbatim = true) { ToolCall("reminders", mapOf("action" to "cancel", "which" to "all")) })
        val dropVerbs = "cancel|delete|remove|clear|forget|scrap|kill|drop|get\\s+rid\\s+of|ditch"
        add(Rule("(?:$dropVerbs)\\s+(?:my\\s+|the\\s+)?reminder\\s+(?:to\\s+|about\\s+|for\\s+)?(.+)", verbatim = true) { m ->
            ToolCall("reminders", mapOf("action" to "cancel", "which" to m.groupValues[1].trim().removePrefix("the ").removePrefix("my ")))
        })
        // "Delete the dentist reminder".
        add(Rule("(?:$dropVerbs)\\s+(?!(?:my\\s+|the\\s+)?(?:last|latest|next)\\s+reminder)(?:my\\s+|the\\s+)?(.+?)\\s+reminder", verbatim = true) { m ->
            ToolCall("reminders", mapOf("action" to "cancel", "which" to m.groupValues[1].trim()))
        })
        add(Rule("(?:cancel|delete|remove|clear)\\s+(?:my\\s+|the\\s+)?(?:last\\s+|latest\\s+|next\\s+)?reminder") { ToolCall("reminders", mapOf("action" to "cancel", "which" to "next")) })

        // Call history.
        add(Rule("who\\s+(?:just\\s+)?(?:called|rang|was\\s+calling|tried\\s+to\\s+call)(?:\\s+me)?(?:\\s+(?:today|earlier|just\\s+now|last))?|(?:(?:any|did\\s+i\\s+(?:have|get|miss)\\s+any|do\\s+i\\s+have\\s+any)\\s+|show\\s+(?:me\\s+)?(?:my\\s+)?|check\\s+(?:my\\s+)?)?missed\\s+calls?|did\\s+(?:i\\s+miss\\s+(?:a|any)\\s+calls?|anyone\\s+call(?:\\s+me)?)") { ToolCall("call_log", mapOf("filter" to "missed")) })
        add(Rule("(?:show|read|check|what\\s+are)\\s+(?:me\\s+)?(?:my\\s+)?(?:recent\\s+calls|call\\s+(?:log|history))|(?:recent\\s+calls|call\\s+(?:log|history))") { ToolCall("call_log", mapOf("filter" to "recent")) })
        add(Rule("(?:call|ring|phone)\\s+(?:them|him|her|that\\s+(?:number|person))\\s+back|call\\s+back|return\\s+(?:the|that|my)\\s+(?:last\\s+|missed\\s+)?call|call\\s+(?:back\\s+)?(?:the\\s+)?(?:last|missed)\\s+(?:caller|number|call)") { ToolCall("call_back", emptyMap()) })

        // Memory.
        // Something remembered, by what it's about: "where did I park", "what's my gym code".
        add(Rule("where\\s+did\\s+i\\s+(park|put|leave)(?:\\s+(?:the\\s+|my\\s+)?(.+?))?|what's\\s+on\\s+my\\s+(shopping|grocery|to-?do|packing)\\s+list|what(?:'s|\\s+is|\\s+was)\\s+my\\s+(.+?\\s+(?:code|combination|password|pin|locker\\s+number|parking\\s+spot|spot|size))") { m ->
            val about = when {
                m.groupValues[1] == "park" -> "park"
                m.groupValues[1].isNotEmpty() -> m.groupValues[2].ifEmpty { return@Rule null }
                m.groupValues[3].isNotEmpty() -> "${m.groupValues[3]} list"
                else -> m.groupValues[4]
            }
            ToolCall("recall", mapOf("about" to about))
        })
        add(Rule("(?:what|tell\\s+me\\s+what)\\s+do\\s+you\\s+(?:remember|know)(?:\\s+about\\s+me)?|what\\s+have\\s+i\\s+told\\s+you(?:\\s+to\\s+remember)?|what\\s+did\\s+i\\s+ask\\s+you\\s+to\\s+remember|(?:show|list)\\s+(?:me\\s+)?(?:your\\s+|my\\s+)?memor(?:y|ies)") { ToolCall("recall", emptyMap()) })
        add(Rule("forget\\s+(?:everything|all)(?:\\s+(?:you\\s+know|i\\s+told\\s+you))?(?:\\s+about\\s+me)?|(?:clear|erase|wipe)\\s+(?:your\\s+|my\\s+)?memor(?:y|ies)") { ToolCall("forget", mapOf("what" to "all")) })
        add(Rule("forget\\s+(?:that\\s+|about\\s+)?(.+)", verbatim = true) { m -> ToolCall("forget", mapOf("what" to m.groupValues[1].trim())) })
        add(Rule("(?:please\\s+)?(?:remember|keep\\s+in\\s+mind|don't\\s+forget)\\s+that\\s+(.+)|(?:please\\s+)?remember\\s+(?!to\\b)(.+)", verbatim = true) { m ->
            val fact = m.groupValues.drop(1).first { it.isNotBlank() }.trim().trimEnd('.')
            ToolCall("remember", mapOf("fact" to fact.replaceFirstChar { it.uppercase() }))
        })

        // Reminders (before timers: "remind me in 5 minutes to stretch" has a message).
        val remind = "(?:(?:remind|ping|tell|nudge|poke|prompt|bug|alert|notify)\\s+me|give\\s+me\\s+a\\s+(?:heads\\s+up|nudge|shout|reminder)|let\\s+me\\s+know)"
        // Repeating: "remind me every 4 hours to take my meds", "remind me to stretch every weekday at 3".
        // Before the one-off rules, which would read "every day at 8" as "at 8".
        val TIMES = "(?:once|twice|thrice|(?:one|two|three|four|five|six|seven|eight|\\d+)\\s+times)"
        val REPEAT = "(?:every|each)\\s+.+|daily(?:\\s+at\\s+.+)?|hourly(?:\\s+.+)?|$TIMES\\s+(?:(?:a|per|each)\\s+day|daily)(?:\\s+.+)?|" +
            "(?:morning|afternoon|evening|night)\\s+and\\s+(?:morning|afternoon|evening|night)|"+
            "on\\s+(?:weekdays|weekends|\\w+days)(?:\\s+.+)?|(?:weekdays|weekends|mondays|tuesdays|wednesdays|thursdays|fridays|saturdays|sundays)(?:\\s+.+)?"
        // "Remind me to take two pills a day": the count is how many times; the words stay as said.
        add(Rule("$remind\\s+(?:to\\s+)?((?:take|give|have|use|do|drink|eat)\\s+(?:.+?\\s+)?(one|two|three|four|five|six|seven|eight|\\d+)\\s+(?:pills?|tablets?|capsules?|doses?|drops?|puffs?|spoonfuls?|shots?|glasses\\s+of\\s+\\w+)(?:\\s+.+?)?\\s+(?:a|per|each)\\s+day)", verbatim = true) { m ->
            repeating(m.groupValues[1].replace(Regex("\\s+(?:a|per|each)\\s+day$", IC), ""), "${m.groupValues[2]} times a day")
        })
        add(Rule("$remind\\s+($REPEAT)\\s+(?:to|about|that)\\s+(.+)", verbatim = true) { repeating(it.groupValues[2], it.groupValues[1]) })
        add(Rule("$remind\\s+(?:to\\s+|about\\s+|that\\s+)(.+?)\\s+($REPEAT)", verbatim = true) { repeating(it.groupValues[1], it.groupValues[2]) })
        add(Rule("$remind\\s+(?:to\\s+|about\\s+|that\\s+)(.+?)\\s+($WHEN)", verbatim = true) { reminder(it.groupValues[1], it.groupValues[2]) })
        // When first: the shortest opening that's really a time ("tomorrow", "at 6", "in an hour").
        add(Rule("$remind\\s+(.+?)\\s+(?:to|about|that)\\s+(.+)", verbatim = true) { reminder(it.groupValues[2], it.groupValues[1]) })
        add(Rule("(?:set|create|make|add)\\s+(?:a\\s+)?reminder\\s+(?:to\\s+|for\\s+|about\\s+|that\\s+)?(.+?)\\s+($WHEN)", verbatim = true) { reminder(it.groupValues[1], it.groupValues[2]) })
        add(Rule("(?:set|create|make|add)\\s+(?:a\\s+)?reminder\\s+(?:for\\s+)?(.+?)\\s+(?:to|about|that|saying)\\s+(.+)", verbatim = true) { reminder(it.groupValues[2], it.groupValues[1]) })
        add(Rule("reminder\\s*:?\\s+(.+?)\\s+($WHEN)", verbatim = true) { reminder(it.groupValues[1], it.groupValues[2]) })
        // "add pay rent to my reminders for the 1st": "for" a day means on it.
        add(Rule("(?:add|put)\\s+(.+?)\\s+(?:to|on)\\s+(?:my\\s+|the\\s+)?reminders?(?:\\s+list)?\\s+(?:for\\s+)?($WHEN|the\\s+\\d+(?:st|nd|rd|th)?.*)", verbatim = true) { m ->
            val w = m.groupValues[2].trim()
            reminder(m.groupValues[1], if (w.startsWith("the ", ignoreCase = true)) "on $w" else w)
        })

        // Calendar: adding (before notes, so "add X to my calendar" isn't a note).
        val cal = "(?:my\\s+|the\\s+)?(?:calendar|schedule|agenda|diary)"
        add(Rule("(?:add|put|schedule)\\s+(.+?)\\s+(?:to|on|in)\\s+$cal(?:\\s+(?:for\\s+)?(.+))?", verbatim = true) {
            ToolCall("add_event", buildMap { put("title", it.groupValues[1].trim()); it.groupValues[2].takeIf { w -> w.isNotBlank() }?.let { w -> put("when", w.trim()) } })
        })
        add(Rule("(?:add|create|make|schedule|set up|new)\\s+(?:an?\\s+)?(?:event|appointment|meeting)\\s+(?:called\\s+|for\\s+|named\\s+)?(.+?)(?:\\s+($WHEN))?", verbatim = true) {
            ToolCall("add_event", buildMap { put("title", it.groupValues[1].trim()); it.groupValues[2].takeIf { w -> w.isNotBlank() }?.let { w -> put("when", w.trim()) } })
        })
        add(Rule("schedule\\s+(?:an?\\s+)?(.+?)\\s+($WHEN)", verbatim = true) { m ->
            When.parse(m.groupValues[2], java.time.LocalDateTime.now())?.let { ToolCall("add_event", mapOf("title" to m.groupValues[1].trim(), "when" to m.groupValues[2].trim())) }
        })
        // Calendar: reading.
        val day = "(?:\\s+(?:for\\s+|on\\s+)?(today|tonight|tomorrow|this week|next week|the week|this weekend|(?:next\\s+|this\\s+)?(?:mon|tues|wednes|thurs|fri|satur|sun)day|the\\s+\\d{1,2}(?:st|nd|rd|th)?|(?:jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*\\s+\\d{1,2}(?:st|nd|rd|th)?))?"
        fun events(m: MatchResult) = ToolCall("calendar_events", mapOf("day" to dayArg(m.groupValues.drop(1).firstOrNull { it.isNotEmpty() })))
        add(Rule("what(?:'s| is)\\s+on\\s+$cal$day") { events(it) })
        add(Rule("what(?:'s| is)\\s+on$day") { m -> if (m.groupValues[1].isEmpty()) null else events(m) })
        add(Rule("what(?:'s| is| does)\\s+$cal(?:\\s+look\\s+like)?$day") { events(it) })
        add(Rule("(?:check|show|read|open|show me|what's in|whats on)\\s+$cal$day") { events(it) })
        add(Rule("what\\s+do\\s+i\\s+have(?:\\s+(?:going\\s+)?on)?(?:\\s+planned)?$day") { events(it) })
        add(Rule("(?:do\\s+i\\s+have|any|are\\s+there\\s+any)\\s+(?:events|meetings|appointments|plans)$day") { events(it) })
        add(Rule("am\\s+i\\s+(?:free|busy)$day") { events(it) })
        add(Rule("(?:is\\s+there|have\\s+i\\s+got|do\\s+i\\s+have|got)\\s+(?:anything|something|much)\\s+(?:on|in)\\s+$cal$day") { events(it) })
        add(Rule("(?:my|today's|tomorrow's)\\s+(?:calendar|schedule|agenda)") { m -> events(m).let { c -> if (m.value.startsWith("tomorrow")) c.with("day", "tomorrow") else c } })

        // Notifications and messages.
        val msgs = "(?:notifications?|messages?|texts?|alerts?)"
        val from = "(?:\\s+(?:from|on|in)\\s+(.+))?"
        fun read(m: MatchResult) = ToolCall("read_notifications", buildMap {
            m.groupValues.drop(1).lastOrNull { it.isNotBlank() }?.let { put("from", person(it)) }
        })
        add(Rule("(?:read|check|show|show me|read me|go through|what are)\\s+(?:me\\s+)?(?:my\\s+|the\\s+)?(?:new\\s+|latest\\s+|recent\\s+|unread\\s+)?$msgs$from") { read(it) })
        add(Rule("(?:any|do\\s+i\\s+have\\s+any|have\\s+i\\s+got\\s+any|did\\s+i\\s+get\\s+any)\\s+(?:new\\s+)?$msgs$from") { read(it) })
        add(Rule("what\\s+did\\s+i\\s+miss") { read(it) })
        add(Rule("(?:did|has|have)\\s+(?:anyone|anybody|someone|somebody)\\s+(?:text(?:ed)?|messaged?|writ(?:e|ten)(?:\\s+to)?|wrote(?:\\s+to)?)(?:\\s+me)?(?:\\s+(?:today|yet|back|recently|lately))?") { read(it) })
        add(Rule("what\\s+did\\s+(.+?)\\s+(?:say|send|text|write|message)(?:\\s+me)?") { m -> ToolCall("read_notifications", mapOf("from" to person(m.groupValues[1]))) })
        add(Rule("(?:read|show|what(?:'s|\\s+is|\\s+was))\\s+(?:me\\s+)?(?:my\\s+|the\\s+)?(?:last|latest|newest|most\\s+recent)\\s+(?:texts?|messages?|sms)") { ToolCall("read_notifications", emptyMap()) })
        add(Rule("read\\s+(.+?)'s\\s+(?:messages?|texts?)") { m -> ToolCall("read_notifications", mapOf("from" to person(m.groupValues[1]))) })
        val say = "(?:saying|with|that|and say|and tell (?:him|her|them))"
        add(Rule("(?:reply|respond|answer|write back)\\s+(?:to\\s+)?(?:him|her|them|that|it)\\s+(?:$say\\s+)?(.+)", verbatim = true) { m ->
            ToolCall("reply_message", mapOf("message" to m.groupValues[1].trim()))
        })
        add(Rule("(?:reply|respond|answer|write back)\\s+(?:to\\s+)?(.+?)\\s+$say\\s+(.+)", verbatim = true) { m ->
            ToolCall("reply_message", mapOf("contact" to person(m.groupValues[1]), "message" to m.groupValues[2].trim()))
        })
        add(Rule("(?:reply|respond|write back)\\s+(?:$say|:)\\s*(.+)", verbatim = true) { m -> ToolCall("reply_message", mapOf("message" to m.groupValues[1].trim())) })

        // Phone actions (through the accessibility service).
        add(Rule("(?:take|grab|capture|get|make)\\s+(?:a\\s+)?(?:screenshot|screen\\s*shot|screen\\s+capture)(?:\\s+(?:of\\s+)?(?:this|the\\s+screen|my\\s+screen))?|screenshot(?:\\s+(?:this|that|the\\s+screen))?|screen\\s*shot|capture\\s+(?:the\\s+|my\\s+)?screen") { phoneAction("screenshot") })
        add(Rule("lock\\s+(?:the\\s+|my\\s+)?(?:phone|screen|device)|lock\\s+it|lock\\s+screen\\s+now|turn\\s+(?:the\\s+)?screen\\s+off|turn\\s+off\\s+(?:the\\s+)?screen|screen\\s+off") { phoneAction("lock") })
        add(Rule("(?:go|take\\s+me|back)\\s+(?:to\\s+)?(?:the\\s+)?home\\s*screen|(?:show|open)\\s+(?:the\\s+)?home\\s*screen|home\\s*screen|go\\s+to\\s+home") { phoneAction("home") })
        add(Rule("(?:press|hit|tap)\\s+(?:the\\s+)?back(?:\\s+button)?|back\\s+button|go\\s+back\\s+a\\s+screen|previous\\s+screen") { phoneAction("back") })
        add(Rule("(?:show|open|go\\s+to)\\s+(?:my\\s+|the\\s+)?(?:recent\\s+apps|recents|app\\s+switcher|overview|open\\s+apps)|recent\\s+apps|recents|app\\s+switcher|switch\\s+apps") { phoneAction("recents") })
        add(Rule("(?:open|pull\\s+down|show|expand)\\s+(?:the\\s+|my\\s+)?(?:notification\\s+(?:shade|panel|bar|drawer)|shade|notifications\\s+(?:shade|panel))|pull\\s+down\\s+(?:my\\s+)?notifications|open\\s+(?:my\\s+)?notifications") { phoneAction("notifications") })
        add(Rule("(?:open|pull\\s+down|show|expand)\\s+(?:the\\s+)?quick\\s+settings(?:\\s+panel)?|quick\\s+settings") { phoneAction("quick_settings") })
        add(Rule("(?:open|show|bring\\s+up)\\s+(?:the\\s+)?power\\s+(?:menu|options|dialog|button\\s+menu)|power\\s+menu|(?:restart|reboot)(?:\\s+(?:my|the)\\s+(?:phone|device))?|(?:turn|power|shut)\\s+(?:off|down)\\s+(?:my|the)\\s+(?:phone|device)|(?:turn|power|shut)\\s+(?:my|the)\\s+(?:phone|device)\\s+(?:off|down)") { phoneAction("power_menu") })
        add(Rule("(?:enter|start|toggle|open|use|go\\s+into|turn\\s+on)?\\s*split[\\s-]?screen(?:\\s+mode)?|split\\s+the\\s+screen") { phoneAction("split_screen") })

        // Weather.
        // Sunrise and sunset: the weather tool works them out on the phone ("what=sun").
        add(Rule("(?:what\\s+time\\s+(?:is|'s)|when\\s+(?:is|'s)|what's|what\\s+is|whats|when's|time\\s+of)?\\s*(?:the\\s+)?(sunrise|sunset|sun\\s*rise|sun\\s*set|dawn|dusk)(?:\\s+time)?(.*)|(?:when|what\\s+time)\\s+(?:does|will)\\s+(?:the\\s+)?sun\\s+(?:come\\s+up|go\\s+down|rise|set)(.*)|(?:when|what\\s+time)\\s+(?:does|will)\\s+it\\s+get\\s+(?:dark|light)(.*)|how\\s+(?:much|many\\s+hours\\s+of)\\s+daylight(?:\\s+(?:is\\s+there|are\\s+there|do\\s+we\\s+have|left))?(.*)") { m ->
            val rest = listOf(m.groupValues[2], m.groupValues[3], m.groupValues[4], m.groupValues[5]).firstOrNull { it.isNotBlank() }.orEmpty()
            weatherCall(rest)?.let { ToolCall("weather", it.args + ("what" to "sun")) }
        })
        add(Rule("(?:what's|what\\s+is|whats|how's|how\\s+is|hows|check|tell\\s+me|give\\s+me|show\\s+me|get)?\\s*(?:the\\s+)?(?:weather|forecast|weather\\s+forecast|temperature|temp)(?:\\s+(?:like|report|going\\s+to\\s+be|be\\s+like))?(.*)") { weatherCall(it.groupValues[1]) })
        add(Rule("(?:is|will)\\s+it\\s+(?:going\\s+to\\s+|gonna\\s+)?(?:be\\s+)?(?:rain|raining|snow|snowing|sunny|cold|hot|warm|windy|cloudy|stormy|nice)(?:\\s+out(?:side)?)?(.*)") { weatherCall(it.groupValues[1]) })
        add(Rule("(?:do|will|should)\\s+i\\s+(?:need|bring|take|wear)\\s+(?:an?\\s+)?(?:umbrella|jacket|coat|sweater|raincoat|sunscreen)(.*)") { weatherCall(it.groupValues[1]) })
        add(Rule("how\\s+(?:hot|cold|warm|chilly)\\s+is\\s+it(?:\\s+out(?:side)?)?(.*)|how\\s+(?:hot|cold|warm)\\s+will\\s+it\\s+be(.*)") { weatherCall(it.groupValues[1].ifEmpty { it.groupValues[2] }) })

        // Settings pages and App info.
        val page = "(?:the\\s+|my\\s+)?(.+?)"
        fun settings(said: String): ToolCall? = SettingsPages.find(said)?.let { ToolCall("open_settings", mapOf("page" to it)) }
        add(Rule("(?:open|show|go\\s+to|take\\s+me\\s+to|bring\\s+up|launch)\\s+(?:the\\s+)?(?:app\\s+info|app\\s+details|app\\s+settings)\\s+(?:for|of)\\s+(.+)|(?:app\\s+info|app\\s+details)\\s+(?:for|of)\\s+(.+)|(?:open\\s+|show\\s+)?(.+?)\\s+app\\s+(?:info|details)") { m ->
            m.groupValues.drop(1).firstOrNull { it.isNotBlank() }?.let { ToolCall("open_settings", mapOf("app" to it.trim().removePrefix("the ").removeSuffix(" app"))) }
        })
        add(Rule("(?:open|show|go\\s+to|take\\s+me\\s+to|bring\\s+up|launch|change|adjust)\\s+$page\\s+(?:settings?|options|page|preferences)") { m -> settings(m.groupValues[1]) })
        // "Settings for WhatsApp": a settings page if there's one by that name, else the app's own.
        add(Rule("(?:open|show|go\\s+to|take\\s+me\\s+to)\\s+(?:the\\s+)?settings\\s+(?:for|of)\\s+(.+)") { m ->
            settings(m.groupValues[1]) ?: ToolCall("open_settings", mapOf("app" to m.groupValues[1].trim().removePrefix("the ").removeSuffix(" app")))
        })
        add(Rule("(?:open\\s+|show\\s+|go\\s+to\\s+)?(?:the\\s+)?(?:phone\\s+|system\\s+|android\\s+)?settings(?:\\s+app)?") { ToolCall("open_settings", mapOf("page" to "settings")) })
        add(Rule("$page\\s+settings") { m -> settings(m.groupValues[1]) })

        // Camera.
        add(Rule("(?:take|snap|shoot)\\s+(?:a\\s+|me\\s+a\\s+)?selfie|selfie(?:\\s+(?:camera|mode))?|open\\s+(?:the\\s+)?(?:front|selfie)\\s+camera") { ToolCall("camera", mapOf("mode" to "selfie")) })
        add(Rule("(?:take|snap|shoot|capture)\\s+(?:a\\s+|me\\s+a\\s+)?(?:photo|picture|pic|snapshot|shot)(?:\\s+of\\s+.+)?") { ToolCall("camera", mapOf("mode" to "photo")) })
        add(Rule("(?:record|take|shoot|film|start\\s+recording|capture)\\s+(?:a\\s+)?video(?:\\s+of\\s+.+)?|(?:open|start)\\s+(?:the\\s+)?video\\s+camera") { ToolCall("camera", mapOf("mode" to "video")) })

        // Contact details (before web search: "look up Sam's number" is a contact).
        val fieldWords = "phone\\s+number|number|phone|cell|mobile|e-?mail(?:\\s+address)?|(?:home\\s+)?address|birthday|contact\\s+info(?:rmation)?|contact\\s+details|details|info"
        add(Rule("(?:what's|what\\s+is|whats|give\\s+me|tell\\s+me|show\\s+me|get\\s+me|get|find|look\\s+up|send\\s+me|i\\s+need)\\s+(.+?)'s\\s+($fieldWords)") { contactInfo(it.groupValues[1], it.groupValues[2]) })
        add(Rule("(?:what's|what\\s+is|whats|give\\s+me|show\\s+me|get\\s+me|find|look\\s+up)\\s+(?:the\\s+)?($fieldWords)\\s+(?:for|of)\\s+(.+)") { contactInfo(it.groupValues[2], it.groupValues[1]) })
        add(Rule("when\\s+is\\s+(.+?)'s\\s+birthday") { contactInfo(it.groupValues[1], "birthday") })
        add(Rule("where\\s+does\\s+(.+?)\\s+live") { contactInfo(it.groupValues[1], "address") })
        add(Rule("(.+?)'s\\s+(phone\\s+number|number|e-?mail(?:\\s+address)?|address|birthday)") { contactInfo(it.groupValues[1], it.groupValues[2]) })

        // Email (verbatim: the subject and message keep their capitals).
        val mailVerb = "(?:e-?mail|mail|send\\s+(?:an?\\s+)?e-?mail\\s+to|write\\s+(?:an?\\s+)?e-?mail\\s+to|compose\\s+(?:an?\\s+)?e-?mail\\s+to|start\\s+(?:an?\\s+)?e-?mail\\s+to)"
        fun email(to: String, subject: String = "", body: String = "") = person(to).takeIf { it.isNotEmpty() }?.let {
            ToolCall("send_email", buildMap { put("contact", it); subject.trim().takeIf(String::isNotEmpty)?.let { s -> put("subject", s) }; body.trim().takeIf(String::isNotEmpty)?.let { b -> put("message", b) } })
        }
        add(Rule("$mailVerb\\s+(.+?)\\s+(?:about|with\\s+the\\s+subject|subject)\\s+(.+?)\\s+(?:saying|that\\s+says|and\\s+say)\\s+(.+)", verbatim = true) { email(it.groupValues[1], it.groupValues[2], it.groupValues[3]) })
        add(Rule("$mailVerb\\s+(.+?)\\s+(?:saying|that\\s+says|and\\s+say|and\\s+tell\\s+(?:him|her|them)|that)\\s+(.+)", verbatim = true) { email(it.groupValues[1], body = it.groupValues[2]) })
        add(Rule("$mailVerb\\s+(.+?)\\s+(?:about|with\\s+the\\s+subject|subject)\\s+(.+)", verbatim = true) { email(it.groupValues[1], subject = it.groupValues[2]) })
        add(Rule("$mailVerb\\s+(.+)", verbatim = true) { email(it.groupValues[1]) })

        // Notes and lists.
        add(Rule("(?:add|put|write)\\s+(.+?)\\s+(?:to|on|in)\\s+(?:my\\s+|the\\s+)?(?:(shopping|grocery|groceries|to-?do|todo|packing)\\s+)?(?:list|notes?)", verbatim = true) { m ->
            val list = m.groupValues[2].lowercase().let { if (it == "groceries") "grocery" else it }.replace("todo", "to-do")
            ToolCall("add_note", mapOf("text" to if (list.isNotEmpty()) "${list.replaceFirstChar { it.uppercase() }} list: ${m.groupValues[1].trim()}" else m.groupValues[1].trim()))
        })
        add(Rule("(?:take|make|write|create|jot|leave)\\s+(?:a\\s+|me\\s+a\\s+)?(?:note|memo)(?:\\s+(?:that|saying|to\\s+self|:))?\\s*:?\\s+(.+)", verbatim = true) { m ->
            ToolCall("add_note", mapOf("text" to m.groupValues[1].trim()))
        })
        add(Rule("(?:note\\s+to\\s+self|jot\\s+down|note\\s+down|note\\s+that)\\s*:?\\s+(.+)", verbatim = true) { m -> ToolCall("add_note", mapOf("text" to m.groupValues[1].trim())) })
    }

    // --- Rules ----------------------------------------------------------------------------

    private val rules: List<Rule> = buildList {
        // Assistant tools first: their phrasings are specific ("what's on my calendar",
        // "take a screenshot") and some would otherwise be caught by broader rules below.
        addAll(assistantRules())
        // Questions about a setting, before the switch rules that change it.
        addAll(statusRules())
        // What people say when they mean a setting without naming it, before the switch rules.
        addAll(intentRules())
        val ringerNow = "(?:(?:my|the)\\s+)?(?:phone|ringer|ringtone|sound|it)"
        add(Rule("am\\s+i\\s+(?:on\\s+)?(?:silent|vibrate|mute|muted)|is\\s+$ringerNow\\s+(?:on\\s+)?(?:silent|silenced|vibrate|muted|loud|on|off)|will\\s+(?:my\\s+)?phone\\s+ring|(?:check\\s+(?:the\\s+)?|what's\\s+(?:the\\s+)?)?ringer(?:\\s+(?:status|mode))?") { status("ringer_mode") })
        add(Rule("how\\s+bright\\s+is\\s+(?:my|the)\\s+(?:screen|display|phone)|what(?:'s| is)\\s+(?:my|the)\\s+(?:screen\\s+)?brightness(?:\\s+(?:at|level|set to))?|(?:check\\s+(?:the\\s+)?)?brightness(?:\\s+level)?") { status("brightness") })
        add(Rule("how\\s+loud\\s+is\\s+(?:it|the music|my phone|the volume|the sound)|what(?:'s| is)\\s+(?:my|the)\\s+(?:media\\s+|music\\s+)?volume(?:\\s+(?:at|level|set to))?|(?:check\\s+(?:the\\s+)?)?volume(?:\\s+level)?|is\\s+(?:the\\s+)?(?:music|media|volume|audio)\\s+muted") { status("volume") })
        add(Rule("what(?:'s| is)\\s+(?:on|turned on|switched on)|what\\s+(?:settings|things|stuff)\\s+(?:are|is)\\s+(?:on|turned on)|(?:what's\\s+my\\s+|give\\s+me\\s+a\\s+|my\\s+)?(?:(?:phone|quick settings|settings|connection|connectivity)\\s+)?status(?:\\s+(?:report|update|check))?") { status("all") })

        // Hotspot before Wi-Fi so "wifi hotspot" is the hotspot.
        addAll(switchRules("hotspot", ALIASES.getValue("hotspot")))
        // "Light mode" is dark mode off (and must come before the flashlight's "light").
        addAll(switchRules("dark_mode", "light\\s+(?:mode|theme|display)") { state ->
            switchCall("dark_mode", when (state) { "on" -> "off"; "off" -> "on"; else -> state })
        })
        add(Rule("(?:switch|change|go|set\\s+(?:it|the\\s+phone|my\\s+phone))\\s+(?:back\\s+)?to\\s+$ART(light|dark)\\s+(?:mode|theme)") {
            switchCall("dark_mode", if (it.groupValues[1].lowercase() == "dark") "on" else "off")
        })
        addAll(switchRules("flashlight", ALIASES.getValue("flashlight"), aloneToggles = true))
        addAll(switchRules("wifi", ALIASES.getValue("wifi")))
        addAll(switchRules("bluetooth", ALIASES.getValue("bluetooth")))
        addAll(switchRules("mobile_data", ALIASES.getValue("mobile_data")))
        addAll(switchRules("nfc", ALIASES.getValue("nfc")))
        addAll(switchRules("airplane_mode", ALIASES.getValue("airplane_mode")))
        addAll(switchRules("location", ALIASES.getValue("location")))
        addAll(switchRules("dark_mode", ALIASES.getValue("dark_mode")))
        addAll(switchRules("do_not_disturb", ALIASES.getValue("do_not_disturb")))
        addAll(switchRules("auto_rotate", ALIASES.getValue("auto_rotate")))
        addAll(switchRules("auto_brightness", ALIASES.getValue("auto_brightness")))
        add(Rule("(?:put|set|switch)\\s+(?:my\\s+|the\\s+)?(?:phone|it)\\s+(?:in|into|on|to)\\s+(?:airplane|aeroplane|flight)\\s+mode") { switchCall("airplane_mode", "on") })
        // Said alone: Android only lets Shuttle open its settings anyway.
        add(Rule("(?:airplane|aeroplane|flight)\\s+mode") { switchCall("airplane_mode", "toggle") })
        add(Rule("(?:take|get)\\s+(?:my\\s+|the\\s+)?(?:phone|it)\\s+(?:off|out of)\\s+(?:airplane|aeroplane|flight)\\s+mode") { switchCall("airplane_mode", "off") })
        add(Rule("(?:i need|give me|i could use)\\s+(?:some\\s+|a\\s+)?light|(?:i\\s+)?can't see(?:\\s+anything)?\\s+in\\s+the\\s+dark") { switchCall("flashlight", "on") })
        // Quick Settings tiles: any tile named as a tile, then the ones known by name.
        addAll(tileRules())
        for ((tile, aliases) in TILE_ALIASES) addAll(switchRules("quick_setting", aliases) { state -> tileCall(tile, state) })
        add(Rule("(?:start|stop)\\s+(?:recording|recording\\s+(?:the|my)\\s+screen)|record\\s+(?:the|my)\\s+screen") { tileCall("Screen record", "toggle") })
        add(Rule("cast\\s+(?:my|the)\\s+(?:screen|phone)") { tileCall("Screen cast", "on") })
        add(Rule("(?:don't|do not)\\s+disturb\\s+me|(?:no|hold)\\s+(?:all\\s+)?(?:notifications|interruptions)") { switchCall("do_not_disturb", "on") })

        // Ringer. "mute it" is left to the media volume rules below.
        val phone = "(?:(?:my|the)\\s+)?(?:phone|ringer|ringtone|ring)"
        val phoneOrIt = "(?:(?:my|the)\\s+)?(?:phone|ringer|ringtone|ring|it)"
        add(Rule("(?:silence|mute|quiet)\\s+$phone") { ringer("silent") })
        add(Rule("(?:put|set|switch|turn|change)\\s+$phoneOrIt\\s+(?:on|to|in|into)\\s+silent(?:\\s+mode)?") { ringer("silent") })
        add(Rule("(?:go|switch|change)\\s+(?:to\\s+)?silent(?:\\s+mode)?|silent(?:\\s+mode)?(?:\\s+on)?|(?:turn|switch)\\s+on\\s+silent(?:\\s+mode)?|enable\\s+silent(?:\\s+mode)?") { ringer("silent") })
        add(Rule("(?:turn|switch|shut)\\s+off\\s+(?:the\\s+|my\\s+)?(?:ringer|ringtone)|(?:turn|switch|shut)\\s+(?:the\\s+|my\\s+)?(?:ringer|ringtone)\\s+off|(?:ringer|ringtone)\\s+off|no\\s+ringing") { ringer("silent") })
        add(Rule("(?:put|set|switch|turn|change)\\s+$phoneOrIt\\s+(?:on|to|in|into)\\s+vibrat(?:e|ion)(?:\\s+mode)?(?:\\s+only)?") { ringer("vibrate") })
        add(Rule("(?:go|switch|change)\\s+(?:to\\s+)?vibrat(?:e|ion)(?:\\s+mode)?|vibrat(?:e|ion)(?:\\s+mode)?(?:\\s+on)?(?:\\s+only)?|(?:turn|switch)\\s+on\\s+vibrat(?:e|ion)(?:\\s+mode)?|enable\\s+vibrat(?:e|ion)(?:\\s+mode)?") { ringer("vibrate") })
        add(Rule("(?:unmute|unsilence)\\s+$phone|(?:turn|switch|put)\\s+on\\s+(?:the\\s+|my\\s+)?(?:ringer|ringtone)|(?:turn|switch|put)\\s+(?:the\\s+|my\\s+)?(?:ringer|ringtone)\\s+(?:back\\s+)?on") { ringer("normal") })
        add(Rule("(?:ringer|ringtone|sound|ring)\\s+(?:back\\s+)?on|(?:silent|silent mode|vibrate|vibrate mode|vibration)\\s+off") { ringer("normal") })
        add(Rule("(?:turn off|switch off|disable|stop|get out of|exit|leave|end)\\s+(?:silent|vibrate|vibration)(?:\\s+mode)?") { ringer("normal") })
        add(Rule("(?:normal|loud|ring|sound|general)\\s+mode|(?:take|turn|get)\\s+(?:my\\s+|the\\s+)?phone\\s+off\\s+(?:silent|vibrate)|make\\s+(?:my\\s+|the\\s+)?phone\\s+ring(?:\\s+again)?") { ringer("normal") })

        // Brightness
        val bright = "(?:the\\s+|my\\s+)?(?:screen\\s+|display\\s+)?brightness"
        val screen = "(?:the\\s+|my\\s+)?(?:screen|display|phone)"
        val bit = "(?:\\s+(?:a\\s+)?(?:bit|little|tad|notch|touch|lot|little bit))?"
        add(Rule("(?:set\\s+|change\\s+|put\\s+|turn\\s+|make\\s+)?$bright\\s+(?:to\\s+|at\\s+)?$PERCENT") { brightness(it.groupValues[1]) })
        add(Rule("(?:set|change|put|turn|make)\\s+$bright\\s+(?:to\\s+)?(max|maximum|min|minimum|full|half|halfway|medium|highest|lowest|all the way up|all the way down)") { brightness(level(it.groupValues[1])) })
        add(Rule("(?:turn|crank|put)\\s+$bright\\s+(all the way up|all the way down|up all the way|down all the way)") { brightness(level(it.groupValues[1])) })
        add(Rule("(max|maximum|full|highest|min|minimum|lowest|half)\\s+brightness|brightness\\s+(?:to\\s+)?(?:the\\s+)?(max|maximum|full|min|minimum|lowest|highest)") {
            brightness(level(it.groupValues[1].ifEmpty { it.groupValues[2] }))
        })
        add(Rule("(?:turn|crank|bump|push)\\s+up\\s+$bright$bit|(?:turn|crank|bump|push)\\s+$bright\\s+up$bit|$bright\\s+up$bit|(?:increase|raise|boost)\\s+$bright$bit") { brightness("up") })
        add(Rule("(?:make\\s+)?$screen\\s+brighter$bit|(?:make\\s+it\\s+)?brighter|$screen\\s+is\\s+too\\s+(?:dark|dim)|(?:i\\s+)?can't\\s+see\\s+$screen|(?:it's|its)\\s+too\\s+dim") { brightness("up") })
        add(Rule("(?:turn|bump|push)\\s+down\\s+$bright$bit|(?:turn|bump|push)\\s+$bright\\s+down$bit|$bright\\s+down$bit|(?:decrease|lower|reduce|drop)\\s+$bright$bit") { brightness("down") })
        add(Rule("(?:make\\s+)?$screen\\s+(?:darker|dimmer)$bit|dim\\s+$screen$bit|dimmer|(?:make\\s+it\\s+)?darker|$screen\\s+is\\s+too\\s+bright|(?:it's|its)\\s+too\\s+bright|too\\s+bright") { brightness("down") })

        // Volume (media)
        val vol = "(?:the\\s+)?(?:media\\s+|music\\s+)?(?:volume|sound|audio|music)"
        val target = "(?:it|this|that|the\\s+volume|the\\s+music|the\\s+sound|the\\s+audio|volume|music|sound)"
        add(Rule("(?:set\\s+|change\\s+|put\\s+|turn\\s+)?(?:the\\s+)?(?:media\\s+|music\\s+)?volume\\s+(?:to\\s+|at\\s+)?$PERCENT") { volume("set", it.groupValues[1]) })
        add(Rule("(?:set|change|put|turn)\\s+$target\\s+(?:to|at)\\s+$PERCENT") { volume("set", it.groupValues[1]) })
        add(Rule("(?:max|maximum|full)\\s+volume|(?:set|put|turn)\\s+$vol\\s+(?:to\\s+)?(?:max|maximum|full)|(?:turn|crank|put|pump)\\s+$target\\s+(?:all the way up|up all the way)") { volume("set", "100") })
        add(Rule("half\\s+volume|(?:set|put|turn)\\s+$vol\\s+(?:to\\s+)?(?:half|halfway)") { volume("set", "50") })
        add(Rule("(?:turn|put)\\s+$target\\s+(?:all the way down|down all the way)") { volume("set", "0") })
        add(Rule("(?:turn|crank|bump|pump|push)\\s+$target\\s+up$bit|(?:turn|crank|bump|pump|push)\\s+up\\s+$target$bit|(?:increase|raise|boost)\\s+$vol$bit|(?:the\\s+)?volume\\s+up$bit") { volume("up") })
        add(Rule("(?:make\\s+it\\s+|a\\s+(?:bit|little)\\s+)?louder|(?:i\\s+)?can't\\s+hear(?:\\s+(?:it|this|that|anything|the music))?|(?:it's|its)\\s+too\\s+quiet|too\\s+quiet") { volume("up") })
        add(Rule("(?:turn|bump|push)\\s+$target\\s+down$bit|(?:turn|bump|push)\\s+down\\s+$target$bit|(?:decrease|lower|reduce|drop)\\s+$vol$bit|(?:the\\s+)?volume\\s+down$bit") { volume("down") })
        add(Rule("(?:make\\s+it\\s+|a\\s+(?:bit|little)\\s+)?(?:quieter|softer)|(?:it's|its|that's|thats|this is)\\s+too\\s+loud|too\\s+loud") { volume("down") })
        add(Rule("mute\\s+(?:the\\s+)?(?:music|media|volume|sound|audio|video|it|this|that)|(?:turn|shut)\\s+(?:the\\s+)?(?:sound|volume|audio)\\s+off|(?:turn|shut)\\s+off\\s+(?:the\\s+)?(?:sound|volume|audio)") { volume("mute") })
        add(Rule("mute") { volume("mute") })
        add(Rule("unmute") { volume("unmute") })
        add(Rule("unmute\\s+(?:the\\s+)?(?:music|media|volume|sound|audio|video|it|this|that)|(?:turn\\s+)?(?:the\\s+)?(?:volume|audio)\\s+back\\s+on") { volume("unmute") })

        // Media ("play that again" restarts the track, so it's checked before plain "play").
        add(Rule("play\\s+(?:that|it|this|the\\s+song|this\\s+song)\\s+again|(?:restart|replay)\\s+(?:the\\s+|this\\s+)?(?:song|track)") { media("previous") })
        add(Rule("(?:play|resume|continue|unpause)(?:\\s+(?:playing|playback))?(?:\\s+(?:the|my|some))?(?:\\s+$MUSIC)?(?:\\s+again)?") { media("play") })
        add(Rule("(?:start|keep)\\s+(?:playing|the music|the song|my music)|(?:hit|press)\\s+play|(?:turn|put)\\s+(?:the\\s+|some\\s+|my\\s+)?music\\s+(?:back\\s+)?on|(?:turn|put)\\s+on\\s+(?:the\\s+|some\\s+|my\\s+)?music") { media("play") })
        add(Rule("(?:pause|stop|halt)(?:\\s+(?:playing|playback))?(?:\\s+(?:the|my))?(?:\\s+$MUSIC)?|(?:hit|press)\\s+pause|(?:turn|shut)\\s+off\\s+(?:the\\s+)?music|(?:turn|shut)\\s+(?:the\\s+)?music\\s+off") { media("pause") })
        add(Rule("next(?:\\s+(?:one|song|track))?|skip(?:\\s+(?:it|this|that|ahead|forward))?(?:\\s+(?:one|song|track))?|skip\\s+(?:this|that)\\s+(?:one|song|track)") { media("next") })
        add(Rule("(?:skip|go|jump)\\s+(?:to\\s+)?(?:the\\s+)?next(?:\\s+(?:one|song|track))?|play\\s+(?:the\\s+)?next(?:\\s+(?:one|song|track))?|(?:change|switch)\\s+(?:the\\s+)?(?:song|track)|(?:new|different|another)\\s+song") { media("next") })
        add(Rule("previous(?:\\s+(?:one|song|track))?|(?:last|previous)\\s+(?:one|song|track)|play\\s+(?:the\\s+)?(?:previous|last)(?:\\s+(?:one|song|track))?") { media("previous") })
        add(Rule("(?:go|skip|jump)\\s+back(?:\\s+(?:a|one))?(?:\\s+(?:song|track))?|(?:back|rewind)\\s+(?:a|one)\\s+(?:song|track)") { media("previous") })

        // Playing something by name, after the plain play/pause/skip rules above.
        val onApp = "(?:\\s+(?:on|in|with|using)\\s+([\\w .'-]{2,30}?))?"
        add(Rule("(?:play|listen\\s+to|put\\s+on)\\s+(?:the\\s+)?(?:song|track)\\s+(.+?)\\s+by\\s+(.+?)$onApp", verbatim = true) { music(it.groupValues[1], "song", it.groupValues[2], it.groupValues[3]) })
        add(Rule("(?:play|listen\\s+to|put\\s+on)\\s+(?:the\\s+)?album\\s+(.+?)(?:\\s+by\\s+(.+?))?$onApp", verbatim = true) { music(it.groupValues[1], "album", it.groupValues[2], it.groupValues[3]) })
        add(Rule("(?:play|listen\\s+to|put\\s+on)\\s+(?:the\\s+|my\\s+)?playlist\\s+(.+?)$onApp", verbatim = true) { music(it.groupValues[1], "playlist", "", it.groupValues[2]) })
        add(Rule("(?:play|listen\\s+to|put\\s+on)\\s+(?:the\\s+|my\\s+)?(.+?)\\s+playlist$onApp", verbatim = true) { music(it.groupValues[1], "playlist", "", it.groupValues[2]) })
        add(Rule("(?:play|listen\\s+to|put\\s+on)\\s+(?:some\\s+)?(?:songs|music|something|tracks|stuff)\\s+(?:by|from)\\s+(.+?)$onApp", verbatim = true) { music(it.groupValues[1], "artist", "", it.groupValues[2]) })
        add(Rule("(?:play|listen\\s+to|put\\s+on)\\s+(?:some\\s+)?(.+?)\\s+(?:music|songs)$onApp", verbatim = true) { music(it.groupValues[1], "genre", "", it.groupValues[2]) })
        add(Rule("(?:play|listen\\s+to|put\\s+on)\\s+(.+?)\\s+by\\s+(.+?)$onApp", verbatim = true) { music(it.groupValues[1], "song", it.groupValues[2], it.groupValues[3]) })
        add(Rule("(?:play|listen\\s+to)\\s+(?:some\\s+)?(.+?)$onApp", verbatim = true) { music(it.groupValues[1], "any", "", it.groupValues[2]) })

        // Timers before alarms: "wake me up in 20 minutes" is a countdown.
        add(Rule("(?:set|start|create|make|add|put|run)\\s+(?:an?\\s+|the\\s+|my\\s+)?(?:timer|countdown|count down)\\s+(?:for\\s+|of\\s+|to\\s+)?(.+?)(?:\\s+for\\s+(?:the\\s+|my\\s+)?([^\\d].*))?") { m ->
            timer(m.groupValues[1])?.let { t -> m.groupValues[2].trim().takeIf { it.isNotEmpty() }?.let { ToolCall(t.name, t.args + ("label" to it)) } ?: t }
        })
        add(Rule("(?:timer|countdown)\\s+(?:for\\s+|of\\s+)?(.+)") { timer(it.groupValues[1]) })
        add(Rule("count\\s*down\\s+(?:from\\s+|for\\s+)?(.+)") { timer(it.groupValues[1]) })
        // "a 3 minute countdown for the tea": what it's for becomes the timer's label.
        add(Rule("(?:(?:set|start|create|make|add|put|give me|i need)\\s+)?(?:an?\\s+)?(.+?)\\s+(?:timer|countdown)(?:\\s+for\\s+(?:the\\s+|my\\s+)?([^\\d].*))?") { m ->
            timer(m.groupValues[1])?.let { t -> m.groupValues[2].trim().takeIf { it.isNotEmpty() }?.let { ToolCall(t.name, t.args + ("label" to it)) } ?: t }
        })
        add(Rule("time\\s+(.+)") { timer(it.groupValues[1]) })
        add(Rule("(?:(?:remind|ping|alert|buzz|tell|wake|nudge|poke|notify)\\s+me(?:\\s+up)?|let\\s+me\\s+know|give\\s+me\\s+a\\s+(?:heads\\s+up|shout|nudge))\\s+in\\s+(.+)") { timer(it.groupValues[1]) })

        // Alarms
        add(Rule("(?:set|create|make|add|put|schedule)\\s+(?:an?\\s+|my\\s+|the\\s+)?alarm\\s+(?:for|at|to|on)\\s+(.+)") { alarm(it.groupValues[1]) })
        add(Rule("(?:set\\s+|put\\s+)?(?:an?\\s+|my\\s+)?alarm\\s+(?:for\\s+|at\\s+)?(.+)") { alarm(it.groupValues[1]) })
        add(Rule("(?:wake|get)\\s+me(?:\\s+up)?\\s+(?:at|by|for|around)\\s+(.+)|(?:wake|get)\\s+up\\s+(?:at|by|around)\\s+(.+)") {
            alarm(it.groupValues[1].ifEmpty { it.groupValues[2] })
        })
        add(Rule("(?:(?:set|create|make|add|put)\\s+)?(?:an?\\s+|my\\s+)?(.+?)\\s+alarm") { alarm(it.groupValues[1]) })

        // Calls
        add(Rule("(?:call|phone|dial|ring)\\s+back\\s+(.+)") { callTo(it.groupValues[1]) })
        add(Rule("(?:call|phone|dial|ring)(?:\\s+up)?\\s+(?!me\\b|you\\b|it\\b)(.+)") { callTo(it.groupValues[1]) })
        add(Rule("give\\s+(?!me\\b)(.+?)\\s+a\\s+(?:call|ring|buzz|phone call)") { callTo(it.groupValues[1]) })
        add(Rule("(?:make|place|start)\\s+a\\s+(?:phone\\s+)?call\\s+to\\s+(.+)") { callTo(it.groupValues[1]) })
        add(Rule("get\\s+(.+?)\\s+on\\s+the\\s+(?:phone|line)") { callTo(it.groupValues[1]) })
        add(Rule("(?:talk|speak)\\s+(?:to|with)\\s+(?!me\\b|you\\b)(.+)") { callTo(it.groupValues[1]) })

        // Texts: split on "saying"/":" when present; otherwise the tool splits name from message.
        val textVerb = "(?:text|message|msg|sms)"
        val noun = "(?:quick\\s+)?(?:text message|text|message|msg|sms|note)"
        val sendTo = "(?:send|write|shoot|drop|fire off)\\s+(?:a\\s+|an\\s+)?$noun\\s+to"
        val saying = "(?:saying|that says|that|to say|and say|and tell (?:him|her|them)(?: that)?|and let (?:him|her|them) know(?: that)?)"
        add(Rule("$textVerb\\s+(.+?)\\s+$saying\\s+(.+)", verbatim = true) { sms(it.groupValues[1], it.groupValues[2]) })
        add(Rule("$sendTo\\s+(.+?)\\s+$saying\\s+(.+)", verbatim = true) { sms(it.groupValues[1], it.groupValues[2]) })
        add(Rule("(?:send|write|shoot|drop|fire off)\\s+(?!me\\b)(.+?)\\s+an?\\s+$noun(?:\\s+$saying)?\\s*[:,]?\\s+(.+)", verbatim = true) { sms(it.groupValues[1], it.groupValues[2]) })
        add(Rule("(?:send|write|shoot|drop|fire off)\\s+(?!me\\b|a\\b|an\\b)(.+?)\\s+an?\\s+$noun") { sms(it.groupValues[1], "") })
        add(Rule("(?:$textVerb|$sendTo)\\s+([^:,]+?)\\s*[:,]\\s*(.+)", verbatim = true) { sms(it.groupValues[1], it.groupValues[2]) })
        add(Rule("(?:reply|respond|write back)\\s+to\\s+(.+?)\\s+(?:saying|with|that)\\s+(.+)", verbatim = true) { sms(it.groupValues[1], it.groupValues[2]) })
        add(Rule("let\\s+(?!me\\b)(.+?)\\s+know\\s+(?:that\\s+)?(.+)", verbatim = true) { sms(it.groupValues[1], it.groupValues[2]) })
        add(Rule("tell\\s+(?!me\\b)(.+?)\\s+that\\s+(.+)", verbatim = true) { sms(it.groupValues[1], it.groupValues[2]) })
        add(Rule("(?:$textVerb|$sendTo)\\s+(.+)", verbatim = true) { ToolCall("send_sms", mapOf("text" to together(it.groupValues[1]))) })
        add(Rule("tell\\s+(?!me\\b)(.+)", verbatim = true) { ToolCall("send_sms", mapOf("text" to together(it.groupValues[1]))) })

        // Apps named with "app": before directions, so "take me to the camera app" opens it.
        add(Rule("(?:go|switch|take me|bring me|get me)\\s+to\\s+(?:the\\s+|my\\s+)?(.+?)\\s+app(?:lication)?") { ToolCall("open_app", mapOf("name" to it.groupValues[1])) })
        add(Rule("(?:show|give)\\s+me\\s+(?:the\\s+|my\\s+)?(.+?)\\s+app(?:lication)?") { ToolCall("open_app", mapOf("name" to it.groupValues[1])) })

        // Directions
        add(Rule("(?:navigate|directions|get directions|give me directions|route|route me)\\s+(?:me\\s+)?(?:to\\s+)?(.+)") {
            ToolCall("navigate", mapOf("destination" to it.groupValues[1]))
        })
        add(Rule("(?:take|drive|walk|get|bring|guide)\\s+me\\s+(?:to\\s+(.+)|(home))") {
            ToolCall("navigate", mapOf("destination" to it.groupValues[1].ifEmpty { it.groupValues[2] }))
        })
        add(Rule("(?:how do i get|how to get|how can i get|how do i go|show me the way|what's the way|whats the way)\\s+to\\s+(.+)|(?:the\\s+)?(?:way|route)\\s+to\\s+(.+)") {
            ToolCall("navigate", mapOf("destination" to it.groupValues[1].ifEmpty { it.groupValues[2] }))
        })
        add(Rule("(?:find|where(?:'s| is)|locate|look for|search for|show me)\\s+((?:the\\s+|a\\s+)?(?:nearest|closest)\\s+.+)") {
            ToolCall("navigate", mapOf("destination" to it.groupValues[1]))
        })
        add(Rule("(?:find\\s+(?:me\\s+)?|show\\s+me\\s+|any\\s+|is\\s+there\\s+an?\\s+)?(.+?)\\s+(?:near me|nearby|near here|around here|close by)") {
            ToolCall("navigate", mapOf("destination" to "${it.groupValues[1]} near me"))
        })

        // Web search (after directions, so "find a pharmacy near me" stays a map search)
        // "yes, search it", "look it up": search for the question before (the view model fills it in).
        add(Rule("(?:yes|yeah|yep|sure|ok|okay|please)?[\\s,]*(?:please\\s+)?(?:go\\s+ahead\\s+and\\s+)?(?:look|search)\\s+(it|that|this)\\s+up(?:\\s+for\\s+me)?|(?:yes|yeah|yep|sure|ok|okay)[\\s,]+(?:please\\s+)?search(?:\\s+(?:it|that|for\\s+it|for\\s+that|online|the\\s+web))?|go\\s+ahead\\s+and\\s+search(?:\\s+(?:it|that))?|search(?:\\s+(?:it|that|online|the\\s+web))?|look\\s+(?:it|that)\\s+up") {
            ToolCall("web_search", mapOf("query" to "it"))
        })
        val web = "(?:the\\s+)?(?:web|internet|net|online)"
        add(Rule("(?:search|look|check)(?:\\s+up)?\\s+$web\\s+(?:for\\s+)?(.+)", verbatim = true) { ToolCall("web_search", mapOf("query" to it.groupValues[1].trim())) })
        add(Rule("(?:search|google|duckduckgo|look up|lookup)\\s+(?:for\\s+)?(?!(?:my\\s+)?(?:chats?|messages|contacts)\\b)(.+)", verbatim = true) {
            ToolCall("web_search", mapOf("query" to it.groupValues[1].trim().removeSuffix("?").trim()))
        })
        add(Rule("(?:find|look)\\s+(?:out\\s+)?(.+?)\\s+(?:online|on the web|on the internet)", verbatim = true) {
            ToolCall("web_search", mapOf("query" to it.groupValues[1].trim()))
        })

        // Status
        val charge = "(?:battery|charge|juice|power)"
        add(Rule("(?:what(?:'s| is)\\s+(?:my\\s+|the\\s+)?)?battery(?:\\s+(?:level|status|percentage|percent|life|at))?") { ToolCall("battery_status") })
        add(Rule("(?:how(?:'s| is)|check)\\s+(?:my\\s+|the\\s+)?battery(?:\\s+(?:doing|looking|level|life))?|how much $charge(?:\\s+(?:do i have|is there|have i got|does my phone have|i have|is|have i))?(?:\\s+left)?") { ToolCall("battery_status") })
        add(Rule("(?:is\\s+my\\s+phone|is\\s+it|am\\s+i|is\\s+the\\s+phone)\\s+(?:charging|charged|plugged in)|what\\s+percent(?:age)?\\s+(?:am i at|is my (?:phone|battery)|is the battery|is it)|do\\s+i\\s+need\\s+to\\s+charge(?:\\s+(?:my\\s+)?(?:phone|it))?") { ToolCall("battery_status") })
        add(Rule("(?:what(?:'s| is)\\s+the\\s+|got\\s+the\\s+|tell\\s+me\\s+the\\s+|the\\s+)?(?:current\\s+)?time(?:\\s+is\\s+it)?|what time is it|do you (?:know|have) (?:what time it is|the time)") {
            ToolCall("date_time", mapOf("what" to "time"))
        })
        add(Rule("(?:what(?:'s| is)\\s+|tell\\s+me\\s+)?(?:the\\s+|today's\\s+)?date(?:\\s+today)?|what(?:'s| is)\\s+(?:the\\s+date\\s+)?today(?:'s\\s+date)?|what day (?:is it|is today|of the week is it|is it today)|what month is it") {
            ToolCall("date_time", mapOf("what" to "date"))
        })

        // Open an app (last: "open"/"start" are also the first word of other commands). Never
        // "run a…"/"start an…": an app has a name, and "I want to run a nostr relay" isn't one.
        add(Rule("(?:open|launch|start|run|load|pull up|bring up|fire up|open up)\\s+(?!(?:a|an|some|another|this|that|my\\s+own|our\\s+own)\\s)(?:the\\s+|my\\s+)?(.+?)(?:\\s+app(?:lication)?)?") {
            ToolCall("open_app", mapOf("name" to it.groupValues[1]))
        })
    }
}
