package com.hereliesaz.barcodencrypt.text

import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import com.hereliesaz.barcodencrypt.App
import com.hereliesaz.barcodencrypt.acts.Locations

/**
 * The share target (`ACTION_SEND`, `text/plain`). It adds no screens of its own: it fills in the
 * app's own Open or Compose screen and starts the app on it.
 *
 * - Shared text that holds a BarCodeNcrypt token goes to Open with the token filled in. The person
 *   presses Open; nothing is opened (and no open is counted) until they do.
 * - Anything else goes to Compose with the text filled in, to be sealed for a contact and copied
 *   or shared on.
 *
 * It runs in the sharer's task, so Back returns to the app the text came from. The lock, the
 * secure window and locking on leaving are the same as in the launcher activity.
 */
class ShareActivity : SecureHostActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val route = ShareRouting.decide(
            action = intent.action,
            mimeType = intent.type,
            text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString(),
        )
        val start = when (route) {
            is ShareRoute.Open -> Locations.OpenStart
            is ShareRoute.Compose -> Locations.ComposeStart
            ShareRoute.None -> {
                finish()
                return
            }
        }
        val model = container.model
        // A recreation (rotation) must not put the shared text back over what the person has since typed.
        if (savedInstanceState == null) {
            when (route) {
                is ShareRoute.Open -> {
                    model.open.hide()
                    model.open.extraPassword = ""
                    model.open.input = route.token
                }
                is ShareRoute.Compose -> {
                    model.compose.clear()
                    model.compose.text = route.text
                }
                ShareRoute.None -> Unit
            }
        }
        setContent {
            Host {
                App(model, reducedMotion = if (animationsOff()) true else null, start = start)
            }
        }
    }
}
