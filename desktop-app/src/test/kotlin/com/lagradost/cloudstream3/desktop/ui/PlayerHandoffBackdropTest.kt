package com.lagradost.cloudstream3.desktop.ui

import com.lagradost.cloudstream3.desktop.player.ProbingArtwork
import com.lagradost.cloudstream3.desktop.player.playerObjectMapper
import java.awt.Color
import java.awt.image.BufferedImage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class PlayerHandoffBackdropTest {

    @Test
    fun `renderBakedBackdropImage produces poster-darkened raster for portrait input`() {
        val portrait = BufferedImage(400, 600, BufferedImage.TYPE_INT_RGB).apply {
            val g = createGraphics()
            try {
                g.color = Color(220, 120, 40)
                g.fillRect(0, 0, width, height)
            } finally {
                g.dispose()
            }
        }
        val baked = renderBakedBackdropImage(
            width = 1920,
            height = 1080,
            rawBackdrop = portrait,
            density = 1.0f,
            playerZoom = 1.0f,
        )
        assertEquals(960, baked.width)
        assertEquals(540, baked.height)

        val centerPixel = Color(baked.getRGB(baked.width / 2, baked.height / 2))
        assertTrue(centerPixel.red > centerPixel.blue, "Warm artwork hue should remain preserved in baked output")
        assertTrue(centerPixel.red < 200, "Scrim and 0.8 poster attenuation should darken bright highlights")
    }

    @Test
    fun `renderBakedBackdropImage and shield handle null backdrop fallback identically`() {
        val fallback = renderBakedBackdropImage(
            width = 1280,
            height = 720,
            rawBackdrop = null,
            density = 1.0f,
            playerZoom = 1.0f,
        )
        val shield = renderHandoffShieldImage(
            width = 1280,
            height = 720,
            title = "",
            backdropImage = null,
            bakedBackdropImage = fallback,
            logoImage = null,
            density = 1.0f,
            fontScale = 1.0f,
            playerZoom = 1.0f,
        )
        val corner = Color(shield.getRGB(8, 8))
        val center = Color(shield.getRGB(shield.width / 2, (shield.height * 0.45).toInt()))
        assertNotEquals(corner, center, "Fallback shield must preserve radial gradient luminance")
        assertEquals(Color(fallback.getRGB(fallback.width / 2, (fallback.height * 0.45).toInt())), center)
    }

    @Test
    fun `ProbingArtwork serializes bakedBackdropUri when present`() {
        val artwork = ProbingArtwork(
            showKey = "show-1",
            title = "Sample",
            backdropCandidates = listOf("https://example.invalid/bg.jpg"),
            logoCandidates = emptyList(),
            bakedBackdropUri = "file:///tmp/cloudstream_handoff_1.png",
        )
        val json = playerObjectMapper.writeValueAsString(artwork)
        assertTrue(json.contains("\"bakedBackdropUri\":\"file:///tmp/cloudstream_handoff_1.png\""))
    }
}
