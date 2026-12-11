package com.hereliesaz.barcodencrypt

import com.hereliesaz.barcodencrypt.acts.ComposeActs
import com.hereliesaz.barcodencrypt.acts.ContactActs
import com.hereliesaz.barcodencrypt.acts.NavActs
import com.hereliesaz.barcodencrypt.acts.OpenActs
import com.hereliesaz.barcodencrypt.acts.SessionActs
import com.hereliesaz.barcodencrypt.acts.TextActs
import com.hereliesaz.barcodencrypt.crypto.PasswordLock
import com.hereliesaz.barcodencrypt.crypto.SecureChannel
import com.hereliesaz.barcodencrypt.ports.AppSettingsStore
import com.hereliesaz.barcodencrypt.ports.BarcodeScanner
import com.hereliesaz.barcodencrypt.ports.Clipboard
import com.hereliesaz.barcodencrypt.ports.ContactBook
import com.hereliesaz.barcodencrypt.ports.LockStore
import com.hereliesaz.barcodencrypt.state.ComposeState
import com.hereliesaz.barcodencrypt.state.ContactsState
import com.hereliesaz.barcodencrypt.state.OpenState
import com.hereliesaz.barcodencrypt.state.SessionState
import com.hereliesaz.barcodencrypt.text.TextActions
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers

/**
 * Everything the UI reads and every Act it offers, built once from the app's dependencies.
 * Platform entry points construct this and hand it to [App]; nothing else wires the app together.
 */
class AppModel(
    scope: CoroutineScope,
    channel: SecureChannel,
    book: ContactBook,
    lockStore: LockStore,
    settingsStore: AppSettingsStore,
    lock: PasswordLock,
    val scanner: BarcodeScanner,
    clipboard: Clipboard,
    cpu: CoroutineDispatcher = Dispatchers.Default,
) {
    // Key passwords live in memory only; locking drops them.
    val session = SessionState(lockStore, settingsStore, lock, cpu, onLocked = { book.forgetPasswords() })
    val contacts = ContactsState(scope, book, scanner)
    val compose = ComposeState(channel, contacts, session, clipboard, cpu)
    val open = OpenState(channel, contacts, cpu)

    /** Text that lives in another app: the selection menu and the keyboard act through this. */
    val text = TextActions(channel, contacts, session, clipboard, cpu)

    val nav = NavActs()
    val sessionActs = SessionActs(session)
    val contactActs = ContactActs(contacts)
    val composeActs = ComposeActs(compose, nav)
    val openActs = OpenActs(open, nav)
    val textActs = TextActs(text)
}
