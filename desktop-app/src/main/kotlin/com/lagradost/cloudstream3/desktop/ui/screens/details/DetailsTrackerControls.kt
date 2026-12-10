package com.lagradost.cloudstream3.desktop.ui.screens.details

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.lagradost.cloudstream3.desktop.ui.badges.DesktopBadgeComponents
import com.lagradost.cloudstream3.desktop.ui.components.LocalDesktopTheme
import com.lagradost.cloudstream3.desktop.ui.components.collectIsKeyboardFocusedAsState
import com.lagradost.cloudstream3.desktop.ui.components.desktopInteractiveFocus
import com.lagradost.cloudstream3.desktop.ui.theme.LocalDesktopButtonShapes
import java.util.Locale

internal val TrackerStatusGreen = Color(0xFF4ADE80)
internal val TrackerStatusSky = Color(0xFF38BDF8)
internal val StatusGold = Color(0xFFFBBF24)
internal val StatusRose = Color(0xFFFB7185)
internal val StatusAmber = Color(0xFFF59E0B)

@Composable
internal fun DrawerPreferenceTile(
    label: String,
    value: String,
    accent: Color,
    active: Boolean,
    showDot: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalDesktopTheme.current
    val tileShape = LocalDesktopButtonShapes.current.compact
    val interaction = remember { MutableInteractionSource() }
    val bg = when {
        active -> accent.copy(alpha = 0.12f)
        theme.isLightMode -> theme.SurfaceElevated.copy(alpha = 0.7f)
        theme.isAmoled -> Color(0xFF121216)
        else -> Color.White.copy(alpha = 0.05f)
    }
    val borderColor = when {
        active -> accent.copy(alpha = 0.40f)
        theme.isLightMode -> theme.Divider.copy(alpha = 0.55f)
        else -> Color.White.copy(alpha = 0.10f)
    }

    Surface(
        onClick = onClick,
        interactionSource = interaction,
        shape = tileShape,
        color = bg,
        border = BorderStroke(0.9.dp, borderColor),
        modifier = modifier
            .height(38.dp)
            .desktopInteractiveFocus(interaction, tileShape)
            .pointerHoverIcon(PointerIcon.Hand),
    ) {
        Row(
            modifier = Modifier.fillMaxSize().padding(horizontal = 11.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (showDot) {
                    Box(modifier = Modifier.size(6.dp).background(accent, CircleShape))
                }
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = theme.TextMuted,
                    maxLines = 1,
                )
            }
            Text(
                text = value,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = if (active) accent else theme.TextPrimary,
                maxLines = 1,
            )
        }
    }
}

@Composable
internal fun DrawerStepperControl(
    valueLabel: String,
    canDecrement: Boolean,
    canIncrement: Boolean,
    decrementDescription: String,
    incrementDescription: String,
    onDecrement: () -> Unit,
    onIncrement: () -> Unit,
) {
    val theme = LocalDesktopTheme.current
    val shape = LocalDesktopButtonShapes.current.compact
    val decInteraction = remember { MutableInteractionSource() }
    val incInteraction = remember { MutableInteractionSource() }
    val dividerColor = if (theme.isLightMode) theme.Divider.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.12f)

    Surface(
        shape = shape,
        color = if (theme.isLightMode) theme.SurfaceElevated.copy(alpha = 0.72f) else Color.White.copy(alpha = 0.055f),
        border = BorderStroke(0.9.dp, dividerColor),
        modifier = Modifier.height(34.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxHeight()
                    .width(34.dp)
                    .desktopInteractiveFocus(decInteraction, RoundedCornerShape(topStart = 7.dp, bottomStart = 7.dp), enabled = canDecrement)
                    .then(if (canDecrement) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
                    .clickable(interactionSource = decInteraction, indication = null, enabled = canDecrement, onClick = onDecrement),
            ) {
                Icon(
                    Icons.Default.Remove,
                    contentDescription = decrementDescription,
                    tint = if (canDecrement) theme.TextPrimary else theme.TextMuted.copy(alpha = 0.35f),
                    modifier = Modifier.size(15.dp),
                )
            }
            Box(modifier = Modifier.width(1.dp).fillMaxHeight().background(dividerColor))
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.widthIn(min = 52.dp).padding(horizontal = 10.dp),
            ) {
                Text(
                    text = valueLabel,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = theme.TextPrimary,
                )
            }
            Box(modifier = Modifier.width(1.dp).fillMaxHeight().background(dividerColor))
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxHeight()
                    .width(34.dp)
                    .desktopInteractiveFocus(incInteraction, RoundedCornerShape(topEnd = 7.dp, bottomEnd = 7.dp), enabled = canIncrement)
                    .then(if (canIncrement) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
                    .clickable(interactionSource = incInteraction, indication = null, enabled = canIncrement, onClick = onIncrement),
            ) {
                Icon(
                    Icons.Default.Add,
                    contentDescription = incrementDescription,
                    tint = if (canIncrement) theme.TextPrimary else theme.TextMuted.copy(alpha = 0.35f),
                    modifier = Modifier.size(15.dp),
                )
            }
        }
    }
}

@Composable
internal fun DrawerCompactIconAction(
    icon: ImageVector,
    contentDescription: String,
    size: Dp,
    onClick: () -> Unit,
) {
    val theme = LocalDesktopTheme.current
    val shape = LocalDesktopButtonShapes.current.icon
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val focused by interaction.collectIsKeyboardFocusedAsState()

    Surface(
        onClick = onClick,
        interactionSource = interaction,
        shape = shape,
        color = when {
            hovered || focused -> if (theme.isLightMode) theme.SurfaceElevated else Color.White.copy(alpha = 0.14f)
            theme.isLightMode -> theme.SurfaceElevated.copy(alpha = 0.72f)
            else -> Color.White.copy(alpha = 0.06f)
        },
        border = BorderStroke(
            0.9.dp,
            when {
                hovered || focused -> if (theme.isLightMode) theme.Accent.copy(alpha = 0.45f) else Color.White.copy(alpha = 0.28f)
                theme.isLightMode -> theme.Divider.copy(alpha = 0.5f)
                else -> Color.White.copy(alpha = 0.10f)
            },
        ),
        modifier = Modifier
            .size(size)
            .desktopInteractiveFocus(interaction, shape)
            .pointerHoverIcon(PointerIcon.Hand),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = theme.TextPrimary,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

@Composable
internal fun DrawerGlassCard(
    modifier: Modifier = Modifier,
    accentTint: Color? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val theme = LocalDesktopTheme.current
    val shape = RoundedCornerShape(14.dp)
    val baseFill = when {
        theme.isLightMode -> Color.White.copy(alpha = 0.64f)
        theme.isAmoled -> Color(0xFF111115)
        else -> Color.White.copy(alpha = 0.052f)
    }
    val borderColor = when {
        accentTint != null -> accentTint.copy(alpha = if (theme.isLightMode) 0.35f else 0.26f)
        theme.isLightMode -> theme.Divider.copy(alpha = 0.50f)
        else -> Color.White.copy(alpha = 0.10f)
    }
    Surface(
        shape = shape,
        color = baseFill,
        border = BorderStroke(0.9.dp, borderColor),
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = content,
        )
    }
}

@Composable
internal fun DrawerSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val theme = LocalDesktopTheme.current
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title.uppercase(Locale.US),
            style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.5.sp),
            fontWeight = FontWeight.SemiBold,
            color = theme.TextMuted,
        )
        if (trailing != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                content = trailing,
            )
        }
    }
}

@Composable
internal fun TrackerPosterThumbnail(
    posterUrl: String?,
    trackerId: String,
    brandColor: Color,
    modifier: Modifier = Modifier,
) {
    val context = LocalPlatformContext.current
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(brandColor.copy(alpha = 0.14f))
            .border(1.dp, Color.White.copy(alpha = 0.16f), shape),
        contentAlignment = Alignment.Center,
    ) {
        DesktopBadgeComponents.TrackerBrandIcon(trackerId = trackerId, size = 18.dp)
        if (!posterUrl.isNullOrBlank()) {
            AsyncImage(
                model = remember(posterUrl, context) {
                    ImageRequest.Builder(context)
                        .data(posterUrl)
                        .size(160, 240)
                        .crossfade(true)
                        .build()
                },
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}
