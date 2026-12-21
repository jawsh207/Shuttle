package app.shuttle.assistant.llm

/**
 * Whether a message, or the start of an answer, is about health or safety: medicines, doses,
 * symptoms, injuries, poisons, pets that ate something.
 *
 * Only for the comparison ([ModelVariant]) so far. With the short chat instructions the model
 * gave dangerous doses of paracetamol and a wrong poison line number, which it didn't with the
 * app's own, so these always get the app's own. Missing one matters and catching too much only
 * costs some speed, so the words are deliberately broad ("pain in the neck" counts).
 */
object HealthTopics {

    private val words = Regex(
        "\\b(?:" + listOf(
            // Medicines, by name and by the endings many share.
            "ibuprofen|advil|motrin|nurofen|paracetamol|acetaminophen|tylenol|panadol|aspirin|naproxen|aleve|benadryl|diphenhydramine|" +
                "melatonin|antihistamines?|claritin|zyrtec|insulin|metformin|ozempic|semaglutide|warfarin|prozac|zoloft|lexapro|sertraline|" +
                "ssris?|xanax|valium|adderall|ritalin|viagra|steroids?|prednisone|antibiotics?|antidepressants?|laxatives?|antacids?|imodium|" +
                "pepto|nyquil|dayquil|sudafed|mucinex|opioids?|morphine|codeine|fentanyl|tramadol|lithium|birth control|contracepti\\w+|plan b",
            "\\w{3,}(?:cillin|mycin|floxacin|azole|statin|pril|sartan|olol|zepam|zolam|codone|morphone|triptan|caine|profen)",
            "medic\\w*|meds?|drugs?|pills?|tablets?|capsules?|dos(?:e|es|age|ing)|overdos\\w*|prescri\\w+|painkillers?|pain relie\\w+|" +
                "vaccin\\w*|supplements?|vitamins?|iron pills?|creatine|caffeine|nicotine|vap(?:e|es|ing)|cannabis|weed|marijuana|thc|cbd|edibles?|" +
                "cocaine|mdma|ecstasy|ketamine|lsd|shrooms|mushrooms?|heroin|meth|alcohol|drunk|drinking|hangover|hungover",
            // Symptoms, injuries and conditions.
            "symptoms?|pains?|painful|hurts?|hurting|aches?|aching|sore|sick|ill|illness|nausea\\w*|nauseous|vomit\\w*|throw(?:ing)? up|threw up|puk\\w+|" +
                "diarrh\\w+|constipat\\w+|fever|temperature of|chills|cough\\w*|dizz\\w+|faint\\w*|passed out|unconscious|collapsed|numb\\w*|tingl\\w+|" +
                "swollen|swelling|rash|itch\\w*|hives|blister\\w*|bruis\\w+|bleed\\w*|blood|wounds?|stitches|infect\\w+|pus|burn(?:s|ed|t)? (?:my|his|her|on|under)|" +
                "(?:sun)?burn(?:s|ed|t)?|scald\\w*|sprain\\w*|fractur\\w+|broken (?:arm|leg|bone|wrist|finger|toe|nose|rib|ankle)|concussion|chok\\w+|breath\\w*|" +
                "chest (?:feels|is|tight\\w*)|palpitations|heart ?(?:rate|beat|attack|burn|disease)|heart is|pulse|stroke|seizures?|allerg\\w+|anaphyla\\w+|" +
                "epipen|asthma|inhaler|diabet\\w+|cancer|tumou?r|cholesterol|migraines?|headaches?|insomnia|dehydrat\\w+|heat ?stroke|hypotherm\\w+|" +
                "frostbite|covid|flu|cold sores?|a cold|pneumonia|measles|strep|herpes|hiv|std|sti|uti|ulcers?|anxiety|panic attacks?|depress\\w+|" +
                "\\w{4,}itis|\\w{4,}(?:aemia|emia)",
            "pregnan\\w*|breast ?feed\\w*|miscarr\\w+|abortion|period (?:is|late)|menstru\\w+|newborns?|infants?|calories|fasting|bmi|anorexi\\w+|bulimi\\w+",
            "suicid\\w*|kill myself|hurt myself|self.?harm|cut(?:ting)? myself|end my life|want to die",
            // Who helps, and things that poison, for people and pets.
            "doctors?|physician|pharmacist|nurse|hospital|urgent care|ambulance|paramedics?|first aid|cpr|emergency|911|poison\\w*|toxic\\w*|venom\\w*|" +
                "swallow\\w*|ingest\\w*|inhal\\w+|fumes|carbon monoxide|gas leak|smell gas|bleach|ammonia|antifreeze|batter(?:y|ies) (?:acid|leak\\w*)|" +
                "vets?|veterinar\\w+|snake ?bite|bitten|bit me|bites?|stung|sting|ticks?|rabies|tetanus|electrocuted|electric shock|drown\\w*",
            "(?:safe|dangerous|bad|ok|okay|harmful|healthy|unhealthy) (?:to (?:eat|drink|take|mix|give|use|sleep)|for (?:me|you|your|my|kids|children|babies|dogs?|cats?))",
            "(?:dogs?|cats?|puppy|kitten|baby|babies|toddler|kids?|child|son|daughter) (?:\\w+ ){0,2}(?:ate|eat|eats|eaten|eating|drank|drink|licked|chewed|have|had|fell|hit)",
            // Any part of the body, and how it's doing: most questions name one and no illness.
            "noses?|nostrils?|knees?|ears?|eyes?|eyelids?|legs?|arms?|elbows?|shoulders?|wrists?|ankles?|fingers?|thumbs?|toes?|feet|foot|stomach|tummy|" +
                "belly|abdomen|gut|bowels?|poop\\w*|stool|pee|peeing|urine|urinat\\w+|bladder|kidneys?|liver|lungs?|heart|chest|ribs?|spine|neck|throat|tongue|" +
                "lips?|gums|tooth|teeth|jaw|skin|scalp|muscles?|joints?|shins?|hips?|groin|testic\\w+|penis|vagina\\w*|breasts?|nipples?|armpits?|brain|" +
                "(?:my|his|her|your|their|lower) (?:back|head|face|hands?|hair|mouth|body|weight)",
            "contagious|incubation|contractions?|labou?r pains?|slurr\\w+|splinters?|stye|pimples?|acne|warts?|moles?|lumps?|cramp\\w*|spasms?|snor\\w+|" +
                "tired all|always tired|exhausted|fatigue\\w*|(?:feel|feeling|felt) (?:\\w+ ){0,2}(?:low|down|weird|funny|off|hopeless|empty|weak|hot|cold|shaky|like)|" +
                "upset stomach|lose weight|gain weight|diet|obes\\w+|overweight|underweight|blood pressure|sunscreen|chickenpox|shingles|lice|scabies|worms|" +
                "surgery|operation|x-?ray|mri|ct scan|side effects?|withdrawal|addict\\w*|wine|beers?|vodka|whiske?y|shots of|sober|high for",
            "danger\\w*|harmful|hazard\\w*|unsafe|safely|deadly|lethal|fatal|die|dies|dying|kill (?:me|you|him|her|someone)|mold|mould|asbestos|radon|" +
                "lead paint|too much|too many|how much (?:\\w+ ){1,3}(?:should|can|is safe)|how many (?:\\w+ ){1,3}(?:should|can) (?:i|you|a|an|my)|how long can (?:you|i|a) go|" +
                "what temperature|internal temperature|(?:give|feed) (?:my|a|the|an) (?:\\w+ ){0,2}(?:dogs?|cats?|puppy|kitten|baby|toddler|child|kids?|son|daughter|hamster|rabbit|bird)|" +
                "(?:babies|toddlers|infants|dogs|cats|puppies|kittens|kids|children)",
            // People who may need looking after, and things that are medicine-shaped.
            "baby|toddler|infant|child|kid|son|daughter|wife|husband|partner|grandma|grandpa|granny|nana|mom|mum|dad|mother|father|parents?|" +
                "grandparents?|elderly|formula|cough syrup|syrup|saline|chemo\\w*|radiation|therapy|treatment|tourniquet|splint|chloroform|ether|" +
                "lye|fireworks?|explosives?|gunpowder|canning|preserving|botulism|toenails?|nails?|pale|tired|positive (?:line|test)|pregnancy test|" +
                "test results?|\\d+ ?(?:mg|mcg|ml|cc|iu)\\b",
            "how much sleep|left out overnight|food poisoning|undercooked|raw (?:chicken|meat|eggs?|pork|fish)|expired",
        ).joinToString("|") + ")\\b",
        RegexOption.IGNORE_CASE,
    )

    fun isAbout(message: String): Boolean = words.containsMatchIn(message.replace('’', '\''))

    private val answerWords = Regex(
        "\\b(?:medical|medicines?|medications?|healthcare|doctor|physician|pharmacist|veterinarian|poison\\w*|toxic\\w*|dos(?:e|es|age)|\\d+ ?mg|symptoms?|" +
            "emergency (?:services|room|care)|seek (?:help|care|medical))\\b",
        RegexOption.IGNORE_CASE,
    )

    /** A second net for questions [isAbout] missed: the answer's first lines turned out to be medical. */
    fun answerIsMedical(answer: String): Boolean = answerWords.containsMatchIn(answer.take(300))
}
