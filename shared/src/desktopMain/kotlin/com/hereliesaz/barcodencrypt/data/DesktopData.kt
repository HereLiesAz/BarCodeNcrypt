package com.hereliesaz.barcodencrypt.data

import androidx.room.Room
import androidx.room.RoomDatabase
import com.hereliesaz.barcodencrypt.crypto.CryptoProvider
import com.hereliesaz.barcodencrypt.crypto.JvmCryptoProvider
import com.hereliesaz.barcodencrypt.crypto.StorageCorruptException
import java.io.File
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFilePermission
import java.nio.file.attribute.PosixFilePermissions

/**
 * The data key in a file in the app data directory, readable and writable by the owner only.
 * On a system without POSIX permissions (Windows) the file falls back to the owner-only flags
 * `java.io.File` offers. Those flags are NOT an access control on Windows: `setReadable` and
 * `setWritable` do not change the ACL, so the file is protected only by the ACL the user's profile
 * directory already has. See `docs/data/storage.md`.
 *
 * A file that exists but is the wrong size (including empty) is [StorageCorruptException], never
 * replaced: replacing it would leave every sealed column unreadable.
 *
 * Creation is safe against another process doing the same at the same moment: the new key is
 * written and flushed to a temporary file, then published with an operation that fails when the
 * key file already exists (a hard link, or a move that does not replace). The loser reads the
 * winner's key and returns that, so two processes never end up with different keys.
 */
class FileDataKeyProvider(
    private val file: File,
    private val crypto: CryptoProvider = JvmCryptoProvider(),
    private val beforePublish: () -> Unit = {},
    /** True when anything sealed with a data key is already stored: a new key would orphan it. */
    private val dataExists: () -> Boolean = { false },
) : DataKeyProvider {
    @Synchronized
    override fun getOrCreate(): ByteArray {
        if (file.exists()) return readExisting()
        if (dataExists()) throw StorageCorruptException("the data key file is missing but stored data exists")
        val dir = file.absoluteFile.parentFile
        Files.createDirectories(dir.toPath())
        restrictDirectory(dir)

        val key = crypto.randomBytes(DataKeyProvider.KEY_SIZE)
        val tmp = createOwnerOnlyTempFile(dir)
        try {
            FileChannel.open(tmp, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING).use { channel ->
                val buffer = ByteBuffer.wrap(key)
                while (buffer.hasRemaining()) channel.write(buffer)
                channel.force(true)
            }
            beforePublish()
            try {
                publishWithoutReplacing(tmp)
            } catch (_: FileAlreadyExistsException) {
                // Another process created the key first. Its key is the key.
                return readExisting()
            }
        } finally {
            Files.deleteIfExists(tmp)
        }
        return key
    }

    private fun readExisting(): ByteArray {
        val bytes = file.readBytes()
        if (bytes.size != DataKeyProvider.KEY_SIZE) {
            throw StorageCorruptException("data key file is ${bytes.size} bytes, expected ${DataKeyProvider.KEY_SIZE}")
        }
        return bytes
    }

    /** Makes [tmp] the key file only if there is none yet; throws [FileAlreadyExistsException] otherwise. */
    private fun publishWithoutReplacing(tmp: java.nio.file.Path) {
        try {
            Files.createLink(file.toPath(), tmp)
        } catch (_: UnsupportedOperationException) {
            Files.move(tmp, file.toPath())
        } catch (exists: FileAlreadyExistsException) {
            throw exists
        } catch (_: java.io.IOException) {
            // A file system without hard links: a move that refuses to replace.
            Files.move(tmp, file.toPath())
        }
    }

    private fun createOwnerOnlyTempFile(dir: File): java.nio.file.Path = try {
        Files.createTempFile(dir.toPath(), "data-key", ".tmp", PosixFilePermissions.asFileAttribute(OWNER_ONLY_FILE))
    } catch (_: UnsupportedOperationException) {
        Files.createTempFile(dir.toPath(), "data-key", ".tmp").also { ownerOnlyFlags(it.toFile()) }
    }

    private fun restrictDirectory(dir: File) {
        try {
            Files.setPosixFilePermissions(dir.toPath(), OWNER_ONLY_DIR)
        } catch (_: UnsupportedOperationException) {
            ownerOnlyFlags(dir)
        }
    }

    private fun ownerOnlyFlags(f: File) {
        f.setReadable(false, false)
        f.setWritable(false, false)
        f.setReadable(true, true)
        f.setWritable(true, true)
    }

    private companion object {
        val OWNER_ONLY_FILE = setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE)
        val OWNER_ONLY_DIR = setOf(
            PosixFilePermission.OWNER_READ,
            PosixFilePermission.OWNER_WRITE,
            PosixFilePermission.OWNER_EXECUTE,
        )
    }
}

object DesktopPaths {
    const val DATABASE_NAME = "barcodencrypt.db"
    const val DATA_KEY_NAME = "data.key"

    /** Per-user app data directory: `%APPDATA%`, `~/Library/Application Support`, or `$XDG_DATA_HOME`. */
    fun dataDir(): File {
        val home = System.getProperty("user.home")
        val os = System.getProperty("os.name").lowercase()
        return when {
            "win" in os -> File(System.getenv("APPDATA") ?: "$home/AppData/Roaming", "BarCodeNcrypt")
            "mac" in os -> File(home, "Library/Application Support/BarCodeNcrypt")
            else -> File(System.getenv("XDG_DATA_HOME")?.takeIf { it.isNotBlank() } ?: "$home/.local/share", "barcodencrypt")
        }
    }
}

/** The Room builder for a database file. The parent directory is created. */
fun desktopDatabaseBuilder(file: File): RoomDatabase.Builder<AppDatabase> {
    file.absoluteFile.parentFile?.mkdirs()
    return Room.databaseBuilder<AppDatabase>(name = file.absolutePath)
}

/** Opens the database and key in [dir]. */
fun openDesktopDataLayer(
    dir: File = DesktopPaths.dataDir(),
    crypto: CryptoProvider = JvmCryptoProvider(),
): DataLayer {
    val stored = listOf(DesktopPaths.DATABASE_NAME, DataLayer.LOCK_BLOB, DataLayer.SETTINGS_BLOB).map { File(dir, it) }
    return DataLayer(
        database = desktopDatabaseBuilder(File(dir, DesktopPaths.DATABASE_NAME)).configured(),
        crypto = crypto,
        dataKeyProvider = FileDataKeyProvider(File(dir, DesktopPaths.DATA_KEY_NAME), crypto, dataExists = { stored.any { it.exists() } }),
        blobs = FileBlobStores(dir),
    )
}

/**
 * Erases everything stored in [dir]: the database, the sealed lock and settings, and the key file.
 * The person's deliberate choice after the app reported its stored data unreadable; it cannot be
 * undone. Close the [DataLayer] first, if there is one.
 */
fun wipeDesktopData(dir: File = DesktopPaths.dataDir()) {
    dir.listFiles()?.forEach { file ->
        val name = file.name
        if (name.startsWith(DesktopPaths.DATABASE_NAME) || name == DesktopPaths.DATA_KEY_NAME ||
            name == DataLayer.LOCK_BLOB || name == DataLayer.SETTINGS_BLOB || name.endsWith(".tmp")
        ) {
            file.delete()
        }
    }
}
