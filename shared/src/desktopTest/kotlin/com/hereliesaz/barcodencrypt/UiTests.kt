package com.hereliesaz.barcodencrypt

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import com.hereliesaz.barcodencrypt.crypto.FastArgon2
import com.hereliesaz.barcodencrypt.crypto.PasswordLock
import com.hereliesaz.barcodencrypt.crypto.TestCrypto
import com.hereliesaz.barcodencrypt.ports.AppSettings
import com.hereliesaz.conveyance.Conscience
import com.hereliesaz.conveyance.Severity
import com.hereliesaz.conveyance.compose.ElementRegistry
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking

/** The main flows, driven through the rendered Acts on the desktop target. */
@OptIn(ExperimentalTestApi::class)
class UiTests {

    private fun ComposeUiTest.exists(tag: String) =
        onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.await(tag: String) {
        try {
            waitUntil(timeoutMillis = 10_000) { exists(tag) }
        } catch (timeout: androidx.compose.ui.test.ComposeTimeoutException) {
            val tags = onAllNodes(
                androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.TestTag),
            ).fetchSemanticsNodes().map { it.config[androidx.compose.ui.semantics.SemanticsProperties.TestTag] + "=" + it.config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.StateDescription) { "-" } + "@" + it.boundsInRoot }
            throw AssertionError("never saw '$tag'; tags present: $tags")
        }
    }

    private fun ComposeUiTest.tap(tag: String) {
        await(tag)
        onNodeWithTag(tag).performClick()
    }

    private fun ComposeUiTest.type(tag: String, text: String) {
        await(tag)
        onNodeWithTag(tag).performTextInput(text)
    }

    private fun <T> withHarness(
        crypto: TestCrypto = TestCrypto(),
        body: (Harness, CoroutineScope) -> T,
    ): T {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            return body(Harness(scope, crypto), scope)
        } finally {
            scope.cancel()
        }
    }

    private fun ComposeUiTest.show(h: Harness, registry: ElementRegistry? = null) {
        setContent { App(h.model, reducedMotion = true, registry = registry) }
    }

    /**
     * [beneath] names resolvers that live on the place underneath the one being audited. The
     * frame counts the gates of every offered Act, including those of an occluded place beneath
     * (Places keeps it composed), but only the top place's elements as present, so those gates
     * read as dead ends. It is a frame artifact, not a defect of the audited screen.
     */
    private fun assertNoErrors(registry: ElementRegistry, surface: String, beneath: Set<String> = emptySet()) {
        val findings = Conscience.audit(registry.auditFrame(surface))
        val errors = findings.filter { f -> f.severity == Severity.Error && beneath.none { f.where.endsWith("/$it") } }
        assertTrue(errors.isEmpty(), "Conscience found errors on $surface:\n" + errors.joinToString("\n\n"))
    }

    @Test
    fun `first run can decline the lock and reach home`() = runComposeUiTest {
        withHarness { h, _ ->
            show(h)
            tap("onboarding.decline")
            await("nav.compose")
        }
    }

    @Test
    fun `unreadable storage is said plainly and the reset waits for the typed word`() = runComposeUiTest {
        val registry = ElementRegistry()
        var wiped = 0
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val h = Harness(scope, startupFault = true, reset = com.hereliesaz.barcodencrypt.ports.StorageReset { wiped++ })
            show(h, registry)
            await("storage.unreadable")
            waitForIdle()
            assertNoErrors(registry, "unreadable")

            tap("storage.reset")
            waitForIdle()
            assertTrue(wiped == 0, "nothing is erased before the word is typed")

            type("storage.confirm", "ERASE")
            tap("storage.reset")
            await("storage.wiped")
            assertTrue(wiped == 1)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `a lock keeps the app closed until the right password`() = runComposeUiTest {
        val crypto = TestCrypto()
        withHarness(crypto) { h, _ ->
            h.settingsStore.settings = AppSettings(onboarded = true)
            h.lockStore.record = PasswordLock(crypto, FastArgon2).create("the right one")
            show(h)

            type("lock.current", "the wrong one")
            tap("lock.unlock")
            waitForIdle()
            assertTrue(!exists("nav.open"), "a wrong password must not open the app")
        }
    }

    @Test
    fun `the right password opens the app`() = runComposeUiTest {
        val crypto = TestCrypto()
        withHarness(crypto) { h, _ ->
            h.settingsStore.settings = AppSettings(onboarded = true)
            h.lockStore.record = PasswordLock(crypto, FastArgon2).create("the right one")
            show(h)
            type("lock.current", "the right one")
            tap("lock.unlock")
            await("nav.open")
        }
    }

    @Test
    fun `a contact can be added and opened, and the surface has no proven defects`() = runComposeUiTest {
        val registry = ElementRegistry()
        withHarness { h, _ ->
            h.settingsStore.settings = AppSettings(onboarded = true)
            show(h, registry)
            tap("nav.contacts")
            type("contacts.name", "Mara")
            tap("contacts.add")
            await("contacts.row.c1")
            waitForIdle()
            assertNoErrors(registry, "contacts")

            tap("contacts.row.c1")
            await("contact.rename.go")
            waitForIdle()
            assertNoErrors(registry, "contact", beneath = setOf("contact.new.name"))
        }
    }

    @Test
    fun `home has no proven defects`() = runComposeUiTest {
        val registry = ElementRegistry()
        withHarness { h, _ ->
            h.settingsStore.settings = AppSettings(onboarded = true)
            show(h, registry)
            await("nav.open")
            waitForIdle()
            assertNoErrors(registry, "home")
        }
    }

    @Test
    fun `settings shows which build is running, and has no proven defects`() = runComposeUiTest {
        val registry = ElementRegistry()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val h = Harness(scope, info = AppInfo("0.10.0", 17))
            h.settingsStore.settings = AppSettings(onboarded = true)
            show(h, registry)
            tap("nav.settings")
            await("settings.about")
            waitForIdle()
            onNodeWithTag("settings.about").assertTextEquals("BarCodeNcrypt 0.10.0 (17)")
            assertNoErrors(registry, "settings")
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `settings offers the unlock timeout, saves the choice, and has no proven defects`() = runComposeUiTest {
        val registry = ElementRegistry()
        withHarness { h, _ ->
            h.settingsStore.settings = AppSettings(onboarded = true)
            show(h, registry)
            tap("nav.settings")
            await("settings.unlock.Off")
            waitForIdle()
            assertNoErrors(registry, "settings")

            tap("settings.unlock.Five")
            waitForIdle()
            assertTrue(h.settingsStore.settings.unlockTimeout == com.hereliesaz.barcodencrypt.ports.UnlockTimeout.Five)
            tap("settings.unlock.Off")
            waitForIdle()
            assertTrue(h.settingsStore.settings.unlockTimeout == com.hereliesaz.barcodencrypt.ports.UnlockTimeout.Off)
        }
    }

    @Test
    fun `a pasted message opens and a stranger's text is named as such`() = runComposeUiTest {
        val clock = TestCrypto()
        withHarness(clock) { bob, scope ->
            val alice = Harness(scope, clock)
            runBlocking {
                alice.contactWithKey("Bob", "shared")
                bob.contactWithKey("Alice", "shared")
            }
            alice.model.compose.chooseRecipient(alice.model.contacts.contacts.first().id)
            alice.model.compose.text = "see you at noon"
            runBlocking { alice.model.composeActs.encrypt.engage() }
            val token = alice.model.compose.output!!

            bob.settingsStore.settings = AppSettings(onboarded = true)
            show(bob)
            tap("nav.open")
            type("open.input", "not a message at all")
            tap("open.go")
            await("open.notamessage")

            bob.model.open.input = token
            tap("open.go")
            await("open.text")
            onNodeWithTag("open.text").assertTextEquals("see you at noon")
        }
    }

    @Test
    fun `compose seals a message for a contact with a key`() = runComposeUiTest {
        val registry = ElementRegistry()
        withHarness { h, _ ->
            h.settingsStore.settings = AppSettings(onboarded = true)
            val id = runBlocking { h.contactWithKey("Bob", "shared") }
            show(h, registry)
            tap("nav.compose")
            tap("compose.to.$id")
            type("compose.text", "hello there")
            tap("compose.encrypt")
            await("compose.output")
            waitForIdle()
            assertNoErrors(registry, "compose")
        }
    }
}
