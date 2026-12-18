package app.shuttle.assistant.llm

/**
 * The JNI entry points into the native library (src/main/cpp/shuttle_llm.cpp, built on
 * llama.cpp). Nothing else in the app calls these directly; [LocalModel] wraps them with
 * loading, threading and idle unloading.
 *
 * The names here must match the C++ function names, so R8 keeps them (proguard-rules.pro).
 */
object LlamaEngine {

    init {
        System.loadLibrary("shuttle_llm")
    }

    /** Called by native code with each chunk of complete UTF-8 text; return false to stop. */
    fun interface PieceSink {
        fun onPiece(bytes: ByteArray): Boolean
    }

    /** Loads a GGUF model, to read and write with that many threads; returns a handle, or 0 if it couldn't be loaded. */
    external fun nativeLoad(path: String, nCtx: Int, nRead: Int, nWrite: Int): Long

    /**
     * Streams a reply to [prompt]; with [maxTokens] 0 it only reads the prompt (warm-up).
     * Returns 0 when finished, -4 when stopped by [nativeCancel]; -1 if the prompt couldn't be
     * tokenized, -2 if it doesn't fit the context, -3 if the model failed. A non-empty [grammar]
     * (GBNF, see [ToolGrammar]) applies from the first `<tool_call>` the model writes, or, with a
     * non-empty [trigger] regex, from its first group (used to skip calls mentioned while thinking),
     * or, with [ToolGrammar.FROM_START], from the first word.
     */
    /** How far the current read has got: tokens read, tokens to read. Any thread. */
    external fun nativeProgress(handle: Long): IntArray

    /** The last reply's timing: tokens read, ms reading, tokens written, ms writing. */
    external fun nativeStats(handle: Long): LongArray

    external fun nativeGenerate(handle: Long, prompt: String, maxTokens: Int, temperature: Float, grammar: String, trigger: String, sink: PieceSink): Int

    /** Saves what the model has read so far to [path]; false if nothing was saved. */
    external fun nativeSaveState(handle: Long, path: String): Boolean

    /** Restores a saved state; returns the tokens restored, or 0 if the file doesn't fit. */
    external fun nativeLoadState(handle: Long, path: String): Int

    /** Stops a running [nativeGenerate] as soon as possible, even mid-prompt. Any thread. */
    external fun nativeCancel(handle: Long)

    external fun nativeFree(handle: Long)

    /**
     * Milliseconds to read [read] tokens and to write [write], with [threads]; -1s if stopped.
     * [kept]: threads that stay, as for replies, rather than new ones each step; [cores]: pinned
     * to these, if any. Clears what was read, and leaves the threads so: free the model after.
     */
    external fun nativeSpeed(handle: Long, threads: Int, read: Int, write: Int, kept: Boolean, cores: IntArray): LongArray

    /** The processor instructions used for the model's weights ("I8MM"), known once a model has loaded. */
    external fun nativeInstructions(): String
}
