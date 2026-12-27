package org.servobrowser.browser

import android.content.ContentResolver
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.remember
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import org.servobrowser.browser.ui.theme.BrowserIcons
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.servobrowser.api.AddressResolver
import org.servobrowser.api.RefreshRateMode
import org.servobrowser.api.SessionMode
import org.servobrowser.api.ThemeMode
import org.servobrowser.browser.ui.ActiveSheet
import org.servobrowser.browser.ui.BrowserViewModel
import org.servobrowser.browser.ui.components.BottomAddressBar
import org.servobrowser.browser.ui.components.DevDiagnosticsSheet
import org.servobrowser.browser.ui.components.LibraryAndMenuSheet
import org.servobrowser.browser.ui.components.NewTabPage
import org.servobrowser.browser.ui.components.ServoSurfaceHost
import org.servobrowser.browser.ui.components.SettingsSheet
import org.servobrowser.browser.ui.components.TabSwitcherSheet
import org.servobrowser.browser.ui.theme.BrowserTheme
import org.servobrowser.browser.ui.theme.LocalBrowserPalette

class MainActivity : ComponentActivity() {
    private val viewModel: BrowserViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (!viewModel.goBack()) {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                        isEnabled = true
                    }
                }
            },
        )

        handleIncomingIntent(intent)

        setContent {
            val state by viewModel.uiState.collectAsStateWithLifecycle()
            val devTelemetry by viewModel.devTelemetry.collectAsStateWithLifecycle()
            val systemDark = isSystemInDarkTheme()

            LaunchedEffect(systemDark, state.settings.themeMode) {
                viewModel.syncSystemDarkMode(systemDark)
                val useDark = when (state.settings.themeMode) {
                    ThemeMode.SYSTEM -> systemDark
                    ThemeMode.DARK -> true
                    ThemeMode.LIGHT -> false
                }
                val controller = WindowCompat.getInsetsController(window, window.decorView)
                controller.isAppearanceLightStatusBars = !useDark
                controller.isAppearanceLightNavigationBars = !useDark
            }

            LaunchedEffect(state.isEffectiveFullscreen) {
                val controller = WindowCompat.getInsetsController(window, window.decorView)
                controller.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                if (state.isEffectiveFullscreen) {
                    controller.hide(WindowInsetsCompat.Type.systemBars())
                } else {
                    controller.show(WindowInsetsCompat.Type.systemBars())
                }
            }

            LaunchedEffect(state.settings.refreshRateMode) {
                applyWindowRefreshRate(state.settings.refreshRateMode)
            }

            BrowserTheme(themeMode = state.settings.themeMode) {
                BrowserRootScreen(
                    viewModel = viewModel,
                    state = state,
                    devTelemetry = devTelemetry,
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onStop() {
        super.onStop()
        if (isFinishing) {
            viewModel.onAppStopping()
        }
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_VIEW) {
            // A recreated activity gets its last intent again and would open the page twice.
            setIntent(Intent())
            val uri = intent.data ?: return
            if (uri.scheme == ContentResolver.SCHEME_CONTENT) {
                viewModel.openExternalDocument(uri)
            } else {
                viewModel.openExternalUrl(uri.toString())
            }
        }
    }

    private fun applyWindowRefreshRate(mode: RefreshRateMode) {
        val attrs = window.attributes
        val supportedModes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            display?.supportedModes
        } else {
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay?.supportedModes
        }
        val chosen = when (mode) {
            RefreshRateMode.HZ_60 -> supportedModes?.minByOrNull { kotlin.math.abs(it.refreshRate - 60f) }
            RefreshRateMode.HZ_120 -> supportedModes?.minByOrNull { kotlin.math.abs(it.refreshRate - 120f) }
            RefreshRateMode.AUTO -> supportedModes?.maxByOrNull { it.refreshRate }
        }
        if (chosen != null) {
            attrs.preferredDisplayModeId = chosen.modeId
            attrs.preferredRefreshRate = chosen.refreshRate
            window.attributes = attrs
        }
    }
}

@Composable
private fun BrowserRootScreen(
    viewModel: BrowserViewModel,
    state: org.servobrowser.browser.ui.BrowserUiState,
    devTelemetry: org.servobrowser.browser.diagnostics.DevTelemetryState,
) {
    val palette = LocalBrowserPalette.current
    val activeTab = state.activeTab
    val activeHost = AddressResolver.extractHost(activeTab?.url.orEmpty())
    val isSiteAllowed = activeHost.isNotBlank() && activeHost in state.siteAdblockAllowedHosts
    val openFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.openDocument(uri, state.activeSessionMode)
    }
    var pullProgress by remember { mutableFloatStateOf(0f) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.baseSurface),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .then(if (state.isEffectiveFullscreen) Modifier else Modifier.statusBarsPadding()),
            ) {
                ServoSurfaceHost(
                    modifier = Modifier.fillMaxSize(),
                    refreshRateMode = state.settings.refreshRateMode,
                    pullToRefreshEnabled = activeTab != null && !activeTab.isNewTabPage,
                    imeVisible = state.imeVisible,
                    onRefreshApplied = { hz ->
                        viewModel.setRefreshRateMode(state.settings.refreshRateMode, hz)
                    },
                    onSurfaceReady = viewModel::onSurfaceAvailable,
                    onSurfaceResized = viewModel::onSurfaceResized,
                    onSurfaceDestroyed = viewModel::onSurfaceDestroyed,
                    onTouchAction = viewModel::forwardTouch,
                    onPinchZoom = viewModel::forwardPinchZoom,
                    onPullProgress = { pullProgress = it },
                    onPullRefreshTrigger = viewModel::reloadActiveTab,
                    onImeCommit = viewModel::forwardImeCommit,
                    onImeCompose = viewModel::forwardImeCompose,
                    onImeKey = viewModel::forwardKey,
                )

                if (pullProgress > 0.05f && activeTab != null && !activeTab.isNewTabPage) {
                    val ready = pullProgress >= 1f
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = (8 + (pullProgress.coerceAtMost(1f) * 18)).dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(palette.chromeSurface)
                            .border(
                                width = 1.dp,
                                color = if (ready) palette.accent else palette.divider,
                                shape = RoundedCornerShape(8.dp),
                            )
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = BrowserIcons.Refresh,
                            contentDescription = "Pull to refresh",
                            tint = if (ready) palette.accent else palette.inkSecondary,
                            modifier = Modifier
                                .size(16.dp)
                                .rotate(pullProgress * 220f),
                        )
                        Text(
                            text = if (ready) "Release to refresh" else "Pull to refresh",
                            color = if (ready) palette.accent else palette.inkSecondary,
                            fontSize = 12.sp,
                        )
                    }
                }

                if (activeTab == null || activeTab.isNewTabPage) {
                    NewTabPage(
                        sessionMode = state.activeSessionMode,
                        bookmarks = state.bookmarks,
                        onOpenUrl = viewModel::navigateActiveTab,
                    )
                }

                if (state.isEffectiveFullscreen) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(16.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(palette.chromeSurface.copy(alpha = 0.88f))
                            .border(1.dp, palette.divider, RoundedCornerShape(8.dp))
                            .clickable(onClick = viewModel::exitFullscreen)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        Text(
                            text = "Exit fullscreen",
                            color = palette.inkPrimary,
                            fontSize = 12.sp,
                        )
                    }
                }
            }

            if (!state.isEffectiveFullscreen) {
                BottomAddressBar(
                    tab = activeTab,
                    tabCount = state.tabs.size,
                    minimalUrlBar = state.settings.minimalUrlBar,
                    adblockEnabled = state.settings.adblockEnabled,
                    isSiteAllowed = isSiteAllowed,
                    onNavigate = viewModel::navigateActiveTab,
                    onBack = { viewModel.goBack() },
                    onForward = viewModel::goForward,
                    onReloadOrStop = viewModel::reloadOrStop,
                    onOpenTabs = { viewModel.setSheet(ActiveSheet.TABS) },
                    onOpenMenu = { viewModel.setSheet(ActiveSheet.LIBRARY) },
                    onToggleShield = viewModel::toggleSiteAdblock,
                )
            }
        }

        if (state.activeSheet != ActiveSheet.NONE) {
            Box(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.42f))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { viewModel.setSheet(ActiveSheet.NONE) },
                        ),
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {},
                        ),
                ) {
                    when (state.activeSheet) {
                        ActiveSheet.TABS -> TabSwitcherSheet(
                            normalTabs = state.normalTabs,
                            privateTabs = state.privateTabs,
                            activeTabId = state.activeTabId,
                            initialMode = state.activeSessionMode,
                            onSelectTab = viewModel::selectTab,
                            onCloseTab = viewModel::closeTab,
                            onNewTab = { mode -> viewModel.openNewTab(mode) },
                            onCloseAllPrivate = viewModel::closeAllPrivateTabs,
                            onDismiss = { viewModel.setSheet(ActiveSheet.NONE) },
                        )
                        ActiveSheet.LIBRARY -> LibraryAndMenuSheet(
                            activeTab = activeTab,
                            isBookmarked = viewModel.isCurrentUrlBookmarked(),
                            bookmarks = state.bookmarks,
                            history = state.history,
                            isDevBuild = viewModel.diagnostics.isDevEnabled,
                            onToggleBookmark = viewModel::toggleBookmarkForActiveTab,
                            onDeleteBookmark = viewModel::deleteBookmark,
                            onClearHistory = viewModel::clearHistory,
                            onOpenUrl = viewModel::navigateActiveTab,
                            onNewPrivateTab = { viewModel.openNewTab(SessionMode.PRIVATE) },
                            onOpenFile = {
                                viewModel.setSheet(ActiveSheet.NONE)
                                openFile.launch(arrayOf("text/html"))
                            },
                            onToggleFullscreen = viewModel::toggleFullscreen,
                            onOpenSettings = { viewModel.setSheet(ActiveSheet.SETTINGS) },
                            onOpenDevHud = { viewModel.setSheet(ActiveSheet.DEV_HUD) },
                            onDismiss = { viewModel.setSheet(ActiveSheet.NONE) },
                        )
                        ActiveSheet.SETTINGS -> SettingsSheet(
                            settings = state.settings,
                            engineFlavor = BuildConfig.ENGINE_FLAVOR,
                            onSetTheme = viewModel::setThemeMode,
                            onSetRefreshRate = { mode -> viewModel.setRefreshRateMode(mode) },
                            onSetSearchEngine = viewModel::setSearchEngine,
                            onSetAdblock = viewModel::setAdblockEnabled,
                            onSetMinimalUrl = viewModel::setMinimalUrlBar,
                            onSetClearOnExit = viewModel::setClearHistoryOnExit,
                            onDismiss = { viewModel.setSheet(ActiveSheet.NONE) },
                        )
                        ActiveSheet.DEV_HUD -> DevDiagnosticsSheet(
                            telemetry = devTelemetry,
                            onDismiss = { viewModel.setSheet(ActiveSheet.NONE) },
                        )
                        ActiveSheet.NONE -> {}
                    }
                }
            }
        }
    }
}
