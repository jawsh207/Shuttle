package app.shuttle.assistant.voice

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.speech.RecognitionService
import android.speech.RecognizerIntent

/**
 * The phone's speech engine as a screen: the `RECOGNIZE_SPEECH` activity.
 *
 * Android checks the microphone permission of the app that asked for speech, not of the
 * engine that records for it. A while-in-use microphone permission needs the app to be
 * "in use", and a check made on Shuttle's behalf can fail, in which case the engine answers
 * `ERROR_INSUFFICIENT_PERMISSIONS` even though Shuttle holds the grant. Then the engine's own
 * screen listens instead: there the engine records as itself, in a window of its own, and
 * hands the words back as `EXTRA_RESULTS`.
 *
 * Only final words come back that way; the running guess stays on the engine's screen.
 */
object VoiceScreen {

    /** Where Android keeps the chosen engine's component name (not in the public API). */
    private const val ENGINE_SETTING = "voice_recognition_service"

    /**
     * The request that opens the engine's voice screen, or null when no installed app shows
     * one. The app's own engine is tried first, then whichever app answers.
     */
    fun intent(context: Context): Intent? {
        val request = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
        val engine = enginePackage(context)
        if (engine != null) {
            val scoped = Intent(request).setPackage(engine)
            if (shows(context, scoped)) return scoped
        }
        return if (shows(context, request)) request else null
    }

    private fun shows(context: Context, intent: Intent): Boolean =
        runCatching { context.packageManager.queryIntentActivities(intent, 0) }.getOrNull()?.isNotEmpty() == true

    /** The package of the engine chosen in the phone's settings, or of the only one installed. */
    private fun enginePackage(context: Context): String? {
        // Not a public constant, but it's what the system's voice input setting writes.
        val chosen = runCatching {
            Settings.Secure.getString(context.contentResolver, ENGINE_SETTING)
        }.getOrNull()
        ComponentName.unflattenFromString(chosen ?: "")?.packageName?.let { return it }
        return runCatching {
            context.packageManager.queryIntentServices(Intent(RecognitionService.SERVICE_INTERFACE), 0)
                .mapNotNull { it.serviceInfo?.packageName }
                .distinct()
                .singleOrNull()
        }.getOrNull()
    }
}
