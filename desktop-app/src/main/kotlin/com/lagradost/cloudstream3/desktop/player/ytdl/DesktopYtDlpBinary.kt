package com.lagradost.cloudstream3.desktop.player.ytdl

import com.lagradost.cloudstream3.desktop.download.AppDownloadManager
import com.lagradost.cloudstream3.desktop.updates.UnifiedUpdateManager
import com.lagradost.common.logging.AppLogger
import com.lagradost.common.platform.PlatformPaths
import kotlinx.coroutines.Job
import java.io.File
import java.util.Locale

class DesktopYtDlpBinary {

    fun getBinaryFile(): File {
        val binDir = File(PlatformPaths.appDataDir, "ytdl/bin")
        val exeName = when (PlatformPaths.currentOS) {
            PlatformPaths.OS.WINDOWS -> "yt-dlp.exe"
            else -> "yt-dlp"
        }
        return File(binDir, exeName)
    }

    fun isInstalled(): Boolean {
        val file = getBinaryFile()
        return file.exists() && file.length() > 5_000_000L
    }

    fun getFileSizeMB(): Float {
        val file = getBinaryFile()
        return if (file.exists()) file.length().toFloat() / (1024f * 1024f) else 0f
    }

    fun deleteBinary(): Boolean {
        val file = getBinaryFile()
        return if (file.exists()) file.delete() else false
    }

    fun downloadWithManager(onComplete: ((File) -> Unit)? = null): Job {
        val target = getBinaryFile()
        val assetName = getExpectedAssetName()
        var resolvedTag: String? = null
        return AppDownloadManager.startDownload(
            id = "ytdl",
            title = "yt-dlp Stream Resolver",
            url = getReleaseDownloadUrl(),
            targetFile = target,
            resolveSource = {
                val source = UnifiedUpdateManager.resolveCompanionBinaryDownload(
                    repoSlug = "yt-dlp/yt-dlp",
                    expectedAssetName = assetName,
                    requireChecksum = true,
                )
                resolvedTag = source.tag
                AppDownloadManager.ResolvedDownload(
                    url = source.downloadUrl,
                    verifyTempFile = { tempFile ->
                        val expected = source.expectedSha256
                            ?: throw SecurityException("yt-dlp SHA-256 checksum missing for $assetName")
                        UnifiedUpdateManager.verifyFileSha256OrThrow(tempFile, expected, "yt-dlp")
                    },
                )
            },
            onComplete = { file ->
                file.setExecutable(true)
                val releaseTag = resolvedTag
                    ?: UnifiedUpdateManager.availableUpdates.value.firstOrNull { it.id == "ytdl" }?.newVersion
                    ?: UnifiedUpdateManager.DEFAULT_YTDL_VERSION
                UnifiedUpdateManager.setYtDlpInstalledVersion(releaseTag)
                AppLogger.i("DesktopYtDlpBinary", "yt-dlp installed successfully: version=$releaseTag, size=${file.length()} bytes")
                onComplete?.invoke(file)
            },
        )
    }

    internal fun getExpectedAssetName(): String {
        return when (PlatformPaths.currentOS) {
            PlatformPaths.OS.WINDOWS -> "yt-dlp.exe"
            PlatformPaths.OS.MACOS -> "yt-dlp_macos"
            PlatformPaths.OS.LINUX -> "yt-dlp_linux"
            else -> "yt-dlp.exe"
        }
    }

    private fun getReleaseDownloadUrl(): String =
        "https://github.com/yt-dlp/yt-dlp/releases/latest/download/${getExpectedAssetName()}"

    companion object {
        fun isYouTubeUrl(url: String?): Boolean {
            if (url.isNullOrBlank()) return false
            val lower = url.lowercase(Locale.ROOT)
            return lower.contains("youtube.com/watch") ||
                lower.contains("youtu.be/") ||
                lower.contains("youtube.com/embed") ||
                lower.contains("youtube.com/v/") ||
                lower.contains("youtube.com/live/") ||
                lower.contains("youtube.com/shorts/")
        }
    }
}
