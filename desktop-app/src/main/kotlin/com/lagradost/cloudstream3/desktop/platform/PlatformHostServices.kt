package com.lagradost.cloudstream3.desktop.platform

import com.lagradost.common.logging.AppLogger
import com.lagradost.common.platform.PlatformPaths
import java.awt.Desktop
import java.io.File

data class BrowserCandidate(val family: String, val executable: File)

interface PlatformHostServices {
    fun copyToClipboardFallback(text: String): Boolean
    fun openExternalUrlFallback(url: String)
    fun chromiumBrowserCandidates(): List<BrowserCandidate>
    fun revealFileInFileManager(file: File)
    fun launchInstaller(file: File): Boolean
}

internal object UnixPlatformHostServices : PlatformHostServices {
    override fun copyToClipboardFallback(text: String): Boolean = false

    override fun openExternalUrlFallback(url: String) {
        val cmd = when (PlatformPaths.currentOS) {
            PlatformPaths.OS.MACOS -> arrayOf("open", url)
            else -> arrayOf("xdg-open", url)
        }
        Runtime.getRuntime().exec(cmd)
    }

    override fun chromiumBrowserCandidates(): List<BrowserCandidate> = when (PlatformPaths.currentOS) {
        PlatformPaths.OS.MACOS -> listOf(
            BrowserCandidate("msedge", File("/Applications/Microsoft Edge.app/Contents/MacOS/Microsoft Edge")),
            BrowserCandidate("chrome", File("/Applications/Google Chrome.app/Contents/MacOS/Google Chrome")),
        )
        else -> listOf(
            BrowserCandidate("msedge", File("/usr/bin/microsoft-edge-stable")),
            BrowserCandidate("msedge", File("/usr/bin/microsoft-edge")),
            BrowserCandidate("chrome", File("/usr/bin/google-chrome-stable")),
            BrowserCandidate("chrome", File("/usr/bin/google-chrome")),
        )
    }

    override fun revealFileInFileManager(file: File) {
        try {
            if (!file.exists()) return
            if (PlatformPaths.currentOS == PlatformPaths.OS.MACOS) {
                Runtime.getRuntime().exec(arrayOf("open", "-R", file.absolutePath))
            } else {
                Desktop.getDesktop().open(file.parentFile ?: file)
            }
        } catch (e: Exception) {
            runCatching { Desktop.getDesktop().open(file.parentFile ?: file) }
                .onFailure { AppLogger.e("UnixPlatformHostServices", "Failed to reveal file: ${file.name}", it) }
        }
    }

    override fun launchInstaller(file: File): Boolean = try {
        if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
            Desktop.getDesktop().open(file)
            true
        } else {
            val cmd = if (PlatformPaths.currentOS == PlatformPaths.OS.MACOS) {
                arrayOf("open", file.absolutePath)
            } else {
                arrayOf("xdg-open", file.absolutePath)
            }
            Runtime.getRuntime().exec(cmd)
            true
        }
    } catch (e: Exception) {
        AppLogger.e("UnixPlatformHostServices", "Failed to launch update package: ${file.name}", e)
        false
    }
}

object DesktopPlatformHost {
    @Volatile
    var services: PlatformHostServices =
        PlatformBackendRegistry.activeProvider?.createHostServices() ?: UnixPlatformHostServices
}
