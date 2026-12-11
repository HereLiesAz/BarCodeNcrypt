package com.hereliesaz.barcodencrypt

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier

/** Root of the shared UI. Phase 1 renders a placeholder; Acts replace it in phase 5. */
@Composable
fun App() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        BasicText(APP_NAME)
    }
}

const val APP_NAME = "BarCodeNcrypt"
