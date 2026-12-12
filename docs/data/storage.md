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
| `opened_messages` | messageId, sealedPlaintext, openCountMax, expiresAt, contactId, proof | FK to contacts, cascade delete: deleting a contact deletes the decrypted messages opened for it. Purged once expired. The open counter is inside `sealedPlaintext`. |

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

### What is bound to what

The opened-message row is authenticated as a whole. The open counter is sealed inside the payload
(`opens(4) || plaintext`), and `openCountMax`, `expiresAt`, `contactId` and `proof` are part of
the associated data. Editing any of those columns (clearing `expiresAt`, raising the limit,
pointing the row at another contact) makes the row fail to open, which is reported as
`StorageCorruptException`. What file access still allows is putting back an older, complete copy of
a row (its counter included); detecting that needs a counter outside the database, which the app
does not have.

### Plaintext metadata

These columns are NOT sealed, so anyone who can read the database file can read them:

- contact names (`contacts.name`) and key labels (`barcodes.label`, which is `""` or `"password"`,
  the latter saying a password goes with the key);
- key types, creation and update times, message ids, expiry times and open limits;
- which contacts have keys, how many, and when sessions were last used.

Sealing names and labels was considered and not done: the contact list is observed as a `Flow` of
rows ordered in SQL by name, so sealing would mean decrypting every row on every emission and
sorting in memory for no protection against the actual threat (the database file is only readable
by the app and is excluded from backup). Plan on contact names being visible to anyone with the
file.

For the Play Data safety form: the names the person types for contacts, and the time of messages,
are stored on the device only and are not collected (nothing leaves the device; the app has no
network permission). Barcode values, message text and ratchet state are encrypted at rest on the
device. Do not describe the whole database as encrypted.

## Data key

`DataKeyProvider.getOrCreate()` returns a random 32-byte key, created on first use.

- Android: `AndroidKeystoreDataKeyProvider`. The key is wrapped by a non-exportable Keystore
  AES key and stored in `filesDir`. The app must keep the database and `data-key.wrapped` out of
  backup and device transfer; a restored database without its Keystore key is unreadable. The
  wrapped file is never replaced, and its Keystore key is never re-created, when the file exists:
  a missing Keystore key, a short or empty file, or a file that does not open is
  `StorageCorruptException`. A missing wrapped file while the database or the sealed files exist is
  also `StorageCorruptException` (a new key would orphan them). The file is written to a temporary
  file, flushed (`fsync`), then renamed.
- Desktop: `FileDataKeyProvider`. A key file in the app data directory, mode `rw-------`
  (directory `rwx------`) on POSIX systems. A key file of the wrong size (including empty)
  is `StorageCorruptException`, never replaced. Creation is race-safe between processes: the key is
  written and flushed to a temporary file and published with a hard link (or a move that does not
  replace), so two processes starting together end up with the first key; the loser re-reads it.
  **On Windows the file permissions are not enforced**: `File.setReadable` and `setWritable` do not
  change the ACL, so the key file is protected only by the ACL of the user's profile directory
  (`%APPDATA%`). Another process running as the same user can read it. Treat desktop key storage
  on Windows as "protected from other users, not from the same user's other programs".

## Ports over storage

`DataLayer` also builds the adapters the app model takes:

- `contactBook` (`RoomContactBook`): contacts and keys. A key's id is its barcode row id as text.
  **Key passwords are never stored.** The barcode's label column records only that a password goes
  with the key (`"password"`); the password itself is held in memory by the adapter for the
  unlocked session, and `forgetPasswords()` (called when the app locks) drops it. After a restart a
  key reports `passwordRequired = true` and `password = null`, and the compose screen asks again.
  Undo (`restoreContact`, `restorePairing`) re-inserts rows with their original ids and creation
  times, so "the newest key" does not change; a deleted contact's ratchet sessions are not
  restorable and start afresh. Deleting or restoring a contact is one Room transaction, and
  deleting never has to read a key: a key that cannot be opened is deleted with the rest and counted
  in `RemovedContact.unrestorable` (an undo cannot bring back what nobody can read). Keys that fail
  to open are left out of the list and counted (`ContactBook.unreadableKeys()`), and the Contacts
  screen says "n keys unreadable".
- `lockStore` (`SealedLockStore`) and `settingsStore` (`SealedSettingsStore`): small files
  (`lock.sealed`, `settings.sealed`) next to the database, sealed with the data key, written
  atomically and flushed (`fsync`) before the move. A blob that exists but is empty or fails to open
  is reported as `StorageCorruptException`, never read as "no lock" or "first run": this holds for
  the settings too, because defaults say "not set up", which would walk past a stored lock.
  The settings file is a list of `name=value` lines. A value that is missing or not recognised
  reads as its default, so a file written before a setting existed still loads. The unlock timeout
  (`unlockTimeout=Off|One|Five|Fifteen`) is stored as the person's choice only; the deadline of an
  open unlock window and the fact that the app is unlocked are never written anywhere.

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

## When stored data cannot be read

`SessionState.load()` reports `Phase.Unreadable` when the lock or the settings cannot be read, and
the composition roots (`AppContainer` on Android, `main` on desktop) start in the same phase when
the data layer cannot be built at all (a missing Keystore key, a damaged key file). The screen says
the stored data cannot be read and offers one Act, `storage.reset` ("Erase everything"), gated on
typing `ERASE`. Erasing deletes the database, the sealed files and the key (on Android also the
Keystore key), then the process ends so the next launch is a clean first run. It cannot be undone,
which is why it is an alter with no inverse behind a typed gate rather than a dialog: see
[`../acts.md`](../acts.md).

A lock that exists always means the app starts locked, whatever the settings say, and onboarding's
"no lock" and "set the lock" refuse to run over an existing lock.
