package com.hereliesaz.barcodencrypt.overlay

import android.content.Context
import android.content.Intent
import com.hereliesaz.barcodencrypt.AppModel
import com.hereliesaz.barcodencrypt.state.SessionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Chooses where decoded text is drawn, for any source that has read a screen.
 *
 * - App unlocked and "Display over other apps" opted into and granted: the overlay window, which
 *   draws exactly over the token and needs no activity.
 * - Otherwise (locked, or no overlay permission): the transparent [OverlayActivity], which puts the
 *   app's own unlock screen up first when locked and then draws the same layer in its own window.
 *
 * Only the nodes that could hold a token are ever held, and only until the overlay shows them.
 */
class OverlayPresenter(private val context: Context, private val model: AppModel, private val host: OverlayHost) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** [startActivity] lets a system-bound caller (the assistant session) start the activity its own way. */
    fun present(nodes: List<ScreenNode>, startActivity: (Intent) -> Unit = { context.startActivity(it) }) {
        val relevant = ScreenTokens.relevant(nodes)
        scope.launch {
            if (model.session.phase == SessionState.Phase.Loading) model.session.load()
            val unlocked = model.session.phase == SessionState.Phase.Ready
            if (unlocked && model.sourceStatus.state(OnScreenSource.Overlay) == SourceState.Ready) {
                model.overlay.show(relevant)
                if (model.overlay.showing && host.show()) return@launch
                model.overlay.dismiss()
            }
            // Locked, or the window could not be shown: the activity unlocks first, then shows.
            PendingScreen.hold(relevant)
            startActivity(OverlayActivity.intent(context))
        }
    }
}
