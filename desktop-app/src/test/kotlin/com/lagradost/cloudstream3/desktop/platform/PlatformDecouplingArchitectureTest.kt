package com.lagradost.cloudstream3.desktop.platform

import com.lagradost.cloudstream3.desktop.platform.browser.DesktopBrowserBackends
import com.lagradost.cloudstream3.desktop.platform.player.DesktopPlayerNativeHost
import com.lagradost.cloudstream3.desktop.platform.sandbox.DesktopSandboxBackends
import com.lagradost.common.platform.PlatformPaths
import org.junit.jupiter.api.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PlatformDecouplingArchitectureTest {
    private fun workspaceRoot(): File {
        val candidates = listOf(File("."), File(".."))
        return candidates.first { File(it, "settings.gradle.kts").isFile && File(it, "desktop-app").isDirectory }
            .canonicalFile
    }

    @Test
    fun `platform registries resolve active OS backends cleanly`() {
        assertNotNull(DesktopPlatformWindow.backend)
        assertNotNull(DesktopPlatformHost.services)
        assertNotNull(DesktopSandboxBackends.default)
        assertNotNull(DesktopPlayerNativeHost.current)
        assertNotNull(DesktopBrowserBackends.browser)
        assertNotNull(DesktopBrowserBackends.cookieVault)

        val onWindows = PlatformPaths.currentOS == PlatformPaths.OS.WINDOWS
        val hasPlatformBackend = onWindows || PlatformPaths.currentOS == PlatformPaths.OS.LINUX
        assertEquals(hasPlatformBackend, PlatformBackendRegistry.activeProvider != null)
        assertEquals(hasPlatformBackend, DesktopPlatformWindow.backend.supportsOverlayShield)
        assertEquals(hasPlatformBackend, DesktopSandboxBackends.default.isSupported)
        assertEquals(onWindows, DesktopBrowserBackends.browser.isSupported)
    }

    @Test
    fun `shared core engine modules remain free of Win32 and Windows sandbox APIs`() {
        val root = workspaceRoot()
        val sharedDirs = listOf(
            File(root, "common/src/main/kotlin"),
            File(root, "engines/cloudstream/plugin-runtime/src/main/kotlin"),
            File(root, "engines/cloudstream/android-stubs/src/main/kotlin"),
            File(root, "player-abstraction/src/main/kotlin"),
            File(root, "engines/mihon"),
        ).filter { it.isDirectory }

        val forbidden = listOf(
            "com.sun.jna.platform.win32",
            "WindowsAppContainer",
            "WindowsJobObject",
            "WindowsSandboxAcl",
            "WindowsWebView2",
            "WindowsCookieVault",
        )

        val violations = mutableListOf<String>()
        for (dir in sharedDirs) {
            dir.walkTopDown()
                .filter { it.isFile && it.extension == "kt" }
                .forEach { file ->
                    val content = file.readText()
                    for (token in forbidden) {
                        if (content.contains(token)) {
                            violations.add("${dir.name}/${file.name}: contains '$token'")
                        }
                    }
                }
        }
        assertTrue(violations.isEmpty(), "Shared modules must stay OS-decoupled: $violations")
    }

    @Test
    fun `desktop-app cross-platform packages stay isolated from Win32 WebView2 AppContainer and legacy wrappers`() {
        val root = workspaceRoot()
        val mainSrc = File(root, "desktop-app/src/main/kotlin")
        assertTrue(mainSrc.isDirectory, "Expected desktop-app/src/main/kotlin directory")

        val platformOwnedRelativePrefixes = listOf(
            "com/lagradost/cloudstream3/desktop/os/",
        )

        val forbiddenDirectCouplings = listOf(
            "com.sun.jna.platform.win32",
            "com.lagradost.cloudstream3.desktop.os.",
            "WindowsAppContainer",
            "WindowsJobObject",
            "WindowsSandboxAcl",
            "WindowsProcessMemory",
            "WindowsWebView2",
            "WindowsCookieVault",
            "WindowsCom",
            "WindowsWindowManager",
            "DesktopPlayerShield",
            "ExtUser32",
            "initWindowsEnvironment",
            "enterWindowsFullscreen",
            "exitWindowsFullscreen",
            "setWindowsDarkMode",
        )

        val violations = mutableListOf<String>()
        mainSrc.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .forEach { file ->
                val rel = file.relativeTo(mainSrc).path.replace('\\', '/')
                val inOsLayer = platformOwnedRelativePrefixes.any { rel.startsWith(it) }
                if (inOsLayer) return@forEach

                val lines = file.readLines()
                lines.forEachIndexed { idx, line ->
                    val trimmed = line.trim()
                    if (trimmed.startsWith("//") || trimmed.startsWith("*")) return@forEachIndexed
                    for (token in forbiddenDirectCouplings) {
                        if (line.contains(token)) {
                            violations.add("$rel:${idx + 1}: references '$token'")
                        }
                    }
                }
            }

        assertTrue(violations.isEmpty(), "Direct Win32/OS couplings leaked outside platform layer:\n${violations.joinToString("\n")}")
    }
}
