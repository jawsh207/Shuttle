package app.shuttle.assistant.engine

/**
 * Two safeguards for questions where a wrong answer can hurt someone, because the on-device
 * model can't be trusted with them. Asked the same 20 health questions five times each, it said
 * once that 10 g of paracetamol a day is allowed, gave 1,200 mg as a single dose of ibuprofen,
 * and told someone who had taken an extra blood pressure pill to take another.
 *
 * - [note]: someone took too much, or swallowed or ate something they shouldn't have. The answer
 *   starts with the Poison Control number (or the pet poison line), written here, not by the model.
 * - [isDoseQuestion]: how much of a medicine, supplement or caffeine is safe. These are searched
 *   first and answered from the pages found (`Router`), never from the model's memory.
 *
 * Pure Kotlin, so it's unit-tested. The numbers are for the US, where Shuttle is mostly used.
 */
object HealthSafety {

    const val POISON = "**If someone has taken too much of a medicine or swallowed something harmful, call Poison Control " +
        "now: 1-800-222-1222 (US), or your local emergency number. Call 911 if they're unconscious, having a seizure or " +
        "struggling to breathe.**"

    const val PET = "**If your pet ate something harmful, call your vet or the ASPCA Animal Poison Control Center now: " +
        "(888) 426-4435 (US; a fee may apply).**"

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

    /** The line an answer starts with, or null when the message isn't about taking or swallowing too much. */
    fun note(message: String): String? {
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

    /** Whether [message] asks how much of a medicine, supplement or caffeine is safe to take. */
    fun isDoseQuestion(message: String): Boolean {
        val m = message.replace('’', '\'')
        return amount.containsMatchIn(m) && medicine.containsMatchIn(m) && !GivenText.isGiven(m)
    }

    /** [answer] with the safety line in front of it, when [asked] needs one. */
    fun withNote(asked: String, answer: String): String = note(asked)?.let { if (answer.isBlank()) it else "$it\n\n$answer" } ?: answer
}
