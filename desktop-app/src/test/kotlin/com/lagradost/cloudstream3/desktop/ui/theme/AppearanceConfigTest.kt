package com.lagradost.cloudstream3.desktop.ui.theme

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AppearanceConfigTest {

    @Test
    fun testDockItemKeyParseOrder() {
        val defaultOrder = DockItemKey.DEFAULT_ORDER
        assertEquals(defaultOrder, DockItemKey.parseOrder(null))
        assertEquals(defaultOrder, DockItemKey.parseOrder(""))
        assertEquals(defaultOrder, DockItemKey.parseOrder("   "))

        val customRaw = "search,home,settings"
        val parsed = DockItemKey.parseOrder(customRaw)
        assertEquals(DockItemKey.SEARCH, parsed[0])
        assertEquals(DockItemKey.HOME, parsed[1])
        assertEquals(DockItemKey.SETTINGS, parsed[2])
        // Missing keys must be appended
        assertEquals(DockItemKey.entries.size, parsed.size)
        assertTrue(parsed.containsAll(DockItemKey.entries))
    }

    @Test
    fun testDockItemKeyParseDisabled() {
        assertEquals(DockItemKey.DEFAULT_DISABLED, DockItemKey.parseDisabled(null))
        assertEquals(emptySet(), DockItemKey.parseDisabled(""))
        assertEquals(emptySet(), DockItemKey.parseDisabled("NONE"))
        assertEquals(emptySet(), DockItemKey.parseDisabled("none"))

        // Attempting to disable a required item (e.g. HOME, SETTINGS) should be filtered out
        val disabledWithRequired = DockItemKey.parseDisabled("home,history,settings,extensions")
        assertFalse(disabledWithRequired.contains(DockItemKey.HOME))
        assertFalse(disabledWithRequired.contains(DockItemKey.SETTINGS))
        assertTrue(disabledWithRequired.contains(DockItemKey.HISTORY))
        assertTrue(disabledWithRequired.contains(DockItemKey.EXTENSIONS))
    }

    @Test
    fun testDockItemKeySerialization() {
        val items = listOf(DockItemKey.HOME, DockItemKey.EXPLORE, DockItemKey.SEARCH)
        assertEquals("home,explore,search", DockItemKey.serializeOrder(items))

        val disabled = setOf(DockItemKey.HISTORY, DockItemKey.DOWNLOADS)
        assertEquals("history,downloads", DockItemKey.serializeDisabled(disabled))
        assertEquals("NONE", DockItemKey.serializeDisabled(emptySet()))
    }

    @Test
    fun testPosterEnumsFallback() {
        assertEquals(PosterTitlePosition.BELOW, PosterTitlePosition.fromString(null))
        assertEquals(PosterTitlePosition.INSIDE, PosterTitlePosition.fromString("inside"))
        assertEquals(PosterTitlePosition.HIDDEN, PosterTitlePosition.fromString("HIDDEN"))
        assertEquals(PosterTitlePosition.BELOW, PosterTitlePosition.fromString("invalid"))

        assertEquals(PosterMetadataPosition.BELOW_POSTER, PosterMetadataPosition.fromString(null))
        assertEquals(PosterMetadataPosition.HYBRID, PosterMetadataPosition.fromString("hybrid"))
        assertEquals(PosterMetadataPosition.BELOW_POSTER, PosterMetadataPosition.fromString("unknown"))

        assertEquals(PosterTextAlignment.LEFT, PosterTextAlignment.fromString(null))
        assertEquals(PosterTextAlignment.CENTER, PosterTextAlignment.fromString("center"))
        assertEquals(PosterTextAlignment.LEFT, PosterTextAlignment.fromString("invalid"))
    }

    @Test
    fun testNavigationAndHeroBannerStyleFallback() {
        assertEquals(NavigationStyle.SEAMLESS_BAR, NavigationStyle.fromString(null))
        assertEquals(NavigationStyle.FLOATING_DOCK, NavigationStyle.fromString("FLOATING_DOCK"))
        assertEquals(NavigationStyle.SEAMLESS_BAR, NavigationStyle.fromString("unknown"))

        assertEquals(HeroBannerStyle.CINEMA_PEEKING, HeroBannerStyle.fromString(null))
        assertEquals(HeroBannerStyle.FULLSCREEN_IMMERSIVE, HeroBannerStyle.fromString("FULLSCREEN_IMMERSIVE"))
        assertEquals(HeroBannerStyle.CARDS_CAROUSEL, HeroBannerStyle.fromString("Cards Carousel (Peeking)"))
    }

    @Test
    fun testButtonShapeStyleFallbackAndMapping() {
        assertEquals(ButtonShapeStyle.ROUNDED, ButtonShapeStyle.fromString(null))
        assertEquals(ButtonShapeStyle.ROUNDED, ButtonShapeStyle.fromString("unknown"))
        assertEquals(ButtonShapeStyle.PILL, ButtonShapeStyle.fromString("pill"))
        assertEquals(ButtonShapeStyle.SOFT, ButtonShapeStyle.fromString("Soft"))
        assertEquals(ButtonShapeStyle.SHARP, ButtonShapeStyle.fromString("SHARP"))

        ButtonShapeStyle.entries.forEach { style ->
            val tokens = DesktopButtonShapes.fromStyle(style)
            assertEquals(style, tokens.style)
            assertTrue(style.label.isNotBlank())
            assertTrue(style.description.isNotBlank())
        }

        val pillTokens = DesktopButtonShapes.fromStyle(ButtonShapeStyle.PILL)
        assertEquals(androidx.compose.foundation.shape.CircleShape, pillTokens.primary)
        assertEquals(androidx.compose.foundation.shape.CircleShape, pillTokens.medium)
        assertEquals(androidx.compose.foundation.shape.CircleShape, pillTokens.compact)
        assertEquals(androidx.compose.foundation.shape.CircleShape, pillTokens.icon)
    }

    @Test
    fun testCastProfileShapeStyleFallbackAndMapping() {
        assertEquals(CastProfileShapeStyle.ROUNDED, CastProfileShapeStyle.fromString(null))
        assertEquals(CastProfileShapeStyle.ROUNDED, CastProfileShapeStyle.fromString("unknown"))
        assertEquals(CastProfileShapeStyle.CIRCLE, CastProfileShapeStyle.fromString("circle"))
        assertEquals(CastProfileShapeStyle.SOFT, CastProfileShapeStyle.fromString("Soft"))
        assertEquals(CastProfileShapeStyle.SHARP, CastProfileShapeStyle.fromString("SHARP"))

        CastProfileShapeStyle.entries.forEach { style ->
            val tokens = DesktopProfileShapes.fromStyle(style)
            assertEquals(style, tokens.style)
            assertTrue(style.label.isNotBlank())
            assertTrue(style.description.isNotBlank())
            if (style == CastProfileShapeStyle.CIRCLE) {
                assertTrue(tokens.isCircular)
                assertEquals(1f, tokens.portraitAspectRatio)
                assertEquals(androidx.compose.foundation.shape.CircleShape, tokens.card)
                assertEquals(androidx.compose.foundation.shape.CircleShape, tokens.hero)
                assertEquals(androidx.compose.foundation.shape.CircleShape, tokens.compact)
                assertEquals(androidx.compose.foundation.shape.CircleShape, tokens.badge)
                assertFalse(tokens.portraitAlignment == androidx.compose.ui.Alignment.Center)
            } else {
                assertFalse(tokens.isCircular)
                assertEquals(2f / 3f, tokens.portraitAspectRatio)
                assertEquals(androidx.compose.ui.Alignment.Center, tokens.portraitAlignment)
            }
        }
    }

    @Test
    fun testCardDepthStylePresetsClampingAndSurfaces() {
        val defaultState = CardDepthStyleState()
        assertTrue(defaultState.enabled)
        assertTrue(defaultState.restingCardEdgeEnabled)
        assertEquals(CardDepthPreset.BALANCED, defaultState.matchingPreset())
        assertEquals(CardDepthSurface.entries.size, defaultState.activeSurfaceCount())
        assertEquals(0.42f, defaultState.edgeStrength, 0.0001f)
        assertEquals(0.10f, defaultState.sheenStrength, 0.0001f)
        assertEquals(0.25f, defaultState.edgeCoverage, 0.0001f)
        assertEquals(0.22f, defaultState.bottomContourAlpha, 0.0001f)
        assertEquals(1.15f, defaultState.edgeThicknessDp, 0.0001f)

        val subtle = defaultState.applyingPreset(CardDepthPreset.SUBTLE)
        assertEquals(CardDepthPreset.SUBTLE, subtle.matchingPreset())
        assertEquals(28, subtle.edgeStrengthPercent)
        assertEquals(0.85f, subtle.edgeThicknessDp, 0.0001f)
        assertTrue(subtle.enabled)

        val crisp = subtle.applyingPreset(CardDepthPreset.CRISP)
        assertEquals(CardDepthPreset.CRISP, crisp.matchingPreset())
        assertEquals(56, crisp.edgeStrengthPercent)
        assertEquals(18, crisp.sheenStrengthPercent)
        assertEquals(100, crisp.edgeCoveragePercent)
        assertEquals(16, crisp.bottomContourAlphaPercent)
        assertEquals(1.65f, crisp.edgeThicknessDp, 0.0001f)

        val custom = crisp.copy(edgeStrengthPercent = 65)
        assertEquals(CardDepthPreset.CUSTOM, custom.matchingPreset())

        val thickCustom = crisp.copy(edgeThicknessDp = 2.5f)
        assertEquals(CardDepthPreset.CUSTOM, thickCustom.matchingPreset())

        val disabled = custom.applyingPreset(CardDepthPreset.OFF)
        assertFalse(disabled.enabled)
        assertEquals(CardDepthPreset.OFF, disabled.matchingPreset())
        assertEquals(0, disabled.activeSurfaceCount())
        CardDepthSurface.entries.forEach { surface ->
            assertFalse(disabled.isEnabledFor(surface))
        }

        val unclamped = CardDepthStyleState(
            edgeStrengthPercent = -15,
            sheenStrengthPercent = 140,
            edgeCoveragePercent = 220,
            bottomContourAlphaPercent = -4,
            edgeThicknessDp = 9.5f,
        ).normalized()
        assertEquals(0, unclamped.edgeStrengthPercent)
        assertEquals(100, unclamped.sheenStrengthPercent)
        assertEquals(100, unclamped.edgeCoveragePercent)
        assertEquals(0, unclamped.bottomContourAlphaPercent)
        assertEquals(CardDepthStyleState.MAX_EDGE_THICKNESS_DP, unclamped.edgeThicknessDp, 0.0001f)

        val tooThinOrNan = CardDepthStyleState(edgeThicknessDp = -1.0f).normalized()
        assertEquals(CardDepthStyleState.MIN_EDGE_THICKNESS_DP, tooThinOrNan.edgeThicknessDp, 0.0001f)
        assertEquals(
            CardDepthStyleState.DEFAULT_EDGE_THICKNESS_DP,
            CardDepthStyleState(edgeThicknessDp = Float.NaN).normalized().edgeThicknessDp,
            0.0001f,
        )

        val trailersOff = defaultState.withSurfaceEnabled(CardDepthSurface.TRAILERS, false)
        assertFalse(trailersOff.isEnabledFor(CardDepthSurface.TRAILERS))
        assertTrue(trailersOff.isEnabledFor(CardDepthSurface.POSTERS))
        assertEquals(CardDepthSurface.entries.size - 1, trailersOff.activeSurfaceCount())

        val maskedOff = trailersOff.copy(enabled = false)
        assertFalse(maskedOff.isEnabledFor(CardDepthSurface.POSTERS))
        assertTrue(maskedOff.applyToPosters)
        assertFalse(maskedOff.applyToTrailers)
    }
}
