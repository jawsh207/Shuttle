package app.shuttle.assistant.llm

import android.os.Handler
import android.view.Choreographer
import android.os.Looper
import java.io.File
import java.util.concurrent.Executors

/**
 * The downloaded model, ready to answer: loads it on first use, runs one reply at a time on a
 * background thread, and unloads it after a few idle minutes to give the memory back.
 *
 * Reading a prompt is the slow part on a phone's CPU, far slower than writing the reply, and
 * every prompt starts with the same instructions and tool list. That shared start is read only
 * once per model: afterwards its state is saved to a file ([configure]'s folder), and every
 * later load restores it in a moment instead of reading it again. [prepare] does this as soon
 * as the assistant opens (just after its first frame), so a request only has to read the new
 * words. The model holds about 3 GB while loaded and is let go after ten quiet minutes.
 *
 * The context is capped at 12K tokens: the instructions and tool list (about 3.5K), the chat
 * so far, a shared article and a reply fit, using far less memory than the model's full 128K.
 */
object LocalModel {

    private const val CONTEXT = 12288
    private const val IDLE_UNLOAD_MS = 10 * 60 * 1000L

    /** Tokens read and written for each line of the speed test. */
    private const val SPEED_READ = 512
    private const val SPEED_WRITE = 16

    /** Tokens loaded first for its long-chat lines: about what Shuttle's instructions take. */
    private const val SPEED_LOADED = 3600

    /** Reads at least this long (in tokens) show their progress. */
    private const val LONG_READ = 300

    sealed interface Event {
        /** What's happening before the first words: "Loading the model…", "Thinking…". */
        data class Status(val text: String) : Event
        /** The visible reply so far (already cleaned of tool-call markup by the caller). */
        data class Text(val raw: String) : Event
        /** [timing]: how long reading and writing took, for the debug build's readout. */
        data class Finished(val raw: String, val timing: String? = null) : Event
        data class Failed(val message: String) : Event
    }

    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "shuttle-model").apply { priority = Thread.NORM_PRIORITY } }
    private val main = Handler(Looper.getMainLooper())
    // Unloads after a while unused, but never while Shuttle is on screen: then the next
    // question would wait for the model to load again.
    private val unload: Runnable = object : Runnable {
        override fun run() {
            if (onScreen > 0) main.postDelayed(this, IDLE_UNLOAD_MS) else worker.execute { release() }
        }
    }

    /** Shuttle screens currently showing (the chat, the panel). */
    private var onScreen = 0

    /**
     * A Shuttle screen came into view: keep the model loaded while it's showing, and load it
     * now if it was unloaded while Shuttle was in the background, so a question doesn't wait.
     * Called from the main thread.
     */
    fun screenShown(file: File?) {
        onScreen++
        main.removeCallbacks(unload)
        if (file != null && (handle == 0L || loadedPath != file.path)) prepareAfterFirstFrame(file)
    }

    /** A Shuttle screen went out of view; the model unloads after a while unused. */
    fun screenHidden() {
        onScreen = (onScreen - 1).coerceAtLeast(0)
        main.removeCallbacks(unload)
        main.postDelayed(unload, IDLE_UNLOAD_MS)
    }

    @Volatile private var handle = 0L
    @Volatile private var loadedPath: String? = null
    @Volatile private var cancelled = false

    @Volatile private var prefix: String = ""
    @Volatile private var stateDir: File? = null

    @Volatile private var grammar: String = ""

    /**
     * The prompt start every request shares, where its saved state is kept, and the grammar
     * that holds the model to the tools it was given once it starts a call ([ToolGrammar]).
     */
    fun configure(prefix: String, stateDir: File, grammar: String = "") {
        this.prefix = prefix
        this.stateDir = stateDir
        this.grammar = grammar
    }

    /** One file per model and instructions; a change to either reads them afresh. */
    private fun stateFile(model: File): File? {
        val dir = stateDir ?: return null
        if (prefix.isEmpty()) return null
        val key = Integer.toHexString(prefix.hashCode()) + "-" + prefix.length
        return File(dir, "${model.nameWithoutExtension}-$key.state")
    }

    /** Stops the reply being written straight away, even while it's still reading. */
    fun cancel() {
        cancelled = true
        // Under the lock: Stop pressed just as the worker unloads the model would otherwise
        // reach into memory nativeFree had just released.
        synchronized(handleLock) { handle.takeIf { it != 0L }?.let { LlamaEngine.nativeCancel(it) } }
    }

    private val handleLock = Any()

    /**
     * Loads the model and gets the shared prompt start ready in the background: restored from
     * its saved state, or read and then saved the first time. Waits behind a running reply.
     */
    fun prepare(file: File) {
        main.removeCallbacks(unload)
        worker.execute {
            try {
                if (!ensureLoaded(file) || prefix.isEmpty()) return@execute
                gettingReady = stateFile(file)?.exists() == false
                // Cheap when the state was restored: everything but the last token is reused.
                val code = LlamaEngine.nativeGenerate(handle, prefix, 0, 0f, "", "") { false }
                gettingReady = false
                val state = stateFile(file)
                if (code == 0 && state != null && !state.exists()) {
                    state.parentFile?.mkdirs()
                    // Only one saved state is worth keeping.
                    state.parentFile?.listFiles { f -> f.name.endsWith(".state") }?.forEach { it.delete() }
                    if (!LlamaEngine.nativeSaveState(handle, state.path)) state.delete()
                }
            } catch (_: Throwable) {
                // A failed warm-up just means the first request does the work instead.
            } finally {
                gettingReady = false
                main.postDelayed(unload, IDLE_UNLOAD_MS)
            }
        }
    }

    /**
     * [prepare], once the screen has drawn its first frame. Loading 2 GB and restoring the
     * saved instructions keeps the CPU and storage busy for a moment, so starting it in the
     * same instant as the screen would slow the screen down; a question asked before then
     * simply waits for it.
     */
    fun prepareAfterFirstFrame(file: File) {
        Choreographer.getInstance().postFrameCallback { main.post { prepare(file) } }
    }

    /**
     * Writes a reply to [prompt] with the model in [file]. [onEvent] is called on the main
     * thread with the growing raw text, then once with [Event.Finished] or [Event.Failed].
     * [shouldStop] can end it early once it has seen enough (it gets the raw text so far).
     * With [mustCall], a grammar, the reply has to be a tool call that fits it, from the first word.
     */
    fun generate(
        file: File,
        prompt: String,
        maxTokens: Int = 1024,
        temperature: Float = 0.3f,
        shouldStop: (String) -> Boolean = { false },
        thinking: Boolean = false,
        mustCall: String? = null,
        onEvent: (Event) -> Unit,
    ) {
        main.removeCallbacks(unload)
        cancelled = false
        // Asked while the instructions are being read afresh (once after each update, which
        // takes a while on a phone): say so, rather than a long unexplained "Thinking…".
        if (gettingReady) post(onEvent, Event.Status("Getting ready after an update (only this once)…"))
        worker.execute {
            try {
                if (cancelled) {
                    post(onEvent, Event.Finished(""))
                    return@execute
                }
                if (handle == 0L || loadedPath != file.path) post(onEvent, Event.Status("Loading the model…"))
                if (!ensureLoaded(file)) {
                    post(onEvent, Event.Failed("The model couldn't be loaded. Try deleting and downloading it again in Settings."))
                    return@execute
                }
                post(onEvent, Event.Status("Thinking…"))
                // A long read (a long chat, a page, or the instructions read afresh) can take a
                // while on a phone: show how far it's got instead of an unexplained wait.
                var written = false
                reading = true
                val h = handle
                val progress = object : Runnable {
                    var shown = false
                    override fun run() {
                        if (written || cancelled || !reading) return
                        val p = runCatching { LlamaEngine.nativeProgress(h) }.getOrNull()
                        if (p != null && p.size == 2 && p[1] >= LONG_READ) {
                            if (p[0] < p[1]) {
                                shown = true
                                onEvent(Event.Status("Reading… ${p[0] * 100 / p[1]}% of ${p[1]} tokens"))
                            } else if (shown) {
                                shown = false
                                onEvent(Event.Status("Thinking…"))
                            }
                        }
                        main.postDelayed(this, 700)
                    }
                }
                main.postDelayed(progress, 700)
                // With thinking on, the prompt already opened the thinking block: start the text
                // with it too, so readers of the reply know where thinking ends. The grammar
                // then waits for a call after "</think>", not one mentioned while thinking.
                val out = StringBuilder(if (thinking) "<think>\n" else "")
                val trigger = when {
                    mustCall != null -> ToolGrammar.FROM_START
                    thinking -> ToolGrammar.AFTER_THINKING
                    else -> ""
                }
                var lastSent = 0L
                val code = LlamaEngine.nativeGenerate(handle, prompt, maxTokens, temperature, mustCall ?: grammar, trigger) { bytes ->
                    written = true
                    out.append(String(bytes, Charsets.UTF_8))
                    val now = System.currentTimeMillis()
                    // Update the screen at most ~20 times a second.
                    if (now - lastSent > 50) {
                        lastSent = now
                        post(onEvent, Event.Text(out.toString()))
                    }
                    !cancelled && !shouldStop(out.toString())
                }
                written = true
                reading = false
                val timing = runCatching { timingOf(LlamaEngine.nativeStats(handle), thinking) }.getOrNull()
                // No saved copy of the instructions (the warm-up's save failed or never ran):
                // save what was just read, so the next load doesn't read them all again.
                if (code == 0) stateFile(file)?.takeIf { !it.exists() }?.let { state ->
                    runCatching {
                        state.parentFile?.mkdirs()
                        if (!LlamaEngine.nativeSaveState(handle, state.path)) state.delete()
                    }
                }
                when (code) {
                    0, -4 -> post(onEvent, Event.Finished(out.toString(), timing))
                    -2 -> post(onEvent, Event.Failed("This chat is too long for the model. Start a new chat to keep going."))
                    else -> post(onEvent, Event.Failed("The model stopped unexpectedly (code $code)."))
                }
            } catch (e: Throwable) {
                post(onEvent, Event.Failed("The model stopped unexpectedly: ${e.message ?: e.javaClass.simpleName}"))
            } finally {
                reading = false
                main.postDelayed(unload, IDLE_UNLOAD_MS)
            }
        }
    }

    /**
     * The debug build's speed test: how fast this phone reads and writes with different numbers
     * of threads, and which processor instructions are in use. [onUpdate] gets the growing
     * report on the main thread, and true when it's finished. Four threads
     * run again, to show how much the heat slowed the phone down meanwhile, and then come the
     * speeds with as much already loaded as in a real chat, which are what a reply gets.
     */
    fun speedTest(file: File, onUpdate: (String, Boolean) -> Unit) {
        main.removeCallbacks(unload)
        cancelled = false
        worker.execute {
            val report = StringBuilder()
            fun show(done: Boolean = false) = report.toString().let { text -> main.post { onUpdate(text, done) } }
            try {
                report.append("Loading the model…")
                show()
                if (!ensureLoaded(file)) {
                    report.clear().append("The model couldn't be loaded.")
                    return@execute
                }
                val speeds = Cores.speeds()
                val count = Runtime.getRuntime().availableProcessors()
                report.clear().append(
                    "${android.os.Build.MODEL}, $count cores (${Cores.describe(speeds)}), instructions: ${LlamaEngine.nativeInstructions().ifEmpty { "basic" }}\n" +
                        "Shuttle uses ${Cores.threads(speeds)} threads\n",
                )
                show()
                // A first short run wakes the fast cores up, so the first result isn't unfairly slow.
                LlamaEngine.nativeSpeed(handle, 4, 0, 128, 8)
                fun run(threads: Int, name: String = "", loaded: Int = 0, reads: Int = SPEED_READ): Boolean {
                    if (cancelled) return false
                    val (read, write, load) = LlamaEngine.nativeSpeed(handle, threads, loaded, reads, SPEED_WRITE).toList()
                    if (read <= 0 || write <= 0) return false
                    if (load > 0 && loaded > 0) {
                        report.append(String.format(java.util.Locale.US, " took %.0f s (%.0f/s)", load / 1000.0, loaded * 1000.0 / load))
                    }
                    report.append(
                        String.format(
                            java.util.Locale.US, "\n%d threads%s: reads %.0f/s, writes %.1f/s",
                            threads, name, reads * 1000.0 / read, SPEED_WRITE * 1000.0 / write,
                        ),
                    )
                    show()
                    return true
                }
                val ok = listOf(2, 3, 4, 5, 6, 8).filter { it <= count }.all { run(it) } && run(4, " again")
                // As in a real chat: every word looks back over the instructions too.
                if (ok && !cancelled) {
                    report.append("\n\nWith a long chat: loading $SPEED_LOADED tokens")
                    show()
                    listOf(Cores.threads(speeds), 4, 2).distinct().all { run(it, loaded = SPEED_LOADED, reads = 32) }
                }
            } catch (e: Throwable) {
                report.append("\nThe test stopped: ${e.message ?: e.javaClass.simpleName}")
            } finally {
                // The test replaced what the model had read and its thread count: load afresh next time.
                release()
                show(done = true)
            }
        }
    }

    /** "Read 412 tokens in 3.1 s · wrote 86 in 9.4 s (9.1/s), thinking first". */
    private fun timingOf(stats: LongArray, thinking: Boolean): String? {
        if (stats.size < 4) return null
        val (read, readMs, wrote, wroteMs) = stats.toList()
        val rate = if (wroteMs > 0) wrote * 1000.0 / wroteMs else 0.0
        return String.format(
            java.util.Locale.US, "Read %d tokens in %.1f s · wrote %d in %.1f s (%.1f/s)%s",
            read, readMs / 1000.0, wrote, wroteMs / 1000.0, rate, if (thinking) ", thinking first" else "",
        )
    }

    /** A reply is being read or written (the progress line stops when it isn't). */
    @Volatile private var reading = false

    /** Reading the instructions afresh (after an update): the first answer waits for it. */
    @Volatile private var gettingReady = false

    private fun post(onEvent: (Event) -> Unit, event: Event) = main.post { onEvent(event) }

    /** On the worker thread. */
    private fun ensureLoaded(file: File): Boolean {
        if (handle != 0L && loadedPath == file.path) return true
        release()
        if (!file.exists()) return false
        val threads = Cores.threads(Cores.speeds())
        handle = LlamaEngine.nativeLoad(file.path, CONTEXT, threads, threads)
        loadedPath = if (handle != 0L) file.path else null
        if (handle == 0L) return false
        // Restore the instructions already read on an earlier run; a file from another model or
        // llama.cpp version simply doesn't load and is replaced on the next prepare.
        stateFile(file)?.takeIf { it.exists() }?.let { state ->
            if (LlamaEngine.nativeLoadState(handle, state.path) == 0) state.delete()
        }
        return true
    }

    /** On the worker thread. */
    private fun release() {
        synchronized(handleLock) {
            if (handle != 0L) LlamaEngine.nativeFree(handle)
            handle = 0L
        }
        loadedPath = null
    }

    /** Before the model file is deleted or replaced. */
    fun unloadNow() {
        main.removeCallbacks(unload)
        worker.execute { release() }
    }
}
