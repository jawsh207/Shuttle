package app.shuttle.assistant.engine

import java.util.Locale
import kotlin.math.abs
import kotlin.math.pow
import kotlin.random.Random

/**
 * More questions with one right answer, part of [InstantAnswers]: shares ("what percent is 30
 * of 120", "half of 350", "double 45"), factorials, averages, rounding, fractions and
 * decimals, powers said in words ("2 to the 10th"), Roman numerals, letter counts, loan
 * payments and compound interest, and chance (a coin, dice, a number between two).
 *
 * A small model gets most of these wrong, and it can't be random: asked to flip a coin, it
 * tends to say the same side every time. A question is only answered when all of it is
 * understood. Pure Kotlin, unit-tested; [random] can be fixed in tests.
 */
object Numbers {

    var random: Random = Random.Default

    private const val N = "(-?\\d+(?:\\.\\d+)?)"

    private fun f(v: Double) = InstantAnswers.format(v)
    private fun money(v: Double) = String.format(Locale.US, "$%,.2f", v)

    /** The answer, or null. [q] is lower case with numbers as digits and "$" and "dollars" kept. */
    fun answer(q: String): String? {
        val s = q.trim().removeSuffix(".")
            .replace(Regex("^(?:what(?:'s| is| are)|whats|calculate|work out|find|give me|tell me)\\s+(?:the\\s+)?"), "")
            .trim()
        return share(s) ?: words(s) ?: factorial(s) ?: average(s) ?: rounding(s) ?: fraction(s) ?: roman(s) ?: letters(q.trim()) ?: loan(s) ?: chance(s)
    }

    /** "what percent is 30 of 120", "30 out of 120 as a percentage", "30 is what percent of 120". */
    private fun share(s: String): String? {
        val m = Regex("^(?:what\\s+)?(?:percent(?:age)?)\\s+(?:is|of)\\s+$N\\s+(?:of|out of|from)\\s+$N$").find(s)
            ?: Regex("^$N\\s+(?:out\\s+of|of|from)\\s+$N\\s+(?:as\\s+an?\\s+|in\\s+)?(?:percent(?:age)?|%)$").find(s)
            ?: Regex("^$N\\s+is\\s+what\\s+(?:percent(?:age)?|%)\\s+of\\s+$N$").find(s)
            ?: Regex("^(?:what\\s+)?percent(?:age)?\\s+of\\s+$N\\s+is\\s+$N$").find(s)?.let { m ->
                // "what percentage of 120 is 30": the parts come the other way round.
                return pct(m.groupValues[2].toDouble(), m.groupValues[1].toDouble())
            }
            ?: return null
        return pct(m.groupValues[1].toDouble(), m.groupValues[2].toDouble())
    }

    private fun pct(part: Double, whole: Double): String? {
        if (whole == 0.0) return null
        return "${f(part)} is **${f(Math.round(part / whole * 10000) / 100.0)}%** of ${f(whole)}."
    }

    /** "half of 350", "a third of 90", "a quarter of 60", "double 45", "triple 12", "twice 30", "2 to the 10th". */
    private fun words(s: String): String? {
        Regex("^(?:an?\\s+|one\\s+)?(half|third|quarter|fourth|fifth|tenth)\\s+of\\s+(\\$?)$N$").find(s)?.let { m ->
            val d = mapOf("half" to 2, "third" to 3, "quarter" to 4, "fourth" to 4, "fifth" to 5, "tenth" to 10).getValue(m.groupValues[1])
            val v = m.groupValues[3].toDouble() / d
            return if (m.groupValues[2].isNotEmpty()) money(v) else f(v)
        }
        Regex("^(?:(\\d+)\\s+|two\\s+)?(thirds|quarters)\\s+of\\s+(\\$?)$N$").find(s)?.let { m ->
            val k = m.groupValues[1].ifEmpty { "2" }.toDouble()
            val d = if (m.groupValues[2] == "thirds") 3 else 4
            val v = m.groupValues[4].toDouble() * k / d
            return if (m.groupValues[3].isNotEmpty()) money(v) else f(v)
        }
        Regex("^(double|triple|quadruple|twice|halve)\\s+(\\$?)$N$").find(s)?.let { m ->
            val k = mapOf("double" to 2.0, "twice" to 2.0, "triple" to 3.0, "quadruple" to 4.0, "halve" to 0.5).getValue(m.groupValues[1])
            val v = m.groupValues[3].toDouble() * k
            return if (m.groupValues[2].isNotEmpty()) money(v) else f(v)
        }
        Regex("^$N\\s+(?:to\\s+the|to\\s+the\\s+power\\s+of|to\\s+the\\s+power)\\s+(\\d+)(?:st|nd|rd|th)?(?:\\s+power)?$").find(s)?.let { m ->
            return f(m.groupValues[1].toDouble().pow(m.groupValues[2].toDouble()))
        }
        return null
    }

    /** "7 factorial", "7!", "factorial of 7". Up to 20!, which still fits exactly. */
    private fun factorial(s: String): String? {
        val m = Regex("^(?:(\\d+)\\s*(?:factorial|!)|factorial\\s+(?:of\\s+)?(\\d+))$").find(s) ?: return null
        val n = m.groupValues[1].ifEmpty { m.groupValues[2] }.toInt()
        if (n > 20) return null
        val v = (1..n).fold(1L) { a, b -> a * b }
        return "$n! = **${String.format(Locale.US, "%,d", v)}**"
    }

    /** "average of 4 8 15 16 23 42", "mean of 3, 5 and 10", "median of 1 7 3", "sum of 4, 5, 6". */
    private fun average(s: String): String? {
        val m = Regex("^(average|the average|mean|median|sum|total)\\s+of\\s+(.+)$").find(s) ?: return null
        val parts = m.groupValues[2].split(Regex("\\s*(?:,|\\band\\b|\\s)\\s*")).filter { it.isNotBlank() }
        val values = parts.map { it.removePrefix("$").toDoubleOrNull() ?: return null }
        if (values.size < 2) return null
        return when (m.groupValues[1].removePrefix("the ")) {
            "median" -> {
                val sorted = values.sorted()
                val mid = sorted.size / 2
                "The median is **${f(if (sorted.size % 2 == 0) (sorted[mid - 1] + sorted[mid]) / 2 else sorted[mid])}**."
            }
            "sum", "total" -> "The sum is **${f(values.sum())}**."
            else -> "The average is **${f(values.sum() / values.size)}** (${f(values.sum())} ÷ ${values.size})."
        }
    }

    /** "round 3.14159 to 2 decimal places", "round 1234 to the nearest hundred", "round 7.5". */
    private fun rounding(s: String): String? {
        val m = Regex("^round\\s+$N(?:\\s+(?:to|off to)\\s+(?:(\\d+)\\s+(?:decimal\\s+places?|decimals?|places?|dp)|(?:the\\s+)?nearest\\s+(whole(?:\\s+number)?|integer|ten|hundred|thousand|tenth|hundredth|cent|dollar)))?$").find(s) ?: return null
        val v = m.groupValues[1].toBigDecimal()
        val scale = when {
            m.groupValues[2].isNotEmpty() -> m.groupValues[2].toInt()
            else -> when (m.groupValues[3]) {
                "ten" -> -1; "hundred" -> -2; "thousand" -> -3; "tenth" -> 1; "hundredth", "cent" -> 2
                else -> 0
            }
        }
        val r = v.setScale(scale, java.math.RoundingMode.HALF_UP)
        return "**${if (scale <= 0) String.format(Locale.US, "%,d", r.setScale(0).toBigInteger()) else r.toPlainString()}**"
    }

    /** "0.75 as a fraction", "3/8 as a decimal", "3/8 as a percentage", "simplify 6/8". */
    private fun fraction(s: String): String? {
        Regex("^(\\d+)\\s*/\\s*(\\d+)\\s+(?:as|in|to)\\s+(?:an?\\s+)?(decimal|percent(?:age)?|%)$").find(s)?.let { m ->
            val d = m.groupValues[2].toDouble()
            if (d == 0.0) return null
            val v = m.groupValues[1].toDouble() / d
            return if (m.groupValues[3] == "decimal") "${m.groupValues[1]}/${m.groupValues[2]} = **${f(v)}**" else "${m.groupValues[1]}/${m.groupValues[2]} = **${f(v * 100)}%**"
        }
        Regex("^(\\d*\\.\\d+|\\d+(?:\\.\\d+)?)\\s*(%)?\\s+(?:as|in|to)\\s+(?:an?\\s+)?fraction$").find(s)?.let { m ->
            var v = m.groupValues[1].toBigDecimal()
            if (m.groupValues[2].isNotEmpty()) v = v.divide(100.toBigDecimal())
            val scale = v.stripTrailingZeros().scale().coerceAtLeast(0)
            if (scale > 9) return null
            val den = 10.toBigInteger().pow(scale)
            val num = v.movePointRight(scale).toBigInteger()
            val g = num.gcd(den)
            return "${m.groupValues[1]}${m.groupValues[2]} = **${num / g}/${den / g}**"
        }
        Regex("^(?:simplify|reduce)\\s+(\\d+)\\s*/\\s*(\\d+)$").find(s)?.let { m ->
            val a = m.groupValues[1].toBigInteger()
            val b = m.groupValues[2].toBigInteger()
            if (b.signum() == 0) return null
            val g = a.gcd(b)
            return "${m.groupValues[1]}/${m.groupValues[2]} = **${a / g}/${b / g}**"
        }
        return null
    }

    private val numerals = listOf(1000 to "M", 900 to "CM", 500 to "D", 400 to "CD", 100 to "C", 90 to "XC", 50 to "L", 40 to "XL", 10 to "X", 9 to "IX", 5 to "V", 4 to "IV", 1 to "I")

    fun toRoman(n: Int): String = buildString {
        var left = n
        for ((v, r) in numerals) while (left >= v) { append(r); left -= v }
    }

    fun fromRoman(r: String): Int? {
        val u = r.uppercase()
        if (!Regex("^M{0,3}(CM|CD|D?C{0,3})(XC|XL|L?X{0,3})(IX|IV|V?I{0,3})$").matches(u) || u.isEmpty()) return null
        var total = 0
        var i = 0
        while (i < u.length) {
            val pair = numerals.firstOrNull { u.startsWith(it.second, i) } ?: return null
            total += pair.first
            i += pair.second.length
        }
        return total
    }

    /** "2026 in roman numerals", "what is xiv in roman numerals", "what number is mmxxvi". */
    private fun roman(s: String): String? {
        Regex("^(\\d{1,4})\\s+(?:in|as|to)\\s+roman(?:\\s+numerals?)?$|^(?:the\\s+)?roman\\s+numerals?\\s+for\\s+(\\d{1,4})$").find(s)?.let { m ->
            val n = m.groupValues[1].ifEmpty { m.groupValues[2] }.toInt()
            if (n !in 1..3999) return null
            return "$n is **${toRoman(n)}** in Roman numerals."
        }
        Regex("^(?:the\\s+)?(?:roman\\s+numerals?\\s+)?([ivxlcdm]+)(?:\\s+(?:in\\s+roman\\s+numerals?|in\\s+numbers|as\\s+a\\s+number|in\\s+arabic(?:\\s+numerals)?))$|^(?:what\\s+)?number\\s+is\\s+([ivxlcdm]+)$").find(s)?.let { m ->
            val r = m.groupValues[1].ifEmpty { m.groupValues[2] }
            val n = fromRoman(r) ?: return null
            return "${r.uppercase()} is **$n**."
        }
        return null
    }

    /** "how many letters in supercalifragilistic", "how many r's in strawberry", "spell necessary". */
    private fun letters(q: String): String? {
        // Said aloud, the speech recogniser already wrote the word; spelling it out is all that's left.
        Regex("^(?:how\\s+(?:do\\s+(?:you|i)|to)\\s+spell|spell|can\\s+you\\s+spell|what's\\s+the\\s+spelling\\s+of)\\s+(?:the\\s+word\\s+)?[\"']?([a-z'-]{2,})[\"']?$").find(q)?.let { m ->
            val w = m.groupValues[1]
            return "**${w.uppercase().toList().joinToString("-")}** (${w.count { it.isLetter() }} letters)"
        }
        Regex("^how many (?:letters|characters) (?:are\\s+)?(?:in|does)\\s+(?:the\\s+word\\s+)?[\"']?([a-z'-]+)[\"']?(?:\\s+have)?$").find(q)?.let { m ->
            val w = m.groupValues[1]
            val n = w.count { it.isLetter() }
            return "\"$w\" has **$n letters**."
        }
        Regex("^how many (?:times does (?:the letter )?)?[\"']?([a-z])[\"']?(?:'s|s)?\\s+(?:are\\s+(?:there\\s+)?)?(?:in|appear in)\\s+(?:the\\s+word\\s+)?[\"']?([a-z'-]+)[\"']?(?:\\s+appear)?$").find(q)?.let { m ->
            val c = m.groupValues[1][0]
            val w = m.groupValues[2]
            val n = w.count { it == c }
            return "\"$w\" has **$n** \"$c\"${if (n == 1) "" else "s"}."
        }
        return null
    }

    /**
     * "monthly payment on a 300000 mortgage at 6% for 30 years", "payment on a $25000 loan at 7%
     * over 5 years", "compound interest on 1000 at 5% for 10 years".
     */
    private fun loan(s: String): String? {
        val amount = "\\$?(\\d+(?:\\.\\d+)?)\\s*(k)?(?:\\s+(?:dollars?|bucks))?"
        Regex("^(?:the\\s+)?(?:monthly\\s+)?(?:mortgage\\s+|loan\\s+|car\\s+)?payments?\\s+(?:on|for)\\s+(?:an?\\s+)?$amount\\s+(?:mortgage|loan|car loan|home loan)?\\s*(?:at|with)\\s+$N\\s*(?:%|percent)(?:\\s+(?:interest|apr|a year))?\\s+(?:for|over)\\s+(\\d+)\\s+(years?|months?)$").find(s)?.let { m ->
            val p = m.groupValues[1].toDouble() * (if (m.groupValues[2] == "k") 1000 else 1)
            val r = m.groupValues[3].toDouble() / 100 / 12
            val months = m.groupValues[4].toInt() * (if (m.groupValues[5].startsWith("year")) 12 else 1)
            if (months == 0) return null
            val pay = if (r == 0.0) p / months else p * r / (1 - (1 + r).pow(-months))
            val total = pay * months
            return "**${money(pay)}** a month for $months months: ${money(total)} in all, ${money(total - p)} of it interest. " +
                "(Principal and interest only; taxes and insurance would add to a mortgage payment.)"
        }
        Regex("^(?:the\\s+)?compound\\s+interest\\s+(?:on|for)\\s+$amount\\s+at\\s+$N\\s*(?:%|percent)(?:\\s+(?:interest|a year|annually|per year))?\\s+(?:for|over)\\s+(\\d+)\\s+years?(?:\\s+compounded\\s+(monthly|yearly|annually|daily|quarterly))?$").find(s)?.let { m ->
            val p = m.groupValues[1].toDouble() * (if (m.groupValues[2] == "k") 1000 else 1)
            val rate = m.groupValues[3].toDouble() / 100
            val years = m.groupValues[4].toInt()
            val k = when (m.groupValues[5]) { "monthly" -> 12; "daily" -> 365; "quarterly" -> 4; else -> 1 }
            val end = p * (1 + rate / k).pow(k * years)
            val how = when (k) { 12 -> "monthly"; 365 -> "daily"; 4 -> "quarterly"; else -> "yearly" }
            return "${money(p)} at ${f(rate * 100)}% for $years years, compounded $how, grows to **${money(end)}**: ${money(end - p)} of interest."
        }
        return null
    }

    /** "flip a coin", "heads or tails", "roll a die", "roll 2 dice", "random number between 1 and 100". */
    private fun chance(s: String): String? {
        if (Regex("^(?:flip|toss)\\s+(?:a\\s+)?coin$|^heads\\s+or\\s+tails$|^coin\\s+(?:flip|toss)$").matches(s)) {
            return "**${if (random.nextBoolean()) "Heads" else "Tails"}**."
        }
        Regex("^roll\\s+(?:a\\s+|one\\s+)?(?:(\\d+)\\s+)?(?:d(\\d+)|dice|die|(\\d+)-sided\\s+(?:dice|die))$|^roll\\s+(?:a\\s+)?(\\d+)?d(\\d+)$").find(s)?.let { m ->
            val count = (m.groupValues[1].ifEmpty { m.groupValues[4] }.ifEmpty { "1" }).toInt()
            val sides = (m.groupValues[2].ifEmpty { m.groupValues[3] }.ifEmpty { m.groupValues[5] }.ifEmpty { "6" }).toInt()
            if (count !in 1..20 || sides !in 2..1000) return null
            val rolls = List(count) { random.nextInt(1, sides + 1) }
            return if (count == 1) "You rolled **${rolls[0]}**." else "You rolled ${rolls.joinToString(", ")}: **${rolls.sum()}** in all."
        }
        Regex("^(?:pick|choose|give me|generate)?\\s*(?:a\\s+)?random\\s+number\\s+(?:between|from)\\s+(-?\\d+)\\s+(?:and|to)\\s+(-?\\d+)$|^pick\\s+a\\s+number\\s+(?:between|from)\\s+(-?\\d+)\\s+(?:and|to)\\s+(-?\\d+)$").find(s)?.let { m ->
            val a = m.groupValues[1].ifEmpty { m.groupValues[3] }.toLong()
            val b = m.groupValues[2].ifEmpty { m.groupValues[4] }.toLong()
            val lo = minOf(a, b)
            val hi = maxOf(a, b)
            if (abs(hi - lo) > 1_000_000_000_000L) return null
            return "**${random.nextLong(lo, hi + 1)}**"
        }
        return null
    }
}
