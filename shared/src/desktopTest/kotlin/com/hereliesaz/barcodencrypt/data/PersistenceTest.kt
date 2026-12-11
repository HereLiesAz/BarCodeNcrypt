package com.hereliesaz.barcodencrypt.data

import com.hereliesaz.barcodencrypt.crypto.FastArgon2
import com.hereliesaz.barcodencrypt.crypto.PasswordLock
import com.hereliesaz.barcodencrypt.crypto.StorageCorruptException
import com.hereliesaz.barcodencrypt.crypto.TestCrypto
import com.hereliesaz.barcodencrypt.ports.AppSettings
import com.hereliesaz.barcodencrypt.ports.OpensChoice
import com.hereliesaz.barcodencrypt.ports.TtlChoice
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/** The ports over real Room and real sealed files: what survives a restart, and what must not. */
class PersistenceTest {
    private val crypto = TestCrypto()
    private val dirs = mutableListOf<File>()
    private val layers = mutableListOf<DataLayer>()

    private fun newDir(): File = Files.createTempDirectory("bce-persist").toFile().also { dirs += it }

    private fun open(dir: File): DataLayer = openDesktopDataLayer(dir, crypto).also { layers += it }

    private fun DataLayer.reopen(dir: File): DataLayer {
        close()
        layers -= this
        return open(dir)
    }

    @AfterTest
    fun cleanUp() {
        layers.forEach { runCatching { it.close() } }
        dirs.forEach { it.deleteRecursively() }
    }

    @Test
    fun contactsAndKeysSurviveARestart() = runBlocking<Unit> {
        val dir = newDir()
        val first = open(dir)
        val alice = first.contactBook.addContact("Alice")
        val plain = first.contactBook.addPairing(alice.id, "9780201633610", null)
        val withPassword = first.contactBook.addPairing(alice.id, "0123456789", "hunter2")
        assertEquals("hunter2", withPassword.password)

        val second = first.reopen(dir)
        assertEquals(listOf(alice), second.contactBook.contacts().first())
        val keys = second.contactBook.pairings().first()
        assertEquals(listOf(plain.id, withPassword.id), keys.map { it.id })
        assertEquals(listOf("9780201633610", "0123456789"), keys.map { it.barcodeValue })
        assertFalse(keys[0].passwordRequired)
        assertNull(keys[0].password)
        // The password is gone, but the key remembers that it needs one.
        assertTrue(keys[1].passwordRequired)
        assertNull(keys[1].password)
    }

    @Test
    fun passwordsAreHeldInMemoryAndDroppedOnLock() = runBlocking<Unit> {
        val data = open(newDir())
        val contact = data.contactBook.addContact("Bob")
        val key = data.contactBook.addPairing(contact.id, "code", "pw-1")
        assertEquals("pw-1", data.contactBook.pairings().first().single().password)

        data.contactBook.forgetPasswords()
        val after = data.contactBook.pairings().first().single()
        assertNull(after.password)
        assertTrue(after.passwordRequired)

        data.contactBook.rememberPassword(key.id, "pw-2")
        assertEquals("pw-2", data.contactBook.pairings().first().single().password)
    }

    @Test
    fun noPasswordOrBarcodeReachesDiskInThePlain() = runBlocking<Unit> {
        val dir = newDir()
        val data = open(dir)
        val contact = data.contactBook.addContact("Carol")
        data.contactBook.addPairing(contact.id, "BARCODE-SENTINEL-4471", "PASSWORD-SENTINEL-9035")
        data.lockStore.save(PasswordLock(crypto, FastArgon2).create("LOCK-SENTINEL-2208"))
        data.close()
        layers -= data

        val sentinels = listOf("BARCODE-SENTINEL-4471", "PASSWORD-SENTINEL-9035", "LOCK-SENTINEL-2208")
        val files = dir.walkTopDown().filter { it.isFile }.toList()
        assertTrue(files.any { it.name.startsWith("barcodencrypt.db") }, "the database should be there: $files")
        files.forEach { file ->
            val text = file.readBytes().toString(Charsets.ISO_8859_1)
            sentinels.forEach { assertFalse(text.contains(it), "${file.name} holds $it") }
        }
    }

    @Test
    fun deletingAContactAndRestoringItIsExact() = runBlocking<Unit> {
        val dir = newDir()
        val data = open(dir)
        val book = data.contactBook
        val keep = book.addContact("Keep")
        val gone = book.addContact("Gone")
        val first = book.addPairing(gone.id, "first", "pw")
        val second = book.addPairing(gone.id, "second", null)
        val other = book.addPairing(keep.id, "other", null)

        val removed = assertNotNull(book.removeContact(gone.id))
        assertEquals(listOf(keep), book.contacts().first())
        assertEquals(listOf(other.id), book.pairings().first().map { it.id })
        assertEquals(listOf(first.id, second.id), removed.pairings.map { it.id })
        assertNull(book.removeContact(gone.id))

        book.restoreContact(removed)
        assertEquals(setOf(keep, gone), book.contacts().first().toSet())
        // The same ids, in the order they were made in, so "the newest key" does not change.
        assertEquals(listOf(first.id, second.id, other.id), book.pairings().first().map { it.id })
        assertEquals("pw", book.pairings().first().first().password)

        // Restoring twice adds nothing.
        book.restoreContact(removed)
        assertEquals(3, book.pairings().first().size)

        // And it is on disk, not just in the flow.
        val again = data.reopen(dir)
        assertEquals(listOf(first.id, second.id, other.id), again.contactBook.pairings().first().map { it.id })
    }

    @Test
    fun deletingAKeyAndRestoringItKeepsItsPlaceInTheOrder() = runBlocking<Unit> {
        val data = open(newDir())
        val book = data.contactBook
        val contact = book.addContact("Dee")
        val older = book.addPairing(contact.id, "older", null)
        val newer = book.addPairing(contact.id, "newer", null)

        val removed = assertNotNull(book.removePairing(older.id))
        assertEquals("older", removed.barcodeValue)
        assertEquals(listOf(newer.id), book.pairings().first().map { it.id })
        assertNull(book.removePairing(older.id))

        book.restorePairing(removed)
        assertEquals(listOf(older.id, newer.id), book.pairings().first().map { it.id })
        book.restorePairing(removed)
        assertEquals(2, book.pairings().first().size)
    }

    @Test
    fun restoringAKeyWhoseContactIsGoneDoesNothing() = runBlocking<Unit> {
        val data = open(newDir())
        val book = data.contactBook
        val contact = book.addContact("Eve")
        val key = book.addPairing(contact.id, "code", null)
        val removed = assertNotNull(book.removePairing(key.id))
        book.removeContact(contact.id)

        book.restorePairing(removed)
        assertTrue(book.pairings().first().isEmpty())
    }

    @Test
    fun theLockSurvivesARestartAndStillVerifies() = runBlocking<Unit> {
        val dir = newDir()
        val first = open(dir)
        assertNull(first.lockStore.load())
        val lock = PasswordLock(crypto, FastArgon2)
        val created = lock.create("correct horse")
        first.lockStore.save(created)

        val loaded = assertNotNull(open2(first, dir).lockStore.load())
        assertContentEquals(created.salt, loaded.salt)
        assertContentEquals(created.hash, loaded.hash)
        assertEquals(created.params, loaded.params)
        assertTrue(lock.verify("correct horse", loaded))
        assertFalse(lock.verify("wrong", loaded))
    }

    private fun open2(old: DataLayer, dir: File) = old.reopen(dir)

    @Test
    fun clearingTheLockRemovesIt() = runBlocking<Unit> {
        val dir = newDir()
        val data = open(dir)
        data.lockStore.save(PasswordLock(crypto, FastArgon2).create("password-1"))
        data.lockStore.clear()
        assertNull(data.lockStore.load())
        assertNull(data.reopen(dir).lockStore.load())
    }

    @Test
    fun aDamagedLockIsReportedNotTreatedAsNoLock() = runBlocking<Unit> {
        val dir = newDir()
        val data = open(dir)
        data.lockStore.save(PasswordLock(crypto, FastArgon2).create("password-1"))
        val file = File(dir, DataLayer.LOCK_BLOB)
        val bytes = file.readBytes()
        bytes[bytes.size - 1] = (bytes[bytes.size - 1].toInt() xor 1).toByte()
        file.writeBytes(bytes)

        assertFailsWith<StorageCorruptException> { data.lockStore.load() }
    }

    @Test
    fun aLockBlobCannotBeSwappedForTheSettingsBlob() = runBlocking<Unit> {
        val dir = newDir()
        val data = open(dir)
        data.settingsStore.save(AppSettings(onboarded = true))
        File(dir, DataLayer.SETTINGS_BLOB).copyTo(File(dir, DataLayer.LOCK_BLOB), overwrite = true)

        assertFailsWith<StorageCorruptException> { data.lockStore.load() }
    }

    @Test
    fun settingsRoundTripAndAreDefaultsWhenMissingButCorruptWhenDamaged() = runBlocking<Unit> {
        val dir = newDir()
        val data = open(dir)
        assertEquals(AppSettings(), data.settingsStore.load())

        val chosen = AppSettings(onboarded = true, ttl = TtlChoice.Week, opens = OpensChoice.Three, reduceMotion = true)
        data.settingsStore.save(chosen)
        assertEquals(chosen, data.reopen(dir).settingsStore.load())

        File(dir, DataLayer.SETTINGS_BLOB).writeBytes(ByteArray(40) { 7 })
        // Damaged is not "first run": defaults would walk past a lock stored beside them.
        assertFailsWith<StorageCorruptException> { layers.last().settingsStore.load() }
    }

    @Test
    fun settingsDecodingIgnoresUnknownNamesAndKeepsTheRest() {
        val decoded = SealedSettingsStore.decode("onboarded=true\nttl=Fortnight\nopens=Once\nextra\nreduceMotion=maybe\n")
        assertEquals(AppSettings(onboarded = true, ttl = TtlChoice.Forever, opens = OpensChoice.Once, reduceMotion = false), decoded)
    }

    @Test
    fun lockRecordEncodingRejectsMalformedInput() {
        val record = PasswordLock(crypto, FastArgon2).create("password-1")
        val bytes = SealedLockStore.encode(record)
        assertEquals(record.params, SealedLockStore.decode(bytes).params)
        assertFailsWith<IllegalArgumentException> { SealedLockStore.decode(bytes.copyOf(bytes.size - 1)) }
        assertFailsWith<IllegalArgumentException> { SealedLockStore.decode(bytes + byteArrayOf(0)) }
        assertFailsWith<IllegalArgumentException> { SealedLockStore.decode(byteArrayOf(9)) }
        assertFailsWith<IllegalArgumentException> { SealedLockStore.decode(ByteArray(0)) }
    }
}
