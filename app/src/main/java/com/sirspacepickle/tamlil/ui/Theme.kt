package com.sirspacepickle.tamlil.ui

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import com.sirspacepickle.tamlil.engine.ModelKind

private val Light = lightColorScheme(
    primary = Color(0xFF1F6F5C), onPrimary = Color.White,
    primaryContainer = Color(0xFFC9EDE0), onPrimaryContainer = Color(0xFF0A2E25),
    secondaryContainer = Color(0xFFE3ECE8),
    surface = Color(0xFFFAFCFB), background = Color(0xFFF3F6F5),
)
private val Dark = darkColorScheme(
    primary = Color(0xFF8ED6BE), onPrimary = Color(0xFF00382C),
    primaryContainer = Color(0xFF13513F), onPrimaryContainer = Color(0xFFC9EDE0),
    surface = Color(0xFF151B19), background = Color(0xFF0F1413),
)

@Composable
fun TamlilTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light) {
        // The UI is Hebrew, so lay it out right-to-left even on an English phone
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            content()
        }
    }
}

fun shareText(ctx: Context, text: String) {
    ctx.startActivity(Intent.createChooser(
        Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "שיתוף התמליל"
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

fun formatDuration(sec: Double): String {
    val s = sec.toInt()
    return "%d:%02d".format(s / 60, s % 60)
}

fun modelShortName(name: String) = runCatching { ModelKind.valueOf(name).short }.getOrDefault(name)

/**
 * Joins label parts with " · ", wrapping each in a right-to-left isolate so that numbers and
 * Latin text (Q8, 3.1) stay next to their Hebrew units instead of being reordered by the bidi algorithm.
 */
fun rtlJoin(vararg parts: String?): String =
    parts.filterNot { it.isNullOrBlank() }.joinToString(" · ") { "\u2067$it\u2069" }
