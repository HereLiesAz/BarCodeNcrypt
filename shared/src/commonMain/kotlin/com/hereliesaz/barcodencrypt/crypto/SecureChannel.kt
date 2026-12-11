package com.hereliesaz.barcodencrypt.crypto

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * What two people share: the value of a barcode (or any secret they both hold) and an optional
 * password. [contactId] is only a local handle for the other person; it never leaves the device.
 */
class Pairing(val contactId: String, val barcodeValue: String, val password: String? = null) {
    init {
        require(barcodeValue.isNotEmpty()) { "barcode value must not be empty" }
    }
}

/** Derives the key both peers hold for one session. */
class SessionKeys(private val crypto: CryptoProvider, private val params: Argon2Params = Argon2Params()) {
    /**
     * Argon2id over the barcode and password (each length-prefixed, so no pair of inputs can
     * collide by shifting a byte between them), salted with the session id, then HKDF'd into
     * the ratchet's starting key.
     */
    fun derive(pairing: Pairing, sessionId: ByteArray): ByteArray {
        val barcode = pairing.barcodeValue.encodeToByteArray()
        val password = pairing.password?.encodeToByteArray() ?: ByteArray(0)
        val material = ByteWriter().u32(barcode.size).bytes(barcode).u32(password.size).bytes(password).toByteArray()
        val stretched = crypto.argon2id(material, sessionId, params)
        return crypto.hkdfSha256(stretched, ByteArray(0), "BCE1/session-key".encodeToByteArray(), 32)
    }
}

/** One stored session. [state] is a [StateCodec] blob. */
class StoredSession(val sessionId: ByteArray, val state: ByteArray, val updatedAtMs: Long)

/** Persistence for ratchet state. Implementations must make [save] durable before returning. */
interface SessionStore {
    suspend fun sessions(contactId: String): List<StoredSession>
    suspend fun save(contactId: String, session: StoredSession)
}

/** A message that has been opened once and is kept so it can be shown again until it expires. */
class OpenedMessage(
    val plaintext: ByteArray,
    val opens: Int,
    val openCountMax: Int?,
    val expiresAtMs: Long?,
)

/** A decrypted message cannot be decrypted again (its key is gone), so re-opening needs a copy. */
interface OpenedMessageStore {
    suspend fun get(messageId: ByteArray): OpenedMessage?
    suspend fun put(messageId: ByteArray, message: OpenedMessage)
    suspend fun delete(messageId: ByteArray)
}

sealed interface OpenResult {
    class Opened(val contactId: String, val text: String, val opensRemaining: Int?) : OpenResult

    /** The text is not a BarCodeNcrypt message. */
    data object NotAMessage : OpenResult

    /** Past its time limit. */
    data object Expired : OpenResult

    /** Opened as many times as its sender allowed. */
    data object Exhausted : OpenResult

    /** No supplied pairing could open it: wrong barcode, wrong password, or tampered. */
    data object NoMatch : OpenResult
}

/**
 * The one entry point the UI and services use. It owns session selection, key derivation,
 * persistence, and the time and open-count limits.
 *
 * All operations run under one mutex. Ratchet state is read, advanced and saved as a unit; two
 * overlapping calls would otherwise both start from the same state and reuse a message key.
 */
class SecureChannel(
    private val crypto: CryptoProvider,
    private val sessions: SessionStore,
    private val opened: OpenedMessageStore,
    argon2: Argon2Params = Argon2Params(),
) {
    private val ratchet = Ratchet(crypto)
    private val keys = SessionKeys(crypto, argon2)
    private val lock = Mutex()

    suspend fun seal(pairing: Pairing, text: String, limits: MessageLimits = MessageLimits()): String =
        lock.withLock {
            val stored = sessions.sessions(pairing.contactId)
                .mapNotNull { s -> runCatching { s to StateCodec.decode(s.state) }.getOrNull() }
                .filter { (_, state) -> state.canSend }
                .maxByOrNull { (s, _) -> s.updatedAtMs }
            val state = stored?.second ?: run {
                val sessionId = crypto.randomBytes(MessageHeader.SESSION_ID_SIZE)
                ratchet.initiate(sessionId, keys.derive(pairing, sessionId))
            }
            val (next, message) = ratchet.encrypt(state, text.encodeToByteArray(), limits)
            sessions.save(pairing.contactId, StoredSession(next.sessionId, StateCodec.encode(next), crypto.nowMillis()))
            Envelope.encode(message.headerBytes, message.sealed)
        }

    suspend fun open(token: String, candidates: List<Pairing>): OpenResult = lock.withLock {
        val parsed = Envelope.parse(token) ?: return@withLock OpenResult.NotAMessage
        val header = parsed.header
        val now = crypto.nowMillis()
        val messageId = messageId(header)

        opened.get(messageId)?.let { return@withLock reopen(messageId, it, candidates, now) }

        if (header.ttlMs != null && now - header.timestampMs > header.ttlMs) return@withLock OpenResult.Expired

        for (pairing in candidates) {
            val known = sessions.sessions(pairing.contactId).firstOrNull { it.sessionId.contentEquals(header.sessionId) }
            val start = if (known != null) {
                runCatching { StateCodec.decode(known.state) }.getOrNull() ?: continue
            } else {
                ratchet.respond(header.sessionId, keys.derive(pairing, header.sessionId))
            }
            val (next, plain) = ratchet.decrypt(start, parsed) ?: continue
            sessions.save(pairing.contactId, StoredSession(next.sessionId, StateCodec.encode(next), now))
            val expires = header.ttlMs?.let { header.timestampMs + it }
            opened.put(messageId, OpenedMessage(plain, 1, header.openCountMax, expires))
            return@withLock OpenResult.Opened(pairing.contactId, plain.decodeToString(), remaining(header.openCountMax, 1))
        }
        OpenResult.NoMatch
    }

    private suspend fun reopen(id: ByteArray, entry: OpenedMessage, candidates: List<Pairing>, now: Long): OpenResult {
        if (entry.expiresAtMs != null && now > entry.expiresAtMs) {
            opened.delete(id)
            return OpenResult.Expired
        }
        if (entry.openCountMax != null && entry.opens >= entry.openCountMax) {
            opened.delete(id)
            return OpenResult.Exhausted
        }
        val count = entry.opens + 1
        opened.put(id, OpenedMessage(entry.plaintext, count, entry.openCountMax, entry.expiresAtMs))
        val contact = candidates.firstOrNull()?.contactId.orEmpty()
        return OpenResult.Opened(contact, entry.plaintext.decodeToString(), remaining(entry.openCountMax, count))
    }

    private fun remaining(max: Int?, opens: Int): Int? = max?.let { it - opens }

    private fun messageId(h: MessageHeader): ByteArray {
        val w = ByteWriter().bytes(h.sessionId).bytes(h.dhPublic).u32(h.messageNumber)
        return crypto.sha256(w.toByteArray()).copyOfRange(0, 16)
    }
}
