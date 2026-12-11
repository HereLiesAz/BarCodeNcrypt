package com.hereliesaz.barcodencrypt

import com.hereliesaz.barcodencrypt.crypto.FastArgon2
import com.hereliesaz.barcodencrypt.crypto.LockRecord
import com.hereliesaz.barcodencrypt.crypto.PasswordLock
import com.hereliesaz.barcodencrypt.crypto.StorageCorruptException
import com.hereliesaz.barcodencrypt.crypto.TestCrypto
import com.hereliesaz.barcodencrypt.ports.AppSettings
import com.hereliesaz.barcodencrypt.ports.AppSettingsStore
import com.hereliesaz.barcodencrypt.ports.InMemoryLockStore
import com.hereliesaz.barcodencrypt.ports.InMemorySettingsStore
import com.hereliesaz.barcodencrypt.ports.LockStore
import com.hereliesaz.barcodencrypt.ports.StorageReset
import com.hereliesaz.barcodencrypt.state.SessionState
import com.hereliesaz.barcodencrypt.state.SessionState.Phase
import com.hereliesaz.barcodencrypt.acts.SessionActs
import com.hereliesaz.barcodencrypt.text.TextResult
import com.hereliesaz.conveyance.ActState
import com.hereliesaz.conveyance.Refusal
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest

/** A text field whose reads and writes can be held back, to test what happens while one is in flight. */
private class GatedTarget(var text: String) : com.hereliesaz.barcodencrypt.text.TextTarget {
    override val editable: Boolean = true
    var readGate: CompletableDeferred<Unit>? = null
    var replaceGate: CompletableDeferred<Unit>? = null
    var replaces = 0

    override suspend fun read(): com.hereliesaz.barcodencrypt.text.TextSnapshot? {
        readGate?.await()
        return com.hereliesaz.barcodencrypt.text.TextSnapshot(text, 0, text.length)
    }

    override suspend fun replace(start: Int, end: Int, with: String): Boolean {
        replaceGate?.await()
        replaces++
        text = text.substring(0, start) + with + text.substring(end)
        return true
    }
}

private class FailingLockStore : LockStore {
    override suspend fun load(): LockRecord? = throw StorageCorruptException("damaged")
    override suspend fun save(record: LockRecord) = Unit
    override suspend fun clear() = Unit
}

private class FailingSettingsStore : AppSettingsStore {
    override suspend fun load(): AppSettings = throw StorageCorruptException("damaged")
    override suspend fun save(settings: AppSettings) = Unit
}

@OptIn(ExperimentalCoroutinesApi::class)
class AuditFixTests {

    private suspend fun Harness.ready(): Harness {
        model.session.load()
        model.sessionActs.onboardDecline.engage()
        assertEquals(Phase.Ready, model.session.phase)
        return this
    }

    private suspend fun readyPair(scope: CoroutineScope): Pair<Harness, Harness> {
        val clock = TestCrypto()
        val alice = Harness(scope, clock)
        val bob = Harness(scope, clock)
        alice.contactWithKey("Bob", "shared-barcode")
        bob.contactWithKey("Alice", "shared-barcode")
        alice.ready()
        bob.ready()
        return alice to bob
    }

    // ---- 1. in-flight guard -------------------------------------------------------------------

    @Test
    fun `a second tap while an operation runs is ignored and busy is shown`() = runTest(UnconfinedTestDispatcher()) {
        val (alice, _) = readyPair(backgroundScope)
        val text = alice.model.text
        val field = GatedTarget("secret")
        text.attach(field)
        field.readGate = CompletableDeferred()

        val first = async { text.encrypt() }
        assertTrue(text.busy)
        assertEquals(TextResult.Busy, text.encrypt())
        assertEquals(TextResult.Busy, text.decrypt())

        field.readGate!!.complete(Unit)
        assertIs<TextResult.Encrypted>(first.await())
        assertFalse(text.busy)
        assertEquals(1, field.replaces, "only the first tap wrote")
    }

    @Test
    fun `detaching while the field is being read stops the write`() = runTest(UnconfinedTestDispatcher()) {
        val (alice, _) = readyPair(backgroundScope)
        val text = alice.model.text
        val old = GatedTarget("secret")
        text.attach(old)
        old.readGate = CompletableDeferred()

        val first = async { text.encrypt() }
        text.detach()
        val other = GatedTarget("another field")
        text.attach(other)
        old.readGate!!.complete(Unit)
        first.await()

        assertEquals(0, old.replaces)
        assertEquals("secret", old.text)
        assertEquals(0, other.replaces)
        assertNull(text.sealed)
        assertFalse(text.canRestore)
    }

    @Test
    fun `detaching while the write is in flight records nothing for the new target`() = runTest(UnconfinedTestDispatcher()) {
        val (alice, _) = readyPair(backgroundScope)
        val text = alice.model.text
        val old = GatedTarget("secret")
        text.attach(old)
        old.replaceGate = CompletableDeferred()

        val first = async { text.encrypt() }
        text.detach()
        text.attach(GatedTarget("another"))
        old.replaceGate!!.complete(Unit)
        first.await()

        assertFalse(text.canRestore, "an undo for the old field must not be offered on the new one")
        assertNull(text.sealed)
        assertNull(text.revealed)
    }

    @Test
    fun `detaching while a message is being read reveals nothing`() = runTest(UnconfinedTestDispatcher()) {
        val (alice, bob) = readyPair(backgroundScope)
        val sender = GatedTarget("hello")
        alice.model.text.attach(sender)
        alice.model.text.encrypt()
        val token = sender.text

        val field = GatedTarget(token)
        bob.model.text.attach(field)
        field.readGate = CompletableDeferred()
        val pending = async { bob.model.text.decrypt() }
        bob.model.text.detach()
        field.readGate!!.complete(Unit)
        pending.await()
        assertNull(bob.model.text.revealed)
    }

    @Test
    fun `putting plaintext in place compares the whole token, not its prefix`() = runTest(UnconfinedTestDispatcher()) {
        val (alice, bob) = readyPair(backgroundScope)
        val sender = GatedTarget("secret words")
        alice.model.text.attach(sender)
        alice.model.text.encrypt()
        val token = sender.text

        val field = GatedTarget("x $token y")
        bob.model.text.attach(field)
        assertIs<TextResult.Opened>(bob.model.text.decrypt())

        // Same prefix and same length, but another token: the one that was opened is gone.
        val last = token.last()
        val changed = token.dropLast(1) + (if (last == 'A') 'B' else 'A')
        field.text = "x $changed y"
        assertEquals(TextResult.CannotRestore, bob.model.text.replaceWithPlain())
        assertEquals("x $changed y", field.text)
        assertEquals(0, field.replaces)

        field.text = "x $token y"
        assertEquals(TextResult.Replaced, bob.model.text.replaceWithPlain())
        assertEquals("x secret words y", field.text)
    }

    // ---- 4. the lock cannot be bypassed through the settings ----------------------------------

    private fun session(lockStore: LockStore, settingsStore: AppSettingsStore, reset: StorageReset = StorageReset { }) =
        SessionState(lockStore, settingsStore, PasswordLock(TestCrypto(), FastArgon2), Dispatchers.Unconfined, reset = reset)

    private fun aLock(): LockRecord = PasswordLock(TestCrypto(), FastArgon2).create("long enough pw")

    @Test
    fun `a stored lock always starts locked, whatever the settings say`() = runTest(UnconfinedTestDispatcher()) {
        val notOnboarded = session(InMemoryLockStore(aLock()), InMemorySettingsStore(AppSettings(onboarded = false)))
        notOnboarded.load()
        assertEquals(Phase.Locked, notOnboarded.phase)

        val onboarded = session(InMemoryLockStore(aLock()), InMemorySettingsStore(AppSettings(onboarded = true)))
        onboarded.load()
        assertEquals(Phase.Locked, onboarded.phase)
    }

    @Test
    fun `unreadable settings next to a lock are an unreadable state, not defaults`() = runTest(UnconfinedTestDispatcher()) {
        val s = session(InMemoryLockStore(aLock()), FailingSettingsStore())
        s.load()
        assertEquals(Phase.Unreadable, s.phase)
        assertNull(s.record)
    }

    @Test
    fun `an unreadable lock is an unreadable state, not no lock`() = runTest(UnconfinedTestDispatcher()) {
        val s = session(FailingLockStore(), InMemorySettingsStore(AppSettings(onboarded = true)))
        s.load()
        assertEquals(Phase.Unreadable, s.phase)
    }

    @Test
    fun `declining or setting a lock never overwrites a lock that exists`() = runTest(UnconfinedTestDispatcher()) {
        val stored = aLock()
        val locks = InMemoryLockStore(stored)
        val s = session(locks, InMemorySettingsStore())
        s.load()
        assertEquals(Phase.Locked, s.phase)

        s.draft.password = "another password"
        s.draft.confirm = "another password"
        val acts = SessionActs(s)
        assertEquals(ActState.Refused(Refusal.Conflicted), acts.onboardSetLock.engage())
        assertEquals(ActState.Refused(Refusal.Conflicted), acts.onboardDecline.engage())
        assertTrue(locks.record === stored)
        assertEquals(Phase.Locked, s.phase)
    }

    // ---- 5. the unreadable state and its deliberate reset ------------------------------------

    @Test
    fun `resetting is blocked until the confirmation is typed, then wipes once`() = runTest(UnconfinedTestDispatcher()) {
        var wiped = 0
        val s = session(FailingLockStore(), InMemorySettingsStore(), StorageReset { wiped++ })
        s.load()
        assertEquals(Phase.Unreadable, s.phase)
        val act = SessionActs(s).resetStorage

        assertEquals("storage.confirmed", assertIs<ActState.Blocked>(act.state()).gate.id)
        s.resetDraft = "erase it"
        assertIs<ActState.Blocked>(act.engage())
        assertEquals(0, wiped)

        s.resetDraft = SessionState.RESET_WORD
        assertEquals(ActState.Settled, act.engage())
        assertEquals(1, wiped)
        assertEquals(Phase.Wiped, s.phase)
    }

    @Test
    fun `a failed wipe leaves the app unreadable and says so`() = runTest(UnconfinedTestDispatcher()) {
        val s = session(FailingLockStore(), InMemorySettingsStore(), StorageReset { throw java.io.IOException("disk") })
        s.load()
        s.resetDraft = SessionState.RESET_WORD
        assertEquals(ActState.Refused(Refusal.Interrupted), SessionActs(s).resetStorage.engage())
        assertEquals(Phase.Unreadable, s.phase)
    }

    @Test
    fun `the reset is refused outside the unreadable state`() = runTest(UnconfinedTestDispatcher()) {
        var wiped = 0
        val s = session(InMemoryLockStore(), InMemorySettingsStore(AppSettings(onboarded = true)), StorageReset { wiped++ })
        s.load()
        s.resetDraft = SessionState.RESET_WORD
        assertEquals(ActState.Refused(Refusal.Invalid), SessionActs(s).resetStorage.engage())
        assertEquals(0, wiped)
    }

    @Test
    fun `a platform that could not open storage starts unreadable`() = runTest(UnconfinedTestDispatcher()) {
        val h = Harness(backgroundScope, startupFault = true)
        h.model.session.load()
        assertEquals(Phase.Unreadable, h.model.session.phase)
        assertEquals(TextResult.Failed, h.model.text.encrypt())
    }

    // ---- 6. locking scrubs memory --------------------------------------------------------------

    @Test
    fun `after locking no state holder keeps plaintext, passwords or undo snapshots`() = runTest(UnconfinedTestDispatcher()) {
        val clock = TestCrypto()
        val a = Harness(backgroundScope, clock)
        val b = Harness(backgroundScope, clock)
        val keyed = a.contactWithKey("Bob", "shared-barcode", password = "key-password")
        b.contactWithKey("Alice", "shared-barcode", password = "key-password")
        b.ready()
        a.model.session.load()
        a.model.session.draft.password = "long enough pw"
        a.model.session.draft.confirm = "long enough pw"
        a.model.sessionActs.onboardSetLock.engage()
        val extra = a.book.addContact("Carol")
        val delete = a.model.contactActs.delete(extra)
        assertEquals(ActState.Settled, delete.engage())

        // Something was written and something was opened.
        val sender = GatedTarget("the secret")
        b.model.text.attach(sender)
        b.model.text.keyPassword = "key-password"
        b.model.text.encrypt()
        val token = sender.text
        a.model.text.attach(GatedTarget(token))
        a.model.text.keyPassword = "key-password"
        assertIs<TextResult.Opened>(a.model.text.decrypt())
        a.model.compose.text = "draft words"
        a.model.compose.keyPassword = "key-password"
        a.model.open.input = token
        a.model.open.open()
        a.model.contacts.rememberPassword(a.model.contacts.keysOf(keyed).single().id, "key-password")

        assertEquals(ActState.Settled, a.model.sessionActs.lockNow.engage())

        assertEquals(Phase.Locked, a.model.session.phase)
        assertNull(a.model.text.revealed)
        assertNull(a.model.text.sealed)
        assertFalse(a.model.text.attached)
        assertEquals("", a.model.text.keyPassword)
        assertEquals("", a.model.compose.text)
        assertEquals("", a.model.compose.keyPassword)
        assertNull(a.model.compose.output)
        assertEquals("", a.model.open.input)
        assertEquals("", a.model.open.extraPassword)
        assertEquals(com.hereliesaz.barcodencrypt.state.OpenView.Idle, a.model.open.view)
        assertTrue(a.model.contacts.pairings.all { it.password == null }, "no key password survives a lock")
        // The undo snapshot of the deleted contact is gone with the lock.
        assertEquals(ActState.Refused(Refusal.Expired), assertNotNull(delete.inverse).engage())
    }

    @Test
    fun `decrypted text on the clipboard is cleared by a deliberate lock but not by leaving the app`() =
        runTest(UnconfinedTestDispatcher()) {
            val clock = TestCrypto()
            val a = Harness(backgroundScope, clock)
            val b = Harness(backgroundScope, clock)
            a.contactWithKey("Bob", "shared-barcode")
            b.contactWithKey("Alice", "shared-barcode")
            b.ready()
            a.model.session.load()
            a.model.session.draft.password = "long enough pw"
            a.model.session.draft.confirm = "long enough pw"
            a.model.sessionActs.onboardSetLock.engage()

            val sender = GatedTarget("clip me")
            b.model.text.attach(sender)
            b.model.text.encrypt()
            a.model.text.attach(GatedTarget(sender.text))
            assertIs<TextResult.Opened>(a.model.text.decrypt())
            assertEquals(TextResult.Copied, a.model.text.copyRevealed())
            assertEquals("clip me", a.clipboard.text)
            assertTrue(a.clipboard.sensitive)

            a.model.session.lockNow(clearClipboard = false)
            assertEquals("clip me", a.clipboard.text, "leaving the app keeps the copy so it can be pasted elsewhere")

            a.model.session.lockNow()
            assertNull(a.clipboard.text, "a deliberate lock clears decrypted text from the clipboard")
        }

    @Test
    fun `looking at a token never opens it`() = runTest(UnconfinedTestDispatcher()) {
        val (alice, bob) = readyPair(backgroundScope)
        val sender = GatedTarget("hello")
        alice.model.text.attach(sender)
        alice.model.text.encrypt()

        // What an exported entry point does on a foreign intent: attach, and nothing more.
        bob.model.text.attach(GatedTarget(sender.text))
        assertEquals(com.hereliesaz.barcodencrypt.text.TextMode.Decrypt, bob.model.text.mode)
        assertNull(bob.model.text.revealed)
        assertEquals(0, bob.device.opened.size, "no open was counted without a press")

        assertIs<TextResult.Opened>(bob.model.text.decrypt())
        assertEquals(1, bob.device.opened.size)
    }

    @Test
    fun `scrub also drops what an extra keyboard holder was working on`() = runTest(UnconfinedTestDispatcher()) {
        val (alice, _) = readyPair(backgroundScope)
        val own = alice.model.newTextActions()
        own.attach(GatedTarget("hello"))
        assertTrue(own.attached)
        alice.model.scrub()
        assertFalse(own.attached)
        alice.model.release(own)
    }
}
