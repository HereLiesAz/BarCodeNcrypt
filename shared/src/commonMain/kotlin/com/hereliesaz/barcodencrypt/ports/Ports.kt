package com.hereliesaz.barcodencrypt.ports

import androidx.compose.runtime.Composable
import com.hereliesaz.barcodencrypt.crypto.LockRecord
import com.hereliesaz.barcodencrypt.crypto.Pairing
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

/*
 * The small interfaces the UI layer depends on. The data layer (phase 4) and each platform
 * implement them; nothing in `state` or `ui` reaches past them.
 */

/** Someone the person exchanges messages with. [id] is a local handle and never leaves the device. */
data class Contact(val id: String, val name: String)

/**
 * A barcode (and optional password) shared with one contact. These are secrets.
 *
 * [passwordRequired] says the key was made with a password. A store that never writes passwords
 * to disk returns [password] as null after a restart while this stays true; the app then asks for
 * the password again before it can use the key.
 */
data class StoredPairing(
    val id: String,
    val contactId: String,
    val barcodeValue: String,
    val password: String?,
    val passwordRequired: Boolean = password != null,
) {
    fun toPairing(): Pairing = Pairing(contactId, barcodeValue, password)

    // Secrets stay out of logs and test failure output.
    override fun toString(): String = "StoredPairing(id=$id, contactId=$contactId)"
}

/**
 * What deleting a contact took with it, so deleting can be undone. [unrestorable] counts keys that
 * could not be read when the contact was deleted: they are gone and an undo cannot bring them back.
 */
data class RemovedContact(val contact: Contact, val pairings: List<StoredPairing>, val unrestorable: Int = 0)

interface ContactBook {
    fun contacts(): Flow<List<Contact>>
    fun pairings(): Flow<List<StoredPairing>>

    /** How many stored keys cannot be read (and so are missing from [pairings]). */
    fun unreadableKeys(): Flow<Int> = flowOf(0)

    suspend fun addContact(name: String): Contact
    suspend fun renameContact(id: String, name: String)

    /** Removes the contact and its pairings; null when there is no such contact. */
    suspend fun removeContact(id: String): RemovedContact?
    suspend fun restoreContact(removed: RemovedContact)

    suspend fun addPairing(contactId: String, barcodeValue: String, password: String?): StoredPairing
    suspend fun removePairing(id: String): StoredPairing?
    suspend fun restorePairing(pairing: StoredPairing)

    /**
     * Keeps a key's password for this unlocked session. Stores that persist nothing secret call
     * this to hold it in memory only; the default does nothing.
     */
    suspend fun rememberPassword(pairingId: String, password: String) {
    }

    /** Drops every password held in memory. Called when the app locks. */
    fun forgetPasswords() {
    }
}

/**
 * Erases everything the app stored (database, sealed files, key). It cannot be undone, and it is
 * only ever offered when the stored data was found unreadable and the person typed the
 * confirmation. After it the process must start afresh; a platform may end the process itself.
 */
fun interface StorageReset {
    suspend fun wipe()
}

/** Where the local lock's salted hash lives. */
interface LockStore {
    suspend fun load(): LockRecord?
    suspend fun save(record: LockRecord)
    suspend fun clear()
}

enum class TtlChoice(val label: String, val ms: Long?) {
    Forever("No expiry", null),
    Hour("1 hour", 3_600_000L),
    Day("1 day", 86_400_000L),
    Week("7 days", 604_800_000L),
}

enum class OpensChoice(val label: String, val count: Int?) {
    Unlimited("Unlimited", null),
    Once("Once", 1),
    Three("3 times", 3),
    Ten("10 times", 10),
}

/**
 * How long the session stays unlocked after the app leaves the foreground. [Off] (the default)
 * locks as soon as it leaves. The longest window is [Fifteen]; there is no larger value, and a
 * stored value that is not one of these reads as [Off], never as a longer one.
 */
enum class UnlockTimeout(val label: String, val minutes: Int) {
    Off("Off", 0),
    One("1 minute", 1),
    Five("5 minutes", 5),
    Fifteen("15 minutes", 15),
    ;

    val windowMs: Long get() = minutes * 60_000L
}

/**
 * A clock that only moves forward and ignores the wall clock, so setting the date or time cannot
 * shorten or lengthen an unlock window. Millisecond readings are only meaningful as differences.
 * Android reads `SystemClock.elapsedRealtime` (which keeps counting in deep sleep); the default
 * here is the platform's monotonic time source.
 */
fun interface MonotonicClock {
    fun nowMillis(): Long

    companion object {
        val System: MonotonicClock = run {
            val origin = TimeSource.Monotonic.markNow()
            MonotonicClock { origin.elapsedNow().inWholeMilliseconds }
        }
    }
}

/** Runs something once after a delay. [after] returns the function that cancels it. */
fun interface DeadlineTimer {
    fun after(delayMs: Long, action: () -> Unit): () -> Unit

    companion object {
        /** Never fires; the lazy check on every read of the session phase still applies. */
        val None: DeadlineTimer = DeadlineTimer { _, _ -> { } }
    }
}

/** A [DeadlineTimer] on a coroutine scope. */
class ScopeTimer(private val scope: CoroutineScope) : DeadlineTimer {
    override fun after(delayMs: Long, action: () -> Unit): () -> Unit {
        val job = scope.launch {
            delay(delayMs)
            action()
        }
        return { job.cancel() }
    }
}

data class AppSettings(
    val onboarded: Boolean = false,
    val ttl: TtlChoice = TtlChoice.Forever,
    val opens: OpensChoice = OpensChoice.Unlimited,
    val reduceMotion: Boolean = false,
    val unlockTimeout: UnlockTimeout = UnlockTimeout.Off,
    /** On-screen decrypting: each source is its own opt-in, all off until the person turns one on. */
    val overlayEnabled: Boolean = false,
    val assistantEnabled: Boolean = false,
    val notificationsEnabled: Boolean = false,
)

interface AppSettingsStore {
    suspend fun load(): AppSettings
    suspend fun save(settings: AppSettings)
}

interface Clipboard {
    suspend fun copy(text: String)

    /**
     * Copies decrypted text. A platform that can, clears it again after a short while (only if it
     * is still what is on the clipboard) and in [clearSensitive]. Defaults to a plain [copy].
     */
    suspend fun copySensitive(text: String) = copy(text)

    /** Removes what [copySensitive] put on the clipboard, if it is still there. */
    fun clearSensitive() {
    }
}

sealed interface ScanResult {
    data class Scanned(val value: String) : ScanResult {
        override fun toString(): String = "Scanned"
    }

    /** The person backed out. */
    data object Cancelled : ScanResult

    /** The platform refused access to the camera. */
    data object PermissionDenied : ScanResult

    /** There is nothing to scan with. */
    data object Unavailable : ScanResult
}

/**
 * The platform seam for reading a barcode. Android implements it with the camera; desktop with
 * [com.hereliesaz.barcodencrypt.ui.ManualEntryScanner].
 */
interface BarcodeScanner {
    /** Suspends until a value is read or the attempt ends. Cancelling the caller ends the attempt. */
    suspend fun scan(): ScanResult

    /** Anything the scanner needs on screen (a camera preview, a prompt). Drawn above the app. */
    @Composable
    fun Surface() {
    }
}
