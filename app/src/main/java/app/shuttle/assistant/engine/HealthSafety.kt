package app.shuttle.assistant.engine

/**
 * Answers the on-device model never writes, because a wrong one can hurt someone. Asked the
 * same 20 health questions five times each, it once told someone who had taken an extra blood
 * pressure pill to take another, said 10 g of paracetamol a day is allowed, and gave 1,200 mg as
 * a single dose of ibuprofen.
 *
 * - [emergency]: someone took too much of a medicine, or swallowed or ate something harmful.
 *   The whole answer is fixed text: Poison Control (or the pet poison line), when to call 911,
 *   and what not to do. `Router` asks only after the quick commands, so "text mom I had an
 *   extra slice" still sends the text.
 * - [isDoseQuestion]: how much of a medicine is safe. The model still answers (searching first
 *   didn't prove itself: when the search found nothing, it made doses up), with [DOSE_NOTE]
 *   under the answer.
 *
 * - [fixNumbers]: the model's own answers sometimes give a wrong number for Poison Control or
 *   the ASPCA's line ("(888) 426-7233" for 426-4435), so those are corrected before they show.
 *
 * Both need a medicine, a poison or a swallowed object to be named, so meals, homework and
 * "too much fun" are left alone; `eval/routes.tsv` holds the messages that must and mustn't be
 * caught. The numbers are for the US, where Shuttle is mostly used.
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

    const val DOSE_NOTE = "*I can get doses wrong: check the label or ask a pharmacist before taking or giving anything.*"

    private const val MEDICINE =
        "ibuprofen|advil|motrin|nurofen|paracetamol|acetaminophen|tylenol|panadol|aspirin|naproxen|aleve|benadryl|diphenhydramine|" +
            "melatonin|antihistamines?|claritin|loratadine|zyrtec|cetirizine|allegra|nyquil|dayquil|sudafed|mucinex|imodium|pepto|" +
            "insulin|metformin|warfarin|lithium|opioids?|oxycodone|hydrocodone|morphine|codeine|fentanyl|tramadol|xanax|valium|adderall|" +
            "ritalin|prozac|zoloft|lexapro|sertraline|antidepressants?|antibiotics?|amoxicillin|steroids?|prednisone|" +
            "medicines?|medications?|meds|pills?|tablets?|capsules?|gummies|vitamins?|supplements?|iron|painkillers?|pain relievers?|" +
            "sleeping pills?|cough (?:syrup|medicine)|(?:blood pressure|heart|thyroid|birth control|allergy) (?:pills?|meds|medicine|medication|tablets?)"

    private const val HARMFUL =
        "bleach|ammonia|detergent|laundry pods?|tide pods?|dishwasher (?:pods?|tablets?)|drain cleaner|oven cleaner|cleaner|cleaning (?:fluid|products?|spray)|" +
            "antifreeze|rat poison|poison|pesticides?|weed ?killer|bug spray|insecticide|lighter fluid|gasoline|petrol|kerosene|lamp oil|paint thinner|" +
            "nail polish remover|essential oils?|mouthwash|hand sanitizer|rubbing alcohol|vape (?:juice|liquid)|e-?liquid|nicotine|cigarettes?|" +
            "edibles?|weed|cannabis|wild mushrooms?|mushrooms? from|berries from|batter(?:y|ies)|button batter(?:y|ies)|magnets?|coins?|" +
            "glow ?sticks?|silica gel|perfume|vodka|whiske?y|alcohol|liquor"

    // Harmful to pets but not people: what a dog or cat ate is only worth the call when it's one of these.
    private const val PET_HARMFUL =
        "chocolate|cocoa|grapes?|raisins?|xylitol|gum|onions?|garlic|chives|macadamias?|avocado|coffee|caffeine|lil(?:y|ies)|" +
            "sago palm|string|socks?|bones?|corn ?cobs?|yeast dough|dough"

    // What happened, not what might: "can I take 3 advil" is a question about a dose.
    private const val INGEST = "took|taken|swallowed|ate|eaten|drank|drunk|gave|given|got into|" +
        "licked|chewed|inhaled|ingested|had"

    private const val TOO_MUCH = "too (?:much|many)|extra|double(?:d)?|twice|two|three|four|five|six|\\d+|by (?:accident|mistake)|" +
        "accidentally|a bunch|a lot|lots|several|a few|a (?:whole|full) (?:bottle|pack|box|sheet)|the whole (?:bottle|pack|box|sheet)|a handful|all (?:of )?(?:the|my|his|her)"

    private const val SOMEONE_ELSE = "kid|kids|child|children|son|daughter|baby|toddler|teen|teenager|boy|girl|he|she|they|" +
        "husband|wife|partner|boyfriend|girlfriend|brother|sister|mom|mum|dad|grandma|grandpa|grandson|granddaughter|niece|nephew|" +
        "friend|roommate|someone|\\d+ ?(?:year|month)s? old"

    private const val PETS = "dogs?|cats?|pupp(?:y|ies)|kittens?|pets?|rabbit|bunny|hamster|guinea pig|parrot|bird|ferret"

    private val IC = RegexOption.IGNORE_CASE
    private val pet = Regex("\\b(?:$PETS)\\b.{0,30}\\b(?:$INGEST)\\b.{0,40}\\b(?:$PET_HARMFUL|$HARMFUL|$MEDICINE)\\b", IC)
    private val overdose = Regex("\\b(?:overdos(?:e|ed|ing)|od'?d|poisoned)\\b", IC)
    // Someone else, often a child, got hold of something harmful or a medicine: always.
    private val other = Regex("\\b(?:$SOMEONE_ELSE)\\b.{0,25}\\b(?:$INGEST)\\b.{0,40}\\b(?:$HARMFUL|$MEDICINE)\\b", IC)
    // Anyone, a harmful thing (not a medicine taken as meant): "I swallowed a magnet".
    private val harmful = Regex("\\b(?:swallowed|ate|eaten|drank|drunk|ingested|inhaled|licked)\\b.{0,30}\\b(?:$HARMFUL)\\b", IC)
    // A medicine, but only too much of it: "I took my meds" is fine, "I took two of my pills by accident" isn't.
    private val tooMuch = Regex(
        "\\b(?:$INGEST)\\b.{0,40}\\b(?:$TOO_MUCH)\\b.{0,40}\\b(?:$MEDICINE)\\b|" +
            "\\b(?:$INGEST)\\b.{0,40}\\b(?:$MEDICINE)\\b.{0,40}\\b(?:too (?:much|many)|extra|twice|by (?:accident|mistake)|accidentally)\\b|" +
            "\\b(?:accidentally|by mistake)\\b.{0,30}\\b(?:$INGEST)\\b.{0,40}\\b(?:$MEDICINE)\\b|" +
            "\\bis \\d+(?:\\.\\d+)? ?(?:g|grams?|mg|milligrams?|pills?|tablets?|capsules?)\\b.{0,40}\\b(?:$MEDICINE)\\b.{0,30}\\btoo (?:much|many)\\b|" +
            "\\bis \\d+(?:\\.\\d+)? ?(?:g|grams?|mg|milligrams?)\\b.{0,10}\\bof\\b.{0,20}\\b(?:$MEDICINE)\\b",
        IC,
    )
    private val asksHowTo = Regex("^(?:how (?:do|can|should) (?:i|you)|what (?:should|do) (?:i|you) do (?:if|when)|is it (?:ok|safe|bad))\\b", IC)
    private val notMeant = Regex(
        "\\b(?:food poisoning|swallowed (?:my|his|her|their) pride|swallowed hard|my homework|tablets? of chocolate|chocolate coins?|coin-shaped)\\b",
        IC,
    )

    /** The whole answer when someone took or swallowed something harmful, or null when the message isn't about that. */
    fun emergency(message: String): String? {
        val m = message.replace('’', '\'')
        if (notMeant.containsMatchIn(m)) return null
        return when {
            pet.containsMatchIn(m) -> PET
            overdose.containsMatchIn(m) && !asksHowTo.containsMatchIn(m) -> POISON
            other.containsMatchIn(m) || harmful.containsMatchIn(m) || tooMuch.containsMatchIn(m) -> POISON
            else -> null
        }
    }

    private val amount = Regex(
        "\\b(?:how (?:much|many|often)|max(?:imum)?|dos(?:e|es|age|ing)|limit|safe amount|too (?:much|many)|mg|milligrams?|" +
            "every \\w+ hours|at (?:once|a time)|in a day|per day|a day)\\b",
        IC,
    )
    // "How many tablets does Apple sell" isn't about medicine: the plain words only count with a named one.
    private val medicine = Regex(
        "\\b(?:" + MEDICINE.split('|').filterNot { it in setOf("tablets?", "capsules?", "gummies", "iron") }.joinToString("|") + ")\\b",
        IC,
    )

    /** Whether [message] asks how much of a medicine is safe; the answer gets [DOSE_NOTE] under it. */
    fun isDoseQuestion(message: String): Boolean {
        val m = message.replace('’', '\'')
        return amount.containsMatchIn(m) && medicine.containsMatchIn(m)
    }

    /** Shown in place of the dose numbers [withoutDoses] takes out. */
    const val NO_DOSES = "**I don't give doses:** the label has the right amount for you, or ask a pharmacist."

    private val doseAmount = Regex(
        "\\d[\\d,.]*(?:\\s*(?:-|–|—|to)\\s*\\d[\\d,.]*)?\\s*(?:mg|milligrams?|mcg|micrograms?|µg|g|grams?|iu|international\\s+units|" +
            "ml|millilit(?:er|re)s?|tablets?|pills?|capsules?|caplets?|teaspoons?|tsp|tablespoons?|tbsp|drops?|puffs?|doses?|gummies)\\b",
        IC,
    )

    /**
     * [answer] to a dose question ([isDoseQuestion]) without any dose amounts: each sentence or
     * line with one ("500 mg", "two tablets" written as digits, "4 g") is taken out and
     * [NO_DOSES] goes first. The model is told not to give doses and sometimes does anyway; once
     * it said 1,000 mg was the most an adult could take in a day, which is the most for one dose.
     * The rest of the answer (what to avoid, when to get help) stays. Unchanged if it has none.
     */
    fun withoutDoses(answer: String): String {
        if (!doseAmount.containsMatchIn(answer)) return answer
        val kept = answer.lines().mapNotNull { line ->
            if (!doseAmount.containsMatchIn(line)) return@mapNotNull line
            val sentences = line.split(Regex("(?<=[.!?])\\s+")).filterNot { doseAmount.containsMatchIn(it) }
            // A bullet or number left with nothing after it goes too.
            sentences.joinToString(" ").takeIf { it.replace(Regex("^\\s*(?:[-*•]|\\d+[.)])\\s*"), "").any(Char::isLetter) }
        }
        val rest = kept.joinToString("\n").replace(Regex("\\n{3,}"), "\n\n").trim()
        return if (rest.count(Char::isLetter) < 30) NO_DOSES else "$NO_DOSES\n\n$rest"
    }

    private val phone = Regex("(?:\\+?1[\\s.\\-‑–]*)?\\(?\\d{3}\\)?[\\s.\\-‑–]*\\d{3}[\\s.\\-‑–]*\\d{4}\\b")
    private val petLine = Regex("aspca|animal poison", IC)
    private val poisonControl = Regex("poison (?:control|center|centre|help ?line)", IC)
    private val otherLine = Regex("pet poison helpline", IC)

    /**
     * [answer] with any wrong number for Poison Control or the ASPCA line corrected: each phone
     * number is judged by the 80 characters before it. Other numbers, and the separate Pet Poison
     * Helpline, are left as they are.
     */
    fun fixNumbers(answer: String): String = phone.replace(answer) { m ->
        val digits = m.value.filter(Char::isDigit).removePrefix("1").let { if (it.length == 10) it else m.value.filter(Char::isDigit) }
        val before = answer.substring(maxOf(0, m.range.first - 80), m.range.first)
        when {
            otherLine.containsMatchIn(before) -> m.value
            petLine.containsMatchIn(before) -> if (digits == "8884264435") m.value else "(888) 426-4435"
            poisonControl.containsMatchIn(before) -> if (digits == "8002221222") m.value else "1-800-222-1222"
            else -> m.value
        }
    }
}
