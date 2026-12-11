package com.hereliesaz.barcodencrypt.crypto

/** What is stored to verify a password later: the salt and the Argon2id hash, never the password. */
class LockRecord(val salt: ByteArray, val hash: ByteArray, val params: Argon2Params)

/**
 * The app's local lock. A password is hashed with a fresh random salt and compared in
 * constant time. There is no way back from the stored record to the password.
 */
class PasswordLock(
    private val crypto: CryptoProvider,
    private val params: Argon2Params = Argon2Params(),
) {
    fun create(password: String): LockRecord {
        val salt = crypto.randomBytes(SALT_SIZE)
        return LockRecord(salt, crypto.argon2id(password.encodeToByteArray(), salt, params), params)
    }

    fun verify(password: String, record: LockRecord): Boolean {
        val candidate = crypto.argon2id(password.encodeToByteArray(), record.salt, record.params)
        return constantTimeEquals(candidate, record.hash)
    }

    private companion object {
        const val SALT_SIZE = 16
    }
}
