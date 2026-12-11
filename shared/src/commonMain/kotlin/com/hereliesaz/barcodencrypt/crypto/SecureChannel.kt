package com.hereliesaz.barcodencrypt.crypto

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * What two people share: the value of a barcode (or any text they both hold) and an optional
 * password. [contactId] is only a local handle for the other person; it never leaves the device.
 *
 * Strength note: the barcode may be guessable and the password is optional. A captured message
 * carries the salt and a verifier, so an attacker can test guesses offline at Argon2 speed.
 * Callers that care should require a password.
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
     * the ratchet's starting key. Text is encoded as UTF-8 exactly as given; both devices must
     * enter it the same way (no Unicode normalisation is applied).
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

/** A stored blob could not be read. Distinct from a wrong password: the data is damaged. */
class StorageCorruptException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Persistence for ratchet state. Implementations must make [save] durable before returning. */
interface SessionStore {
    suspend fun sessions(contactId: String): List<StoredSession>
    suspend fun save(contactId: String, session: StoredSession)
}

/**
 * A message that has been opened and is kept so it can be shown again until its limits run out.
 * An entry with empty [plaintext] and `opens == openCountMax` is a tombstone: the message was
 * opened as often as allowed and its text is gone.
 *
 * [proof] is a hash of the exact token that produced the entry, so a re-open must present the
 * same token; a forged copy of the header with other ciphertext does not match.
 */
class OpenedMessage(
    val plaintext: ByteArray,
    val opens: Int,
    val openCountMax: Int?,
    val expiresAtMs: Long?,
    val contactId: String,
    val proof: ByteArray,
)

/**
 * A decrypted message cannot be decrypted again (its key is gone), so re-opening needs a copy.
 * The limits are advisory: they bind an honest client, not someone who can read this store.
 * Implementations should encrypt [OpenedMessage.plaintext] at rest.
 */
interface OpenedMessageStore {
    suspend fun get(messageId: ByteArray): OpenedMessage?
    suspend fun put(messageId: ByteArray, message: OpenedMessage)
    suspend fun delete(messageId: ByteArray)

    /** Removes every entry whose expiry is before [nowMs]. */
    suspend fun purgeExpired(nowMs: Long)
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
 * Use exactly one instance per [SessionStore] in the process. All operations run under this
 * instance's mutex, so ratchet state is read, advanced and saved as a unit; two instances over
 * one store (or two processes) would each start from the same state and reuse a message key,
 * and the store has no way to detect that.
 *
 * Cost control: Argon2 runs only when a message names a session this device has not seen, once
 * per candidate pairing, and a failed derivation for the same session and pairing is remembered
 * so repeated or forged tokens cannot make the device redo it.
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
    private val failedDerivations = LinkedHashSet<String>()

    /** @throws StorageCorruptException when a stored session cannot be decoded. */
    suspend fun seal(pairing: Pairing, text: String, limits: MessageLimits = MessageLimits()): String =
        lock.withLock {
            val newest = loadSessions(pairing.contactId)
                .filter { (_, state) -> state.canSend }
                .maxByOrNull { (stored, _) -> stored.updatedAtMs }
            val state = newest?.second ?: run {
                val sessionId = crypto.randomBytes(MessageHeader.SESSION_ID_SIZE)
                ratchet.initiate(sessionId, keys.derive(pairing, sessionId))
            }
            val (next, message) = ratchet.encrypt(state, text.encodeToByteArray(), limits)
            sessions.save(pairing.contactId, StoredSession(next.sessionId, StateCodec.encode(next), crypto.nowMillis()))
            Envelope.encode(message.headerBytes, message.sealed)
        }

    /** @throws StorageCorruptException when a stored session cannot be decoded. */
    suspend fun open(token: String, candidates: List<Pairing>): OpenResult = lock.withLock {
        val parsed = Envelope.parse(token) ?: return@withLock OpenResult.NotAMessage
        val header = parsed.header
        val now = crypto.nowMillis()
        val messageId = messageId(header)
        val proof = crypto.sha256(concat(parsed.headerBytes, parsed.sealed))

        opened.get(messageId)?.let { return@withLock reopen(messageId, it, proof, now) }

        if (header.ttlMs != null && now > saturatingAdd(header.timestampMs, header.ttlMs)) {
            return@withLock OpenResult.Expired
        }

        // A session this device already holds belongs to exactly one contact: try it, and only it.
        for (pairing in candidates) {
            val known = loadSessions(pairing.contactId).firstOrNull { (s, _) -> s.sessionId.contentEquals(header.sessionId) }
                ?: continue
            val result = ratchet.decrypt(known.second, parsed)
                ?: return@withLock OpenResult.NoMatch
            return@withLock finish(pairing.contactId, result.first, result.second, parsed, messageId, proof, now)
        }

        // Unknown session: the sender started it. Derive per pairing, remembering failures.
        for (pairing in candidates) {
            val memo = failureKey(pairing, header.sessionId)
            if (memo in failedDerivations) continue
            val start = ratchet.respond(header.sessionId, keys.derive(pairing, header.sessionId))
            val result = ratchet.decrypt(start, parsed)
            if (result == null) {
                rememberFailure(memo)
                continue
            }
            return@withLock finish(pairing.contactId, result.first, result.second, parsed, messageId, proof, now)
        }
        OpenResult.NoMatch
    }

    private suspend fun finish(
        contactId: String,
        next: RatchetState,
        plain: ByteArray,
        parsed: ParsedEnvelope,
        messageId: ByteArray,
        proof: ByteArray,
        now: Long,
    ): OpenResult {
        val header = parsed.header
        val expires = header.ttlMs?.let { saturatingAdd(header.timestampMs, it) }
        val max = header.openCountMax
        val spent = max != null && max <= 1
        // Cache first: if the process dies between the two writes the state is unchanged and the
        // same token can be opened again, whereas the reverse order would lose the message.
        opened.put(messageId, OpenedMessage(if (spent) ByteArray(0) else plain, 1, max, expires, contactId, proof))
        sessions.save(contactId, StoredSession(next.sessionId, StateCodec.encode(next), now))
        return OpenResult.Opened(contactId, plain.decodeToString(), remaining(max, 1))
    }

    private suspend fun reopen(id: ByteArray, entry: OpenedMessage, proof: ByteArray, now: Long): OpenResult {
        if (!constantTimeEquals(entry.proof, proof)) return OpenResult.NoMatch
        if (entry.expiresAtMs != null && now > entry.expiresAtMs) {
            opened.delete(id)
            return OpenResult.Expired
        }
        val max = entry.openCountMax
        if (max != null && entry.opens >= max) return OpenResult.Exhausted
        val count = entry.opens + 1
        val spent = max != null && count >= max
        val kept = if (spent) ByteArray(0) else entry.plaintext
        opened.put(id, OpenedMessage(kept, count, max, entry.expiresAtMs, entry.contactId, entry.proof))
        return OpenResult.Opened(entry.contactId, entry.plaintext.decodeToString(), remaining(max, count))
    }

    /** Removes expired cached messages; call occasionally (for example at app start). */
    suspend fun purgeExpired() = lock.withLock { opened.purgeExpired(crypto.nowMillis()) }

    private suspend fun loadSessions(contactId: String): List<Pair<StoredSession, RatchetState>> =
        sessions.sessions(contactId).map { stored ->
            val state = try {
                StateCodec.decode(stored.state)
            } catch (e: WireException) {
                throw StorageCorruptException("stored session for contact is unreadable", e)
            }
            stored to state
        }

    private fun failureKey(pairing: Pairing, sessionId: ByteArray): String {
        val w = ByteWriter().bytes(sessionId)
        for (part in listOf(pairing.contactId, pairing.barcodeValue, pairing.password.orEmpty())) {
            val bytes = part.encodeToByteArray()
            w.u32(bytes.size).bytes(bytes)
        }
        return crypto.sha256(w.toByteArray()).joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
    }

    private fun rememberFailure(key: String) {
        failedDerivations += key
        if (failedDerivations.size > MAX_FAILURE_MEMO) failedDerivations.remove(failedDerivations.first())
    }

    private fun remaining(max: Int?, opens: Int): Int? = max?.let { it - opens }

    private fun saturatingAdd(a: Long, b: Long): Long =
        if (b > 0 && a > Long.MAX_VALUE - b) Long.MAX_VALUE else a + b

    private fun messageId(h: MessageHeader): ByteArray {
        val w = ByteWriter().bytes(h.sessionId).bytes(h.dhPublic).u32(h.messageNumber)
        return crypto.sha256(w.toByteArray()).copyOfRange(0, 16)
    }

    private companion object {
        const val MAX_FAILURE_MEMO = 256
    }
}
