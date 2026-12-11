package com.hereliesaz.barcodencrypt.crypto

import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters
import org.bouncycastle.crypto.params.HKDFParameters
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters
import org.bouncycastle.crypto.params.X25519PublicKeyParameters

/**
 * [CryptoProvider] for the JVM, shared by Android and desktop. AES-GCM, SHA-256 and the random
 * source come from the platform; X25519, HKDF and Argon2id come from BouncyCastle, which is the
 * same code on both targets (Android's own copy is repackaged, so there is no clash).
 */
open class JvmCryptoProvider : CryptoProvider {
    private val random = SecureRandom()

    override fun randomBytes(size: Int): ByteArray = ByteArray(size).also { random.nextBytes(it) }

    override fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)

    override fun hkdfSha256(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
        val generator = HKDFBytesGenerator(SHA256Digest())
        generator.init(HKDFParameters(ikm, salt, info))
        return ByteArray(length).also { generator.generateBytes(it, 0, length) }
    }

    override fun aesGcmSeal(key: ByteArray, plaintext: ByteArray, aad: ByteArray): ByteArray {
        val nonce = randomBytes(NONCE_SIZE)
        val cipher = Cipher.getInstance(AES_GCM)
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
        cipher.updateAAD(aad)
        return nonce + cipher.doFinal(plaintext)
    }

    override fun aesGcmOpen(key: ByteArray, sealed: ByteArray, aad: ByteArray): ByteArray? {
        if (sealed.size < NONCE_SIZE + TAG_BITS / 8) return null
        return try {
            val cipher = Cipher.getInstance(AES_GCM)
            val spec = GCMParameterSpec(TAG_BITS, sealed.copyOfRange(0, NONCE_SIZE))
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), spec)
            cipher.updateAAD(aad)
            cipher.doFinal(sealed, NONCE_SIZE, sealed.size - NONCE_SIZE)
        } catch (_: GeneralSecurityException) {
            null
        }
    }

    override fun x25519FromSeed(seed: ByteArray): DhKeyPair {
        val priv = X25519PrivateKeyParameters(seed, 0)
        return DhKeyPair(priv.encoded, priv.generatePublicKey().encoded)
    }

    override fun x25519Agree(privateKey: ByteArray, publicKey: ByteArray): ByteArray {
        val out = ByteArray(DhKeyPair.KEY_SIZE)
        X25519PrivateKeyParameters(privateKey, 0)
            .generateSecret(X25519PublicKeyParameters(publicKey, 0), out, 0)
        return out
    }

    override fun argon2id(secret: ByteArray, salt: ByteArray, params: Argon2Params): ByteArray {
        val built = Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
            .withVersion(Argon2Parameters.ARGON2_VERSION_13)
            .withSalt(salt)
            .withIterations(params.iterations)
            .withMemoryAsKB(params.memoryKiB)
            .withParallelism(params.parallelism)
            .build()
        val generator = Argon2BytesGenerator()
        generator.init(built)
        return ByteArray(params.length).also { generator.generateBytes(secret, it, 0, it.size) }
    }

    override fun nowMillis(): Long = System.currentTimeMillis()

    private companion object {
        const val AES_GCM = "AES/GCM/NoPadding"
        const val NONCE_SIZE = 12
        const val TAG_BITS = 128
    }
}
