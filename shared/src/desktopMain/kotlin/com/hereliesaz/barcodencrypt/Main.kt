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
import com.hereliesaz.barcodencrypt.data.DataLayer
import com.hereliesaz.barcodencrypt.data.UnavailableStorage
import com.hereliesaz.barcodencrypt.data.openDesktopDataLayer
import com.hereliesaz.barcodencrypt.data.wipeDesktopData
import com.hereliesaz.barcodencrypt.ports.InMemoryContactBook
import com.hereliesaz.barcodencrypt.ports.InMemoryLockStore
import com.hereliesaz.barcodencrypt.ports.InMemorySettingsStore
import com.hereliesaz.barcodencrypt.ports.StorageReset
import com.hereliesaz.barcodencrypt.ui.ManualEntryScanner
import kotlin.coroutines.cancellation.CancellationException

/**
 * Desktop entry point; this is what Compose Hot Reload attaches to (`./gradlew :shared:hotRunDesktop`).
 *
 * It runs on the real data layer: contacts, keys, sessions, the lock and settings live in the
 * per-user app data directory (see `DesktopPaths`), sealed with a key file kept next to them.
 * If that storage cannot be opened the app starts on the unreadable-storage screen, which offers
 * the deliberate reset.
 */
fun main() = application {
    val crypto = remember { JvmCryptoProvider() }
    val data: DataLayer? = remember {
        try {
            openDesktopDataLayer(crypto = crypto)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            null
        }
    }
    Window(
        onCloseRequest = {
            data?.close()
            exitApplication()
        },
        title = APP_NAME,
    ) {
        val scope = rememberCoroutineScope()
        val model = remember {
            // After a wipe the process ends: the open database and key are the old ones.
            val reset = StorageReset {
                data?.close()
                wipeDesktopData()
                exitApplication()
            }
            if (data != null) {
                AppModel(
                    scope = scope,
                    channel = SecureChannel(crypto, data.sessionStore, data.openedMessageStore, Argon2Params()),
                    book = data.contactBook,
                    lockStore = data.lockStore,
                    settingsStore = data.settingsStore,
                    lock = PasswordLock(crypto),
                    scanner = ManualEntryScanner(),
                    clipboard = DesktopClipboard(),
                    reset = reset,
                )
            } else {
                AppModel(
                    scope = scope,
                    channel = SecureChannel(crypto, UnavailableStorage, UnavailableStorage, Argon2Params()),
                    book = InMemoryContactBook(),
                    lockStore = InMemoryLockStore(),
                    settingsStore = InMemorySettingsStore(),
                    lock = PasswordLock(crypto),
                    scanner = ManualEntryScanner(),
                    clipboard = DesktopClipboard(),
                    reset = reset,
                    startupFault = true,
                )
            }
        }
        LaunchedEffect(data) { runCatching { data?.purgeExpired() } }
        App(model)
    }
}
