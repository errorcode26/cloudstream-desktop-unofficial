package com.lagradost.cloudstream3.desktop.os.windows.window

import com.lagradost.cloudstream3.desktop.platform.BrowserCandidate
import com.lagradost.cloudstream3.desktop.platform.PlatformHostServices
import com.lagradost.common.logging.AppLogger
import java.awt.Desktop
import java.io.File
import java.nio.charset.StandardCharsets

internal object WindowsPlatformHostServices : PlatformHostServices {
    override fun copyToClipboardFallback(text: String): Boolean = try {
        val proc = ProcessBuilder("clip.exe").start()
        proc.outputStream.use { out ->
            out.write(text.toByteArray(StandardCharsets.UTF_16LE))
        }
        proc.waitFor() == 0
    } catch (e: Throwable) {
        AppLogger.e("WindowsPlatformHostServices", "Failed to copy to clipboard via clip.exe: ${e.message}")
        false
    }

    override fun openExternalUrlFallback(url: String) {
        Runtime.getRuntime().exec(arrayOf("rundll32", "url.dll,FileProtocolHandler", url))
    }

    override fun chromiumBrowserCandidates(): List<BrowserCandidate> {
        val progFiles = System.getenv("ProgramFiles") ?: "C:\\Program Files"
        val progFiles86 = System.getenv("ProgramFiles(x86)") ?: "C:\\Program Files (x86)"
        val localAppData = System.getenv("LOCALAPPDATA") ?: "C:\\Users\\Default\\AppData\\Local"
        return listOf(
            BrowserCandidate("msedge", File("$progFiles86\\Microsoft\\Edge\\Application\\msedge.exe")),
            BrowserCandidate("msedge", File("$progFiles\\Microsoft\\Edge\\Application\\msedge.exe")),
            BrowserCandidate("chrome", File("$progFiles\\Google\\Chrome\\Application\\chrome.exe")),
            BrowserCandidate("chrome", File("$progFiles86\\Google\\Chrome\\Application\\chrome.exe")),
            BrowserCandidate("chrome", File("$localAppData\\Google\\Chrome\\Application\\chrome.exe")),
        )
    }

    override fun revealFileInFileManager(file: File) {
        try {
            if (file.exists()) {
                Runtime.getRuntime().exec(arrayOf("explorer.exe", "/select,", file.absolutePath))
            }
        } catch (e: Exception) {
            try {
                Desktop.getDesktop().open(file.parentFile ?: file)
            } catch (err: Exception) {
                AppLogger.e("WindowsPlatformHostServices", "Failed to reveal file in explorer: ${file.name}", err)
            }
        }
    }

    override fun launchInstaller(file: File): Boolean {
        try {
            if (file.name.endsWith(".msi", ignoreCase = true)) {
                try {
                    ProcessBuilder("msiexec.exe", "/i", file.absolutePath).start()
                } catch (e: Exception) {
                    AppLogger.e("msiexec primary launch failed, falling back to desktop open", e)
                    Desktop.getDesktop().open(file)
                }
            } else if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
                Desktop.getDesktop().open(file)
            } else {
                ProcessBuilder(
                    "powershell.exe",
                    "-NoProfile",
                    "-WindowStyle",
                    "Hidden",
                    "-Command",
                    "Start-Process",
                    "\"${file.absolutePath}\"",
                    "-Verb",
                    "RunAs",
                ).start()
            }
            return true
        } catch (e: Exception) {
            AppLogger.e("WindowsPlatformHostServices", "Primary installer launch failed, trying cmd start fallback", e)
            return try {
                ProcessBuilder("cmd.exe", "/c", "start", "\"\"", "\"${file.absolutePath}\"").start()
                true
            } catch (e2: Exception) {
                AppLogger.e("WindowsPlatformHostServices", "Installer cmd start fallback failed", e2)
                false
            }
        }
    }
}
