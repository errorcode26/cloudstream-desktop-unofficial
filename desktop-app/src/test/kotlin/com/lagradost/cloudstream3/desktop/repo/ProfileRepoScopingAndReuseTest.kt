package com.lagradost.cloudstream3.desktop.repo

import com.lagradost.cloudstream3.desktop.repo.mihon.MihonRepositoryManager
import com.lagradost.cloudstream3.desktop.repo.mihon.MihonSavedRepoEntry
import com.lagradost.cloudstream3.desktop.ui.screens.extensions.filterMihonCatalogForSavedRepos
import com.lagradost.cloudstream3.ui.settings.extensions.RepositoryData
import com.lagradost.common.platform.PlatformPaths
import com.lagradost.common.storage.DesktopDataStore
import com.lagradost.mihon.ipc.MihonRepoCatalogDto
import com.lagradost.mihon.ipc.MihonRepoExtensionDto
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ProfileRepoScopingAndReuseTest {

    private lateinit var tempDir: File
    private var prevDataDir: String? = null
    private val prevProfileProvider = DesktopDataStore.activeProfileProvider
    private val prevExtensionsRootProvider = MihonRepositoryManager.extensionsRootProvider
    private val prevAllProfiles = MihonRepositoryManager.allProfileIdsProvider
    private val prevFetchRepoHook = MihonRepositoryManager.workerFetchRepoHook
    private val prevUrlCheck = MihonRepositoryManager.urlBlockedCheck
    private val prevOnlineCheck = MihonRepositoryManager.onlineCheckHook
    private val prevPrimaryHook = MihonRepositoryManager.primaryExtensionsHook
    private val prevResolverHook = MihonRepositoryManager.registerArchiveResolverHook

    private val reposFile = File(PlatformPaths.extensionsDir, "repos.json")
    private val repoCacheFile = File(PlatformPaths.extensionsDir, "repo_cache.json")
    private val pluginsCacheFile = File(PlatformPaths.extensionsDir, "plugins_cache.json")

    private var originalReposText: String? = null
    private var originalRepoCacheText: String? = null
    private var originalPluginsCacheText: String? = null
    private var activeProfile = 0

    @BeforeEach
    fun setUp() {
        prevDataDir = System.getProperty("cloudstream.data.dir")
        tempDir = Files.createTempDirectory("profile_repo_scope_test_").toFile()
        System.setProperty("cloudstream.data.dir", tempDir.absolutePath)

        DesktopDataStore.resetForTesting()
        DesktopDataStore.init()
        activeProfile = 0
        DesktopDataStore.activeProfileProvider = { activeProfile }

        if (reposFile.exists()) originalReposText = reposFile.readText()
        if (repoCacheFile.exists()) originalRepoCacheText = repoCacheFile.readText()
        if (pluginsCacheFile.exists()) originalPluginsCacheText = pluginsCacheFile.readText()
        reposFile.delete()
        repoCacheFile.delete()
        pluginsCacheFile.delete()
        RepositoryStorage.repoCache.clear()
        RepositoryStorage.pluginsCache.clear()
        RepositoryStorage.refreshSavedRepositoriesFromDisk(0)
        PluginCatalogSync.refreshIconsForActiveProfile()

        MihonRepositoryManager.extensionsRootProvider = { File(tempDir, "extensions").apply { mkdirs() } }
        MihonRepositoryManager.allProfileIdsProvider = { listOf(0, 1) }
        MihonRepositoryManager.urlBlockedCheck = { false }
        MihonRepositoryManager.onlineCheckHook = { true }
        MihonRepositoryManager.primaryExtensionsHook = {}
        MihonRepositoryManager.registerArchiveResolverHook = {}
    }

    @AfterEach
    fun tearDown() {
        MihonRepositoryManager.extensionsRootProvider = prevExtensionsRootProvider
        MihonRepositoryManager.allProfileIdsProvider = prevAllProfiles
        MihonRepositoryManager.workerFetchRepoHook = prevFetchRepoHook
        MihonRepositoryManager.urlBlockedCheck = prevUrlCheck
        MihonRepositoryManager.onlineCheckHook = prevOnlineCheck
        MihonRepositoryManager.primaryExtensionsHook = prevPrimaryHook
        MihonRepositoryManager.registerArchiveResolverHook = prevResolverHook

        RepositoryStorage.repoCache.clear()
        RepositoryStorage.pluginsCache.clear()
        if (originalReposText != null) reposFile.writeText(originalReposText!!) else reposFile.delete()
        if (originalRepoCacheText != null) repoCacheFile.writeText(originalRepoCacheText!!) else repoCacheFile.delete()
        if (originalPluginsCacheText != null) pluginsCacheFile.writeText(originalPluginsCacheText!!) else pluginsCacheFile.delete()

        DesktopDataStore.activeProfileProvider = prevProfileProvider
        DesktopDataStore.resetForTesting()
        if (prevDataDir != null) {
            System.setProperty("cloudstream.data.dir", prevDataDir)
        } else {
            System.clearProperty("cloudstream.data.dir")
        }
        tempDir.deleteRecursively()
    }

    @Test
    fun `filterMihonCatalogForSavedRepos keeps only active profile repos across trailing slashes`() {
        val repoAUrl = "https://repo-a.example.com/index.min.json"
        val repoBUrl = "https://repo-b.example.com/index.min.json"
        val extA = MihonRepoExtensionDto(
            name = "Manga Source A",
            pkgName = "org.example.sourcea",
            versionName = "1.0",
            versionCode = 1,
            lang = "en",
            apkUrl = "https://repo-a.example.com/a.apk",
            repoUrl = repoAUrl,
        )
        val extB = MihonRepoExtensionDto(
            name = "Manga Source B",
            pkgName = "org.example.sourceb",
            versionName = "1.0",
            versionCode = 1,
            lang = "en",
            apkUrl = "https://repo-b.example.com/b.apk",
            repoUrl = repoBUrl,
        )

        val sharedCatalog = mapOf(
            "$repoAUrl/" to listOf(extA),
            repoBUrl to listOf(extB),
        )
        val activeSaved = listOf(MihonSavedRepoEntry(repoUrl = repoAUrl, name = "Repo A"))

        val filtered = filterMihonCatalogForSavedRepos(sharedCatalog, activeSaved)
        assertEquals(1, filtered.size)
        assertEquals(listOf(extA), filtered.values.single())
        assertTrue(filtered.values.flatten().none { it.pkgName == "org.example.sourceb" })
        assertTrue(filterMihonCatalogForSavedRepos(sharedCatalog, emptyList()).isEmpty())
    }

    @Test
    fun `MihonRepositoryManager isolates profile repos and reuses cached catalog for second profile without re-fetching`() = runBlocking {
        val repoUrl = "https://manga-cache.example.com/index.min.json"
        val fetchCalls = AtomicInteger(0)
        val sampleExt = MihonRepoExtensionDto(
            name = "Cached Manga Ext",
            pkgName = "org.example.cached",
            versionName = "1.2.0",
            versionCode = 12,
            lang = "en",
            apkUrl = "https://manga-cache.example.com/ext.apk",
            repoUrl = repoUrl,
        )

        MihonRepositoryManager.workerFetchRepoHook = { url ->
            fetchCalls.incrementAndGet()
            MihonRepoCatalogDto(
                repoUrl = url,
                name = "Shared Manga Repo",
                badgeLabel = "v2",
                website = "https://manga-cache.example.com",
                iconUrl = "https://manga-cache.example.com/icon.png",
                extensions = listOf(sampleExt),
            )
        }

        // Profile 0 installs the repository -> fetches once
        activeProfile = 0
        val firstCatalog = MihonRepositoryManager.addRepository(repoUrl)
        assertEquals(1, fetchCalls.get())
        assertEquals("Shared Manga Repo", firstCatalog.name)
        assertEquals(listOf("org.example.cached"), MihonRepositoryManager.catalogByRepo.value[repoUrl]?.map { it.pkgName })
        assertEquals(1, MihonRepositoryManager.getProfileRepos(0).size)
        assertTrue(MihonRepositoryManager.getProfileRepos(1).isEmpty())

        // Switch to Profile 1 -> profile 1 has no Mihon repos yet
        activeProfile = 1
        MihonRepositoryManager.refreshStateFlows(1)
        assertTrue(MihonRepositoryManager.savedRepos.value.isEmpty())

        // Profile 1 adds the same repo (with trailing slash variation) -> reuses cached catalog & metadata, zero extra fetch
        val reusedCatalog = MihonRepositoryManager.addRepository("$repoUrl/")
        assertEquals(1, fetchCalls.get(), "Second profile must reuse cached Mihon repository without re-fetching")
        assertEquals("Shared Manga Repo", reusedCatalog.name)
        assertEquals(listOf("org.example.cached"), reusedCatalog.extensions.map { it.pkgName })
        assertEquals(1, MihonRepositoryManager.getProfileRepos(1).size)
    }

    @Test
    fun `CloudStream repos, catalog plugins, and icons stay strictly profile-scoped while reusing shared cache`() = runBlocking {
        val repoUrl = "https://cs-cache.example.com/repo.json"
        val pluginsUrl = "https://cs-cache.example.com/builds/plugins.json"
        val sharedManifest = Repository(
            iconUrl = "https://cs-cache.example.com/repo-icon.png",
            name = "Cached CS Repo",
            description = "Shared test manifest",
            pluginLists = listOf(pluginsUrl),
        )
        val sharedPlugin = SitePlugin(
            name = "CachedStream",
            internalName = "com.example.cachedstream",
            url = "https://cs-cache.example.com/cached.cs3",
            version = 3,
            iconUrl = "https://cs-cache.example.com/plugin-icon.png",
        )

        // Seed shared manifest + plugin list cache (simulating repo already cached by Profile 0)
        RepositoryStorage.repoCache[repoUrl] = sharedManifest
        RepositoryStorage.pluginsCache[pluginsUrl] = listOf(sharedPlugin)

        // Profile 0 saves the repo
        activeProfile = 0
        RepositoryStorage.saveRepository(RepositoryData(iconUrl = sharedManifest.iconUrl, name = sharedManifest.name, url = repoUrl), profileId = 0)
        RepositoryStorage.refreshSavedRepositoriesFromDisk(0)
        PluginCatalogSync.refreshIconsForActiveProfile()

        assertEquals(1, RepositoryStorage.getSavedRepositories().size)
        assertEquals(listOf("com.example.cachedstream"), PluginCatalogSync.getAllPlugins().map { it.second.internalName })
        assertEquals(
            "https://cs-cache.example.com/plugin-icon.png",
            PluginCatalogSync.remotePluginIcons.value["com.example.cachedstream"],
        )

        // Switch to Profile 1 (has no repos saved) -> catalog plugins and icons must NOT leak Profile 0's cached repo
        activeProfile = 1
        RepositoryStorage.refreshSavedRepositoriesFromDisk(1)
        PluginCatalogSync.refreshIconsForActiveProfile()

        assertTrue(RepositoryStorage.getSavedRepositories().isEmpty())
        assertTrue(PluginCatalogSync.getAllPlugins().isEmpty())
        assertNull(PluginCatalogSync.remotePluginIcons.value["com.example.cachedstream"])

        // Profile 1 adds the same URL (with trailing slash) -> reuses cached manifest + pluginsCache offline with zero HTTP calls
        val addedForProfile1 = PluginCatalogSync.addSingleRepository("$repoUrl/")
        assertNotNull(addedForProfile1)
        assertEquals("Cached CS Repo", addedForProfile1.name)
        PluginCatalogSync.refreshIconsForActiveProfile()

        assertEquals(1, RepositoryStorage.getSavedRepositories().size)
        assertEquals(listOf("com.example.cachedstream"), PluginCatalogSync.getAllPlugins().map { it.second.internalName })
        assertEquals(
            "https://cs-cache.example.com/plugin-icon.png",
            PluginCatalogSync.remotePluginIcons.value["com.example.cachedstream"],
        )

        // Verify removing on Profile 1 leaves Profile 0 intact
        RepositoryStorage.removeRepository("$repoUrl/", profileId = 1)
        assertFalse(RepositoryStorage.getSavedRepositories().any())
        RepositoryStorage.refreshSavedRepositoriesFromDisk(0)
        assertEquals(1, RepositoryStorage.getSavedRepositories().size)
    }
}
