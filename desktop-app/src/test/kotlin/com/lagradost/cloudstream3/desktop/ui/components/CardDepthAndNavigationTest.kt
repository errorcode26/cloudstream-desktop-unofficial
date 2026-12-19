package com.lagradost.cloudstream3.desktop.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.lagradost.cloudstream3.desktop.ui.LocalIsUiForegroundActive
import com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig
import com.lagradost.cloudstream3.desktop.ui.theme.CardDepthPreset
import com.lagradost.cloudstream3.desktop.ui.theme.CardDepthStyleState
import com.lagradost.cloudstream3.desktop.ui.theme.CardDepthSurface
import com.lagradost.cloudstream3.desktop.ui.theme.buildDesktopColors
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.awt.Panel
import java.awt.event.InputEvent
import java.awt.event.MouseEvent
import java.awt.event.MouseWheelEvent
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class CardDepthAndNavigationTest {

    private lateinit var savedCardDepthStyle: CardDepthStyleState

    @BeforeEach
    fun captureAppearanceState() {
        savedCardDepthStyle = AppearanceConfig.cardDepthStyle.value
    }

    @AfterEach
    fun restoreAppearanceState() {
        AppearanceConfig.setCardDepthStyle(savedCardDepthStyle)
    }

    @Test
    fun appearanceConfigCardDepthSettersStaySynchronizedAndResetCleanly() {
        AppearanceConfig.applyCardDepthPreset(CardDepthPreset.CRISP)
        assertEquals(CardDepthPreset.CRISP, AppearanceConfig.cardDepthStyle.value.matchingPreset())
        assertTrue(AppearanceConfig.posterDepthEffectEnabled.value)

        AppearanceConfig.setPosterDepthEdgeStrengthPercent(150)
        AppearanceConfig.setPosterDepthSheenStrengthPercent(-10)
        AppearanceConfig.setPosterDepthEdgeCoveragePercent(75)
        AppearanceConfig.setPosterDepthBottomContourPercent(40)
        AppearanceConfig.setRestingCardEdgeEnabled(false)
        AppearanceConfig.setPosterDepthEdgeThicknessDp(2.5f)
        AppearanceConfig.setCardDepthSurfaceEnabled(CardDepthSurface.CAST, false)

        val updated = AppearanceConfig.cardDepthStyle.value
        assertEquals(100, updated.edgeStrengthPercent)
        assertEquals(0, updated.sheenStrengthPercent)
        assertEquals(75, updated.edgeCoveragePercent)
        assertEquals(40, updated.bottomContourAlphaPercent)
        assertEquals(2.5f, updated.edgeThicknessDp, 0.001f)
        assertFalse(updated.restingCardEdgeEnabled)
        assertFalse(updated.isEnabledFor(CardDepthSurface.CAST))
        assertTrue(updated.isEnabledFor(CardDepthSurface.POSTERS))

        AppearanceConfig.setPosterDepthEdgeThicknessDp(10f)
        assertEquals(CardDepthStyleState.MAX_EDGE_THICKNESS_DP, AppearanceConfig.cardDepthStyle.value.edgeThicknessDp, 0.001f)
        AppearanceConfig.setPosterDepthEdgeThicknessDp(0.1f)
        assertEquals(CardDepthStyleState.MIN_EDGE_THICKNESS_DP, AppearanceConfig.cardDepthStyle.value.edgeThicknessDp, 0.001f)

        AppearanceConfig.applyCardDepthPreset(CardDepthPreset.OFF)
        assertFalse(AppearanceConfig.cardDepthStyle.value.enabled)
        assertFalse(AppearanceConfig.posterDepthEffectEnabled.value)

        AppearanceConfig.resetCardDepthSettings()
        assertEquals(CardDepthStyleState(), AppearanceConfig.cardDepthStyle.value)
        assertTrue(AppearanceConfig.posterDepthEffectEnabled.value)
    }

    @Test
    fun navigationTransitionsRespectReducedMotionAndEndpoints() {
        assertEquals(0f, DesktopNavigationTransitions.EmphasizedDecelerate.transform(0f), 0.0001f)
        assertEquals(1f, DesktopNavigationTransitions.EmphasizedDecelerate.transform(1f), 0.0001f)
        assertEquals(0f, DesktopNavigationTransitions.EmphasizedAccelerate.transform(0f), 0.0001f)
        assertEquals(1f, DesktopNavigationTransitions.EmphasizedAccelerate.transform(1f), 0.0001f)

        val peerFull = DesktopNavigationTransitions.peerContentTransform(reducedMotion = false)
        val peerReduced = DesktopNavigationTransitions.peerContentTransform(reducedMotion = true)
        assertNotEquals(peerFull.targetContentEnter, peerReduced.targetContentEnter)

        val forward = DesktopNavigationTransitions.directionalContentTransform(isForward = true, reducedMotion = false)
        val backward = DesktopNavigationTransitions.directionalContentTransform(isForward = false, reducedMotion = false)
        val directionalReduced = DesktopNavigationTransitions.directionalContentTransform(isForward = true, reducedMotion = true)
        assertNotEquals(forward.targetContentEnter, backward.targetContentEnter)
        assertNotEquals(forward.targetContentEnter, directionalReduced.targetContentEnter)

        val focusEnter = DesktopNavigationTransitions.focusCanvasTransform(entering = true, reducedMotion = false)
        val focusExit = DesktopNavigationTransitions.focusCanvasTransform(entering = false, reducedMotion = false)
        assertNotEquals(focusEnter.targetContentEnter, focusExit.targetContentEnter)

        assertNotNull(DesktopNavigationTransitions.rootStackAnimation(reducedMotion = false))
        assertNotNull(DesktopNavigationTransitions.rootStackAnimation(reducedMotion = true))
    }

    @Test
    fun focusLayerBoundaryDisablesFocusWhileExitingTransition() = runComposeUiTest {
        var active by mutableStateOf(false)
        var clicks by mutableIntStateOf(0)

        setContent {
            MaterialTheme {
                FocusLayerBoundary(active = active) {
                    Button(
                        onClick = { clicks++ },
                        modifier = Modifier.testTag("transition_btn"),
                    ) {
                        Text("Action")
                    }
                }
            }
        }

        waitForIdle()
        onNodeWithTag("transition_btn").requestFocus()
        waitForIdle()
        onNodeWithTag("transition_btn").assertIsNotFocused()

        active = true
        waitForIdle()
        onNodeWithTag("transition_btn").performClick()
        waitForIdle()
        assertEquals(1, clicks)
    }

    @Test
    fun skeletonComponentsComposeAcrossThemesAndForegroundStates() = runComposeUiTest {
        var foregroundActive by mutableStateOf(true)
        var useLightTheme by mutableStateOf(false)

        setContent {
            val theme = buildDesktopColors(
                primaryColor = Color(0xFF3B82F6),
                isLightMode = useLightTheme,
            )
            MaterialTheme {
                CompositionLocalProvider(
                    LocalDesktopTheme provides theme,
                    LocalIsUiForegroundActive provides foregroundActive,
                ) {
                    Box(modifier = Modifier.size(1200.dp, 720.dp)) {
                        Column(modifier = Modifier.fillMaxSize()) {
                            DesktopLoadingIndicator(label = "Preparing View")
                            SkeletonPosterCard(modifier = Modifier.width(120.dp))
                            SkeletonShelfRow(title = "Featured")
                        }
                    }
                }
            }
        }

        waitForIdle()
        onNodeWithText("Preparing View").assertIsDisplayed()
        onNodeWithText("Featured").assertIsDisplayed()

        foregroundActive = false
        useLightTheme = true
        waitForIdle()
        onNodeWithText("Preparing View").assertIsDisplayed()
        onNodeWithText("Featured").assertIsDisplayed()
    }

    @Test
    fun splitCatalogLayoutRendersSplitAndCompactBreakpoints() = runComposeUiTest {
        var containerWidthDp by mutableIntStateOf(1200)
        var lastScrollableFlag by mutableStateOf<Boolean?>(null)

        setContent {
            val theme = buildDesktopColors(
                primaryColor = Color(0xFF3B82F6),
                isLightMode = false,
            )
            MaterialTheme {
                CompositionLocalProvider(
                    LocalDesktopTheme provides theme,
                    LocalIsUiForegroundActive provides false,
                ) {
                    Box(modifier = Modifier.size(containerWidthDp.dp, 720.dp)) {
                        SplitCatalogLayout(
                            sidebarContent = { isScrollable ->
                                lastScrollableFlag = isScrollable
                                Text("Sidebar Info")
                            },
                            catalogContent = { SkeletonSplitMediaCatalog() },
                        )
                    }
                }
            }
        }

        waitForIdle()
        onNodeWithText("Sidebar Info").assertIsDisplayed()
        assertEquals(true, lastScrollableFlag)

        containerWidthDp = 760
        waitForIdle()
        onNodeWithText("Sidebar Info").assertIsDisplayed()
        assertEquals(false, lastScrollableFlag)
    }

    @Test
    fun desktopDragScrollHandlesVerticalAndHorizontalMouseDragWithoutFiringChildClicks() = runComposeUiTest {
        lateinit var verticalListState: androidx.compose.foundation.lazy.LazyListState
        lateinit var horizontalListState: androidx.compose.foundation.lazy.LazyListState
        var verticalClicks = 0
        var horizontalClicks = 0

        setContent {
            val theme = buildDesktopColors(
                primaryColor = Color(0xFF3B82F6),
                isLightMode = false,
            )
            verticalListState = rememberLazyListState()
            horizontalListState = rememberLazyListState()
            MaterialTheme {
                CompositionLocalProvider(LocalDesktopTheme provides theme) {
                    Column(modifier = Modifier.size(400.dp, 600.dp)) {
                        LazyColumn(
                            state = verticalListState,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(300.dp)
                                .desktopDragScroll(verticalListState, Orientation.Vertical)
                                .testTag("drag_vertical_list"),
                        ) {
                            items(16) { idx ->
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(80.dp)
                                        .clickable { verticalClicks++ },
                                ) {
                                    Text("Row $idx")
                                }
                            }
                        }

                        LazyRow(
                            state = horizontalListState,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(140.dp)
                                .desktopDragScroll(horizontalListState, Orientation.Horizontal)
                                .testTag("drag_horizontal_list"),
                        ) {
                            items(14) { idx ->
                                val itemWidth = if (idx % 2 == 0) 110.dp else 180.dp
                                Box(
                                    modifier = Modifier
                                        .width(itemWidth)
                                        .height(120.dp)
                                        .clickable { horizontalClicks++ },
                                ) {
                                    Text("Tile $idx")
                                }
                            }
                        }

                        DesktopHorizontalScrollbar(
                            listState = horizontalListState,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("horizontal_scrollbar"),
                        )
                    }
                }
            }
        }

        waitForIdle()
        assertEquals(0, verticalListState.firstVisibleItemIndex)
        assertEquals(0, horizontalListState.firstVisibleItemIndex)

        val adapter = MeasuredLazyListScrollbarAdapter(horizontalListState)
        assertTrue(adapter.viewportSize > 0.0)
        assertTrue(adapter.contentSize > adapter.viewportSize)
        assertEquals(0.0, adapter.scrollOffset)

        // Vertical drag scrolls down cleanly and consumes release so clickable items do not fire
        onNodeWithTag("drag_vertical_list").performMouseInput {
            moveTo(Offset(150f, 220f))
            press(MouseButton.Primary)
            moveBy(Offset(0f, -90f))
            moveBy(Offset(0f, -90f))
            release(MouseButton.Primary)
        }
        waitForIdle()
        assertTrue(
            verticalListState.firstVisibleItemIndex > 0 || verticalListState.firstVisibleItemScrollOffset > 0,
            "Expected LazyColumn to scroll on left-mouse vertical drag",
        )
        assertEquals(0, verticalClicks)

        // Plain click inside touch slop must still activate clickable child
        onNodeWithTag("drag_vertical_list").performMouseInput {
            moveTo(Offset(150f, 40f))
            press(MouseButton.Primary)
            release(MouseButton.Primary)
        }
        waitForIdle()
        assertEquals(1, verticalClicks)

        // Horizontal drag scrolls sideways cleanly without firing tile click and updates scrollbar offset
        onNodeWithTag("drag_horizontal_list").performMouseInput {
            moveTo(Offset(260f, 60f))
            press(MouseButton.Primary)
            moveBy(Offset(-120f, 0f))
            moveBy(Offset(-100f, 0f))
            release(MouseButton.Primary)
        }
        waitForIdle()
        assertTrue(
            horizontalListState.firstVisibleItemIndex > 0 || horizontalListState.firstVisibleItemScrollOffset > 0,
            "Expected LazyRow to scroll on left-mouse horizontal drag",
        )
        assertTrue(adapter.scrollOffset > 0.0)
        assertEquals(0, horizontalClicks)
    }

    @Test
    fun desktopPointerVelocityAndLinuxExtendedButtonTranslationBehaveDeterministically() {
        // Dead-zone suppresses tiny jitter around autoscroll anchor
        assertEquals(0.0, desktopAutoscrollVelocity(0.0))
        assertEquals(0.0, desktopAutoscrollVelocity(4.0))
        assertEquals(0.0, desktopAutoscrollVelocity(15.0))
        assertEquals(0.0, desktopAutoscrollVelocity(-15.0))
        assertTrue(desktopAutoscrollVelocity(40.0) > 0.0)
        assertTrue(desktopAutoscrollVelocity(-40.0) < 0.0)
        assertEquals(-desktopAutoscrollVelocity(40.0), desktopAutoscrollVelocity(-40.0), 0.0001)

        val component = Panel()
        val now = 1_000L
        fun mousePress(buttonCode: Int, id: Int = MouseEvent.MOUSE_PRESSED): MouseEvent =
            object : MouseEvent(component, id, now, 0, 10, 10, 1, false, MouseEvent.NOBUTTON) {
                override fun getButton(): Int = buttonCode
            }

        val thumbBackPress = mousePress(6)
        val remappedBack = assertIs<MouseEvent>(translateLinuxExtendedMouseEvent(thumbBackPress))
        assertEquals(4, remappedBack.button)

        val thumbForwardPress = mousePress(7)
        val remappedForward = assertIs<MouseEvent>(translateLinuxExtendedMouseEvent(thumbForwardPress))
        assertEquals(5, remappedForward.button)

        val thumbForwardRelease = mousePress(7, id = MouseEvent.MOUSE_RELEASED)
        val remappedForwardRelease = assertIs<MouseEvent>(translateLinuxExtendedMouseEvent(thumbForwardRelease))
        assertEquals(5, remappedForwardRelease.button)

        val wheelLeftPress = mousePress(4)
        val remappedLeft = assertIs<MouseWheelEvent>(translateLinuxExtendedMouseEvent(wheelLeftPress))
        assertEquals(-1, remappedLeft.wheelRotation)
        assertTrue((remappedLeft.modifiersEx and InputEvent.SHIFT_DOWN_MASK) != 0)

        val wheelRightPress = mousePress(5)
        val remappedRight = assertIs<MouseWheelEvent>(translateLinuxExtendedMouseEvent(wheelRightPress))
        assertEquals(1, remappedRight.wheelRotation)
        assertTrue((remappedRight.modifiersEx and InputEvent.SHIFT_DOWN_MASK) != 0)

        val wheelLeftRelease = mousePress(4, id = MouseEvent.MOUSE_RELEASED)
        assertNull(translateLinuxExtendedMouseEvent(wheelLeftRelease))
    }
}
