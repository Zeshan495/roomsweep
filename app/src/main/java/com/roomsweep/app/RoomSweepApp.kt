package com.roomsweep.app

import android.app.Application
import com.roomsweep.app.diag.CrashLog
import com.roomsweep.app.update.SignatureStore

class RoomSweepApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Keep a local note of any crash so the user can choose to report it on the next launch.
        CrashLog.install(this)
        // Detection rules downloaded earlier (new camera names / makers) apply from the first scan.
        SignatureStore.loadCached(this)
    }
}
