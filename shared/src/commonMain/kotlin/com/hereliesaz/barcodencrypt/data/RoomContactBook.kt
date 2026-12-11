package com.hereliesaz.barcodencrypt.data

import com.hereliesaz.barcodencrypt.ports.ContactBook
import com.hereliesaz.barcodencrypt.ports.RemovedContact
import com.hereliesaz.barcodencrypt.ports.StoredPairing
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import com.hereliesaz.barcodencrypt.ports.Contact as PortContact

/**
 * [ContactBook] over the Room repositories, so contacts and keys survive a restart.
 *
 * Barcode values are sealed by [BarcodeRepository]. Key passwords are never written anywhere:
 * they are held in [passwords], in memory, for the unlocked session, and dropped by
 * [forgetPasswords]. Whether a key was made with a password is recorded in the barcode's
 * (non-secret) label, so after a restart the app knows to ask for it again.
 *
 * Ids: a contact keeps its own id; a pairing's id is its barcode row id as text.
 *
 * Undo: [removeContact] and [removePairing] remember the rows they deleted (their creation times
 * and key types) in memory, so a restore puts back the same ids in the same order. A contact's
 * ratchet sessions are not restorable; they start afresh on the next message.
 */
class RoomContactBook(
    private val contacts: ContactRepository,
    private val barcodes: BarcodeRepository,
) : ContactBook {
    private val passwords = MutableStateFlow<Map<String, String>>(emptyMap())

    private val removedContacts = HashMap<String, Contact>()
    private val removedBarcodes = HashMap<String, BarcodeInfo>()

    override fun contacts(): Flow<List<PortContact>> =
        contacts.observeAll().map { rows -> rows.map { PortContact(it.id, it.name) } }

    override fun pairings(): Flow<List<StoredPairing>> =
        combine(barcodes.observeAllRevealed(), passwords) { rows, held -> rows.map { it.toPairing(held) } }

    override suspend fun addContact(name: String): PortContact {
        val created = contacts.create(name)
        return PortContact(created.id, created.name)
    }

    override suspend fun renameContact(id: String, name: String) {
        contacts.rename(id, name)
    }

    override suspend fun removeContact(id: String): RemovedContact? {
        val row = contacts.get(id) ?: return null
        val held = passwords.value
        val owned = barcodes.forContact(id).mapNotNull { info ->
            val value = barcodes.reveal(info.id) ?: return@mapNotNull null
            removedBarcodes[info.id.toString()] = info
            RevealedBarcode(info, value).toPairing(held)
        }
        removedContacts[id] = row
        contacts.delete(id)
        passwords.value = held - owned.map { it.id }.toSet()
        return RemovedContact(PortContact(row.id, row.name), owned)
    }

    override suspend fun restoreContact(removed: RemovedContact) {
        val id = removed.contact.id
        val row = removedContacts.remove(id) ?: Contact(id, removed.contact.name, 0L)
        contacts.restore(row)
        removed.pairings.forEach { restorePairing(it) }
    }

    override suspend fun addPairing(contactId: String, barcodeValue: String, password: String?): StoredPairing {
        val label = if (password != null) LABEL_PASSWORD else LABEL_PLAIN
        val info = barcodes.add(contactId, label, barcodeValue)
        val id = info.id.toString()
        if (password != null) passwords.value = passwords.value + (id to password)
        return StoredPairing(id, contactId, barcodeValue, password, passwordRequired = password != null)
    }

    override suspend fun removePairing(id: String): StoredPairing? {
        val key = id.toLongOrNull() ?: return null
        val info = barcodes.info(key) ?: return null
        val value = barcodes.reveal(key) ?: return null
        val pairing = RevealedBarcode(info, value).toPairing(passwords.value)
        removedBarcodes[id] = info
        barcodes.delete(key)
        passwords.value = passwords.value - id
        return pairing
    }

    override suspend fun restorePairing(pairing: StoredPairing) {
        val key = pairing.id.toLongOrNull() ?: return
        val info = removedBarcodes.remove(pairing.id)
            ?: BarcodeInfo(
                id = key,
                contactId = pairing.contactId,
                label = if (pairing.passwordRequired) LABEL_PASSWORD else LABEL_PLAIN,
                keyType = KeyType.CUSTOM,
                createdAt = Long.MAX_VALUE, // unknown: sorts as the newest, which is what a late restore means
            )
        if (barcodes.restore(info, pairing.barcodeValue)) {
            pairing.password?.let { passwords.value = passwords.value + (pairing.id to it) }
        }
    }

    override suspend fun rememberPassword(pairingId: String, password: String) {
        passwords.value = passwords.value + (pairingId to password)
    }

    override fun forgetPasswords() {
        passwords.value = emptyMap()
    }

    private fun RevealedBarcode.toPairing(held: Map<String, String>): StoredPairing {
        val id = info.id.toString()
        return StoredPairing(id, info.contactId, value, held[id], passwordRequired = info.label == LABEL_PASSWORD)
    }

    companion object {
        /** Stored in the barcode's label to say a password goes with it. The password itself is not stored. */
        const val LABEL_PASSWORD = "password"
        const val LABEL_PLAIN = ""
    }
}
