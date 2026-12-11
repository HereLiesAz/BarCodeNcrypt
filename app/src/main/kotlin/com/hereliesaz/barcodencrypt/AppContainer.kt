package com.hereliesaz.barcodencrypt

import android.content.Context
import com.hereliesaz.barcodencrypt.crypto.Argon2Params
import com.hereliesaz.barcodencrypt.crypto.JvmCryptoProvider
import com.hereliesaz.barcodencrypt.crypto.PasswordLock
import com.hereliesaz.barcodencrypt.crypto.SecureChannel
import com.hereliesaz.barcodencrypt.data.DataLayer
import com.hereliesaz.barcodencrypt.data.createAndroidDataLayer
import com.hereliesaz.barcodencrypt.scanner.CameraScanner
import com.hereliesaz.barcodencrypt.ui.ManualEntryScanner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * The composition root: everything is built here, by hand, once per process. There is no DI
 * framework. The model lives as long as the process, so rotating the screen keeps its state;
 * a new process starts at the lock screen with every key password forgotten.
 */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext
    private val crypto = JvmCryptoProvider()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val data: DataLayer = createAndroidDataLayer(appContext, crypto)
    val scanner = CameraScanner(appContext, ManualEntryScanner())

    val model = AppModel(
        scope = scope,
        channel = SecureChannel(crypto, data.sessionStore, data.openedMessageStore, Argon2Params()),
        book = data.contactBook,
        lockStore = data.lockStore,
        settingsStore = data.settingsStore,
        lock = PasswordLock(crypto),
        scanner = scanner,
        clipboard = AndroidClipboard(appContext),
    )

    init {
        // Opened messages past their expiry are dropped at start-up.
        scope.launch(Dispatchers.IO) { data.purgeExpired() }
    }
}
