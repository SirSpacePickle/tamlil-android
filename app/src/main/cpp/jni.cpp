#include <jni.h>
#include <android/log.h>
#include <atomic>
#include <mutex>
#include <string>
#include <vector>

#include "whisper.h"
#include "ggml.h"

#define TAG "TamlilNative"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, TAG, __VA_ARGS__)

bool tamlil_quantize(const std::string & in, const std::string & out, ggml_ftype ftype);

static std::atomic<bool> g_abort{false};

struct ProgressCtx {
    JNIEnv * env;
    jobject listener;
    jmethodID method;
};

static void progress_cb(struct whisper_context *, struct whisper_state *, int progress, void * user) {
    auto * p = (ProgressCtx *) user;
    if (p && p->listener) {
        p->env->CallVoidMethod(p->listener, p->method, (jint) progress);
        if (p->env->ExceptionCheck()) p->env->ExceptionClear();
    }
}

// ---- live progress, polled from Kotlin (no JNI calls from compute threads)
// phase: 0 idle, 1 encoding (analysing audio), 2 decoding (writing text)
static std::atomic<int> g_phase{0};
static std::atomic<long> g_enc_steps{0};   // graph steps finished in the current encoder pass
static std::atomic<long> g_enc_last{0};    // total steps of the last finished encoder pass
static std::mutex g_text_mu;
static std::string g_partial;              // text of the segment being decoded right now
static std::string g_committed;            // finished segments of the current part

// Called by the CPU backend after every computation step (thread 0) via the patched hook in
// whisper.cpp: a real step counter for the encoder, and a way to cancel mid-encoder.
extern "C" ggml_abort_callback tamlil_step_cb;
extern "C" int tamlil_extra_bufts;
static bool step_cb(void *) {
    if (g_phase.load(std::memory_order_relaxed) == 1) g_enc_steps.fetch_add(1, std::memory_order_relaxed);
    return g_abort.load();
}

static bool abort_cb(void *) { return g_abort.load(); }

static bool encoder_begin_cb(struct whisper_context *, struct whisper_state *, void *) {
    g_enc_steps.store(0);
    g_phase.store(1);
    std::lock_guard<std::mutex> lk(g_text_mu);
    g_partial.clear();
    return true;
}

// called before every decoded token with the tokens produced so far in this segment
static void logits_cb(struct whisper_context * ctx, struct whisper_state *,
                      const whisper_token_data * tokens, int n_tokens, float *, void *) {
    if (g_phase.exchange(2) == 1) g_enc_last.store(g_enc_steps.load());
    const whisper_token eot = whisper_token_eot(ctx);
    std::string t;
    for (int i = 0; i < n_tokens; i++) {
        if (tokens[i].id >= eot) continue; // special / timestamp tokens
        const char * s = whisper_token_to_str(ctx, tokens[i].id);
        if (s) t += s;
    }
    std::lock_guard<std::mutex> lk(g_text_mu);
    g_partial = t;
}

static void new_segment_cb(struct whisper_context * ctx, struct whisper_state *, int n_new, void *) {
    const int n = whisper_full_n_segments(ctx);
    std::lock_guard<std::mutex> lk(g_text_mu);
    for (int i = n - n_new; i < n; i++) {
        const char * t = whisper_full_get_segment_text(ctx, i);
        if (t) g_committed += t;
    }
    g_partial.clear();
}

static void log_cb(enum ggml_log_level level, const char * text, void *) {
    if (level >= GGML_LOG_LEVEL_WARN) LOGW("%s", text);
}

static std::string jstr(JNIEnv * env, jstring s) {
    const char * c = env->GetStringUTFChars(s, nullptr);
    std::string r(c);
    env->ReleaseStringUTFChars(s, c);
    return r;
}

// Build a Java String from (possibly invalid) UTF-8 safely via byte[] -> new String(bytes, "UTF-8")
static jstring utf8_to_jstring(JNIEnv * env, const std::string & s) {
    jbyteArray bytes = env->NewByteArray((jsize) s.size());
    env->SetByteArrayRegion(bytes, 0, (jsize) s.size(), (const jbyte *) s.data());
    jclass strClass = env->FindClass("java/lang/String");
    jmethodID ctor = env->GetMethodID(strClass, "<init>", "([BLjava/lang/String;)V");
    jstring enc = env->NewStringUTF("UTF-8");
    auto r = (jstring) env->NewObject(strClass, ctor, bytes, enc);
    env->DeleteLocalRef(bytes);
    env->DeleteLocalRef(enc);
    env->DeleteLocalRef(strClass);
    return r;
}

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_sirspacepickle_tamlil_engine_WhisperLib_nativeInit(JNIEnv * env, jclass, jstring path, jint extras) {
    whisper_log_set(log_cb, nullptr);
    tamlil_extra_bufts = extras; // which weight-rearranging buffers to use (load time vs speed)
    tamlil_step_cb = step_cb;
    std::string p = jstr(env, path);
    whisper_context_params cp = whisper_context_default_params();
    cp.use_gpu = false;
    cp.flash_attn = true;
    whisper_context * ctx = whisper_init_from_file_with_params(p.c_str(), cp);
    LOGI("init %s -> %p", p.c_str(), ctx);
    return (jlong) ctx;
}

JNIEXPORT void JNICALL
Java_com_sirspacepickle_tamlil_engine_WhisperLib_nativeFree(JNIEnv *, jclass, jlong ptr) {
    if (ptr) whisper_free((whisper_context *) ptr);
}

JNIEXPORT void JNICALL
Java_com_sirspacepickle_tamlil_engine_WhisperLib_nativeAbort(JNIEnv *, jclass) {
    g_abort.store(true);
}

JNIEXPORT jstring JNICALL
Java_com_sirspacepickle_tamlil_engine_WhisperLib_nativeTranscribe(
        JNIEnv * env, jclass, jlong ptr, jfloatArray samples, jstring lang,
        jint threads, jint audioCtx, jstring prompt, jobject listener) {
    auto * ctx = (whisper_context *) ptr;
    if (!ctx) return nullptr;
    g_abort.store(false);

    jsize n = env->GetArrayLength(samples);
    std::vector<float> pcm(n);
    env->GetFloatArrayRegion(samples, 0, n, pcm.data());

    std::string language = jstr(env, lang);
    std::string initial = prompt ? jstr(env, prompt) : std::string();

    whisper_full_params wp = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    wp.print_realtime = false;
    wp.print_progress = false;
    wp.print_timestamps = false;
    wp.print_special = false;
    wp.translate = false;
    wp.language = language.c_str();
    wp.detect_language = false;
    wp.n_threads = threads;
    wp.audio_ctx = audioCtx; // 0 = full 30 s window
    wp.no_timestamps = true;
    wp.no_context = true;            // context between parts is passed explicitly as initial_prompt
    wp.initial_prompt = initial.empty() ? nullptr : initial.c_str();
    wp.single_segment = false;
    wp.suppress_blank = true;
    wp.greedy.best_of = 1;
    wp.temperature_inc = 0.2f; // allow fallback on repetitive output

    ProgressCtx pc{env, listener, nullptr};
    if (listener) {
        jclass cls = env->GetObjectClass(listener);
        pc.method = env->GetMethodID(cls, "onProgress", "(I)V");
        env->DeleteLocalRef(cls);
        wp.progress_callback = progress_cb;
        wp.progress_callback_user_data = &pc;
    }
    wp.abort_callback = abort_cb;
    wp.abort_callback_user_data = nullptr;
    wp.encoder_begin_callback = encoder_begin_cb;
    wp.logits_filter_callback = logits_cb;
    wp.new_segment_callback = new_segment_cb;
    {
        std::lock_guard<std::mutex> lk(g_text_mu);
        g_partial.clear(); g_committed.clear();
    }
    g_phase.store(0); g_enc_steps.store(0); g_enc_last.store(0);

    int rc = whisper_full(ctx, wp, pcm.data(), (int) pcm.size());
    g_phase.store(0);
    if (rc != 0 || g_abort.load()) {
        LOGW("whisper_full rc=%d abort=%d", rc, (int) g_abort.load());
        return nullptr;
    }

    std::string out;
    int segs = whisper_full_n_segments(ctx);
    for (int i = 0; i < segs; i++) {
        const char * t = whisper_full_get_segment_text(ctx, i);
        if (t) out += t;
    }
    return utf8_to_jstring(env, out);
}

/** [phase, encoder steps done] */
JNIEXPORT jlongArray JNICALL
Java_com_sirspacepickle_tamlil_engine_WhisperLib_nativeProgress(JNIEnv * env, jclass) {
    jlong v[3] = { (jlong) g_phase.load(), (jlong) g_enc_steps.load(), (jlong) g_enc_last.load() };
    jlongArray a = env->NewLongArray(3);
    env->SetLongArrayRegion(a, 0, 3, v);
    return a;
}

/** Text produced so far in the current part (finished segments + the one being written). */
JNIEXPORT jstring JNICALL
Java_com_sirspacepickle_tamlil_engine_WhisperLib_nativePartialText(JNIEnv * env, jclass) {
    std::string t;
    {
        std::lock_guard<std::mutex> lk(g_text_mu);
        t = g_committed + g_partial;
    }
    // a Hebrew letter is 2 bytes and may be split across tokens: drop an unfinished last character
    size_t i = t.size();
    int back = 0;
    while (i > 0 && back < 4 && (((unsigned char) t[i - 1]) & 0xC0) == 0x80) { i--; back++; }
    if (i > 0) {
        unsigned char lead = (unsigned char) t[i - 1];
        int need = lead >= 0xF0 ? 3 : lead >= 0xE0 ? 2 : lead >= 0xC0 ? 1 : 0;
        if (need != back) t.resize(i - 1);
    }
    return utf8_to_jstring(env, t);
}

JNIEXPORT jboolean JNICALL
Java_com_sirspacepickle_tamlil_engine_WhisperLib_nativeQuantize(JNIEnv * env, jclass, jstring in, jstring out, jint ftype) {
    bool ok = tamlil_quantize(jstr(env, in), jstr(env, out), (ggml_ftype) ftype);
    LOGI("quantize -> %d", ok);
    return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jstring JNICALL
Java_com_sirspacepickle_tamlil_engine_WhisperLib_nativeSystemInfo(JNIEnv * env, jclass) {
    return env->NewStringUTF(whisper_print_system_info());
}

} // extern "C"
