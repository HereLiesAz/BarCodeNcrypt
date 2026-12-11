package com.hereliesaz.barcodencrypt

import android.app.Application

/** Holds the composition root for the life of the process. */
class BarcodeApplication : Application() {
    /** Built on first use, from the activity, so the Keystore is not touched before the UI needs it. */
    val container: AppContainer by lazy { AppContainer(this) }
}
