package com.lagradost.cloudstream3.desktop.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.desktop.ui.LocalHazeState
import com.lagradost.cloudstream3.desktop.ui.badges.CardMetadataConfig
import com.lagradost.cloudstream3.desktop.ui.badges.CardTitleSanitizer
import com.lagradost.cloudstream3.desktop.ui.screens.downloads.formatBytes
import com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig
import com.lagradost.cloudstream3.desktop.utils.ImageUtils
import com.lagradost.cloudstream3.fixUrlNull
import com.lagradost.player.impl.PlayerLinkHandler
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun ContextMenuOverlay() {
    val state = GlobalContextMenuState
    var isOverlayMounted by remember { mutableStateOf(state.isActive) }
    if (state.isActive && !isOverlayMounted) {
        isOverlayMounted = true
    }

    val scrimProgress = remember { Animatable(0f) }
    val cardZoomProgress = remember { Animatable(0f) }
    val headerProgress = remember { Animatable(0f) }
    val menuProgress = remember { Animatable(0f) }

    var rootOrigin by remember { mutableStateOf(Offset.Zero) }
    var slotBounds by remember { mutableStateOf<Rect?>(null) }

    LaunchedEffect(state.isActive, state.invocationId) {
        if (!state.isActive) {
            if (!isOverlayMounted) return@LaunchedEffect
            coroutineScope {
                launch { menuProgress.animateTo(0f, tween(durationMillis = 120, easing = FastOutSlowInEasing)) }
                launch { headerProgress.animateTo(0f, tween(durationMillis = 110, easing = FastOutSlowInEasing)) }
                launch {
                    delay(35)
                    scrimProgress.animateTo(0f, tween(durationMillis = 190, easing = FastOutSlowInEasing))
                }
                launch {
                    cardZoomProgress.animateTo(
                        0f,
                        spring(
                            dampingRatio = Spring.DampingRatioNoBouncy,
                            stiffness = 500f,
                            visibilityThreshold = 0.0005f,
                        ),
                    )
                }
            }
            if (!state.isActive) {
                state.clear()
                slotBounds = null
                isOverlayMounted = false
            }
        }
    }

    LaunchedEffect(state.isActive, state.invocationId, slotBounds != null) {
        if (state.isActive && slotBounds != null) {
            scrimProgress.snapTo(0f)
            cardZoomProgress.snapTo(0f)
            headerProgress.snapTo(0f)
            menuProgress.snapTo(0f)
            coroutineScope {
                launch {
                    scrimProgress.animateTo(1f, tween(durationMillis = 230, easing = FastOutSlowInEasing))
                }
                launch {
                    cardZoomProgress.animateTo(
                        1f,
                        spring(
                            dampingRatio = Spring.DampingRatioNoBouncy,
                            stiffness = 350f,
                            visibilityThreshold = 0.0005f,
                        ),
                    )
                }
                launch {
                    delay(50)
                    headerProgress.animateTo(
                        1f,
                        spring(
                            dampingRatio = 0.80f,
                            stiffness = 410f,
                            visibilityThreshold = 0.001f,
                        ),
                    )
                }
                launch {
                    delay(85)
                    menuProgress.animateTo(
                        1f,
                        spring(
                            dampingRatio = 0.82f,
                            stiffness = 420f,
                            visibilityThreshold = 0.001f,
                        ),
                    )
                }
            }
        }
    }

    if (isOverlayMounted) {
        val isEpisode = state.menuType == ContextMenuType.EPISODE ||
            state.menuType == ContextMenuType.WATCH_HISTORY ||
            (state.menuType == ContextMenuType.DOWNLOAD && state.downloadTask?.isMovie == false)

        val posterUrl = if (state.menuType == ContextMenuType.POSTER) {
            state.searchResponse?.posterUrl
        } else if (state.menuType == ContextMenuType.WATCH_HISTORY) {
            val wh = state.watchHistory
            val provider = state.provider
            val raw = provider?.fixUrlNull(wh?.episodeThumbnailUrl) ?: wh?.episodeThumbnailUrl
                ?: wh?.screenshotUrl
                ?: provider?.fixUrlNull(wh?.posterUrl) ?: wh?.posterUrl
            ImageUtils.enhancePosterUrl(raw) ?: raw
        } else if (state.menuType == ContextMenuType.BOOKMARK) {
            state.bookmark?.posterUrl
        } else if (state.menuType == ContextMenuType.DOWNLOAD) {
            state.downloadTask?.posterUrl ?: state.downloadTask?.backdropUrl
        } else {
            state.episode?.posterUrl ?: state.loadResponse?.posterUrl
        }

        val isCleanMode by AppearanceConfig.cleanModeEnabled.collectAsState()
        val amoledMode by AppearanceConfig.amoledMode.collectAsState()
        val hideProviderNames by AppearanceConfig.hideProviderNames.collectAsState()
        val autoCleanTitles by CardMetadataConfig.autoCleanTitles.collectAsState()

        val rawTitleText = if (state.menuType == ContextMenuType.POSTER) {
            state.searchResponse?.name
        } else if (state.menuType == ContextMenuType.WATCH_HISTORY) {
            state.watchHistory?.showName
        } else if (state.menuType == ContextMenuType.BOOKMARK) {
            state.bookmark?.name
        } else if (state.menuType == ContextMenuType.DOWNLOAD) {
            state.downloadTask?.showName
        } else {
            state.episode?.let { ep ->
                val rawTitle = ep.name ?: "Episode ${ep.episode ?: "?"}"
                val titleCleaned = rawTitle
                    .replace(Regex("^(?i)(E[0-9]+[\\s\\-:]*)+"), "")
                    .replace(Regex("^(?i)(Episode[\\s]*[0-9]+[\\s\\-:]*)+"), "")
                    .trim()
                if (titleCleaned.isBlank()) "Episode ${ep.episode ?: "?"}" else titleCleaned
            }
        }

        val titleText = remember(rawTitleText, autoCleanTitles, isCleanMode) {
            if (rawTitleText == null) {
                null
            } else if (autoCleanTitles || isCleanMode) {
                CardTitleSanitizer.sanitize(rawTitleText, autoClean = true).displayTitle
            } else {
                rawTitleText
            }
        }

        val curDownloadTask = state.downloadTask
        val curEpisode = state.episode
        val curWatchHistory = state.watchHistory
        val curBookmark = state.bookmark
        val curProvider = state.provider
        val curSearchResponse = state.searchResponse
        val subtitleText = if (state.menuType == ContextMenuType.DOWNLOAD && curDownloadTask != null) {
            val task = curDownloadTask
            if (!task.isMovie) {
                val epClean = task.cleanEpisodeTitle
                "S${task.season ?: 1} E${task.episode ?: 1}${if (!epClean.isNullOrBlank()) " • $epClean" else ""}"
            } else {
                "${task.quality}p • ${formatBytes(task.downloadedBytes)}"
            }
        } else if (state.menuType == ContextMenuType.EPISODE && curEpisode != null) {
            val ep = curEpisode
            if (ep.season != null && ep.episode != null) "S${ep.season} E${ep.episode}" else ep.episode?.let { "Episode $it" } ?: ""
        } else if (state.menuType == ContextMenuType.WATCH_HISTORY && curWatchHistory != null) {
            val wh = curWatchHistory
            val ep = wh.episode
            val s = wh.season
            val epName = wh.episodeName
            val epPrefix = if (s != null && ep != null) "S$s E$ep" else ep?.let { "Episode $it" }
            if (epPrefix != null && !epName.isNullOrBlank()) {
                "$epPrefix • $epName"
            } else if (epPrefix != null) {
                epPrefix
            } else if (!epName.isNullOrBlank()) {
                epName
            } else if (hideProviderNames || isCleanMode) {
                ""
            } else {
                wh.apiName
            }
        } else if (state.menuType == ContextMenuType.BOOKMARK && curBookmark != null) {
            if (hideProviderNames || isCleanMode) {
                ""
            } else if (curProvider != null) {
                curProvider.name
            } else {
                "${curBookmark.apiName} (Missing Provider)"
            }
        } else if (state.menuType == ContextMenuType.POSTER && curSearchResponse != null) {
            val item = curSearchResponse
            val typeStr = when (item.type) {
                TvType.TvSeries -> "TV Series"
                TvType.Movie -> "Movie"
                TvType.Anime -> "Anime"
                TvType.OVA -> "OVA"
                TvType.AnimeMovie -> "Anime Movie"
                TvType.Cartoon -> "Cartoon"
                TvType.Documentary -> "Documentary"
                TvType.Live -> "Live Stream"
                TvType.NSFW -> "18+"
                else -> null
            }
            val year = (item as? com.lagradost.cloudstream3.MovieSearchResponse)?.year
                ?: (item as? com.lagradost.cloudstream3.TvSeriesSearchResponse)?.year
                ?: (item as? com.lagradost.cloudstream3.AnimeSearchResponse)?.year
                ?: (rawTitleText?.let { CardTitleSanitizer.sanitize(it).year })
            val yearStr = year?.toString()
            val combinedMeta = listOfNotNull(typeStr, yearStr).joinToString(" • ")
            if (combinedMeta.isNotBlank()) {
                combinedMeta
            } else if (hideProviderNames || isCleanMode) {
                ""
            } else {
                state.provider?.name ?: ""
            }
        } else {
            ""
        }

        val progress = if (state.menuType == ContextMenuType.EPISODE && state.episode != null) {
            val history = state.watchHistory
            if (history != null && history.duration > 0) {
                if (PlayerLinkHandler.isCompleted(history.position, history.duration)) {
                    1f
                } else {
                    (history.position.toFloat() / history.duration.toFloat()).coerceIn(0f, 1f)
                }
            } else {
                0f
            }
        } else if (state.menuType == ContextMenuType.WATCH_HISTORY && curWatchHistory != null) {
            val history = curWatchHistory
            if (history.duration > 0) {
                if (PlayerLinkHandler.isCompleted(history.position, history.duration)) {
                    1f
                } else {
                    (history.position.toFloat() / history.duration.toFloat()).coerceIn(0f, 1f)
                }
            } else {
                0f
            }
        } else {
            0f
        }
        val isWatched = progress > 0.9f
        val ep = state.episode

        val epDate = remember(ep?.description) {
            ep?.description?.let { desc ->
                Regex("\\|\\|DATE:(.*?)\\|\\|").find(desc)?.groupValues?.getOrNull(1)
            }
        }
        val epCleanPlot = remember(ep?.description, state.watchHistory?.episodeDescription) {
            val desc = ep?.description ?: state.watchHistory?.episodeDescription
            desc?.replace(Regex("\\|\\|DATE:.*?\\|\\|"), "")?.trim()?.takeIf { it.isNotBlank() }
        }
        val epRuntimeText = remember(ep?.runTime) {
            ep?.runTime?.let { "${it}m" }
        }
        val timeLeftText = remember(state.watchHistory, progress, isWatched) {
            val wh = state.watchHistory
            if (!isWatched && wh != null && wh.duration > 0 && progress > 0f) {
                val leftSeconds = maxOf(0L, wh.duration - wh.position)
                val leftMins = leftSeconds / 60L
                when {
                    leftMins >= 60 -> "${leftMins / 60}h ${leftMins % 60}m left"
                    leftMins > 0 -> "${leftMins}m left"
                    else -> "<1m left"
                }
            } else {
                null
            }
        }

        val performanceModeEnabled by AppearanceConfig.performanceModeEnabled.collectAsState()
        val hazeState = LocalHazeState.current
        val hazeModifier = if (hazeState != null && !amoledMode && !performanceModeEnabled) {
            Modifier.hazeEffect(
                state = hazeState,
                style = HazeStyle(
                    blurRadius = 34.dp,
                    tint = HazeTint(Color.Black.copy(alpha = 0.46f)),
                ),
            )
        } else {
            Modifier.background(Color.Black.copy(alpha = if (amoledMode || performanceModeEnabled) 0.88f else 0.56f))
        }

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .onGloballyPositioned { coordinates ->
                    rootOrigin = coordinates.positionInWindow()
                },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = scrimProgress.value.coerceIn(0f, 1f) }
                    .then(hazeModifier),
            )

            FocusLayerBoundary(
                active = state.isActive,
                trapFocus = true,
                requestFocusWhenActive = true,
                modifier = Modifier
                    .fillMaxSize()
                    .handleEscapeKey(enabled = state.isActive) { state.dismiss() }
                    .desktopDirectionalFocusNavigation(enabled = state.isActive),
            ) {
            val screenMaxHeight = this@BoxWithConstraints.maxHeight

            val anchorBounds = state.bounds
            val anchorAspect = anchorBounds
                .takeIf { it != Rect.Zero && it.width > 0f && it.height > 0f }
                ?.let { (it.width / it.height).coerceIn(0.55f, 2.0f) }
            val useLandscapeCard = isEpisode || (anchorAspect != null && anchorAspect >= 1.15f)

            // Sizable dimensions adapt dynamically to available window height
            val posterHeight: Dp
            val posterWidth: Dp
            val actionCardWidth: Dp
            if (useLandscapeCard) {
                val targetHeight = (screenMaxHeight * 0.28f).coerceIn(190.dp, 252.dp)
                posterWidth = (targetHeight * 16f / 9f)
                    .coerceAtMost(this@BoxWithConstraints.maxWidth * 0.78f)
                    .coerceIn(338.dp, 448.dp)
                posterHeight = posterWidth * 9f / 16f
                actionCardWidth = posterWidth
            } else {
                posterHeight = (screenMaxHeight * 0.44f).coerceIn(300.dp, 440.dp)
                posterWidth = posterHeight * 2f / 3f
                actionCardWidth = min(280.dp, posterWidth.coerceAtLeast(260.dp))
            }

            val cardCornerRadius = remember(useLandscapeCard, posterHeight) {
                if (useLandscapeCard) {
                    (posterHeight * 0.055f).coerceIn(14.dp, 16.dp)
                } else {
                    (posterHeight * 0.052f).coerceIn(18.dp, 22.dp)
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .then(
                        if (state.isActive) {
                            Modifier.nonFocusableTap { state.dismiss() }
                        } else {
                            Modifier
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    modifier = Modifier
                        .wrapContentSize()
                        .padding(vertical = 24.dp)
                        .nonFocusableTap {},
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    // Placeholder slot measuring exact resting bounds of the zoomed card.
                    Box(
                        modifier = Modifier
                            .size(width = posterWidth, height = posterHeight)
                            .onGloballyPositioned { coordinates ->
                                slotBounds = coordinates.boundsInWindow()
                            },
                    )

                    Spacer(modifier = Modifier.height(14.dp))

                    ContextMenuHeaderMeta(
                        isEpisode = isEpisode,
                        epDate = epDate,
                        epRuntimeText = epRuntimeText,
                        isWatched = isWatched,
                        posterWidth = posterWidth,
                        actionCardWidth = actionCardWidth,
                        titleText = titleText,
                        subtitleText = subtitleText,
                        epCleanPlot = epCleanPlot,
                        isAntiSpoiler = state.isAntiSpoiler,
                        headerProgress = { headerProgress.value },
                    )

                    Spacer(modifier = Modifier.height(if (isEpisode) 12.dp else 14.dp))

                    // 3. Floating Rounded Action List Pill
                    val actionShape = remember { RoundedCornerShape(18.dp) }
                    Surface(
                        modifier = Modifier
                            .testTag("context_menu_actions_card")
                            .width(actionCardWidth)
                            .wrapContentHeight()
                            .graphicsLayer {
                                val raw = menuProgress.value
                                val clamped = raw.coerceIn(0f, 1f)
                                alpha = clamped
                                val scale = 0.78f + 0.22f * raw
                                scaleX = scale
                                scaleY = scale
                                transformOrigin = TransformOrigin(0.5f, 0f)
                                translationY = (1f - clamped) * 10.dp.toPx()
                                shape = actionShape
                                clip = false
                                shadowElevation = 18.dp.toPx() * clamped
                            }
                            .border(
                                width = 1.dp,
                                brush = Brush.verticalGradient(
                                    colors = listOf(
                                        Color.White.copy(alpha = 0.20f),
                                        Color.White.copy(alpha = 0.08f),
                                        Color.White.copy(alpha = 0.03f),
                                    ),
                                ),
                                shape = actionShape,
                            ),
                        shape = actionShape,
                        color = if (amoledMode) {
                            Color(0xFF0A0A0D).copy(alpha = 0.96f)
                        } else {
                            Color(0xFF1A1B1F).copy(alpha = 0.93f)
                        },
                        tonalElevation = 0.dp,
                        shadowElevation = 0.dp,
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 6.dp),
                        ) {
                            when (state.menuType) {
                                ContextMenuType.POSTER -> PosterContextMenuActions(state)
                                ContextMenuType.WATCH_HISTORY -> WatchHistoryContextMenuActions(state, progress)
                                ContextMenuType.BOOKMARK -> BookmarkContextMenuActions(state)
                                ContextMenuType.DOWNLOAD -> DownloadContextMenuActions(state)
                                ContextMenuType.EPISODE -> EpisodeContextMenuActions(state, isWatched, progress)
                            }
                        }
                    }
                }
            }

            // Travelling poster/thumbnail card interpolated from clicked window bounds into slot.
            Box(
                modifier = Modifier
                    .align(AbsoluteAlignment.TopLeft)
                    .size(width = posterWidth, height = posterHeight)
                    .graphicsLayer {
                        val slot = slotBounds
                        if (slot == null || slot.width <= 0f || slot.height <= 0f) {
                            alpha = 0f
                            return@graphicsLayer
                        }
                        val progress = cardZoomProgress.value
                        val clamped = progress.coerceIn(0f, 1f)
                        val anchor = state.bounds
                        val hasAnchor = anchor != Rect.Zero && anchor.width > 0f && anchor.height > 0f
                        val start = if (hasAnchor) anchor else slot.scaleAboutCenter(0.84f)
                        val startScaleX = start.width / slot.width
                        val startScaleY = start.height / slot.height
                        scaleX = lerpFloat(startScaleX, 1f, progress)
                        scaleY = lerpFloat(startScaleY, 1f, progress)
                        transformOrigin = TransformOrigin(0f, 0f)
                        translationX = lerpFloat(start.left, slot.left, progress) - rootOrigin.x
                        translationY = lerpFloat(start.top, slot.top, progress) - rootOrigin.y
                        alpha = if (hasAnchor) (clamped / 0.08f).coerceIn(0f, 1f) else clamped
                        shape = RoundedCornerShape(cardCornerRadius.toPx())
                        clip = false
                        shadowElevation = 24.dp.toPx() * clamped
                    },
            ) {
                ContextMenuThumbnailCard(
                    isEpisode = isEpisode,
                    posterUrl = posterUrl,
                    isWatched = isWatched,
                    progress = progress,
                    timeLeftText = timeLeftText,
                    cardCornerRadius = cardCornerRadius,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            }
        }
    }
}

private fun lerpFloat(start: Float, stop: Float, fraction: Float): Float =
    start + (stop - start) * fraction

private fun Rect.scaleAboutCenter(factor: Float): Rect {
    val newWidth = width * factor
    val newHeight = height * factor
    return Rect(
        offset = Offset(center.x - newWidth / 2f, center.y - newHeight / 2f),
        size = Size(newWidth, newHeight),
    )
}
