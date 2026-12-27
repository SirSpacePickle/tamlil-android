package com.sirspacepickle.tamlil

import android.content.Context
import com.sirspacepickle.tamlil.data.Entry
import com.sirspacepickle.tamlil.data.History
import com.sirspacepickle.tamlil.engine.Transcriber
import java.io.File

/** One transcription, shared by the foreground service and the auto-transcribe fallback. */
object TranscribeJob {
    fun run(
        ctx: Context, id: Long, audio: File, hash: String, force: Boolean, from: String,
        startedAtMs: Long = id,
        onStage: (String, Int) -> Unit = { _, _ -> },
    ) {
        try {
            // the same audio may have been queued twice; reuse a result that finished meanwhile
            if (!force) History.findByHash(hash, com.sirspacepickle.tamlil.engine.ModelManager.selected(ctx).name)?.let {
                Jobs.set(id, JobState.Done(it, cached = true)); return
            }
            val r = Transcriber.transcribe(ctx, audio) { stage, pct, text, part ->
                Jobs.set(id, JobState.Working(stage, pct, text, part))
                onStage(if (part.isEmpty()) stage else "$stage ($part)", pct)
            }
            val entry = Entry(id, System.currentTimeMillis(), r.text, r.audioSeconds,
                r.processingSeconds, r.model.name, hash, from,
                loadSeconds = if (r.loadSeconds > 0) r.loadSeconds else Transcriber.loadSecondsSince(startedAtMs),
                totalSeconds = (System.currentTimeMillis() - startedAtMs) / 1000.0)
            History.add(entry)
            Jobs.set(id, JobState.Done(entry))
            // the popup already shows the text; notify only if it was closed or left before the end
            if (!Jobs.visible.contains(id)) Notifications.result(ctx, id, r.text, from)
        } catch (e: Throwable) {
            val msg = e.message ?: e.javaClass.simpleName
            Jobs.set(id, JobState.Error(msg))
            if (!Jobs.visible.contains(id)) Notifications.error(ctx, id, msg)
        } finally {
            audio.delete()
        }
    }
}
