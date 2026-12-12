package com.hereliesaz.barcodencrypt.overlay

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.hereliesaz.barcodencrypt.ports.AppSettings
import com.hereliesaz.barcodencrypt.state.SessionState

/** The three ways text on screen can reach the app. Each is opted into on its own. */
enum class OnScreenSource(val id: String) {
    /** "Display over other apps": lets the plaintext be drawn at the place of the token. */
    Overlay("overlay"),

    /** The digital assistant slot: the system hands the screen's text over when the person asks. */
    Assistant("assistant"),

    /** Notification access: notifications that hold a token are decoded into one of ours. */
    Notifications("notifications"),
}

enum class SourceState { Off, PermissionMissing, Ready }

/** What the platform can say and do about the sources. Desktop has none. */
interface OnScreenSources {
    /** False where the platform has no such source at all; the settings section is then not shown. */
    val supported: Boolean

    /** Whether the system currently lets the app use [source] (a permission, a role, an access grant). */
    fun permitted(source: OnScreenSource): Boolean

    /** Opens the system page where the person grants or revokes [source]. False when it could not open. */
    fun openSystemSettings(source: OnScreenSource): Boolean

    object None : OnScreenSources {
        override val supported: Boolean = false
        override fun permitted(source: OnScreenSource): Boolean = false
        override fun openSystemSettings(source: OnScreenSource): Boolean = false
    }
}

/** The opt-in (settings) and the permission (platform) of each source, in one place for the UI and the services. */
class SourceStatus(private val platform: OnScreenSources, private val session: SessionState) {
    /** Bumped when the person comes back from a system page, so the state is read again. */
    private var tick by mutableStateOf(0)

    val supported: Boolean get() = platform.supported

    fun refresh() {
        tick++
    }

    fun enabled(source: OnScreenSource): Boolean = enabled(session.settings, source)

    fun state(source: OnScreenSource): SourceState {
        tick // read, so a refresh recomposes whoever asked
        return when {
            !platform.supported || !enabled(source) -> SourceState.Off
            !platform.permitted(source) -> SourceState.PermissionMissing
            else -> SourceState.Ready
        }
    }

    fun openSystemSettings(source: OnScreenSource): Boolean = platform.openSystemSettings(source)

    companion object {
        fun enabled(settings: AppSettings, source: OnScreenSource): Boolean = when (source) {
            OnScreenSource.Overlay -> settings.overlayEnabled
            OnScreenSource.Assistant -> settings.assistantEnabled
            OnScreenSource.Notifications -> settings.notificationsEnabled
        }

        fun toggled(settings: AppSettings, source: OnScreenSource): AppSettings = when (source) {
            OnScreenSource.Overlay -> settings.copy(overlayEnabled = !settings.overlayEnabled)
            OnScreenSource.Assistant -> settings.copy(assistantEnabled = !settings.assistantEnabled)
            OnScreenSource.Notifications -> settings.copy(notificationsEnabled = !settings.notificationsEnabled)
        }

        /** The plain-English line under each source: what it reads, and that nothing leaves the device. */
        fun disclosure(source: OnScreenSource): String = when (source) {
            OnScreenSource.Overlay ->
                "Draws decrypted text over other apps, where the encrypted text is. It reads nothing by itself. " +
                    "Nothing leaves this device."
            OnScreenSource.Assistant ->
                "When you start the assistant, reads the text on the screen once, looks for encrypted messages and " +
                    "forgets the rest. Apps can refuse. Nothing leaves this device."
            OnScreenSource.Notifications ->
                "Reads the text of notifications from other apps to find encrypted messages, and keeps none of it. " +
                    "Nothing leaves this device."
        }

        /** What the person has to do on the system page, shown once the source is on. */
        fun setup(source: OnScreenSource): String = when (source) {
            OnScreenSource.Overlay ->
                "Allow BarCodeNcrypt under Display over other apps. The decoded text is then drawn over the app you " +
                    "are reading, hidden from screenshots. Tap outside it, or press Back, to close it."
            OnScreenSource.Assistant ->
                "Choose BarCodeNcrypt as the Digital assistant app. Start the assistant the way your phone does it " +
                    "and the encrypted messages on screen are decoded. Some apps and secure screens refuse to share " +
                    "their text with an assistant; then nothing is shown."
            OnScreenSource.Notifications ->
                "Allow notification access for BarCodeNcrypt, and allow it to post notifications. A message with no " +
                    "open limit is decoded into a private notification that says Encrypted message on the lock screen. " +
                    "A message with an open limit waits for you to tap it."
        }

        fun title(source: OnScreenSource): String = when (source) {
            OnScreenSource.Overlay -> "Display over other apps"
            OnScreenSource.Assistant -> "Digital assistant"
            OnScreenSource.Notifications -> "Notification access"
        }

        fun words(state: SourceState): String = when (state) {
            SourceState.Off -> "Off"
            SourceState.PermissionMissing -> "On, but the system permission is missing"
            SourceState.Ready -> "Ready"
        }
    }
}
