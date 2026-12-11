package com.hereliesaz.barcodencrypt

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.hereliesaz.barcodencrypt.acts.Locations
import com.hereliesaz.barcodencrypt.state.SessionState
import com.hereliesaz.barcodencrypt.text.TextResult
import com.hereliesaz.barcodencrypt.ui.TextScreen
import com.hereliesaz.barcodencrypt.ui.AppWords
import com.hereliesaz.barcodencrypt.ui.ComposeScreen
import com.hereliesaz.barcodencrypt.ui.ContactScreen
import com.hereliesaz.barcodencrypt.ui.ContactsScreen
import com.hereliesaz.barcodencrypt.ui.HomeScreen
import com.hereliesaz.barcodencrypt.ui.Ink
import com.hereliesaz.barcodencrypt.ui.OnboardingScreen
import com.hereliesaz.barcodencrypt.ui.OpenScreen
import com.hereliesaz.barcodencrypt.ui.SettingsScreen
import com.hereliesaz.barcodencrypt.ui.UnlockScreen
import com.hereliesaz.barcodencrypt.ui.UnreadableScreen
import com.hereliesaz.barcodencrypt.ui.WipedScreen
import com.hereliesaz.conveyance.Place
import com.hereliesaz.conveyance.compose.ConveyanceHost
import com.hereliesaz.conveyance.compose.ElementRegistry
import com.hereliesaz.conveyance.compose.Places

/**
 * Root of the shared UI. It draws whatever [model]'s Acts offer; there is no logic here beyond
 * choosing which screen the session is on.
 *
 * [reducedMotion] overrides the platform (and the person's own setting) when not null.
 * [registry] lets a test read the live element graph for Conscience.
 * [start] is the place the app opens on: Home, or Open or Compose when text was shared to it.
 */
@Composable
fun App(
    model: AppModel,
    reducedMotion: Boolean? = null,
    registry: ElementRegistry? = null,
    start: Place = Locations.Home,
) {
    // Only the first composition loads: a rotation must not put a lock back on (or take one off).
    LaunchedEffect(model) { if (model.session.phase == SessionState.Phase.Loading) model.session.load() }
    val reduced = reducedMotion ?: if (model.session.settings.reduceMotion) true else null
    val words = remember { AppWords() }
    ConveyanceHost(reducedMotion = reduced, registry = registry, words = words) {
        Box(Modifier.fillMaxSize().background(Ink.Black)) {
            when (model.session.phase) {
                SessionState.Phase.Loading -> Unit
                SessionState.Phase.Unreadable -> UnreadableScreen(model)
                SessionState.Phase.Wiped -> WipedScreen()
                SessionState.Phase.Onboarding -> OnboardingScreen(model)
                SessionState.Phase.Locked -> UnlockScreen(model)
                SessionState.Phase.Ready -> Places(start) { place -> PlaceContent(model, place) }
            }
            model.scanner.Surface()
        }
    }
}

@Composable
private fun PlaceContent(model: AppModel, place: Place) {
    val id = place.id.value
    when {
        id == Locations.HOME -> HomeScreen(model)
        id == Locations.OPEN -> OpenScreen(model)
        id == Locations.COMPOSE -> ComposeScreen(model)
        id == Locations.CONTACTS -> ContactsScreen(model)
        id == Locations.SETTINGS -> SettingsScreen(model)
        id.startsWith(Locations.CONTACT_PREFIX) -> ContactScreen(model, id.removePrefix(Locations.CONTACT_PREFIX))
    }
}

/**
 * The shared UI for the text-selection menu's screen: unlock first when the app is locked, then
 * [TextScreen]. [onResult] hears every outcome so the host can deliver the text and close.
 */
@Composable
fun TextApp(
    model: AppModel,
    reducedMotion: Boolean? = null,
    registry: ElementRegistry? = null,
    onResult: (TextResult) -> Unit = {},
) {
    LaunchedEffect(model) { model.text.prepare() }
    val result = model.text.result
    LaunchedEffect(result) { result?.let(onResult) }
    val reduced = reducedMotion ?: if (model.session.settings.reduceMotion) true else null
    val words = remember { AppWords() }
    ConveyanceHost(reducedMotion = reduced, registry = registry, words = words) {
        Box(Modifier.fillMaxSize().background(Ink.Black)) {
            when (model.session.phase) {
                SessionState.Phase.Loading -> Unit
                SessionState.Phase.Locked -> UnlockScreen(model)
                SessionState.Phase.Unreadable -> UnreadableScreen(model)
                SessionState.Phase.Wiped -> WipedScreen()
                SessionState.Phase.Onboarding, SessionState.Phase.Ready -> TextScreen(model)
            }
        }
    }
}

const val APP_NAME = "BarCodeNcrypt"
