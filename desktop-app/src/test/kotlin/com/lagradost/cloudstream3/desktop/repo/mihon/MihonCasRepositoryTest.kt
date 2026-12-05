package com.lagradost.cloudstream3.desktop.repo.mihon

import com.lagradost.common.storage.DesktopDataStore
import com.lagradost.mihon.ipc.MihonExtensionDto
import com.lagradost.mihon.ipc.MihonRepoCatalogDto
import com.lagradost.mihon.ipc.MihonRepoExtensionDto
import com.lagradost.mihon.ipc.MihonSourceDto
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MihonCasRepositoryTest {

    @TempDir
    lateinit var tempDir: Path

    private lateinit var extensionsDir: File
    private val originalRoot = MihonRepositoryManager.extensionsRootProvider
    private val originalProfiles = MihonRepositoryManager.allProfileIdsProvider
    private val originalLoadHook = MihonRepositoryManager.workerLoadHook
    private val originalUnloadHook = MihonRepositoryManager.workerUnloadHook
    private val originalFetchHook = MihonRepositoryManager.workerFetchRepoHook
    private val originalResetHook = MihonRepositoryManager.workerProfileResetHook
    private val originalUrlCheck = MihonRepositoryManager.urlBlockedCheck
    private val originalActiveProfile = DesktopDataStore.activeProfileProvider

    private var currentProfileId = 0

    @BeforeEach
    fun setUp() {
        extensionsDir = tempDir.resolve("extensions").toFile().apply { mkdirs() }
        currentProfileId = 0
        MihonRepositoryManager.extensionsRootProvider = { extensionsDir }
        MihonRepositoryManager.allProfileIdsProvider = { listOf(0, 1) }
        DesktopDataStore.activeProfileProvider = { currentProfileId }
        MihonRepositoryManager.workerUnloadHook = { true }
        MihonRepositoryManager.workerProfileResetHook = {}
        MihonRepositoryManager.urlBlockedCheck = originalUrlCheck
        clearKeys()
    }

    @AfterEach
    fun tearDown() {
        clearKeys()
        MihonRepositoryManager.extensionsRootProvider = originalRoot
        MihonRepositoryManager.allProfileIdsProvider = originalProfiles
        MihonRepositoryManager.workerLoadHook = originalLoadHook
        MihonRepositoryManager.workerUnloadHook = originalUnloadHook
        MihonRepositoryManager.workerFetchRepoHook = originalFetchHook
        MihonRepositoryManager.workerProfileResetHook = originalResetHook
        MihonRepositoryManager.urlBlockedCheck = originalUrlCheck
        DesktopDataStore.activeProfileProvider = originalActiveProfile
    }

    private fun clearKeys() = runBlocking {
        DesktopDataStore.awaitPendingIoForTesting()
        DesktopDataStore.removeKey(MihonRepositoryManager.MIHON_CAS_INDEX_KEY)
        listOf(0, 1, 2).forEach { id ->
            DesktopDataStore.removeProfileKey(MihonRepositoryManager.PROFILE_MIHON_REPOS_KEY, id)
            DesktopDataStore.removeProfileKey(MihonRepositoryManager.PROFILE_MIHON_EXTENSIONS_KEY, id)
        }
        DesktopDataStore.awaitPendingIoForTesting()
        MihonRepositoryManager.refreshStateFlows(0)
    }

    private fun dummyArchive(name: String): File {
        val f = tempDir.resolve("$name-${System.nanoTime()}.jar").toFile()
        ZipOutputStream(f.outputStream()).use { zos ->
            zos.putNextEntry(ZipEntry("AndroidManifest.xml"))
            zos.write("<manifest package=\"$name\"/>".toByteArray())
            zos.closeEntry()
        }
        return f
    }

    @Test
    fun `blocks loopback and private urls for mihon repo registration`() {
        assertFailsWith<IllegalArgumentException> {
            runBlocking { MihonRepositoryManager.addRepository("http://127.0.0.1:8080/index.pb") }
        }
        assertFailsWith<IllegalArgumentException> {
            runBlocking { MihonRepositoryManager.addRepository("http://localhost/repo.json") }
        }
    }

    @Test
    fun `scopes repos per profile and retains shared CAS archive until last profile uninstalls`() = runBlocking {
        MihonRepositoryManager.urlBlockedCheck = { false }
        MihonRepositoryManager.workerFetchRepoHook = { url ->
            MihonRepoCatalogDto(
                repoUrl = url,
                name = "Sample Mihon Repo",
                extensions = listOf(
                    MihonRepoExtensionDto(
                        name = "Test Comic",
                        pkgName = "com.example.comic",
                        versionName = "1.0",
                        versionCode = 1,
                        lang = "en",
                        apkUrl = "https://example.invalid/comic.apk",
                        repoUrl = url,
                    ),
                ),
            )
        }

        val sampleJar = dummyArchive("com.example.comic")
        MihonRepositoryManager.workerLoadHook = {
            MihonExtensionDto(
                pkgName = "com.example.comic",
                name = "Test Comic",
                versionName = "1.0",
                versionCode = 1,
                lang = "en",
                sources = listOf(MihonSourceDto(id = 1001L, name = "Test Comic", lang = "en", pkgName = "com.example.comic")),
            )
        }

        currentProfileId = 0
        MihonRepositoryManager.addRepository("https://example.invalid/index.pb")
        val installed0 = MihonRepositoryManager.installLocalArchive(sampleJar, profileId = 0)
        val casFile = MihonRepositoryManager.casFileFor(installed0.sha256, installed0.archiveExtension)
        assertTrue(casFile.isFile)
        assertEquals(1, MihonRepositoryManager.getProfileRepos(0).size)
        assertEquals(0, MihonRepositoryManager.getProfileRepos(1).size)

        // Install identical archive into profile 1 -> reuses same CAS hash
        currentProfileId = 1
        val installed1 = MihonRepositoryManager.installLocalArchive(sampleJar, profileId = 1)
        assertEquals(installed0.sha256, installed1.sha256)

        // Uninstall from profile 0 -> CAS file stays for profile 1
        MihonRepositoryManager.uninstallExtension("com.example.comic", profileId = 0)
        assertTrue(casFile.isFile, "Shared Mihon CAS archive must remain while profile 1 still references it")

        // Delete profile 1 -> RefCount drops to 0 -> CAS file deleted cleanly
        MihonRepositoryManager.removeProfileDataAndSweep(1)
        assertFalse(casFile.exists(), "Unreferenced Mihon CAS archive should be swept after last profile removes it")
    }
}
