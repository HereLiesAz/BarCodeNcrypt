package com.hereliesaz.barcodencrypt

import android.os.Bundle
import android.provider.Settings
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.hereliesaz.barcodencrypt.text.SecureHostActivity

/**
 * The launcher activity. It hosts the shared [App] edge to edge. The secure window, the camera
 * permission host and the scrub-and-lock when it leaves the screen are shared with the other
 * activities that show the app (see [SecureHostActivity]); this adds the system's animation
 * setting.
 */
class MainActivity : SecureHostActivity() {
    private var animationsOff by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            Host {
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
}
