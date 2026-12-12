package com.hereliesaz.barcodencrypt.data

import com.hereliesaz.barcodencrypt.crypto.Argon2Params
import com.hereliesaz.barcodencrypt.crypto.LockRecord
import com.hereliesaz.barcodencrypt.crypto.StorageCorruptException
import com.hereliesaz.barcodencrypt.ports.AppSettings
import com.hereliesaz.barcodencrypt.ports.AppSettingsStore
import com.hereliesaz.barcodencrypt.ports.LockStore
import com.hereliesaz.barcodencrypt.ports.OpensChoice
import com.hereliesaz.barcodencrypt.ports.TtlChoice
import com.hereliesaz.barcodencrypt.ports.UnlockTimeout

/** One small named value on disk. Writes replace the whole value atomically. */
interface BlobStore {
    suspend fun read(): ByteArray?
    suspend fun write(bytes: ByteArray)
    suspend fun delete()
}

/** Where a platform keeps its named blobs. */
fun interface BlobStores {
    fun open(name: String): BlobStore
}

/**
 * The lock's salted Argon2id hash, sealed with the data key and kept in a [BlobStore].
 *
 * A blob that cannot be opened is reported as [StorageCorruptException], never read as "no lock":
 * silently dropping the lock would open the app to anyone who could damage a file.
 */
class SealedLockStore(private val blob: BlobStore, private val sealer: FieldSealer) : LockStore {
    override suspend fun load(): LockRecord? {
        val sealed = blob.read() ?: return null
        val plain = sealer.open(sealed, AAD) ?: throw StorageCorruptException("stored lock failed authentication")
        return try {
            decode(plain)
        } catch (failure: IllegalArgumentException) {
            throw StorageCorruptException("stored lock is malformed", failure)
        }
    }

    override suspend fun save(record: LockRecord) {
        blob.write(sealer.seal(encode(record), AAD))
    }

    override suspend fun clear() {
        blob.delete()
    }

    internal companion object {
        private val AAD = aad("lock")
        private const val VERSION = 1

        fun encode(record: LockRecord): ByteArray {
            val p = record.params
            val out = ArrayList<Byte>()
            out += VERSION.toByte()
            listOf(p.iterations, p.memoryKiB, p.parallelism, p.length).forEach { out += it.toBytes() }
            out += record.salt.size.toBytes()
            out += record.salt.toList()
            out += record.hash.size.toBytes()
            out += record.hash.toList()
            return out.toByteArray()
        }

        fun decode(bytes: ByteArray): LockRecord {
            require(bytes.isNotEmpty() && bytes[0].toInt() == VERSION) { "unknown lock record version" }
            var at = 1
            fun int(): Int {
                require(at + 4 <= bytes.size) { "truncated" }
                val v = bytes.readInt(at)
                at += 4
                return v
            }

            fun blob(): ByteArray {
                val n = int()
                require(n in 0..MAX_BLOB && at + n <= bytes.size) { "bad length" }
                return bytes.copyOfRange(at, at + n).also { at += n }
            }

            val params = Argon2Params(iterations = int(), memoryKiB = int(), parallelism = int(), length = int())
            val salt = blob()
            val hash = blob()
            require(at == bytes.size) { "trailing bytes" }
            return LockRecord(salt, hash, params)
        }

        private const val MAX_BLOB = 1024

        private fun Int.toBytes(): List<Byte> = listOf((this ushr 24).toByte(), (this ushr 16).toByte(), (this ushr 8).toByte(), toByte())

        private fun ByteArray.readInt(at: Int): Int =
            ((this[at].toInt() and 0xFF) shl 24) or ((this[at + 1].toInt() and 0xFF) shl 16) or
                ((this[at + 2].toInt() and 0xFF) shl 8) or (this[at + 3].toInt() and 0xFF)
    }
}

/**
 * Settings, sealed with the data key. They are not secret, but sealing them means the file cannot
 * be edited (for instance to flip `onboarded`) without the key.
 *
 * A missing file is the defaults (first run). A file that exists but cannot be opened is reported
 * as [StorageCorruptException], never read as defaults: defaults say "not set up", which would
 * walk straight past a lock that is stored next to them. An unknown value inside a file that did
 * open falls back to its default.
 */
class SealedSettingsStore(private val blob: BlobStore, private val sealer: FieldSealer) : AppSettingsStore {
    override suspend fun load(): AppSettings {
        val sealed = blob.read() ?: return AppSettings()
        val plain = sealer.open(sealed, AAD) ?: throw StorageCorruptException("stored settings failed authentication")
        return decode(plain.decodeToString())
    }

    override suspend fun save(settings: AppSettings) {
        blob.write(sealer.seal(encode(settings).encodeToByteArray(), AAD))
    }

    internal companion object {
        private val AAD = aad("settings")

        fun encode(s: AppSettings): String =
            "onboarded=${s.onboarded}\nttl=${s.ttl.name}\nopens=${s.opens.name}\nreduceMotion=${s.reduceMotion}\nunlockTimeout=${s.unlockTimeout.name}\n" +
                "overlay=${s.overlayEnabled}\nassistant=${s.assistantEnabled}\nnotifications=${s.notificationsEnabled}\n"

        fun decode(text: String): AppSettings {
            val values = text.lineSequence().mapNotNull { line ->
                val at = line.indexOf('=')
                if (at <= 0) null else line.substring(0, at) to line.substring(at + 1)
            }.toMap()
            val defaults = AppSettings()
            return AppSettings(
                onboarded = values["onboarded"]?.toBooleanStrictOrNull() ?: defaults.onboarded,
                ttl = TtlChoice.entries.firstOrNull { it.name == values["ttl"] } ?: defaults.ttl,
                opens = OpensChoice.entries.firstOrNull { it.name == values["opens"] } ?: defaults.opens,
                reduceMotion = values["reduceMotion"]?.toBooleanStrictOrNull() ?: defaults.reduceMotion,
                // Anything unrecognised is Off, never a longer window.
                unlockTimeout = UnlockTimeout.entries.firstOrNull { it.name == values["unlockTimeout"] } ?: defaults.unlockTimeout,
                overlayEnabled = values["overlay"]?.toBooleanStrictOrNull() ?: defaults.overlayEnabled,
                assistantEnabled = values["assistant"]?.toBooleanStrictOrNull() ?: defaults.assistantEnabled,
                notificationsEnabled = values["notifications"]?.toBooleanStrictOrNull() ?: defaults.notificationsEnabled,
            )
        }
    }
}
