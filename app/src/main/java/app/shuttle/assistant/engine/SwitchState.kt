package app.shuttle.assistant.engine

/**
 * Decides what a switch request should do given what the phone says right now, and words the
 * result from what the phone says afterwards, so Shuttle never reports a change it didn't make.
 *
 * Pure logic (no Android), so it's unit-tested; the readings come from `tools/Status.kt` and the
 * switching from `tools/Switches.kt` and `tools/QuickTiles.kt`. A reading of null means this
 * phone won't say (mobile data without permission, the flashlight before Android reported it),
 * and then Shuttle switches as asked and only reports what it did.
 */
object SwitchState {

    sealed interface Plan {
        /** Nothing to do: it's already [on]. */
        data class Already(val on: Boolean) : Plan
        /** Switch it to [on]. */
        data class Switch(val on: Boolean) : Plan
        /** The state can't be read and "toggle" was asked: leave it to the tool. */
        data object Unknown : Plan
    }

    /** [state] is "on", "off", "toggle" or null (toggle); [now] is the reading, if any. */
    fun plan(state: String?, now: Boolean?): Plan {
        val want = when (state?.lowercase()) {
            "on" -> true
            "off" -> false
            else -> null
        }
        return when {
            want != null && now == want -> Plan.Already(want)
            want != null -> Plan.Switch(want)
            now != null -> Plan.Switch(!now)
            else -> Plan.Unknown
        }
    }

    fun already(name: String, on: Boolean) = "$name is already ${if (on) "on" else "off"}."

    /**
     * The reply after trying to switch [name] to [target]: confirmed when [after] matches,
     * honest when it doesn't, and as before ([reported]) when the phone won't say.
     */
    fun checked(name: String, target: Boolean, after: Boolean?, reported: String): Checked {
        val word = if (target) "on" else "off"
        return when (after) {
            null -> Checked(reported, ok = true)
            target -> Checked("$name $word.", ok = true)
            else -> Checked("I tried, but $name is still ${if (target) "off" else "on"}.", ok = false)
        }
    }

    data class Checked(val text: String, val ok: Boolean)
}
