package com.lagradost.cloudstream3.desktop.data.providers

import com.lagradost.cloudstream3.APIHolder
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.ProviderType
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.desktop.core.preference.PreferenceKeys
import com.lagradost.cloudstream3.desktop.domain.providers.repository.ActiveProviderRepository
import com.lagradost.cloudstream3.desktop.repo.DesktopRepositoryManager
import com.lagradost.cloudstream3.desktop.sandbox.SandboxedPluginManager
import com.lagradost.common.logging.AppLogger
import com.lagradost.common.platform.PlatformPaths
import com.lagradost.common.storage.DesktopDataStore
import com.lagradost.runtime.loader.ExtensionLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.lagradost.cloudstream3.HomePageResponse
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.MainPageRequest
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.SearchResponseList
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.utils.ExtractorLink
import java.io.File

open class LazyPluginProvider(
    nameStr: String,
    sourcePluginPath: String,
    override val supportedTypes: Set<TvType> = setOf(TvType.Movie, TvType.TvSeries),
) : MainAPI() {
    override val mainPage: List<com.lagradost.cloudstream3.MainPageData> = emptyList()

    init {
        this.name = nameStr
        this.sourcePlugin = sourcePluginPath
        this.mainUrl = "https://unloaded-plugin"
    }

    suspend fun ensureMounted(): MainAPI? {
        val currentReal = APIHolder.getApiFromNameNull(name)
        if (currentReal != null && currentReal !is LazyPluginProvider) {
            return currentReal
        }
        val path = sourcePlugin ?: return null
        val jar = File(path)
        if (!jar.exists()) return null

        withContext(Dispatchers.IO) {
            try {
                if (SandboxedPluginManager.isEnabled()) {
                    SandboxedPluginManager.loadPlugin(jar)
                } else {
                    com.lagradost.cloudstream3.desktop.repo.PluginUpdateEngine.loadLocalPlugin(jar)
                }
                com.lagradost.cloudstream3.desktop.repo.ActiveProviderRepository.refreshProviders()
            } catch (t: Throwable) {
                AppLogger.e("LazyPluginProvider: Failed to auto-mount ${jar.name}", t)
            }
        }
        return APIHolder.getApiFromNameNull(name)
    }

    override suspend fun load(url: String): LoadResponse? {
        val real = ensureMounted() ?: run {
            AppLogger.w("LazyPluginProvider: Cannot execute load('$url') - Provider '$name' could not be mounted from $sourcePlugin")
            return null
        }
        return real.load(url)
    }

    override suspend fun search(query: String): List<SearchResponse> {
        return ensureMounted()?.search(query).orEmpty()
    }

    override suspend fun search(query: String, page: Int): SearchResponseList? {
        return ensureMounted()?.search(query, page)
    }

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean {
        return ensureMounted()?.loadLinks(data, isCasting, subtitleCallback, callback) ?: false
    }

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse? {
        return ensureMounted()?.getMainPage(page, request)
    }
}

class ActiveProviderRepositoryImpl(
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) : ActiveProviderRepository {
    private val _allRealProviders = MutableStateFlow<List<MainAPI>>(emptyList())
    override val allRealProviders: StateFlow<List<MainAPI>> = _allRealProviders.asStateFlow()

    private val _activeProviderKeys = MutableStateFlow<List<String>>(emptyList())
    override val activeProviderKeys: StateFlow<List<String>> = _activeProviderKeys.asStateFlow()

    private val _activeProviders = MutableStateFlow<List<MainAPI>>(emptyList())
    override val activeProviders: StateFlow<List<MainAPI>> = _activeProviders.asStateFlow()

    private val _currentSelectedProvider = MutableStateFlow<MainAPI?>(null)
    override val currentSelectedProvider: StateFlow<MainAPI?> = _currentSelectedProvider.asStateFlow()

    private val inFlightLoads = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val stateLock = Any()
    private val hasExplicitKeysUpdate = java.util.concurrent.atomic.AtomicBoolean(false)

    init {
        // Initial load from storage (aborts without overwriting if an explicit selection already ran)
        scope.launch(Dispatchers.IO) {
            if (!hasExplicitKeysUpdate.get()) {
                synchronized(stateLock) {
                    if (!hasExplicitKeysUpdate.get()) {
                        loadProfileKeysIntoStateLocked()
                    }
                }
                refreshProviders()
            }
        }

        // Re-sync whenever repositories/plugins change
        scope.launch {
            DesktopRepositoryManager.syncGeneration.collectLatest {
                refreshProviders()
            }
        }
    }

    private fun loadProfileKeysIntoStateLocked() {
        val savedKeys = DesktopDataStore.getProfileKey<List<String>>(PreferenceKeys.PREF_ACTIVE_PROVIDERS)
            ?: DesktopDataStore.getKey<List<String>>(PreferenceKeys.PREF_ACTIVE_PROVIDERS)
        val fallbackKey = DesktopDataStore.getProfileKey<String>(PreferenceKeys.PREF_SELECTED_PROVIDER)
            ?: DesktopDataStore.getKey<String>(PreferenceKeys.PREF_SELECTED_PROVIDER)
        _activeProviderKeys.value = savedKeys ?: listOfNotNull(fallbackKey)
    }

    override fun reloadForActiveProfile() {
        hasExplicitKeysUpdate.set(true)
        synchronized(stateLock) {
            loadProfileKeysIntoStateLocked()
            _currentSelectedProvider.value = null
        }
        refreshProviders()
    }

    override fun isRealContentProvider(api: MainAPI): Boolean {
        if (api.name.equals("NONE", ignoreCase = true)) return false
        if (api.providerType == ProviderType.MetaProvider) return false
        return true
    }

    override fun getProviderKey(api: MainAPI): String {
        val src = api.sourcePlugin
        if (!src.isNullOrBlank() && src != "built-in") {
            val file = File(src)
            val folder = com.lagradost.cloudstream3.desktop.repo.ProfileExtensionStore.getEntryForJar(file)?.repoName
                ?.takeIf { it.isNotBlank() }
                ?: file.parentFile?.name?.takeUnless { it == com.lagradost.cloudstream3.desktop.repo.ProfileExtensionStore.CAS_DIR_NAME }
                ?: ""
            if (folder.isNotBlank()) return "$folder::${api.name}"
        }
        return api.name
    }

    override fun getRepoDisplayLabel(sourcePlugin: String?): String? {
        if (sourcePlugin.isNullOrBlank() || sourcePlugin == "built-in") return null
        val file = File(sourcePlugin)
        val raw = com.lagradost.cloudstream3.desktop.repo.ProfileExtensionStore.getEntryForJar(file)?.repoName
            ?.takeIf { it.isNotBlank() }
            ?: file.parentFile?.name?.takeUnless { it == com.lagradost.cloudstream3.desktop.repo.ProfileExtensionStore.CAS_DIR_NAME }
            ?: return null
        return raw.replace("_", " ")
    }

    override fun matchesKey(api: MainAPI, key: String): Boolean {
        val provKey = getProviderKey(api)
        if (provKey.equals(key, ignoreCase = true)) return true

        if (key.contains("::")) {
            val keyFolder = key.substringBefore("::").trim()
            val keyName = key.substringAfter("::").trim()
            if (keyFolder.isBlank() || keyFolder.equals(com.lagradost.cloudstream3.desktop.repo.ProfileExtensionStore.CAS_DIR_NAME, ignoreCase = true)) {
                return api.name.equals(keyName, ignoreCase = true)
            }
            val file = api.sourcePlugin?.let { File(it) }
            val myFolder = file?.let {
                com.lagradost.cloudstream3.desktop.repo.ProfileExtensionStore.getEntryForJar(it)?.repoName
                    ?.takeIf { r -> r.isNotBlank() }
                    ?: it.parentFile?.name?.takeUnless { n -> n == com.lagradost.cloudstream3.desktop.repo.ProfileExtensionStore.CAS_DIR_NAME }
            } ?: ""
            if ((myFolder.equals(keyFolder, ignoreCase = true) ||
                    myFolder.replace('_', ' ').equals(keyFolder.replace('_', ' '), ignoreCase = true)) &&
                api.name.equals(keyName, ignoreCase = true)
            ) {
                return true
            }
        }
        return api.name.equals(key, ignoreCase = true)
    }

    private fun parseTvTypes(raw: Any?, name: String): Set<TvType> {
        val result = mutableSetOf<TvType>()
        if (raw is List<*>) {
            raw.forEach { item ->
                try {
                    result.add(TvType.valueOf(item.toString()))
                } catch (e: Throwable) {
                    AppLogger.d("ActiveProviderRepo", "Unknown TvType string '$item': ${e.message}")
                }
            }
        }
        if (result.isEmpty()) {
            val lower = name.lowercase()
            if (lower.contains("sport") || lower.contains("live") || lower.contains("tv")) {
                result.add(TvType.Live)
            } else {
                result.add(TvType.Movie)
                result.add(TvType.TvSeries)
            }
        }
        return result
    }

    override fun refreshProviders() {
        val activeFiles = com.lagradost.cloudstream3.desktop.repo.ProfileExtensionStore.getActiveExtensionFiles()
        val allowedPaths = activeFiles.map { ExtensionLoader.normalizeJarPath(it) }.toSet()

        val loadedRealApis = APIHolder.allProviders.filter { api ->
            if (!isRealContentProvider(api)) return@filter false
            val src = api.sourcePlugin
            src == null || src == "built-in" || ExtensionLoader.normalizeJarPath(File(src)) in allowedPaths
        }
        val loadedJarPaths = loadedRealApis.mapNotNull { it.sourcePlugin }
            .filter { it != "built-in" }
            .map { ExtensionLoader.normalizeJarPath(File(it)) }
            .toSet()

        val unmountedStubs = mutableListOf<MainAPI>()
        for (jar in activeFiles) {
            val absPath = jar.absolutePath
            val normPath = ExtensionLoader.normalizeJarPath(jar)
            val isLoaded = ExtensionLoader.isPluginLoaded(absPath) || normPath in loadedJarPaths

            if (!isLoaded) {
                val casEntry = com.lagradost.cloudstream3.desktop.repo.ProfileExtensionStore.getEntryForJar(jar)
                val manifest = if (casEntry == null) DesktopRepositoryManager.readPluginManifest(jar) else null
                val manifestName = casEntry?.name?.takeIf { it.isNotBlank() }
                    ?: manifest?.get("name")?.toString()
                    ?: jar.nameWithoutExtension
                val internalName = casEntry?.internalName?.takeIf { it.isNotBlank() }
                    ?: manifest?.get("internalName")?.toString()
                    ?: jar.nameWithoutExtension

                if (internalName.contains("CNC Verse", ignoreCase = true) || manifestName.equals("CNC Verse", ignoreCase = true)) {
                    val cncStudios = listOf("Netflix", "Prime Video", "Hotstar", "Disney", "Marvel", "Star Wars", "Pixar")
                    for (studio in cncStudios) {
                        unmountedStubs.add(LazyPluginProvider(nameStr = studio, sourcePluginPath = absPath))
                    }
                } else if (internalName.equals("StreamPlay", ignoreCase = true) || manifestName.equals("StreamPlay", ignoreCase = true)) {
                    val rawTypes = casEntry?.tvTypes ?: manifest?.get("tvTypes")
                    unmountedStubs.add(LazyPluginProvider(nameStr = "StreamPlay", sourcePluginPath = absPath, supportedTypes = parseTvTypes(rawTypes, "StreamPlay")))
                    unmountedStubs.add(LazyPluginProvider(nameStr = "StreamPlay-Anime", sourcePluginPath = absPath, supportedTypes = setOf(TvType.Anime, TvType.Movie, TvType.TvSeries)))
                } else {
                    val rawTypes = casEntry?.tvTypes ?: manifest?.get("tvTypes")
                    val types = parseTvTypes(rawTypes, manifestName)
                    unmountedStubs.add(LazyPluginProvider(nameStr = manifestName, sourcePluginPath = absPath, supportedTypes = types))
                }
            }
        }

        val allApis = (loadedRealApis + unmountedStubs)
            .distinctBy { getProviderKey(it) }
            .sortedBy { it.name.lowercase() }

        _allRealProviders.value = allApis

        val currentKeys = _activeProviderKeys.value
        val resolvedActive = currentKeys.mapNotNull { key ->
            allApis.firstOrNull { matchesKey(it, key) }
        }.ifEmpty {
            allApis.take(1)
        }

        _activeProviders.value = resolvedActive

        val selected = _currentSelectedProvider.value
        if (selected == null || resolvedActive.none { it === selected || (it.name == selected.name && it.sourcePlugin == selected.sourcePlugin) }) {
            val selectedKey = selected?.let(::getProviderKey)
            val reboundSelected = selected?.let { prev ->
                resolvedActive.firstOrNull { selectedKey != null && matchesKey(it, selectedKey) }
                    ?: resolvedActive.firstOrNull { it.name.equals(prev.name, ignoreCase = true) }
                    ?: allApis.firstOrNull { selectedKey != null && matchesKey(it, selectedKey) }
                    ?: allApis.firstOrNull { it.name.equals(prev.name, ignoreCase = true) }
            }
            val newSelected = reboundSelected ?: resolvedActive.firstOrNull() ?: allApis.firstOrNull()
            if (newSelected != null) {
                setSelectedProvider(newSelected)
            }
        }
    }

    override fun setActiveProviders(keys: List<String>) {
        hasExplicitKeysUpdate.set(true)
        synchronized(stateLock) {
            _activeProviderKeys.value = keys
        }
        refreshProviders()

        scope.launch(Dispatchers.IO) {
            DesktopDataStore.setProfileKey(PreferenceKeys.PREF_ACTIVE_PROVIDERS, keys)
        }

        val currentAll = _allRealProviders.value
        val lazyProvidersToMount = currentAll.filter { api ->
            api is LazyPluginProvider && keys.any { matchesKey(api, it) }
        }

        if (lazyProvidersToMount.isNotEmpty()) {
            scope.launch(Dispatchers.IO) {
                val jarsToLoad = lazyProvidersToMount.mapNotNull { it.sourcePlugin?.let { p -> File(p) } }.distinct()
                for (jar in jarsToLoad) {
                    val canonical = try {
                        jar.canonicalPath
                    } catch (e: Throwable) {
                        AppLogger.d("ActiveProviderRepo", "Canonical path fallback for ${jar.name}: ${e.message}")
                        jar.absolutePath
                    }
                    val isAlreadyLoaded = (SandboxedPluginManager.isEnabled() && APIHolder.allProviders.any { it.sourcePlugin == jar.absolutePath || it.sourcePlugin == canonical }) ||
                        ExtensionLoader.isPluginLoaded(jar.absolutePath) || ExtensionLoader.isPluginLoaded(canonical)
                    if (jar.exists() && !isAlreadyLoaded && inFlightLoads.add(canonical)) {
                        try {
                            if (SandboxedPluginManager.isEnabled()) {
                                SandboxedPluginManager.loadPlugin(jar)
                            } else {
                                com.lagradost.cloudstream3.desktop.repo.PluginUpdateEngine.loadLocalPlugin(jar)
                            }
                            AppLogger.i("Mounted lazy plugin on-demand: ${jar.name}")
                        } catch (e: Throwable) {
                            AppLogger.e("Failed to mount lazy plugin ${jar.name}", e)
                        } finally {
                            inFlightLoads.remove(canonical)
                        }
                    }
                }
                refreshProviders()
            }
        }
    }

    override fun setSelectedProvider(api: MainAPI) {
        val previous = _currentSelectedProvider.value
        if (previous != null && previous.name != api.name) {
            // Active provider session updated
        }
        _currentSelectedProvider.value = api
        val key = getProviderKey(api)
        scope.launch(Dispatchers.IO) {
            DesktopDataStore.setProfileKey(PreferenceKeys.PREF_SELECTED_PROVIDER, key)
            val jarPath = api.sourcePlugin
            if (!jarPath.isNullOrBlank() && jarPath != "built-in") {
                DesktopDataStore.setProfileKey(PreferenceKeys.PREF_LAST_ACTIVE_PLUGIN_JAR, jarPath)
            }
        }

        if (api is LazyPluginProvider) {
            val jarPath = api.sourcePlugin
            if (!jarPath.isNullOrBlank()) {
                val jar = File(jarPath)
                val canonical = try {
                    jar.canonicalPath
                } catch (e: Throwable) {
                    AppLogger.d("ActiveProviderRepo", "Canonical path fallback for ${jar.name}: ${e.message}")
                    jar.absolutePath
                }
                val isAlreadyLoaded = (SandboxedPluginManager.isEnabled() && APIHolder.allProviders.any { it.sourcePlugin == jar.absolutePath || it.sourcePlugin == canonical }) ||
                    ExtensionLoader.isPluginLoaded(jar.absolutePath) || ExtensionLoader.isPluginLoaded(canonical)
                if (jar.exists() && !isAlreadyLoaded && inFlightLoads.add(canonical)) {
                    scope.launch(Dispatchers.IO) {
                        try {
                            if (SandboxedPluginManager.isEnabled()) {
                                SandboxedPluginManager.loadPlugin(jar)
                            } else {
                                com.lagradost.cloudstream3.desktop.repo.PluginUpdateEngine.loadLocalPlugin(jar)
                            }
                            AppLogger.i("Mounted lazy selected plugin on-demand: ${jar.name}")
                            refreshProviders()
                        } catch (e: Throwable) {
                            AppLogger.e("Failed to mount lazy selected plugin ${jar.name}", e)
                        } finally {
                            inFlightLoads.remove(canonical)
                        }
                    }
                }
            }
        }
    }

    override fun setSelectedProviderByName(name: String, sourcePlugin: String?, mainUrl: String?) {
        val all = _allRealProviders.value
        val matched = all.firstOrNull {
            it.name == name && (sourcePlugin == null || it.sourcePlugin == sourcePlugin) && (mainUrl == null || it.mainUrl == mainUrl)
        } ?: all.firstOrNull {
            it.name == name && (sourcePlugin == null || it.sourcePlugin == sourcePlugin)
        } ?: all.firstOrNull { it.name == name }
        if (matched != null) {
            setSelectedProvider(matched)
        } else {
            scope.launch(Dispatchers.IO) {
                if (com.lagradost.cloudstream3.desktop.init.loadPluginForProvider(name)) {
                    refreshProviders()
                    val newlyMatched = _allRealProviders.value.firstOrNull { it.name == name }
                    if (newlyMatched != null) {
                        setSelectedProvider(newlyMatched)
                    }
                }
            }
        }
    }
}
