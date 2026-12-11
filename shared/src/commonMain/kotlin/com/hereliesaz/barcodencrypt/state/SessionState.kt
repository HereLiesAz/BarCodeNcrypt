package com.hereliesaz.barcodencrypt.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.hereliesaz.barcodencrypt.crypto.LockRecord
import com.hereliesaz.barcodencrypt.crypto.PasswordLock
import com.hereliesaz.barcodencrypt.ports.AppSettings
import com.hereliesaz.barcodencrypt.ports.AppSettingsStore
import com.hereliesaz.barcodencrypt.ports.LockStore
import com.hereliesaz.barcodencrypt.ports.StorageReset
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
) {
    enum class Phase { Loading, Unreadable, Wiped, Onboarding, Locked, Ready }

    var phase by mutableStateOf(Phase.Loading)
        private set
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
            phase = Phase.Unreadable
            return
        }
        try {
            val stored = lockStore.load()
            val loaded = settingsStore.load()
            record = stored
            settings = loaded
            phase = when {
                stored != null -> Phase.Locked
                !loaded.onboarded -> Phase.Onboarding
                else -> Phase.Ready
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            record = null
            settings = AppSettings()
            phase = Phase.Unreadable
        }
    }

    /** Sets the lock to the drafted password. Also finishes first-run. Never replaces a lock. */
    suspend fun setLock(): Outcome {
        if (record != null) return Outcome.Failed(Refusal.Conflicted)
        if (!newPasswordLongEnough || !newPasswordConfirmed) return Outcome.Failed(Refusal.Invalid)
        val created = withContext(cpu) { lock.create(draft.password) }
        lockStore.save(created)
        record = created
        commit(settings.copy(onboarded = true))
        draft.clear()
        phase = Phase.Ready
        return Outcome.Done
    }

    /** First-run without a lock. Refused when a lock exists: declining must never drop one. */
    suspend fun declineLock(): Outcome {
        if (record != null) return Outcome.Failed(Refusal.Conflicted)
        commit(settings.copy(onboarded = true))
        draft.clear()
        phase = Phase.Ready
        return Outcome.Done
    }

    suspend fun unlock(): Outcome {
        val stored = record ?: return Outcome.Failed(Refusal.Invalid)
        if (!currentEntered) return Outcome.Failed(Refusal.Invalid)
        val ok = withContext(cpu) { lock.verify(draft.current, stored) }
        if (!ok) return Outcome.Failed(Refusal.Denied)
        draft.clear()
        phase = Phase.Ready
        return Outcome.Done
    }

    suspend fun changeLock(): Outcome {
        val stored = record ?: return Outcome.Failed(Refusal.Invalid)
        if (!currentEntered || !newPasswordLongEnough || !newPasswordConfirmed) return Outcome.Failed(Refusal.Invalid)
        val replacement = withContext(cpu) {
            if (!lock.verify(draft.current, stored)) null else lock.create(draft.password)
        } ?: return Outcome.Failed(Refusal.Denied)
        lockStore.save(replacement)
        record = replacement
        draft.clear()
        return Outcome.Done
    }

    suspend fun removeLock(): Outcome {
        val stored = record ?: return Outcome.Failed(Refusal.Invalid)
        if (!currentEntered) return Outcome.Failed(Refusal.Invalid)
        val ok = withContext(cpu) { lock.verify(draft.current, stored) }
        if (!ok) return Outcome.Failed(Refusal.Denied)
        lockStore.clear()
        record = null
        draft.clear()
        return Outcome.Done
    }

    /**
     * Puts the lock back on. Everything in memory that is plaintext or a key password is scrubbed.
     * [clearClipboard] also removes decrypted text copied to the clipboard; leaving the app passes
     * false, because copying a message to paste it elsewhere is the point of leaving.
     */
    fun lockNow(clearClipboard: Boolean = true): Outcome {
        if (record == null) return Outcome.Failed(Refusal.Invalid)
        draft.clear()
        onLocked(clearClipboard)
        phase = Phase.Locked
        return Outcome.Done
    }

    suspend fun updateSettings(next: AppSettings): Outcome {
        commit(next)
        return Outcome.Done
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
        phase = Phase.Wiped
        return Outcome.Done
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
