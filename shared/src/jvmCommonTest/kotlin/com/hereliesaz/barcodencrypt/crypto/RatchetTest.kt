package com.hereliesaz.barcodencrypt.crypto

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RatchetTest {
    private val crypto = TestCrypto()
    private val ratchet = Ratchet(crypto)
    private val sessionId = ByteArray(16) { (it * 3).toByte() }
    private val sharedKey = ByteArray(32) { (it + 1).toByte() }

    private fun pair() = ratchet.initiate(sessionId, sharedKey) to ratchet.respond(sessionId, sharedKey)

    private fun send(state: RatchetState, text: String, limits: MessageLimits = MessageLimits()): Pair<RatchetState, ParsedEnvelope> {
        val (next, message) = ratchet.encrypt(state, text.encodeToByteArray(), limits)
        val parsed = assertNotNull(Envelope.parse(Envelope.encode(message.headerBytes, message.sealed)))
        return next to parsed
    }

    private fun receive(state: RatchetState, parsed: ParsedEnvelope): Pair<RatchetState, String>? =
        ratchet.decrypt(state, parsed)?.let { (s, p) -> s to p.decodeToString() }

    @Test
    fun conversationAlternatesInBothDirections() {
        var (alice, bob) = pair()
        repeat(3) { round ->
            val (a1, m1) = send(alice, "a$round"); alice = a1
            val (b1, t1) = assertNotNull(receive(bob, m1)); bob = b1
            assertEquals("a$round", t1)
            val (b2, m2) = send(bob, "b$round"); bob = b2
            val (a2, t2) = assertNotNull(receive(alice, m2)); alice = a2
            assertEquals("b$round", t2)
        }
    }

    @Test
    fun responderCannotSpeakFirst() {
        val (_, bob) = pair()
        assertFalse(bob.canSend)
        assertFailsWithIllegalState { ratchet.encrypt(bob, "x".encodeToByteArray()) }
    }

    private fun assertFailsWithIllegalState(block: () -> Unit) {
        try {
            block()
        } catch (_: IllegalStateException) {
            return
        }
        throw AssertionError("expected IllegalStateException")
    }

    @Test
    fun everyMessageUsesADistinctKeyAndNonce() {
        var (alice, _) = pair()
        val seen = HashSet<String>()
        repeat(20) {
            val (next, parsed) = send(alice, "same text"); alice = next
            assertTrue(seen.add(hex(parsed.sealed)), "ciphertext repeated")
        }
    }

    @Test
    fun outOfOrderDeliveryWithinTheWindowDecrypts() {
        var (alice, bob) = pair()
        val sent = ArrayList<ParsedEnvelope>()
        repeat(5) { i -> val (n, m) = send(alice, "m$i"); alice = n; sent += m }
        for (i in listOf(4, 0, 2, 1, 3)) {
            val (next, text) = assertNotNull(receive(bob, sent[i]), "message $i")
            bob = next
            assertEquals("m$i", text)
        }
    }

    @Test
    fun aMessageDecryptsOnlyOnce() {
        val (alice, bob) = pair()
        val (_, m) = send(alice, "once")
        val (bob2, _) = assertNotNull(receive(bob, m))
        assertNull(receive(bob2, m), "replay in order")
    }

    @Test
    fun aStashedKeyIsSingleUse() {
        var (alice, bob) = pair()
        val (a1, first) = send(alice, "first"); alice = a1
        val (_, second) = send(alice, "second")
        bob = assertNotNull(receive(bob, second)).first
        bob = assertNotNull(receive(bob, first)).first
        assertNull(receive(bob, first), "replay of a delayed message")
    }

    @Test
    fun delayedMessageFromBeforeADhStepStillDecrypts() {
        var (alice, bob) = pair()
        val (a1, early) = send(alice, "early"); alice = a1
        val (a2, onTime) = send(alice, "on time"); alice = a2
        bob = assertNotNull(receive(bob, onTime)).first
        val (b1, reply) = send(bob, "reply"); bob = b1
        alice = assertNotNull(receive(alice, reply)).first
        val (_, next) = send(alice, "after reply")
        bob = assertNotNull(receive(bob, next)).first
        assertEquals("early", assertNotNull(receive(bob, early)).second)
    }

    @Test
    fun tamperingWithAnyByteFailsAndLeavesStateUsable() {
        val (alice, bob) = pair()
        val (_, good) = send(alice, "intact", MessageLimits(ttlMs = 60_000, openCountMax = 3))
        var rejected = 0
        // Flip one bit in every byte of the header and of the sealed payload, one at a time.
        for (i in good.headerBytes.indices) {
            val header = good.headerBytes.copyOf().also { it[i] = (it[i].toInt() xor 1).toByte() }
            val parsed = runCatching { MessageHeader.decode(header).first }.getOrNull()
            if (parsed == null) { rejected++; continue }
            assertNull(receive(bob, ParsedEnvelope(parsed, header, good.sealed)), "header byte $i")
            rejected++
        }
        for (i in good.sealed.indices) {
            val sealed = good.sealed.copyOf().also { it[i] = (it[i].toInt() xor 1).toByte() }
            assertNull(receive(bob, ParsedEnvelope(good.header, good.headerBytes, sealed)), "sealed byte $i")
            rejected++
        }
        assertEquals(good.headerBytes.size + good.sealed.size, rejected)
        assertEquals("intact", assertNotNull(receive(bob, good)).second)
    }

    @Test
    fun aForgedRatchetKeyDoesNotAdvanceTheReceiver() {
        val (alice, bob) = pair()
        val (_, good) = send(alice, "real")
        val forgedHeader = MessageHeader(
            sessionId, crypto.x25519Generate().publicKey, 0, 0, null, null, crypto.nowMillis(),
        ).encode()
        val forged = ParsedEnvelope(MessageHeader.decode(forgedHeader).first, forgedHeader, ByteArray(40))
        assertNull(receive(bob, forged))
        assertEquals("real", assertNotNull(receive(bob, good)).second)
    }

    @Test
    fun aGapBeyondTheSkipWindowIsRefused() {
        var (alice, bob) = pair()
        repeat(Ratchet.MAX_SKIP + 1) { alice = ratchet.encrypt(alice, ByteArray(1)).first }
        val (_, far) = send(alice, "too far")
        assertNull(receive(bob, far))
    }

    @Test
    fun aGapAtTheWindowEdgeIsAccepted() {
        var (alice, bob) = pair()
        repeat(Ratchet.MAX_SKIP) { alice = ratchet.encrypt(alice, ByteArray(1)).first }
        val (_, edge) = send(alice, "edge")
        assertEquals("edge", assertNotNull(receive(bob, edge)).second)
    }

    @Test
    fun aWrongSharedKeyNeverAuthenticates() {
        val (alice, _) = pair()
        val stranger = ratchet.respond(sessionId, ByteArray(32) { 99 })
        val (_, m) = send(alice, "private")
        assertNull(receive(stranger, m))
    }

    @Test
    fun aMessageForAnotherSessionIsRefused() {
        val (alice, _) = pair()
        val (_, m) = send(alice, "x")
        val other = ratchet.respond(ByteArray(16) { 1 }, sharedKey)
        assertNull(receive(other, m))
    }

    @Test
    fun savedStateResumesTheConversation() {
        var (alice, bob) = pair()
        val (a1, m1) = send(alice, "one"); alice = a1
        bob = assertNotNull(receive(bob, m1)).first
        bob = StateCodec.decode(StateCodec.encode(bob))
        val (b1, reply) = send(bob, "two"); bob = b1
        alice = StateCodec.decode(StateCodec.encode(alice))
        assertEquals("two", assertNotNull(receive(alice, reply)).second)
    }

    @Test
    fun stateCodecRoundTripsSkippedKeysExactly() {
        var (alice, bob) = pair()
        val (a1, _) = send(alice, "lost"); alice = a1
        val (_, late) = send(alice, "late")
        bob = assertNotNull(receive(bob, late)).first
        assertEquals(1, bob.skipped.size)
        val encoded = StateCodec.encode(bob)
        assertContentEquals(encoded, StateCodec.encode(StateCodec.decode(encoded)))
    }

    @Test
    fun stateCodecRejectsMalformedBlobs() {
        val (alice, _) = pair()
        val good = StateCodec.encode(alice)
        for (len in listOf(0, 1, good.size - 1)) {
            try {
                StateCodec.decode(good.copyOf(len))
                throw AssertionError("accepted length $len")
            } catch (_: WireException) {
            }
        }
        try {
            StateCodec.decode(good + byteArrayOf(0))
            throw AssertionError("accepted trailing byte")
        } catch (_: WireException) {
        }
    }
}
