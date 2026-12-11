package com.hereliesaz.barcodencrypt.data

import com.hereliesaz.barcodencrypt.AppModel
import com.hereliesaz.barcodencrypt.Harness
import com.hereliesaz.barcodencrypt.ScriptedScanner
import com.hereliesaz.barcodencrypt.crypto.Envelope
import com.hereliesaz.barcodencrypt.crypto.FastArgon2
import com.hereliesaz.barcodencrypt.crypto.PasswordLock
import com.hereliesaz.barcodencrypt.crypto.SecureChannel
import com.hereliesaz.barcodencrypt.crypto.TestCrypto
import com.hereliesaz.barcodencrypt.ports.InMemoryClipboard
import com.hereliesaz.barcodencrypt.ports.ScanResult
import com.hereliesaz.barcodencrypt.state.OpenView
import com.hereliesaz.barcodencrypt.state.SessionState
import com.hereliesaz.conveyance.ActState
import com.hereliesaz.conveyance.Outcome
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking

/** The whole app model over real storage, closed and opened again as a restart would. */
class RestartFlowTest {
    private val crypto = TestCrypto()
    private val dir: File = Files.createTempDirectory("bce-restart").toFile()
    private val scopes = mutableListOf<CoroutineScope>()
    private val layers = mutableListOf<DataLayer>()

    @AfterTest
    fun cleanUp() {
        scopes.forEach { it.cancel() }
        layers.forEach { runCatching { it.close() } }
        dir.deleteRecursively()
    }

    private class Device(val data: DataLayer, val model: AppModel, val scanner: ScriptedScanner, val scope: CoroutineScope)

    private fun start(): Device {
        val data = openDesktopDataLayer(dir, crypto).also { layers += it }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default).also { scopes += it }
        val scanner = ScriptedScanner()
        val model = AppModel(
            scope = scope,
            channel = SecureChannel(crypto, data.sessionStore, data.openedMessageStore, FastArgon2),
            book = data.contactBook,
            lockStore = data.lockStore,
            settingsStore = data.settingsStore,
            lock = PasswordLock(crypto, FastArgon2),
            scanner = scanner,
            clipboard = InMemoryClipboard(),
            cpu = Dispatchers.Unconfined,
        )
        return Device(data, model, scanner, scope)
    }

    private fun Device.stop() {
        scope.cancel()
        data.close()
        layers -= data
    }

    private suspend fun until(what: String, check: () -> Boolean) {
        repeat(400) {
            if (check()) return
            delay(25)
        }
        fail("timed out waiting for $what")
    }

    @Test
    fun `contacts, keys, the lock and settings survive a restart, and key passwords do not`() = runBlocking<Unit> {
        val first = start()
        val m = first.model
        m.session.load()
        m.session.draft.password = "a long enough password"
        m.session.draft.confirm = "a long enough password"
        assertEquals(Outcome.Done, m.session.setLock())

        m.contacts.newName = "Bob"
        assertEquals(Outcome.Done, m.contacts.addContact())
        val bobId = m.contacts.contacts.single().id
        first.scanner.enqueue(ScanResult.Scanned("shared-barcode"))
        assertEquals(Outcome.Done, m.contacts.scanBarcode())
        m.contacts.draftPassword = "key-password"
        assertEquals(Outcome.Done, m.contacts.savePairing(bobId))
        until("the key to be stored") { m.contacts.keysOf(bobId).size == 1 }
        assertEquals("key-password", m.contacts.keysOf(bobId).single().password)
        first.stop()

        // A new process.
        val second = start()
        val s = second.model
        s.session.load()
        assertEquals(SessionState.Phase.Locked, s.session.phase)
        s.session.draft.current = "not it"
        assertIs<Outcome.Failed>(s.session.unlock())
        s.session.draft.current = "a long enough password"
        assertEquals(Outcome.Done, s.session.unlock())
        assertEquals(SessionState.Phase.Ready, s.session.phase)

        until("the stored key") { s.contacts.pairings.isNotEmpty() && s.contacts.contacts.isNotEmpty() }
        assertEquals("Bob", s.contacts.contact(bobId)?.name)
        val key = s.contacts.keysOf(bobId).single()
        assertEquals("shared-barcode", key.barcodeValue)
        assertNull(key.password, "passwords are never persisted")
        assertTrue(key.passwordRequired)

        // Writing needs the password again, once.
        s.compose.chooseRecipient(bobId)
        s.compose.text = "hello after a restart"
        assertTrue(s.compose.needsKeyPassword)
        assertEquals("key.password", assertIs<ActState.Blocked>(s.composeActs.encrypt.state()).gate.id)
        assertIs<Outcome.Failed>(s.compose.encrypt())

        s.compose.keyPassword = "key-password"
        assertEquals(ActState.Ready, s.composeActs.encrypt.state())
        assertEquals(Outcome.Done, s.compose.encrypt())
        val token = assertNotNull(s.compose.output)
        assertTrue(token.startsWith(Envelope.PREFIX))
        assertTrue(!s.compose.needsKeyPassword, "held in memory for the rest of the unlocked session")

        // The other person, who holds the same barcode and password, can read it.
        val bob = Harness(CoroutineScope(SupervisorJob()).also { scopes += it }, crypto)
        bob.contactWithKey("Alice", "shared-barcode", "key-password")
        until("the other device's keys") { bob.model.contacts.pairings.isNotEmpty() }
        bob.model.open.input = token
        assertEquals(ActState.Settled, bob.model.openActs.open.engage())
        assertEquals("hello after a restart", assertIs<OpenView.Opened>(bob.model.open.view).text)

        // Locking drops the password again.
        assertEquals(Outcome.Done, s.session.lockNow())
        until("the password to be dropped") { s.contacts.keysOf(bobId).single().password == null }
        assertTrue(s.compose.needsKeyPassword)
        second.stop()
    }

    @Test
    fun `settings chosen before a restart are there after it`() = runBlocking<Unit> {
        val first = start()
        first.model.session.load()
        first.model.session.declineLock()
        first.model.session.updateSettings(first.model.session.settings.copy(reduceMotion = true))
        first.stop()

        val second = start()
        second.model.session.load()
        assertEquals(SessionState.Phase.Ready, second.model.session.phase)
        assertTrue(second.model.session.settings.reduceMotion)
        assertTrue(second.model.session.settings.onboarded)
        second.stop()
    }
}
