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

    private fun nth(y: Int, month: Int, n: Int, day: DayOfWeek) = LocalDate.of(y, month, 1).with(TemporalAdjusters.dayOfWeekInMonth(n, day))
    private fun lastOf(y: Int, month: Int, day: DayOfWeek) = LocalDate.of(y, month, 1).with(TemporalAdjusters.lastInMonth(day))

    /** Easter Sunday (Western), by the anonymous Gregorian computus. */
    fun easter(y: Int): LocalDate {
        val a = y % 19; val b = y / 100; val c = y % 100; val d = b / 4; val e = b % 4
        val f = (b + 8) / 25; val g = (b - f + 1) / 3; val h = (19 * a + b - d - g + 15) % 30
        val i = c / 4; val k = c % 4; val l = (32 + 2 * e + 2 * i - h - k) % 7; val m = (a + 11 * h + 22 * l) / 451
        return LocalDate.of(y, (h + l - 7 * m + 114) / 31, (h + l - 7 * m + 114) % 31 + 1)
    }

    /** Holidays by name (US where it matters), each a date in a given year. */
    private val holidays: List<Pair<String, (Int) -> LocalDate>> = listOf(
        "christmas eve" to { y -> LocalDate.of(y, 12, 24) },
        "christmas(?: day)?|xmas" to { y -> LocalDate.of(y, 12, 25) },
        "new year'?s eve" to { y -> LocalDate.of(y, 12, 31) },
        "new year'?s(?: day)?|the new year" to { y -> LocalDate.of(y, 1, 1) },
        "halloween" to { y -> LocalDate.of(y, 10, 31) },
        "valentine'?s(?: day)?" to { y -> LocalDate.of(y, 2, 14) },
        "(?:st\\.? |saint )?patrick'?s day" to { y -> LocalDate.of(y, 3, 17) },
        "juneteenth" to { y -> LocalDate.of(y, 6, 19) },
        "(?:the )?4th of july|july 4th|independence day" to { y -> LocalDate.of(y, 7, 4) },
        "veterans'? day" to { y -> LocalDate.of(y, 11, 11) },
        "thanksgiving(?: day)?" to { y -> nth(y, 11, 4, DayOfWeek.THURSDAY) },
        "black friday" to { y -> nth(y, 11, 4, DayOfWeek.THURSDAY).plusDays(1) },
        "easter(?: sunday)?" to { y -> easter(y) },
        "good friday" to { y -> easter(y).minusDays(2) },
        "mother'?s day" to { y -> nth(y, 5, 2, DayOfWeek.SUNDAY) },
        "father'?s day" to { y -> nth(y, 6, 3, DayOfWeek.SUNDAY) },
        "memorial day" to { y -> lastOf(y, 5, DayOfWeek.MONDAY) },
        "labou?r day" to { y -> nth(y, 9, 1, DayOfWeek.MONDAY) },
        "(?:mlk|martin luther king(?: jr\\.?)?)(?: jr\\.?)?(?: day)?" to { y -> nth(y, 1, 3, DayOfWeek.MONDAY) },
        "presidents'? day" to { y -> nth(y, 2, 3, DayOfWeek.MONDAY) },
        "(?:columbus|indigenous peoples'?) day" to { y -> nth(y, 10, 2, DayOfWeek.MONDAY) },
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
        Regex("^(?:(next|this|last|on)\\s+)?(monday|tuesday|wednesday|thursday|friday|saturday|sunday)$").find(s)?.let { m ->
            val dow = DayOfWeek.valueOf(m.groupValues[2].uppercase())
            return when (m.groupValues[1]) {
                "last" -> today.with(TemporalAdjusters.previous(dow))
                // "next Friday" on a Wednesday is this week's, as in reminders (When.day).
                "next" -> today.with(TemporalAdjusters.next(dow))
                else -> today.with(TemporalAdjusters.nextOrSame(dow))
            }
        }
        if (s == "next week") return today.plusWeeks(1)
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
            val m = Regex("^(?:$names)(?:\\s+(?:in\\s+)?(\\d{4}|this year|next year|last year))?$").find(s) ?: continue
            when (val y = m.groupValues[1]) {
                "" -> {}
                "this year" -> return on(today.year)
                "next year" -> return on(today.year + 1)
                "last year" -> return on(today.year - 1)
                else -> return on(y.toInt())
            }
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
        return calendar(question.trim(), today) ?: offset(s, today) ?: between(s, today) ?: weekday(question.trim(), today) ?: named(question.trim(), today)
    }

    private val monthPattern = "(${Month.entries.joinToString("|") { it.name.lowercase() }}|jan|feb|mar|apr|jun|jul|aug|sep|sept|oct|nov|dec)"

    /** The year, week, leap years, days in a month, days left, and ages. */
    private fun calendar(q: String, today: LocalDate): String? {
        val s = q.removeSuffix(".").trim()
        if (Regex("^(?:what(?:'s| is)?|whats|which)\\s+(?:the\\s+)?(?:current\\s+)?year(?:\\s+is\\s+it)?(?:\\s+now)?$").matches(s)) return "It's ${today.year}."
        if (Regex("^(?:what(?:'s| is)?|whats|which)\\s+(?:the\\s+)?(?:current\\s+)?month(?:\\s+is\\s+it)?(?:\\s+now)?$").matches(s)) {
            return "It's ${today.month.name.lowercase().replaceFirstChar { it.uppercase() }} ${today.year}."
        }
        if (Regex("^(?:what(?:'s| is)?|whats|which)\\s+(?:the\\s+)?(?:current\\s+)?week(?:\\s+number)?(?:\\s+(?:is\\s+it|of\\s+the\\s+year|are\\s+we\\s+in))*(?:\\s+(?:now|today))?$").matches(s)) {
            val week = today.get(java.time.temporal.IsoFields.WEEK_OF_WEEK_BASED_YEAR)
            return "It's week **$week** of ${today.get(java.time.temporal.IsoFields.WEEK_BASED_YEAR)} (weeks starting Monday, as in ISO 8601)."
        }
        if (Regex("^(?:what(?:'s| is)?|whats)\\s+(?:the\\s+)?day of the year(?:\\s+is\\s+it)?(?:\\s+today)?$").matches(s)) {
            return "Today is day **${today.dayOfYear}** of ${today.lengthOfYear()}."
        }
        Regex("^(?:is|was|will)\\s+(\\d{4}|this year|next year|last year)\\s+(?:be\\s+)?a\\s+leap\\s+year$").find(s)?.let { m ->
            val y = when (m.groupValues[1]) { "this year" -> today.year; "next year" -> today.year + 1; "last year" -> today.year - 1; else -> m.groupValues[1].toInt() }
            val leap = java.time.Year.isLeap(y.toLong())
            return if (leap) "Yes, $y is a leap year: February has 29 days." else "No, $y isn't a leap year: February has 28 days."
        }
        Regex("^(?:when(?:'s| is)\\s+the\\s+next\\s+leap\\s+year)$").find(s)?.let {
            val y = generateSequence(today.year + 1) { it + 1 }.first { java.time.Year.isLeap(it.toLong()) }
            return "The next leap year is $y."
        }
        Regex("^how many days (?:are\\s+)?(?:in|does|has)\\s+$monthPattern(?:\\s+(\\d{4}|this year|next year))?(?:\\s+have)?$").find(s)?.let { m ->
            val month = months.getValue(m.groupValues[1])
            val y = when (m.groupValues[2]) { "", "this year" -> today.year; "next year" -> today.year + 1; else -> m.groupValues[2].toInt() }
            val n = java.time.YearMonth.of(y, month).lengthOfMonth()
            val name = month.name.lowercase().replaceFirstChar { it.uppercase() }
            return if (month == Month.FEBRUARY) "February $y has **$n days**." else "$name has **$n days**."
        }
        Regex("^how many days (?:are\\s+)?(?:in|does)\\s+(\\d{4}|this year|next year)(?:\\s+have)?$").find(s)?.let { m ->
            val y = when (m.groupValues[1]) { "this year" -> today.year; "next year" -> today.year + 1; else -> m.groupValues[1].toInt() }
            return "$y has **${java.time.Year.of(y).length()} days**."
        }
        Regex("^(?:how many\\s+)?days\\s+(?:are\\s+)?(?:left|remaining)\\s+(?:in|until the end of|till the end of)\\s+(?:the|this)\\s+(year|month)$|^how many days (?:until|till|to) the end of the (year|month)$").find(s)?.let { m ->
            val which = m.groupValues[1].ifEmpty { m.groupValues[2] }
            val end = if (which == "year") today.with(TemporalAdjusters.lastDayOfYear()) else today.with(TemporalAdjusters.lastDayOfMonth())
            val n = ChronoUnit.DAYS.between(today, end)
            return "${span(n)} left in the $which after today (it ends ${show(end)})."
        }
        return age(s, today)
    }

    /**
     * "how old is someone born in 1990", "how old am I if I was born on 5/3/1990", "how old will
     * I be in 2030 if I was born in 1985". With only a year, both possible ages.
     */
    private fun age(s: String, today: LocalDate): String? {
        val m = Regex("^how old (?:is|am|are|would|will|was)\\s+(?:someone|somebody|a person|i|you|he|she|they)(?:\\s+be)?(?:\\s+(?:in|on|by)\\s+(.+?))?\\s+(?:if\\s+(?:i|you|he|she|they)\\s+(?:was|were)\\s+|who\\s+was\\s+|who\\s+were\\s+)?born\\s+(?:in|on)\\s+(.+?)(?:\\s+(?:in|on|by)\\s+(.+))?$").find(s) ?: return null
        val atText = m.groupValues[1].ifEmpty { m.groupValues[3] }
        val bornText = m.groupValues[2]
        val at = if (atText.isEmpty()) today else Regex("^\\d{4}$").find(atText)?.let { LocalDate.of(it.value.toInt(), 12, 31) } ?: date(atText, today, Toward.NEXT) ?: return null
        val yearOnly = Regex("^\\d{4}$").matches(bornText)
        if (yearOnly) {
            val y = bornText.toInt()
            if (atText.matches(Regex("^\\d{4}$"))) {
                val older = atText.toInt() - y
                return if (older < 0) null else "**$older** after the birthday in $atText (${older - 1} before it)."
            }
            val older = at.year - y
            if (older < 0) return null
            return "**$older** after this year's birthday, ${older - 1} before it."
        }
        val born = date(bornText, today, Toward.LAST) ?: return null
        val years = ChronoUnit.YEARS.between(born, at)
        if (years < 0) return null
        return "**$years** years old" + (if (atText.isEmpty()) "" else " on ${show(at)}") + " (born ${show(born)})."
    }

    /** "when is easter 2027", "what's the date next friday", "when is mother's day": the date itself. */
    private fun named(q: String, today: LocalDate): String? {
        val m = Regex("^(?:when(?:'s| is| was| will be)|what(?:'s| is)\\s+the\\s+date(?:\\s+(?:of|on|for))?|what\\s+date\\s+(?:is|was))\\s+(.+?)(?:\\s+this\\s+year)?$").find(q) ?: return null
        val text = m.groupValues[1].removeSuffix(" this year")
        val thisYear = q.endsWith(" this year")
        // Numbers alone ("when is 5/1") are left to sums and the model: nothing to work out.
        if (Regex("^[\\d/.-]+$").matches(text)) return null
        val d = date(if (thisYear) "$text this year" else text, today, Toward.NEXT)
            ?: (if (thisYear) date(text, today, Toward.NEXT) else null)
            ?: return null
        val name = text.split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }
        return when {
            d == today -> "$name is today, ${show(d)}."
            d.isBefore(today) -> "$name was ${show(d)}."
            else -> "$name is **${show(d)}**."
        }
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
