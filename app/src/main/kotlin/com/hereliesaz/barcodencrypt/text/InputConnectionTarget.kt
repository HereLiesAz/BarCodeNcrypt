package com.hereliesaz.barcodencrypt.text

import android.view.inputmethod.InputConnection

/**
 * The field a keyboard is attached to, as a [TextTarget]. The connection is fetched on every call
 * (it changes when the field does) and nothing is read until an action asks.
 *
 * Reading: the selection if there is one, with the text around it, so offsets are into the whole
 * field. A field larger than [LIMIT] characters on either side is reported unreadable rather than
 * silently cut: encrypting half a document would be worse than saying no.
 *
 * Writing: select the range, then commit the replacement, as one batch edit. The editor's own
 * undo stack sees an ordinary replacement.
 */
class InputConnectionTarget(
    private val connection: () -> InputConnection?,
    override val editable: Boolean,
) : TextTarget {

    override suspend fun read(): TextSnapshot? {
        val ic = connection() ?: return null
        val selected = ic.getSelectedText(0)?.toString().orEmpty()
        val before = ic.getTextBeforeCursor(LIMIT, 0)?.toString() ?: return null
        val after = ic.getTextAfterCursor(LIMIT, 0)?.toString() ?: return null
        if (before.length >= LIMIT || after.length >= LIMIT || selected.length >= LIMIT) return null
        return TextSnapshot(before + selected + after, before.length, before.length + selected.length)
    }

    override suspend fun replace(start: Int, end: Int, with: String): Boolean {
        if (!editable) return false
        val ic = connection() ?: return false
        ic.beginBatchEdit()
        return try {
            ic.setSelection(start, end) && ic.commitText(with, 1)
        } finally {
            ic.endBatchEdit()
        }
    }

    companion object {
        const val LIMIT = 50_000
    }
}
