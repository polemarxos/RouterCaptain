package com.polemarxos.routercaptain

import android.app.Application
import com.polemarxos.routercaptain.data.DebugLog
import com.polemarxos.routercaptain.data.Prefs

class RouterCaptainApp : Application() {
    override fun onCreate() {
        super.onCreate()
        DebugLog.init(this)
        Prefs.init(this)
        Captain.init(this)
        com.polemarxos.routercaptain.push.Push.init(this)
    }
}
