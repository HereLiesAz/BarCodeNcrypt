package com.hereliesaz.barcodencrypt

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import com.hereliesaz.barcodencrypt.ports.Clipboard

/** The system clipboard. On Android 13 and newer the clip is marked sensitive, so previews hide it. */
class AndroidClipboard(context: Context) : Clipboard {
    private val manager = context.applicationContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager

    override suspend fun copy(text: String) {
        val clip = ClipData.newPlainText("BarCodeNcrypt message", text)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            clip.description.extras = PersistableBundle().apply {
                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            }
        }
        manager.setPrimaryClip(clip)
    }
}
