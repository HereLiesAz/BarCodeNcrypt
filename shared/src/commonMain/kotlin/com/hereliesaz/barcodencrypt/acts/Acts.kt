package com.hereliesaz.barcodencrypt.acts

import com.hereliesaz.barcodencrypt.overlay.OnScreenSource
import com.hereliesaz.barcodencrypt.overlay.SourceStatus
import com.hereliesaz.barcodencrypt.ports.Contact
import com.hereliesaz.barcodencrypt.ports.OpensChoice
import com.hereliesaz.barcodencrypt.ports.StoredPairing
import com.hereliesaz.barcodencrypt.ports.TtlChoice
import com.hereliesaz.barcodencrypt.ports.UnlockTimeout
import com.hereliesaz.barcodencrypt.state.ComposeState
import com.hereliesaz.barcodencrypt.state.ContactsState
import com.hereliesaz.barcodencrypt.state.OpenState
import com.hereliesaz.barcodencrypt.state.SessionState
import com.hereliesaz.conveyance.Act
import com.hereliesaz.conveyance.ActEmphasis
import com.hereliesaz.conveyance.ElementId
import com.hereliesaz.conveyance.Gate
import com.hereliesaz.conveyance.Outcome
import com.hereliesaz.conveyance.Place
import com.hereliesaz.conveyance.Refusal
import com.hereliesaz.conveyance.SubjectId

/** Every address an Act points at or a Gate resolves at. Each is composed by exactly one element. */
object Ids {
    val PasswordField = ElementId("lock.password")
    val ConfirmField = ElementId("lock.confirm")
    val CurrentField = ElementId("lock.current")
    val Vault = ElementId("vault")
    val Storage = ElementId("storage.unreadable")
    val ResetField = ElementId("storage.confirm")
    val SettingsLock = ElementId("settings.lock")
    val SettingsTtl = ElementId("settings.ttl")
    val SettingsOpens = ElementId("settings.opens")
    val SettingsMotion = ElementId("settings.motion")
    val SettingsUnlock = ElementId("settings.unlock")
    val SourceOverlay = ElementId("settings.source.overlay")
    val SourceAssistant = ElementId("settings.source.assistant")
    val SourceNotifications = ElementId("settings.source.notifications")

    fun source(source: com.hereliesaz.barcodencrypt.overlay.OnScreenSource): ElementId = when (source) {
        com.hereliesaz.barcodencrypt.overlay.OnScreenSource.Overlay -> SourceOverlay
        com.hereliesaz.barcodencrypt.overlay.OnScreenSource.Assistant -> SourceAssistant
        com.hereliesaz.barcodencrypt.overlay.OnScreenSource.Notifications -> SourceNotifications
    }

    val Contacts = ElementId("contacts.list")
    val NameField = ElementId("contact.new.name")
    val RenameField = ElementId("contact.rename")
    val Keys = ElementId("keys.list")
    val ScanBarcode = ElementId("key.scan")
    val KeyPassword = ElementId("key.password")

    val Recipients = ElementId("compose.recipients")
    val MessageField = ElementId("compose.text")
    val ComposeKeyPassword = ElementId("compose.keypassword")
    val ComposeTtl = ElementId("compose.ttl")
    val ComposeOpens = ElementId("compose.opens")
    val Output = ElementId("compose.output")
    val Encrypt = ElementId("act:message.encrypt")

    val PasteField = ElementId("open.input")
    val ExtraPassword = ElementId("open.password")
    val Reading = ElementId("open.reading")

    val ScanField = ElementId("scan.field")

    // The text seam (selection menu, keyboard). Separate from compose/open so their drafts are untouched.
    val TextSource = ElementId("text.source")
    val TextRecipients = ElementId("text.recipients")
    val TextKeyPassword = ElementId("text.keypassword")
    val TextTtl = ElementId("text.ttl")
    val TextOpens = ElementId("text.opens")
    val TextOutput = ElementId("text.output")
    val TextReading = ElementId("text.reading")

    val NavOpen = ElementId("nav.open")
    val NavCompose = ElementId("nav.compose")
    val NavContacts = ElementId("nav.contacts")
    val NavSettings = ElementId("nav.settings")
}

/** Place identities. A root place is a genuine beginning; every other place grows out of an element. */
object Locations {
    const val HOME = "home"
    const val OPEN = "open"
    const val COMPOSE = "compose"
    const val CONTACTS = "contacts"
    const val SETTINGS = "settings"
    const val CONTACT_PREFIX = "contact:"

    val Home: Place = Place.root(HOME)

    /** Where text shared to the app lands: a genuine beginning, since the app was opened for it. */
    val OpenStart: Place = Place.root(OPEN)
    val ComposeStart: Place = Place.root(COMPOSE)
}

private fun enter(
    id: String,
    placeId: String,
    origin: ElementId,
    emphasis: ActEmphasis,
    subject: SubjectId? = null,
): Act = Act.enter(id = id, place = Place.from(placeId, origin, subject), emphasis = emphasis)

/** Moving between the app's places. */
class NavActs {
    val open = enter("nav.open", Locations.OPEN, Ids.NavOpen, ActEmphasis.Heroic)
    val compose = enter("nav.compose", Locations.COMPOSE, Ids.NavCompose, ActEmphasis.Primary)
    val contacts = enter("nav.contacts", Locations.CONTACTS, Ids.NavContacts, ActEmphasis.Secondary)
    val settings = enter("nav.settings", Locations.SETTINGS, Ids.NavSettings, ActEmphasis.Tertiary)

    /** From a place that has run out of recipients or keys to the place where they are made. */
    fun toContactsFrom(origin: ElementId, id: String): Act =
        enter(id, Locations.CONTACTS, origin, ActEmphasis.Supporting)

    fun toContact(contact: Contact, origin: ElementId): Act = enter(
        id = "contact.open.${contact.id}",
        placeId = Locations.CONTACT_PREFIX + contact.id,
        origin = origin,
        emphasis = ActEmphasis.Secondary,
        subject = SubjectId("contact.${contact.id}"),
    )
}

/** First run, the lock, and settings. */
class SessionActs(private val s: SessionState, private val status: SourceStatus? = null) {
    private val lock = SubjectId("lock")
    private val settings = SubjectId("settings")

    private val longEnough = Gate("password.length", Ids.PasswordField) { s.newPasswordLongEnough }
    private val confirmed = Gate("password.confirmed", Ids.ConfirmField) { s.newPasswordConfirmed }
    private val currentEntered = Gate("password.current", Ids.CurrentField) { s.currentEntered }

    val onboardSetLock: Act = Act.alter(
        id = "onboarding.lock", subject = lock, property = "password", target = Ids.PasswordField,
        requires = listOf(longEnough, confirmed), emphasis = ActEmphasis.Heroic,
        perform = { s.setLock() },
    )

    val onboardDecline: Act = Act.alter(
        id = "onboarding.decline", subject = lock, property = "declined", target = Ids.PasswordField,
        emphasis = ActEmphasis.Supporting,
        perform = { s.declineLock() },
    )

    val unlock: Act = Act.reveal(
        id = "lock.unlock", target = Ids.Vault,
        requires = listOf(currentEntered), emphasis = ActEmphasis.Heroic,
        perform = { s.unlock() },
    )

    val setLock: Act = Act.alter(
        id = "settings.lock.set", subject = lock, property = "password", target = Ids.SettingsLock,
        requires = listOf(longEnough, confirmed), emphasis = ActEmphasis.Secondary,
        perform = { s.setLock() },
    )

    val changeLock: Act = Act.alter(
        id = "settings.lock.change", subject = lock, property = "password", target = Ids.SettingsLock,
        requires = listOf(currentEntered, longEnough, confirmed), emphasis = ActEmphasis.Secondary,
        perform = { s.changeLock() },
    )

    val removeLock: Act = Act.alter(
        id = "settings.lock.remove", subject = lock, property = "enabled", target = Ids.SettingsLock,
        requires = listOf(currentEntered), emphasis = ActEmphasis.Supporting,
        perform = { s.removeLock() },
    )

    val lockNow: Act = Act.alter(
        id = "settings.lock.now", subject = SubjectId("session"), property = "locked", target = Ids.SettingsLock,
        emphasis = ActEmphasis.Tertiary,
        perform = { s.lockNow() },
    )

    /**
     * Erases everything stored. There is no inverse (the data is gone), so this is the one Act that
     * is irreversible (an alter that declares no inverse), and it is gated on the person typing the
     * confirmation word. Not a dialog.
     */
    val resetStorage: Act = Act.alter(
        id = "storage.reset", subject = SubjectId("storage"), property = "contents", target = Ids.Storage,
        requires = listOf(Gate("storage.confirmed", Ids.ResetField) { s.resetConfirmed }),
        emphasis = ActEmphasis.Supporting,
        perform = { s.resetStorage() },
    )

    fun ttl(choice: TtlChoice): Act = Act.alter(
        id = "settings.ttl.${choice.name}", subject = settings, property = "ttl", target = Ids.SettingsTtl,
        perform = { s.updateSettings(s.settings.copy(ttl = choice)) },
    )

    fun opens(choice: OpensChoice): Act = Act.alter(
        id = "settings.opens.${choice.name}", subject = settings, property = "opens", target = Ids.SettingsOpens,
        perform = { s.updateSettings(s.settings.copy(opens = choice)) },
    )

    /** How long the app stays unlocked after it leaves the foreground. Off locks at once. */
    fun unlockTimeout(choice: UnlockTimeout): Act = Act.alter(
        id = "settings.unlock.${choice.name}", subject = settings, property = "unlockTimeout", target = Ids.SettingsUnlock,
        perform = { s.updateSettings(s.settings.copy(unlockTimeout = choice)) },
    )

    /** Turns one on-screen source on or off. Only the person's own setting; the system permission is separate. */
    fun source(source: OnScreenSource): Act = Act.alter(
        id = "settings.source.${source.id}", subject = settings, property = "source.${source.id}", target = Ids.source(source),
        perform = { s.updateSettings(SourceStatus.toggled(s.settings, source)) },
    )

    /** Opens the system page for one source. Offered once the person has opted in to it. */
    fun grant(source: OnScreenSource): Act = Act.alter(
        id = "settings.source.${source.id}.grant", subject = SubjectId("permission.${source.id}"), property = "granted",
        target = Ids.source(source),
        requires = listOf(Gate("settings.source.${source.id}.on", Ids.source(source)) { status?.enabled(source) == true }),
        emphasis = ActEmphasis.Supporting,
        perform = { if (status?.openSystemSettings(source) == true) Outcome.Done else Outcome.Failed(Refusal.Unreachable) },
    )

    val motion: Act = Act.alter(
        id = "settings.motion", subject = settings, property = "motion", target = Ids.SettingsMotion,
        perform = { s.updateSettings(s.settings.copy(reduceMotion = !s.settings.reduceMotion)) },
    )
}

/** Contacts and the keys held for them. */
class ContactActs(private val c: ContactsState) {
    private val newName = Gate("contact.name", Ids.NameField) { c.newNameValid }

    val add: Act = Act.create(
        id = "contact.add", subject = SubjectId("contact.new"), into = Ids.Contacts,
        requires = listOf(newName), emphasis = ActEmphasis.Primary,
        perform = { c.addContact() },
    )

    fun rename(id: String): Act = Act.alter(
        id = "contact.rename", subject = SubjectId("contact.$id"), property = "name", target = Ids.RenameField,
        requires = listOf(Gate("contact.rename.valid", Ids.RenameField) { c.renameValid(id) }),
        emphasis = ActEmphasis.Secondary,
        perform = { c.rename(id) },
    )

    fun delete(contact: Contact): Act {
        val subject = SubjectId("contact.${contact.id}")
        val restore = Act.create(
            id = "contact.restore.${contact.id}", subject = subject, into = Ids.Contacts,
            perform = { c.restoreContact(contact.id) },
        )
        return Act.destroy(
            id = "contact.delete.${contact.id}", subject = subject, target = Ids.Contacts, inverse = restore,
            perform = { c.deleteContact(contact.id) },
        )
    }

    val scanBarcode: Act = Act.alter(
        id = "key.scan", subject = SubjectId("key.draft"), property = "barcode", target = Ids.ScanBarcode,
        emphasis = ActEmphasis.Primary,
        perform = { c.scanBarcode() },
    )

    val scanPassword: Act = Act.alter(
        id = "key.scan.password", subject = SubjectId("key.draft"), property = "password", target = Ids.KeyPassword,
        emphasis = ActEmphasis.Supporting,
        perform = { c.scanPassword() },
    )

    fun savePairing(contactId: String): Act = Act.create(
        id = "key.save", subject = SubjectId("key.new"), into = Ids.Keys,
        requires = listOf(Gate("key.barcode", Ids.ScanBarcode) { c.hasDraftBarcode }),
        emphasis = ActEmphasis.Heroic,
        perform = { c.savePairing(contactId) },
    )

    fun deletePairing(pairing: StoredPairing): Act {
        val subject = SubjectId("key.${pairing.id}")
        val restore = Act.create(
            id = "key.restore.${pairing.id}", subject = subject, into = Ids.Keys,
            perform = { c.restorePairing(pairing.id) },
        )
        return Act.destroy(
            id = "key.delete.${pairing.id}", subject = subject, target = Ids.Keys, inverse = restore,
            perform = { c.deletePairing(pairing.id) },
        )
    }
}

/** Writing and sealing a message. */
class ComposeActs(private val m: ComposeState, private val nav: NavActs) {
    private val draft = SubjectId("message.draft")

    val encrypt: Act = Act.send(
        id = "message.encrypt", subject = draft, to = Ids.Output, crossesNetwork = false,
        requires = listOf(
            Gate("recipient.chosen", Ids.Recipients) { m.recipientChosen },
            Gate("message.text", Ids.MessageField) { m.textPresent },
            // Key passwords are never stored, so after a restart a field appears under the message
            // and must be filled. The gate resolves at the message field, which is always composed.
            Gate("key.password", Ids.MessageField) { m.keyPasswordReady },
        ),
        emphasis = ActEmphasis.Heroic,
        perform = { m.encrypt() },
    )

    val copy: Act = Act.send(
        id = "message.copy", subject = SubjectId("message.token"), to = Ids.Output, crossesNetwork = false,
        requires = listOf(Gate("message.sealed", Ids.Encrypt) { m.hasOutput }),
        emphasis = ActEmphasis.Primary,
        perform = { m.copy() },
    )

    fun recipient(contact: Contact): Act = Act.alter(
        id = "compose.to.${contact.id}", subject = draft, property = "recipient", target = Ids.Recipients,
        perform = { m.chooseRecipient(contact.id) },
    )

    fun ttl(choice: TtlChoice): Act = Act.alter(
        id = "compose.ttl.${choice.name}", subject = draft, property = "ttl", target = Ids.ComposeTtl,
        perform = { m.chooseTtl(choice) },
    )

    fun opens(choice: OpensChoice): Act = Act.alter(
        id = "compose.opens.${choice.name}", subject = draft, property = "opens", target = Ids.ComposeOpens,
        perform = { m.chooseOpens(choice) },
    )

    /** Offered where there is nobody to write to yet. */
    val findRecipients: Act = nav.toContactsFrom(Ids.Recipients, "compose.contacts")
}

/** Opening a pasted message. */
class OpenActs(private val o: OpenState, nav: NavActs) {
    val hide: Act = Act.reveal(id = "message.hide", target = Ids.Reading, perform = { o.hide() })

    val open: Act = Act.reveal(
        id = "message.open", target = Ids.Reading,
        requires = listOf(Gate("message.pasted", Ids.PasteField) { o.inputPresent }),
        emphasis = ActEmphasis.Heroic, inverse = hide,
        perform = { o.open() },
    )

    val findKeys: Act = nav.toContactsFrom(Ids.Reading, "open.contacts")
}

/** The two Acts of the manual barcode prompt. */
class ManualScanActs(private val submit: () -> Outcome, private val cancel: () -> Outcome, filled: () -> Boolean) {
    private val subject = SubjectId("barcode.manual")

    val confirm: Act = Act.alter(
        id = "scan.confirm", subject = subject, property = "value", target = Ids.ScanField,
        requires = listOf(Gate("scan.value", Ids.ScanField) { filled() }),
        emphasis = ActEmphasis.Heroic,
        perform = { submit() },
    )

    val cancelScan: Act = Act.alter(
        id = "scan.cancel", subject = subject, property = "cancelled", target = Ids.ScanField,
        perform = { cancel() },
    )
}
