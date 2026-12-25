package com.lagradost.cloudstream3.desktop.updates

import com.lagradost.cloudstream3.desktop.AppConfig
import com.lagradost.cloudstream3.desktop.player.ytdl.DesktopYtDlpBinary
import com.lagradost.cloudstream3.desktop.torrent.DesktopTorrServerBinary
import com.lagradost.common.storage.DesktopDataStore
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Files

class UnifiedUpdateManagerE2ETest {

    private lateinit var tempDir: File
    private var prevDataDir: String? = null

    @BeforeEach
    fun setup() {
        prevDataDir = System.getProperty("cloudstream.data.dir")
        tempDir = Files.createTempDirectory("cs_updates_test_").toFile()
        System.setProperty("cloudstream.data.dir", tempDir.absolutePath)
        DesktopDataStore.resetForTesting()
        DesktopDataStore.init()
        UnifiedUpdateManager.resetForTesting()
    }

    @AfterEach
    fun teardown() {
        UnifiedUpdateManager.resetForTesting()
        DesktopDataStore.resetForTesting()
        if (prevDataDir != null) {
            System.setProperty("cloudstream.data.dir", prevDataDir)
        } else {
            System.clearProperty("cloudstream.data.dir")
        }
        tempDir.deleteRecursively()
    }

    @Test
    fun `checkAppUpdate checkTorrServerUpdate checkYtDlpUpdate and history query MockWebServer`() = runBlocking {
        val samplePayload = "installer-binary-content".toByteArray()
        val digestHex = UnifiedUpdateManager.computeSha256(
            File(tempDir, "temp-asset.exe").apply { writeBytes(samplePayload) },
        )

        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val p = request.path ?: ""
                return when {
                    p.startsWith("/repos/${AppConfig.GITHUB_REPO}/releases") -> MockResponse().setResponseCode(200).setBody(
                        """
                        [
                          {
                            "tag_name": "v99.1.0",
                            "name": "v99.1.0 Release",
                            "body": "Bug fixes",
                            "html_url": "https://github.com/${AppConfig.GITHUB_REPO}/releases/tag/v99.1.0",
                            "published_at": "2026-01-01T00:00:00Z",
                            "prerelease": false,
                            "draft": false,
                            "assets": [
                              {
                                "name": "CloudStreamDesktop-Setup-99.1.0.exe",
                                "browser_download_url": "${server.url("/dl/CloudStreamDesktop-Setup-99.1.0.exe")}",
                                "size": ${samplePayload.size}
                              },
                              {
                                "name": "CloudStreamDesktop-Setup-99.1.0.exe.sha256",
                                "browser_download_url": "${server.url("/dl/checksums.txt")}",
                                "size": 120
                              }
                            ]
                          }
                        ]
                        """.trimIndent(),
                    )
                    p == "/dl/checksums.txt" -> MockResponse().setResponseCode(200).setBody(
                        "$digestHex  CloudStreamDesktop-Setup-99.1.0.exe\n",
                    )
                    p.startsWith("/repos/YouROK/TorrServer/releases/latest") -> MockResponse().setResponseCode(200).setBody(
                        """
                        {
                          "tag_name": "MatriX.999.0",
                          "name": "MatriX.999.0",
                          "body": "Notes",
                          "html_url": "https://example.invalid/torr",
                          "published_at": "2026-01-02T00:00:00Z",
                          "assets": []
                        }
                        """.trimIndent(),
                    )
                    p.startsWith("/repos/yt-dlp/yt-dlp/releases/latest") -> MockResponse().setResponseCode(200).setBody(
                        """
                        {
                          "tag_name": "2099.01.01",
                          "name": "2099.01.01",
                          "body": "Extractor update",
                          "html_url": "https://example.invalid/ytdlp",
                          "published_at": "2026-01-03T00:00:00Z",
                          "assets": []
                        }
                        """.trimIndent(),
                    )
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        try {
            UnifiedUpdateManager.githubApiBaseUrl = server.url("/").toString().trimEnd('/')
            UnifiedUpdateManager.appVersionOverride = "1.0.0"

            val appUpdate = UnifiedUpdateManager.checkAppUpdate(force = true)
            assertNotNull(appUpdate)
            assertEquals("v99.1.0", appUpdate!!.newVersion)
            assertEquals(digestHex, appUpdate.expectedSha256)
            assertEquals("CloudStreamDesktop-Setup-99.1.0.exe", appUpdate.assetName)

            UnifiedUpdateManager.ignoreUpdate(appUpdate)
            assertTrue(UnifiedUpdateManager.isUpdateIgnored(appUpdate))
            assertNull(UnifiedUpdateManager.checkAppUpdate(force = false))
            assertNotNull(UnifiedUpdateManager.checkAppUpdate(force = true))

            val torrUpdate = UnifiedUpdateManager.checkTorrServerUpdate(force = true)
            assertNotNull(torrUpdate)
            assertEquals("MatriX.999.0", torrUpdate!!.newVersion)

            val ytdlpUpdate = UnifiedUpdateManager.checkYtDlpUpdate(force = true)
            assertNotNull(ytdlpUpdate)
            assertEquals("2099.01.01", ytdlpUpdate!!.newVersion)

            val history = UnifiedUpdateManager.fetchReleaseHistory(force = true)
            assertEquals(1, history.size)
            assertEquals("v99.1.0", history.first().tag_name)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `checksum parser version comparison downloaded verification and installer cleanup work`() {
        val sample = """
            deadbeefdeadbeefdeadbeefdeadbeefdeadbeefdeadbeefdeadbeefdeadbeef  other.zip
            aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa *CloudStream-99.1.0.msi
        """.trimIndent()
        assertEquals(
            "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
            UnifiedUpdateManager.parseSha256(sample, "CloudStream-99.1.0.msi"),
        )
        assertNull(UnifiedUpdateManager.parseSha256(sample, "missing.exe"))

        assertTrue(UnifiedUpdateManager.compareSemVer("2.0.0", "1.9.9") > 0)
        assertEquals(0, UnifiedUpdateManager.compareSemVer("1.2.3", "1.2.3"))
        assertTrue(UnifiedUpdateManager.compareTorrVersions("MatriX.145.0", "MatriX.144.1") > 0)

        val updatesDir = File(tempDir, "cleanup-test").apply { mkdirs() }
        val oldInstaller = File(updatesDir, "CloudStream-Setup-v1.0.0.exe").apply { writeText("old") }
        val newerInstaller = File(updatesDir, "CloudStream-Setup-v2.0.0.exe").apply { writeText("new") }
        UnifiedUpdateManager.cleanCompletedInstallers(targetDirectory = updatesDir, currentVersion = "1.5.0")
        assertFalse(oldInstaller.exists())
        assertTrue(newerInstaller.exists())
    }

    @Test
    fun `yt-dlp download requires valid SHA2-256SUMS and TorrServer verifies asset digest`() = runBlocking {
        val validPayload = ByteArray(6_000_000) { (it % 127).toByte() }
        val validSha = UnifiedUpdateManager.computeSha256(
            File(tempDir, "payload-ref.bin").apply { writeBytes(validPayload) },
        )
        val wrongSha = "f".repeat(64)

        val ytdlpHelper = DesktopYtDlpBinary()
        val ytdlpAssetName = ytdlpHelper.getExpectedAssetName()
        val torrHelper = DesktopTorrServerBinary()
        val torrAssetName = torrHelper.getExpectedAssetName()

        var ytdlpSumsBody = "$validSha  $ytdlpAssetName\n"
        var torrDigest = "sha256:$validSha"

        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when (request.path) {
                    "/repos/yt-dlp/yt-dlp/releases/latest" -> MockResponse().setResponseCode(200).setBody(
                        """
                        {
                          "tag_name": "2099.02.02",
                          "name": "2099.02.02",
                          "body": "Release",
                          "html_url": "https://example.invalid/ytdlp",
                          "published_at": "2026-01-01T00:00:00Z",
                          "assets": [
                            { "name": "$ytdlpAssetName", "browser_download_url": "${server.url("/dl/$ytdlpAssetName")}" },
                            { "name": "SHA2-256SUMS", "browser_download_url": "${server.url("/dl/SHA2-256SUMS")}" }
                          ]
                        }
                        """.trimIndent(),
                    )
                    "/dl/SHA2-256SUMS" -> MockResponse().setResponseCode(200).setBody(ytdlpSumsBody)
                    "/dl/$ytdlpAssetName", "/dl/$torrAssetName" -> MockResponse().setResponseCode(200).setBody(okio.Buffer().write(validPayload))
                    "/repos/YouROK/TorrServer/releases/latest" -> MockResponse().setResponseCode(200).setBody(
                        """
                        {
                          "tag_name": "MatriX.999.1",
                          "name": "MatriX.999.1",
                          "body": "Torr Release",
                          "html_url": "https://example.invalid/torr",
                          "published_at": "2026-01-01T00:00:00Z",
                          "assets": [
                            {
                              "name": "$torrAssetName",
                              "browser_download_url": "${server.url("/dl/$torrAssetName")}",
                              "digest": "$torrDigest"
                            }
                          ]
                        }
                        """.trimIndent(),
                    )
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        try {
            UnifiedUpdateManager.githubApiBaseUrl = server.url("/").toString().trimEnd('/')

            // 1. Tampered/mismatched SHA2-256SUMS must fail closed and preserve existing yt-dlp binary
            ytdlpSumsBody = "$wrongSha  $ytdlpAssetName\n"
            val ytdlpFile = ytdlpHelper.getBinaryFile().apply {
                parentFile?.mkdirs()
                writeText("previous-ytdlp")
            }
            var ytdlpCompleted = false
            ytdlpHelper.downloadWithManager { ytdlpCompleted = true }.join()
            assertFalse(ytdlpCompleted, "Tampered yt-dlp must be rejected")
            assertEquals("previous-ytdlp", ytdlpFile.readText())

            // 2. Matching SHA2-256SUMS must install verified binary and record exact release tag
            ytdlpSumsBody = "$validSha  $ytdlpAssetName\n"
            ytdlpHelper.downloadWithManager { ytdlpCompleted = true }.join()
            assertTrue(ytdlpCompleted, "Verified yt-dlp download should succeed")
            assertEquals(validPayload.size.toLong(), ytdlpFile.length())
            assertEquals("2099.02.02", UnifiedUpdateManager.getYtDlpInstalledVersion())

            // 3. Mismatched GitHub asset digest must fail closed and preserve existing TorrServer binary
            torrDigest = "sha256:$wrongSha"
            val torrFile = torrHelper.getBinaryFile().apply {
                parentFile?.mkdirs()
                writeText("previous-torr")
            }
            var torrCompleted = false
            torrHelper.downloadWithManager { torrCompleted = true }.join()
            assertFalse(torrCompleted, "Tampered TorrServer must be rejected")
            assertEquals("previous-torr", torrFile.readText())

            // 4. Matching GitHub asset digest must install verified binary and record exact release tag
            torrDigest = "sha256:$validSha"
            torrHelper.downloadWithManager { torrCompleted = true }.join()
            assertTrue(torrCompleted, "Verified TorrServer download should succeed")
            assertEquals(validPayload.size.toLong(), torrFile.length())
            assertEquals("MatriX.999.1", UnifiedUpdateManager.getTorrServerInstalledVersion())
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `TorrServer download fails closed when release has no SHA-256 checksum`() = runBlocking {
        val torrHelper = DesktopTorrServerBinary()
        val torrAssetName = torrHelper.getExpectedAssetName()
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when (request.path) {
                    "/repos/YouROK/TorrServer/releases/latest" -> MockResponse().setResponseCode(200).setBody(
                        """
                        {
                          "tag_name": "MatriX.999.2",
                          "name": "MatriX.999.2",
                          "body": "Torr Release",
                          "html_url": "https://example.invalid/torr",
                          "published_at": "2026-01-01T00:00:00Z",
                          "assets": [
                            {
                              "name": "$torrAssetName",
                              "browser_download_url": "${server.url("/dl/$torrAssetName")}"
                            }
                          ]
                        }
                        """.trimIndent(),
                    )
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        try {
            UnifiedUpdateManager.githubApiBaseUrl = server.url("/").toString().trimEnd('/')
            val torrFile = torrHelper.getBinaryFile().apply {
                parentFile?.mkdirs()
                writeText("previous-torr")
            }
            var completed = false
            torrHelper.downloadWithManager { completed = true }.join()
            assertFalse(completed, "TorrServer release without checksum must be rejected")
            assertEquals("previous-torr", torrFile.readText())
            val task = com.lagradost.cloudstream3.desktop.download.AppDownloadManager.getTask("torrserver")
            assertNotNull(task)
            assertTrue(
                task!!.errorMessage?.contains("checksum", ignoreCase = true) == true,
                "Expected missing checksum error, got: ${task.errorMessage}",
            )
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `fetchReleaseHistory handles nullable fields, 304 ETag cache, and 403 rate limit Atom fallback`() = runBlocking {
        var mode = "nullable_ok"
        var lastIfNoneMatch: String? = null
        var lastUserAgent: String? = null

        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val p = request.path ?: ""
                if (p.startsWith("/repos/${AppConfig.GITHUB_REPO}/releases")) {
                    lastIfNoneMatch = request.getHeader("If-None-Match")
                    lastUserAgent = request.getHeader("User-Agent")
                    return when (mode) {
                        "nullable_ok" -> MockResponse()
                            .setResponseCode(200)
                            .addHeader("ETag", "\"etag-v1\"")
                            .setBody(
                                """
                                [
                                  {
                                    "tag_name": "v1.2.3",
                                    "name": null,
                                    "body": "Release body",
                                    "html_url": "https://example.invalid/releases/tag/v1.2.3",
                                    "published_at": null,
                                    "draft": false,
                                    "assets": []
                                  }
                                ]
                                """.trimIndent(),
                            )
                        "not_modified" -> if (lastIfNoneMatch == "\"etag-v1\"") {
                            MockResponse().setResponseCode(304)
                        } else {
                            MockResponse().setResponseCode(500)
                        }
                        "rate_limited" -> MockResponse()
                            .setResponseCode(403)
                            .addHeader("X-RateLimit-Remaining", "0")
                            .addHeader("X-RateLimit-Reset", "1796577218")
                            .setBody("""{"message":"API rate limit exceeded"}""")
                        else -> MockResponse().setResponseCode(500)
                    }
                }
                if (p == "/${AppConfig.GITHUB_REPO}/releases.atom") {
                    return MockResponse().setResponseCode(200).setBody(
                        """
                        <?xml version="1.0" encoding="UTF-8"?>
                        <feed xmlns="http://www.w3.org/2005/Atom">
                          <entry>
                            <id>tag:github.com,2008:Repository/1/v2.0.0</id>
                            <updated>2026-12-06T12:00:00Z</updated>
                            <link rel="alternate" type="text/html" href="https://github.com/${AppConfig.GITHUB_REPO}/releases/tag/v2.0.0"/>
                            <title>v2.0.0 Atom Release</title>
                            <content type="html">&lt;ul&gt;&lt;li&gt;Added fallback&lt;/li&gt;&lt;/ul&gt;</content>
                          </entry>
                        </feed>
                        """.trimIndent(),
                    )
                }
                return MockResponse().setResponseCode(404)
            }
        }
        server.start()
        try {
            val baseUrl = server.url("/").toString().trimEnd('/')
            UnifiedUpdateManager.githubApiBaseUrl = baseUrl
            UnifiedUpdateManager.githubWebBaseUrl = baseUrl

            // 1. Nullable name & published_at deserialize cleanly and set User-Agent + ETag
            val initial = UnifiedUpdateManager.fetchReleaseHistory(force = true)
            assertEquals(1, initial.size)
            assertEquals("v1.2.3", initial.first().tag_name)
            assertNull(UnifiedUpdateManager.releaseHistoryError.value)
            assertTrue(lastUserAgent?.startsWith("CloudStream-Desktop/") == true)

            // 2. Subsequent force-refresh sends If-None-Match and reuses cached JSON on 304
            mode = "not_modified"
            val cached304 = UnifiedUpdateManager.fetchReleaseHistory(force = true)
            assertEquals("\"etag-v1\"", lastIfNoneMatch)
            assertEquals(1, cached304.size)
            assertEquals("v1.2.3", cached304.first().tag_name)
            assertNull(UnifiedUpdateManager.releaseHistoryError.value)

            // 3. HTTP 403 rate limit falls back cleanly to Atom feed and populates diagnostic banner
            mode = "rate_limited"
            val fallback = UnifiedUpdateManager.fetchReleaseHistory(force = true)
            assertEquals(1, fallback.size)
            assertEquals("v2.0.0", fallback.first().tag_name)
            assertEquals("v2.0.0 Atom Release", fallback.first().name)
            assertTrue(fallback.first().body?.contains("Added fallback") == true)
            assertTrue(UnifiedUpdateManager.releaseHistoryError.value?.contains("rate limit") == true)
        } finally {
            server.shutdown()
        }
    }
}
