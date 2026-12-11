package com.hereliesaz.barcodencrypt.crypto

/** A message key held back because its message has not arrived yet. */
class SkippedKey(val dhPublic: ByteArray, val messageNumber: Int, val messageKey: ByteArray)

/**
 * One side of one session. Immutable: every operation returns a new state, and callers commit
 * it only after the operation succeeded, so a forged message can never advance a chain.
 */
class RatchetState(
    val sessionId: ByteArray,
    val dhSelf: DhKeyPair,
    /** The peer's latest ratchet public key; null on a responder that has not heard yet. */
    val dhRemote: ByteArray?,
    val rootKey: ByteArray,
    val sendChain: ByteArray?,
    val recvChain: ByteArray?,
    val sent: Int,
    val received: Int,
    val previousSent: Int,
    /** Oldest first, so the cap evicts from the front. */
    val skipped: List<SkippedKey>,
) {
    val canSend: Boolean get() = sendChain != null

    fun copy(
        dhSelf: DhKeyPair = this.dhSelf,
        dhRemote: ByteArray? = this.dhRemote,
        rootKey: ByteArray = this.rootKey,
        sendChain: ByteArray? = this.sendChain,
        recvChain: ByteArray? = this.recvChain,
        sent: Int = this.sent,
        received: Int = this.received,
        previousSent: Int = this.previousSent,
        skipped: List<SkippedKey> = this.skipped,
    ) = RatchetState(
        sessionId, dhSelf, dhRemote, rootKey, sendChain, recvChain, sent, received, previousSent, skipped,
    )
}

/** A sealed message, ready to be wrapped by [Envelope.encode]. */
class SealedMessage(val headerBytes: ByteArray, val sealed: ByteArray)

/** Optional limits a sender attaches to a message. */
data class MessageLimits(val ttlMs: Long? = null, val openCountMax: Int? = null)

/**
 * The Double Ratchet, keyed from a pre-shared secret.
 *
 * Both peers hold the same shared key for a session (derived from the barcode, the optional
 * password and the session id by [SessionKeys]). The responder's first ratchet key pair is
 * derived from that key, so the initiator can address the first message without any exchange.
 * After that the ratchet is the standard one: each reply carries a fresh X25519 public key,
 * and every message gets its own key from a symmetric chain.
 */
class Ratchet(private val crypto: CryptoProvider) {

    fun initiate(sessionId: ByteArray, sharedKey: ByteArray): RatchetState {
        val responderPublic = initialKeyPair(sharedKey).publicKey
        val self = crypto.x25519Generate()
        val (rootKey, sendChain) = kdfRoot(sharedKey, crypto.x25519Agree(self.privateKey, responderPublic))
        return RatchetState(
            sessionId, self, responderPublic, rootKey, sendChain, null, 0, 0, 0, emptyList(),
        )
    }

    fun respond(sessionId: ByteArray, sharedKey: ByteArray): RatchetState =
        RatchetState(sessionId, initialKeyPair(sharedKey), null, sharedKey, null, null, 0, 0, 0, emptyList())

    fun encrypt(
        state: RatchetState,
        plaintext: ByteArray,
        limits: MessageLimits = MessageLimits(),
    ): Pair<RatchetState, SealedMessage> {
        val chain = checkNotNull(state.sendChain) { "this session cannot send before it has received" }
        val (nextChain, messageKey) = kdfChain(chain)
        val header = MessageHeader(
            sessionId = state.sessionId,
            dhPublic = state.dhSelf.publicKey,
            previousChainLength = state.previousSent,
            messageNumber = state.sent,
            ttlMs = limits.ttlMs,
            openCountMax = limits.openCountMax,
            timestampMs = crypto.nowMillis(),
        )
        val headerBytes = header.encode()
        val sealed = crypto.aesGcmSeal(messageKey, plaintext, headerBytes)
        return state.copy(sendChain = nextChain, sent = state.sent + 1) to SealedMessage(headerBytes, sealed)
    }

    /**
     * Returns the new state and the plaintext, or null when the message does not authenticate,
     * is a replay, or lies beyond the skip window. The input state is never modified.
     */
    fun decrypt(state: RatchetState, parsed: ParsedEnvelope): Pair<RatchetState, ByteArray>? {
        val header = parsed.header
        if (!header.sessionId.contentEquals(state.sessionId)) return null

        val stashed = state.skipped.indexOfFirst {
            it.messageNumber == header.messageNumber && it.dhPublic.contentEquals(header.dhPublic)
        }
        if (stashed >= 0) {
            val plain = crypto.aesGcmOpen(state.skipped[stashed].messageKey, parsed.sealed, parsed.headerBytes)
                ?: return null
            val remaining = state.skipped.filterIndexed { i, _ -> i != stashed }
            return state.copy(skipped = remaining) to plain
        }

        var working = state
        val remote = working.dhRemote
        if (remote == null || !remote.contentEquals(header.dhPublic)) {
            working = skipTo(working, header.previousChainLength) ?: return null
            // A low-order public key makes the agreement throw; that is an unauthenticated token
            // being bad, not an error for the caller.
            working = try {
                stepRatchet(working, header.dhPublic)
            } catch (_: RuntimeException) {
                return null
            }
        }
        if (header.messageNumber < working.received) return null
        working = skipTo(working, header.messageNumber) ?: return null

        val chain = working.recvChain ?: return null
        val (nextChain, messageKey) = kdfChain(chain)
        val plain = crypto.aesGcmOpen(messageKey, parsed.sealed, parsed.headerBytes) ?: return null
        return working.copy(recvChain = nextChain, received = working.received + 1) to plain
    }

    /** Stashes the keys of every message in the current receiving chain below [target]. */
    private fun skipTo(state: RatchetState, target: Int): RatchetState? {
        if (target - state.received > MAX_SKIP) return null
        val chain = state.recvChain
        if (chain == null) return if (target > state.received) null else state
        val remote = state.dhRemote ?: return null
        var ck: ByteArray = chain
        var n = state.received
        val stash = state.skipped.toMutableList()
        while (n < target) {
            val (next, mk) = kdfChain(ck)
            stash += SkippedKey(remote, n, mk)
            ck = next
            n++
        }
        val capped = if (stash.size > MAX_SKIP) stash.subList(stash.size - MAX_SKIP, stash.size).toList() else stash
        return state.copy(recvChain = ck, received = n, skipped = capped)
    }

    private fun stepRatchet(state: RatchetState, remotePublic: ByteArray): RatchetState {
        val (rootAfterRecv, recvChain) = kdfRoot(
            state.rootKey, crypto.x25519Agree(state.dhSelf.privateKey, remotePublic),
        )
        val fresh = crypto.x25519Generate()
        val (rootAfterSend, sendChain) = kdfRoot(
            rootAfterRecv, crypto.x25519Agree(fresh.privateKey, remotePublic),
        )
        return state.copy(
            dhSelf = fresh,
            dhRemote = remotePublic,
            rootKey = rootAfterSend,
            sendChain = sendChain,
            recvChain = recvChain,
            sent = 0,
            received = 0,
            previousSent = state.sent,
        )
    }

    private fun initialKeyPair(sharedKey: ByteArray): DhKeyPair =
        crypto.x25519FromSeed(crypto.hkdfSha256(sharedKey, EMPTY, INFO_INITIAL_DH, DhKeyPair.KEY_SIZE))

    private fun kdfRoot(rootKey: ByteArray, dhOutput: ByteArray): Pair<ByteArray, ByteArray> {
        val out = crypto.hkdfSha256(dhOutput, rootKey, INFO_ROOT, KEY * 2)
        return out.copyOfRange(0, KEY) to out.copyOfRange(KEY, KEY * 2)
    }

    private fun kdfChain(chainKey: ByteArray): Pair<ByteArray, ByteArray> {
        val messageKey = crypto.hkdfSha256(chainKey, EMPTY, INFO_MESSAGE, KEY)
        val next = crypto.hkdfSha256(chainKey, EMPTY, INFO_CHAIN, KEY)
        return next to messageKey
    }

    companion object {
        /** Most messages one chain may fall behind, and most message keys held in reserve. */
        const val MAX_SKIP = 1000
        private const val KEY = 32
        private val EMPTY = ByteArray(0)
        private val INFO_ROOT = "BCE1/root".encodeToByteArray()
        private val INFO_CHAIN = "BCE1/chain".encodeToByteArray()
        private val INFO_MESSAGE = "BCE1/message".encodeToByteArray()
        private val INFO_INITIAL_DH = "BCE1/initial-dh".encodeToByteArray()
    }
}
