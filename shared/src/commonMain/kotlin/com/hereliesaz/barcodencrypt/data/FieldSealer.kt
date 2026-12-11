package com.hereliesaz.barcodencrypt.data

import com.hereliesaz.barcodencrypt.crypto.CryptoProvider

/**
 * Application-level encryption for sensitive columns. The database file itself is not encrypted,
 * so every sensitive value is sealed before it reaches a DAO and opened after it leaves one.
 *
 * [aad] binds a sealed value to where it lives (its purpose and row), so a sealed blob copied into
 * another row or column fails to open.
 */
interface FieldSealer {
    fun seal(plain: ByteArray, aad: ByteArray): ByteArray

    /** Null when the blob was tampered with, moved to another row, or sealed under another key. */
    fun open(sealed: ByteArray, aad: ByteArray): ByteArray?
}

/** Thrown when a sealed column cannot be opened and the caller has no way to carry on without it. */
class SealedFieldException(message: String) : Exception(message)

fun FieldSealer.openOrThrow(sealed: ByteArray, aad: ByteArray): ByteArray =
    open(sealed, aad) ?: throw SealedFieldException("sealed field failed authentication")

/**
 * Supplies the 32-byte data key. The platform decides where it lives: wrapped by the Android
 * Keystore, or in an owner-only file on desktop. Implementations create the key on first use and
 * must return the same bytes on every later call.
 */
interface DataKeyProvider {
    fun getOrCreate(): ByteArray

    companion object {
        const val KEY_SIZE = 32
    }
}

/**
 * [FieldSealer] over AES-256-GCM. The data key is not used directly: a field key is derived from
 * it with HKDF, so the data key can later feed other purposes without sharing a key.
 *
 * Sealed layout: `version(1) || nonce(12) || ciphertext || tag(16)`.
 */
class AesGcmFieldSealer(private val crypto: CryptoProvider, dataKey: ByteArray) : FieldSealer {
    private val fieldKey: ByteArray

    init {
        require(dataKey.size == DataKeyProvider.KEY_SIZE) { "data key must be ${DataKeyProvider.KEY_SIZE} bytes" }
        fieldKey = crypto.hkdfSha256(dataKey, ByteArray(0), "BCE1/field-seal".encodeToByteArray(), 32)
    }

    override fun seal(plain: ByteArray, aad: ByteArray): ByteArray =
        byteArrayOf(VERSION) + crypto.aesGcmSeal(fieldKey, plain, aad)

    override fun open(sealed: ByteArray, aad: ByteArray): ByteArray? {
        if (sealed.isEmpty() || sealed[0] != VERSION) return null
        return crypto.aesGcmOpen(fieldKey, sealed.copyOfRange(1, sealed.size), aad)
    }

    private companion object {
        const val VERSION: Byte = 1
    }
}

internal fun ByteArray.toHex(): String = joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }

internal fun aad(purpose: String, vararg parts: String): ByteArray =
    (listOf("BCE1", purpose) + parts).joinToString("\u0000").encodeToByteArray()
