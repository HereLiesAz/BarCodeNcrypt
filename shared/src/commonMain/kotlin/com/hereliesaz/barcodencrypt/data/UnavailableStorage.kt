package com.hereliesaz.barcodencrypt.data

import com.hereliesaz.barcodencrypt.crypto.OpenedMessage
import com.hereliesaz.barcodencrypt.crypto.OpenedMessageStore
import com.hereliesaz.barcodencrypt.crypto.SessionStore
import com.hereliesaz.barcodencrypt.crypto.StorageCorruptException
import com.hereliesaz.barcodencrypt.crypto.StoredSession

/**
 * Stands in for storage that could not be opened at all, so the app can still build its model and
 * show the unreadable-storage screen. Every call reports corruption; none is reachable while the
 * session is in its unreadable phase.
 */
object UnavailableStorage : SessionStore, OpenedMessageStore {
    private fun unavailable(): Nothing = throw StorageCorruptException("stored data is unreadable")

    override suspend fun sessions(contactId: String): List<StoredSession> = unavailable()
    override suspend fun save(contactId: String, session: StoredSession) = unavailable()
    override suspend fun get(messageId: ByteArray): OpenedMessage? = unavailable()
    override suspend fun put(messageId: ByteArray, message: OpenedMessage) = unavailable()
    override suspend fun delete(messageId: ByteArray) = unavailable()
    override suspend fun purgeExpired(nowMs: Long) = unavailable()
}
