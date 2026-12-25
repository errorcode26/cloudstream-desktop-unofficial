package com.lagradost.cloudstream3.desktop.ui.screens.details.dialogs

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingPanel
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lagradost.cloudstream3.desktop.player.webview.NativePlayerBridge
import com.lagradost.cloudstream3.desktop.ui.components.AppToastManager
import com.lagradost.cloudstream3.desktop.ui.components.CloudstreamCustomDialog
import com.lagradost.cloudstream3.desktop.ui.components.DesktopBadgePill
import com.lagradost.cloudstream3.desktop.ui.components.DesktopIconButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopOutlinedButton
import com.lagradost.cloudstream3.desktop.ui.screens.details.contract.TrailerData
import com.lagradost.cloudstream3.desktop.ui.theme.LocalDesktopButtonShapes
import com.lagradost.cloudstream3.desktop.utils.ExternalLinkHandler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.awt.Canvas
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import javax.swing.SwingUtilities

/**
 * Clean embed URL resolver for YouTube trailers and direct video streams.
 * Wraps embeds in a local HTML container with standard iframe permissions to prevent YouTube Error 153.
 */
fun resolveTrailerEmbedUrl(trailer: TrailerData): String {
    val rawId = trailer.rawKey ?: extractYouTubeId(trailer.url) ?: trailer.id
    val isYouTube = trailer.site.equals("youtube", ignoreCase = true) ||
            trailer.url.contains("youtube.com", ignoreCase = true) ||
            trailer.url.contains("youtu.be", ignoreCase = true)

    val port = com.lagradost.player.impl.proxy.LocalStreamProxy.port
    return if (isYouTube && rawId.isNotBlank()) {
        "http://127.0.0.1:$port/trailer?id=$rawId"
    } else {
        val encodedUrl = java.net.URLEncoder.encode(trailer.url, "UTF-8")
        "http://127.0.0.1:$port/trailer?u=$encodedUrl"
    }
}

private fun extractYouTubeId(url: String): String? {
    val patterns = listOf(
        "(?:v=|\\/v\\/|youtu\\.be\\/|\\/embed\\/)([a-zA-Z0-9_-]{11})".toRegex(),
        "^([a-zA-Z0-9_-]{11})$".toRegex()
    )
    for (pattern in patterns) {
        val match = pattern.find(url)
        if (match != null && match.groupValues.size > 1) {
            return match.groupValues[1]
        }
    }
    return null
}

private fun resolveExternalTrailerUrl(trailer: TrailerData): String {
    if (trailer.url.startsWith("http://", ignoreCase = true) ||
        trailer.url.startsWith("https://", ignoreCase = true)
    ) {
        return trailer.url
    }
    val ytId = trailer.rawKey ?: extractYouTubeId(trailer.url) ?: trailer.id
    val isYouTube = trailer.site.equals("youtube", ignoreCase = true) ||
        trailer.url.contains("youtube.com", ignoreCase = true) ||
        trailer.url.contains("youtu.be", ignoreCase = true) ||
        ytId.length == 11
    return if (isYouTube && ytId.isNotBlank()) {
        "https://www.youtube.com/watch?v=$ytId"
    } else {
        trailer.url
    }
}

/**
 * 16:9 In-App Trailer Player Modal Dialog.
 * Uses [CloudstreamCustomDialog] with framed header controls and WebView2 embedding.
 */
@Composable
fun TrailerPlayerDialog(
    trailer: TrailerData?,
    onDismissRequest: () -> Unit,
    mediaTitle: String? = null,
    trailers: List<TrailerData> = emptyList(),
    onSelectTrailer: ((TrailerData) -> Unit)? = null,
) {
    val show = trailer != null

    CloudstreamCustomDialog(
        show = show,
        onDismissRequest = onDismissRequest,
        modifier = Modifier
            .fillMaxWidth(0.86f)
            .fillMaxHeight(0.86f),
        containerColor = Color(0xFF0E1015),
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)),
    ) {
        if (trailer == null) return@CloudstreamCustomDialog

        val embedUrl = remember(trailer.id, trailer.url, trailer.rawKey) { resolveTrailerEmbedUrl(trailer) }
        val externalUrl = remember(trailer.id, trailer.url, trailer.rawKey) { resolveExternalTrailerUrl(trailer) }
        val scope = rememberCoroutineScope()
        val dismiss by rememberUpdatedState(onDismissRequest)
        val session = remember { NativePlayerBridge.newSession() }
        var isBridgeReady by remember { mutableStateOf(false) }
        var isEmbedLoading by remember(embedUrl) { mutableStateOf(true) }
        var hasEmbedError by remember(embedUrl) { mutableStateOf(false) }
        var reloadToken by remember { mutableIntStateOf(0) }

        val onEmbedStateChange by rememberUpdatedState { loading: Boolean, error: Boolean ->
            isEmbedLoading = loading
            hasEmbedError = error
        }

        DisposableEffect(session) {
            onDispose { session.close() }
        }

        LaunchedEffect(embedUrl, reloadToken, isBridgeReady) {
            if (!isBridgeReady) return@LaunchedEffect
            isEmbedLoading = true
            hasEmbedError = false
            session.ifCurrent { NativePlayerBridge.loadUrl(embedUrl) }
            delay(12_500L)
            if (isEmbedLoading) {
                isEmbedLoading = false
            }
        }

        val canvasBackground = remember { java.awt.Color(0x0A, 0x0B, 0x0E) }
        val canvas = remember {
            object : Canvas() {
                private var isSyncing = false
                private var windowPreparation: kotlinx.coroutines.Job? = null

                fun syncPhysicalBounds() {
                    if (isSyncing || !isDisplayable || width <= 0 || height <= 0) return
                    isSyncing = true
                    try {
                        session.ifCurrent { NativePlayerBridge.resizeWebViewForComponent(this) }
                    } catch (e: Throwable) {
                        com.lagradost.common.logging.AppLogger.e("TrailerDialog: Failed to sync physical bounds", e)
                    } finally {
                        isSyncing = false
                    }
                }

                init {
                    background = canvasBackground
                }

                override fun paint(g: java.awt.Graphics?) {
                    g?.color = canvasBackground
                    g?.fillRect(0, 0, Short.MAX_VALUE.toInt(), Short.MAX_VALUE.toInt())
                }

                override fun update(g: java.awt.Graphics?) {
                    paint(g)
                }

                override fun getPreferredSize(): java.awt.Dimension {
                    val p = parent
                    return if (p != null && p.width > 0 && p.height > 0) {
                        java.awt.Dimension(p.width, p.height)
                    } else {
                        java.awt.Dimension(1, 1)
                    }
                }

                override fun addNotify() {
                    super.addNotify()
                    try {
                        val root = SwingUtilities.getRootPane(this)
                        root?.background = canvasBackground
                        root?.layeredPane?.background = canvasBackground
                        val window = SwingUtilities.getWindowAncestor(this)
                        if (window != null) {
                            window.background = canvasBackground
                            if (window is javax.swing.JDialog) {
                                window.contentPane?.background = canvasBackground
                            }
                            val windowHwnd = com.sun.jna.Native.getComponentID(window)
                            if (windowHwnd != 0L) {
                                NativePlayerBridge.applyWindowChrome(windowHwnd, true, 0x101010, 0x101010, 0xFFFFFF)
                            }
                        }
                        this.parent?.background = canvasBackground

                        val wid = com.sun.jna.Native.getComponentID(this)
                        val (physW, physH) = NativePlayerBridge.getPhysicalDimensions(this)
                        val w = if (physW > 0) physW else width.coerceAtLeast(1)
                        val h = if (physH > 0) physH else height.coerceAtLeast(1)
                        windowPreparation = scope.launch {
                            val handle = try {
                                session.awaitWindow(wid, w, h)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Throwable) {
                                com.lagradost.common.logging.AppLogger.e("TrailerDialog: Failed to open WebView", e)
                                0L
                            }
                            if (handle == 0L) {
                                AppToastManager.showError("Could not open the trailer window.")
                                onEmbedStateChange(false, true)
                                return@launch
                            }
                            session.ifCurrent {
                                NativePlayerBridge.syncUiScale(1.0f)
                                NativePlayerBridge.setEventListener(object : NativePlayerBridge.NativePlayerEventListener {
                                    override fun onPlayerEvent(type: String, value: String) {
                                        when {
                                            type == "close" || value.contains("\"close\"") -> {
                                                SwingUtilities.invokeLater {
                                                    if (session.isCurrent()) dismiss()
                                                }
                                            }
                                            type == "embed_loaded" || value.contains("\"embed_loaded\"") -> {
                                                SwingUtilities.invokeLater {
                                                    if (session.isCurrent()) onEmbedStateChange(false, false)
                                                }
                                            }
                                            type == "embed_error" || value.contains("\"embed_error\"") -> {
                                                SwingUtilities.invokeLater {
                                                    if (session.isCurrent()) onEmbedStateChange(false, true)
                                                }
                                            }
                                        }
                                    }
                                })
                                isBridgeReady = true
                            }
                            SwingUtilities.invokeLater { syncPhysicalBounds() }
                        }
                    } catch (e: Throwable) {
                        com.lagradost.common.logging.AppLogger.e("TrailerDialog: Failed to init WebView", e)
                    }
                }

                override fun removeNotify() {
                    isBridgeReady = false
                    windowPreparation?.cancel()
                    super.removeNotify()
                }

                @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
                override fun reshape(x: Int, y: Int, width: Int, height: Int) {
                    super.reshape(x, y, width, height)
                    syncPhysicalBounds()
                }
            }.apply {
                addComponentListener(object : ComponentAdapter() {
                    override fun componentResized(e: ComponentEvent?) {
                        syncPhysicalBounds()
                    }

                    override fun componentMoved(e: ComponentEvent?) {
                        syncPhysicalBounds()
                    }
                })
            }
        }

        val currentIndex = remember(trailers, trailer.id, trailer.url) {
            trailers.indexOfFirst { it.id == trailer.id || it.url == trailer.url }
        }
        val canSwitchTrailers = trailers.size > 1 && onSelectTrailer != null && currentIndex >= 0
        val buttonShapes = LocalDesktopButtonShapes.current
        val iconBtnColors = IconButtonDefaults.iconButtonColors(
            containerColor = Color.White.copy(alpha = 0.06f),
            contentColor = Color.White,
            disabledContainerColor = Color.White.copy(alpha = 0.02f),
            disabledContentColor = Color.White.copy(alpha = 0.25f),
        )
        val iconBtnBorder = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f))

        Column(modifier = Modifier.fillMaxSize()) {
            // Keep controls outside SwingPanel bounds so native HWND rendering never occludes Compose UI.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    DesktopBadgePill(
                        text = trailer.type.ifBlank { "Trailer" }.uppercase(),
                        containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
                        contentColor = MaterialTheme.colorScheme.primary,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.6.sp,
                        contentPadding = PaddingValues(horizontal = 9.dp, vertical = 4.dp),
                    )

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = trailer.name.ifBlank { mediaTitle ?: "Trailer" },
                            color = Color.White,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val subtitle = buildList {
                            mediaTitle?.takeIf { it.isNotBlank() && !it.equals(trailer.name, ignoreCase = true) }?.let(::add)
                            if (trailer.site.isNotBlank()) add(trailer.site)
                            if (canSwitchTrailers) add("${currentIndex + 1} of ${trailers.size}")
                        }.joinToString(" • ")
                        if (subtitle.isNotBlank()) {
                            Text(
                                text = subtitle,
                                color = Color.White.copy(alpha = 0.62f),
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (isEmbedLoading) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(end = 4.dp),
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                text = "Loading embed...",
                                color = Color.White.copy(alpha = 0.68f),
                                fontSize = 12.sp,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    } else if (hasEmbedError) {
                        DesktopBadgePill(
                            text = "Embed blocked or timed out",
                            containerColor = Color(0xFFF59E0B).copy(alpha = 0.16f),
                            contentColor = Color(0xFFFBBF24),
                            border = BorderStroke(1.dp, Color(0xFFF59E0B).copy(alpha = 0.35f)),
                            fontWeight = FontWeight.SemiBold,
                            contentPadding = PaddingValues(horizontal = 9.dp, vertical = 4.dp),
                        )
                    }

                    if (canSwitchTrailers) {
                        DesktopIconButton(
                            onClick = {
                                val prevIndex = (currentIndex - 1 + trailers.size) % trailers.size
                                onSelectTrailer(trailers[prevIndex])
                            },
                            colors = iconBtnColors,
                            border = iconBtnBorder,
                            shape = buttonShapes.icon,
                            modifier = Modifier.size(34.dp),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                                contentDescription = "Previous Trailer",
                                modifier = Modifier.size(18.dp),
                            )
                        }

                        DesktopIconButton(
                            onClick = {
                                val nextIndex = (currentIndex + 1) % trailers.size
                                onSelectTrailer(trailers[nextIndex])
                            },
                            colors = iconBtnColors,
                            border = iconBtnBorder,
                            shape = buttonShapes.icon,
                            modifier = Modifier.size(34.dp),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                contentDescription = "Next Trailer",
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }

                    DesktopIconButton(
                        onClick = { reloadToken++ },
                        colors = iconBtnColors,
                        border = iconBtnBorder,
                        shape = buttonShapes.icon,
                        modifier = Modifier.size(34.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Reload Trailer",
                            modifier = Modifier.size(16.dp),
                        )
                    }

                    DesktopOutlinedButton(
                        onClick = { ExternalLinkHandler.launchSystemBrowser(externalUrl) },
                        shape = buttonShapes.compact,
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.16f)),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        modifier = Modifier.height(34.dp),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(15.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Open in Browser",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }

                    DesktopIconButton(
                        onClick = onDismissRequest,
                        colors = iconBtnColors,
                        border = iconBtnBorder,
                        shape = buttonShapes.icon,
                        modifier = Modifier.size(34.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close Trailer",
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }

            HorizontalDivider(thickness = 1.dp, color = Color.White.copy(alpha = 0.08f))

            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(Color(0xFF0A0B0E))
                    .padding(14.dp),
                contentAlignment = Alignment.Center,
            ) {
                val isHeightConstrained = (maxWidth / maxHeight) > (16f / 9f)
                val viewportShape = RoundedCornerShape(12.dp)
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .aspectRatio(16f / 9f, matchHeightConstraintsFirst = isHeightConstrained)
                        .clip(viewportShape)
                        .border(1.dp, Color.White.copy(alpha = 0.10f), viewportShape),
                    contentAlignment = Alignment.Center,
                ) {
                    SwingPanel(
                        background = Color(0xFF0A0B0E),
                        factory = { canvas },
                        modifier = Modifier.fillMaxSize(),
                        update = { it.syncPhysicalBounds() },
                    )
                }
            }
        }
    }
}
