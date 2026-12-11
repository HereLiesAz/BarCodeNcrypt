package com.hereliesaz.barcodencrypt.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.room.Room
import androidx.room.RoomDatabase
import com.hereliesaz.barcodencrypt.crypto.CryptoProvider
import com.hereliesaz.barcodencrypt.crypto.JvmCryptoProvider
import com.hereliesaz.barcodencrypt.crypto.StorageCorruptException
import java.io.File
import java.io.FileOutputStream
import java.security.GeneralSecurityException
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
    /** True when anything sealed with a data key is already stored: a new key would orphan it. */
    private val dataExists: () -> Boolean = { false },
) : DataKeyProvider {
    private val file = File(context.applicationContext.filesDir, fileName)
    private val random = SecureRandom()

    /**
     * Returns the data key. A wrapped key file that exists is never replaced and its Keystore key
     * is never re-created: if the file is damaged, or the Keystore key is gone (a restored backup,
     * a lock-screen reset on some devices), this throws [StorageCorruptException] and the app
     * offers the person a deliberate reset. Minting a new key would silently orphan every sealed
     * column and then overwrite the evidence.
     */
    @Synchronized
    override fun getOrCreate(): ByteArray {
        if (file.exists()) {
            val wrapped = file.readBytes()
            if (wrapped.size <= IV_SIZE + TAG_BITS / 8) {
                throw StorageCorruptException("the wrapped data key file is ${wrapped.size} bytes")
            }
            val wrapper = existingWrappingKey()
                ?: throw StorageCorruptException("the Keystore key that wraps the data key is missing")
            return try {
                unwrap(wrapper, wrapped)
            } catch (failure: GeneralSecurityException) {
                throw StorageCorruptException("the wrapped data key could not be opened", failure)
            }
        }
        if (dataExists()) throw StorageCorruptException("the data key is missing but stored data exists")

        val wrapper = existingWrappingKey() ?: createWrappingKey()
        val key = ByteArray(DataKeyProvider.KEY_SIZE).also { random.nextBytes(it) }
        val tmp = File(file.parentFile, "${file.name}.tmp")
        FileOutputStream(tmp).use { out ->
            out.write(wrap(wrapper, key))
            out.flush()
            out.fd.sync()
        }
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

    private fun keyStore(): KeyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    private fun existingWrappingKey(): SecretKey? = keyStore().getKey(alias, null) as? SecretKey

    /** Removes the wrapping key. Only a deliberate reset does this. */
    fun deleteWrappingKey() {
        keyStore().apply { if (containsAlias(alias)) deleteEntry(alias) }
    }

    private fun createWrappingKey(): SecretKey {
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
): DataLayer {
    val appContext = context.applicationContext
    val blobs = listOf(DataLayer.LOCK_BLOB, DataLayer.SETTINGS_BLOB).map { File(appContext.filesDir, it) }
    val database = appContext.getDatabasePath(ANDROID_DATABASE_NAME)
    return DataLayer(
        database = androidDatabaseBuilder(context).configured(),
        crypto = crypto,
        dataKeyProvider = AndroidKeystoreDataKeyProvider(context, dataExists = { database.exists() || blobs.any { it.exists() } }),
        blobs = FileBlobStores(appContext.filesDir),
    )
}

/**
 * Erases everything the app stored: the database (with its journal files), the sealed lock and
 * settings, the wrapped data key and the Keystore key that wraps it. The person's deliberate
 * choice after the app reported its stored data unreadable; nothing here can be undone.
 * Close the [DataLayer] first, if there is one.
 */
fun wipeAndroidData(context: Context) {
    val appContext = context.applicationContext
    val db = appContext.getDatabasePath(ANDROID_DATABASE_NAME)
    listOf("", "-wal", "-shm", "-journal").forEach { File(db.path + it).delete() }
    listOf(DataLayer.LOCK_BLOB, DataLayer.SETTINGS_BLOB, "data-key.wrapped", "data-key.wrapped.tmp").forEach {
        File(appContext.filesDir, it).delete()
    }
    runCatching { AndroidKeystoreDataKeyProvider(appContext).deleteWrappingKey() }
}
