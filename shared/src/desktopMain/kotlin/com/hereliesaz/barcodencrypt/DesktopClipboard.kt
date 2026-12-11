package com.hereliesaz.barcodencrypt

import com.hereliesaz.barcodencrypt.ports.Clipboard
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection

/** The system clipboard, through AWT. */
class DesktopClipboard : Clipboard {
    override suspend fun copy(text: String) {
        Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
    }
}
