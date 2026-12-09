package com.example

import android.app.Application

class RocketManagerApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        if (RocketCrashHandler.isCrashProcess(this)) return
        RocketCrashHandler.install(this)
        FirebaseSafety.ensureInitialized(this)
    }
}
