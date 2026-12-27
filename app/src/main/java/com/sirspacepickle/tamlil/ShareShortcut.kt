package com.sirspacepickle.tamlil

import android.content.Context
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.sirspacepickle.tamlil.ui.MainActivity

/** A long-lived sharing shortcut so the app is offered in the share sheet's top (Direct Share) row. */
object ShareShortcut {
    fun publish(ctx: Context) {
        runCatching {
            val s = ShortcutInfoCompat.Builder(ctx, "transcribe")
                .setShortLabel("תמליל")
                .setLongLabel("תמלול הודעה קולית")
                .setIcon(IconCompat.createWithResource(ctx, R.mipmap.ic_launcher))
                .setIntent(Intent(ctx, MainActivity::class.java).setAction(Intent.ACTION_VIEW))
                .setCategories(setOf("com.sirspacepickle.tamlil.category.TRANSCRIBE"))
                .setLongLived(true)
                .setRank(0)
                .build()
            ShortcutManagerCompat.pushDynamicShortcut(ctx, s)
        }
    }
}
