package com.hereliesaz.barcodencrypt

import com.hereliesaz.barcodencrypt.ports.AppSettings
import com.hereliesaz.barcodencrypt.ports.OpensChoice
import com.hereliesaz.barcodencrypt.ports.TtlChoice
import com.hereliesaz.barcodencrypt.state.SessionState.Phase
import com.hereliesaz.conveyance.ActState
import com.hereliesaz.conveyance.Refusal
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class SessionTests {

    private fun blockedOn(state: ActState): String = assertIs<ActState.Blocked>(state).gate.id

    @Test
    fun `a first run with no settings lands on onboarding`() = runTest(UnconfinedTestDispatcher()) {
        val h = Harness(backgroundScope)
        assertEquals(Phase.Loading, h.model.session.phase)
        h.model.session.load()
        assertEquals(Phase.Onboarding, h.model.session.phase)
    }

    @Test
    fun `setting the lock is blocked by length, then by confirmation, then settles`() =
        runTest(UnconfinedTestDispatcher()) {
            val h = Harness(backgroundScope)
            val s = h.model.session
            s.load()
            val act = h.model.sessionActs.onboardSetLock

            assertEquals("password.length", blockedOn(act.state()))
            s.draft.password = "short"
            assertEquals("password.length", blockedOn(act.state()))
            s.draft.password = "long enough pw"
            assertEquals("password.confirmed", blockedOn(act.state()))
            s.draft.confirm = "long enough px"
            assertEquals("password.confirmed", blockedOn(act.state()))
            s.draft.confirm = "long enough pw"
            assertEquals(ActState.Ready, act.state())

            assertEquals(ActState.Settled, act.engage())
            assertEquals(Phase.Ready, s.phase)
            assertNotNull(h.lockStore.record)
            assertEquals(true, h.settingsStore.settings.onboarded)
            assertEquals("", s.draft.password, "the draft is cleared once used")
        }

    @Test
    fun `a blocked lock is not performed`() = runTest(UnconfinedTestDispatcher()) {
        val h = Harness(backgroundScope)
        h.model.session.load()
        val terminal = h.model.sessionActs.onboardSetLock.engage()
        assertIs<ActState.Blocked>(terminal)
        assertNull(h.lockStore.record)
        assertEquals(Phase.Onboarding, h.model.session.phase)
    }

    @Test
    fun `declining the lock finishes first run without one`() = runTest(UnconfinedTestDispatcher()) {
        val h = Harness(backgroundScope)
        h.model.session.load()
        assertEquals(ActState.Settled, h.model.sessionActs.onboardDecline.engage())
        assertEquals(Phase.Ready, h.model.session.phase)
        assertNull(h.lockStore.record)
    }

    @Test
    fun `a stored lock opens locked and unlock denies a wrong password then accepts the right one`() =
        runTest(UnconfinedTestDispatcher()) {
            val h = Harness(backgroundScope)
            val s = h.model.session
            s.load()
            s.draft.password = "correct horse"
            s.draft.confirm = "correct horse"
            h.model.sessionActs.onboardSetLock.engage()

            // A fresh process with the same stores.
            val again = Harness(backgroundScope)
            again.lockStore.record = h.lockStore.record
            again.settingsStore.settings = h.settingsStore.settings
            again.model.session.load()
            assertEquals(Phase.Locked, again.model.session.phase)

            val unlock = again.model.sessionActs.unlock
            assertEquals("password.current", blockedOn(unlock.state()))
            again.model.session.draft.current = "wrong horse"
            assertEquals(ActState.Refused(Refusal.Denied), unlock.engage())
            assertEquals(Phase.Locked, again.model.session.phase)

            again.model.session.draft.current = "correct horse"
            assertEquals(ActState.Settled, unlock.engage())
            assertEquals(Phase.Ready, again.model.session.phase)
        }

    @Test
    fun `changing the lock needs the current password and replaces the record`() =
        runTest(UnconfinedTestDispatcher()) {
            val h = Harness(backgroundScope)
            val s = h.model.session
            s.load()
            s.draft.password = "first password"
            s.draft.confirm = "first password"
            h.model.sessionActs.onboardSetLock.engage()
            val before = h.lockStore.record

            val change = h.model.sessionActs.changeLock
            assertEquals("password.current", blockedOn(change.state()))
            s.draft.current = "not it"
            s.draft.password = "second password"
            s.draft.confirm = "second password"
            assertEquals(ActState.Refused(Refusal.Denied), change.engage())
            assertEquals(before, h.lockStore.record)

            s.draft.current = "first password"
            assertEquals(ActState.Settled, change.engage())
            assertNotNull(h.lockStore.record)
            assert(h.lockStore.record !== before)

            // The new password is the one that unlocks.
            assertEquals(ActState.Settled, h.model.sessionActs.lockNow.engage())
            assertEquals(Phase.Locked, s.phase)
            s.draft.current = "second password"
            assertEquals(ActState.Settled, h.model.sessionActs.unlock.engage())
        }

    @Test
    fun `removing the lock needs the current password`() = runTest(UnconfinedTestDispatcher()) {
        val h = Harness(backgroundScope)
        val s = h.model.session
        s.load()
        s.draft.password = "a good password"
        s.draft.confirm = "a good password"
        h.model.sessionActs.onboardSetLock.engage()

        val remove = h.model.sessionActs.removeLock
        assertEquals("password.current", blockedOn(remove.state()))
        s.draft.current = "bad guess"
        assertEquals(ActState.Refused(Refusal.Denied), remove.engage())
        assertNotNull(h.lockStore.record)

        s.draft.current = "a good password"
        assertEquals(ActState.Settled, remove.engage())
        assertNull(h.lockStore.record)
        assertEquals(false, s.hasLock)
    }

    @Test
    fun `locking now is refused when there is no lock`() = runTest(UnconfinedTestDispatcher()) {
        val h = Harness(backgroundScope)
        h.model.session.load()
        h.model.sessionActs.onboardDecline.engage()
        assertEquals(ActState.Refused(Refusal.Invalid), h.model.sessionActs.lockNow.engage())
        assertEquals(Phase.Ready, h.model.session.phase)
    }

    @Test
    fun `settings acts change and persist the defaults`() = runTest(UnconfinedTestDispatcher()) {
        val h = Harness(backgroundScope)
        h.model.session.load()
        h.model.sessionActs.onboardDecline.engage()

        assertEquals(ActState.Settled, h.model.sessionActs.ttl(TtlChoice.Day).engage())
        assertEquals(ActState.Settled, h.model.sessionActs.opens(OpensChoice.Three).engage())
        assertEquals(ActState.Settled, h.model.sessionActs.motion.engage())
        val saved: AppSettings = h.settingsStore.settings
        assertEquals(TtlChoice.Day, saved.ttl)
        assertEquals(OpensChoice.Three, saved.opens)
        assertEquals(true, saved.reduceMotion)

        h.model.sessionActs.motion.engage()
        assertEquals(false, h.settingsStore.settings.reduceMotion)
    }
}
