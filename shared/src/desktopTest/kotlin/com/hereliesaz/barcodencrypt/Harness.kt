package com.hereliesaz.barcodencrypt

import com.hereliesaz.barcodencrypt.crypto.Device
import com.hereliesaz.barcodencrypt.crypto.FastArgon2
import com.hereliesaz.barcodencrypt.crypto.PasswordLock
import com.hereliesaz.barcodencrypt.crypto.TestCrypto
import com.hereliesaz.barcodencrypt.ports.BarcodeScanner
import com.hereliesaz.barcodencrypt.ports.DeadlineTimer
import com.hereliesaz.barcodencrypt.ports.InMemoryClipboard
import com.hereliesaz.barcodencrypt.ports.InMemoryContactBook
import com.hereliesaz.barcodencrypt.ports.InMemoryLockStore
import com.hereliesaz.barcodencrypt.ports.InMemorySettingsStore
import com.hereliesaz.barcodencrypt.ports.MonotonicClock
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
    val clock: FakeMonotonicClock = FakeMonotonicClock(),
    val timer: FakeTimer = FakeTimer(),
    info: AppInfo = AppInfo.Dev,
    sources: com.hereliesaz.barcodencrypt.overlay.OnScreenSources = com.hereliesaz.barcodencrypt.overlay.OnScreenSources.None,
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
        clock = clock,
        timer = timer,
        info = info,
        sources = sources,
    )

    val scripted: ScriptedScanner get() = scanner as ScriptedScanner

    /** A contact holding one key, ready to write to or open from. */
    suspend fun contactWithKey(name: String, barcode: String, password: String? = null): String {
        val contact = book.addContact(name)
        book.addPairing(contact.id, barcode, password)
        return contact.id
    }
}

/** A monotonic clock the test moves by hand. It starts well after zero, like a real one. */
class FakeMonotonicClock(var now: Long = 1_000_000L) : MonotonicClock {
    override fun nowMillis(): Long = now

    fun advance(ms: Long) {
        now += ms
    }
}

/** Holds what was scheduled; the test decides when (and whether) it fires. */
class FakeTimer : DeadlineTimer {
    class Scheduled(val delayMs: Long, val action: () -> Unit) {
        var cancelled = false
    }

    val scheduled = ArrayList<Scheduled>()

    override fun after(delayMs: Long, action: () -> Unit): () -> Unit {
        val entry = Scheduled(delayMs, action)
        scheduled += entry
        return { entry.cancelled = true }
    }

    val live: List<Scheduled> get() = scheduled.filterNot { it.cancelled }

    /** Fires every timer that was not cancelled. */
    fun fireLive() = live.toList().forEach { it.action() }

    /** Fires everything, cancelled or not: what a queued callback that lost the race would do. */
    fun fireAll() = scheduled.toList().forEach { it.action() }
}
