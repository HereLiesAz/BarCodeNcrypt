package com.hereliesaz.barcodencrypt.acts

import com.hereliesaz.barcodencrypt.ports.Contact
import com.hereliesaz.barcodencrypt.ports.OpensChoice
import com.hereliesaz.barcodencrypt.ports.TtlChoice
import com.hereliesaz.barcodencrypt.text.TextActions
import com.hereliesaz.barcodencrypt.text.TextWords
import com.hereliesaz.conveyance.Act
import com.hereliesaz.conveyance.ActEmphasis
import com.hereliesaz.conveyance.Gate
import com.hereliesaz.conveyance.Outcome
import com.hereliesaz.conveyance.Refusal
import com.hereliesaz.conveyance.SubjectId

/**
 * Encrypting and decrypting text that lives somewhere else (the selection menu, a keyboard).
 *
 * Encrypting in place is an `alter` of the selection's content, and it has an inverse: the same
 * text can be put back while it is still what was written. There is no confirmation. Decrypting is
 * a `reveal` whose inverse hides the plaintext again. Every gate lives at an element the text
 * screen always composes (the source text, the recipients, the reading area).
 */
class TextActs(private val t: TextActions) {
    private val selection = SubjectId("text.selection")
    private val draft = SubjectId("text.draft")

    /** One operation at a time: while one runs the buttons are blocked rather than queued. */
    private val idle = Gate("text.idle", Ids.TextSource) { !t.busy }

    /** Puts the text back as it was before the last replacement. */
    val restore: Act = Act.alter(
        id = "text.restore", subject = selection, property = "content", target = Ids.TextSource,
        requires = listOf(Gate("text.restorable", Ids.TextSource) { t.canRestore }, idle),
        emphasis = ActEmphasis.Secondary,
        perform = { TextWords.outcomeOf(t.undo()) },
    )

    val encrypt: Act = Act.alter(
        id = "text.encrypt", subject = selection, property = "content", target = Ids.TextSource,
        requires = listOf(
            Gate("text.recipient", Ids.TextRecipients) { t.recipientChosen },
            Gate("text.present", Ids.TextSource) { t.sourcePresent },
            // The key's password is never stored; the field appears under the text when it is needed.
            Gate("text.keypassword", Ids.TextSource) { t.keyPasswordReady },
            idle,
        ),
        emphasis = ActEmphasis.Heroic, inverse = restore,
        perform = { TextWords.outcomeOf(t.encrypt()) },
    )

    val hide: Act = Act.reveal(
        id = "text.hide", target = Ids.TextReading,
        perform = { t.hide(); Outcome.Done },
    )

    val decrypt: Act = Act.reveal(
        id = "text.decrypt", target = Ids.TextReading,
        requires = listOf(Gate("text.token", Ids.TextSource) { t.tokenPresent }, idle),
        emphasis = ActEmphasis.Heroic, inverse = hide,
        perform = { TextWords.outcomeOf(t.decrypt()) },
    )

    /** Writes the opened message over its token. Only ever offered, never done on its own. */
    val replaceWithPlain: Act = Act.alter(
        id = "text.replace", subject = selection, property = "content", target = Ids.TextSource,
        requires = listOf(Gate("text.revealed", Ids.TextReading) { t.hasRevealed }, idle),
        emphasis = ActEmphasis.Secondary, inverse = restore,
        perform = { TextWords.outcomeOf(t.replaceWithPlain()) },
    )

    /** For a target that cannot be written to: the token is copied instead. */
    val copySealed: Act = Act.send(
        id = "text.copy.sealed", subject = SubjectId("text.token"), to = Ids.TextOutput, crossesNetwork = false,
        requires = listOf(Gate("text.sealed", Ids.TextOutput) { t.hasSealed }),
        emphasis = ActEmphasis.Primary,
        perform = { TextWords.outcomeOf(t.copySealed()) },
    )

    val copyPlain: Act = Act.send(
        id = "text.copy.plain", subject = SubjectId("text.plain"), to = Ids.TextReading, crossesNetwork = false,
        requires = listOf(Gate("text.revealed.copy", Ids.TextReading) { t.hasRevealed }),
        emphasis = ActEmphasis.Primary,
        perform = { TextWords.outcomeOf(t.copyRevealed()) },
    )

    fun recipient(contact: Contact): Act = Act.alter(
        id = "text.to.${contact.id}", subject = draft, property = "recipient", target = Ids.TextRecipients,
        perform = { if (t.chooseRecipient(contact.id)) Outcome.Done else Outcome.Failed(Refusal.Invalid) },
    )

    fun ttl(choice: TtlChoice): Act = Act.alter(
        id = "text.ttl.${choice.name}", subject = draft, property = "ttl", target = Ids.TextTtl,
        perform = { t.chooseTtl(choice); Outcome.Done },
    )

    fun opens(choice: OpensChoice): Act = Act.alter(
        id = "text.opens.${choice.name}", subject = draft, property = "opens", target = Ids.TextOpens,
        perform = { t.chooseOpens(choice); Outcome.Done },
    )
}
