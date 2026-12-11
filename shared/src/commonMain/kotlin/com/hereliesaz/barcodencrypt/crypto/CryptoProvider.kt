package com.hereliesaz.barcodencrypt.crypto

/** An X25519 key pair. Both halves are 32 bytes. */
class DhKeyPair(val privateKey: ByteArray, val publicKey: ByteArray) {
    init {
        require(privateKey.size == KEY_SIZE) { "private key must be $KEY_SIZE bytes" }
        require(publicKey.size == KEY_SIZE) { "public key must be $KEY_SIZE bytes" }
    }

    companion object {
        const val KEY_SIZE = 32
    }
}

/** Argon2id cost parameters. The defaults are the protocol's; tests pass cheaper ones. */
data class Argon2Params(
    val iterations: Int = 3,
    val memoryKiB: Int = 65_536,
    val parallelism: Int = 2,
    val length: Int = 32,
) {
    init {
        require(iterations >= 1 && parallelism >= 1 && length >= 16)
        require(memoryKiB >= 8 * parallelism) { "memory must be at least 8 KiB per lane" }
    }
}

/**
 * Every primitive the protocol needs, and nothing else. The protocol code is written against
 * this interface so it stays in common code; the JVM implementation lives in `jvmCommonMain`.
 */
interface CryptoProvider {
    fun randomBytes(size: Int): ByteArray
    fun sha256(data: ByteArray): ByteArray
    fun hkdfSha256(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray

    /** Returns `nonce(12) || ciphertext || tag(16)`. */
    fun aesGcmSeal(key: ByteArray, plaintext: ByteArray, aad: ByteArray): ByteArray

    /** Returns null when authentication fails or the input is malformed. */
    fun aesGcmOpen(key: ByteArray, sealed: ByteArray, aad: ByteArray): ByteArray?

    fun x25519FromSeed(seed: ByteArray): DhKeyPair
    fun x25519Generate(): DhKeyPair = x25519FromSeed(randomBytes(DhKeyPair.KEY_SIZE))

    /** Throws when the result is the all-zero (low-order point) value. */
    fun x25519Agree(privateKey: ByteArray, publicKey: ByteArray): ByteArray

    fun argon2id(secret: ByteArray, salt: ByteArray, params: Argon2Params): ByteArray
    fun nowMillis(): Long
}
