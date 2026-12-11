package com.hereliesaz.barcodencrypt.data

import com.hereliesaz.barcodencrypt.crypto.CryptoProvider
import com.hereliesaz.barcodencrypt.crypto.OpenedMessage
import com.hereliesaz.barcodencrypt.crypto.OpenedMessageStore
import com.hereliesaz.barcodencrypt.crypto.SessionStore
import com.hereliesaz.barcodencrypt.crypto.StorageCorruptException
import com.hereliesaz.barcodencrypt.crypto.StoredSession
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

data class Contact(val id: String, val name: String, val createdAt: Long)

/** A barcode without its value. The value is revealed on demand with [BarcodeRepository.reveal]. */
data class BarcodeInfo(
    val id: Long,
    val contactId: String,
    val label: String,
    val keyType: KeyType,
    val createdAt: Long,
)

/** A barcode and its value. The value is a secret: it stays out of [toString]. */
class RevealedBarcode(val info: BarcodeInfo, val value: String) {
    override fun toString(): String = "RevealedBarcode(${info.id})"
}

class ContactRepository(private val dao: ContactDao, private val crypto: CryptoProvider) {
    /** Creates a contact. [id] is the local handle SecureChannel uses; it never leaves the device. */
    suspend fun create(name: String, id: String = crypto.randomBytes(16).toHex()): Contact {
        require(name.isNotBlank()) { "name must not be blank" }
        val entity = ContactEntity(id, name.trim(), crypto.nowMillis())
        dao.insert(entity)
        return entity.toContact()
    }

    /**
     * Puts a deleted contact back with its original id and creation time, so an undo is exact.
     * Returns false when a contact with that id exists already. Its barcodes are restored separately
     * with [BarcodeRepository.restore]; its sessions are gone and start afresh.
     */
    suspend fun restore(contact: Contact): Boolean {
        if (dao.get(contact.id) != null) return false
        dao.insert(ContactEntity(contact.id, contact.name, contact.createdAt))
        return true
    }

    suspend fun rename(id: String, name: String): Boolean {
        require(name.isNotBlank()) { "name must not be blank" }
        return dao.rename(id, name.trim()) > 0
    }

    /** Deletes the contact and, by cascade, its barcodes and sessions. */
    suspend fun delete(id: String): Boolean = dao.delete(id) > 0

    suspend fun get(id: String): Contact? = dao.get(id)?.toContact()
    suspend fun all(): List<Contact> = dao.all().map { it.toContact() }
    fun observeAll(): Flow<List<Contact>> = dao.observeAll().map { list -> list.map { it.toContact() } }

    private fun ContactEntity.toContact() = Contact(id, name, createdAt)
}

/**
 * Barcodes are stored sealed and there is no searchable handle for them: they are only ever
 * looked up by contact. Passwords are never stored at all.
 */
class BarcodeRepository(
    private val dao: BarcodeDao,
    private val sealer: FieldSealer,
    private val crypto: CryptoProvider,
) {
    suspend fun add(contactId: String, label: String, value: String, keyType: KeyType = KeyType.CUSTOM): BarcodeInfo {
        require(value.isNotEmpty()) { "barcode value must not be empty" }
        val sealed = sealer.seal(value.encodeToByteArray(), valueAad(contactId))
        val createdAt = crypto.nowMillis()
        val id = dao.insert(BarcodeEntity(contactId = contactId, label = label, sealedValue = sealed, keyType = keyType, createdAt = createdAt))
        return BarcodeInfo(id, contactId, label, keyType, createdAt)
    }

    /**
     * Puts a deleted barcode back: same id, same creation time, sealed again under its contact.
     * Returns false when the id is taken or the contact no longer exists.
     */
    suspend fun restore(info: BarcodeInfo, value: String): Boolean {
        require(value.isNotEmpty()) { "barcode value must not be empty" }
        if (dao.get(info.id) != null) return false
        val sealed = sealer.seal(value.encodeToByteArray(), valueAad(info.contactId))
        return try {
            dao.insert(BarcodeEntity(info.id, info.contactId, info.label, sealed, info.keyType, info.createdAt))
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // The contact row is gone (foreign key); there is nothing to restore into.
            false
        }
    }

    suspend fun info(id: Long): BarcodeInfo? = dao.get(id)?.toInfo()

    suspend fun relabel(id: Long, label: String): Boolean = dao.relabel(id, label) > 0
    suspend fun delete(id: Long): Boolean = dao.delete(id) > 0

    suspend fun forContact(contactId: String): List<BarcodeInfo> = dao.forContact(contactId).map { it.toInfo() }

    fun observeForContact(contactId: String): Flow<List<BarcodeInfo>> =
        dao.observeForContact(contactId).map { list -> list.map { it.toInfo() } }

    /** The barcode value, or null when there is no such barcode. Throws if the stored value was tampered with. */
    suspend fun reveal(id: Long): String? {
        val row = dao.get(id) ?: return null
        return sealer.openOrThrow(row.sealedValue, valueAad(row.contactId)).decodeToString()
    }

    /** Every barcode value held for a contact, for building `Pairing`s. Rows that fail to open are skipped. */
    suspend fun valuesFor(contactId: String): List<String> =
        dao.forContact(contactId).mapNotNull { row ->
            sealer.open(row.sealedValue, valueAad(row.contactId))?.decodeToString()
        }

    /**
     * Every barcode with its value, oldest first, re-emitted on each change. Rows that fail to
     * open are left out rather than failing the stream.
     */
    fun observeAllRevealed(): Flow<List<RevealedBarcode>> = dao.observeAll().map { rows ->
        rows.mapNotNull { row ->
            sealer.open(row.sealedValue, valueAad(row.contactId))
                ?.let { RevealedBarcode(row.toInfo(), it.decodeToString()) }
        }
    }

    private fun BarcodeEntity.toInfo() = BarcodeInfo(id, contactId, label, keyType, createdAt)
    private fun valueAad(contactId: String) = aad("barcode", contactId)
}

/** [SessionStore] over Room. State blobs are sealed, bound to their contact and session id. */
class RoomSessionStore(private val dao: SessionDao, private val sealer: FieldSealer) : SessionStore {
    override suspend fun sessions(contactId: String): List<StoredSession> =
        dao.forContact(contactId).map { row ->
            // An unreadable row is reported, not hidden: skipping it would let the channel start a
            // fresh session and mask the damage.
            val state = sealer.open(row.sealedState, stateAad(contactId, row.sessionId))
                ?: throw StorageCorruptException("stored session failed authentication")
            StoredSession(row.sessionId, state, row.updatedAt)
        }

    override suspend fun save(contactId: String, session: StoredSession) {
        val sealed = sealer.seal(session.state, stateAad(contactId, session.sessionId))
        dao.put(SessionEntity(contactId = contactId, sessionId = session.sessionId, sealedState = sealed, updatedAt = session.updatedAtMs))
    }

    private fun stateAad(contactId: String, sessionId: ByteArray) = aad("session", contactId, sessionId.toHex())
}

/** [OpenedMessageStore] over Room, with expiry purging. Plaintext is sealed. */
class RoomOpenedMessageStore(
    private val dao: OpenedMessageDao,
    private val sealer: FieldSealer,
    private val crypto: CryptoProvider,
) : OpenedMessageStore {
    override suspend fun get(messageId: ByteArray): OpenedMessage? {
        val id = messageId.toHex()
        val row = dao.get(id) ?: return null
        val plain = sealer.open(row.sealedPlaintext, plaintextAad(id))
            ?: throw StorageCorruptException("stored opened message failed authentication")
        return OpenedMessage(plain, row.opens, row.openCountMax, row.expiresAt, row.contactId, row.proof)
    }

    override suspend fun put(messageId: ByteArray, message: OpenedMessage) {
        val id = messageId.toHex()
        val sealed = sealer.seal(message.plaintext, plaintextAad(id))
        dao.put(OpenedMessageEntity(id, sealed, message.opens, message.openCountMax, message.expiresAtMs, message.contactId, message.proof))
    }

    override suspend fun delete(messageId: ByteArray) {
        dao.delete(messageId.toHex())
    }

    override suspend fun purgeExpired(nowMs: Long) {
        dao.purgeExpired(nowMs)
    }

    /** As [purgeExpired] at the current time, returning how many entries were removed. */
    suspend fun purgeExpiredCount(nowMs: Long = crypto.nowMillis()): Int = dao.purgeExpired(nowMs)

    private fun plaintextAad(id: String) = aad("opened", id)
}
