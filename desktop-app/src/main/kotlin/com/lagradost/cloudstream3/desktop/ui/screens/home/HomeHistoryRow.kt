package com.lagradost.cloudstream3.desktop.ui.screens.home

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.desktop.data.history.findWatchHistoryProvider
import com.lagradost.cloudstream3.desktop.ui.badges.CardMetadataConfig
import com.lagradost.cloudstream3.desktop.ui.components.CategoryRowWithHeader
import com.lagradost.cloudstream3.desktop.ui.components.CloudstreamAlertDialog
import com.lagradost.cloudstream3.desktop.ui.components.DesktopTextButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopUi
import com.lagradost.cloudstream3.desktop.ui.components.WatchHistoryCard
import com.lagradost.cloudstream3.desktop.ui.components.WatchHistoryCardDetailed
import com.lagradost.cloudstream3.desktop.ui.components.WatchHistoryCardWide
import com.lagradost.cloudstream3.desktop.ui.screens.history.WatchHistoryNavigation
import com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig
import com.lagradost.common.storage.WatchHistory

@Composable
internal fun HomeHistoryRow(
    historyList: List<WatchHistory>,
    providers: List<MainAPI>,
    onClearHistory: () -> Unit,
    onRemoveHistoryItem: (String) -> Unit,
    onViewAllClick: () -> Unit,
    navigation: WatchHistoryNavigation,
) {
    var retainedHistory by remember { mutableStateOf(historyList) }
    LaunchedEffect(historyList) {
        if (historyList.isNotEmpty()) {
            retainedHistory = historyList
        }
    }

    val showContinueWatching by com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig.showContinueWatching.collectAsState()

    androidx.compose.animation.AnimatedVisibility(
        visible = showContinueWatching && historyList.isNotEmpty(),
        enter = androidx.compose.animation.expandVertically() + androidx.compose.animation.fadeIn(),
        exit = androidx.compose.animation.shrinkVertically() + androidx.compose.animation.fadeOut(),
    ) {
        var showClearConfirmDialog by remember { mutableStateOf(false) }

        CloudstreamAlertDialog(
            show = showClearConfirmDialog,
            onDismissRequest = { showClearConfirmDialog = false },
            title = { Text("Clear Watch History?") },
            text = { Text("This will permanently remove all your watch history. You won't be able to resume anything from here.") },
            confirmButton = {
                DesktopTextButton(
                    onClick = {
                        showClearConfirmDialog = false
                        onClearHistory()
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) { Text("Clear All") }
            },
            dismissButton = {
                DesktopTextButton(onClick = { showClearConfirmDialog = false }) { Text("Cancel") }
            },
        )

        val dockPosition by com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig.dockPosition.collectAsState()
        val continueWatchingStyle by com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig.continueWatchingStyle.collectAsState()
        val posterWidthDp by com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig.posterWidthDp.collectAsState()
        val homeVerticalSpacingDp by com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig.homeVerticalSpacingDp.collectAsState()
        val paddingStart = if (dockPosition == com.lagradost.cloudstream3.desktop.ui.DockPosition.LEFT) 88.dp else 22.dp
        val paddingEnd = if (dockPosition == com.lagradost.cloudstream3.desktop.ui.DockPosition.RIGHT) 88.dp else 22.dp

        androidx.compose.foundation.layout.BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val isCompact = maxWidth < 600.dp
            val effectivePaddingStart = if (isCompact) 8.dp else paddingStart
            val effectivePaddingEnd = if (isCompact) 8.dp else paddingEnd
            val currentList = if (historyList.isNotEmpty()) historyList else retainedHistory

            val providerBadgeDisplayMode by AppearanceConfig.providerBadgeDisplayMode.collectAsState()
            val autoCleanTitles by CardMetadataConfig.autoCleanTitles.collectAsState()
            val isCleanMode by AppearanceConfig.cleanModeEnabled.collectAsState()

            val providerMap = remember(currentList, providers) {
                currentList.associate { it.parentId to findWatchHistoryProvider(it, providers) }
            }

            CategoryRowWithHeader(
                title = "Continue Watching",
                itemCount = currentList.size,
                onViewAll = onViewAllClick,
                rowContentPadding = androidx.compose.foundation.layout.PaddingValues(
                    start = effectivePaddingStart,
                    end = effectivePaddingEnd,
                    top = if (isCompact) 4.dp else (4.dp + (homeVerticalSpacingDp * 0.25f).dp),
                    bottom = if (isCompact) 4.dp else (4.dp + (homeVerticalSpacingDp * 0.25f).dp),
                ),
                headerPadding = androidx.compose.foundation.layout.PaddingValues(
                    start = effectivePaddingStart,
                    end = effectivePaddingEnd,
                    top = (4.dp + (homeVerticalSpacingDp * 0.35f).dp),
                    bottom = 4.dp,
                ),
                trailingHeaderExtra = if (!isCompact) {
                    {
                        DesktopTextButton(onClick = { showClearConfirmDialog = true }) {
                            Text("Clear History", color = DesktopUi.TextMuted)
                        }
                    }
                } else {
                    null
                },
            ) {
                items(currentList.size, key = { index -> "${currentList[index].parentId}_$index" }) { index ->
                    val history = currentList[index]
                    val provider = providerMap[history.parentId]
                    val onOpen = { navigation.open(history, autoPlay = false) }
                    val onPlay = { navigation.open(history, autoPlay = true) }
                    val onRelink = onOpen.takeIf { provider == null && navigation.isMissing(history) }
                    val isLoading = navigation.isLoading(history)

                    when (continueWatchingStyle) {
                        com.lagradost.cloudstream3.desktop.ui.theme.ContinueWatchingStyle.PREMIUM -> {
                            val cardWidth = if (isCompact) 280.dp else 340.dp
                            val cardHeight = if (isCompact) 125.dp else 140.dp
                            WatchHistoryCardWide(
                                modifier = Modifier.animateItem().width(cardWidth).height(cardHeight),
                                history = history,
                                provider = provider,
                                providerBadgeDisplayMode = providerBadgeDisplayMode,
                                autoCleanTitles = autoCleanTitles,
                                isCleanMode = isCleanMode,
                                isLoading = isLoading,
                                onRemove = { onRemoveHistoryItem(history.parentId) },
                                onReLink = onRelink,
                                onClick = onOpen,
                                onPlayClick = onPlay,
                            )
                        }
                        com.lagradost.cloudstream3.desktop.ui.theme.ContinueWatchingStyle.DETAILED -> {
                            val cardWidth = if (isCompact) 280.dp else 350.dp
                            val cardHeight = if (isCompact) 105.dp else 115.dp
                            WatchHistoryCardDetailed(
                                modifier = Modifier.animateItem().width(cardWidth).height(cardHeight),
                                history = history,
                                provider = provider,
                                autoCleanTitles = autoCleanTitles,
                                isCleanMode = isCleanMode,
                                isLoading = isLoading,
                                onRemove = { onRemoveHistoryItem(history.parentId) },
                                onReLink = onRelink,
                                onClick = onOpen,
                                onPlayClick = onPlay,
                            )
                        }
                        com.lagradost.cloudstream3.desktop.ui.theme.ContinueWatchingStyle.THUMBNAIL -> {
                            val cardWidth = if (isCompact) 230.dp else 380.dp
                            val cardHeight = cardWidth * 9f / 16f
                            WatchHistoryCard(
                                modifier = Modifier.animateItem().width(cardWidth).height(cardHeight),
                                history = history,
                                provider = provider,
                                providerBadgeDisplayMode = providerBadgeDisplayMode,
                                autoCleanTitles = autoCleanTitles,
                                isCleanMode = isCleanMode,
                                isLoading = isLoading,
                                onRemove = { onRemoveHistoryItem(history.parentId) },
                                onReLink = onRelink,
                                onClick = onOpen,
                                onPlayClick = onPlay,
                            )
                        }
                    }
                }
            }
        }
    }
}
