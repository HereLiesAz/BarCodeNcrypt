package com.hereliesaz.barcodencrypt.overlay

import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.provider.Settings
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.hereliesaz.barcodencrypt.AppModel
import com.hereliesaz.barcodencrypt.MainActivity
import com.hereliesaz.barcodencrypt.ui.OverlayLayer

/**
 * The lifecycle a [ComposeView] needs when it lives in a window the app added itself (no activity
 * owns it). Created, then resumed while the window is up, destroyed when it is taken down.
 */
internal class WindowOwner : LifecycleOwner, SavedStateRegistryOwner {
    private val registry = LifecycleRegistry(this)
    private val saved = SavedStateRegistryController.create(this)

    init {
        saved.performAttach()
        saved.performRestore(null)
        registry.currentState = Lifecycle.State.CREATED
    }

    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry: SavedStateRegistry get() = saved.savedStateRegistry

    fun resume() {
        registry.currentState = Lifecycle.State.RESUMED
    }

    fun destroy() {
        registry.currentState = Lifecycle.State.DESTROYED
    }
}

/** Where the layer's top-left is on the screen, measured by the view that shows it. */
@Composable
internal fun ScreenLayer(model: AppModel, onClose: () -> Unit, onCompose: (() -> Unit)?) {
    val view = LocalView.current
    var originX by remember { mutableStateOf(0) }
    var originY by remember { mutableStateOf(0) }
    val showing = model.overlay.showing
    // The plan went away (dismissed, locked, screen off, deadline): the window goes with it.
    var seen by remember { mutableStateOf(false) }
    LaunchedEffect(showing) {
        if (showing) seen = true else if (seen) onClose()
    }
    Box(
        Modifier.fillMaxSize().onGloballyPositioned {
            val at = IntArray(2)
            view.getLocationOnScreen(at)
            originX = at[0]
            originY = at[1]
        },
    ) {
        OverlayLayer(model.overlay, onClose = onClose, originX = originX, originY = originY, onCompose = onCompose)
    }
}

/**
 * The "Display over other apps" window. No service: the window belongs to the process, lives only
 * while the plan does, and is taken down the moment the plan is dropped (dismiss, Back, a tap
 * outside the panels, lock, screen off, the unlock window passing). It is `FLAG_SECURE`, so the
 * plaintext is not in screenshots or screen recordings.
 */
class OverlayHost(context: Context, private val model: AppModel) {
    private val app = context.applicationContext
    private val windows = app.getSystemService(WindowManager::class.java)
    private var view: View? = null
    private var owner: WindowOwner? = null

    /** The permission "Display over other apps" is held now. */
    fun canDraw(): Boolean = Settings.canDrawOverlays(app)

    val isUp: Boolean get() = view != null

    /** Puts the layer up over whatever is on screen. False when the permission is missing. */
    fun show(): Boolean {
        if (view != null) return true
        if (!canDraw()) return false
        val own = WindowOwner()
        val root = BackLayout(app) { model.overlay.dismiss() }
        val compose = ComposeView(app).apply {
            setContent {
                ScreenLayer(model, onClose = { model.overlay.dismiss(); hide() }, onCompose = { openCompose() })
            }
        }
        root.addView(compose, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        root.setViewTreeLifecycleOwner(own)
        root.setViewTreeSavedStateRegistryOwner(own)
        compose.setViewTreeLifecycleOwner(own)
        compose.setViewTreeSavedStateRegistryOwner(own)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_SECURE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        )
        try {
            windows.addView(root, params)
        } catch (refused: RuntimeException) {
            // The permission was revoked between the check and the add, or the system refused the window.
            own.destroy()
            return false
        }
        own.resume()
        view = root
        owner = own
        return true
    }

    /** Takes the window down. Idempotent. */
    fun hide() {
        val v = view ?: return
        view = null
        try {
            windows.removeViewImmediate(v)
        } catch (gone: IllegalArgumentException) {
            // Already removed.
        }
        owner?.destroy()
        owner = null
    }

    /** The quick action: the app's Compose screen, from where the token is copied. */
    private fun openCompose() {
        model.overlay.dismiss()
        hide()
        app.startActivity(
            Intent(app, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_START, MainActivity.START_COMPOSE)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    /** A window root that hears Back (a focusable overlay window gets key events). */
    private class BackLayout(context: Context, private val onBack: () -> Unit) : FrameLayout(context) {
        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            if (event.keyCode == KeyEvent.KEYCODE_BACK) {
                if (event.action == KeyEvent.ACTION_UP) onBack()
                return true
            }
            return super.dispatchKeyEvent(event)
        }
    }
}
