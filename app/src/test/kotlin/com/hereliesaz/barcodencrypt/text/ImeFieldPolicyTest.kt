package com.hereliesaz.barcodencrypt.text

import android.text.InputType
import android.view.inputmethod.EditorInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImeFieldPolicyTest {
    private fun refusal(inputType: Int, imeOptions: Int = 0) =
        (ImeFieldPolicy.assess(inputType, imeOptions) as? ImeFieldPolicy.Verdict.Refused)?.reason

    private fun allowed(inputType: Int, imeOptions: Int = 0) =
        ImeFieldPolicy.assess(inputType, imeOptions) as? ImeFieldPolicy.Verdict.Allowed

    @Test
    fun `every kind of password field is refused`() {
        val text = InputType.TYPE_CLASS_TEXT
        assertEquals(ImeFieldPolicy.Reason.Password, refusal(text or InputType.TYPE_TEXT_VARIATION_PASSWORD))
        assertEquals(ImeFieldPolicy.Reason.Password, refusal(text or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD))
        assertEquals(ImeFieldPolicy.Reason.Password, refusal(text or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD))
        assertEquals(
            ImeFieldPolicy.Reason.Password,
            refusal(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD),
        )
        // Flags on top of the variation do not hide it.
        assertEquals(
            ImeFieldPolicy.Reason.Password,
            refusal(text or InputType.TYPE_TEXT_VARIATION_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS),
        )
    }

    @Test
    fun `a field with no text input is refused`() {
        assertEquals(ImeFieldPolicy.Reason.NoTextField, refusal(InputType.TYPE_NULL))
    }

    @Test
    fun `ordinary text fields are allowed`() {
        val text = InputType.TYPE_CLASS_TEXT
        assertTrue(allowed(text) != null)
        assertTrue(allowed(text or InputType.TYPE_TEXT_FLAG_MULTI_LINE) != null)
        assertTrue(allowed(text or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS) != null)
        assertTrue(allowed(text or InputType.TYPE_TEXT_VARIATION_SHORT_MESSAGE) != null)
        assertTrue(allowed(InputType.TYPE_CLASS_NUMBER) != null)
    }

    @Test
    fun `incognito is carried through and is not a reason to refuse`() {
        val text = InputType.TYPE_CLASS_TEXT
        assertFalse(allowed(text)!!.incognito)
        assertTrue(allowed(text, EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING)!!.incognito)
        assertTrue(allowed(text, EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING)!!.incognito)
        assertFalse(allowed(text, EditorInfo.IME_ACTION_SEND)!!.incognito)
    }

    @Test
    fun `a password field stays refused when it is also incognito`() {
        assertEquals(
            ImeFieldPolicy.Reason.Password,
            refusal(
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
                EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING,
            ),
        )
    }

    @Test
    fun `isPassword is false for other classes whose variation bits happen to match`() {
        // The variation value for a text password (0x80) means something else in other classes.
        assertFalse(ImeFieldPolicy.isPassword(InputType.TYPE_CLASS_PHONE or 0x80))
        assertFalse(ImeFieldPolicy.isPassword(InputType.TYPE_CLASS_DATETIME or 0x80))
    }
}
