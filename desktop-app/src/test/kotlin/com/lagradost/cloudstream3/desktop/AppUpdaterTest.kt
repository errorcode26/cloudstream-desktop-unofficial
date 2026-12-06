package com.lagradost.cloudstream3.desktop

import com.lagradost.cloudstream3.desktop.updates.GitHubApiRelease
import com.lagradost.cloudstream3.desktop.updates.GitHubAsset
import com.lagradost.cloudstream3.desktop.updates.UnifiedUpdateManager
import com.lagradost.common.platform.PlatformPaths
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

/**
 * Tests for the version comparison logic in AppUpdater.
 * This is critical — a bug here means users never get notified of updates,
 * or get a false update notification on every launch.
 *
 * Uses reflection to access the private compareVersions() method.
 */
class AppUpdaterTest {

    // Testing compareVersions directly now that it's internal.

    @Test
    fun `newer remote version is detected correctly`() {
        assert(AppUpdater.compareVersions("0.1.3", "0.1.2") > 0) { "0.1.3 should be newer than 0.1.2" }
        assert(AppUpdater.compareVersions("1.0.0", "0.9.9") > 0) { "1.0.0 should be newer than 0.9.9" }
        assert(AppUpdater.compareVersions("0.2.0", "0.1.9") > 0) { "0.2.0 should be newer than 0.1.9" }
    }

    @Test
    fun `same version returns zero`() {
        assertEquals(0, AppUpdater.compareVersions("0.1.2", "0.1.2"))
        assertEquals(0, AppUpdater.compareVersions("1.0.0", "1.0.0"))
    }

    @Test
    fun `older remote version returns negative`() {
        assert(AppUpdater.compareVersions("0.1.1", "0.1.2") < 0) { "0.1.1 should be older than 0.1.2" }
        assert(AppUpdater.compareVersions("0.0.9", "1.0.0") < 0) { "0.0.9 should be older than 1.0.0" }
    }

    @Test
    fun `version with extra patch segment handled correctly`() {
        // e.g. "0.1.2.1" vs "0.1.2"
        assert(AppUpdater.compareVersions("0.1.2.1", "0.1.2") > 0)
        assert(AppUpdater.compareVersions("0.1.2", "0.1.2.1") < 0)
    }

    @Test
    fun `malformed version segment treated as zero`() {
        // Should not throw — gracefully treat non-numeric as 0
        assertEquals(0, AppUpdater.compareVersions("0.1.2", "0.1.2"))
        assert(AppUpdater.compareVersions("1.0.0", "0.x.y") > 0)
    }

    @Test
    fun `pre-release versions sort lower than stable releases and respect stage precedence`() {
        assert(AppConfig.compareSemVer("0.1.5", "0.1.5-alpha") > 0)
        assert(AppConfig.compareSemVer("0.1.5-alpha", "0.1.5") < 0)
        assert(AppConfig.compareSemVer("0.1.5-pre-alpha", "0.1.5-alpha") < 0)
        assert(AppConfig.compareSemVer("0.1.5-alpha", "0.1.5-beta") < 0)
        assert(AppConfig.compareSemVer("0.1.5-beta", "0.1.5-rc") < 0)
        assert(AppConfig.compareSemVer("0.1.5-rc.1", "0.1.5") < 0)
        assert(AppConfig.compareSemVer("0.1.5-alpha.2", "0.1.5-alpha.10") < 0)
        assert(AppConfig.compareSemVer("0.1.5-rc1", "0.1.5-rc2") < 0)
        assert(AppConfig.compareSemVer("0.1.6-pre-alpha", "0.1.5") > 0)
        assertEquals(0, AppConfig.compareSemVer("v0.1.5-alpha", "0.1.5-alpha"))
    }

    @Test
    fun `releaseChannel derives dynamic channel labels from version string`() {
        assertEquals(ReleaseChannel.DEV, AppConfig.releaseChannel("0.0.0-dev"))
        assertEquals(ReleaseChannel.PRE_ALPHA, AppConfig.releaseChannel("0.1.5-pre-alpha"))
        assertEquals(ReleaseChannel.ALPHA, AppConfig.releaseChannel("0.1.5-alpha"))
        assertEquals(ReleaseChannel.ALPHA, AppConfig.releaseChannel("0.2.5"))
        assertEquals(ReleaseChannel.BETA, AppConfig.releaseChannel("1.0.0-beta.1"))
        assertEquals(ReleaseChannel.RC, AppConfig.releaseChannel("1.0.0-rc.2"))
        assertEquals(ReleaseChannel.STABLE, AppConfig.releaseChannel("1.0.0"))
        assertEquals(ReleaseChannel.STABLE, AppConfig.releaseChannel("v1.2.3"))
    }

    @Test
    fun `parseSha256 parses standard checksum format`() {
        val dummyChecksums = """
            # Checksums for Release v0.2.2
            e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855  CloudStream-Setup-v0.2.2.exe
            ca978112ca1bbdcafac231b39a23dc4da786eff8147c4e72b9807785afee48bb *CloudStream-Portable-v0.2.2.zip
        """.trimIndent()

        val exeHash = com.lagradost.cloudstream3.desktop.updates.UnifiedUpdateManager.parseSha256(
            dummyChecksums,
            "CloudStream-Setup-v0.2.2.exe"
        )
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", exeHash)

        val zipHash = com.lagradost.cloudstream3.desktop.updates.UnifiedUpdateManager.parseSha256(
            dummyChecksums,
            "CloudStream-Portable-v0.2.2.zip"
        )
        assertEquals("ca978112ca1bbdcafac231b39a23dc4da786eff8147c4e72b9807785afee48bb", zipHash)
    }

    @Test
    fun `computeSha256 produces valid SHA-256 hash for file`() {
        val tempFile = java.io.File.createTempFile("test_sha", ".txt")
        try {
            tempFile.writeText("hello world")
            val hash = UnifiedUpdateManager.computeSha256(tempFile)
            assertEquals("b94d27b9934d3e08a52e52d7da7dabfac484efe37a5380ee9088f7ace2efcde9", hash)
        } finally {
            tempFile.delete()
        }
    }

    @Test
    fun `resolveInstallerAsset matches versioned x64 setup exe portable zip and msi`() {
        val release = GitHubApiRelease(
            tag_name = "v0.2.5",
            name = "v0.2.5",
            body = null,
            html_url = "https://github.com/example/repo/releases/tag/v0.2.5",
            published_at = "2026-11-29T00:00:00Z",
            assets = listOf(
                GitHubAsset("checksums.txt", "https://example.com/checksums.txt"),
                GitHubAsset("CloudStream-Desktop-0.2.5.msi", "https://example.com/CloudStream-Desktop-0.2.5.msi"),
                GitHubAsset("CloudStream-Portable-0.2.5-windows-x64.zip", "https://example.com/CloudStream-Portable-0.2.5-windows-x64.zip"),
                GitHubAsset("CloudStream-Setup-0.2.5-windows-x64.exe", "https://example.com/CloudStream-Setup-0.2.5-windows-x64.exe"),
            ),
        )

        assertEquals(
            "CloudStream-Setup-0.2.5-windows-x64.exe",
            UnifiedUpdateManager.resolveInstallerAsset(release, PlatformPaths.Flavor.INNO_SETUP)?.name,
        )
        assertEquals(
            "CloudStream-Portable-0.2.5-windows-x64.zip",
            UnifiedUpdateManager.resolveInstallerAsset(release, PlatformPaths.Flavor.PORTABLE)?.name,
        )
        assertEquals(
            "CloudStream-Desktop-0.2.5.msi",
            UnifiedUpdateManager.resolveInstallerAsset(release, PlatformPaths.Flavor.MSI)?.name,
        )
    }

    @Test
    fun `extractVersionFromInstallerFileName and parseSha256 handle versioned x64 setup filename`() {
        assertEquals(
            "0.2.5",
            UnifiedUpdateManager.extractVersionFromInstallerFileName("CloudStream-Setup-0.2.5-windows-x64.exe"),
        )
        assertEquals(
            "0.2.5",
            UnifiedUpdateManager.extractVersionFromInstallerFileName("CloudStream-Setup-0.2.5-x64.exe"),
        )
        assertEquals(
            "0.2.5",
            UnifiedUpdateManager.extractVersionFromInstallerFileName("CloudStream-Portable-0.2.5-windows-x64.zip"),
        )
        assertEquals(
            "0.2.5",
            UnifiedUpdateManager.extractVersionFromInstallerFileName("CloudStream-Desktop-0.2.5.msi"),
        )

        val checksums = """
            aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa  CloudStream-Desktop-0.2.5.msi
            bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb  CloudStream-Portable-0.2.5-windows-x64.zip
            cccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccc  CloudStream-Setup-0.2.5-windows-x64.exe
        """.trimIndent()
        assertEquals(
            "cccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccc",
            UnifiedUpdateManager.parseSha256(checksums, "CloudStream-Setup-0.2.5-windows-x64.exe"),
        )
    }
}
