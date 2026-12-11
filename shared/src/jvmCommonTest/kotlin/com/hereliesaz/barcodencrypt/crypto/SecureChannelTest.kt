package com.hereliesaz.barcodencrypt.crypto

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest

class SecureChannelTest {
    private val crypto = TestCrypto()
    private val alice = Device(crypto)
    private val bob = Device(crypto)

    /** What Alice calls Bob and what Bob calls Alice: local handles for the same shared barcode. */
    private val aliceSeesBob = Pairing("bob", "9780201633610", "hunter2")
    private val bobSeesAlice = Pairing("alice", "9780201633610", "hunter2")

    private fun Device.expectOpened(result: OpenResult): OpenResult.Opened = assertIs<OpenResult.Opened>(result)

    @Test
    fun firstMessageAndReplyRoundTrip() = runTest {
        val token = alice.channel.seal(aliceSeesBob, "hello bob")
        val got = bob.expectOpened(bob.channel.open(token, listOf(bobSeesAlice)))
        assertEquals("hello bob", got.text)
        assertEquals("alice", got.contactId)

        val reply = bob.channel.seal(bobSeesAlice, "hello alice")
        assertEquals("hello alice", alice.expectOpened(alice.channel.open(reply, listOf(aliceSeesBob))).text)
    }

    @Test
    fun laterMessagesReuseTheSessionAndDoNotRepeatKeyStretching() = runTest {
        repeat(3) { alice.channel.seal(aliceSeesBob, "m$it") }
        assertEquals(1, alice.sessions.count("bob"))
    }

    @Test
    fun aWrongPasswordOrBarcodeFindsNoMatch() = runTest {
        val token = alice.channel.seal(aliceSeesBob, "secret")
        assertEquals(OpenResult.NoMatch, bob.channel.open(token, listOf(Pairing("alice", "9780201633610", "wrong"))))
        assertEquals(OpenResult.NoMatch, bob.channel.open(token, listOf(Pairing("alice", "0000000000000", "hunter2"))))
        assertEquals(OpenResult.NoMatch, bob.channel.open(token, emptyList()))
        assertEquals("secret", bob.expectOpened(bob.channel.open(token, listOf(bobSeesAlice))).text)
    }

    @Test
    fun theRightPairingIsFoundAmongSeveral() = runTest {
        val others = listOf(Pairing("carol", "1111111111111"), Pairing("dave", "2222222222222"))
        val token = alice.channel.seal(aliceSeesBob, "for bob")
        val got = bob.expectOpened(bob.channel.open(token, others + bobSeesAlice))
        assertEquals("alice", got.contactId)
    }

    @Test
    fun nonMessagesAreReportedAsSuch() = runTest {
        assertEquals(OpenResult.NotAMessage, bob.channel.open("just chatting", listOf(bobSeesAlice)))
        assertEquals(OpenResult.NotAMessage, bob.channel.open("~BCE1~garbage", listOf(bobSeesAlice)))
    }

    @Test
    fun bothSidesStartingAtOnceKeepTwoWorkingSessions() = runTest {
        val fromAlice = alice.channel.seal(aliceSeesBob, "from alice")
        val fromBob = bob.channel.seal(bobSeesAlice, "from bob")
        assertEquals("from alice", bob.expectOpened(bob.channel.open(fromAlice, listOf(bobSeesAlice))).text)
        assertEquals("from bob", alice.expectOpened(alice.channel.open(fromBob, listOf(aliceSeesBob))).text)
        val next = alice.channel.seal(aliceSeesBob, "again")
        assertEquals("again", bob.expectOpened(bob.channel.open(next, listOf(bobSeesAlice))).text)
    }

    @Test
    fun aTimeLimitedMessageExpires() = runTest {
        val token = alice.channel.seal(aliceSeesBob, "short lived", MessageLimits(ttlMs = 60_000))
        crypto.now += 60_001
        assertEquals(OpenResult.Expired, bob.channel.open(token, listOf(bobSeesAlice)))
    }

    @Test
    fun anOpenedMessageStopsReopeningAfterItsTimeLimit() = runTest {
        val token = alice.channel.seal(aliceSeesBob, "short lived", MessageLimits(ttlMs = 60_000))
        bob.expectOpened(bob.channel.open(token, listOf(bobSeesAlice)))
        crypto.now += 30_000
        bob.expectOpened(bob.channel.open(token, listOf(bobSeesAlice)))
        crypto.now += 30_001
        assertEquals(OpenResult.Expired, bob.channel.open(token, listOf(bobSeesAlice)))
        assertEquals(0, bob.opened.size, "expired plaintext is deleted")
    }

    @Test
    fun anOpenCountIsEnforcedAcrossReopenings() = runTest {
        val token = alice.channel.seal(aliceSeesBob, "twice only", MessageLimits(openCountMax = 2))
        assertEquals(1, bob.expectOpened(bob.channel.open(token, listOf(bobSeesAlice))).opensRemaining)
        assertEquals(0, bob.expectOpened(bob.channel.open(token, listOf(bobSeesAlice))).opensRemaining)
        assertEquals(OpenResult.Exhausted, bob.channel.open(token, listOf(bobSeesAlice)))
        assertEquals(0, bob.opened.only().plaintext.size, "the text is gone; a tombstone remains")
        assertEquals(OpenResult.Exhausted, bob.channel.open(token, listOf(bobSeesAlice)), "stays exhausted")
    }

    @Test
    fun aSingleOpenMessageIsNeverStoredReadable() = runTest {
        val token = alice.channel.seal(aliceSeesBob, "read once", MessageLimits(openCountMax = 1))
        assertEquals("read once", bob.expectOpened(bob.channel.open(token, listOf(bobSeesAlice))).text)
        assertEquals(0, bob.opened.only().plaintext.size)
        assertEquals(OpenResult.Exhausted, bob.channel.open(token, listOf(bobSeesAlice)))
    }

    @Test
    fun aForgedCopyOfAKnownHeaderCannotBurnTheOpenCount() = runTest {
        val token = alice.channel.seal(aliceSeesBob, "mine", MessageLimits(openCountMax = 2))
        bob.expectOpened(bob.channel.open(token, listOf(bobSeesAlice)))
        val real = Envelope.parse(token)!!
        val forged = Envelope.encode(real.headerBytes, ByteArray(real.sealed.size) { 7 })
        repeat(3) { assertEquals(OpenResult.NoMatch, bob.channel.open(forged, listOf(bobSeesAlice))) }
        assertEquals("mine", bob.expectOpened(bob.channel.open(token, listOf(bobSeesAlice))).text)
    }

    @Test
    fun reopeningNamesTheRightContactAmongSeveral() = runTest {
        val pairings = listOf(Pairing("carol", "1111111111111"), bobSeesAlice, Pairing("dave", "2222222222222"))
        val token = alice.channel.seal(aliceSeesBob, "who sent this")
        assertEquals("alice", bob.expectOpened(bob.channel.open(token, pairings)).contactId)
        assertEquals("alice", bob.expectOpened(bob.channel.open(token, pairings.reversed())).contactId)
        assertEquals("alice", bob.expectOpened(bob.channel.open(token, emptyList())).contactId)
    }

    @Test
    fun aLongConversationKeepsWorkingThroughTheChannel() = runTest {
        repeat(6) { round ->
            val out = alice.channel.seal(aliceSeesBob, "a$round")
            assertEquals("a$round", bob.expectOpened(bob.channel.open(out, listOf(bobSeesAlice))).text)
            val back = bob.channel.seal(bobSeesAlice, "b$round")
            assertEquals("b$round", alice.expectOpened(alice.channel.open(back, listOf(aliceSeesBob))).text)
        }
    }

    @Test
    fun expiredCachedMessagesArePurged() = runTest {
        val token = alice.channel.seal(aliceSeesBob, "brief", MessageLimits(ttlMs = 1_000))
        bob.expectOpened(bob.channel.open(token, listOf(bobSeesAlice)))
        assertEquals(1, bob.opened.size)
        crypto.now += 1_001
        bob.channel.purgeExpired()
        assertEquals(0, bob.opened.size)
    }

    @Test
    fun anOverflowingTtlDoesNotExpireTheMessage() = runTest {
        val token = alice.channel.seal(aliceSeesBob, "forever", MessageLimits(ttlMs = Long.MAX_VALUE))
        assertEquals("forever", bob.expectOpened(bob.channel.open(token, listOf(bobSeesAlice))).text)
        assertEquals("forever", bob.expectOpened(bob.channel.open(token, listOf(bobSeesAlice))).text)
    }

    @Test
    fun unreadableStoredStateIsReportedNotSwallowed() = runTest {
        alice.channel.seal(aliceSeesBob, "one")
        alice.sessions.corrupt("bob")
        assertFailsWith<StorageCorruptException> { alice.channel.seal(aliceSeesBob, "two") }
    }

    @Test
    fun aTokenWithALowOrderRatchetKeyIsRejectedNotThrown() = runTest {
        val token = alice.channel.seal(aliceSeesBob, "legit")
        bob.expectOpened(bob.channel.open(token, listOf(bobSeesAlice)))
        val real = Envelope.parse(token)!!
        val evil = MessageHeader(
            real.header.sessionId, ByteArray(32), 0, 1, null, null, crypto.nowMillis(),
        ).encode()
        assertEquals(OpenResult.NoMatch, bob.channel.open(Envelope.encode(evil, ByteArray(40)), listOf(bobSeesAlice)))
        val next = alice.channel.seal(aliceSeesBob, "still fine")
        assertEquals("still fine", bob.expectOpened(bob.channel.open(next, listOf(bobSeesAlice))).text)
    }

    @Test
    fun theExpensiveDerivationRunsOnlyWhenItMustAndFailuresAreRemembered() = runTest {
        val counting = CountingCrypto()
        val a = Device(counting)
        val b = Device(counting)
        val token = a.channel.seal(aliceSeesBob, "first")
        assertEquals(1, counting.argon2Runs, "sender derives once for a new session")

        val bystanders = listOf(Pairing("carol", "1111111111111"), Pairing("dave", "2222222222222"))
        counting.argon2Runs = 0
        b.expectOpened(b.channel.open(token, bystanders + bobSeesAlice))
        assertEquals(3, counting.argon2Runs, "an unknown session costs one derivation per candidate")

        counting.argon2Runs = 0
        val second = a.channel.seal(aliceSeesBob, "second")
        b.expectOpened(b.channel.open(second, bystanders + bobSeesAlice))
        assertEquals(0, counting.argon2Runs, "a known session needs no derivation, whoever else is listed")

        val stranger = Device(counting).channel.seal(Pairing("x", "9999999999999"), "noise")
        counting.argon2Runs = 0
        assertEquals(OpenResult.NoMatch, b.channel.open(stranger, listOf(bobSeesAlice)))
        assertEquals(1, counting.argon2Runs)
        assertEquals(OpenResult.NoMatch, b.channel.open(stranger, listOf(bobSeesAlice)))
        assertEquals(1, counting.argon2Runs, "the same failure is not paid for twice")
        val retry = Pairing("alice", "9999999999999")
        assertEquals("noise", b.expectOpened(b.channel.open(stranger, listOf(retry))).text, "a different pairing is still tried")
    }

    @Test
    fun aMessageWithoutLimitsCanBeReopenedIndefinitely() = runTest {
        val token = alice.channel.seal(aliceSeesBob, "keep")
        repeat(5) { assertEquals("keep", bob.expectOpened(bob.channel.open(token, listOf(bobSeesAlice))).text) }
    }

    @Test
    fun overlappingSealsNeverReuseAMessageKey() = runTest {
        val tokens = (1..8).map { async { alice.channel.seal(aliceSeesBob, "m$it") } }.awaitAll()
        assertEquals(8, tokens.toSet().size)
        val texts = tokens.map { bob.expectOpened(bob.channel.open(it, listOf(bobSeesAlice))).text }.toSet()
        assertEquals((1..8).map { "m$it" }.toSet(), texts)
    }

    @Test
    fun unicodeSurvives() = runTest {
        val text = "naïve — 暗号 🔐"
        val token = alice.channel.seal(aliceSeesBob, text)
        assertEquals(text, bob.expectOpened(bob.channel.open(token, listOf(bobSeesAlice))).text)
    }

    @Test
    fun differentSessionsHaveDifferentIds() = runTest {
        val other = Device(crypto)
        val a = alice.channel.seal(aliceSeesBob, "x")
        val b = other.channel.seal(aliceSeesBob, "x")
        assertNotEquals(a, b)
    }
}
