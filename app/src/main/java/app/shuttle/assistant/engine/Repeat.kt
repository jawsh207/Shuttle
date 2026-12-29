package app.shuttle.assistant.engine

import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * How a reminder repeats: "every 4 hours", "every day at 8", "every weekday at 7am", "on
 * Mondays and Thursdays at 6pm", "every morning". Either a fixed gap ([everyMinutes]) or
 * certain days at a time of day ([days], [time]).
 *
 * Reminders are Shuttle's own, so a repeat is just the next one being set each time one goes
 * off (`tools/Reminders.kt`); nothing else on the phone needs to know. Only the quick rules
 * set repeats: the model's tool list doesn't offer them, so its instructions are unchanged.
 * Pure Kotlin, so it's unit-tested.
 */
data class Repeat(val everyMinutes: Long = 0, val days: Set<DayOfWeek> = emptySet(), val time: LocalTime? = null) {

    /** When it first goes off, after [now]. */
    fun first(now: LocalDateTime): LocalDateTime = when {
        days.isNotEmpty() -> nextOnDays(now)
        time != null -> now.toLocalDate().atTime(time).let { if (it.isAfter(now)) it else it.plusDays(1) }
        else -> now.plusMinutes(everyMinutes)
    }

    /** When it goes off after [previous]; later than [now], skipping any missed while the phone was off. */
    fun next(previous: LocalDateTime, now: LocalDateTime): LocalDateTime {
        if (days.isNotEmpty()) return nextOnDays(maxOf(previous, now))
        var at = previous.plusMinutes(everyMinutes)
        if (!at.isAfter(now)) {
            val missed = java.time.Duration.between(at, now).toMinutes() / everyMinutes + 1
            at = at.plusMinutes(missed * everyMinutes)
        }
        return at
    }

    private fun nextOnDays(after: LocalDateTime): LocalDateTime {
        val t = time ?: LocalTime.of(9, 0)
        var day = after.toLocalDate()
        repeat(8) {
            val at = day.atTime(t)
            if (day.dayOfWeek in days && at.isAfter(after)) return at
            day = day.plusDays(1)
        }
        error("No day in $days")
    }

    /** "every 4 hours", "every day at 8:00 AM", "every weekday at 7:00 AM"; [clock] writes a time. */
    fun describe(clock: (LocalTime) -> String): String {
        val at = time?.let { " at ${clock(it)}" }.orEmpty()
        if (days.isEmpty()) {
            val m = everyMinutes
            return when {
                m % (7 * 1440) == 0L -> if (m == 7L * 1440) "every week$at" else "every ${m / (7 * 1440)} weeks$at"
                m % 1440 == 0L -> if (m == 1440L) "every day$at" else "every ${m / 1440} days$at"
                m % 60 == 0L -> if (m == 60L) "every hour" else "every ${m / 60} hours"
                else -> "every $m minutes"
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
            (time?.let { "@$it" } ?: "")

    companion object {
        /** Anything shorter is a nag, not a reminder. */
        const val SHORTEST_MINUTES = 5L

        private val WEEKDAYS = DayOfWeek.entries.take(5).toSet()
        private val WEEKEND = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)
        private val PARTS = mapOf("morning" to LocalTime.of(9, 0), "afternoon" to LocalTime.of(15, 0), "evening" to LocalTime.of(18, 0), "night" to LocalTime.of(20, 0))
        private val DAY_NAMES = mapOf(
            "monday" to DayOfWeek.MONDAY, "tuesday" to DayOfWeek.TUESDAY, "wednesday" to DayOfWeek.WEDNESDAY,
            "thursday" to DayOfWeek.THURSDAY, "friday" to DayOfWeek.FRIDAY, "saturday" to DayOfWeek.SATURDAY, "sunday" to DayOfWeek.SUNDAY,
        )
        private val NUMBERS = mapOf("a" to 1, "an" to 1, "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6, "eight" to 8, "ten" to 10, "twelve" to 12, "fifteen" to 15, "twenty" to 20, "thirty" to 30, "forty five" to 45, "other" to 2)

        fun decode(s: String): Repeat? = runCatching {
            val time = s.substringAfter('@', "").takeIf { it.isNotEmpty() }?.let(LocalTime::parse)
            val body = s.substringBefore('@')
            when (body.firstOrNull()) {
                'm' -> Repeat(everyMinutes = body.drop(1).toLong(), time = time)
                'd' -> Repeat(days = body.drop(1).split(',').map { DayOfWeek.of(it.toInt()) }.toSet(), time = time)
                else -> null
            }
        }.getOrNull()

        /**
         * The repeat in words such as "every 4 hours" or "on weekdays at 7", or null when they
         * aren't one (or come round more often than every [SHORTEST_MINUTES] minutes).
         */
        fun parse(words: String, now: LocalDateTime): Repeat? {
            val s = words.trim().lowercase().replace('’', '\'').trimEnd('.', '?', '!')
            // "… at 8", "… at 7:30am": the time of day, read as a reminder time would be.
            val atMatch = Regex("^(.+?)\\s+at\\s+(.+)$").matchEntire(s)
            val head = atMatch?.groupValues?.get(1) ?: s
            val time = atMatch?.groupValues?.get(2)?.let { t -> When.parse("today at $t", now)?.takeIf { it.timeGiven }?.at?.toLocalTime() ?: return null }
            Regex("^(?:every|each)\\s+(?:(\\d+|[a-z]+(?: five)?)\\s+)?(minute|min|hour|hr|day|week)s?$").matchEntire(head)?.let { m ->
                val n = m.groupValues[1].let { if (it.isEmpty()) 1 else it.toIntOrNull() ?: NUMBERS[it] ?: return null }
                val unit = when (m.groupValues[2]) { "minute", "min" -> 1L; "hour", "hr" -> 60L; "day" -> 1440L; else -> 7L * 1440 }
                if (n * unit < SHORTEST_MINUTES) return null
                if (unit < 1440 && time != null) return null
                return if (unit == 1440L && n == 1) Repeat(days = DayOfWeek.entries.toSet(), time = time ?: LocalTime.of(9, 0))
                else Repeat(everyMinutes = n * unit, time = time)
            }
            if (head == "hourly") return if (time == null) Repeat(everyMinutes = 60) else null
            if (head == "daily" || head == "each day" || head == "every day" || head == "every single day") {
                return Repeat(days = DayOfWeek.entries.toSet(), time = time ?: LocalTime.of(9, 0))
            }
            Regex("^(?:every|each)\\s+(morning|afternoon|evening|night)$").matchEntire(head)?.let { m ->
                return Repeat(days = DayOfWeek.entries.toSet(), time = time ?: PARTS.getValue(m.groupValues[1]))
            }
            // Without "every", only the plural repeats: "on Fridays" does, "on Friday" is one day.
            val every = Regex("^(?:every|each)\\s").containsMatchIn(head)
            Regex("^(?:every|each|on)?\\s*(weekday|weekend)(s?)(?:\\s+(morning|afternoon|evening|night)s?)?$").matchEntire(head)?.let { m ->
                if (!every && m.groupValues[2].isEmpty()) return null
                val t = time ?: m.groupValues[3].takeIf { it.isNotEmpty() }?.let { PARTS.getValue(it) } ?: LocalTime.of(9, 0)
                return Repeat(days = if (m.groupValues[1] == "weekday") WEEKDAYS else WEEKEND, time = t)
            }
            // "every Monday", "on Mondays and Thursdays", "Tuesdays".
            Regex("^(?:every|each|on)?\\s*((?:[a-z]+day)s?(?:(?:\\s*,\\s*|\\s+and\\s+|\\s*,\\s*and\\s+)[a-z]+days?)*)(?:\\s+(morning|afternoon|evening|night)s?)?$").matchEntire(head)?.let { m ->
                val said = m.groupValues[1].split(Regex("\\s*,\\s*and\\s+|\\s*,\\s*|\\s+and\\s+")).map { it.trim() }
                if (!every && said.any { !it.endsWith("s") }) return null
                val names = said.map { it.removeSuffix("s") }
                val days = names.map { DAY_NAMES[it] ?: return null }.toSet()
                val t = time ?: m.groupValues[2].takeIf { it.isNotEmpty() }?.let { PARTS.getValue(it) } ?: LocalTime.of(9, 0)
                return Repeat(days = days, time = t)
            }
            return null
        }
    }
}
