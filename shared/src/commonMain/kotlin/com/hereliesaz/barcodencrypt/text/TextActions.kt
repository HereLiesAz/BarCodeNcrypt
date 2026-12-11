package com.hereliesaz.barcodencrypt.text

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.hereliesaz.barcodencrypt.crypto.Envelope
import com.hereliesaz.barcodencrypt.crypto.MessageLimits
import com.hereliesaz.barcodencrypt.crypto.OpenResult
import com.hereliesaz.barcodencrypt.crypto.Pairing
import com.hereliesaz.barcodencrypt.crypto.SecureChannel
import com.hereliesaz.barcodencrypt.ports.Clipboard
import com.hereliesaz.barcodencrypt.ports.Contact
import com.hereliesaz.barcodencrypt.ports.OpensChoice
import com.hereliesaz.barcodencrypt.ports.TtlChoice
import com.hereliesaz.barcodencrypt.state.ContactsState
import com.hereliesaz.barcodencrypt.state.SessionState
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What the text-selection screen is about to do, decided from the content. */
enum class TextMode { Encrypt, Decrypt }

/**
 * Acting on a [TextTarget]: seal its text for a contact, open a token found in it, put the result
 * back, take it back. One holder serves every entry point (selection menu, share, keyboard), so
 * they cannot disagree about a rule. It is separate from the Compose and Open screens' state, so a
 * draft being written in the app is never disturbed.
 *
 * Every operation re-reads the target, because the text may have changed since the last look, and
 * answers with a [TextResult] that says honestly what happened.
 */
class TextActions(
    private val channel: SecureChannel,
    private val contacts: ContactsState,
    private val session: SessionState,
    private val clipboard: Clipboard,
    private val cpu: CoroutineDispatcher = Dispatchers.Default,
) {
    private var target: TextTarget? = null

    /** What [undo] puts back: `[start, end)` now holds [placed]; [original] was there before. */
    private class Applied(val start: Int, val end: Int, val placed: String, val original: String)

    private var applied: Applied? = null
    private var tokenAt: IntRange? = null

    /** What an action would work on right now (the selection, else all the text). */
    var source by mutableStateOf("")
        private set

    var mode by mutableStateOf(TextMode.Encrypt)
        private set

    /** True when the target is attached and can be written to. */
    var editable by mutableStateOf(false)
        private set

    var attached by mutableStateOf(false)
        private set

    private var pickedRecipient by mutableStateOf<String?>(null)
    private var ttlPick by mutableStateOf<TtlChoice?>(null)
    private var opensPick by mutableStateOf<OpensChoice?>(null)

    var keyPassword by mutableStateOf("")

    /** The token from the last encrypt, whether or not it could be written to the target. */
    var sealed by mutableStateOf<String?>(null)
        private set

    /** The last opened message. Plaintext: [hide] and [detach] drop it. */
    var revealed by mutableStateOf<TextResult.Opened?>(null)
        private set

    /** The outcome of the last operation, for the screen to say. */
    var result by mutableStateOf<TextResult?>(null)
        private set

    val ttl: TtlChoice get() = ttlPick ?: session.settings.ttl
    val opens: OpensChoice get() = opensPick ?: session.settings.opens

    /** Contacts there is a key for; only they can be written to. */
    val recipients: List<Contact>
        get() = contacts.contacts.filter { c -> contacts.pairings.any { it.contactId == c.id } }

    /** The one chosen, or the only one there is. */
    val recipientId: String?
        get() = pickedRecipient?.takeIf { id -> recipients.any { it.id == id } }
            ?: recipients.singleOrNull()?.id

    val recipientChosen: Boolean get() = recipientId != null
    val sourcePresent: Boolean get() = source.isNotBlank()
    val canRestore: Boolean get() = applied != null
    val hasSealed: Boolean get() = sealed != null
    val hasRevealed: Boolean get() = revealed != null
    val tokenPresent: Boolean get() = tokenAt != null

    /** The chosen contact's newest key was made with a password this device does not hold. */
    val needsKeyPassword: Boolean
        get() = recipientId?.let { id -> contacts.keysOf(id).lastOrNull() }
            ?.let { it.passwordRequired && it.password == null } == true

    val keyPasswordReady: Boolean get() = !needsKeyPassword || keyPassword.isNotEmpty()

    fun chooseRecipient(id: String): Boolean {
        if (recipients.none { it.id == id }) return false
        pickedRecipient = id
        return true
    }

    fun chooseTtl(choice: TtlChoice) {
        ttlPick = choice
    }

    fun chooseOpens(choice: OpensChoice) {
        opensPick = choice
    }

    /** Forgets who and for how long was picked (an incognito field asks for nothing to be kept). */
    fun forgetChoices() {
        pickedRecipient = null
        ttlPick = null
        opensPick = null
    }

    fun limits(): MessageLimits = MessageLimits(ttl.ms, opens.count)

    /** Loads the stored state if nothing has yet; an entry point can start in a fresh process. */
    suspend fun prepare() {
        if (session.phase == SessionState.Phase.Loading) session.load()
    }

    /**
     * Starts working on [next]: forgets everything about the previous target, loads the app if
     * needed and, unless [read] is false, looks at the text. Returns null when the text was read
     * (or not asked for), else why not.
     *
     * A keyboard passes `read = false`: it must not read every field the person happens to focus,
     * only the one they act on, when they act.
     */
    suspend fun attach(next: TextTarget, read: Boolean = true): TextResult? {
        detach()
        target = next
        attached = true
        editable = next.editable
        prepare()
        return if (read) look() else null
    }

    /** True when [candidate] is the target already attached (so its undo state is still wanted). */
    fun isAttachedTo(candidate: TextTarget): Boolean = target === candidate

    /** Lets go of the target and every piece of its text held here. */
    fun detach() {
        target = null
        attached = false
        editable = false
        applied = null
        tokenAt = null
        source = ""
        sealed = null
        revealed = null
        result = null
        keyPassword = ""
        mode = TextMode.Encrypt
    }

    /** Reads the target again and updates [source] and [mode]. Null when it could be read. */
    suspend fun look(): TextResult? {
        val snapshot = readTarget() ?: return TextResult.Unreadable.also { result = it }
        val scope = snapshot.scope()
        source = scope.text
        tokenAt = TokenFinder.find(scope)?.let { (scope.start + it.first)..(scope.start + it.last) }
        mode = if (tokenAt != null) TextMode.Decrypt else TextMode.Encrypt
        return null
    }

    /** Seals the selection (else all the text) for the chosen contact and writes it in place. */
    suspend fun encrypt(): TextResult {
        readiness()?.let { return finish(it) }
        if (recipients.isEmpty()) return finish(TextResult.NoKeys)
        val id = recipientId ?: return finish(TextResult.NoRecipient)
        val snapshot = readTarget() ?: return finish(TextResult.Unreadable)
        val scope = snapshot.scope()
        if (scope.text.isBlank()) return finish(TextResult.NothingSelected)

        // The newest key for the contact: a session already started with an older one carries on.
        val key = contacts.keysOf(id).lastOrNull() ?: return finish(TextResult.NoRecipient)
        val typed = keyPassword.takeIf { needsKeyPassword && it.isNotEmpty() }
        if (needsKeyPassword && typed == null) return finish(TextResult.KeyPasswordRequired(id))
        val pairing = if (typed != null) Pairing(key.contactId, key.barcodeValue, typed) else key.toPairing()
        val limits = limits()
        val token = try {
            withContext(cpu) { channel.seal(pairing, scope.text, limits) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            return finish(TextResult.Failed)
        }
        if (typed != null) {
            // Held in memory for this unlocked session only, so it is asked for once.
            contacts.rememberPassword(key.id, typed)
            keyPassword = ""
        }
        sealed = token
        source = scope.text
        val target = target ?: return finish(TextResult.Unreadable)
        if (!target.editable || !target.replace(scope.start, scope.end, token)) {
            return finish(TextResult.NotEditable(token))
        }
        applied = Applied(scope.start, scope.start + token.length, token, scope.text)
        revealed = null
        return finish(TextResult.Encrypted(token))
    }

    /** Opens the token found in the selection (else in all the text). Plaintext stays here, not in the target. */
    suspend fun decrypt(): TextResult {
        readiness()?.let { return finish(it) }
        val snapshot = readTarget() ?: return finish(TextResult.Unreadable)
        val scope = snapshot.scope()
        if (scope.text.isBlank()) return finish(TextResult.NothingSelected)
        val range = TokenFinder.find(scope)
        tokenAt = range?.let { (scope.start + it.first)..(scope.start + it.last) }
        if (range == null) return finish(TextResult.Unopened(OpenResult.NotAMessage, 0))
        val token = scope.text.substring(range.first, range.last + 1)

        val keys = contacts.pairings
        if (keys.isEmpty()) return finish(TextResult.NoKeys)
        val extra = keyPassword.ifEmpty { null }
        val candidates = keys.map { stored ->
            if (extra != null) Pairing(stored.contactId, stored.barcodeValue, extra) else stored.toPairing()
        }
        val opened = try {
            withContext(cpu) { channel.open(token, candidates) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            return finish(TextResult.Failed)
        }
        return when (opened) {
            is OpenResult.Opened -> {
                val shown = TextResult.Opened(
                    from = contacts.contact(opened.contactId)?.name.orEmpty(),
                    text = opened.text,
                    opensRemaining = opened.opensRemaining,
                )
                revealed = shown
                finish(shown)
            }
            OpenResult.NoMatch -> {
                // Passwords are never stored, so a key that needs one cannot open anything until it
                // is typed; say that rather than "no key opens this".
                val needsOne = extra == null && keys.any { it.passwordRequired && it.password == null }
                finish(if (needsOne) TextResult.KeyPasswordRequired(null) else TextResult.Unopened(opened, candidates.size))
            }
            else -> finish(TextResult.Unopened(opened, candidates.size))
        }
    }

    /** Writes the opened message over its token in the target. Only on the person's say. */
    suspend fun replaceWithPlain(): TextResult {
        val shown = revealed ?: return finish(TextResult.NothingSelected)
        val range = tokenAt ?: return finish(TextResult.NothingSelected)
        val target = target ?: return finish(TextResult.Unreadable)
        val snapshot = readTarget() ?: return finish(TextResult.Unreadable)
        if (!target.editable) return finish(TextResult.NotEditable(null))
        val end = range.last + 1
        if (end > snapshot.text.length || !snapshot.text.regionMatchesToken(range)) return finish(TextResult.CannotRestore)
        val original = snapshot.text.substring(range.first, end)
        if (!target.replace(range.first, end, shown.text)) return finish(TextResult.NotEditable(null))
        applied = Applied(range.first, range.first + shown.text.length, shown.text, original)
        return finish(TextResult.Replaced)
    }

    /** Puts back what the last replacement covered, if the text there is still what was written. */
    suspend fun undo(): TextResult {
        val last = applied ?: return finish(TextResult.CannotRestore)
        val target = target ?: return finish(TextResult.Unreadable)
        val snapshot = readTarget() ?: return finish(TextResult.Unreadable)
        val stillThere = last.end <= snapshot.text.length && snapshot.text.substring(last.start, last.end) == last.placed
        if (!stillThere || !target.editable || !target.replace(last.start, last.end, last.original)) {
            return finish(TextResult.CannotRestore)
        }
        applied = null
        sealed = null
        return finish(TextResult.Restored)
    }

    /** Copies the last sealed token. */
    suspend fun copySealed(): TextResult {
        val token = sealed ?: return finish(TextResult.NothingSelected)
        clipboard.copy(token)
        return finish(TextResult.Copied)
    }

    /** Copies the opened message. */
    suspend fun copyRevealed(): TextResult {
        val shown = revealed ?: return finish(TextResult.NothingSelected)
        clipboard.copy(shown.text)
        return finish(TextResult.Copied)
    }

    /** Puts the plaintext away. */
    fun hide() {
        revealed = null
        if (result is TextResult.Opened) result = null
    }

    private fun String.regionMatchesToken(range: IntRange): Boolean =
        range.first >= 0 && range.last < length && startsWith(Envelope.PREFIX, range.first)

    private fun finish(r: TextResult): TextResult {
        result = r
        return r
    }

    /** The app has to be set up and unlocked before it touches a key. */
    private fun readiness(): TextResult? = when (session.phase) {
        SessionState.Phase.Ready -> null
        SessionState.Phase.Locked -> TextResult.AppLocked
        SessionState.Phase.Onboarding, SessionState.Phase.Loading -> TextResult.SetupNeeded
    }

    private suspend fun readTarget(): TextSnapshot? {
        val target = target ?: return null
        return try {
            target.read()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            null
        }
    }
}
