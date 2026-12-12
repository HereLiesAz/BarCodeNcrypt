package com.hereliesaz.barcodencrypt.text

import com.hereliesaz.barcodencrypt.crypto.OpenResult
import com.hereliesaz.conveyance.Outcome
import com.hereliesaz.conveyance.Refusal

/** What an action on a [TextTarget] came to. Each case has its own words; none shares another's. */
sealed interface TextResult {
    /** The target's text was replaced by this token. */
    class Encrypted(val token: String) : TextResult

    /** The token was opened. [opensRemaining] is null when the sender set no limit. */
    class Opened(val from: String, val text: String, val opensRemaining: Int?) : TextResult

    /** A token was found and could not be opened ([result] is never [OpenResult.Opened]). */
    class Unopened(val result: OpenResult, val keysTried: Int) : TextResult

    /** The plaintext was written over the token in the target. */
    data object Replaced : TextResult

    /** The target's text is back as it was before the last replacement. */
    data object Restored : TextResult

    /** Copied to the clipboard. */
    data object Copied : TextResult

    /**
     * The target cannot be changed. When something was sealed for it, [sealed] is the token, so
     * the person can copy it instead; nothing else was done.
     */
    class NotEditable(val sealed: String?) : TextResult

    /** The app has a lock and it is on. */
    data object AppLocked : TextResult

    /** First run is not finished, so there is no lock decision and no keys. */
    data object SetupNeeded : TextResult

    /** There is no key for anyone: nothing can be sealed or opened. */
    data object NoKeys : TextResult

    /** Keys exist but no one was chosen to write to. */
    data object NoRecipient : TextResult

    /**
     * A key was made with a password this device does not hold (passwords are never stored). Null
     * [contactId] when opening: some key, not a known one, may need it.
     */
    class KeyPasswordRequired(val contactId: String?) : TextResult

    /** Nothing is selected and there is no text at all. */
    data object NothingSelected : TextResult

    /** The target's text could not be read (it is gone, or too large to read whole). */
    data object Unreadable : TextResult

    /** The text was changed by someone else since, so it is not put back. */
    data object CannotRestore : TextResult

    /** Another operation is still running; this tap was ignored. */
    data object Busy : TextResult

    /** The device could not read or write its own stored state. */
    data object Failed : TextResult
}

/** The words for each outcome, shared by every entry point. */
object TextWords {
    fun of(result: TextResult): String = when (result) {
        is TextResult.Encrypted -> "Encrypted"
        is TextResult.Opened -> result.text
        is TextResult.Unopened -> when (result.result) {
            OpenResult.NotAMessage -> "Not a BarCodeNcrypt message"
            OpenResult.Expired -> "Expired"
            OpenResult.Exhausted -> "Opened as many times as its sender allowed"
            OpenResult.NoMatch ->
                if (result.keysTried == 0) "No stored key opens this" else "No stored key opens this (${result.keysTried} tried)"
            is OpenResult.Opened -> "Opened"
        }
        TextResult.Replaced -> "Decrypted in place"
        TextResult.Restored -> "Put back"
        TextResult.Copied -> "Copied"
        is TextResult.NotEditable ->
            if (result.sealed != null) "This text cannot be changed. Copy the encrypted text instead" else "This text cannot be changed"
        TextResult.AppLocked -> "BarCodeNcrypt is locked. Open the app to unlock it. In Settings it can stay unlocked for 1, 5 or 15 minutes after you leave"
        TextResult.SetupNeeded -> "Open BarCodeNcrypt once to finish setting it up"
        TextResult.NoKeys -> "There is no key yet. Add a contact and scan a barcode in the app"
        TextResult.NoRecipient -> "Choose who this is for"
        is TextResult.KeyPasswordRequired -> "This key needs its password. Open the app to enter it"
        TextResult.NothingSelected -> "Nothing selected"
        TextResult.Unreadable -> "The text could not be read"
        TextResult.CannotRestore -> "The text has changed, so it was left alone"
        TextResult.Failed -> "Stored keys could not be read"
        TextResult.Busy -> "Working"
    }

    /** How an Act reports the result: the coarse refusal, or done. */
    fun outcomeOf(result: TextResult): Outcome = when (result) {
        is TextResult.Encrypted, is TextResult.Opened, TextResult.Replaced, TextResult.Restored, TextResult.Copied -> Outcome.Done
        // Sealed and handed back for copying: the encrypt did what it was asked.
        is TextResult.NotEditable -> if (result.sealed != null) Outcome.Done else Outcome.Failed(Refusal.Denied)
        is TextResult.Unopened -> when (result.result) {
            OpenResult.NotAMessage -> Outcome.Failed(Refusal.Invalid)
            OpenResult.Expired -> Outcome.Failed(Refusal.Expired)
            OpenResult.Exhausted, OpenResult.NoMatch -> Outcome.Failed(Refusal.Denied)
            is OpenResult.Opened -> Outcome.Done
        }
        TextResult.AppLocked, TextResult.SetupNeeded, is TextResult.KeyPasswordRequired -> Outcome.Failed(Refusal.Denied)
        TextResult.NoKeys, TextResult.NoRecipient, TextResult.NothingSelected -> Outcome.Failed(Refusal.Invalid)
        TextResult.CannotRestore -> Outcome.Failed(Refusal.Conflicted)
        TextResult.Unreadable, TextResult.Failed -> Outcome.Failed(Refusal.Interrupted)
        TextResult.Busy -> Outcome.Failed(Refusal.Conflicted)
    }
}
