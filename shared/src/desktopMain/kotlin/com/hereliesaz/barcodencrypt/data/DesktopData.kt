package com.hereliesaz.barcodencrypt.data

import androidx.room.Room
import androidx.room.RoomDatabase
import com.hereliesaz.barcodencrypt.crypto.CryptoProvider
import com.hereliesaz.barcodencrypt.crypto.JvmCryptoProvider
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermission
import java.nio.file.attribute.PosixFilePermissions

/**
 * The data key in a file in the app data directory, readable and writable by the owner only.
 * On a system without POSIX permissions (Windows) the file falls back to the owner-only flags
 * `java.io.File` offers, and the user's profile directory ACL does the rest.
 *
 * A file that exists but is the wrong size is an error, never replaced: replacing it would leave
 * every sealed column unreadable.
 */
class FileDataKeyProvider(
    private val file: File,
    private val crypto: CryptoProvider = JvmCryptoProvider(),
) : DataKeyProvider {
    @Synchronized
    override fun getOrCreate(): ByteArray {
        if (file.exists()) {
            val bytes = file.readBytes()
            check(bytes.size == DataKeyProvider.KEY_SIZE) { "data key file is ${bytes.size} bytes, expected ${DataKeyProvider.KEY_SIZE}" }
            return bytes
        }
        val dir = file.absoluteFile.parentFile
        Files.createDirectories(dir.toPath())
        restrictDirectory(dir)

        val key = crypto.randomBytes(DataKeyProvider.KEY_SIZE)
        val tmp = createOwnerOnlyTempFile(dir)
        try {
            tmp.toFile().writeBytes(key)
            try {
                Files.move(tmp, file.toPath(), StandardCopyOption.ATOMIC_MOVE)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmp, file.toPath())
            }
        } finally {
            Files.deleteIfExists(tmp)
        }
        return key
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
): DataLayer = DataLayer(
    database = desktopDatabaseBuilder(File(dir, DesktopPaths.DATABASE_NAME)).configured(),
    crypto = crypto,
    dataKeyProvider = FileDataKeyProvider(File(dir, DesktopPaths.DATA_KEY_NAME), crypto),
    blobs = FileBlobStores(dir),
)
