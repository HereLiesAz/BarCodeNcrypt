package com.hereliesaz.barcodencrypt.notify

import android.app.Notification
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.hereliesaz.barcodencrypt.BarcodeApplication
import com.hereliesaz.barcodencrypt.crypto.Envelope
import com.hereliesaz.barcodencrypt.overlay.Bounds
import com.hereliesaz.barcodencrypt.overlay.OnScreenSource
import com.hereliesaz.barcodencrypt.overlay.PanelBody
import com.hereliesaz.barcodencrypt.overlay.PlanStatus
import com.hereliesaz.barcodencrypt.overlay.ScreenNode
import com.hereliesaz.barcodencrypt.overlay.ScreenTokens
import com.hereliesaz.barcodencrypt.text.TextResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Notification access. Only when the person has turned this source on, it looks at the text of each
 * notification other apps post, and only for the token prefix. A message with no open limit is
 * decoded into a notification of BarCodeNcrypt's own (private, with a public version that says
 * "Encrypted message"); one with a limit gets a "Tap to open" notification and is not opened.
 *
 * The other app's text is read inside one call, turned into a plan, and dropped. It is not stored,
 * logged, or kept after the call. The other app's notification is left exactly as it was.
 */
class NotificationWatcher : NotificationListenerService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val one = Mutex()
    private val container get() = (application as BarcodeApplication).container
    private val poster by lazy { NotificationPoster(this) }
    private val planner by lazy { container.model.newPlanner() }
    private var unregister: (() -> Unit)? = null

    override fun onListenerConnected() {
        // Plaintext notifications go when the app locks, the screen goes off, or the app is left.
        unregister = container.model.onScrub { poster.forgetPlaintext() }
    }

    override fun onListenerDisconnected() {
        unregister?.invoke()
        unregister = null
        poster.forgetPlaintext()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName) return
        val model = container.model
        if (!model.sourceStatus.enabled(OnScreenSource.Notifications)) return
        val texts = textsOf(sbn.notification).distinct()
        if (texts.none { it.contains(Envelope.PREFIX) }) return
        val slot = sbn.key
        scope.launch { one.withLock { handle(slot, texts) } }
    }

    private suspend fun handle(slot: String, texts: List<String>) {
        val nodes = texts.mapIndexed { i, t -> ScreenNode(t, Bounds(0, i * 100, 0, i * 100)) }
        val plan = planner.plan(ScreenTokens.relevant(nodes))
        if (plan.status != PlanStatus.Ready) {
            // Locked or not set up: nothing was read or opened; say there is something to open.
            ScreenTokens.find(nodes).firstOrNull()?.let { poster.locked(slot, it.token) }
            return
        }
        val seen = HashSet<String>()
        for (panel in plan.panels) {
            if (!seen.add(panel.token)) continue
            val here = "$slot#${panel.id}"
            when (val body = panel.body) {
                is PanelBody.TapToOpen -> poster.tapToOpen(here, panel.token)
                is PanelBody.Result -> (body.result as? TextResult.Opened)?.let { poster.decoded(here, it.from, it.text) }
            }
        }
    }

    /** Every piece of text a notification carries, in one list. Not kept by anything. */
    private fun textsOf(n: Notification): List<String> {
        val e = n.extras
        val out = ArrayList<String>()
        for (key in listOf(Notification.EXTRA_TITLE, Notification.EXTRA_TEXT, Notification.EXTRA_BIG_TEXT, Notification.EXTRA_SUB_TEXT)) {
            e.getCharSequence(key)?.let { out += it.toString() }
        }
        e.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.forEach { out += it.toString() }
        @Suppress("DEPRECATION")
        e.getParcelableArray(Notification.EXTRA_MESSAGES)?.forEach { m ->
            (m as? Bundle)?.getCharSequence("text")?.let { out += it.toString() }
        }
        return out
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
