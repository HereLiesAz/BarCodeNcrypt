package com.hereliesaz.barcodencrypt.crypto

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WireTest {
    private fun header(ttl: Long? = null, open: Int? = null) = MessageHeader(
        sessionId = ByteArray(16) { it.toByte() },
        dhPublic = ByteArray(32) { (it + 100).toByte() },
        previousChainLength = 7,
        messageNumber = 42,
        ttlMs = ttl,
        openCountMax = open,
        timestampMs = 1_234_567_890_123L,
    )

    @Test
    fun headerRoundTripsForEveryFlagCombination() {
        for ((ttl, open) in listOf(null to null, 5_000L to null, null to 3, 5_000L to 3)) {
            val original = header(ttl, open)
            val bytes = original.encode()
            val (decoded, size) = MessageHeader.decode(bytes)
            assertEquals(bytes.size, size)
            assertContentEquals(original.sessionId, decoded.sessionId)
            assertContentEquals(original.dhPublic, decoded.dhPublic)
            assertEquals(7, decoded.previousChainLength)
            assertEquals(42, decoded.messageNumber)
            assertEquals(ttl, decoded.ttlMs)
            assertEquals(open, decoded.openCountMax)
            assertEquals(1_234_567_890_123L, decoded.timestampMs)
        }
    }

    @Test
    fun headerRejectsBadMagicVersionAndFlags() {
        val good = header().encode()
        assertFailsWith<WireException> { MessageHeader.decode(good.copyOf().also { it[0] = 'X'.code.toByte() }) }
        assertFailsWith<WireException> { MessageHeader.decode(good.copyOf().also { it[3] = 2 }) }
        assertFailsWith<WireException> { MessageHeader.decode(good.copyOf().also { it[4] = 0x80.toByte() }) }
    }

    @Test
    fun headerRejectsTruncationAtEveryLength() {
        val good = header(5_000L, 3).encode()
        for (len in 0 until good.size) {
            assertFailsWith<WireException>("length $len") { MessageHeader.decode(good.copyOf(len)) }
        }
    }

    @Test
    fun headerRejectsOutOfRangeFields() {
        val bytes = header().encode()
        // messageNumber lives at offset 5 + 16 + 32 + 4 = 57; set its top bit.
        val negative = bytes.copyOf().also { it[57] = 0x80.toByte() }
        assertFailsWith<WireException> { MessageHeader.decode(negative) }
    }

    @Test
    fun envelopeRoundTripsAndToleratesReflowedWhitespace() {
        val headerBytes = header().encode()
        val sealed = ByteArray(40) { it.toByte() }
        val token = Envelope.encode(headerBytes, sealed)
        assertTrue(token.startsWith(Envelope.PREFIX))

        val wrapped = Envelope.PREFIX + token.removePrefix(Envelope.PREFIX).chunked(20).joinToString("\n  ")
        for (candidate in listOf(token, "  $token\n", wrapped)) {
            val parsed = assertNotNull(Envelope.parse(candidate))
            assertContentEquals(headerBytes, parsed.headerBytes)
            assertContentEquals(sealed, parsed.sealed)
        }
    }

    @Test
    fun envelopeRejectsEverythingElse() {
        assertNull(Envelope.parse(""))
        assertNull(Envelope.parse("hello"))
        assertNull(Envelope.parse("~BCEv6~AAAA"))
        assertNull(Envelope.parse(Envelope.PREFIX))
        assertNull(Envelope.parse(Envelope.PREFIX + "!!!not base64!!!"))
        val headerBytes = header().encode()
        assertNull(Envelope.parse(Envelope.encode(headerBytes, ByteArray(27))), "sealed shorter than nonce + tag")
        assertNotNull(Envelope.parse(Envelope.encode(headerBytes, ByteArray(28))))
    }

    @Test
    fun looksLikeEnvelopeIsAPrefixCheckOnly() {
        assertTrue(Envelope.looksLikeEnvelope("  ~BCE1~abc"))
        assertFalse(Envelope.looksLikeEnvelope("hi ~BCE1~abc"))
    }
}
