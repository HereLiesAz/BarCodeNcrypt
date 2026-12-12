package com.hereliesaz.barcodencrypt

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import com.hereliesaz.barcodencrypt.crypto.Argon2Params
import com.hereliesaz.barcodencrypt.crypto.JvmCryptoProvider
import com.hereliesaz.barcodencrypt.crypto.PasswordLock
import com.hereliesaz.barcodencrypt.crypto.SecureChannel
import com.hereliesaz.barcodencrypt.data.DataLayer
import com.hereliesaz.barcodencrypt.data.UnavailableStorage
import com.hereliesaz.barcodencrypt.data.createAndroidDataLayer
import com.hereliesaz.barcodencrypt.data.wipeAndroidData
import com.hereliesaz.barcodencrypt.overlay.AndroidSources
import com.hereliesaz.barcodencrypt.overlay.OverlayHost
import com.hereliesaz.barcodencrypt.overlay.OverlayPresenter
import com.hereliesaz.barcodencrypt.ports.InMemoryContactBook
import com.hereliesaz.barcodencrypt.ports.InMemoryLockStore
import com.hereliesaz.barcodencrypt.ports.InMemorySettingsStore
import com.hereliesaz.barcodencrypt.ports.MonotonicClock
import com.hereliesaz.barcodencrypt.ports.StorageReset
import com.hereliesaz.barcodencrypt.scanner.CameraScanner
import com.hereliesaz.barcodencrypt.ui.ManualEntryScanner
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The composition root: everything is built here, by hand, once per process. There is no DI
 * framework. The model lives as long as the process, so rotating the screen keeps its state;
 * a new process starts at the lock screen with every key password forgotten.
 *
 * If the stored data cannot be opened (the Keystore key is gone, a file is damaged) the container
 * does not throw: it builds the model on empty stand-ins and starts it in its unreadable phase, so
 * the person sees an honest screen and can choose the deliberate reset instead of a crash loop.
 */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext
    private val crypto = JvmCryptoProvider()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** The real data layer; null when storage could not be opened. */
    val data: DataLayer? = try {
        createAndroidDataLayer(appContext, crypto)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        null
    }

    // Counts in deep sleep and ignores the wall clock, so the unlock window cannot be moved by
    // changing the date or by the device sleeping.
    private val clock = MonotonicClock { SystemClock.elapsedRealtime() }

    val scanner = CameraScanner(appContext, ManualEntryScanner())

    /** What Android says about the on-screen sources (overlay permission, assistant role, notification access). */
    val sources = AndroidSources(appContext)

    private val reset = StorageReset {
        withContext(Dispatchers.IO) {
            data?.close()
            wipeAndroidData(appContext)
        }
        // The process still holds the old database and key. Ending it makes the next launch a clean
        // first run; the screen says so in the meantime.
        Handler(Looper.getMainLooper()).postDelayed({ Process.killProcess(Process.myPid()) }, RESTART_DELAY_MS)
    }

    val model: AppModel = if (data != null) {
        AppModel(
            scope = scope,
            channel = SecureChannel(crypto, data.sessionStore, data.openedMessageStore, Argon2Params()),
            book = data.contactBook,
            lockStore = data.lockStore,
            settingsStore = data.settingsStore,
            lock = PasswordLock(crypto),
            scanner = scanner,
            clipboard = AndroidClipboard(appContext),
            reset = reset,
            clock = clock,
            info = AppInfo(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE),
            sources = sources,
        )
    } else {
        AppModel(
            scope = scope,
            channel = SecureChannel(crypto, UnavailableStorage, UnavailableStorage, Argon2Params()),
            book = InMemoryContactBook(),
            lockStore = InMemoryLockStore(),
            settingsStore = InMemorySettingsStore(),
            lock = PasswordLock(crypto),
            scanner = scanner,
            clipboard = AndroidClipboard(appContext),
            reset = reset,
            startupFault = true,
            clock = clock,
            info = AppInfo(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE),
            sources = sources,
        )
    }

    /** The "Display over other apps" window, and the choice of where decoded text is drawn. */
    val overlayHost: OverlayHost by lazy { OverlayHost(appContext, model) }
    val presenter: OverlayPresenter by lazy { OverlayPresenter(appContext, model, overlayHost) }

    init {
        // Opened messages past their expiry are dropped at start-up. A failure here is not fatal:
        // the session phase reports unreadable storage when it loads.
        if (data != null) {
            scope.launch(Dispatchers.IO) {
                try {
                    data.purgeExpired()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    // Reported by the session's own load.
                }
            }
        }
    }

    private companion object {
        const val RESTART_DELAY_MS = 1_500L
    }
}
