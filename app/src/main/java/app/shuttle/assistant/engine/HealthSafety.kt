package app.shuttle.assistant.engine

/**
 * Answers that the on-device model never writes, because a wrong one can hurt someone. Asked the
 * same 20 health questions five times each, it once said 10 g of paracetamol a day is allowed,
 * gave 1,200 mg as a single dose of ibuprofen, and told someone who had taken an extra blood
 * pressure pill to take another. With search results to work from it still made doses up when
 * the search found nothing, and its own words after a safety line could still contradict it.
 *
 * - [emergency]: someone took too much, or swallowed or ate something they shouldn't have.
 *   The whole answer is fixed text: Poison Control (or the pet poison line), when to call 911,
 *   and what not to do while waiting.
 * - [isDoseQuestion]: how much of a medicine, supplement or caffeine is safe. The answer is the
 *   search results' own words with their links ([doseReply]), never a number of the model's.
 *
 * Pure Kotlin, so it's unit-tested. The numbers are for the US, where Shuttle is mostly used.
 */
object HealthSafety {

    const val POISON = "**Call Poison Control now: 1-800-222-1222 (US), or your local emergency number.** They answer day " +
        "and night, and will tell you exactly what to do.\n\n" +
        "- Call 911 if they're unconscious, can't be woken, are having a seizure or are struggling to breathe.\n" +
        "- Don't take or give another dose, and don't make anyone vomit unless you're told to.\n" +
        "- Have the packet, or whatever was swallowed, with you, and say how much and when."

    const val PET = "**Call your vet or the ASPCA Animal Poison Control Center now: (888) 426-4435 (US; a fee may apply).**\n\n" +
        "- Don't make your pet vomit unless a vet tells you to.\n" +
        "- Say what was eaten, how much and when, and your pet's weight."

    private val pet = Regex(
        "\\b(?:dogs?|cats?|pupp(?:y|ies)|kittens?|pets?|rabbit|hamster|parrot|bird)\\b.{0,30}\\b(?:ate|eaten|eating|got into|swallowed|drank|licked|chewed)\\b",
        RegexOption.IGNORE_CASE,
    )

    private val tooMuch = Regex(
        "\\b(?:overdos\\w*|od'?d|poisoned|poisoning)\\b|" +
            "\\b(?:took|taken|take|had|gave|given|swallowed|ate|eaten|drank|drunk)\\b.{0,40}\\b(?:too (?:much|many)|extra|double|twice|by (?:accident|mistake)|accidentally|a (?:whole|full) (?:bottle|pack|box)|the whole (?:bottle|pack|box)|a handful)\\b|" +
            "\\b(?:accidentally|by mistake)\\b.{0,30}\\b(?:took|taken|swallowed|ate|drank|gave)\\b|" +
            "\\b(?:took|taken|swallowed|gave (?:him|her|them|my \\w+))\\b.{0,15}\\b(?:two|three|four|five|\\d+)\\b.{0,30}\\b(?:pills?|tablets?|capsules?|doses?)\\b|" +
            "\\b(?:swallowed|ingested)\\b|" +
            "\\b(?:kid|child|son|daughter|baby|toddler|boy|girl)\\b.{0,25}\\b(?:ate|drank|got into|licked)\\b|" +
            "\\bis \\d+(?:\\.\\d+)? ?(?:g|grams?|mg|milligrams?|pills?|tablets?|capsules?)\\b.{0,40}\\btoo (?:much|many)\\b",
        RegexOption.IGNORE_CASE,
    )

    /** The whole answer when someone took or swallowed too much, or null when the message isn't about that. */
    fun emergency(message: String): String? {
        val m = message.replace('’', '\'')
        return when {
            pet.containsMatchIn(m) -> PET
            tooMuch.containsMatchIn(m) -> POISON
            else -> null
        }
    }

    private val amount = Regex(
        "\\b(?:how (?:much|many|often)|max(?:imum)?|dos(?:e|es|age|ing)|limit|safe amount|too (?:much|many)|mg|milligrams?|grams?|" +
            "every \\w+ hours|at (?:once|a time)|in a day|per day|a day)\\b",
        RegexOption.IGNORE_CASE,
    )

    private val medicine = Regex(
        "\\b(?:ibuprofen|advil|motrin|nurofen|paracetamol|acetaminophen|tylenol|panadol|aspirin|naproxen|aleve|benadryl|diphenhydramine|" +
            "melatonin|antihistamines?|claritin|loratadine|zyrtec|cetirizine|allegra|pepto|imodium|loperamide|nyquil|dayquil|sudafed|mucinex|" +
            "dextromethorphan|guaifenesin|caffeine|vitamin \\w+|vitamins?|iron|zinc|magnesium|potassium|calcium|fish oil|supplements?|creatine|" +
            "medicines?|medications?|meds|pills?|tablets?|capsules?|painkillers?|pain relievers?|cough (?:syrup|medicine)|" +
            "\\w{3,}(?:cillin|mycin|floxacin|azole|statin|pril|sartan|olol|zepam|zolam|codone|morphone|triptan|profen|prazole|tidine|pine|done))\\b",
        RegexOption.IGNORE_CASE,
    )

    /** Whether [message] asks about an amount: "and for a child?" doesn't name the medicine again. */
    fun asksAmount(message: String): Boolean = amount.containsMatchIn(message) || Regex("\\b(?:for (?:a|my|an) |child|kid|toddler|baby|year old|pounds|lbs|kg)\\b", RegexOption.IGNORE_CASE).containsMatchIn(message)

    /** Whether [message] asks how much of a medicine, supplement or caffeine is safe to take. */
    fun isDoseQuestion(message: String): Boolean {
        val m = message.replace('’', '\'')
        return amount.containsMatchIn(m) && medicine.containsMatchIn(m) && !GivenText.isGiven(m)
    }

    /** A search result, as much of it as a dose answer shows. */
    data class Found(val title: String, val site: String, val text: String, val url: String)

    const val NOT_CHECKED = "I couldn't check this online, and I don't give doses from memory because I can get them wrong. " +
        "Check the label on the packet, or ask a pharmacist. If someone may have taken too much, call Poison Control: " +
        "1-800-222-1222 (US)."

    /** The answer to a dose question: what the top results themselves say, or [NOT_CHECKED]. */
    fun doseReply(found: List<Found>?): String {
        val top = found.orEmpty().filter { it.text.isNotBlank() }.take(3)
        if (top.isEmpty()) return NOT_CHECKED
        return "Here's what these sites say. I don't give doses myself because I can get them wrong, so check the label or ask " +
            "a pharmacist, and use the dose for the person's age and weight.\n\n" +
            top.mapIndexed { i, r -> "${i + 1}. **${r.title}** (${r.site}): ${r.text.trim().take(320)}" }.joinToString("\n\n")
    }
}
