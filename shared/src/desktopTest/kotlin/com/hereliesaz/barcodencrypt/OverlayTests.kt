package com.hereliesaz.barcodencrypt

import com.hereliesaz.barcodencrypt.crypto.Envelope
import com.hereliesaz.barcodencrypt.data.SealedSettingsStore
import com.hereliesaz.barcodencrypt.overlay.Bounds
import com.hereliesaz.barcodencrypt.overlay.OnScreenSource
import com.hereliesaz.barcodencrypt.overlay.OnScreenSources
import com.hereliesaz.barcodencrypt.overlay.OverlayPlanner
import com.hereliesaz.barcodencrypt.overlay.PanelBody
import com.hereliesaz.barcodencrypt.overlay.PlanStatus
import com.hereliesaz.barcodencrypt.overlay.ScreenNode
import com.hereliesaz.barcodencrypt.overlay.ScreenTokens
import com.hereliesaz.barcodencrypt.overlay.SourceState
import com.hereliesaz.barcodencrypt.overlay.TokenOpener
import com.hereliesaz.barcodencrypt.crypto.OpenResult
import com.hereliesaz.barcodencrypt.crypto.TestCrypto
import com.hereliesaz.barcodencrypt.ports.AppSettings
import com.hereliesaz.barcodencrypt.ports.OpensChoice
import com.hereliesaz.barcodencrypt.state.SessionState.Phase
import com.hereliesaz.barcodencrypt.text.StagedTextTarget
import com.hereliesaz.barcodencrypt.text.TextResult
import com.hereliesaz.conveyance.ActState
import com.hereliesaz.conveyance.Outcome
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest

/** Screen text in, panels out: the pure part of on-screen decrypting. */
@OptIn(ExperimentalCoroutinesApi::class)
class OverlayTests {
    private val p = Envelope.PREFIX
    private fun box(l: Int, t: Int, r: Int, b: Int) = Bounds(l, t, r, b)
    private fun node(text: String, b: Bounds = box(0, 0, 300, 60), editable: Boolean = false) = ScreenNode(text, b, editable)

    /** Counts opens and answers with a fixed outcome. */
    private class CountingOpener(val answer: TextResult = TextResult.Unopened(OpenResult.NoMatch, 1)) : TokenOpener {
        val opened = ArrayList<String>()
        override suspend fun open(token: String): TextResult {
            opened += token
            return answer
        }
    }

    private fun planner(opener: TokenOpener, phase: Phase = Phase.Ready) = OverlayPlanner({ phase }, opener)

    // ---- finding tokens ----------------------------------------------------------------------

    @Test
    fun `a token inside prose is found with its node's bounds`() {
        val found = ScreenTokens.find(listOf(node("hey ${p}AbC_-9 thanks", box(10, 20, 310, 80))))
        assertEquals(1, found.size)
        assertEquals("${p}AbC_-9", found[0].token)
        assertEquals(box(10, 20, 310, 80), found[0].bounds)
    }

    @Test
    fun `two tokens in one node are both found`() {
        val found = ScreenTokens.find(listOf(node("${p}AAAA and ${p}BBBB")))
        assertEquals(listOf("${p}AAAA", "${p}BBBB"), found.map { it.token })
    }

    @Test
    fun `a token split across nodes is joined in reading order and the bounds are united`() {
        // Given out of order: reading order is by top, then left.
        val nodes = listOf(
            node("CCCC", box(10, 140, 200, 190)),
            node("${p}AAAA", box(10, 20, 200, 70)),
            node("BBBB", box(10, 80, 220, 130)),
            node("a sentence that follows", box(10, 200, 400, 240)),
        )
        val found = ScreenTokens.find(nodes)
        assertEquals(1, found.size)
        assertEquals("${p}AAAABBBBCCCC", found[0].token)
        assertEquals(box(10, 20, 220, 190), found[0].bounds)
    }

    @Test
    fun `a node that is prose ends the join and is not taken`() {
        val found = ScreenTokens.find(listOf(node("${p}AAAA", box(0, 0, 100, 50)), node("not part of it", box(0, 60, 100, 110))))
        assertEquals("${p}AAAA", found.single().token)
    }

    @Test
    fun `a prefix alone is not a token`() {
        assertTrue(ScreenTokens.find(listOf(node(p), node("${p} nothing"))).isEmpty())
    }

    @Test
    fun `only what could hold a token is kept`() {
        val nodes = listOf(node("${p}AAAA"), node("BBBB"), node("an ordinary sentence"), node("Hello"))
        val kept = ScreenTokens.relevant(nodes)
        assertEquals(listOf("${p}AAAA", "BBBB"), kept.map { it.text })
    }

    @Test
    fun `node text never reaches a log through toString`() {
        assertFalse(node("very private words").toString().contains("private"))
    }

    // ---- planning ----------------------------------------------------------------------------

    @Test
    fun `overlapping bounds are pushed apart so every panel can be read`() = runTest {
        val opener = CountingOpener()
        val same = box(0, 100, 300, 160)
        val plan = planner(opener).plan(listOf(node("${p}AAAA", same), node("${p}BBBB", same), node("${p}CCCC", box(0, 120, 300, 180))))
        val panels = plan.panels
        assertEquals(3, panels.size)
        for (i in panels.indices) for (j in i + 1 until panels.size) {
            assertFalse(panels[i].bounds.intersects(panels[j].bounds), "panels $i and $j overlap")
        }
        assertEquals(100, panels.first().bounds.top)
    }

    @Test
    fun `a panel without bounds still gets room`() = runTest {
        val plan = planner(CountingOpener()).plan(listOf(node("${p}AAAA", box(0, 0, 0, 0))))
        assertTrue(plan.panels.single().bounds.height >= OverlayPlanner.MIN_HEIGHT)
    }

    @Test
    fun `many tokens are capped and the rest are counted`() = runTest {
        val nodes = (0 until 25).map { node("${p}T$it", box(0, it * 100, 300, it * 100 + 60)) }
        val opener = CountingOpener()
        val plan = planner(opener).plan(nodes)
        assertEquals(OverlayPlanner.MAX_PANELS, plan.panels.size)
        assertEquals(5, plan.omitted)
        assertEquals(OverlayPlanner.MAX_PANELS, opener.opened.size)
    }

    @Test
    fun `the same token twice is opened once`() = runTest {
        val opener = CountingOpener()
        val plan = planner(opener).plan(listOf(node("${p}AAAA", box(0, 0, 100, 60)), node("${p}AAAA", box(0, 200, 100, 260))))
        assertEquals(2, plan.panels.size)
        assertEquals(1, opener.opened.size)
    }

    @Test
    fun `a locked app opens nothing and shows no panels`() = runTest {
        val opener = CountingOpener()
        val plan = planner(opener, Phase.Locked).plan(listOf(node("${p}AAAA")))
        assertEquals(PlanStatus.Locked, plan.status)
        assertTrue(plan.panels.isEmpty())
        assertTrue(opener.opened.isEmpty())
    }

    @Test
    fun `an app not set up says so and opens nothing`() = runTest {
        val opener = CountingOpener()
        for (phase in listOf(Phase.Onboarding)) {
            assertEquals(PlanStatus.SetupNeeded, planner(opener, phase).plan(listOf(node("${p}AAAA"))).status)
        }
        assertEquals(PlanStatus.Unavailable, planner(opener, Phase.Unreadable).plan(listOf(node("${p}AAAA"))).status)
        assertTrue(opener.opened.isEmpty())
    }

    // ---- with real keys ----------------------------------------------------------------------

    private class Duo(scope: CoroutineScope) {
        val crypto = TestCrypto()
        val alice = Harness(scope, crypto)
        val bob = Harness(scope, crypto)
    }

    private suspend fun Harness.ready(): Harness {
        model.session.load()
        model.sessionActs.onboardDecline.engage()
        assertEquals(Phase.Ready, model.session.phase)
        return this
    }

    private suspend fun pair(scope: CoroutineScope): Duo {
        val d = Duo(scope)
        d.alice.contactWithKey("Bob", "shared-barcode")
        d.bob.contactWithKey("Alice", "shared-barcode")
        d.alice.ready()
        d.bob.ready()
        return d
    }

    private suspend fun Harness.token(text: String, opens: OpensChoice? = null): String {
        val field = StagedTextTarget(text, editable = true)
        model.text.attach(field)
        opens?.let { model.text.chooseOpens(it) }
        assertIs<TextResult.Encrypted>(model.text.encrypt())
        return field.current.also { model.text.detach() }
    }

    @Test
    fun `a token without limits is opened as soon as the overlay is shown`() = runTest(UnconfinedTestDispatcher()) {
        val d = pair(backgroundScope)
        val token = d.alice.token("see you at noon")
        d.bob.model.overlay.show(listOf(node("hi $token", box(5, 5, 305, 65))))
        val panel = d.bob.model.overlay.plan!!.panels.single()
        val body = assertIs<PanelBody.Result>(panel.body)
        val opened = assertIs<TextResult.Opened>(body.result)
        assertEquals("see you at noon", opened.text)
        assertEquals("Alice", opened.from)
    }

    @Test
    fun `a token with an open limit is never opened until it is tapped, and then once`() = runTest(UnconfinedTestDispatcher()) {
        val d = pair(backgroundScope)
        val token = d.alice.token("burn after reading", OpensChoice.entries.first { it.count == 1 })
        val overlay = d.bob.model.overlay
        overlay.show(listOf(node(token)))
        val first = overlay.plan!!.panels.single()
        assertEquals(1, assertIs<PanelBody.TapToOpen>(first.body).opensMax)

        // Showing again (the screen was read twice) still does not spend it.
        overlay.show(listOf(node(token)))
        assertIs<PanelBody.TapToOpen>(overlay.plan!!.panels.single().body)

        overlay.tap(first.id)
        val opened = assertIs<TextResult.Opened>(assertIs<PanelBody.Result>(overlay.plan!!.panels.single().body).result)
        assertEquals("burn after reading", opened.text)
        assertEquals(0, opened.opensRemaining)

        // A tap on an opened panel copies it, as sensitive text.
        overlay.tap(first.id)
        assertEquals("burn after reading", d.bob.clipboard.text)
        assertTrue(d.bob.clipboard.sensitive)
        assertEquals(first.id, overlay.copied)
    }

    @Test
    fun `text that only looks like a token is said to be no message`() = runTest(UnconfinedTestDispatcher()) {
        val d = pair(backgroundScope)
        d.bob.model.overlay.show(listOf(node("${p}AAAAAAAA")))
        val result = assertIs<PanelBody.Result>(d.bob.model.overlay.plan!!.panels.single().body).result
        assertEquals(OpenResult.NotAMessage, assertIs<TextResult.Unopened>(result).result)
    }

    @Test
    fun `a token from a stranger with no matching key says so`() = runTest(UnconfinedTestDispatcher()) {
        val d = pair(backgroundScope)
        val stranger = Harness(backgroundScope, d.crypto)
        stranger.contactWithKey("Bob", "another-barcode")
        stranger.ready()
        val token = stranger.token("hello")
        d.bob.model.overlay.show(listOf(node(token)))
        val result = assertIs<PanelBody.Result>(d.bob.model.overlay.plan!!.panels.single().body).result
        assertEquals(OpenResult.NoMatch, assertIs<TextResult.Unopened>(result).result)
    }

    @Test
    fun `without any key every token says there is no key`() = runTest(UnconfinedTestDispatcher()) {
        val d = pair(backgroundScope)
        val token = d.alice.token("hello")
        val empty = Harness(backgroundScope, d.crypto).ready()
        empty.model.overlay.show(listOf(node(token)))
        val result = assertIs<PanelBody.Result>(empty.model.overlay.plan!!.panels.single().body).result
        assertEquals(TextResult.NoKeys, result)
    }

    @Test
    fun `locking drops the plan and the decoded text with it`() = runTest(UnconfinedTestDispatcher()) {
        val d = pair(backgroundScope)
        val pw = "a long enough pw"
        d.bob.model.session.draft.password = pw
        d.bob.model.session.draft.confirm = pw
        assertEquals(Outcome.Done, d.bob.model.session.setLock())
        val token = d.alice.token("secret words")
        d.bob.model.overlay.show(listOf(node(token)))
        assertTrue(d.bob.model.overlay.showing)

        d.bob.model.session.lockNow()
        assertNull(d.bob.model.overlay.plan)
        assertFalse(d.bob.model.overlay.showing)
    }

    @Test
    fun `leaving into an unlock window and an expired window both drop the plan`() = runTest(UnconfinedTestDispatcher()) {
        val d = pair(backgroundScope)
        val token = d.alice.token("secret words")
        val overlay = d.bob.model.overlay
        overlay.show(listOf(node(token)))
        d.bob.model.scrubPlaintext()
        assertNull(overlay.plan)

        // A plan shown while locked is not shown: the app must be unlocked first.
        val pw = "a long enough pw"
        d.bob.model.session.draft.password = pw
        d.bob.model.session.draft.confirm = pw
        d.bob.model.session.setLock()
        d.bob.model.session.lockNow()
        overlay.show(listOf(node(token)))
        assertNull(overlay.plan)
    }

    @Test
    fun `dismissing drops everything and a late result does not bring it back`() = runTest(UnconfinedTestDispatcher()) {
        val d = pair(backgroundScope)
        val token = d.alice.token("hello")
        val overlay = d.bob.model.overlay
        overlay.show(listOf(node(token)))
        overlay.dismiss()
        assertNull(overlay.plan)
        assertNull(overlay.copied)
    }

    // ---- settings and sources ----------------------------------------------------------------

    private class FakePlatform(var granted: Set<OnScreenSource> = emptySet(), var canOpen: Boolean = true) : OnScreenSources {
        override val supported = true
        val opened = ArrayList<OnScreenSource>()
        override fun permitted(source: OnScreenSource) = source in granted
        override fun openSystemSettings(source: OnScreenSource): Boolean {
            opened += source
            return canOpen
        }
    }

    private fun harnessWith(scope: CoroutineScope, platform: OnScreenSources): Harness = Harness(scope, sources = platform)

    @Test
    fun `settings carry the three opt-ins, all off by default, and survive a round trip`() {
        val defaults = AppSettings()
        assertFalse(defaults.overlayEnabled || defaults.assistantEnabled || defaults.notificationsEnabled)
        val on = AppSettings(onboarded = true, overlayEnabled = true, notificationsEnabled = true)
        assertEquals(on, SealedSettingsStore.decode(SealedSettingsStore.encode(on)))
        // An older file has none of the lines: every source stays off.
        assertEquals(defaults.copy(onboarded = true), SealedSettingsStore.decode("onboarded=true\n"))
    }

    @Test
    fun `each source is its own opt-in and shows off, permission missing, ready`() = runTest(UnconfinedTestDispatcher()) {
        val platform = FakePlatform()
        val h = harnessWith(backgroundScope, platform).ready()
        val status = h.model.sourceStatus
        for (s in OnScreenSource.entries) assertEquals(SourceState.Off, status.state(s))

        assertEquals(ActState.Settled, h.model.sessionActs.source(OnScreenSource.Assistant).engage())
        assertEquals(SourceState.PermissionMissing, status.state(OnScreenSource.Assistant))
        assertEquals(SourceState.Off, status.state(OnScreenSource.Overlay))
        assertEquals(SourceState.Off, status.state(OnScreenSource.Notifications))
        assertTrue(h.settingsStore.settings.assistantEnabled)
        assertFalse(h.settingsStore.settings.overlayEnabled)

        platform.granted = setOf(OnScreenSource.Assistant)
        status.refresh()
        assertEquals(SourceState.Ready, status.state(OnScreenSource.Assistant))

        assertEquals(ActState.Settled, h.model.sessionActs.source(OnScreenSource.Assistant).engage())
        assertEquals(SourceState.Off, status.state(OnScreenSource.Assistant))
    }

    @Test
    fun `the system page is offered only once the source is on`() = runTest(UnconfinedTestDispatcher()) {
        val platform = FakePlatform()
        val h = harnessWith(backgroundScope, platform).ready()
        val grant = h.model.sessionActs.grant(OnScreenSource.Overlay)
        assertIs<ActState.Blocked>(grant.state())
        h.model.sessionActs.source(OnScreenSource.Overlay).engage()
        assertEquals(ActState.Settled, grant.engage())
        assertEquals(listOf(OnScreenSource.Overlay), platform.opened)
        platform.canOpen = false
        assertIs<ActState.Refused>(h.model.sessionActs.grant(OnScreenSource.Overlay).engage())
    }

    @Test
    fun `where the platform has no sources the section has nothing to say and nothing is ready`() = runTest(UnconfinedTestDispatcher()) {
        val h = Harness(backgroundScope).ready()
        assertFalse(h.model.sourceStatus.supported)
        for (s in OnScreenSource.entries) assertEquals(SourceState.Off, h.model.sourceStatus.state(s))
    }
}
