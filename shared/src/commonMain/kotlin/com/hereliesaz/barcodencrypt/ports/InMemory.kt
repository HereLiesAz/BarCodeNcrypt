package com.hereliesaz.barcodencrypt.ports

import com.hereliesaz.barcodencrypt.crypto.LockRecord
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Memory-only implementations of the ports. They back the desktop dev entry point until the data
 * layer is wired in, and they are what the tests run against. Nothing here survives a restart.
 */
class InMemoryContactBook : ContactBook {
    private val contactList = MutableStateFlow<List<Contact>>(emptyList())
    private val pairingList = MutableStateFlow<List<StoredPairing>>(emptyList())
    private var counter = 0

    override fun contacts(): Flow<List<Contact>> = contactList
    override fun pairings(): Flow<List<StoredPairing>> = pairingList

    override suspend fun addContact(name: String): Contact {
        val contact = Contact("c${++counter}", name)
        contactList.value = contactList.value + contact
        return contact
    }

    override suspend fun renameContact(id: String, name: String) {
        contactList.value = contactList.value.map { if (it.id == id) it.copy(name = name) else it }
    }

    override suspend fun removeContact(id: String): RemovedContact? {
        val contact = contactList.value.firstOrNull { it.id == id } ?: return null
        val owned = pairingList.value.filter { it.contactId == id }
        contactList.value = contactList.value.filterNot { it.id == id }
        pairingList.value = pairingList.value.filterNot { it.contactId == id }
        return RemovedContact(contact, owned)
    }

    override suspend fun restoreContact(removed: RemovedContact) {
        if (contactList.value.none { it.id == removed.contact.id }) {
            contactList.value = contactList.value + removed.contact
        }
        val known = pairingList.value.map { it.id }.toSet()
        pairingList.value = pairingList.value + removed.pairings.filter { it.id !in known }
    }

    override suspend fun addPairing(contactId: String, barcodeValue: String, password: String?): StoredPairing {
        val pairing = StoredPairing("p${++counter}", contactId, barcodeValue, password)
        pairingList.value = pairingList.value + pairing
        return pairing
    }

    override suspend fun removePairing(id: String): StoredPairing? {
        val pairing = pairingList.value.firstOrNull { it.id == id } ?: return null
        pairingList.value = pairingList.value.filterNot { it.id == id }
        return pairing
    }

    override suspend fun restorePairing(pairing: StoredPairing) {
        if (pairingList.value.none { it.id == pairing.id }) pairingList.value = pairingList.value + pairing
    }

    override suspend fun rememberPassword(pairingId: String, password: String) {
        pairingList.value = pairingList.value.map { if (it.id == pairingId) it.copy(password = password) else it }
    }

    override fun forgetPasswords() {
        pairingList.value = pairingList.value.map { if (it.password != null) it.copy(password = null) else it }
    }
}

class InMemoryLockStore(var record: LockRecord? = null) : LockStore {
    override suspend fun load(): LockRecord? = record

    override suspend fun save(record: LockRecord) {
        this.record = record
    }

    override suspend fun clear() {
        record = null
    }
}

class InMemorySettingsStore(var settings: AppSettings = AppSettings()) : AppSettingsStore {
    override suspend fun load(): AppSettings = settings

    override suspend fun save(settings: AppSettings) {
        this.settings = settings
    }
}

/** Keeps what was copied, for tests and for platforms that have not wired a real clipboard. */
class InMemoryClipboard : Clipboard {
    var text: String? = null
        private set

    /** True when the current text was put there by [copySensitive]. */
    var sensitive: Boolean = false
        private set

    override suspend fun copy(text: String) {
        this.text = text
        sensitive = false
    }

    override suspend fun copySensitive(text: String) {
        this.text = text
        sensitive = true
    }

    override fun clearSensitive() {
        if (sensitive) {
            text = null
            sensitive = false
        }
    }
}
