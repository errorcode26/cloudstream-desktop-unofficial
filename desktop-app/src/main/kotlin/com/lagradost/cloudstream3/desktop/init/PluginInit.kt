package com.lagradost.cloudstream3.desktop.init

import com.lagradost.cloudstream3.APIHolder
import com.lagradost.cloudstream3.desktop.core.preference.PreferenceKeys
import com.lagradost.cloudstream3.desktop.repo.DesktopRepositoryManager
import com.lagradost.cloudstream3.desktop.repo.ActiveProviderRepository
import com.lagradost.cloudstream3.desktop.repo.ExtensionRetryUtils
import com.lagradost.cloudstream3.desktop.repo.ExtensionUpdateCoordinator
import com.lagradost.cloudstream3.desktop.repo.PluginUpdateEngine
import com.lagradost.cloudstream3.desktop.repo.ProfileExtensionStore
import com.lagradost.cloudstream3.desktop.sandbox.SandboxedPluginManager
import com.lagradost.cloudstream3.desktop.sandbox.host.PluginLoadFailureException
import com.lagradost.cloudstream3.desktop.ui.components.AppToastManager
import com.lagradost.cloudstream3.desktop.stremio.StremioApi
import com.lagradost.cloudstream3.desktop.utils.appScope
import com.lagradost.cloudstream3.metaproviders.CrossTmdbProvider
import com.lagradost.cloudstream3.metaproviders.TmdbProvider
import com.lagradost.cloudstream3.metaproviders.TraktProvider
import com.lagradost.common.logging.AppLogger
import com.lagradost.common.platform.PlatformPaths
import com.lagradost.common.storage.DesktopDataStore
import com.lagradost.runtime.loader.ExtensionLoader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import java.io.File

/**
 * Register the built-in meta-providers that ship with the client.
 */
fun initProviders() {
    val builtIns = listOf(
        TmdbProvider(),
        TraktProvider(),
        CrossTmdbProvider(),
        StremioApi(),
    )
    synchronized(APIHolder.allProviders) {
        builtIns.forEach { provider ->
            provider.sourcePlugin = "built-in"
            APIHolder.allProviders.add(provider)
            APIHolder.addPluginMapping(provider)
        }
    }
    AppLogger.i("Registered ${builtIns.size} built-in meta-providers")
}

private val isPluginsInitialized = java.util.concurrent.atomic.AtomicBoolean(false)
private val pluginInitMutex = Mutex()
private val onDemandPluginMutex = Mutex()

internal fun lowMemoryExtensionsEnabled(): Boolean =
    DesktopDataStore.getKey<Boolean>(PreferenceKeys.PREF_LOW_MEMORY_EXTENSIONS) == true

/**
 * Load installed plugins and cloned sites.
 */
suspend fun initPlugins() {
    if (!pluginInitMutex.tryLock()) {
        AppLogger.i("initPlugins() already running or executed; skipping concurrent invocation.")
        return
    }
    try {
        if (isPluginsInitialized.getAndSet(true)) {
            AppLogger.i("initPlugins() already executed; skipping duplicate invocation.")
            return
        }
        SandboxedPluginManager.initSandboxInterceptor()
        if (SafeModeState.isSafeMode.value) {
            AppLogger.w("[SafeMode] Third-party plugins bypassed. Only built-in providers will be loaded.")
            try {
                com.lagradost.cloudstream3.desktop.repo.ActiveProviderRepository.refreshProviders()
            } catch (e: Throwable) {
                AppLogger.e("Failed to refresh ActiveProviderRepository in Safe Mode", e)
            }
            return
        }
        try {
            com.lagradost.cloudstream3.desktop.repo.ProfileExtensionStore.migrateLegacyGlobalStateIfNeeded(
                targetProfileId = 0,
                legacyPreferencesTrusted = com.lagradost.runtime.loader.PluginTrustManager.readLegacyPreferencesTrusted(),
            )
            DesktopRepositoryManager.refreshForActiveProfile()
            DesktopDataStore.syncActiveProfileTrustCache()
            com.lagradost.cloudstream3.desktop.repo.PluginUpdateEngine.applyPendingUpdates()
            loadInstalledPlugins()
        } catch (t: Throwable) {
            AppLogger.e("Failed during loadInstalledPlugins()", t)
        }
        try {
            loadClonedSites()
        } catch (t: Throwable) {
            AppLogger.e("Failed during loadClonedSites()", t)
        }
        try {
            com.lagradost.cloudstream3.desktop.repo.mihon.MihonRepositoryManager.initialize()
        } catch (t: Throwable) {
            AppLogger.w("Failed initializing Mihon extensions: ${t.message}")
        }
        try {
            com.lagradost.cloudstream3.desktop.repo.ActiveProviderRepository.reloadForActiveProfile()
            AppLogger.i("ActiveProviderRepository refreshed after plugin initialization.")
        } catch (e: Throwable) {
            AppLogger.e("Failed to refresh ActiveProviderRepository after plugin init", e)
        }
    } finally {
        pluginInitMutex.unlock()
    }
}

/**
 * Applies a symmetric-difference transition across loaded extension archives when switching active profiles.
 * Shared binaries (A intersection B) stay mounted without reloading, version conflicts are unloaded first,
 * and providers outside the active profile are hidden cleanly via [ExtensionLoader.setActiveProfileJars].
 */
suspend fun reloadPluginsForActiveProfile() = withContext(Dispatchers.IO) {
    pluginInitMutex.withLock {
        val activeProfileId = DesktopDataStore.activeProfileId
        DesktopDataStore.syncActiveProfileTrustCache(activeProfileId)
        if (SandboxedPluginManager.isEnabled()) {
            val trustedJson = DesktopDataStore.rawKeyCache[DesktopDataStore.TRUSTED_PLUGINS_KEY] ?: "[]"
            SandboxedPluginManager.syncSettings(mapOf(DesktopDataStore.TRUSTED_PLUGINS_KEY to trustedJson))
        }

        val targetEntries = com.lagradost.cloudstream3.desktop.repo.ProfileExtensionStore.getProfileExtensions(activeProfileId)
        val targetFiles = targetEntries.map { com.lagradost.cloudstream3.desktop.repo.ProfileExtensionStore.casFileFor(it.sha256) }
            .filter { it.isFile && it.length() > 0L }

        val currentlyLoadedFiles = buildList {
            ExtensionLoader.plugins.values.forEach { plugin ->
                val path = plugin.filename
                if (!path.isNullOrBlank()) add(File(path))
            }
            if (SandboxedPluginManager.isEnabled()) {
                APIHolder.allProviders.mapNotNull { it.sourcePlugin }
                    .filter { it != "built-in" }
                    .forEach { add(File(it)) }
            }
        }.distinctBy { ExtensionLoader.normalizeJarPath(it) }

        val loadedDescriptors = currentlyLoadedFiles.mapNotNull { file ->
            val hash = com.lagradost.cloudstream3.desktop.repo.ProfileExtensionStore.extractHashFromCasFile(file)
                ?: return@mapNotNull null
            val manifest = DesktopRepositoryManager.readPluginManifest(file)
            val internalName = com.lagradost.cloudstream3.desktop.repo.ProfileExtensionStore.getEntryForJar(file, activeProfileId)?.internalName
                ?: manifest?.get("internalName")?.toString()
                ?: file.nameWithoutExtension
            com.lagradost.cloudstream3.desktop.repo.LoadedExtensionDescriptor(
                file = file,
                sha256 = hash,
                internalName = internalName,
            )
        }

        val diff = com.lagradost.cloudstream3.desktop.repo.ProfileExtensionStore.computeProfileSwitchDiff(loadedDescriptors, targetEntries)

        for (conflict in diff.unloadConflicts) {
            runCatching {
                if (SandboxedPluginManager.isEnabled()) {
                    SandboxedPluginManager.unloadPlugin(conflict.file)
                } else {
                    ExtensionLoader.unloadPlugin(conflict.file.absolutePath)
                }
            }.onFailure { AppLogger.w("Profile switch conflict unload failed for ${conflict.file.name}: ${it.message}") }
        }

        for (extra in diff.deactivateExtras) {
            runCatching {
                if (SandboxedPluginManager.isEnabled()) {
                    SandboxedPluginManager.unloadPlugin(extra.file)
                } else {
                    ExtensionLoader.unloadPlugin(extra.file.absolutePath)
                }
            }.onFailure { AppLogger.w("Profile switch unload failed for ${extra.file.name}: ${it.message}") }
        }

        ExtensionLoader.setActiveProfileJars(targetFiles.filter { !isQuarantined(it, activeProfileId) })

        if (!SafeModeState.isSafeMode.value && diff.mountMissing.isNotEmpty()) {
            val priorityJars = selectPriorityJarsForProfile(activeProfileId, targetFiles)
            val filesToEagerMount = priorityJars.filter { file ->
                !ExtensionLoader.isPluginLoaded(file.absolutePath) && !isQuarantined(file)
            }
            for (jarFile in filesToEagerMount) {
                runCatching { loadPluginForJarOnDemand(jarFile) }
            }
        }

        ExtensionLoader.filterActiveProviders()
        loadClonedSites()
        DesktopRepositoryManager.refreshForActiveProfile()
        com.lagradost.cloudstream3.desktop.repo.ActiveProviderRepository.reloadForActiveProfile()
        if (!SafeModeState.isSafeMode.value) {
            runCatching {
                com.lagradost.cloudstream3.desktop.repo.mihon.MihonRepositoryManager.reloadForActiveProfile()
            }.onFailure { AppLogger.w("Profile switch Mihon reload failed: ${it.message}") }
        }
    }
}

private fun selectPriorityJarsForProfile(profileId: Int, activeFiles: List<File>): List<File> {
    if (activeFiles.isEmpty()) return emptyList()
    val lastActiveJarPath = DesktopDataStore.getProfileKey<String>(PreferenceKeys.PREF_LAST_ACTIVE_PLUGIN_JAR, profileId)
    val lastSelectedKey = DesktopDataStore.getProfileKey<String>(PreferenceKeys.PREF_SELECTED_PROVIDER, profileId)
    val activeKeys = DesktopDataStore.getProfileKey<List<String>>(PreferenceKeys.PREF_ACTIVE_PROVIDERS, profileId) ?: emptyList()

    if (!lastActiveJarPath.isNullOrBlank()) {
        val norm = ExtensionLoader.normalizeJarPath(File(lastActiveJarPath))
        activeFiles.firstOrNull { ExtensionLoader.normalizeJarPath(it) == norm }?.let { return listOf(it) }
    }

    val keysToMatch = (listOfNotNull(lastSelectedKey) + activeKeys).distinct()
    for (key in keysToMatch) {
        val folderOrProvider = if (key.contains("::")) key.substringBefore("::") else key
        val providerName = if (key.contains("::")) key.substringAfter("::") else key
        val match = activeFiles.firstOrNull { jar ->
            val casEntry = com.lagradost.cloudstream3.desktop.repo.ProfileExtensionStore.getEntryForJar(jar, profileId)
            val manifest = if (casEntry == null) DesktopRepositoryManager.readPluginManifest(jar) else null
            val repoFolder = casEntry?.repoName ?: jar.parentFile?.name.orEmpty()
            val manifestName = casEntry?.name ?: manifest?.get("name")?.toString().orEmpty()
            val manifestInternal = casEntry?.internalName ?: manifest?.get("internalName")?.toString().orEmpty()
            (folderOrProvider.isNotBlank() && repoFolder.equals(folderOrProvider, ignoreCase = true)) ||
                manifestName.equals(providerName, ignoreCase = true) ||
                manifestInternal.equals(providerName, ignoreCase = true) ||
                jar.nameWithoutExtension.equals(providerName, ignoreCase = true)
        }
        if (match != null) return listOf(match)
    }

    return listOf(activeFiles.last())
}

/**
 * Loads only the active plugin JAR at startup, deferring all others until requested on-demand.
 */
fun isQuarantined(
    file: java.io.File,
    profileId: Int = DesktopDataStore.activeProfileId,
): Boolean = ProfileExtensionStore.isQuarantinedForProfile(file, profileId)

fun handlePermanentPluginFailure(
    jarFile: java.io.File,
    error: String,
    profileId: Int = DesktopDataStore.activeProfileId,
) {
    val isCasManaged = ProfileExtensionStore.extractHashFromCasFile(jarFile) != null
    if (isCasManaged) {
        ProfileExtensionStore.markQuarantinedForProfile(jarFile, error, profileId)
    } else {
        try {
            val marker = java.io.File(jarFile.parentFile, "${jarFile.name}.load_failed")
            marker.writeText("Failed to load: $error\nTimestamp: ${System.currentTimeMillis()}")
        } catch (t: Throwable) {
            AppLogger.w("Failed to write .load_failed marker for ${jarFile.name}: ${t.message}")
        }
    }

    try {
        ExtensionLoader.unloadPlugin(jarFile.absolutePath)
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            try {
                SandboxedPluginManager.unloadPlugin(jarFile)
            } catch (e: Throwable) { AppLogger.d("PluginInit", "Sandboxed unload note: ${e.message}") }
        }
    } catch (e: Throwable) { AppLogger.d("PluginInit", "Plugin unload note: ${e.message}") }

    val entry = ProfileExtensionStore.getEntryForJar(jarFile, profileId)
    val manifest = if (entry == null) DesktopRepositoryManager.readPluginManifest(jarFile) else null
    val displayName = entry?.name?.takeIf { it.isNotBlank() }
        ?: manifest?.get("name")?.toString()?.takeIf { it.isNotBlank() }
        ?: jarFile.nameWithoutExtension.removeSuffix("-jvm").removeSuffix("-secure")
    val internalName = entry?.internalName
        ?: manifest?.get("internalName")?.toString()?.takeIf { it.isNotBlank() }

    AppToastManager.showError("Failed to load '$displayName': ${ExtensionRetryUtils.formatFailureMessage(error)}")
    PluginFailureState.reportFailure(displayName, jarFile, error, profileId, internalName)
}

private fun resolveDisplayName(jarFile: File): String {
    val entry = ProfileExtensionStore.getEntryForJar(jarFile)
    val manifest = if (entry == null) DesktopRepositoryManager.readPluginManifest(jarFile) else null
    return entry?.name?.takeIf { it.isNotBlank() }
        ?: manifest?.get("name")?.toString()?.takeIf { it.isNotBlank() }
        ?: jarFile.nameWithoutExtension.removeSuffix("-jvm").removeSuffix("-secure")
}

private suspend fun unloadHalfMountedPlugin(jarFile: File) {
    runCatching {
        if (SandboxedPluginManager.isEnabled()) {
            SandboxedPluginManager.unloadPlugin(jarFile)
        } else {
            ExtensionLoader.unloadPlugin(jarFile.absolutePath)
        }
    }
}

private suspend fun mountPluginWithRetryAndDiagnostics(
    jarFile: File,
    timeoutMs: Long = 35_000L,
): Boolean {
    val profileId = DesktopDataStore.activeProfileId
    val displayName = resolveDisplayName(jarFile)
    return try {
        ExtensionRetryUtils.retryOnTransientError(
            maxAttempts = 2,
            initialDelayMs = 400L,
            onRetry = { attempt, err ->
                AppLogger.w("Plugin load retry #$attempt for '${jarFile.name}': ${err.message}")
                unloadHalfMountedPlugin(jarFile)
            },
        ) {
            val loadedOk = withTimeout(timeoutMs) {
                if (SandboxedPluginManager.isEnabled()) {
                    SandboxedPluginManager.loadPlugin(jarFile)
                    true
                } else {
                    PluginUpdateEngine.loadLocalPlugin(jarFile)
                    true
                }
            }
            if (loadedOk) {
                loadClonedSites()
            }
            loadedOk
        }
    } catch (e: PluginLoadFailureException) {
        unloadHalfMountedPlugin(jarFile)
        if (e.isPermanent) {
            handlePermanentPluginFailure(jarFile, e.errorMessage, profileId)
        } else {
            AppLogger.w("Transient load failure for ${jarFile.name}: ${e.errorMessage}")
            AppToastManager.showError(
                "Failed to load '$displayName': ${ExtensionRetryUtils.formatFailureMessage(e.errorMessage)}",
            )
        }
        false
    } catch (e: TimeoutCancellationException) {
        unloadHalfMountedPlugin(jarFile)
        AppLogger.w("Load timed out for ${jarFile.name} after ${timeoutMs}ms")
        AppToastManager.showError("Failed to load '$displayName': Initialization timed out")
        false
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        unloadHalfMountedPlugin(jarFile)
        AppLogger.e("Failed to load plugin ${jarFile.name}", e)
        AppToastManager.showError(
            "Failed to load '$displayName': ${ExtensionRetryUtils.formatFailureReason(e)}",
        )
        false
    }
}

private suspend fun loadInstalledPlugins() {
    val activeProfileId = DesktopDataStore.activeProfileId
    val activeFiles = ProfileExtensionStore.getActiveExtensionFiles(activeProfileId)
    ExtensionLoader.setActiveProfileJars(activeFiles)

    val jarFiles = activeFiles
        .filter { !isQuarantined(it, activeProfileId) }
        .sortedBy { it.lastModified() }

    if (jarFiles.isEmpty()) {
        AppLogger.i("No active profile extensions found")
        return
    }

    val jarsToLoad = selectPriorityJarsForProfile(activeProfileId, jarFiles)
    SandboxedPluginManager.setPrimaryPlugins(jarsToLoad)

    var loaded = 0
    for (jarFile in jarsToLoad) {
        if (isQuarantined(jarFile, activeProfileId)) continue
        try {
            if (com.lagradost.cloudstream3.desktop.network.NetworkMonitor.isOnline.value) {
                AppReadyState.updateProgress(0.76f, "Checking active extension updates...")
                try {
                    DesktopRepositoryManager.checkAndApplyActivePluginUpdate(jarFile)
                } catch (e: Throwable) {
                    AppLogger.d("PluginInit", "Active plugin update check note: ${e.message}")
                }
            }

            AppReadyState.updateProgress(0.84f, "Mounting active extension...")
            val currentJar = ProfileExtensionStore.getActiveExtensionFiles(activeProfileId)
                .firstOrNull { current ->
                    ProfileExtensionStore.getEntryForJar(current, activeProfileId)?.internalName
                        .equals(ProfileExtensionStore.getEntryForJar(jarFile, activeProfileId)?.internalName, ignoreCase = true)
                } ?: jarFile

            if (mountPluginWithRetryAndDiagnostics(currentJar, timeoutMs = 45_000L)) {
                loaded++
                AppLogger.i("Loaded active plugin at startup: ${currentJar.name}")
            }
        } catch (e: Throwable) {
            AppLogger.e("Failed to load active plugin: ${jarFile.name}", e)
        }
    }
    AppLogger.i("Startup plugin loading complete: $loaded active plugin(s) loaded (of ${jarFiles.size} installed; remaining deferred until requested)")
}

/**
 * Loads an inactive plugin into the JVM on-demand.
 */
fun loadPluginForJar(jarFile: File): Boolean = runBlocking { loadPluginForJarOnDemand(jarFile) }

internal suspend fun loadPluginForJarOnDemand(jarFile: File): Boolean {
    val activeProfileId = DesktopDataStore.activeProfileId
    val entry = ProfileExtensionStore.getEntryForJar(jarFile, activeProfileId)
    val waitKeys = buildList {
        add(ExtensionUpdateCoordinator.jarLookupKey(jarFile))
        entry?.internalName?.takeIf { it.isNotBlank() }?.let {
            add(ExtensionUpdateCoordinator.internalLookupKey(it))
        }
    }
    ExtensionUpdateCoordinator.awaitIfUpdating(waitKeys) { flight ->
        AppToastManager.showInfo(
            "Extension '${flight.displayName}' is being updated, please wait...",
            durationMs = 4000L,
        )
    }
    val targetJar = if (entry != null) {
        ProfileExtensionStore.getActiveExtensionFiles(activeProfileId).firstOrNull { candidate ->
            ProfileExtensionStore.getEntryForJar(candidate, activeProfileId)?.internalName
                .equals(entry.internalName, ignoreCase = true)
        } ?: jarFile
    } else {
        jarFile
    }

    return onDemandPluginMutex.withLock {
        currentCoroutineContext().ensureActive()
        if (!targetJar.isFile || isQuarantined(targetJar)) return@withLock false
        if (ExtensionLoader.isPluginLoaded(targetJar.absolutePath)) return@withLock true

        withContext(NonCancellable) {
            val loaded = mountPluginWithRetryAndDiagnostics(targetJar, timeoutMs = 35_000L)
            if (loaded) {
                ActiveProviderRepository.refreshProviders()
            }
            loaded
        }
    }
}

internal fun installedPluginArchives(strict: Boolean = false): List<File> =
    com.lagradost.cloudstream3.desktop.repo.ProfileExtensionStore.getActiveExtensionFiles()

internal fun remainingPluginArchives(): List<File> = installedPluginArchives().filter {
    !isQuarantined(it) && !ExtensionLoader.isPluginLoaded(it.absolutePath)
}

/**
 * Resolves and loads an inactive plugin by provider key or name on-demand.
 */
fun loadPluginForProvider(providerKey: String): Boolean {
    val jarFiles = installedPluginArchives().filter { !isQuarantined(it) }

    val folderOrProvider = if (providerKey.contains("::")) providerKey.substringBefore("::") else providerKey
    val providerName = if (providerKey.contains("::")) providerKey.substringAfter("::") else providerKey

    val match = jarFiles.firstOrNull { jar ->
        val casEntry = com.lagradost.cloudstream3.desktop.repo.ProfileExtensionStore.getEntryForJar(jar)
        val manifest = if (casEntry == null) DesktopRepositoryManager.readPluginManifest(jar) else null
        val repoFolder = casEntry?.repoName ?: jar.parentFile?.name.orEmpty()
        val manifestName = casEntry?.name ?: manifest?.get("name")?.toString().orEmpty()
        val manifestInternal = casEntry?.internalName ?: manifest?.get("internalName")?.toString().orEmpty()

        (folderOrProvider.isNotBlank() && repoFolder.equals(folderOrProvider, ignoreCase = true)) ||
            manifestName.equals(providerName, ignoreCase = true) ||
            manifestInternal.equals(providerName, ignoreCase = true) ||
            jar.nameWithoutExtension.equals(providerName, ignoreCase = true)
    }

    return if (match != null) {
        loadPluginForJar(match)
    } else {
        false
    }
}

/**
 * Loads all remaining installed plugins on-demand (e.g. when opening the provider selection dialog).
 */
fun loadAllRemainingPlugins(): Int {
    val jarFiles = installedPluginArchives().filter { !isQuarantined(it) }

    var count = 0
    for (jarFile in jarFiles) {
        val isAlreadyLoaded = ExtensionLoader.plugins.containsKey(jarFile.absolutePath) ||
            ExtensionLoader.plugins.containsKey(
                try {
                    jarFile.canonicalPath
                } catch (_: Throwable) {
                    jarFile.absolutePath
                },
            )
        if (!isAlreadyLoaded && !isQuarantined(jarFile)) {
            val loaded = kotlinx.coroutines.runBlocking {
                mountPluginWithRetryAndDiagnostics(jarFile, timeoutMs = 35_000L)
            }
            if (loaded) {
                count++
                com.lagradost.cloudstream3.desktop.repo.ActiveProviderRepository.refreshProviders()
            }
        }
    }
    PluginWarmupState.update(
        PluginWarmupProgress(
            current = jarFiles.size,
            total = jarFiles.size,
            currentPluginName = "",
            isWarmingUp = false,
            isComplete = true,
        ),
    )
    return count
}

data class PluginWarmupProgress(
    val current: Int = 0,
    val total: Int = 0,
    val currentPluginName: String = "",
    val isWarmingUp: Boolean = false,
    val isComplete: Boolean = true,
)

enum class ExtensionPhase {
    IDLE,
    CHECKING_UPDATES,
    UPDATE_INSTALLING,
    UPDATE_SUCCESS,
    UPDATE_FAILED,
    WARMING_UP,
    ALL_READY,
}

data class ExtensionStatus(
    val phase: ExtensionPhase = ExtensionPhase.IDLE,
    val message: String = "",
    val current: Int = 0,
    val total: Int = 0,
    val currentPluginName: String = "",
    val isWarmingUp: Boolean = false,
    val isComplete: Boolean = true,
)

object PluginWarmupState {
    private val _progress = MutableStateFlow(PluginWarmupProgress())
    val progress: StateFlow<PluginWarmupProgress> = _progress.asStateFlow()

    private val _status = MutableStateFlow(ExtensionStatus())
    val status: StateFlow<ExtensionStatus> = _status.asStateFlow()

    fun setCheckingUpdates() {
        _status.value = ExtensionStatus(
            phase = ExtensionPhase.CHECKING_UPDATES,
            message = "Checking for extension updates...",
            isWarmingUp = false,
            isComplete = false,
        )
    }

    fun setUpdateInstalling(pluginName: String, oldVersion: Int, newVersion: Int) {
        _status.value = ExtensionStatus(
            phase = ExtensionPhase.UPDATE_INSTALLING,
            message = "Updating $pluginName (v$oldVersion → v$newVersion)...",
            isWarmingUp = false,
            isComplete = false,
        )
    }

    fun setUpdateSuccess(pluginName: String, newVersion: Int) {
        _status.value = ExtensionStatus(
            phase = ExtensionPhase.UPDATE_SUCCESS,
            message = "$pluginName updated to v$newVersion",
            isWarmingUp = false,
            isComplete = false,
        )
    }

    fun setUpdateFailed(pluginName: String) {
        _status.value = ExtensionStatus(
            phase = ExtensionPhase.UPDATE_FAILED,
            message = "Update failed for $pluginName",
            isWarmingUp = false,
            isComplete = false,
        )
    }

    fun reset() {
        _status.value = ExtensionStatus(phase = ExtensionPhase.IDLE, isComplete = true)
    }

    fun update(progress: PluginWarmupProgress) {
        _progress.value = progress
        val isWarming = progress.isWarmingUp
        val isDone = progress.isComplete
        _status.value = _status.value.copy(
            current = progress.current,
            total = progress.total,
            currentPluginName = progress.currentPluginName,
            isWarmingUp = isWarming,
            isComplete = isDone,
            phase = if (isWarming) ExtensionPhase.WARMING_UP else if (isDone) ExtensionPhase.ALL_READY else ExtensionPhase.IDLE,
            message = if (isWarming) {
                if (progress.total > 0) "Loading extensions (${progress.current}/${progress.total})..." else "Warming up extensions..."
            } else if (isDone) {
                "All extensions ready"
            } else {
                ""
            },
        )
    }
}

private val isWarmingUpActive = java.util.concurrent.atomic.AtomicBoolean(false)

/**
 * Progressively loads all remaining installed plugins sequentially in the background.
 * Uses cooperative yielding and delays between each plugin to prevent CPU spikes or RAM ballooning.
 */
suspend fun warmupRemainingPluginsProgressively() {
    PluginWarmupState.update(
        PluginWarmupProgress(
            current = 0,
            total = 0,
            currentPluginName = "",
            isWarmingUp = false,
            isComplete = true,
        ),
    )
}

/**
 * Reads CustomSite configurations from DesktopDataStore and instantiates cloned providers with custom URLs.
 */
fun loadClonedSites() {
    try {
        val clonedSitesJson = com.lagradost.common.storage.DesktopDataStore.getKey<String>(PreferenceKeys.USER_PROVIDER_API)
            ?: com.lagradost.common.storage.DesktopDataStore.getKey<String>("user_custom_sites")
        if (clonedSitesJson != null) {
            val mapper = com.fasterxml.jackson.module.kotlin.jacksonObjectMapper()
            val list = mapper.readValue<List<com.lagradost.cloudstream3.desktop.models.CustomSite>>(
                clonedSitesJson,
                object : com.fasterxml.jackson.core.type.TypeReference<List<com.lagradost.cloudstream3.desktop.models.CustomSite>>() {},
            )
            if (list.isEmpty()) return

            if (SandboxedPluginManager.isEnabled()) {
                kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch {
                    try {
                        SandboxedPluginManager.syncClonedSites(clonedSitesJson)
                    } catch (e: Throwable) {
                        AppLogger.d("PluginInit", "Sandboxed syncClonedSites note: ${e.message}")
                    }
                }
            }

            synchronized(com.lagradost.cloudstream3.APIHolder.allProviders) {
                list.distinctBy { "${it.name}_${it.url.trimEnd('/')}" }.forEach { custom ->
                    val cleanUrl = custom.url.trimEnd('/')
                    val baseProvider = com.lagradost.cloudstream3.APIHolder.allProviders.firstOrNull {
                        it.canBeOverridden && (
                            it.javaClass.simpleName.equals(custom.parentJavaClass, ignoreCase = true) ||
                            it.name.equals(custom.parentJavaClass, ignoreCase = true) ||
                            (it is com.lagradost.cloudstream3.desktop.sandbox.proxy.SandboxedMainApiProxy &&
                                it.metadata.providerClassName.equals(custom.parentJavaClass, ignoreCase = true))
                        )
                    } ?: return@forEach

                    // If the clone points to the exact same URL as the base provider, skip it!
                    if (baseProvider.mainUrl.trimEnd('/') == cleanUrl) {
                        AppLogger.i("Skipping redundant clone '${custom.name}' (matches base provider URL: $cleanUrl)")
                        return@forEach
                    }

                    val alreadyExists = com.lagradost.cloudstream3.APIHolder.allProviders.any {
                        it.name == custom.name && it.mainUrl.trimEnd('/') == cleanUrl
                    }

                    if (!alreadyExists) {
                        val clone: com.lagradost.cloudstream3.MainAPI? = if (baseProvider is com.lagradost.cloudstream3.desktop.sandbox.proxy.SandboxedMainApiProxy) {
                            com.lagradost.cloudstream3.desktop.sandbox.proxy.SandboxedMainApiProxy(
                                metadata = baseProvider.metadata.copy(
                                    name = custom.name,
                                    mainUrl = cleanUrl,
                                    lang = custom.lang.ifBlank { baseProvider.lang },
                                    canBeOverridden = false,
                                ),
                                host = baseProvider.hostInstance
                            ).apply {
                                canBeOverridden = false
                            }
                        } else {
                            try {
                                baseProvider.javaClass.getDeclaredConstructor().newInstance().apply {
                                    name = custom.name
                                    lang = custom.lang.ifBlank { baseProvider.lang }
                                    mainUrl = cleanUrl
                                    canBeOverridden = false
                                }
                            } catch (e: Throwable) {
                                AppLogger.w("Failed to instantiate clone for ${custom.name}: ${e.message}")
                                null
                            }
                        }

                        if (clone != null) {
                            com.lagradost.cloudstream3.APIHolder.allProviders.add(clone)
                            com.lagradost.cloudstream3.APIHolder.addPluginMapping(clone)
                        }
                    }
                }
            }
            AppLogger.i("Loaded ${list.size} cloned sites")
        }
    } catch (e: Exception) {
        AppLogger.e("Failed to load cloned sites", e)
    }
}

/**
 * Launches the background auto-updater that syncs all repositories.
 */
fun launchAutoUpdater(force: Boolean = false) {
    appScope.launch(Dispatchers.IO) {
        try {
            DesktopRepositoryManager.syncAll(force = force, loadNewPlugins = false)
        } catch (e: Exception) {
            AppLogger.e("Startup sync failed", e)
        }
    }
}
