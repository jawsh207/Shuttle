package app.shuttle.assistant.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.shuttle.assistant.engine.Access
import app.shuttle.assistant.engine.Replies
import app.shuttle.assistant.engine.ToolResult
import app.shuttle.assistant.text.Markdown
import app.shuttle.assistant.tools.hasAccess
import app.shuttle.assistant.voice.VoiceScreen
import app.shuttle.assistant.voice.VoiceSession

/**
 * The spoken side of a conversation: listen, run what was heard, say the answer, and for a
 * call or text, ask "send it?" and listen for yes or no.
 *
 * Typed and tapped requests go through here too, so there's one path for running a request
 * and deciding what happens next; only requests that were spoken get spoken answers. A
 * spoken answer to a confirmation that isn't a clear yes or no (see [Replies]) is treated as
 * a new request and the card stays for tapping, so nothing is sent on a guess.
 */
class VoiceConversation(
    private val context: Context,
    private val vm: AssistantViewModel,
    private val voice: VoiceSession?,
    private val speakReplies: () -> Boolean,
    private val onClose: () -> Unit,
) {
    /** Asks for the microphone permission; set by the panel, which owns the launcher. */
    var requestMic: () -> Unit = {}

    /**
     * Where the engine's own voice screen sends its words. Registered here, while the screen
     * that owns it is being created, because a result has to be asked for before a screen
     * starts. The key is unique per instance, so a new conversation in the same screen gets
     * its own. Null only if the context is not an activity, which does not happen in Shuttle.
     */
    private val engineScreen: ActivityResultLauncher<Intent>? =
        (context as? ComponentActivity)?.activityResultRegistry?.register(
            "shuttle.voice-screen-${System.identityHashCode(this)}",
            ActivityResultContracts.StartActivityForResult(),
        ) { result ->
            val text = result.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()
                ?.trim()
            if (result.resultCode == Activity.RESULT_OK && !text.isNullOrEmpty()) {
                submit(text, spoken = true)
            } else {
                hint = "No words came back. Tap the mic and try again."
            }
        }

    /** A short note shown in the input box, e.g. "I didn't catch that." */
    var hint: String? by mutableStateOf(null)

    val canListen: Boolean get() = voice?.canListen == true

    /** Mic button / listen on open. */
    fun startListening() {
        hint = null
        if (voice == null || !voice.canListen) {
            hint = "No speech recogniser is set up. Choose one in Shuttle's settings."
            return
        }
        if (!context.hasAccess(Access.MICROPHONE)) {
            requestMic()
            return
        }
        voice.listen(
            heard = { submit(it, spoken = true) },
            missed = { hint = it },
            needsPermission = { listenWithEngineScreen() },
        )
    }

    /**
     * Android refused the microphone to Shuttle even though Shuttle holds the grant: the engine
     * records on Shuttle's behalf, and a while-in-use permission needs the app to count as "in
     * use". The engine's own voice screen listens instead, records as itself, and sends the
     * words back to [engineScreen]. Those words arrive when the screen has closed, so they are
     * final only; the running guess stays on the engine's screen.
     */
    private fun listenWithEngineScreen() {
        hint = null
        val request = VoiceScreen.intent(context)
        val opened = request != null && runCatching { engineScreen?.launch(request) }.getOrNull() != null
        if (!opened) hint = "No voice screen is available. Install Distillery or another speech engine."
    }

    fun submit(text: String, spoken: Boolean) {
        hint = null
        val from = vm.exchanges.size
        // A model reply finishes later, so what happens next waits for it.
        vm.submit(context, text) { close -> after(close, spoken, from) }
    }

    fun confirm(exchange: AssistantViewModel.Exchange) {
        val from = vm.exchanges.size
        after(vm.confirm(context, exchange), spoken = false, from)
    }

    fun retry(exchange: AssistantViewModel.Exchange) {
        val from = vm.exchanges.size
        after(vm.retry(context, exchange), spoken = false, from)
    }

    /**
     * Decide what follows the results added since index [from]: close, speak them, and listen
     * for a yes/no if the last one asks one.
     */
    private fun after(closePanel: Boolean, spoken: Boolean, from: Int) {
        if (closePanel) {
            // Another app or screen is opening; it's the answer.
            voice?.stopSpeaking()
            onClose()
            return
        }
        if (!spoken || voice == null) return
        val added = vm.exchanges.drop(from)
        val last = added.lastOrNull() ?: return
        val waitForAnswer = last.result is ToolResult.Confirm && !last.settled
        val next: () -> Unit = { if (waitForAnswer) listenForAnswer(last.id) }
        if (speakReplies()) voice.speak(added.joinToString(" ") { speechFor(it.result) }, next) else next()
    }

    private fun listenForAnswer(id: Int) {
        val v = voice ?: return
        if (!context.hasAccess(Access.MICROPHONE)) return
        v.listen(
            heard = { said ->
                val exchange = vm.exchanges.firstOrNull { it.id == id && !it.settled }
                when {
                    exchange == null -> submit(said, spoken = true)
                    else -> when (Replies.yesNo(said)) {
                        Replies.Answer.YES -> {
                            val from = vm.exchanges.size
                            after(vm.confirm(context, exchange), spoken = true, from)
                        }
                        Replies.Answer.NO -> {
                            val from = vm.exchanges.size
                            vm.cancel(exchange)
                            after(false, spoken = true, from)
                        }
                        null -> submit(said, spoken = true)
                    }
                }
            },
            // Silence leaves the card on screen to tap.
            missed = { hint = "Tap Send or Cancel, or tap the mic and say yes or no." },
        )
    }

    /** What to say for a result. Confirmations end in a question so a yes/no fits. */
    private fun speechFor(result: ToolResult): String = when (result) {
        is ToolResult.Confirm ->
            if (result.text.trimEnd().endsWith("?")) result.text
            else "${result.text.trimEnd('.', ' ')}. ${result.confirmLabel} it?"
        // Read the words, not the Markdown ("asterisk asterisk").
        else -> Markdown.plain(result.text)
    }
}
