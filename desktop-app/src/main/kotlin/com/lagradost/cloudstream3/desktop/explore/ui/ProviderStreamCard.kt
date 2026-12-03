package com.lagradost.cloudstream3.desktop.explore.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.lagradost.cloudstream3.desktop.explore.models.ProviderMatch
import com.lagradost.cloudstream3.desktop.ui.badges.DesktopBadgeComponents
import com.lagradost.cloudstream3.desktop.ui.components.LocalDesktopTheme
import com.lagradost.cloudstream3.desktop.ui.components.collectIsKeyboardFocusedAsState
import com.lagradost.cloudstream3.desktop.ui.components.desktopInteractiveFocus

@Composable
internal fun ProviderFilterPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val theme = LocalDesktopTheme.current
    val interactionSource = remember { MutableInteractionSource() }
    val pillShape = com.lagradost.cloudstream3.desktop.ui.theme.LocalDesktopButtonShapes.current.compact
    val accent = MaterialTheme.colorScheme.primary
    Surface(
        shape = pillShape,
        color = if (selected) accent.copy(alpha = 0.17f) else theme.TextPrimary.copy(alpha = 0.045f),
        border = BorderStroke(1.dp, if (selected) accent.copy(alpha = 0.60f) else theme.TextPrimary.copy(alpha = 0.12f)),
        modifier = Modifier
            .clip(pillShape)
            .hoverable(interactionSource)
            .desktopInteractiveFocus(interactionSource = interactionSource, shape = pillShape)
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick),
    ) {
        Text(
            text = label,
            fontSize = 11.5.sp,
            fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.Medium,
            color = theme.TextPrimary,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
        )
    }
}

@Composable
internal fun ProviderStreamCard(
    match: ProviderMatch,
    iconUrl: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    year: Int? = null,
) {
    val theme = LocalDesktopTheme.current
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val focused by interaction.collectIsKeyboardFocusedAsState()
    val highlighted = hovered || focused
    val shape = RoundedCornerShape(12.dp)
    val accent = MaterialTheme.colorScheme.primary

    Surface(
        shape = shape,
        color = Color.Transparent,
        border = BorderStroke(1.dp, if (highlighted) accent.copy(alpha = 0.50f) else theme.TextPrimary.copy(alpha = 0.05f)),
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Brush.horizontalGradient(
                if (highlighted) listOf(accent.copy(alpha = 0.21f), accent.copy(alpha = 0.04f))
                else listOf(theme.TextPrimary.copy(alpha = 0.065f), theme.TextPrimary.copy(alpha = 0.012f)),
            ))
            .hoverable(interaction)
            .desktopInteractiveFocus(interactionSource = interaction, shape = shape)
            .clickable(interactionSource = interaction, indication = null, onClickLabel = "Open details", onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ProviderLogo(match.providerName, iconUrl)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = match.displayTitle.ifBlank { match.searchResponse.name },
                    color = theme.TextPrimary,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = listOfNotNull(match.providerName, year?.toString()).joinToString(" · "),
                    color = theme.TextMuted,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (match.hasSub || match.hasDub) {
                DesktopBadgeComponents.SubDubBadge(hasSub = match.hasSub, hasDub = match.hasDub)
            }
            match.qualityText?.takeIf(String::isNotBlank)?.let { DesktopBadgeComponents.QualityBadge(quality = it) }
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                contentDescription = null,
                tint = if (highlighted) accent else theme.TextMuted,
                modifier = Modifier.size(17.dp),
            )
        }
    }
}

@Composable
private fun ProviderLogo(providerName: String, iconUrl: String?, modifier: Modifier = Modifier) {
    val theme = LocalDesktopTheme.current
    var decoded by remember(iconUrl) { mutableStateOf(false) }
    Box(
        modifier.size(38.dp).clip(RoundedCornerShape(9.dp)).background(theme.TextMuted.copy(alpha = 0.12f)),
        contentAlignment = Alignment.Center,
    ) {
        if (iconUrl.isNullOrBlank() || !decoded) {
            Text(
                providerName.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "•",
                style = MaterialTheme.typography.labelLarge,
                color = theme.TextMuted,
            )
        }
        if (!iconUrl.isNullOrBlank()) {
            AsyncImage(
                model = iconUrl,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.matchParentSize().padding(4.dp),
                onLoading = { decoded = false },
                onSuccess = { decoded = true },
                onError = { decoded = false },
            )
        }
    }
}
