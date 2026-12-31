package app.shuttle.assistant.engine

/**
 * Situations and loose wordings that mean a phone command: "it's pitch black in this closet"
 * (flashlight on), "the baby just fell asleep" (Do Not Disturb), "my laptop needs to get online
 * through my phone" (hotspot), "the pasta needs nine minutes" (a timer), "any word from Jake"
 * (notifications).
 *
 * The model handled these before, slowly and not always right (it often gave advice instead).
 * Each one here is rewritten into the plain command it means, which [CommandParser] then reads
 * as usual, so every action still goes through the same rules and checks. Only whole messages
 * that clearly mean one thing are caught; "I'm in the mood for pizza" isn't music. Pure Kotlin,
 * checked by the shared examples in `eval/routes.tsv`.
 */
object Situations {

    private class Meaning(pattern: String, val command: (MatchResult) -> String?) {
        val regex = Regex(pattern, RegexOption.IGNORE_CASE)
    }

    private const val PHONE = "(?:the\\s+|my\\s+|this\\s+)?(?:phone|thing|device|screen)"
    private const val GENRES = "lo-?fi|jazz|rock|pop|classical|hip[\\s-]?hop|rap|country|blues|metal|reggae|edm|house|techno|" +
        "r&b|rnb|soul|funk|indie|punk|folk|ambient|chill|disco|gospel|latin|k-?pop|dance|acoustic|piano|christmas"
    private const val PERSON = "(?:my\\s+)?(?:friend|laptop|tablet|computer|ipad|kid|kids|son|daughter|wife|husband|partner|mom|dad|work laptop|pc|mac|chromebook)"
    private const val DAY = "(today|tonight|tomorrow|(?:this\\s+|next\\s+|on\\s+)?(?:monday|tuesday|wednesday|thursday|friday|saturday|sunday)(?:\\s+(?:morning|afternoon|evening|night))?|this\\s+(?:morning|afternoon|evening|weekend))"

    private fun day(raw: String): String = raw.lowercase().removePrefix("on ").replace(Regex("\\s+(?:morning|afternoon|evening|night)$"), "")
        .let { if (it.startsWith("this ") && it != "this weekend") "today" else it }
        .let { if (it == "tonight") "today" else it }

    private val meanings = listOf(
        // Airplane mode.
        Meaning("(?:put|switch|set|turn)\\s+(?:the\\s+|my\\s+)?(?:phone\\s+)?(?:in(?:to)?|on|to)\\s+(?:plane|flight|airplane)\\s+mode|(?:plane|flight)\\s+mode(?:\\s+on)?|(?:we're|i'm|we\\s+are|i\\s+am)\\s+(?:taking\\s+off|boarding|about\\s+to\\s+take\\s+off)") { "turn on airplane mode" },
        Meaning("(?:plane|flight)\\s+mode\\s+off|(?:the\\s+)?wheels\\s+are\\s+down.*|(?:we|i)(?:'ve|\\s+have|\\s+just)?\\s+landed.*|(?:i'm|we're)\\s+off\\s+the\\s+plane.*|reconnect\\s+me") { "turn off airplane mode" },
        // Light.
        Meaning("(?:it's|its|it\\s+is)\\s+(?:pitch\\s+(?:black|dark)|so\\s+dark|too\\s+dark|really\\s+dark|dark)(?:\\s+(?:in|under|out)\\s+(?:here|there|this\\s+\\w+|the\\s+\\w+))?(?:\\s+(?:and\\s+)?i\\s+can't\\s+see)?|i\\s+can't\\s+see\\s+(?:anything|a\\s+thing)(?:\\s+in\\s+here)?|(?:i\\s+)?need\\s+(?:some\\s+)?light|(?:i\\s+)?can't\\s+find\\s+my\\s+\\w+\\s+in\\s+the\\s+dark") { "turn on the flashlight" },
        // The screen.
        Meaning("$PHONE(?:'s|\\s+is)?\\s+(?:blinding|burning)\\s+(?:me|my\\s+eyes)(?:\\s+at\\s+night)?|(?:this|the)\\s+white\\s+(?:background|screen)\\s+is\\s+(?:hurting|killing|burning)\\s+my\\s+eyes|(?:it's|the\\s+screen\\s+is)\\s+too\\s+white") { "turn on dark mode" },
        Meaning("$PHONE(?:'s|\\s+is)\\s+(?:way\\s+|much\\s+|far\\s+)?too\\s+bright|(?:it's|its)\\s+too\\s+bright\\s+to\\s+look\\s+at") { "turn the brightness down" },
        Meaning("$PHONE(?:'s|\\s+is)\\s+(?:way\\s+|much\\s+|far\\s+)?too\\s+(?:dim|dark)(?:\\s+to\\s+read)?|i\\s+can't\\s+see\\s+the\\s+screen") { "turn the brightness up" },
        // Sound.
        Meaning("(?:the\\s+|this\\s+)?(?:podcast|music|song|video|audio|sound|volume|movie|show)\\s+is\\s+(?:barely\\s+audible|too\\s+(?:quiet|soft|low))|i\\s+can(?:'t|\\s+barely)\\s+hear\\s+(?:it|this|that|anything|the\\s+\\w+)") { "turn the volume up" },
        Meaning("(?:the\\s+|this\\s+)?(?:podcast|music|song|video|audio|sound|volume|movie|show)\\s+is\\s+(?:way\\s+)?too\\s+loud|(?:it's|its)\\s+(?:way\\s+)?too\\s+loud|(?:this\\s+is\\s+)?(?:blasting|deafening)(?:\\s+me)?") { "turn the volume down" },
        // Quiet for a while.
        Meaning("(?:i'm|im|i\\s+am|we're|we\\s+are)\\s+(?:heading|going|walking|stepping|about\\s+to\\s+go)\\s+in(?:to)?\\s+(?:a|an|the|my)\\s+(?:movie|cinema|theater|theatre|meeting|interview|job\\s+interview|exam|test|class|lecture|church|service|funeral|wedding|concert|show|appointment)|(?:i'm|im|i\\s+am)\\s+in\\s+(?:a|an|the)\\s+(?:meeting|movie|cinema|theater|theatre|interview|exam|class|lecture)") { "turn on do not disturb" },
        Meaning("(?:the\\s+)?baby\\s+(?:just\\s+)?(?:fell\\s+asleep|is\\s+(?:asleep|sleeping)|is\\s+napping)(?:,?\\s+keep\\s+(?:this|it|the\\s+phone)(?:\\s+thing)?\\s+quiet)?|keep\\s+(?:this|it|the\\s+phone)(?:\\s+thing)?\\s+quiet|(?:don't|do\\s+not)\\s+let\\s+(?:anyone|anybody)\\s+(?:bother|disturb|call)\\s+me") { "turn on do not disturb" },
        Meaning("(?:nobody|no\\s+one|no-one)\\s+should\\s+(?:be\\s+able\\s+to\\s+)?(?:reach|call|bother|disturb)\\s+me(?:\\s+(?:until|till)\\s+(.+))?") { m ->
            val until = m.groupValues[1].trim().let { if (it == "lunch" || it == "lunchtime") "12pm" else it }
            if (until.isEmpty()) "turn on do not disturb" else "do not disturb until $until"
        },
        // Battery.
        Meaning("(?:my\\s+)?(?:battery|phone)(?:'s|\\s+is)\\s+(?:dying|almost\\s+dead|about\\s+to\\s+die|nearly\\s+dead|really\\s+low|so\\s+low|low)(?:,?\\s+help)?|(?:low\\s+power|power\\s+saving|battery\\s+saving)\\s+mode(?:\\s+on)?|save\\s+(?:my\\s+)?battery") { "turn on battery saver" },
        // Bluetooth.
        Meaning("(?:i\\s+want\\s+to\\s+|i'd\\s+like\\s+to\\s+|time\\s+to\\s+)?(?:use|connect|pair)\\s+(?:to\\s+)?(?:my\\s+)?(?:wireless\\s+|bluetooth\\s+)?(?:earbuds|headphones|airpods|buds|earphones|speaker|watch|headset|car)|(?:my\\s+)?(?:car(?:\\s+stereo|\\s+radio)?|speaker|headphones|earbuds)\\s+can't\\s+(?:find|see|connect\\s+to)\\s+(?:my\\s+)?phone") { "turn on bluetooth" },
        // Switches not needed: "going for a run, no need for wifi".
        Meaning("(?:.*?,\\s*)?(?:no\\s+need\\s+for|i\\s+don't\\s+need|don't\\s+need)\\s+(?:the\\s+)?(wifi|bluetooth|mobile\\s+data|data|location|nfc|hotspot)(?:\\s+(?:now|anymore|right\\s+now))?") { m ->
            "turn off ${m.groupValues[1].replace(Regex("^data$"), "mobile data")}"
        },
        // Hotspot.
        Meaning("$PERSON\\s+needs?\\s+(?:to\\s+(?:get\\s+online|use\\s+(?:my\\s+)?(?:internet|data))|internet|wifi|a\\s+connection|to\\s+connect)(?:\\s+(?:from|through|off|via)\\s+my\\s+phone)?|share\\s+my\\s+(?:internet|connection|data)(?:\\s+with\\s+.+)?|(?:let\\s+)?(?:my\\s+)?(?:laptop|tablet|computer)\\s+use\\s+my\\s+(?:phone's\\s+)?(?:internet|data)") { "turn on hotspot" },
        // Location.
        Meaning("stop\\s+(?:the\\s+phone\\s+|apps\\s+|it\\s+)?(?:from\\s+)?(?:knowing|tracking|seeing|sharing)\\s+(?:my\\s+)?(?:location|where\\s+i\\s+am)|stop\\s+tracking\\s+me|(?:don't|do\\s+not)\\s+track\\s+(?:me|my\\s+location)") { "turn off location" },
        // Rotation.
        Meaning("$PHONE\\s+keeps\\s+(?:flipping|rotating|turning|going)\\s+(?:sideways|around|landscape)(?:\\s+when\\s+i\\s+.+)?|lock\\s+(?:the\\s+)?(?:screen\\s+)?(?:rotation|orientation)|stop\\s+(?:the\\s+screen\\s+)?(?:from\\s+)?rotating") { "turn off auto-rotate" },
        // Timers.
        Meaning("(?:i\\s+need\\s+|give\\s+me\\s+)?(?:a\\s+)?(?:shout|nudge|ping|buzz|heads\\s+up)\\s+in\\s+(.+)|(?:ping|nudge|buzz)\\s+me\\s+in\\s+(.+)") { m -> "set a timer for ${m.groupValues[1].ifEmpty { m.groupValues[2] }}" },
        Meaning("(?:the\\s+|my\\s+)?(pasta|eggs?|rice|cookies|cake|pizza|bread|potatoes|chicken|steak|tea|coffee|laundry|roast|soup|oven|turkey|noodles|brownies|muffins|vegetables|veggies|fries)\\s+(?:needs?|takes?|has|have)\\s+(?:another\\s+|about\\s+|exactly\\s+)?(.+?)(?:\\s+(?:more|left))?") { m ->
            "set a timer for ${m.groupValues[2]} for the ${m.groupValues[1]}"
        },
        Meaning("how\\s+far\\s+along\\s+is\\s+my\\s+(?:countdown|timer)|what's\\s+left\\s+on\\s+(?:my|the)\\s+(?:countdown|timer)|how\\s+much\\s+(?:time\\s+)?(?:is\\s+)?left\\s+on\\s+(?:my|the)\\s+(?:countdown|timer)") { "how long is left on my timer" },
        // Alarms.
        Meaning("(?:i\\s+)?(?:can't|cannot|mustn't)\\s+(?:sleep\\s+in|sleep)\\s+(?:past|later\\s+than|after)\\s+(.+?)(?:\\s+tomorrow)?|(?:i\\s+)?(?:need|have)\\s+to\\s+be\\s+up\\s+(?:by|at)\\s+(.+?)(?:\\s+tomorrow)?|get\\s+me\\s+up\\s+(?:at|by)\\s+(.+)") { m ->
            "set an alarm for ${listOf(m.groupValues[1], m.groupValues[2], m.groupValues[3]).first { it.isNotEmpty() }}"
        },
        // Reminders.
        Meaning("jog\\s+my\\s+memory\\s+(?:about|on|to)\\s+(.+)|(?:make\\s+sure|don't\\s+let)\\s+i\\s+(?:remember|don't\\s+forget)\\s+(?:about\\s+|to\\s+)?(.+)") { m ->
            val what = m.groupValues[1].ifEmpty { m.groupValues[2] }
            if (m.groupValues[1].isNotEmpty()) "remind me about $what" else "remind me to $what"
        },
        // Who's been in touch.
        Meaning("(?:have|did)\\s+i\\s+(?:heard|hear|get|got)\\s+(?:from\\s+)?(?:anybody|anyone|anything)(?:\\s+(?:today|lately|yet))?|any\\s+(?:word|news)\\s+from\\s+.+|(?:anything|did\\s+i\\s+get\\s+anything)\\s+from\\s+.+|did\\s+(?:anybody|anyone)\\s+(?:try\\s+to\\s+)?(?:reach|message|text|contact)\\s+me|(?:has|did)\\s+.+\\s+(?:texted|messaged|written|text|message|write)(?:\\s+me)?(?:\\s+back)?") { "read my notifications" },
        Meaning("who\\s+was\\s+(?:that\\s+)?calling(?:\\s+(?:me|earlier|before|just\\s+now))*|did\\s+(?:anybody|anyone|someone)\\s+call(?:\\s+me)?(?:\\s+(?:earlier|today|while\\s+.+))?|who\\s+(?:just\\s+)?rang(?:\\s+me)?") { "who called me" },
        // Weather.
        Meaning("what's\\s+it\\s+like\\s+out(?:side|\\s+there)?(?:\\s+$DAY)?|is\\s+it\\s+(?:going\\s+to\\s+be\\s+|gonna\\s+be\\s+)?(?:nasty|nice|bad|good|horrible|lovely|miserable|grim)\\s+out(?:side|\\s+there)?(?:\\s+later)?(?:\\s+$DAY)?|how's\\s+it\\s+(?:looking\\s+)?out(?:side|\\s+there)?") { m ->
            val d = m.groupValues.drop(1).firstOrNull { it.isNotEmpty() }
            if (d == null) "what's the weather" else "what's the weather ${day(d)}"
        },
        // Music, only when it's plainly music.
        Meaning("(?:i'm\\s+|i\\s+am\\s+)?in\\s+the\\s+mood\\s+for\\s+(?:some\\s+)?($GENRES)(?:\\s+music)?|(?:i\\s+)?(?:fancy|feel\\s+like)\\s+(?:a\\s+bit\\s+of\\s+|some\\s+)?($GENRES)(?:\\s+music)?|(?:i'm\\s+|i\\s+am\\s+)?in\\s+the\\s+mood\\s+for\\s+(?:some\\s+)?(.+?)\\s+(?:music|songs|tunes)|(?:i\\s+)?(?:fancy|feel\\s+like)\\s+(?:listening\\s+to|hearing)\\s+(?:some\\s+)?(.+)") { m ->
            "play ${m.groupValues.drop(1).first { it.isNotEmpty() }}"
        },
        // Calendar.
        Meaning("(?:am\\s+i|are\\s+we)\\s+(?:doing\\s+anything|busy|free|up\\s+to\\s+anything)\\s+$DAY|what\\s+(?:have\\s+i|do\\s+i\\s+have|am\\s+i\\s+doing|have\\s+we)\\s+(?:got\\s+)?(?:on\\s+|planned\\s+|going\\s+on\\s+)?$DAY|is\\s+my\\s+(morning|afternoon|evening|day|weekend)\\s+(?:free|busy|open|clear)|(?:do\\s+i\\s+have|have\\s+i\\s+got)\\s+(?:anything|plans|something)\\s+(?:on\\s+|planned\\s+)?$DAY") { m ->
            val g = m.groupValues.drop(1).firstOrNull { it.isNotEmpty() } ?: return@Meaning null
            val d = when (g.lowercase()) { "morning", "afternoon", "evening", "day" -> "today"; "weekend" -> "this weekend"; else -> day(g) }
            "what's on my calendar $d"
        },
        Meaning("when(?:'s|\\s+is)\\s+my\\s+next\\s+(?:meeting|appointment|event|thing)|what's\\s+(?:my\\s+)?next\\s+(?:meeting|appointment|event)(?:\\s+on\\s+my\\s+calendar)?") { "what's on my calendar" },
        // Phone actions and pages.
        Meaning("how\\s+long\\s+(?:to|will\\s+it\\s+take\\s+to|does\\s+it\\s+take\\s+to)\\s+(?:drive|get|walk)\\s+to\\s+(.+)") { m -> "navigate to ${m.groupValues[1]}" },
        Meaning("what(?:'s|\\s+is)\\s+my\\s+(?:own\\s+)?(?:phone\\s+)?number|what\\s+(?:version\\s+of\\s+)?android\\s+(?:version\\s+)?(?:do\\s+i\\s+have|am\\s+i\\s+(?:on|running))|what(?:'s|\\s+is)\\s+my\\s+android\\s+version|what\\s+phone\\s+(?:do\\s+i\\s+have|is\\s+this)") { "open about phone settings" },
        Meaning("how\\s+much\\s+(?:storage|space)\\s+(?:do\\s+i\\s+have|is\\s+(?:left|free)|have\\s+i\\s+got)(?:\\s+left)?|(?:is\\s+)?my\\s+(?:phone|storage)\\s+(?:is\\s+)?(?:full|almost\\s+full)|am\\s+i\\s+running\\s+out\\s+of\\s+(?:storage|space)") { "open storage settings" },
    )

    /**
     * The plain command [text] means (already through [CommandParser.normalize]), or null. One
     * command, except "nobody should reach me until lunch", which is read as Do Not Disturb
     * with a reminder to turn it off.
     */
    fun command(text: String): String? {
        val s = text.trim().removeSuffix(".").removeSuffix("!").trim()
        for (m in meanings) {
            val match = m.regex.matchEntire(s) ?: continue
            m.command(match)?.let { return it }
        }
        return null
    }
}
