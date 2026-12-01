package app.shuttle.assistant

import android.content.Intent
import android.os.Bundle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.IntOffset
import app.shuttle.assistant.chats.ChatPrefs
import app.shuttle.assistant.chats.ChatStore
import app.shuttle.assistant.llm.LocalModel
import app.shuttle.assistant.llm.ModelManager
import app.shuttle.assistant.llm.ModelPrompts
import app.shuttle.assistant.tools.DeviceTools
import app.shuttle.assistant.ui.AssistantViewModel
import app.shuttle.assistant.ui.ChatScreen
import app.shuttle.assistant.ui.SettingsScreen
import app.shuttle.assistant.ui.theme.ShuttleTheme
import app.shuttle.assistant.voice.VoicePrefs
import app.shuttle.assistant.voice.VoiceSession
import java.io.File

/**
 * The launcher entry: Shuttle's full-screen chat, with Settings sliding in over it from the
 * gear in the search bar (as in Dialtone).
 *
 * The assist gesture never comes here; it opens the small bottom panel
 * ([app.shuttle.assistant.assist.AssistActivity]). Both run the same conversation code. This
 * chat is saved as it goes to the app's private storage ([ChatStore]), and keeps its
 * conversation across rotation and trips to other apps that a command opened. Each fresh
 * launch starts a new chat; earlier ones are behind the search bar. It's also a share target:
 * text or a link shared to Shuttle waits in the chat with Summarize, Key points, Explain and
 * Translate buttons, or a question typed about it.
 */
class MainActivity : ComponentActivity() {

    // The conversation outlives this screen (see ChatHost), so an answer keeps going when the
    // app is closed and is there when it's opened again.
    private val vm: AssistantViewModel by lazy { ViewModelProvider(ChatHost)[AssistantViewModel::class.java] }
    private var voice: VoiceSession? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        DeviceTools.prepare(this)
        ModelManager.start(this)
        // The model loads (and reads its instructions) whenever this screen comes into view,
        // in onStart, so the first question is quick.
        LocalModel.configure(ModelPrompts.prefix(), File(filesDir, "model-state"), ModelPrompts.grammar)
        val prefs = VoicePrefs(this)
        val chatPrefs = ChatPrefs(applicationContext)
        val store = ChatStore(File(filesDir, "chats"))
        vm.attach(this, store) { chatPrefs.saveChats }
        // Each launch starts a new chat, unless an answer is still being written: then it's
        // shown where it was left.
        if (savedInstanceState == null && vm.startFresh()) vm.newChat()
        // Shared from another app ("Share › Shuttle"): offer to summarize, explain or translate it.
        if (savedInstanceState == null) takeShared(intent)
        val session = VoiceSession(this).also { voice = it }
        setContent {
            ShuttleTheme {
                var settingsOpen by rememberSaveable { mutableStateOf(false) }
                BackHandler(enabled = settingsOpen) { settingsOpen = false }
                val effects = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
                val spatial = MaterialTheme.motionScheme.defaultSpatialSpec<IntOffset>()
                Box(Modifier.fillMaxSize()) {
                    ChatScreen(
                        vm = vm,
                        voice = session,
                        speakReplies = { prefs.speakReplies },
                        store = store,
                        saving = { chatPrefs.saveChats },
                        onOpenSettings = { settingsOpen = true },
                    )
                    AnimatedVisibility(
                        visible = settingsOpen,
                        enter = slideInHorizontally(spatial) { it / 4 } + fadeIn(effects),
                        exit = slideOutHorizontally(spatial) { it / 4 } + fadeOut(effects),
                    ) {
                        SettingsScreen(
                            chatPrefs = chatPrefs,
                            onDeleteAllChats = {
                                store.deleteAll()
                                vm.newChat()
                            },
                            onBack = { settingsOpen = false },
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        takeShared(intent)
    }

    private fun takeShared(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND) return
        val text = intent.getStringExtra(Intent.EXTRA_TEXT) ?: intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString() ?: return
        vm.share(text, intent.getStringExtra(Intent.EXTRA_SUBJECT) ?: intent.getStringExtra(Intent.EXTRA_TITLE))
    }

    override fun onStart() {
        super.onStart()
        LocalModel.screenShown(ModelManager.ready?.file)
    }

    override fun onStop() {
        LocalModel.screenHidden()
        super.onStop()
    }

    override fun onDestroy() {
        if (!isChangingConfigurations) vm.screenClosed()
        voice?.close()
        voice = null
        super.onDestroy()
    }
}

/**
 * Holds the full-screen chat's conversation for as long as Shuttle's process runs, not just as
 * long as its screen is open: closing the app doesn't drop an answer that's being written.
 */
object ChatHost : ViewModelStoreOwner {
    /** The swipe-up panel's conversation, kept apart from the full-screen chat's. */
    const val PANEL = "panel"

    override val viewModelStore = ViewModelStore()
}
