package com.hereliesaz.barcodencrypt.ports

import androidx.compose.runtime.Composable
import com.hereliesaz.barcodencrypt.crypto.LockRecord
import com.hereliesaz.barcodencrypt.crypto.Pairing
import kotlinx.coroutines.flow.Flow

/*
 * The small interfaces the UI layer depends on. The data layer (phase 4) and each platform
 * implement them; nothing in `state` or `ui` reaches past them.
 */

/** Someone the person exchanges messages with. [id] is a local handle and never leaves the device. */
data class Contact(val id: String, val name: String)

/** A barcode (and optional password) shared with one contact. These are secrets. */
data class StoredPairing(
    val id: String,
    val contactId: String,
    val barcodeValue: String,
    val password: String?,
) {
    fun toPairing(): Pairing = Pairing(contactId, barcodeValue, password)

    // Secrets stay out of logs and test failure output.
    override fun toString(): String = "StoredPairing(id=$id, contactId=$contactId)"
}

/** What deleting a contact took with it, so deleting can be undone. */
data class RemovedContact(val contact: Contact, val pairings: List<StoredPairing>)

interface ContactBook {
    fun contacts(): Flow<List<Contact>>
    fun pairings(): Flow<List<StoredPairing>>

    suspend fun addContact(name: String): Contact
    suspend fun renameContact(id: String, name: String)

    /** Removes the contact and its pairings; null when there is no such contact. */
    suspend fun removeContact(id: String): RemovedContact?
    suspend fun restoreContact(removed: RemovedContact)

    suspend fun addPairing(contactId: String, barcodeValue: String, password: String?): StoredPairing
    suspend fun removePairing(id: String): StoredPairing?
    suspend fun restorePairing(pairing: StoredPairing)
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

data class AppSettings(
    val onboarded: Boolean = false,
    val ttl: TtlChoice = TtlChoice.Forever,
    val opens: OpensChoice = OpensChoice.Unlimited,
    val reduceMotion: Boolean = false,
)

interface AppSettingsStore {
    suspend fun load(): AppSettings
    suspend fun save(settings: AppSettings)
}

interface Clipboard {
    suspend fun copy(text: String)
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
