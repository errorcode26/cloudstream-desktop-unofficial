package com.lagradost.cloudstream3.desktop.repo

import com.lagradost.cloudstream3.APIHolder
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.desktop.data.providers.ActiveProviderRepositoryImpl
import com.lagradost.cloudstream3.desktop.ui.components.AppToastManager
import com.lagradost.cloudstream3.plugins.Plugin
import com.lagradost.common.storage.DesktopDataStore
import com.lagradost.runtime.loader.ExtensionLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class PluginUpdateHotSwapTest {

    private class SyntheticProvider(
        nameStr: String,
        sourcePath: String,
        urlStr: String,
    ) : MainAPI() {
        override val supportedTypes: Set<TvType> = setOf(TvType.Movie)

        init {
            name = nameStr
            sourcePlugin = sourcePath
            mainUrl = urlStr
        }
    }

    private class DummyLoadedPlugin(jarPath: String) : Plugin() {
        init {
            filename = jarPath
        }
    }

    private lateinit var tempDir: File
    private lateinit var repoScope: CoroutineScope
    private var prevDataDir: String? = null
    private val prevExtRootProvider = ProfileExtensionStore.extensionsRootProvider
    private val prevCacheDirProvider = ProfileExtensionStore.cacheDirProvider
    private val prevProfilesProvider = ProfileExtensionStore.allProfileIdsProvider
    private val prevActiveJars = ExtensionLoader.activeProfileJarPaths
    private lateinit var savedProviders: List<MainAPI>
    private lateinit var savedMasterProviders: Map<String, MainAPI>
    private lateinit var savedPlugins: Map<String, com.lagradost.cloudstream3.plugins.BasePlugin>

    @BeforeEach
    fun setup() {
        prevDataDir = System.getProperty("cloudstream.data.dir")
        tempDir = Files.createTempDirectory("plugin_hotswap_test_").toFile()
        System.setProperty("cloudstream.data.dir", tempDir.absolutePath)

        synchronized(APIHolder.allProviders) {
            savedProviders = APIHolder.allProviders.toList()
        }
        savedMasterProviders = ExtensionLoader.masterProviders.toMap()
        savedPlugins = ExtensionLoader.plugins.toMap()

        DesktopDataStore.resetForTesting()
        DesktopDataStore.init()
        ProfileExtensionStore.extensionsRootProvider = { File(tempDir, "extensions").apply { mkdirs() } }
        ProfileExtensionStore.cacheDirProvider = { File(tempDir, "cache").apply { mkdirs() } }
        ProfileExtensionStore.allProfileIdsProvider = { listOf(0) }
        AppToastManager.clearHistory()
        repoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }

    @AfterEach
    fun teardown() {
        repoScope.cancel()
        AppToastManager.clearHistory()
        synchronized(APIHolder.allProviders) {
            APIHolder.allProviders.clear()
            APIHolder.allProviders.addAll(savedProviders)
            APIHolder.apis = com.lagradost.cloudstream3.utils.Coroutines.atomicListOf(*savedProviders.toTypedArray())
            APIHolder.apiMap = null
        }
        ExtensionLoader.masterProviders.clear()
        ExtensionLoader.masterProviders.putAll(savedMasterProviders)
        ExtensionLoader.plugins.clear()
        ExtensionLoader.plugins.putAll(savedPlugins)
        ExtensionLoader.setActiveProfileJars(prevActiveJars?.map(::File))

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

    private fun createSyntheticPluginJar(fileName: String, internalName: String, version: Int): File {
        val jar = File(tempDir, "$fileName.jar")
        ZipOutputStream(FileOutputStream(jar)).use { zip ->
            zip.putNextEntry(ZipEntry("manifest.json"))
            val manifestJson = """{"name":"HotSwapExt","internalName":"$internalName","version":$version,"pluginClassName":"com.example.TestPlugin"}"""
            zip.write(manifestJson.toByteArray())
            zip.closeEntry()
        }
        return jar
    }

    private fun mountSynthetic(provider: MainAPI, jarFile: File) {
        synchronized(APIHolder.allProviders) {
            APIHolder.allProviders.removeAll { it.name == provider.name }
            APIHolder.allProviders.add(provider)
            APIHolder.addPluginMapping(provider)
        }
        ExtensionLoader.registerMasterProviders(listOf(provider))
        ExtensionLoader.filterActiveProviders()
        val dummy = DummyLoadedPlugin(jarFile.absolutePath)
        ExtensionLoader.plugins[jarFile.absolutePath] = dummy
        ExtensionLoader.plugins[jarFile.canonicalPath] = dummy
    }

    private fun unmountSynthetic(jarFile: File) {
        val paths = setOf(jarFile.absolutePath, jarFile.canonicalPath)
        synchronized(APIHolder.allProviders) {
            APIHolder.allProviders.removeIf { it.sourcePlugin in paths }
        }
        ExtensionLoader.unregisterMasterProviders(emptyList(), paths)
        ExtensionLoader.filterActiveProviders()
        paths.forEach { ExtensionLoader.plugins.remove(it) }
    }

    @Test
    fun `CAS extension update refreshes activeProfileJars and keeps updated provider visible without restart`() = runBlocking {
        val v1Staged = createSyntheticPluginJar("ext-v1", "HotSwapExt", 1)
        val v1Install = ProfileExtensionStore.commitStagedArchiveForProfile(
            stagedArchive = v1Staged,
            profileId = 0,
            internalName = "HotSwapExt",
            name = "HotSwapExt",
            version = 1,
            repoName = "SampleRepo",
            deleteStagedOnHit = false,
            deferBlobSweep = true,
        )
        val v1Provider = SyntheticProvider("HotSwapProvider", v1Install.jarFile.absolutePath, "https://v1.example.invalid")
        ExtensionLoader.setActiveProfileJars(listOf(v1Install.jarFile))
        mountSynthetic(v1Provider, v1Install.jarFile)

        val repo = ActiveProviderRepositoryImpl(repoScope)
        repo.setActiveProviders(listOf("SampleRepo::HotSwapProvider"))
        repo.refreshProviders()
        assertSame(v1Provider, repo.currentSelectedProvider.value)

        // Stage and swap to v2 under a new CAS hash
        val v2Staged = createSyntheticPluginJar("ext-v2", "HotSwapExt", 2)
        val v2Install = ProfileExtensionStore.commitStagedArchiveForProfile(
            stagedArchive = v2Staged,
            profileId = 0,
            internalName = "HotSwapExt",
            name = "HotSwapExt",
            version = 2,
            repoName = "SampleRepo",
            deleteStagedOnHit = false,
            deferBlobSweep = true,
        )
        val v2Provider = SyntheticProvider("HotSwapProvider", v2Install.jarFile.absolutePath, "https://v2.example.invalid")

        PluginUpdateEngine.swapCasExtensionWithRollback(
            profileId = 0,
            previousEntry = v1Install.entry,
            previousJar = v1Install.jarFile,
            candidateJar = v2Install.jarFile,
            pluginName = "HotSwapExt",
            newVersion = 2,
            isJarLoaded = { jar -> ExtensionLoader.isPluginLoaded(jar.absolutePath) },
            unloadArchive = { jar -> unmountSynthetic(jar) },
            loadArchive = { jar ->
                val p = if (jar.canonicalPath == v2Install.jarFile.canonicalPath) v2Provider else v1Provider
                mountSynthetic(p, jar)
            },
        )
        repo.refreshProviders()

        val activePaths = ExtensionLoader.activeProfileJarPaths.orEmpty()
        assertTrue(ExtensionLoader.normalizeJarPath(v2Install.jarFile) in activePaths)
        assertFalse(ExtensionLoader.normalizeJarPath(v1Install.jarFile) in activePaths)
        assertTrue(APIHolder.allProviders.any { it === v2Provider })
        assertTrue(repo.allRealProviders.value.any { it === v2Provider })
        assertTrue(repo.activeProviders.value.any { it === v2Provider })
        assertSame(v2Provider, repo.currentSelectedProvider.value)
        assertEquals("https://v2.example.invalid", repo.currentSelectedProvider.value?.mainUrl)
    }

    @Test
    fun `CAS extension update rollback restores activeProfileJars and previous provider cleanly`() {
        val v1Staged = createSyntheticPluginJar("rollback-v1", "RollbackExt", 1)
        val v1Install = runBlocking {
            ProfileExtensionStore.commitStagedArchiveForProfile(
                stagedArchive = v1Staged,
                profileId = 0,
                internalName = "RollbackExt",
                name = "RollbackExt",
                version = 1,
                repoName = "SampleRepo",
                deleteStagedOnHit = false,
                deferBlobSweep = true,
            )
        }
        val v1Provider = SyntheticProvider("RollbackProvider", v1Install.jarFile.absolutePath, "https://v1.example.invalid")
        ExtensionLoader.setActiveProfileJars(listOf(v1Install.jarFile))
        mountSynthetic(v1Provider, v1Install.jarFile)

        val repo = ActiveProviderRepositoryImpl(repoScope)
        repo.setActiveProviders(listOf("SampleRepo::RollbackProvider"))
        repo.refreshProviders()

        val v2Staged = createSyntheticPluginJar("rollback-v2", "RollbackExt", 2)
        val v2Install = runBlocking {
            ProfileExtensionStore.commitStagedArchiveForProfile(
                stagedArchive = v2Staged,
                profileId = 0,
                internalName = "RollbackExt",
                name = "RollbackExt",
                version = 2,
                repoName = "SampleRepo",
                deleteStagedOnHit = false,
                deferBlobSweep = true,
            )
        }

        assertThrows(IllegalStateException::class.java) {
            runBlocking {
                PluginUpdateEngine.swapCasExtensionWithRollback(
                    profileId = 0,
                    previousEntry = v1Install.entry,
                    previousJar = v1Install.jarFile,
                    candidateJar = v2Install.jarFile,
                    pluginName = "RollbackExt",
                    newVersion = 2,
                    isJarLoaded = { jar -> ExtensionLoader.isPluginLoaded(jar.absolutePath) },
                    unloadArchive = { jar -> unmountSynthetic(jar) },
                    loadArchive = { jar ->
                        if (jar.canonicalPath == v2Install.jarFile.canonicalPath) {
                            throw IllegalStateException("broken update")
                        }
                        mountSynthetic(v1Provider, jar)
                    },
                )
            }
        }
        repo.refreshProviders()

        val activePaths = ExtensionLoader.activeProfileJarPaths.orEmpty()
        assertTrue(ExtensionLoader.normalizeJarPath(v1Install.jarFile) in activePaths)
        assertTrue(repo.allRealProviders.value.any { it === v1Provider })
        assertSame(v1Provider, repo.currentSelectedProvider.value)
    }
}
