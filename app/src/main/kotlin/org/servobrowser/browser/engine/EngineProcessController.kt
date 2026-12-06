package org.servobrowser.browser.engine

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.RemoteException
import android.view.Surface
import org.servobrowser.api.EngineConnectionState
import org.servobrowser.api.IBrowserEngineCallback
import org.servobrowser.api.IBrowserEngineService
import org.servobrowser.api.SessionMode
import org.servobrowser.browser.BuildConfig
import org.servobrowser.engine.NormalEngineService
import org.servobrowser.engine.PrivateEngineService

interface EngineEventListener {
    fun onConnectionChanged(mode: SessionMode, state: EngineConnectionState)
    fun onUrlChanged(mode: SessionMode, tabId: Long, url: String)
    fun onTitleChanged(mode: SessionMode, tabId: Long, title: String)
    fun onLoadStatusChanged(mode: SessionMode, tabId: Long, statusCode: Int)
    fun onHistoryChanged(mode: SessionMode, tabId: Long, canGoBack: Boolean, canGoForward: Boolean)
    fun onFullscreenChanged(mode: SessionMode, tabId: Long, isFullscreen: Boolean)
    fun onImeChanged(mode: SessionMode, tabId: Long, show: Boolean, text: String, multiline: Boolean)
    fun onBlockedRequest(mode: SessionMode, tabId: Long, url: String, isWebSocket: Boolean)
    fun onNewTabRequested(mode: SessionMode, sourceTabId: Long, url: String)
    fun onEngineCrashed(mode: SessionMode, tabId: Long, reason: String)
}

class EngineProcessController(
    private val appContext: Context,
    private val listener: EngineEventListener,
) {
    private val mainHandler = Handler(Looper.getMainLooper())

    private class Channel(
        val mode: SessionMode,
        val serviceClass: Class<*>,
    ) {
        var service: IBrowserEngineService? = null
        var bound: Boolean = false
        var adblockEnabled: Boolean = true
        var isDarkTheme: Boolean = true
        var pid: Int = -1
        var variant: String = ""
        var configDir: String = ""
        val pendingActions = mutableListOf<(IBrowserEngineService) -> Unit>()
        var deathRecipient: IBinder.DeathRecipient? = null
        var rawBinder: IBinder? = null
        var connection: ServiceConnection? = null
        var lastCrashMs: Long = 0L
    }

    private val normalChannel = Channel(SessionMode.NORMAL, NormalEngineService::class.java)
    private val privateChannel = Channel(SessionMode.PRIVATE, PrivateEngineService::class.java)

    private var activeSurface: Surface? = null
    private var surfaceWidth: Int = 1
    private var surfaceHeight: Int = 1
    private var surfaceDpi: Float = 2.8125f
    private var activeSurfaceMode: SessionMode = SessionMode.NORMAL

    private fun channelFor(mode: SessionMode): Channel =
        if (mode == SessionMode.NORMAL) normalChannel else privateChannel

    fun ensureConnected(mode: SessionMode, adblockEnabled: Boolean, isDarkTheme: Boolean) {
        val ch = channelFor(mode)
        ch.adblockEnabled = adblockEnabled
        ch.isDarkTheme = isDarkTheme
        if (ch.bound) return

        listener.onConnectionChanged(mode, EngineConnectionState.Connecting)
        val callback = buildAidlCallback(mode)
        val conn = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                if (binder == null) return
                val svc = IBrowserEngineService.Stub.asInterface(binder)
                val death = IBinder.DeathRecipient {
                    mainHandler.post {
                        handleProcessDeath(ch, "Engine process terminated unexpectedly")
                    }
                }
                runCatching { binder.linkToDeath(death, 0) }
                ch.rawBinder = binder
                ch.deathRecipient = death
                ch.service = svc

                runCatching {
                    svc.registerCallback(callback)
                    svc.initEngine(BuildConfig.IS_DEV_BUILD, ch.adblockEnabled)
                    svc.setTheme(ch.isDarkTheme)
                    ch.pid = svc.processPid
                    ch.variant = svc.engineVariant
                    ch.configDir = svc.configDirPath
                }

                listener.onConnectionChanged(
                    mode,
                    EngineConnectionState.Connected(ch.pid, ch.variant, ch.configDir),
                )

                val surface = activeSurface
                if (activeSurfaceMode == mode && surface != null && surface.isValid) {
                    runCatching {
                        svc.attachSurface(surface, surfaceWidth, surfaceHeight, surfaceDpi)
                    }
                }

                val queued = ch.pendingActions.toList()
                ch.pendingActions.clear()
                queued.forEach { action ->
                    runCatching { action(svc) }
                }
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                handleProcessDeath(ch, "Service disconnected")
            }
        }
        ch.connection = conn
        ch.bound = appContext.bindService(
            Intent(appContext, ch.serviceClass),
            conn,
            Context.BIND_AUTO_CREATE or Context.BIND_IMPORTANT,
        )
    }

    private fun handleProcessDeath(ch: Channel, reason: String) {
        if (ch.service == null && !ch.bound) return
        val now = System.currentTimeMillis()
        if (now - ch.lastCrashMs < 500L) return
        ch.lastCrashMs = now

        val binder = ch.rawBinder
        val death = ch.deathRecipient
        if (binder != null && death != null) {
            runCatching { binder.unlinkToDeath(death, 0) }
        }
        ch.rawBinder = null
        ch.deathRecipient = null
        ch.service = null
        ch.pid = -1
        if (ch.bound) {
            ch.connection?.let { runCatching { appContext.unbindService(it) } }
            ch.bound = false
        }
        listener.onConnectionChanged(ch.mode, EngineConnectionState.Crashed(reason))
        listener.onEngineCrashed(ch.mode, -1L, reason)
    }

    fun attachSurface(mode: SessionMode, surface: Surface, width: Int, height: Int, dpi: Float) {
        val prevMode = activeSurfaceMode
        if (prevMode != mode) {
            runCatching { channelFor(prevMode).service?.detachSurface() }
        }
        activeSurfaceMode = mode
        activeSurface = surface
        surfaceWidth = width.coerceAtLeast(1)
        surfaceHeight = height.coerceAtLeast(1)
        surfaceDpi = dpi.coerceAtLeast(0.5f)
        withService(mode) { svc ->
            if (surface.isValid) {
                svc.attachSurface(surface, surfaceWidth, surfaceHeight, surfaceDpi)
            }
        }
    }

    fun resizeSurface(mode: SessionMode, width: Int, height: Int, dpi: Float) {
        surfaceWidth = width.coerceAtLeast(1)
        surfaceHeight = height.coerceAtLeast(1)
        surfaceDpi = dpi.coerceAtLeast(0.5f)
        if (activeSurfaceMode == mode) {
            channelFor(mode).service?.let { svc ->
                runCatching { svc.resizeSurface(surfaceWidth, surfaceHeight, surfaceDpi) }
            }
        }
    }

    fun detachSurface() {
        val surface = activeSurface
        activeSurface = null
        runCatching { channelFor(activeSurfaceMode).service?.detachSurface() }
        // Do not release Compose's own SurfaceView Surface; AndroidExternalSurface owns it.
        if (surface != null) {
            // Surface ownership remains with SurfaceHolder in UI process.
        }
    }

    fun switchActiveMode(newMode: SessionMode) {
        if (activeSurfaceMode == newMode) return
        val oldMode = activeSurfaceMode
        runCatching { channelFor(oldMode).service?.detachSurface() }
        activeSurfaceMode = newMode
        val surface = activeSurface
        if (surface != null && surface.isValid) {
            withService(newMode) { svc ->
                svc.attachSurface(surface, surfaceWidth, surfaceHeight, surfaceDpi)
            }
        }
    }

    fun createTab(mode: SessionMode, tabId: Long, initialUrl: String) {
        withService(mode) { it.createTab(tabId, initialUrl) }
    }

    fun destroyTab(mode: SessionMode, tabId: Long) {
        channelFor(mode).service?.let { runCatching { it.destroyTab(tabId) } }
    }

    fun setActiveTab(mode: SessionMode, tabId: Long) {
        withService(mode) { it.setActiveTab(tabId) }
    }

    fun loadUrl(mode: SessionMode, tabId: Long, url: String) {
        withService(mode) { it.loadUrl(tabId, url) }
    }

    fun reload(mode: SessionMode, tabId: Long) {
        withService(mode) { it.reload(tabId) }
    }

    fun stop(mode: SessionMode, tabId: Long) {
        channelFor(mode).service?.let { runCatching { it.stop(tabId) } }
    }

    fun goBack(mode: SessionMode, tabId: Long) {
        channelFor(mode).service?.let { runCatching { it.goBack(tabId) } }
    }

    fun goForward(mode: SessionMode, tabId: Long) {
        channelFor(mode).service?.let { runCatching { it.goForward(tabId) } }
    }

    fun setTheme(isDark: Boolean) {
        normalChannel.isDarkTheme = isDark
        privateChannel.isDarkTheme = isDark
        normalChannel.service?.let { runCatching { it.setTheme(isDark) } }
        privateChannel.service?.let { runCatching { it.setTheme(isDark) } }
    }

    fun exitFullscreen(mode: SessionMode, tabId: Long) {
        channelFor(mode).service?.let { runCatching { it.exitFullscreen(tabId) } }
    }

    fun setAdblockEnabled(enabled: Boolean) {
        normalChannel.adblockEnabled = enabled
        privateChannel.adblockEnabled = enabled
        normalChannel.service?.let { runCatching { it.setAdblockEnabled(enabled) } }
        privateChannel.service?.let { runCatching { it.setAdblockEnabled(enabled) } }
    }

    fun setSiteAdblockAllowed(mode: SessionMode, host: String, allowed: Boolean) {
        channelFor(mode).service?.let { runCatching { it.setSiteAdblockAllowed(host, allowed) } }
    }

    fun onTouch(mode: SessionMode, action: Int, pointerId: Int, x: Float, y: Float) {
        channelFor(mode).service?.let { runCatching { it.onTouch(action, pointerId, x, y) } }
    }

    fun onScroll(mode: SessionMode, dx: Float, dy: Float, x: Float, y: Float) {
        channelFor(mode).service?.let { runCatching { it.onScroll(dx, dy, x, y) } }
    }

    fun onPinchZoom(mode: SessionMode, delta: Float, cx: Float, cy: Float) {
        channelFor(mode).service?.let { runCatching { it.onPinchZoom(delta, cx, cy) } }
    }

    fun onImeCommit(mode: SessionMode, text: String) {
        channelFor(mode).service?.let { runCatching { it.onImeCommit(text) } }
    }

    fun onImeCompose(mode: SessionMode, text: String) {
        channelFor(mode).service?.let { runCatching { it.onImeCompose(text) } }
    }

    fun onImeDismiss(mode: SessionMode) {
        channelFor(mode).service?.let { runCatching { it.onImeDismiss() } }
    }

    fun onKey(mode: SessionMode, keyCode: Int, unicodeChar: Int, isDown: Boolean) {
        channelFor(mode).service?.let { runCatching { it.onKey(keyCode, unicodeChar, isDown) } }
    }

    fun shutdownPrivateSession(): String {
        val dir = privateChannel.configDir
        val svc = privateChannel.service
        val binder = privateChannel.rawBinder
        val death = privateChannel.deathRecipient
        if (binder != null && death != null) {
            runCatching { binder.unlinkToDeath(death, 0) }
        }
        privateChannel.rawBinder = null
        privateChannel.deathRecipient = null
        privateChannel.pendingActions.clear()
        privateChannel.service = null
        privateChannel.pid = -1
        if (svc != null) {
            runCatching { svc.shutdownAndWipe() }
        }
        if (privateChannel.bound) {
            privateChannel.connection?.let { runCatching { appContext.unbindService(it) } }
            privateChannel.bound = false
        }
        listener.onConnectionChanged(SessionMode.PRIVATE, EngineConnectionState.Disconnected)
        return dir
    }

    fun getDiagnosticsJson(mode: SessionMode): String {
        val svc = channelFor(mode).service ?: return "{}"
        return try {
            svc.diagnosticsJson ?: "{}"
        } catch (_: RemoteException) {
            "{}"
        }
    }

    fun normalPid(): Int = normalChannel.pid
    fun privatePid(): Int = privateChannel.pid
    fun privateConfigDir(): String = privateChannel.configDir
    fun engineVariant(): String = normalChannel.variant.ifBlank { privateChannel.variant }

    private fun withService(mode: SessionMode, block: (IBrowserEngineService) -> Unit) {
        val ch = channelFor(mode)
        val svc = ch.service
        if (svc != null) {
            runCatching { block(svc) }
        } else {
            ch.pendingActions.add(block)
        }
    }

    private fun buildAidlCallback(mode: SessionMode): IBrowserEngineCallback.Stub {
        return object : IBrowserEngineCallback.Stub() {
            override fun onUrlChanged(tabId: Long, url: String?) {
                mainHandler.post { listener.onUrlChanged(mode, tabId, url.orEmpty()) }
            }

            override fun onTitleChanged(tabId: Long, title: String?) {
                mainHandler.post { listener.onTitleChanged(mode, tabId, title.orEmpty()) }
            }

            override fun onLoadStatusChanged(tabId: Long, statusCode: Int) {
                mainHandler.post { listener.onLoadStatusChanged(mode, tabId, statusCode) }
            }

            override fun onHistoryChanged(tabId: Long, canGoBack: Boolean, canGoForward: Boolean) {
                mainHandler.post { listener.onHistoryChanged(mode, tabId, canGoBack, canGoForward) }
            }

            override fun onFullscreenChanged(tabId: Long, isFullscreen: Boolean) {
                mainHandler.post { listener.onFullscreenChanged(mode, tabId, isFullscreen) }
            }

            override fun onImeChanged(tabId: Long, show: Boolean, text: String?, multiline: Boolean) {
                mainHandler.post { listener.onImeChanged(mode, tabId, show, text.orEmpty(), multiline) }
            }

            override fun onBlockedRequest(tabId: Long, url: String?, isWebSocket: Boolean) {
                mainHandler.post { listener.onBlockedRequest(mode, tabId, url.orEmpty(), isWebSocket) }
            }

            override fun onNewTabRequested(sourceTabId: Long, url: String?) {
                mainHandler.post { listener.onNewTabRequested(mode, sourceTabId, url.orEmpty()) }
            }

            override fun onEngineCrashed(tabId: Long, reason: String?) {
                mainHandler.post { listener.onEngineCrashed(mode, tabId, reason.orEmpty()) }
            }
        }
    }
}
