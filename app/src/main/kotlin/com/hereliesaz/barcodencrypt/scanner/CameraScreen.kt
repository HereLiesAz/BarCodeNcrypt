package com.hereliesaz.barcodencrypt.scanner

import android.os.SystemClock
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.hereliesaz.barcodencrypt.R
import com.hereliesaz.barcodencrypt.ports.ScanResult
import com.hereliesaz.barcodencrypt.ui.Ink
import com.hereliesaz.barcodencrypt.ui.Type
import java.util.concurrent.Executors
import com.google.mlkit.vision.barcode.BarcodeScanner as MlKitDetector

/** Draws the scanner's current state above the app. Nothing is composed when idle. */
@Composable
internal fun ScannerSurface(ui: ScannerUi, onFinished: (ScanResult?) -> Unit) {
    when (ui) {
        ScannerUi.Idle -> Unit
        is ScannerUi.Explain -> Prompt(
            title = stringResource(R.string.scan_rationale_title),
            body = stringResource(R.string.scan_rationale_body),
            actions = listOf(
                stringResource(R.string.scan_allow) to { ui.choice.complete(ScannerUi.Choice.Allow) },
                stringResource(R.string.scan_manual) to { ui.choice.complete(ScannerUi.Choice.Manual) },
                stringResource(R.string.scan_cancel) to { ui.choice.complete(ScannerUi.Choice.Cancel) },
            ),
        )
        is ScannerUi.Denied -> Prompt(
            title = stringResource(R.string.scan_denied_title),
            body = stringResource(R.string.scan_denied_body),
            actions = listOf(
                stringResource(R.string.scan_manual) to { ui.choice.complete(ScannerUi.Choice.Manual) },
                stringResource(R.string.scan_cancel) to { ui.choice.complete(ScannerUi.Choice.Cancel) },
            ),
        )
        is ScannerUi.Previewing -> CameraScreen(onFinished)
    }
}

@Composable
private fun Prompt(title: String, body: String, actions: List<Pair<String, () -> Any?>>) {
    Column(
        Modifier
            .fillMaxSize()
            .background(Ink.Black)
            // Takes every pointer event so nothing underneath is touched while the prompt is up.
            .pointerInput(Unit) {}
            .padding(24.dp),
    ) {
        BasicText(title, style = Type.Title, modifier = Modifier.semantics { heading() })
        Spacer(Modifier.height(16.dp))
        BasicText(body, style = Type.Body, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        Spacer(Modifier.height(24.dp))
        actions.forEach { (label, act) -> ScannerButton(label, onClick = { act() }) }
    }
}

@Composable
private fun ScannerButton(label: String, onClick: () -> Unit, stateText: String? = null) {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .heightIn(min = 56.dp)
            .border(1.dp, Ink.Line)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { stateText?.let { stateDescription = it } }
            .padding(16.dp),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(label, style = Type.Body)
    }
}

/**
 * The camera preview. Everything here is tied to this composable and to the lifecycle: the use
 * cases are bound to the lifecycle owner, and leaving the composition (the scan ended, was
 * cancelled, or failed) switches the torch off, clears the analyzer, unbinds the camera and
 * closes the detector.
 */
@Composable
private fun CameraScreen(onFinished: (ScanResult?) -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val finish by rememberUpdatedState(onFinished)
    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }
    var camera by remember { mutableStateOf<Camera?>(null) }
    var torchOn by remember { mutableStateOf(false) }
    val hint = stringResource(R.string.scan_hint)

    // The camera reopens with the torch off after the app has been away, so the switch must follow.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { torchOn = false }
    LaunchedEffect(camera, torchOn) { camera?.cameraControl?.enableTorch(torchOn) }

    DisposableEffect(lifecycleOwner) {
        val executor = Executors.newSingleThreadExecutor()
        val detector = BarcodeScanning.getClient(
            BarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_ALL_FORMATS).build(),
        )
        val analysis = ImageAnalysis.Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .build()
        analysis.setAnalyzer(
            executor,
            BarcodeFrameAnalyzer(detector, ScanDebounce()) { value -> finish(ScanResult.Scanned(value)) },
        )

        val providerFuture = ProcessCameraProvider.getInstance(context)
        var provider: ProcessCameraProvider? = null
        var disposed = false
        providerFuture.addListener(
            {
                if (!disposed) {
                    try {
                        val bound = providerFuture.get()
                        provider = bound
                        val preview = Preview.Builder().build()
                        preview.surfaceProvider = previewView.surfaceProvider
                        bound.unbindAll()
                        camera = bound.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                    } catch (failure: Exception) {
                        // No usable back camera, or it is in use: let the person type the value instead.
                        finish(null)
                    }
                }
            },
            ContextCompat.getMainExecutor(context),
        )

        onDispose {
            disposed = true
            runCatching { camera?.cameraControl?.enableTorch(false) }
            analysis.clearAnalyzer()
            provider?.unbindAll()
            camera = null
            detector.close()
            executor.shutdown()
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Ink.Black)
            .pointerInput(Unit) {},
    ) {
        AndroidView(
            factory = { previewView },
            modifier = Modifier.fillMaxSize().semantics { contentDescription = hint },
        )
        Column(
            Modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            BasicText(
                stringResource(R.string.scan_title),
                style = Type.Title,
                modifier = Modifier.semantics { heading() },
            )
            Column {
                if (camera?.cameraInfo?.hasFlashUnit() == true) {
                    ScannerButton(
                        label = stringResource(if (torchOn) R.string.scan_torch_off else R.string.scan_torch_on),
                        onClick = { torchOn = !torchOn },
                        stateText = stringResource(if (torchOn) R.string.scan_torch_state_on else R.string.scan_torch_state_off),
                    )
                }
                ScannerButton(stringResource(R.string.scan_manual), onClick = { finish(null) })
                ScannerButton(stringResource(R.string.scan_cancel), onClick = { finish(ScanResult.Cancelled) })
            }
        }
    }
}

/**
 * Reads each frame with the bundled ML Kit model. Every frame is closed exactly once, on every
 * path, so the camera never stalls on an unreleased image. [debounce] decides when reads become a
 * result; this class only feeds it.
 */
internal class BarcodeFrameAnalyzer(
    private val detector: MlKitDetector,
    private val debounce: ScanDebounce,
    private val onValue: (String) -> Unit,
) : ImageAnalysis.Analyzer {
    @androidx.annotation.OptIn(markerClass = [ExperimentalGetImage::class])
    override fun analyze(image: ImageProxy) {
        val media = image.image
        if (media == null || debounce.isFinished()) {
            image.close()
            return
        }
        try {
            val input = InputImage.fromMediaImage(media, image.imageInfo.rotationDegrees)
            detector.process(input)
                .addOnSuccessListener { codes ->
                    var accepted: String? = null
                    // A frame with no code ends the streak: reads must be consecutive.
                    if (codes.isEmpty()) debounce.offer(null, SystemClock.elapsedRealtime())
                    for (code in codes) {
                        accepted = debounce.offer(code.rawValue, SystemClock.elapsedRealtime())
                        if (accepted != null) break
                    }
                    accepted?.let(onValue)
                }
                .addOnCompleteListener { image.close() }
        } catch (failure: Exception) {
            image.close()
        }
    }
}
