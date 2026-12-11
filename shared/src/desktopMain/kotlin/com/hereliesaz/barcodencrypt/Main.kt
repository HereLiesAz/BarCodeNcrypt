package com.hereliesaz.barcodencrypt

import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application

/** Desktop entry point; this is what Compose Hot Reload attaches to (`./gradlew :shared:hotRunDesktop`). */
fun main() = application {
    Window(onCloseRequest = ::exitApplication, title = APP_NAME) { App() }
}
