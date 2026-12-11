package com.hereliesaz.barcodencrypt.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.hereliesaz.conveyance.Act
import com.hereliesaz.conveyance.ActEmphasis
import com.hereliesaz.conveyance.ActState
import com.hereliesaz.conveyance.ElementId
import com.hereliesaz.conveyance.compose.ActScope
import com.hereliesaz.conveyance.compose.LocalConveyanceWords
import com.hereliesaz.conveyance.compose.LocalPlaces
import com.hereliesaz.conveyance.compose.Offer
import com.hereliesaz.conveyance.compose.element
import com.hereliesaz.conveyance.compose.elementId
import com.hereliesaz.conveyance.compose.tell
import com.hereliesaz.conveyance.compose.yielding
import kotlinx.coroutines.launch

/**
 * The face of an Act: one element that rests, is blocked, works, settles and is refused without
 * anything else appearing. How much it matters is [ActScope.emphasis] (already resolved against
 * the rest of the screen) and is said with scale, inversion and stroke, never with colour.
 */
@Composable
fun ActScope.ActFace(label: String, tag: String, modifier: Modifier = Modifier, selected: Boolean = false) {
    val inverted = emphasis == ActEmphasis.Heroic || selected
    val base = Type.forEmphasis(emphasis, onBone = inverted)
    val style = if (inverted) base.copy(color = Ink.Black) else base
    val blocked = state is ActState.Blocked
    val working = state is ActState.Yielding
    var focused by remember { mutableStateOf(false) }
    val squeeze = if (working) Modifier.yielding(yielding, weight) else Modifier
    val words = LocalConveyanceWords.current

    Column(
        modifier
            .tell(owesTell, weight)
            .then(squeeze)
            .testTag(tag)
            .alpha(if (blocked) 0.6f else 1f)
            .heightIn(min = 48.dp)
            // The state mark spans the label, not the row: otherwise a face takes all the width.
            .width(IntrinsicSize.Max)
            .then(
                when {
                    inverted -> Modifier.background(Ink.Bone)
                    emphasis == ActEmphasis.Primary -> Modifier.border(2.dp, Ink.Bone)
                    else -> Modifier
                },
            )
            .onFocusChanged { focused = it.isFocused }
            .then(if (focused) Modifier.border(2.dp, Ink.Ash) else Modifier)
            .clickable(role = Role.Button) { engage() }
            .padding(horizontal = 18.dp, vertical = 12.dp),
    ) {
        BasicText(if (emphasis == ActEmphasis.Heroic) label.uppercase() else label, style = style)
        val markColor = if (inverted) Ink.Black else Ink.Ash
        when (val s = state) {
            ActState.Ready -> Spacer(Modifier.fillMaxWidth().height(1.dp).background(Ink.Line))
            is ActState.Blocked -> Spacer(Modifier.fillMaxWidth(0.3f).height(1.dp).background(markColor))
            is ActState.Yielding -> Spacer(Modifier.fillMaxWidth(s.extent ?: 0.5f).height(2.dp).background(markColor))
            ActState.Settled -> Spacer(Modifier.fillMaxWidth().height(2.dp).background(markColor))
            is ActState.Refused -> BasicText(
                words.refusal(s.refusal),
                style = Type.Quiet.copy(color = if (inverted) Ink.Black else Ink.Ash),
            )
        }
    }
}

/** An Act offered with its [ActFace]. */
@Composable
fun ActControl(
    act: Act,
    label: String,
    tag: String,
    modifier: Modifier = Modifier,
    element: ElementId = act.elementId,
    selected: Boolean = false,
) {
    Offer(act, modifier = modifier, element = element, pollGates = false) {
        ActFace(label = label, tag = tag, selected = selected)
    }
}

/** A labelled text input that is also the address a Gate can send the person to. */
@Composable
fun Field(
    id: ElementId,
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    tag: String,
    modifier: Modifier = Modifier,
    secret: Boolean = false,
    singleLine: Boolean = true,
) {
    Column(modifier.fillMaxWidth().element(id).padding(vertical = 8.dp)) {
        BasicText(label, style = Type.Quiet)
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = singleLine,
            textStyle = Type.Field,
            cursorBrush = SolidColor(Ink.Bone),
            visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = if (secret) KeyboardOptions(keyboardType = KeyboardType.Password) else KeyboardOptions.Default,
            modifier = Modifier
                .fillMaxWidth()
                .testTag(tag)
                .semantics { contentDescription = label }
                .background(Ink.Coal)
                .border(1.dp, Ink.Line)
                .padding(12.dp),
        )
    }
}

/** The framework's Return, as a control for platforms with no Back of their own. */
@Composable
fun ReturnControl() {
    val places = LocalPlaces.current ?: return
    val scope = rememberCoroutineScope()
    BasicText(
        "Back",
        style = Type.Quiet,
        modifier = Modifier
            .testTag("return")
            .heightIn(min = 48.dp)
            .clickable(onClickLabel = "Back", role = Role.Button) { scope.launch { places.back() } }
            .padding(vertical = 14.dp, horizontal = 4.dp),
    )
}

/** A full-window place: a title, a way back where there is one, and room to scroll. */
@Composable
fun Screen(
    title: String,
    modifier: Modifier = Modifier,
    back: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier
            .fillMaxSize()
            .background(Ink.Black)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 16.dp),
    ) {
        if (back) ReturnControl()
        BasicText(title, style = Type.Title, modifier = Modifier.padding(vertical = 12.dp).semantics { heading() })
        content()
        Spacer(Modifier.height(48.dp))
    }
}

/** A row of related Acts that wraps nothing and reads left to right. */
@Composable
fun ActRow(content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) { content() }
}
