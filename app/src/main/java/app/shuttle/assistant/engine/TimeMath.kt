package app.shuttle.assistant.engine

import java.time.Duration
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Clock sums answered exactly: "what time will it be in 90 minutes", "3 hours after 2pm",
 * "how long until 5pm", "hours between 9am and 5:30pm", "3pm Eastern in London", "time
 * difference between New York and Tokyo".
 *
 * Like [DateMath], part of [InstantAnswers], because the model gets these wrong; a question
 * is only answered when all of it is understood. A time without am or pm means its next
 * occurrence for "until", and is shown without am or pm in a sum ("20 minutes before 8" is
 * 7:40). Places and zone names come from [InstantAnswers.zone]. Pure Kotlin, unit-tested.
 */
object TimeMath {

    private class Clock(val time: LocalTime, val meridiem: Boolean)

    private const val CLOCK = "(noon|midnight|\\d{1,2}(?::\\d{2})?\\s*(?:am|pm|a\\.m\\.|p\\.m\\.)?)"

    private fun clock(text: String): Clock? {
        val s = text.trim().removeSuffix(" o'clock").replace(".", "")
        if (s == "noon" || s == "midday") return Clock(LocalTime.NOON, true)
        if (s == "midnight") return Clock(LocalTime.MIDNIGHT, true)
        val m = Regex("^(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm)?$").find(s) ?: return null
        var h = m.groupValues[1].toInt()
        val min = m.groupValues[2].ifEmpty { "0" }.toInt()
        if (min > 59) return null
        val mer = m.groupValues[3]
        if (mer.isNotEmpty()) {
            if (h !in 1..12) return null
            if (mer == "pm" && h != 12) h += 12
            if (mer == "am" && h == 12) h = 0
        } else if (h > 23) return null
        // A plain "14:30" is a 24-hour time, so it's exact too.
        return Clock(LocalTime.of(h, min), mer.isNotEmpty() || h > 12 || h == 0 || m.groupValues[1].startsWith("0"))
    }

    /** "90 minutes", "2 hours", "1 hour and 15 minutes", "1.5 hours", "an hour", "half an hour". */
    private fun duration(text: String): Duration? {
        val s = text.trim().replace(Regex("^(?:an?|one)\\s+(hour|minute)"), "1 $1").replace("half an hour", "30 minutes").replace("an hour and a half", "90 minutes")
        val m = Regex("^(?:(\\d+(?:\\.\\d+)?)\\s*(?:hours?|hrs?|h))?(?:\\s*(?:and\\s+)?(\\d+)\\s*(?:minutes?|mins?|m))?$").find(s) ?: return null
        if (m.groupValues[1].isEmpty() && m.groupValues[2].isEmpty()) return null
        val minutes = (m.groupValues[1].toDoubleOrNull() ?: 0.0) * 60 + (m.groupValues[2].toLongOrNull() ?: 0L)
        return Duration.ofMinutes(Math.round(minutes))
    }

    private fun show(t: LocalTime, meridiem: Boolean, use24h: Boolean): String = when {
        use24h -> t.format(DateTimeFormatter.ofPattern("H:mm", Locale.US))
        meridiem -> t.format(DateTimeFormatter.ofPattern("h:mm a", Locale.US))
        else -> t.format(DateTimeFormatter.ofPattern("h:mm", Locale.US))
    }

    private fun length(d: Duration): String {
        val h = d.toHours()
        val m = d.toMinutes() % 60
        return listOfNotNull(
            if (h > 0) "$h hour${if (h == 1L) "" else "s"}" else null,
            if (m > 0 || h == 0L) "$m minute${if (m == 1L) "" else "s"}" else null,
        ).joinToString(" ")
    }

    /** The answer, or null. [question] is already lower case with numbers as digits. */
    fun answer(question: String, now: ZonedDateTime, use24h: Boolean = false): String? {
        val s = question.trim().removeSuffix(".")
        return later(s, now, use24h) ?: sum(s, use24h) ?: until(s, now, use24h) ?: between(s) ?: convert(s, now, use24h) ?: difference(s, now)
    }

    /** "what time will it be in 90 minutes", "4 hours from now", "the time in 2 hours". */
    private fun later(s: String, now: ZonedDateTime, use24h: Boolean): String? {
        val m = Regex("^(?:what time (?:will|would) it be|what time is it|what(?:'s| is| will be) the time|the time|time)\\s+in\\s+(.+?)(?:\\s+from now)?$").find(s)
            ?: Regex("^(?:what(?:'s| is)\\s+)?(?:the time\\s+)?(.+?)\\s+from now$").find(s)
            ?: return null
        val d = duration(m.groupValues[1]) ?: return null
        val at = now.plus(d)
        val day = when (at.toLocalDate()) {
            now.toLocalDate() -> ""
            now.toLocalDate().plusDays(1) -> " tomorrow"
            else -> " on " + at.format(DateTimeFormatter.ofPattern("EEEE, MMMM d", Locale.US))
        }
        return "In ${length(d)} it'll be **${show(at.toLocalTime(), true, use24h)}**$day."
    }

    /** "3 hours after 2pm", "20 minutes before 8", "2pm plus 45 minutes". */
    private fun sum(s: String, use24h: Boolean): String? {
        val q = s.replace(Regex("^(?:what(?:'s| is)|whats|what time is)\\s+"), "")
        val (d, back, c) = Regex("^(.+?)\\s+(after|before|from|past)\\s+$CLOCK$").find(q)?.let { m ->
            Triple(duration(m.groupValues[1]) ?: return null, m.groupValues[2] == "before", clock(m.groupValues[3]) ?: return null)
        } ?: Regex("^$CLOCK\\s+(plus|minus|\\+|-)\\s+(.+)$").find(q)?.let { m ->
            Triple(duration(m.groupValues[3]) ?: return null, m.groupValues[2] == "minus" || m.groupValues[2] == "-", clock(m.groupValues[1]) ?: return null)
        } ?: return null
        val end = if (back) c.time.minus(d) else c.time.plus(d)
        return "${length(d).replaceFirstChar { it.uppercase() }} ${if (back) "before" else "after"} ${show(c.time, c.meridiem, use24h)} is **${show(end, c.meridiem, use24h)}**."
    }

    /** "how long until 5pm", "hours until midnight", "how many minutes till 6:30". */
    private fun until(s: String, now: ZonedDateTime, use24h: Boolean): String? {
        val m = Regex("^(?:how long|how much time|how many (?:hours|minutes)|hours|minutes|time)\\s+(?:is it\\s+|is there\\s+|are there\\s+|left\\s+|is left\\s+)?(?:until|till|til|to|before)\\s+$CLOCK$").find(s) ?: return null
        val c = clock(m.groupValues[1]) ?: return null
        val here = now.toLocalTime().withSecond(0).withNano(0)
        // Without am or pm, whichever of the two comes first.
        val choices = if (c.meridiem) listOf(c.time) else listOf(c.time, c.time.plusHours(12))
        val wait = choices.map { t -> Duration.between(here, t).let { if (it.isNegative || it.isZero) it.plusDays(1) else it } }.minOrNull()!!
        val target = here.plus(wait)
        val name = when (target) { LocalTime.MIDNIGHT -> "midnight"; LocalTime.NOON -> "noon"; else -> show(target, true, use24h) }
        return "**${length(wait)}** until $name."
    }

    /** "how many hours between 9am and 5:30pm", "how long from 9 to 5". */
    private fun between(s: String): String? {
        val m = Regex("^(?:how long|how much time|how many (?:hours|minutes)|hours|time)\\s+(?:is it\\s+|is there\\s+|are there\\s+)?(?:between|from)\\s+$CLOCK\\s+(?:and|to|until|till)\\s+$CLOCK$").find(s) ?: return null
        val a = clock(m.groupValues[1]) ?: return null
        val b = clock(m.groupValues[2]) ?: return null
        var d = Duration.between(a.time, b.time)
        // "9 to 5": past noon, then; otherwise the next day.
        if (d.isNegative || d.isZero) d = if (!b.meridiem && d.plusHours(12).let { !it.isNegative && !it.isZero }) d.plusHours(12) else d.plusDays(1)
        return "**${length(d)}**."
    }

    /** "3pm eastern in london", "what time is 9am pst in new york", "noon utc to tokyo time". */
    private fun convert(s: String, now: ZonedDateTime, use24h: Boolean): String? {
        val q = s.replace(Regex("^(?:what(?:'s| is)|whats|what time is|convert)\\s+"), "")
        val m = Regex("^$CLOCK\\s+(.+?)\\s+(?:in|to|into)\\s+(.+?)$").find(q) ?: return null
        val c = clock(m.groupValues[1])?.takeIf { it.meridiem || m.groupValues[1].contains(':') } ?: return null
        val fromText = m.groupValues[2].removeSuffix(" time")
        val from: ZoneId = if (fromText in setOf("here", "my time", "local", "local time")) now.zone else InstantAnswers.zone(fromText) ?: return null
        val to = InstantAnswers.zone(m.groupValues[3]) ?: return null
        val at = now.withZoneSameInstant(from).with(c.time).withZoneSameInstant(to)
        val day = when (at.toLocalDate().compareTo(now.withZoneSameInstant(from).toLocalDate())) {
            0 -> ""
            1 -> " the next day"
            else -> " the day before"
        }
        val fromName = when {
            fromText in setOf("here", "my time", "local", "local time") -> "here"
            // "3:00 PM Eastern", "9:00 AM PST": a zone, not a place.
            fromText in zoneWords -> InstantAnswers.placeName(fromText)
            else -> "in " + InstantAnswers.placeName(fromText)
        }
        return "${show(c.time, true, use24h)} $fromName is **${show(at.toLocalTime(), true, use24h)}**$day in ${InstantAnswers.placeName(m.groupValues[3])}."
    }

    private val zoneWords = setOf("eastern", "central", "mountain", "pacific", "utc", "gmt", "est", "edt", "et", "cst", "cdt", "ct", "mst", "mdt", "mt", "pst", "pdt", "pt", "bst", "cet", "jst", "ist", "aest")

    /** "time difference between new york and tokyo", "how many hours ahead is london". */
    private fun difference(s: String, now: ZonedDateTime): String? {
        val (aText, bText) = Regex("^(?:what(?:'s| is)\\s+)?(?:the\\s+)?time difference (?:between|from)\\s+(.+?)\\s+(?:and|to)\\s+(.+)$").find(s)?.let { it.groupValues[1] to it.groupValues[2] }
            ?: Regex("^how (?:many hours|far) (?:ahead|behind) is\\s+(.+?)(?:\\s+(?:of|from|than)\\s+(.+))?$").find(s)?.let { it.groupValues[1] to it.groupValues[2] }
            ?: Regex("^(?:what(?:'s| is)\\s+)?(?:the\\s+)?time difference (?:with|to|in)\\s+(.+)$").find(s)?.let { it.groupValues[1] to "" }
            ?: return null
        val a = InstantAnswers.zone(aText) ?: return null
        val b = if (bText.isEmpty()) now.zone else InstantAnswers.zone(bText) ?: return null
        val minutes = (a.rules.getOffset(now.toInstant()).totalSeconds - b.rules.getOffset(now.toInstant()).totalSeconds) / 60
        val aName = InstantAnswers.placeName(aText)
        val bName = if (bText.isEmpty()) "you" else InstantAnswers.placeName(bText)
        if (minutes == 0) return "$aName and ${if (bText.isEmpty()) "you" else bName} are on the same time right now."
        val h = kotlin.math.abs(minutes) / 60
        val mm = kotlin.math.abs(minutes) % 60
        val amount = (if (h > 0) "$h hour${if (h == 1) "" else "s"}" else "") + (if (mm > 0) "${if (h > 0) " " else ""}$mm minutes" else "")
        return "$aName is **$amount ${if (minutes > 0) "ahead of" else "behind"}** $bName right now."
    }
}
