package com.lagradost.cloudstream3.desktop.ui.screens.manga

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.skiaCanvas
import org.jetbrains.skia.ColorFilter as SkiaColorFilter
import org.jetbrains.skia.ColorMatrix as SkiaColorMatrix
import org.jetbrains.skia.CubicResampler
import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.Image as SkiaImage
import org.jetbrains.skia.MipmapMode
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.RuntimeShaderBuilder
import org.jetbrains.skia.SamplingMode
import kotlin.math.abs
import kotlin.math.max

/**
 * Compiles and executes the SkSL fragment pipeline used to sharpen and tone-grade manga pages
 * directly from source texels in a single pass, falling back safely to native Skia resampling
 * and [ColorFilter] matrices if runtime shaders are unavailable on the active graphics backend.
 */
internal object MangaPageShaderEngine {
    internal const val MANGA_PAGE_SKSL: String = """
        uniform shader pageTex;
        uniform float2 uTexSize;
        uniform float2 uLocalSize;
        uniform float uSharpness;
        uniform float uBrightness;
        uniform float uContrast;
        uniform float uGamma;
        uniform float uBlackPoint;
        uniform float uWhitePoint;
        uniform float uWarmth;
        uniform float uSaturation;
        uniform float uGrayscale;
        uniform float uInvertLuminance;

        half4 main(float2 fragCoord) {
            float2 safeLocal = max(uLocalSize, float2(1.0));
            float2 scaleRatio = uTexSize / safeLocal;
            float2 srcCoord = clamp(fragCoord * scaleRatio, float2(0.0), max(uTexSize - float2(0.001), float2(0.0)));

            half4 centerRaw = pageTex.eval(srcCoord);
            float alpha = float(centerRaw.a);
            if (alpha <= 0.001) {
                return half4(0.0);
            }

            float3 rgb = clamp(float3(centerRaw.rgb) / alpha, 0.0, 1.0);

            if (uSharpness > 0.005) {
                float2 tapStep = clamp(scaleRatio * 0.5, float2(0.65), float2(2.25));
                half4 topRaw = pageTex.eval(srcCoord + float2(0.0, -tapStep.y));
                half4 bottomRaw = pageTex.eval(srcCoord + float2(0.0, tapStep.y));
                half4 leftRaw = pageTex.eval(srcCoord + float2(-tapStep.x, 0.0));
                half4 rightRaw = pageTex.eval(srcCoord + float2(tapStep.x, 0.0));

                float3 b = topRaw.a > 0.001 ? clamp(float3(topRaw.rgb) / float(topRaw.a), 0.0, 1.0) : rgb;
                float3 h = bottomRaw.a > 0.001 ? clamp(float3(bottomRaw.rgb) / float(bottomRaw.a), 0.0, 1.0) : rgb;
                float3 d = leftRaw.a > 0.001 ? clamp(float3(leftRaw.rgb) / float(leftRaw.a), 0.0, 1.0) : rgb;
                float3 f = rightRaw.a > 0.001 ? clamp(float3(rightRaw.rgb) / float(rightRaw.a), 0.0, 1.0) : rgb;

                // FidelityFX CAS-style 5-tap local contrast weighting avoids haloing crisp black text.
                float3 minRGB = min(rgb, min(min(b, h), min(d, f)));
                float3 maxRGB = max(rgb, max(max(b, h), max(d, f)));
                float3 ampRGB = clamp(min(minRGB, 2.0 - maxRGB) / max(maxRGB, float3(0.0001)), 0.0, 1.0);
                ampRGB = sqrt(ampRGB);
                float3 weight = ampRGB * (-0.18 * uSharpness);
                rgb = clamp((rgb + (b + d + f + h) * weight) / (1.0 + 4.0 * weight), 0.0, 1.0);
            }

            float levelRange = max(uWhitePoint - uBlackPoint, 0.05);
            rgb = clamp((rgb - float3(uBlackPoint)) / levelRange, 0.0, 1.0);

            if (abs(uGamma - 1.0) > 0.005) {
                rgb = pow(max(rgb, float3(0.0001)), float3(uGamma));
            }

            rgb = clamp((rgb - 0.5) * uContrast + 0.5 + uBrightness, 0.0, 1.0);

            float lum = dot(rgb, float3(0.2126, 0.7152, 0.0722));
            if (uGrayscale > 0.5) {
                rgb = float3(lum);
            } else if (abs(uSaturation - 1.0) > 0.005) {
                rgb = clamp(mix(float3(lum), rgb, uSaturation), 0.0, 1.0);
            }

            if (uInvertLuminance > 0.5) {
                float curLum = dot(rgb, float3(0.2126, 0.7152, 0.0722));
                float3 chroma = rgb - float3(curLum);
                float targetLum = mix(0.067, 0.92, 1.0 - curLum);
                rgb = clamp(float3(targetLum) + chroma, 0.0, 1.0);
            }

            if (uWarmth > 0.005) {
                float3 warmTint = mix(float3(1.0), float3(1.04, 0.93, 0.68), uWarmth);
                rgb = clamp(rgb * warmTint, 0.0, 1.0);
            }

            return half4(half3(rgb * alpha), half(alpha));
        }
    """

    private val compiledEffectResult: Result<RuntimeEffect> by lazy {
        runCatching { RuntimeEffect.makeForShader(MANGA_PAGE_SKSL) }
    }

    internal fun compileEffectOrNull(): RuntimeEffect? = compiledEffectResult.getOrNull()

    internal fun isSoftwareRenderBackend(): Boolean =
        System.getProperty("skiko.renderApi")?.equals("SOFTWARE", ignoreCase = true) == true

    internal fun shouldUseRuntimeShader(
        config: MangaDisplayFilterConfig,
        allowRuntimeShader: Boolean,
        softwareBackend: Boolean = isSoftwareRenderBackend(),
    ): Boolean = allowRuntimeShader && !softwareBackend && config.requiresPixelShader

    internal fun selectNativeSamplingMode(
        sourceWidth: Float,
        sourceHeight: Float,
        destDeviceWidth: Float,
        destDeviceHeight: Float,
    ): SamplingMode {
        if (sourceWidth <= 0f || sourceHeight <= 0f || destDeviceWidth <= 0f || destDeviceHeight <= 0f) {
            return CubicResampler(0f, 0.5f)
        }
        val ratio = minOf(destDeviceWidth / sourceWidth, destDeviceHeight / sourceHeight)
        return if (ratio < 0.55f) {
            FilterMipmap(FilterMode.LINEAR, MipmapMode.LINEAR)
        } else {
            // Catmull-Rom cubic preserves fine line art and speech bubble text without Mitchell softness.
            CubicResampler(0f, 0.5f)
        }
    }

    internal fun buildFallbackColorMatrixValues(
        config: MangaDisplayFilterConfig,
        normalizedBias: Boolean,
    ): FloatArray {
        val c = config.coerced()
        val levelScale = 1.0f / max(c.whitePoint - c.blackPoint, 0.05f)
        val effectiveContrast = c.contrast * levelScale * (if (c.invertLuminance) -0.88f else 1f)
        val biasUnit = if (normalizedBias) 1.0f else 255.0f
        val levelBias = (-c.blackPoint * levelScale) * biasUnit
        val baseBias = ((0.5f * (1f - c.contrast)) + c.brightness) * biasUnit
        val totalBias = if (c.invertLuminance) {
            (0.94f * biasUnit) - baseBias * 0.88f - levelBias * 0.88f
        } else {
            baseBias + levelBias * c.contrast
        }

        val sat = if (c.grayscale) 0f else c.saturation
        val invSat = 1f - sat
        val rW = 0.2126f * invSat
        val gW = 0.7152f * invSat
        val bW = 0.0722f * invSat

        val rGain = 1.0f + 0.04f * c.warmth
        val gGain = 1.0f - 0.07f * c.warmth
        val bGain = 1.0f - 0.32f * c.warmth

        return floatArrayOf(
            effectiveContrast * (rW + sat) * rGain, effectiveContrast * gW * rGain, effectiveContrast * bW * rGain, 0f, totalBias * rGain,
            effectiveContrast * rW * gGain, effectiveContrast * (gW + sat) * gGain, effectiveContrast * bW * gGain, 0f, totalBias * gGain,
            effectiveContrast * rW * bGain, effectiveContrast * gW * bGain, effectiveContrast * (bW + sat) * bGain, 0f, totalBias * bGain,
            0f, 0f, 0f, 1f, 0f,
        )
    }

    internal fun buildFallbackColorFilter(config: MangaDisplayFilterConfig): ColorFilter? {
        if (!config.requiresPixelShader) return null
        return ColorFilter.colorMatrix(ColorMatrix(buildFallbackColorMatrixValues(config, normalizedBias = false)))
    }

    internal fun buildFallbackSkiaColorFilter(config: MangaDisplayFilterConfig): SkiaColorFilter? {
        if (!config.requiresPixelShader) return null
        return SkiaColorFilter.makeMatrix(SkiaColorMatrix(buildFallbackColorMatrixValues(config, normalizedBias = true)))
    }

    internal fun createShaderForDraw(
        effect: RuntimeEffect,
        skiaImage: SkiaImage,
        localWidth: Float,
        localHeight: Float,
        config: MangaDisplayFilterConfig,
    ): org.jetbrains.skia.Shader {
        val c = config.coerced()
        // Child shaders inside Skia RuntimeEffect must use LINEAR/NEAREST rather than Cubic/Catmull-Rom
        // to avoid unsupported native shader-stage dereferences under Direct3D/ANGLE backends.
        val pageShader = skiaImage.makeShader(
            tmx = FilterTileMode.CLAMP,
            tmy = FilterTileMode.CLAMP,
            sampling = FilterMipmap(FilterMode.LINEAR, MipmapMode.NONE),
            localMatrix = null,
        )
        return try {
            val builder = RuntimeShaderBuilder(effect)
            builder.child("pageTex", pageShader)
            builder.uniform("uTexSize", skiaImage.width.toFloat(), skiaImage.height.toFloat())
            builder.uniform("uLocalSize", max(localWidth, 1f), max(localHeight, 1f))
            builder.uniform("uSharpness", c.sharpness)
            builder.uniform("uBrightness", c.brightness)
            builder.uniform("uContrast", c.contrast)
            builder.uniform("uGamma", c.gamma)
            builder.uniform("uBlackPoint", c.blackPoint)
            builder.uniform("uWhitePoint", c.whitePoint)
            builder.uniform("uWarmth", c.warmth)
            builder.uniform("uSaturation", c.saturation)
            builder.uniform("uGrayscale", if (c.grayscale) 1f else 0f)
            builder.uniform("uInvertLuminance", if (c.invertLuminance) 1f else 0f)
            builder.makeShader()
        } finally {
            pageShader.close()
        }
    }
}

/**
 * Returns a Compose [Painter] that renders [bitmap] directly via Skia [SamplingMode] and optional
 * SkSL shader filtering, owning and disposing its native Skia image wrapper across composition.
 */
@Composable
internal fun rememberMangaPagePainter(
    bitmap: ImageBitmap,
    displayFilter: MangaDisplayFilterConfig,
    compareOriginal: Boolean = false,
    extraScaleFactor: Float = 1.0f,
    allowRuntimeShader: Boolean = true,
): Painter {
    val activeFilter = if (compareOriginal) {
        MangaDisplayFilterConfig(capWebtoonUpscale = displayFilter.capWebtoonUpscale)
    } else {
        displayFilter.coerced()
    }

    val skiaImage = remember(bitmap) {
        runCatching { SkiaImage.makeFromBitmap(bitmap.asSkiaBitmap()) }.getOrNull()
    }

    DisposableEffect(skiaImage) {
        onDispose {
            runCatching { skiaImage?.close() }
        }
    }

    if (skiaImage == null) {
        return remember(bitmap) {
            BitmapPainter(image = bitmap, filterQuality = FilterQuality.High)
        }
    }

    return remember(bitmap, skiaImage, activeFilter, extraScaleFactor, allowRuntimeShader) {
        MangaPageShaderPainter(
            bitmap = bitmap,
            skiaImage = skiaImage,
            displayFilter = activeFilter,
            extraScaleFactor = extraScaleFactor,
            allowRuntimeShader = allowRuntimeShader,
        )
    }
}

private class MangaPageShaderPainter(
    private val bitmap: ImageBitmap,
    private val skiaImage: SkiaImage,
    private val displayFilter: MangaDisplayFilterConfig,
    private val extraScaleFactor: Float,
    private val allowRuntimeShader: Boolean,
) : Painter() {
    private var alpha: Float = 1.0f
    private var externalColorFilter: ColorFilter? = null

    override val intrinsicSize: Size
        get() = Size(bitmap.width.toFloat(), bitmap.height.toFloat())

    override fun applyAlpha(alpha: Float): Boolean {
        this.alpha = alpha
        return true
    }

    override fun applyColorFilter(colorFilter: ColorFilter?): Boolean {
        this.externalColorFilter = colorFilter
        return true
    }

    override fun DrawScope.onDraw() {
        val dstWidth = size.width
        val dstHeight = size.height
        if (dstWidth <= 0f || dstHeight <= 0f) return

        val srcWidth = bitmap.width.toFloat().coerceAtLeast(1f)
        val srcHeight = bitmap.height.toFloat().coerceAtLeast(1f)

        drawIntoCanvas { canvas ->
            val nativeCanvas = canvas.skiaCanvas
            if (skiaImage.isClosed) return@drawIntoCanvas

            val runtimeEffect = if (MangaPageShaderEngine.shouldUseRuntimeShader(displayFilter, allowRuntimeShader)) {
                MangaPageShaderEngine.compileEffectOrNull()
            } else {
                null
            }

            if (runtimeEffect != null) {
                var builtShader: org.jetbrains.skia.Shader? = null
                val drewShader = runCatching {
                    builtShader = MangaPageShaderEngine.createShaderForDraw(
                        effect = runtimeEffect,
                        skiaImage = skiaImage,
                        localWidth = dstWidth,
                        localHeight = dstHeight,
                        config = displayFilter,
                    )
                    Paint().use { paint ->
                        paint.shader = builtShader
                        paint.setAlphaf(alpha)
                        nativeCanvas.drawRect(Rect.makeWH(dstWidth, dstHeight), paint)
                    }
                    true
                }.getOrDefault(false)
                runCatching { builtShader?.close() }
                if (drewShader) return@drawIntoCanvas
            }

            val matrix33 = nativeCanvas.localToDeviceAsMatrix33.mat
            val totalDeviceScaleX = abs(matrix33[0]).takeIf { it > 0.05f } ?: extraScaleFactor
            val totalDeviceScaleY = abs(matrix33[4]).takeIf { it > 0.05f } ?: extraScaleFactor
            val deviceDstWidth = dstWidth * totalDeviceScaleX
            val deviceDstHeight = dstHeight * totalDeviceScaleY
            val samplingMode = MangaPageShaderEngine.selectNativeSamplingMode(
                sourceWidth = srcWidth,
                sourceHeight = srcHeight,
                destDeviceWidth = deviceDstWidth,
                destDeviceHeight = deviceDstHeight,
            )
            val skiaFallbackFilter = MangaPageShaderEngine.buildFallbackSkiaColorFilter(displayFilter)

            try {
                Paint().use { paint ->
                    paint.setAlphaf(alpha)
                    if (skiaFallbackFilter != null) {
                        paint.colorFilter = skiaFallbackFilter
                    }
                    nativeCanvas.drawImageRect(
                        image = skiaImage,
                        src = Rect.makeWH(srcWidth, srcHeight),
                        dst = Rect.makeWH(dstWidth, dstHeight),
                        samplingMode = samplingMode,
                        paint = paint,
                        strict = true,
                    )
                }
            } finally {
                runCatching { skiaFallbackFilter?.close() }
            }
        }
    }
}
