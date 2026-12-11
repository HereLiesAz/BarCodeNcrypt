package com.hereliesaz.barcodencrypt

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import com.hereliesaz.barcodencrypt.crypto.Argon2Params
import com.hereliesaz.barcodencrypt.crypto.JvmCryptoProvider
import com.hereliesaz.barcodencrypt.crypto.PasswordLock
import com.hereliesaz.barcodencrypt.crypto.SecureChannel
import com.hereliesaz.barcodencrypt.data.openDesktopDataLayer
import com.hereliesaz.barcodencrypt.ui.ManualEntryScanner

/**
 * Desktop entry point; this is what Compose Hot Reload attaches to (`./gradlew :shared:hotRunDesktop`).
 *
 * It runs on the real data layer: contacts, keys, sessions, the lock and settings live in the
 * per-user app data directory (see `DesktopPaths`), sealed with a key file kept next to them.
 */
fun main() = application {
    val crypto = remember { JvmCryptoProvider() }
    val data = remember { openDesktopDataLayer(crypto = crypto) }
    Window(
        onCloseRequest = {
            data.close()
            exitApplication()
        },
        title = APP_NAME,
    ) {
        val scope = rememberCoroutineScope()
        val model = remember {
            AppModel(
                scope = scope,
                channel = SecureChannel(crypto, data.sessionStore, data.openedMessageStore, Argon2Params()),
                book = data.contactBook,
                lockStore = data.lockStore,
                settingsStore = data.settingsStore,
                lock = PasswordLock(crypto),
                scanner = ManualEntryScanner(),
                clipboard = DesktopClipboard(),
            )
        }
        LaunchedEffect(data) { data.purgeExpired() }
        App(model)
    }
}
