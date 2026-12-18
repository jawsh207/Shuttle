// The on-device language model, as seen from Kotlin (app.shuttle.assistant.llm.LlamaEngine).
//
// A thin JNI layer over llama.cpp: load a GGUF model, run a prompt and stream the reply back
// piece by piece, and free everything again. All prompt formatting, tool calling and
// conversation logic live in Kotlin; this file only turns text into tokens and tokens back
// into text.
//
// Three details matter on a phone:
// - Prefix reuse. Each turn's prompt is the whole conversation so far, so it mostly repeats
//   the previous one. The tokens already in the model's memory (KV cache) are kept and only
//   the new part is processed, which keeps replies quick as a chat grows.
// - Saved state. The instructions every prompt starts with can be read once and saved to a
//   file (nativeSaveState); loading that file is far faster than reading them again.
// - UTF-8. A token can end in the middle of a multi-byte character (emoji, accents). Pieces
//   are held back until they form complete characters and sent to Kotlin as bytes, because
//   JNI's NewStringUTF can't take 4-byte characters.

#include <jni.h>
#include <android/log.h>
#include <cstring>

#include <algorithm>
#include <atomic>
#include <chrono>
#include <cmath>
#include <string>
#include <vector>

#include "ggml-cpu.h"
#include "llama.h"

#define TAG "ShuttleLlm"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

namespace {

struct Engine {
    llama_model * model = nullptr;
    llama_context * ctx = nullptr;
    llama_batch_ext * batch = nullptr;
    const llama_vocab * vocab = nullptr;
    ggml_threadpool * read_pool = nullptr;   // the threads that read prompts
    ggml_threadpool * write_pool = nullptr;  // the threads that write replies, a word at a time
    std::vector<llama_token> cached;  // tokens currently held in the KV cache, in order
    int n_batch = 512;
    int speed_loaded = 0;  // tokens the speed test has loaded before its runs
    std::atomic<bool> abort{false};   // set by nativeCancel from the UI thread
    // The last reply's timing, for the debug build's readout: tokens read and the time taken,
    // tokens written and the time taken.
    long stats[4] = {0, 0, 0, 0};
    // How far the current read has got (tokens read, tokens to read), for a progress line.
    std::atomic<int> read_done{0};
    std::atomic<int> read_total{0};
};

static long now_ms() {
    return std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now().time_since_epoch()).count();
}

// Checked by llama.cpp during every computation, so Stop works even while a long prompt is
// still being read, not only between words of the reply.
bool should_abort(void * data) {
    return static_cast<Engine *>(data)->abort.load();
}

// Which processor instructions KleidiAI picked for the model's 4-bit weights ("I8MM",
// "DOTPROD"...): it only says so in llama.cpp's log, while the model loads.
std::string g_instructions;

void log_callback(ggml_log_level level, const char * text, void *) {
    static const char kernel[] = "primary q4 kernel feature ";
    if (const char * found = strstr(text, kernel)) {
        g_instructions = found + sizeof(kernel) - 1;
        while (!g_instructions.empty() && g_instructions.back() == '\n') g_instructions.pop_back();
    }
    if (level >= GGML_LOG_LEVEL_ERROR) {
        __android_log_print(ANDROID_LOG_ERROR, TAG, "%s", text);
    }
}

// Gives the model threads that stay. Without this llama.cpp starts new threads for every step
// and ends them after it, and each written word is a step: on a Pixel 8 that made writing
// with 4 threads fourteen times slower (0.6 words a second instead of 8.6). Reading and writing
// have their own, since they're fastest with different numbers; the ones not in use sleep.
// Android chooses the cores: keeping each thread on one fast core was no faster.
void use_pools(Engine & e, int n_read, int n_write) {
    auto make = [&](int n, bool asleep) {
        ggml_threadpool_params p = ggml_threadpool_params_default(n);
        p.paused = asleep;  // woken by their first use, instead of spinning until then
        return ggml_threadpool_new(&p);
    };
    llama_detach_threadpool(e.ctx);
    if (e.read_pool) ggml_threadpool_free(e.read_pool);
    if (e.write_pool) ggml_threadpool_free(e.write_pool);
    e.read_pool = e.write_pool = nullptr;
    e.read_pool = make(n_read, false);
    e.write_pool = make(n_write, true);
    if (e.read_pool && e.write_pool) llama_attach_threadpool(e.ctx, e.write_pool, e.read_pool);
}

// Length of the longest prefix of `s` that ends on a complete UTF-8 character.
size_t complete_utf8(const std::string & s) {
    if (s.empty()) return 0;
    // Find where the last character starts (skip back over continuation bytes 10xxxxxx).
    size_t start = s.size() - 1;
    while (start > 0 && (static_cast<unsigned char>(s[start]) & 0xC0) == 0x80 && s.size() - start < 4) --start;
    const auto lead = static_cast<unsigned char>(s[start]);
    size_t need = 1;
    if ((lead & 0xE0) == 0xC0) need = 2;
    else if ((lead & 0xF0) == 0xE0) need = 3;
    else if ((lead & 0xF8) == 0xF0) need = 4;
    return (s.size() - start >= need) ? s.size() : start;
}

// Feeds tokens[from..] into the model at positions from.., in chunks of n_batch.
// Only the very last token asks for logits. Returns false on failure.
bool feed(Engine & e, const std::vector<llama_token> & tokens, size_t from) {
    e.read_total = static_cast<int>(tokens.size() - from);
    e.read_done = 0;
    for (size_t start = from; start < tokens.size(); start += e.n_batch) {
        const size_t end = std::min(tokens.size(), start + static_cast<size_t>(e.n_batch));
        llama_batch_ext_clear(e.batch);
        for (size_t i = start; i < end; ++i) {
            const int32_t idx = llama_batch_ext_add_token(e.batch, 0, tokens[i]);
            if (idx < 0) return false;
            const llama_pos pos = static_cast<llama_pos>(i);
            llama_batch_ext_set_pos(e.batch, idx, &pos);
            if (i + 1 == tokens.size()) llama_batch_ext_set_output_logits(e.batch, idx, true);
        }
        if (llama_process(e.ctx, LLAMA_PROCESS_TYPE_DECODE, e.batch) != 0) return false;
        e.read_done = static_cast<int>(end - from);
    }
    return true;
}

}  // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_app_shuttle_assistant_llm_LlamaEngine_nativeLoad(JNIEnv * env, jobject, jstring jpath, jint n_ctx, jint n_read, jint n_write) {
    llama_log_set(log_callback, nullptr);
    llama_backend_init();

    const char * path = env->GetStringUTFChars(jpath, nullptr);
    llama_model_params mp = llama_model_default_params();
    mp.n_gpu_layers = 0;  // CPU only: no vendor GPU drivers on GrapheneOS-style builds
    llama_model * model = llama_model_load_from_file(path, mp);
    env->ReleaseStringUTFChars(jpath, path);
    if (!model) {
        LOGE("could not load model");
        return 0;
    }

    llama_context_params cp = llama_context_default_params();
    cp.n_ctx = static_cast<uint32_t>(n_ctx);
    cp.n_batch = 512;
    cp.n_threads = n_write;
    cp.n_threads_batch = n_read;
    // The chat memory (KV cache) stays in 16 bits. In 8 bits it would take 0.5 GB less, but
    // llama.cpp's fast attention code can't use it, and reading with a few thousand tokens
    // already in the chat (the instructions alone are 3,600) took more than twice as long.
    llama_context * ctx = llama_init_from_model(model, cp);
    if (!ctx) {
        LOGE("could not create context");
        llama_model_free(model);
        return 0;
    }

    auto * e = new Engine();
    e->model = model;
    e->ctx = ctx;
    e->vocab = llama_model_get_vocab(model);
    e->batch = llama_batch_ext_init(ctx);
    llama_set_abort_callback(ctx, should_abort, e);
    e->n_batch = static_cast<int>(cp.n_batch);
    use_pools(*e, n_read, n_write);
    LOGI("model loaded, n_ctx=%d threads: %d reading, %d writing", n_ctx, n_read, n_write);
    return reinterpret_cast<jlong>(e);
}

// Runs `prompt` (already formatted with the model's chat template) and streams the reply.
// `callback.onPiece(byte[])` gets each chunk of complete UTF-8 text and returns false to stop.
// With max_tokens = 0 it only reads the prompt into the cache (warming up for the next turn).
// Returns 0 when the model finished, -4 when it was stopped, or a negative code on failure:
// -1 tokenizing failed, -2 prompt too long for the context, -3 model failure.
JNIEXPORT jint JNICALL
Java_app_shuttle_assistant_llm_LlamaEngine_nativeGenerate(
        JNIEnv * env, jobject, jlong handle, jstring jprompt, jint max_tokens, jfloat temperature, jstring jgrammar, jstring jtrigger, jobject callback) {
    auto * e = reinterpret_cast<Engine *>(handle);
    if (!e) return -3;
    e->abort = false;

    jclass cls = env->GetObjectClass(callback);
    jmethodID on_piece = env->GetMethodID(cls, "onPiece", "([B)Z");

    const char * cprompt = env->GetStringUTFChars(jprompt, nullptr);
    const std::string prompt(cprompt);
    env->ReleaseStringUTFChars(jprompt, cprompt);

    // The template already contains every special token, so none are added here.
    int n = -llama_tokenize(e->vocab, prompt.c_str(), static_cast<int32_t>(prompt.size()), nullptr, 0, false, true);
    if (n <= 0) return -1;
    std::vector<llama_token> tokens(n);
    if (llama_tokenize(e->vocab, prompt.c_str(), static_cast<int32_t>(prompt.size()), tokens.data(), n, false, true) < 0) {
        return -1;
    }
    const auto n_ctx = static_cast<size_t>(llama_n_ctx(e->ctx));
    if (tokens.size() + 16 >= n_ctx) return -2;

    // Keep the part of the cache that matches this prompt; always re-feed at least one token
    // so there are fresh logits to sample from.
    size_t keep = 0;
    while (keep < e->cached.size() && keep < tokens.size() && e->cached[keep] == tokens[keep]) ++keep;
    if (keep == tokens.size()) --keep;
    llama_memory_seq_rm(llama_get_memory(e->ctx), 0, static_cast<llama_pos>(keep), -1);
    e->cached.assign(tokens.begin(), tokens.begin() + static_cast<long>(keep));
    const long read_start = now_ms();
    e->stats[0] = static_cast<long>(tokens.size() - keep);
    e->stats[2] = 0;
    e->stats[3] = 0;
    const bool fed = feed(*e, tokens, keep);
    e->stats[1] = now_ms() - read_start;
    if (!fed) {
        // A stopped or failed read leaves the cache half-written: start clean next time.
        e->cached.clear();
        llama_memory_clear(llama_get_memory(e->ctx), true);
        return e->abort ? -4 : -3;
    }
    e->cached = tokens;

    llama_sampler * smpl = llama_sampler_chain_init(llama_sampler_chain_default_params());
    // The tool grammar is kept apart from the chain. It's lazy: nothing is constrained until the
    // model writes "<tool_call>", so ordinary answers are untouched. Once it is, checking every
    // one of the ~100,000 possible tokens against it for each word is slow on a phone, so the
    // word is picked first and only checked; only if the grammar refuses it are all tokens
    // checked and the word picked again (as llama.cpp's own tools do). A grammar that fails
    // to parse is skipped rather than fatal.
    llama_sampler * grammar = nullptr;
    const char * cgrammar = jgrammar ? env->GetStringUTFChars(jgrammar, nullptr) : nullptr;
    if (cgrammar && cgrammar[0] != '\0' && max_tokens > 0) {
        // Granite has "<tool_call>" as one token of its own: trigger on that token when it is,
        // on the text otherwise.
        const char * trigger = "<tool_call>";
        llama_token ids[4];
        const int n_ids = llama_tokenize(e->vocab, trigger, static_cast<int32_t>(strlen(trigger)), ids, 4, false, true);
        // A pattern from Kotlin (thinking on: only a call after "</think>") replaces both.
        const char * ctrigger = jtrigger ? env->GetStringUTFChars(jtrigger, nullptr) : nullptr;
        const bool custom = ctrigger && ctrigger[0] != '\0';
        const char * patterns[] = { custom ? ctrigger : trigger };
        // ToolGrammar.FROM_START: the reply has to be a call, so the grammar applies at once.
        const bool from_start = custom && strcmp(ctrigger, "^") == 0;
        llama_sampler * g = from_start ? llama_sampler_init_grammar(e->vocab, cgrammar, "root")
            : (n_ids == 1 && !custom)
            ? llama_sampler_init_grammar_lazy_patterns(e->vocab, cgrammar, "root", nullptr, 0, ids, 1)
            : llama_sampler_init_grammar_lazy_patterns(e->vocab, cgrammar, "root", patterns, 1, nullptr, 0);
        if (ctrigger) env->ReleaseStringUTFChars(jtrigger, ctrigger);
        grammar = g;
    }
    if (cgrammar) env->ReleaseStringUTFChars(jgrammar, cgrammar);
    if (temperature <= 0.0f) {
        llama_sampler_chain_add(smpl, llama_sampler_init_greedy());
    } else {
        // A light penalty on the last 64 tokens written keeps a small model from looping
        // through the same list item or sentence; min_p drops the unlikely tail that makes
        // answers wander.
        llama_sampler_chain_add(smpl, llama_sampler_init_penalties(llama_vocab_n_tokens(e->vocab), 64, 1.05f, 0.0f, 0.0f));
        // min_p goes first: it drops nearly all of the ~100,000 tokens in one pass, where
        // top_p has to work out every one's share and sort them, for each word.
        llama_sampler_chain_add(smpl, llama_sampler_init_min_p(0.05f, 1));
        llama_sampler_chain_add(smpl, llama_sampler_init_top_p(0.95f, 1));
        llama_sampler_chain_add(smpl, llama_sampler_init_temp(temperature));
        // This value means "a new random seed each time", so asking again can answer differently.
        llama_sampler_chain_add(smpl, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));
    }

    const int n_vocab = llama_vocab_n_tokens(e->vocab);
    std::vector<llama_token_data> cur(static_cast<size_t>(n_vocab));
    auto pick = [&]() -> llama_token {
        const float * logits = llama_get_logits_ith(e->ctx, -1);
        auto fill = [&]() {
            for (int t = 0; t < n_vocab; ++t) cur[static_cast<size_t>(t)] = { t, logits[t], 0.0f };
        };
        fill();
        llama_token_data_array all = { cur.data(), cur.size(), -1, false };
        llama_sampler_apply(smpl, &all);
        llama_token tok = all.data[all.selected].id;
        if (grammar) {
            llama_token_data one = { tok, 1.0f, 0.0f };
            llama_token_data_array single = { &one, 1, -1, false };
            llama_sampler_apply(grammar, &single);
            if (std::isinf(single.data[0].logit) && single.data[0].logit < 0) {
                fill();
                llama_token_data_array allowed = { cur.data(), cur.size(), -1, false };
                llama_sampler_apply(grammar, &allowed);
                llama_sampler_apply(smpl, &allowed);
                tok = allowed.data[allowed.selected].id;
            }
            llama_sampler_accept(grammar, tok);
        }
        llama_sampler_accept(smpl, tok);
        return tok;
    };

    std::string pending;
    int result = 0;
    const long write_start = now_ms();
    for (int i = 0; i < max_tokens; ++i) {
        if (e->abort) {
            result = -4;
            break;
        }
        const llama_token tok = pick();
        e->stats[2] = i + 1;
        e->stats[3] = now_ms() - write_start;
        if (llama_vocab_is_eog(e->vocab, tok)) break;

        char buf[256];
        const int len = llama_token_to_piece(e->vocab, tok, buf, sizeof(buf), 0, false);
        if (len > 0) pending.append(buf, static_cast<size_t>(len));

        const size_t ready = complete_utf8(pending);
        if (ready > 0) {
            jbyteArray bytes = env->NewByteArray(static_cast<jsize>(ready));
            env->SetByteArrayRegion(bytes, 0, static_cast<jsize>(ready), reinterpret_cast<const jbyte *>(pending.data()));
            const jboolean go_on = env->CallBooleanMethod(callback, on_piece, bytes);
            env->DeleteLocalRef(bytes);
            pending.erase(0, ready);
            if (env->ExceptionCheck() || !go_on) break;
        }

        if (e->cached.size() + 1 >= n_ctx) break;  // context full
        e->cached.push_back(tok);
        llama_batch_ext_clear(e->batch);
        const int32_t idx = llama_batch_ext_add_token(e->batch, 0, tok);
        const auto pos = static_cast<llama_pos>(e->cached.size() - 1);
        llama_batch_ext_set_pos(e->batch, idx, &pos);
        llama_batch_ext_set_output_logits(e->batch, idx, true);
        if (llama_process(e->ctx, LLAMA_PROCESS_TYPE_DECODE, e->batch) != 0) {
            // The last token isn't in the cache after a stop or failure; drop it from the list.
            e->cached.pop_back();
            llama_memory_seq_rm(llama_get_memory(e->ctx), 0, static_cast<llama_pos>(e->cached.size()), -1);
            result = e->abort ? -4 : -3;
            break;
        }
    }
    llama_sampler_free(smpl);
    if (grammar) llama_sampler_free(grammar);
    return result;
}

// Saves what the model has read so far (the KV cache and its tokens) to `path`, so a later
// load can skip reading it again. Returns false if there's nothing to save or writing failed.
JNIEXPORT jboolean JNICALL
Java_app_shuttle_assistant_llm_LlamaEngine_nativeSaveState(JNIEnv * env, jobject, jlong handle, jstring jpath) {
    auto * e = reinterpret_cast<Engine *>(handle);
    if (!e || e->cached.empty()) return JNI_FALSE;
    const char * path = env->GetStringUTFChars(jpath, nullptr);
    const size_t written = llama_state_seq_save_file(e->ctx, path, 0, e->cached.data(), e->cached.size());
    env->ReleaseStringUTFChars(jpath, path);
    return written > 0 ? JNI_TRUE : JNI_FALSE;
}

// Restores a state saved by nativeSaveState. Returns the number of tokens restored, or 0 if
// the file doesn't fit this model or this build of llama.cpp (the caller then reads normally).
JNIEXPORT jint JNICALL
Java_app_shuttle_assistant_llm_LlamaEngine_nativeLoadState(JNIEnv * env, jobject, jlong handle, jstring jpath) {
    auto * e = reinterpret_cast<Engine *>(handle);
    if (!e) return 0;
    const char * path = env->GetStringUTFChars(jpath, nullptr);
    std::vector<llama_token> tokens(llama_n_ctx(e->ctx));
    size_t count = 0;
    llama_memory_clear(llama_get_memory(e->ctx), true);
    const size_t read = llama_state_seq_load_file(e->ctx, path, 0, tokens.data(), tokens.size(), &count);
    env->ReleaseStringUTFChars(jpath, path);
    if (read == 0 || count == 0) {
        llama_memory_clear(llama_get_memory(e->ctx), true);
        e->cached.clear();
        return 0;
    }
    tokens.resize(count);
    e->cached = tokens;
    return static_cast<jint>(count);
}

// Asks a running nativeGenerate to stop as soon as possible. Safe from any thread.
JNIEXPORT void JNICALL
Java_app_shuttle_assistant_llm_LlamaEngine_nativeCancel(JNIEnv *, jobject, jlong handle) {
    auto * e = reinterpret_cast<Engine *>(handle);
    if (e) e->abort = true;
}

JNIEXPORT void JNICALL
Java_app_shuttle_assistant_llm_LlamaEngine_nativeFree(JNIEnv *, jobject, jlong handle) {
    auto * e = reinterpret_cast<Engine *>(handle);
    if (!e) return;
    if (e->batch) llama_batch_ext_free(e->batch);
    if (e->ctx) llama_free(e->ctx);
    if (e->read_pool) ggml_threadpool_free(e->read_pool);
    if (e->write_pool) ggml_threadpool_free(e->write_pool);
    if (e->model) llama_model_free(e->model);
    delete e;
}

// For the debug build's speed test: reads n_read tokens and writes n_write with n_threads
// threads, and returns the milliseconds each took (-1, -1 if it was stopped or failed), then
// the time it took to load n_loaded tokens before them (0 when the last run had). Every step
// looks back over all that's loaded, as a real reply does over Shuttle's instructions. The
// tokens are arbitrary, since only the speed matters, and what the model had read is dropped.
// Unload the model afterwards: it keeps these threads.
JNIEXPORT jlongArray JNICALL
Java_app_shuttle_assistant_llm_LlamaEngine_nativeSpeed(JNIEnv * env, jobject, jlong handle, jint n_threads, jint n_loaded, jint n_read, jint n_write) {
    auto * e = reinterpret_cast<Engine *>(handle);
    jlong out[3] = { -1, -1, 0 };
    if (e && n_loaded >= 0 && n_read > 0 && n_write > 0 && n_loaded + n_read + n_write < static_cast<int>(llama_n_ctx(e->ctx))) {
        e->abort = false;
        e->cached.clear();
        llama_set_n_threads(e->ctx, n_threads, n_threads);
        use_pools(*e, n_threads, n_threads);
        std::vector<llama_token> tokens(static_cast<size_t>(n_loaded));
        auto more = [&](int n) {
            for (int i = 0; i < n; ++i) tokens.push_back(static_cast<llama_token>(1000 + (tokens.size() * 37) % 5000));
        };
        for (size_t i = 0; i < tokens.size(); ++i) tokens[i] = static_cast<llama_token>(1000 + (i * 37) % 5000);
        bool ok = true;
        if (e->speed_loaded != n_loaded || n_loaded == 0) {
            llama_memory_clear(llama_get_memory(e->ctx), true);
            const long load_start = now_ms();
            ok = n_loaded == 0 || feed(*e, tokens, 0);
            out[2] = now_ms() - load_start;
        }
        e->speed_loaded = ok ? n_loaded : 0;
        more(n_read);
        const long read_start = now_ms();
        ok = ok && feed(*e, tokens, static_cast<size_t>(n_loaded));
        const long read_ms = now_ms() - read_start;
        const long write_start = now_ms();
        for (int i = 0; ok && i < n_write; ++i) {
            more(1);
            ok = feed(*e, tokens, tokens.size() - 1);
        }
        if (ok) {
            out[0] = read_ms;
            out[1] = now_ms() - write_start;
        }
        // Back to what was loaded, so the next run needn't load it again.
        if (ok) {
            llama_memory_seq_rm(llama_get_memory(e->ctx), 0, n_loaded, -1);
        } else {
            llama_memory_clear(llama_get_memory(e->ctx), true);
            e->speed_loaded = 0;
        }
    }
    jlongArray result = env->NewLongArray(3);
    env->SetLongArrayRegion(result, 0, 3, out);
    return result;
}

// The processor instructions in use for the model's weights, once a model has been loaded.
JNIEXPORT jstring JNICALL
Java_app_shuttle_assistant_llm_LlamaEngine_nativeInstructions(JNIEnv * env, jobject) {
    return env->NewStringUTF(g_instructions.c_str());
}

// The last reply's timing: tokens read, ms reading, tokens written, ms writing.
JNIEXPORT jlongArray JNICALL
Java_app_shuttle_assistant_llm_LlamaEngine_nativeStats(JNIEnv * env, jobject, jlong handle) {
    auto * e = reinterpret_cast<Engine *>(handle);
    jlongArray out = env->NewLongArray(4);
    if (e) {
        jlong values[4] = { e->stats[0], e->stats[1], e->stats[2], e->stats[3] };
        env->SetLongArrayRegion(out, 0, 4, values);
    }
    return out;
}

// How far the current read has got: tokens read so far and tokens to read. Safe to call
// from any thread while a reply is being prepared.
JNIEXPORT jintArray JNICALL
Java_app_shuttle_assistant_llm_LlamaEngine_nativeProgress(JNIEnv * env, jobject, jlong handle) {
    auto * e = reinterpret_cast<Engine *>(handle);
    jintArray out = env->NewIntArray(2);
    if (e) {
        jint values[2] = { e->read_done.load(), e->read_total.load() };
        env->SetIntArrayRegion(out, 0, 2, values);
    }
    return out;
}

}  // extern "C"
