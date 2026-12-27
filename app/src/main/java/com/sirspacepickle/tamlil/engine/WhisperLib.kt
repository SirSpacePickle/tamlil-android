package com.sirspacepickle.tamlil.engine

fun interface ProgressListener {
    fun onProgress(percent: Int)
}

object WhisperLib {
    init {
        System.loadLibrary("tamlil")
    }

    /** extras: 1 = all weight rearranging (fastest compute, slowest load), 0 = none, 2 = KleidiAI only, 3 = no KleidiAI */
    @JvmStatic external fun nativeInit(path: String, extras: Int): Long
    @JvmStatic external fun nativeFree(ptr: Long)
    @JvmStatic external fun nativeAbort()
    @JvmStatic external fun nativeTranscribe(
        ptr: Long, samples: FloatArray, lang: String, threads: Int, audioCtx: Int, prompt: String?, listener: ProgressListener?
    ): String?
    @JvmStatic external fun nativeQuantize(input: String, output: String, ftype: Int): Boolean
    @JvmStatic external fun nativeSystemInfo(): String
    /** [phase (0 idle, 1 analysing audio, 2 writing text), encoder steps done, steps of last full encoder pass] */
    @JvmStatic external fun nativeProgress(): LongArray
    @JvmStatic external fun nativePartialText(): String
}
