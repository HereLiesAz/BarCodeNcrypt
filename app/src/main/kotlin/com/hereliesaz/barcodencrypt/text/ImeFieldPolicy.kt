package com.hereliesaz.barcodencrypt.text

import android.text.InputType
import android.view.inputmethod.EditorInfo

/**
 * Which fields the keyboard will touch. Pure: it reads two integers from [EditorInfo], so it is
 * tested on the JVM.
 *
 * - A password field (text, visible, web, or numeric password) is refused outright: a password is
 *   not a message, and the field's text is never read.
 * - A field that takes no text at all (`TYPE_NULL`) is refused.
 * - `IME_FLAG_NO_PERSONALIZED_LEARNING` (incognito) is honoured: nothing is kept for the field,
 *   and the contact picked for it is forgotten when the field loses focus. The keyboard stores
 *   nothing about any field either way.
 */
object ImeFieldPolicy {
    enum class Reason { Password, NoTextField }

    sealed interface Verdict {
        /** The field may be worked on. [incognito] asks that nothing about it is remembered. */
        class Allowed(val incognito: Boolean) : Verdict

        class Refused(val reason: Reason) : Verdict
    }

    fun assess(inputType: Int, imeOptions: Int): Verdict {
        val cls = inputType and InputType.TYPE_MASK_CLASS
        if (cls == InputType.TYPE_NULL) return Verdict.Refused(Reason.NoTextField)
        if (isPassword(inputType)) return Verdict.Refused(Reason.Password)
        val incognito = imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0
        return Verdict.Allowed(incognito)
    }

    fun isPassword(inputType: Int): Boolean {
        val cls = inputType and InputType.TYPE_MASK_CLASS
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        return when (cls) {
            InputType.TYPE_CLASS_TEXT -> variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
            InputType.TYPE_CLASS_NUMBER -> variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
            else -> false
        }
    }
}
