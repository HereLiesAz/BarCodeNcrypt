package com.hereliesaz.barcodencrypt.crypto

/** Real primitives, a clock the test controls. */
class TestCrypto(var now: Long = 1_700_000_000_000L) : JvmCryptoProvider() {
    override fun nowMillis(): Long = now
}

/** Cheap enough that a test run is not dominated by key stretching. */
val FastArgon2 = Argon2Params(iterations = 1, memoryKiB = 64, parallelism = 1, length = 32)

class MemorySessionStore : SessionStore {
    private val byContact = HashMap<String, MutableMap<String, StoredSession>>()

    override suspend fun sessions(contactId: String): List<StoredSession> =
        byContact[contactId]?.values?.toList().orEmpty()

    override suspend fun save(contactId: String, session: StoredSession) {
        byContact.getOrPut(contactId) { HashMap() }[hex(session.sessionId)] = session
    }

    fun count(contactId: String): Int = byContact[contactId]?.size ?: 0
}

class MemoryOpenedStore : OpenedMessageStore {
    private val items = HashMap<String, OpenedMessage>()

    override suspend fun get(messageId: ByteArray): OpenedMessage? = items[hex(messageId)]

    override suspend fun put(messageId: ByteArray, message: OpenedMessage) {
        items[hex(messageId)] = message
    }

    override suspend fun delete(messageId: ByteArray) {
        items.remove(hex(messageId))
    }

    val size: Int get() = items.size
}

fun hex(b: ByteArray): String = b.joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }

/** A device: its own stores, the same primitives and clock as the peer unless given otherwise. */
class Device(crypto: TestCrypto) {
    val sessions = MemorySessionStore()
    val opened = MemoryOpenedStore()
    val channel = SecureChannel(crypto, sessions, opened, FastArgon2)
}
