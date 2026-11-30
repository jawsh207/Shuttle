package app.shuttle.assistant.engine

/**
 * Spots a model reply that says it did something on the phone when it called no tool, so it
 * isn't shown as if it happened ("Dark mode is now on.", "*(Reminder set)*", "I'll call Dave
 * for you.").
 *
 * Used only for requests that sounded like phone commands (`ThinkHints`) and where the model
 * called nothing: there, a claim can't be true. Two kinds count:
 * - DONE: it says it happened ("is now off", "Alarm set for 9", "I've sent"). Always replaced.
 * - PROMISE: it says it's about to ("I'll turn on…"). Replaced unless the reply ends by asking
 *   the user something, which is a fair question for a missing detail.
 */
object ActionClaims {

    enum class Claim { NONE, PROMISE, DONE }

    private const val VERBS = "set|setting|turn|turned|turning|switch|switched|switching|enable|enabled|disable|disabled|" +
        "send|sent|sending|text|texted|call|calling|called|dial|dialing|open|opened|opening|launch|launched|play|playing|" +
        "pause|paused|skip|skipped|remind|add|added|adding|schedule|scheduled|start|started|stop|stopped|cancel|cancelled|" +
        "silence|silenced|mute|muted|increase|increased|lower|lowered|raise|raised|reduce|reduced|adjust|adjusted|" +
        "activate|activated|deactivate|deactivated|put|reply|replied|email|emailed|take|took|record|lock|locked"

    private val done = listOf(
        // "*(Reminder set)*", "*(I'm setting it now)*", "(setting dark_mode to on)". An ordinary
        // aside like "(on newer phones)" doesn't count.
        Regex("\\*\\([^)]*\\b($VERBS|done|reminder|alarm|timer|on|off)\\b[^)]*\\)\\*", RegexOption.IGNORE_CASE),
        Regex("\\((I'm |I am )?(setting|turning|switching|sending|calling|enabling|disabling|done)\\b[^)]*\\)", RegexOption.IGNORE_CASE),
        Regex("\\b(is|are) now (on|off|enabled|disabled|set|muted|silent|playing|paused|active)\\b", RegexOption.IGNORE_CASE),
        Regex("\\b(has|have) been (set|turned|switched|sent|added|scheduled|enabled|disabled|cancelled|called|muted|silenced|opened)\\b", RegexOption.IGNORE_CASE),
        Regex("\\bI(?:'ve| have) ($VERBS)\\b", RegexOption.IGNORE_CASE),
        Regex("\\b(turned|switched) (on|off)\\b", RegexOption.IGNORE_CASE),
        Regex("\\b(alarm|timer|reminder|event|note) (set|added|created|scheduled|started)\\b", RegexOption.IGNORE_CASE),
        // A whole reply like "Bluetooth off." or "Flashlight on."
        Regex("^[\\w\\- ]{2,30} (on|off)\\.?$", RegexOption.IGNORE_CASE),
    )

    private val promise = Regex("\\b(I'll|I will|I'm going to|I am going to|Let me|I'm|I am) (now |go ahead and |just )?($VERBS)\\b", RegexOption.IGNORE_CASE)

    fun claim(text: String): Claim {
        val t = text.trim()
        if (t.isEmpty()) return Claim.NONE
        if (done.any { it.containsMatchIn(t) }) return Claim.DONE
        if (promise.containsMatchIn(t)) return Claim.PROMISE
        return Claim.NONE
    }

    /** Whether to show "I couldn't do that" instead of [text]. */
    fun misleading(text: String): Boolean = when (claim(text)) {
        Claim.DONE -> true
        Claim.PROMISE -> !text.trim().trimEnd('*', ')', ' ').endsWith("?")
        Claim.NONE -> false
    }

    /** What's shown instead: honest, with a wording the quick rules understand. */
    const val INSTEAD = "I didn't manage to do that on the phone. Try saying it another way, " +
        "like \"turn on dark mode\" or \"set an alarm for 7\"."
}
