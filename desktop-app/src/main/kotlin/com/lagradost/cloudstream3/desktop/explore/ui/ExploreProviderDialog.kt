package com.lagradost.cloudstream3.desktop.explore.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import com.lagradost.cloudstream3.desktop.explore.models.ExploreItem
import com.lagradost.cloudstream3.desktop.explore.models.ProviderMatch
import com.lagradost.cloudstream3.desktop.ui.components.CloudstreamCustomDialog
import com.lagradost.cloudstream3.desktop.ui.components.LocalDesktopTheme
import com.lagradost.common.storage.WatchHistory

@Composable
fun ExploreProviderDialog(
    item: ExploreItem?,
    matches: List<ProviderMatch>,
    isSearching: Boolean,
    watchHistory: WatchHistory? = null,
    characterOrJob: String? = null,
    onDismissRequest: () -> Unit,
    onSelectMatch: ((ProviderMatch) -> Unit)? = null,
    onOpenDetails: ((providerName: String, url: String, title: String) -> Unit)? = null,
    onOpenAddonMode: ((ExploreItem) -> Unit)? = null,
    onNavigateToExtensions: ((initialTab: Int) -> Unit)? = null,
    onRefresh: (() -> Unit)? = null,
) {
    if (item == null) return

    val theme = LocalDesktopTheme.current
    val rating = key(item.id, item.type) { rememberPickerRating(item, isSearching) }
    val dialogBg = if (theme.isAmoled) Color.Black else theme.Background

    val handleSelect: (ProviderMatch) -> Unit = { match ->
        if (onSelectMatch != null) onSelectMatch(match)
        else onOpenDetails?.invoke(match.providerName, match.searchResponse.url, match.displayTitle)
    }

    CloudstreamCustomDialog(
        show = true,
        onDismissRequest = onDismissRequest,
        containerColor = dialogBg,
        modifier = Modifier
            .widthIn(max = 1480.dp)
            .fillMaxWidth(0.88f)
            .heightIn(max = 920.dp)
            .fillMaxHeight(0.86f),
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val wide = maxWidth >= 760.dp
            WatchPickerBackdrop(
                url = item.backgroundUrl?.takeIf { it.isNotBlank() && it != item.posterUrl },
                base = dialogBg,
                wide = wide,
                modifier = Modifier.matchParentSize(),
            )
            val preview: @Composable (Modifier, Boolean) -> Unit = { modifier, compact ->
                ExploreProviderMediaPane(
                    item, watchHistory, characterOrJob, onOpenAddonMode, onNavigateToExtensions, onDismissRequest,
                    modifier = modifier, compact = compact, rating = rating,
                )
            }
            val results: @Composable (Modifier) -> Unit = { modifier ->
                ExploreProviderSourcesPane(
                    item, matches, isSearching, onDismissRequest, handleSelect, onNavigateToExtensions,
                    modifier = modifier, onRefresh = onRefresh,
                )
            }
            if (wide) {
                val previewWidth = (maxWidth * 0.37f).coerceIn(280.dp, 440.dp)
                val compactPreview = maxHeight < 610.dp
                Row(
                    Modifier.fillMaxSize().padding(start = 32.dp, top = 30.dp, end = 22.dp, bottom = 22.dp),
                    horizontalArrangement = Arrangement.spacedBy(28.dp),
                ) {
                    preview(Modifier.width(previewWidth).fillMaxHeight(), compactPreview)
                    results(Modifier.weight(1f).fillMaxHeight().padding(top = 42.dp))
                }
            } else {
                val previewHeight = maxHeight * 0.43f
                Column(
                    Modifier.fillMaxSize().padding(start = 14.dp, top = 54.dp, end = 14.dp, bottom = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    preview(Modifier.fillMaxWidth().heightIn(max = previewHeight), true)
                    results(Modifier.fillMaxWidth().weight(1f))
                }
            }
            IconButton(
                onClick = onDismissRequest,
                modifier = Modifier.align(Alignment.TopEnd).padding(12.dp)
                    .background(theme.SurfaceElevated.copy(alpha = 0.95f), CircleShape),
            ) {
                Icon(Icons.Default.Close, contentDescription = "Close", tint = theme.TextPrimary)
            }
        }
    }
}

@Composable
private fun WatchPickerBackdrop(url: String?, base: Color, wide: Boolean, modifier: Modifier = Modifier) {
    val theme = LocalDesktopTheme.current
    val context = LocalPlatformContext.current
    val accent = MaterialTheme.colorScheme.primary
    Box(modifier) {
        if (url != null) {
            val request = remember(context, url) { ImageRequest.Builder(context).data(url).size(1120, 630).build() }
            AsyncImage(
                model = request,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alignment = Alignment.TopStart,
                modifier = Modifier.matchParentSize(),
            )
            Box(Modifier.matchParentSize().background(Brush.verticalGradient(
                0f to base.copy(alpha = if (theme.isAmoled) 0.65f else 0.55f),
                0.55f to base.copy(alpha = 0.85f),
                1f to base,
            )))
            if (wide) {
                Box(Modifier.matchParentSize().background(Brush.horizontalGradient(
                    0f to Color.Transparent,
                    0.43f to base.copy(alpha = 0.30f),
                    0.90f to base,
                )))
            }
        }
        Box(Modifier.matchParentSize().background(Brush.linearGradient(listOf(
            accent.copy(alpha = if (theme.isAmoled) 0.085f else 0.15f),
            Color.Transparent,
            accent.copy(alpha = 0.04f),
        ))))
    }
}
