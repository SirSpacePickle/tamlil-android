package com.sirspacepickle.tamlil.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sirspacepickle.tamlil.WorkService
import com.sirspacepickle.tamlil.engine.ModelKind
import com.sirspacepickle.tamlil.engine.ModelManager
import com.sirspacepickle.tamlil.engine.ModelOp
import com.sirspacepickle.tamlil.engine.Transcriber

class SettingsActivity : ComponentActivity() {
    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            TamlilTheme {
                Scaffold(topBar = {
                    TopAppBar(
                        title = { Text("הגדרות", fontWeight = FontWeight.Bold) },
                        navigationIcon = { IconButton(onClick = { finish() }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "חזרה") } },
                    )
                }) { pad ->
                    Column(
                        Modifier.fillMaxSize().padding(pad).padding(16.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        ModelCard()
                        PerformanceCard()
                        ToolsCard()
                        AboutCard()
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingSwitch(title: String, detail: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun PerformanceCard() {
    val ctx = LocalContext.current
    val prefs = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
    var keep by remember { mutableStateOf(prefs.getInt("keep_minutes", 0) > 0) }
    var fastLoad by remember { mutableStateOf(prefs.getInt("extras2", 3) != 1) }
    Card {
        Column(Modifier.padding(16.dp)) {
            Text("ביצועים", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(6.dp))
            SettingSwitch(
                "השאר את המודל בזיכרון 5 דקות",
                "הודעה נוספת בזמן הזה לא מחכה לטעינה. שומר כ-1GB זיכרון ומציג התראה. כבוי: המודל נשאר רק כל עוד המערכת לא צריכה את הזיכרון.",
                keep
            ) { keep = it; prefs.edit().putInt("keep_minutes", if (it) 5 else 0).apply() }
            HorizontalDivider(Modifier.padding(vertical = 6.dp))
            SettingSwitch(
                "טעינה מהירה (מומלץ)",
                "בלי KleidiAI: המודל נטען בכ-1.5 שנ׳ במקום כ-7.5, והתמלול איטי בכחצי שנייה. כבוי שווה רק אם המודל נשאר בזיכרון להרבה הודעות.",
                fastLoad
            ) {
                fastLoad = it
                prefs.edit().putInt("extras2", if (it) 3 else 1).apply()
                Transcriber.unload() // the next transcription loads with the new setting
            }
        }
    }
}

@Composable
private fun ToolsCard() {
    val ctx = LocalContext.current
    Card {
        Column(Modifier.padding(16.dp)) {
            Text("כלים", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(6.dp))
            Row(
                Modifier.fillMaxWidth().selectable(selected = false, enabled = ModelManager.anyReady(ctx)) {
                    ctx.startActivity(Intent(ctx, BenchmarkActivity::class.java))
                }.padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Outlined.Speed, null)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("מדידת מהירות", style = MaterialTheme.typography.bodyLarge)
                    Text("משווה את המודלים וההגדרות על הקלטה אחת", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun AboutCard() {
    val ctx = LocalContext.current
    val version = remember { runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "" }
    Card {
        Column(Modifier.padding(16.dp)) {
            Text("אודות", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(6.dp))
            Text("תמליל $version", style = MaterialTheme.typography.bodyMedium)
            Text("התמלול רץ על הטלפון בלבד. מודל עברי של ivrit.ai (Apache-2.0), מנוע whisper.cpp (MIT).",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun ModelCard() {
    val ctx = LocalContext.current
    val op by ModelManager.op.collectAsStateWithLifecycle()
    val ver by ModelManager.version.collectAsStateWithLifecycle()
    val present = remember(ver, op) { ModelKind.entries.filter { ModelManager.has(ctx, it) }.toSet() }
    val hasFull = ModelKind.FULL in present
    val selected = remember(ver, op) { ModelManager.selected(ctx) }

    Card {
        Column(Modifier.padding(16.dp)) {
            Text("מודל עברי (ivrit.ai)", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(6.dp))
            when (val o = op) {
                is ModelOp.Downloading -> {
                    val pct = if (o.total > 0) o.done.toFloat() / o.total else 0f
                    Text("מוריד… ${o.done / 1_000_000}MB" + if (o.total > 0) " מתוך ${o.total / 1_000_000}MB" else "")
                    Spacer(Modifier.height(8.dp))
                    if (o.total > 0) LinearProgressIndicator(progress = { pct }, Modifier.fillMaxWidth())
                    else LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text("אפשר לצאת מהאפליקציה, ההורדה ממשיכה ברקע.", style = MaterialTheme.typography.bodySmall)
                    return@Column
                }
                ModelOp.Compressing -> {
                    Text("יוצר גרסה מכווצת… (כדקה-שתיים)")
                    Spacer(Modifier.height(8.dp)); LinearProgressIndicator(Modifier.fillMaxWidth())
                    return@Column
                }
                is ModelOp.Failed -> {
                    Text(o.message, color = MaterialTheme.colorScheme.error)
                    Spacer(Modifier.height(6.dp))
                }
                ModelOp.Idle -> {}
            }

            if (present.isEmpty()) {
                Text("כדי לתמלל בלי אינטרנט צריך להוריד פעם אחת את המודל (1.6GB). מומלץ בוויי-פיי.")
                Spacer(Modifier.height(10.dp))
                Button(onClick = { WorkService.start(ctx, WorkService.ACTION_DOWNLOAD) }) {
                    Icon(Icons.Outlined.Download, null); Spacer(Modifier.width(6.dp)); Text("הורד מודל")
                }
                return@Column
            }

            ModelKind.entries.forEach { k ->
                if (k !in present) return@forEach
                Row(
                    Modifier.fillMaxWidth().selectable(selected = selected == k) { ModelManager.select(ctx, k) },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(selected = selected == k, onClick = { ModelManager.select(ctx, k) })
                    Text(k.label, Modifier.weight(1f))
                    if (present.size > 1) IconButton(onClick = { ModelManager.delete(ctx, k) }) {
                        Icon(Icons.Outlined.Delete, "מחק")
                    }
                }
            }
            if (hasFull) {
                val missing = listOf(ModelKind.Q8, ModelKind.Q4).filter { it !in present }
                if (missing.isNotEmpty()) Spacer(Modifier.height(6.dp))
                missing.forEach { k ->
                    OutlinedButton(onClick = {
                        WorkService.start(ctx, WorkService.ACTION_COMPRESS) { putExtra(WorkService.EXTRA_KIND, k.name) }
                    }) { Text("צור גרסת ${k.short}") }
                }
            }
            if (!hasFull) {
                Spacer(Modifier.height(6.dp))
                OutlinedButton(onClick = { WorkService.start(ctx, WorkService.ACTION_DOWNLOAD) }) {
                    Text("הורד שוב את המודל המלא")
                }
            }
        }
    }
}

