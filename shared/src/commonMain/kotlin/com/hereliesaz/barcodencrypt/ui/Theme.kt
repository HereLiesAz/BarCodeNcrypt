package com.hereliesaz.barcodencrypt.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.hereliesaz.conveyance.ActEmphasis
import com.hereliesaz.conveyance.compose.ConveyanceWords

/**
 * One hue, black to bone. Nothing here means anything by colour: weight, scale, inversion and
 * stroke say how much an Act matters; the Acts themselves say what it does.
 */
object Ink {
    val Black = Color(0xFF050505)
    val Coal = Color(0xFF141414)
    val Line = Color(0xFF3A3A3A)
    val Ash = Color(0xFF9A9A9A) // 6.9:1 on Black
    val Bone = Color(0xFFEFEFEF) // 17:1 on Black
}

object Type {
    private val serif = FontFamily.Serif
    private val mono = FontFamily.Monospace

    val Title = TextStyle(color = Ink.Bone, fontSize = 34.sp, fontFamily = serif, letterSpacing = 1.sp)
    val Body = TextStyle(color = Ink.Bone, fontSize = 17.sp, fontFamily = serif, lineHeight = 24.sp)
    val Quiet = TextStyle(color = Ink.Ash, fontSize = 14.sp, fontFamily = serif)
    val Field = TextStyle(color = Ink.Bone, fontSize = 18.sp, fontFamily = mono)
    val Message = TextStyle(color = Ink.Bone, fontSize = 22.sp, fontFamily = serif, lineHeight = 32.sp)

    fun forEmphasis(emphasis: ActEmphasis, onBone: Boolean): TextStyle = when (emphasis) {
        ActEmphasis.Heroic -> TextStyle(
            color = if (onBone) Ink.Black else Ink.Bone,
            fontSize = 26.sp,
            fontFamily = serif,
            fontWeight = FontWeight.Bold,
            letterSpacing = 5.sp,
        )
        ActEmphasis.Primary -> TextStyle(
            color = Ink.Bone, fontSize = 20.sp, fontFamily = serif, fontWeight = FontWeight.SemiBold, letterSpacing = 2.sp,
        )
        ActEmphasis.Secondary -> TextStyle(color = Ink.Bone, fontSize = 18.sp, fontFamily = serif, letterSpacing = 1.sp)
        ActEmphasis.Tertiary -> TextStyle(color = Ink.Ash, fontSize = 16.sp, fontFamily = serif)
        ActEmphasis.Supporting -> TextStyle(color = Ink.Ash, fontSize = 15.sp, fontFamily = serif)
    }
}

/** What an id from the model is called when it is spoken to a screen reader. */
class AppWords : ConveyanceWords() {
    override fun name(id: String): String = known[id] ?: when {
        id.startsWith("contact.") -> "contact"
        id.startsWith("key.") -> "key"
        id.startsWith("compose.") -> "message"
        id.startsWith("message.") -> "message"
        id.startsWith("lock") -> "lock"
        id.startsWith("settings") -> "setting"
        else -> id.replace('.', ' ')
    }

    private val known = mapOf(
        "password.length" to "a longer password",
        "password.confirmed" to "the password repeated",
        "password.current" to "the current password",
        "contact.name" to "a name",
        "contact.rename.valid" to "a new name",
        "key.barcode" to "a scanned barcode",
        "recipient.chosen" to "a recipient",
        "message.text" to "message text",
        "message.sealed" to "a sealed message",
        "message.pasted" to "pasted text",
        "scan.value" to "a value",
        "nav.open" to "open a message",
        "nav.compose" to "compose",
        "nav.contacts" to "contacts",
        "nav.settings" to "settings",
        "contact.new" to "contact",
        "key.draft" to "key",
        "key.new" to "key",
        "message.draft" to "message",
        "message.token" to "sealed message",
        "barcode.manual" to "barcode",
    )
}
