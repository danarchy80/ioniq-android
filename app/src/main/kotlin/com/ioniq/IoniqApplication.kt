package com.ioniq

import android.app.Application
import com.ioniq.diag.CrashCapture
import com.ioniq.diag.LogBuffer
import timber.log.Timber

/**
 * Ioniq Application
 *
 * Initializes:
 * - Uncaught crash trace capture to disk
 * - Size-capped disk-backed ring-buffer logging
 * - Timber logging
 */
class IoniqApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        CrashCapture.install(this)
        LogBuffer.initialize(this)
        Timber.plant(LogBuffer.TimberTree())
        if (BuildConfig.DEBUG) {
            Timber.plant(Timber.DebugTree())
        }
        Timber.i("Ioniq application started")
    }
}
