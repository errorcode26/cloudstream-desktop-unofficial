package com.lagradost.cloudstream3.desktop.ui.screens.manga

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.lagradost.cloudstream3.desktop.sandbox.mihon.MihonSandboxedHost
import com.lagradost.cloudstream3.desktop.ui.components.LocalDesktopTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Image
import java.util.Base64

@Composable
fun MangaCoverImage(
    sourceId: Long,
    url: String?,
    contentDescription: String,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
) {
    val theme = LocalDesktopTheme.current
    var directFailed by remember(url, sourceId) { mutableStateOf(false) }
    var proxiedBitmap by remember(url, sourceId) { mutableStateOf<ImageBitmap?>(null) }

    LaunchedEffect(url, sourceId, directFailed) {
        if (directFailed && !url.isNullOrBlank() && proxiedBitmap == null) {
            runCatching {
                withContext(Dispatchers.IO) {
                    val dto = MihonSandboxedHost.instance.fetchImage(sourceId, url)
                    val bytes = Base64.getDecoder().decode(dto.base64Data)
                    Image.makeFromEncoded(bytes).toComposeImageBitmap()
                }
            }.onSuccess { bmp ->
                proxiedBitmap = bmp
            }
        }
    }

    Surface(
        color = theme.SurfaceElevated,
        modifier = modifier,
    ) {
        when {
            url.isNullOrBlank() -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.MenuBook,
                        contentDescription = contentDescription,
                        tint = theme.TextMuted,
                        modifier = Modifier.size(32.dp),
                    )
                }
            }
            proxiedBitmap != null -> {
                androidx.compose.foundation.Image(
                    bitmap = proxiedBitmap!!,
                    contentDescription = contentDescription,
                    contentScale = contentScale,
                    filterQuality = FilterQuality.High,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            !directFailed -> {
                AsyncImage(
                    model = url,
                    contentDescription = contentDescription,
                    contentScale = contentScale,
                    filterQuality = FilterQuality.High,
                    onError = { directFailed = true },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            else -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.MenuBook,
                        contentDescription = contentDescription,
                        tint = theme.TextMuted,
                        modifier = Modifier.size(28.dp),
                    )
                }
            }
        }
    }
}
