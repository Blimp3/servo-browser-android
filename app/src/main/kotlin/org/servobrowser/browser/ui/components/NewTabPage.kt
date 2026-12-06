package org.servobrowser.browser.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.servobrowser.api.AddressResolver
import org.servobrowser.api.BookmarkEntry
import org.servobrowser.api.SessionMode
import org.servobrowser.browser.ui.theme.LocalBrowserPalette

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NewTabPage(
    sessionMode: SessionMode,
    bookmarks: List<BookmarkEntry>,
    onOpenUrl: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalBrowserPalette.current
    val isPrivate = sessionMode == SessionMode.PRIVATE
    val bg = if (isPrivate) palette.privateChromeSurface else palette.baseSurface

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(bg)
            .padding(horizontal = 24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = if (isPrivate) "Private session" else "Servo Browser",
                color = palette.inkPrimary,
                fontSize = 20.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = (-0.4).sp,
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = if (isPrivate) {
                    "Isolated engine process. Closing all private tabs destroys session memory and temporary storage."
                } else {
                    "Servo GPU rendering. Offline ad and tracker blocking."
                },
                color = palette.inkSecondary,
                fontSize = 13.sp,
            )

            if (!isPrivate && bookmarks.isNotEmpty()) {
                Spacer(modifier = Modifier.height(28.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    bookmarks.take(8).forEach { bookmark ->
                        val host = AddressResolver.formatMinimalHost(bookmark.url).ifBlank { bookmark.title }
                        val monogram = host.firstOrNull()?.uppercaseChar()?.toString() ?: "W"
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .width(72.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { onOpenUrl(bookmark.url) }
                                .padding(vertical = 8.dp, horizontal = 4.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(palette.omniboxSurface)
                                    .border(1.dp, palette.divider, RoundedCornerShape(8.dp)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = monogram,
                                    color = palette.accent,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = bookmark.title.ifBlank { host },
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
