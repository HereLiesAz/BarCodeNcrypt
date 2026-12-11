package com.hereliesaz.barcodencrypt.data

import com.hereliesaz.barcodencrypt.crypto.FastArgon2
import com.hereliesaz.barcodencrypt.crypto.OpenResult
import com.hereliesaz.barcodencrypt.crypto.OpenedMessage
import com.hereliesaz.barcodencrypt.crypto.Pairing
import com.hereliesaz.barcodencrypt.crypto.SecureChannel
import com.hereliesaz.barcodencrypt.crypto.StorageCorruptException
import com.hereliesaz.barcodencrypt.crypto.StoredSession
import com.hereliesaz.barcodencrypt.crypto.TestCrypto
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

private fun om(text: String, opens: Int, max: Int?, expires: Long?) =
    OpenedMessage(text.encodeToByteArray(), opens, max, expires, "c", ByteArray(32) { 5 })

class DataLayerTest {
    private val crypto = TestCrypto()
    private val dirs = mutableListOf<File>()
    private val layers = mutableListOf<DataLayer>()

    private fun newDir(): File = Files.createTempDirectory("bce-data").toFile().also { dirs += it }

    private fun open(dir: File = newDir()): DataLayer = openDesktopDataLayer(dir, crypto).also { layers += it }

    @AfterTest
    fun cleanUp() {
        layers.forEach { runCatching { it.close() } }
        dirs.forEach { it.deleteRecursively() }
    }

    @Test
    fun contactsAndBarcodesRoundTripWithSealedValues() = runBlocking<Unit> {
        val data = open()
        val alice = data.contacts.create("Alice")
        val info = data.barcodes.add(alice.id, "book", "9780201633610", KeyType.PRODUCT_CODE)
        assertEquals("9780201633610", data.barcodes.reveal(info.id))
        assertEquals(listOf("9780201633610"), data.barcodes.valuesFor(alice.id))
        assertEquals(listOf(info), data.barcodes.forContact(alice.id))
        assertEquals(listOf(alice), data.contacts.observeAll().first())
        assertEquals(listOf(info), data.barcodes.observeForContact(alice.id).first())

        val stored = data.database.barcodes().get(info.id)!!
        assertTrue(!stored.sealedValue.decodeToString().contains("9780201633610"))
        assertTrue(data.contacts.rename(alice.id, "Alicia"))
        assertEquals("Alicia", data.contacts.get(alice.id)?.name)
    }

    @Test
    fun aSealedValueMovedToAnotherContactDoesNotOpen() = runBlocking<Unit> {
        val data = open()
        val a = data.contacts.create("A")
        val b = data.contacts.create("B")
        val info = data.barcodes.add(a.id, "x", "SECRET-VALUE")
        val row = data.database.barcodes().get(info.id)!!
        val moved = data.database.barcodes().insert(
            BarcodeEntity(contactId = b.id, label = "moved", sealedValue = row.sealedValue, keyType = row.keyType, createdAt = 0),
        )
        assertFailsWith<SealedFieldException> { data.barcodes.reveal(moved) }
        assertEquals(emptyList(), data.barcodes.valuesFor(b.id))
    }

    @Test
    fun rawDatabaseBytesHoldNoPlaintextBarcodeOrMessage() = runBlocking<Unit> {
        val dir = newDir()
        val data = open(dir)
        val marker = "9780201633610-PLAINTEXT-MARKER"
        val message = "the-meeting-is-at-noon-MESSAGE-MARKER"
        val c = data.contacts.create("VisibleContactName")
        data.barcodes.add(c.id, "label", marker)
        data.sessionStore.save(c.id, StoredSession(ByteArray(16) { 7 }, message.encodeToByteArray(), 1))
        data.contacts.create("Opened", id = "c")
        data.openedMessageStore.put(ByteArray(16) { 9 }, om(message, 1, null, null))
        data.close()
        layers.clear()

        val files = dir.listFiles()!!.filter { it.name.startsWith("barcodencrypt.db") }
        assertTrue(files.isNotEmpty())
        val all = files.joinToString("") { it.readBytes().toString(Charsets.ISO_8859_1) }
        // The scan works: unsealed columns are visible. The sensitive ones are not.
        assertTrue(all.contains("VisibleContactName"), "scan must see plaintext columns")
        assertTrue(!all.contains(marker))
        assertTrue(!all.contains("PLAINTEXT-MARKER"))
        assertTrue(!all.contains("MESSAGE-MARKER"))
        assertTrue(!dir.listFiles()!!.first { it.name == "data.key" }.readBytes().toString(Charsets.ISO_8859_1).contains(marker))
    }

    @Test
    fun dataSurvivesReopeningAndTheKeyIsStable() = runBlocking<Unit> {
        val dir = newDir()
        val first = open(dir)
        val c = first.contacts.create("Bob")
        val b = first.barcodes.add(c.id, "l", "VALUE-1")
        first.close()
        layers.clear()

        val second = open(dir)
        assertEquals("VALUE-1", second.barcodes.reveal(b.id))
    }

    @Test
    fun keyFileIsOwnerOnlyAndRefusesAWrongSize() {
        val dir = newDir()
        val file = File(dir, "k/data.key")
        val provider = FileDataKeyProvider(file, crypto)
        val key = provider.getOrCreate()
        assertEquals(32, key.size)
        assertContentEquals(key, FileDataKeyProvider(file, crypto).getOrCreate())
        if (file.toPath().fileSystem.supportedFileAttributeViews().contains("posix")) {
            assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file.toPath())))
        }
        file.writeBytes(ByteArray(5))
        assertFailsWith<StorageCorruptException> { FileDataKeyProvider(file, crypto).getOrCreate() }
    }

    @Test
    fun deletingAContactCascadesToBarcodesAndSessions() = runBlocking<Unit> {
        val data = open()
        val keep = data.contacts.create("Keep")
        val drop = data.contacts.create("Drop")
        data.barcodes.add(drop.id, "l", "v1")
        data.barcodes.add(keep.id, "l", "v2")
        data.sessionStore.save(drop.id, StoredSession(ByteArray(16) { 1 }, byteArrayOf(1), 1))
        data.sessionStore.save(keep.id, StoredSession(ByteArray(16) { 2 }, byteArrayOf(2), 1))

        assertTrue(data.contacts.delete(drop.id))
        assertEquals(1, data.database.barcodes().count())
        assertEquals(1, data.database.sessions().count())
        assertEquals(emptyList(), data.sessionStore.sessions(drop.id))
        assertEquals(1, data.sessionStore.sessions(keep.id).size)
    }

    @Test
    fun savingASessionForAnUnknownContactIsRefused() = runBlocking<Unit> {
        val data = open()
        assertFailsWith<androidx.sqlite.SQLiteException> { data.sessionStore.save("nobody", StoredSession(ByteArray(16), byteArrayOf(1), 1)) }
    }

    @Test
    fun sessionSaveReplacesTheSameSessionAndKeepsDifferentOnes() = runBlocking<Unit> {
        val data = open()
        val c = data.contacts.create("C")
        val s1 = ByteArray(16) { 1 }
        data.sessionStore.save(c.id, StoredSession(s1, byteArrayOf(1), 10))
        data.sessionStore.save(c.id, StoredSession(s1, byteArrayOf(2), 20))
        data.sessionStore.save(c.id, StoredSession(ByteArray(16) { 3 }, byteArrayOf(3), 30))
        val all = data.sessionStore.sessions(c.id)
        assertEquals(2, all.size)
        val replaced = all.first { it.sessionId.contentEquals(s1) }
        assertContentEquals(byteArrayOf(2), replaced.state)
        assertEquals(20, replaced.updatedAtMs)
    }

    @Test
    fun aTamperedSessionRowIsReportedNotHidden() = runBlocking<Unit> {
        val data = open()
        val c = data.contacts.create("C")
        data.sessionStore.save(c.id, StoredSession(ByteArray(16) { 1 }, byteArrayOf(1, 2, 3), 1))
        val row = data.database.sessions().forContact(c.id).single()
        val bad = row.sealedState.copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }
        data.database.sessions().put(SessionEntity(contactId = c.id, sessionId = row.sessionId, sealedState = bad, updatedAt = 1))
        assertFailsWith<StorageCorruptException> { data.sessionStore.sessions(c.id) }
    }

    @Test
    fun expiredOpenedMessagesArePurgedAndOthersKept() = runBlocking<Unit> {
        val data = open()
        val store = data.openedMessageStore
        data.contacts.create("Opened", id = "c")
        fun id(n: Int) = ByteArray(16) { n.toByte() }
        store.put(id(1), om("old", 1, null, crypto.now - 1))
        store.put(id(2), om("fresh", 1, 3, crypto.now + 60_000))
        store.put(id(3), om("forever", 2, null, null))

        assertEquals(1, data.purgeExpired())
        assertNull(store.get(id(1)))
        assertEquals("fresh", store.get(id(2))!!.plaintext.decodeToString())
        assertEquals(3, store.get(id(2))!!.openCountMax)
        assertEquals("c", store.get(id(2))!!.contactId)
        assertContentEquals(ByteArray(32) { 5 }, store.get(id(2))!!.proof)
        assertEquals(2, store.get(id(3))!!.opens)

        crypto.now += 120_000
        assertEquals(1, data.purgeExpired())
        assertNotNull(store.get(id(3)))
        assertEquals(1, data.database.openedMessages().count())
    }

    @Test
    fun twoDatabasesDriveARealSecureChannelEndToEnd() = runBlocking<Unit> {
        val alice = open()
        val bob = open()
        // Each side calls the other by its own local handle, which is its contact id.
        val bobForAlice = alice.contacts.create("Bob", id = "bob")
        val aliceForBob = bob.contacts.create("Alice", id = "alice")
        val aliceChannel = SecureChannel(crypto, alice.sessionStore, alice.openedMessageStore, FastArgon2)
        val bobChannel = SecureChannel(crypto, bob.sessionStore, bob.openedMessageStore, FastArgon2)
        val code = "9780201633610"
        alice.barcodes.add(bobForAlice.id, "shared", code)
        bob.barcodes.add(aliceForBob.id, "shared", code)

        fun pairing(d: DataLayer, contact: String) =
            d.let { Pairing(contact, runBlocking { it.barcodes.valuesFor(contact) }.single(), "pw") }

        val token = aliceChannel.seal(pairing(alice, "bob"), "hello bob")
        val opened = assertIs<OpenResult.Opened>(bobChannel.open(token, listOf(pairing(bob, "alice"))))
        assertEquals("hello bob", opened.text)

        val reply = bobChannel.seal(pairing(bob, "alice"), "hello alice")
        assertEquals("hello alice", assertIs<OpenResult.Opened>(aliceChannel.open(reply, listOf(pairing(alice, "bob")))).text)

        // Re-opening comes from the sealed copy: the ratchet key is gone.
        assertEquals("hello bob", assertIs<OpenResult.Opened>(bobChannel.open(token, listOf(pairing(bob, "alice")))).text)

        // A new process over the same files continues the same sessions.
        assertEquals(1, alice.sessionStore.sessions("bob").size)
        val again = aliceChannel.seal(pairing(alice, "bob"), "second")
        assertEquals("second", assertIs<OpenResult.Opened>(bobChannel.open(again, listOf(pairing(bob, "alice")))).text)
        assertEquals(1, alice.sessionStore.sessions("bob").size)
    }

    @Test
    fun schemaIsExportedAndCheckedIn() {
        val dir = File("schemas")
        assertTrue(dir.isDirectory, "shared/schemas must exist (run from the shared module)")
        val v1 = dir.walkTopDown().filter { it.isFile && it.name == "1.json" }.toList()
        assertTrue(v1.isNotEmpty(), "no exported 1.json under ${dir.absolutePath}")
        val text = v1.first().readText()
        for (table in listOf("contacts", "barcodes", "sessions", "opened_messages")) {
            assertTrue(text.contains("\"tableName\": \"$table\""), "schema lacks $table")
        }
        assertTrue(!text.contains("password"))
    }
}
