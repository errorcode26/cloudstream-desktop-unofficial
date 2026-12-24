package com.lagradost.cloudstream3.desktop.player.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lagradost.cloudstream3.desktop.ui.theme.ButtonShapeStyle
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import java.util.Locale

internal object ComposePlayerTokens {
    val SurfaceBase = Color(0xFF0F1116)
    val SurfacePopover = Color(0xE812141A)
    val SurfaceControl = Color(0xFF1C1F28)
    val SurfaceHover = Color(0x14FFFFFF)
    val BorderSubtle = Color(0x12FFFFFF)
    val BorderDefault = Color(0x1AFFFFFF)
    val BorderStrong = Color(0x2EFFFFFF)
    val DrawerScrim = Color(0xC70C0E12)

    val GlassStyle = HazeStyle(
        backgroundColor = Color(0xA60E1016),
        tint = HazeTint(Color(0x660E1016)),
        blurRadius = 22.dp,
        noiseFactor = 0.03f,
    )

    val PanelGlassStyle = HazeStyle(
        backgroundColor = Color(0xD6101218),
        tint = HazeTint(Color(0x88101218)),
        blurRadius = 28.dp,
        noiseFactor = 0.03f,
    )

    val DrawerGlassStyle = HazeStyle(
        backgroundColor = Color(0xE80B0D12),
        tint = HazeTint(Color(0x9E0A0C12)),
        blurRadius = 28.dp,
        noiseFactor = 0.04f,
    )

    fun buttonRadius(style: ButtonShapeStyle): Dp = when (style) {
        ButtonShapeStyle.ROUNDED -> 12.dp
        ButtonShapeStyle.SOFT -> 8.dp
        ButtonShapeStyle.PILL -> 999.dp
        ButtonShapeStyle.SHARP -> 4.dp
    }
}

internal fun Modifier.playerGlass(
    hazeState: HazeState,
    shape: Shape,
    panel: Boolean = false,
): Modifier = this
    .clip(shape)
    .hazeEffect(
        state = hazeState,
        style = if (panel) ComposePlayerTokens.PanelGlassStyle else ComposePlayerTokens.GlassStyle,
    )
    .border(1.dp, ComposePlayerTokens.BorderDefault, shape)

internal fun formatPlayerTime(ms: Long): String {
    if (ms <= 0L) return "0:00"
    val totalSec = ms / 1000L
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    return if (h > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    } else {
        String.format(Locale.US, "%d:%02d", m, s)
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun PlayerHudIconButton(
    icon: ImageVector,
    contentDescription: String,
    shape: Shape,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    iconSize: Dp = 22.dp,
    tint: Color = Color.White,
    active: Boolean = false,
    frameless: Boolean = false,
    badgeText: String? = null,
) {
    val accent = MaterialTheme.colorScheme.primary
    var hovered by remember { mutableStateOf(false) }
    val bg = when {
        active -> accent.copy(alpha = 0.20f)
        hovered -> Color.White.copy(alpha = if (frameless) 0.13f else 0.14f)
        frameless -> Color.Transparent
        else -> Color.White.copy(alpha = 0.06f)
    }
    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(bg)
            .onPointerEvent(PointerEventType.Enter) { hovered = true }
            .onPointerEvent(PointerEventType.Exit) { hovered = false }
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = when {
                active -> accent
                hovered -> Color.White
                else -> tint.copy(alpha = if (frameless) 0.90f else 1f)
            },
            modifier = Modifier.size(iconSize),
        )
        if (!badgeText.isNullOrBlank()) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .clip(RoundedCornerShape(4.dp))
                    .background(accent)
                    .padding(horizontal = 3.dp, vertical = 1.dp),
            ) {
                Text(
                    text = badgeText,
                    color = Color.White,
                    fontSize = 8.5.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun PlayerGlassPill(
    label: String,
    shape: Shape,
    active: Boolean = false,
    frameless: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = null,
    badgeText: String? = null,
) {
    val accent = MaterialTheme.colorScheme.primary
    var hovered by remember { mutableStateOf(false) }
    val bg = when {
        active -> accent.copy(alpha = if (frameless) 0.18f else 0.24f)
        hovered -> Color.White.copy(alpha = 0.12f)
        frameless -> Color.Transparent
        else -> Color.White.copy(alpha = 0.08f)
    }
    val border = when {
        active -> accent.copy(alpha = if (frameless) 0.42f else 0.65f)
        hovered && frameless -> Color.White.copy(alpha = 0.08f)
        frameless -> Color.Transparent
        else -> ComposePlayerTokens.BorderDefault
    }
    Box(
        modifier = modifier
            .clip(shape)
            .background(bg)
            .border(1.dp, border, shape)
            .onPointerEvent(PointerEventType.Enter) { hovered = true }
            .onPointerEvent(PointerEventType.Exit) { hovered = false }
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 12.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.foundation.layout.Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(7.dp),
        ) {
            if (leadingIcon != null) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    tint = if (active) accent else if (hovered) Color.White else Color.White.copy(alpha = 0.90f),
                    modifier = Modifier.size(17.dp),
                )
            }
            Text(
                text = label,
                color = if (active || hovered) Color.White else Color.White.copy(alpha = 0.90f),
                fontSize = 13.sp,
                fontWeight = if (active || frameless) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
            )
            if (!badgeText.isNullOrBlank()) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(5.dp))
                        .background(Color.White.copy(alpha = if (hovered) 0.22f else 0.14f))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = badgeText,
                        color = if (hovered) Color.White else Color.White.copy(alpha = 0.90f),
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

internal enum class ActivePlayerPanel {
    NONE,
    QUALITY_SERVER,
    AUDIO_SUBS,
    SUBTITLE_APPEARANCE,
    EPISODES,
    CHAPTERS,
    SPEED,
    ASPECT,
    SETTINGS,
    PAUSE_INFO_SETTINGS,
}
