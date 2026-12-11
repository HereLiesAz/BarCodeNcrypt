package com.hereliesaz.barcodencrypt.data

import com.hereliesaz.barcodencrypt.crypto.StorageCorruptException
import java.io.File
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * A blob in one file. Writes go to a temporary file in the same directory, are flushed to the
 * device (`FileChannel.force`), and are then moved into place, so a crash or power loss leaves
 * either the old value or the new one, never half of each and never an empty file.
 *
 * A file that exists but holds nothing is not "no value": a blob is never empty, so an empty file
 * is what an interrupted write on a file system without ordering guarantees leaves behind. It is
 * reported as [StorageCorruptException] rather than read as an absent value.
 */
class FileBlobStore(private val file: File) : BlobStore {
    override suspend fun read(): ByteArray? = withContext(Dispatchers.IO) {
        if (!file.exists()) return@withContext null
        val bytes = file.readBytes()
        if (bytes.isEmpty()) throw StorageCorruptException("stored file ${file.name} is empty")
        bytes
    }

    override suspend fun write(bytes: ByteArray) {
        require(bytes.isNotEmpty()) { "a blob is never empty" }
        withContext(Dispatchers.IO) { writeNow(bytes) }
    }

    private fun writeNow(bytes: ByteArray) {
        val dir = file.absoluteFile.parentFile
        Files.createDirectories(dir.toPath())
        val tmp = Files.createTempFile(dir.toPath(), file.name, ".tmp")
        try {
            FileChannel.open(tmp, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING).use { channel ->
                val buffer = ByteBuffer.wrap(bytes)
                while (buffer.hasRemaining()) channel.write(buffer)
                channel.force(true)
            }
            try {
                Files.move(tmp, file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmp, file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            Files.deleteIfExists(tmp)
        }
    }

    override suspend fun delete() {
        withContext(Dispatchers.IO) { Files.deleteIfExists(file.toPath()) }
    }
}

/** Named blobs as files in one directory. */
class FileBlobStores(private val dir: File) : BlobStores {
    override fun open(name: String): BlobStore = FileBlobStore(File(dir, name))
}
