package com.hereliesaz.barcodencrypt

import com.hereliesaz.barcodencrypt.acts.ComposeActs
import com.hereliesaz.barcodencrypt.acts.ContactActs
import com.hereliesaz.barcodencrypt.acts.NavActs
import com.hereliesaz.barcodencrypt.acts.OpenActs
import com.hereliesaz.barcodencrypt.acts.SessionActs
import com.hereliesaz.barcodencrypt.acts.TextActs
import com.hereliesaz.barcodencrypt.crypto.PasswordLock
import com.hereliesaz.barcodencrypt.crypto.SecureChannel
import com.hereliesaz.barcodencrypt.overlay.OnScreenSources
import com.hereliesaz.barcodencrypt.overlay.OverlayPlanner
import com.hereliesaz.barcodencrypt.overlay.OverlayState
import com.hereliesaz.barcodencrypt.overlay.SourceStatus
import com.hereliesaz.barcodencrypt.overlay.TextActionsOpener
import com.hereliesaz.barcodencrypt.ports.AppSettingsStore
import com.hereliesaz.barcodencrypt.ports.BarcodeScanner
import com.hereliesaz.barcodencrypt.ports.Clipboard
import com.hereliesaz.barcodencrypt.ports.ContactBook
import com.hereliesaz.barcodencrypt.ports.DeadlineTimer
import com.hereliesaz.barcodencrypt.ports.LockStore
import com.hereliesaz.barcodencrypt.ports.MonotonicClock
import com.hereliesaz.barcodencrypt.ports.ScopeTimer
import com.hereliesaz.barcodencrypt.ports.StorageReset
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
 *
 * [startupFault] says the platform could not open its storage at all; the session then starts in
 * its unreadable phase and offers the deliberate reset ([reset]).
 */
class AppModel(
    scope: CoroutineScope,
    private val channel: SecureChannel,
    book: ContactBook,
    lockStore: LockStore,
    settingsStore: AppSettingsStore,
    lock: PasswordLock,
    val scanner: BarcodeScanner,
    private val clipboard: Clipboard,
    private val cpu: CoroutineDispatcher = Dispatchers.Default,
    reset: StorageReset = StorageReset { },
    startupFault: Boolean = false,
    clock: MonotonicClock = MonotonicClock.System,
    timer: DeadlineTimer = ScopeTimer(scope),
    val info: AppInfo = AppInfo.Dev,
    /** What the platform can do about on-screen decrypting. Desktop passes none. */
    sources: OnScreenSources = OnScreenSources.None,
) {
    // Locking scrubs every holder of plaintext, key passwords and undo snapshots.
    val session = SessionState(lockStore, settingsStore, lock, cpu, onLocked = { clearClipboard -> scrub(); if (clearClipboard) clipboard.clearSensitive() }, reset = reset, startupFault = startupFault, clock = clock, timer = timer, onBackgrounded = { scrubPlaintext() })
    val contacts = ContactsState(scope, book, scanner)
    val compose = ComposeState(channel, contacts, session, clipboard, cpu)
    val open = OpenState(channel, contacts, cpu)

    /** Text that lives in another app: the selection menu and the share target act through this. */
    val text = TextActions(channel, contacts, session, clipboard, cpu)

    // Each keyboard (or other long-lived host) gets its own, so it cannot detach another's target.
    private val ownedText = ArrayList<TextActions>()

    private val keys = book

    val nav = NavActs()
    /** Which on-screen sources the person opted into, and whether the system lets each run. */
    val sourceStatus = SourceStatus(sources, session)
    val sessionActs = SessionActs(session, sourceStatus)
    val contactActs = ContactActs(contacts)
    val composeActs = ComposeActs(compose, nav)
    val openActs = OpenActs(open, nav)
    val textActs = TextActs(text)

    /**
     * On-screen decrypting. One state holder for every source (assist, overlay window); it opens
     * through its own [TextActions], so a draft being written in the app is never disturbed.
     */
    val overlay = OverlayState(planner = newPlanner(), clipboard = clipboard, phase = { session.phase })

    /** Run whenever plaintext is scrubbed (lock, screen off, leaving into a window). A service that holds any registers here. */
    private val scrubListeners = ArrayList<() -> Unit>()

    fun onScrub(listener: () -> Unit): () -> Unit {
        scrubListeners += listener
        return { scrubListeners -= listener }
    }

    /** A planner with its own [TextActions], for a source that works on its own schedule (notifications). */
    fun newPlanner(): OverlayPlanner = OverlayPlanner(
        phase = { session.phase },
        opener = TextActionsOpener(newTextActions()),
        prepare = { if (session.phase == SessionState.Phase.Loading) session.load() },
    )

    /** A separate [TextActions] for a host that outlives a single screen (the keyboard). */
    fun newTextActions(): TextActions = TextActions(channel, contacts, session, clipboard, cpu).also { ownedText += it }

    /** Gives back a holder made by [newTextActions]. */
    fun release(actions: TextActions) {
        actions.detach()
        ownedText -= actions
    }

    /**
     * Drops everything in memory that is plaintext, a key password, or an undo snapshot of either:
     * key passwords, the contacts' undo snapshots and drafts, the compose draft and its sealed
     * output, the opened message, every text target. Run whenever the app locks or leaves the
     * screen. Idempotent.
     */
    fun scrub() {
        keys.forgetPasswords()
        contacts.scrub()
        scrubPlaintext()
    }

    /**
     * Everything [scrub] drops except the key passwords: drafts, the compose output, opened and
     * revealed text, every text target, undo snapshots. Run when the app leaves the screen into an
     * unlock window; the passwords go at the deadline, with the full [scrub].
     */
    fun scrubPlaintext() {
        contacts.scrubDrafts()
        compose.clear()
        open.scrub()
        text.detach()
        ownedText.forEach { it.detach() }
        overlay.dismiss()
        scrubListeners.toList().forEach { it() }
        session.draft.clear()
        session.resetDraft = ""
    }
}
