package com.hereliesaz.barcodencrypt.text

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.hereliesaz.barcodencrypt.BarcodeApplication
import com.hereliesaz.barcodencrypt.MainActivity
import com.hereliesaz.barcodencrypt.R
import com.hereliesaz.barcodencrypt.state.SessionState
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * An optional action bar that sits where a keyboard goes. It is not a typing keyboard and says so
 * in its name; the person keeps their own keyboard and switches to this one only to encrypt or
 * decrypt, then switches back.
 *
 * Panel: who to encrypt for, Encrypt, Decrypt, and a button that switches back to the previous
 * keyboard. Encrypt takes the selection (else all the text) of the field and replaces it with the
 * token; Undo puts it back. Decrypt reads the selection (else the token in the text), shows the
 * message in the panel with a Copy button, and never writes it into the field.
 *
 * It runs in the app's process, with the app's lock. When the app is locked or a key's password is
 * not held, the panel says so and offers to open the app; it never asks for a password itself.
 * Password fields are refused and their text is never read. Nothing is read from a field until a
 * button is pressed, and nothing about a field is stored.
 *
 * All rules are in `:shared` ([TextActions]); this class is views and wiring.
 */
class BarcodeInputMethodService : InputMethodService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val model get() = (application as BarcodeApplication).container.model

    // The keyboard's own holder: it detaches only its own field, never another entry point's target.
    private val text: TextActions by lazy { model.newTextActions() }

    private var verdict: ImeFieldPolicy.Verdict = ImeFieldPolicy.Verdict.Refused(ImeFieldPolicy.Reason.NoTextField)
    private var target: InputConnectionTarget? = null

    // True from a button press until its result is shown: the buttons are off, a second tap is ignored.
    private var working = false

    private lateinit var contactButton: Button
    private lateinit var encryptButton: Button
    private lateinit var decryptButton: Button
    private lateinit var undoButton: Button
    private lateinit var copyButton: Button
    private lateinit var openAppButton: Button
    private lateinit var statusView: TextView
    private lateinit var plainView: TextView

    override fun onCreate() {
        super.onCreate()
        // The panel can show a decrypted message: no screenshots or screen recording of it.
        window?.window?.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
    }

    // A bar, not a typing surface: never take over the screen in landscape.
    override fun onEvaluateFullscreenMode(): Boolean = false

    override fun onCreateInputView(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(ContextCompat.getColor(context, R.color.ink_black))
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        root.addView(label(getString(R.string.ime_title), bold = true))

        contactButton = button(getString(R.string.ime_contact_none), outlined = true) { cycleContact() }
        root.addView(contactButton)

        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        encryptButton = button(getString(R.string.ime_encrypt), outlined = false) { run { text.encrypt() } }
        decryptButton = button(getString(R.string.ime_decrypt), outlined = false) { run { text.decrypt() } }
        actions.addView(encryptButton, weighted())
        actions.addView(decryptButton, weighted())
        root.addView(actions)

        statusView = label("").apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        root.addView(statusView)
        plainView = label("").apply {
            visibility = View.GONE
            textSize = 18f
        }
        root.addView(ScrollView(this).apply {
            addView(plainView)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(96))
        })

        val extras = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        undoButton = button(getString(R.string.ime_undo), outlined = true) { run { text.undo() } }
        copyButton = button(getString(R.string.ime_copy), outlined = true) { run { text.copyRevealed() } }
        openAppButton = button(getString(R.string.ime_open_app), outlined = true) { openApp() }
        extras.addView(undoButton, weighted())
        extras.addView(copyButton, weighted())
        extras.addView(openAppButton, weighted())
        root.addView(extras)

        root.addView(button(getString(R.string.ime_switch), outlined = true) { switchBack() })
        refresh()
        return root
    }

    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        verdict = ImeFieldPolicy.assess(info.inputType, info.imeOptions)
        val allowed = verdict as? ImeFieldPolicy.Verdict.Allowed
        // A restart of input in the same field keeps what was opened or written for it; a new field
        // is a new target, and whatever was opened or written for the last one is dropped.
        val sameField = restarting && target != null && allowed != null
        if (!sameField) {
            target = allowed?.let { InputConnectionTarget({ currentInputConnection }, editable = true) }
            text.detach()
        }
        refresh()
        // Loading the stored state reads no field: it tells the panel whether the app is locked.
        scope.launch {
            try {
                text.prepare()
                refresh()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                refresh(TextResult.Failed)
            }
        }
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        val incognito = (verdict as? ImeFieldPolicy.Verdict.Allowed)?.incognito == true
        // The plaintext never outlives the field it was read for.
        text.detach()
        target = null
        if (incognito) text.forgetChoices()
        if (::plainView.isInitialized) refresh()
        super.onFinishInputView(finishingInput)
    }

    override fun onDestroy() {
        scope.cancel()
        if (::plainView.isInitialized) plainView.text = ""
        model.release(text)
        super.onDestroy()
    }

    /** Runs one operation on the field, then shows what came of it. */
    private fun run(operation: suspend () -> TextResult) {
        val mine = target ?: return
        if (working) return
        scope.launch {
            working = true
            refresh()
            val result = try {
                if (!text.isAttachedTo(mine)) text.attach(mine, read = false)
                operation()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                TextResult.Failed
            } finally {
                working = false
            }
            refresh(result)
        }
    }

    private fun cycleContact() {
        val recipients = text.recipients
        if (recipients.isEmpty()) return
        val current = recipients.indexOfFirst { it.id == text.recipientId }
        text.chooseRecipient(recipients[(current + 1) % recipients.size].id)
        refresh()
    }

    private fun openApp() {
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        requestHideSelf(0)
    }

    private fun switchBack() {
        val switched = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && switchToPreviousInputMethod()
        if (!switched) {
            (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker()
        }
    }

    /** Brings every view in line with the field and the last result. */
    private fun refresh(result: TextResult? = null) {
        if (!::statusView.isInitialized) return
        val refused = verdict as? ImeFieldPolicy.Verdict.Refused
        val session = (application as BarcodeApplication).container.model.session
        val recipient = text.recipients.firstOrNull { it.id == text.recipientId }
        contactButton.text = recipient?.let { getString(R.string.ime_contact, it.name) } ?: getString(R.string.ime_contact_none)
        contactButton.contentDescription = getString(R.string.ime_contact_description)

        val usable = refused == null
        encryptButton.isEnabled = usable && !working && !text.busy
        decryptButton.isEnabled = usable && !working && !text.busy
        contactButton.isEnabled = usable && text.recipients.size > 1
        undoButton.visibility = if (text.canRestore) View.VISIBLE else View.GONE

        // A locked app shows no plaintext, whatever a holder may still be carrying.
        val shown = text.revealed.takeIf { session.phase == SessionState.Phase.Ready }
        plainView.visibility = if (shown != null) View.VISIBLE else View.GONE
        plainView.text = shown?.text.orEmpty()
        copyButton.visibility = if (shown != null) View.VISIBLE else View.GONE

        val needsApp = result is TextResult.AppLocked || result is TextResult.SetupNeeded ||
            result is TextResult.KeyPasswordRequired || session.phase == SessionState.Phase.Locked
        openAppButton.visibility = if (needsApp) View.VISIBLE else View.GONE

        statusView.text = when {
            refused != null -> getString(
                if (refused.reason == ImeFieldPolicy.Reason.Password) R.string.ime_refused_password else R.string.ime_refused_no_field,
            )
            result is TextResult.Opened -> openedLine(result)
            result != null -> TextWords.of(result)
            session.phase == SessionState.Phase.Locked -> TextWords.of(TextResult.AppLocked)
            else -> getString(R.string.ime_ready)
        }
    }

    private fun openedLine(opened: TextResult.Opened): String {
        val from = opened.from.takeIf { it.isNotBlank() }?.let { getString(R.string.ime_from, it) }
        val left = opened.opensRemaining?.let {
            if (it > 0) getString(R.string.ime_opens_left, it) else getString(R.string.ime_no_opens_left)
        }
        return listOfNotNull(from, left).joinToString(". ").ifEmpty { getString(R.string.ime_opened) }
    }

    // ---- views -------------------------------------------------------------------------------

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun weighted() = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
        marginEnd = dp(8)
    }

    private fun label(value: String, bold: Boolean = false) = TextView(this).apply {
        text = value
        setTextColor(ContextCompat.getColor(context, R.color.ink_bone))
        textSize = 14f
        if (bold) setTypeface(typeface, Typeface.BOLD)
        setPadding(0, dp(4), 0, dp(4))
    }

    private fun button(value: String, outlined: Boolean, onClick: () -> Unit) = Button(this).apply {
        text = value
        isAllCaps = false
        minimumHeight = dp(48)
        minHeight = dp(48)
        gravity = Gravity.CENTER
        val bone = ContextCompat.getColor(context, R.color.ink_bone)
        val black = ContextCompat.getColor(context, R.color.ink_black)
        setTextColor(if (outlined) bone else black)
        background = GradientDrawable().apply {
            setColor(if (outlined) Color.TRANSPARENT else bone)
            setStroke(dp(1), bone)
        }
        setOnClickListener { onClick() }
    }
}
