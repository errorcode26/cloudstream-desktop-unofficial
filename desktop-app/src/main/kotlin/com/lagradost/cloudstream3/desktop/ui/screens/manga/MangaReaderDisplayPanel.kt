package com.lagradost.cloudstream3.desktop.ui.screens.manga

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Compare
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lagradost.cloudstream3.desktop.ui.components.DesktopBadgePill
import com.lagradost.cloudstream3.desktop.ui.components.DesktopIconButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopOutlinedButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopVerticalScrollbar
import com.lagradost.cloudstream3.desktop.ui.components.FocusLayerBoundary
import com.lagradost.cloudstream3.desktop.ui.components.LocalDesktopTheme
import com.lagradost.cloudstream3.desktop.ui.components.collectIsKeyboardFocusedAsState
import com.lagradost.cloudstream3.desktop.ui.components.desktopInteractiveFocus
import dev.chrisbanes.haze.HazeState
import kotlin.math.roundToInt

private data class ReaderShaderSliderSpec(
    val id: String,
    val label: String,
    val minValue: Float,
    val maxValue: Float,
    val neutralValue: Float,
    val valueSelector: (MangaDisplayFilterConfig) -> Float,
    val formatValue: (Float) -> String,
    val updater: (MangaDisplayFilterConfig, Float) -> MangaDisplayFilterConfig,
)

private val SHADER_SLIDER_SPECS = listOf(
    ReaderShaderSliderSpec(
        id = "sharpness",
        label = "CAS Sharpness",
        minValue = 0f,
        maxValue = 1f,
        neutralValue = 0f,
        valueSelector = { it.sharpness },
        formatValue = { "${(it * 100f).roundToInt()}%" },
        updater = { cfg, v -> cfg.copy(sharpness = v) },
    ),
    ReaderShaderSliderSpec(
        id = "contrast",
        label = "Contrast",
        minValue = 0.6f,
        maxValue = 1.8f,
        neutralValue = 1.0f,
        valueSelector = { it.contrast },
        formatValue = { "${(it * 100f).roundToInt()}%" },
        updater = { cfg, v -> cfg.copy(contrast = v) },
    ),
    ReaderShaderSliderSpec(
        id = "brightness",
        label = "Brightness",
        minValue = -0.45f,
        maxValue = 0.45f,
        neutralValue = 0f,
        valueSelector = { it.brightness },
        formatValue = { v ->
            val pct = (v * 100f).roundToInt()
            if (pct > 0) "+$pct%" else "$pct%"
        },
        updater = { cfg, v -> cfg.copy(brightness = v) },
    ),
    ReaderShaderSliderSpec(
        id = "gamma",
        label = "Gamma",
        minValue = 0.6f,
        maxValue = 1.6f,
        neutralValue = 1.0f,
        valueSelector = { it.gamma },
        formatValue = { String.format("%.2f", it) },
        updater = { cfg, v -> cfg.copy(gamma = v) },
    ),
    ReaderShaderSliderSpec(
        id = "black_point",
        label = "Black Ink Crush",
        minValue = 0f,
        maxValue = 0.25f,
        neutralValue = 0f,
        valueSelector = { it.blackPoint },
        formatValue = { "${(it * 100f).roundToInt()}%" },
        updater = { cfg, v -> cfg.copy(blackPoint = v) },
    ),
    ReaderShaderSliderSpec(
        id = "white_point",
        label = "White Paper Boost",
        minValue = 0.75f,
        maxValue = 1.0f,
        neutralValue = 1.0f,
        valueSelector = { it.whitePoint },
        formatValue = { "${(it * 100f).roundToInt()}%" },
        updater = { cfg, v -> cfg.copy(whitePoint = v) },
    ),
    ReaderShaderSliderSpec(
        id = "warmth",
        label = "Warm Paper Tint",
        minValue = 0f,
        maxValue = 1f,
        neutralValue = 0f,
        valueSelector = { it.warmth },
        formatValue = { "${(it * 100f).roundToInt()}%" },
        updater = { cfg, v -> cfg.copy(warmth = v) },
    ),
    ReaderShaderSliderSpec(
        id = "saturation",
        label = "Saturation",
        minValue = 0f,
        maxValue = 1.6f,
        neutralValue = 1.0f,
        valueSelector = { it.saturation },
        formatValue = { "${(it * 100f).roundToInt()}%" },
        updater = { cfg, v -> cfg.copy(saturation = v) },
    ),
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReaderDisplayPopover(
    active: Boolean,
    config: MangaDisplayFilterConfig,
    isComparingOriginal: Boolean,
    isLiteShaderMode: Boolean = false,
    hazeState: HazeState?,
    onSelectPreset: (MangaRenderPreset) -> Unit,
    onUpdateConfig: (MangaDisplayFilterConfig) -> Unit,
    onResetConfig: () -> Unit,
    onCompareHoldingChanged: (Boolean) -> Unit,
    onClose: () -> Unit,
) {
    val theme = LocalDesktopTheme.current
    val scrollState = rememberScrollState()
    val closeFocusRequester = remember { FocusRequester() }

    FocusLayerBoundary(
        active = active,
        trapFocus = active,
        restoreFocus = false,
        initialFocusRequester = closeFocusRequester,
        requestFocusWhenActive = active,
    ) {
        ReaderGlassContainer(
            shape = RoundedCornerShape(18.dp),
            hazeState = hazeState,
            modifier = Modifier.width(376.dp).fillMaxHeight(),
        ) {
            Column(
                modifier = Modifier.fillMaxSize().padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Tune,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = "Display & Shaders",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = theme.TextPrimary,
                        )
                    }

                    DesktopIconButton(
                        onClick = onClose,
                        modifier = Modifier.size(32.dp).focusRequester(closeFocusRequester),
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "Close shader panel", modifier = Modifier.size(16.dp))
                    }
                }

                // Intentional unified action toolbar: hold-to-compare and reset stay grouped together.
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val compareBg = if (isComparingOriginal) {
                        MaterialTheme.colorScheme.primary
                    } else if (theme.isLightMode) {
                        Color.Black.copy(alpha = 0.06f)
                    } else {
                        Color.White.copy(alpha = 0.08f)
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = compareBg,
                        border = BorderStroke(
                            1.dp,
                            if (isComparingOriginal) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .height(40.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .pointerHoverIcon(PointerIcon.Hand)
                            .pointerInput(Unit) {
                                awaitEachGesture {
                                    awaitFirstDown(requireUnconsumed = false)
                                    onCompareHoldingChanged(true)
                                    try {
                                        while (true) {
                                            val ev = awaitPointerEvent()
                                            if (ev.changes.all { it.changedToUpIgnoreConsumed() || !it.pressed }) {
                                                break
                                            }
                                        }
                                    } finally {
                                        onCompareHoldingChanged(false)
                                    }
                                }
                            },
                    ) {
                        Row(
                            modifier = Modifier.fillMaxSize().padding(horizontal = 10.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Default.Compare,
                                contentDescription = null,
                                tint = if (isComparingOriginal) Color.White else theme.TextPrimary,
                                modifier = Modifier.size(15.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = if (isComparingOriginal) "Showing Original" else "Hold to Compare",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (isComparingOriginal) Color.White else theme.TextPrimary,
                            )
                        }
                    }

                    DesktopOutlinedButton(
                        onClick = onResetConfig,
                        modifier = Modifier.height(40.dp),
                    ) {
                        Icon(Icons.Default.RestartAlt, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Reset", fontSize = 12.sp)
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f))

                if (isLiteShaderMode) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "Performance / Software mode active — using fast color matrix & Catmull-Rom scaling; CAS sharpness bypassed.",
                            fontSize = 10.sp,
                            color = theme.TextPrimary,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        )
                    }
                }

                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(scrollState)
                            .padding(end = 12.dp, bottom = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = "Presets",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                        )

                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            MangaRenderPreset.entries.forEach { preset ->
                                val selected = config.preset == preset
                                val canClick = preset != MangaRenderPreset.CUSTOM
                                DesktopBadgePill(
                                    text = preset.label,
                                    containerColor = if (selected) {
                                        MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
                                    } else if (theme.isLightMode) {
                                        Color.Black.copy(alpha = 0.04f)
                                    } else {
                                        Color.White.copy(alpha = 0.06f)
                                    },
                                    contentColor = if (selected) MaterialTheme.colorScheme.primary else theme.TextPrimary,
                                    shape = CircleShape,
                                    fontSize = 11.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                    border = BorderStroke(
                                        1.dp,
                                        when {
                                            selected -> MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
                                            theme.isLightMode -> theme.Divider
                                            else -> Color.White.copy(alpha = 0.12f)
                                        },
                                    ),
                                    onClick = if (canClick) {
                                        { onSelectPreset(preset) }
                                    } else {
                                        null
                                    },
                                )
                            }
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.22f))

                        Text(
                            text = "Scaling & Tone Modes",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                        )

                        ReaderDisplayToggleRow(
                            title = "Cap Webtoon Upscaling",
                            subtitle = "Keeps narrow webtoon strips near native resolution",
                            checked = config.capWebtoonUpscale,
                            onCheckedChange = { checked ->
                                onUpdateConfig(config.copy(capWebtoonUpscale = checked))
                            },
                        )
                        ReaderDisplayToggleRow(
                            title = "Smart Dark Invert",
                            subtitle = "Inverts page brightness while preserving color hues",
                            checked = config.invertLuminance,
                            onCheckedChange = { checked ->
                                onUpdateConfig(config.copy(invertLuminance = checked))
                            },
                        )
                        ReaderDisplayToggleRow(
                            title = "Grayscale (E-Ink)",
                            subtitle = "Converts color scans to high-clarity monochrome",
                            checked = config.grayscale,
                            onCheckedChange = { checked ->
                                onUpdateConfig(config.copy(grayscale = checked))
                            },
                        )

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.22f))

                        Text(
                            text = "Custom Shader Controls",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                        )

                        SHADER_SLIDER_SPECS.forEach { spec ->
                            val currentVal = spec.valueSelector(config)
                            ReaderShaderSliderRow(
                                label = spec.label,
                                valueLabel = spec.formatValue(currentVal),
                                value = currentVal,
                                minValue = spec.minValue,
                                maxValue = spec.maxValue,
                                neutralValue = spec.neutralValue,
                                onValueChange = { next ->
                                    onUpdateConfig(spec.updater(config, next))
                                },
                            )
                        }
                    }

                    DesktopVerticalScrollbar(
                        scrollState = scrollState,
                        modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                    )
                }
            }
        }
    }
}

@Composable
private fun ReaderDisplayToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val theme = LocalDesktopTheme.current
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (theme.isLightMode) Color.Black.copy(alpha = 0.03f) else Color.White.copy(alpha = 0.04f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.18f)),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable { onCheckedChange(!checked) },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                Text(
                    text = title,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = theme.TextPrimary,
                )
                Text(
                    text = subtitle,
                    fontSize = 10.sp,
                    color = theme.TextMuted,
                )
            }
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White,
                    checkedTrackColor = MaterialTheme.colorScheme.primary,
                ),
            )
        }
    }
}

@Composable
private fun ReaderShaderSliderRow(
    label: String,
    valueLabel: String,
    value: Float,
    minValue: Float,
    maxValue: Float,
    neutralValue: Float,
    onValueChange: (Float) -> Unit,
) {
    val theme = LocalDesktopTheme.current
    val density = LocalDensity.current
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isFocused by interactionSource.collectIsKeyboardFocusedAsState()
    val currentOnValueChange by rememberUpdatedState(onValueChange)
    val thumbInsetPx = with(density) { 6.dp.toPx() }
    val activeColor = MaterialTheme.colorScheme.primary
    val inactiveColor = if (theme.isLightMode) Color.Black.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.16f)

    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                color = theme.TextPrimary,
            )
            Text(
                text = valueLabel,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (kotlin.math.abs(value - neutralValue) > 0.005f) activeColor else theme.TextMuted,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable { onValueChange(neutralValue) }
                    .padding(horizontal = 4.dp, vertical = 1.dp),
            )
        }

        val span = (maxValue - minValue).coerceAtLeast(0.001f)
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .height(22.dp)
                .semantics { contentDescription = "$label slider" }
                .desktopInteractiveFocus(interactionSource = interactionSource, shape = RoundedCornerShape(8.dp))
                .focusable(interactionSource = interactionSource)
                .onPreviewKeyEvent { keyEvent ->
                    if (keyEvent.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    val step = span * 0.05f
                    when (keyEvent.key) {
                        Key.DirectionLeft -> {
                            currentOnValueChange((value - step).coerceIn(minValue, maxValue))
                            true
                        }
                        Key.DirectionRight -> {
                            currentOnValueChange((value + step).coerceIn(minValue, maxValue))
                            true
                        }
                        else -> false
                    }
                }
                .hoverable(interactionSource)
                .pointerHoverIcon(PointerIcon.Hand),
            contentAlignment = Alignment.Center,
        ) {
            val widthPx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
            val fraction = ((value - minValue) / span).coerceIn(0f, 1f)
            val travelPx = (widthPx - 2f * thumbInsetPx).coerceAtLeast(1f)
            val thumbCenterX = thumbInsetPx + fraction * travelPx
            val neutralFraction = ((neutralValue - minValue) / span).coerceIn(0f, 1f)
            val neutralX = thumbInsetPx + neutralFraction * travelPx

            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(minValue, maxValue, widthPx, thumbInsetPx) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            down.consume()
                            val downFrac = ((down.position.x - thumbInsetPx) / travelPx).coerceIn(0f, 1f)
                            currentOnValueChange(minValue + downFrac * span)
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull() ?: break
                                if (change.pressed) {
                                    if (change.positionChanged()) change.consume()
                                    val moveFrac = ((change.position.x - thumbInsetPx) / travelPx).coerceIn(0f, 1f)
                                    currentOnValueChange(minValue + moveFrac * span)
                                } else {
                                    change.consume()
                                    break
                                }
                            }
                        }
                    },
            ) {
                val centerY = size.height / 2f
                val trackHeightPx = if (isHovered || isFocused) 5.dp.toPx() else 4.dp.toPx()
                val trackTop = centerY - trackHeightPx / 2f
                val radius = trackHeightPx / 2f

                drawRoundRect(
                    color = inactiveColor,
                    topLeft = Offset(0f, trackTop),
                    size = Size(size.width, trackHeightPx),
                    cornerRadius = CornerRadius(radius, radius),
                )

                val fillLeft = minOf(neutralX, thumbCenterX)
                val fillWidth = kotlin.math.abs(thumbCenterX - neutralX).coerceAtLeast(0f)
                if (fillWidth > 0.5f) {
                    drawRoundRect(
                        color = activeColor,
                        topLeft = Offset(fillLeft, trackTop),
                        size = Size(fillWidth, trackHeightPx),
                        cornerRadius = CornerRadius(radius, radius),
                    )
                }

                // Subtle neutral anchor tick
                drawCircle(
                    color = theme.TextMuted.copy(alpha = 0.5f),
                    radius = 2.dp.toPx(),
                    center = Offset(neutralX, centerY),
                )

                val thumbRadius = if (isHovered || isFocused) 6.5.dp.toPx() else 5.dp.toPx()
                drawCircle(
                    color = activeColor,
                    radius = thumbRadius,
                    center = Offset(thumbCenterX, centerY),
                )
                drawCircle(
                    color = Color.White,
                    radius = (thumbRadius - 1.5.dp.toPx()).coerceAtLeast(1f),
                    center = Offset(thumbCenterX, centerY),
                )
            }
        }
    }
}
