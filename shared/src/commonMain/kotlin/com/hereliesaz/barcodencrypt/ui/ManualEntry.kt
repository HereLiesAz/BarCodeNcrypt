package com.hereliesaz.barcodencrypt.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.hereliesaz.barcodencrypt.acts.Ids
import com.hereliesaz.barcodencrypt.acts.ManualScanActs
import com.hereliesaz.barcodencrypt.ports.BarcodeScanner
import com.hereliesaz.barcodencrypt.ports.ScanResult
import com.hereliesaz.conveyance.Outcome
import com.hereliesaz.conveyance.Refusal
import kotlinx.coroutines.CompletableDeferred

/**
 * A scanner for platforms with no camera to hand: the value is typed or pasted. Desktop uses it;
 * it is also what stands in for a camera in tests.
 *
 * [scan] suspends until [submit] or [cancel]. A second [scan] while one is waiting ends the first
 * as cancelled.
 */
class ManualEntryScanner : BarcodeScanner {
    private var pending by mutableStateOf<CompletableDeferred<ScanResult>?>(null)

    var entry by mutableStateOf("")

    val isPrompting: Boolean get() = pending != null

    val acts = ManualScanActs(submit = { submit() }, cancel = { cancel() }, filled = { entry.isNotBlank() })

    override suspend fun scan(): ScanResult {
        pending?.complete(ScanResult.Cancelled)
        val waiting = CompletableDeferred<ScanResult>()
        entry = ""
        pending = waiting
        try {
            return waiting.await()
        } finally {
            if (pending === waiting) pending = null
        }
    }

    fun submit(): Outcome {
        val value = entry.trim()
        val waiting = pending ?: return Outcome.Failed(Refusal.Expired)
        if (value.isEmpty()) return Outcome.Failed(Refusal.Invalid)
        waiting.complete(ScanResult.Scanned(value))
        return Outcome.Done
    }

    fun cancel(): Outcome {
        pending?.complete(ScanResult.Cancelled)
        return Outcome.Done
    }

    @Composable
    override fun Surface() {
        if (isPrompting) ManualEntryPrompt(this)
    }
}

@Composable
private fun ManualEntryPrompt(scanner: ManualEntryScanner) {
    Column(
        Modifier
            .fillMaxSize()
            .background(Ink.Black)
            // Takes every pointer event so nothing underneath is touched while the prompt is up.
            .pointerInput(Unit) {}
            .padding(24.dp),
    ) {
        Field(
            id = Ids.ScanField,
            label = "Barcode value",
            value = scanner.entry,
            onValueChange = { scanner.entry = it },
            tag = "scan.field",
        )
        ActControl(scanner.acts.confirm, label = "Use value", tag = "scan.confirm")
        ActControl(scanner.acts.cancelScan, label = "Cancel", tag = "scan.cancel")
    }
}
