package app.shuttle.assistant.engine

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.Month
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.util.Locale

/**
 * Calendar sums answered exactly: "30 days after 11/28/2026", "2 weeks from today", "90 days
 * before March 1", "how many days until Christmas", "days between 1/5 and 3/20", "what day of
 * the week is July 4, 2027".
 *
 * A small model gets these wrong (it once put 30 days after November 28 on December 17) and,
 * asked to check, counts out loud in circles; a calendar can't. Part of [InstantAnswers]: a
 * question is only answered when all of it is understood, so anything else still goes to the
 * model. Dates with slashes are read month first (11/28), as in the US. A date without a year
 * is its next occurrence, or its last one after "since" or "ago". Pure Kotlin, unit-tested.
 */
object DateMath {

    private enum class Toward { NEXT, LAST }

    private val months = Month.entries.associateBy { it.name.lowercase() } +
        Month.entries.associateBy { it.name.lowercase().take(3) } + mapOf("sept" to Month.SEPTEMBER)
    private val monthNames = months.keys.sortedByDescending { it.length }.joinToString("|")

    private val long = DateTimeFormatter.ofPattern("EEEE, MMMM d, yyyy", Locale.ENGLISH)
    private fun show(d: LocalDate) = d.format(long)

    // --- Reading a date ------------------------------------------------------------------------

    private val holidays: Map<String, (Int) -> LocalDate> = mapOf(
        "christmas eve" to { y -> LocalDate.of(y, 12, 24) },
        "christmas(?: day)?|xmas" to { y -> LocalDate.of(y, 12, 25) },
        "new year'?s eve" to { y -> LocalDate.of(y, 12, 31) },
        "new year'?s(?: day)?|the new year" to { y -> LocalDate.of(y, 1, 1) },
        "halloween" to { y -> LocalDate.of(y, 10, 31) },
        "valentine'?s(?: day)?" to { y -> LocalDate.of(y, 2, 14) },
        "(?:the )?4th of july|july 4th|independence day" to { y -> LocalDate.of(y, 7, 4) },
        "thanksgiving" to { y -> LocalDate.of(y, 11, 1).with(TemporalAdjusters.dayOfWeekInMonth(4, DayOfWeek.THURSDAY)) },
    )

    private fun year(text: String): Int = text.toInt().let { if (text.length == 2) 2000 + it else it }

    /** The date [text] names, all of it, or null. */
    private fun date(text: String, today: LocalDate, toward: Toward): LocalDate? {
        val s = text.trim().removePrefix("the ").removeSuffix(".").trim()
        fun fit(month: Int, day: Int, y: String?): LocalDate? {
            if (y != null) return runCatching { LocalDate.of(year(y), month, day) }.getOrNull()
            val d = runCatching { LocalDate.of(today.year, month, day) }.getOrNull()
                ?: runCatching { LocalDate.of(today.year + if (toward == Toward.NEXT) 1 else -1, month, day) }.getOrNull()
                ?: return null
            return when {
                toward == Toward.NEXT && d.isBefore(today) -> d.plusYears(1)
                toward == Toward.LAST && d.isAfter(today) -> d.minusYears(1)
                else -> d
            }
        }
        when (s) {
            "today", "now", "today's date" -> return today
            "tomorrow" -> return today.plusDays(1)
            "yesterday" -> return today.minusDays(1)
        }
        // 11/28/2026, 11/28/26, 11/28, 11-28-2026
        Regex("^(\\d{1,2})[/.-](\\d{1,2})(?:[/.-](\\d{4}|\\d{2}))?$").find(s)?.let { m ->
            return fit(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].ifEmpty { null })
        }
        // 2026-11-28
        Regex("^(\\d{4})-(\\d{1,2})-(\\d{1,2})$").find(s)?.let { m ->
            return runCatching { LocalDate.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt()) }.getOrNull()
        }
        // November 28, 2026 / nov 28th / 28 november 2026 / 28th of november
        val dayPart = "(\\d{1,2})(?:st|nd|rd|th)?"
        Regex("^(?:(?:mon|tues|wednes|thurs|fri|satur|sun)day,?\\s+)?($monthNames)\\.?\\s+$dayPart(?:,?\\s+(\\d{4}))?$").find(s)?.let { m ->
            return fit(months.getValue(m.groupValues[1]).value, m.groupValues[2].toInt(), m.groupValues[3].ifEmpty { null })
        }
        Regex("^$dayPart\\s+(?:of\\s+)?($monthNames)\\.?(?:,?\\s+(\\d{4}))?$").find(s)?.let { m ->
            return fit(months.getValue(m.groupValues[2]).value, m.groupValues[1].toInt(), m.groupValues[3].ifEmpty { null })
        }
        for ((names, on) in holidays) {
            val m = Regex("^(?:$names)(?:\\s+(\\d{4}))?$").find(s) ?: continue
            m.groupValues[1].takeIf { it.isNotEmpty() }?.let { return on(it.toInt()) }
            val d = on(today.year)
            return when {
                toward == Toward.NEXT && d.isBefore(today) -> on(today.year + 1)
                toward == Toward.LAST && d.isAfter(today) -> on(today.year - 1)
                else -> d
            }
        }
        return null
    }

    // --- Questions -------------------------------------------------------------------------------

    private val unit = "(days?|weeks?|months?|years?)"

    private fun add(d: LocalDate, n: Long, unitWord: String): LocalDate = when (unitWord.trimEnd('s')) {
        "day" -> d.plusDays(n)
        "week" -> d.plusWeeks(n)
        "month" -> d.plusMonths(n)
        else -> d.plusYears(n)
    }

    private fun amount(n: Long, unitWord: String) = "$n ${unitWord.trimEnd('s')}" + if (n == 1L) "" else "s"

    /** The answer, or null when [question] (already lower case, numbers as digits) isn't one. */
    fun answer(question: String, today: LocalDate): String? {
        val s = question.trim()
            .replace(Regex("^(?:what(?:'s| is| will be| was)|whats|which|tell me)\\s+(?:the\\s+)?(?:date\\s+)?(?:is\\s+|will it be\\s+|was it\\s+)?"), "")
            .replace(Regex("^(?:what\\s+)?date\\s+(?:is|was|will it be)\\s+(?:it\\s+)?"), "")
            .replace(Regex("^when\\s+is\\s+"), "")
            .trim()
        return offset(s, today) ?: between(s, today) ?: weekday(question.trim(), today)
    }

    /** "30 days after 11/28/2026", "2 weeks from today", "in 90 days", "10 days ago", "march 1 minus 90 days". */
    private fun offset(s: String, today: LocalDate): String? {
        Regex("^(?:in\\s+)?(\\d{1,5})\\s+$unit\\s+(from now|from today|ago|time|from|after|past|since|before|prior to|earlier than)(?:\\s+(.+))?$").find(s)?.let { m ->
            val n = m.groupValues[1].toLong()
            val word = m.groupValues[2]
            val rel = m.groupValues[3]
            val rest = m.groupValues[4]
            val back = rel in setOf("ago", "before", "prior to", "earlier than")
            val start = when {
                rel in setOf("from now", "from today", "ago", "time") && rest.isEmpty() -> today
                rest.isEmpty() -> return null
                else -> date(rest, today, Toward.NEXT) ?: return null
            }
            // "10 days ago 5/1" isn't a question this understands. ("28 days later" is a film.)
            if ((rel in setOf("ago", "time") || rel.startsWith("from ")) && rest.isNotEmpty()) return null
            val end = add(start, if (back) -n else n, word)
            val from = if (start == today && rest in setOf("", "today", "now")) "today (${show(today)})" else show(start)
            return "${amount(n, word).replaceFirstChar { it.uppercase() }} ${if (back) "before" else "after"} $from is **${show(end)}**."
        }
        Regex("^in\\s+(\\d{1,5})\\s+$unit$").find(s)?.let { m ->
            return offset("${m.groupValues[1]} ${m.groupValues[2]} from now", today)
        }
        Regex("^(.+?)\\s+(plus|\\+|minus|-)\\s+(\\d{1,5})\\s+$unit$").find(s)?.let { m ->
            val start = date(m.groupValues[1], today, Toward.NEXT) ?: return null
            val back = m.groupValues[2] == "minus" || m.groupValues[2] == "-"
            val n = m.groupValues[3].toLong()
            val end = add(start, if (back) -n else n, m.groupValues[4])
            return "${amount(n, m.groupValues[4]).replaceFirstChar { it.uppercase() }} ${if (back) "before" else "after"} ${show(start)} is **${show(end)}**."
        }
        return null
    }

    private fun span(days: Long): String {
        val d = kotlin.math.abs(days)
        val weeks = if (d >= 14) " (${d / 7} week${if (d / 7 == 1L) "" else "s"}" + (if (d % 7 != 0L) " and ${d % 7} day${if (d % 7 == 1L) "" else "s"})" else ")") else ""
        return "**$d day${if (d == 1L) "" else "s"}**$weeks"
    }

    /** "how many days until christmas", "days between 1/5 and 3/20", "how long since 6/1/2026". */
    private fun between(s: String, today: LocalDate): String? {
        val q = s.replace(Regex("^(?:how many|number of)\\s+(?:days|weeks|months)\\s+(?:is it\\s+|are there\\s+|left\\s+|is\\s+)?"), "days ")
            .replace(Regex("^how long\\s+(?:is it\\s+)?"), "days ")
            .replace(Regex("^days\\s+(?:left\\s+|remaining\\s+)?"), "days ")
        if (!q.startsWith("days ")) return null
        val r = q.removePrefix("days ").trim().removeSuffix(" left").removeSuffix(" from now").removeSuffix(" from today")
        Regex("^(?:between|from)\\s+(.+?)\\s+(?:and|to|until|till|til)\\s+(.+)$").find(r)?.let { m ->
            val a = date(m.groupValues[1], today, Toward.NEXT) ?: return null
            val b = date(m.groupValues[2], today, Toward.NEXT)?.let { if (it.isBefore(a) && !Regex("\\d{4}").containsMatchIn(m.groupValues[2])) it.plusYears(1) else it } ?: return null
            return "${span(ChronoUnit.DAYS.between(a, b))} from ${show(a)} to ${show(b)}."
        }
        Regex("^(?:until|till|til|to|before|left until)\\s+(.+)$").find(r)?.let { m ->
            val d = date(m.groupValues[1], today, Toward.NEXT) ?: return null
            val n = ChronoUnit.DAYS.between(today, d)
            return when {
                n == 0L -> "That's today, ${show(d)}."
                n < 0 -> "${show(d)} was ${span(n)} ago."
                else -> "${span(n)} until ${show(d)}."
            }
        }
        Regex("^(?:since|ago was|has it been since)\\s+(.+)$").find(r)?.let { m ->
            val d = date(m.groupValues[1], today, Toward.LAST) ?: return null
            val n = ChronoUnit.DAYS.between(d, today)
            return if (n < 0) "${show(d)} is ${span(n)} away." else "${span(n)} since ${show(d)}."
        }
        return null
    }

    /** "what day of the week is july 4 2027", "what day was 11/28/2026", "what day does christmas fall on". */
    private fun weekday(s: String, today: LocalDate): String? {
        val m = Regex("^(?:what|which)\\s+day(?:\\s+of\\s+the\\s+week)?\\s+(?:is|was|will|does|did)\\s+(.+?)(?:\\s+(?:be|fall on|land on|fall|on))?$").find(s)
            ?: Regex("^(?:what\\s+day\\s+(?:of\\s+the\\s+week\\s+)?is\\s+it\\s+on|day of the week for)\\s+(.+)$").find(s)
            ?: return null
        val text = m.groupValues[1]
        if (text in setOf("it", "today", "it today")) return "Today is ${show(today)}."
        val d = date(text, today, Toward.NEXT) ?: return null
        val tense = if (d.isBefore(today)) "was" else "is"
        return "${d.format(DateTimeFormatter.ofPattern("MMMM d, yyyy", Locale.ENGLISH))} $tense a **${d.dayOfWeek.name.lowercase().replaceFirstChar { it.uppercase() }}**."
    }

    /**
     * Shown when the answer is questioned ("double check", "are you sure"): the same answer,
     * with a day offset counted month by month so it can be checked by eye.
     */
    fun working(question: String, today: LocalDate): String? {
        val result = answer(question, today) ?: return null
        val m = Regex("^(?:in\\s+)?(\\d{1,5})\\s+days?\\s+(after|from|past|since)\\s+(.+)$").find(
            question.trim().replace(Regex("^(?:what(?:'s| is)|whats)\\s+(?:the\\s+)?(?:date\\s+)?"), ""),
        )
        val steps = m?.let {
            val n = it.groupValues[1].toLong()
            val start = date(it.groupValues[3], today, Toward.NEXT) ?: return@let null
            if (n > 120) return@let null
            buildList {
                var at = start
                var left = n
                while (left > 0) {
                    // To the end of this month first, then a month (or what's left) at a time.
                    val toEnd = ChronoUnit.DAYS.between(at, at.with(TemporalAdjusters.lastDayOfMonth()))
                    val step = minOf(left, if (toEnd > 0) toEnd else at.plusMonths(1).lengthOfMonth().toLong())
                    at = at.plusDays(step)
                    left -= step
                    add("$step day${if (step == 1L) "" else "s"} to ${show(at)}")
                }
            }.joinToString("\n") { line -> "- $line" }
        }
        return "Checked against the calendar, so it's exact: $result" + if (steps.isNullOrEmpty()) "" else "\n\n$steps"
    }
}
