package com.sirspacepickle.tamlil.engine

import android.content.Context
import java.io.File

object Transcriber {
    private val lock = Any()
    private var ctxPtr = 0L
    private var loadedPath: String? = null
    private var loadedExtras = -1

    /**
     * Use only the fast cores. Phones mix big and efficiency cores, and Whisper's threads wait
     * for the slowest one, so adding the small cores makes it slower, not faster.
     */
    private val threads: Int by lazy {
        // X9 Pro benchmarks: 4 threads clearly slower; 6 and 8 equal within noise.
        // 6 leaves two cores free for the rest of the phone.
        Runtime.getRuntime().availableProcessors().coerceIn(4, 6)
    }

    /**
     * Whisper works in 30 s windows, so a 31 s message would cost two full windows, the second
     * holding 1 s of mostly silence. Instead split long audio into equal parts of ≤ 26 s,
     * cutting each at the quietest moment near the ideal boundary (a pause between words).
     */
    private fun splitAtPauses(pcm: FloatArray): List<FloatArray> {
        val rate = AudioDecoder.TARGET_RATE
        val maxPart = 26 * rate
        if (pcm.size <= 28 * rate) return listOf(pcm)
        val n = (pcm.size + maxPart - 1) / maxPart
        val frame = rate / 50 // 20 ms
        val cuts = mutableListOf(0)
        for (k in 1 until n) {
            val ideal = pcm.size.toLong() * k / n
            val from = (ideal - 2 * rate).toInt().coerceAtLeast(cuts.last() + rate)
            val to = (ideal + 2 * rate).toInt().coerceAtMost(pcm.size - rate)
            var best = ideal.toInt(); var bestE = Double.MAX_VALUE
            var i = from
            while (i + frame * 10 < to) {
                var e = 0.0
                for (j in i until i + frame * 10) e += pcm[j] * pcm[j] // 200 ms energy
                if (e < bestE) { bestE = e; best = i + frame * 5 }
                i += frame
            }
            cuts += best
        }
        cuts += pcm.size
        return cuts.zipWithNext { a, b -> pcm.copyOfRange(a, b) }
    }

    /**
     * Whisper always encodes a 30 s window. For a short voice note, shrink the window to the
     * audio length plus a margin: the encoder is most of the work, so this is the big speed-up.
     * 1500 encoder positions = 30 s, i.e. 50 per second.
     */
    private fun audioCtxFor(seconds: Double): Int {
        if (seconds >= 27) return 0
        val ctx = (seconds * 50).toInt() + 192 // ~3.8 s of headroom
        return ((ctx + 63) / 64 * 64).coerceAtMost(1500)
    }

    data class Result(val text: String, val audioSeconds: Double, val processingSeconds: Double, val model: ModelKind, val loadSeconds: Double)

    fun transcribe(ctx: Context, audio: File, onStage: (stage: String, percent: Int, text: String, part: String) -> Unit): Result {
        onStage("מפענח את ההקלטה…", -1, "", "")
        val pcm = AudioDecoder.decode(audio)
        val seconds = pcm.size / AudioDecoder.TARGET_RATE.toDouble()
        require(pcm.isNotEmpty()) { "ההקלטה ריקה" }
        val kind = ModelManager.selected(ctx)
        require(ModelManager.has(ctx, kind)) { "המודל עדיין לא הותקן" }
        synchronized(lock) {
            val load = ensureLoaded(ctx, kind) { onStage("טוען את המודל…", -1, "", "") }
            val t0 = System.nanoTime()
            val text = runParts(ctx, kind, pcm, threads, useWindow = true, onStage = onStage)
            return Result(text, seconds, (System.nanoTime() - t0) / 1e9, kind, load)
        }
    }

    data class BenchRun(val loadSeconds: Double, val processingSeconds: Double, val text: String)

    /** One benchmark run with explicit settings; the model is (re)loaded if needed and timed separately. */
    fun benchmarkRun(
        ctx: Context, kind: ModelKind, pcm: FloatArray, threadCount: Int, useWindow: Boolean, extras: Int,
        onStage: (stage: String, percent: Int, text: String, part: String) -> Unit,
    ): BenchRun = synchronized(lock) {
        val load = ensureLoaded(ctx, kind, extras) { onStage("טוען את המודל…", -1, "", "") }
        val t0 = System.nanoTime()
        val text = runParts(ctx, kind, pcm, threadCount, useWindow, onStage)
        BenchRun(load, (System.nanoTime() - t0) / 1e9, text)
    }

    /** Thread count used for normal transcriptions on this phone. */
    val defaultThreads: Int get() = threads

    /** Returns load time in seconds (0 if the model was already in memory). Call with [lock] held. */
    private fun ensureLoaded(ctx: Context, kind: ModelKind, extras: Int = defaultExtras(ctx), onLoading: () -> Unit): Double {
        val model = ModelManager.file(ctx, kind)
        if (ctxPtr != 0L && loadedPath == model.path && loadedExtras == extras) return 0.0
        onLoading()
        val l0 = System.nanoTime()
        loading = true
        try {
            if (ctxPtr != 0L) WhisperLib.nativeFree(ctxPtr)
            ctxPtr = WhisperLib.nativeInit(model.path, extras)
            loadedPath = if (ctxPtr != 0L) model.path else null
            loadedExtras = extras
            require(ctxPtr != 0L) { "טעינת המודל נכשלה" }
        } finally { loading = false }
        val secs = (System.nanoTime() - l0) / 1e9
        lastLoadEndMs = System.currentTimeMillis(); lastLoadSeconds = secs
        return secs
    }

    @Volatile private var lastLoadEndMs = 0L
    @Volatile private var lastLoadSeconds = 0.0

    /** Seconds spent loading the model after [sinceMs] (e.g. the early load started by Share). */
    fun loadSecondsSince(sinceMs: Long): Double = if (lastLoadEndMs >= sinceMs) lastLoadSeconds else 0.0

    /** Transcribes [pcm] with the loaded model, splitting long audio at pauses. Call with [lock] held. */
    private fun runParts(
        ctx: Context, kind: ModelKind, pcm: FloatArray, threadCount: Int, useWindow: Boolean,
        onStage: (stage: String, percent: Int, text: String, part: String) -> Unit,
    ): String {
        val parts = splitAtPauses(pcm)
        val out = StringBuilder()
        parts.forEachIndexed { i, part ->
            val partSec = part.size / AudioDecoder.TARGET_RATE.toDouble()
            // the end of the previous part keeps names and sentence flow consistent
            val prompt = out.toString().takeLast(200).ifBlank { null }
            // Real progress only: encoder steps actually finished, out of this model's fixed
            // step count (counted on its first run). Writing the text takes well under a second.
            val label = if (parts.size > 1) "חלק ${i + 1} מתוך ${parts.size}" else ""
            val total = encoderSteps(ctx, kind)
            onStage("מנתח את ההקלטה…", if (total > 0) 0 else -1, "", label)
            val poller = Thread {
                try {
                    while (true) {
                        Thread.sleep(100)
                        val pr = WhisperLib.nativeProgress()
                        when (pr[0].toInt()) {
                            1 -> onStage("מנתח את ההקלטה…",
                                if (total > 0) (pr[1] * 100 / total).toInt().coerceAtMost(100) else -1, "", label)
                            2 -> onStage("כותב…", -1, "", label)
                        }
                    }
                } catch (_: InterruptedException) {}
            }.apply { isDaemon = true; start() }
            val ac = if (useWindow) audioCtxFor(partSec) else 0
            val t = try {
                WhisperLib.nativeTranscribe(ctxPtr, part, "he", threadCount, ac, prompt, null)
            } finally { poller.interrupt(); poller.join(300) }
                ?: throw IllegalStateException("התמלול בוטל או נכשל")
            WhisperLib.nativeProgress()[2].takeIf { it > 0 }?.let { learnEncoderSteps(ctx, kind, it) }
            if (out.isNotEmpty() && t.isNotBlank()) out.append(' ')
            out.append(t.trim())
        }
        return out.toString().trim()
    }

    fun cancel() = WhisperLib.nativeAbort()

    /** True while the model file is being read into memory. */
    @Volatile var loading = false
        private set

    /** Called when a preload is queued, so jobs waiting behind it say what they're waiting for. */
    fun markLoadPending(ctx: Context) {
        val model = ModelManager.file(ctx, ModelManager.selected(ctx))
        if (ctxPtr == 0L || loadedPath != model.path || loadedExtras != defaultExtras(ctx)) loading = true
    }

    // The encoder runs the same fixed sequence of steps for a model every time, so once counted
    // it is the real denominator for "steps done / steps total".
    private fun stepPrefs(ctx: Context) = ctx.getSharedPreferences("encoder_steps_v2", Context.MODE_PRIVATE)
    private fun encoderSteps(ctx: Context, kind: ModelKind) = stepPrefs(ctx).getLong(kind.name, 0)
    private fun learnEncoderSteps(ctx: Context, kind: ModelKind, n: Long) {
        if (encoderSteps(ctx, kind) != n) stepPrefs(ctx).edit().putLong(kind.name, n).apply()
    }

    /** Load the model ahead of time (called as soon as something is shared). */
    fun preload(ctx: Context) {
        val kind = ModelManager.selected(ctx)
        if (!ModelManager.has(ctx, kind)) return
        synchronized(lock) { runCatching { ensureLoaded(ctx, kind) {} } }
    }

    /** Weight rearranging used for normal transcriptions (see WhisperLib.nativeInit). */
    // Default 3 = ggml repack without KleidiAI. X9 Pro, 15 s message, Q8: load 1.5 s + 5.0 s processing,
    // versus all (with KleidiAI) 7.5 s + 4.6 s. KleidiAI only pays off when the model stays loaded.
    fun defaultExtras(ctx: Context) = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).getInt("extras2", 3)
    fun isLoaded() = ctxPtr != 0L

    fun unload() {
        synchronized(lock) {
            if (ctxPtr != 0L) WhisperLib.nativeFree(ctxPtr)
            ctxPtr = 0L; loadedPath = null; loadedExtras = -1
        }
    }
}
