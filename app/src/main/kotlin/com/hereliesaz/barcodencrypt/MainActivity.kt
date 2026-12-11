package com.hereliesaz.barcodencrypt

import android.graphics.Color
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.hereliesaz.barcodencrypt.scanner.ActivityCameraPermissionHost
import com.hereliesaz.barcodencrypt.ui.Ink

/**
 * The only activity. It hosts the shared [App] edge to edge and does three things the shared code
 * cannot: marks the window secure (no screenshots, no recents thumbnail), tells the app when the
 * system's animations are off, and locks the app when it leaves the screen.
 */
class MainActivity : ComponentActivity() {
    private val container: AppContainer get() = (application as BarcodeApplication).container

    // Registered during construction, as the result API requires.
    private val cameraPermission = ActivityCameraPermissionHost(this)

    private var animationsOff by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        container.scanner.attach(cameraPermission)
        setContent {
            Box(Modifier.fillMaxSize().background(Ink.Black).windowInsetsPadding(WindowInsets.safeDrawing)) {
                // The person's own setting still applies when the system does not ask for less motion.
                App(container.model, reducedMotion = if (animationsOff) true else null)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // "Remove animations" in system settings sets the animator scale to zero.
        animationsOff = Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }

    override fun onStop() {
        if (!isChangingConfigurations) {
            // Leaving the app ends any scan and puts the lock back (when there is one), which also
            // drops the key passwords held in memory.
            container.scanner.cancel()
            container.model.session.lockNow()
        }
        super.onStop()
    }

    override fun onDestroy() {
        container.scanner.detach(cameraPermission)
        super.onDestroy()
    }
}
