package com.lagradost.cloudstream3.desktop.ui.screens.settings.appearance

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lagradost.cloudstream3.desktop.ui.components.CloudstreamCustomDialog
import com.lagradost.cloudstream3.desktop.ui.components.DesktopBadgePill
import com.lagradost.cloudstream3.desktop.ui.components.DesktopButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopFilledTonalButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopOutlinedButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopVerticalScrollbar
import com.lagradost.cloudstream3.desktop.ui.components.LocalDesktopTheme
import com.lagradost.cloudstream3.desktop.ui.components.cardDepthVisual
import com.lagradost.cloudstream3.desktop.ui.components.desktopDragScroll
import com.lagradost.cloudstream3.desktop.ui.screens.settings.SettingsGroupCard
import com.lagradost.cloudstream3.desktop.ui.screens.settings.SettingsSliderItem
import com.lagradost.cloudstream3.desktop.ui.screens.settings.SettingsToggleItem
import com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig
import com.lagradost.cloudstream3.desktop.ui.theme.CardDepthPreset
import com.lagradost.cloudstream3.desktop.ui.theme.CardDepthStyleState
import com.lagradost.cloudstream3.desktop.ui.theme.CardDepthSurface
import com.lagradost.cloudstream3.desktop.ui.theme.LocalDesktopButtonShapes
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun CardDepthSettingsGroup(
    embeddedInCard: Boolean = false,
) {
    if (embeddedInCard) {
        CardDepthSettingsBody()
    } else {
        SettingsGroupCard(title = "Poster Depth & Card Edges") {
            CardDepthSettingsBody()
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CardDepthSettingsBody() {
    val depthStyle by AppearanceConfig.cardDepthStyle.collectAsState()
    val posterRoundingDp by AppearanceConfig.posterRoundingDp.collectAsState()
    var showFineTuneStudio by remember { mutableStateOf(false) }

    val chipShape = LocalDesktopButtonShapes.current.compact
    val activePreset = depthStyle.matchingPreset()

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 14.dp)) {
                Text(
                    text = "Rim Lighting & Surface Sheen",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = if (depthStyle.enabled) {
                        val widthStr = String.format(Locale.US, "%.2f", depthStyle.edgeThicknessDp)
                        "Preset: ${activePreset.label} • Rim ${depthStyle.edgeStrengthPercent}% • Width ${widthStr}dp • Sheen ${depthStyle.sheenStrengthPercent}% • ${depthStyle.activeSurfaceCount()}/5 surfaces"
                    } else {
                        "Disabled across all card surfaces"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            DesktopFilledTonalButton(
                onClick = { showFineTuneStudio = true },
                modifier = Modifier.height(36.dp),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.Tune,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text("Fine-Tune Studio", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            listOf(
                CardDepthPreset.OFF,
                CardDepthPreset.SUBTLE,
                CardDepthPreset.BALANCED,
                CardDepthPreset.CRISP,
            ).forEach { preset ->
                val selected = activePreset == preset
                FilterChip(
                    selected = selected,
                    onClick = { AppearanceConfig.applyCardDepthPreset(preset) },
                    shape = chipShape,
                    label = {
                        Text(
                            text = preset.label,
                            maxLines = 1,
                            softWrap = false,
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primary,
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                )
            }
            if (activePreset == CardDepthPreset.CUSTOM) {
                DesktopBadgePill(
                    text = "Custom (${depthStyle.edgeStrengthPercent}% / ${depthStyle.sheenStrengthPercent}%)",
                    containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                    contentColor = MaterialTheme.colorScheme.primary,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                )
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

        SettingsToggleItem(
            label = "Card Resting Edge Borders",
            subtitle = "Shows a hairline frame around posters, episodes, and history cards before hover or focus",
            checked = depthStyle.restingCardEdgeEnabled,
            onCheckedChange = { AppearanceConfig.setRestingCardEdgeEnabled(it) },
        )

        if (depthStyle.enabled) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

            DepthQuickSelectorRow(
                label = "Edge Glow Intensity",
                options = listOf(
                    28 to "Subtle 28%",
                    42 to "Balanced 42%",
                    56 to "Crisp 56%",
                    75 to "Strong 75%",
                ),
                isSelected = { depthStyle.edgeStrengthPercent == it },
                onSelect = { AppearanceConfig.setPosterDepthEdgeStrengthPercent(it) },
            )

            DepthQuickSelectorRow(
                label = "Border Thickness",
                options = listOf(
                    0.85f to "Hairline 0.85dp",
                    1.15f to "Standard 1.15dp",
                    1.65f to "Crisp 1.65dp",
                    2.50f to "Bold 2.5dp",
                ),
                isSelected = { abs(depthStyle.edgeThicknessDp - it) < 0.04f },
                onSelect = { targetDp ->
                    AppearanceConfig.setCardDepthStyle(
                        depthStyle.copy(
                            restingCardEdgeEnabled = true,
                            edgeThicknessDp = targetDp,
                        ),
                    )
                },
            )

            DepthQuickSelectorRow(
                label = "Top Glass Sheen & Wrap Coverage",
                options = listOf(
                    0 to "Sheen Off",
                    10 to "Soft 10%",
                    18 to "Bright 18%",
                    30 to "Gloss 30%",
                ),
                isSelected = { depthStyle.sheenStrengthPercent == it },
                onSelect = { AppearanceConfig.setPosterDepthSheenStrengthPercent(it) },
            )

            DepthQuickSelectorRow(
                label = "Edge Perimeter Coverage",
                options = listOf(
                    0 to "Top Rim",
                    25 to "Soft Wrap",
                    65 to "Deep Wrap",
                    100 to "Full Frame",
                ),
                isSelected = { depthStyle.edgeCoveragePercent == it },
                onSelect = { AppearanceConfig.setPosterDepthEdgeCoveragePercent(it) },
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Active Surfaces",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CardDepthSurface.entries.forEach { surface ->
                        val surfaceEnabled = depthStyle.isEnabledFor(surface)
                        FilterChip(
                            selected = surfaceEnabled,
                            onClick = {
                                AppearanceConfig.setCardDepthSurfaceEnabled(surface, !surfaceEnabled)
                            },
                            shape = chipShape,
                            leadingIcon = if (surfaceEnabled) {
                                {
                                    Icon(
                                        imageVector = Icons.Default.Check,
                                        contentDescription = null,
                                        modifier = Modifier.size(14.dp),
                                    )
                                }
                            } else {
                                null
                            },
                            label = {
                                Text(
                                    text = surface.label,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.22f),
                                selectedLabelColor = MaterialTheme.colorScheme.primary,
                                selectedLeadingIconColor = MaterialTheme.colorScheme.primary,
                            ),
                        )
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

            SettingsSliderItem(
                label = "Poster Corner Radius",
                subtitle = "$posterRoundingDp dp rounded artwork corners",
                value = posterRoundingDp.toFloat(),
                onValueChange = { AppearanceConfig.setPosterRoundingDp(it.roundToInt()) },
                valueRange = 0f..24f,
                steps = 11,
            )
        }
    }

    CardDepthFineTuneDialog(
        show = showFineTuneStudio,
        onDismissRequest = { showFineTuneStudio = false },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CardDepthFineTuneDialog(
    show: Boolean,
    onDismissRequest: () -> Unit,
) {
    val depthStyle by AppearanceConfig.cardDepthStyle.collectAsState()
    val posterRoundingDp by AppearanceConfig.posterRoundingDp.collectAsState()
    val theme = LocalDesktopTheme.current
    val chipShape = LocalDesktopButtonShapes.current.compact

    CloudstreamCustomDialog(
        show = show,
        onDismissRequest = onDismissRequest,
        modifier = Modifier.fillMaxWidth(0.76f).fillMaxHeight(0.84f),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Card Depth & Edge Studio",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = theme.TextPrimary,
                )
                Text(
                    text = "Shape rim bevel strength, glass sheen, edge wrap coverage, bottom contour, and active surfaces in real time.",
                    style = MaterialTheme.typography.bodySmall,
                    color = theme.TextMuted,
                )
            }

            HorizontalDivider(color = theme.Divider.copy(alpha = 0.5f))

            Row(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                // Left Control Column
                val controlScroll = rememberScrollState()
                Box(
                    modifier = Modifier
                        .weight(1.15f)
                        .fillMaxHeight(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .desktopDragScroll(controlScroll, Orientation.Vertical)
                            .verticalScroll(controlScroll)
                            .padding(end = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        SettingsToggleItem(
                            label = "Enable Card Depth Effect",
                            subtitle = "Overhead edge bevel and subtle surface sheen across enabled card groups",
                            checked = depthStyle.enabled,
                            onCheckedChange = { AppearanceConfig.setPosterDepthEffectEnabled(it) },
                        )

                        SettingsToggleItem(
                            label = "Card Resting Edge Borders",
                            subtitle = "Draw subtle borders around idle cards instead of only on hover",
                            checked = depthStyle.restingCardEdgeEnabled,
                            onCheckedChange = { AppearanceConfig.setRestingCardEdgeEnabled(it) },
                        )

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            listOf(
                                CardDepthPreset.SUBTLE,
                                CardDepthPreset.BALANCED,
                                CardDepthPreset.CRISP,
                            ).forEach { preset ->
                                val selected = depthStyle.matchingPreset() == preset
                                FilterChip(
                                    selected = selected,
                                    onClick = { AppearanceConfig.applyCardDepthPreset(preset) },
                                    shape = chipShape,
                                    label = { Text(preset.label, maxLines = 1, softWrap = false) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = MaterialTheme.colorScheme.primary,
                                        selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                                    ),
                                )
                            }
                        }

                        // 2D Rim vs Sheen Interactive Pad
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "Rim & Sheen Balance Pad",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = theme.TextPrimary,
                                )
                                DesktopBadgePill(
                                    text = "Rim ${depthStyle.edgeStrengthPercent}% • Sheen ${depthStyle.sheenStrengthPercent}%",
                                    containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                                    contentColor = MaterialTheme.colorScheme.primary,
                                )
                            }

                            DepthBalancePad(
                                edgePercent = depthStyle.edgeStrengthPercent,
                                sheenPercent = depthStyle.sheenStrengthPercent,
                                enabled = depthStyle.enabled,
                                onChanged = { edge, sheen ->
                                    AppearanceConfig.setCardDepthStyle(
                                        depthStyle.copy(
                                            enabled = true,
                                            edgeStrengthPercent = edge,
                                            sheenStrengthPercent = sheen,
                                        ),
                                    )
                                },
                            )
                        }

                        SettingsSliderItem(
                            label = "Border Thickness",
                            subtitle = "${String.format(Locale.US, "%.2f", depthStyle.edgeThicknessDp)} dp edge frame width",
                            value = depthStyle.edgeThicknessDp,
                            onValueChange = { AppearanceConfig.setPosterDepthEdgeThicknessDp(it) },
                            valueRange = CardDepthStyleState.MIN_EDGE_THICKNESS_DP..CardDepthStyleState.MAX_EDGE_THICKNESS_DP,
                            steps = 9,
                        )

                        SettingsSliderItem(
                            label = "Rim Wrap Coverage",
                            subtitle = "${depthStyle.edgeCoveragePercent}% perimeter wrap (0% focuses on top edge; 100% wraps evenly)",
                            value = depthStyle.edgeCoveragePercent.toFloat(),
                            onValueChange = { AppearanceConfig.setPosterDepthEdgeCoveragePercent(it.roundToInt()) },
                            valueRange = 0f..100f,
                            steps = 19,
                        )

                        SettingsSliderItem(
                            label = "Bottom Edge Contour",
                            subtitle = "${depthStyle.bottomContourAlphaPercent}% bottom shadow weight (fades out cleanly above 50% wrap)",
                            value = depthStyle.bottomContourAlphaPercent.toFloat(),
                            onValueChange = { AppearanceConfig.setPosterDepthBottomContourPercent(it.roundToInt()) },
                            valueRange = 0f..60f,
                            steps = 11,
                        )

                        SettingsSliderItem(
                            label = "Poster Corner Radius",
                            subtitle = "$posterRoundingDp dp corner curve",
                            value = posterRoundingDp.toFloat(),
                            onValueChange = { AppearanceConfig.setPosterRoundingDp(it.roundToInt()) },
                            valueRange = 0f..24f,
                            steps = 11,
                        )

                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "Apply To Surfaces",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = theme.TextPrimary,
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                CardDepthSurface.entries.forEach { surface ->
                                    val checked = depthStyle.isEnabledFor(surface)
                                    FilterChip(
                                        selected = checked,
                                        onClick = {
                                            AppearanceConfig.setCardDepthSurfaceEnabled(surface, !checked)
                                        },
                                        shape = chipShape,
                                        leadingIcon = if (checked) {
                                            {
                                                Icon(
                                                    imageVector = Icons.Default.Check,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(14.dp),
                                                )
                                            }
                                        } else {
                                            null
                                        },
                                        label = { Text(surface.label, maxLines = 1, softWrap = false) },
                                    )
                                }
                            }
                        }
                    }

                    DesktopVerticalScrollbar(
                        scrollState = controlScroll,
                        modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                    )
                }

                // Right Live Card Preview Stage
                Surface(
                    modifier = Modifier
                        .weight(0.85f)
                        .fillMaxHeight(),
                    shape = RoundedCornerShape(16.dp),
                    color = theme.Background,
                    border = BorderStroke(1.dp, theme.Divider.copy(alpha = 0.5f)),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Live Surface Preview",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = theme.TextPrimary,
                            )
                            Text(
                                text = if (depthStyle.enabled) "Active" else "Off",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (depthStyle.enabled) MaterialTheme.colorScheme.primary else theme.TextMuted,
                                fontWeight = FontWeight.Bold,
                            )
                        }

                        // Portrait Poster Card Preview
                        DepthPreviewCard(
                            title = "Feature Film",
                            subtitle = "2:3 Poster Card",
                            aspectRatio = 2f / 3f,
                            cardWidthFraction = 0.56f,
                            cornerDp = posterRoundingDp,
                            depthStyle = depthStyle,
                            surface = CardDepthSurface.POSTERS,
                            paletteColors = listOf(Color(0xFF1F2B47), Color(0xFF0E131F)),
                            isLightMode = theme.isLightMode,
                        )

                        // Landscape Episode / Continue Watching Card Preview
                        DepthPreviewCard(
                            title = "Episode 4 • Turning Point",
                            subtitle = "16:9 Episode / History Card",
                            aspectRatio = 16f / 9f,
                            cardWidthFraction = 0.88f,
                            cornerDp = posterRoundingDp,
                            depthStyle = depthStyle,
                            surface = CardDepthSurface.EPISODE_CARDS,
                            paletteColors = listOf(Color(0xFF282038), Color(0xFF12101A)),
                            isLightMode = theme.isLightMode,
                        )
                    }
                }
            }

            // Grouped Footer Actions per AGENTS.md §9.5
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DesktopOutlinedButton(
                    onClick = { AppearanceConfig.resetCardDepthSettings() },
                    modifier = Modifier.height(40.dp),
                ) {
                    Text("Reset Defaults")
                }
                DesktopButton(
                    onClick = onDismissRequest,
                    modifier = Modifier.height(40.dp),
                ) {
                    Text("Done")
                }
            }
        }
    }
}

@Composable
private fun DepthBalancePad(
    edgePercent: Int,
    sheenPercent: Int,
    enabled: Boolean,
    onChanged: (edgePercent: Int, sheenPercent: Int) -> Unit,
) {
    val theme = LocalDesktopTheme.current
    val primary = MaterialTheme.colorScheme.primary
    val currentOnChanged by rememberUpdatedState(onChanged)
    val padShape = RoundedCornerShape(14.dp)

    val gridColor = if (theme.isLightMode) theme.Divider.copy(alpha = 0.65f) else Color.White.copy(alpha = 0.10f)
    val bgColor = if (theme.isLightMode) theme.SurfaceCard else Color(0xFF10131C)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(152.dp)
            .clip(padShape)
            .background(bgColor)
            .border(1.dp, theme.Divider.copy(alpha = 0.55f), padShape)
            .pointerInput(Unit) {
                detectTapGestures { pos ->
                    val w = size.width.toFloat().coerceAtLeast(1f)
                    val h = size.height.toFloat().coerceAtLeast(1f)
                    val xPct = ((pos.x / w) * 100f).roundToInt().coerceIn(0, 100)
                    val yPct = ((1f - pos.y / h) * 100f).roundToInt().coerceIn(0, 100)
                    currentOnChanged(xPct, yPct)
                }
            }
            .pointerInput(Unit) {
                detectDragGestures { change, _ ->
                    change.consume()
                    val w = size.width.toFloat().coerceAtLeast(1f)
                    val h = size.height.toFloat().coerceAtLeast(1f)
                    val xPct = ((change.position.x / w) * 100f).roundToInt().coerceIn(0, 100)
                    val yPct = ((1f - change.position.y / h) * 100f).roundToInt().coerceIn(0, 100)
                    currentOnChanged(xPct, yPct)
                }
            },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            listOf(0.25f, 0.5f, 0.75f).forEach { fraction ->
                drawLine(
                    color = gridColor,
                    start = Offset(w * fraction, 0f),
                    end = Offset(w * fraction, h),
                    strokeWidth = 1f,
                )
                drawLine(
                    color = gridColor,
                    start = Offset(0f, h * fraction),
                    end = Offset(w, h * fraction),
                    strokeWidth = 1f,
                )
            }

            val cx = (edgePercent / 100f).coerceIn(0f, 1f) * w
            val cy = (1f - (sheenPercent / 100f).coerceIn(0f, 1f)) * h
            drawLine(
                color = primary.copy(alpha = 0.45f),
                start = Offset(cx, 0f),
                end = Offset(cx, h),
                strokeWidth = 1.5f,
            )
            drawLine(
                color = primary.copy(alpha = 0.45f),
                start = Offset(0f, cy),
                end = Offset(w, cy),
                strokeWidth = 1.5f,
            )
            drawCircle(
                color = if (enabled) primary.copy(alpha = 0.24f) else gridColor,
                radius = 16f,
                center = Offset(cx, cy),
            )
            drawCircle(
                color = if (enabled) primary else Color.Gray,
                radius = 7f,
                center = Offset(cx, cy),
            )
        }

        Text(
            text = "Higher Sheen ↑",
            style = MaterialTheme.typography.labelSmall,
            color = theme.TextMuted,
            modifier = Modifier.align(Alignment.TopStart).padding(8.dp),
        )
        Text(
            text = "Stronger Rim →",
            style = MaterialTheme.typography.labelSmall,
            color = theme.TextMuted,
            modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> DepthQuickSelectorRow(
    label: String,
    options: List<Pair<T, String>>,
    isSelected: (T) -> Boolean,
    onSelect: (T) -> Unit,
) {
    val chipShape = LocalDesktopButtonShapes.current.compact
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            options.forEach { (value, text) ->
                val selected = isSelected(value)
                FilterChip(
                    selected = selected,
                    onClick = { onSelect(value) },
                    shape = chipShape,
                    label = {
                        Text(
                            text = text,
                            maxLines = 1,
                            softWrap = false,
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primary,
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                )
            }
        }
    }
}

@Composable
private fun DepthPreviewCard(
    title: String,
    subtitle: String,
    aspectRatio: Float,
    cardWidthFraction: Float,
    cornerDp: Int,
    depthStyle: CardDepthStyleState,
    surface: CardDepthSurface,
    paletteColors: List<Color>,
    isLightMode: Boolean,
) {
    val shape = remember(cornerDp) { RoundedCornerShape(cornerDp.dp) }
    val borderStroke = if (depthStyle.restingCardEdgeEnabled) {
        BorderStroke(
            depthStyle.edgeThicknessDp.dp,
            if (isLightMode) Color.Black.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.16f),
        )
    } else {
        null
    }

    val applyDepth = depthStyle.isEnabledFor(surface)
    val depthModifier = if (applyDepth) {
        Modifier.cardDepthVisual(
            shape = shape,
            edgeStrength = depthStyle.edgeStrength,
            sheenStrength = depthStyle.sheenStrength,
            edgeCoverage = depthStyle.edgeCoverage,
            bottomShadowAlpha = depthStyle.bottomContourAlpha,
            edgeThicknessDp = depthStyle.edgeThicknessDp,
        )
    } else {
        Modifier
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth(cardWidthFraction)
            .aspectRatio(aspectRatio)
            .then(depthModifier),
        shape = shape,
        border = borderStroke,
        color = Color.Transparent,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Brush.linearGradient(colors = paletteColors)),
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.78f)),
                        ),
                    )
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = title,
                        color = Color.White,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = subtitle,
                        color = Color.White.copy(alpha = 0.72f),
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
