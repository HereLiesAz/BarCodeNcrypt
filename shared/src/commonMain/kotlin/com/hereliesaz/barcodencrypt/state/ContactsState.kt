package com.hereliesaz.barcodencrypt.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.hereliesaz.barcodencrypt.ports.BarcodeScanner
import com.hereliesaz.barcodencrypt.ports.Contact
import com.hereliesaz.barcodencrypt.ports.ContactBook
import com.hereliesaz.barcodencrypt.ports.RemovedContact
import com.hereliesaz.barcodencrypt.ports.ScanResult
import com.hereliesaz.barcodencrypt.ports.StoredPairing
import com.hereliesaz.conveyance.Outcome
import com.hereliesaz.conveyance.Refusal
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Contacts, the keys (barcode pairings) held for each, and the drafts being typed for them. */
class ContactsState(
    scope: CoroutineScope,
    private val book: ContactBook,
    private val scanner: BarcodeScanner,
) {
    var contacts by mutableStateOf(emptyList<Contact>())
        private set
    var pairings by mutableStateOf(emptyList<StoredPairing>())
        private set

    /** How many stored keys cannot be read and so are not listed. */
    var unreadableKeys by mutableStateOf(0)
        private set

    var newName by mutableStateOf("")
    var renameDraft by mutableStateOf("")

    var draftBarcode by mutableStateOf("")
        private set
    var draftPassword by mutableStateOf("")

    private val removedContacts = HashMap<String, RemovedContact>()
    private val removedPairings = HashMap<String, StoredPairing>()

    init {
        scope.launch { book.contacts().collect { contacts = it } }
        scope.launch { book.pairings().collect { pairings = it } }
        scope.launch { book.unreadableKeys().collect { unreadableKeys = it } }
    }

    fun contact(id: String): Contact? = contacts.firstOrNull { it.id == id }

    fun keysOf(contactId: String): List<StoredPairing> = pairings.filter { it.contactId == contactId }

    val newNameValid: Boolean get() = newName.isNotBlank()
    fun renameValid(id: String): Boolean {
        val current = contact(id) ?: return false
        return renameDraft.isNotBlank() && renameDraft.trim() != current.name
    }

    val hasDraftBarcode: Boolean get() = draftBarcode.isNotEmpty()
    val draftBarcodeLength: Int get() = draftBarcode.length

    /**
     * Drops what must not outlive an unlocked session: the undo snapshots of deleted contacts and
     * keys (they hold barcode values and passwords), the key drafts, and the passwords on the keys
     * held here. A deleted contact or key can no longer be restored after this.
     */
    fun scrub() {
        scrubDrafts()
        pairings = pairings.map { if (it.password != null) it.copy(password = null) else it }
    }

    /** Like [scrub] but keeps the key passwords held for this session (the unlock window). */
    fun scrubDrafts() {
        removedContacts.clear()
        removedPairings.clear()
        clearDraft()
    }

    fun clearDraft() {
        draftBarcode = ""
        draftPassword = ""
    }

    suspend fun addContact(): Outcome {
        if (!newNameValid) return Outcome.Failed(Refusal.Invalid)
        val added = book.addContact(newName.trim())
        contacts = contacts.filterNot { it.id == added.id } + added
        newName = ""
        return Outcome.Done
    }

    suspend fun rename(id: String): Outcome {
        if (!renameValid(id)) return Outcome.Failed(Refusal.Invalid)
        val name = renameDraft.trim()
        book.renameContact(id, name)
        contacts = contacts.map { if (it.id == id) it.copy(name = name) else it }
        return Outcome.Done
    }

    suspend fun deleteContact(id: String): Outcome {
        val removed = book.removeContact(id) ?: return Outcome.Failed(Refusal.Conflicted)
        removedContacts[id] = removed
        contacts = contacts.filterNot { it.id == id }
        pairings = pairings.filterNot { it.contactId == id }
        return Outcome.Done
    }

    suspend fun restoreContact(id: String): Outcome {
        val removed = removedContacts.remove(id) ?: return Outcome.Failed(Refusal.Expired)
        book.restoreContact(removed)
        if (contacts.none { it.id == id }) contacts = contacts + removed.contact
        pairings = pairings.filterNot { p -> removed.pairings.any { it.id == p.id } } + removed.pairings
        return Outcome.Done
    }

    suspend fun scanBarcode(): Outcome = when (val result = scanner.scan()) {
        is ScanResult.Scanned -> {
            draftBarcode = result.value
            Outcome.Done
        }
        else -> result.refusal()
    }

    suspend fun scanPassword(): Outcome = when (val result = scanner.scan()) {
        is ScanResult.Scanned -> {
            draftPassword = result.value
            Outcome.Done
        }
        else -> result.refusal()
    }

    suspend fun savePairing(contactId: String): Outcome {
        if (!hasDraftBarcode || contact(contactId) == null) return Outcome.Failed(Refusal.Invalid)
        val stored = book.addPairing(contactId, draftBarcode, draftPassword.ifEmpty { null })
        pairings = pairings.filterNot { it.id == stored.id } + stored
        clearDraft()
        return Outcome.Done
    }

    /** Holds a key's password for this unlocked session. It is never written to storage. */
    suspend fun rememberPassword(pairingId: String, password: String) {
        book.rememberPassword(pairingId, password)
        pairings = pairings.map { if (it.id == pairingId) it.copy(password = password) else it }
    }

    suspend fun deletePairing(id: String): Outcome {
        val removed = book.removePairing(id) ?: return Outcome.Failed(Refusal.Conflicted)
        removedPairings[id] = removed
        pairings = pairings.filterNot { it.id == id }
        return Outcome.Done
    }

    suspend fun restorePairing(id: String): Outcome {
        val removed = removedPairings.remove(id) ?: return Outcome.Failed(Refusal.Expired)
        book.restorePairing(removed)
        if (pairings.none { it.id == id }) pairings = pairings + removed
        return Outcome.Done
    }

    private fun ScanResult.refusal(): Outcome = when (this) {
        is ScanResult.Scanned -> Outcome.Done
        ScanResult.Cancelled -> Outcome.Failed(Refusal.Interrupted)
        ScanResult.PermissionDenied -> Outcome.Failed(Refusal.Denied)
        ScanResult.Unavailable -> Outcome.Failed(Refusal.Unreachable)
    }
}
