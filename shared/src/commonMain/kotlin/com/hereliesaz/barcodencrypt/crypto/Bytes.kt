package com.hereliesaz.barcodencrypt.crypto

/** Thrown by [ByteReader] and the wire decoders on malformed input. */
class WireException(message: String) : Exception(message)

internal fun concat(vararg parts: ByteArray): ByteArray {
    val out = ByteArray(parts.sumOf { it.size })
    var at = 0
    for (p in parts) {
        p.copyInto(out, at)
        at += p.size
    }
    return out
}

/** Constant-time equality for tags and hashes. */
internal fun constantTimeEquals(a: ByteArray, b: ByteArray): Boolean {
    if (a.size != b.size) return false
    var diff = 0
    for (i in a.indices) diff = diff or (a[i].toInt() xor b[i].toInt())
    return diff == 0
}

internal class ByteWriter {
    private val chunks = ArrayList<ByteArray>()

    fun u8(v: Int) = apply { chunks += byteArrayOf(v.toByte()) }

    fun u32(v: Int) = apply {
        chunks += byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())
    }

    fun u64(v: Long) = apply {
        chunks += ByteArray(8) { i -> (v ushr (56 - 8 * i)).toByte() }
    }

    fun bytes(b: ByteArray) = apply { chunks += b }

    fun toByteArray(): ByteArray = concat(*chunks.toTypedArray())
}

internal class ByteReader(private val data: ByteArray, private var at: Int = 0) {
    val position: Int get() = at
    val remaining: Int get() = data.size - at

    private fun need(n: Int) {
        if (n < 0 || remaining < n) throw WireException("truncated")
    }

    fun u8(): Int {
        need(1)
        return data[at++].toInt() and 0xFF
    }

    fun u32(): Int {
        need(4)
        var v = 0
        repeat(4) { v = (v shl 8) or (data[at++].toInt() and 0xFF) }
        return v
    }

    fun u64(): Long {
        need(8)
        var v = 0L
        repeat(8) { v = (v shl 8) or (data[at++].toLong() and 0xFF) }
        return v
    }

    fun bytes(n: Int): ByteArray {
        need(n)
        return data.copyOfRange(at, at + n).also { at += n }
    }

    fun rest(): ByteArray = bytes(remaining)
}
