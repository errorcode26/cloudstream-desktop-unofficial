package com.lagradost.cloudstream3.desktop.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

enum class ScreenStage {
    LOADING,
    CONTENT,
    ERROR,
}

@Composable
fun ScreenStateCrossfade(
    stage: ScreenStage,
    modifier: Modifier = Modifier,
    @Suppress("UNUSED_PARAMETER") animationDurationMs: Int = 210,
    loadingContent: @Composable () -> Unit,
    errorContent: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    val reducedMotion = DesktopNavigationTransitions.rememberReducedMotion()
    AnimatedContent(
        targetState = stage,
        transitionSpec = { DesktopNavigationTransitions.peerContentTransform(reducedMotion) },
        modifier = modifier,
        label = "screen_state_crossfade",
    ) { currentStage ->
        when (currentStage) {
            ScreenStage.LOADING -> loadingContent()
            ScreenStage.CONTENT -> content()
            ScreenStage.ERROR -> errorContent()
        }
    }
}
