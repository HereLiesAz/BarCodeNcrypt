package com.hereliesaz.barcodencrypt.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.hereliesaz.barcodencrypt.crypto.LockRecord
import com.hereliesaz.barcodencrypt.crypto.PasswordLock
import com.hereliesaz.barcodencrypt.ports.AppSettings
import com.hereliesaz.barcodencrypt.ports.AppSettingsStore
import com.hereliesaz.barcodencrypt.ports.DeadlineTimer
import com.hereliesaz.barcodencrypt.ports.LockStore
import com.hereliesaz.barcodencrypt.ports.MonotonicClock
import com.hereliesaz.barcodencrypt.ports.StorageReset
import com.hereliesaz.barcodencrypt.ports.UnlockTimeout
import com.hereliesaz.conveyance.Outcome
import com.hereliesaz.conveyance.Refusal
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What the person is typing into the password fields. Cleared whenever an operation finishes. */
class PasswordDraft {
    var password by mutableStateOf("")
    var confirm by mutableStateOf("")
    var current by mutableStateOf("")

    fun clear() {
        password = ""
        confirm = ""
        current = ""
    }
}

/**
 * Where the app is in its life (loading, first run, locked, in use), the local lock, and the
 * settings. No framework types beyond the plain Compose runtime; no ViewModel.
 *
 * Every function returns an [Outcome] so an Act can hand its result straight to the binding.
 * Key stretching is done on [cpu], never on the caller's thread.
 *
 * Storage that cannot be read is a phase of its own ([Phase.Unreadable]), never "first run": a
 * lock that is stored but cannot be read must not become "no lock". The way out is [resetStorage],
 * which erases everything and is gated on a typed confirmation.
 *
 * Unlock window. With [UnlockTimeout] other than Off, the last host (activity) to leave the
 * foreground does not lock at once: it scrubs plaintext ([onBackgrounded]) and opens a fixed window
 * measured on [clock], which cannot be moved by changing the date. The window is the single source
 * of truth for when the session is unlocked: [phase] reports Locked, and performs the full lock,
 * the moment it has passed, on every read, so no caller can see Ready after the deadline. [timer]
 * is only a prompt: it makes the lock happen even if nobody reads. Every arm and every cancel bumps
 * a generation, so a timer that was already queued cannot lock a later, newer unlock. Interaction
 * does not extend the window. Nothing about the window is persisted: a new process is locked.
 */
class SessionState(
    private val lockStore: LockStore,
    private val settingsStore: AppSettingsStore,
    private val lock: PasswordLock,
    private val cpu: CoroutineDispatcher = Dispatchers.Default,
    private val onLocked: (clearClipboard: Boolean) -> Unit = {},
    private val reset: StorageReset = StorageReset { },
    /** True when the platform could not even open its storage; [load] then reports it unreadable. */
    private val startupFault: Boolean = false,
    private val clock: MonotonicClock = MonotonicClock.System,
    private val timer: DeadlineTimer = DeadlineTimer.None,
    /** Scrubs plaintext (drafts, revealed text, undo snapshots) but keeps key passwords. */
    private val onBackgrounded: () -> Unit = {},
) {
    enum class Phase { Loading, Unreadable, Wiped, Onboarding, Locked, Ready }

    private var shown by mutableStateOf(Phase.Loading)

    /** Where the app is. Reading it enforces an unlock window that has passed. */
    val phase: Phase
        get() {
            enforce()
            return shown
        }

    // The unlock window. Only ever in memory.
    private var windowOpen = false
    private var armedAt = 0L
    private var windowMs = 0L
    private var generation = 0L
    private var cancelTimer: (() -> Unit)? = null
    private var hostsStarted = 0

    /** True while the app is out of the foreground but still unlocked, waiting for its deadline. */
    val unlockWindowOpen: Boolean get() = windowOpen && !expired()
    var settings by mutableStateOf(AppSettings())
        private set
    var record by mutableStateOf<LockRecord?>(null)
        private set

    val draft = PasswordDraft()

    /** What the person typed to confirm erasing everything. */
    var resetDraft by mutableStateOf("")

    val hasLock: Boolean get() = record != null
    val newPasswordLongEnough: Boolean get() = draft.password.length >= MIN_PASSWORD
    val newPasswordConfirmed: Boolean get() = draft.password.isNotEmpty() && draft.password == draft.confirm
    val currentEntered: Boolean get() = draft.current.isNotEmpty()
    val resetConfirmed: Boolean get() = resetDraft.trim() == RESET_WORD

    /**
     * Reads the lock and the settings. A lock that exists always means [Phase.Locked], whatever
     * the settings say. Anything that cannot be read is [Phase.Unreadable], and no default is
     * substituted for it.
     */
    suspend fun load() {
        if (startupFault) {
            enter(Phase.Unreadable)
            return
        }
        try {
            val stored = lockStore.load()
            val loaded = settingsStore.load()
            record = stored
            settings = loaded
            enter(
                when {
                    stored != null -> Phase.Locked
                    !loaded.onboarded -> Phase.Onboarding
                    else -> Phase.Ready
                },
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            record = null
            settings = AppSettings()
            enter(Phase.Unreadable)
        }
    }

    /** Sets the lock to the drafted password. Also finishes first-run. Never replaces a lock. */
    suspend fun setLock(): Outcome {
        enforce()
        if (record != null) return Outcome.Failed(Refusal.Conflicted)
        if (!newPasswordLongEnough || !newPasswordConfirmed) return Outcome.Failed(Refusal.Invalid)
        val created = withContext(cpu) { lock.create(draft.password) }
        lockStore.save(created)
        record = created
        commit(settings.copy(onboarded = true))
        draft.clear()
        enter(Phase.Ready)
        return Outcome.Done
    }

    /** First-run without a lock. Refused when a lock exists: declining must never drop one. */
    suspend fun declineLock(): Outcome {
        enforce()
        if (record != null) return Outcome.Failed(Refusal.Conflicted)
        commit(settings.copy(onboarded = true))
        draft.clear()
        enter(Phase.Ready)
        return Outcome.Done
    }

    suspend fun unlock(): Outcome {
        enforce()
        val stored = record ?: return Outcome.Failed(Refusal.Invalid)
        if (!currentEntered) return Outcome.Failed(Refusal.Invalid)
        val ok = withContext(cpu) { lock.verify(draft.current, stored) }
        if (!ok) return Outcome.Failed(Refusal.Denied)
        draft.clear()
        enter(Phase.Ready)
        return Outcome.Done
    }

    suspend fun changeLock(): Outcome {
        enforce()
        val stored = record ?: return Outcome.Failed(Refusal.Invalid)
        if (!currentEntered || !newPasswordLongEnough || !newPasswordConfirmed) return Outcome.Failed(Refusal.Invalid)
        val replacement = withContext(cpu) {
            if (!lock.verify(draft.current, stored)) null else lock.create(draft.password)
        } ?: return Outcome.Failed(Refusal.Denied)
        lockStore.save(replacement)
        record = replacement
        draft.clear()
        // Changing the lock always locks: the new password must be the one that opens the app,
        // and anything held under the old one (key passwords, an open unlock window) goes with it.
        lockInternal(clearClipboard = true)
        return Outcome.Done
    }

    suspend fun removeLock(): Outcome {
        enforce()
        val stored = record ?: return Outcome.Failed(Refusal.Invalid)
        if (!currentEntered) return Outcome.Failed(Refusal.Invalid)
        val ok = withContext(cpu) { lock.verify(draft.current, stored) }
        if (!ok) return Outcome.Failed(Refusal.Denied)
        lockStore.clear()
        record = null
        closeWindow()
        draft.clear()
        return Outcome.Done
    }

    /**
     * Puts the lock back on. Everything in memory that is plaintext or a key password is scrubbed.
     * [clearClipboard] also removes decrypted text copied to the clipboard; leaving the app passes
     * false, because copying a message to paste it elsewhere is the point of leaving.
     */
    fun lockNow(clearClipboard: Boolean = true): Outcome {
        enforce()
        if (record == null) return Outcome.Failed(Refusal.Invalid)
        lockInternal(clearClipboard)
        return Outcome.Done
    }

    /**
     * Settings change only while the session is unlocked and ready. Turning the unlock timeout off
     * while a window is open ends the window with a full lock.
     */
    suspend fun updateSettings(next: AppSettings): Outcome {
        if (phase != Phase.Ready) return Outcome.Failed(Refusal.Denied)
        commit(next)
        if (windowOpen && next.unlockTimeout == UnlockTimeout.Off) lockInternal(clearClipboard = false)
        return Outcome.Done
    }

    /** A host (activity) came to the foreground. Cancels an open unlock window, unless it had passed. */
    fun hostStarted() {
        enforce()
        hostsStarted++
        if (windowOpen) closeWindow()
    }

    /**
     * A host left the foreground. [changingConfigurations] (rotation and the like) is not leaving.
     * Only when the last started host stops does the app leave: with a lock and an unlock timeout
     * the session stays unlocked for the window after plaintext is scrubbed; otherwise everything
     * is scrubbed and the lock (if any) is put back at once.
     */
    fun hostStopped(changingConfigurations: Boolean) {
        if (hostsStarted > 0) hostsStarted--
        if (changingConfigurations || hostsStarted > 0) return
        enforce()
        val timeout = settings.unlockTimeout
        if (shown == Phase.Ready && record != null && timeout != UnlockTimeout.Off) {
            onBackgrounded()
            if (!windowOpen) openWindow(timeout.windowMs)
        } else if (record != null) {
            lockInternal(clearClipboard = false)
        } else {
            closeWindow()
            onLocked(false)
        }
    }

    /** The screen went off. Locks at once, whatever the unlock timeout says. */
    fun screenOff() {
        enforce()
        if (record != null && shown == Phase.Ready) lockInternal(clearClipboard = false)
    }

    /**
     * Erases everything stored, after the person typed [RESET_WORD]. Only from [Phase.Unreadable].
     * Irreversible. Afterwards the app is in [Phase.Wiped]: the process starts afresh (first run)
     * the next time it opens.
     */
    suspend fun resetStorage(): Outcome {
        if (phase != Phase.Unreadable || !resetConfirmed) return Outcome.Failed(Refusal.Invalid)
        try {
            reset.wipe()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            return Outcome.Failed(Refusal.Interrupted)
        }
        resetDraft = ""
        draft.clear()
        record = null
        settings = AppSettings()
        enter(Phase.Wiped)
        return Outcome.Done
    }

    /** Sets the phase; any unlock window ends, because the phase it belonged to has changed. */
    private fun enter(next: Phase) {
        closeWindow()
        shown = next
    }

    private fun expired(): Boolean {
        val elapsed = clock.nowMillis() - armedAt
        // A reading earlier than the arming point cannot happen on a monotonic clock; if it does,
        // fail closed.
        return elapsed < 0 || elapsed >= windowMs
    }

    /** The full lock: scrub everything, drop key passwords, show the lock screen. */
    private fun lockInternal(clearClipboard: Boolean) {
        closeWindow()
        draft.clear()
        onLocked(clearClipboard)
        shown = Phase.Locked
    }

    /** Locks when the window has passed. Cheap and idempotent; run before anything reads or acts. */
    private fun enforce() {
        if (windowOpen && expired()) lockInternal(clearClipboard = false)
    }

    private fun openWindow(ms: Long) {
        closeWindow()
        armedAt = clock.nowMillis()
        windowMs = ms
        windowOpen = true
        schedule(generation, ms)
    }

    private fun schedule(owner: Long, delayMs: Long) {
        cancelTimer = timer.after(delayMs) { onTimer(owner) }
    }

    private fun onTimer(owner: Long) {
        // A timer that was cancelled, or that belongs to an older window, does nothing.
        if (owner != generation || !windowOpen) return
        if (expired()) {
            enforce()
        } else {
            // Fired early: wait out the rest.
            schedule(owner, (windowMs - (clock.nowMillis() - armedAt)).coerceAtLeast(1L))
        }
    }

    private fun closeWindow() {
        windowOpen = false
        generation++
        cancelTimer?.invoke()
        cancelTimer = null
    }

    private suspend fun commit(next: AppSettings) {
        settingsStore.save(next)
        settings = next
    }

    companion object {
        const val MIN_PASSWORD = 8

        /** What the person types to confirm erasing all stored data. */
        const val RESET_WORD = "ERASE"
    }
}
