package com.hereliesaz.barcodencrypt.scanner

import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.hereliesaz.barcodencrypt.ports.BarcodeScanner
import com.hereliesaz.barcodencrypt.ports.ScanResult
import com.hereliesaz.barcodencrypt.ui.ManualEntryScanner
import kotlinx.coroutines.CompletableDeferred

/** What the scanner is showing. Each state is drawn by [ScannerSurface]. */
internal sealed interface ScannerUi {
    data object Idle : ScannerUi

    /** The system wants the person told why before it asks again. */
    class Explain(val choice: CompletableDeferred<Choice>) : ScannerUi

    /** The camera is refused. Manual entry is on offer. */
    class Denied(val choice: CompletableDeferred<Choice>) : ScannerUi

    /** The preview, until [result] completes. Null means the person chose to type the value. */
    class Previewing(val result: CompletableDeferred<ScanResult?>) : ScannerUi

    enum class Choice { Allow, Manual, Cancel }
}

/**
 * The Android [BarcodeScanner]. [scan] suspends until there is one result, then the camera is gone.
 *
 * - The camera is bound to the lifecycle only while [Surface] shows the preview, and that exists
 *   only while [scan] is suspended in [ScannerUi.Previewing]. Finishing, cancelling the caller, or
 *   a failure removes the preview, which unbinds the camera and closes the analyzer.
 * - There is exactly one result per scan: the first accepted read completes it, and nothing can
 *   complete it again.
 * - The permission is asked through the activity's `RequestPermission` launcher, via [attach]. A
 *   refusal, or a camera that is not there, offers [fallback] (typing the value) rather than
 *   dead-ending.
 *
 * The decisions are in [ScanPlan] and [ScanDebounce], which have JVM tests.
 */
class CameraScanner(
    private val context: Context,
    private val fallback: ManualEntryScanner,
) : BarcodeScanner {
    private var ui by mutableStateOf<ScannerUi>(ScannerUi.Idle)
    private var host: CameraPermissionHost? = null

    // Which scan owns the screen. A scan that is cancelled by a newer one resumes after the newer
    // one has started, and must not clear what the newer one put up.
    private var scanCount = 0

    /** Called by the activity when it is created. */
    fun attach(permissions: CameraPermissionHost) {
        host?.takeIf { it !== permissions }?.release()
        host = permissions
    }

    /** Called by the activity when it is destroyed. Anything waiting on it ends as cancelled. */
    fun detach(permissions: CameraPermissionHost) {
        if (host === permissions) {
            permissions.release()
            host = null
        }
    }

    /** Ends whatever is on screen as cancelled, for when the app locks or leaves. */
    fun cancel() {
        when (val current = ui) {
            is ScannerUi.Explain -> current.choice.complete(ScannerUi.Choice.Cancel)
            is ScannerUi.Denied -> current.choice.complete(ScannerUi.Choice.Cancel)
            is ScannerUi.Previewing -> current.result.complete(ScanResult.Cancelled)
            ScannerUi.Idle -> Unit
        }
        fallback.cancel()
    }

    override suspend fun scan(): ScanResult {
        cancel() // a scan already on screen ends as cancelled
        val mine = ++scanCount
        val permissions = host ?: return ScanResult.Unavailable
        try {
            val hasCamera = context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
            var step = ScanPlan.beforeScan(hasCamera, permissions.isGranted(), permissions.shouldExplain())
            while (true) {
                when (step) {
                    PermissionStep.NoCamera -> return ScanResult.Unavailable
                    PermissionStep.Preview -> return preview()
                    PermissionStep.Explain -> when (choose(ScannerUi::Explain)) {
                        ScannerUi.Choice.Allow -> step = PermissionStep.Ask
                        ScannerUi.Choice.Manual -> return typed()
                        ScannerUi.Choice.Cancel -> return ScanResult.Cancelled
                    }
                    PermissionStep.Ask -> {
                        ui = ScannerUi.Idle
                        step = when (ScanPlan.afterAsk(permissions.request())) {
                            AfterAsk.Preview -> PermissionStep.Preview
                            AfterAsk.Interrupted -> return ScanResult.Cancelled
                            AfterAsk.Denied -> return denied()
                        }
                    }
                }
            }
        } finally {
            if (mine == scanCount) ui = ScannerUi.Idle
        }
    }

    private suspend fun preview(): ScanResult {
        val result = CompletableDeferred<ScanResult?>()
        ui = ScannerUi.Previewing(result)
        return result.await() ?: typed()
    }

    private suspend fun denied(): ScanResult = when (choose(ScannerUi::Denied)) {
        ScannerUi.Choice.Manual -> typed()
        // "Allow" is not on this screen; anything but typing ends the scan as refused.
        ScannerUi.Choice.Allow, ScannerUi.Choice.Cancel -> ScanResult.PermissionDenied
    }

    private suspend fun typed(): ScanResult {
        ui = ScannerUi.Idle
        return fallback.scan()
    }

    private suspend fun choose(show: (CompletableDeferred<ScannerUi.Choice>) -> ScannerUi): ScannerUi.Choice {
        val choice = CompletableDeferred<ScannerUi.Choice>()
        ui = show(choice)
        return choice.await()
    }

    @Composable
    override fun Surface() {
        ScannerSurface(
            ui = ui,
            onFinished = { result -> (ui as? ScannerUi.Previewing)?.result?.complete(result) },
        )
        fallback.Surface()
    }
}
