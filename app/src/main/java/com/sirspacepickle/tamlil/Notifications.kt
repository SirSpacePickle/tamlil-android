package com.sirspacepickle.tamlil

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.sirspacepickle.tamlil.ui.MainActivity

object Notifications {
    const val CH_RESULT = "results"
    const val CH_WORK = "work"
    const val ID_WORK = 1

    fun createChannels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CH_RESULT, "תמלילים", NotificationManager.IMPORTANCE_HIGH)
                .apply { description = "התמליל של כל הודעה קולית" })
        nm.createNotificationChannel(
            NotificationChannel(CH_WORK, "עבודה ברקע", NotificationManager.IMPORTANCE_LOW)
                .apply { description = "התקדמות תמלול והורדת מודל" })
    }

    private fun openApp(ctx: Context) = PendingIntent.getActivity(
        ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    fun work(ctx: Context, title: String, percent: Int) =
        NotificationCompat.Builder(ctx, CH_WORK)
            .setSmallIcon(R.drawable.ic_notif)
            .setContentTitle(title)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openApp(ctx))
            .apply {
                when {
                    percent == 100 -> {}                       // idle "ready" state: no bar
                    percent in 0..99 -> setProgress(100, percent, false)
                    else -> setProgress(0, 0, true)
                }
            }
            .build()

    fun result(ctx: Context, id: Long, text: String, from: String) {
        val copy = PendingIntent.getBroadcast(
            ctx, id.toInt(),
            Intent(ctx, CopyReceiver::class.java).putExtra("text", text).putExtra("nid", id.toInt()),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(ctx, CH_RESULT)
            .setSmallIcon(R.drawable.ic_notif)
            .setContentTitle(if (from.isNotBlank()) "🎤 $from" else "תמלול הודעה קולית")
            .setContentText(text.ifBlank { "(לא זוהה דיבור)" })
            .setStyle(NotificationCompat.BigTextStyle().bigText(text.ifBlank { "(לא זוהה דיבור)" }))
            .setContentIntent(openApp(ctx))
            .setAutoCancel(true)
            .addAction(0, "העתק", copy)
            .build()
        ctx.getSystemService(NotificationManager::class.java).notify(id.toInt(), n)
    }

    /** Removes a job's result or error notification, once its popup shows the same thing. */
    fun clear(ctx: Context, id: Long) =
        ctx.getSystemService(NotificationManager::class.java).cancel(id.toInt())

    fun error(ctx: Context, id: Long, msg: String) {
        val n = NotificationCompat.Builder(ctx, CH_RESULT)
            .setSmallIcon(R.drawable.ic_notif)
            .setContentTitle("התמלול נכשל")
            .setContentText(msg)
            .setContentIntent(openApp(ctx))
            .setAutoCancel(true)
            .build()
        ctx.getSystemService(NotificationManager::class.java).notify(id.toInt(), n)
    }
}
