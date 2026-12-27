package com.sirspacepickle.tamlil.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.sirspacepickle.tamlil.JobState
import com.sirspacepickle.tamlil.Jobs
import com.sirspacepickle.tamlil.Notifications
import com.sirspacepickle.tamlil.WorkService
import com.sirspacepickle.tamlil.copyToClipboard
import com.sirspacepickle.tamlil.data.History
import com.sirspacepickle.tamlil.engine.ModelManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.security.DigestInputStream
import java.security.MessageDigest

class ShareActivity : ComponentActivity() {
    private var jobIds: LongArray = LongArray(0)

    /** Audio kept for jobs answered from history, so "תמלל מחדש" still has the file. */
    private val cachedFiles = mutableMapOf<Long, Pair<File, String>>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        jobIds = savedInstanceState?.getLongArray("jobs") ?: LongArray(0)
        val modelReady = ModelManager.anyReady(this)

        if (jobIds.isEmpty() && modelReady) {
            val uris = streamUris(intent)
            val base = System.currentTimeMillis()
            if (uris.isEmpty()) {
                jobIds = longArrayOf(base)
                Jobs.set(base, JobState.Error("לא התקבל קובץ שמע"))
            } else {
                jobIds = LongArray(uris.size) { base + it }
                jobIds.forEach { Jobs.set(it, JobState.Working("מקבל את ההקלטה…", -1)) }
                // start loading the model right away, in parallel with copying the audio
                WorkService.start(this, WorkService.ACTION_PRELOAD)
                lifecycleScope.launch { intake(uris) }
            }
        }

        setContent {
            TamlilTheme {
                Box(
                    Modifier.fillMaxSize().clickable(
                        interactionSource = remember { MutableInteractionSource() }, indication = null
                    ) { finish() },
                    contentAlignment = Alignment.BottomCenter
                ) {
                    Surface(
                        Modifier.fillMaxWidth().padding(12.dp).navigationBarsPadding()
                            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
                        shape = RoundedCornerShape(28.dp),
                        tonalElevation = 6.dp, shadowElevation = 12.dp,
                    ) {
                        if (!modelReady) NoModel() else Popup()
                    }
                }
            }
        }
    }

    private suspend fun intake(uris: List<Uri>) {
        val seenInBatch = mutableMapOf<String, Long>()
        uris.forEachIndexed { i, uri ->
            val id = jobIds[i]
            val copied = withContext(Dispatchers.IO) { copyIn(uri, id) }
            if (copied == null) {
                Jobs.set(id, JobState.Error("לא הצלחתי לקרוא את הקובץ")); return@forEachIndexed
            }
            val (file, hash) = copied
            val known = History.findByHash(hash, ModelManager.selected(this@ShareActivity).name)
            when {
                known != null -> {
                    Jobs.set(id, JobState.Done(known, cached = true))
                    cachedFiles[id] = file to hash
                }
                seenInBatch.containsKey(hash) -> {
                    // same message picked twice in one share: the queue will reuse the first result
                    sendToQueue(id, file, hash, force = false)
                }
                else -> {
                    seenInBatch[hash] = id
                    sendToQueue(id, file, hash, force = false)
                }
            }
        }
    }

    /** When the user tapped Share (or "תמלל מחדש"): the start of the wait they actually experience. */
    private var sharedAt = System.currentTimeMillis()

    private fun sendToQueue(id: Long, file: File, hash: String, force: Boolean, startedAt: Long = sharedAt) {
        Jobs.set(id, JobState.Working(if (com.sirspacepickle.tamlil.engine.Transcriber.loading) "טוען את המודל…" else "מתחיל…", -1))
        WorkService.start(this, WorkService.ACTION_TRANSCRIBE) {
            putExtra(WorkService.EXTRA_ID, id)
            putExtra(WorkService.EXTRA_PATH, file.path)
            putExtra(WorkService.EXTRA_HASH, hash)
            putExtra(WorkService.EXTRA_FORCE, force)
            putExtra(WorkService.EXTRA_START, startedAt)
        }
    }

    private fun retranscribe(id: Long) {
        val (file, hash) = cachedFiles.remove(id) ?: return
        sendToQueue(id, file, hash, force = true, startedAt = System.currentTimeMillis())
    }

    @Composable
    private fun NoModel() {
        Column(Modifier.padding(24.dp)) {
            Text("צריך להתקין את המודל העברי", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(8.dp))
            Text("פתח את האפליקציה פעם אחת והורד את המודל. אחרי זה התמלול עובד בלי אינטרנט.")
            Spacer(Modifier.height(16.dp))
            Row {
                Button(onClick = {
                    startActivity(Intent(this@ShareActivity, MainActivity::class.java)); finish()
                }) { Text("פתח את האפליקציה") }
                Spacer(Modifier.width(8.dp))
                TextButton(onClick = { finish() }) { Text("סגור") }
            }
        }
    }

    @Composable
    private fun Popup() {
        val states by Jobs.states.collectAsStateWithLifecycle()
        val multi = jobIds.size > 1
        val doneTexts = jobIds.toList().mapNotNull { (states[it] as? JobState.Done)?.entry?.text?.takeIf(String::isNotBlank) }
        val allFinished = jobIds.all { states[it] is JobState.Done || states[it] is JobState.Error }

        Column(Modifier.animateContentSize(tween(250)).padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 12.dp)) {
            Text(if (multi) "תמלול ${jobIds.size} הודעות קוליות" else "תמלול הודעה קולית",
                style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(12.dp))
            Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState())) {
                jobIds.forEachIndexed { i, id ->
                    if (multi) {
                        if (i > 0) HorizontalDivider(Modifier.padding(vertical = 10.dp))
                        Text("הודעה ${i + 1}", style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(4.dp))
                    }
                    JobView(id, states[id])
                }
            }
            if (!allFinished) {
                Spacer(Modifier.height(8.dp))
                Text("אפשר לסגור – התמלול ימשיך ויגיע בהתראה.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                if (doneTexts.isNotEmpty() && (multi || allFinished)) {
                    val joined = doneTexts.joinToString("\n\n")
                    FilledTonalButton(onClick = { copyToClipboard(this@ShareActivity, joined) }) {
                        Icon(Icons.Outlined.ContentCopy, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp)); Text(if (multi) "העתק הכל" else "העתק")
                    }
                    FilledTonalButton(onClick = { shareText(this@ShareActivity, joined) }) {
                        Icon(Icons.Outlined.Share, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp)); Text("שתף")
                    }
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { finish() }) { Text("סגור") }
            }
        }
    }

    @Composable
    private fun JobView(id: Long, state: JobState?) {
        when (state) {
            is JobState.Working, null -> {
                val s = state as? JobState.Working
                Text(s?.stage ?: "מתחיל…", style = MaterialTheme.typography.bodyLarge)
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        if (s != null && s.percent in 0..100) {
                            // glide to each real reading (never beyond it) instead of jumping
                            val shown by androidx.compose.animation.core.animateFloatAsState(
                                targetValue = s.percent / 100f,
                                animationSpec = tween(durationMillis = 120, easing = androidx.compose.animation.core.LinearEasing),
                                label = "progress")
                            LinearProgressIndicator(progress = { shown }, Modifier.fillMaxWidth())
                        } else LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    if (s != null && s.part.isNotEmpty()) {
                        Spacer(Modifier.width(10.dp))
                        Text(s.part, style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (s != null && s.text.isNotBlank()) {
                    Spacer(Modifier.height(10.dp))
                    Text(s.text, fontSize = 18.sp, lineHeight = 27.sp,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                        style = LocalTextStyle.current.copy(textDirection = TextDirection.Content),
                        modifier = Modifier.fillMaxWidth())
                }
            }
            is JobState.Done -> {
                SelectionContainer {
                    Text(state.entry.text.ifBlank { "(לא זוהה דיבור)" }, fontSize = 18.sp, lineHeight = 27.sp,
                        style = LocalTextStyle.current.copy(textDirection = TextDirection.Content),
                        textAlign = TextAlign.Start, modifier = Modifier.fillMaxWidth())
                }
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (state.cached) "כבר תומללה קודם – מההיסטוריה"
                        else rtlJoin("הקלטה ${formatDuration(state.entry.audioSeconds)}",
                            if (state.entry.totalSeconds > 0) "%.1f שנ׳ מהשיתוף".format(state.entry.totalSeconds)
                                else "תומלל ב-%.1f שנ׳".format(state.entry.processingSeconds),
                            modelShortName(state.entry.model)),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f))
                    if (state.cached && cachedFiles.containsKey(id)) {
                        TextButton(onClick = { retranscribe(id) }) {
                            Icon(Icons.Outlined.Refresh, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp)); Text("תמלל מחדש")
                        }
                    }
                }
            }
            is JobState.Error -> Text(state.message, color = MaterialTheme.colorScheme.error)
        }
    }

    private fun streamUris(i: Intent): List<Uri> = when (i.action) {
        Intent.ACTION_SEND_MULTIPLE ->
            if (android.os.Build.VERSION.SDK_INT >= 33) i.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            else @Suppress("DEPRECATION") i.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
        else -> listOfNotNull(
            if (android.os.Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            else @Suppress("DEPRECATION") i.getParcelableExtra(Intent.EXTRA_STREAM))
    }

    /** Copies the shared audio into our cache and returns it with its SHA-256. */
    private fun copyIn(uri: Uri, id: Long): Pair<File, String>? = runCatching {
        val dir = File(cacheDir, "incoming").apply { mkdirs() }
        val out = File(dir, "$id.audio")
        val md = MessageDigest.getInstance("SHA-256")
        contentResolver.openInputStream(uri)!!.use { raw ->
            DigestInputStream(raw, md).use { input -> out.outputStream().use { input.copyTo(it) } }
        }
        out to md.digest().joinToString("") { "%02x".format(it) }
    }.getOrNull()

    override fun onResume() {
        super.onResume()
        // back in the popup (e.g. after the screen was off): it shows the result, so drop the notification
        jobIds.forEach { Jobs.visible.add(it); Notifications.clear(this, it) }
    }
    override fun onPause() { jobIds.forEach { Jobs.visible.remove(it) }; super.onPause() }
    override fun onSaveInstanceState(outState: Bundle) { super.onSaveInstanceState(outState); outState.putLongArray("jobs", jobIds) }

    override fun onDestroy() {
        if (isFinishing) cachedFiles.values.forEach { it.first.delete() }
        super.onDestroy()
    }
}
