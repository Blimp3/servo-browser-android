package org.servobrowser.browser.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.servobrowser.api.AddressResolver
import org.servobrowser.api.LoadStage
import org.servobrowser.api.SessionMode
import org.servobrowser.api.TabRecord
import org.servobrowser.browser.ui.theme.BrowserIcons
import org.servobrowser.browser.ui.theme.LocalBrowserPalette

@Composable
fun BottomAddressBar(
    tab: TabRecord?,
    tabCount: Int,
    minimalUrlBar: Boolean,
    adblockEnabled: Boolean,
    isSiteAllowed: Boolean,
    onNavigate: (String) -> Unit,
    onBack: () -> Unit,
    onForward: () -> Unit,
    onReloadOrStop: () -> Unit,
    onOpenTabs: () -> Unit,
    onOpenMenu: () -> Unit,
    onToggleShield: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalBrowserPalette.current
    val focusManager = LocalFocusManager.current
    val isPrivate = tab?.sessionMode == SessionMode.PRIVATE
    val chromeBg = if (isPrivate) palette.privateChromeSurface else palette.chromeSurface

    val rawUrl = tab?.url.orEmpty()
    val cleanUrl = if (rawUrl.equals("about:blank", ignoreCase = true)) "" else rawUrl

    var focused by remember { mutableStateOf(false) }
    var fieldValue by remember { mutableStateOf(TextFieldValue("")) }

    LaunchedEffect(cleanUrl, focused, minimalUrlBar) {
        if (!focused) {
            val shown = if (minimalUrlBar) AddressResolver.formatMinimalHost(cleanUrl) else cleanUrl
            fieldValue = TextFieldValue(shown, TextRange(shown.length))
        }
    }

    val isLoading = tab?.loadStage == LoadStage.STARTED || tab?.loadStage == LoadStage.HEAD_PARSED
    val progress = tab?.loadStage?.fraction ?: 0f
    val activeBang = remember(fieldValue.text, focused) {
        if (focused) AddressResolver.detectBangPrefix(fieldValue.text) else null
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(chromeBg)
            .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime)),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(if (isLoading) 1.25.dp else 1.dp)
                .background(palette.divider),
        ) {
            if (isLoading && progress > 0f) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(progress)
                        .height(1.25.dp)
                        .background(palette.accent),
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            ChromeActionButton(
                enabled = tab?.canGoBack == true,
                onClick = onBack,
            ) {
                Icon(
                    imageVector = BrowserIcons.ArrowBack,
                    contentDescription = "Back",
                    tint = if (tab?.canGoBack == true) palette.inkPrimary else palette.inkSecondary.copy(alpha = 0.4f),
                    modifier = Modifier.size(20.dp),
                )
            }

            if (tab?.canGoForward == true) {
                ChromeActionButton(enabled = true, onClick = onForward) {
                    Icon(
                        imageVector = BrowserIcons.ArrowForward,
                        contentDescription = "Forward",
                        tint = palette.inkPrimary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(40.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(palette.omniboxSurface)
                    .border(
                        width = 1.dp,
                        color = if (focused) palette.accent else palette.divider,
                        shape = RoundedCornerShape(8.dp),
                    )
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (activeBang != null) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(palette.accentMuted)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = activeBang,
                            color = palette.accent,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(onClick = onToggleShield)
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Icon(
                                imageVector = BrowserIcons.Shield,
                                contentDescription = "Ad and tracker shield",
                                tint = if (adblockEnabled && !isSiteAllowed) palette.accent else palette.inkSecondary,
                                modifier = Modifier.size(16.dp),
                            )
                            val blocked = tab?.totalBlockedCount ?: 0
                            if (blocked > 0 && !focused) {
                                Text(
                                    text = blocked.toString(),
                                    color = palette.inkSecondary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }
                    }
                }

                BasicTextField(
                    value = fieldValue,
                    onValueChange = { fieldValue = it },
                    singleLine = true,
                    textStyle = TextStyle(
                        color = palette.inkPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                    ),
                    cursorBrush = SolidColor(palette.accent),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Uri,
                        imeAction = ImeAction.Go,
                    ),
                    keyboardActions = KeyboardActions(
                        onGo = {
                            focusManager.clearFocus()
                            onNavigate(fieldValue.text)
                        },
                    ),
                    decorationBox = { inner ->
                        Box(
                            modifier = Modifier.weight(1f),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            if (fieldValue.text.isEmpty()) {
                                Text(
                                    text = if (isPrivate) "Private search or address" else "Search or enter address",
                                    color = palette.inkSecondary,
                                    fontSize = 14.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            inner()
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .onFocusChanged { state ->
                            val nowFocused = state.isFocused
                            if (nowFocused && !focused) {
                                fieldValue = if (cleanUrl.isEmpty()) {
                                    TextFieldValue("")
                                } else {
                                    TextFieldValue(cleanUrl, TextRange(0, cleanUrl.length))
                                }
                            }
                            focused = nowFocused
                        },
                )

                if (focused && fieldValue.text.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { fieldValue = TextFieldValue("") },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = BrowserIcons.Close,
                            contentDescription = "Clear address",
                            tint = palette.inkSecondary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                } else if (!focused && tab != null && !tab.isNewTabPage) {
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(onClick = onReloadOrStop),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = if (isLoading) BrowserIcons.Close else BrowserIcons.Refresh,
                            contentDescription = if (isLoading) "Stop" else "Reload",
                            tint = palette.inkSecondary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }

            ChromeActionButton(enabled = true, onClick = onOpenTabs) {
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .border(
                            width = 1.5.dp,
                            color = if (isPrivate) palette.accent else palette.inkPrimary,
                            shape = RoundedCornerShape(6.dp),
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = tabCount.coerceAtMost(99).toString(),
                        color = if (isPrivate) palette.accent else palette.inkPrimary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            ChromeActionButton(enabled = true, onClick = onOpenMenu) {
                Icon(
                    imageVector = BrowserIcons.More,
                    contentDescription = "Menu",
                    tint = palette.inkPrimary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
private fun ChromeActionButton(
    enabled: Boolean,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}
