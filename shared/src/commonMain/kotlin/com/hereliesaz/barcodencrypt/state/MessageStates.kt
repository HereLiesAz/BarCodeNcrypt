package com.hereliesaz.barcodencrypt.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.hereliesaz.barcodencrypt.crypto.MessageLimits
import com.hereliesaz.barcodencrypt.crypto.OpenResult
import com.hereliesaz.barcodencrypt.crypto.Pairing
import com.hereliesaz.barcodencrypt.crypto.SecureChannel
import com.hereliesaz.barcodencrypt.ports.Clipboard
import com.hereliesaz.barcodencrypt.ports.Contact
import com.hereliesaz.barcodencrypt.ports.OpensChoice
import com.hereliesaz.barcodencrypt.ports.StoredPairing
import com.hereliesaz.barcodencrypt.ports.TtlChoice
import com.hereliesaz.conveyance.Outcome
import com.hereliesaz.conveyance.Refusal
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Writing a message: who it is for, what it says, how long it lives, and the sealed result. */
class ComposeState(
    private val channel: SecureChannel,
    private val contacts: ContactsState,
    private val session: SessionState,
    private val clipboard: Clipboard,
    private val cpu: CoroutineDispatcher = Dispatchers.Default,
) {
    var recipientId by mutableStateOf<String?>(null)
        private set
    var text by mutableStateOf("")
    private var ttlPick by mutableStateOf<TtlChoice?>(null)
    private var opensPick by mutableStateOf<OpensChoice?>(null)

    /** The sealed message from the last successful encrypt. */
    var output by mutableStateOf<String?>(null)
        private set

    val ttl: TtlChoice get() = ttlPick ?: session.settings.ttl
    val opens: OpensChoice get() = opensPick ?: session.settings.opens

    /** Contacts there is a key for; only they can be written to. */
    val recipients: List<Contact>
        get() = contacts.contacts.filter { c -> contacts.pairings.any { it.contactId == c.id } }

    val recipientChosen: Boolean
        get() = recipientId?.let { id -> recipients.any { it.id == id } } == true
    val textPresent: Boolean get() = text.isNotBlank()
    val hasOutput: Boolean get() = output != null

    /** The key a message to the chosen recipient is sealed with: the newest one. */
    private val chosenKey: StoredPairing?
        get() = recipientId?.let { id -> contacts.keysOf(id).lastOrNull() }

    /**
     * The chosen key was made with a password this device does not hold, because passwords are
     * never stored. The person types it once per unlocked session.
     */
    val needsKeyPassword: Boolean
        get() = chosenKey?.let { it.passwordRequired && it.password == null } == true

    var keyPassword by mutableStateOf("")

    /** True when the key's password is held, or has been typed. */
    val keyPasswordReady: Boolean get() = !needsKeyPassword || keyPassword.isNotEmpty()

    fun chooseRecipient(id: String): Outcome {
        if (recipients.none { it.id == id }) return Outcome.Failed(Refusal.Invalid)
        recipientId = id
        return Outcome.Done
    }

    fun chooseTtl(choice: TtlChoice): Outcome {
        ttlPick = choice
        return Outcome.Done
    }

    fun chooseOpens(choice: OpensChoice): Outcome {
        opensPick = choice
        return Outcome.Done
    }

    fun limits(): MessageLimits = MessageLimits(ttl.ms, opens.count)

    suspend fun encrypt(): Outcome {
        val id = recipientId
        if (id == null || !recipientChosen || !textPresent) return Outcome.Failed(Refusal.Invalid)
        // The newest key for the contact: a session already started with an older one carries on.
        val key = contacts.keysOf(id).lastOrNull() ?: return Outcome.Failed(Refusal.Invalid)
        val typed = keyPassword.takeIf { needsKeyPassword && it.isNotEmpty() }
        if (needsKeyPassword && typed == null) return Outcome.Failed(Refusal.Invalid)
        val pairing = if (typed != null) Pairing(key.contactId, key.barcodeValue, typed) else key.toPairing()
        val message = text
        val limits = limits()
        return try {
            output = withContext(cpu) { channel.seal(pairing, message, limits) }
            if (typed != null) {
                // Held in memory for this unlocked session only, so it is asked for once.
                contacts.rememberPassword(key.id, typed)
                keyPassword = ""
            }
            Outcome.Done
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Outcome.Failed(Refusal.Interrupted)
        }
    }

    suspend fun copy(): Outcome {
        val token = output ?: return Outcome.Failed(Refusal.Invalid)
        clipboard.copy(token)
        return Outcome.Done
    }

    fun clear() {
        text = ""
        output = null
        keyPassword = ""
    }
}

/** What opening a pasted message came to. One presentation each; none shares another's words. */
sealed interface OpenView {
    data object Idle : OpenView
    class Opened(val from: String, val text: String, val opensRemaining: Int?) : OpenView
    data object NotAMessage : OpenView
    data object Expired : OpenView
    data object Exhausted : OpenView
    class NoMatch(val keysTried: Int) : OpenView

    /** The device could not read its own stored state. */
    data object Unreadable : OpenView
}

/** Opening a pasted message with whichever stored key fits. */
class OpenState(
    private val channel: SecureChannel,
    private val contacts: ContactsState,
    private val cpu: CoroutineDispatcher = Dispatchers.Default,
) {
    var input by mutableStateOf("")
    var extraPassword by mutableStateOf("")

    var view by mutableStateOf<OpenView>(OpenView.Idle)
        private set

    val inputPresent: Boolean get() = input.isNotBlank()

    suspend fun open(): Outcome {
        if (!inputPresent) return Outcome.Failed(Refusal.Invalid)
        val keys = contacts.pairings
        val extra = extraPassword.ifEmpty { null }
        val candidates: List<Pairing> = keys.map { stored ->
            if (extra != null) Pairing(stored.contactId, stored.barcodeValue, extra) else stored.toPairing()
        }
        val token = input
        val result = try {
            withContext(cpu) { channel.open(token, candidates) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            view = OpenView.Unreadable
            return Outcome.Failed(Refusal.Interrupted)
        }
        view = present(result, candidates.size)
        return outcomeOf(result)
    }

    /** Drops the pasted message, the extra password and the opened text. */
    fun scrub() {
        input = ""
        extraPassword = ""
        view = OpenView.Idle
    }

    /** Puts the plaintext away. */
    fun hide(): Outcome {
        view = OpenView.Idle
        return Outcome.Done
    }

    private fun present(result: OpenResult, tried: Int): OpenView = when (result) {
        is OpenResult.Opened -> OpenView.Opened(
            from = contacts.contact(result.contactId)?.name.orEmpty(),
            text = result.text,
            opensRemaining = result.opensRemaining,
        )
        OpenResult.NotAMessage -> OpenView.NotAMessage
        OpenResult.Expired -> OpenView.Expired
        OpenResult.Exhausted -> OpenView.Exhausted
        OpenResult.NoMatch -> OpenView.NoMatch(tried)
    }

    companion object {
        fun outcomeOf(result: OpenResult): Outcome = when (result) {
            is OpenResult.Opened -> Outcome.Done
            OpenResult.NotAMessage -> Outcome.Failed(Refusal.Invalid)
            OpenResult.Expired -> Outcome.Failed(Refusal.Expired)
            OpenResult.Exhausted -> Outcome.Failed(Refusal.Denied)
            OpenResult.NoMatch -> Outcome.Failed(Refusal.Denied)
        }
    }
}
