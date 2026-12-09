package com.agydock.shahid.app

import android.app.Application
import com.agydock.shahid.core.env.EnvPaths

class AgyDockApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashHandler.install(this)
        if (!CrashHandler.isCrashProcess(this)) {
            EnvPaths.ensureBaseDirs(this)
        }
    }
}
