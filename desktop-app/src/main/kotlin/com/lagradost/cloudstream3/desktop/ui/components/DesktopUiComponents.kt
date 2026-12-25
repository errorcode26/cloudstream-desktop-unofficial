package com.lagradost.cloudstream3.desktop.ui.components

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

data class DesktopThemeColors(
    val Accent: Color,
    val AccentSoft: Color,
    val Background: Color,
    val SurfaceCard: Color,
    val SurfaceElevated: Color,
    val TextPrimary: Color,
    val TextMuted: Color,
    val Divider: Color,
    val isLightMode: Boolean = false,
    val isAmoled: Boolean = false,
    val cardOpacity: Float = 1.0f,
)

fun darkDesktopColors(
    accent: Color,
    backgroundTheme: String,
    isAmoled: Boolean = false,
    customBgHex: String = "#0C0C16",
): DesktopThemeColors {
    val (bg, surface, surfaceElevated) = if (isAmoled) {
        Triple(Color.Black, Color.Black, Color(0xFF0A0A0A))
    } else {
        when (backgroundTheme) {
            "Midnight Blue", "Midnight" -> Triple(Color(0xFF0B1120), Color(0xFF131B2D), Color(0xFF1E293B))
            "Slate Grey", "Slate", "Dark Slate" -> Triple(Color(0xFF18181B), Color(0xFF27272A), Color(0xFF3F3F46))
            "Mocha", "Warm Mocha" -> Triple(Color(0xFF1E1815), Color(0xFF2C2420), Color(0xFF3B302B))
            "Forest", "Deep Forest" -> Triple(Color(0xFF0F1714), Color(0xFF1B2722), Color(0xFF26372E))
            "Deep Purple", "Deep Amethyst", "Amethyst" -> Triple(Color(0xFF130C1C), Color(0xFF1F162E), Color(0xFF2D2043))
            "Pure Black" -> Triple(Color.Black, Color.Black, Color(0xFF0A0A0A))
            "Custom" -> {
                val customBg = com.lagradost.cloudstream3.desktop.ui.theme.parseHexColor(customBgHex, Color(0xFF0C0C16))
                val surface = Color(
                    red = (customBg.red + 0.05f).coerceIn(0f, 1f),
                    green = (customBg.green + 0.05f).coerceIn(0f, 1f),
                    blue = (customBg.blue + 0.06f).coerceIn(0f, 1f),
                    alpha = 1f,
                )
                val surfaceElevated = Color(
                    red = (customBg.red + 0.10f).coerceIn(0f, 1f),
                    green = (customBg.green + 0.10f).coerceIn(0f, 1f),
                    blue = (customBg.blue + 0.12f).coerceIn(0f, 1f),
                    alpha = 1f,
                )
                Triple(customBg, surface, surfaceElevated)
            }
            else -> Triple(Color(0xFF0C0C16), Color(0xFF161624), Color(0xFF20202E)) // Navy
        }
    }

    return DesktopThemeColors(
        Accent = accent,
        AccentSoft = accent.copy(alpha = 0.22f),
        Background = bg,
        SurfaceCard = surface,
        SurfaceElevated = surfaceElevated,
        TextPrimary = Color.White,
        TextMuted = Color.White.copy(alpha = 0.7f),
        Divider = if (isAmoled) {
            Color(0xFF1C1C22)
        } else if (backgroundTheme == "Custom") {
            surfaceElevated.copy(alpha = 0.6f)
        } else {
            Color(0xFF2A2A38)
        },
        isLightMode = false,
        isAmoled = isAmoled,
    )
}

fun lightDesktopColors(accent: Color, backgroundTheme: String, customBgHex: String = "#0C0C16"): DesktopThemeColors {
    data class LightPaletteDef(
        val bg: Color,
        val surface: Color,
        val surfaceElevated: Color,
        val textPrimary: Color,
        val textMuted: Color,
        val divider: Color,
    )

    val p = when (backgroundTheme) {
        "Alabaster", "Warm Alabaster", "Ivory" -> LightPaletteDef(
            bg = Color(0xFFF7F4EE),
            surface = Color(0xFFFFFFFF),
            surfaceElevated = Color(0xFFEAE5DB),
            textPrimary = Color(0xFF26211E),
            textMuted = Color(0xFF786F66),
            divider = Color(0xFFE2DDD3),
        )
        "Nordic", "Nordic Snow", "Nord" -> LightPaletteDef(
            bg = Color(0xFFECEFF4),
            surface = Color(0xFFFFFFFF),
            surfaceElevated = Color(0xFFE5E9F0),
            textPrimary = Color(0xFF2E3440),
            textMuted = Color(0xFF4C566A),
            divider = Color(0xFFD8DEE9),
        )
        "Latte", "Warm Latte", "Mocha", "Warm Mocha" -> LightPaletteDef(
            bg = Color(0xFFF3EDE5),
            surface = Color(0xFFFFFFFF),
            surfaceElevated = Color(0xFFE8DECF),
            textPrimary = Color(0xFF382F2D),
            textMuted = Color(0xFF7D6E68),
            divider = Color(0xFFDDD2C2),
        )
        "Matcha", "Matcha Tea", "Mint", "Sage", "Forest", "Deep Forest" -> LightPaletteDef(
            bg = Color(0xFFEDF4EF),
            surface = Color(0xFFFFFFFF),
            surfaceElevated = Color(0xFFDFEBE2),
            textPrimary = Color(0xFF1B2B21),
            textMuted = Color(0xFF526859),
            divider = Color(0xFFD1E0D5),
        )
        "Sakura", "Sakura Blush", "Blush", "Rose" -> LightPaletteDef(
            bg = Color(0xFFFAF0F4),
            surface = Color(0xFFFFFFFF),
            surfaceElevated = Color(0xFFF5DDE7),
            textPrimary = Color(0xFF331B24),
            textMuted = Color(0xFF7A5665),
            divider = Color(0xFFECCBD8),
        )
        "Solar", "Solarized", "Solarized Light" -> LightPaletteDef(
            bg = Color(0xFFFDF6E3),
            surface = Color(0xFFFFFFFF),
            surfaceElevated = Color(0xFFF4ECCF),
            textPrimary = Color(0xFF073642),
            textMuted = Color(0xFF586E75),
            divider = Color(0xFFE0D7BE),
        )
        "Custom" -> {
            val customBg = com.lagradost.cloudstream3.desktop.ui.theme.parseHexColor(customBgHex, Color(0xFFF1F5F9))
            LightPaletteDef(
                bg = customBg,
                surface = Color(0xFFFFFFFF),
                surfaceElevated = Color(0xFFE2E8F0),
                textPrimary = Color(0xFF0F172A),
                textMuted = Color(0xFF475569),
                divider = Color(0xFFCBD5E1),
            )
        }
        else -> LightPaletteDef( // Clean Frost / Slate 100 default
            bg = Color(0xFFF1F5F9),
            surface = Color(0xFFFFFFFF),
            surfaceElevated = Color(0xFFE2E8F0),
            textPrimary = Color(0xFF0F172A),
            textMuted = Color(0xFF475569),
            divider = Color(0xFFCBD5E1),
        )
    }

    return DesktopThemeColors(
        Accent = accent,
        AccentSoft = accent.copy(alpha = 0.12f),
        Background = p.bg,
        SurfaceCard = p.surface,
        SurfaceElevated = p.surfaceElevated,
        TextPrimary = p.textPrimary,
        TextMuted = p.textMuted,
        Divider = p.divider,
        isLightMode = true,
        isAmoled = false,
    )
}

val LocalDesktopTheme = staticCompositionLocalOf<DesktopThemeColors> {
    com.lagradost.cloudstream3.desktop.ui.theme.buildDesktopColors(
        primaryColor = Color(0xFF6C5CE7),
        isLightMode = false,
    )
}

@Composable
fun AppDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    offset: androidx.compose.ui.unit.DpOffset = androidx.compose.ui.unit.DpOffset(0.dp, 0.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    val theme = LocalDesktopTheme.current
    val menuShape = RoundedCornerShape(12.dp)
    val currentColorScheme = MaterialTheme.colorScheme
    val menuSurface = when {
        theme.isLightMode -> currentColorScheme.surface
        theme.isAmoled -> Color(0xFF101012)
        else -> Color(0xFF14161B)
    }
    val menuBorder = if (theme.isLightMode) Color.Black.copy(alpha = 0.11f) else Color.White.copy(alpha = 0.12f)
    val menuColorScheme = currentColorScheme.copy(surface = menuSurface)

    MaterialTheme(
        colorScheme = menuColorScheme,
        shapes = MaterialTheme.shapes.copy(extraSmall = menuShape),
    ) {
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = onDismissRequest,
            modifier = modifier
                .heightIn(max = 400.dp)
                .widthIn(max = 350.dp)
                .desktopDirectionalFocusNavigation()
                .border(1.dp, menuBorder, menuShape),
            offset = offset,
            content = content,
        )
    }
}

/**
 * Dropdown menu item with visible focus highlight and Focus HUD registration.
 */
@Composable
fun DesktopDropdownMenuItem(
    text: @Composable () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: @Composable (() -> Unit)? = null,
    trailingIcon: @Composable (() -> Unit)? = null,
    enabled: Boolean = true,
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
) {
    val isFocused by interactionSource.collectIsKeyboardFocusedAsState()
    val isHovered by interactionSource.collectIsHoveredAsState()
    val itemShape = RoundedCornerShape(6.dp)
    DropdownMenuItem(
        text = text,
        onClick = onClick,
        modifier = modifier
            .padding(horizontal = 4.dp, vertical = 1.dp)
            .clip(itemShape)
            .background(
                if (isFocused || isHovered) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f) else Color.Transparent,
            )
            .desktopInteractiveFocus(interactionSource = interactionSource, shape = itemShape, enabled = enabled),
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
        enabled = enabled,
        interactionSource = interactionSource,
    )
}

object DesktopUi {
    val Accent: Color
        @Composable @ReadOnlyComposable
        get() = LocalDesktopTheme.current.Accent
    val AccentSoft: Color
        @Composable @ReadOnlyComposable
        get() = LocalDesktopTheme.current.AccentSoft
    val Background: Color
        @Composable @ReadOnlyComposable
        get() = LocalDesktopTheme.current.Background
    val SurfaceCard: Color
        @Composable @ReadOnlyComposable
        get() = LocalDesktopTheme.current.SurfaceCard
    val SurfaceElevated: Color
        @Composable @ReadOnlyComposable
        get() = LocalDesktopTheme.current.SurfaceElevated
    val TextPrimary: Color
        @Composable @ReadOnlyComposable
        get() = LocalDesktopTheme.current.TextPrimary
    val TextMuted: Color
        @Composable @ReadOnlyComposable
        get() = LocalDesktopTheme.current.TextMuted
    val Divider: Color
        @Composable @ReadOnlyComposable
        get() = LocalDesktopTheme.current.Divider
}

@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    trailing: @Composable (() -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 4.dp, top = 20.dp, bottom = 10.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = DesktopUi.TextPrimary,
        )
        trailing?.invoke()
    }
}

/**
 * Neutral monochromatic glass "View All" capsule button for category row headers.
 * Aligns to 34dp height with matching curve and spring feedback.
 */
@Composable
fun CategoryRowViewAllButton(
    onClick: () -> Unit,
    isCompact: Boolean,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isFocused by interactionSource.collectIsKeyboardFocusedAsState()
    val isPressed by interactionSource.collectIsPressedAsState()
    val isActive = isHovered || isFocused
    val viewAllShape = com.lagradost.cloudstream3.desktop.ui.theme.LocalDesktopButtonShapes.current.compact

    val scale by animateFloatAsState(
        targetValue = when {
            isPressed -> 0.94f
            isActive -> 1.04f
            else -> 1.0f
        },
        animationSpec = spring(
            stiffness = Spring.StiffnessMediumLow,
            dampingRatio = Spring.DampingRatioMediumBouncy,
        ),
        label = "viewAllScale",
    )

    Surface(
        onClick = onClick,
        interactionSource = interactionSource,
        shape = viewAllShape,
        color = Color.White.copy(alpha = if (isActive) 0.10f else 0.05f),
        border = BorderStroke(1.dp, Color.White.copy(alpha = if (isActive) 0.22f else 0.10f)),
        shadowElevation = 0.dp,
        modifier = modifier
            .height(34.dp)
            .desktopInteractiveFocus(interactionSource = interactionSource, shape = viewAllShape)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            },
    ) {
        Box(
            modifier = Modifier.padding(horizontal = if (isCompact) 12.dp else 16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "View All",
                color = if (isActive) Color.White else Color.White.copy(alpha = 0.85f),
                style = if (isCompact) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CategoryRowWithHeader(
    title: String,
    modifier: Modifier = Modifier,
    itemCount: Int,
    scrollStep: Int = 4,
    isInfinite: Boolean = false,
    onViewAll: (() -> Unit)? = null,
    trailingHeaderExtra: @Composable (() -> Unit)? = null,
    // Padding applied to the LazyRow's content — lets it extend full-width while items
    // align with the constrained header above. PaddingValues.Absolute avoids RTL mirroring.
    rowContentPadding: PaddingValues = PaddingValues(horizontal = 10.dp, vertical = 24.dp),
    headerPadding: PaddingValues = PaddingValues(start = 10.dp, top = 12.dp, bottom = 8.dp, end = 10.dp),
    itemSpacing: androidx.compose.ui.unit.Dp = 12.dp,
    content: LazyListScope.() -> Unit,
) {
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val canScrollBack by remember { derivedStateOf { listState.canScrollBackward } }
    val canScrollForward by remember { derivedStateOf { listState.canScrollForward } }
    val headerGroupRequester = remember { FocusRequester() }
    val cardsRowRequester = remember { FocusRequester() }

    val horizontalBringIntoViewSpec = remember {
        object : BringIntoViewSpec {
            override fun calculateScrollDistance(
                offset: Float,
                size: Float,
                containerSize: Float,
            ): Float {
                val trailingEdge = offset + size
                if (offset >= 0f && trailingEdge <= containerSize) return 0f
                val margin = (containerSize * 0.06f).coerceAtMost(72f)
                return if (offset < 0f) {
                    offset - margin
                } else {
                    (trailingEdge - containerSize) + margin
                }
            }
        }
    }

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val isCompact = maxWidth < 600.dp

        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(headerPadding),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = title,
                    style = if (isCompact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = DesktopUi.TextPrimary,
                    modifier = Modifier.weight(1f, fill = false),
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )

                Spacer(modifier = Modifier.width(if (isCompact) 8.dp else 16.dp))

                CompositionLocalProvider(LocalIsCategoryRowHeader provides true) {
                Row(
                    modifier = Modifier
                        .focusRequester(headerGroupRequester)
                        .focusProperties {
                            down = cardsRowRequester
                            onEnter = {
                                if (requestedFocusDirection == FocusDirection.Down) {
                                    val redirected = runCatching { cardsRowRequester.requestFocus() }.getOrDefault(false)
                                    if (!redirected) {
                                        cancelFocusChange()
                                    }
                                }
                            }
                        }
                        .onPreviewKeyEvent { event ->
                            if (event.type == KeyEventType.KeyDown &&
                                event.key == Key.DirectionDown &&
                                !event.isCtrlPressed && !event.isAltPressed && !event.isShiftPressed
                            ) {
                                runCatching { cardsRowRequester.requestFocus() }.getOrDefault(false)
                            } else {
                                false
                            }
                        }
                        .focusGroup(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (trailingHeaderExtra != null) {
                        trailingHeaderExtra()
                        Spacer(modifier = Modifier.width(8.dp))
                    }

                    if (onViewAll != null) {
                        CategoryRowViewAllButton(
                            onClick = onViewAll,
                            isCompact = isCompact,
                        )
                    }

                    if (!isCompact) {
                        Spacer(modifier = Modifier.width(8.dp))
                        ScrollChevron(
                            enabled = canScrollBack,
                            onClick = {
                                scope.launch {
                                    val target = (listState.firstVisibleItemIndex - scrollStep).coerceAtLeast(0)
                                    listState.animateScrollToItem(target)
                                }
                            },
                            icon = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                        )

                        Spacer(modifier = Modifier.width(8.dp))

                        ScrollChevron(
                            enabled = canScrollForward,
                            onClick = {
                                scope.launch {
                                    val last = (listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) + scrollStep
                                    val maxBound = (itemCount - 1).coerceAtLeast(0)
                                    listState.animateScrollToItem(last.coerceAtMost(maxBound))
                                }
                            },
                            icon = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        )
                    }
                }
                }
            }

            CompositionLocalProvider(LocalBringIntoViewSpec provides horizontalBringIntoViewSpec) {
                LazyRow(
                    state = listState,
                    // fillMaxWidth() so the list extends edge-to-edge; contentPadding indents items
                    // to align with the header. clipToBounds=false lets the last card peek fully
                    // without being hard-cut by the container boundary.
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(cardsRowRequester)
                        .focusRestorer()
                        .focusGroup()
                        .desktopDragScroll(listState),
                    contentPadding = rowContentPadding,
                    horizontalArrangement = Arrangement.spacedBy(itemSpacing),
                    content = content,
                )
            }
        }
    }
}

/**
 * Neutral monochromatic glass circular chevron button for category rows.
 * Matches 34dp height, CircleShape curvature, and spring physics.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScrollChevron(
    enabled: Boolean,
    onClick: () -> Unit,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isFocused by interactionSource.collectIsKeyboardFocusedAsState()
    val isPressed by interactionSource.collectIsPressedAsState()
    val isActive = enabled && (isHovered || isFocused)
    val chevronShape = com.lagradost.cloudstream3.desktop.ui.theme.LocalDesktopButtonShapes.current.icon

    val scale by animateFloatAsState(
        targetValue = when {
            !enabled -> 1.0f
            isPressed -> 0.92f
            isActive -> 1.08f
            else -> 1.0f
        },
        animationSpec = spring(
            stiffness = Spring.StiffnessMediumLow,
            dampingRatio = Spring.DampingRatioMediumBouncy,
        ),
        label = "scrollChevronScale",
    )

    val bgColor = when {
        !enabled -> Color.White.copy(alpha = 0.02f)
        isActive -> Color.White.copy(alpha = 0.12f)
        else -> Color.White.copy(alpha = 0.05f)
    }

    val borderColor = when {
        !enabled -> Color.White.copy(alpha = 0.04f)
        isActive -> Color.White.copy(alpha = 0.24f)
        else -> Color.White.copy(alpha = 0.10f)
    }

    Surface(
        onClick = onClick,
        enabled = enabled,
        interactionSource = interactionSource,
        modifier = modifier
            .size(34.dp)
            .desktopInteractiveFocus(
                interactionSource = interactionSource,
                shape = chevronShape,
                enabled = enabled,
            )
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            },
        shape = chevronShape,
        color = bgColor,
        border = BorderStroke(1.dp, borderColor),
        shadowElevation = 0.dp,
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = when {
                    !enabled -> Color.White.copy(alpha = 0.20f)
                    isActive -> Color.White
                    else -> Color.White.copy(alpha = 0.75f)
                },
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
fun PosterTitleLabel(
    title: String,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(44.dp)
            .clip(RoundedCornerShape(bottomStart = 10.dp, bottomEnd = 10.dp))
            .background(DesktopUi.SurfaceElevated),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = title,
            modifier = Modifier.padding(horizontal = 8.dp),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Medium,
            color = DesktopUi.TextPrimary,
            lineHeight = 16.sp,
        )
    }
}

@Composable
fun Modifier.posterHoverEffect(
    shape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(12.dp),
    isFocused: Boolean = false,
    hoverEnabled: Boolean = true,
    showFocusBorder: Boolean = true,
): Modifier {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val isHoverActive = hoverEnabled && hovered
    val isKeyboardFocused = isFocused && DesktopKeyboardFocusState.isKeyboardModeActive
    val isActive = isHoverActive || isKeyboardFocused

    val scale by animateFloatAsState(
        targetValue = if (isActive) 1.045f else 1f,
        animationSpec = spring(
            stiffness = 440f,
            dampingRatio = Spring.DampingRatioNoBouncy,
        ),
        label = "posterScale",
    )

    val theme = LocalDesktopTheme.current
    val depthStyle = LocalCardDepthStyle.current
    val primary = MaterialTheme.colorScheme.primary
    val targetBorderColor = when {
        showFocusBorder && isKeyboardFocused -> primary
        isHoverActive -> if (theme.isLightMode) Color.Black.copy(alpha = 0.28f) else Color.White.copy(alpha = 0.34f)
        depthStyle.restingCardEdgeEnabled -> if (theme.isLightMode) Color.Black.copy(alpha = 0.10f) else Color.White.copy(alpha = 0.10f)
        else -> Color.Transparent
    }
    val borderColor by androidx.compose.animation.animateColorAsState(
        targetValue = targetBorderColor,
        animationSpec = tween(150),
        label = "posterBorderColor",
    )
    val restingDp = depthStyle.edgeThicknessDp.coerceIn(
        com.lagradost.cloudstream3.desktop.ui.theme.CardDepthStyleState.MIN_EDGE_THICKNESS_DP,
        com.lagradost.cloudstream3.desktop.ui.theme.CardDepthStyleState.MAX_EDGE_THICKNESS_DP,
    )
    val borderWidth = when {
        showFocusBorder && isKeyboardFocused -> maxOf(restingDp + 0.65f, 1.75f).dp
        isHoverActive -> maxOf(restingDp + 0.35f, 1.35f).dp
        depthStyle.restingCardEdgeEnabled -> restingDp.dp
        else -> 0.dp
    }

    return this
        .zIndex(if (isActive) 1f else 0f)
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .hoverable(interaction)
        .drawWithCache {
            val outline = shape.createOutline(size, layoutDirection, this)
            val strokePx = if (borderWidth > 0.dp) borderWidth.toPx().coerceAtLeast(1f) else 0f
            val halfStroke = strokePx * 0.5f
            val insetOutline = insetOutlineBy(outline, halfStroke)
            val stroke = Stroke(width = strokePx)
            onDrawWithContent {
                drawContent()
                if (strokePx > 0f && borderColor != Color.Transparent) {
                    when (insetOutline) {
                        is Outline.Rounded -> {
                            val rr = insetOutline.roundRect
                            drawRoundRect(
                                color = borderColor,
                                topLeft = Offset(rr.left, rr.top),
                                size = androidx.compose.ui.geometry.Size(rr.width, rr.height),
                                cornerRadius = rr.topLeftCornerRadius,
                                style = stroke,
                            )
                        }
                        else -> drawOutline(outline = insetOutline, color = borderColor, style = stroke)
                    }
                }
            }
        }
}

private fun insetOutlineBy(outline: Outline, inset: Float): Outline = when (outline) {
    is Outline.Rectangle -> {
        val rect = outline.rect
        Outline.Rectangle(
            androidx.compose.ui.geometry.Rect(
                left = rect.left + inset,
                top = rect.top + inset,
                right = (rect.right - inset).coerceAtLeast(rect.left + inset),
                bottom = (rect.bottom - inset).coerceAtLeast(rect.top + inset),
            ),
        )
    }
    is Outline.Rounded -> {
        val rr = outline.roundRect
        val radiusX = (rr.topLeftCornerRadius.x - inset).coerceAtLeast(0f)
        val radiusY = (rr.topLeftCornerRadius.y - inset).coerceAtLeast(0f)
        Outline.Rounded(
            RoundRect(
                left = rr.left + inset,
                top = rr.top + inset,
                right = (rr.right - inset).coerceAtLeast(rr.left + inset),
                bottom = (rr.bottom - inset).coerceAtLeast(rr.top + inset),
                cornerRadius = CornerRadius(radiusX, radiusY),
            ),
        )
    }
    is Outline.Generic -> outline
}

val LocalCardDepthStyle = staticCompositionLocalOf {
    com.lagradost.cloudstream3.desktop.ui.theme.CardDepthStyleState()
}

/**
 * Optical card rim bevel & laminated top sheen tuned via Card Depth settings.
 */
@Composable
fun Modifier.posterDepthEffect(
    shape: androidx.compose.ui.graphics.Shape,
    enabled: Boolean = true,
    surface: com.lagradost.cloudstream3.desktop.ui.theme.CardDepthSurface =
        com.lagradost.cloudstream3.desktop.ui.theme.CardDepthSurface.POSTERS,
): Modifier {
    if (!enabled) return this
    val depth = LocalCardDepthStyle.current
    if (!depth.isEnabledFor(surface)) return this
    return this.cardDepthVisual(
        shape = shape,
        edgeStrength = depth.edgeStrength,
        sheenStrength = depth.sheenStrength,
        edgeCoverage = depth.edgeCoverage,
        bottomShadowAlpha = depth.bottomContourAlpha,
        edgeThicknessDp = depth.edgeThicknessDp,
    )
}

fun Modifier.cardDepthVisual(
    shape: androidx.compose.ui.graphics.Shape,
    edgeStrength: Float = 0.28f,
    sheenStrength: Float = 0.10f,
    edgeCoverage: Float = 0.0f,
    bottomShadowAlpha: Float = 0.22f,
    edgeThicknessDp: Float = 1.0f,
): Modifier {
    val edgeTop = edgeStrength.coerceIn(0f, 1f)
    val sheen = sheenStrength.coerceIn(0f, 1f)
    val coverage = edgeCoverage.coerceIn(0f, 1f)
    val bottomShadow = bottomShadowAlpha.coerceIn(0f, 1f)
    if (edgeTop <= 0f && sheen <= 0f && bottomShadow <= 0f) return this

    return this.drawWithCache {
        val outline = shape.createOutline(size, layoutDirection, this)
        val strokePx = edgeThicknessDp.dp.toPx().coerceAtLeast(1f)
        val insetOutline = insetOutlineBy(outline, strokePx * 0.5f)
        val stroke = Stroke(width = strokePx)
        val edgeBrush = if (edgeTop > 0f) {
            Brush.verticalGradient(
                colors = listOf(
                    Color.White.copy(alpha = edgeTop),
                    Color.White.copy(alpha = edgeTop * (0.33f + 0.67f * coverage)),
                    Color.White.copy(alpha = edgeTop * coverage),
                ),
                startY = 0f,
                endY = size.height,
            )
        } else {
            null
        }
        val bottomEdgeBrush = if (bottomShadow > 0f && coverage < 0.5f) {
            Brush.verticalGradient(
                colorStops = arrayOf(
                    0f to Color.Transparent,
                    0.55f to Color.Transparent,
                    1f to Color.Black.copy(alpha = bottomShadow * (1f - coverage * 2f)),
                ),
                startY = 0f,
                endY = size.height,
            )
        } else {
            null
        }
        val sheenHeight = size.height * 0.22f
        val sheenSize = if (sheen > 0f && sheenHeight > 0f) {
            androidx.compose.ui.geometry.Size(size.width, sheenHeight)
        } else {
            null
        }
        val sheenBrush = if (sheenSize != null) {
            Brush.verticalGradient(
                colors = listOf(
                    Color.White.copy(alpha = sheen * 0.90f),
                    Color.Transparent,
                ),
                startY = 0f,
                endY = sheenHeight,
            )
        } else {
            null
        }
        val roundRect = (outline as? Outline.Rounded)?.roundRect
        val canFastSheen = sheenSize != null &&
            roundRect != null &&
            roundRect.topLeftCornerRadius == roundRect.topRightCornerRadius &&
            roundRect.topLeftCornerRadius.y <= sheenHeight / 2f &&
            roundRect.topLeftCornerRadius.x <= size.width / 2f
        val sheenCornerRadius = if (canFastSheen) roundRect.topLeftCornerRadius else null
        val clipShapePath = if (sheenBrush != null && !canFastSheen && outline !is Outline.Rectangle) {
            when (outline) {
                is Outline.Rounded -> Path().apply { addRoundRect(outline.roundRect) }
                is Outline.Generic -> outline.path
                is Outline.Rectangle -> null
            }
        } else {
            null
        }

        fun androidx.compose.ui.graphics.drawscope.DrawScope.drawRimStroke(brush: Brush) {
            when (insetOutline) {
                is Outline.Rounded -> {
                    val rr = insetOutline.roundRect
                    if (rr.topLeftCornerRadius == rr.bottomLeftCornerRadius &&
                        rr.topLeftCornerRadius == rr.topRightCornerRadius &&
                        rr.bottomLeftCornerRadius == rr.bottomRightCornerRadius
                    ) {
                        drawRoundRect(
                            brush = brush,
                            topLeft = Offset(rr.left, rr.top),
                            size = androidx.compose.ui.geometry.Size(rr.width, rr.height),
                            cornerRadius = rr.topLeftCornerRadius,
                            style = stroke,
                        )
                    } else {
                        drawOutline(outline = insetOutline, brush = brush, style = stroke)
                    }
                }
                else -> drawOutline(outline = insetOutline, brush = brush, style = stroke)
            }
        }

        onDrawWithContent {
            drawContent()
            if (sheenBrush != null && sheenSize != null) {
                when {
                    sheenCornerRadius != null -> drawRoundRect(
                        brush = sheenBrush,
                        size = sheenSize,
                        cornerRadius = sheenCornerRadius,
                    )
                    clipShapePath != null -> clipPath(clipShapePath) {
                        drawRect(brush = sheenBrush, size = sheenSize)
                    }
                    else -> drawRect(brush = sheenBrush, size = sheenSize)
                }
            }
            if (bottomEdgeBrush != null) {
                drawRimStroke(bottomEdgeBrush)
            }
            if (edgeBrush != null) {
                drawRimStroke(edgeBrush)
            }
        }
    }
}

@Composable
fun getTextShadow(): androidx.compose.ui.graphics.Shadow? {
    val enabled by com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig.textDropShadowEnabled.collectAsState()
    val blur by com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig.textDropShadowBlur.collectAsState()
    return if (enabled && blur > 0f) {
        androidx.compose.ui.graphics.Shadow(
            color = Color.Black.copy(alpha = 0.5f),
            offset = androidx.compose.ui.geometry.Offset(0f, 2f),
            blurRadius = blur,
        )
    } else {
        null
    }
}

@Composable
fun androidx.compose.ui.unit.Dp.applyShadowMultiplier(): androidx.compose.ui.unit.Dp {
    val enabled by com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig.elementShadowsEnabled.collectAsState()
    val multiplier by com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig.elementShadowMultiplier.collectAsState()
    return if (enabled) this * multiplier else 0.dp
}

/**
 * Clean desktop slider with a smooth track (no step tick dots) and subtle hover/press thumb scale.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DesktopSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    onValueChangeFinished: (() -> Unit)? = null,
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
) {
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isPressed by interactionSource.collectIsPressedAsState()
    val thumbSize by androidx.compose.animation.core.animateDpAsState(
        targetValue = when {
            !enabled -> 14.dp
            isPressed -> 19.dp
            isHovered -> 18.dp
            else -> 16.dp
        },
        animationSpec = tween(120),
        label = "desktopSliderThumb",
    )
    val span = (valueRange.endInclusive - valueRange.start).takeIf { it > 0f } ?: 1f
    val fraction = ((value - valueRange.start) / span).coerceIn(0f, 1f)
    val activeColor = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.25f)
    val inactiveColor = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 0.14f else 0.08f)

    Slider(
        value = value,
        onValueChange = onValueChange,
        onValueChangeFinished = onValueChangeFinished,
        valueRange = valueRange,
        steps = steps,
        enabled = enabled,
        interactionSource = interactionSource,
        modifier = modifier,
        thumb = {
            Box(
                modifier = Modifier
                    .size(thumbSize)
                    .clip(CircleShape)
                    .background(activeColor)
                    .border(2.dp, Color.White.copy(alpha = if (enabled) 0.85f else 0.35f), CircleShape),
            )
        },
        track = {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(20.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(CircleShape)
                        .background(inactiveColor),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(fraction)
                            .fillMaxHeight()
                            .background(activeColor),
                    )
                }
            }
        },
    )
}
