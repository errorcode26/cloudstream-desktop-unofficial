package com.lagradost.cloudstream3.desktop.ui.components

/**
 * The ONLY dialog system for this app. Raw AlertDialog/Dialog are FORBIDDEN.
 *
 * [CloudstreamAlertDialog] → simple confirmations, inputs (yes/no, single field)
 * [CloudstreamCustomDialog] → lists, grids, LazyColumn/LazyVerticalGrid content
 *                             (MUST use Modifier.fillMaxWidth(0.85f+).fillMaxHeight(0.85f+))
 *
 * Both handle Amoled Mode styling and scale/fade animations automatically.
 * DB writes inside onClick → MUST use scope.launch(Dispatchers.IO).
 */

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.lagradost.cloudstream3.desktop.ui.screens.dev.VisualFocusOverlayHud

object GlobalDialogState {
    var activeDialogCount by mutableStateOf(0)
    val isAnyDialogOpen: Boolean get() = activeDialogCount > 0
}

@Composable
private fun CloudstreamDialogHost(
    show: Boolean,
    onDismissRequest: () -> Unit,
    content: @Composable () -> Unit,
) {
    val transitionState = remember { MutableTransitionState(false) }
    transitionState.targetState = show

    val isVisible = transitionState.currentState || transitionState.targetState

    DisposableEffect(isVisible) {
        if (isVisible) GlobalDialogState.activeDialogCount++
        onDispose {
            if (isVisible) {
                GlobalDialogState.activeDialogCount = (GlobalDialogState.activeDialogCount - 1).coerceAtLeast(0)
            }
        }
    }

    if (isVisible) {
        val dialogContentRequester = remember { FocusRequester() }
        Dialog(
            onDismissRequest = onDismissRequest,
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            FocusLayerBoundary(
                active = show,
                trapFocus = true,
                restoreFocus = true,
                initialFocusRequester = dialogContentRequester,
                requestFocusWhenActive = show,
                modifier = Modifier
                    .fillMaxSize()
                    .desktopTrackInputMode()
                    .handleEscapeKey { onDismissRequest() }
                    .desktopDirectionalFocusNavigation(),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .nonFocusableTap { onDismissRequest() },
                    contentAlignment = Alignment.Center,
                ) {
                    AnimatedVisibility(
                        visibleState = transitionState,
                        enter = fadeIn(tween(140)) + scaleIn(tween(140), initialScale = 0.96f),
                        exit = fadeOut(tween(100)) + scaleOut(tween(100), targetScale = 0.96f),
                    ) {
                        Box(
                            modifier = Modifier
                                .focusRequester(dialogContentRequester)
                                .focusGroup(),
                        ) {
                            content()
                        }
                    }
                }
                VisualFocusOverlayHud(modifier = Modifier.fillMaxSize())
            }
        }
    }
}

@Immutable
private data class DialogSurfacePalette(
    val containerColor: Color,
    val contentColor: Color,
    val bodyColor: Color,
    val borderColor: Color,
    val dividerColor: Color,
)

@Composable
private fun rememberDialogSurfacePalette(): DialogSurfacePalette {
    val theme = LocalDesktopTheme.current
    val scheme = MaterialTheme.colorScheme
    return when {
        theme.isLightMode -> DialogSurfacePalette(
            containerColor = scheme.surface,
            contentColor = scheme.onSurface,
            bodyColor = scheme.onSurface.copy(alpha = 0.78f),
            borderColor = Color.Black.copy(alpha = 0.11f),
            dividerColor = Color.Black.copy(alpha = 0.08f),
        )
        theme.isAmoled -> DialogSurfacePalette(
            containerColor = Color(0xFF101012),
            contentColor = Color.White,
            bodyColor = Color.White.copy(alpha = 0.78f),
            borderColor = Color.White.copy(alpha = 0.13f),
            dividerColor = Color.White.copy(alpha = 0.08f),
        )
        else -> DialogSurfacePalette(
            containerColor = Color(0xFF14161B),
            contentColor = Color.White,
            bodyColor = Color.White.copy(alpha = 0.78f),
            borderColor = Color.White.copy(alpha = 0.11f),
            dividerColor = Color.White.copy(alpha = 0.08f),
        )
    }
}

/**
 * Use for simple dialogs: confirmations, warnings, single text-field inputs.
 * Do NOT use for lists/grids — use [CloudstreamCustomDialog] instead.
 *
 * @param show Drives the enter/exit animation.
 * @param onDismissRequest Called on outside click or Escape.
 * @param modifier Optional sizing/layout constraint. Defaults to a balanced desktop width when omitted.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CloudstreamAlertDialog(
    show: Boolean,
    onDismissRequest: () -> Unit,
    title: @Composable () -> Unit,
    confirmButton: @Composable () -> Unit,
    text: @Composable (() -> Unit)? = null,
    dismissButton: @Composable (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    CloudstreamDialogHost(
        show = show,
        onDismissRequest = onDismissRequest,
    ) {
        val palette = rememberDialogSurfacePalette()
        val dialogShape = RoundedCornerShape(20.dp)
        val sizingModifier = if (modifier === Modifier) {
            Modifier.widthIn(min = 400.dp, max = 480.dp)
        } else {
            Modifier.defaultMinSize(minWidth = 380.dp).then(modifier)
        }

        Surface(
            shape = dialogShape,
            color = palette.containerColor,
            contentColor = palette.contentColor,
            border = BorderStroke(1.dp, palette.borderColor),
            shadowElevation = 24.dp,
            tonalElevation = 0.dp,
            modifier = sizingModifier.nonFocusableTap {},
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .padding(horizontal = 24.dp)
                        .padding(top = 22.dp, bottom = if (text != null) 20.dp else 18.dp),
                ) {
                    CompositionLocalProvider(LocalContentColor provides palette.contentColor) {
                        ProvideTextStyle(
                            value = MaterialTheme.typography.titleLarge.copy(
                                fontWeight = FontWeight.SemiBold,
                                color = palette.contentColor,
                            ),
                        ) {
                            Box(modifier = Modifier.fillMaxWidth()) {
                                title()
                            }
                        }
                    }

                    if (text != null) {
                        Spacer(modifier = Modifier.height(12.dp))
                        CompositionLocalProvider(LocalContentColor provides palette.bodyColor) {
                            ProvideTextStyle(
                                value = MaterialTheme.typography.bodyMedium.copy(
                                    color = palette.bodyColor,
                                ),
                            ) {
                                Box(modifier = Modifier.fillMaxWidth()) {
                                    text()
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(thickness = 1.dp, color = palette.dividerColor)

                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    dismissButton?.invoke()
                    confirmButton()
                }
            }
        }
    }
}

/**
 * Use for content-heavy dialogs: lists, grids, settings panels, plugin browsers.
 * MUST provide an explicit size modifier, e.g. Modifier.fillMaxWidth(0.90f).fillMaxHeight(0.88f).
 * You own the full layout inside [content] (header, body, footer buttons).
 *
 * @param show Drives the enter/exit animation.
 * @param onDismissRequest Called on outside click or Escape.
 * @param modifier Required — set width/height explicitly for desktop screen sizes.
 */
@Composable
fun CloudstreamCustomDialog(
    show: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    containerColor: Color? = null,
    shape: Shape = RoundedCornerShape(20.dp),
    border: BorderStroke? = null,
    content: @Composable () -> Unit,
) {
    CloudstreamDialogHost(
        show = show,
        onDismissRequest = onDismissRequest,
    ) {
        val palette = rememberDialogSurfacePalette()
        val effectiveColor = containerColor ?: palette.containerColor
        val effectiveContentColor = if (containerColor == null) {
            palette.contentColor
        } else if (effectiveColor.luminance() < 0.5f) {
            Color.White
        } else {
            Color(0xFF111827)
        }
        val effectiveBorder = border ?: BorderStroke(1.dp, palette.borderColor)

        Surface(
            shape = shape,
            color = effectiveColor,
            contentColor = effectiveContentColor,
            border = effectiveBorder,
            shadowElevation = 24.dp,
            tonalElevation = 0.dp,
            modifier = modifier.nonFocusableTap {},
        ) {
            content()
        }
    }
}
