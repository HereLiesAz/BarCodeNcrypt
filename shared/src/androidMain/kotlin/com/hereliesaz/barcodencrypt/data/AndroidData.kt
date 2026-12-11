package com.hereliesaz.barcodencrypt.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.room.Room
import androidx.room.RoomDatabase
import com.hereliesaz.barcodencrypt.crypto.CryptoProvider
import com.hereliesaz.barcodencrypt.crypto.JvmCryptoProvider
import java.io.File
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * A random 32-byte data key, wrapped by a non-exportable AES key in the Android Keystore and
 * stored in app-private storage. The wrapped file is useless without the Keystore key, so a
 * backup of app files does not carry a usable data key.
 *
 * Wrapped layout: `iv(12) || ciphertext || tag(16)`.
 */
class AndroidKeystoreDataKeyProvider(
    context: Context,
    private val alias: String = DEFAULT_ALIAS,
    fileName: String = "data-key.wrapped",
) : DataKeyProvider {
    private val file = File(context.applicationContext.filesDir, fileName)
    private val random = SecureRandom()

    @Synchronized
    override fun getOrCreate(): ByteArray {
        val wrapper = wrappingKey()
        if (file.exists()) return unwrap(wrapper, file.readBytes())

        val key = ByteArray(DataKeyProvider.KEY_SIZE).also { random.nextBytes(it) }
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeBytes(wrap(wrapper, key))
        check(tmp.renameTo(file)) { "could not store the wrapped data key" }
        return key
    }

    private fun wrap(wrapper: SecretKey, key: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.ENCRYPT_MODE, wrapper)
        cipher.updateAAD(AAD)
        return cipher.iv + cipher.doFinal(key)
    }

    private fun unwrap(wrapper: SecretKey, wrapped: ByteArray): ByteArray {
        check(wrapped.size > IV_SIZE) { "wrapped data key is truncated" }
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.DECRYPT_MODE, wrapper, GCMParameterSpec(TAG_BITS, wrapped, 0, IV_SIZE))
        cipher.updateAAD(AAD)
        return cipher.doFinal(wrapped, IV_SIZE, wrapped.size - IV_SIZE)
    }

    private fun wrappingKey(): SecretKey {
        val store = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val DEFAULT_ALIAS = "barcodencrypt.data-key-wrapper"
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val TRANSFORM = "AES/GCM/NoPadding"
        const val IV_SIZE = 12
        const val TAG_BITS = 128
        val AAD = "BCE1/data-key".encodeToByteArray()
    }
}

const val ANDROID_DATABASE_NAME = "barcodencrypt.db"

/** The Room builder for the app database, in the app's private database directory. */
fun androidDatabaseBuilder(context: Context): RoomDatabase.Builder<AppDatabase> {
    val appContext = context.applicationContext
    return Room.databaseBuilder<AppDatabase>(
        context = appContext,
        name = appContext.getDatabasePath(ANDROID_DATABASE_NAME).absolutePath,
    )
}

/** The database and Keystore-wrapped data key for this app. Build it once, in the Application. */
fun createAndroidDataLayer(
    context: Context,
    crypto: CryptoProvider = JvmCryptoProvider(),
): DataLayer = DataLayer(
    database = androidDatabaseBuilder(context).configured(),
    crypto = crypto,
    dataKeyProvider = AndroidKeystoreDataKeyProvider(context),
    blobs = FileBlobStores(context.applicationContext.filesDir),
)
