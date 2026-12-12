package com.hereliesaz.barcodencrypt.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.hereliesaz.barcodencrypt.overlay.OverlayPanel
import com.hereliesaz.barcodencrypt.overlay.OverlayState
import com.hereliesaz.barcodencrypt.overlay.PanelBody
import com.hereliesaz.barcodencrypt.overlay.PlanStatus
import com.hereliesaz.barcodencrypt.text.TextResult
import com.hereliesaz.barcodencrypt.text.TextWords
import kotlinx.coroutines.launch

/**
 * The transparent layer drawn over another app: one panel per token, at the token's place. Black
 * panels, the app's own type; nothing else of the app. A tap on a panel opens it (when it has an
 * open limit) or copies it; a tap anywhere else, or Back (handled by the host), calls [onClose].
 *
 * [originX] and [originY] are where this layer's top-left sits on the screen, so bounds measured
 * on the screen land in the right place whatever window shows the layer. [onCompose] is the quick
 * action: null hides it.
 */
@Composable
fun OverlayLayer(
    state: OverlayState,
    onClose: () -> Unit,
    originX: Int = 0,
    originY: Int = 0,
    onCompose: (() -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val plan = state.plan
    Box(
        Modifier
            .fillMaxSize()
            .testTag("overlay.layer")
            .pointerInput(Unit) { detectTapGestures { onClose() } },
    ) {
        when {
            plan == null -> Unit
            plan.status != PlanStatus.Ready -> Note(statusWords(plan.status), "overlay.status")
            plan.panels.isEmpty() -> Note("No encrypted messages found on this screen", "overlay.empty")
            else -> plan.panels.forEach { panel ->
                val b = panel.bounds
                Panel(
                    panel = panel,
                    copied = state.copied == panel.id,
                    modifier = Modifier
                        .offset { IntOffset(b.left - originX, b.top - originY) }
                        .widthIn(min = with(density) { b.width.toDp() }, max = 360.dp.coerceAtLeast(with(density) { b.width.toDp() }))
                        .testTag("overlay.panel.${panel.id}"),
                    onTap = { scope.launch { state.tap(panel.id) } },
                )
            }
        }
        if (plan != null && plan.omitted > 0) {
            Note("${plan.omitted} more not shown", "overlay.omitted", Modifier.align(Alignment.BottomStart))
        }
        if (onCompose != null) {
            BasicText(
                "Encrypt a message",
                style = Type.forEmphasis(com.hereliesaz.conveyance.ActEmphasis.Secondary, onBone = false),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(24.dp)
                    .background(Ink.Black)
                    .border(1.dp, Ink.Line)
                    .clickable { onCompose() }
                    .padding(horizontal = 16.dp, vertical = 12.dp)
                    .testTag("overlay.compose"),
            )
        }
    }
}

@Composable
private fun Note(text: String, tag: String, modifier: Modifier = Modifier.padding(24.dp)) {
    BasicText(
        text,
        style = Type.Quiet,
        modifier = modifier.background(Ink.Black).padding(12.dp).testTag(tag),
    )
}

@Composable
private fun Panel(panel: OverlayPanel, copied: Boolean, modifier: Modifier, onTap: () -> Unit) {
    Column(
        modifier
            .background(Ink.Black)
            .border(1.dp, Ink.Line)
            .clickable(onClick = onTap)
            .padding(12.dp),
    ) {
        when (val body = panel.body) {
            is PanelBody.TapToOpen -> {
                BasicText("Tap to open", style = Type.Body)
                BasicText(
                    if (body.opensMax == 1) "The sender allowed one open" else "The sender allowed ${body.opensMax} opens",
                    style = Type.Quiet,
                )
            }
            is PanelBody.Result -> when (val r = body.result) {
                is TextResult.Opened -> {
                    if (r.from.isNotEmpty()) BasicText("From ${r.from}", style = Type.Quiet)
                    BasicText(r.text, style = Type.Body)
                    val left = r.opensRemaining
                    if (left != null) BasicText(if (left == 1) "1 open left" else "$left opens left", style = Type.Quiet)
                    if (copied) BasicText("Copied", style = Type.Quiet)
                }
                else -> BasicText(TextWords.of(r), style = Type.Quiet)
            }
        }
    }
}

private fun statusWords(status: PlanStatus): String = when (status) {
    PlanStatus.Locked -> "BarCodeNcrypt is locked"
    PlanStatus.SetupNeeded -> "Open BarCodeNcrypt once to finish setting it up"
    PlanStatus.Unavailable -> "Stored keys could not be read"
    PlanStatus.Ready -> ""
}
