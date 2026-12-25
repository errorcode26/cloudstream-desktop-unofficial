package com.lagradost.cloudstream3.desktop.sandbox

import com.lagradost.cloudstream3.desktop.sandbox.host.SandboxSecurityPolicy
import com.lagradost.cloudstream3.desktop.utils.ImageUtils
import com.lagradost.common.logging.LogBuffer
import com.lagradost.common.logging.LogLevel
import com.lagradost.common.net.NetworkTrafficBuffer
import com.lagradost.runtime.loader.stubs.PluginFileSecurityStub
import com.lagradost.runtime.loader.stubs.URLStub
import java.io.File
import java.net.URI
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HardeningRegressionTest {

    @Test
    fun sandboxPolicyBlocksSensitiveKeysAndPrefixes() {
        assertTrue(SandboxSecurityPolicy.isProtectedHostKey("player_subsource_api_key"))
        assertTrue(SandboxSecurityPolicy.isProtectedHostKey("PLAYER_SUBSOURCE_API_KEY"))
        assertTrue(SandboxSecurityPolicy.isProtectedHostKey("tracker_mal_access_token"))
        assertTrue(SandboxSecurityPolicy.isProtectedHostKey("oauth_client_secret"))
        assertTrue(SandboxSecurityPolicy.isProtectedHostKey("discord_token"))
        assertFalse(SandboxSecurityPolicy.isProtectedHostKey("HDHub4U_base_url"))
    }

    @Test
    fun sandboxPolicyBlocksSsrfIpRangesAndNonHttpSchemes() {
        val blocked = listOf(
            "file:///etc/passwd",
            "ftp://example.com/file",
            "http://127.0.0.1/admin",
            "http://0.1.2.3/",
            "http://10.0.0.1/",
            "http://100.64.0.1/",
            "http://169.254.169.254/latest/meta-data/",
            "http://198.18.0.1/",
            "http://224.0.0.1/",
            "http://240.0.0.1/",
            "http://[::1]/",
            "http://[::127.0.0.1]/",
            "http://[64:ff9b::1]/",
            "http://[2002:7f00:1::1]/",
            "http://[fc00::1]/",
        )
        blocked.forEach { url ->
            assertTrue(SandboxSecurityPolicy.isBlockedOrPrivateUrl(url), "Expected blocked URL: $url")
        }
    }

    @Test
    fun urlStubAllowsOnlyHttpAndHttps() {
        assertFailsWith<SecurityException> {
            URLStub.openConnection(URI("file:///etc/passwd").toURL())
        }
        assertFailsWith<SecurityException> {
            URLStub.openConnection(URI("jar:file:///tmp/test.jar!/META-INF/MANIFEST.MF").toURL())
        }
        assertFailsWith<SecurityException> {
            URLStub.openStream(URI("ftp://example.com/a").toURL())
        }
    }

    @Test
    fun pluginStorageRootBlocksDotDotTraversal() {
        val tempBase = createTempDirectory("cs3_jail_test_").toFile()
        val previousBase = PluginFileSecurityStub.customBaseDir
        try {
            PluginFileSecurityStub.customBaseDir = tempBase
            val extensionsRoot = File(tempBase, "Extensions").canonicalFile
            val root = PluginFileSecurityStub.getStorageRootForPlugin("..")
            assertTrue(root.canonicalPath.startsWith(extensionsRoot.canonicalPath + File.separator))
            assertFalse(root.canonicalPath == extensionsRoot.canonicalPath)
        } finally {
            PluginFileSecurityStub.customBaseDir = previousBase
            tempBase.deleteRecursively()
        }
    }

    @Test
    fun imageUtilsUpgradesBackdropToOriginal() {
        assertEquals(
            "https://image.tmdb.org/t/p/original/abc.jpg",
            ImageUtils.enhanceBackdropUrl("https://image.tmdb.org/t/p/original/abc.jpg"),
        )
        assertEquals(
            "https://image.tmdb.org/t/p/original/abc.jpg",
            ImageUtils.enhanceBackdropUrl("https://image.tmdb.org/t/p/w1280/abc.jpg"),
        )
        assertEquals(
            "https://image.tmdb.org/t/p/original/abc.jpg",
            ImageUtils.enhanceBackdropUrl("https://image.tmdb.org/t/p/w500/abc.jpg"),
        )
        assertEquals(
            "https://image.tmdb.org/t/p/w780/poster.jpg",
            ImageUtils.enhancePosterUrl("https://image.tmdb.org/t/p/w500/poster.jpg"),
        )
    }

    @Test
    fun networkTrafficBufferUpdatesInPlaceAndRespectsCapacity() {
        NetworkTrafficBuffer.clear()
        try {
            val id = NetworkTrafficBuffer.recordStart("GET", "https://example.com/a", "example.com", "/a", emptyMap())
            NetworkTrafficBuffer.recordComplete(id, 200, "OK", 15L, emptyMap(), responseSize = 42L)
            val snap = NetworkTrafficBuffer.getSnapshot()
            assertEquals(1, snap.size)
            assertEquals(200, snap.first().statusCode)
            assertEquals(42L, snap.first().responseSize)

            for (i in 0 until NetworkTrafficBuffer.DEFAULT_MAX_CAPACITY + 25) {
                NetworkTrafficBuffer.recordStart("GET", "https://example.com/$i", "example.com", "/$i", emptyMap())
            }
            assertEquals(NetworkTrafficBuffer.DEFAULT_MAX_CAPACITY, NetworkTrafficBuffer.getSnapshot().size)
        } finally {
            NetworkTrafficBuffer.clear()
        }
    }

    @Test
    fun logBufferBoundsCapacityWithAlreadySanitizedFlag() {
        LogBuffer.clear()
        try {
            for (i in 0 until LogBuffer.DEFAULT_MAX_CAPACITY + 20) {
                LogBuffer.record(LogLevel.INFO, "Test", "msg-$i", alreadySanitized = true)
            }
            val snap = LogBuffer.getSnapshot()
            assertEquals(LogBuffer.DEFAULT_MAX_CAPACITY, snap.size)
            assertEquals("msg-${LogBuffer.DEFAULT_MAX_CAPACITY + 19}", snap.last().message)
        } finally {
            LogBuffer.clear()
        }
    }
}
