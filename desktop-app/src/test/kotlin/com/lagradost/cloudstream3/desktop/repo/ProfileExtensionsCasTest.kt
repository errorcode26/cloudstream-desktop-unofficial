package com.lagradost.cloudstream3.desktop.repo

import com.lagradost.cloudstream3.APIHolder
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MainPageData
import com.lagradost.cloudstream3.desktop.data.providers.ActiveProviderRepositoryImpl
import com.lagradost.cloudstream3.ui.settings.extensions.RepositoryData
import com.lagradost.common.storage.DesktopDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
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
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ProfileExtensionsCasTest {

    @TempDir
    lateinit var tempDir: Path

    private lateinit var extensionsDir: File
    private lateinit var cacheDir: File

    private val originalExtensionsRoot = ProfileExtensionStore.extensionsRootProvider
    private val originalCacheDir = ProfileExtensionStore.cacheDirProvider
    private val originalProfilesProvider = ProfileExtensionStore.allProfileIdsProvider
    private val originalUnloadCallback = ProfileExtensionStore.onUnloadBlobBeforeDelete
    private val originalActiveProfileProvider = DesktopDataStore.activeProfileProvider

    private var currentProfileId = 0
    private var profileIds = listOf(0, 1, 2)

    @BeforeEach
    fun setUp() {
        extensionsDir = tempDir.resolve("extensions").toFile().apply { mkdirs() }
        cacheDir = tempDir.resolve("plugin-cache").toFile().apply { mkdirs() }

        ProfileExtensionStore.extensionsRootProvider = { extensionsDir }
        ProfileExtensionStore.cacheDirProvider = { cacheDir }
        ProfileExtensionStore.allProfileIdsProvider = { profileIds }
        ProfileExtensionStore.onUnloadBlobBeforeDelete = {}
        DesktopDataStore.activeProfileProvider = { currentProfileId }

        clearStoreKeys()
    }

    @AfterEach
    fun tearDown() {
        clearStoreKeys()
        ProfileExtensionStore.extensionsRootProvider = originalExtensionsRoot
        ProfileExtensionStore.cacheDirProvider = originalCacheDir
        ProfileExtensionStore.allProfileIdsProvider = originalProfilesProvider
        ProfileExtensionStore.onUnloadBlobBeforeDelete = originalUnloadCallback
        DesktopDataStore.activeProfileProvider = originalActiveProfileProvider
    }

    private fun clearStoreKeys() = runBlocking {
        DesktopDataStore.awaitPendingIoForTesting()
        DesktopDataStore.removeKey(ProfileExtensionStore.CAS_INDEX_KEY)
        DesktopDataStore.removeKey(ProfileExtensionStore.MIGRATION_DONE_KEY)
        DesktopDataStore.removeKey(DesktopDataStore.TRUSTED_PLUGINS_KEY)
        listOf(0, 1, 2, 3).forEach { id ->
            DesktopDataStore.removeProfileKey(ProfileExtensionStore.PROFILE_EXTENSIONS_KEY, id)
            DesktopDataStore.removeProfileKey(ProfileExtensionStore.PROFILE_REPOS_KEY, id)
            DesktopDataStore.clearTrustedPluginsForProfile(id)
            DesktopDataStore.removeProfileKey(ProfileExtensionStore.PREF_ACTIVE_PROVIDERS_LEGACY, id)
            DesktopDataStore.removeProfileKey(ProfileExtensionStore.PREF_SELECTED_PROVIDER_LEGACY, id)
            DesktopDataStore.removeProfileKey(ProfileExtensionStore.PREF_LAST_ACTIVE_PLUGIN_JAR_LEGACY, id)
        }
        DesktopDataStore.awaitPendingIoForTesting()
    }

    private fun createDummyJar(name: String, internalName: String, version: Int): File {
        val out = tempDir.resolve("$name-$version-${System.nanoTime()}.jar").toFile()
        ZipOutputStream(out.outputStream().buffered()).use { zip ->
            zip.putNextEntry(ZipEntry("manifest.json"))
            val manifest = """
                {
                  "name": "$name",
                  "internalName": "$internalName",
                  "version": $version,
                  "tvTypes": ["Movie"]
                }
            """.trimIndent().toByteArray(Charsets.UTF_8)
            zip.write(manifest)
            zip.closeEntry()

            zip.putNextEntry(ZipEntry("classes.dex"))
            zip.write("dummy-dex-v$version-$internalName".toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        return out
    }

    @Test
    fun casDeduplicatesIdenticalArchivesAcrossProfilesAndReusesZeroCopy() = runBlocking {
        val jar = createDummyJar("AlphaSource", "AlphaInternal", version = 3)
        val expectedHash = ProfileExtensionStore.computeSha256(jar)

        val firstInstall = ProfileExtensionStore.commitStagedArchiveForProfile(
            stagedArchive = jar,
            profileId = 0,
            internalName = "AlphaInternal",
            name = "AlphaSource",
            version = 3,
            repoName = "MainRepo",
            repoUrl = "https://example.com/repo.json",
            sourceUrl = "https://example.com/AlphaInternal.cs3",
            expectedHash = expectedHash,
            deleteStagedOnHit = true,
        )

        assertFalse(firstInstall.reusedExistingBlob, "First commit must write new CAS blob")
        assertTrue(firstInstall.jarFile.isFile, "CAS blob must exist on disk")
        assertEquals("$expectedHash.jar", firstInstall.jarFile.name)

        // Profile 1 requests the same extension by hash -> CAS hit with zero file duplication
        val reusedByHash = ProfileExtensionStore.tryReuseForProfile(
            profileId = 1,
            expectedHash = "sha256:$expectedHash",
            sourceUrl = "https://example.com/AlphaInternal.cs3",
            version = 3,
            internalName = "AlphaInternal",
            name = "AlphaSource",
            repoName = "MainRepo",
            repoUrl = "https://example.com/repo.json",
        )
        assertNotNull(reusedByHash)
        assertTrue(reusedByHash.reusedExistingBlob)
        assertEquals(firstInstall.jarFile.canonicalPath, reusedByHash.jarFile.canonicalPath)

        // Profile 2 requests by (sourceUrl, version) without expectedHash -> CAS hit too
        val reusedByUrlVersion = ProfileExtensionStore.tryReuseForProfile(
            profileId = 2,
            expectedHash = null,
            sourceUrl = "https://example.com/AlphaInternal.cs3/",
            version = 3,
            internalName = "AlphaInternal",
            name = "AlphaSource",
            repoName = "MirrorRepo",
            repoUrl = "https://mirror.example.com/repo.json",
        )
        assertNotNull(reusedByUrlVersion)
        assertTrue(reusedByUrlVersion.reusedExistingBlob)
        assertEquals(firstInstall.jarFile.canonicalPath, reusedByUrlVersion.jarFile.canonicalPath)

        val refCounts = ProfileExtensionStore.extractAllReferencedHashes()
        assertEquals(3, refCounts[expectedHash], "Three profiles must share single CAS reference")
        val casFiles = ProfileExtensionStore.getCasDir().listFiles { f -> f.isFile && f.extension == "jar" }?.toList().orEmpty()
        assertEquals(1, casFiles.size, "CAS pool must store only one physical copy")
    }

    @Test
    fun refCountGcRetainsSharedBlobUntilLastProfileUnlinksOrIsDeleted() = runBlocking {
        val sharedJar = createDummyJar("SharedSource", "SharedInternal", version = 1)
        val sharedHash = ProfileExtensionStore.computeSha256(sharedJar)
        ProfileExtensionStore.commitStagedArchiveForProfile(
            stagedArchive = sharedJar,
            profileId = 0,
            internalName = "SharedInternal",
            name = "SharedSource",
            version = 1,
            repoName = "RepoA",
        )
        ProfileExtensionStore.tryReuseForProfile(
            profileId = 1,
            expectedHash = sharedHash,
            internalName = "SharedInternal",
            name = "SharedSource",
            repoName = "RepoA",
        )

        val uniqueJar = createDummyJar("UniqueKids", "UniqueKidsInternal", version = 2)
        val uniqueHash = ProfileExtensionStore.computeSha256(uniqueJar)
        ProfileExtensionStore.commitStagedArchiveForProfile(
            stagedArchive = uniqueJar,
            profileId = 2,
            internalName = "UniqueKidsInternal",
            name = "UniqueKids",
            version = 2,
            repoName = "RepoKids",
        )
        val uniqueTranspiledCache = File(cacheDir, "$uniqueHash-jvm.jar").apply { writeText("cached-jvm") }

        val unloaded = mutableListOf<String>()
        ProfileExtensionStore.onUnloadBlobBeforeDelete = { f -> unloaded.add(f.name) }

        // Uninstalling from Profile 0 drops refCount 2 -> 1; shared blob must stay on disk
        val gcAfterProfile0 = ProfileExtensionStore.uninstallFromProfile(
            profileId = 0,
            internalNames = listOf("SharedInternal"),
        )
        assertTrue(gcAfterProfile0.deletedHashes.isEmpty(), "Blob still referenced by Profile 1 must not be deleted")
        assertTrue(ProfileExtensionStore.casFileFor(sharedHash).exists())
        assertEquals(0, ProfileExtensionStore.getProfileExtensions(0).size)
        assertEquals(1, ProfileExtensionStore.getProfileExtensions(1).size)

        // Deleting Profile 2 removes uniqueHash (refCount 1 -> 0) and leaves sharedHash untouched
        profileIds = listOf(0, 1)
        val gcAfterDeleteProfile2 = ProfileExtensionStore.removeProfileDataAndSweep(2)
        assertTrue(uniqueHash in gcAfterDeleteProfile2.deletedHashes)
        assertFalse(ProfileExtensionStore.casFileFor(uniqueHash).exists(), "Unique blob for deleted profile must be deleted")
        assertFalse(uniqueTranspiledCache.exists(), "Stale transpiled JVM cache for deleted blob must be cleaned")
        assertTrue("$uniqueHash.jar" in unloaded, "Runtime unload callback must fire before deleting blob")
        assertTrue(ProfileExtensionStore.casFileFor(sharedHash).exists(), "Shared blob must survive Profile 2 deletion")

        // Finally uninstall from Profile 1 (refCount 1 -> 0) -> shared blob deleted
        val gcFinal = ProfileExtensionStore.uninstallFromProfile(
            profileId = 1,
            internalNames = listOf("SharedInternal"),
        )
        assertTrue(sharedHash in gcFinal.deletedHashes)
        assertFalse(ProfileExtensionStore.casFileFor(sharedHash).exists())
    }

    @Test
    fun versionConflictAcrossProfilesCoexistsOnDiskAndSchedulesUnloadBeforeMount() = runBlocking {
        val v1Jar = createDummyJar("DualPlugin", "DualInternal", version = 1)
        val hashV1 = ProfileExtensionStore.computeSha256(v1Jar)
        ProfileExtensionStore.commitStagedArchiveForProfile(
            stagedArchive = v1Jar,
            profileId = 0,
            internalName = "DualInternal",
            name = "DualPlugin",
            version = 1,
            repoName = "RepoA",
        )

        val v2Jar = createDummyJar("DualPlugin", "DualInternal", version = 2)
        val hashV2 = ProfileExtensionStore.computeSha256(v2Jar)
        assertNotEquals(hashV1, hashV2)
        ProfileExtensionStore.commitStagedArchiveForProfile(
            stagedArchive = v2Jar,
            profileId = 1,
            internalName = "DualInternal",
            name = "DualPlugin",
            version = 2,
            repoName = "RepoB",
        )

        val sharedJar = createDummyJar("SharedPlugin", "SharedInternal", version = 1)
        val hashShared = ProfileExtensionStore.computeSha256(sharedJar)
        ProfileExtensionStore.commitStagedArchiveForProfile(
            stagedArchive = sharedJar,
            profileId = 0,
            internalName = "SharedInternal",
            name = "SharedPlugin",
            version = 1,
            repoName = "RepoA",
        )
        ProfileExtensionStore.tryReuseForProfile(
            profileId = 1,
            expectedHash = hashShared,
            internalName = "SharedInternal",
            name = "SharedPlugin",
            repoName = "RepoA",
        )

        // Both v1 and v2 blobs stay peacefully side by side in .cas without overwriting
        assertTrue(ProfileExtensionStore.casFileFor(hashV1).exists())
        assertTrue(ProfileExtensionStore.casFileFor(hashV2).exists())

        val currentlyMountedInProfile0 = listOf(
            LoadedExtensionDescriptor(ProfileExtensionStore.casFileFor(hashV1), hashV1, "DualInternal"),
            LoadedExtensionDescriptor(ProfileExtensionStore.casFileFor(hashShared), hashShared, "SharedInternal"),
        )
        val diffToProfile1 = ProfileExtensionStore.computeProfileSwitchDiff(
            loadedJars = currentlyMountedInProfile0,
            targetEntries = ProfileExtensionStore.getProfileExtensions(1),
        )

        assertEquals(listOf(hashShared), diffToProfile1.keepHot.map { it.sha256 })
        assertEquals(listOf(hashV1), diffToProfile1.unloadConflicts.map { it.sha256 })
        assertEquals(listOf(hashV2), diffToProfile1.mountMissing.map { it.sha256 })
        assertTrue(diffToProfile1.deactivateExtras.isEmpty())
    }

    @Test
    fun repositoriesAndTrustAreIsolatedPerProfile() = runBlocking {
        val repoA = RepositoryData(name = "AnimeRepo", url = "https://example.com/anime/repo.json")
        val repoB = RepositoryData(name = "DocsRepo", url = "https://example.com/docs/repo.json")

        RepositoryStorage.saveRepository(repoA, profileId = 0)
        RepositoryStorage.saveRepository(repoB, profileId = 1)

        assertEquals(listOf("AnimeRepo"), RepositoryStorage.readRepositoriesFromDisk(0).map { it.name })
        assertEquals(listOf("DocsRepo"), RepositoryStorage.readRepositoriesFromDisk(1).map { it.name })

        DesktopDataStore.setPluginTrusted("SpecialPlugin", true, profileId = 0)
        assertTrue(DesktopDataStore.isPluginTrusted("SpecialPlugin", profileId = 0))
        assertFalse(DesktopDataStore.isPluginTrusted("SpecialPlugin", profileId = 1))

        // Saving shared repo into Profile 1 then removing from Profile 0 leaves Profile 1 intact
        RepositoryStorage.saveRepository(repoA, profileId = 1)
        RepositoryStorage.removeRepository(repoA.url, profileId = 0)
        assertTrue(RepositoryStorage.readRepositoriesFromDisk(0).isEmpty())
        assertEquals(setOf("DocsRepo", "AnimeRepo"), RepositoryStorage.readRepositoriesFromDisk(1).map { it.name }.toSet())
    }

    @Test
    fun legacyGlobalStateMigratesIdempotentlyIntoProfileZeroCas() = runBlocking {
        val legacyRepoDir = File(extensionsDir, "LegacyRepo").apply { mkdirs() }
        val legacyJar = createDummyJar("LegacySource", "LegacyInternal", version = 4)
        val targetLegacyJar = File(legacyRepoDir, "LegacyInternal.jar")
        legacyJar.copyTo(targetLegacyJar, overwrite = true)
        legacyJar.delete()
        val legacyHash = ProfileExtensionStore.computeSha256(targetLegacyJar)

        val reposFile = File(extensionsDir, "repos.json")
        reposFile.writeText("""[{"name":"LegacyRepo","url":"https://legacy.example.com/repo.json","iconUrl":null}]""")
        DesktopDataStore.setKey(DesktopDataStore.TRUSTED_PLUGINS_KEY, listOf("legacyinternal"))
        DesktopDataStore.setKey(ProfileExtensionStore.PREF_ACTIVE_PROVIDERS_LEGACY, listOf("LegacyRepo::LegacySource"))

        val migratedFirst = ProfileExtensionStore.migrateLegacyGlobalStateIfNeeded(
            targetProfileId = 0,
            legacyPreferencesTrusted = listOf("extra_legacy_trusted"),
        )
        assertTrue(migratedFirst, "First migration run must migrate legacy state")
        assertFalse(targetLegacyJar.exists(), "Legacy raw JAR must be replaced cleanly by CAS blob")
        assertTrue(ProfileExtensionStore.casFileFor(legacyHash).exists())

        val profile0Exts = ProfileExtensionStore.getProfileExtensions(0)
        assertEquals(1, profile0Exts.size)
        assertEquals("LegacyInternal", profile0Exts.single().internalName)
        assertEquals("LegacyRepo", profile0Exts.single().repoName)
        assertTrue(ProfileExtensionStore.getProfileExtensions(1).isEmpty())

        assertEquals(listOf("LegacyRepo"), RepositoryStorage.readRepositoriesFromDisk(0).map { it.name })
        assertNull(ProfileExtensionStore.getProfileRepositories(1))
        assertTrue(DesktopDataStore.isPluginTrusted("legacyinternal", profileId = 0))
        assertTrue(DesktopDataStore.isPluginTrusted("extra_legacy_trusted", profileId = 0))
        assertFalse(DesktopDataStore.isPluginTrusted("legacyinternal", profileId = 1))

        val migratedSecond = ProfileExtensionStore.migrateLegacyGlobalStateIfNeeded(targetProfileId = 0)
        assertFalse(migratedSecond, "Migration must be strictly idempotent")
    }

    @Test
    fun casActiveProviderSelectionSwitchesCleanlyWithoutRevertingToDefault() = runBlocking {
        val alphaJar = createDummyJar("AlphaSource", "AlphaInternal", version = 1)
        val zetaJar = createDummyJar("ZetaSource", "ZetaInternal", version = 1)
        val alphaRes = ProfileExtensionStore.commitStagedArchiveForProfile(
            stagedArchive = alphaJar,
            profileId = 0,
            internalName = "AlphaInternal",
            name = "AlphaSource",
            version = 1,
            repoName = "Cinema_Repo",
        )
        val zetaRes = ProfileExtensionStore.commitStagedArchiveForProfile(
            stagedArchive = zetaJar,
            profileId = 0,
            internalName = "ZetaInternal",
            name = "ZetaSource",
            version = 1,
            repoName = "Stream_Repo",
        )

        val alphaApi = object : MainAPI() {
            override var name = "AlphaSource"
            override val mainPage: List<MainPageData> = emptyList()
        }.apply { sourcePlugin = alphaRes.jarFile.absolutePath }

        val zetaApi = object : MainAPI() {
            override var name = "ZetaSource"
            override val mainPage: List<MainPageData> = emptyList()
        }.apply { sourcePlugin = zetaRes.jarFile.absolutePath }

        val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        synchronized(APIHolder.allProviders) {
            APIHolder.allProviders.add(alphaApi)
            APIHolder.allProviders.add(zetaApi)
        }
        try {
            val repo = ActiveProviderRepositoryImpl(scope = testScope)
            assertEquals("Stream_Repo::ZetaSource", repo.getProviderKey(zetaApi))
            assertEquals("Stream Repo", repo.getRepoDisplayLabel(zetaApi.sourcePlugin))
            assertTrue(repo.matchesKey(zetaApi, "Stream_Repo::ZetaSource"))
            assertTrue(repo.matchesKey(zetaApi, ".cas::ZetaSource"))

            // Simulate user picking ZetaSource via UI modal
            val pickedKey = repo.getProviderKey(zetaApi)
            repo.setActiveProviders(listOf(pickedKey))

            val activeNames = repo.activeProviders.value.map { it.name }
            assertEquals(listOf("ZetaSource"), activeNames, "Active provider must switch to ZetaSource rather than snapping back to AlphaSource")
            assertEquals("ZetaSource", repo.currentSelectedProvider.value?.name)

            // Even if a UI caller passes a legacy '.cas::Name' key, selection must still resolve cleanly
            repo.setActiveProviders(listOf(".cas::ZetaSource"))
            assertEquals(listOf("ZetaSource"), repo.activeProviders.value.map { it.name })
        } finally {
            testScope.cancel()
            synchronized(APIHolder.allProviders) {
                APIHolder.allProviders.remove(alphaApi)
                APIHolder.allProviders.remove(zetaApi)
            }
        }
    }
}
