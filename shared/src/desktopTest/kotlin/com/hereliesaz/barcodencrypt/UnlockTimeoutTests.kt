package com.hereliesaz.barcodencrypt

import com.hereliesaz.barcodencrypt.data.SealedSettingsStore
import com.hereliesaz.barcodencrypt.ports.AppSettings
import com.hereliesaz.barcodencrypt.ports.UnlockTimeout
import com.hereliesaz.barcodencrypt.state.SessionState.Phase
import com.hereliesaz.conveyance.ActState
import com.hereliesaz.conveyance.Outcome
import com.hereliesaz.conveyance.Refusal
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest

/** The opt-in unlock window: a lock that waits for a deadline instead of falling at once. */
@OptIn(ExperimentalCoroutinesApi::class)
class UnlockTimeoutTests {

    private val pw = "a long enough pw"
    private val minute = 60_000L

    /** An unlocked app with a lock, a contact holding a key with a password, and [timeout] set. */
    private suspend fun TestScope.unlocked(timeout: UnlockTimeout): Harness {
        val h = Harness(backgroundScope)
        val s = h.model.session
        s.load()
        s.draft.password = pw
        s.draft.confirm = pw
        assertEquals(Outcome.Done, s.setLock())
        h.contactWithKey("Bob", "shared", "key-pw")
        assertEquals(Outcome.Done, s.updateSettings(s.settings.copy(unlockTimeout = timeout)))
        assertEquals(Phase.Ready, s.phase)
        h.model.session.hostStarted()
        return h
    }

    private fun Harness.heldPassword(): String? = model.contacts.pairings.single { it.contactId == "c1" }.password

    private fun Harness.leave() = model.session.hostStopped(changingConfigurations = false)

    /** Something plaintext in every holder the scrub is meant to reach. */
    private suspend fun Harness.fillPlaintext() {
        model.compose.text = "secret draft"
        model.compose.keyPassword = "typed"
        model.open.input = "pasted token"
        model.contacts.draftPassword = "draft key password"
    }

    private fun Harness.plaintextGone(): Boolean =
        model.compose.text == "" && model.compose.keyPassword == "" && model.open.input == "" &&
            model.contacts.draftPassword == ""

    // ---- the window --------------------------------------------------------------------------

    @Test
    fun `the deadline passes exactly at the chosen minutes and not before`() = runTest(UnconfinedTestDispatcher()) {
        for ((timeout, minutes) in listOf(UnlockTimeout.One to 1L, UnlockTimeout.Five to 5L, UnlockTimeout.Fifteen to 15L)) {
            val h = unlocked(timeout)
            h.leave()
            h.clock.advance(minutes * minute - 1)
            assertEquals(Phase.Ready, h.model.session.phase, "$timeout one millisecond early")
            h.clock.advance(1)
            assertEquals(Phase.Locked, h.model.session.phase, "$timeout at the deadline")
        }
    }

    @Test
    fun `no choice is longer than fifteen minutes`() {
        assertEquals(15, UnlockTimeout.entries.maxOf { it.minutes })
        assertEquals(0, UnlockTimeout.Off.minutes)
    }

    @Test
    fun `returning before the deadline cancels it`() = runTest(UnconfinedTestDispatcher()) {
        val h = unlocked(UnlockTimeout.Five)
        h.leave()
        h.clock.advance(2 * minute)
        h.model.session.hostStarted()
        assertTrue(h.timer.live.isEmpty(), "the timer was cancelled")
        h.clock.advance(60 * minute)
        h.timer.fireAll()
        assertEquals(Phase.Ready, h.model.session.phase, "no window is left to expire")
        assertEquals("key-pw", h.heldPassword())
    }

    @Test
    fun `the window is fixed from leaving and is not restarted by leaving again later`() =
        runTest(UnconfinedTestDispatcher()) {
            val h = unlocked(UnlockTimeout.Five)
            h.leave()
            val first = h.timer.scheduled.size
            h.clock.advance(3 * minute)
            // A second report of leaving without a start in between does not move the deadline.
            h.model.session.hostStopped(changingConfigurations = false)
            assertEquals(first, h.timer.scheduled.size)
            h.clock.advance(2 * minute)
            assertEquals(Phase.Locked, h.model.session.phase)
        }

    @Test
    fun `a read after the deadline reports Locked and scrubs without the timer`() = runTest(UnconfinedTestDispatcher()) {
        val h = unlocked(UnlockTimeout.One)
        h.leave()
        h.clock.advance(minute)
        // No timer was fired. The first read does the whole lock.
        assertEquals(Phase.Locked, h.model.session.phase)
        assertNull(h.heldPassword(), "key passwords were dropped by the lazy lock")
        assertTrue(h.timer.live.isEmpty())
    }

    @Test
    fun `the timer fires and scrubs without anyone reading`() = runTest(UnconfinedTestDispatcher()) {
        val h = unlocked(UnlockTimeout.One)
        h.leave()
        assertEquals(1, h.timer.live.size)
        assertEquals(minute, h.timer.live.single().delayMs)
        h.clock.advance(minute)
        h.timer.fireLive()
        assertNull(h.heldPassword(), "the timer did the full scrub")
        assertEquals(Phase.Locked, h.model.session.phase)
    }

    @Test
    fun `a timer that fires early waits out the rest`() = runTest(UnconfinedTestDispatcher()) {
        val h = unlocked(UnlockTimeout.Five)
        h.leave()
        h.clock.advance(4 * minute)
        h.timer.fireLive()
        assertEquals(Phase.Ready, h.model.session.phase)
        val rest = h.timer.scheduled.last()
        assertEquals(minute, rest.delayMs)
        h.clock.advance(minute)
        rest.action()
        assertNull(h.heldPassword())
    }

    @Test
    fun `a clock that reads earlier than the start fails closed`() = runTest(UnconfinedTestDispatcher()) {
        val h = unlocked(UnlockTimeout.Fifteen)
        h.leave()
        h.clock.advance(-1)
        assertEquals(Phase.Locked, h.model.session.phase)
    }

    @Test
    fun `a stale timer cannot lock a later unlock`() = runTest(UnconfinedTestDispatcher()) {
        val h = unlocked(UnlockTimeout.Five)
        h.leave()
        h.clock.advance(4 * minute)
        h.model.session.hostStarted()
        h.clock.advance(minute)
        h.leave()
        // Past the first window's end, inside the second's: the first timer fires anyway.
        h.clock.advance(minute)
        h.timer.scheduled.first().action()
        assertEquals(Phase.Ready, h.model.session.phase)
        assertEquals("key-pw", h.heldPassword())
    }

    @Test
    fun `a timer queued before an unlock does nothing after it`() = runTest(UnconfinedTestDispatcher()) {
        val h = unlocked(UnlockTimeout.One)
        h.leave()
        h.clock.advance(minute)
        assertEquals(Phase.Locked, h.model.session.phase)
        h.model.session.draft.current = pw
        assertEquals(Outcome.Done, h.model.session.unlock())
        h.timer.fireAll()
        assertEquals(Phase.Ready, h.model.session.phase)
    }

    @Test
    fun `coming back after the deadline finds the app locked`() = runTest(UnconfinedTestDispatcher()) {
        val h = unlocked(UnlockTimeout.One)
        h.leave()
        h.clock.advance(minute)
        h.model.session.hostStarted()
        assertEquals(Phase.Locked, h.model.session.phase)
        assertNull(h.heldPassword())
    }

    // ---- what leaving scrubs -----------------------------------------------------------------

    @Test
    fun `leaving with a timeout scrubs plaintext but keeps key passwords until the deadline`() =
        runTest(UnconfinedTestDispatcher()) {
            val h = unlocked(UnlockTimeout.Five)
            h.fillPlaintext()
            val doomed = h.book.addContact("Carol")
            h.model.contacts.deleteContact(doomed.id)

            h.leave()

            assertTrue(h.plaintextGone(), "drafts and typed text are gone at once")
            assertEquals(Outcome.Failed(Refusal.Expired), h.model.contacts.restoreContact(doomed.id), "undo snapshots are gone")
            assertEquals("key-pw", h.heldPassword(), "the key password is held through the window")
            assertEquals(Phase.Ready, h.model.session.phase)

            h.clock.advance(5 * minute)
            assertEquals(Phase.Locked, h.model.session.phase)
            assertNull(h.heldPassword(), "and dropped at the deadline")
        }

    @Test
    fun `leaving with the timeout off locks at once and drops everything`() = runTest(UnconfinedTestDispatcher()) {
        val h = unlocked(UnlockTimeout.Off)
        h.fillPlaintext()
        h.leave()
        assertEquals(Phase.Locked, h.model.session.phase)
        assertTrue(h.plaintextGone())
        assertNull(h.heldPassword())
        assertTrue(h.timer.scheduled.isEmpty(), "no window was opened")
    }

    @Test
    fun `without a lock leaving scrubs everything, whatever the timeout`() = runTest(UnconfinedTestDispatcher()) {
        val h = Harness(backgroundScope)
        val s = h.model.session
        s.load()
        s.declineLock()
        h.contactWithKey("Bob", "shared", "key-pw")
        s.updateSettings(s.settings.copy(unlockTimeout = UnlockTimeout.Fifteen))
        s.hostStarted()
        h.leave()
        assertNull(h.heldPassword())
        assertEquals(Phase.Ready, s.phase)
        assertTrue(h.timer.scheduled.isEmpty())
    }

    // ---- entry points ------------------------------------------------------------------------

    @Test
    fun `a rotation is not leaving`() = runTest(UnconfinedTestDispatcher()) {
        val h = unlocked(UnlockTimeout.Off)
        h.model.session.hostStopped(changingConfigurations = true)
        h.model.session.hostStarted()
        assertEquals(Phase.Ready, h.model.session.phase)
        assertEquals("key-pw", h.heldPassword())
        assertTrue(h.timer.scheduled.isEmpty())
    }

    @Test
    fun `only the last host to stop leaves, so two entry points cannot race`() = runTest(UnconfinedTestDispatcher()) {
        val h = unlocked(UnlockTimeout.Off)
        // The share screen starts before the one it replaces stops.
        h.model.session.hostStarted()
        h.leave()
        assertEquals(Phase.Ready, h.model.session.phase)
        h.leave()
        assertEquals(Phase.Locked, h.model.session.phase)
        // A stray extra stop does not wrap the count around.
        h.leave()
        h.model.session.hostStarted()
        h.model.session.hostStarted()
        h.leave()
        assertEquals(Phase.Locked, h.model.session.phase)
    }

    @Test
    fun `leaving while already locked opens no window`() = runTest(UnconfinedTestDispatcher()) {
        val h = unlocked(UnlockTimeout.Five)
        h.model.session.lockNow()
        h.leave()
        assertTrue(h.timer.scheduled.isEmpty())
        h.clock.advance(60 * minute)
        assertEquals(Phase.Locked, h.model.session.phase)
    }

    // ---- locking at once ---------------------------------------------------------------------

    @Test
    fun `lock now locks at once and ends the window`() = runTest(UnconfinedTestDispatcher()) {
        val h = unlocked(UnlockTimeout.Fifteen)
        h.leave()
        assertEquals(Outcome.Done, h.model.session.lockNow())
        assertEquals(Phase.Locked, h.model.session.phase)
        assertNull(h.heldPassword())
        assertTrue(h.timer.live.isEmpty())
    }

    @Test
    fun `lock now in the foreground locks even with a timeout set`() = runTest(UnconfinedTestDispatcher()) {
        val h = unlocked(UnlockTimeout.Fifteen)
        assertEquals(ActState.Settled, h.model.sessionActs.lockNow.engage())
        assertEquals(Phase.Locked, h.model.session.phase)
        assertNull(h.heldPassword())
    }

    @Test
    fun `the screen going off locks at once, in the foreground or in the window`() = runTest(UnconfinedTestDispatcher()) {
        val foreground = unlocked(UnlockTimeout.Fifteen)
        foreground.model.session.screenOff()
        assertEquals(Phase.Locked, foreground.model.session.phase)
        assertNull(foreground.heldPassword())

        val inWindow = unlocked(UnlockTimeout.Fifteen)
        inWindow.leave()
        inWindow.model.session.screenOff()
        assertEquals(Phase.Locked, inWindow.model.session.phase)
        assertNull(inWindow.heldPassword())
        assertTrue(inWindow.timer.live.isEmpty())
    }

    @Test
    fun `changing the lock locks, with a window open or not`() = runTest(UnconfinedTestDispatcher()) {
        val h = unlocked(UnlockTimeout.Fifteen)
        val s = h.model.session
        h.leave()
        s.draft.current = pw
        s.draft.password = "another long pw"
        s.draft.confirm = "another long pw"
        assertEquals(Outcome.Done, s.changeLock())
        assertEquals(Phase.Locked, s.phase)
        assertNull(h.heldPassword())
        assertTrue(h.timer.live.isEmpty())
    }

    @Test
    fun `changing the lock in the foreground locks at once and drops held passwords`() = runTest(UnconfinedTestDispatcher()) {
        val h = unlocked(UnlockTimeout.Fifteen)
        val s = h.model.session
        s.draft.current = pw
        s.draft.password = "another long pw"
        s.draft.confirm = "another long pw"
        assertEquals(Outcome.Done, s.changeLock())
        assertEquals(Phase.Locked, s.phase)
        assertNull(h.heldPassword())
        s.draft.current = "another long pw"
        assertEquals(Outcome.Done, s.unlock())
        assertEquals(Phase.Ready, s.phase)
    }

    @Test
    fun `removing the lock ends the window`() = runTest(UnconfinedTestDispatcher()) {
        val h = unlocked(UnlockTimeout.Fifteen)
        val s = h.model.session
        h.leave()
        s.draft.current = pw
        assertEquals(Outcome.Done, s.removeLock())
        assertTrue(h.timer.live.isEmpty())
        h.clock.advance(60 * minute)
        assertEquals(Phase.Ready, s.phase, "no lock, so nothing to expire into")
    }

    @Test
    fun `unreadable storage never becomes unlocked and the reset ends in Wiped`() = runTest(UnconfinedTestDispatcher()) {
        val h = Harness(backgroundScope, startupFault = true)
        val s = h.model.session
        s.load()
        s.hostStarted()
        h.leave()
        assertEquals(Phase.Unreadable, s.phase)
        assertTrue(h.timer.scheduled.isEmpty())
        s.resetDraft = "ERASE"
        assertEquals(Outcome.Done, s.resetStorage())
        assertEquals(Phase.Wiped, s.phase)
    }

    @Test
    fun `a new process is locked, because nothing about the window is stored`() = runTest(UnconfinedTestDispatcher()) {
        val h = unlocked(UnlockTimeout.Fifteen)
        h.leave()
        val saved = h.settingsStore.settings
        // The only thing kept is the choice, never a deadline or an unlocked flag.
        assertEquals(UnlockTimeout.Fifteen, saved.unlockTimeout)
        val text = SealedSettingsStore.encode(saved)
        assertTrue(text.lines().none { it.startsWith("deadline") || it.startsWith("unlocked") }, text)

        val restarted = Harness(backgroundScope)
        restarted.lockStore.record = h.lockStore.record
        restarted.settingsStore.settings = saved
        restarted.model.session.load()
        assertEquals(Phase.Locked, restarted.model.session.phase)
    }

    // ---- the setting -------------------------------------------------------------------------

    @Test
    fun `the setting is changed with an Act while unlocked, and saved`() = runTest(UnconfinedTestDispatcher()) {
        val h = unlocked(UnlockTimeout.Off)
        for (choice in UnlockTimeout.entries) {
            assertEquals(ActState.Settled, h.model.sessionActs.unlockTimeout(choice).engage())
            assertEquals(choice, h.model.session.settings.unlockTimeout)
            assertEquals(choice, h.settingsStore.settings.unlockTimeout)
        }
    }

    @Test
    fun `the setting cannot be changed while locked`() = runTest(UnconfinedTestDispatcher()) {
        val h = unlocked(UnlockTimeout.Off)
        h.model.session.lockNow()
        assertEquals(
            ActState.Refused(Refusal.Denied),
            h.model.sessionActs.unlockTimeout(UnlockTimeout.Fifteen).engage(),
        )
        assertEquals(UnlockTimeout.Off, h.settingsStore.settings.unlockTimeout)
    }

    @Test
    fun `turning the timeout off locks a window that is open`() = runTest(UnconfinedTestDispatcher()) {
        val h = unlocked(UnlockTimeout.Fifteen)
        h.leave()
        val s = h.model.session
        assertEquals(Outcome.Done, s.updateSettings(s.settings.copy(unlockTimeout = UnlockTimeout.Off)))
        assertEquals(Phase.Locked, s.phase)
    }

    @Test
    fun `the default is Off and a stored choice round trips`() {
        assertEquals(UnlockTimeout.Off, AppSettings().unlockTimeout)
        for (choice in UnlockTimeout.entries) {
            val settings = AppSettings(onboarded = true, unlockTimeout = choice)
            assertEquals(settings, SealedSettingsStore.decode(SealedSettingsStore.encode(settings)))
        }
    }

    @Test
    fun `an unknown, empty or older stored value reads as Off, never a longer window`() {
        for (stored in listOf("Forever", "Hour", "99", "", "five", "Fifteen ", "Five\u0000", "-1", "Fifteen,Off")) {
            val decoded = SealedSettingsStore.decode("onboarded=true\nunlockTimeout=$stored\n")
            assertEquals(UnlockTimeout.Off, decoded.unlockTimeout, "'$stored'")
        }
        // A file written before the setting existed.
        val legacy = SealedSettingsStore.decode("onboarded=true\nttl=Day\nopens=Once\nreduceMotion=true\n")
        assertEquals(UnlockTimeout.Off, legacy.unlockTimeout)
        assertEquals(true, legacy.onboarded)
        assertEquals(true, legacy.reduceMotion)
    }
}
