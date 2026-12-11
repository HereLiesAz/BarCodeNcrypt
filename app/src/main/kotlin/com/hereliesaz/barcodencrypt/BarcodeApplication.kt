package com.hereliesaz.barcodencrypt

import android.app.Application

/** Holds the composition root for the life of the process. */
class BarcodeApplication : Application() {
    /**
     * The composition root. Building it opens the Keystore and the database files, which is disk
     * and Keystore work, so it is started on a background thread as soon as the process starts
     * ([onCreate]) and the first screen finds it built. If a screen asks before that thread is done
     * it waits for it (the `lazy` is synchronized), so the worst case is the remaining time, not a
     * second build.
     */
    val container: AppContainer by lazy { AppContainer(this) }

    override fun onCreate() {
        super.onCreate()
        Thread({ container }, "bce-container").start()
    }
}
