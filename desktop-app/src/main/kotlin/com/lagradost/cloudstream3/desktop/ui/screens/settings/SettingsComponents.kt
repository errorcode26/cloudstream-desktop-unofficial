package com.lagradost.cloudstream3.desktop.ui.screens.settings

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lagradost.cloudstream3.desktop.ui.DesktopDimens
import com.lagradost.cloudstream3.desktop.ui.components.AppDropdownMenu
import com.lagradost.cloudstream3.desktop.ui.components.DesktopBadgePill
import com.lagradost.cloudstream3.desktop.ui.components.DesktopDropdownMenuItem
import com.lagradost.cloudstream3.desktop.ui.components.DesktopFilledTonalButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopMaterialFilterChip
import com.lagradost.cloudstream3.desktop.ui.components.DesktopSlider
import com.lagradost.cloudstream3.desktop.ui.components.DesktopSwitch
import com.lagradost.cloudstream3.desktop.ui.components.DesktopVerticalScrollbar
import com.lagradost.cloudstream3.desktop.ui.components.LocalDesktopTheme
import com.lagradost.cloudstream3.desktop.ui.components.collectIsKeyboardFocusedAsState
import com.lagradost.cloudstream3.desktop.ui.components.desktopDragScroll
import com.lagradost.cloudstream3.desktop.ui.components.desktopInteractiveFocus
import com.lagradost.cloudstream3.desktop.ui.screens.settings.contract.SettingsUiEvent
import com.lagradost.cloudstream3.desktop.ui.screens.settings.contract.SettingsUiState
import com.lagradost.common.storage.DesktopDataStore
import kotlinx.coroutines.delay

val LocalSettingsScrollState = compositionLocalOf<ScrollState?> { null }
val LocalScrollContainerCoordinates = compositionLocalOf<LayoutCoordinates?> { null }

/**
 * Canonical scrollable Settings page container providing uniform max-width constraint,
 * [DesktopVerticalScrollbar], and [LocalSettingsScrollState] / [LocalScrollContainerCoordinates]
 * for search-triggered scroll-and-highlight navigation.
 */
@Composable
fun SettingsScrollablePage(
    modifier: Modifier = Modifier,
    maxContentWidth: Dp = DesktopDimens.ScreenMaxContentWidth,
    contentPadding: PaddingValues = PaddingValues(top = 8.dp, bottom = 32.dp, end = 14.dp),
    verticalSpacing: Dp = 20.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scrollState = rememberScrollState()
    var containerCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }

    CompositionLocalProvider(
        LocalSettingsScrollState provides scrollState,
        LocalScrollContainerCoordinates provides containerCoordinates,
    ) {
        Box(modifier = modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .widthIn(max = maxContentWidth)
                    .fillMaxWidth()
                    .onGloballyPositioned { containerCoordinates = it }
                    .desktopDragScroll(scrollState, Orientation.Vertical)
                    .verticalScroll(scrollState)
                    .padding(contentPadding),
                verticalArrangement = Arrangement.spacedBy(verticalSpacing),
                content = content,
            )

            DesktopVerticalScrollbar(
                scrollState = scrollState,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight(),
            )
        }
    }
}

/**
 * Unified intro banner header shared across Settings hubs and rich sub-screens.
 */
@Composable
fun SettingsIntroBannerCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    iconTint: Color = MaterialTheme.colorScheme.primary,
    trailingContent: (@Composable RowScope.() -> Unit)? = null,
) {
    val theme = LocalDesktopTheme.current
    val isLightMode = theme.isLightMode
    val amoledMode = theme.isAmoled
    val uiCardOpacity = theme.cardOpacity

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = when {
            isLightMode -> theme.SurfaceCard
            amoledMode -> Color(0xFF090A0E)
            else -> theme.SurfaceCard.copy(alpha = uiCardOpacity.coerceAtLeast(0.86f))
        },
        border = BorderStroke(
            0.75.dp,
            when {
                isLightMode -> theme.Divider
                amoledMode -> Color.White.copy(alpha = 0.11f)
                else -> Color.White.copy(alpha = 0.08f)
            },
        ),
        shadowElevation = if (isLightMode) 1.dp else 0.dp,
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.weight(1f).padding(end = if (trailingContent != null) 16.dp else 0.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(iconTint.copy(alpha = 0.14f))
                        .border(1.dp, iconTint.copy(alpha = 0.22f), RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = iconTint,
                        modifier = Modifier.size(22.dp),
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (trailingContent != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    content = trailingContent,
                )
            }
        }
    }
}

fun Modifier.highlightAndScrollIfRequested(label: String): Modifier = composed {
    val isHighlighted = SettingsSession.highlightedSetting == label
    val scrollState = LocalSettingsScrollState.current
    val containerCoords = LocalScrollContainerCoordinates.current
    var hasScrolled by remember { mutableStateOf(false) }

    var myCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }

    LaunchedEffect(isHighlighted, myCoords, containerCoords, scrollState) {
        val currentCoords = myCoords
        val currentContainer = containerCoords
        if (isHighlighted && !hasScrolled && currentCoords != null && currentContainer != null && scrollState != null) {
            if (currentCoords.isAttached && currentContainer.isAttached) {
                hasScrolled = true
                try {
                    val bounds = currentContainer.localBoundingBoxOf(currentCoords)
                    val targetY = (bounds.top + scrollState.value).toInt()
                    val finalY = (targetY - 16).coerceAtLeast(0)
                    scrollState.animateScrollTo(finalY)
                } catch (_: Exception) {
                    // Ignore layout detached exceptions
                }
            }
        }
    }

    // Clear the highlight after 1.5s and reset hasScrolled when un-highlighted
    LaunchedEffect(isHighlighted) {
        if (isHighlighted) {
            delay(1500)
            if (SettingsSession.highlightedSetting == label) {
                SettingsSession.highlightedSetting = null
            }
        } else {
            hasScrolled = false
        }
    }

    this
        .onGloballyPositioned { myCoords = it }
        .then(
            if (isHighlighted) Modifier.background(MaterialTheme.colorScheme.primary.copy(alpha = 0.2f), RoundedCornerShape(8.dp)) else Modifier,
        )
}

@Composable
fun SettingsGroupCard(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val theme = LocalDesktopTheme.current
    val isLightMode = theme.isLightMode
    val amoledMode = theme.isAmoled
    val uiCardOpacity = theme.cardOpacity

    Column(modifier = modifier.fillMaxWidth().highlightAndScrollIfRequested(title)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall.copy(letterSpacing = 0.25.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(start = 6.dp, bottom = 10.dp),
        )
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = when {
                isLightMode -> theme.SurfaceCard
                amoledMode -> Color(0xFF090A0E)
                else -> theme.SurfaceCard.copy(alpha = uiCardOpacity.coerceAtLeast(0.86f))
            },
            border = androidx.compose.foundation.BorderStroke(
                0.75.dp,
                when {
                    isLightMode -> theme.Divider
                    amoledMode -> Color.White.copy(alpha = 0.11f)
                    else -> Color.White.copy(alpha = 0.07f)
                },
            ),
            shadowElevation = if (isLightMode) 1.dp else 0.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 12.dp, horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                content()
            }
        }
    }
}

@Composable
fun SettingsToggleItem(
    label: String,
    subtitle: String? = null,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    val rowInteraction = remember { MutableInteractionSource() }
    val isHovered by rowInteraction.collectIsHoveredAsState()
    val rowShape = RoundedCornerShape(12.dp)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .highlightAndScrollIfRequested(label)
            .clip(rowShape)
            .background(
                if (enabled && isHovered) {
                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f)
                } else {
                    Color.Transparent
                },
            )
            .hoverable(interactionSource = rowInteraction, enabled = enabled)
            .clickable(
                enabled = enabled,
                interactionSource = rowInteraction,
                indication = null,
            ) { onCheckedChange(!checked) }
            .padding(vertical = 8.dp, horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f),
                fontWeight = FontWeight.Medium,
            )
            if (subtitle != null) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (enabled) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                )
            }
        }
        DesktopSwitch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onCheckedChange,
        )
    }
}

@Composable
fun <T> SettingsDropdownItem(
    label: String,
    subtitle: String? = null,
    options: List<Pair<T, String>>,
    currentValue: T,
    enabled: Boolean = true,
    fontFamilyForOption: ((T) -> FontFamily?)? = null,
    onSelectionChanged: (T) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val rowInteraction = remember { MutableInteractionSource() }
    val isHovered by rowInteraction.collectIsHoveredAsState()
    val rowShape = RoundedCornerShape(12.dp)
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = tween(durationMillis = 150),
        label = "dropdown_chevron_rotation",
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .highlightAndScrollIfRequested(label)
            .clip(rowShape)
            .background(
                if (enabled && isHovered) {
                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f)
                } else {
                    Color.Transparent
                },
            )
            .hoverable(interactionSource = rowInteraction, enabled = enabled)
            .clickable(
                enabled = enabled,
                interactionSource = rowInteraction,
                indication = null,
            ) { expanded = true }
            .padding(vertical = 8.dp, horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f),
                fontWeight = FontWeight.Medium,
            )
            if (subtitle != null) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (enabled) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                )
            }
        }

        Box {
            DesktopFilledTonalButton(
                onClick = { expanded = true },
                enabled = enabled,
                contentPadding = PaddingValues(start = 14.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
            ) {
                val currentTitle = options.find { it.first == currentValue }?.second ?: currentValue.toString()
                Text(
                    text = currentTitle,
                    fontFamily = fontFamilyForOption?.invoke(currentValue),
                    fontWeight = FontWeight.Medium,
                )
                Spacer(modifier = Modifier.width(6.dp))
                Icon(
                    imageVector = Icons.Default.KeyboardArrowDown,
                    contentDescription = null,
                    modifier = Modifier
                        .size(16.dp)
                        .rotate(chevronRotation),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            AppDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                options.forEach { (value, title) ->
                    DesktopDropdownMenuItem(
                        text = {
                            Text(
                                text = title,
                                fontFamily = fontFamilyForOption?.invoke(value),
                                fontWeight = if (value == currentValue) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (value == currentValue) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            )
                        },
                        onClick = {
                            onSelectionChanged(value)
                            expanded = false
                        },
                    )
                }
            }
        }
    }
}

@Composable
fun SettingsSliderItem(
    label: String,
    subtitle: String? = null,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int = 0,
    onValueChange: (Float) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().highlightAndScrollIfRequested(label).padding(vertical = 4.dp, horizontal = 4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Medium,
                )
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        val sliderInteraction = remember { MutableInteractionSource() }
        DesktopSlider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            steps = steps,
            interactionSource = sliderInteraction,
            modifier = Modifier
                .widthIn(max = 400.dp)
                .fillMaxWidth()
                .padding(horizontal = 4.dp)
                .desktopInteractiveFocus(interactionSource = sliderInteraction, shape = CircleShape),
        )
    }
}

@Composable
fun SettingsChipGroupItem(
    label: String,
    subtitle: String? = null,
    options: List<Pair<String, String>>,
    selectedValue: String,
    onSelectionChanged: (String) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().highlightAndScrollIfRequested(label).padding(vertical = 4.dp, horizontal = 4.dp)) {
        Column(modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Medium,
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        @OptIn(ExperimentalLayoutApi::class)
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            options.forEach { (id, title) ->
                val chipInteraction = remember { MutableInteractionSource() }
                val chipShape = com.lagradost.cloudstream3.desktop.ui.theme.LocalDesktopButtonShapes.current.compact
                DesktopMaterialFilterChip(
                    selected = selectedValue == id,
                    onClick = { onSelectionChanged(id) },
                    label = { Text(title, fontWeight = if (selectedValue == id) FontWeight.SemiBold else FontWeight.Normal) },
                    shape = chipShape,
                    interactionSource = chipInteraction,
                )
            }
        }
    }
}

@Composable
fun SettingsNavigationItem(
    label: String,
    subtitle: String? = null,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isFocused by interactionSource.collectIsKeyboardFocusedAsState()
    val rowShape = RoundedCornerShape(12.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .highlightAndScrollIfRequested(label)
            .clip(rowShape)
            .background(
                if (isHovered || isFocused) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f) else Color.Transparent,
            )
            .desktopInteractiveFocus(interactionSource = interactionSource, shape = rowShape)
            .hoverable(interactionSource)
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Medium,
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

// ── Smart MVI Wrappers ─────────────────────────────────────────────────────────────

@Composable
fun MviSettingsToggle(
    key: String,
    label: String,
    subtitle: String? = null,
    uiState: SettingsUiState,
    onEvent: (SettingsUiEvent) -> Unit,
    defaultValue: Boolean = false,
    enabled: Boolean = true,
    checkedOverride: Boolean? = null,
) {
    val initialValue = remember(key) { DesktopDataStore.getKey<Boolean>(key) ?: defaultValue }
    val checked = checkedOverride ?: (uiState.booleanSettings[key] ?: initialValue)

    SettingsToggleItem(
        label = label,
        subtitle = subtitle,
        checked = checked,
        enabled = enabled,
        onCheckedChange = { newValue ->
            onEvent(SettingsUiEvent.OnUpdateBoolean(key, newValue))
        },
    )
}

@Composable
inline fun <reified T> MviSettingsDropdown(
    key: String,
    label: String,
    subtitle: String? = null,
    options: List<Pair<T, String>>,
    uiState: SettingsUiState,
    crossinline onEvent: (SettingsUiEvent) -> Unit,
    defaultValue: T,
    noinline fontFamilyForOption: ((T) -> FontFamily?)? = null,
) {
    val initialValue = remember(key) { DesktopDataStore.getKey<T>(key) ?: defaultValue }

    // We dynamically map the value type from the UiState
    val currentValue = when (defaultValue) {
        is String -> (uiState.stringSettings[key] ?: initialValue) as T
        is Boolean -> (uiState.booleanSettings[key] ?: initialValue) as T
        is Int -> (uiState.intSettings[key] ?: initialValue) as T
        is Float -> (uiState.floatSettings[key] ?: initialValue) as T
        else -> initialValue
    }

    SettingsDropdownItem(
        label = label,
        subtitle = subtitle,
        options = options,
        currentValue = currentValue,
        fontFamilyForOption = fontFamilyForOption,
        onSelectionChanged = { newValue ->
            when (newValue) {
                is String -> onEvent(SettingsUiEvent.OnUpdateString(key, newValue))
                is Boolean -> onEvent(SettingsUiEvent.OnUpdateBoolean(key, newValue))
                is Int -> onEvent(SettingsUiEvent.OnUpdateInt(key, newValue))
                is Float -> onEvent(SettingsUiEvent.OnUpdateFloat(key, newValue))
            }
        },
    )
}

@Composable
fun MviSettingsSlider(
    key: String,
    label: String,
    subtitle: String? = null,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int = 0,
    uiState: SettingsUiState,
    onEvent: (SettingsUiEvent) -> Unit,
    defaultValue: Float,
) {
    val initialValue = remember(key) { DesktopDataStore.getKey<Float>(key) ?: defaultValue }
    val value = uiState.floatSettings[key] ?: initialValue

    SettingsSliderItem(
        label = label,
        subtitle = subtitle,
        value = value,
        valueRange = valueRange,
        steps = steps,
        onValueChange = { newValue ->
            onEvent(SettingsUiEvent.OnUpdateFloat(key, newValue))
        },
    )
}

@Composable
fun MviSettingsChipGroup(
    key: String,
    label: String,
    subtitle: String? = null,
    options: List<Pair<String, String>>,
    uiState: SettingsUiState,
    onEvent: (SettingsUiEvent) -> Unit,
    defaultValue: String,
) {
    val initialValue = remember(key) { DesktopDataStore.getKey<String>(key) ?: defaultValue }
    val selectedValue = uiState.stringSettings[key] ?: initialValue

    SettingsChipGroupItem(
        label = label,
        subtitle = subtitle,
        options = options,
        selectedValue = selectedValue,
        onSelectionChanged = { newValue ->
            onEvent(SettingsUiEvent.OnUpdateString(key, newValue))
        },
    )
}

@Composable
fun SettingsNavigationRow(
    title: String,
    subtitle: String? = null,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isFocused by interactionSource.collectIsKeyboardFocusedAsState()
    val rowShape = RoundedCornerShape(12.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .highlightAndScrollIfRequested(title)
            .clip(rowShape)
            .background(
                if (isHovered || isFocused) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f) else Color.Transparent,
            )
            .desktopInteractiveFocus(interactionSource = interactionSource, shape = rowShape)
            .hoverable(interactionSource)
            .clickable(interactionSource = interactionSource, indication = null) { onClick() }
            .padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.13f))
                    .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.22f), RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
            }
            Spacer(modifier = Modifier.width(14.dp))
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 16.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Medium,
            )
            if (subtitle != null) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = "Navigate to $title",
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
fun SettingsHubCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    badge: String? = null,
    onClick: () -> Unit,
) {
    val theme = LocalDesktopTheme.current
    val isLightMode = theme.isLightMode
    val amoledMode = theme.isAmoled
    val uiCardOpacity = theme.cardOpacity
    val cardInteraction = remember { MutableInteractionSource() }
    val isHovered by cardInteraction.collectIsHoveredAsState()
    val isFocused by cardInteraction.collectIsKeyboardFocusedAsState()
    val isHighlighted = isHovered || isFocused
    val cardShape = RoundedCornerShape(20.dp)

    Surface(
        shape = cardShape,
        color = when {
            isLightMode -> theme.SurfaceCard
            amoledMode -> if (isHighlighted) Color(0xFF101118) else Color(0xFF090A0E)
            isHighlighted -> theme.SurfaceElevated.copy(alpha = (uiCardOpacity + 0.12f).coerceAtLeast(0.92f).coerceAtMost(1f))
            else -> theme.SurfaceCard.copy(alpha = uiCardOpacity.coerceAtLeast(0.86f))
        },
        border = BorderStroke(
            0.75.dp,
            when {
                isHighlighted -> MaterialTheme.colorScheme.primary.copy(alpha = 0.42f)
                isLightMode -> theme.Divider
                amoledMode -> Color.White.copy(alpha = 0.11f)
                else -> Color.White.copy(alpha = 0.07f)
            },
        ),
        shadowElevation = if (isLightMode) 1.dp else 0.dp,
        modifier = Modifier
            .fillMaxWidth()
            .highlightAndScrollIfRequested(title)
            .clip(cardShape)
            .desktopInteractiveFocus(interactionSource = cardInteraction, shape = cardShape)
            .hoverable(cardInteraction)
            .clickable(interactionSource = cardInteraction, indication = null) { onClick() },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.weight(1f).padding(end = 16.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f))
                        .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.22f), RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp),
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        lineHeight = 18.sp,
                    )
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (badge != null) {
                    DesktopBadgePill(
                        text = badge,
                        containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f),
                        contentColor = MaterialTheme.colorScheme.primary,
                        border = androidx.compose.foundation.BorderStroke(0.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
                        shape = RoundedCornerShape(8.dp),
                        fontWeight = FontWeight.SemiBold,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    )
                }

                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                    contentDescription = "Open",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}
