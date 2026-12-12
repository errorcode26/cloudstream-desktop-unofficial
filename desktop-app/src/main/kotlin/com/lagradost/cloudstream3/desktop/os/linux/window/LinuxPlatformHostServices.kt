package com.lagradost.cloudstream3.desktop.os.linux.window

import com.lagradost.cloudstream3.desktop.platform.BrowserCandidate
import com.lagradost.cloudstream3.desktop.platform.PlatformHostServices
import com.lagradost.common.logging.AppLogger
import java.awt.Desktop
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

internal object LinuxPlatformHostServices : PlatformHostServices {
    override fun copyToClipboardFallback(text: String): Boolean {
        val commands = buildList {
            if (!System.getenv("WAYLAND_DISPLAY").isNullOrBlank()) {
                add(arrayOf("wl-copy"))
            }
            add(arrayOf("xclip", "-selection", "clipboard"))
            add(arrayOf("xsel", "--clipboard", "--input"))
        }
        for (cmd in commands) {
            try {
                val proc = ProcessBuilder(*cmd).start()
                proc.outputStream.use { out ->
                    out.write(text.toByteArray(StandardCharsets.UTF_8))
                }
                if (proc.waitFor(2, TimeUnit.SECONDS) && proc.exitValue() == 0) {
                    return true
                }
                proc.destroyForcibly()
            } catch (_: Throwable) {
            }
        }
        return false
    }

    override fun openExternalUrlFallback(url: String) {
        Runtime.getRuntime().exec(arrayOf("xdg-open", url))
    }

    override fun chromiumBrowserCandidates(): List<BrowserCandidate> = listOf(
        BrowserCandidate("chrome", File("/usr/bin/google-chrome-stable")),
        BrowserCandidate("chrome", File("/usr/bin/google-chrome")),
        BrowserCandidate("chromium", File("/usr/bin/chromium")),
        BrowserCandidate("chromium", File("/usr/bin/chromium-browser")),
        BrowserCandidate("msedge", File("/usr/bin/microsoft-edge-stable")),
        BrowserCandidate("msedge", File("/usr/bin/microsoft-edge")),
        BrowserCandidate("brave", File("/usr/bin/brave-browser")),
    )

    override fun revealFileInFileManager(file: File) {
        try {
            if (!file.exists()) return
            val dir = file.parentFile ?: file
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
                Desktop.getDesktop().open(dir)
            } else {
                Runtime.getRuntime().exec(arrayOf("xdg-open", dir.absolutePath))
            }
        } catch (e: Exception) {
            runCatching { Runtime.getRuntime().exec(arrayOf("xdg-open", (file.parentFile ?: file).absolutePath)) }
                .onFailure { AppLogger.e("LinuxPlatformHostServices", "Failed to reveal file: ${file.name}", e) }
        }
    }

    override fun launchInstaller(file: File): Boolean = try {
        if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
            Desktop.getDesktop().open(file)
            true
        } else {
            Runtime.getRuntime().exec(arrayOf("xdg-open", file.absolutePath))
            true
        }
    } catch (e: Exception) {
        AppLogger.e("LinuxPlatformHostServices", "Failed to launch update package: ${file.name}", e)
        false
    }
}
