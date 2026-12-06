package com.lagradost.cloudstream3.desktop.utils

import coil3.Canvas
import coil3.Image
import coil3.asImage
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Paint
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ImageUtilsLogoAndClearLogoTest {

    @Test
    fun `enhanceLogoUrl upgrades TMDB sizes to original and normalizes protocol-relative URLs`() {
        assertEquals(
            "https://image.tmdb.org/t/p/original/abc123.png",
            ImageUtils.enhanceLogoUrl("https://image.tmdb.org/t/p/w500/abc123.png"),
        )
        assertEquals(
            "https://image.tmdb.org/t/p/original/abc123.png",
            ImageUtils.enhanceLogoUrl("//image.tmdb.org/t/p/w300/abc123.png"),
        )
        assertEquals(
            "https://cdn.example.invalid/logo.png",
            ImageUtils.enhanceLogoUrl("//cdn.example.invalid/logo.png"),
        )
    }

    @Test
    fun `logoCandidatesFor orders upgraded resolution ahead of fallback`() {
        val candidates = ImageUtils.logoCandidatesFor("https://images.metahub.space/logo/medium/tt1234567/img")
        assertEquals(
            listOf(
                "https://images.metahub.space/logo/original/tt1234567/img",
                "https://images.metahub.space/logo/large/tt1234567/img",
                "https://images.metahub.space/logo/medium/tt1234567/img",
            ),
            candidates,
        )
    }

    @Test
    fun `isClearLogo and isDarkImage evaluate non-bitmap vector drawables accurately`() {
        val darkVectorLogo = object : Image {
            override val size: Long = 1024L
            override val width: Int = 100
            override val height: Int = 40
            override val shareable: Boolean = true

            override fun draw(canvas: Canvas) {
                Paint().use { paint ->
                    paint.color = 0xFF101010.toInt()
                    canvas.drawRect(org.jetbrains.skia.Rect.makeXYWH(25f, 10f, 50f, 20f), paint)
                }
            }
        }

        assertTrue(ImageUtils.isClearLogo(darkVectorLogo))
        assertTrue(ImageUtils.isDarkImage(darkVectorLogo))

        val solidPlate = Bitmap().apply {
            allocPixels(ImageInfo.makeN32Premul(40, 40))
            erase(0xFF202020.toInt())
        }
        solidPlate.use { bmp ->
            assertFalse(ImageUtils.isClearLogo(bmp.asImage()))
        }
    }
}
