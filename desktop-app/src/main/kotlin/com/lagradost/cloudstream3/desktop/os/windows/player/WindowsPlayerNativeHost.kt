package com.lagradost.cloudstream3.desktop.os.windows.player

import com.lagradost.cloudstream3.desktop.platform.player.PlayerNativeHost
import com.lagradost.cloudstream3.desktop.platform.player.TrickplayRenderSurface
import com.lagradost.common.logging.AppLogger
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef.HMODULE
import com.sun.jna.platform.win32.WinDef.HWND
import com.sun.jna.platform.win32.WinUser
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

internal object WindowsPlayerNativeHost : PlayerNativeHost {
    private const val DONT_RESOLVE_DLL_REFERENCES = 0x00000001
    private const val LOAD_WITH_ALTERED_SEARCH_PATH = 0x00000008
    private const val VULKAN_11_SYMBOL = "vkGetPhysicalDeviceProperties2"
    private const val VULKAN_RUNTIME_URL = "https://vulkan.lunarg.com/sdk/home"

    private val vulkanRecoveryAttempted = AtomicBoolean(false)

    @Volatile
    private var detectedMissingVulkan11: Boolean = false

    private interface Kernel32Proc : Library {
        fun GetProcAddress(hModule: HMODULE, lpProcName: String): Pointer?
    }

    private val kernel32Proc: Kernel32Proc? by lazy {
        runCatching { Native.load("kernel32", Kernel32Proc::class.java) as Kernel32Proc }.getOrNull()
    }

    internal fun compareVersionNames(a: String, b: String): Int {
        val partsA = a.split('.').map { it.toIntOrNull() ?: 0 }
        val partsB = b.split('.').map { it.toIntOrNull() ?: 0 }
        val maxLen = maxOf(partsA.size, partsB.size)
        for (i in 0 until maxLen) {
            val cmp = (partsA.getOrElse(i) { 0 }).compareTo(partsB.getOrElse(i) { 0 })
            if (cmp != 0) return cmp
        }
        return a.compareTo(b)
    }

    internal fun buildVulkanFallbackCandidates(
        mpvCandidateDirs: List<File>,
        systemRoot: String? = System.getenv("SystemRoot"),
        programFilesX86: String? = System.getenv("ProgramFiles(x86)"),
        programFiles: String? = System.getenv("ProgramFiles"),
    ): List<File> {
        val out = mutableListOf<File>()
        for (dir in mpvCandidateDirs) {
            out += File(dir, "vulkan-fallback/vulkan-1.dll")
            out += File(dir, "vulkan-1.dll")
        }
        systemRoot?.takeIf { it.isNotBlank() }?.let { root ->
            out += File(root, "System32/Microsoft-Edge-WebView/vulkan-1.dll")
        }
        listOfNotNull(programFilesX86, programFiles)
            .filter { it.isNotBlank() }
            .forEach { base ->
                val webViewApps = File(base, "Microsoft/EdgeWebView/Application")
                val versionDirs = webViewApps.listFiles()
                    ?.filter { it.isDirectory && File(it, "vulkan-1.dll").isFile }
                    ?.sortedWith { a, b -> compareVersionNames(b.name, a.name) }
                    .orEmpty()
                versionDirs.forEach { out += File(it, "vulkan-1.dll") }
            }
        return out.distinctBy { it.absolutePath }
    }

    private fun exportsVulkan11(dll: File): Boolean {
        val proc = kernel32Proc ?: return false
        val handle = runCatching {
            Kernel32.INSTANCE.LoadLibraryEx(dll.absolutePath, null, DONT_RESOLVE_DLL_REFERENCES)
        }.getOrNull() ?: return false
        return try {
            proc.GetProcAddress(handle, VULKAN_11_SYMBOL) != null
        } finally {
            runCatching { Kernel32.INSTANCE.FreeLibrary(handle) }
        }
    }

    override fun tryRecoverMpvDependencies(candidateDirs: List<File>): Boolean {
        if (!vulkanRecoveryAttempted.compareAndSet(false, true)) return false
        val proc = kernel32Proc ?: return false
        val systemRoot = System.getenv("SystemRoot")?.takeIf { it.isNotBlank() } ?: "C:\\Windows"
        val sysVulkan = File(systemRoot, "System32/vulkan-1.dll")
        val sysHasVulkan11 = sysVulkan.isFile && exportsVulkan11(sysVulkan)
        if (sysHasVulkan11) return false

        detectedMissingVulkan11 = true
        val candidates = buildVulkanFallbackCandidates(candidateDirs)
        for (candidate in candidates) {
            if (!candidate.isFile || !exportsVulkan11(candidate)) continue
            val loaded = runCatching {
                Kernel32.INSTANCE.LoadLibraryEx(candidate.absolutePath, null, LOAD_WITH_ALTERED_SEARCH_PATH)
            }.getOrNull() ?: continue
            if (proc.GetProcAddress(loaded, VULKAN_11_SYMBOL) != null) {
                AppLogger.w(
                    "Player:MPV",
                    "System vulkan-1.dll is missing or older than Vulkan 1.1; preloaded fallback loader: ${candidate.absolutePath}",
                )
                detectedMissingVulkan11 = false
                return true
            }
            runCatching { Kernel32.INSTANCE.FreeLibrary(loaded) }
        }
        AppLogger.e(
            "Player:MPV",
            "System vulkan-1.dll is missing or older than Vulkan 1.1 (lacks $VULKAN_11_SYMBOL) and no fallback loader was found.",
        )
        return false
    }

    override fun diagnoseMpvLoadError(rawError: String?): String? {
        if (!detectedMissingVulkan11) return null
        return buildString {
            append("Windows Vulkan loader (vulkan-1.dll) is missing or older than Vulkan 1.1 ")
            append("(missing $VULKAN_11_SYMBOL required by libmpv-2.dll). ")
            append("Install the Vulkan Runtime from $VULKAN_RUNTIME_URL or update your GPU drivers.")
            if (!rawError.isNullOrBlank()) {
                append(" [").append(rawError).append(']')
            }
        }
    }

    override fun loadNativeLibraries() {
        try {
            val resourcesDir = System.getProperty("compose.application.resources.dir")
            val webviewDll = resourcesDir?.let { File(it, "jni/WebView2Loader.dll") }
            val playerDll = resourcesDir?.let { File(it, "jni/player_bridge.dll") }

            if (webviewDll?.exists() == true && playerDll?.exists() == true) {
                System.load(webviewDll.absolutePath)
                System.load(playerDll.absolutePath)
            } else {
                System.loadLibrary("WebView2Loader")
                System.loadLibrary("player_bridge")
            }
            AppLogger.i("Successfully loaded player_bridge native library")
        } catch (e: Throwable) {
            AppLogger.e("Failed to load player_bridge native library: ${e.message}")
        }
    }

    override fun hidePlaybackWindow(windowHandle: Long) {
        if (windowHandle == 0L) return
        // The native container can be detached from the AWT canvas in fullscreen.
        val flags = WinUser.SWP_HIDEWINDOW or WinUser.SWP_ASYNCWINDOWPOS or WinUser.SWP_NOACTIVATE or
            WinUser.SWP_NOMOVE or WinUser.SWP_NOSIZE or WinUser.SWP_NOZORDER
        User32.INSTANCE.SetWindowPos(HWND(Pointer(windowHandle)), null, 0, 0, 0, 0, flags)
    }

    override fun createTrickplaySurface(): TrickplayRenderSurface {
        val hwnd = try {
            User32.INSTANCE.CreateWindowEx(
                0,
                "STATIC",
                "cs3_trickplay_headless",
                WinUser.WS_POPUP,
                -32000,
                -32000,
                160,
                90,
                null,
                null,
                null,
                null,
            )
        } catch (e: Throwable) {
            AppLogger.w("WindowsPlayerNativeHost", "Headless HWND creation fallback: ${e.message}")
            null
        }
        return WindowsTrickplaySurface(hwnd)
    }

    private class WindowsTrickplaySurface(
        private var hwnd: HWND?,
    ) : TrickplayRenderSurface {
        override fun configureMpv(setOption: (key: String, value: String) -> Unit) {
            val handle = hwnd
            if (handle != null) {
                val widVal = Pointer.nativeValue(handle.pointer)
                setOption("wid", widVal.toString())
                setOption("vo", "gpu")
                setOption("gpu-api", "d3d11")
            } else {
                setOption("vo", "gpu")
                setOption("force-window", "no")
            }
        }

        override fun close() {
            val handle = hwnd ?: return
            hwnd = null
            runCatching { User32.INSTANCE.DestroyWindow(handle) }
        }
    }
}
