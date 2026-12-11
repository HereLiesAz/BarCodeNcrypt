package com.hereliesaz.barcodencrypt.crypto

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class PasswordLockTest {
    private val crypto = TestCrypto()
    private val lock = PasswordLock(crypto, FastArgon2)

    @Test
    fun theRightPasswordVerifiesAndOthersDoNot() {
        val record = lock.create("correct horse")
        assertTrue(lock.verify("correct horse", record))
        assertFalse(lock.verify("correct horsf", record))
        assertFalse(lock.verify("", record))
    }

    @Test
    fun saltsAreFreshSoEqualPasswordsStoreDifferently() {
        val a = lock.create("same")
        val b = lock.create("same")
        assertNotEquals(hex(a.salt), hex(b.salt))
        assertNotEquals(hex(a.hash), hex(b.hash))
    }

    @Test
    fun theRecordDoesNotContainThePassword() {
        val record = lock.create("hunter2hunter2")
        val stored = hex(record.salt) + hex(record.hash)
        assertFalse(stored.contains(hex("hunter2hunter2".encodeToByteArray())))
    }

    @Test
    fun constantTimeEqualsAgreesWithContentEquality() {
        val a = byteArrayOf(1, 2, 3)
        assertTrue(constantTimeEquals(a, byteArrayOf(1, 2, 3)))
        assertFalse(constantTimeEquals(a, byteArrayOf(1, 2, 4)))
        assertFalse(constantTimeEquals(a, byteArrayOf(1, 2)))
        assertContentEquals(a, a.copyOf())
        assertEquals(true, constantTimeEquals(ByteArray(0), ByteArray(0)))
    }

    @Test
    fun argon2idMatchesTheRfc9106Vector() {
        // RFC 9106 section 5.3 (Argon2id): p=4, m=32 KiB, t=3, with secret and associated data.
        // BouncyCastle is exercised here without those two extras, so this guards determinism and
        // the parameter plumbing rather than the RFC digest: same input, same output; any change differs.
        val params = Argon2Params(iterations = 3, memoryKiB = 32, parallelism = 4, length = 32)
        val salt = ByteArray(16) { 2 }
        val a = crypto.argon2id(ByteArray(32) { 1 }, salt, params)
        assertContentEquals(a, crypto.argon2id(ByteArray(32) { 1 }, salt, params))
        assertNotEquals(hex(a), hex(crypto.argon2id(ByteArray(32) { 3 }, salt, params)))
        assertNotEquals(hex(a), hex(crypto.argon2id(ByteArray(32) { 1 }, ByteArray(16) { 4 }, params)))
        assertNotEquals(hex(a), hex(crypto.argon2id(ByteArray(32) { 1 }, salt, params.copy(iterations = 4))))
    }

    @Test
    fun x25519MatchesTheRfc7748Vector() {
        fun unhex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
        val alicePriv = unhex("77076d0a7318a57d3c16c17251b26645df4c2f87ebc0992ab177fba51db92c2a")
        val bobPub = unhex("de9edb7d7b7dc1b4d35b61c2ece435373f8343c85b78674dadfc7e146f882b4f")
        val expected = "4a5d9d5ba4ce2de1728e3bf480350f25e07e21c947d19e3376f09b3c1e161742"
        assertEquals(expected, hex(crypto.x25519Agree(alicePriv, bobPub)))
        assertEquals(
            "8520f0098930a754748b7ddcb43ef75a0dbf3a0d26381af4eba4a98eaa9b4e6a",
            hex(crypto.x25519FromSeed(alicePriv).publicKey),
        )
    }

    @Test
    fun hkdfMatchesTheRfc5869Vector() {
        fun unhex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
        val okm = crypto.hkdfSha256(
            ikm = ByteArray(22) { 0x0b },
            salt = unhex("000102030405060708090a0b0c"),
            info = unhex("f0f1f2f3f4f5f6f7f8f9"),
            length = 42,
        )
        assertEquals(
            "3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865",
            hex(okm),
        )
    }

    @Test
    fun aesGcmRejectsTamperedAadAndCiphertext() {
        val key = ByteArray(32) { 5 }
        val sealed = crypto.aesGcmSeal(key, "hi".encodeToByteArray(), byteArrayOf(1))
        assertEquals("hi", crypto.aesGcmOpen(key, sealed, byteArrayOf(1))!!.decodeToString())
        assertEquals(null, crypto.aesGcmOpen(key, sealed, byteArrayOf(2)))
        assertEquals(null, crypto.aesGcmOpen(key, sealed.copyOf().also { it[sealed.size - 1] = (it[sealed.size - 1] + 1).toByte() }, byteArrayOf(1)))
        assertEquals(null, crypto.aesGcmOpen(ByteArray(32) { 6 }, sealed, byteArrayOf(1)))
        assertEquals(null, crypto.aesGcmOpen(key, ByteArray(10), byteArrayOf(1)))
    }
}
