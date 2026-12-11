package com.hereliesaz.barcodencrypt.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.hereliesaz.barcodencrypt.crypto.LockRecord
import com.hereliesaz.barcodencrypt.crypto.PasswordLock
import com.hereliesaz.barcodencrypt.ports.AppSettings
import com.hereliesaz.barcodencrypt.ports.AppSettingsStore
import com.hereliesaz.barcodencrypt.ports.LockStore
import com.hereliesaz.conveyance.Outcome
import com.hereliesaz.conveyance.Refusal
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
 */
class SessionState(
    private val lockStore: LockStore,
    private val settingsStore: AppSettingsStore,
    private val lock: PasswordLock,
    private val cpu: CoroutineDispatcher = Dispatchers.Default,
    private val onLocked: () -> Unit = {},
) {
    enum class Phase { Loading, Onboarding, Locked, Ready }

    var phase by mutableStateOf(Phase.Loading)
        private set
    var settings by mutableStateOf(AppSettings())
        private set
    var record by mutableStateOf<LockRecord?>(null)
        private set

    val draft = PasswordDraft()

    val hasLock: Boolean get() = record != null
    val newPasswordLongEnough: Boolean get() = draft.password.length >= MIN_PASSWORD
    val newPasswordConfirmed: Boolean get() = draft.password.isNotEmpty() && draft.password == draft.confirm
    val currentEntered: Boolean get() = draft.current.isNotEmpty()

    suspend fun load() {
        settings = settingsStore.load()
        record = lockStore.load()
        phase = when {
            !settings.onboarded -> Phase.Onboarding
            record != null -> Phase.Locked
            else -> Phase.Ready
        }
    }

    /** Sets the lock to the drafted password. Also finishes first-run. */
    suspend fun setLock(): Outcome {
        if (!newPasswordLongEnough || !newPasswordConfirmed) return Outcome.Failed(Refusal.Invalid)
        val created = withContext(cpu) { lock.create(draft.password) }
        lockStore.save(created)
        record = created
        commit(settings.copy(onboarded = true))
        draft.clear()
        phase = Phase.Ready
        return Outcome.Done
    }

    /** First-run without a lock. */
    suspend fun declineLock(): Outcome {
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

    /** Puts the lock back on without leaving the app. */
    fun lockNow(): Outcome {
        if (record == null) return Outcome.Failed(Refusal.Invalid)
        draft.clear()
        onLocked()
        phase = Phase.Locked
        return Outcome.Done
    }

    suspend fun updateSettings(next: AppSettings): Outcome {
        commit(next)
        return Outcome.Done
    }

    private suspend fun commit(next: AppSettings) {
        settingsStore.save(next)
        settings = next
    }

    companion object {
        const val MIN_PASSWORD = 8
    }
}
