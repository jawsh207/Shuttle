package app.shuttle.assistant.tools

import android.content.Context
import app.shuttle.assistant.engine.SwitchState
import app.shuttle.assistant.engine.ToolCall
import app.shuttle.assistant.engine.ToolResult

/**
 * Reads a switch before and after Shuttle changes it, so a reply is what the phone says and
 * not what Shuttle hoped. Before: "Dark theme is already off." instead of opening settings or
 * tapping a tile for nothing, and "toggle" turned into the real opposite. After (for changes
 * Shuttle makes itself or by tapping a tile): the setting is read again, and if it didn't
 * change the reply says so.
 *
 * Readings come from [Status.isOn]; a switch it can't read is left as it was.
 */
internal object SwitchCheck {

    /** Switches [Status] can read. */
    fun covers(tool: String) = tool in Status.names

    private fun name(tool: String) = Status.names.getValue(tool)
    private fun shortName(tool: String) = name(tool).removePrefix("The ").replaceFirstChar { it.uppercase() }

    /** An "already" result if there's nothing to do; otherwise [call] with its state made explicit. */
    fun before(context: Context, call: ToolCall): Pair<ToolResult?, ToolCall> {
        if (!covers(call.name)) return null to call
        val now = runCatching { Status.isOn(context, call.name) }.getOrNull()
        return when (val plan = SwitchState.plan(call.arg("state"), now)) {
            is SwitchState.Plan.Already -> ToolResult.Done(SwitchState.already(name(call.name), plan.on)) to call
            is SwitchState.Plan.Switch -> null to ToolCall(call.name, call.args + ("state" to if (plan.on) "on" else "off"))
            SwitchState.Plan.Unknown -> null to call
        }
    }

    /**
     * After switching [call] (state already explicit), checks the phone agrees, waiting up to
     * [waitMs] for it to catch up. Blocking when [waitMs] > 0, so only off the main thread.
     */
    fun after(context: Context, call: ToolCall, result: ToolResult, waitMs: Long = 0): ToolResult {
        if (!covers(call.name) || result !is ToolResult.Done) return result
        val target = when (call.arg("state")) {
            "on" -> true
            "off" -> false
            else -> return result
        }
        var reading = runCatching { Status.isOn(context, call.name) }.getOrNull()
        val until = System.currentTimeMillis() + waitMs
        while (reading != null && reading != target && System.currentTimeMillis() < until) {
            Thread.sleep(150)
            reading = runCatching { Status.isOn(context, call.name) }.getOrNull()
        }
        val checked = SwitchState.checked(shortName(call.name), target, reading, result.text)
        return if (checked.ok) result.copy(text = if (reading == null) result.text else checked.text)
        else ToolResult.Failed(checked.text + " Try again, or switch it in Quick Settings.")
    }
}
