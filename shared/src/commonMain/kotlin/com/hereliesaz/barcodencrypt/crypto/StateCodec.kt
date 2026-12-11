package com.hereliesaz.barcodencrypt.crypto

/**
 * Serialises a [RatchetState] for storage (a database blob, itself encrypted at rest).
 * Versioned so a later layout can be told apart.
 */
object StateCodec {
    private const val VERSION = 1
    private const val KEY = 32

    fun encode(state: RatchetState): ByteArray {
        val w = ByteWriter().u8(VERSION)
            .bytes(state.sessionId)
            .bytes(state.dhSelf.privateKey).bytes(state.dhSelf.publicKey)
        optional(w, state.dhRemote)
        w.bytes(state.rootKey)
        optional(w, state.sendChain)
        optional(w, state.recvChain)
        w.u32(state.sent).u32(state.received).u32(state.previousSent).u32(state.skipped.size)
        for (s in state.skipped) w.bytes(s.dhPublic).u32(s.messageNumber).bytes(s.messageKey)
        return w.toByteArray()
    }

    fun decode(bytes: ByteArray): RatchetState {
        val r = ByteReader(bytes)
        if (r.u8() != VERSION) throw WireException("unsupported state version")
        val sessionId = r.bytes(MessageHeader.SESSION_ID_SIZE)
        val dhSelf = DhKeyPair(r.bytes(KEY), r.bytes(KEY))
        val dhRemote = optional(r)
        val rootKey = r.bytes(KEY)
        val sendChain = optional(r)
        val recvChain = optional(r)
        val sent = r.u32()
        val received = r.u32()
        val previousSent = r.u32()
        val count = r.u32()
        if (sent < 0 || received < 0 || previousSent < 0 || count < 0 || count > Ratchet.MAX_SKIP) {
            throw WireException("state out of range")
        }
        val skipped = List(count) { SkippedKey(r.bytes(KEY), r.u32(), r.bytes(KEY)) }
        if (r.remaining != 0) throw WireException("trailing bytes")
        return RatchetState(sessionId, dhSelf, dhRemote, rootKey, sendChain, recvChain, sent, received, previousSent, skipped)
    }

    private fun optional(w: ByteWriter, value: ByteArray?) {
        if (value == null) w.u8(0) else w.u8(1).bytes(value)
    }

    private fun optional(r: ByteReader): ByteArray? = when (r.u8()) {
        0 -> null
        1 -> r.bytes(KEY)
        else -> throw WireException("bad presence flag")
    }
}
