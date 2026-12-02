package com.lagradost.cloudstream3.desktop.ui.components

import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import com.lagradost.cloudstream3.desktop.ui.LocalIsUiForegroundActive

/**
 * Applies an animating diagonal linear gradient shimmer sweep to the background of a composable.
 * Used for high-fidelity loading placeholders.
 */
fun Modifier.shimmerBackground(): Modifier = composed {
    val isForegroundActive = LocalIsUiForegroundActive.current
    val baseColor = Color.White.copy(alpha = 0.05f)
    if (!isForegroundActive) {
        return@composed this.background(baseColor)
    }

    val transition = rememberInfiniteTransition(label = "ShimmerTransition")

    val translateAnim = transition.animateFloat(
        initialValue = -300f,
        targetValue = 1200f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1300, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "ShimmerTranslate",
    )

    // Read animated offset only during draw to keep loading placeholders out of composition every frame.
    this.drawWithCache {
        val shimmerColors = listOf(
            baseColor,
            Color.White.copy(alpha = 0.16f),
            baseColor,
        )
        val brush = Brush.linearGradient(
            colors = shimmerColors,
            start = Offset.Zero,
            end = Offset(300f, 300f),
        )
        onDrawBehind {
            val offset = translateAnim.value
            clipRect {
                translate(left = offset, top = offset) {
                    drawRect(
                        brush = brush,
                        topLeft = Offset(-offset, -offset),
                        size = this@drawWithCache.size,
                    )
                }
            }
        }
    }
}
