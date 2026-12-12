package com.hereliesaz.barcodencrypt.overlay

import com.hereliesaz.barcodencrypt.crypto.Envelope
import com.hereliesaz.barcodencrypt.state.SessionState
import com.hereliesaz.barcodencrypt.text.StagedTextTarget
import com.hereliesaz.barcodencrypt.text.TextActions
import com.hereliesaz.barcodencrypt.text.TextResult
import com.hereliesaz.barcodencrypt.text.TokenFinder

/** A rectangle in screen pixels. [right] and [bottom] are exclusive. */
data class Bounds(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top

    fun union(other: Bounds): Bounds =
        Bounds(minOf(left, other.left), minOf(top, other.top), maxOf(right, other.right), maxOf(bottom, other.bottom))

    fun intersects(other: Bounds): Boolean =
        left < other.right && other.left < right && top < other.bottom && other.top < bottom

    fun moveTo(newTop: Int): Bounds = Bounds(left, newTop, right, newTop + height)
}

/**
 * One piece of text some source saw on the screen of another app (an accessibility-free assist
 * structure node, a notification line). The text is another person's: [toString] keeps it out of
 * logs and test output.
 */
class ScreenNode(val text: String, val bounds: Bounds, val editable: Boolean = false) {
    override fun toString(): String = "ScreenNode(length=${text.length}, bounds=$bounds, editable=$editable)"
}

/** A token found on screen, with where to draw it. */
class FoundToken(val token: String, val bounds: Bounds, val editable: Boolean) {
    override fun toString(): String = "FoundToken(length=${token.length}, bounds=$bounds)"
}

/** What a panel shows. Plaintext only ever exists inside a [PanelBody.Result] holding [TextResult.Opened]. */
sealed interface PanelBody {
    /** The token carries an open limit, so it is never opened on its own: only on a tap. */
    class TapToOpen(val opensMax: Int) : PanelBody

    /** The outcome of opening, said honestly: opened, not a message, expired, exhausted, no key. */
    class Result(val result: TextResult) : PanelBody
}

class OverlayPanel(val id: Int, val token: String, val bounds: Bounds, val editable: Boolean, val body: PanelBody) {
    fun with(body: PanelBody): OverlayPanel = OverlayPanel(id, token, bounds, editable, body)

    override fun toString(): String = "OverlayPanel(id=$id, bounds=$bounds)"
}

/** Why a plan has no panels, or that it does. */
enum class PlanStatus { Ready, Locked, SetupNeeded, Unavailable }

class OverlayPlan(val status: PlanStatus, val panels: List<OverlayPanel>, val omitted: Int = 0) {
    fun replace(panel: OverlayPanel): OverlayPlan =
        OverlayPlan(status, panels.map { if (it.id == panel.id) panel else it }, omitted)

    override fun toString(): String = "OverlayPlan($status, panels=${panels.size}, omitted=$omitted)"

    companion object {
        val Empty = OverlayPlan(PlanStatus.Ready, emptyList())
    }
}

/** Opens one token and says what came of it. The one place an open is counted. */
fun interface TokenOpener {
    suspend fun open(token: String): TextResult
}

/**
 * Opens through [TextActions] (the same machinery as the selection menu and the keyboard), so an
 * overlay cannot disagree with them about a rule. The token is staged in a read-only target and
 * let go of the moment it is opened.
 */
class TextActionsOpener(private val actions: TextActions) : TokenOpener {
    override suspend fun open(token: String): TextResult {
        actions.attach(StagedTextTarget(token, editable = false))
        try {
            return actions.decrypt()
        } finally {
            actions.detach()
        }
    }
}

/** Finding tokens in a list of [ScreenNode]s. Pure. */
object ScreenTokens {
    /** A node that could be the middle or end of a token that a layout split: only token characters. */
    private fun continuation(node: ScreenNode): String? {
        val t = node.text.trim()
        if (t.isEmpty() || t.contains(Envelope.PREFIX)) return null
        return t.takeIf { s -> s.all { TokenFinder.isTokenChar(it) } }
    }

    /**
     * Nodes in reading order (top, then left). A token inside one node is found with
     * [TokenFinder]. When it runs to the end of its node, the following nodes that hold nothing but
     * token characters are joined on (a token wrapped across views) and the bounds are the union of
     * every node that contributed. A token whose first part is mid-sentence is positioned at its
     * whole node: the structure has no glyph positions.
     */
    fun find(nodes: List<ScreenNode>): List<FoundToken> {
        val ordered = ordered(nodes)
        val used = HashSet<Int>()
        val found = ArrayList<FoundToken>()
        for ((i, node) in ordered.withIndex()) {
            if (i in used) continue
            val text = node.text
            var from = 0
            while (from < text.length) {
                val range = TokenFinder.find(text.substring(from), whole = false) ?: break
                val start = from + range.first
                val end = from + range.last + 1
                var token = text.substring(start, end)
                var bounds = node.bounds
                if (text.substring(end).isBlank()) {
                    var j = i + 1
                    while (j < ordered.size && j !in used) {
                        val part = continuation(ordered[j]) ?: break
                        token += part
                        bounds = bounds.union(ordered[j].bounds)
                        used += j
                        j++
                    }
                }
                found += FoundToken(token, bounds, node.editable)
                from = end
            }
        }
        return found
    }

    /**
     * Keeps only what [find] could use, so the rest of a screen is dropped as soon as it is read.
     * Anything held while the app waits for an unlock is this much and no more.
     */
    fun relevant(nodes: List<ScreenNode>): List<ScreenNode> {
        val kept = ArrayList<ScreenNode>()
        var open = false
        for (node in ordered(nodes)) {
            when {
                node.text.contains(Envelope.PREFIX) -> { kept += node; open = true }
                // A fragment of letters counts only when it directly follows a token (or a
                // fragment of one), the way [find] joins them; a lone word is just a word.
                open && continuation(node) != null -> kept += node
                else -> open = false
            }
        }
        return kept
    }

    private fun ordered(nodes: List<ScreenNode>): List<ScreenNode> =
        nodes.filter { it.text.isNotEmpty() }
            .sortedWith(compareBy<ScreenNode>({ it.bounds.top }, { it.bounds.left }))
}

/** Turns what is on a screen into panels. No platform types; the unlock rule is [phase]. */
class OverlayPlanner(
    private val phase: () -> SessionState.Phase,
    private val opener: TokenOpener,
    /** Loads stored state in a fresh process (a service can be the first thing to run). */
    private val prepare: suspend () -> Unit = {},
) {
    suspend fun plan(nodes: List<ScreenNode>): OverlayPlan {
        prepare()
        val gate = when (phase()) {
            SessionState.Phase.Ready -> null
            SessionState.Phase.Locked -> PlanStatus.Locked
            SessionState.Phase.Onboarding, SessionState.Phase.Loading -> PlanStatus.SetupNeeded
            SessionState.Phase.Unreadable, SessionState.Phase.Wiped -> PlanStatus.Unavailable
        }
        if (gate != null) return OverlayPlan(gate, emptyList())
        val tokens = ScreenTokens.find(nodes)
        val kept = tokens.take(MAX_PANELS)
        val cache = HashMap<String, TextResult>()
        val panels = ArrayList<OverlayPanel>()
        for ((id, found) in kept.withIndex()) {
            val max = Envelope.parse(found.token)?.header?.openCountMax
            val body = if (max != null) {
                // A limited message is spent by opening it. Never on its own.
                PanelBody.TapToOpen(max)
            } else {
                PanelBody.Result(cache.getOrPut(found.token) { opener.open(found.token) })
            }
            panels += OverlayPanel(id, found.token, found.bounds, found.editable, body)
        }
        return OverlayPlan(PlanStatus.Ready, spread(panels), omitted = tokens.size - kept.size)
    }

    /** The tap: opens one limited panel. Refuses (leaves it as it was) unless the app is unlocked. */
    suspend fun openOne(panel: OverlayPanel): OverlayPanel {
        if (panel.body !is PanelBody.TapToOpen) return panel
        if (phase() != SessionState.Phase.Ready) return panel.with(PanelBody.Result(TextResult.AppLocked))
        return panel.with(PanelBody.Result(opener.open(panel.token)))
    }

    /**
     * Panels that would cover one another are pushed down so each can be read. A panel is at least
     * [MIN_HEIGHT] tall (a notification line has no bounds at all). Order is reading order.
     */
    internal fun spread(panels: List<OverlayPanel>): List<OverlayPanel> {
        val placed = ArrayList<OverlayPanel>()
        val ordered = panels.sortedWith(compareBy<OverlayPanel>({ it.bounds.top }, { it.bounds.left }, { it.id }))
        for (p in ordered) {
            var b = p.bounds
            if (b.height < MIN_HEIGHT) b = Bounds(b.left, b.top, maxOf(b.right, b.left + MIN_WIDTH), b.top + MIN_HEIGHT)
            while (true) {
                val hit = placed.filter { it.bounds.intersects(b) }.maxOfOrNull { it.bounds.bottom } ?: break
                b = b.moveTo(hit + GAP)
            }
            placed += OverlayPanel(p.id, p.token, b, p.editable, p.body)
        }
        return placed
    }

    companion object {
        /** Opening is key stretching; a screen full of tokens must not hold the phone for minutes. */
        const val MAX_PANELS = 20
        const val MIN_HEIGHT = 48
        const val MIN_WIDTH = 160
        const val GAP = 8
    }
}
