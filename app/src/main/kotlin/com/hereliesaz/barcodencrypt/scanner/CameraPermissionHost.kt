package com.hereliesaz.barcodencrypt.scanner

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CompletableDeferred

/** Whatever can answer questions about the camera permission and ask for it. */
interface CameraPermissionHost {
    fun isGranted(): Boolean

    /** The system wants the person told why the camera is needed before it asks again. */
    fun shouldExplain(): Boolean

    /** Shows the system prompt. Null when the window went away before an answer came back. */
    suspend fun request(): Boolean?

    /** Called when the host is going away. A request in flight ends with no answer. */
    fun release()
}

/**
 * The host for an activity. The launcher is registered when this is constructed, which must be
 * before the activity is started (a field initializer or `onCreate` is fine).
 */
class ActivityCameraPermissionHost(private val activity: ComponentActivity) : CameraPermissionHost {
    private var pending: CompletableDeferred<Boolean?>? = null

    private val launcher = activity.registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        pending?.complete(granted)
    }

    override fun isGranted(): Boolean =
        ContextCompat.checkSelfPermission(activity, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    override fun shouldExplain(): Boolean =
        ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.CAMERA)

    override suspend fun request(): Boolean? {
        if (isGranted()) return true
        pending?.complete(null)
        val answer = CompletableDeferred<Boolean?>()
        pending = answer
        try {
            launcher.launch(Manifest.permission.CAMERA)
            return answer.await()
        } finally {
            if (pending === answer) pending = null
        }
    }

    override fun release() {
        pending?.complete(null)
        pending = null
    }
}
