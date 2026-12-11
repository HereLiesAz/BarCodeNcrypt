package com.hereliesaz.barcodencrypt

import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import com.hereliesaz.barcodencrypt.crypto.Argon2Params
import com.hereliesaz.barcodencrypt.crypto.JvmCryptoProvider
import com.hereliesaz.barcodencrypt.crypto.PasswordLock
import com.hereliesaz.barcodencrypt.crypto.SecureChannel
import com.hereliesaz.barcodencrypt.ports.InMemoryContactBook
import com.hereliesaz.barcodencrypt.ports.InMemoryLockStore
import com.hereliesaz.barcodencrypt.ports.InMemorySettingsStore
import com.hereliesaz.barcodencrypt.ui.ManualEntryScanner

/** Desktop entry point; this is what Compose Hot Reload attaches to (`./gradlew :shared:hotRunDesktop`). */
fun main() = application {
    Window(onCloseRequest = ::exitApplication, title = APP_NAME) {
        val scope = rememberCoroutineScope()
        val model = remember {
            val crypto = JvmCryptoProvider()
            AppModel(
                scope = scope,
                channel = SecureChannel(crypto, DevSessionStore(), DevOpenedStore(), Argon2Params()),
                book = InMemoryContactBook(),
                lockStore = InMemoryLockStore(),
                settingsStore = InMemorySettingsStore(),
                lock = PasswordLock(crypto),
                scanner = ManualEntryScanner(),
                clipboard = DesktopClipboard(),
            )
        }
        App(model)
    }
}
