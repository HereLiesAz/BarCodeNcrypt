package com.hereliesaz.barcodencrypt.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.hereliesaz.barcodencrypt.AppModel
import com.hereliesaz.barcodencrypt.acts.Ids
import com.hereliesaz.barcodencrypt.ports.OpensChoice
import com.hereliesaz.barcodencrypt.ports.TtlChoice
import com.hereliesaz.barcodencrypt.state.SessionState
import com.hereliesaz.barcodencrypt.text.TextMode
import com.hereliesaz.barcodencrypt.text.TextResult
import com.hereliesaz.barcodencrypt.text.TextWords
import com.hereliesaz.conveyance.compose.element

/**
 * The screen behind the text-selection menu: the text that was handed over, and either who to
 * seal it for (and for how long) or the opened message. It renders from [AppModel.textActs] and
 * [AppModel.text]; the activity that hosts it only delivers the result.
 *
 * The host attaches a target before showing this and detaches it when it finishes.
 * Assumes the app is set up and unlocked; when it is not, it says so (the host shows the unlock
 * screen first, so this is the fallback).
 */
@Composable
fun TextScreen(m: AppModel) {
    val t = m.text
    val title = if (t.mode == TextMode.Decrypt) "Decrypt" else "Encrypt"
    if (m.session.phase != SessionState.Phase.Ready) {
        Screen(title, back = false) {
            Box(Modifier.fillMaxWidth().element(Ids.TextSource)) {
                val notReady = when (m.session.phase) {
                    SessionState.Phase.Locked -> TextResult.AppLocked
                    SessionState.Phase.Unreadable, SessionState.Phase.Wiped -> TextResult.Failed
                    else -> TextResult.SetupNeeded
                }
                BasicText(TextWords.of(notReady), style = Type.Body, modifier = Modifier.testTag("text.notready"))
            }
        }
        return
    }
    Screen(title, back = false) {
        // Always composed: the Acts' gates send the person here.
        Box(Modifier.fillMaxWidth().heightIn(min = 24.dp).element(Ids.TextSource)) {
            BasicText(previewOf(t.source), style = Type.Field, modifier = Modifier.testTag("text.source"))
        }
        when (t.mode) {
            TextMode.Encrypt -> EncryptPanel(m)
            TextMode.Decrypt -> DecryptPanel(m)
        }
        Spacer(Modifier.height(16.dp))
        Notice(m)
    }
}

/** A long text is shown cut: the person needs to recognise it, not read it. */
private fun previewOf(text: String): String = if (text.length <= PREVIEW_CHARS) text else text.take(PREVIEW_CHARS) + "..."

private const val PREVIEW_CHARS = 280

@Composable
private fun EncryptPanel(m: AppModel) {
    val t = m.text
    Column(Modifier.fillMaxWidth().element(Ids.TextRecipients)) {
        if (t.recipients.isEmpty()) {
            BasicText(TextWords.of(TextResult.NoKeys), style = Type.Body, modifier = Modifier.testTag("text.nokeys"))
        } else {
            t.recipients.forEach { contact ->
                key(contact.id) {
                    ActControl(
                        m.textActs.recipient(contact), contact.name, "text.to.${contact.id}",
                        selected = t.recipientId == contact.id,
                    )
                }
            }
        }
    }
    if (t.needsKeyPassword) {
        Field(Ids.TextKeyPassword, "Key password", t.keyPassword, { t.keyPassword = it }, "text.keypassword", secret = true)
    }
    BasicText("Expires", style = Type.Quiet, modifier = Modifier.padding(top = 12.dp))
    Row(Modifier.horizontalScroll(rememberScrollState()).element(Ids.TextTtl)) {
        TtlChoice.entries.forEach { choice ->
            ActControl(m.textActs.ttl(choice), choice.label, "text.ttl.${choice.name}", selected = t.ttl == choice)
        }
    }
    BasicText("Opens", style = Type.Quiet, modifier = Modifier.padding(top = 12.dp))
    Row(Modifier.horizontalScroll(rememberScrollState()).element(Ids.TextOpens)) {
        OpensChoice.entries.forEach { choice ->
            ActControl(m.textActs.opens(choice), choice.label, "text.opens.${choice.name}", selected = t.opens == choice)
        }
    }
    Spacer(Modifier.height(16.dp))
    ActControl(m.textActs.encrypt, "Encrypt", "text.encrypt")
    Box(Modifier.fillMaxWidth().heightIn(min = 24.dp).padding(vertical = 12.dp).element(Ids.TextOutput)) {
        // Only when the text could not be written back: the token is here to be copied.
        val shown = t.result as? TextResult.NotEditable
        shown?.sealed?.let { BasicText(it, style = Type.Field, modifier = Modifier.testTag("text.sealed")) }
    }
    if (t.hasSealed && !t.editable) ActControl(m.textActs.copySealed, "Copy", "text.copy.sealed")
    if (t.canRestore) ActControl(m.textActs.restore, "Undo", "text.restore")
}

@Composable
private fun DecryptPanel(m: AppModel) {
    val t = m.text
    if (t.result is TextResult.KeyPasswordRequired) {
        Field(Ids.TextKeyPassword, "Key password", t.keyPassword, { t.keyPassword = it }, "text.keypassword", secret = true)
    }
    ActControl(m.textActs.decrypt, "Decrypt", "text.decrypt")
    Spacer(Modifier.height(16.dp))
    val live = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
    Box(Modifier.fillMaxWidth().heightIn(min = 24.dp).element(Ids.TextReading)) {
        t.revealed?.let { view ->
            Column(live) {
                BasicText(view.text, style = Type.Message, modifier = Modifier.testTag("text.plain"))
                if (view.from.isNotBlank()) BasicText(view.from, style = Type.Quiet, modifier = Modifier.testTag("text.from"))
                view.opensRemaining?.let { left ->
                    BasicText(
                        if (left > 0) "$left opens left" else "No opens left",
                        style = Type.Quiet,
                        modifier = Modifier.testTag("text.remaining"),
                    )
                }
                Spacer(Modifier.height(12.dp))
                ActControl(m.textActs.copyPlain, "Copy", "text.copy.plain")
                if (t.editable) ActControl(m.textActs.replaceWithPlain, "Put in place", "text.replace")
                ActControl(m.textActs.hide, "Hide", "text.hide")
            }
        }
    }
    if (t.canRestore) ActControl(m.textActs.restore, "Undo", "text.restore")
}

/** Says what the last operation came to, unless the screen already shows it. */
@Composable
private fun Notice(m: AppModel) {
    val result = m.text.result ?: return
    if (result is TextResult.Opened || result is TextResult.Encrypted) return
    BasicText(
        TextWords.of(result),
        style = Type.Body,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("text.notice"),
    )
}
