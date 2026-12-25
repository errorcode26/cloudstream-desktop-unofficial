package com.lagradost.cloudstream3.desktop.os.windows.player

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class WindowsPlayerNativeHostVulkanTest {

    @Test
    fun `compareVersionNames orders multi-segment versions numerically`() {
        assertTrue(WindowsPlayerNativeHost.compareVersionNames("132.0.2957.140", "99.0.1.0") > 0)
        assertTrue(WindowsPlayerNativeHost.compareVersionNames("140.0.1.2", "140.0.1.10") < 0)
        assertEquals(0, WindowsPlayerNativeHost.compareVersionNames("157.0.4341.46", "157.0.4341.46"))
    }

    @Test
    fun `buildVulkanFallbackCandidates prefers bundled fallback then WebView2 newest version`(@TempDir tempDir: File) {
        val mpvDir = File(tempDir, "mpv").apply { mkdirs() }
        val systemRoot = File(tempDir, "Windows").apply { mkdirs() }
        val pfX86 = File(tempDir, "PFx86").apply { mkdirs() }
        val oldVer = File(pfX86, "Microsoft/EdgeWebView/Application/99.0.1.0").apply { mkdirs() }
        val newVer = File(pfX86, "Microsoft/EdgeWebView/Application/157.0.4341.46").apply { mkdirs() }
        File(oldVer, "vulkan-1.dll").writeText("old")
        File(newVer, "vulkan-1.dll").writeText("new")

        val candidates = WindowsPlayerNativeHost.buildVulkanFallbackCandidates(
            mpvCandidateDirs = listOf(mpvDir),
            systemRoot = systemRoot.absolutePath,
            programFilesX86 = pfX86.absolutePath,
            programFiles = null,
        )

        assertEquals(
            listOf(
                File(mpvDir, "vulkan-fallback/vulkan-1.dll").absolutePath,
                File(mpvDir, "vulkan-1.dll").absolutePath,
                File(systemRoot, "System32/Microsoft-Edge-WebView/vulkan-1.dll").absolutePath,
                File(newVer, "vulkan-1.dll").absolutePath,
                File(oldVer, "vulkan-1.dll").absolutePath,
            ),
            candidates.map { it.absolutePath },
        )
    }
}
