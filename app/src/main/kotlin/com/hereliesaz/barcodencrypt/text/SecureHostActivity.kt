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
import com.hereliesaz.barcodencrypt.ui.Ink

/**
 * What every entry point that is not the launcher shares: the window is secure (no screenshot, no
 * recents thumbnail), it draws edge to edge on the app's black, and when it leaves the screen the
 * app locks again, which also drops every key password held in memory.
 */
abstract class SecureHostActivity : ComponentActivity() {
    protected val container: AppContainer get() = (application as BarcodeApplication).container

    override fun onCreate(savedInstanceState: Bundle?) {
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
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
        if (!isChangingConfigurations) container.model.session.lockNow()
        super.onStop()
    }
}
