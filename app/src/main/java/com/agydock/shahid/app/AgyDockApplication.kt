package com.agydock.shahid.app

import android.app.Application
import com.agydock.shahid.core.env.EnvPaths

class AgyDockApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        EnvPaths.ensureBaseDirs(this)
    }
}
