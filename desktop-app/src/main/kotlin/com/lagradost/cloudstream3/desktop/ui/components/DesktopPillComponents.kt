package com.lagradost.cloudstream3.desktop.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp

/**
 * Single-line badge/tag pill with softWrap disabled so labels never wrap vertically across narrow columns.
 */
@Composable
fun DesktopBadgePill(
    text: String,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier,
    border: BorderStroke? = null,
    shape: Shape = RoundedCornerShape(6.dp),
    style: TextStyle = MaterialTheme.typography.labelSmall,
    fontSize: TextUnit = TextUnit.Unspecified,
    fontWeight: FontWeight = FontWeight.SemiBold,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    contentPadding: PaddingValues = PaddingValues(horizontal = 7.dp, vertical = 2.dp),
    leadingIcon: ImageVector? = null,
    leadingIconSize: Dp = 11.dp,
    leadingIconTint: Color = contentColor,
    leadingContent: (@Composable RowScope.() -> Unit)? = null,
    itemSpacing: Dp = 4.dp,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
) {
    val resolvedStyle = style.copy(
        fontWeight = fontWeight,
        fontSize = if (fontSize != TextUnit.Unspecified) fontSize else style.fontSize,
        letterSpacing = if (letterSpacing != TextUnit.Unspecified) letterSpacing else style.letterSpacing,
    )

    val pillContent: @Composable () -> Unit = {
        Row(
            modifier = Modifier.padding(contentPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(itemSpacing),
        ) {
            if (leadingContent != null) {
                leadingContent()
            } else if (leadingIcon != null) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    tint = leadingIconTint,
                    modifier = Modifier.size(leadingIconSize),
                )
            }
            Text(
                text = text,
                style = resolvedStyle,
                color = contentColor,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }

    if (onClick != null) {
        Surface(
            onClick = onClick,
            enabled = enabled,
            shape = shape,
            color = containerColor,
            border = border,
            modifier = if (enabled) modifier.pointerHoverIcon(PointerIcon.Hand) else modifier,
            content = pillContent,
        )
    } else {
        Surface(
            shape = shape,
            color = containerColor,
            border = border,
            modifier = modifier,
            content = pillContent,
        )
    }
}

/**
 * Compact numeric count pill aligned to single-line layout rules.
 */
@Composable
fun DesktopCountPill(
    count: Int,
    containerColor: Color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f),
    contentColor: Color = MaterialTheme.colorScheme.onPrimaryContainer,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(8.dp),
    style: TextStyle = MaterialTheme.typography.labelMedium,
    fontSize: TextUnit = TextUnit.Unspecified,
    contentPadding: PaddingValues = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
) {
    DesktopBadgePill(
        text = count.toString(),
        containerColor = containerColor,
        contentColor = contentColor,
        modifier = modifier,
        shape = shape,
        style = style,
        fontSize = fontSize,
        fontWeight = FontWeight.Bold,
        contentPadding = contentPadding,
    )
}

/**
 * Title header row that yields width via weight(fill = false) before shrinking sibling badges.
 */
@Composable
fun DesktopTitleBadgeRow(
    title: String,
    modifier: Modifier = Modifier,
    titleColor: Color = MaterialTheme.colorScheme.onSurface,
    titleStyle: TextStyle = MaterialTheme.typography.titleMedium,
    titleFontWeight: FontWeight = FontWeight.Bold,
    spacing: Dp = 8.dp,
    badges: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing),
    ) {
        Text(
            text = title,
            style = titleStyle,
            fontWeight = titleFontWeight,
            color = titleColor,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        badges()
    }
}

/**
 * Wrapping chip container so multiple pills wrap onto whole new lines instead of crushing widths.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DesktopChipFlowRow(
    modifier: Modifier = Modifier,
    horizontalSpacing: Dp = 6.dp,
    verticalSpacing: Dp = 6.dp,
    maxLines: Int = Int.MAX_VALUE,
    content: @Composable FlowRowScope.() -> Unit,
) {
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(horizontalSpacing),
        verticalArrangement = Arrangement.spacedBy(verticalSpacing),
        maxLines = maxLines,
        content = content,
    )
}
