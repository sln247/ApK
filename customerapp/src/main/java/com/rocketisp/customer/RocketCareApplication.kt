package com.rocketisp.customer

import android.app.Application

class RocketCareApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        if (RocketCareCrashHandler.isCrashProcess(this)) return
        RocketCareCrashHandler.install(this)
        FirebaseSafety.ensureInitialized(this)
    }
}
