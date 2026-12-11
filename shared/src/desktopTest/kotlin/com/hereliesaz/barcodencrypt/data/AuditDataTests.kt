package com.hereliesaz.barcodencrypt.data

import com.hereliesaz.barcodencrypt.crypto.FastArgon2
import com.hereliesaz.barcodencrypt.crypto.OpenedMessage
import com.hereliesaz.barcodencrypt.crypto.PasswordLock
import com.hereliesaz.barcodencrypt.crypto.StorageCorruptException
import com.hereliesaz.barcodencrypt.crypto.TestCrypto
import com.hereliesaz.barcodencrypt.state.SessionState
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/** What the audit found in the data layer, each pinned by a test that failed before the fix. */
class AuditDataTests {
    private val crypto = TestCrypto()
    private val dirs = mutableListOf<File>()
    private val layers = mutableListOf<DataLayer>()

    private fun newDir(): File = Files.createTempDirectory("bce-audit").toFile().also { dirs += it }

    private fun open(dir: File = newDir()): DataLayer = openDesktopDataLayer(dir, crypto).also { layers += it }

    @AfterTest
    fun cleanUp() {
        layers.forEach { runCatching { it.close() } }
        dirs.forEach { it.deleteRecursively() }
    }

    private fun message(contact: String, text: String = "plain", opens: Int = 1, max: Int? = 3, expires: Long? = crypto.now + 60_000) =
        OpenedMessage(text.encodeToByteArray(), opens, max, expires, contact, ByteArray(32) { 5 })

    private fun id(n: Int) = ByteArray(16) { n.toByte() }

    // ---- 2. opened messages go with their contact ---------------------------------------------

    @Test
    fun deletingAContactDeletesTheMessagesOpenedForIt() = runBlocking<Unit> {
        val data = open()
        val gone = data.contacts.create("Gone")
        val kept = data.contacts.create("Kept")
        data.openedMessageStore.put(id(1), message(gone.id))
        data.openedMessageStore.put(id(2), message(gone.id))
        data.openedMessageStore.put(id(3), message(kept.id))
        assertEquals(3, data.database.openedMessages().count())

        assertTrue(data.contacts.delete(gone.id))
        assertEquals(1, data.database.openedMessages().count())
        assertNull(data.openedMessageStore.get(id(1)))
        assertNotNull(data.openedMessageStore.get(id(3)))

        // Putting the contact back does not bring the plaintext back.
        assertTrue(data.contacts.restore(gone))
        assertNull(data.openedMessageStore.get(id(2)))
        assertEquals(1, data.database.openedMessages().count())
    }

    @Test
    fun aMessageCannotBeKeptForAContactThatDoesNotExist() = runBlocking<Unit> {
        val data = open()
        assertFailsWith<androidx.sqlite.SQLiteException> { data.openedMessageStore.put(id(1), message("nobody")) }
        Unit
    }

    // ---- 3. the metadata is authenticated -----------------------------------------------------

    @Test
    fun theOpenCounterAndTheMessageRoundTrip() = runBlocking<Unit> {
        val data = open()
        val c = data.contacts.create("C")
        data.openedMessageStore.put(id(1), message(c.id, "hello", opens = 2, max = 5, expires = 123L))
        val back = assertNotNull(data.openedMessageStore.get(id(1)))
        assertEquals("hello", back.plaintext.decodeToString())
        assertEquals(2, back.opens)
        assertEquals(5, back.openCountMax)
        assertEquals(123L, back.expiresAtMs)
        assertEquals(c.id, back.contactId)
        assertContentEquals(ByteArray(32) { 5 }, back.proof)
    }

    private fun tampered(row: OpenedMessageEntity, change: (OpenedMessageEntity) -> OpenedMessageEntity) = change(row)

    @Test
    fun editingAnyMetadataColumnIsReportedAsCorruption() = runBlocking<Unit> {
        val data = open()
        val c = data.contacts.create("C")
        val other = data.contacts.create("Other")
        val dao = data.database.openedMessages()
        data.openedMessageStore.put(id(1), message(c.id, max = 3, expires = crypto.now + 60_000))
        val row = assertNotNull(dao.get(id(1).toHex()))

        val edits = listOf<(OpenedMessageEntity) -> OpenedMessageEntity>(
            { OpenedMessageEntity(it.messageId, it.sealedPlaintext, it.openCountMax, null, it.contactId, it.proof) },
            { OpenedMessageEntity(it.messageId, it.sealedPlaintext, null, it.expiresAt, it.contactId, it.proof) },
            { OpenedMessageEntity(it.messageId, it.sealedPlaintext, 99, it.expiresAt, it.contactId, it.proof) },
            { OpenedMessageEntity(it.messageId, it.sealedPlaintext, it.openCountMax, it.expiresAt, other.id, it.proof) },
            { OpenedMessageEntity(it.messageId, it.sealedPlaintext, it.openCountMax, it.expiresAt, it.contactId, ByteArray(32) { 6 }) },
            {
                val flipped = it.sealedPlaintext.copyOf().also { b -> b[b.size - 1] = (b[b.size - 1].toInt() xor 1).toByte() }
                OpenedMessageEntity(it.messageId, flipped, it.openCountMax, it.expiresAt, it.contactId, it.proof)
            },
        )
        for ((index, edit) in edits.withIndex()) {
            dao.put(tampered(row, edit))
            assertFailsWith<StorageCorruptException>("edit $index") { data.openedMessageStore.get(id(1)) }
            dao.put(row)
            assertNotNull(data.openedMessageStore.get(id(1)), "the untouched row opens again after edit $index")
        }
    }

    // ---- 5. keys and files --------------------------------------------------------------------

    @Test
    fun anEmptyKeyFileIsCorruptAndIsNeverReplaced() {
        val file = File(newDir(), "data.key")
        file.writeBytes(ByteArray(0))
        assertFailsWith<StorageCorruptException> { FileDataKeyProvider(file, crypto).getOrCreate() }
        assertEquals(0, file.length(), "the damaged file is left for the person to decide about")
    }

    @Test
    fun aMissingKeyWithStoredDataIsCorruptNotANewKey() = runBlocking<Unit> {
        val dir = newDir()
        val first = open(dir)
        first.contacts.create("Someone")
        first.close()
        layers.clear()
        assertTrue(File(dir, "data.key").delete())

        assertFailsWith<StorageCorruptException> { openDesktopDataLayer(dir, crypto) }
        assertTrue(!File(dir, "data.key").exists(), "no new key was minted")
    }

    @Test
    fun anEmptyOrDamagedBlobIsCorruptNotAbsent() = runBlocking<Unit> {
        val dir = newDir()
        val blobs = FileBlobStores(dir)
        val store = blobs.open("x.sealed")
        assertNull(store.read())
        store.write(byteArrayOf(1, 2, 3))
        assertContentEquals(byteArrayOf(1, 2, 3), store.read())
        File(dir, "x.sealed").writeBytes(ByteArray(0))
        assertFailsWith<StorageCorruptException> { store.read() }
        assertFailsWith<IllegalArgumentException> { store.write(ByteArray(0)) }
    }

    @Test
    fun aDamagedSettingsFileNextToALockIsUnreadableNotFirstRun() = runBlocking<Unit> {
        val dir = newDir()
        val first = open(dir)
        val s1 = SessionState(first.lockStore, first.settingsStore, PasswordLock(crypto, FastArgon2), Dispatchers.Unconfined)
        s1.load()
        s1.draft.password = "long enough pw"
        s1.draft.confirm = "long enough pw"
        s1.setLock()
        first.close()
        layers.clear()

        File(dir, DataLayer.SETTINGS_BLOB).writeBytes(ByteArray(40) { 3 })
        val second = open(dir)
        val s2 = SessionState(second.lockStore, second.settingsStore, PasswordLock(crypto, FastArgon2), Dispatchers.Unconfined)
        s2.load()
        assertEquals(SessionState.Phase.Unreadable, s2.phase)
    }

    // ---- 14. the key file is created exactly once --------------------------------------------

    @Test
    fun aKeyAnotherProcessCreatedFirstWinsTheRace() {
        val file = File(newDir(), "data.key")
        val theirs = ByteArray(32) { 9 }
        val provider = FileDataKeyProvider(file, crypto, beforePublish = { file.writeBytes(theirs) })
        assertContentEquals(theirs, provider.getOrCreate())
        assertContentEquals(theirs, file.readBytes(), "the first key is never overwritten")
    }

    // ---- 7. the contact book -----------------------------------------------------------------

    @Test
    fun aDamagedKeyDoesNotBlockDeletingItsContact() = runBlocking<Unit> {
        val data = open()
        val book = data.contactBook
        val contact = book.addContact("Carol")
        val good = book.addPairing(contact.id, "good-value", null)
        data.database.barcodes().insert(
            BarcodeEntity(contactId = contact.id, label = "", sealedValue = ByteArray(40) { 1 }, keyType = KeyType.CUSTOM, createdAt = 1),
        )
        assertEquals(1, book.unreadableKeys().first())

        val removed = assertNotNull(book.removeContact(contact.id))
        assertEquals(listOf(good.id), removed.pairings.map { it.id })
        assertEquals(1, removed.unrestorable)
        assertNull(data.contacts.get(contact.id))
        assertEquals(0, data.database.barcodes().count())

        book.restoreContact(removed)
        assertEquals(listOf("good-value"), book.pairings().first().map { it.barcodeValue })
    }

    @Test
    fun concurrentPasswordUpdatesAreNotLost() = runBlocking<Unit> {
        val data = open()
        val book = data.contactBook
        val contact = book.addContact("Dave")
        coroutineScope {
            (1..60).map { n -> async(Dispatchers.Default) { book.addPairing(contact.id, "value-$n", "pw-$n") } }.awaitAll()
        }
        val held = book.pairings().first()
        assertEquals(60, held.size)
        assertTrue(held.all { it.password != null }, "every password survives concurrent updates")
    }
}
