package com.hereliesaz.barcodencrypt.text

import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import com.hereliesaz.barcodencrypt.TextApp
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * The entry behind the text-selection menu (`ACTION_PROCESS_TEXT`). One menu entry; the content
 * decides: a selection holding a BarCodeNcrypt token is opened and shown, anything else is sealed
 * for a contact. When the field is editable the result goes back through `EXTRA_PROCESS_TEXT` and
 * the screen closes, so focus returns to the caller. When the selection is read-only (a web page,
 * a received message) nothing can be written back: decrypting shows the message, encrypting offers
 * the token to copy.
 *
 * It never decrypts on its own. The activity is exported, so an intent from any app reaches it; a
 * token in the text only selects the Decrypt screen, and the open (which is counted, and shows
 * plaintext) happens when the person presses Decrypt.
 *
 * All the rules are in `:shared` ([com.hereliesaz.barcodencrypt.text.TextActions]); this class
 * reads the intent, hands the text over as a [StagedTextTarget] and delivers what comes back.
 */
class ProcessTextActivity : SecureHostActivity() {
    private var staged: StagedTextTarget? = null
    private val scope = MainScope()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val text = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()
        val readOnly = intent.getBooleanExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, false)
        val plan = ProcessTextPlan.decide(text, readOnly)
        if (text == null || plan == ProcessAction.None) {
            setResult(RESULT_CANCELED)
            finish()
            return
        }
        val target = StagedTextTarget(text, editable = !readOnly)
        staged = target
        val model = container.model

        // This activity is exported, so any app can start it with any text. Starting it must never open
        // a message: opening spends one of the sender's allowed opens and unseals plaintext. The screen
        // only looks at the text (no key is touched) and offers Decrypt; the person presses it.
        // Hosting recreations would start from the original text again, so the manifest asks to
        // handle them; a recreation after process death starts over with the system's copy.
        scope.launch {
            try {
                model.text.attach(target)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                setResult(RESULT_CANCELED)
                finish()
            }
        }
        setContent {
            Host {
                TextApp(
                    model,
                    reducedMotion = if (animationsOff()) true else null,
                    onResult = { result ->
                        if (ProcessTextPlan.delivers(result)) deliver(target)
                    },
                )
            }
        }
    }

    /** Hands the staged text back to the field and closes. */
    private fun deliver(target: StagedTextTarget) {
        setResult(RESULT_OK, Intent().putExtra(Intent.EXTRA_PROCESS_TEXT, target.current))
        finish()
    }

    override fun onDestroy() {
        scope.cancel()
        if (staged != null) container.model.text.detach()
        super.onDestroy()
    }
}
