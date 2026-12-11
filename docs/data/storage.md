# Data layer

The persistence layer lives in the `:shared` module, package `com.hereliesaz.barcodencrypt.data`.
It is written in `commonMain` and builds for Android and desktop.

## Stack

~~~
Room KMP 2.8.5 (KSP: kspAndroid, kspDesktop)  +  androidx.sqlite bundled driver 2.6.2
~~~

The bundled driver makes SQLite behave the same on both targets. There is no SQLCipher and no
Firebase. Schema version is 1 with `exportSchema = true`; the JSON is checked in under
`shared/schemas/` (the Room Gradle plugin rewrites it on every build, and CI uploads it as the
`room-schemas` artifact). There is no migration history and no v6 compatibility.

## Tables

| Table | Columns | Notes |
| --- | --- | --- |
| `contacts` | id, name, createdAt | A name the user typed. No address-book access. |
| `barcodes` | id, contactId, label, sealedValue, keyType, createdAt | FK to contacts, cascade delete. The password is never stored. |
| `sessions` | id, contactId, sessionId, sealedState, updatedAt | FK cascade; unique on (contactId, sessionId). |
| `opened_messages` | messageId, sealedPlaintext, opens, openCountMax, expiresAt, contactId, proof | Purged once expired. |

Barcodes have no searchable handle: they are only looked up by contact.

## Sealed columns

The database file is not encrypted, so every sensitive column is sealed in the application with
AES-256-GCM before it reaches a DAO (`FieldSealer`, built on `CryptoProvider`):

- barcode values (`sealedValue`)
- ratchet state (`sealedState`)
- opened-message plaintext (`sealedPlaintext`)

Layout: `version(1) || nonce(12) || ciphertext || tag(16)`. The field key is derived from the
data key with HKDF. The associated data names the purpose and the row (contact id, session id,
message id), so a blob moved to another row fails to open.

Contact names, labels, timestamps and the open counters are plaintext.

## Data key

`DataKeyProvider.getOrCreate()` returns a random 32-byte key, created on first use.

- Android: `AndroidKeystoreDataKeyProvider`. The key is wrapped by a non-exportable Keystore
  AES key and stored in `filesDir`. The app must keep the database and `data-key.wrapped` out of
  backup and device transfer; a restored database without its Keystore key is unreadable.
- Desktop: `FileDataKeyProvider`. A key file in the app data directory, mode `rw-------`
  (directory `rwx------`) on POSIX systems. A key file of the wrong size is an error, never
  replaced.

## Ports over storage

`DataLayer` also builds the adapters the app model takes:

- `contactBook` (`RoomContactBook`): contacts and keys. A key's id is its barcode row id as text.
  **Key passwords are never stored.** The barcode's label column records only that a password goes
  with the key (`"password"`); the password itself is held in memory by the adapter for the
  unlocked session, and `forgetPasswords()` (called when the app locks) drops it. After a restart a
  key reports `passwordRequired = true` and `password = null`, and the compose screen asks again.
  Undo (`restoreContact`, `restorePairing`) re-inserts rows with their original ids and creation
  times, so "the newest key" does not change; a deleted contact's ratchet sessions are not
  restorable and start afresh.
- `lockStore` (`SealedLockStore`) and `settingsStore` (`SealedSettingsStore`): small files
  (`lock.sealed`, `settings.sealed`) next to the database, sealed with the data key, written
  atomically. The lock blob that fails to open is reported as `StorageCorruptException`, never read
  as "no lock". Unreadable settings fall back to defaults.

## Use

~~~kotlin
val data = createAndroidDataLayer(context)        // or openDesktopDataLayer()
val channel = SecureChannel(crypto, data.sessionStore, data.openedMessageStore)
data.purgeExpired()                               // at start-up
~~~

`DataLayer` is built by hand; there is no DI in `:shared`. An unreadable sealed session or
opened-message row raises `StorageCorruptException`, which the UI must show as damaged storage,
not as a wrong password. Saving a session for a contact that does not exist is refused by the
foreign key, so create the contact first.
