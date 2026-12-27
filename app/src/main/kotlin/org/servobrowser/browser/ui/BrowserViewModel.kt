package org.servobrowser.browser.ui

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import android.view.Surface
import android.widget.Toast
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.servobrowser.api.AddressResolver
import org.servobrowser.api.BookmarkEntry
import org.servobrowser.api.EngineConnectionState
import org.servobrowser.api.HistoryEntry
import org.servobrowser.api.LoadStage
import org.servobrowser.api.RefreshRateMode
import org.servobrowser.api.SearchEngine
import org.servobrowser.api.SessionMode
import org.servobrowser.api.TabRecord
import org.servobrowser.api.ThemeMode
import org.servobrowser.browser.BuildConfig
import org.servobrowser.browser.data.BrowserDatabase
import org.servobrowser.browser.data.BrowserPreferences
import org.servobrowser.browser.data.BrowserSettings
import org.servobrowser.browser.diagnostics.DevTelemetryState
import org.servobrowser.browser.diagnostics.DiagnosticsBridge
import org.servobrowser.browser.diagnostics.DiagnosticsFactory
import org.servobrowser.browser.engine.EngineEventListener
import org.servobrowser.browser.engine.EngineProcessController
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

enum class ActiveSheet {
    NONE,
    TABS,
    LIBRARY,
    SETTINGS,
    DEV_HUD,
}

data class BrowserUiState(
    val tabs: List<TabRecord> = emptyList(),
    val activeTabId: Long = -1L,
    val activeSessionMode: SessionMode = SessionMode.NORMAL,
    val normalEngineState: EngineConnectionState = EngineConnectionState.Disconnected,
    val privateEngineState: EngineConnectionState = EngineConnectionState.Disconnected,
    val settings: BrowserSettings = BrowserSettings(),
    val bookmarks: List<BookmarkEntry> = emptyList(),
    val history: List<HistoryEntry> = emptyList(),
    val activeSheet: ActiveSheet = ActiveSheet.NONE,
    val manualFullscreen: Boolean = false,
    val imeVisible: Boolean = false,
    val imeInitialText: String = "",
    val imeMultiline: Boolean = false,
    val siteAdblockAllowedHosts: Set<String> = emptySet(),
) {
    val activeTab: TabRecord?
        get() = tabs.firstOrNull { it.id == activeTabId }

    val isEffectiveFullscreen: Boolean
        get() = manualFullscreen || (activeTab?.isFullscreen == true)

    val normalTabs: List<TabRecord>
        get() = tabs.filter { it.sessionMode == SessionMode.NORMAL }

    val privateTabs: List<TabRecord>
        get() = tabs.filter { it.sessionMode == SessionMode.PRIVATE }
}

class BrowserViewModel(application: Application) : AndroidViewModel(application), EngineEventListener {
    private val database = BrowserDatabase(application)
    private val preferences = BrowserPreferences(application)
    val diagnostics: DiagnosticsBridge = DiagnosticsFactory.create()
    private val tabIdGenerator = AtomicLong(1L)
    private val openedPages = File(application.cacheDir, "opened")

    private val engineController = EngineProcessController(application.applicationContext, this)

    private val _uiState = MutableStateFlow(
        BrowserUiState(
            settings = preferences.load(),
            bookmarks = database.getBookmarks(),
            history = database.getHistory(),
        ),
    )
    val uiState: StateFlow<BrowserUiState> = _uiState.asStateFlow()
    val devTelemetry: StateFlow<DevTelemetryState> = diagnostics.state

    private var currentSystemDark: Boolean = true
    private var lastPrivateConfigDir: String = ""

    init {
        openedPages.deleteRecursively()
        val initialSettings = _uiState.value.settings
        val firstTabId = tabIdGenerator.getAndIncrement()
        val firstTab = TabRecord(id = firstTabId, sessionMode = SessionMode.NORMAL)
        _uiState.update {
            it.copy(
                tabs = listOf(firstTab),
                activeTabId = firstTabId,
                activeSessionMode = SessionMode.NORMAL,
            )
        }

        // Bind normal engine on startup without loading any network URL (0-packet cold start).
        engineController.ensureConnected(
            mode = SessionMode.NORMAL,
            adblockEnabled = initialSettings.adblockEnabled,
            isDarkTheme = resolveDarkFlag(initialSettings.themeMode, currentSystemDark),
        )
        engineController.createTab(SessionMode.NORMAL, firstTabId, "about:blank")
        engineController.setActiveTab(SessionMode.NORMAL, firstTabId)

        diagnostics.install(application) { buildFullDevMetricsDump() }

        if (diagnostics.isDevEnabled) {
            viewModelScope.launch {
                while (isActive) {
                    delay(1000L)
                    val mode = _uiState.value.activeSessionMode
                    val json = engineController.getDiagnosticsJson(mode)
                    diagnostics.updateNativeDiagnosticsJson(json)
                }
            }
        }
    }

    fun syncSystemDarkMode(isSystemDark: Boolean) {
        currentSystemDark = isSystemDark
        val effectiveDark = resolveDarkFlag(_uiState.value.settings.themeMode, isSystemDark)
        engineController.setTheme(effectiveDark)
    }

    fun onSurfaceAvailable(surface: Surface, width: Int, height: Int, dpi: Float) {
        val mode = _uiState.value.activeSessionMode
        diagnostics.recordSurfaceAttach()
        engineController.ensureConnected(
            mode = mode,
            adblockEnabled = _uiState.value.settings.adblockEnabled,
            isDarkTheme = resolveDarkFlag(_uiState.value.settings.themeMode, currentSystemDark),
        )
        engineController.attachSurface(mode, surface, width, height, dpi)
    }

    fun onSurfaceResized(width: Int, height: Int, dpi: Float) {
        engineController.resizeSurface(_uiState.value.activeSessionMode, width, height, dpi)
    }

    fun onSurfaceDestroyed() {
        diagnostics.recordSurfaceDetach()
        engineController.detachSurface()
    }

    fun navigateActiveTab(rawInput: String) {
        val tab = _uiState.value.activeTab ?: return
        val resolved = AddressResolver.resolve(rawInput, _uiState.value.settings.searchEngine)
        updateTab(tab.id) {
            it.copy(
                url = resolved.url,
                loadStage = if (resolved.url == "about:blank") LoadStage.IDLE else LoadStage.STARTED,
                blockedHttpCount = 0,
                blockedWebSocketCount = 0,
                lastCrashReason = null,
            )
        }
        engineController.ensureConnected(
            mode = tab.sessionMode,
            adblockEnabled = _uiState.value.settings.adblockEnabled,
            isDarkTheme = resolveDarkFlag(_uiState.value.settings.themeMode, currentSystemDark),
        )
        engineController.loadUrl(tab.sessionMode, tab.id, resolved.url)
    }

    fun openExternalUrl(url: String) {
        openInMode(modeForExternalPage(), url)
    }

    fun openExternalDocument(source: Uri) {
        openDocument(source, modeForExternalPage())
    }

    // The engine process reads paths only, so a page of another app gets a copy in the cache.
    fun openDocument(source: Uri, mode: SessionMode) {
        viewModelScope.launch {
            val folder = File(pagesOf(mode), UUID.randomUUID().toString())
            withContext(Dispatchers.IO) {
                runCatching { copyPage(source, folder) }.onFailure { folder.deleteRecursively() }
            }.onSuccess {
                openInMode(mode, Uri.fromFile(it).toString())
            }.onFailure {
                showMessage("Cannot open this file")
            }
        }
    }

    private fun modeForExternalPage(): SessionMode =
        _uiState.value.activeTab?.takeIf { it.isNewTabPage }?.sessionMode ?: SessionMode.NORMAL

    private fun openInMode(mode: SessionMode, url: String) {
        val active = _uiState.value.activeTab
        if (active != null && active.isNewTabPage && active.sessionMode == mode) {
            navigateActiveTab(url)
        } else {
            openNewTab(mode, url)
        }
    }

    private fun copyPage(source: Uri, folder: File): File {
        val resolver = getApplication<Application>().contentResolver
        val name = resolver.query(source, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
        folder.mkdirs()
        val copy = File(folder, AddressResolver.localPageName(name))
        requireNotNull(resolver.openInputStream(source)).use { input ->
            copy.outputStream().use { input.copyTo(it) }
        }
        return copy
    }

    private fun pagesOf(mode: SessionMode) = File(openedPages, mode.name)

    private fun isOpenedPage(url: String) = url.startsWith(Uri.fromFile(openedPages).toString())

    private fun showMessage(text: String) {
        Toast.makeText(getApplication(), text, Toast.LENGTH_SHORT).show()
    }

    fun openNewTab(mode: SessionMode, initialUrl: String = "about:blank") {
        val id = tabIdGenerator.getAndIncrement()
        val tab = TabRecord(
            id = id,
            sessionMode = mode,
            url = if (initialUrl == "about:blank") "" else initialUrl,
            title = if (mode == SessionMode.PRIVATE) "Private tab" else "New tab",
        )
        val prevMode = _uiState.value.activeSessionMode
        _uiState.update {
            it.copy(
                tabs = it.tabs + tab,
                activeTabId = id,
                activeSessionMode = mode,
                activeSheet = ActiveSheet.NONE,
                manualFullscreen = false,
            )
        }
        engineController.ensureConnected(
            mode = mode,
            adblockEnabled = _uiState.value.settings.adblockEnabled,
            isDarkTheme = resolveDarkFlag(_uiState.value.settings.themeMode, currentSystemDark),
        )
        if (prevMode != mode) {
            engineController.switchActiveMode(mode)
        }
        engineController.createTab(mode, id, initialUrl)
        engineController.setActiveTab(mode, id)
    }

    fun selectTab(tabId: Long) {
        val target = _uiState.value.tabs.firstOrNull { it.id == tabId } ?: return
        val prevMode = _uiState.value.activeSessionMode
        _uiState.update {
            it.copy(
                activeTabId = tabId,
                activeSessionMode = target.sessionMode,
                activeSheet = ActiveSheet.NONE,
                manualFullscreen = false,
            )
        }
        if (prevMode != target.sessionMode) {
            engineController.switchActiveMode(target.sessionMode)
        }
        engineController.setActiveTab(target.sessionMode, tabId)
    }

    fun closeTab(tabId: Long) {
        val state = _uiState.value
        val target = state.tabs.firstOrNull { it.id == tabId } ?: return
        engineController.destroyTab(target.sessionMode, tabId)

        val remaining = state.tabs.filterNot { it.id == tabId }
        val remainingPrivate = remaining.count { it.sessionMode == SessionMode.PRIVATE }

        if (target.sessionMode == SessionMode.PRIVATE && remainingPrivate == 0) {
            endPrivateSession()
        }

        if (remaining.isEmpty()) {
            _uiState.update { it.copy(tabs = emptyList(), activeTabId = -1L) }
            openNewTab(SessionMode.NORMAL)
            return
        }

        val nextActive = if (state.activeTabId == tabId) {
            remaining.lastOrNull { it.sessionMode == target.sessionMode } ?: remaining.last()
        } else {
            remaining.first { it.id == state.activeTabId }
        }
        val prevMode = state.activeSessionMode
        _uiState.update {
            it.copy(
                tabs = remaining,
                activeTabId = nextActive.id,
                activeSessionMode = nextActive.sessionMode,
            )
        }
        if (prevMode != nextActive.sessionMode) {
            engineController.switchActiveMode(nextActive.sessionMode)
        }
        engineController.setActiveTab(nextActive.sessionMode, nextActive.id)
    }

    private fun endPrivateSession() {
        lastPrivateConfigDir = engineController.shutdownPrivateSession()
        pagesOf(SessionMode.PRIVATE).deleteRecursively()
    }

    fun closeAllPrivateTabs() {
        val state = _uiState.value
        val privateIds = state.privateTabs.map { it.id }
        privateIds.forEach { engineController.destroyTab(SessionMode.PRIVATE, it) }
        endPrivateSession()

        val remaining = state.normalTabs
        if (remaining.isEmpty()) {
            _uiState.update { it.copy(tabs = emptyList(), activeTabId = -1L) }
            openNewTab(SessionMode.NORMAL)
        } else {
            val next = remaining.last()
            _uiState.update {
                it.copy(
                    tabs = remaining,
                    activeTabId = next.id,
                    activeSessionMode = SessionMode.NORMAL,
                    activeSheet = ActiveSheet.NONE,
                )
            }
            engineController.switchActiveMode(SessionMode.NORMAL)
            engineController.setActiveTab(SessionMode.NORMAL, next.id)
        }
    }

    fun reloadOrStop() {
        val tab = _uiState.value.activeTab ?: return
        if (tab.loadStage == LoadStage.STARTED || tab.loadStage == LoadStage.HEAD_PARSED) {
            engineController.stop(tab.sessionMode, tab.id)
            updateTab(tab.id) { it.copy(loadStage = LoadStage.STOPPED) }
        } else if (!tab.isNewTabPage) {
            engineController.reload(tab.sessionMode, tab.id)
        }
    }

    fun reloadActiveTab() {
        val tab = _uiState.value.activeTab ?: return
        if (!tab.isNewTabPage) {
            updateTab(tab.id) {
                it.copy(
                    loadStage = LoadStage.STARTED,
                    blockedHttpCount = 0,
                    blockedWebSocketCount = 0,
                )
            }
            engineController.reload(tab.sessionMode, tab.id)
        }
    }

    fun goBack(): Boolean {
        val state = _uiState.value
        if (state.activeSheet != ActiveSheet.NONE) {
            setSheet(ActiveSheet.NONE)
            return true
        }
        if (state.isEffectiveFullscreen) {
            exitFullscreen()
            return true
        }
        val tab = state.activeTab ?: return false
        if (tab.canGoBack) {
            engineController.goBack(tab.sessionMode, tab.id)
            return true
        }
        return false
    }

    fun goForward() {
        val tab = _uiState.value.activeTab ?: return
        if (tab.canGoForward) {
            engineController.goForward(tab.sessionMode, tab.id)
        }
    }

    fun toggleFullscreen() {
        val state = _uiState.value
        if (state.isEffectiveFullscreen) {
            exitFullscreen()
        } else {
            _uiState.update { it.copy(manualFullscreen = true, activeSheet = ActiveSheet.NONE) }
        }
    }

    fun exitFullscreen() {
        val tab = _uiState.value.activeTab
        if (tab != null && tab.isFullscreen) {
            engineController.exitFullscreen(tab.sessionMode, tab.id)
        }
        _uiState.update { it.copy(manualFullscreen = false) }
    }

    fun setSheet(sheet: ActiveSheet) {
        _uiState.update { it.copy(activeSheet = sheet) }
    }

    fun toggleBookmarkForActiveTab() {
        val tab = _uiState.value.activeTab ?: return
        if (tab.isNewTabPage) return
        if (isOpenedPage(tab.url)) {
            showMessage("A local page is a temporary copy and has no bookmark")
            return
        }
        database.toggleBookmark(tab.url, tab.title)
        _uiState.update { it.copy(bookmarks = database.getBookmarks()) }
    }

    fun deleteBookmark(url: String) {
        database.deleteBookmark(url)
        _uiState.update { it.copy(bookmarks = database.getBookmarks()) }
    }

    fun clearHistory() {
        database.clearHistory()
        _uiState.update { it.copy(history = emptyList()) }
    }

    fun isCurrentUrlBookmarked(): Boolean {
        val url = _uiState.value.activeTab?.url.orEmpty()
        return _uiState.value.bookmarks.any { it.url == url }
    }

    fun setThemeMode(mode: ThemeMode) {
        updateSettings { it.copy(themeMode = mode) }
        engineController.setTheme(resolveDarkFlag(mode, currentSystemDark))
    }

    fun setRefreshRateMode(mode: RefreshRateMode, observedHz: Float = mode.targetHz) {
        updateSettings { it.copy(refreshRateMode = mode) }
        diagnostics.recordRefreshRate(mode, observedHz)
    }

    fun setSearchEngine(engine: SearchEngine) {
        updateSettings { it.copy(searchEngine = engine) }
    }

    fun setAdblockEnabled(enabled: Boolean) {
        updateSettings { it.copy(adblockEnabled = enabled) }
        engineController.setAdblockEnabled(enabled)
    }

    fun toggleSiteAdblock() {
        val tab = _uiState.value.activeTab ?: return
        val host = AddressResolver.extractHost(tab.url)
        if (host.isBlank()) return
        val currentlyAllowed = host in _uiState.value.siteAdblockAllowedHosts
        val nextAllowed = !currentlyAllowed
        _uiState.update {
            val updated = if (nextAllowed) it.siteAdblockAllowedHosts + host else it.siteAdblockAllowedHosts - host
            it.copy(siteAdblockAllowedHosts = updated)
        }
        engineController.setSiteAdblockAllowed(tab.sessionMode, host, nextAllowed)
        engineController.reload(tab.sessionMode, tab.id)
    }

    fun setMinimalUrlBar(enabled: Boolean) {
        updateSettings { it.copy(minimalUrlBar = enabled) }
    }

    fun setClearHistoryOnExit(enabled: Boolean) {
        updateSettings { it.copy(clearHistoryOnExit = enabled) }
    }

    fun forwardTouch(action: Int, pointerId: Int, x: Float, y: Float) {
        engineController.onTouch(_uiState.value.activeSessionMode, action, pointerId, x, y)
    }

    fun forwardScroll(dx: Float, dy: Float, x: Float, y: Float) {
        engineController.onScroll(_uiState.value.activeSessionMode, dx, dy, x, y)
    }

    fun forwardPinchZoom(delta: Float, cx: Float, cy: Float) {
        engineController.onPinchZoom(_uiState.value.activeSessionMode, delta, cx, cy)
    }

    fun forwardImeCommit(text: String) {
        engineController.onImeCommit(_uiState.value.activeSessionMode, text)
    }

    fun forwardImeCompose(text: String) {
        engineController.onImeCompose(_uiState.value.activeSessionMode, text)
    }

    fun forwardImeDismiss() {
        _uiState.update { it.copy(imeVisible = false) }
        engineController.onImeDismiss(_uiState.value.activeSessionMode)
    }

    fun forwardKey(keyCode: Int, unicodeChar: Int, isDown: Boolean) {
        engineController.onKey(_uiState.value.activeSessionMode, keyCode, unicodeChar, isDown)
    }

    fun onAppStopping() {
        if (_uiState.value.settings.clearHistoryOnExit) {
            clearHistory()
        }
        openedPages.deleteRecursively()
    }

    override fun onConnectionChanged(mode: SessionMode, state: EngineConnectionState) {
        _uiState.update {
            if (mode == SessionMode.NORMAL) {
                it.copy(normalEngineState = state)
            } else {
                it.copy(privateEngineState = state)
            }
        }
        diagnostics.recordProcessInfo(
            normalPid = engineController.normalPid(),
            privatePid = engineController.privatePid(),
            privateConfigDir = engineController.privateConfigDir().ifBlank { lastPrivateConfigDir },
            variant = engineController.engineVariant(),
        )
    }

    override fun onUrlChanged(mode: SessionMode, tabId: Long, url: String) {
        val displayUrl = if (url.equals("about:blank", ignoreCase = true)) "" else url
        updateTab(tabId) { it.copy(url = displayUrl) }
        if (mode == SessionMode.NORMAL && displayUrl.isNotBlank() && !isOpenedPage(displayUrl)) {
            val title = _uiState.value.tabs.firstOrNull { it.id == tabId }?.title.orEmpty()
            database.recordVisit(displayUrl, title)
            _uiState.update { it.copy(history = database.getHistory()) }
        }
    }

    override fun onTitleChanged(mode: SessionMode, tabId: Long, title: String) {
        if (title.isBlank()) return
        updateTab(tabId) { it.copy(title = title) }
    }

    override fun onLoadStatusChanged(mode: SessionMode, tabId: Long, statusCode: Int) {
        updateTab(tabId) { it.copy(loadStage = LoadStage.fromCode(statusCode)) }
    }

    override fun onHistoryChanged(
        mode: SessionMode,
        tabId: Long,
        canGoBack: Boolean,
        canGoForward: Boolean,
    ) {
        updateTab(tabId) { it.copy(canGoBack = canGoBack, canGoForward = canGoForward) }
    }

    override fun onFullscreenChanged(mode: SessionMode, tabId: Long, isFullscreen: Boolean) {
        updateTab(tabId) { it.copy(isFullscreen = isFullscreen) }
    }

    override fun onImeChanged(
        mode: SessionMode,
        tabId: Long,
        show: Boolean,
        text: String,
        multiline: Boolean,
    ) {
        if (_uiState.value.activeTabId == tabId) {
            _uiState.update {
                it.copy(imeVisible = show, imeInitialText = text, imeMultiline = multiline)
            }
        }
    }

    override fun onBlockedRequest(mode: SessionMode, tabId: Long, url: String, isWebSocket: Boolean) {
        updateTab(tabId) {
            if (isWebSocket) {
                it.copy(blockedWebSocketCount = it.blockedWebSocketCount + 1)
            } else {
                it.copy(blockedHttpCount = it.blockedHttpCount + 1)
            }
        }
        diagnostics.recordBlockedRequest(url, isWebSocket)
    }

    override fun onNewTabRequested(mode: SessionMode, sourceTabId: Long, url: String) {
        openNewTab(mode, url.ifBlank { "about:blank" })
    }

    override fun onEngineCrashed(mode: SessionMode, tabId: Long, reason: String) {
        diagnostics.recordCrashRecovery(reason)
        val affectedTabs = _uiState.value.tabs.filter { it.sessionMode == mode }
        if (affectedTabs.isEmpty()) return

        // Respawn the isolated engine process cleanly while preserving UI state and URLs.
        engineController.ensureConnected(
            mode = mode,
            adblockEnabled = _uiState.value.settings.adblockEnabled,
            isDarkTheme = resolveDarkFlag(_uiState.value.settings.themeMode, currentSystemDark),
        )
        affectedTabs.forEach { tab ->
            val restoreUrl = tab.url.ifBlank { "about:blank" }
            engineController.createTab(mode, tab.id, restoreUrl)
            updateTab(tab.id) { it.copy(lastCrashReason = reason) }
        }
        val active = _uiState.value.activeTab
        if (active != null && active.sessionMode == mode) {
            engineController.setActiveTab(mode, active.id)
        }
    }

    private fun updateSettings(transform: (BrowserSettings) -> BrowserSettings) {
        val next = transform(_uiState.value.settings)
        preferences.save(next)
        _uiState.update { it.copy(settings = next) }
    }

    private fun updateTab(tabId: Long, transform: (TabRecord) -> TabRecord) {
        _uiState.update { state ->
            state.copy(tabs = state.tabs.map { if (it.id == tabId) transform(it) else it })
        }
    }

    private fun resolveDarkFlag(mode: ThemeMode, systemDark: Boolean): Boolean = when (mode) {
        ThemeMode.SYSTEM -> systemDark
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
    }

    private fun buildFullDevMetricsDump(): String {
        val s = _uiState.value
        val d = diagnostics.state.value
        val nativeNormal = engineController.getDiagnosticsJson(SessionMode.NORMAL)
        val nativePrivate = engineController.getDiagnosticsJson(SessionMode.PRIVATE)
        val privateDirExists = if (lastPrivateConfigDir.isNotBlank()) {
            File(lastPrivateConfigDir).exists()
        } else {
            false
        }
        return """{
  "app_flavor":"${BuildConfig.ENGINE_FLAVOR}",
  "is_dev_build":${BuildConfig.IS_DEV_BUILD},
  "ui_pid":${android.os.Process.myPid()},
  "normal_engine_pid":${engineController.normalPid()},
  "private_engine_pid":${engineController.privatePid()},
  "last_private_config_dir":"$lastPrivateConfigDir",
  "last_private_dir_exists":$privateDirExists,
  "refresh_rate_mode":"${s.settings.refreshRateMode.name}",
  "observed_display_hz":${d.observedDisplayHz},
  "surface_attach_calls":${d.surfaceAttachCalls},
  "surface_detach_calls":${d.surfaceDetachCalls},
  "crash_recoveries":${d.crashRecoveries},
  "active_tab_url":"${s.activeTab?.url.orEmpty()}",
  "active_tab_blocked_http":${s.activeTab?.blockedHttpCount ?: 0},
  "active_tab_blocked_ws":${s.activeTab?.blockedWebSocketCount ?: 0},
  "native_normal":$nativeNormal,
  "native_private":$nativePrivate
}"""
    }
}
