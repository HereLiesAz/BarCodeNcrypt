package com.hereliesaz.barcodencrypt.text

import com.hereliesaz.barcodencrypt.crypto.Envelope

/**
 * "A piece of text somewhere else": the selected text of another app (text-selection menu), the
 * field a keyboard is attached to, or text someone shared with us. The platform implements this;
 * everything that decides what to do with the text is in [TextActions] and is testable without a
 * device.
 */
interface TextTarget {
    /** False when the text can be read but not changed (read-only selection, a non-editor). */
    val editable: Boolean

    /** The current text and selection, or null when it cannot be read (or is too large to read whole). */
    suspend fun read(): TextSnapshot?

    /** Replaces `[start, end)` of the text last read with [with]. False when the target refused. */
    suspend fun replace(start: Int, end: Int, with: String): Boolean
}

/** What a [TextTarget] holds right now. Offsets are UTF-16 indices into [text]. */
class TextSnapshot(val text: String, selectionStart: Int = -1, selectionEnd: Int = -1) {
    /** Normalised: both ends inside the text, start before end; both -1 for "no selection". */
    val selection: IntRange?

    init {
        val a = selectionStart.coerceIn(-1, text.length)
        val b = selectionEnd.coerceIn(-1, text.length)
        selection = if (a < 0 || b < 0 || a == b) null else minOf(a, b) until maxOf(a, b)
    }

    /** What an action works on: the selection when there is one, else all of the text. */
    fun scope(): TextScope {
        val sel = selection
        return if (sel == null) {
            TextScope(0, text.length, text, fromSelection = false)
        } else {
            TextScope(sel.first, sel.last + 1, text.substring(sel.first, sel.last + 1), fromSelection = true)
        }
    }

    // The text is the person's; keep it out of logs and test failure output.
    override fun toString(): String = "TextSnapshot(length=${text.length})"
}

/** The part of a snapshot an action works on: `[start, end)` of the target's text. */
class TextScope(val start: Int, val end: Int, val text: String, val fromSelection: Boolean) {
    override fun toString(): String = "TextScope($start..$end, fromSelection=$fromSelection)"
}

/** Finds a BarCodeNcrypt token in a piece of text. */
object TokenFinder {
    internal fun isTokenChar(c: Char): Boolean =
        c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c == '-' || c == '_'

    /**
     * The offsets of the token in [text], or null when there is none.
     *
     * When [whole] (the person selected exactly what they mean) and the text, ignoring outer
     * whitespace, starts with the prefix, all of it is the token: the parser tolerates line breaks
     * inside one. Otherwise the first prefix is taken, and the token runs to the first character
     * that is not URL-safe base64 (so a token followed by a space and prose ends at the space).
     */
    fun find(text: String, whole: Boolean): IntRange? {
        if (whole && Envelope.looksLikeEnvelope(text)) {
            val first = text.indexOfFirst { !it.isWhitespace() }
            val last = text.indexOfLast { !it.isWhitespace() }
            return if (last - first + 1 > Envelope.PREFIX.length) first..last else null
        }
        val at = text.indexOf(Envelope.PREFIX)
        if (at < 0) return null
        var end = at + Envelope.PREFIX.length
        while (end < text.length && isTokenChar(text[end])) end++
        return if (end - at > Envelope.PREFIX.length) at until end else null
    }

    fun find(scope: TextScope): IntRange? = find(scope.text, whole = scope.fromSelection)
}

/**
 * A target made of a string handed over once (the text-selection menu hands the activity the
 * selected text and takes one string back). Replacements are staged in [current]; the platform
 * delivers [current] when it finishes. Undo works because the staged text is kept.
 */
class StagedTextTarget(private val original: String, override val editable: Boolean) : TextTarget {
    var current: String = original
        private set

    /** True while the staged text differs from what was handed over. */
    val changed: Boolean get() = current != original

    override suspend fun read(): TextSnapshot = TextSnapshot(current, 0, current.length)

    override suspend fun replace(start: Int, end: Int, with: String): Boolean {
        if (!editable || start < 0 || end > current.length || start > end) return false
        current = current.substring(0, start) + with + current.substring(end)
        return true
    }
}
