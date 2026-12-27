package com.sirspacepickle.tamlil

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast

class CopyReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val text = intent.getStringExtra("text") ?: return
        copyToClipboard(ctx, text)
        val nid = intent.getIntExtra("nid", 0)
        if (nid != 0) ctx.getSystemService(NotificationManager::class.java).cancel(nid)
    }
}

fun copyToClipboard(ctx: Context, text: String) {
    ctx.getSystemService(ClipboardManager::class.java)
        .setPrimaryClip(ClipData.newPlainText("תמליל", text))
    // Android 13+ shows its own confirmation
    if (android.os.Build.VERSION.SDK_INT < 33) Toast.makeText(ctx, "הועתק", Toast.LENGTH_SHORT).show()
}
