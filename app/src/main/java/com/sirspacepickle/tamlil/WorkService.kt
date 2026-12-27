package com.sirspacepickle.tamlil

import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import com.sirspacepickle.tamlil.engine.ModelKind
import com.sirspacepickle.tamlil.engine.ModelManager
import com.sirspacepickle.tamlil.engine.ModelOp
import com.sirspacepickle.tamlil.engine.Transcriber
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

class WorkService : Service() {
    private val transcribeExec = Executors.newSingleThreadExecutor()
    private val modelExec = Executors.newSingleThreadExecutor()
    private val active = AtomicInteger(0)
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = true
        goForeground()
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "tamlil:work").apply { acquire(60 * 60 * 1000L) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        main.removeCallbacks(stopTask)
        lastStartId = startId
        // every startForegroundService() must be answered, also when this instance was about to stop
        goForeground()
        when (intent?.action) {
            ACTION_TRANSCRIBE -> {
                val id = intent.getLongExtra(EXTRA_ID, System.currentTimeMillis())
                val path = intent.getStringExtra(EXTRA_PATH)
                if (path == null) { if (active.get() == 0) stopIfIdle(); return START_NOT_STICKY }
                val hash = intent.getStringExtra(EXTRA_HASH) ?: ""
                val force = intent.getBooleanExtra(EXTRA_FORCE, false)
                val from = intent.getStringExtra(EXTRA_FROM) ?: ""
                val startedAt = intent.getLongExtra(EXTRA_START, id)
                active.incrementAndGet()
                Jobs.set(id, JobState.Working(waitingLabel(), -1))
                queued.incrementAndGet()
                transcribeExec.execute { runTranscription(id, File(path), hash, force, from, startedAt) }
            }
            ACTION_DOWNLOAD -> {
                active.incrementAndGet()
                ModelManager.setOp(ModelOp.Downloading(0, 0))
                modelExec.execute {
                    val ticker = startTicker()
                    ModelManager.download(this)
                    ticker.interrupt()
                    if (ModelManager.has(this, ModelKind.FULL) && !ModelManager.has(this, ModelKind.Q8)) {
                        updateWork("מכין את Q8 (המהיר)…", -1)
                        ModelManager.compress(this, ModelKind.Q8)
                        if (ModelManager.has(this, ModelKind.Q8)) ModelManager.select(this, ModelKind.Q8)
                    }
                    finishOne()
                }
            }
            ACTION_COMPRESS -> {
                active.incrementAndGet()
                ModelManager.setOp(ModelOp.Compressing)
                modelExec.execute {
                    updateWork("מכווץ את המודל…", -1)
                    val kind = runCatching { ModelKind.valueOf(intent.getStringExtra(EXTRA_KIND)!!) }.getOrDefault(ModelKind.Q8)
                    ModelManager.compress(this, kind)
                    finishOne()
                }
            }
            ACTION_CANCEL -> Transcriber.cancel()
            ACTION_PRELOAD -> {
                active.incrementAndGet()
                Transcriber.markLoadPending(this)
                transcribeExec.execute { runCatching { Transcriber.preload(this) }; finishOne() }
            }
        }
        if (active.get() == 0) stopIfIdle()
        return START_NOT_STICKY
    }

    private fun startTicker() = Thread {
        try {
            while (true) {
                when (val op = ModelManager.op.value) {
                    is ModelOp.Downloading -> {
                        val pct = if (op.total > 0) (op.done * 100 / op.total).toInt() else -1
                        updateWork("מוריד מודל עברי… ${op.done / 1_000_000}MB", pct)
                    }
                    else -> {}
                }
                Thread.sleep(1500)
            }
        } catch (_: InterruptedException) {}
    }.apply { start() }

    private fun runTranscription(id: Long, audio: File, hash: String, force: Boolean, from: String, startedAt: Long) {
        try {
            TranscribeJob.run(this, id, audio, hash, force, from, startedAt) { stage, pct -> updateWork(stage, pct) }
        } finally {
            queued.decrementAndGet()
            finishOne()
        }
    }

    /** What a newly queued job is really waiting for. */
    private val queued = AtomicInteger(0) // transcriptions queued or running ahead of a new one

    private fun waitingLabel() = when {
        queued.get() > 0 -> "ממתין בתור…"
        Transcriber.loading -> "טוען את המודל…"
        else -> "מתחיל…"
    }

    // ---- the "working" notification. All posts and the removal go through notifLock, so a late
    // progress update can never bring the notification back after it was removed.
    private val notifLock = Any()
    private var showing = false
    private var lastTitle = ""
    private var lastPostMs = 0L

    private fun goForeground() = synchronized(notifLock) {
        if (showing) return@synchronized
        startForeground(Notifications.ID_WORK, Notifications.work(this, "תמלול", -1),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        showing = true
        lastTitle = ""
    }

    private fun updateWork(title: String, pct: Int) = synchronized(notifLock) {
        if (!showing) return@synchronized
        // Android drops updates above ~5 per second, so only a new title goes out immediately
        val now = android.os.SystemClock.elapsedRealtime()
        if (title == lastTitle && now - lastPostMs < 1000) return@synchronized
        lastTitle = title; lastPostMs = now
        getSystemService(NotificationManager::class.java)
            .notify(Notifications.ID_WORK, Notifications.work(this, title, pct))
    }

    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private var lastStartId = 0 // main thread only
    private val stopTask = Runnable { stopIfIdle() }

    private fun finishOne() {
        active.decrementAndGet()
        main.post { onMaybeIdle() } // starting and stopping are both decided on the main thread
    }

    private fun onMaybeIdle() {
        if (active.get() > 0) return
        val minutes = getSharedPreferences("settings", MODE_PRIVATE).getInt("keep_minutes", 0)
        if (minutes > 0 && Transcriber.isLoaded()) {
            // stay alive so the next voice message skips loading the model
            updateWork("המודל מוכן בזיכרון ($minutes דק׳)", 100)
            main.removeCallbacks(stopTask)
            main.postDelayed(stopTask, minutes * 60_000L)
        } else stopIfIdle()
    }

    private fun stopIfIdle() {
        if (active.get() > 0) return
        // false = a newer request is already on its way to this instance: stay up and serve it
        if (!stopSelfResult(lastStartId)) return
        removeWorkNotification()
    }

    private fun removeWorkNotification() = synchronized(notifLock) {
        showing = false
        stopForeground(STOP_FOREGROUND_REMOVE)
        // an update sent just before this may still be in the system's queue: cancel it too
        getSystemService(NotificationManager::class.java).cancel(Notifications.ID_WORK)
    }

    override fun onDestroy() {
        main.removeCallbacks(stopTask)
        removeWorkNotification()
        running = false
        wakeLock?.let { if (it.isHeld) it.release() }
        transcribeExec.shutdown(); modelExec.shutdown()
        super.onDestroy()
    }

    companion object {
        @Volatile private var running = false

        /** Clears a "working" notification left over from an earlier run when nothing is working. */
        fun clearStaleNotification(ctx: Context) {
            if (!running) ctx.getSystemService(NotificationManager::class.java).cancel(Notifications.ID_WORK)
        }

        const val ACTION_TRANSCRIBE = "transcribe"
        const val ACTION_DOWNLOAD = "download"
        const val ACTION_COMPRESS = "compress"
        const val ACTION_CANCEL = "cancel"
        const val ACTION_PRELOAD = "preload"
        const val EXTRA_ID = "id"
        const val EXTRA_PATH = "path"
        const val EXTRA_HASH = "hash"
        const val EXTRA_FORCE = "force"
        const val EXTRA_FROM = "from"
        const val EXTRA_KIND = "kind"
        const val EXTRA_START = "start"

        fun start(ctx: Context, action: String, block: Intent.() -> Unit = {}) {
            ctx.startForegroundService(Intent(ctx, WorkService::class.java).setAction(action).apply(block))
        }
    }
}
