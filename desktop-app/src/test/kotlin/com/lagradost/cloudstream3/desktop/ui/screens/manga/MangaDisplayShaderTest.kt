package com.lagradost.cloudstream3.desktop.ui.screens.manga

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.runComposeUiTest
import com.lagradost.mihon.ipc.MihonChapterDto
import com.lagradost.mihon.ipc.MihonImageBytesDto
import com.lagradost.mihon.ipc.MihonMangaDto
import com.lagradost.mihon.ipc.MihonPageDto
import com.lagradost.mihon.ipc.MihonProtocolSerializer
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.CubicResampler
import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.Image as SkiaImage
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MangaDisplayShaderTest {

    private suspend fun awaitUntil(
        timeoutMs: Long = 5_000L,
        predicate: () -> Boolean,
    ) {
        withTimeout(timeoutMs) {
            while (!predicate()) {
                delay(15L)
            }
        }
    }

    private fun createSolidTestBitmap(width: Int = 160, height: Int = 240): ImageBitmap {
        val info = ImageInfo(width, height, ColorType.RGBA_8888, ColorAlphaType.PREMUL)
        val bmp = Bitmap()
        bmp.allocPixels(info)
        bmp.erase(0xFFEAECEF.toInt())
        return SkiaImage.makeFromBitmap(bmp).use { skiaImg ->
            bmp.close()
            skiaImg.toComposeImageBitmap()
        }
    }

    @Test
    fun `MangaDisplayFilterConfig presets coercions and legacy JSON deserialization remain valid`() {
        val original = MangaDisplayFilterConfig.forPreset(MangaRenderPreset.ORIGINAL)
        assertFalse(original.requiresPixelShader)
        assertTrue(original.capWebtoonUpscale)

        val crispInk = MangaDisplayFilterConfig.forPreset(MangaRenderPreset.CRISP_INK)
        assertTrue(crispInk.requiresPixelShader)
        assertEquals(MangaRenderPreset.CRISP_INK, crispInk.preset)
        assertTrue(crispInk.sharpness > 0.3f)

        val dark = MangaDisplayFilterConfig.forPreset(MangaRenderPreset.DARK_INVERT)
        assertTrue(dark.invertLuminance)
        assertTrue(dark.requiresPixelShader)

        // Manual slider out-of-range values clamp cleanly and switch preset to CUSTOM
        val extreme = MangaDisplayFilterConfig(
            preset = MangaRenderPreset.CRISP_INK,
            sharpness = 9.0f,
            brightness = -4.0f,
            contrast = 99.0f,
            gamma = 0.05f,
            blackPoint = 0.24f,
            whitePoint = 0.10f,
            warmth = 3.0f,
            saturation = -1.0f,
        ).withUserTweakedParams()

        assertEquals(MangaRenderPreset.CUSTOM, extreme.preset)
        assertEquals(1.0f, extreme.sharpness)
        assertEquals(-0.45f, extreme.brightness)
        assertEquals(1.8f, extreme.contrast)
        assertEquals(0.6f, extreme.gamma)
        assertTrue(extreme.whitePoint >= extreme.blackPoint + 0.20f)
        assertEquals(1.0f, extreme.warmth)
        assertEquals(0.0f, extreme.saturation)

        // Matching an existing preset automatically resolves its preset enum back
        val revertedToOriginal = extreme.copy(
            sharpness = 0f,
            brightness = 0f,
            contrast = 1.0f,
            gamma = 1.0f,
            blackPoint = 0f,
            whitePoint = 1.0f,
            warmth = 0f,
            saturation = 1.0f,
            grayscale = false,
            invertLuminance = false,
        ).withUserTweakedParams()
        assertEquals(MangaRenderPreset.ORIGINAL, revertedToOriginal.preset)

        // Old settings JSON saved prior to displayFilter field must deserialize cleanly
        val legacyJson = """{"readingMode":"VERTICAL_WEBTOON","fitMode":"FIT_HEIGHT","zoomScale":1.0,"webtoonGapDp":6}"""
        val decoded = MihonProtocolSerializer.decode<MangaReaderSettings>(legacyJson)
        assertEquals(MangaReadingMode.VERTICAL_WEBTOON, decoded.readingMode)
        assertEquals(6, decoded.webtoonGapDp)
        assertEquals(MangaRenderPreset.ORIGINAL, decoded.displayFilter.preset)
        assertTrue(decoded.displayFilter.capWebtoonUpscale)
    }

    @Test
    fun `MangaPageShaderEngine compiles SkSL runtime effect selects adaptive sampling and builds fallback filter`() {
        val effect = MangaPageShaderEngine.compileEffectOrNull()
        assertNotNull(effect, "SkSL RuntimeEffect must compile cleanly under Skiko")

        // Upscaling or near-native ratio selects Catmull-Rom instead of Mitchell
        val upscaleMode = MangaPageShaderEngine.selectNativeSamplingMode(
            sourceWidth = 720f,
            sourceHeight = 1280f,
            destDeviceWidth = 1080f,
            destDeviceHeight = 1920f,
        )
        assertTrue(upscaleMode is CubicResampler)

        // Heavy downscaling selects trilinear mipmaps to prevent screentone aliasing
        val heavyDownscaleMode = MangaPageShaderEngine.selectNativeSamplingMode(
            sourceWidth = 3000f,
            sourceHeight = 4500f,
            destDeviceWidth = 600f,
            destDeviceHeight = 900f,
        )
        assertTrue(heavyDownscaleMode is FilterMipmap)

        assertNull(MangaPageShaderEngine.buildFallbackColorFilter(MangaDisplayFilterConfig()))
        val fallback = MangaPageShaderEngine.buildFallbackColorFilter(
            MangaDisplayFilterConfig.forPreset(MangaRenderPreset.DARK_INVERT),
        )
        assertNotNull(fallback)

        val crisp = MangaDisplayFilterConfig.forPreset(MangaRenderPreset.CRISP_INK)
        assertTrue(MangaPageShaderEngine.shouldUseRuntimeShader(crisp, allowRuntimeShader = true, softwareBackend = false))
        assertFalse(MangaPageShaderEngine.shouldUseRuntimeShader(crisp, allowRuntimeShader = false, softwareBackend = false))
        assertFalse(MangaPageShaderEngine.shouldUseRuntimeShader(crisp, allowRuntimeShader = true, softwareBackend = true))
        assertFalse(MangaPageShaderEngine.shouldUseRuntimeShader(MangaDisplayFilterConfig(), allowRuntimeShader = true, softwareBackend = false))
    }

    @Test
    fun `MangaPageShaderEngine SkSL shader executes accurately on raster pixels for scan restore warm paper and dark invert`() {
        val effect = assertNotNull(MangaPageShaderEngine.compileEffectOrNull())
        val size = 16
        val srcBmp = Bitmap().apply {
            allocPixels(ImageInfo(size, size, ColorType.RGBA_8888, ColorAlphaType.PREMUL))
            erase(0xFFEAECEF.toInt())
        }
        val srcImage = SkiaImage.makeFromBitmap(srcBmp)
        srcBmp.close()

        fun renderCenterRgb(config: MangaDisplayFilterConfig): Triple<Int, Int, Int> {
            return Surface.makeRasterN32Premul(size, size).use { surface ->
                val shader = MangaPageShaderEngine.createShaderForDraw(
                    effect = effect,
                    skiaImage = srcImage,
                    localWidth = size.toFloat(),
                    localHeight = size.toFloat(),
                    config = config,
                )
                try {
                    Paint().use { paint ->
                        paint.shader = shader
                        surface.canvas.drawRect(Rect.makeWH(size.toFloat(), size.toFloat()), paint)
                    }
                    Bitmap().use { readback ->
                        readback.allocPixels(ImageInfo(size, size, ColorType.N32, ColorAlphaType.PREMUL))
                        surface.readPixels(readback, 0, 0)
                        val argb = readback.getColor(size / 2, size / 2)
                        Triple((argb ushr 16) and 0xFF, (argb ushr 8) and 0xFF, argb and 0xFF)
                    }
                } finally {
                    shader.close()
                }
            }
        }

        try {
            // Crisp Ink white point lift turns washed-out off-white (#EAECEF) cleanly bright white
            val crisp = renderCenterRgb(MangaDisplayFilterConfig.forPreset(MangaRenderPreset.CRISP_INK))
            assertTrue(crisp.first >= 245 && crisp.second >= 245 && crisp.third >= 245, "Expected lifted paper white, got $crisp")

            // Dark Ink invert maps bright paper (#EAECEF) onto dark ink canvas (< 60)
            val dark = renderCenterRgb(MangaDisplayFilterConfig.forPreset(MangaRenderPreset.DARK_INVERT))
            assertTrue(dark.first < 60 && dark.second < 60 && dark.third < 60, "Expected dark canvas paper, got $dark")

            // Warm Paper lowers blue component meaningfully relative to red component
            val warm = renderCenterRgb(MangaDisplayFilterConfig.forPreset(MangaRenderPreset.WARM_PAPER))
            assertTrue(warm.first > warm.third + 15, "Expected warm amber tint (R > B), got $warm")
        } finally {
            srcImage.close()
        }

        // CAS sharpening increases local edge transition contrast without overflowing
        val edgeBmp = Bitmap().apply {
            allocPixels(ImageInfo(8, 8, ColorType.RGBA_8888, ColorAlphaType.PREMUL))
            erase(0xFFCCCCCC.toInt())
        }
        val edgePaint = Paint().apply { color = 0xFF444444.toInt() }
        org.jetbrains.skia.Canvas(edgeBmp).use { c ->
            c.drawRect(Rect.makeXYWH(0f, 0f, 4f, 8f), edgePaint)
        }
        edgePaint.close()
        val edgeImage = SkiaImage.makeFromBitmap(edgeBmp)
        edgeBmp.close()

        fun samplePixelLuma(x: Int, cfg: MangaDisplayFilterConfig): Int {
            return Surface.makeRasterN32Premul(8, 8).use { surface ->
                val shader = MangaPageShaderEngine.createShaderForDraw(
                    effect = effect,
                    skiaImage = edgeImage,
                    localWidth = 8f,
                    localHeight = 8f,
                    config = cfg,
                )
                try {
                    Paint().use { p ->
                        p.shader = shader
                        surface.canvas.drawRect(Rect.makeWH(8f, 8f), p)
                    }
                    Bitmap().use { rb ->
                        rb.allocPixels(ImageInfo(8, 8, ColorType.N32, ColorAlphaType.PREMUL))
                        surface.readPixels(rb, 0, 0)
                        rb.getColor(x, 4) and 0xFF
                    }
                } finally {
                    shader.close()
                }
            }
        }

        try {
            val unsharpenedDiff = samplePixelLuma(4, MangaDisplayFilterConfig(sharpness = 0f)) -
                samplePixelLuma(3, MangaDisplayFilterConfig(sharpness = 0f))
            val sharpenedDiff = samplePixelLuma(4, MangaDisplayFilterConfig(sharpness = 0.85f)) -
                samplePixelLuma(3, MangaDisplayFilterConfig(sharpness = 0.85f))
            assertTrue(
                sharpenedDiff > unsharpenedDiff,
                "Expected CAS sharpening to raise edge step contrast ($sharpenedDiff vs $unsharpenedDiff)",
            )
        } finally {
            edgeImage.close()
        }
    }

    @Test
    fun `MangaReaderViewModel persists display filter presets, custom adjustments, and reset actions`() = runBlocking {
        val manga = MihonMangaDto(url = "/manga/shader", title = "Shader VM Test")
        val ch1 = MihonChapterDto(url = "/ch/1", name = "Chapter 1", chapterNumber = 1f)
        val encodedDummy = Base64.getEncoder().encodeToString(byteArrayOf(1, 2, 3, 4))
        val savedSettings = CopyOnWriteArrayList<MangaReaderSettings>()

        val vm = MangaReaderViewModel(
            sourceId = 12L,
            sourceName = "Test Source",
            manga = manga,
            chapters = listOf(ch1),
            initialChapter = ch1,
            fetchChaptersAction = { _, _ -> listOf(ch1) },
            fetchPageListAction = { _, _ ->
                listOf(MihonPageDto(index = 0, url = "/p0", imageUrl = "https://example.invalid/p0.png"))
            },
            fetchImageAction = { _, _, _ -> MihonImageBytesDto(encodedDummy, "image/png") },
            decodeBitmap = { ImageBitmap(100, 150) },
            submitProgressAction = {},
            initialSettings = MangaReaderSettings(),
            saveSettingsAction = { savedSettings.add(it) },
        )

        try {
            awaitUntil { !vm.uiState.value.isLoadingPages }

            vm.onEvent(MangaReaderUiEvent.OnSelectRenderPreset(MangaRenderPreset.WEBTOON_HD))
            assertEquals(MangaRenderPreset.WEBTOON_HD, vm.uiState.value.displayFilter.preset)
            awaitUntil { savedSettings.any { it.displayFilter.preset == MangaRenderPreset.WEBTOON_HD } }

            vm.onEvent(
                MangaReaderUiEvent.OnSetDisplayFilter(
                    vm.uiState.value.displayFilter.copy(brightness = -0.20f, contrast = 1.35f),
                ),
            )
            assertEquals(MangaRenderPreset.CUSTOM, vm.uiState.value.displayFilter.preset)
            assertEquals(-0.20f, vm.uiState.value.displayFilter.brightness)
            assertEquals(1.35f, vm.uiState.value.displayFilter.contrast)
            awaitUntil { savedSettings.any { it.displayFilter.preset == MangaRenderPreset.CUSTOM } }

            vm.onEvent(MangaReaderUiEvent.OnSetDisplaySheetOpen(true))
            assertTrue(vm.uiState.value.showDisplaySheet)
            vm.onEvent(MangaReaderUiEvent.OnSetChapterDrawerOpen(true))
            assertFalse(vm.uiState.value.showDisplaySheet)

            vm.onEvent(MangaReaderUiEvent.OnResetDisplayFilter)
            assertEquals(MangaRenderPreset.ORIGINAL, vm.uiState.value.displayFilter.preset)
            assertEquals(0f, vm.uiState.value.displayFilter.sharpness)
        } finally {
            vm.dispose()
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun `MangaReaderScreen live display popover renders across presets and supports T shortcut`() = runComposeUiTest {
        val manga = MihonMangaDto(url = "/manga/shader-ui", title = "Shader UI Test", sourceId = 44L)
        val ch1 = MihonChapterDto(url = "/ch/1", name = "Chapter 1", chapterNumber = 1f)
        val dummyBytes = Base64.getEncoder().encodeToString(byteArrayOf(1, 2, 3, 4))
        val pageBitmap = createSolidTestBitmap(720, 1080)

        val vm = MangaReaderViewModel(
            sourceId = 44L,
            sourceName = "UI Source",
            manga = manga,
            chapters = listOf(ch1),
            initialChapter = ch1,
            fetchChaptersAction = { _, _ -> listOf(ch1) },
            fetchPageListAction = { _, _ ->
                listOf(MihonPageDto(index = 0, url = "/p0", imageUrl = "https://example.invalid/p0.png"))
            },
            fetchImageAction = { _, _, _ -> MihonImageBytesDto(dummyBytes, "image/png") },
            findOfflineChapterPagesAction = { _, _ -> null },
            decodeBitmap = { pageBitmap },
            submitProgressAction = {},
            initialSettings = MangaReaderSettings(readingMode = MangaReadingMode.VERTICAL_WEBTOON),
            saveSettingsAction = {},
        )

        try {
            runBlocking {
                awaitUntil { !vm.uiState.value.isLoadingPages && vm.uiState.value.pages.firstOrNull()?.bitmap != null }
            }

            setContent {
                MangaReaderScreen(viewModel = vm, onBack = {})
            }
            waitForIdle()

            // Click Filters trigger button in top HUD
            onNodeWithText("Filters").performClick()
            waitForIdle()
            onNodeWithText("Display & Shaders").assertIsDisplayed()

            // Select Crisp Ink & Dark Ink presets cleanly without shader or canvas exceptions
            onNodeWithText("Crisp Ink").performClick()
            waitForIdle()
            assertEquals(MangaRenderPreset.CRISP_INK, vm.uiState.value.displayFilter.preset)

            onNodeWithText("Dark Ink").performClick()
            waitForIdle()
            assertEquals(MangaRenderPreset.DARK_INVERT, vm.uiState.value.displayFilter.preset)
            assertTrue(vm.uiState.value.displayFilter.invertLuminance)

            // Reset restores Original
            onNodeWithText("Reset").performClick()
            waitForIdle()
            assertEquals(MangaRenderPreset.ORIGINAL, vm.uiState.value.displayFilter.preset)

            // Close via close button, then reopen and toggle closed via T shortcut
            onNodeWithContentDescription("Close shader panel").performClick()
            waitForIdle()
            assertFalse(vm.uiState.value.showDisplaySheet)

            onNodeWithTag("manga_reader_stage").requestFocus()
            waitForIdle()
            onNodeWithTag("manga_reader_stage").performKeyInput { pressKey(Key.T) }
            waitForIdle()
            assertTrue(vm.uiState.value.showDisplaySheet)

            onNodeWithTag("manga_reader_stage").performKeyInput { pressKey(Key.T) }
            waitForIdle()
            assertFalse(vm.uiState.value.showDisplaySheet)
        } finally {
            vm.dispose()
        }
    }
}
