package com.hereliesaz.barcodencrypt

import com.hereliesaz.barcodencrypt.crypto.Envelope
import com.hereliesaz.barcodencrypt.crypto.TestCrypto
import com.hereliesaz.barcodencrypt.ports.OpensChoice
import com.hereliesaz.barcodencrypt.ports.TtlChoice
import com.hereliesaz.barcodencrypt.state.OpenView
import com.hereliesaz.conveyance.ActState
import com.hereliesaz.conveyance.Refusal
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class MessageTests {

    /** Two devices sharing one clock. */
    private class Duo(scope: CoroutineScope) {
        val clock = TestCrypto()
        val alice = Harness(scope, clock)
        val bob = Harness(scope, clock)
    }

    /** Writes to the first contact on this device and returns the sealed token. */
    private suspend fun Harness.write(text: String, ttl: TtlChoice? = null, opens: OpensChoice? = null): String {
        val c = model.compose
        c.chooseRecipient(model.contacts.contacts.first().id)
        ttl?.let { c.chooseTtl(it) }
        opens?.let { c.chooseOpens(it) }
        c.text = text
        assertEquals(ActState.Settled, model.composeActs.encrypt.engage())
        return assertNotNull(c.output)
    }

    private suspend fun Harness.openToken(token: String, extra: String = ""): ActState {
        model.open.input = token
        model.open.extraPassword = extra
        return model.openActs.open.engage()
    }

    @Test
    fun `encrypt is blocked by recipient, then by text, then seals a message`() = runTest(UnconfinedTestDispatcher()) {
        val h = Harness(backgroundScope)
        val id = h.contactWithKey("Bob", "shared-barcode")
        val c = h.model.compose
        val encrypt = h.model.composeActs.encrypt

        assertEquals("recipient.chosen", assertIs<ActState.Blocked>(encrypt.state()).gate.id)
        val bob = assertNotNull(h.model.contacts.contact(id))
        assertEquals(ActState.Settled, h.model.composeActs.recipient(bob).engage())
        assertEquals("message.text", assertIs<ActState.Blocked>(encrypt.state()).gate.id)
        c.text = "   "
        assertIs<ActState.Blocked>(encrypt.state())
        c.text = "hello"
        assertEquals(ActState.Ready, encrypt.state())
        assertEquals(ActState.Settled, encrypt.engage())
        assertTrue(assertNotNull(c.output).startsWith(Envelope.PREFIX))
    }

    @Test
    fun `only contacts with a key can be written to`() = runTest(UnconfinedTestDispatcher()) {
        val h = Harness(backgroundScope)
        val keyed = h.contactWithKey("Keyed", "code")
        val bare = h.book.addContact("Bare").id
        assertEquals(listOf(keyed), h.model.compose.recipients.map { it.id })
        val bareContact = assertNotNull(h.model.contacts.contact(bare))
        assertEquals(ActState.Refused(Refusal.Invalid), h.model.composeActs.recipient(bareContact).engage())
    }

    @Test
    fun `copy is blocked until there is something sealed and then copies exactly it`() =
        runTest(UnconfinedTestDispatcher()) {
            val h = Harness(backgroundScope)
            h.contactWithKey("Bob", "code")
            val copy = h.model.composeActs.copy
            assertEquals("message.sealed", assertIs<ActState.Blocked>(copy.state()).gate.id)
            val token = h.write("a message")
            assertEquals(ActState.Settled, copy.engage())
            assertEquals(token, h.clipboard.text)
        }

    @Test
    fun `limits come from the settings until the writer chooses`() = runTest(UnconfinedTestDispatcher()) {
        val h = Harness(backgroundScope)
        h.model.session.load()
        h.model.sessionActs.onboardDecline.engage()
        h.model.sessionActs.ttl(TtlChoice.Week).engage()
        h.model.sessionActs.opens(OpensChoice.Ten).engage()
        val c = h.model.compose
        assertEquals(TtlChoice.Week.ms, c.limits().ttlMs)
        assertEquals(10, c.limits().openCountMax)

        c.chooseTtl(TtlChoice.Hour)
        c.chooseOpens(OpensChoice.Once)
        assertEquals(3_600_000L, c.limits().ttlMs)
        assertEquals(1, c.limits().openCountMax)
    }

    @Test
    fun `a message written on one device opens on another`() = runTest(UnconfinedTestDispatcher()) {
        val p = Duo(backgroundScope)
        p.alice.contactWithKey("Bob", "shared-barcode")
        p.bob.contactWithKey("Alice", "shared-barcode")
        val token = p.alice.write("meet at noon")

        assertEquals(ActState.Settled, p.bob.openToken(token))
        val view = assertIs<OpenView.Opened>(p.bob.model.open.view)
        assertEquals("meet at noon", view.text)
        assertEquals("Alice", view.from)
        assertEquals(null, view.opensRemaining)
    }

    @Test
    fun `opening needs pasted text`() = runTest(UnconfinedTestDispatcher()) {
        val h = Harness(backgroundScope)
        assertEquals("message.pasted", assertIs<ActState.Blocked>(h.model.openActs.open.state()).gate.id)
    }

    @Test
    fun `not a message presents as not a message`() = runTest(UnconfinedTestDispatcher()) {
        val h = Harness(backgroundScope)
        h.contactWithKey("Alice", "code")
        assertEquals(ActState.Refused(Refusal.Invalid), h.openToken("just some words"))
        assertEquals(OpenView.NotAMessage, h.model.open.view)
    }

    @Test
    fun `an expired message presents as expired`() = runTest(UnconfinedTestDispatcher()) {
        val p = Duo(backgroundScope)
        p.alice.contactWithKey("Bob", "code")
        p.bob.contactWithKey("Alice", "code")
        val token = p.alice.write("short lived", ttl = TtlChoice.Hour)
        p.clock.now += 2 * 3_600_000L

        assertEquals(ActState.Refused(Refusal.Expired), p.bob.openToken(token))
        assertEquals(OpenView.Expired, p.bob.model.open.view)
    }

    @Test
    fun `a message opened as often as allowed presents as exhausted`() = runTest(UnconfinedTestDispatcher()) {
        val p = Duo(backgroundScope)
        p.alice.contactWithKey("Bob", "code")
        p.bob.contactWithKey("Alice", "code")
        val token = p.alice.write("once only", opens = OpensChoice.Once)

        assertEquals(ActState.Settled, p.bob.openToken(token))
        val first = assertIs<OpenView.Opened>(p.bob.model.open.view)
        assertEquals(0, first.opensRemaining)

        assertEquals(ActState.Refused(Refusal.Denied), p.bob.openToken(token))
        assertEquals(OpenView.Exhausted, p.bob.model.open.view)
    }

    @Test
    fun `a message no stored key opens presents as no match and says how many keys were tried`() =
        runTest(UnconfinedTestDispatcher()) {
            val p = Duo(backgroundScope)
            p.alice.contactWithKey("Bob", "alice-side")
            p.bob.contactWithKey("Alice", "some-other-barcode")
            val token = p.alice.write("hidden")

            assertEquals(ActState.Refused(Refusal.Denied), p.bob.openToken(token))
            assertEquals(1, assertIs<OpenView.NoMatch>(p.bob.model.open.view).keysTried)
        }

    @Test
    fun `with no keys at all the result still says no match`() = runTest(UnconfinedTestDispatcher()) {
        val p = Duo(backgroundScope)
        p.alice.contactWithKey("Bob", "code")
        val token = p.alice.write("hidden")
        p.bob.openToken(token)
        assertEquals(0, assertIs<OpenView.NoMatch>(p.bob.model.open.view).keysTried)
    }

    @Test
    fun `an extra word the sender used can be supplied when it was not stored`() = runTest(UnconfinedTestDispatcher()) {
        val p = Duo(backgroundScope)
        p.alice.contactWithKey("Bob", "code", password = "extra")
        p.bob.contactWithKey("Alice", "code")
        val token = p.alice.write("needs the extra")

        assertEquals(ActState.Refused(Refusal.Denied), p.bob.openToken(token))
        assertIs<OpenView.NoMatch>(p.bob.model.open.view)
        assertEquals(ActState.Settled, p.bob.openToken(token, extra = "extra"))
        assertEquals("needs the extra", assertIs<OpenView.Opened>(p.bob.model.open.view).text)
    }

    @Test
    fun `hiding puts the plaintext away`() = runTest(UnconfinedTestDispatcher()) {
        val p = Duo(backgroundScope)
        p.alice.contactWithKey("Bob", "code")
        p.bob.contactWithKey("Alice", "code")
        val token = p.alice.write("peek")
        p.bob.openToken(token)
        assertIs<OpenView.Opened>(p.bob.model.open.view)
        assertEquals(ActState.Settled, p.bob.model.openActs.hide.engage())
        assertEquals(OpenView.Idle, p.bob.model.open.view)
    }
}
