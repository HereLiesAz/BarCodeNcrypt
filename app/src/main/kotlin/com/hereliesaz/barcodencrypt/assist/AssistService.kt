package com.hereliesaz.barcodencrypt.assist

import android.app.assist.AssistContent
import android.app.assist.AssistStructure
import android.os.Bundle
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import com.hereliesaz.barcodencrypt.BarcodeApplication
import com.hereliesaz.barcodencrypt.overlay.AssistReader
import com.hereliesaz.barcodencrypt.overlay.OnScreenSource

/**
 * The digital-assistant entry. It exists only so the person can choose BarCodeNcrypt as their
 * "Digital assistant app": the system then hands the text of the screen to [AssistSession] when
 * they start the assistant. No audio, no microphone, no network, no recognition service.
 */
class AssistService : VoiceInteractionService()

/** Creates one [AssistSession] per time the assistant is started. */
class AssistSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession = AssistSession(this)
}

/**
 * Receives the screen's structure once, reads the text out of it, finds the tokens, and passes
 * them to the overlay. It draws nothing of its own: the session window stays empty, and the
 * decoded text is shown by the overlay window or the transparent activity (see `OverlayPresenter`).
 *
 * Nothing happens unless the person has turned the assistant source on in Settings. Apps can keep
 * their screen out of assist (secure windows, their own handling of assist data); then the
 * structure holds nothing to read, and nothing is shown.
 */
class AssistSession(private val service: VoiceInteractionSessionService) : VoiceInteractionSession(service) {
    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onHandleAssist(data: Bundle?, structure: AssistStructure?, content: AssistContent?) {
        val container = (service.application as BarcodeApplication).container
        val model = container.model
        try {
            if (structure == null || !model.sourceStatus.enabled(OnScreenSource.Assistant)) return
            val nodes = AssistReader.read(structure)
            container.presenter.present(nodes) { intent -> startAssistantActivity(intent) }
        } finally {
            hide()
        }
    }
}
