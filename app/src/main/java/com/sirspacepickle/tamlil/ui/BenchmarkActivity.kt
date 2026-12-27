package com.sirspacepickle.tamlil.ui

import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.sirspacepickle.tamlil.copyToClipboard
import com.sirspacepickle.tamlil.engine.AudioDecoder
import com.sirspacepickle.tamlil.engine.ModelKind
import com.sirspacepickle.tamlil.engine.ModelManager
import com.sirspacepickle.tamlil.engine.Transcriber
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** One setting to measure: a model, a thread count, and whether the audio window is shrunk. */
data class BenchConfig(val kind: ModelKind, val threads: Int, val window: Boolean, val extras: Int = 1) {
    val label: String get() = buildString {
        append(kind.short); append(" · $threads ליבות")
        if (!window) append(" · חלון מלא")
        when (extras) { 0 -> append(" · בלי סידור משקלים"); 1 -> append(" · כולל KleidiAI"); 2 -> append(" · KleidiAI בלבד") }
    }
    val extrasName: String get() = when (extras) { 0 -> "none"; 2 -> "kleidi"; 3 -> "repack"; else -> "all" }
}

data class BenchSample(val proc: Double, val load: Double, val text: String, val tempC: Double?)

class BenchmarkActivity : ComponentActivity() {
    private var job: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { TamlilTheme { BenchScreen() } }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun BenchScreen() {
        val ctx = LocalContext.current
        var audio by remember { mutableStateOf<FloatArray?>(null) }
        var audioName by remember { mutableStateOf("") }
        var compareSettings by remember { mutableStateOf(true) }
        var running by remember { mutableStateOf(false) }
        var status by remember { mutableStateOf("") }
        var current by remember { mutableIntStateOf(0) }
        var totalRuns by remember { mutableIntStateOf(0) }
        val results = remember { mutableStateMapOf<BenchConfig, List<BenchSample>>() }
        var configs by remember { mutableStateOf(listOf<BenchConfig>()) }

        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            if (uri == null) return@rememberLauncherForActivityResult
            status = "מפענח…"
            lifecycleScope.launch {
                val pcm = withContext(Dispatchers.IO) {
                    runCatching {
                        val f = File(cacheDir, "bench.audio")
                        contentResolver.openInputStream(uri)!!.use { i -> f.outputStream().use { i.copyTo(it) } }
                        AudioDecoder.decode(f).also { f.delete() }
                    }.getOrNull()
                }
                audio = pcm
                audioName = uri.lastPathSegment?.substringAfterLast('/') ?: "הקלטה"
                status = if (pcm == null) "לא הצלחתי לקרוא את הקובץ" else ""
                results.clear()
            }
        }

        fun buildConfigs(): List<BenchConfig> {
            val t = Transcriber.defaultThreads
            val models = ModelKind.entries.filter { ModelManager.has(ctx, it) }
            val d = Transcriber.defaultExtras(ctx)
            val list = models.map { BenchConfig(it, t, true, d) }.toMutableList()
            if (compareSettings) {
                // vary one setting at a time on the best-candidate model
                val probe = if (ModelKind.Q8 in models) ModelKind.Q8 else models.first()
                // weight rearranging: costs load time, saves compute time
                listOf(1, 0, 2, 3).filter { it != d }.forEach { list += BenchConfig(probe, t, true, it) }
                listOf(4, 6, 8).filter { it != t }.forEach { list += BenchConfig(probe, it, true, d) }
            }
            return list
        }

        fun start() {
            val pcm = audio ?: return
            configs = buildConfigs()
            results.clear()
            totalRuns = configs.size * ROUNDS
            current = 0
            running = true
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            // also keep the CPU running if the screen goes off anyway (e.g. power button)
            val wl = getSystemService(android.os.PowerManager::class.java)
                .newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "tamlil:benchmark")
                .apply { acquire(60 * 60 * 1000L) }
            job = lifecycleScope.launch(Dispatchers.Default) {
                try {
                    // interleave: every setting once per round, so heat affects all of them alike
                    for (round in 1..ROUNDS) for (c in configs) {
                        if (!isActive) return@launch
                        current++
                        status = "סבב $round מתוך $ROUNDS · ${c.label}"
                        val r = Transcriber.benchmarkRun(ctx, c.kind, pcm, c.threads, c.window, c.extras) { _, _, _, _ -> }
                        val s = BenchSample(r.processingSeconds, r.loadSeconds, r.text, cpuTempC())
                        results[c] = results[c].orEmpty() + s
                    }
                    status = "הסתיים"
                } catch (e: Throwable) {
                    status = if (isActive) "נעצר: ${e.message}" else "בוטל"
                } finally {
                    running = false
                    if (wl.isHeld) wl.release()
                    withContext(Dispatchers.Main) { window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
                }
            }
        }

        val audioSec = (audio?.size ?: 0) / AudioDecoder.TARGET_RATE.toDouble()

        Scaffold(topBar = {
            TopAppBar(
                title = { Text("מדידת מהירות", fontWeight = FontWeight.Bold) },
                navigationIcon = { IconButton(onClick = { finish() }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "חזרה") } },
            )
        }) { pad ->
            Column(Modifier.fillMaxSize().padding(pad).padding(16.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {

                Card {
                    Column(Modifier.padding(16.dp)) {
                        Text("הקלטה לבדיקה", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(4.dp))
                        Text(if (audio != null) rtlJoin(audioName, "אורך ${formatDuration(audioSec)}")
                            else "בחר הודעה קולית אחת. כל מודל ירוץ עליה $ROUNDS פעמים.",
                            style = MaterialTheme.typography.bodyMedium)
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(enabled = !running,
                            onClick = { picker.launch(arrayOf("audio/*", "video/*", "application/ogg")) }) {
                            Text(if (audio == null) "בחר הקלטה" else "בחר הקלטה אחרת")
                        }
                        Spacer(Modifier.height(4.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("השווה גם הגדרות", style = MaterialTheme.typography.bodyMedium)
                                Text("ב-Q8: סוגי סידור משקלים (טעינה מול מהירות) ומספר ליבות", style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Switch(checked = compareSettings, enabled = !running, onCheckedChange = { compareSettings = it })
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(enabled = audio != null && !running, onClick = { start() }) { Text("התחל") }
                            if (running) TextButton(onClick = { job?.cancel(); Transcriber.cancel() }) { Text("עצור") }
                        }
                        if (running) {
                            Spacer(Modifier.height(10.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                LinearProgressIndicator(progress = { current.toFloat() / totalRuns.coerceAtLeast(1) },
                                    Modifier.weight(1f))
                                Spacer(Modifier.width(10.dp))
                                Text("$current/$totalRuns", style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text("המסך נשאר דולק עד הסוף. אל תעבור לאפליקציה אחרת, כדי שהתוצאות לא יושפעו.", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (status.isNotEmpty()) {
                            Spacer(Modifier.height(4.dp))
                            Text(status, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }

                val rows = configs.filter { results[it] != null }
                if (rows.isNotEmpty()) {
                    val best = rows.minByOrNull { avg(results[it]!!.map(BenchSample::proc)) }
                    val bestCold = rows.minByOrNull { cold(results[it]!!) }
                    Card {
                        Column(Modifier.padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("תוצאות", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                                TextButton(onClick = { copyToClipboard(ctx, summary(rows, results, audioSec)) }) {
                                    Text("העתק תוצאות")
                                }
                            }
                            rows.forEach { c ->
                                val ss = results[c]!!
                                val a = avg(ss.map(BenchSample::proc))
                                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                                Text(c.label + (if (c == bestCold && rows.size > 1) "  ★ הכי מהיר מטעינה" else "") +
                                        (if (c == best && rows.size > 1) "  · הכי מהיר כשטעון" else ""),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = if (c == bestCold) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                                Text(rtlJoin("עם טעינה %.1f שנ׳".format(cold(ss)), "%.1f× זמן אמת".format(audioSec / cold(ss))),
                                    style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                                Text(rtlJoin(
                                    "ממוצע %.2f שנ׳".format(a),
                                    "%.1f× זמן אמת".format(audioSec / a),
                                    "הכי מהיר %.2f שנ׳".format(ss.minOf { it.proc }),
                                    "${ss.size} ריצות"),
                                    style = MaterialTheme.typography.bodyMedium)
                                val loads = ss.map { it.load }.filter { it > 0 }
                                val temps = ss.mapNotNull { it.tempC }
                                Text(rtlJoin(
                                    if (loads.isNotEmpty()) "טעינה %.1f שנ׳".format(avg(loads)) else null,
                                    if (temps.isNotEmpty()) "%.0f–%.0f°C".format(temps.min(), temps.max()) else null,
                                    if (ss.map { it.text }.distinct().size == 1) "טקסט זהה בכל הריצות"
                                        else "הטקסט השתנה בין הריצות"),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        job?.cancel(); Transcriber.cancel()
        super.onDestroy()
    }

    companion object {
        const val ROUNDS = 3

        private fun avg(xs: List<Double>) = if (xs.isEmpty()) 0.0 else xs.sum() / xs.size

        /** What a voice message costs when the model isn't in memory yet: load + processing. */
        private fun cold(ss: List<BenchSample>) = avg(ss.map { it.load }.filter { it > 0 }) + avg(ss.map { it.proc })

        /** Hottest CPU sensor in °C, if the phone lets apps read it. */
        fun cpuTempC(): Double? = runCatching {
            File("/sys/class/thermal").listFiles()?.filter { it.name.startsWith("thermal_zone") }?.mapNotNull { z ->
                val type = runCatching { File(z, "type").readText().trim().lowercase() }.getOrNull() ?: return@mapNotNull null
                if (!(type.contains("cpu") || type.contains("soc") || type.contains("tsens"))) return@mapNotNull null
                runCatching { File(z, "temp").readText().trim().toDouble() }.getOrNull()
                    ?.let { if (it > 1000) it / 1000 else it }
            }?.filter { it in 10.0..120.0 }?.maxOrNull()
        }.getOrNull()

        fun summary(rows: List<BenchConfig>, results: Map<BenchConfig, List<BenchSample>>, audioSec: Double): String =
            buildString {
                appendLine("Tamlil benchmark · ${Build.MANUFACTURER} ${Build.MODEL} · audio %.1fs".format(audioSec))
                rows.forEach { c ->
                    val ss = results[c] ?: return@forEach
                    val a = avg(ss.map { it.proc })
                    val loads = ss.map { it.load }.filter { it > 0 }
                    val temps = ss.mapNotNull { it.tempC }
                    appendLine(
                        "${c.kind.name} threads=${c.threads} window=${if (c.window) "auto" else "full"} rearrange=${c.extrasName}: " +
                            "avg %.2fs (%.1fx RT), best %.2fs, runs %s".format(a, audioSec / a, ss.minOf { it.proc },
                                ss.joinToString("/") { "%.2f".format(it.proc) }) +
                            (if (loads.isNotEmpty()) ", load %.1fs, cold total %.1fs".format(avg(loads), cold(ss)) else "") +
                            (if (temps.isNotEmpty()) ", %.0f-%.0fC".format(temps.min(), temps.max()) else "") +
                            ", text ${if (ss.map { it.text }.distinct().size == 1) "same" else "varies"}"
                    )
                }
            }
    }
}
