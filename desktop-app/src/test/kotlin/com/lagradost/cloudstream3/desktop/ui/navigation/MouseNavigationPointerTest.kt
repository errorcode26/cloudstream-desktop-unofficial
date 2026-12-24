package com.lagradost.cloudstream3.desktop.ui.navigation

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.unit.Density
import com.arkivanov.decompose.DefaultComponentContext
import com.arkivanov.essenty.lifecycle.LifecycleRegistry
import com.arkivanov.essenty.lifecycle.destroy
import com.arkivanov.essenty.lifecycle.resume
import com.lagradost.cloudstream3.desktop.metadata.MetadataConfig
import com.lagradost.cloudstream3.desktop.profile.ProfileManager
import com.lagradost.cloudstream3.desktop.repo.DesktopRepositoryManager
import com.lagradost.cloudstream3.desktop.ui.CloudstreamApp
import com.lagradost.cloudstream3.desktop.ui.components.GlobalDialogState
import com.lagradost.cloudstream3.desktop.ui.components.LinuxRuntimeSetupState
import com.lagradost.cloudstream3.desktop.ui.components.WelcomeDialogState
import com.lagradost.cloudstream3.desktop.ui.components.translateLinuxExtendedMouseEvent
import com.lagradost.cloudstream3.desktop.ui.screens.settings.SettingsSession
import com.lagradost.cloudstream3.desktop.ui.screens.settings.SettingsSubScreen
import com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig
import com.lagradost.common.storage.DesktopDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.awt.Panel
import java.awt.event.InputEvent
import java.awt.event.MouseEvent
import java.io.File
import java.nio.file.Files

@OptIn(ExperimentalComposeUiApi::class)
class MouseNavigationPointerTest {

    private lateinit var tempDataDir: File
    private var previousDataDir: String? = null
    private var previousLinuxRuntimeEnabled = true
    private var previousLinuxRuntimeDismissed = false

    @BeforeEach
    fun setup() {
        previousDataDir = System.getProperty("cloudstream.data.dir")
        tempDataDir = Files.createTempDirectory("cs3-mouse-nav-").toFile()
        System.setProperty("cloudstream.data.dir", tempDataDir.absolutePath)

        DesktopDataStore.resetForTesting()
        ProfileManager.resetForTesting()
        DesktopDataStore.init()
        DesktopDataStore.setKey("cs_desktop_auto_sign_in_startup", true)
        DesktopDataStore.setKey("welcome_dialog_never_show", true)
        ProfileManager.init()
        AppearanceConfig.reloadFromDataStore()
        MetadataConfig.reloadFromDataStore()
        WelcomeDialogState.isManuallyOpened = false
        GlobalDialogState.activeDialogCount = 0
        previousLinuxRuntimeEnabled = LinuxRuntimeSetupState.isEnabled
        previousLinuxRuntimeDismissed = LinuxRuntimeSetupState.isDismissedForSession
        LinuxRuntimeSetupState.isEnabled = false
        LinuxRuntimeSetupState.isDismissedForSession = false
        SettingsSession.activeSubScreen = null
    }

    @AfterEach
    fun teardown() {
        runBlocking { ProfileManager.awaitPendingSaves() }
        DesktopRepositoryManager.clearCaches()
        SettingsSession.activeSubScreen = null
        ProfileManager.resetForTesting()
        DesktopDataStore.resetForTesting()
        WelcomeDialogState.isManuallyOpened = false
        GlobalDialogState.activeDialogCount = 0
        LinuxRuntimeSetupState.isEnabled = previousLinuxRuntimeEnabled
        LinuxRuntimeSetupState.isDismissedForSession = previousLinuxRuntimeDismissed
        if (previousDataDir != null) {
            System.setProperty("cloudstream.data.dir", previousDataDir)
        } else {
            System.clearProperty("cloudstream.data.dir")
        }
        tempDataDir.deleteRecursively()
    }

    private fun findClickableCenter(scene: ImageComposeScene): Offset {
        fun visit(node: SemanticsNode): Offset? {
            val bounds = node.boundsInRoot
            if (node.config.contains(SemanticsActions.OnClick) && bounds.width in 24f..900f && bounds.height in 24f..500f) {
                return bounds.center
            }
            for (child in node.children) {
                visit(child)?.let { return it }
            }
            return null
        }

        for (owner in scene.semanticsOwners) {
            visit(owner.rootSemanticsNode)?.let { return it }
        }
        error("Expected at least one clickable SemanticsNode in rendered CloudstreamApp scene")
    }

    private fun clickThumbButton(scene: ImageComposeScene, position: Offset, button: PointerButton) {
        val pressedMask = when (button) {
            PointerButton.Back -> PointerButtons(isBackPressed = true)
            PointerButton.Forward -> PointerButtons(isForwardPressed = true)
            else -> PointerButtons()
        }
        scene.sendPointerEvent(
            eventType = PointerEventType.Press,
            position = position,
            type = PointerType.Mouse,
            buttons = pressedMask,
            button = button,
        )
        scene.sendPointerEvent(
            eventType = PointerEventType.Release,
            position = position,
            type = PointerType.Mouse,
            buttons = PointerButtons(),
            button = button,
        )
        scene.render()
    }

    @Test
    fun `thumb back and forward navigate CloudstreamApp even when pointer rests on clickable children`() {
        val lifecycle = LifecycleRegistry()
        lifecycle.resume()
        val root = DefaultRootComponent(
            componentContext = DefaultComponentContext(lifecycle),
            initialConfiguration = Config.Home,
        )
        val scene = ImageComposeScene(
            width = 1280,
            height = 800,
            density = Density(1f),
            coroutineContext = Dispatchers.Unconfined,
        ) {
            CloudstreamApp(rootComponent = root)
        }

        try {
            scene.render()
            root.push(Config.Search)
            root.push(Config.Settings)
            scene.render()
            assertEquals(Config.Settings, root.childStack.value.active.configuration)

            val settingsClickable = findClickableCenter(scene)
            clickThumbButton(scene, settingsClickable, PointerButton.Back)
            assertEquals(Config.Search, root.childStack.value.active.configuration)
            assertTrue(root.canGoForward)

            val searchClickable = findClickableCenter(scene)
            clickThumbButton(scene, searchClickable, PointerButton.Back)
            assertEquals(Config.Home, root.childStack.value.active.configuration)
            assertTrue(root.canGoForward)

            val homeClickable = findClickableCenter(scene)
            clickThumbButton(scene, homeClickable, PointerButton.Forward)
            assertEquals(Config.Search, root.childStack.value.active.configuration)
            assertTrue(root.canGoForward)

            val searchForwardClickable = findClickableCenter(scene)
            clickThumbButton(scene, searchForwardClickable, PointerButton.Forward)
            assertEquals(Config.Settings, root.childStack.value.active.configuration)
            assertFalse(root.canGoForward)

            SettingsSession.activeSubScreen = SettingsSubScreen.PLAYER_RENDERING_ENGINE
            scene.render()
            clickThumbButton(scene, settingsClickable, PointerButton.Back)
            assertEquals(Config.Settings, root.childStack.value.active.configuration)
            assertEquals(null, SettingsSession.activeSubScreen)

            clickThumbButton(scene, settingsClickable, PointerButton.Forward)
            assertEquals(Config.Settings, root.childStack.value.active.configuration)
            assertEquals(SettingsSubScreen.PLAYER_RENDERING_ENGINE, SettingsSession.activeSubScreen)
        } finally {
            scene.close()
            lifecycle.destroy()
        }
    }

    @Test
    fun `linux thumb button modifiersEx masks remap cleanly on press and drag while normal clicks fast-path`() {
        val source = Panel()
        val mask4 = runCatching { InputEvent.getMaskForButton(4) }.getOrDefault(0)
        val mask5 = runCatching { InputEvent.getMaskForButton(5) }.getOrDefault(0)
        val mask6 = runCatching { InputEvent.getMaskForButton(6) }.getOrDefault(0)
        val mask7 = runCatching { InputEvent.getMaskForButton(7) }.getOrDefault(0)

        @Suppress("DEPRECATION")
        val normalLeftClick = MouseEvent(
            source,
            MouseEvent.MOUSE_PRESSED,
            100L,
            InputEvent.BUTTON1_DOWN_MASK,
            50,
            50,
            1,
            false,
            MouseEvent.BUTTON1,
        )
        assertSame(normalLeftClick, translateLinuxExtendedMouseEvent(normalLeftClick))

        assertTrue(mask4 != 0 && mask5 != 0 && mask6 != 0 && mask7 != 0, "Expected non-zero AWT button masks on OpenJDK")

        // AWT validates extended button numbers against the host's physical mouse.
        // Simulate Linux's native button IDs without depending on runner hardware.
        val pressWithThumbBack = object : MouseEvent(
            source,
            MouseEvent.MOUSE_PRESSED,
            105L,
            mask6,
            52,
            52,
            1,
            false,
            MouseEvent.NOBUTTON,
        ) {
            override fun getButton(): Int = 6
        }
        val remappedPress = translateLinuxExtendedMouseEvent(pressWithThumbBack) as? MouseEvent
        assertNotNull(remappedPress)
        assertEquals(4, remappedPress!!.button)
        assertEquals(0, remappedPress.modifiersEx and mask6)
        assertEquals(mask4, remappedPress.modifiersEx and mask4)

        @Suppress("DEPRECATION")
        val dragWithThumbBack = MouseEvent(
            source,
            MouseEvent.MOUSE_DRAGGED,
            110L,
            mask6,
            55,
            55,
            0,
            false,
            MouseEvent.NOBUTTON,
        )
        val remappedDrag = translateLinuxExtendedMouseEvent(dragWithThumbBack) as? MouseEvent
        assertNotNull(remappedDrag)
        assertEquals(0, remappedDrag!!.modifiersEx and mask6)
        assertEquals(mask4, remappedDrag.modifiersEx and mask4)

        @Suppress("DEPRECATION")
        val dragWithThumbForward = MouseEvent(
            source,
            MouseEvent.MOUSE_DRAGGED,
            120L,
            mask7,
            60,
            60,
            0,
            false,
            MouseEvent.NOBUTTON,
        )
        val remappedForwardDrag = translateLinuxExtendedMouseEvent(dragWithThumbForward) as? MouseEvent
        assertNotNull(remappedForwardDrag)
        assertEquals(0, remappedForwardDrag!!.modifiersEx and mask7)
        assertEquals(mask5, remappedForwardDrag.modifiersEx and mask5)

        val releaseWithThumbForward = object : MouseEvent(
            source,
            MouseEvent.MOUSE_RELEASED,
            125L,
            mask7,
            60,
            60,
            1,
            false,
            MouseEvent.NOBUTTON,
        ) {
            override fun getButton(): Int = 7
        }
        val remappedRelease = translateLinuxExtendedMouseEvent(releaseWithThumbForward) as? MouseEvent
        assertNotNull(remappedRelease)
        assertEquals(5, remappedRelease!!.button)
        assertEquals(0, remappedRelease.modifiersEx and (mask7 or mask5))

        // Regression test: X11 omits button 6/7 from core motion masks, so slight pointer movement
        // between press and release must retain Compose's Back/Forward mask until release.
        val state = com.lagradost.cloudstream3.desktop.ui.components.LinuxThumbButtonState()
        val heldPress = object : MouseEvent(
            source,
            MouseEvent.MOUSE_PRESSED,
            200L,
            mask6,
            52,
            52,
            1,
            false,
            MouseEvent.NOBUTTON,
        ) {
            override fun getButton(): Int = 6
        }
        val mappedHeldPress = translateLinuxExtendedMouseEvent(heldPress, state) as? MouseEvent
        assertNotNull(mappedHeldPress)
        assertEquals(4, mappedHeldPress!!.button)
        assertEquals(mask4, mappedHeldPress.modifiersEx and mask4)

        @Suppress("DEPRECATION")
        val moveWithoutMask = MouseEvent(
            source,
            MouseEvent.MOUSE_MOVED,
            209L,
            0,
            53,
            52,
            0,
            false,
            MouseEvent.NOBUTTON,
        )
        val mappedMove = translateLinuxExtendedMouseEvent(moveWithoutMask, state) as? MouseEvent
        assertNotNull(mappedMove)
        assertEquals(mask4, mappedMove!!.modifiersEx and mask4)

        @Suppress("DEPRECATION")
        val exitWithoutMask = MouseEvent(
            source,
            MouseEvent.MOUSE_EXITED,
            212L,
            0,
            0,
            52,
            0,
            false,
            MouseEvent.NOBUTTON,
        )
        val mappedExit = translateLinuxExtendedMouseEvent(exitWithoutMask, state) as? MouseEvent
        assertNotNull(mappedExit)
        assertEquals(mask4, mappedExit!!.modifiersEx and mask4)

        val releaseClickCount0 = object : MouseEvent(
            source,
            MouseEvent.MOUSE_RELEASED,
            335L,
            0,
            53,
            52,
            0,
            false,
            MouseEvent.NOBUTTON,
        ) {
            override fun getButton(): Int = 6
        }
        val mappedClickCount0Release = translateLinuxExtendedMouseEvent(releaseClickCount0, state) as? MouseEvent
        assertNotNull(mappedClickCount0Release)
        assertEquals(4, mappedClickCount0Release!!.button)
        assertEquals(0, mappedClickCount0Release.modifiersEx and (mask4 or mask6))

        @Suppress("DEPRECATION")
        val moveAfterRelease = MouseEvent(
            source,
            MouseEvent.MOUSE_MOVED,
            340L,
            0,
            54,
            52,
            0,
            false,
            MouseEvent.NOBUTTON,
        )
        assertSame(moveAfterRelease, translateLinuxExtendedMouseEvent(moveAfterRelease, state))

        // Focus loss must reset held thumb state so buttons never stick.
        translateLinuxExtendedMouseEvent(heldPress, state)
        state.reset()
        assertSame(moveAfterRelease, translateLinuxExtendedMouseEvent(moveAfterRelease, state))
    }
}
