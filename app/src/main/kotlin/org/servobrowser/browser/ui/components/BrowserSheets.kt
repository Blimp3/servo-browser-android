package org.servobrowser.browser.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import org.servobrowser.browser.ui.theme.BrowserIcons
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.servobrowser.api.AddressResolver
import org.servobrowser.api.BookmarkEntry
import org.servobrowser.api.HistoryEntry
import org.servobrowser.api.RefreshRateMode
import org.servobrowser.api.SearchEngine
import org.servobrowser.api.SessionMode
import org.servobrowser.api.TabRecord
import org.servobrowser.api.ThemeMode
import org.servobrowser.browser.data.BrowserSettings
import org.servobrowser.browser.diagnostics.DevTelemetryState
import org.servobrowser.browser.ui.theme.LocalBrowserPalette

@Composable
fun SheetScrimContainer(
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    val palette = LocalBrowserPalette.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp))
            .background(palette.chromeSurface)
            .border(
                width = 1.dp,
                color = palette.divider,
                shape = RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp),
            )
            .navigationBarsPadding()
            .padding(16.dp),
    ) {
        content()
    }
}

@Composable
fun TabSwitcherSheet(
    normalTabs: List<TabRecord>,
    privateTabs: List<TabRecord>,
    activeTabId: Long,
    initialMode: SessionMode,
    onSelectTab: (Long) -> Unit,
    onCloseTab: (Long) -> Unit,
    onNewTab: (SessionMode) -> Unit,
    onCloseAllPrivate: () -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalBrowserPalette.current
    var selectedMode by remember(initialMode) { mutableStateOf(initialMode) }
    val shownTabs = if (selectedMode == SessionMode.NORMAL) normalTabs else privateTabs

    SheetScrimContainer(onDismiss = onDismiss) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SegmentTab(
                        label = "Normal (${normalTabs.size})",
                        selected = selectedMode == SessionMode.NORMAL,
                        onClick = { selectedMode = SessionMode.NORMAL },
                    )
                    SegmentTab(
                        label = "Private (${privateTabs.size})",
                        selected = selectedMode == SessionMode.PRIVATE,
                        onClick = { selectedMode = SessionMode.PRIVATE },
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (selectedMode == SessionMode.PRIVATE && privateTabs.isNotEmpty()) {
                        SheetIconButton(onClick = onCloseAllPrivate) {
                            Icon(
                                imageVector = BrowserIcons.Trash,
                                contentDescription = "Close all private tabs",
                                tint = palette.error,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                    SheetIconButton(onClick = { onNewTab(selectedMode) }) {
                        Icon(
                            imageVector = BrowserIcons.Add,
                            contentDescription = "New tab",
                            tint = palette.accent,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    SheetIconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = BrowserIcons.Close,
                            contentDescription = "Close sheet",
                            tint = palette.inkSecondary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            if (shownTabs.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(96.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(palette.omniboxSurface)
                        .clickable { onNewTab(selectedMode) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (selectedMode == SessionMode.PRIVATE) {
                            "No private tabs. Tap to start an isolated private process."
                        } else {
                            "Tap to open a tab"
                        },
                        color = palette.inkSecondary,
                        fontSize = 13.sp,
                    )
                }
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp),
                ) {
                    items(shownTabs, key = { it.id }) { tab ->
                        val isActive = tab.id == activeTabId
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (isActive) palette.omniboxSurface else palette.elevatedSurface)
                                .border(
                                    width = 1.dp,
                                    color = if (isActive) palette.accent else palette.divider,
                                    shape = RoundedCornerShape(8.dp),
                                )
                                .clickable { onSelectTab(tab.id) }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = tab.title.ifBlank { "New tab" },
                                    color = palette.inkPrimary,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val subtitle = AddressResolver.formatMinimalHost(tab.url).ifBlank {
                                    if (tab.sessionMode == SessionMode.PRIVATE) "Private tab" else "New tab"
                                }
                                Text(
                                    text = subtitle,
                                    color = palette.inkSecondary,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            SheetIconButton(onClick = { onCloseTab(tab.id) }) {
                                Icon(
                                    imageVector = BrowserIcons.Close,
                                    contentDescription = "Close tab",
                                    tint = palette.inkSecondary,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun LibraryAndMenuSheet(
    activeTab: TabRecord?,
    isBookmarked: Boolean,
    bookmarks: List<BookmarkEntry>,
    history: List<HistoryEntry>,
    isDevBuild: Boolean,
    onToggleBookmark: () -> Unit,
    onDeleteBookmark: (String) -> Unit,
    onClearHistory: () -> Unit,
    onOpenUrl: (String) -> Unit,
    onNewPrivateTab: () -> Unit,
    onOpenFile: () -> Unit,
    onToggleFullscreen: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenDevHud: () -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalBrowserPalette.current
    var section by remember { mutableStateOf(0) } // 0 = Bookmarks, 1 = History

    SheetScrimContainer(onDismiss = onDismiss) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Quick actions row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ActionTile(
                    label = if (isBookmarked) "Saved" else "Bookmark",
                    modifier = Modifier.weight(1f),
                    onClick = onToggleBookmark,
                ) {
                    Icon(
                        imageVector = BrowserIcons.Bookmark,
                        contentDescription = null,
                        tint = if (isBookmarked) palette.accent else palette.inkPrimary,
                        modifier = Modifier.size(18.dp),
                    )
                }
                ActionTile(
                    label = "Private",
                    modifier = Modifier.weight(1f),
                    onClick = onNewPrivateTab,
                ) {
                    Icon(
                        imageVector = BrowserIcons.Add,
                        contentDescription = null,
                        tint = palette.inkPrimary,
                        modifier = Modifier.size(18.dp),
                    )
                }
                ActionTile(
                    label = "Open file",
                    modifier = Modifier.weight(1f),
                    onClick = onOpenFile,
                ) {
                    Icon(
                        imageVector = BrowserIcons.Document,
                        contentDescription = null,
                        tint = palette.inkPrimary,
                        modifier = Modifier.size(18.dp),
                    )
                }
                ActionTile(
                    label = "Fullscreen",
                    modifier = Modifier.weight(1f),
                    onClick = onToggleFullscreen,
                ) {
                    Icon(
                        imageVector = BrowserIcons.Fullscreen,
                        contentDescription = null,
                        tint = palette.inkPrimary,
                        modifier = Modifier.size(18.dp),
                    )
                }
                ActionTile(
                    label = "Settings",
                    modifier = Modifier.weight(1f),
                    onClick = onOpenSettings,
                ) {
                    Icon(
                        imageVector = BrowserIcons.Settings,
                        contentDescription = null,
                        tint = palette.inkPrimary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            if (isDevBuild) {
                Spacer(modifier = Modifier.height(8.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(palette.accentMuted)
                        .border(1.dp, palette.accent, RoundedCornerShape(8.dp))
                        .clickable(onClick = onOpenDevHud)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    Text(
                        text = "Dev telemetry and diagnostics",
                        color = palette.accent,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SegmentTab(
                        label = "Bookmarks (${bookmarks.size})",
                        selected = section == 0,
                        onClick = { section = 0 },
                    )
                    SegmentTab(
                        label = "History (${history.size})",
                        selected = section == 1,
                        onClick = { section = 1 },
                    )
                }
                if (section == 1 && history.isNotEmpty()) {
                    Text(
                        text = "Clear",
                        color = palette.error,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(onClick = onClearHistory)
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 260.dp),
            ) {
                if (section == 0) {
                    if (bookmarks.isEmpty()) {
                        item {
                            Text(
                                text = "No local bookmarks yet.",
                                color = palette.inkSecondary,
                                fontSize = 13.sp,
                                modifier = Modifier.padding(vertical = 12.dp),
                            )
                        }
                    } else {
                        items(bookmarks, key = { it.url }) { bm ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(palette.omniboxSurface)
                                    .clickable {
                                        onOpenUrl(bm.url)
                                        onDismiss()
                                    }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = bm.title,
                                        color = palette.inkPrimary,
                                        fontSize = 13.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = AddressResolver.formatMinimalHost(bm.url),
                                        color = palette.inkSecondary,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                SheetIconButton(onClick = { onDeleteBookmark(bm.url) }) {
                                    Icon(
                                        imageVector = BrowserIcons.Close,
                                        contentDescription = "Delete bookmark",
                                        tint = palette.inkSecondary,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }
                        }
                    }
                } else {
                    if (history.isEmpty()) {
                        item {
                            Text(
                                text = "No local history recorded.",
                                color = palette.inkSecondary,
                                fontSize = 13.sp,
                                modifier = Modifier.padding(vertical = 12.dp),
                            )
                        }
                    } else {
                        items(history, key = { it.id }) { item ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(palette.omniboxSurface)
                                    .clickable {
                                        onOpenUrl(item.url)
                                        onDismiss()
                                    }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    imageVector = BrowserIcons.History,
                                    contentDescription = null,
                                    tint = palette.inkSecondary,
                                    modifier = Modifier.size(16.dp),
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.title,
                                        color = palette.inkPrimary,
                                        fontSize = 13.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = item.url,
                                        color = palette.inkSecondary,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SettingsSheet(
    settings: BrowserSettings,
    engineFlavor: String,
    onSetTheme: (ThemeMode) -> Unit,
    onSetRefreshRate: (RefreshRateMode) -> Unit,
    onSetSearchEngine: (SearchEngine) -> Unit,
    onSetAdblock: (Boolean) -> Unit,
    onSetMinimalUrl: (Boolean) -> Unit,
    onSetClearOnExit: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalBrowserPalette.current

    SheetScrimContainer(onDismiss = onDismiss) {
        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 460.dp),
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Settings (Servo $engineFlavor)",
                        color = palette.inkPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    SheetIconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = BrowserIcons.Close,
                            contentDescription = "Close settings",
                            tint = palette.inkSecondary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }

            item {
                Text(text = "Theme", color = palette.inkSecondary, fontSize = 12.sp)
                Spacer(modifier = Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemeMode.entries.forEach { mode ->
                        SegmentTab(
                            label = mode.name.lowercase().replaceFirstChar { it.uppercase() },
                            selected = settings.themeMode == mode,
                            onClick = { onSetTheme(mode) },
                        )
                    }
                }
            }

            item {
                Text(
                    text = "Scroll refresh rate (0Hz when idle)",
                    color = palette.inkSecondary,
                    fontSize = 12.sp,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RefreshRateMode.entries.forEach { mode ->
                        SegmentTab(
                            label = when (mode) {
                                RefreshRateMode.AUTO -> "Auto"
                                RefreshRateMode.HZ_60 -> "60Hz"
                                RefreshRateMode.HZ_120 -> "120Hz"
                            },
                            selected = settings.refreshRateMode == mode,
                            onClick = { onSetRefreshRate(mode) },
                        )
                    }
                }
            }

            item {
                Text(text = "Default search engine", color = palette.inkSecondary, fontSize = 12.sp)
                Spacer(modifier = Modifier.height(6.dp))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SearchEngine.entries.forEach { engine ->
                        val selected = settings.searchEngine == engine
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (selected) palette.accentMuted else palette.omniboxSurface)
                                .border(
                                    1.dp,
                                    if (selected) palette.accent else palette.divider,
                                    RoundedCornerShape(8.dp),
                                )
                                .clickable { onSetSearchEngine(engine) }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = engine.label,
                                color = if (selected) palette.accent else palette.inkPrimary,
                                fontSize = 13.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            )
                        }
                    }
                }
            }

            item {
                ToggleRow(
                    title = "Offline ad and tracker blocking",
                    subtitle = "20 Helium mobile lists plus WebSocket interception",
                    checked = settings.adblockEnabled,
                    onCheckedChange = onSetAdblock,
                )
            }

            item {
                ToggleRow(
                    title = "Minimal host-only URL bar",
                    subtitle = "Shows only domain when unfocused",
                    checked = settings.minimalUrlBar,
                    onCheckedChange = onSetMinimalUrl,
                )
            }

            item {
                ToggleRow(
                    title = "Clear local history on exit",
                    subtitle = "Deletes browsing history when leaving app",
                    checked = settings.clearHistoryOnExit,
                    onCheckedChange = onSetClearOnExit,
                )
            }
        }
    }
}

@Composable
fun DevDiagnosticsSheet(
    telemetry: DevTelemetryState,
    onDismiss: () -> Unit,
) {
    val palette = LocalBrowserPalette.current
    SheetScrimContainer(onDismiss = onDismiss) {
        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 420.dp),
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Dev telemetry (${telemetry.engineFlavor})",
                        color = palette.accent,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    SheetIconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = BrowserIcons.Close,
                            contentDescription = "Close diagnostics",
                            tint = palette.inkSecondary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
            item {
                Text(
                    text = buildString {
                        appendLine("Normal engine PID: ${telemetry.normalEnginePid}")
                        appendLine("Private engine PID: ${telemetry.privateEnginePid}")
                        appendLine("Refresh mode: ${telemetry.selectedRefreshMode.name} (${telemetry.observedDisplayHz} Hz)")
                        appendLine("Surface attaches/detaches: ${telemetry.surfaceAttachCalls} / ${telemetry.surfaceDetachCalls}")
                        appendLine("Crash recoveries: ${telemetry.crashRecoveries}")
                        appendLine("Native JSON: ${telemetry.lastNativeJson}")
                    },
                    color = palette.inkPrimary,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                )
            }
            if (telemetry.recentBlockedEvents.isNotEmpty()) {
                item {
                    Text(
                        text = "Recent blocked requests (HTTP & WS)",
                        color = palette.inkSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                items(telemetry.recentBlockedEvents.take(15)) { line ->
                    Text(
                        text = line,
                        color = palette.inkSecondary,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun SegmentTab(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val palette = LocalBrowserPalette.current
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(7.dp))
            .background(if (selected) palette.accentMuted else palette.omniboxSurface)
            .border(
                width = 1.dp,
                color = if (selected) palette.accent else palette.divider,
                shape = RoundedCornerShape(7.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Text(
            text = label,
            color = if (selected) palette.accent else palette.inkPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun ActionTile(
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
) {
    val palette = LocalBrowserPalette.current
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(palette.omniboxSurface)
            .border(1.dp, palette.divider, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 4.dp),
    ) {
        icon()
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = label,
            color = palette.inkPrimary,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val palette = LocalBrowserPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(palette.omniboxSurface)
            .border(1.dp, palette.divider, RoundedCornerShape(8.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(text = title, color = palette.inkPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Text(text = subtitle, color = palette.inkSecondary, fontSize = 11.sp)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun SheetIconButton(
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}
