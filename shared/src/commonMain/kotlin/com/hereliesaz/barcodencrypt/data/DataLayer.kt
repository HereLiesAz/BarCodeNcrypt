package com.hereliesaz.barcodencrypt.data

import com.hereliesaz.barcodencrypt.crypto.CryptoProvider

/**
 * Everything the app needs from storage, built by hand (no DI in `:shared`). Platform code builds
 * the [AppDatabase] and the [DataKeyProvider]; see `createAndroidDataLayer` and
 * `openDesktopDataLayer`.
 */
class DataLayer(
    val database: AppDatabase,
    crypto: CryptoProvider,
    dataKeyProvider: DataKeyProvider,
    blobs: BlobStores,
) : AutoCloseable {
    val sealer: FieldSealer = AesGcmFieldSealer(crypto, dataKeyProvider.getOrCreate())
    val contacts = ContactRepository(database.contacts(), crypto)
    val barcodes = BarcodeRepository(database.barcodes(), sealer, crypto)

    /** Contacts and keys, for `AppModel`. Key passwords are held in memory only. */
    val contactBook = RoomContactBook(contacts, barcodes, RoomTransactions(database))

    /** The local lock's salted hash, sealed. */
    val lockStore = SealedLockStore(blobs.open(LOCK_BLOB), sealer)

    val settingsStore = SealedSettingsStore(blobs.open(SETTINGS_BLOB), sealer)

    /** Pass to `SecureChannel` as its `SessionStore`. */
    val sessionStore = RoomSessionStore(database.sessions(), sealer)

    /** Pass to `SecureChannel` as its `OpenedMessageStore`. */
    val openedMessageStore = RoomOpenedMessageStore(database.openedMessages(), sealer, crypto)

    /** Drops opened messages past their expiry. Run it at start-up. */
    suspend fun purgeExpired(): Int = openedMessageStore.purgeExpiredCount()

    override fun close() = database.close()

    companion object {
        const val LOCK_BLOB = "lock.sealed"
        const val SETTINGS_BLOB = "settings.sealed"
    }
}
