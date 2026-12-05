package com.lagradost.cloudstream3.desktop.repo

import com.lagradost.cloudstream3.desktop.init.PluginFailureState
import com.lagradost.cloudstream3.desktop.init.handlePermanentPluginFailure
import com.lagradost.cloudstream3.desktop.init.isQuarantined
import com.lagradost.cloudstream3.desktop.sandbox.host.PluginLoadFailureException
import com.lagradost.cloudstream3.desktop.ui.components.AppToastManager
import com.lagradost.common.storage.DesktopDataStore
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ProfileExtensionIsolationAndRetryTest {

    private lateinit var tempDir: File
    private var prevDataDir: String? = null
    private val prevExtRootProvider = ProfileExtensionStore.extensionsRootProvider
    private val prevCacheDirProvider = ProfileExtensionStore.cacheDirProvider
    private val prevProfilesProvider = ProfileExtensionStore.allProfileIdsProvider

    @BeforeEach
    fun setup() {
        prevDataDir = System.getProperty("cloudstream.data.dir")
        tempDir = Files.createTempDirectory("profile_ext_iso_").toFile()
        System.setProperty("cloudstream.data.dir", tempDir.absolutePath)
        DesktopDataStore.resetForTesting()
        DesktopDataStore.init()

        ProfileExtensionStore.extensionsRootProvider = { File(tempDir, "extensions").apply { mkdirs() } }
        ProfileExtensionStore.cacheDirProvider = { File(tempDir, "cache").apply { mkdirs() } }
        ProfileExtensionStore.allProfileIdsProvider = { listOf(0, 1) }
        PluginFailureState.dismiss()
        AppToastManager.clearHistory()
    }

    @AfterEach
    fun teardown() {
        PluginFailureState.dismiss()
        AppToastManager.clearHistory()
        ProfileExtensionStore.extensionsRootProvider = prevExtRootProvider
        ProfileExtensionStore.cacheDirProvider = prevCacheDirProvider
        ProfileExtensionStore.allProfileIdsProvider = prevProfilesProvider
        DesktopDataStore.resetForTesting()
        if (prevDataDir != null) {
            System.setProperty("cloudstream.data.dir", prevDataDir)
        } else {
            System.clearProperty("cloudstream.data.dir")
        }
        tempDir.deleteRecursively()
    }

    private fun createSyntheticPluginJar(name: String, internalName: String, version: Int): File {
        val jar = File(tempDir, "$name.jar")
        ZipOutputStream(FileOutputStream(jar)).use { zip ->
            zip.putNextEntry(ZipEntry("manifest.json"))
            val manifestJson = """{"name":"$name","internalName":"$internalName","version":$version,"pluginClassName":"com.example.TestPlugin"}"""
            zip.write(manifestJson.toByteArray())
            zip.closeEntry()
        }
        return jar
    }

    @Test
    fun `permanent failure in one profile does not quarantine or delete shared CAS extension for another profile`() = runBlocking {
        val staged0 = createSyntheticPluginJar("SharedExt", "SharedExtInternal", 2)
        val res0 = ProfileExtensionStore.commitStagedArchiveForProfile(
            stagedArchive = staged0,
            profileId = 0,
            internalName = "SharedExtInternal",
            name = "Shared Ext",
            version = 2,
            repoName = "TestRepo",
            repoUrl = "https://repo.example.com",
            sourceUrl = "https://repo.example.com/shared.jar",
            deleteStagedOnHit = false,
        )
        val res1 = ProfileExtensionStore.tryReuseForProfile(
            profileId = 1,
            expectedHash = res0.entry.sha256,
            internalName = "SharedExtInternal",
            name = "Shared Ext",
            repoName = "TestRepo",
        )!!
        assertEquals(res0.jarFile.canonicalPath, res1.jarFile.canonicalPath)

        DesktopDataStore.activeProfileProvider = { 0 }
        handlePermanentPluginFailure(res0.jarFile, "VerifyError: bad method in profile 0", profileId = 0)

        assertTrue(isQuarantined(res0.jarFile, profileId = 0))
        assertFalse(isQuarantined(res0.jarFile, profileId = 1))
        assertFalse(
            File(res0.jarFile.parentFile, "${res0.jarFile.name}.load_failed").exists(),
            "Shared CAS binary must not have global .load_failed marker on disk",
        )
        assertTrue(AppToastManager.history.value.any { it.text.contains("Failed to load 'Shared Ext'") })

        // Uninstalling from profile 0 preserves shared CAS binary for profile 1
        ProfileExtensionStore.uninstallFromProfile(
            profileId = 0,
            internalNames = listOf("SharedExtInternal"),
            filePaths = listOf(res0.jarFile),
        )
        assertTrue(res0.jarFile.isFile, "Shared CAS jar must remain on disk while profile 1 references it")
        assertEquals(1, ProfileExtensionStore.getActiveExtensionFiles(profileId = 1).size)
    }

    @Test
    fun `retryOnTransientError retries transient failures once and skips permanent ones`() = runBlocking {
        val transientAttempts = AtomicInteger(0)
        val value = ExtensionRetryUtils.retryOnTransientError(maxAttempts = 2, initialDelayMs = 1L) {
            if (transientAttempts.incrementAndGet() == 1) {
                throw IOException("Connection reset")
            }
            "recovered"
        }
        assertEquals("recovered", value)
        assertEquals(2, transientAttempts.get())

        val permanentAttempts = AtomicInteger(0)
        val jar = createSyntheticPluginJar("PermFail", "PermFail", 1)
        var caught: PluginLoadFailureException? = null
        try {
            ExtensionRetryUtils.retryOnTransientError(maxAttempts = 2, initialDelayMs = 1L) {
                permanentAttempts.incrementAndGet()
                throw PluginLoadFailureException(jar, "VerifyError: bad classfile", isPermanent = true)
            }
        } catch (e: PluginLoadFailureException) {
            caught = e
        }
        assertEquals(1, permanentAttempts.get())
        assertTrue(caught.isPermanent)
    }

    @Test
    fun `restoreProfileEntry restores previous working CAS version after update rollback`() = runBlocking {
        val v1Jar = createSyntheticPluginJar("UpdExtV1", "UpdExt", 1)
        val v1Install = ProfileExtensionStore.commitStagedArchiveForProfile(
            stagedArchive = v1Jar,
            profileId = 0,
            internalName = "UpdExt",
            name = "Upd Ext",
            version = 1,
            repoName = "TestRepo",
            deleteStagedOnHit = false,
        )

        val v2Jar = createSyntheticPluginJar("UpdExtV2", "UpdExt", 2)
        ProfileExtensionStore.commitStagedArchiveForProfile(
            stagedArchive = v2Jar,
            profileId = 0,
            internalName = "UpdExt",
            name = "Upd Ext",
            version = 2,
            repoName = "TestRepo",
            deleteStagedOnHit = false,
        )
        assertEquals(2, ProfileExtensionStore.getProfileExtensions(0).first().version)

        ProfileExtensionStore.restoreProfileEntry(v1Install.entry, profileId = 0)
        assertEquals(1, ProfileExtensionStore.getProfileExtensions(0).first().version)
        assertEquals(v1Install.entry.sha256, ProfileExtensionStore.getProfileExtensions(0).first().sha256)
    }
}
