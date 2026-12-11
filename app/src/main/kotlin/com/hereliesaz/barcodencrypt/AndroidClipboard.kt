package com.hereliesaz.barcodencrypt

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import com.hereliesaz.barcodencrypt.ports.Clipboard

/**
 * The system clipboard.
 *
 * Every clip is marked sensitive (`EXTRA_IS_SENSITIVE` on Android 13 and newer, the same key the
 * earlier password-manager convention used before that), so previews and clipboard history hide it.
 *
 * A clip holding decrypted text ([copySensitive]) is cleared [CLEAR_AFTER_MS] after it was copied,
 * and when the person locks the app on purpose. It is cleared only if it is still ours: each clip
 * carries a label unique to that copy, and the clipboard is wiped only when its current clip has
 * that label, so something the person copied since is never touched. The label is read from the
 * clip description, which Android lets a background app read; the text itself it may not.
 *
 * Limits (see `docs/android.md`): the timer runs in this process, so if the system kills the
 * process first the clip stays; other apps and keyboards with clipboard history may keep their own
 * copy; and Android lets any app that has focus read the clipboard while the clip is there.
 */
class AndroidClipboard(context: Context) : Clipboard {
    private val manager = context.applicationContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    private val handler = Handler(Looper.getMainLooper())
    private var sensitiveLabel: String? = null
    private var clearTask: Runnable? = null
    private var counter = 0L

    override suspend fun copy(text: String) {
        put(text, label = "BarCodeNcrypt message")
    }

    override suspend fun copySensitive(text: String) {
        val label = "BarCodeNcrypt message ${System.nanoTime()}-${counter++}"
        put(text, label)
        sensitiveLabel = label
        val task = Runnable { clearIfStillOurs() }
        clearTask?.let(handler::removeCallbacks)
        clearTask = task
        handler.postDelayed(task, CLEAR_AFTER_MS)
    }

    override fun clearSensitive() {
        clearIfStillOurs()
    }

    private fun put(text: String, label: String) {
        val clip = ClipData.newPlainText(label, text)
        clip.description.extras = PersistableBundle().apply {
            putBoolean(sensitiveKey(), true)
        }
        manager.setPrimaryClip(clip)
        // A newer copy supersedes the one we were going to clear.
        if (sensitiveLabel != null && sensitiveLabel != label) forget()
    }

    private fun clearIfStillOurs() {
        val mine = sensitiveLabel ?: return
        val current = manager.primaryClipDescription?.label?.toString()
        forget()
        if (current != mine) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            manager.clearPrimaryClip()
        } else {
            manager.setPrimaryClip(ClipData.newPlainText("", ""))
        }
    }

    private fun forget() {
        clearTask?.let(handler::removeCallbacks)
        clearTask = null
        sensitiveLabel = null
    }

    private fun sensitiveKey(): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) ClipDescription.EXTRA_IS_SENSITIVE else LEGACY_SENSITIVE

    companion object {
        /** How long decrypted text stays on the clipboard. */
        const val CLEAR_AFTER_MS = 30_000L

        /** The key keyboards and password managers honoured before Android 13 named it. */
        private const val LEGACY_SENSITIVE = "android.content.extra.IS_SENSITIVE"
    }
}
