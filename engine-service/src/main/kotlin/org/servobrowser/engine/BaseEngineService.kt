package org.servobrowser.engine

import android.app.Service
import android.content.Intent
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Process
import android.os.RemoteCallbackList
import android.view.Choreographer
import android.view.Surface
import org.servobrowser.api.IBrowserEngineCallback
import org.servobrowser.api.IBrowserEngineService
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

abstract class BaseEngineService : Service() {
    protected abstract val temporaryStorage: Boolean
    protected abstract fun resolveConfigDir(): File

    private val callbacks = RemoteCallbackList<IBrowserEngineCallback>()
    private lateinit var engineThread: HandlerThread
    private lateinit var engineHandler: Handler
    private var choreographer: Choreographer? = null
    private lateinit var configDir: File

    private val initialized = AtomicBoolean(false)
    private val wakeupQueued = AtomicBoolean(false)
    private val vsyncQueued = AtomicBoolean(false)

    private val wakeupRunnable = Runnable {
        wakeupQueued.set(false)
        NativeServoEngine.nativePerformUpdates()
    }

    private val vsyncFrameCallback = Choreographer.FrameCallback {
        vsyncQueued.set(false)
        NativeServoEngine.nativeOnVsync()
    }

    private val nativeCallbacks = object : NativeServoEngine.Callbacks {
        override fun onWakeup() {
            if (wakeupQueued.compareAndSet(false, true)) {
                engineHandler.post(wakeupRunnable)
            }
        }

        override fun onRequestVsync() {
            if (vsyncQueued.compareAndSet(false, true)) {
                engineHandler.post {
                    val ch = choreographer
                    if (ch != null) {
                        ch.postFrameCallback(vsyncFrameCallback)
                    } else {
                        vsyncQueued.set(false)
                        NativeServoEngine.nativeOnVsync()
                    }
                }
            }
        }

        override fun onUrlChanged(tabId: Long, url: String) =
            dispatchCallback { it.onUrlChanged(tabId, url) }

        override fun onTitleChanged(tabId: Long, title: String) =
            dispatchCallback { it.onTitleChanged(tabId, title) }

        override fun onLoadStatusChanged(tabId: Long, statusCode: Int) =
            dispatchCallback { it.onLoadStatusChanged(tabId, statusCode) }

        override fun onHistoryChanged(tabId: Long, canGoBack: Boolean, canGoForward: Boolean) =
            dispatchCallback { it.onHistoryChanged(tabId, canGoBack, canGoForward) }

        override fun onFullscreenChanged(tabId: Long, isFullscreen: Boolean) =
            dispatchCallback { it.onFullscreenChanged(tabId, isFullscreen) }

        override fun onImeChanged(tabId: Long, show: Boolean, text: String, multiline: Boolean) =
            dispatchCallback { it.onImeChanged(tabId, show, text, multiline) }

        override fun onBlockedRequest(tabId: Long, url: String, isWebSocket: Boolean) =
            dispatchCallback { it.onBlockedRequest(tabId, url, isWebSocket) }

        override fun onNewTabRequested(sourceTabId: Long, url: String) =
            dispatchCallback { it.onNewTabRequested(sourceTabId, url) }

        override fun onCrashed(tabId: Long, reason: String) =
            dispatchCallback { it.onEngineCrashed(tabId, reason) }
    }

    private val binder = object : IBrowserEngineService.Stub() {
        override fun registerCallback(callback: IBrowserEngineCallback?) {
            if (callback != null) callbacks.register(callback)
        }

        override fun unregisterCallback(callback: IBrowserEngineCallback?) {
            if (callback != null) callbacks.unregister(callback)
        }

        override fun initEngine(isDevBuild: Boolean, adblockEnabled: Boolean): Boolean {
            return runSyncOnEngineThread(15_000L, false) {
                if (!initialized.get()) {
                    val filtersDir = FilterAssetExtractor.ensureExtracted(applicationContext)
                    NativeServoEngine.nativeInit(
                        configDir.absolutePath,
                        temporaryStorage,
                        isDevBuild,
                        filtersDir.absolutePath,
                        nativeCallbacks,
                    )
                    NativeServoEngine.nativeSetAdblockEnabled(adblockEnabled)
                    initialized.set(true)
                }
                true
            }
        }

        override fun attachSurface(
            surface: Surface?,
            width: Int,
            height: Int,
            dpiScale: Float,
        ): Boolean {
            if (surface == null) return false
            return runSyncOnEngineThread(5_000L, false) {
                try {
                    NativeServoEngine.nativeAttachSurface(surface, width, height, dpiScale)
                } finally {
                    surface.release()
                }
            }
        }

        override fun detachSurface() {
            // Block until take_window() and ANativeWindow_release() complete so SurfaceFlinger
            // never reclaims a BufferQueue mid-swap.
            runSyncOnEngineThread(3_000L, Unit) {
                choreographer?.removeFrameCallback(vsyncFrameCallback)
                vsyncQueued.set(false)
                NativeServoEngine.nativeDetachSurface()
            }
        }

        override fun resizeSurface(width: Int, height: Int, dpiScale: Float) {
            engineHandler.post { NativeServoEngine.nativeResize(width, height, dpiScale) }
        }

        override fun createTab(tabId: Long, initialUrl: String?) {
            engineHandler.post {
                NativeServoEngine.nativeCreateTab(tabId, initialUrl ?: "about:blank")
            }
        }

        override fun destroyTab(tabId: Long) {
            engineHandler.post { NativeServoEngine.nativeDestroyTab(tabId) }
        }

        override fun setActiveTab(tabId: Long) {
            engineHandler.post { NativeServoEngine.nativeSetActiveTab(tabId) }
        }

        override fun loadUrl(tabId: Long, url: String?) {
            if (!url.isNullOrBlank()) {
                engineHandler.post { NativeServoEngine.nativeLoadUrl(tabId, url) }
            }
        }

        override fun reload(tabId: Long) {
            engineHandler.post { NativeServoEngine.nativeReload(tabId) }
        }

        override fun stop(tabId: Long) {
            engineHandler.post { NativeServoEngine.nativeStop(tabId) }
        }

        override fun goBack(tabId: Long) {
            engineHandler.post { NativeServoEngine.nativeGoBack(tabId) }
        }

        override fun goForward(tabId: Long) {
            engineHandler.post { NativeServoEngine.nativeGoForward(tabId) }
        }

        override fun setTheme(isDark: Boolean) {
            engineHandler.post { NativeServoEngine.nativeSetTheme(isDark) }
        }

        override fun exitFullscreen(tabId: Long) {
            engineHandler.post { NativeServoEngine.nativeExitFullscreen(tabId) }
        }

        override fun setAdblockEnabled(enabled: Boolean) {
            engineHandler.post { NativeServoEngine.nativeSetAdblockEnabled(enabled) }
        }

        override fun setSiteAdblockAllowed(host: String?, allowed: Boolean) {
            if (!host.isNullOrBlank()) {
                engineHandler.post { NativeServoEngine.nativeSetSiteAdblockAllowed(host, allowed) }
            }
        }

        override fun onTouch(action: Int, pointerId: Int, x: Float, y: Float) {
            engineHandler.post { NativeServoEngine.nativeOnTouch(action, pointerId, x, y) }
        }

        override fun onScroll(dx: Float, dy: Float, x: Float, y: Float) {
            engineHandler.post { NativeServoEngine.nativeOnScroll(dx, dy, x, y) }
        }

        override fun onPinchZoom(delta: Float, cx: Float, cy: Float) {
            engineHandler.post { NativeServoEngine.nativeOnPinchZoom(delta, cx, cy) }
        }

        override fun onImeCommit(text: String?) {
            if (text != null) {
                engineHandler.post { NativeServoEngine.nativeOnImeCommit(text) }
            }
        }

        override fun onImeCompose(text: String?) {
            if (text != null) {
                engineHandler.post { NativeServoEngine.nativeOnImeCompose(text) }
            }
        }

        override fun onImeDismiss() {
            engineHandler.post { NativeServoEngine.nativeOnImeDismiss() }
        }

        override fun onKey(keyCode: Int, unicodeChar: Int, isDown: Boolean) {
            engineHandler.post { NativeServoEngine.nativeOnKey(keyCode, unicodeChar, isDown) }
        }

        override fun getDiagnosticsJson(): String {
            return runSyncOnEngineThread(2_000L, "{}") {
                NativeServoEngine.nativeGetDiagnosticsJson()
            }
        }

        override fun getEngineVariant(): String {
            return runSyncOnEngineThread(2_000L, "unknown") {
                NativeServoEngine.nativeEngineVariant()
            }
        }

        override fun getProcessPid(): Int = Process.myPid()

        override fun getConfigDirPath(): String = configDir.absolutePath

        override fun shutdownAndWipe() {
            runSyncOnEngineThread(3_000L, Unit) {
                choreographer?.removeFrameCallback(vsyncFrameCallback)
                vsyncQueued.set(false)
                NativeServoEngine.nativeDetachSurface()
                if (temporaryStorage && configDir.exists()) {
                    configDir.deleteRecursively()
                }
            }
            engineHandler.postDelayed({
                if (temporaryStorage) {
                    configDir.deleteRecursively()
                    Process.killProcess(Process.myPid())
                }
            }, 50L)
        }
    }

    override fun onCreate() {
        super.onCreate()
        configDir = resolveConfigDir()
        engineThread = HandlerThread(
            if (temporaryStorage) "ServoPrivateLoop" else "ServoNormalLoop",
            Process.THREAD_PRIORITY_DISPLAY,
        ).apply { start() }
        engineHandler = Handler(engineThread.looper)

        val latch = CountDownLatch(1)
        engineHandler.post {
            choreographer = Choreographer.getInstance()
            latch.countDown()
        }
        latch.await(2, TimeUnit.SECONDS)
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onDestroy() {
        runSyncOnEngineThread(2_000L, Unit) {
            choreographer?.removeFrameCallback(vsyncFrameCallback)
            NativeServoEngine.nativeDetachSurface()
            if (temporaryStorage && configDir.exists()) {
                configDir.deleteRecursively()
            }
        }
        callbacks.kill()
        engineThread.quitSafely()
        super.onDestroy()
    }

    private fun <T> runSyncOnEngineThread(timeoutMs: Long, fallback: T, block: () -> T): T {
        if (Thread.currentThread() === engineThread) {
            return block()
        }
        val latch = CountDownLatch(1)
        var result: T = fallback
        engineHandler.post {
            try {
                result = block()
            } finally {
                latch.countDown()
            }
        }
        latch.await(timeoutMs, TimeUnit.MILLISECONDS)
        return result
    }

    private inline fun dispatchCallback(call: (IBrowserEngineCallback) -> Unit) {
        synchronized(callbacks) {
            val count = callbacks.beginBroadcast()
            try {
                for (i in 0 until count) {
                    try {
                        call(callbacks.getBroadcastItem(i))
                    } catch (_: Exception) {
                    }
                }
            } finally {
                callbacks.finishBroadcast()
            }
        }
    }
}
