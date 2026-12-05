package com.lagradost.cloudstream3.desktop.repo.mihon

import com.lagradost.cloudstream3.desktop.core.preference.PreferenceKeys
import com.lagradost.cloudstream3.desktop.ui.components.AppToastManager
import com.lagradost.common.storage.DesktopDataStore
import com.lagradost.mihon.ipc.MihonExtensionDto
import com.lagradost.mihon.ipc.MihonProtocolSerializer
import com.lagradost.mihon.ipc.MihonRepoCatalogDto
import com.lagradost.mihon.ipc.MihonRepoExtensionDto
import com.lagradost.mihon.ipc.MihonSourceDto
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
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class MihonLazyInitAndUpdateTest {

    private lateinit var tempDir: File
    private var prevDataDir: String? = null

    private val prevExtensionsRootProvider = MihonRepositoryManager.extensionsRootProvider
    private val prevAllProfiles = MihonRepositoryManager.allProfileIdsProvider
    private val prevLoadHook = MihonRepositoryManager.workerLoadHook
    private val prevUnloadHook = MihonRepositoryManager.workerUnloadHook
    private val prevFetchRepoHook = MihonRepositoryManager.workerFetchRepoHook
    private val prevProfileResetHook = MihonRepositoryManager.workerProfileResetHook
    private val prevUrlCheck = MihonRepositoryManager.urlBlockedCheck
    private val prevOnlineCheck = MihonRepositoryManager.onlineCheckHook
    private val prevPrimaryHook = MihonRepositoryManager.primaryExtensionsHook
    private val prevResolverHook = MihonRepositoryManager.registerArchiveResolverHook

    @BeforeEach
    fun setup() {
        prevDataDir = System.getProperty("cloudstream.data.dir")
        tempDir = Files.createTempDirectory("mihon_lazy_test_").toFile()
        System.setProperty("cloudstream.data.dir", tempDir.absolutePath)
        DesktopDataStore.resetForTesting()
        DesktopDataStore.init()

        MihonRepositoryManager.extensionsRootProvider = { File(tempDir, "extensions").apply { mkdirs() } }
        MihonRepositoryManager.allProfileIdsProvider = { listOf(0) }
        MihonRepositoryManager.urlBlockedCheck = { false }
        MihonRepositoryManager.onlineCheckHook = { false }
        MihonRepositoryManager.primaryExtensionsHook = {}
        MihonRepositoryManager.registerArchiveResolverHook = {}
        MihonRepositoryManager.workerProfileResetHook = {}
    }

    @AfterEach
    fun teardown() {
        MihonRepositoryManager.extensionsRootProvider = prevExtensionsRootProvider
        MihonRepositoryManager.allProfileIdsProvider = prevAllProfiles
        MihonRepositoryManager.workerLoadHook = prevLoadHook
        MihonRepositoryManager.workerUnloadHook = prevUnloadHook
        MihonRepositoryManager.workerFetchRepoHook = prevFetchRepoHook
        MihonRepositoryManager.workerProfileResetHook = prevProfileResetHook
        MihonRepositoryManager.urlBlockedCheck = prevUrlCheck
        MihonRepositoryManager.onlineCheckHook = prevOnlineCheck
        MihonRepositoryManager.primaryExtensionsHook = prevPrimaryHook
        MihonRepositoryManager.registerArchiveResolverHook = prevResolverHook

        DesktopDataStore.resetForTesting()
        if (prevDataDir != null) {
            System.setProperty("cloudstream.data.dir", prevDataDir)
        } else {
            System.clearProperty("cloudstream.data.dir")
        }
        tempDir.deleteRecursively()
    }

    private fun writeValidArchive(file: File, label: String) {
        file.parentFile?.mkdirs()
        ZipOutputStream(FileOutputStream(file)).use { zip ->
            zip.putNextEntry(ZipEntry("META-INF/$label.txt"))
            zip.write(label.toByteArray())
            zip.closeEntry()
        }
    }

    @Test
    fun `initialize mounts only the active Mihon extension and keeps inactive extensions lazy`() = runBlocking {
        val loadedFiles = mutableListOf<String>()
        val registeredPrimary = mutableListOf<String>()
        var registeredResolverCount = 0

        val ext1File = File(tempDir, "staging1.jar")
        val ext2File = File(tempDir, "staging2.jar")
        val ext3File = File(tempDir, "staging3.jar")
        writeValidArchive(ext1File, "one")
        writeValidArchive(ext2File, "two")
        writeValidArchive(ext3File, "three")

        val hash1 = MihonRepositoryManager.computeSha256(ext1File)
        val hash2 = MihonRepositoryManager.computeSha256(ext2File)
        val hash3 = MihonRepositoryManager.computeSha256(ext3File)
        ext1File.copyTo(MihonRepositoryManager.casFileFor(hash1, "jar"), overwrite = true)
        ext2File.copyTo(MihonRepositoryManager.casFileFor(hash2, "jar"), overwrite = true)
        ext3File.copyTo(MihonRepositoryManager.casFileFor(hash3, "jar"), overwrite = true)

        val entries = listOf(
            MihonInstalledExtensionEntry(
                pkgName = "pkg.one",
                name = "Ext One",
                versionName = "1.0",
                versionCode = 1,
                lang = "en",
                repoUrl = "https://repo.example.com/one",
                sha256 = hash1,
                archiveExtension = "jar",
                sources = listOf(MihonSourceDto(id = 101L, name = "Source One", lang = "en", pkgName = "pkg.one")),
            ),
            MihonInstalledExtensionEntry(
                pkgName = "pkg.two",
                name = "Ext Two",
                versionName = "1.0",
                versionCode = 1,
                lang = "en",
                repoUrl = "https://repo.example.com/two",
                sha256 = hash2,
                archiveExtension = "jar",
                sources = listOf(MihonSourceDto(id = 202L, name = "Source Two", lang = "en", pkgName = "pkg.two")),
            ),
            MihonInstalledExtensionEntry(
                pkgName = "pkg.three",
                name = "Ext Three",
                versionName = "1.0",
                versionCode = 1,
                lang = "en",
                repoUrl = "https://repo.example.com/three",
                sha256 = hash3,
                archiveExtension = "jar",
                sources = listOf(MihonSourceDto(id = 303L, name = "Source Three", lang = "en", pkgName = "pkg.three")),
            ),
        )

        DesktopDataStore.setProfileKey(
            MihonRepositoryManager.PROFILE_MIHON_EXTENSIONS_KEY,
            MihonProtocolSerializer.encode(entries),
            0,
        )
        DesktopDataStore.setProfileKey(PreferenceKeys.PREF_MIHON_LAST_ACTIVE_SOURCE_ID, 202L, 0)
        DesktopDataStore.setProfileKey(PreferenceKeys.PREF_MIHON_LAST_ACTIVE_PKG, "pkg.two", 0)

        MihonRepositoryManager.workerLoadHook = { file ->
            loadedFiles.add(file.name)
            val owner = entries.first { MihonRepositoryManager.casFileFor(it.sha256, it.archiveExtension).name == file.name }
            MihonExtensionDto(
                pkgName = owner.pkgName,
                name = owner.name,
                versionName = owner.versionName,
                versionCode = owner.versionCode,
                lang = owner.lang,
                sources = owner.sources,
            )
        }
        MihonRepositoryManager.primaryExtensionsHook = { pkgs ->
            registeredPrimary.clear()
            registeredPrimary.addAll(pkgs)
        }
        MihonRepositoryManager.registerArchiveResolverHook = { _ ->
            registeredResolverCount++
        }

        MihonRepositoryManager.initialize()

        assertEquals(listOf("$hash2.jar"), loadedFiles)
        assertEquals(listOf("pkg.two"), registeredPrimary)
        assertEquals(1, registeredResolverCount)
        assertEquals(3, MihonRepositoryManager.activeSources.value.size)

        // Inactive sources are still resolvable on-demand by sourceId
        val lazyMount = MihonRepositoryManager.resolveMountForSource(303L, 0)
        assertNotNull(lazyMount)
        assertEquals("pkg.three", lazyMount.pkgName)
        assertTrue(lazyMount.archiveFile.isFile)
    }

    @Test
    fun `checkAndApplyActiveExtensionUpdate checks only active repo and skips higher or offline checks`() = runBlocking {
        val fetchedRepos = mutableListOf<String>()
        val activeEntry = MihonInstalledExtensionEntry(
            pkgName = "pkg.active",
            name = "Active Extension",
            versionName = "1.0",
            versionCode = 1,
            lang = "en",
            repoUrl = "https://repo.example.com/active.json",
            sha256 = "0".repeat(64),
            archiveExtension = "jar",
        )

        MihonRepositoryManager.workerFetchRepoHook = { repoUrl ->
            fetchedRepos.add(repoUrl)
            MihonRepoCatalogDto(
                repoUrl = repoUrl,
                name = "Active Repo",
                extensions = listOf(
                    MihonRepoExtensionDto(
                        name = "Active Extension",
                        pkgName = "pkg.active",
                        versionName = "1.0",
                        versionCode = 1,
                        lang = "en",
                        apkUrl = "https://repo.example.com/active-v1.apk",
                        repoUrl = repoUrl,
                    ),
                ),
            )
        }

        // Offline: makes zero network calls
        MihonRepositoryManager.onlineCheckHook = { false }
        val offlineResult = MihonRepositoryManager.checkAndApplyActiveExtensionUpdate(activeEntry, 0)
        assertEquals(false, offlineResult)
        assertTrue(fetchedRepos.isEmpty())

        // Online: queries only the active extension's repository
        MihonRepositoryManager.onlineCheckHook = { true }
        val upToDateResult = MihonRepositoryManager.checkAndApplyActiveExtensionUpdate(activeEntry, 0)
        assertEquals(false, upToDateResult)
        assertEquals(listOf("https://repo.example.com/active.json"), fetchedRepos)
    }

    @Test
    fun `Mihon update check and startup load retry transient failures and show error toasts when failing`() = runBlocking {
        AppToastManager.clearHistory()

        val extFile = File(tempDir, "retry_ext.jar")
        writeValidArchive(extFile, "retry")
        val hash = MihonRepositoryManager.computeSha256(extFile)
        extFile.copyTo(MihonRepositoryManager.casFileFor(hash, "jar"), overwrite = true)

        val entry = MihonInstalledExtensionEntry(
            pkgName = "pkg.retry",
            name = "Retry Manga",
            versionName = "1.0",
            versionCode = 1,
            lang = "en",
            repoUrl = "https://repo.example.com/retry.json",
            sha256 = hash,
            archiveExtension = "jar",
            sources = listOf(MihonSourceDto(id = 909L, name = "Retry Source", lang = "en", pkgName = "pkg.retry")),
        )
        DesktopDataStore.setProfileKey(MihonRepositoryManager.PROFILE_MIHON_EXTENSIONS_KEY, MihonProtocolSerializer.encode(listOf(entry)), 0)
        DesktopDataStore.setProfileKey(PreferenceKeys.PREF_MIHON_LAST_ACTIVE_PKG, "pkg.retry", 0)

        val updateAttempts = AtomicInteger(0)
        val loadAttempts = AtomicInteger(0)
        val unloads = AtomicInteger(0)

        MihonRepositoryManager.onlineCheckHook = { true }
        MihonRepositoryManager.workerFetchRepoHook = {
            updateAttempts.incrementAndGet()
            throw IOException("DNS lookup timed out")
        }
        MihonRepositoryManager.workerLoadHook = {
            loadAttempts.incrementAndGet()
            throw IOException("Worker handshake timeout")
        }
        MihonRepositoryManager.workerUnloadHook = {
            unloads.incrementAndGet()
            true
        }

        MihonRepositoryManager.initialize()

        assertEquals(2, updateAttempts.get(), "Update check must retry transient failure once")
        assertEquals(2, loadAttempts.get(), "Active extension load must retry transient failure once")
        assertTrue(unloads.get() >= 2, "Half-mounted state must unload between retry and final failure")

        val messages = AppToastManager.history.value.map { it.text }
        assertTrue(messages.any { it.contains("Update failed for 'Retry Manga'") && it.contains("DNS lookup timed out") })
        assertTrue(messages.any { it.contains("Failed to load 'Retry Manga'") && it.contains("Worker handshake timeout") })
    }
}
