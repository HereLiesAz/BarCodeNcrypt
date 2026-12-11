package com.hereliesaz.barcodencrypt

import com.hereliesaz.barcodencrypt.crypto.OpenedMessage
import com.hereliesaz.barcodencrypt.crypto.OpenedMessageStore
import com.hereliesaz.barcodencrypt.crypto.SessionStore
import com.hereliesaz.barcodencrypt.crypto.StoredSession
import com.hereliesaz.barcodencrypt.ports.Clipboard
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection

/*
 * Memory-only crypto stores for the desktop dev entry point. The persistent ones belong to the
 * data layer; these exist so the app runs end to end before it is wired in.
 */

class DevSessionStore : SessionStore {
    private val byContact = HashMap<String, MutableMap<String, StoredSession>>()

    override suspend fun sessions(contactId: String): List<StoredSession> =
        byContact[contactId]?.values?.toList().orEmpty()

    override suspend fun save(contactId: String, session: StoredSession) {
        byContact.getOrPut(contactId) { HashMap() }[session.sessionId.joinToString("") { "%02x".format(it) }] = session
    }
}

class DevOpenedStore : OpenedMessageStore {
    private val items = HashMap<String, OpenedMessage>()

    private fun key(id: ByteArray) = id.joinToString("") { "%02x".format(it) }

    override suspend fun get(messageId: ByteArray): OpenedMessage? = items[key(messageId)]

    override suspend fun put(messageId: ByteArray, message: OpenedMessage) {
        items[key(messageId)] = message
    }

    override suspend fun delete(messageId: ByteArray) {
        items.remove(key(messageId))
    }

    override suspend fun purgeExpired(nowMs: Long) {
        items.entries.removeAll { (_, m) -> m.expiresAtMs != null && m.expiresAtMs < nowMs }
    }
}

/** The system clipboard, through AWT. */
class DesktopClipboard : Clipboard {
    override suspend fun copy(text: String) {
        Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
    }
}
