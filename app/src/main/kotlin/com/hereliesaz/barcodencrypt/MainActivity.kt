package com.hereliesaz.barcodencrypt

import android.Manifest
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.hereliesaz.barcodencrypt.acts.Locations
import com.hereliesaz.barcodencrypt.text.SecureHostActivity

/**
 * The launcher activity. It hosts the shared [App] edge to edge. The secure window, the camera
 * permission host and the scrub-and-lock when it leaves the screen are shared with the other
 * activities that show the app (see [SecureHostActivity]); this adds the system's animation
 * setting, the permission to post notifications (asked for from the on-screen decrypting settings)
 * and the Compose start the overlay's quick action uses.
 */
class MainActivity : SecureHostActivity() {
    private var animationsOff by mutableStateOf(false)

    // Registered during construction, as the result API requires. Whatever the answer, the settings
    // section reads the permission again on return.
    private val postNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        container.model.sourceStatus.refresh()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val start = if (intent.getStringExtra(EXTRA_START) == START_COMPOSE) Locations.ComposeStart else Locations.Home
        setContent {
            Host {
                // The person's own setting still applies when the system does not ask for less motion.
                App(container.model, reducedMotion = if (animationsOff) true else null, start = start)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // "Remove animations" in system settings sets the animator scale to zero.
        animationsOff = Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        // Back from a system page where a source's permission may have changed.
        container.model.sourceStatus.refresh()
        container.sources.requestPostNotifications = {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) postNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    override fun onPause() {
        container.sources.requestPostNotifications = null
        super.onPause()
    }

    companion object {
        /** Which place to open on, set by the overlay's quick action. */
        const val EXTRA_START = "com.hereliesaz.barcodencrypt.START"
        const val START_COMPOSE = "compose"
    }
}
