package com.hereliesaz.barcodencrypt

/**
 * Which build is running: the name people see and the number the store orders builds by. The
 * Android shell fills it from its BuildConfig; the desktop app has no store number and says "dev".
 * [versionCode] is null when there is none.
 */
data class AppInfo(val versionName: String, val versionCode: Int? = null) {
    /** One line for the Settings screen, for example `BarCodeNcrypt 0.10.0 (17)`. */
    fun aboutLine(): String =
        if (versionCode == null) "$APP_NAME $versionName" else "$APP_NAME $versionName ($versionCode)"

    companion object {
        /** A build with no version of its own: the desktop app and tests. */
        val Dev = AppInfo("dev")
    }
}
