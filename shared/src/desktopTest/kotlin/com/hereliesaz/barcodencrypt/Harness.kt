package com.hereliesaz.barcodencrypt

import com.hereliesaz.barcodencrypt.crypto.Device
import com.hereliesaz.barcodencrypt.crypto.FastArgon2
import com.hereliesaz.barcodencrypt.crypto.PasswordLock
import com.hereliesaz.barcodencrypt.crypto.TestCrypto
import com.hereliesaz.barcodencrypt.ports.BarcodeScanner
import com.hereliesaz.barcodencrypt.ports.InMemoryClipboard
import com.hereliesaz.barcodencrypt.ports.InMemoryContactBook
import com.hereliesaz.barcodencrypt.ports.InMemoryLockStore
import com.hereliesaz.barcodencrypt.ports.InMemorySettingsStore
import com.hereliesaz.barcodencrypt.ports.StorageReset
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers

/** One device's whole app, on in-memory stores and cheap key stretching. */
class Harness(
    scope: CoroutineScope,
    val crypto: TestCrypto = TestCrypto(),
    val scanner: BarcodeScanner = ScriptedScanner(),
    reset: StorageReset = StorageReset { },
    startupFault: Boolean = false,
) {
    val device = Device(crypto)
    val book = InMemoryContactBook()
    val lockStore = InMemoryLockStore()
    val settingsStore = InMemorySettingsStore()
    val clipboard = InMemoryClipboard()
    val model = AppModel(
        scope = scope,
        channel = device.channel,
        book = book,
        lockStore = lockStore,
        settingsStore = settingsStore,
        lock = PasswordLock(crypto, FastArgon2),
        scanner = scanner,
        clipboard = clipboard,
        cpu = Dispatchers.Unconfined,
        reset = reset,
        startupFault = startupFault,
    )

    val scripted: ScriptedScanner get() = scanner as ScriptedScanner

    /** A contact holding one key, ready to write to or open from. */
    suspend fun contactWithKey(name: String, barcode: String, password: String? = null): String {
        val contact = book.addContact(name)
        book.addPairing(contact.id, barcode, password)
        return contact.id
    }
}
