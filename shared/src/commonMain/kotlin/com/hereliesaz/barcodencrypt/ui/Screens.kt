package com.hereliesaz.barcodencrypt.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.hereliesaz.barcodencrypt.APP_NAME
import com.hereliesaz.barcodencrypt.AppModel
import com.hereliesaz.barcodencrypt.acts.Ids
import com.hereliesaz.barcodencrypt.overlay.OnScreenSource
import com.hereliesaz.barcodencrypt.overlay.SourceStatus
import com.hereliesaz.barcodencrypt.ports.OpensChoice
import com.hereliesaz.barcodencrypt.ports.TtlChoice
import com.hereliesaz.barcodencrypt.ports.UnlockTimeout
import com.hereliesaz.barcodencrypt.state.OpenView
import com.hereliesaz.conveyance.ElementId
import com.hereliesaz.conveyance.SubjectId
import com.hereliesaz.conveyance.compose.element
import com.hereliesaz.conveyance.compose.Collection as ConveyCollection

private fun rowId(contactId: String) = ElementId("contact.row.$contactId")

@Composable
fun HomeScreen(m: AppModel) {
    Column(
        Modifier.fillMaxSize().background(Ink.Black).padding(32.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        BasicText(APP_NAME, style = Type.Title, modifier = Modifier.padding(bottom = 32.dp))
        ActControl(m.nav.open, "Open a message", "nav.open", element = Ids.NavOpen)
        Spacer(Modifier.height(16.dp))
        ActControl(m.nav.compose, "Compose", "nav.compose", element = Ids.NavCompose)
        Spacer(Modifier.height(8.dp))
        ActControl(m.nav.contacts, "Contacts", "nav.contacts", element = Ids.NavContacts)
        Spacer(Modifier.height(8.dp))
        ActControl(m.nav.settings, "Settings", "nav.settings", element = Ids.NavSettings)
    }
}

@Composable
fun OnboardingScreen(m: AppModel) {
    val draft = m.session.draft
    LaunchedEffect(Unit) { draft.clear() }
    Screen(APP_NAME, back = false) {
        Field(Ids.PasswordField, "Password", draft.password, { draft.password = it }, "lock.password", secret = true)
        Field(Ids.ConfirmField, "Repeat password", draft.confirm, { draft.confirm = it }, "lock.confirm", secret = true)
        Spacer(Modifier.height(16.dp))
        ActControl(m.sessionActs.onboardSetLock, "Set the lock", "onboarding.lock")
        Spacer(Modifier.height(8.dp))
        ActControl(m.sessionActs.onboardDecline, "No lock", "onboarding.decline")
    }
}

@Composable
fun UnlockScreen(m: AppModel) {
    val draft = m.session.draft
    LaunchedEffect(Unit) { draft.clear() }
    Screen(APP_NAME, modifier = Modifier.element(Ids.Vault), back = false) {
        Field(Ids.CurrentField, "Password", draft.current, { draft.current = it }, "lock.current", secret = true)
        Spacer(Modifier.height(16.dp))
        ActControl(m.sessionActs.unlock, "Unlock", "lock.unlock")
    }
}

@Composable
fun OpenScreen(m: AppModel) {
    val o = m.open
    DisposableEffect(Unit) { onDispose { o.hide() } }
    Screen("Open") {
        Field(Ids.PasteField, "Message", o.input, { o.input = it }, "open.input", singleLine = false)
        Field(Ids.ExtraPassword, "Password", o.extraPassword, { o.extraPassword = it }, "open.password", secret = true)
        Spacer(Modifier.height(16.dp))
        ActControl(m.openActs.open, "Open", "open.go")
        Spacer(Modifier.height(24.dp))
        Box(Modifier.fillMaxWidth().heightIn(min = 24.dp).element(Ids.Reading)) {
            Reading(m)
        }
    }
}

@Composable
private fun Reading(m: AppModel) {
    val live = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
    when (val view = m.open.view) {
        OpenView.Idle -> Unit
        is OpenView.Opened -> Column(live) {
            BasicText(view.text, style = Type.Message, modifier = Modifier.testTag("open.text"))
            if (view.from.isNotBlank()) BasicText(view.from, style = Type.Quiet, modifier = Modifier.testTag("open.from"))
            view.opensRemaining?.let { left ->
                BasicText(
                    if (left > 0) "$left opens left" else "No opens left",
                    style = Type.Quiet,
                    modifier = Modifier.testTag("open.remaining"),
                )
            }
            Spacer(Modifier.height(12.dp))
            ActControl(m.openActs.hide, "Hide", "open.hide")
        }
        OpenView.NotAMessage ->
            BasicText("Not a BarCodeNcrypt message", style = Type.Body, modifier = live.testTag("open.notamessage"))
        OpenView.Expired ->
            BasicText("Expired", style = Type.Body, modifier = live.testTag("open.expired"))
        OpenView.Exhausted -> BasicText(
            "Opened as many times as its sender allowed",
            style = Type.Body,
            modifier = live.testTag("open.exhausted"),
        )
        is OpenView.NoMatch -> Column(live.testTag("open.nomatch")) {
            BasicText("No stored key opens this", style = Type.Body)
            BasicText(
                if (view.keysTried == 0) "No keys stored" else "${view.keysTried} keys tried",
                style = Type.Quiet,
            )
            Spacer(Modifier.height(12.dp))
            ActControl(m.openActs.findKeys, "Keys", "open.keys")
        }
        OpenView.Unreadable ->
            BasicText("Stored keys could not be read", style = Type.Body, modifier = live.testTag("open.unreadable"))
    }
}

@Composable
fun ComposeScreen(m: AppModel) {
    val c = m.compose
    DisposableEffect(Unit) { onDispose { c.clear() } }
    Screen("Compose") {
        Column(Modifier.fillMaxWidth().element(Ids.Recipients)) {
            if (c.recipients.isEmpty()) {
                ActControl(m.composeActs.findRecipients, "Keys", "compose.keys")
            } else {
                c.recipients.forEach { contact ->
                    key(contact.id) {
                        ActControl(
                            m.composeActs.recipient(contact), contact.name, "compose.to.${contact.id}",
                            selected = c.recipientId == contact.id,
                        )
                    }
                }
            }
        }
        Field(Ids.MessageField, "Message", c.text, { c.text = it }, "compose.text", singleLine = false)
        if (c.needsKeyPassword) {
            Field(Ids.ComposeKeyPassword, "Key password", c.keyPassword, { c.keyPassword = it }, "compose.keypassword", secret = true)
        }
        BasicText("Expires", style = Type.Quiet, modifier = Modifier.padding(top = 12.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()).element(Ids.ComposeTtl)) {
            TtlChoice.entries.forEach { choice ->
                ActControl(m.composeActs.ttl(choice), choice.label, "compose.ttl.${choice.name}", selected = c.ttl == choice)
            }
        }
        BasicText("Opens", style = Type.Quiet, modifier = Modifier.padding(top = 12.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()).element(Ids.ComposeOpens)) {
            OpensChoice.entries.forEach { choice ->
                ActControl(m.composeActs.opens(choice), choice.label, "compose.opens.${choice.name}", selected = c.opens == choice)
            }
        }
        Spacer(Modifier.height(16.dp))
        ActControl(m.composeActs.encrypt, "Encrypt", "compose.encrypt")
        Box(Modifier.fillMaxWidth().heightIn(min = 24.dp).padding(vertical = 12.dp).element(Ids.Output)) {
            c.output?.let { BasicText(it, style = Type.Field, modifier = Modifier.testTag("compose.output")) }
        }
        ActControl(m.composeActs.copy, "Copy", "compose.copy")
    }
}

@Composable
fun ContactsScreen(m: AppModel) {
    val c = m.contacts
    Screen("Contacts") {
        if (c.unreadableKeys > 0) {
            val n = c.unreadableKeys
            BasicText(
                if (n == 1) "1 key unreadable" else "$n keys unreadable",
                style = Type.Quiet,
                modifier = Modifier.testTag("contacts.unreadable"),
            )
        }
        Field(Ids.NameField, "Name", c.newName, { c.newName = it }, "contacts.name")
        ConveyCollection(
            items = c.contacts,
            creator = m.contactActs.add,
            key = { SubjectId("contact.${it.id}") },
            creatorContent = { ActFace("Add contact", "contacts.add") },
        ) { contact ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    ActControl(
                        m.nav.toContact(contact, rowId(contact.id)), contact.name, "contacts.row.${contact.id}",
                        element = rowId(contact.id),
                    )
                }
                ActControl(m.contactActs.delete(contact), "Delete", "contacts.delete.${contact.id}")
            }
        }
    }
}

@Composable
fun ContactScreen(m: AppModel, contactId: String) {
    val c = m.contacts
    val contact = c.contact(contactId)
    LaunchedEffect(contactId) {
        c.renameDraft = c.contact(contactId)?.name.orEmpty()
        c.clearDraft()
    }
    DisposableEffect(contactId) { onDispose { c.clearDraft() } }
    Screen(contact?.name.orEmpty()) {
        if (contact == null) return@Screen
        Field(Ids.RenameField, "Name", c.renameDraft, { c.renameDraft = it }, "contact.rename")
        ActControl(m.contactActs.rename(contactId), "Rename", "contact.rename.go")
        Spacer(Modifier.height(24.dp))
        ConveyCollection(
            items = c.keysOf(contactId),
            creator = m.contactActs.savePairing(contactId),
            key = { SubjectId("key.${it.id}") },
            creatorContent = { ActFace("Save key", "key.save") },
        ) { pairing ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                BasicText(
                    if (pairing.password != null) "Key and password" else "Key",
                    style = Type.Body,
                    modifier = Modifier.weight(1f).padding(12.dp),
                )
                ActControl(m.contactActs.deletePairing(pairing), "Delete", "key.delete.${pairing.id}")
            }
        }
        Spacer(Modifier.height(24.dp))
        ActControl(m.contactActs.scanBarcode, "Scan barcode", "key.scan", element = Ids.ScanBarcode)
        if (c.hasDraftBarcode) {
            BasicText(
                "•".repeat(minOf(c.draftBarcodeLength, 16)),
                style = Type.Field,
                modifier = Modifier.padding(12.dp).testTag("key.draft"),
            )
        }
        Field(Ids.KeyPassword, "Password", c.draftPassword, { c.draftPassword = it }, "key.password", secret = true)
        ActControl(m.contactActs.scanPassword, "Scan password", "key.scan.password")
    }
}

@Composable
fun SettingsScreen(m: AppModel) {
    val s = m.session
    val draft = s.draft
    LaunchedEffect(Unit) { draft.clear() }
    DisposableEffect(Unit) { onDispose { draft.clear() } }
    Screen("Settings") {
        BasicText("Default expiry", style = Type.Quiet)
        Row(Modifier.horizontalScroll(rememberScrollState()).element(Ids.SettingsTtl)) {
            TtlChoice.entries.forEach { choice ->
                ActControl(m.sessionActs.ttl(choice), choice.label, "settings.ttl.${choice.name}", selected = s.settings.ttl == choice)
            }
        }
        BasicText("Default opens", style = Type.Quiet, modifier = Modifier.padding(top = 12.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()).element(Ids.SettingsOpens)) {
            OpensChoice.entries.forEach { choice ->
                ActControl(m.sessionActs.opens(choice), choice.label, "settings.opens.${choice.name}", selected = s.settings.opens == choice)
            }
        }
        Box(Modifier.padding(top = 12.dp).element(Ids.SettingsMotion)) {
            ActControl(m.sessionActs.motion, "Reduced motion", "settings.motion", selected = s.settings.reduceMotion)
        }
        BasicText("Stay unlocked after leaving", style = Type.Quiet, modifier = Modifier.padding(top = 12.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()).element(Ids.SettingsUnlock)) {
            UnlockTimeout.entries.forEach { choice ->
                ActControl(m.sessionActs.unlockTimeout(choice), choice.label, "settings.unlock.${choice.name}", selected = s.settings.unlockTimeout == choice)
            }
        }
        BasicText("With a lock set. Off locks the moment you leave.", style = Type.Quiet)
        BasicText("Lock", style = Type.Quiet, modifier = Modifier.padding(top = 24.dp))
        Column(Modifier.fillMaxWidth().element(Ids.SettingsLock)) {
            if (s.hasLock) {
                Field(Ids.CurrentField, "Current password", draft.current, { draft.current = it }, "lock.current", secret = true)
            }
            Field(Ids.PasswordField, "New password", draft.password, { draft.password = it }, "lock.password", secret = true)
            Field(Ids.ConfirmField, "Repeat new password", draft.confirm, { draft.confirm = it }, "lock.confirm", secret = true)
            if (s.hasLock) {
                ActControl(m.sessionActs.changeLock, "Change password", "settings.lock.change")
                ActControl(m.sessionActs.removeLock, "Remove lock", "settings.lock.remove")
                ActControl(m.sessionActs.lockNow, "Lock now", "settings.lock.now")
            } else {
                ActControl(m.sessionActs.setLock, "Set lock", "settings.lock.set")
            }
        }
        if (m.sourceStatus.supported) {
            BasicText("On-screen decrypting", style = Type.Quiet, modifier = Modifier.padding(top = 24.dp))
            OnScreenSource.entries.forEach { source -> SourceRow(m, source) }
        }
        // Read-only text, like the hints above: it offers nothing, so it has no Act or element.
        BasicText(m.info.aboutLine(), style = Type.Quiet, modifier = Modifier.padding(top = 24.dp).testTag("settings.about"))
    }
}

/**
 * What the app shows when its stored data cannot be read (damaged files, a lost key). It says so
 * plainly and offers one way out: erase everything, behind a typed confirmation, because that
 * cannot be taken back.
 */
@Composable
fun UnreadableScreen(m: AppModel) {
    val s = m.session
    LaunchedEffect(Unit) { s.resetDraft = "" }
    Screen(APP_NAME, back = false) {
        Box(Modifier.fillMaxWidth().element(Ids.Storage)) {
            BasicText(
                "The stored data cannot be read. It may be damaged, or the key that protects it may be lost. " +
                    "It cannot be recovered. You can erase everything and start again; contacts, keys and opened " +
                    "messages on this device are lost for good.",
                style = Type.Body,
                modifier = Modifier.testTag("storage.unreadable"),
            )
        }
        Spacer(Modifier.height(16.dp))
        Field(
            Ids.ResetField, "Type ${com.hereliesaz.barcodencrypt.state.SessionState.RESET_WORD} to confirm",
            s.resetDraft, { s.resetDraft = it }, "storage.confirm",
        )
        Spacer(Modifier.height(16.dp))
        ActControl(m.sessionActs.resetStorage, "Erase everything", "storage.reset")
    }
}

/** After the reset: nothing is left, and the process starts afresh the next time it opens. */
@Composable
fun WipedScreen() {
    Screen(APP_NAME, back = false) {
        BasicText(
            "Everything stored was erased. Close the app and open it again to start over.",
            style = Type.Body,
            modifier = Modifier.testTag("storage.wiped"),
        )
    }
}

/**
 * One on-screen source: its own opt-in, what it reads, its state, and a way to the system page.
 * The element is composed whatever the state, so the grant's gate always resolves here.
 */
@Composable
private fun SourceRow(m: AppModel, source: OnScreenSource) {
    val status = m.sourceStatus
    val state = status.state(source)
    Column(Modifier.fillMaxWidth().padding(top = 12.dp).element(Ids.source(source))) {
        ActControl(
            m.sessionActs.source(source), SourceStatus.title(source), "settings.source.${source.id}",
            selected = status.enabled(source),
        )
        BasicText(SourceStatus.words(state), style = Type.Body, modifier = Modifier.testTag("settings.source.${source.id}.state"))
        BasicText(SourceStatus.disclosure(source), style = Type.Quiet)
        if (status.enabled(source)) {
            BasicText(SourceStatus.setup(source), style = Type.Quiet)
            ActControl(m.sessionActs.grant(source), "Open system settings", "settings.source.${source.id}.grant")
        }
    }
}
