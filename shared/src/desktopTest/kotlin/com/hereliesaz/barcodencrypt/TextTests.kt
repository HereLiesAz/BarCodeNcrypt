package com.hereliesaz.barcodencrypt

import com.hereliesaz.barcodencrypt.crypto.Envelope
import com.hereliesaz.barcodencrypt.crypto.OpenResult
import com.hereliesaz.barcodencrypt.crypto.TestCrypto
import com.hereliesaz.barcodencrypt.ports.OpensChoice
import com.hereliesaz.barcodencrypt.ports.StoredPairing
import com.hereliesaz.barcodencrypt.ports.TtlChoice
import com.hereliesaz.barcodencrypt.state.SessionState.Phase
import com.hereliesaz.barcodencrypt.text.ProcessAction
import com.hereliesaz.barcodencrypt.text.ProcessTextPlan
import com.hereliesaz.barcodencrypt.text.ShareRoute
import com.hereliesaz.barcodencrypt.text.ShareRouting
import com.hereliesaz.barcodencrypt.text.StagedTextTarget
import com.hereliesaz.barcodencrypt.text.TextMode
import com.hereliesaz.barcodencrypt.text.TextResult
import com.hereliesaz.barcodencrypt.text.TextSnapshot
import com.hereliesaz.barcodencrypt.text.TextTarget
import com.hereliesaz.barcodencrypt.text.TextWords
import com.hereliesaz.barcodencrypt.text.TokenFinder
import com.hereliesaz.conveyance.ActState
import com.hereliesaz.conveyance.Outcome
import com.hereliesaz.conveyance.Refusal
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest

/** A text field somewhere else, as a test double. */
class FakeTarget(
    var text: String,
    var selStart: Int = -1,
    var selEnd: Int = -1,
    override val editable: Boolean = true,
) : TextTarget {
    var unreadable = false
    var refuseReplace = false
    var replaces = 0

    override suspend fun read(): TextSnapshot? = if (unreadable) null else TextSnapshot(text, selStart, selEnd)

    override suspend fun replace(start: Int, end: Int, with: String): Boolean {
        if (refuseReplace) return false
        replaces++
        text = text.substring(0, start) + with + text.substring(end)
        selStart = -1
        selEnd = -1
        return true
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class TextTests {

    private class Duo(scope: CoroutineScope) {
        val clock = TestCrypto()
        val alice = Harness(scope, clock)
        val bob = Harness(scope, clock)
    }

    private suspend fun Harness.ready(): Harness {
        model.session.load()
        model.sessionActs.onboardDecline.engage()
        assertEquals(Phase.Ready, model.session.phase)
        return this
    }

    /** Alice and Bob share a barcode and both are past first run. */
    private suspend fun pair(scope: CoroutineScope, password: String? = null): Duo {
        val p = Duo(scope)
        p.alice.contactWithKey("Bob", "shared-barcode", password)
        p.bob.contactWithKey("Alice", "shared-barcode", password)
        p.alice.ready()
        p.bob.ready()
        return p
    }

    /** What Alice's field holds after she encrypts [text]. */
    private suspend fun Harness.token(text: String, opens: OpensChoice? = null, ttl: TtlChoice? = null): String {
        val field = FakeTarget(text)
        model.text.attach(field)
        opens?.let { model.text.chooseOpens(it) }
        ttl?.let { model.text.chooseTtl(it) }
        assertIs<TextResult.Encrypted>(model.text.encrypt())
        return field.text.also { model.text.detach() }
    }

    // ---- the selection rule ------------------------------------------------------------------

    @Test
    fun `the selection is what is acted on, else all of the text`() {
        val withSelection = TextSnapshot("hello brave world", 6, 11).scope()
        assertEquals("brave", withSelection.text)
        assertEquals(6, withSelection.start)
        assertEquals(11, withSelection.end)
        assertTrue(withSelection.fromSelection)

        for (none in listOf(TextSnapshot("hello", -1, -1), TextSnapshot("hello", 2, 2), TextSnapshot("hello"))) {
            val all = none.scope()
            assertEquals("hello", all.text)
            assertEquals(0, all.start)
            assertEquals(5, all.end)
            assertFalse(all.fromSelection)
        }
    }

    @Test
    fun `a backwards or out of range selection is normalised`() {
        assertEquals("brave", TextSnapshot("hello brave world", 11, 6).scope().text)
        assertEquals("world", TextSnapshot("hello brave world", 12, 999).scope().text)
        assertFalse(TextSnapshot("abc", 7, 9).scope().fromSelection)
    }

    // ---- finding a token ---------------------------------------------------------------------

    @Test
    fun `a token is found whole when it is the selection, even across line breaks`() {
        val text = "  ${Envelope.PREFIX}AAAA\nBBBB  "
        val range = assertNotNull(TokenFinder.find(text, whole = true))
        assertEquals("${Envelope.PREFIX}AAAA\nBBBB", text.substring(range.first, range.last + 1))
    }

    @Test
    fun `a token inside prose ends where the base64 ends`() {
        val text = "see ${Envelope.PREFIX}abc_DEF-123 thanks"
        val range = assertNotNull(TokenFinder.find(text, whole = false))
        assertEquals("${Envelope.PREFIX}abc_DEF-123", text.substring(range.first, range.last + 1))
    }

    @Test
    fun `a bare prefix and plain text are not tokens`() {
        assertNull(TokenFinder.find(Envelope.PREFIX, whole = true))
        assertNull(TokenFinder.find("nothing here", whole = false))
        assertNull(TokenFinder.find("${Envelope.PREFIX} later", whole = false))
    }

    // ---- which action the menu yields --------------------------------------------------------

    @Test
    fun `the selection menu decides from the content and the read-only flag`() {
        val token = "${Envelope.PREFIX}abcdef"
        assertEquals(ProcessAction.Decrypt, ProcessTextPlan.decide(token, readOnly = false))
        assertEquals(ProcessAction.Decrypt, ProcessTextPlan.decide(token, readOnly = true))
        assertEquals(ProcessAction.Decrypt, ProcessTextPlan.decide("look: $token ok", readOnly = false))
        assertEquals(ProcessAction.Encrypt, ProcessTextPlan.decide("hello", readOnly = false))
        assertEquals(ProcessAction.EncryptToClipboard, ProcessTextPlan.decide("hello", readOnly = true))
        assertEquals(ProcessAction.None, ProcessTextPlan.decide(null, readOnly = false))
        assertEquals(ProcessAction.None, ProcessTextPlan.decide("   ", readOnly = true))
    }

    @Test
    fun `shared text goes to open when it holds a token and to compose otherwise`() {
        val token = "${Envelope.PREFIX}abcdef"
        val send = ShareRouting.ACTION_SEND
        assertEquals(token, assertIs<ShareRoute.Open>(ShareRouting.decide(send, "text/plain", "  $token\n")).token)
        assertEquals(token, assertIs<ShareRoute.Open>(ShareRouting.decide(send, "text/plain", "from Bob: $token")).token)
        assertEquals("plain words", assertIs<ShareRoute.Compose>(ShareRouting.decide(send, "text/plain", "plain words")).text)
        assertEquals(ShareRoute.None, ShareRouting.decide(send, "text/plain", " "))
        assertEquals(ShareRoute.None, ShareRouting.decide(send, "text/plain", null))
        assertEquals(ShareRoute.None, ShareRouting.decide(send, "image/png", "words"))
        assertEquals(ShareRoute.None, ShareRouting.decide(send, null, "words"))
        assertEquals(ShareRoute.None, ShareRouting.decide("android.intent.action.VIEW", "text/plain", "words"))
    }

    // ---- encrypting --------------------------------------------------------------------------

    @Test
    fun `encrypting replaces the selection and nothing else, and the other side opens it`() =
        runTest(UnconfinedTestDispatcher()) {
            val p = pair(backgroundScope)
            val field = FakeTarget("before secret after", 7, 13)
            p.alice.model.text.attach(field)

            val result = assertIs<TextResult.Encrypted>(p.alice.model.text.encrypt())
            assertTrue(result.token.startsWith(Envelope.PREFIX))
            assertEquals("before ${result.token} after", field.text)

            val bobsField = FakeTarget("see ${result.token} please")
            p.bob.model.text.attach(bobsField)
            assertEquals(TextMode.Decrypt, p.bob.model.text.mode)
            val opened = assertIs<TextResult.Opened>(p.bob.model.text.decrypt())
            assertEquals("secret", opened.text)
            assertEquals("Alice", opened.from)
            assertEquals("see ${result.token} please", bobsField.text, "decrypting never writes into the field")
        }

    @Test
    fun `with no selection the whole text is encrypted`() = runTest(UnconfinedTestDispatcher()) {
        val p = pair(backgroundScope)
        val field = FakeTarget("all of this")
        p.alice.model.text.attach(field)
        val token = assertIs<TextResult.Encrypted>(p.alice.model.text.encrypt()).token
        assertEquals(token, field.text)
    }

    @Test
    fun `limits chosen for the text are sealed into the token`() = runTest(UnconfinedTestDispatcher()) {
        val p = pair(backgroundScope)
        val token = p.alice.token("once only", opens = OpensChoice.Once, ttl = TtlChoice.Hour)
        p.bob.model.text.attach(FakeTarget(token))
        assertEquals(0, assertIs<TextResult.Opened>(p.bob.model.text.decrypt()).opensRemaining)
        val again = assertIs<TextResult.Unopened>(p.bob.model.text.decrypt())
        assertEquals(OpenResult.Exhausted, again.result)
    }

    @Test
    fun `an expired token says expired`() = runTest(UnconfinedTestDispatcher()) {
        val p = pair(backgroundScope)
        val token = p.alice.token("short lived", ttl = TtlChoice.Hour)
        p.clock.now += 2 * 3_600_000L
        p.bob.model.text.attach(FakeTarget(token))
        assertEquals(OpenResult.Expired, assertIs<TextResult.Unopened>(p.bob.model.text.decrypt()).result)
    }

    @Test
    fun `text with no token is not a message`() = runTest(UnconfinedTestDispatcher()) {
        val p = pair(backgroundScope)
        p.bob.model.text.attach(FakeTarget("just words"))
        val result = assertIs<TextResult.Unopened>(p.bob.model.text.decrypt())
        assertEquals(OpenResult.NotAMessage, result.result)
    }

    @Test
    fun `a token no stored key opens says no match and how many keys were tried`() =
        runTest(UnconfinedTestDispatcher()) {
            val p = Duo(backgroundScope)
            p.alice.contactWithKey("Bob", "alice-side")
            p.bob.contactWithKey("Alice", "another-barcode")
            p.alice.ready()
            p.bob.ready()
            val token = p.alice.token("hidden")
            p.bob.model.text.attach(FakeTarget(token))
            val result = assertIs<TextResult.Unopened>(p.bob.model.text.decrypt())
            assertEquals(OpenResult.NoMatch, result.result)
            assertEquals(1, result.keysTried)
        }

    // ---- the refusals ------------------------------------------------------------------------

    @Test
    fun `a locked app does nothing`() = runTest(UnconfinedTestDispatcher()) {
        val h = Harness(backgroundScope)
        h.contactWithKey("Bob", "code")
        h.model.session.load()
        h.model.session.draft.password = "long enough pw"
        h.model.session.draft.confirm = "long enough pw"
        h.model.sessionActs.onboardSetLock.engage()
        h.model.session.lockNow()
        assertEquals(Phase.Locked, h.model.session.phase)

        val field = FakeTarget("secret")
        h.model.text.attach(field)
        assertEquals(TextResult.AppLocked, h.model.text.encrypt())
        assertEquals(TextResult.AppLocked, h.model.text.decrypt())
        assertEquals("secret", field.text)
        assertEquals(0, field.replaces)
    }

    @Test
    fun `before first run is finished the app is not set up`() = runTest(UnconfinedTestDispatcher()) {
        val h = Harness(backgroundScope)
        h.contactWithKey("Bob", "code")
        val field = FakeTarget("secret")
        // attach loads the stored state in a fresh process; first run has not happened.
        h.model.text.attach(field)
        assertEquals(Phase.Onboarding, h.model.session.phase)
        assertEquals(TextResult.SetupNeeded, h.model.text.encrypt())
        assertEquals("secret", field.text)
    }

    @Test
    fun `attach loads the stored state itself`() = runTest(UnconfinedTestDispatcher()) {
        val h = Harness(backgroundScope)
        h.settingsStore.save(h.settingsStore.load().copy(onboarded = true))
        assertEquals(Phase.Loading, h.model.session.phase)
        h.model.text.attach(FakeTarget("x"))
        assertEquals(Phase.Ready, h.model.session.phase)
    }

    @Test
    fun `with no key at all there is nothing to seal or open`() = runTest(UnconfinedTestDispatcher()) {
        val h = Harness(backgroundScope).ready()
        val field = FakeTarget("secret")
        h.model.text.attach(field)
        assertEquals(TextResult.NoKeys, h.model.text.encrypt())
        h.model.text.attach(FakeTarget("${Envelope.PREFIX}abcdef"))
        assertEquals(TextResult.NoKeys, h.model.text.decrypt())
        assertEquals("secret", field.text)
        // A contact without a key is not a recipient.
        h.book.addContact("Bare")
        assertEquals(TextResult.NoKeys, h.model.text.encrypt())
    }

    @Test
    fun `several keys and no choice asks who it is for, and one key needs no choice`() =
        runTest(UnconfinedTestDispatcher()) {
            val h = Harness(backgroundScope).ready()
            val bob = h.contactWithKey("Bob", "one")
            h.contactWithKey("Cy", "two")
            val field = FakeTarget("secret")
            h.model.text.attach(field)
            assertEquals(TextResult.NoRecipient, h.model.text.encrypt())
            assertEquals("secret", field.text)
            assertTrue(h.model.text.chooseRecipient(bob))
            assertIs<TextResult.Encrypted>(h.model.text.encrypt())

            val solo = Harness(backgroundScope).ready()
            solo.contactWithKey("Only", "k")
            solo.model.text.attach(FakeTarget("x"))
            assertTrue(solo.model.text.recipientChosen, "the only contact with a key is chosen")
        }

    @Test
    fun `choosing someone without a key is refused`() = runTest(UnconfinedTestDispatcher()) {
        val h = Harness(backgroundScope).ready()
        h.contactWithKey("Bob", "one")
        val bare = h.book.addContact("Bare").id
        assertFalse(h.model.text.chooseRecipient(bare))
    }

    @Test
    fun `nothing selected and no text is refused`() = runTest(UnconfinedTestDispatcher()) {
        val h = Harness(backgroundScope).ready()
        h.contactWithKey("Bob", "code")
        val empty = FakeTarget("   ")
        h.model.text.attach(empty)
        assertEquals(TextResult.NothingSelected, h.model.text.encrypt())
        assertEquals(TextResult.NothingSelected, h.model.text.decrypt())
        assertEquals("   ", empty.text)
    }

    @Test
    fun `an unreadable target is reported and not changed`() = runTest(UnconfinedTestDispatcher()) {
        val h = Harness(backgroundScope).ready()
        h.contactWithKey("Bob", "code")
        val field = FakeTarget("secret")
        field.unreadable = true
        assertEquals(TextResult.Unreadable, h.model.text.attach(field))
        assertEquals(TextResult.Unreadable, h.model.text.encrypt())
        assertEquals(TextResult.Unreadable, h.model.text.decrypt())
        assertEquals(0, field.replaces)
    }

    @Test
    fun `a key made with a password this device does not hold needs it typed once`() =
        runTest(UnconfinedTestDispatcher()) {
            val p = Duo(backgroundScope)
            val bob = p.alice.book.addContact("Bob")
            // As after a restart: the key says it needs a password, the device does not have it.
            p.alice.book.restorePairing(StoredPairing("k1", bob.id, "shared-barcode", password = null, passwordRequired = true))
            p.bob.contactWithKey("Alice", "shared-barcode", "pw")
            p.alice.ready()
            p.bob.ready()

            val field = FakeTarget("secret")
            p.alice.model.text.attach(field)
            assertTrue(p.alice.model.text.needsKeyPassword)
            assertEquals("text.keypassword", assertIs<ActState.Blocked>(p.alice.model.textActs.encrypt.state()).gate.id)
            assertEquals(bob.id, assertIs<TextResult.KeyPasswordRequired>(p.alice.model.text.encrypt()).contactId)
            assertEquals("secret", field.text)

            p.alice.model.text.keyPassword = "pw"
            assertEquals(ActState.Ready, p.alice.model.textActs.encrypt.state())
            assertIs<TextResult.Encrypted>(p.alice.model.text.encrypt())
            assertFalse(p.alice.model.text.needsKeyPassword, "remembered for the session")
            assertEquals("", p.alice.model.text.keyPassword)

            p.bob.model.text.attach(FakeTarget(field.text))
            assertEquals("secret", assertIs<TextResult.Opened>(p.bob.model.text.decrypt()).text)
        }

    @Test
    fun `opening with a key that needs a password this device lacks says so`() = runTest(UnconfinedTestDispatcher()) {
        val p = Duo(backgroundScope)
        p.alice.contactWithKey("Bob", "shared-barcode", "pw")
        val alice = p.bob.book.addContact("Alice")
        p.bob.book.restorePairing(StoredPairing("k1", alice.id, "shared-barcode", password = null, passwordRequired = true))
        p.alice.ready()
        p.bob.ready()
        val token = p.alice.token("secret")

        p.bob.model.text.attach(FakeTarget(token))
        assertIs<TextResult.KeyPasswordRequired>(p.bob.model.text.decrypt())
        p.bob.model.text.keyPassword = "pw"
        assertEquals("secret", assertIs<TextResult.Opened>(p.bob.model.text.decrypt()).text)
    }

    // ---- targets that cannot be written ------------------------------------------------------

    @Test
    fun `a read-only target gets the token to copy and is left alone`() = runTest(UnconfinedTestDispatcher()) {
        val p = pair(backgroundScope)
        val field = FakeTarget("secret", editable = false)
        p.alice.model.text.attach(field)
        val result = assertIs<TextResult.NotEditable>(p.alice.model.text.encrypt())
        val token = assertNotNull(result.sealed)
        assertTrue(token.startsWith(Envelope.PREFIX))
        assertEquals("secret", field.text)
        assertEquals(0, field.replaces)

        assertEquals(ActState.Settled, p.alice.model.textActs.copySealed.engage())
        assertEquals(token, p.alice.clipboard.text)
    }

    @Test
    fun `a target that refuses the write is reported the same way`() = runTest(UnconfinedTestDispatcher()) {
        val p = pair(backgroundScope)
        val field = FakeTarget("secret")
        field.refuseReplace = true
        p.alice.model.text.attach(field)
        assertNotNull(assertIs<TextResult.NotEditable>(p.alice.model.text.encrypt()).sealed)
        assertFalse(p.alice.model.text.canRestore)
        assertEquals("secret", field.text)
    }

    @Test
    fun `decrypting in place on a read-only target is refused with nothing written`() =
        runTest(UnconfinedTestDispatcher()) {
            val p = pair(backgroundScope)
            val token = p.alice.token("secret")
            val field = FakeTarget(token, editable = false)
            p.bob.model.text.attach(field)
            assertIs<TextResult.Opened>(p.bob.model.text.decrypt())
            assertNull(assertIs<TextResult.NotEditable>(p.bob.model.text.replaceWithPlain()).sealed)
            assertEquals(token, field.text)
        }

    // ---- undo and put in place ---------------------------------------------------------------

    @Test
    fun `an encrypt can be undone while the text is still what was written`() = runTest(UnconfinedTestDispatcher()) {
        val p = pair(backgroundScope)
        val field = FakeTarget("one two three", 4, 7)
        p.alice.model.text.attach(field)
        assertEquals(ActState.Settled, p.alice.model.textActs.encrypt.engage())
        assertTrue(field.text.contains(Envelope.PREFIX))
        assertEquals(ActState.Ready, p.alice.model.textActs.restore.state())

        assertEquals(ActState.Settled, p.alice.model.textActs.restore.engage())
        assertEquals("one two three", field.text)
        assertEquals(TextResult.Restored, p.alice.model.text.result)
        assertIs<ActState.Blocked>(p.alice.model.textActs.restore.state())
    }

    @Test
    fun `an undo does not overwrite text that has changed since`() = runTest(UnconfinedTestDispatcher()) {
        val p = pair(backgroundScope)
        val field = FakeTarget("one two three", 4, 7)
        p.alice.model.text.attach(field)
        p.alice.model.text.encrypt()
        val written = field.text
        field.text = "somebody typed " + written.drop(4)

        assertEquals(TextResult.CannotRestore, p.alice.model.text.undo())
        assertEquals("somebody typed " + written.drop(4), field.text)
    }

    @Test
    fun `undo with nothing to undo is refused`() = runTest(UnconfinedTestDispatcher()) {
        val p = pair(backgroundScope)
        p.alice.model.text.attach(FakeTarget("x"))
        assertEquals(TextResult.CannotRestore, p.alice.model.text.undo())
        assertEquals("text.restorable", assertIs<ActState.Blocked>(p.alice.model.textActs.restore.state()).gate.id)
    }

    @Test
    fun `plaintext is written over the token only on request, and that too can be undone`() =
        runTest(UnconfinedTestDispatcher()) {
            val p = pair(backgroundScope)
            val token = p.alice.token("secret")
            val field = FakeTarget("note: $token end")
            p.bob.model.text.attach(field)

            assertEquals("text.revealed", assertIs<ActState.Blocked>(p.bob.model.textActs.replaceWithPlain.state()).gate.id)
            assertEquals(ActState.Settled, p.bob.model.textActs.decrypt.engage())
            assertEquals("note: $token end", field.text)

            assertEquals(ActState.Settled, p.bob.model.textActs.replaceWithPlain.engage())
            assertEquals("note: secret end", field.text)
            assertEquals(ActState.Settled, p.bob.model.textActs.restore.engage())
            assertEquals("note: $token end", field.text)
        }

    // ---- the Acts ----------------------------------------------------------------------------

    @Test
    fun `encrypt is blocked by the recipient, then the text, then goes`() = runTest(UnconfinedTestDispatcher()) {
        val h = Harness(backgroundScope).ready()
        val bob = h.contactWithKey("Bob", "code")
        h.contactWithKey("Cy", "code2")
        val field = FakeTarget("   ")
        h.model.text.attach(field)
        val encrypt = h.model.textActs.encrypt

        assertEquals("text.recipient", assertIs<ActState.Blocked>(encrypt.state()).gate.id)
        h.model.text.chooseRecipient(bob)
        assertEquals("text.present", assertIs<ActState.Blocked>(encrypt.state()).gate.id)
        field.text = "hello"
        h.model.text.look()
        assertEquals(ActState.Ready, encrypt.state())
        assertEquals(ActState.Settled, encrypt.engage())
    }

    @Test
    fun `decrypt is blocked until a token is present`() = runTest(UnconfinedTestDispatcher()) {
        val p = pair(backgroundScope)
        p.bob.model.text.attach(FakeTarget("no token here"))
        assertEquals("text.token", assertIs<ActState.Blocked>(p.bob.model.textActs.decrypt.state()).gate.id)
        val token = p.alice.token("hi")
        p.bob.model.text.attach(FakeTarget(token))
        assertEquals(ActState.Ready, p.bob.model.textActs.decrypt.state())
    }

    @Test
    fun `a decrypt that finds nothing is refused on the Act itself`() = runTest(UnconfinedTestDispatcher()) {
        val p = pair(backgroundScope)
        val token = p.alice.token("once", opens = OpensChoice.Once)
        p.bob.model.text.attach(FakeTarget(token))
        assertEquals(ActState.Settled, p.bob.model.textActs.decrypt.engage())
        assertEquals(ActState.Refused(Refusal.Denied), p.bob.model.textActs.decrypt.engage())
    }

    @Test
    fun `hiding drops the plaintext and the copy needs something to copy`() = runTest(UnconfinedTestDispatcher()) {
        val p = pair(backgroundScope)
        val token = p.alice.token("peek")
        p.bob.model.text.attach(FakeTarget(token))
        assertIs<ActState.Blocked>(p.bob.model.textActs.copyPlain.state())
        p.bob.model.textActs.decrypt.engage()
        assertEquals(ActState.Settled, p.bob.model.textActs.copyPlain.engage())
        assertEquals("peek", p.bob.clipboard.text)
        p.bob.model.textActs.hide.engage()
        assertFalse(p.bob.model.text.hasRevealed)
        assertIs<ActState.Blocked>(p.bob.model.textActs.copyPlain.state())
    }

    @Test
    fun `detach lets go of every piece of the text`() = runTest(UnconfinedTestDispatcher()) {
        val p = pair(backgroundScope)
        val token = p.alice.token("peek")
        p.bob.model.text.attach(FakeTarget(token))
        p.bob.model.text.decrypt()
        p.bob.model.text.detach()
        val t = p.bob.model.text
        assertEquals("", t.source)
        assertFalse(t.hasRevealed)
        assertFalse(t.attached)
        assertNull(t.result)
        assertEquals(TextResult.Unreadable, t.decrypt())
    }

    // ---- staged target (the selection menu) --------------------------------------------------

    @Test
    fun `the staged target hands back the selection menu's result and undoes cleanly`() =
        runTest(UnconfinedTestDispatcher()) {
            val p = pair(backgroundScope)
            val staged = StagedTextTarget("secret words", editable = true)
            p.alice.model.text.attach(staged)
            assertFalse(staged.changed)
            val token = assertIs<TextResult.Encrypted>(p.alice.model.text.encrypt()).token
            assertTrue(staged.changed)
            assertEquals(token, staged.current)
            assertEquals(TextResult.Restored, p.alice.model.text.undo())
            assertEquals("secret words", staged.current)
            assertFalse(staged.changed)
        }

    @Test
    fun `a read-only staged target never changes`() = runTest(UnconfinedTestDispatcher()) {
        val p = pair(backgroundScope)
        val staged = StagedTextTarget("secret words", editable = false)
        p.alice.model.text.attach(staged)
        assertIs<TextResult.NotEditable>(p.alice.model.text.encrypt())
        assertEquals("secret words", staged.current)
        assertFalse(staged.changed)
    }

    // ---- words and outcomes ------------------------------------------------------------------

    @Test
    fun `every result has its own words and an outcome`() {
        val all = listOf<TextResult>(
            TextResult.Encrypted("t"),
            TextResult.Opened("a", "plain", null),
            TextResult.Unopened(OpenResult.NotAMessage, 0),
            TextResult.Unopened(OpenResult.Expired, 1),
            TextResult.Unopened(OpenResult.Exhausted, 1),
            TextResult.Unopened(OpenResult.NoMatch, 2),
            TextResult.Replaced,
            TextResult.Restored,
            TextResult.Copied,
            TextResult.NotEditable("t"),
            TextResult.NotEditable(null),
            TextResult.AppLocked,
            TextResult.SetupNeeded,
            TextResult.NoKeys,
            TextResult.NoRecipient,
            TextResult.KeyPasswordRequired("c"),
            TextResult.NothingSelected,
            TextResult.Unreadable,
            TextResult.CannotRestore,
            TextResult.Failed,
        )
        val words = all.map { TextWords.of(it) }
        // Opened shows the plaintext itself; the others each say something different.
        assertEquals(words.size, words.toSet().size, "no two results share their words: $words")
        assertTrue(all.all { TextWords.outcomeOf(it) is Outcome })
    }

    @Test
    fun `outcomes map to honest refusals`() {
        assertEquals(Outcome.Done, TextWords.outcomeOf(TextResult.Encrypted("t")))
        assertEquals(Outcome.Done, TextWords.outcomeOf(TextResult.NotEditable("t")))
        assertEquals(Outcome.Failed(Refusal.Denied), TextWords.outcomeOf(TextResult.NotEditable(null)))
        assertEquals(Outcome.Failed(Refusal.Denied), TextWords.outcomeOf(TextResult.AppLocked))
        assertEquals(Outcome.Failed(Refusal.Denied), TextWords.outcomeOf(TextResult.KeyPasswordRequired(null)))
        assertEquals(Outcome.Failed(Refusal.Invalid), TextWords.outcomeOf(TextResult.NoKeys))
        assertEquals(Outcome.Failed(Refusal.Invalid), TextWords.outcomeOf(TextResult.NothingSelected))
        assertEquals(Outcome.Failed(Refusal.Expired), TextWords.outcomeOf(TextResult.Unopened(OpenResult.Expired, 1)))
        assertEquals(Outcome.Failed(Refusal.Invalid), TextWords.outcomeOf(TextResult.Unopened(OpenResult.NotAMessage, 0)))
        assertEquals(Outcome.Failed(Refusal.Interrupted), TextWords.outcomeOf(TextResult.Unreadable))
        assertEquals(Outcome.Failed(Refusal.Conflicted), TextWords.outcomeOf(TextResult.CannotRestore))
    }
}
