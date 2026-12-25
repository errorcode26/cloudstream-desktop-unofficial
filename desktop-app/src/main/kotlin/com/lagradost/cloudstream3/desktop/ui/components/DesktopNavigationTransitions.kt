package com.lagradost.cloudstream3.desktop.ui.components

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.graphicsLayer
import com.arkivanov.decompose.extensions.compose.stack.animation.Direction
import com.arkivanov.decompose.extensions.compose.stack.animation.StackAnimation
import com.arkivanov.decompose.extensions.compose.stack.animation.stackAnimation
import com.arkivanov.decompose.extensions.compose.stack.animation.stackAnimator
import com.lagradost.cloudstream3.desktop.ui.navigation.Config
import com.lagradost.cloudstream3.desktop.ui.navigation.RootComponent
import com.lagradost.cloudstream3.desktop.ui.navigation.isTopLevelDestination
import com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig
import kotlin.math.abs

object DesktopNavigationTransitions {
    val EmphasizedDecelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1.0f)
    val EmphasizedAccelerate = CubicBezierEasing(0.3f, 0.0f, 0.8f, 0.15f)

    private const val PEER_ENTER_MS = 210
    private const val PEER_EXIT_MS = 125
    private const val DRILL_ENTER_MS = 240
    private const val DRILL_EXIT_MS = 140
    private const val REDUCED_ENTER_MS = 90
    private const val REDUCED_EXIT_MS = 70

    @Composable
    fun rememberReducedMotion(): Boolean {
        val performanceMode by AppearanceConfig.performanceModeEnabled.collectAsState()
        return performanceMode
    }

    fun peerContentTransform(reducedMotion: Boolean = false): ContentTransform {
        if (reducedMotion) {
            return fadeIn(
                animationSpec = tween(REDUCED_ENTER_MS, easing = EmphasizedDecelerate),
            ) togetherWith fadeOut(
                animationSpec = tween(REDUCED_EXIT_MS, easing = EmphasizedAccelerate),
            )
        }
        return (fadeIn(
            animationSpec = tween(PEER_ENTER_MS, easing = EmphasizedDecelerate),
        ) + scaleIn(
            initialScale = 0.985f,
            animationSpec = tween(PEER_ENTER_MS, easing = EmphasizedDecelerate),
        )) togetherWith fadeOut(
            animationSpec = tween(PEER_EXIT_MS, easing = EmphasizedAccelerate),
        )
    }

    fun directionalContentTransform(
        isForward: Boolean,
        reducedMotion: Boolean = false,
    ): ContentTransform {
        if (reducedMotion) {
            return fadeIn(
                animationSpec = tween(REDUCED_ENTER_MS, easing = EmphasizedDecelerate),
            ) togetherWith fadeOut(
                animationSpec = tween(REDUCED_EXIT_MS, easing = EmphasizedAccelerate),
            )
        }
        return if (isForward) {
            (slideInHorizontally(
                animationSpec = tween(DRILL_ENTER_MS, easing = EmphasizedDecelerate),
            ) { width -> (width * 0.05f).toInt() } + fadeIn(
                animationSpec = tween(DRILL_ENTER_MS, easing = EmphasizedDecelerate),
            )) togetherWith (slideOutHorizontally(
                animationSpec = tween(DRILL_EXIT_MS, easing = EmphasizedAccelerate),
            ) { width -> -(width * 0.02f).toInt() } + scaleOut(
                targetScale = 0.985f,
                animationSpec = tween(DRILL_EXIT_MS, easing = EmphasizedAccelerate),
            ) + fadeOut(
                animationSpec = tween(DRILL_EXIT_MS, easing = EmphasizedAccelerate),
            ))
        } else {
            (slideInHorizontally(
                animationSpec = tween(PEER_ENTER_MS, easing = EmphasizedDecelerate),
            ) { width -> -(width * 0.02f).toInt() } + scaleIn(
                initialScale = 0.985f,
                animationSpec = tween(PEER_ENTER_MS, easing = EmphasizedDecelerate),
            ) + fadeIn(
                animationSpec = tween(PEER_ENTER_MS, easing = EmphasizedDecelerate),
            )) togetherWith (slideOutHorizontally(
                animationSpec = tween(DRILL_EXIT_MS, easing = EmphasizedAccelerate),
            ) { width -> (width * 0.05f).toInt() } + fadeOut(
                animationSpec = tween(DRILL_EXIT_MS, easing = EmphasizedAccelerate),
            ))
        }
    }

    fun focusCanvasTransform(
        entering: Boolean,
        reducedMotion: Boolean = false,
    ): ContentTransform {
        if (reducedMotion) {
            return fadeIn(
                animationSpec = tween(REDUCED_ENTER_MS, easing = EmphasizedDecelerate),
            ) togetherWith fadeOut(
                animationSpec = tween(REDUCED_EXIT_MS, easing = EmphasizedAccelerate),
            )
        }
        val enterInitialScale = if (entering) 0.96f else 1.02f
        val exitTargetScale = if (entering) 0.985f else 0.97f
        return (fadeIn(
            animationSpec = tween(DRILL_ENTER_MS, easing = EmphasizedDecelerate),
        ) + scaleIn(
            initialScale = enterInitialScale,
            animationSpec = tween(DRILL_ENTER_MS, easing = EmphasizedDecelerate),
        )) togetherWith (fadeOut(
            animationSpec = tween(DRILL_EXIT_MS, easing = EmphasizedAccelerate),
        ) + scaleOut(
            targetScale = exitTargetScale,
            animationSpec = tween(DRILL_EXIT_MS, easing = EmphasizedAccelerate),
        ))
    }

    @OptIn(com.arkivanov.decompose.FaultyDecomposeApi::class)
    fun rootStackAnimation(
        reducedMotion: Boolean = false,
    ): StackAnimation<Config, RootComponent.Child> = stackAnimation { child, otherChild, direction ->
        val isEntering = direction == Direction.ENTER_FRONT || direction == Direction.ENTER_BACK
        val durationMs = when {
            reducedMotion -> if (isEntering) REDUCED_ENTER_MS else REDUCED_EXIT_MS
            isEntering -> DRILL_ENTER_MS
            else -> DRILL_EXIT_MS
        }
        val easing = if (isEntering) EmphasizedDecelerate else EmphasizedAccelerate
        val spec = tween<Float>(durationMillis = durationMs, easing = easing)

        val involvesFocusCanvas = child.configuration is Config.MangaReader ||
            otherChild.configuration is Config.MangaReader
        val peerSwitch = isTopLevelDestination(child.configuration) &&
            isTopLevelDestination(otherChild.configuration)

        when {
            reducedMotion -> stackAnimator(spec) { factor, _, content ->
                content(
                    androidx.compose.ui.Modifier.graphicsLayer {
                        alpha = (1f - abs(factor)).coerceIn(0f, 1f)
                    },
                )
            }
            involvesFocusCanvas -> stackAnimator(spec) { factor, _, content ->
                content(
                    androidx.compose.ui.Modifier.graphicsLayer {
                        if (factor >= 0f) {
                            alpha = (1f - factor).coerceIn(0f, 1f)
                            val scale = 1f - factor * 0.038f
                            scaleX = scale
                            scaleY = scale
                        } else {
                            alpha = (1f + factor).coerceIn(0f, 1f)
                            val scale = 1f + factor * 0.015f
                            scaleX = scale
                            scaleY = scale
                        }
                    },
                )
            }
            peerSwitch -> stackAnimator(spec) { factor, _, content ->
                content(
                    androidx.compose.ui.Modifier.graphicsLayer {
                        val progress = (1f - abs(factor)).coerceIn(0f, 1f)
                        alpha = progress
                        val scale = 0.985f + 0.015f * progress
                        scaleX = scale
                        scaleY = scale
                    },
                )
            }
            else -> stackAnimator(spec) { factor, _, content ->
                content(
                    androidx.compose.ui.Modifier.graphicsLayer {
                        if (factor >= 0f) {
                            translationX = factor * size.width * 0.045f
                            alpha = (1f - factor).coerceIn(0f, 1f)
                            val scale = 1f - factor * 0.008f
                            scaleX = scale
                            scaleY = scale
                        } else {
                            translationX = factor * size.width * 0.02f
                            alpha = (1f + factor).coerceIn(0f, 1f)
                            val scale = 1f + factor * 0.015f
                            scaleX = scale
                            scaleY = scale
                        }
                    },
                )
            }
        }
    }
}
