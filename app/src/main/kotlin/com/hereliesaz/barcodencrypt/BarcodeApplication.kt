package com.hereliesaz.barcodencrypt

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat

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

    /** Locks the session the moment the screen goes off, whatever the unlock timeout says. */
    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) container.model.session.screenOff()
        }
    }

    override fun onCreate() {
        super.onCreate()
        Thread({ container }, "bce-container").start()
        // ACTION_SCREEN_OFF cannot be declared in the manifest; it is registered for the life of
        // the process (it is the process that holds the unlock window, so the two end together).
        ContextCompat.registerReceiver(
            this, screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF), ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    override fun onTerminate() {
        // Never called on a device (the process is simply killed); called by emulators and tests.
        unregisterReceiver(screenOff)
        super.onTerminate()
    }
}
