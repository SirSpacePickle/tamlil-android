package com.sirspacepickle.tamlil.engine

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL

/** ftype = ggml_ftype used to create it from the full model (-1 = downloaded as is). */
enum class ModelKind(val fileName: String, val label: String, val ftype: Int, val short: String) {
    FULL("ivrit-turbo-f16.bin", "Turbo מלא (1.6GB) – מדויק", -1, "מלא"),
    Q8("ivrit-turbo-q8_0.bin", "Turbo Q8 (870MB) – מהיר וכמעט מלא", 7, "Q8"),
    FAST("ivrit-turbo-q5_0.bin", "Turbo Q5 (550MB)", 8, "Q5"),
    Q4("ivrit-turbo-q4_0.bin", "Turbo Q4 (450MB) – הכי מהיר", 2, "Q4"),
}

sealed interface ModelOp {
    data object Idle : ModelOp
    data class Downloading(val done: Long, val total: Long) : ModelOp
    data object Compressing : ModelOp
    data class Failed(val message: String) : ModelOp
}

object ModelManager {
    // ivrit.ai Hebrew fine-tune of whisper-large-v3-turbo, ggml format (Apache-2.0)
    const val MODEL_URL =
        "https://huggingface.co/ivrit-ai/whisper-large-v3-turbo-ggml/resolve/main/ggml-model.bin"

    private val _op = MutableStateFlow<ModelOp>(ModelOp.Idle)
    val op: StateFlow<ModelOp> = _op

    private val _version = MutableStateFlow(0)
    /** Bumped whenever files on disk change, so the UI can recompute. */
    val version: StateFlow<Int> = _version

    fun dir(ctx: Context) = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "models").apply { mkdirs() }
    fun file(ctx: Context, kind: ModelKind) = File(dir(ctx), kind.fileName)
    fun has(ctx: Context, kind: ModelKind) = file(ctx, kind).let { it.exists() && it.length() > 100_000_000 }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun selected(ctx: Context): ModelKind {
        val k = runCatching { ModelKind.valueOf(prefs(ctx).getString("model", "Q8")!!) }.getOrDefault(ModelKind.Q8)
        if (has(ctx, k)) return k
        // fall back in order of measured overall quality/speed
        return listOf(ModelKind.Q8, ModelKind.Q4, ModelKind.FULL, ModelKind.FAST).firstOrNull { has(ctx, it) } ?: k
    }

    fun select(ctx: Context, kind: ModelKind) {
        prefs(ctx).edit().putString("model", kind.name).apply()
        Transcriber.unload()
        _version.value++
    }

    fun anyReady(ctx: Context) = ModelKind.entries.any { has(ctx, it) }

    fun delete(ctx: Context, kind: ModelKind) {
        Transcriber.unload()
        file(ctx, kind).delete()
        _version.value++
    }

    /** Blocking; resumable download of the full model. */
    fun download(ctx: Context) {
        val out = file(ctx, ModelKind.FULL)
        val part = File(out.path + ".part")
        try {
            var attempt = 0
            while (true) {
                try {
                    downloadOnce(part); break
                } catch (e: Exception) {
                    if (++attempt >= 5) throw e
                    Thread.sleep(3000L * attempt)
                }
            }
            if (!part.renameTo(out)) throw IllegalStateException("שמירת הקובץ נכשלה")
            _op.value = ModelOp.Idle
            _version.value++
        } catch (e: Exception) {
            _op.value = ModelOp.Failed("ההורדה נכשלה: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    private fun downloadOnce(part: File) {
        val have = if (part.exists()) part.length() else 0L
        val conn = (URL(MODEL_URL).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 20_000; readTimeout = 60_000
            if (have > 0) setRequestProperty("Range", "bytes=$have-")
        }
        val code = conn.responseCode
        val resumed = code == 206
        if (code != 200 && code != 206) throw IllegalStateException("HTTP $code")
        val start = if (resumed) have else 0L
        val total = start + conn.contentLengthLong.coerceAtLeast(0)
        RandomAccessFile(part, "rw").use { raf ->
            if (!resumed) raf.setLength(0)
            raf.seek(start)
            conn.inputStream.use { input ->
                val buf = ByteArray(1 shl 16)
                var done = start
                var lastEmit = 0L
                while (true) {
                    val n = input.read(buf); if (n < 0) break
                    raf.write(buf, 0, n); done += n
                    if (done - lastEmit > 4_000_000) {
                        lastEmit = done
                        _op.value = ModelOp.Downloading(done, total)
                    }
                }
                if (total > 0 && done < total) throw IllegalStateException("החיבור נקטע")
            }
        }
    }

    /** Blocking; creates a quantized copy from the full model. */
    fun compress(ctx: Context, kind: ModelKind) {
        _op.value = ModelOp.Compressing
        val src = file(ctx, ModelKind.FULL)
        val dst = file(ctx, kind)
        val tmp = File(dst.path + ".tmp")
        val ok = runCatching { WhisperLib.nativeQuantize(src.path, tmp.path, kind.ftype) }.getOrDefault(false)
        if (ok && tmp.renameTo(dst)) {
            _op.value = ModelOp.Idle
        } else {
            tmp.delete()
            _op.value = ModelOp.Failed("הכיווץ נכשל")
        }
        _version.value++
    }

    fun setOp(o: ModelOp) { _op.value = o }
}
