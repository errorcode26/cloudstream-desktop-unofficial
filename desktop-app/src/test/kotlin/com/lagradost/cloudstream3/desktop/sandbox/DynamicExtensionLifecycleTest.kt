package com.lagradost.cloudstream3.desktop.sandbox

import com.lagradost.cloudstream3.APIHolder
import com.lagradost.cloudstream3.HomePageList
import com.lagradost.cloudstream3.HomePageResponse
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MainPageData
import com.lagradost.cloudstream3.MainPageRequest
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.desktop.data.hero.HeroRepositoryImpl
import com.lagradost.cloudstream3.desktop.data.providers.LazyPluginProvider
import com.lagradost.cloudstream3.desktop.domain.providers.repository.ActiveProviderRepository
import com.lagradost.cloudstream3.desktop.sandbox.host.SandboxSecurityPolicy
import com.lagradost.cloudstream3.desktop.ui.screens.details.DetailsCache
import com.lagradost.cloudstream3.desktop.ui.screens.details.EnrichedDetailsCache
import com.lagradost.cloudstream3.desktop.ui.screens.details.contract.DetailsUiState
import com.lagradost.cloudstream3.desktop.ui.screens.home.DesktopHomeViewModel
import com.lagradost.cloudstream3.desktop.ui.screens.home.contract.HomeUiEvent
import com.lagradost.cloudstream3.newMovieLoadResponse
import com.lagradost.cloudstream3.newMovieSearchResponse
import com.lagradost.common.storage.DesktopDataStore
import com.lagradost.common.storage.WatchHistory
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger

@Suppress("DEPRECATION", "DEPRECATION_ERROR")
class DynamicExtensionLifecycleTest {

    private lateinit var tempDir: File
    private var prevDataDir: String? = null
    private var savedProviders: List<MainAPI> = emptyList()

    private class FakeActiveProviderRepository : ActiveProviderRepository {
        val mutableAllReal = MutableStateFlow<List<MainAPI>>(emptyList())
        val mutableKeys = MutableStateFlow<List<String>>(emptyList())
        val mutableActive = MutableStateFlow<List<MainAPI>>(emptyList())
        val mutableSelected = MutableStateFlow<MainAPI?>(null)

        override val allRealProviders: StateFlow<List<MainAPI>> = mutableAllReal.asStateFlow()
        override val activeProviderKeys: StateFlow<List<String>> = mutableKeys.asStateFlow()
        override val activeProviders: StateFlow<List<MainAPI>> = mutableActive.asStateFlow()
        override val currentSelectedProvider: StateFlow<MainAPI?> = mutableSelected.asStateFlow()

        override fun isRealContentProvider(api: MainAPI): Boolean = true
        override fun getProviderKey(api: MainAPI): String = api.name
        override fun matchesKey(api: MainAPI, key: String): Boolean = api.name.equals(key, ignoreCase = true)
        override fun refreshProviders() = Unit
        override fun setActiveProviders(keys: List<String>) {
            mutableKeys.value = keys
        }
        override fun setSelectedProvider(api: MainAPI) {
            mutableSelected.value = api
        }
        override fun setSelectedProviderByName(name: String, sourcePlugin: String?, mainUrl: String?) = Unit
    }

    @BeforeEach
    fun setUp() {
        prevDataDir = System.getProperty("cloudstream.data.dir")
        tempDir = Files.createTempDirectory("cs_dynamic_lifecycle_test_").toFile()
        System.setProperty("cloudstream.data.dir", tempDir.absolutePath)
        DesktopDataStore.resetForTesting()
        DesktopDataStore.init()
        DetailsCache.clear()
        EnrichedDetailsCache.clear()
        synchronized(APIHolder.allProviders) {
            savedProviders = APIHolder.allProviders.toList()
        }
    }

    @AfterEach
    fun tearDown() {
        DetailsCache.clear()
        EnrichedDetailsCache.clear()
        synchronized(APIHolder.allProviders) {
            APIHolder.allProviders.clear()
            APIHolder.allProviders.addAll(savedProviders)
        }
        DesktopDataStore.resetForTesting()
        if (prevDataDir != null) {
            System.setProperty("cloudstream.data.dir", prevDataDir)
        } else {
            System.clearProperty("cloudstream.data.dir")
        }
        tempDir.deleteRecursively()
    }

    @Test
    fun `isProviderResident treats lazy and unmounted third-party providers as non-resident`() {
        val fakeJar = File(tempDir, "unmounted-plugin.jar")
        val lazyProvider = LazyPluginProvider(
            nameStr = "DormantSite",
            sourcePluginPath = fakeJar.absolutePath,
        )
        val unmountedThirdParty = object : MainAPI() {
            override var name = "UnmountedSite"
            override var mainUrl = "https://unmounted.example.invalid"
            init {
                sourcePlugin = fakeJar.absolutePath
            }
        }
        val builtInProvider = object : MainAPI() {
            override var name = "BuiltInMeta"
            override var mainUrl = "https://builtin.example.invalid"
            init {
                sourcePlugin = "built-in"
            }
        }

        assertFalse(SandboxedPluginManager.isProviderResident(lazyProvider))
        assertFalse(SandboxedPluginManager.isProviderResident(unmountedThirdParty))
        assertTrue(SandboxedPluginManager.isProviderResident(builtInProvider))
    }

    @Test
    fun `prefetchTopHistory skips dormant lazy and non-resident providers without loading them`() = runBlocking {
        val lazyLoadCalls = AtomicInteger(0)
        val nonResidentLoadCalls = AtomicInteger(0)
        val missingJar = File(tempDir, "missing-lazy.jar")

        val lazyProvider = object : LazyPluginProvider(
            nameStr = "LazyHistorySite",
            sourcePluginPath = missingJar.absolutePath,
        ) {
            override suspend fun load(url: String): LoadResponse? {
                lazyLoadCalls.incrementAndGet()
                return null
            }
        }

        val evictedProxyLikeProvider = object : MainAPI() {
            override var name = "EvictedSite"
            override var mainUrl = "https://evicted.example.invalid"
            override val supportedTypes = setOf(TvType.Movie)
            init {
                sourcePlugin = File(tempDir, "evicted.jar").absolutePath
            }

            override suspend fun load(url: String): LoadResponse? {
                nonResidentLoadCalls.incrementAndGet()
                return null
            }
        }

        synchronized(APIHolder.allProviders) {
            APIHolder.allProviders.clear()
            APIHolder.allProviders.add(evictedProxyLikeProvider)
        }

        val repo = HeroRepositoryImpl()
        val history = listOf(
            WatchHistory(
                parentId = "p0_lazy_1",
                showName = "Lazy Show",
                showUrl = "https://lazy.example.invalid/show/1",
                apiName = lazyProvider.name,
                posterUrl = null,
                episodeThumbnailUrl = null,
                screenshotUrl = null,
                episode = 1,
                season = 1,
                episodeId = "ep-1",
                position = 100L,
                duration = 1000L,
                updateTime = 1000L,
            ),
            WatchHistory(
                parentId = "p0_evicted_1",
                showName = "Evicted Show",
                showUrl = "https://evicted.example.invalid/movie/1",
                apiName = evictedProxyLikeProvider.name,
                posterUrl = null,
                episodeThumbnailUrl = null,
                screenshotUrl = null,
                episode = null,
                season = null,
                episodeId = null,
                position = 100L,
                duration = 1000L,
                updateTime = 900L,
            ),
        )

        repo.prefetchTopHistory(history, listOf(lazyProvider, evictedProxyLikeProvider))

        assertEquals(0, lazyLoadCalls.get())
        assertEquals(0, nonResidentLoadCalls.get())
    }

    @Test
    fun `DetailsCache and EnrichedDetailsCache bound retained entries via LRU`() = runBlocking {
        val dummyApi = object : MainAPI() {
            override var name = "CacheTestApi"
            override var mainUrl = "https://cache.example.invalid"
        }
        with(dummyApi) {
            for (i in 0 until 30) {
                val url = "https://cache.example.invalid/item/$i"
                DetailsCache.put(url, newMovieLoadResponse("Title $i", url, TvType.Movie, url))
            }
            assertFalse(DetailsCache.containsKey("https://cache.example.invalid/item/0"))
            assertFalse(DetailsCache.containsKey("https://cache.example.invalid/item/5"))
            assertTrue(DetailsCache.containsKey("https://cache.example.invalid/item/6"))
            assertTrue(DetailsCache.containsKey("https://cache.example.invalid/item/29"))

            for (i in 0 until 16) {
                val url = "https://enriched.example.invalid/item/$i"
                val response = newMovieLoadResponse("Enriched $i", url, TvType.Movie, url)
                EnrichedDetailsCache.put(url, DetailsUiState(response = response, fakeData = null))
            }
            assertFalse(EnrichedDetailsCache.containsKey("https://enriched.example.invalid/item/0"))
            assertFalse(EnrichedDetailsCache.containsKey("https://enriched.example.invalid/item/3"))
            assertTrue(EnrichedDetailsCache.containsKey("https://enriched.example.invalid/item/4"))
            assertTrue(EnrichedDetailsCache.containsKey("https://enriched.example.invalid/item/15"))
        }
    }

    @Test
    fun `SandboxSecurityPolicy retains defensive protection for retired preference key`() {
        assertTrue("low_memory_extensions" in SandboxSecurityPolicy.PROTECTED_HOST_KEYS)
        val filtered = SandboxSecurityPolicy.filterSandboxSettings(
            mapOf("low_memory_extensions" to "true"),
        )
        assertFalse(filtered.containsKey("low_memory_extensions"))
    }

    @Test
    fun `DesktopHomeViewModel prunes stale provider categories when active providers switch`() = runBlocking {
        val fakeRepo = FakeActiveProviderRepository()
        fun makeProvider(providerName: String) = object : MainAPI() {
            override var name = providerName
            override var mainUrl = "https://$providerName.example.invalid"
            override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
                return HomePageResponse(
                    listOf(
                        HomePageList(
                            name = request.name,
                            list = listOf(newMovieSearchResponse("Item", "$mainUrl/1")),
                        ),
                    ),
                )
            }
        }

        val providerA = makeProvider("ProviderAlpha")
        val providerB = makeProvider("ProviderBeta")
        fakeRepo.mutableAllReal.value = listOf(providerA, providerB)
        fakeRepo.mutableActive.value = listOf(providerA)

        val vm = DesktopHomeViewModel(activeProviderRepository = fakeRepo)
        try {
            vm.onEvent(HomeUiEvent.OnLoadCategory(providerA, MainPageData("Trending", "trending")))
            repeat(50) {
                if (vm.uiState.value.categories["ProviderAlpha_Trending"]?.response != null) return@repeat
                delay(20)
            }
            assertNotNull(vm.uiState.value.categories["ProviderAlpha_Trending"]?.response)

            fakeRepo.mutableActive.value = listOf(providerB)
            repeat(50) {
                if (!vm.uiState.value.categories.containsKey("ProviderAlpha_Trending")) return@repeat
                delay(20)
            }

            assertFalse(vm.uiState.value.categories.containsKey("ProviderAlpha_Trending"))
        } finally {
            vm.dispose()
        }
    }
}
