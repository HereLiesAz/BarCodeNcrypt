package com.hereliesaz.barcodencrypt.overlay

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.hereliesaz.barcodencrypt.ports.Clipboard
import com.hereliesaz.barcodencrypt.state.SessionState
import com.hereliesaz.barcodencrypt.text.TextResult

/**
 * What the overlay is showing. The decoded text exists here, in memory, for as long as the plan is
 * held and no longer: [dismiss] drops it, and so does any read made while the session is no longer
 * [SessionState.Phase.Ready] (a lock, a screen-off and a passed unlock window all end there). Nothing
 * is written anywhere.
 */
class OverlayState(
    private val planner: OverlayPlanner,
    private val clipboard: Clipboard,
    private val phase: () -> SessionState.Phase,
) {
    private var held by mutableStateOf<OverlayPlan?>(null)

    /** Bumped by every show and dismiss; work that began under another number drops its result. */
    private var generation = 0

    /** The panel whose text was just copied, for the panel to say so. */
    var copied by mutableStateOf<Int?>(null)
        private set

    /** The plan on screen, or null. Reading it enforces the lock: a plan never outlives it. */
    val plan: OverlayPlan?
        get() {
            val p = held ?: return null
            if (phase() != SessionState.Phase.Ready) {
                dismiss()
                return null
            }
            return p
        }

    val showing: Boolean get() = plan != null

    /** Reads [nodes] (keeping only what could hold a token), plans, and shows. Replaces any plan. */
    suspend fun show(nodes: List<ScreenNode>) {
        val mine = ++generation
        copied = null
        val next = planner.plan(ScreenTokens.relevant(nodes))
        if (mine != generation) return
        held = next
    }

    /** A tap on a panel: a limited message is opened (once, on this tap); an opened one is copied. */
    suspend fun tap(id: Int) {
        val mine = generation
        val panel = plan?.panels?.firstOrNull { it.id == id } ?: return
        when (val body = panel.body) {
            is PanelBody.TapToOpen -> {
                val opened = planner.openOne(panel)
                if (mine != generation) return
                held = held?.replace(opened)
            }
            is PanelBody.Result -> {
                val result = body.result
                if (result is TextResult.Opened) {
                    clipboard.copySensitive(result.text)
                    if (mine == generation) copied = id
                }
            }
        }
    }

    /** Drops the plan and everything decoded in it. Idempotent. */
    fun dismiss() {
        generation++
        held = null
        copied = null
    }
}
