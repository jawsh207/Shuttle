package app.shuttle.assistant.engine

import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * How a reminder repeats: "every 4 hours", "every day at 8", "twice a day", "every weekday at
 * 7am", "on Mondays and Thursdays at 6pm", "every morning". Either a fixed gap ([everyMinutes])
 * or certain days at one or more times of day ([days], [times]).
 *
 * Reminders are Shuttle's own, so a repeat is just the next one being set each time one goes
 * off (`tools/Reminders.kt`); nothing else on the phone needs to know. Only the quick rules
 * set repeats: the model's tool list doesn't offer them, so its instructions are unchanged.
 *
 * Quiet hours: one that comes round every few minutes or hours doesn't go off between
 * [QUIET_FROM] and [QUIET_UNTIL]; the one that would is moved to [QUIET_UNTIL], and the beat
 * carries on from there. "Even at night" ([allNight]) turns that off. Times the user named
 * ("every day at 11pm") are kept as said. Pure Kotlin, so it's unit-tested.
 */
data class Repeat(
    val everyMinutes: Long = 0,
    val days: Set<DayOfWeek> = emptySet(),
    val times: List<LocalTime> = emptyList(),
    val allNight: Boolean = false,
) {

    private val quiet: Boolean get() = !allNight && days.isEmpty() && everyMinutes in 1 until 1440

    /** When it first goes off, after [now]. */
    fun first(now: LocalDateTime): LocalDateTime = when {
        days.isNotEmpty() -> nextOnDays(now)
        times.isNotEmpty() -> times.sorted().map { now.toLocalDate().atTime(it) }.firstOrNull { it.isAfter(now) }
            ?: now.toLocalDate().plusDays(1).atTime(times.min())
        else -> wake(now.plusMinutes(everyMinutes))
    }

    /** When it goes off after [previous]; later than [now], skipping any missed while the phone was off. */
    fun next(previous: LocalDateTime, now: LocalDateTime): LocalDateTime {
        if (days.isNotEmpty()) return nextOnDays(maxOf(previous, now))
        var at = previous.plusMinutes(everyMinutes)
        if (!at.isAfter(now)) {
            val missed = java.time.Duration.between(at, now).toMinutes() / everyMinutes + 1
            at = at.plusMinutes(missed * everyMinutes)
        }
        return wake(at)
    }

    /** [at], or the end of quiet hours if it falls in them. */
    private fun wake(at: LocalDateTime): LocalDateTime {
        if (!quiet) return at
        val t = at.toLocalTime()
        return when {
            t < QUIET_UNTIL -> at.toLocalDate().atTime(QUIET_UNTIL)
            t >= QUIET_FROM -> at.toLocalDate().plusDays(1).atTime(QUIET_UNTIL)
            else -> at
        }
    }

    private fun nextOnDays(after: LocalDateTime): LocalDateTime {
        val ts = times.ifEmpty { listOf(LocalTime.of(9, 0)) }.sorted()
        var day = after.toLocalDate()
        repeat(8) {
            if (day.dayOfWeek in days) ts.map { day.atTime(it) }.firstOrNull { it.isAfter(after) }?.let { return it }
            day = day.plusDays(1)
        }
        error("No day in $days")
    }

    /** "every 4 hours", "every day at 8:00 AM and 8:00 PM", "every weekday at 7:00 AM"; [clock] writes a time. */
    fun describe(clock: (LocalTime) -> String): String {
        val at = if (times.isEmpty()) "" else " at " + times.sorted().map(clock).let {
            if (it.size == 1) it[0] else it.dropLast(1).joinToString(", ") + " and " + it.last()
        }
        if (days.isEmpty()) {
            val m = everyMinutes
            val gap = when {
                m % (7 * 1440) == 0L -> if (m == 7L * 1440) "every week$at" else "every ${m / (7 * 1440)} weeks$at"
                m % 1440 == 0L -> if (m == 1440L) "every day$at" else "every ${m / 1440} days$at"
                m % 60 == 0L -> if (m == 60L) "every hour" else "every ${m / 60} hours"
                else -> "every $m minutes"
            }
            return when {
                quiet -> "$gap, except from ${clock(QUIET_FROM)} to ${clock(QUIET_UNTIL)}"
                allNight && m < 1440 -> "$gap, day and night"
                else -> gap
            }
        }
        val names = when (days) {
            DayOfWeek.entries.toSet() -> "every day"
            WEEKDAYS -> "every weekday"
            WEEKEND -> "every weekend day"
            else -> "every " + DayOfWeek.entries.filter { it in days }.joinToString(" and ") {
                it.name.lowercase().replaceFirstChar { c -> c.uppercase() }
            }
        }
        return names + at
    }

    /** For storage, read back by [decode]. */
    fun encode(): String =
        (if (days.isEmpty()) "m$everyMinutes" else "d" + days.sorted().joinToString(",") { it.value.toString() }) +
            (if (times.isEmpty()) "" else "@" + times.joinToString(",")) + (if (allNight) "!" else "")

    companion object {
        /** Anything shorter is a nag, not a reminder. */
        const val SHORTEST_MINUTES = 5L

        val QUIET_FROM: LocalTime = LocalTime.of(22, 0)
        val QUIET_UNTIL: LocalTime = LocalTime.of(7, 0)

        private val WEEKDAYS = DayOfWeek.entries.take(5).toSet()
        private val WEEKEND = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)
        private val EVERY_DAY = DayOfWeek.entries.toSet()
        private val PARTS = mapOf("morning" to LocalTime.of(9, 0), "afternoon" to LocalTime.of(15, 0), "evening" to LocalTime.of(18, 0), "night" to LocalTime.of(20, 0))
        private val DAY_NAMES = mapOf(
            "monday" to DayOfWeek.MONDAY, "tuesday" to DayOfWeek.TUESDAY, "wednesday" to DayOfWeek.WEDNESDAY,
            "thursday" to DayOfWeek.THURSDAY, "friday" to DayOfWeek.FRIDAY, "saturday" to DayOfWeek.SATURDAY, "sunday" to DayOfWeek.SUNDAY,
        )
        private val NUMBERS = mapOf(
            "a" to 1, "an" to 1, "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6, "eight" to 8, "ten" to 10,
            "twelve" to 12, "fifteen" to 15, "twenty" to 20, "thirty" to 30, "forty five" to 45, "other" to 2,
        )

        /** "Twice a day" and the like, spread over the waking day; more than eight isn't a schedule. */
        private val TIMES_A_DAY = mapOf(
            1 to listOf(9), 2 to listOf(9, 21), 3 to listOf(8, 14, 20), 4 to listOf(8, 12, 16, 20),
            5 to listOf(8, 11, 14, 17, 20), 6 to listOf(7, 10, 13, 16, 19, 22),
            7 to listOf(8, 10, 12, 14, 16, 18, 20), 8 to listOf(7, 9, 11, 13, 15, 17, 19, 21),
        ).mapValues { (_, hours) -> hours.map { LocalTime.of(it, 0) } }
        private val COUNTS = mapOf("once" to 1, "twice" to 2, "thrice" to 3, "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6, "seven" to 7, "eight" to 8)

        private val ALL_NIGHT = Regex("(?:,\\s*)?\\b(?:even\\s+(?:at|during\\s+the|through\\s+the)\\s+night|even\\s+overnight|through\\s+the\\s+night|day\\s+and\\s+night|around\\s+the\\s+clock|24/7|all\\s+night(?:\\s+long)?)$")

        /**
         * "stand up even at night" → ("stand up", true): "even at night" can come after what to
         * be reminded of, so the rules move it back to the repeat.
         */
        fun splitAllNight(text: String): Pair<String, Boolean> {
            val t = text.trim()
            val found = ALL_NIGHT.find(t.lowercase()) ?: return t to false
            return t.substring(0, found.range.first).trim().trimEnd(',') to true
        }

        fun decode(s: String): Repeat? = runCatching {
            val allNight = s.endsWith("!")
            val body = s.removeSuffix("!")
            val times = body.substringAfter('@', "").takeIf { it.isNotEmpty() }?.split(',')?.map(LocalTime::parse).orEmpty()
            val head = body.substringBefore('@')
            when (head.firstOrNull()) {
                'm' -> Repeat(everyMinutes = head.drop(1).toLong(), times = times, allNight = allNight)
                'd' -> Repeat(days = head.drop(1).split(',').map { DayOfWeek.of(it.toInt()) }.toSet(), times = times, allNight = allNight)
                else -> null
            }
        }.getOrNull()

        /**
         * "8", "7:30am", "8 and 8", "9am, 1pm and 6pm": the times of day said, or null if any
         * isn't one. The same hour twice without am or pm ("8 and 8") means morning and evening.
         */
        private fun timesOf(words: String, now: LocalDateTime): List<LocalTime>? {
            val said = words.split(Regex("\\s*,\\s*and\\s+|\\s*,\\s*|\\s+and\\s+")).map { it.trim() }.filter { it.isNotEmpty() }
            val times = said.map { w -> When.parse("today at $w", now)?.takeIf { it.timeGiven }?.at?.toLocalTime() ?: return null }
            if (times.size == 2 && times[0] == times[1] && said.none { Regex("[ap]\\.?m", RegexOption.IGNORE_CASE).containsMatchIn(it) }) {
                val h = times[0].hour % 12
                return listOf(LocalTime.of(h, times[0].minute), LocalTime.of(h + 12, times[0].minute))
            }
            return times.distinct()
        }

        /**
         * The repeat in words such as "every 4 hours", "twice a day" or "on weekdays at 7", or
         * null when they aren't one (or come round more often than every [SHORTEST_MINUTES] minutes).
         */
        fun parse(words: String, now: LocalDateTime): Repeat? {
            var s = words.trim().lowercase().replace('’', '\'').trimEnd('.', '?', '!').trim()
            val allNight = ALL_NIGHT.containsMatchIn(s)
            s = s.replace(ALL_NIGHT, "").trim().trimEnd(',')
            // "… at 8", "… at 8 and 8": the times of day.
            val atMatch = Regex("^(.+?)\\s+at\\s+(.+)$").matchEntire(s)
            val head = atMatch?.groupValues?.get(1) ?: s
            val times = atMatch?.groupValues?.get(2)?.let { timesOf(it, now) ?: return null }.orEmpty()
            Regex("^(?:every|each)\\s+(?:(\\d+|[a-z]+(?: five)?)\\s+)?(minute|min|hour|hr|day|week)s?$").matchEntire(head)?.let { m ->
                val n = m.groupValues[1].let { if (it.isEmpty()) 1 else it.toIntOrNull() ?: NUMBERS[it] ?: return null }
                val unit = when (m.groupValues[2]) { "minute", "min" -> 1L; "hour", "hr" -> 60L; "day" -> 1440L; else -> 7L * 1440 }
                if (n * unit < SHORTEST_MINUTES) return null
                if (unit < 1440 && times.isNotEmpty()) return null
                return if (unit == 1440L && n == 1) Repeat(days = EVERY_DAY, times = times.ifEmpty { listOf(LocalTime.of(9, 0)) })
                else Repeat(everyMinutes = n * unit, times = times, allNight = allNight)
            }
            if (head == "hourly") return if (times.isEmpty()) Repeat(everyMinutes = 60, allNight = allNight) else null
            if (head == "daily" || head == "each day" || head == "every day" || head == "every single day") {
                return Repeat(days = EVERY_DAY, times = times.ifEmpty { listOf(LocalTime.of(9, 0)) })
            }
            // "Twice a day", "three times daily", "once a day": at the times said, or spread over the day.
            Regex("^(once|twice|thrice|(?:one|two|three|four|five|six|seven|eight|\\d+)\\s+times)\\s+(?:a|per|each)\\s+day$|^(once|twice|thrice|(?:one|two|three|four|five|six|seven|eight|\\d+)\\s+times)\\s+daily$").matchEntire(head)?.let { m ->
                val word = m.groupValues[1].ifEmpty { m.groupValues[2] }.removeSuffix(" times")
                val n = COUNTS[word] ?: word.toIntOrNull() ?: return null
                val spread = TIMES_A_DAY[n] ?: return null
                if (times.isNotEmpty() && times.size != n) return null
                return Repeat(days = EVERY_DAY, times = times.ifEmpty { spread })
            }
            // "Morning and night", "every morning and evening".
            Regex("^(?:every\\s+|each\\s+)?(morning|afternoon|evening|night)\\s+and\\s+(morning|afternoon|evening|night)$").matchEntire(head)?.let { m ->
                if (times.isNotEmpty()) return null
                return Repeat(days = EVERY_DAY, times = listOf(PARTS.getValue(m.groupValues[1]), PARTS.getValue(m.groupValues[2])).distinct())
            }
            Regex("^(?:every|each)\\s+(morning|afternoon|evening|night)$").matchEntire(head)?.let { m ->
                return Repeat(days = EVERY_DAY, times = times.ifEmpty { listOf(PARTS.getValue(m.groupValues[1])) })
            }
            // Without "every", only the plural repeats: "on Fridays" does, "on Friday" is one day.
            val every = Regex("^(?:every|each)\\s").containsMatchIn(head)
            Regex("^(?:every|each|on)?\\s*(weekday|weekend)(s?)(?:\\s+(morning|afternoon|evening|night)s?)?$").matchEntire(head)?.let { m ->
                if (!every && m.groupValues[2].isEmpty()) return null
                val t = times.ifEmpty { listOf(m.groupValues[3].takeIf { it.isNotEmpty() }?.let { PARTS.getValue(it) } ?: LocalTime.of(9, 0)) }
                return Repeat(days = if (m.groupValues[1] == "weekday") WEEKDAYS else WEEKEND, times = t)
            }
            // "every Monday", "on Mondays and Thursdays", "Tuesdays".
            Regex("^(?:every|each|on)?\\s*((?:[a-z]+day)s?(?:(?:\\s*,\\s*|\\s+and\\s+|\\s*,\\s*and\\s+)[a-z]+days?)*)(?:\\s+(morning|afternoon|evening|night)s?)?$").matchEntire(head)?.let { m ->
                val said = m.groupValues[1].split(Regex("\\s*,\\s*and\\s+|\\s*,\\s*|\\s+and\\s+")).map { it.trim() }
                if (!every && said.any { !it.endsWith("s") }) return null
                val days = said.map { DAY_NAMES[it.removeSuffix("s")] ?: return null }.toSet()
                val t = times.ifEmpty { listOf(m.groupValues[2].takeIf { it.isNotEmpty() }?.let { PARTS.getValue(it) } ?: LocalTime.of(9, 0)) }
                return Repeat(days = days, times = t)
            }
            return null
        }
    }
}
