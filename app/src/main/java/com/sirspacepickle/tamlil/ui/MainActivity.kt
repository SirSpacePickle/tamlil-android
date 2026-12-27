package com.sirspacepickle.tamlil.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sirspacepickle.tamlil.WorkService
import com.sirspacepickle.tamlil.copyToClipboard
import com.sirspacepickle.tamlil.data.Entry
import com.sirspacepickle.tamlil.data.History
import com.sirspacepickle.tamlil.engine.ModelKind
import com.sirspacepickle.tamlil.engine.ModelManager
import com.sirspacepickle.tamlil.engine.ModelOp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    override fun onResume() { super.onResume(); WorkService.clearStaleNotification(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { TamlilTheme { Screen() } }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Screen() {
    val ctx = LocalContext.current
    val history by History.items.collectAsStateWithLifecycle()
    var confirmClear by remember { mutableStateOf(false) }

    val notifPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> ->
        if (uris.isNotEmpty()) ctx.startActivity(
            Intent(ctx, ShareActivity::class.java).setAction(Intent.ACTION_SEND_MULTIPLE)
                .setType("audio/*").putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(title = { Text("תמליל", fontWeight = FontWeight.Bold) }, actions = {
                if (ModelManager.anyReady(ctx)) IconButton(onClick = { picker.launch(arrayOf("audio/*", "video/*", "application/ogg")) }) {
                    Icon(Icons.Outlined.AudioFile, "תמלל קובץ")
                }
                IconButton(onClick = { ctx.startActivity(Intent(ctx, SettingsActivity::class.java)) }) {
                    Icon(Icons.Outlined.Settings, "הגדרות")
                }
                if (history.isNotEmpty()) IconButton(onClick = { confirmClear = true }) {
                    Icon(Icons.Outlined.DeleteSweep, "נקה היסטוריה")
                }
            })
        }
    ) { pad ->
        LazyColumn(
            Modifier.fillMaxSize().padding(pad),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (!ModelManager.anyReady(ctx)) item { ModelCard() }
            if (history.isEmpty()) item { HowTo() }
            else {
                item { Text("היסטוריה", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp)) }
                items(History.grouped(history), key = { it.first().id }) { HistoryGroup(it) }
            }
        }
    }

    if (confirmClear) AlertDialog(
        onDismissRequest = { confirmClear = false },
        title = { Text("למחוק את כל ההיסטוריה?") },
        confirmButton = { TextButton(onClick = { History.clear(); confirmClear = false }) { Text("מחק") } },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("ביטול") } },
    )
}

@Composable
private fun HowTo() {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
        Column(Modifier.padding(16.dp)) {
            Text("איך משתמשים", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(6.dp))
            Text("1. בוואטסאפ, לחיצה ארוכה על הודעה קולית (אפשר לסמן כמה)\n2. שיתוף ←  תמלול הודעה\n3. התמליל יופיע בחלון קופץ וכאן בהיסטוריה. אם סגרת את החלון לפני הסוף, הוא יגיע בהתראה\n\nהודעה שכבר תומללה תוצג מיד מההיסטוריה.")
        }
    }
}

@Composable
private fun HistoryGroup(group: List<Entry>) {
    val ctx = LocalContext.current
    val first = group.first()
    val date = remember(first.time) { SimpleDateFormat("d.M.yyyy HH:mm", Locale("he")).format(Date(group.minOf { it.time })) }
    ElevatedCard {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp)) {
            if (first.from.isNotBlank()) Text("🎤 ${first.from}", style = MaterialTheme.typography.titleSmall)
            Text(rtlJoin(date, "הקלטה ${formatDuration(first.audioSeconds)}",
                    if (group.size > 1) "${group.size} מודלים" else null),
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            group.forEachIndexed { i, e ->
                if (i > 0) HorizontalDivider(Modifier.padding(vertical = 6.dp, horizontal = 0.dp))
                Spacer(Modifier.height(6.dp))
                // main line: model + the wait you actually had; second line: where the time went
                val hasTotal = e.totalSeconds > 0
                Text(rtlJoin(
                        modelShortName(e.model),
                        if (hasTotal) "סה״כ %.1f שנ׳".format(e.totalSeconds) else "תמלול %.1f שנ׳".format(e.processingSeconds)),
                    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                Text(rtlJoin(
                        if (e.loadSeconds > 0) "טעינה %.1f שנ׳".format(e.loadSeconds) else null,
                        if (hasTotal) "תמלול %.1f שנ׳".format(e.processingSeconds) else null,
                        if (e.processingSeconds > 0) "%.1f× זמן אמת".format(e.audioSeconds / e.processingSeconds) else null),
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(2.dp))
                SelectionContainer {
                    Text(e.text.ifBlank { "(לא זוהה דיבור)" }, fontSize = 16.sp, lineHeight = 24.sp,
                        style = LocalTextStyle.current.copy(textDirection = TextDirection.Content),
                        modifier = Modifier.padding(end = 8.dp))
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    IconButton(onClick = { copyToClipboard(ctx, e.text) }) { Icon(Icons.Outlined.ContentCopy, "העתק") }
                    IconButton(onClick = { shareText(ctx, e.text) }) { Icon(Icons.Outlined.Share, "שתף") }
                    IconButton(onClick = { History.remove(e.id) }) { Icon(Icons.Outlined.Delete, "מחק") }
                }
            }
        }
    }
}


