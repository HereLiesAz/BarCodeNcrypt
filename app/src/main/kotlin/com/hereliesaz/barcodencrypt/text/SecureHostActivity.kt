package com.hereliesaz.barcodencrypt.text

import android.graphics.Color
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.hereliesaz.barcodencrypt.AppContainer
import com.hereliesaz.barcodencrypt.BarcodeApplication
import com.hereliesaz.barcodencrypt.scanner.ActivityCameraPermissionHost
import com.hereliesaz.barcodencrypt.ui.Ink

/**
 * What every activity that shows the app shares: the window is secure (no screenshot, no recents
 * thumbnail), it draws edge to edge on the app's black, it hosts the camera permission prompt, and
 * when it leaves the screen the app is scrubbed and locked again.
 *
 * The permission host is here, not in the launcher alone, because any screen that draws the shared
 * `App` can reach a scan (share, then Contacts, then a key). The host is attached while the
 * activity is started and detached when it stops, so the activity on screen is the one that owns
 * the prompt, whichever order the system creates and destroys them in.
 *
 * Leaving the screen runs [com.hereliesaz.barcodencrypt.AppModel.scrub] (key passwords, drafts,
 * opened messages, undo snapshots) and then puts the lock back when there is one.
 */
abstract class SecureHostActivity : ComponentActivity() {
    protected val container: AppContainer get() = (application as BarcodeApplication).container

    // Registered during construction, as the result API requires.
    private val cameraPermission = ActivityCameraPermissionHost(this)

    override fun onCreate(savedInstanceState: Bundle?) {
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
    }

    override fun onStart() {
        super.onStart()
        container.scanner.attach(cameraPermission)
    }

    /** True when the system's animations are off; the app then draws without motion. */
    protected fun animationsOff(): Boolean =
        Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

    @Composable
    protected fun Host(content: @Composable () -> Unit) {
        Box(Modifier.fillMaxSize().background(Ink.Black).windowInsetsPadding(WindowInsets.safeDrawing)) {
            content()
        }
    }

    override fun onStop() {
        if (!isChangingConfigurations) {
            // Leaving the app ends any scan, drops everything sensitive held in memory, and puts
            // the lock back (when there is one).
            container.scanner.cancel()
            container.model.scrub()
            container.model.session.lockNow(clearClipboard = false)
        }
        container.scanner.detach(cameraPermission)
        super.onStop()
    }
}
