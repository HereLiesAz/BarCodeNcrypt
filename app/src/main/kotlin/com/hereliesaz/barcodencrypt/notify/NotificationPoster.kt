package com.hereliesaz.barcodencrypt.notify

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.hereliesaz.barcodencrypt.text.ShareActivity

/**
 * Posts BarCodeNcrypt's own notifications for a message found in another app's notification.
 *
 * Three kinds, each with a public version that says only "Encrypted message" so nothing readable
 * shows on a locked screen:
 * - decoded: the plaintext, private visibility, with a short timeout; it is also cancelled when the
 *   app locks, the screen goes off, or the app is left (see [forgetPlaintext]);
 * - tap to open: the message has an open limit and was not opened; the tap opens the app's Open screen
 *   with the token filled in, and the person presses Open;
 * - locked: the app is locked; the tap opens the same screen, behind the unlock.
 */
class NotificationPoster(context: Context) {
    private val app = context.applicationContext
    private val manager = NotificationManagerCompat.from(app)

    /** Notification ids that currently hold plaintext. In memory only: a restart loses it, so they also time out. */
    private val plaintext = HashSet<Int>()

    init {
        val channel = NotificationChannel(CHANNEL, "Decoded messages", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "Messages found in other apps' notifications. The text is hidden on the lock screen."
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    @SuppressLint("MissingPermission") // Checked: nothing is posted unless notifications are allowed.
    private fun post(id: Int, notification: Notification) {
        if (manager.areNotificationsEnabled()) manager.notify(TAG, id, notification)
    }

    private fun publicVersion(): Notification = NotificationCompat.Builder(app, CHANNEL)
        .setSmallIcon(android.R.drawable.ic_dialog_info)
        .setContentTitle("Encrypted message")
        .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        .build()

    private fun openIntent(token: String, id: Int): PendingIntent = PendingIntent.getActivity(
        app, id,
        Intent(app, ShareActivity::class.java)
            .setAction(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, token),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun base(title: String, text: String, id: Int, token: String?): NotificationCompat.Builder =
        NotificationCompat.Builder(app, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(text)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion())
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .also { b -> if (token != null) b.setContentIntent(openIntent(token, id)) }

    fun decoded(slot: String, from: String, text: String) {
        val id = idOf(slot)
        val n = base(if (from.isEmpty()) "Decoded message" else "From $from", text, id, null)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setTimeoutAfter(PLAINTEXT_TIMEOUT_MS)
            .build()
        synchronized(plaintext) { plaintext += id }
        post(id, n)
    }

    fun tapToOpen(slot: String, token: String) {
        val id = idOf(slot)
        post(id, base("Encrypted message", "Tap to open. It can only be opened a limited number of times.", id, token).build())
    }

    fun locked(slot: String, token: String) {
        val id = idOf(slot)
        post(id, base("Encrypted message", "BarCodeNcrypt is locked. Tap to unlock and read it.", id, token).build())
    }

    /** Takes down every notification of ours that holds plaintext. */
    fun forgetPlaintext() {
        val ids = synchronized(plaintext) { plaintext.toList().also { plaintext.clear() } }
        ids.forEach { manager.cancel(TAG, it) }
    }

    private fun idOf(slot: String): Int = slot.hashCode()

    private companion object {
        const val CHANNEL = "decoded"
        const val TAG = "bce"
        const val PLAINTEXT_TIMEOUT_MS = 2 * 60 * 1000L
    }
}
