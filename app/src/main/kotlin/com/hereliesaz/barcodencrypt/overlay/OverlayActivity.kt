package com.hereliesaz.barcodencrypt.overlay

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.runtime.LaunchedEffect
import com.hereliesaz.barcodencrypt.App
import com.hereliesaz.barcodencrypt.MainActivity
import com.hereliesaz.barcodencrypt.state.SessionState
import com.hereliesaz.barcodencrypt.text.SecureHostActivity

/**
 * What was read from a screen while the app was locked, held in memory until the unlock finishes
 * (or the activity goes away). It is already cut down to the nodes that could hold a token
 * ([ScreenTokens.relevant]); everything else on the screen was dropped when it was read.
 */
internal object PendingScreen {
    private var nodes: List<ScreenNode>? = null

    @Synchronized
    fun hold(next: List<ScreenNode>) {
        nodes = next
    }

    @Synchronized
    fun take(): List<ScreenNode>? = nodes.also { nodes = null }

    @Synchronized
    fun drop() {
        nodes = null
    }
}

/**
 * The transparent trampoline. It is what shows the decoded text when the overlay window cannot (the
 * permission is off, or the app is locked), and what puts the app's own unlock screen up first when
 * it is locked: the lock is never bypassed. Once the session is unlocked the screen shown is only
 * [OverlayLayer], over the app that was being read. Back, a tap outside the panels, or the plan
 * ending closes it, and closing it scrubs and locks like leaving any other screen of the app.
 */
class OverlayActivity : SecureHostActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val model = container.model
        setContent {
            // Loads the stored state in a fresh process; shows the unlock screen while locked.
            if (model.session.phase != SessionState.Phase.Ready) {
                App(model, reducedMotion = if (animationsOff()) true else null)
            } else {
                LaunchedEffect(Unit) {
                    val read = PendingScreen.take()
                    if (read != null) model.overlay.show(read) else if (!model.overlay.showing) finish()
                }
                ScreenLayer(
                    model = model,
                    onClose = { model.overlay.dismiss(); finish() },
                    onCompose = {
                        model.overlay.dismiss()
                        startActivity(
                            Intent(this@OverlayActivity, MainActivity::class.java)
                                .putExtra(MainActivity.EXTRA_START, MainActivity.START_COMPOSE),
                        )
                        finish()
                    },
                )
            }
        }
    }

    override fun onDestroy() {
        PendingScreen.drop()
        if (isFinishing) container.model.overlay.dismiss()
        super.onDestroy()
    }

    companion object {
        fun intent(context: Context): Intent =
            Intent(context, OverlayActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
    }
}
