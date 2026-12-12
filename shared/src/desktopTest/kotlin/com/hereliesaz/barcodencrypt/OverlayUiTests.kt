package com.hereliesaz.barcodencrypt

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runComposeUiTest
import com.hereliesaz.barcodencrypt.crypto.Envelope
import com.hereliesaz.barcodencrypt.overlay.Bounds
import com.hereliesaz.barcodencrypt.overlay.OnScreenSource
import com.hereliesaz.barcodencrypt.overlay.OnScreenSources
import com.hereliesaz.barcodencrypt.overlay.ScreenNode
import com.hereliesaz.barcodencrypt.ports.AppSettings
import com.hereliesaz.barcodencrypt.ui.OverlayLayer
import com.hereliesaz.conveyance.Conscience
import com.hereliesaz.conveyance.Severity
import com.hereliesaz.conveyance.compose.ElementRegistry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking

/** The settings section for on-screen decrypting, and the layer drawn over another app. */
@OptIn(ExperimentalTestApi::class)
class OverlayUiTests {
    private class FakePlatform : OnScreenSources {
        override val supported = true
        var granted = emptySet<OnScreenSource>()
        val opened = ArrayList<OnScreenSource>()
        override fun permitted(source: OnScreenSource) = source in granted
        override fun openSystemSettings(source: OnScreenSource): Boolean {
            opened += source
            return true
        }
    }

    private fun ComposeUiTest.exists(tag: String) = onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.await(tag: String) {
        waitUntil(timeoutMillis = 10_000) { exists(tag) }
    }

    /** For a control inside the settings column: it is below the fold, so scroll it into view first. */
    private fun ComposeUiTest.tapScrolled(tag: String) {
        await(tag)
        onNodeWithTag(tag).performScrollTo().performClick()
    }

    private fun ComposeUiTest.tap(tag: String) {
        await(tag)
        onNodeWithTag(tag).performClick()
    }

    private fun <T> withHarness(platform: OnScreenSources, body: (Harness) -> T): T {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            return body(Harness(scope, sources = platform))
        } finally {
            scope.cancel()
        }
    }

    private fun assertNoErrors(registry: ElementRegistry, surface: String) {
        val errors = Conscience.audit(registry.auditFrame(surface)).filter { it.severity == Severity.Error }
        assertTrue(errors.isEmpty(), "Conscience found errors on $surface:\n" + errors.joinToString("\n\n"))
    }

    @Test
    fun `settings has no on-screen section where the platform has no sources`() = runComposeUiTest {
        withHarness(OnScreenSources.None) { h ->
            h.settingsStore.settings = AppSettings(onboarded = true)
            setContent { App(h.model, reducedMotion = true) }
            tap("nav.settings")
            await("settings.about")
            for (s in OnScreenSource.entries) assertFalse(exists("settings.source.${s.id}"))
        }
    }

    @Test
    fun `each source can be turned on alone, says its state, and the section has no proven defects`() = runComposeUiTest {
        val platform = FakePlatform()
        val registry = ElementRegistry()
        withHarness(platform) { h ->
            h.settingsStore.settings = AppSettings(onboarded = true)
            setContent { App(h.model, reducedMotion = true, registry = registry) }
            tap("nav.settings")
            await("settings.source.assistant.state")
            waitForIdle()
            assertNoErrors(registry, "settings")
            for (s in OnScreenSource.entries) onNodeWithTag("settings.source.${s.id}.state").assertTextEquals("Off")
            // Nothing to open while the source is off.
            assertFalse(exists("settings.source.assistant.grant"))

            tapScrolled("settings.source.assistant")
            waitForIdle()
            assertTrue(h.settingsStore.settings.assistantEnabled)
            assertFalse(h.settingsStore.settings.overlayEnabled)
            assertFalse(h.settingsStore.settings.notificationsEnabled)
            onNodeWithTag("settings.source.assistant.state").assertTextEquals("On, but the system permission is missing")
            onNodeWithTag("settings.source.overlay.state").assertTextEquals("Off")
            waitForIdle()
            assertNoErrors(registry, "settings")

            tapScrolled("settings.source.assistant.grant")
            waitForIdle()
            assertEquals(listOf(OnScreenSource.Assistant), platform.opened)

            platform.granted = setOf(OnScreenSource.Assistant)
            h.model.sourceStatus.refresh()
            waitForIdle()
            onNodeWithTag("settings.source.assistant.state").assertTextEquals("Ready")

            tapScrolled("settings.source.assistant")
            waitForIdle()
            assertFalse(h.settingsStore.settings.assistantEnabled)
        }
    }

    // ---- the layer ---------------------------------------------------------------------------

    private fun bounds(top: Int) = Bounds(20, top, 320, top + 80)

    @Test
    fun `the layer shows an opened message at its place, copies it on a tap, and closes on a tap elsewhere`() = runComposeUiTest {
        withHarness(OnScreenSources.None) { alice ->
            runBlocking {
                val bob = Harness(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), alice.crypto)
                alice.contactWithKey("Bob", "shared-barcode")
                bob.contactWithKey("Alice", "shared-barcode")
                for (h in listOf(alice, bob)) {
                    h.model.session.load()
                    h.model.sessionActs.onboardDecline.engage()
                }
                val field = com.hereliesaz.barcodencrypt.text.StagedTextTarget("on the screen", editable = true)
                alice.model.text.attach(field)
                alice.model.text.chooseRecipient(alice.model.contacts.contacts.first().id)
                alice.model.text.encrypt()
                val token = field.current
                assertTrue(token.startsWith(Envelope.PREFIX))
                bob.model.overlay.show(listOf(ScreenNode("look: $token", bounds(100))))
                var closed = 0
                setContent { OverlayLayer(bob.model.overlay, onClose = { closed++ }) }
                await("overlay.panel.0")
                onNodeWithTag("overlay.panel.0").performClick()
                waitForIdle()
                assertEquals("on the screen", bob.clipboard.text)
                onNodeWithTag("overlay.layer").performClick()
                waitForIdle()
                assertEquals(1, closed)
            }
        }
    }

    @Test
    fun `a locked app shows no panel at all`() = runComposeUiTest {
        withHarness(OnScreenSources.None) { h ->
            runBlocking {
                h.model.session.load()
                h.model.sessionActs.onboardDecline.engage()
                h.model.overlay.show(listOf(ScreenNode("${Envelope.PREFIX}AAAA", bounds(10))))
                assertTrue(h.model.overlay.plan != null)
                h.model.session.draft.password = "a long enough pw"
                h.model.session.draft.confirm = "a long enough pw"
                h.model.session.setLock()
                h.model.session.lockNow()
                setContent { OverlayLayer(h.model.overlay, onClose = {}) }
                waitForIdle()
                assertFalse(exists("overlay.panel.0"))
            }
        }
    }
}
