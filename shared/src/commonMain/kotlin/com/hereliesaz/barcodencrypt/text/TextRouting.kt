package com.hereliesaz.barcodencrypt.text

/** What the text-selection menu entry does with the text it was handed. */
sealed interface ProcessAction {
    /** The text holds a token: open it and show the result. */
    data object Decrypt : ProcessAction

    /** Plain text in an editable field: seal it and hand the token back to replace the selection. */
    data object Encrypt : ProcessAction

    /** Plain text in a read-only selection: seal it and offer to copy the token. */
    data object EncryptToClipboard : ProcessAction

    /** Nothing to work on. */
    data object None : ProcessAction
}

object ProcessTextPlan {
    /** One menu entry, so the content decides: a token is opened, anything else is sealed. */
    fun decide(text: String?, readOnly: Boolean): ProcessAction = when {
        text.isNullOrBlank() -> ProcessAction.None
        TokenFinder.find(text, whole = true) != null -> ProcessAction.Decrypt
        readOnly -> ProcessAction.EncryptToClipboard
        else -> ProcessAction.Encrypt
    }

    /** Whether a finished operation hands its text back and closes the menu's screen. */
    fun delivers(result: TextResult): Boolean = result is TextResult.Encrypted || result == TextResult.Replaced
}

/** Where shared text goes. */
sealed interface ShareRoute {
    /** A token: to the Open screen, with the token (and only the token) filled in. */
    class Open(val token: String) : ShareRoute

    /** Anything else: to Compose, with the text filled in. */
    class Compose(val text: String) : ShareRoute

    data object None : ShareRoute
}

object ShareRouting {
    const val ACTION_SEND = "android.intent.action.SEND"

    fun decide(action: String?, mimeType: String?, text: String?): ShareRoute {
        if (action != ACTION_SEND) return ShareRoute.None
        if (mimeType == null || !mimeType.startsWith("text/")) return ShareRoute.None
        if (text.isNullOrBlank()) return ShareRoute.None
        val range = TokenFinder.find(text, whole = true)
        return if (range != null) ShareRoute.Open(text.substring(range.first, range.last + 1)) else ShareRoute.Compose(text)
    }
}
