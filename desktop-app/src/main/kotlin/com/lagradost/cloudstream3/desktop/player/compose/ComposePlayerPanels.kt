package com.lagradost.cloudstream3.desktop.player.compose

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.lagradost.cloudstream3.Episode
import com.lagradost.cloudstream3.desktop.player.PlayerConfig
import com.lagradost.cloudstream3.desktop.player.QualityDataHelper
import com.lagradost.cloudstream3.desktop.player.SubtitleExtractionService
import com.lagradost.cloudstream3.desktop.ui.screens.details.EpisodeHistoryLookup
import com.lagradost.cloudstream3.desktop.ui.screens.details.parseEpisodeReleaseStatus
import com.lagradost.cloudstream3.desktop.ui.screens.player.LinkCache
import com.lagradost.cloudstream3.desktop.ui.screens.player.PlayerState
import com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig
import com.lagradost.cloudstream3.desktop.utils.ExternalLinkHandler
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.common.storage.DesktopDataStore
import com.lagradost.player.impl.PlayerLinkHandler
import com.lagradost.player.impl.proxy.ProxyTrack
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.awt.FileDialog
import java.io.File
import java.util.Locale

private val SPEED_OPTIONS = listOf(0.25f, 0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f, 3.0f)
private val ZOOM_PILLS = listOf(0f to "1.0x", 0.25f to "1.25x", 0.5f to "1.5x", 1.0f to "2.0x", 2.0f to "3.0x")
private val ASPECT_OPTIONS = listOf("original" to "Fit", "fill" to "Fill", "stretch" to "Stretch", "16:9" to "16:9", "4:3" to "4:3")

@Composable
internal fun QualityServerModal(
    hazeState: HazeState,
    links: List<ExtractorLink>,
    currentLinkIndex: Int,
    failedLinks: Map<Int, String>,
    videoTracks: List<PlayerState.VideoTrack>,
    proxyVideoTracks: List<ProxyTrack>,
    activeLazyVideoTrackUrl: String?,
    onSelectVideoTrack: (Int) -> Unit,
    onSelectLazyVideoTrack: (ProxyTrack) -> Unit,
    onSelectLink: (String) -> Unit,
    onClose: () -> Unit,
) {
    val accent = MaterialTheme.colorScheme.primary
    val qualities = remember(links) { links.map { it.quality }.filter { it > 0 }.distinct().sortedDescending() }
    var filterQuality by remember { mutableStateOf<Int?>(null) }
    val filteredLinks = remember(links, filterQuality) {
        if (filterQuality == null) links.mapIndexed { i, l -> i to l }
        else links.mapIndexedNotNull { i, l -> if (l.quality == filterQuality) i to l else null }
    }

    Box(
        modifier = Modifier
            .widthIn(min = 560.dp, max = 780.dp)
            .heightIn(max = 540.dp)
            .playerGlass(hazeState, RoundedCornerShape(18.dp), panel = true)
            .clickable(enabled = false) {}
            .padding(20.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            ModalHeader(title = "Quality & Video Servers", subtitle = "Choose a video source", onClose = onClose)
            Row(modifier = Modifier.fillMaxWidth().weight(1f, fill = false), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(modifier = Modifier.width(196.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("QUALITY", color = Color.White.copy(alpha = 0.55f), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (proxyVideoTracks.isNotEmpty()) {
                            items(proxyVideoTracks) { t ->
                                TrackOptionRow(t.name, t.url == activeLazyVideoTrackUrl) { onSelectLazyVideoTrack(t); onClose() }
                            }
                        } else if (videoTracks.isNotEmpty()) {
                            items(videoTracks) { t ->
                                TrackOptionRow(t.name, t.isSelected) { onSelectVideoTrack(t.id); onClose() }
                            }
                        } else {
                            item { Text("Auto (Default)", color = Color.White.copy(alpha = 0.6f), fontSize = 12.5.sp, modifier = Modifier.padding(8.dp)) }
                        }
                    }
                }
                Box(Modifier.width(1.dp).heightIn(min = 120.dp).fillMaxHeight().background(ComposePlayerTokens.BorderSubtle))
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("SERVERS & MIRRORS", color = Color.White.copy(alpha = 0.55f), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    if (qualities.size > 1) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            item { PlayerGlassPill("All", RoundedCornerShape(999.dp), active = filterQuality == null, onClick = { filterQuality = null }) }
                            items(qualities) { q ->
                                PlayerGlassPill(QualityDataHelper.formatQuality(q), RoundedCornerShape(999.dp), active = filterQuality == q, onClick = { filterQuality = q })
                            }
                        }
                    }
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        items(filteredLinks) { (idx, link) ->
                            val selected = idx == currentLinkIndex
                            val failed = failedLinks[idx] != null
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (selected) accent.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.03f))
                                    .border(1.dp, if (selected) accent.copy(alpha = 0.5f) else Color.Transparent, RoundedCornerShape(10.dp))
                                    .clickable { onSelectLink(link.url); onClose() }
                                    .padding(horizontal = 12.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = link.name,
                                    color = if (failed) Color.White.copy(alpha = 0.45f) else Color.White,
                                    fontSize = 12.5.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (link.quality > 0) {
                                    Text(QualityDataHelper.formatQuality(link.quality), color = Color.White.copy(alpha = 0.72f), fontSize = 11.sp)
                                }
                                if (failed) {
                                    Text("FAILED", color = Color(0xFFF87171), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                } else if (selected) {
                                    Icon(Icons.Default.Check, contentDescription = null, tint = accent, modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Click any source to swap in place", color = Color.White.copy(alpha = 0.45f), fontSize = 11.sp)
                Text("Esc to close", color = Color.White.copy(alpha = 0.45f), fontSize = 11.sp)
            }
        }
    }
}

@Composable
internal fun AudioSubsModal(
    hazeState: HazeState,
    defaultTitle: String,
    defaultSeason: Int?,
    defaultEpisode: Int?,
    imdbId: String?,
    audioTracks: List<PlayerState.VideoTrack>,
    proxyAudioTracks: List<ProxyTrack>,
    activeLazyAudioTrackUrl: String?,
    subtitleTracks: List<PlayerState.VideoTrack>,
    proxySubtitleTracks: List<ProxyTrack>,
    autoFetchedSubtitles: List<PlayerState.LazyTrack>,
    onSelectAudio: (Int) -> Unit,
    onSelectLazyAudio: (ProxyTrack) -> Unit,
    onSelectSubtitle: (Int?) -> Unit,
    onSelectExternalSubtitle: (String) -> Unit,
    onOpenCustomizeSubs: () -> Unit,
    onOpenAudioSettings: () -> Unit,
    onClose: () -> Unit,
) {
    var searchMode by remember { mutableStateOf(false) }
    var query by remember(defaultTitle) { mutableStateOf(defaultTitle.substringBefore(" - S").trim()) }
    var lang by remember { mutableStateOf("en") }
    var seasonText by remember(defaultSeason) { mutableStateOf(defaultSeason?.toString().orEmpty()) }
    var episodeText by remember(defaultEpisode) { mutableStateOf(defaultEpisode?.toString().orEmpty()) }
    var searching by remember { mutableStateOf(false) }
    var searchResults by remember { mutableStateOf<List<Map<String, Any?>>>(emptyList()) }
    var searchStatus by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    Box(
        modifier = Modifier
            .widthIn(min = 560.dp, max = 820.dp)
            .heightIn(max = 580.dp)
            .playerGlass(hazeState, RoundedCornerShape(18.dp), panel = true)
            .clickable(enabled = false) {}
            .padding(20.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (!searchMode) {
                ModalHeader(title = "Audio & Subtitle Tracks", subtitle = "Choose audio language and subtitle display", onClose = onClose)
                Row(modifier = Modifier.fillMaxWidth().weight(1f, fill = false), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Column(modifier = Modifier.width(240.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("AUDIO", color = Color.White.copy(alpha = 0.55f), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (audioTracks.isEmpty() && proxyAudioTracks.isEmpty()) {
                                item { Text("No audio tracks", color = Color.White.copy(alpha = 0.5f), fontSize = 12.5.sp, modifier = Modifier.padding(8.dp)) }
                            }
                            items(audioTracks) { t -> TrackOptionRow(t.name, t.isSelected) { onSelectAudio(t.id) } }
                            items(proxyAudioTracks) { t -> TrackOptionRow(t.name, t.url == activeLazyAudioTrackUrl) { onSelectLazyAudio(t) } }
                        }
                    }
                    Box(Modifier.width(1.dp).heightIn(min = 120.dp).fillMaxHeight().background(ComposePlayerTokens.BorderSubtle))
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("SUBTITLES", color = Color.White.copy(alpha = 0.55f), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            PlayerGlassPill("Upload", RoundedCornerShape(8.dp), leadingIcon = Icons.Default.UploadFile, onClick = {
                                val dlg = FileDialog(null as java.awt.Frame?, "Select Subtitle File", FileDialog.LOAD)
                                dlg.isVisible = true
                                val f = dlg.file; val d = dlg.directory
                                if (f != null && d != null) onSelectExternalSubtitle(File(d, f).absolutePath)
                            })
                        }
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            item { TrackOptionRow("Off", subtitleTracks.none { it.isSelected }) { onSelectSubtitle(null) } }
                            items(subtitleTracks) { t -> TrackOptionRow(t.name, t.isSelected) { onSelectSubtitle(t.id) } }
                            items(proxySubtitleTracks) { t -> TrackOptionRow(t.name, false) { onSelectExternalSubtitle(t.url) } }
                            items(autoFetchedSubtitles) { t -> TrackOptionRow(t.name, false) { onSelectExternalSubtitle(t.url) } }
                        }
                    }
                }
                // Footer action list matching #audioSubsTracksFooter
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    FooterActionRow("Search Subtitles", Icons.Default.Search) { searchMode = true }
                    FooterActionRow("Subtitle appearance", Icons.Default.Tune, onOpenCustomizeSubs)
                    FooterActionRow("Audio settings & delay", Icons.Default.Audiotrack, onOpenAudioSettings)
                }
            } else {
                ModalHeaderWithBack(title = "Search Subtitles", onBack = { searchMode = false }, onClose = onClose)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = { Text("Movie, series title, or tt ID...") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = lang,
                        onValueChange = { lang = it },
                        label = { Text("Lang") },
                        singleLine = true,
                        modifier = Modifier.width(68.dp),
                    )
                    OutlinedTextField(
                        value = seasonText,
                        onValueChange = { seasonText = it.filter(Char::isDigit) },
                        label = { Text("S") },
                        singleLine = true,
                        modifier = Modifier.width(56.dp),
                    )
                    OutlinedTextField(
                        value = episodeText,
                        onValueChange = { episodeText = it.filter(Char::isDigit) },
                        label = { Text("E") },
                        singleLine = true,
                        modifier = Modifier.width(56.dp),
                    )
                    PlayerGlassPill("Search", RoundedCornerShape(10.dp), active = true, onClick = {
                        if (query.isBlank() || searching) return@PlayerGlassPill
                        searching = true
                        searchStatus = "Searching…"
                        scope.launch {
                            val res = runCatching {
                                SubtitleExtractionService.searchSubtitles(
                                    query = query.trim(),
                                    lang = lang.trim().ifBlank { null },
                                    season = seasonText.toIntOrNull(),
                                    episode = episodeText.toIntOrNull(),
                                    imdbId = imdbId,
                                )
                            }.getOrDefault(emptyList())
                            searchResults = res
                            searchStatus = if (res.isEmpty()) "No subtitles found." else "${res.size} results"
                            searching = false
                        }
                    })
                }
                searchStatus?.let { Text(it, color = Color.White.copy(alpha = 0.65f), fontSize = 11.5.sp) }
                LazyColumn(modifier = Modifier.weight(1f, fill = false).heightIn(max = 320.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(searchResults) { item ->
                        val name = item["name"]?.toString().orEmpty()
                        val subLang = item["lang"]?.toString().orEmpty()
                        val src = item["source"]?.toString().orEmpty()
                        val idPrefix = item["idPrefix"]?.toString().orEmpty()
                        val data = item["data"]?.toString().orEmpty()
                        TrackOptionRow(
                            label = "[$src] $subLang • $name",
                            selected = false,
                            onClick = {
                                scope.launch {
                                    val path = SubtitleExtractionService.downloadAndExtractSubtitle(idPrefix, data, name, subLang, src)
                                    if (!path.isNullOrBlank()) {
                                        onSelectExternalSubtitle(path)
                                        onClose()
                                    }
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

private val EP_DATE_TAG_REGEX = Regex("""\|\|DATE:(.*?)\|\|""", RegexOption.IGNORE_CASE)

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun EpisodesDrawer(
    hazeState: HazeState,
    title: String,
    episodes: List<Episode>,
    currentEpisodeId: String?,
    episodeHistoryLookup: EpisodeHistoryLookup,
    antiSpoilerEnabled: Boolean,
    providerName: String? = null,
    activePositionMs: Long = 0L,
    activeDurationMs: Long = 0L,
    onSelectEpisode: (String) -> Unit,
    onLockedEpisodeClick: (String) -> Unit = {},
    onClose: () -> Unit,
) {
    val seasons = remember(episodes) { episodes.mapNotNull { it.season }.distinct().sorted() }
    val initialSeason = remember(episodes, currentEpisodeId) {
        episodes.find { it.data == currentEpisodeId }?.season ?: seasons.firstOrNull()
    }
    var selectedSeason by remember(initialSeason) { mutableStateOf(initialSeason) }
    var revealSpoilers by remember { mutableStateOf(!antiSpoilerEnabled) }
    var autoNext by remember { mutableStateOf(DesktopDataStore.getKey<Boolean>(PlayerConfig.PREF_AUTO_PLAY) ?: true) }
    var hoveredEpisodeId by remember { mutableStateOf<String?>(null) }
    val lockUnreleased by AppearanceConfig.lockUnreleasedEpisodes.collectAsState()
    val performanceMode by AppearanceConfig.performanceModeEnabled.collectAsState()
    val scope = rememberCoroutineScope()
    val accent = MaterialTheme.colorScheme.primary

    val seasonEps = remember(episodes, selectedSeason) {
        if (selectedSeason == null) episodes else episodes.filter { it.season == selectedSeason }
    }
    // Match player.js getEpisodeChunkSize: 50 if > 200 episodes, else 25
    val chunkSize = if (seasonEps.size > 200) 50 else 25
    val chunkCount = ((seasonEps.size + chunkSize - 1) / chunkSize).coerceAtLeast(1)
    val initialChunk = remember(seasonEps, currentEpisodeId, chunkSize) {
        val activeIdx = seasonEps.indexOfFirst { it.data == currentEpisodeId }
        if (activeIdx >= 0) activeIdx / chunkSize else 0
    }
    var selectedChunk by remember(selectedSeason, initialChunk) { mutableStateOf(initialChunk.coerceIn(0, (chunkCount - 1).coerceAtLeast(0))) }
    val visibleEps = remember(seasonEps, selectedChunk, chunkSize) {
        if (chunkCount <= 1) seasonEps else seasonEps.drop(selectedChunk * chunkSize).take(chunkSize)
    }

    val listState = rememberLazyListState()
    val chunkListState = rememberLazyListState()

    LaunchedEffect(visibleEps, currentEpisodeId) {
        val idx = visibleEps.indexOfFirst { it.data == currentEpisodeId }
        if (idx >= 0) {
            listState.scrollToItem((idx - 1).coerceAtLeast(0))
        }
    }

    val subtitleText = remember(selectedSeason, seasonEps.size, title) {
        val countText = "${seasonEps.size} ${if (seasonEps.size == 1) "episode" else "episodes"}"
        when {
            selectedSeason != null -> "Season $selectedSeason • $countText"
            title.isNotBlank() -> "$title • $countText"
            else -> countText
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val drawerShape = RoundedCornerShape(22.dp)
        val availWidth = (maxWidth - 32.dp).coerceAtLeast(280.dp)
        val drawerWidth = (maxWidth * 0.43f).coerceIn(minOf(520.dp, availWidth), minOf(660.dp, availWidth))

        // Left-side subtle dim click-outside scrim leaving video visible
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0x28000000))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onClose,
                ),
        )

        // Right-side Floating Haze Glass Sheet (matches DetailsTrackerDrawer aesthetic)
        Box(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(top = 16.dp, end = 16.dp, bottom = 16.dp)
                .width(drawerWidth)
                .fillMaxHeight()
                .shadow(
                    elevation = 24.dp,
                    shape = drawerShape,
                    clip = false,
                    ambientColor = Color.Transparent,
                    spotColor = Color.Black.copy(alpha = 0.48f),
                ),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(drawerShape)
                    .then(
                        if (!performanceMode) {
                            Modifier.hazeEffect(state = hazeState, style = ComposePlayerTokens.DrawerGlassStyle)
                        } else {
                            Modifier.background(Color(0xEB0E1016))
                        },
                    )
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                Color.White.copy(alpha = 0.07f),
                                accent.copy(alpha = 0.03f),
                                Color.White.copy(alpha = 0.015f),
                            ),
                        ),
                    )
                    .border(
                        width = 1.dp,
                        brush = Brush.linearGradient(
                            listOf(
                                Color.White.copy(alpha = 0.22f),
                                accent.copy(alpha = 0.18f),
                                Color.White.copy(alpha = 0.08f),
                            ),
                        ),
                        shape = drawerShape,
                    )
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) {},
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                // Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 22.dp, end = 22.dp, top = 20.dp, bottom = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "Episodes",
                            color = Color.White,
                            fontSize = 19.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = subtitleText,
                            color = Color.White.copy(alpha = 0.62f),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (antiSpoilerEnabled) {
                            EpCircleIconBtn(
                                icon = if (revealSpoilers) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                                contentDescription = if (revealSpoilers) "Hide spoilers" else "Reveal unwatched episodes",
                                active = revealSpoilers,
                                onClick = { revealSpoilers = !revealSpoilers },
                            )
                        }
                        // Sleek frosted capsule Auto-next pill matching .ep-autoplay-btn
                        Row(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.07f))
                                .border(1.dp, Color.White.copy(alpha = 0.13f), CircleShape)
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable {
                                    autoNext = !autoNext
                                    scope.launch(Dispatchers.IO) { DesktopDataStore.setKey(PlayerConfig.PREF_AUTO_PLAY, autoNext) }
                                }
                                .padding(start = 13.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(9.dp),
                        ) {
                            Text(
                                text = "Auto next",
                                color = Color.White.copy(alpha = 0.92f),
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            EpCapsuleSwitch(checked = autoNext)
                        }
                        EpCircleIconBtn(
                            icon = Icons.Default.Close,
                            contentDescription = "Close",
                            active = false,
                            onClick = onClose,
                        )
                    }
                }

                // Seasons strip (hidden for single-season titles)
                if (seasons.size > 1) {
                    LazyRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 22.dp, end = 22.dp, top = 2.dp, bottom = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(seasons) { s ->
                            val isSel = selectedSeason == s
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(if (isSel) accent.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.06f))
                                    .border(
                                        1.dp,
                                        if (isSel) accent.copy(alpha = 0.56f) else Color.White.copy(alpha = 0.12f),
                                        CircleShape,
                                    )
                                    .pointerHoverIcon(PointerIcon.Hand)
                                    .clickable { selectedSeason = s }
                                    .padding(horizontal = 14.dp, vertical = 6.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "Season $s",
                                    color = if (isSel) Color.White else Color.White.copy(alpha = 0.72f),
                                    fontSize = 12.5.sp,
                                    fontWeight = if (isSel) FontWeight.Bold else FontWeight.SemiBold,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }

                // Chunk range chips (with ‹ / › nav buttons)
                if (chunkCount > 1) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 22.dp, end = 22.dp, top = 2.dp, bottom = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ChunkNavBtn(
                            icon = Icons.Default.ChevronLeft,
                            enabled = selectedChunk > 0,
                            onClick = {
                                val next = (selectedChunk - 1).coerceAtLeast(0)
                                selectedChunk = next
                                scope.launch { chunkListState.animateScrollToItem(next) }
                            },
                        )
                        LazyRow(
                            state = chunkListState,
                            modifier = Modifier.weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            items(chunkCount) { c ->
                                val start = c * chunkSize + 1
                                val end = minOf((c + 1) * chunkSize, seasonEps.size)
                                val isSel = selectedChunk == c
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (isSel) accent.copy(alpha = 0.20f) else Color.White.copy(alpha = 0.055f))
                                        .border(
                                            1.dp,
                                            if (isSel) accent.copy(alpha = 0.50f) else Color.White.copy(alpha = 0.10f),
                                            RoundedCornerShape(8.dp),
                                        )
                                        .pointerHoverIcon(PointerIcon.Hand)
                                        .clickable { selectedChunk = c }
                                        .padding(horizontal = 12.dp, vertical = 5.dp),
                                ) {
                                    Text(
                                        text = "$start–$end",
                                        color = if (isSel) Color.White else Color.White.copy(alpha = 0.64f),
                                        fontSize = 12.sp,
                                        fontWeight = if (isSel) FontWeight.Bold else FontWeight.SemiBold,
                                        fontFamily = FontFamily.Monospace,
                                    )
                                }
                            }
                        }
                        ChunkNavBtn(
                            icon = Icons.Default.ChevronRight,
                            enabled = selectedChunk < chunkCount - 1,
                            onClick = {
                                val next = (selectedChunk + 1).coerceAtMost(chunkCount - 1)
                                selectedChunk = next
                                scope.launch { chunkListState.animateScrollToItem(next) }
                            },
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 22.dp)
                        .height(1.dp)
                        .background(Color.White.copy(alpha = 0.08f)),
                )

                // Clean episode list inside the frosted glass sheet
                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    itemsIndexed(visibleEps, key = { idx, ep -> "${ep.data}_$idx" }) { idx, ep ->
                        val isCurrent = ep.data == currentEpisodeId
                        val history = episodeHistoryLookup.find(ep)
                        val histProgress = if (history != null && history.duration > 0L) {
                            (history.position.toFloat() / history.duration.toFloat()).coerceIn(0f, 1f)
                        } else 0f
                        val progress = if (isCurrent && activeDurationMs > 0L && activePositionMs > 0L) {
                            (activePositionMs.toFloat() / activeDurationMs.toFloat()).coerceIn(0f, 1f)
                        } else histProgress
                        val effPosMs = if (isCurrent && activeDurationMs > 0L) activePositionMs else (history?.position ?: 0L)
                        val effDurMs = if (isCurrent && activeDurationMs > 0L) activeDurationMs else (history?.duration ?: 0L)
                        val remainingMs = (effDurMs - effPosMs).coerceAtLeast(0L)
                        val isCompleted = if (isCurrent) {
                            progress >= 0.85f
                        } else {
                            progress >= 0.85f || (history != null && PlayerLinkHandler.isCompleted(history.position, history.duration))
                        }

                        val releaseStatus = remember(ep, providerName) { parseEpisodeReleaseStatus(ep, providerName) }
                        val hasPlayableData = ep.data.isNotBlank() &&
                            !ep.data.startsWith("unreleased_") &&
                            !ep.data.startsWith("synthetic_") &&
                            ep.data != "null" && ep.data != "{}" && ep.data != "[]"
                        val hasCachedLinks = remember(ep.data) { LinkCache.get(ep.data) != null }
                        val isLocked = !hasCachedLinks && (
                            (releaseStatus.isUnreleased && lockUnreleased) || releaseStatus.isMissingFromProvider || !hasPlayableData
                        )
                        val showProgressBar = !isLocked && (isCurrent || progress > 0f || isCompleted)
                        val rawReleaseText = (releaseStatus.statusBadgeText ?: releaseStatus.formattedDate).orEmpty()
                        val looksUnavailable = Regex("missing|unavailable|not on", RegexOption.IGNORE_CASE).containsMatchIn(rawReleaseText)
                        val isUnreleasedEp = releaseStatus.isUnreleased && !looksUnavailable
                        val lockLabel = when {
                            isUnreleasedEp && !releaseStatus.formattedDate.isNullOrBlank() -> "Releases ${releaseStatus.formattedDate}"
                            isUnreleasedEp && rawReleaseText.isNotBlank() && !rawReleaseText.equals("upcoming", ignoreCase = true) -> rawReleaseText
                            isUnreleasedEp -> "Unreleased"
                            !releaseStatus.formattedDate.isNullOrBlank() -> "Unavailable · ${releaseStatus.formattedDate}"
                            else -> "Unavailable"
                        }
                        val lockToast = when {
                            isUnreleasedEp && !releaseStatus.formattedDate.isNullOrBlank() -> "Not yet released — releases ${releaseStatus.formattedDate}"
                            isUnreleasedEp && rawReleaseText.isNotBlank() && !rawReleaseText.equals("upcoming", ignoreCase = true) -> "Not yet released ($rawReleaseText)"
                            isUnreleasedEp -> "Episode is not yet released"
                            !releaseStatus.formattedDate.isNullOrBlank() -> "Episode is currently unavailable (${releaseStatus.formattedDate})"
                            else -> "Episode is currently unavailable"
                        }

                        val hideSpoiler = antiSpoilerEnabled && !revealSpoilers && !isCurrent && progress <= 0f && !isCompleted
                        val rawDesc = ep.description.orEmpty()
                        val dateMatch = EP_DATE_TAG_REGEX.find(rawDesc)
                        val airDate = dateMatch?.groupValues?.getOrNull(1)?.trim().orEmpty()
                        val cleanSynopsis = rawDesc.replace(EP_DATE_TAG_REGEX, "").trim()
                        val epNum = ep.episode ?: (idx + 1 + selectedChunk * chunkSize)
                        val epNumPadded = epNum.toString().padStart(2, '0')
                        val rowKey = "${ep.data}_$idx"
                        val isHovered = hoveredEpisodeId == rowKey
                        val dimByOtherHover = hoveredEpisodeId != null && !isHovered && !isCurrent
                        val targetAlpha = when {
                            isLocked -> 0.56f
                            dimByOtherHover -> 0.58f
                            else -> 1f
                        }
                        val rowAlpha by animateFloatAsState(targetValue = targetAlpha, animationSpec = tween(170), label = "epRowAlpha")
                        val liftY by animateFloatAsState(targetValue = if (isHovered && !isLocked) -1.5f else 0f, animationSpec = tween(180), label = "epLiftY")
                        val rowShape = RoundedCornerShape(14.dp)
                        val rowBg = when {
                            isCurrent -> accent.copy(alpha = 0.10f)
                            isHovered && !isLocked -> Color.White.copy(alpha = 0.075f)
                            else -> Color.Transparent
                        }
                        val rowBorder = when {
                            isCurrent -> accent.copy(alpha = 0.28f)
                            isHovered && !isLocked -> Color.White.copy(alpha = 0.12f)
                            else -> Color.Transparent
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .graphicsLayer {
                                    alpha = rowAlpha
                                    translationY = liftY
                                }
                                .clip(rowShape)
                                .background(rowBg)
                                .border(1.dp, rowBorder, rowShape)
                                .onPointerEvent(PointerEventType.Enter) { hoveredEpisodeId = rowKey }
                                .onPointerEvent(PointerEventType.Exit) { if (hoveredEpisodeId == rowKey) hoveredEpisodeId = null }
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                ) {
                                    if (isLocked) {
                                        onLockedEpisodeClick(lockToast)
                                    } else {
                                        onSelectEpisode(ep.data)
                                        onClose()
                                    }
                                }
                                .padding(horizontal = 10.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            // 16:9 Floating Rounded Thumbnail
                            val thumbBorder = when {
                                isCurrent -> accent.copy(alpha = 0.65f)
                                isHovered && !isLocked -> Color.White.copy(alpha = 0.36f)
                                else -> Color.White.copy(alpha = 0.16f)
                            }
                            Box(
                                modifier = Modifier
                                    .width(216.dp)
                                    .aspectRatio(16f / 9f)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color(0xFF12151D))
                                    .border(1.dp, thumbBorder, RoundedCornerShape(12.dp)),
                            ) {
                                // Subtle fallback play glyph
                                Icon(
                                    imageVector = Icons.Default.PlayArrow,
                                    contentDescription = null,
                                    tint = Color.White.copy(alpha = 0.18f),
                                    modifier = Modifier.align(Alignment.Center).size(24.dp),
                                )
                                if (!ep.posterUrl.isNullOrBlank()) {
                                    AsyncImage(
                                        model = ep.posterUrl,
                                        contentDescription = ep.name,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .then(if (hideSpoiler) Modifier.blur(14.dp) else Modifier),
                                    )
                                }
                                // Bottom thumb scrim
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(
                                            Brush.verticalGradient(
                                                0.0f to Color.Transparent,
                                                0.54f to Color(0x28000000),
                                                1.0f to Color(0xC7000000),
                                            ),
                                        ),
                                )
                                // Bottom-left EP XX
                                Text(
                                    text = "EP $epNumPadded",
                                    color = Color.White.copy(alpha = 0.96f),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 0.2.sp,
                                    modifier = Modifier.align(Alignment.BottomStart).padding(start = 9.dp, bottom = 8.dp),
                                )
                                // Bottom-right duration
                                val rt = ep.runTime
                                if (rt != null && rt > 0) {
                                    Text(
                                        text = "$rt min",
                                        color = Color.White.copy(alpha = 0.82f),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier.align(Alignment.BottomEnd).padding(end = 9.dp, bottom = 8.dp),
                                    )
                                }
                                // Top-right emerald watched badge
                                if (!isCurrent && !isLocked && isCompleted) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(8.dp)
                                            .size(22.dp)
                                            .clip(CircleShape)
                                            .background(Color(0xD1090B10))
                                            .border(1.dp, Color(0x7334D399), CircleShape),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Check,
                                            contentDescription = "Watched",
                                            tint = Color(0xFF34D399),
                                            modifier = Modifier.size(13.dp),
                                        )
                                    }
                                }
                                // Center hover play circle
                                if (!isLocked && !isCurrent && isHovered) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.Center)
                                            .size(34.dp)
                                            .clip(CircleShape)
                                            .background(Color(0xDB0F1116))
                                            .border(1.dp, Color.White.copy(alpha = 0.22f), CircleShape),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.PlayArrow,
                                            contentDescription = null,
                                            tint = Color.White,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                }
                            }

                            // Episode info column
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text = ep.name?.takeIf(String::isNotBlank) ?: "Episode $epNum",
                                        color = when {
                                            isCurrent -> accent
                                            isCompleted -> Color.White.copy(alpha = 0.80f)
                                            else -> Color.White
                                        },
                                        fontSize = 14.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (isCurrent) {
                                        PlayingEqualizerBars(color = accent)
                                    }
                                }
                                if (cleanSynopsis.isNotBlank()) {
                                    if (hideSpoiler) {
                                        Text(
                                            text = "Synopsis hidden to avoid episode spoilers.",
                                            color = Color.White.copy(alpha = 0.44f),
                                            fontSize = 12.sp,
                                            fontStyle = FontStyle.Italic,
                                            maxLines = 2,
                                        )
                                    } else {
                                        Text(
                                            text = cleanSynopsis,
                                            color = Color.White.copy(alpha = 0.74f),
                                            fontSize = 12.sp,
                                            lineHeight = 17.5.sp,
                                            maxLines = 3,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                if (isLocked || airDate.isNotBlank() || showProgressBar) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        if (isLocked) {
                                            val tagBg = if (isUnreleasedEp) Color(0x24FBBF24) else Color(0x24F87171)
                                            val tagFg = if (isUnreleasedEp) Color(0xFFFBBF24) else Color(0xFFF87171)
                                            Box(
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(5.dp))
                                                    .background(tagBg)
                                                    .padding(horizontal = 8.dp, vertical = 2.dp),
                                            ) {
                                                Text(
                                                    text = lockLabel,
                                                    color = tagFg,
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                )
                                            }
                                        }
                                        if (airDate.isNotBlank()) {
                                            Text(
                                                text = airDate,
                                                color = Color.White.copy(alpha = 0.50f),
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.Medium,
                                            )
                                        }
                                        if (showProgressBar) {
                                            Spacer(Modifier.weight(1f))
                                            val statusText = when {
                                                isCompleted -> "Watched"
                                                effDurMs > 0L -> {
                                                    val minsLeft = (remainingMs / 60_000L)
                                                    if (minsLeft >= 60L) "${minsLeft / 60L}h ${minsLeft % 60L}m left"
                                                    else if (minsLeft > 0L) "$minsLeft min left"
                                                    else "< 1 min left"
                                                }
                                                else -> "Watching"
                                            }
                                            Text(
                                                text = statusText,
                                                color = if (isCompleted) Color(0xFF34D399) else if (isCurrent) accent.copy(alpha = 0.92f) else Color.White.copy(alpha = 0.62f),
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                            )
                                        }
                                    }
                                }
                                if (showProgressBar) {
                                    val barFrac = if (isCompleted) 1f else progress.coerceIn(0f, 1f).coerceAtLeast(if (isCurrent) 0.03f else 0f)
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(top = 2.dp)
                                            .height(4.dp)
                                            .clip(CircleShape)
                                            .background(Color.White.copy(alpha = 0.14f)),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxHeight()
                                                .fillMaxWidth(barFrac)
                                                .clip(CircleShape)
                                                .background(if (isCompleted) Color(0xFF34D399) else accent),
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
    }
}

@Composable
private fun EpCircleIconBtn(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    val accent = MaterialTheme.colorScheme.primary
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(CircleShape)
            .background(if (active) accent.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.07f))
            .border(1.dp, if (active) accent.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.13f), CircleShape)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (active) Color.White else Color.White.copy(alpha = 0.84f),
            modifier = Modifier.size(16.dp),
        )
    }
}

@Composable
private fun EpCapsuleSwitch(checked: Boolean) {
    val accent = MaterialTheme.colorScheme.primary
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) 15.dp else 0.dp,
        animationSpec = tween(durationMillis = 170),
        label = "epAutoNextThumb",
    )
    Box(
        modifier = Modifier
            .size(width = 34.dp, height = 19.dp)
            .clip(CircleShape)
            .background(if (checked) accent else Color.White.copy(alpha = 0.22f))
            .border(1.dp, if (checked) accent.copy(alpha = 0.72f) else Color.White.copy(alpha = 0.12f), CircleShape)
            .padding(2.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            modifier = Modifier
                .offset(x = thumbOffset)
                .size(13.dp)
                .clip(CircleShape)
                .background(Color.White),
        )
    }
}

@Composable
private fun ChunkNavBtn(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(26.dp)
            .alpha(if (enabled) 1f else 0.25f)
            .clip(RoundedCornerShape(8.dp))
            .background(Color.White.copy(alpha = 0.04f))
            .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(8.dp))
            .then(if (enabled) Modifier.pointerHoverIcon(PointerIcon.Hand).clickable(onClick = onClick) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = Color.White.copy(alpha = 0.75f), modifier = Modifier.size(15.dp))
    }
}

@Composable
private fun PlayingEqualizerBars(color: Color) {
    val transition = rememberInfiniteTransition(label = "epEq")
    val b1 by transition.animateFloat(
        initialValue = 0.42f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(450, easing = LinearEasing), RepeatMode.Reverse),
        label = "eq1",
    )
    val b2 by transition.animateFloat(
        initialValue = 1f,
        targetValue = 0.42f,
        animationSpec = infiniteRepeatable(tween(380, easing = LinearEasing), RepeatMode.Reverse),
        label = "eq2",
    )
    val b3 by transition.animateFloat(
        initialValue = 0.55f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(520, easing = LinearEasing), RepeatMode.Reverse),
        label = "eq3",
    )
    Row(
        modifier = Modifier.height(12.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        Box(Modifier.width(2.5.dp).height((5f + 6f * b1).dp).clip(RoundedCornerShape(1.dp)).background(color))
        Box(Modifier.width(2.5.dp).height((5f + 7f * b2).dp).clip(RoundedCornerShape(1.dp)).background(color))
        Box(Modifier.width(2.5.dp).height((5f + 6f * b3).dp).clip(RoundedCornerShape(1.dp)).background(color))
    }
}

@Composable
internal fun SpeedCompactPopover(
    hazeState: HazeState,
    playbackSpeed: Float,
    onSetSpeed: (Float) -> Unit,
    onClose: () -> Unit,
) {
    Column(
        modifier = Modifier
            .width(292.dp)
            .playerGlass(hazeState, RoundedCornerShape(16.dp), panel = true)
            .clickable(enabled = false) {}
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ModalHeader("Playback speed", null, onClose)
        Text(
            text = String.format(Locale.US, "%.2fx", playbackSpeed),
            color = Color.White,
            fontSize = 28.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.clickable { onSetSpeed(1.0f) },
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PlayerGlassPill("−", RoundedCornerShape(8.dp), onClick = { onSetSpeed((playbackSpeed - 0.05f).coerceAtLeast(0.25f)) })
            Slider(value = playbackSpeed.coerceIn(0.25f, 4.0f), onValueChange = onSetSpeed, valueRange = 0.25f..4.0f, modifier = Modifier.weight(1f))
            PlayerGlassPill("+", RoundedCornerShape(8.dp), onClick = { onSetSpeed((playbackSpeed + 0.05f).coerceAtMost(4.0f)) })
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            SPEED_OPTIONS.take(4).forEach { sp ->
                PlayerGlassPill("${sp}", RoundedCornerShape(8.dp), active = kotlin.math.abs(playbackSpeed - sp) < 0.02f, onClick = { onSetSpeed(sp) }, modifier = Modifier.weight(1f))
            }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            SPEED_OPTIONS.drop(4).forEach { sp ->
                PlayerGlassPill("${sp}", RoundedCornerShape(8.dp), active = kotlin.math.abs(playbackSpeed - sp) < 0.02f, onClick = { onSetSpeed(sp) }, modifier = Modifier.weight(1f))
            }
        }
        PlayerGlassPill("Reset to Normal (1.0x)", RoundedCornerShape(10.dp), onClick = { onSetSpeed(1.0f) }, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
internal fun AspectCompactPopover(
    hazeState: HazeState,
    activeAspect: String,
    zoomLevel: Float,
    onSetAspect: (String) -> Unit,
    onSetZoom: (Float) -> Unit,
    onClose: () -> Unit,
) {
    Column(
        modifier = Modifier
            .width(304.dp)
            .playerGlass(hazeState, RoundedCornerShape(16.dp), panel = true)
            .clickable(enabled = false) {}
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ModalHeader("Aspect & Zoom", null, onClose)
        Text(ASPECT_OPTIONS.find { it.first == activeAspect }?.second ?: "Fit", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            ASPECT_OPTIONS.forEach { (key, label) ->
                PlayerGlassPill(label, RoundedCornerShape(8.dp), active = activeAspect == key, onClick = { onSetAspect(key) }, modifier = Modifier.weight(1f))
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PlayerGlassPill("−", RoundedCornerShape(8.dp), onClick = { onSetZoom((zoomLevel - 0.1f).coerceAtLeast(0f)) })
            Slider(value = zoomLevel.coerceIn(0f, 3f), onValueChange = onSetZoom, valueRange = 0f..3f, modifier = Modifier.weight(1f))
            PlayerGlassPill("+", RoundedCornerShape(8.dp), onClick = { onSetZoom((zoomLevel + 0.1f).coerceAtMost(3f)) })
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            ZOOM_PILLS.forEach { (z, label) ->
                PlayerGlassPill(label, RoundedCornerShape(8.dp), active = kotlin.math.abs(zoomLevel - z) < 0.05f, onClick = { onSetZoom(z) }, modifier = Modifier.weight(1f))
            }
        }
        PlayerGlassPill("Reset to Normal (Fit)", RoundedCornerShape(10.dp), onClick = { onSetAspect("original"); onSetZoom(0f) }, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
internal fun ChaptersCompactPopover(
    hazeState: HazeState,
    chapters: List<PlayerState.Chapter>,
    currentChapterIndex: Int,
    onSeekMs: (Long) -> Unit,
    onClose: () -> Unit,
) {
    Column(
        modifier = Modifier
            .width(320.dp)
            .heightIn(max = 420.dp)
            .playerGlass(hazeState, RoundedCornerShape(16.dp), panel = true)
            .clickable(enabled = false) {}
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ModalHeader("Chapters", "Select a chapter", onClose)
        if (chapters.isEmpty()) {
            Text("No chapters found for this video", color = Color.White.copy(alpha = 0.55f), fontSize = 12.5.sp)
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                items(chapters) { ch ->
                    TrackOptionRow("${formatPlayerTime(ch.timeMs)}  ${ch.title}", ch.index == currentChapterIndex) { onSeekMs(ch.timeMs); onClose() }
                }
            }
        }
    }
}

@Composable
internal fun StatsOverlayCard(
    hazeState: HazeState,
    videoCodec: String,
    audioCodec: String,
    resolution: String,
    fps: Double,
    videoBitrate: Long,
    audioBitrate: Long,
    hwdec: String,
    droppedFrames: Long,
    glInfo: String,
    renderMs: Double,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val summary = "$videoCodec • $resolution • ${String.format(Locale.US, "%.1f", fps)}fps"
    Column(
        modifier = modifier
            .widthIn(min = 320.dp, max = 380.dp)
            .playerGlass(hazeState, RoundedCornerShape(14.dp), panel = true)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column {
                Text("Stats for Nerds", color = MaterialTheme.colorScheme.primary, fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                Text(summary, color = Color.White.copy(alpha = 0.65f), fontSize = 10.5.sp, fontFamily = FontFamily.Monospace)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                PlayerGlassPill("Copy", RoundedCornerShape(6.dp), onClick = {
                    ExternalLinkHandler.copyToClipboard("Video: $summary\nHWDec: $hwdec\nDropped: $droppedFrames\nGL: $glInfo (${String.format(Locale.US, "%.2f", renderMs)}ms)")
                })
                PlayerHudIconButton(Icons.Default.Close, "Close", RoundedCornerShape(6.dp), size = 26.dp, iconSize = 14.dp, onClick = onClose)
            }
        }
        StatSection("VIDEO") {
            StatLine("Codec", videoCodec.ifBlank { "—" })
            StatLine("Frames", "$resolution @ ${String.format(Locale.US, "%.2f", fps)} fps")
            StatLine("Decoder", "${hwdec.ifBlank { "no" }} / libmpv GL FBO")
            StatLine("Dropped", droppedFrames.toString())
            StatLine("Bitrate", "${videoBitrate / 1000} kbps")
            StatLine("GL Draw", String.format(Locale.US, "%.2f ms", renderMs))
            StatLine("GPU", glInfo.substringBefore(" | "))
        }
        StatSection("AUDIO") {
            StatLine("Codec", audioCodec.ifBlank { "—" })
            StatLine("Bitrate", "${audioBitrate / 1000} kbps")
        }
    }
}

@Composable
internal fun PlayerContextMenuCard(
    hazeState: HazeState,
    playerTheme: String = "modern_default",
    onSelectPlayerTheme: (String) -> Unit = {},
    onOpenAudioSubs: () -> Unit,
    onOpenQuality: () -> Unit,
    onOpenChapters: () -> Unit,
    onOpenSpeed: () -> Unit,
    onToggleLoop: () -> Unit,
    isLooping: Boolean,
    onScreenshot: () -> Unit,
    onCopyTimecode: () -> Unit,
    onCopyUrl: () -> Unit,
    onOpenPauseSettings: () -> Unit,
    onToggleStats: () -> Unit,
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    var showThemePicker by remember { mutableStateOf(false) }
    val activeThemeLabel = if (playerTheme == "horizon_cinema") "Horizon Cinema" else "Standard"
    Column(
        modifier = Modifier
            .width(240.dp)
            .playerGlass(hazeState, RoundedCornerShape(14.dp), panel = true)
            .padding(6.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        ContextMenuRow("Audio & Subtitles", Icons.Default.Subtitles) { onDismiss(); onOpenAudioSubs() }
        ContextMenuRow("Video & Quality", Icons.Default.HighQuality) { onDismiss(); onOpenQuality() }
        ContextMenuRow("Chapters", Icons.Default.Bookmarks) { onDismiss(); onOpenChapters() }
        ContextMenuRow("Playback Speed", Icons.Default.Speed) { onDismiss(); onOpenSpeed() }
        ContextMenuRow("Player Style: $activeThemeLabel", Icons.Default.Dashboard) { showThemePicker = !showThemePicker }
        if (showThemePicker) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                PlayerGlassPill(
                    label = "Standard",
                    shape = RoundedCornerShape(8.dp),
                    active = playerTheme != "horizon_cinema",
                    onClick = { onSelectPlayerTheme("modern_default"); onDismiss() },
                    modifier = Modifier.weight(1f),
                )
                PlayerGlassPill(
                    label = "Horizon",
                    shape = RoundedCornerShape(8.dp),
                    active = playerTheme == "horizon_cinema",
                    onClick = { onSelectPlayerTheme("horizon_cinema"); onDismiss() },
                    modifier = Modifier.weight(1f),
                )
            }
        }
        Box(Modifier.fillMaxWidth().padding(vertical = 3.dp).height(1.dp).background(ComposePlayerTokens.BorderSubtle))
        ContextMenuRow(if (isLooping) "Loop Video: On" else "Loop Video: Off", Icons.Default.Repeat) { onDismiss(); onToggleLoop() }
        ContextMenuRow("Take Screenshot (S)", Icons.Default.CameraAlt) { onDismiss(); onScreenshot() }
        ContextMenuRow("Copy Timecode", Icons.Default.ContentCopy) { onDismiss(); onCopyTimecode() }
        ContextMenuRow("Copy Stream URL", Icons.Default.Link) { onDismiss(); onCopyUrl() }
        ContextMenuRow("Pause Info Settings…", Icons.Default.Info) { onDismiss(); onOpenPauseSettings() }
        ContextMenuRow("Playback Diagnostics", Icons.Default.BarChart) { onDismiss(); onToggleStats() }
        Box(Modifier.fillMaxWidth().padding(vertical = 3.dp).height(1.dp).background(ComposePlayerTokens.BorderSubtle))
        ContextMenuRow("Playback Settings…", Icons.Default.Settings) { onDismiss(); onOpenSettings() }
    }
}

@Composable
private fun ContextMenuRow(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(icon, contentDescription = null, tint = Color.White.copy(alpha = 0.8f), modifier = Modifier.size(16.dp))
        Text(label, color = Color.White, fontSize = 12.5.sp)
    }
}

@Composable
private fun FooterActionRow(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(Color.White.copy(alpha = 0.04f))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(16.dp))
            Text(label, color = Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
        }
        Icon(Icons.Default.ChevronRight, contentDescription = null, tint = Color.White.copy(alpha = 0.55f), modifier = Modifier.size(16.dp))
    }
}

@Composable
private fun StatSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, color = Color.White.copy(alpha = 0.45f), fontSize = 9.5.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
        content()
    }
}

@Composable
private fun StatLine(key: String, value: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(key, color = Color.White.copy(alpha = 0.55f), fontSize = 11.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.width(64.dp))
        Text(value, color = Color.White, fontSize = 11.sp, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun ModalHeader(title: String, subtitle: String?, onClose: () -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Column {
            Text(title, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            if (!subtitle.isNullOrBlank()) Text(subtitle, color = Color.White.copy(alpha = 0.6f), fontSize = 12.sp)
        }
        PlayerHudIconButton(Icons.Default.Close, "Close", RoundedCornerShape(8.dp), size = 32.dp, iconSize = 18.dp, onClick = onClose)
    }
}

@Composable
internal fun ModalHeaderWithBack(title: String, onBack: () -> Unit, onClose: () -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            PlayerHudIconButton(Icons.AutoMirrored.Filled.ArrowBack, "Back", RoundedCornerShape(8.dp), size = 30.dp, iconSize = 16.dp, onClick = onBack)
            Text(title, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        }
        PlayerHudIconButton(Icons.Default.Close, "Close", RoundedCornerShape(8.dp), size = 32.dp, iconSize = 18.dp, onClick = onClose)
    }
}

@Composable
internal fun TrackOptionRow(label: String, selected: Boolean, onClick: () -> Unit) {
    val accent = MaterialTheme.colorScheme.primary
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) accent.copy(alpha = 0.18f) else Color.White.copy(alpha = 0.03f))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, color = Color.White, fontSize = 12.5.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (selected) Icon(Icons.Default.Check, contentDescription = null, tint = accent, modifier = Modifier.size(16.dp))
    }
}
