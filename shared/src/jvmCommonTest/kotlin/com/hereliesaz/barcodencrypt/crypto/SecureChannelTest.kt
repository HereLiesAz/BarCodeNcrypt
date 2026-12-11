package com.hereliesaz.barcodencrypt.crypto

import kotlin.test.Test
import kotlin.test.assertEquals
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
        assertEquals(0, bob.opened.size, "exhausted plaintext is deleted")
        assertEquals(OpenResult.NoMatch, bob.channel.open(token, listOf(bobSeesAlice)), "cannot be decrypted afresh")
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
