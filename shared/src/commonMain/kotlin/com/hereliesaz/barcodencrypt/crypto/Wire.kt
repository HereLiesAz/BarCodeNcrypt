package com.hereliesaz.barcodencrypt.crypto

import kotlin.io.encoding.Base64

/**
 * Header carried in the clear ahead of every ciphertext, and bound to it as AES-GCM
 * associated data, so changing any bit of it fails authentication.
 *
 * Layout (big-endian):
 * ~~~
 * magic[3]      "BCE"
 * version[1]    0x01
 * flags[1]      bit 0 ttl present, bit 1 open-count present
 * sessionId[16]
 * dhPublic[32]
 * previousChainLength[4]
 * messageNumber[4]
 * ttlMs[8]          iff flags bit 0
 * openCountMax[4]   iff flags bit 1
 * timestampMs[8]
 * ~~~
 */
class MessageHeader(
    val sessionId: ByteArray,
    val dhPublic: ByteArray,
    val previousChainLength: Int,
    val messageNumber: Int,
    val ttlMs: Long?,
    val openCountMax: Int?,
    val timestampMs: Long,
) {
    init {
        require(sessionId.size == SESSION_ID_SIZE) { "sessionId must be $SESSION_ID_SIZE bytes" }
        require(dhPublic.size == DhKeyPair.KEY_SIZE) { "dhPublic must be ${DhKeyPair.KEY_SIZE} bytes" }
        require(previousChainLength >= 0 && messageNumber >= 0) { "counters must be non-negative" }
        require(ttlMs == null || ttlMs > 0) { "ttl must be positive" }
        require(openCountMax == null || openCountMax >= 1) { "open count must be at least 1" }
    }

    fun encode(): ByteArray {
        var flags = 0
        if (ttlMs != null) flags = flags or FLAG_TTL
        if (openCountMax != null) flags = flags or FLAG_OPEN_COUNT
        val w = ByteWriter()
            .bytes(MAGIC).u8(VERSION).u8(flags)
            .bytes(sessionId).bytes(dhPublic)
            .u32(previousChainLength).u32(messageNumber)
        if (ttlMs != null) w.u64(ttlMs)
        if (openCountMax != null) w.u32(openCountMax)
        return w.u64(timestampMs).toByteArray()
    }

    companion object {
        const val SESSION_ID_SIZE = 16
        const val VERSION = 1
        private val MAGIC = byteArrayOf('B'.code.toByte(), 'C'.code.toByte(), 'E'.code.toByte())
        private const val FLAG_TTL = 0x1
        private const val FLAG_OPEN_COUNT = 0x2
        private const val KNOWN_FLAGS = FLAG_TTL or FLAG_OPEN_COUNT

        /** Reads a header from the front of [bytes]; returns it with the number of bytes consumed. */
        fun decode(bytes: ByteArray): Pair<MessageHeader, Int> {
            val r = ByteReader(bytes)
            if (!r.bytes(MAGIC.size).contentEquals(MAGIC)) throw WireException("bad magic")
            if (r.u8() != VERSION) throw WireException("unsupported version")
            val flags = r.u8()
            if (flags and KNOWN_FLAGS.inv() != 0) throw WireException("unknown flags")
            val sessionId = r.bytes(SESSION_ID_SIZE)
            val dhPublic = r.bytes(DhKeyPair.KEY_SIZE)
            val pn = r.u32()
            val n = r.u32()
            val ttl = if (flags and FLAG_TTL != 0) r.u64() else null
            val openMax = if (flags and FLAG_OPEN_COUNT != 0) r.u32() else null
            val timestamp = r.u64()
            if (pn < 0 || n < 0 || (ttl != null && ttl <= 0) || (openMax != null && openMax < 1)) {
                throw WireException("field out of range")
            }
            return MessageHeader(sessionId, dhPublic, pn, n, ttl, openMax, timestamp) to r.position
        }
    }
}

/** A parsed token: the header, its exact bytes (the AAD), and the sealed payload. */
class ParsedEnvelope(val header: MessageHeader, val headerBytes: ByteArray, val sealed: ByteArray)

/**
 * The text form that travels through chat apps: `~BCE1~` followed by URL-safe base64 without
 * padding of `header || sealed`. Whitespace inside the token is ignored, because chat clients
 * wrap and reflow long lines.
 */
object Envelope {
    const val PREFIX = "~BCE1~"

    /** nonce(12) + tag(16). */
    private const val MIN_SEALED = 28

    private val base64 = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)

    fun encode(headerBytes: ByteArray, sealed: ByteArray): String =
        PREFIX + base64.encode(concat(headerBytes, sealed))

    fun looksLikeEnvelope(text: String): Boolean = text.trimStart().startsWith(PREFIX)

    /** Returns null for anything that is not a well-formed v1 token. */
    fun parse(token: String): ParsedEnvelope? {
        val t = token.trim()
        if (!t.startsWith(PREFIX)) return null
        val body = t.substring(PREFIX.length).filterNot { it.isWhitespace() }
        val payload = try {
            base64.decode(body)
        } catch (_: IllegalArgumentException) {
            return null
        }
        return try {
            val (header, size) = MessageHeader.decode(payload)
            val sealed = payload.copyOfRange(size, payload.size)
            if (sealed.size < MIN_SEALED) null else ParsedEnvelope(header, payload.copyOfRange(0, size), sealed)
        } catch (_: WireException) {
            null
        }
    }
}
