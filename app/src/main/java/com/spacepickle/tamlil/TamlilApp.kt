package com.spacepickle.tamlil

import android.app.Application
import com.spacepickle.tamlil.data.History

class TamlilApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Notifications.createChannels(this)
        History.init(this)
        WorkService.clearStaleNotification(this)
        ShareShortcut.publish(this)
    }
}
