package com.hereliesaz.barcodencrypt

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import com.hereliesaz.barcodencrypt.crypto.Envelope
import com.hereliesaz.barcodencrypt.crypto.TestCrypto
import com.hereliesaz.barcodencrypt.ports.AppSettings
import com.hereliesaz.barcodencrypt.text.StagedTextTarget
import com.hereliesaz.barcodencrypt.text.TextResult
import com.hereliesaz.conveyance.Conscience
import com.hereliesaz.conveyance.Severity
import com.hereliesaz.conveyance.compose.ElementRegistry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking

/** The selection-menu screen, driven through its rendered Acts. */
@OptIn(ExperimentalTestApi::class)
class TextUiTests {

    private fun ComposeUiTest.exists(tag: String) = onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.await(tag: String) {
        waitUntil(timeoutMillis = 10_000) { exists(tag) }
    }

    private fun ComposeUiTest.tap(tag: String) {
        await(tag)
        onNodeWithTag(tag).performClick()
    }

    private fun <T> withHarness(crypto: TestCrypto = TestCrypto(), body: (Harness, CoroutineScope) -> T): T {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            return body(Harness(scope, crypto), scope)
        } finally {
            scope.cancel()
        }
    }

    private fun assertNoErrors(registry: ElementRegistry, surface: String) {
        val errors = Conscience.audit(registry.auditFrame(surface)).filter { it.severity == Severity.Error }
        assertTrue(errors.isEmpty(), "Conscience found errors on $surface:\n" + errors.joinToString("\n\n"))
    }

    @Test
    fun `encrypting the selection hands back the token, and the screen has no proven defects`() = runComposeUiTest {
        val registry = ElementRegistry()
        withHarness { h, _ ->
            h.settingsStore.settings = AppSettings(onboarded = true)
            val id = runBlocking { h.contactWithKey("Bob", "shared") }
            val staged = StagedTextTarget("meet at noon", editable = true)
            runBlocking { h.model.session.load() }
            runBlocking { h.model.text.attach(staged) }
            var delivered: TextResult? = null
            setContent { TextApp(h.model, reducedMotion = true, registry = registry, onResult = { delivered = it }) }

            await("text.encrypt")
            await("text.source")
            onNodeWithTag("text.source").assertTextEquals("meet at noon")
            tap("text.to.$id")
            waitForIdle()
            assertNoErrors(registry, "text.encrypt")

            tap("text.encrypt")
            waitUntil(timeoutMillis = 10_000) { delivered != null }
            assertIs<TextResult.Encrypted>(delivered)
            assertTrue(staged.current.startsWith(Envelope.PREFIX))
        }
    }

    @Test
    fun `decrypting shows the message and writes nothing`() = runComposeUiTest {
        val registry = ElementRegistry()
        val clock = TestCrypto()
        withHarness(clock) { bob, scope ->
            val alice = Harness(scope, clock)
            runBlocking {
                alice.contactWithKey("Bob", "shared")
                bob.contactWithKey("Alice", "shared")
                alice.model.session.load()
                alice.model.sessionActs.onboardDecline.engage()
                alice.model.text.attach(StagedTextTarget("see you at noon", editable = true))
                alice.model.text.encrypt()
            }
            val token = alice.model.text.sealed!!

            bob.settingsStore.settings = AppSettings(onboarded = true)
            val staged = StagedTextTarget(token, editable = false)
            runBlocking { bob.model.session.load() }
            runBlocking { bob.model.text.attach(staged) }
            setContent { TextApp(bob.model, reducedMotion = true, registry = registry) }

            tap("text.decrypt")
            await("text.plain")
            onNodeWithTag("text.plain").assertTextEquals("see you at noon")
            waitForIdle()
            assertNoErrors(registry, "text.decrypt")
            assertEquals(token, staged.current)
        }
    }
}
