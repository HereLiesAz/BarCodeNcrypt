package com.hereliesaz.barcodencrypt.overlay

import android.Manifest
import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

/**
 * What Android says about the three sources, and the system pages that change it. Nothing here
 * reads any other app's content; it only asks the system whether a permission or role is held.
 */
class AndroidSources(context: Context) : OnScreenSources {
    private val app = context.applicationContext

    /** Set by the launcher activity: asks for the notification permission (Android 13 and later). */
    @Volatile
    var requestPostNotifications: (() -> Unit)? = null

    override val supported: Boolean = true

    override fun permitted(source: OnScreenSource): Boolean = when (source) {
        OnScreenSource.Overlay -> Settings.canDrawOverlays(app)
        OnScreenSource.Assistant -> isAssistant()
        // Reading notifications needs the listener grant; posting ours needs the notification permission.
        OnScreenSource.Notifications -> NotificationManagerCompat.getEnabledListenerPackages(app).contains(app.packageName) &&
            canPostNotifications()
    }

    override fun openSystemSettings(source: OnScreenSource): Boolean {
        val intent = when (source) {
            OnScreenSource.Overlay ->
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${app.packageName}"))
            OnScreenSource.Assistant -> Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)
            OnScreenSource.Notifications -> {
                if (!canPostNotifications()) {
                    // Two grants are needed. The permission to post comes first, from here; the
                    // listener page opens on the next press.
                    val ask = requestPostNotifications
                    if (ask != null) {
                        ask()
                        return true
                    }
                }
                Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
            }
        }
        return try {
            app.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (missing: ActivityNotFoundException) {
            false
        }
    }

    private fun canPostNotifications(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** True when BarCodeNcrypt is the person's chosen digital assistant. */
    private fun isAssistant(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val roles = app.getSystemService(RoleManager::class.java)
            if (roles != null && roles.isRoleAvailable(RoleManager.ROLE_ASSISTANT)) {
                return roles.isRoleHeld(RoleManager.ROLE_ASSISTANT)
            }
        }
        // Before Android 10 the choice is a secure setting; it holds the flattened component name.
        val chosen = Settings.Secure.getString(app.contentResolver, "voice_interaction_service")
        return ComponentName.unflattenFromString(chosen.orEmpty())?.packageName == app.packageName
    }
}
