package com.lagradost.cloudstream3.desktop.ui.screens.extensions

import com.lagradost.cloudstream3.desktop.core.preference.PreferenceKeys
import com.lagradost.cloudstream3.desktop.di.AppContainerHolder
import com.lagradost.cloudstream3.desktop.domain.plugins.interactor.*
import com.lagradost.cloudstream3.desktop.domain.plugins.repository.PluginRepository
import com.lagradost.cloudstream3.desktop.repo.DesktopRepositoryManager
import com.lagradost.cloudstream3.desktop.repo.ActiveProviderRepository
import com.lagradost.cloudstream3.desktop.repo.PluginFileUtils
import com.lagradost.cloudstream3.desktop.repo.SitePlugin
import com.lagradost.cloudstream3.desktop.ui.base.BaseMviViewModel
import com.lagradost.cloudstream3.desktop.ui.screens.extensions.contract.ExtensionsUiEffect
import com.lagradost.cloudstream3.desktop.ui.screens.extensions.contract.ExtensionsUiEvent
import com.lagradost.cloudstream3.desktop.ui.screens.extensions.contract.ExtensionsUiState
import com.lagradost.cloudstream3.desktop.sandbox.SandboxedPluginManager
import com.lagradost.common.storage.DesktopDataStore
import com.lagradost.runtime.loader.ExtensionLoader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File

private val REPO_CLEAN_REGEX = Regex("[^a-zA-Z0-9.-]")
private const val PROFILE_SCOPE_BANNER_DISMISSED = "extensions_profile_scope_banner_dismissed"

data class LocalPlugin(
    val file: File,
    val name: String,
    val internalName: String,
    val version: Int,
    val iconUrl: String?,
    val repoName: String,
    val language: String?,
    val tvTypes: List<String>?,
    val description: String? = null,
    val fileSize: Long = 0L,
)

class ExtensionsViewModel(
    private val pluginRepo: PluginRepository = AppContainerHolder.container.pluginRepository,
    private val getPluginRepositories: GetPluginRepositories = GetPluginRepositories(pluginRepo),
    private val addPluginRepository: AddPluginRepository = AddPluginRepository(pluginRepo),
    private val removePluginRepository: RemovePluginRepository = RemovePluginRepository(pluginRepo),
    private val getAvailablePlugins: GetAvailablePlugins = GetAvailablePlugins(pluginRepo),
    private val installPluginUseCase: InstallPlugin = InstallPlugin(pluginRepo),
    private val syncPluginRepositories: SyncPluginRepositories = SyncPluginRepositories(pluginRepo),
    private val getPluginIconUseCase: GetPluginIcon = GetPluginIcon(pluginRepo),
) : BaseMviViewModel<ExtensionsUiState, ExtensionsUiEvent, ExtensionsUiEffect>(
    initialState = ExtensionsUiState(
        activeProfileName = com.lagradost.cloudstream3.desktop.profile.ProfileManager.activeProfile.value.name,
    ),
) {
    private var syncJob: kotlinx.coroutines.Job? = null
    private var refreshJob: kotlinx.coroutines.Job? = null
    init {
        viewModelScope.launch {
            com.lagradost.cloudstream3.desktop.profile.ProfileManager.activeProfile.collect { profile ->
                updateState { copy(activeProfileName = profile.name, inspectedRepoName = null) }
                refreshInstalled()
                loadPluginsFromManager()
            }
        }
        viewModelScope.launch {
            getPluginRepositories.subscribe().collect { repos ->
                updateState { copy(savedRepositories = repos) }
                loadPluginsFromManager()
            }
        }
        viewModelScope.launch {
            getPluginIconUseCase.subscribeIcons().collect { icons ->
                updateState { copy(remotePluginIcons = icons) }
            }
        }
        viewModelScope.launch {
            pluginRepo.syncGeneration.collect { gen ->
                val allPlugins = getAvailablePlugins.get()
                updateState { copy(syncGeneration = gen, plugins = allPlugins) }
                refreshInstalled()
            }
        }
        // Immediately populate both the Catalog and Installed tabs from local cache (0ms instant render)
        viewModelScope.launch(Dispatchers.IO) {
            val dismissed = DesktopDataStore.getKey<Boolean>(PROFILE_SCOPE_BANNER_DISMISSED) == true
            updateState { copy(showProfileScopeBanner = !dismissed) }
            loadPluginsFromManager()
            refreshInstalled()
        }
        viewModelScope.launch(Dispatchers.IO) {
            com.lagradost.common.storage.DesktopDataStore.pluginUpdatesFlow.collect {
                val history = com.lagradost.common.storage.DesktopDataStore.getUpdatesHistory()
                updateState { copy(updatesHistory = history) }
            }
        }
    }

    override fun handleEvent(event: ExtensionsUiEvent) {
        when (event) {
            is ExtensionsUiEvent.OnFetchPlugins -> fetchPlugins()
            is ExtensionsUiEvent.OnLoadPluginsFromManager -> loadPluginsFromManager()
            is ExtensionsUiEvent.OnRefreshInstalled -> refreshInstalled()
            is ExtensionsUiEvent.OnDismissProfileScopeBanner -> {
                updateState { copy(showProfileScopeBanner = false) }
                viewModelScope.launch(Dispatchers.IO) {
                    DesktopDataStore.setKey(PROFILE_SCOPE_BANNER_DISMISSED, true)
                }
            }
            is ExtensionsUiEvent.OnInspectRepository -> inspectRepository(event.repoName)
            is ExtensionsUiEvent.OnSetBrowseRepoFilter -> updateState { copy(browseRepoFilter = event.repoNames) }
            is ExtensionsUiEvent.OnInstallPlugin -> installPlugins(listOf(event.repoName to event.plugin), singleDirectPrompt = true)
            is ExtensionsUiEvent.OnInstallPlugins -> installPlugins(event.items, singleDirectPrompt = false)
            is ExtensionsUiEvent.OnUninstallPlugins -> uninstallPlugins(event.plugins)
            is ExtensionsUiEvent.OnUninstallCatalogPlugins -> uninstallCatalogPlugins(event.items)
            is ExtensionsUiEvent.OnUninstallByInternalName -> uninstallByInternalName(event.internalName)
            is ExtensionsUiEvent.OnUninstallPlugin -> uninstallPlugin(event.repoName, event.internalName)
            is ExtensionsUiEvent.OnLoadLocalPlugin -> loadLocalPlugin(event.file)
            is ExtensionsUiEvent.OnRemoveRepository -> removeRepository(event.url)
            is ExtensionsUiEvent.OnRemoveRepositories -> removeRepositories(event.urls)
            is ExtensionsUiEvent.OnClearBypass -> clearBypass()
            is ExtensionsUiEvent.OnClearBatchBypass -> updateState { copy(pluginsRequiringBatchBypass = emptyList(), isDialogInstalling = false) }
            is ExtensionsUiEvent.OnBypassSecurityAndInstall -> bypassSecurityAndInstall(event.repoName, event.plugin)
            is ExtensionsUiEvent.OnBypassSecurityAndInstallAll -> bypassSecurityAndInstallAll()
            is ExtensionsUiEvent.OnClearPermissionRequest -> clearPermissionRequest()
            is ExtensionsUiEvent.OnGrantPermissionAndInstall -> grantPermissionAndInstall(event.repoName, event.plugin, event.permissionName)
            is ExtensionsUiEvent.OnAddRepositoryFromInput -> addRepositoryFromInput(event.input)
            is ExtensionsUiEvent.OnSyncAllRepos -> syncAllRepos()
            is ExtensionsUiEvent.OnSyncRepositories -> syncRepositories(event.urls)
            is ExtensionsUiEvent.OnClearUpdateHistory -> clearUpdateHistory()
            is ExtensionsUiEvent.OnReloadPluginAfterSettings -> reloadPluginAfterSettings(event.file, event.pluginName)
            is ExtensionsUiEvent.OnAddStremioAddon -> addStremioAddon(event.url)
            is ExtensionsUiEvent.OnClearStremioAddonStatus -> clearStremioAddonStatus()
            is ExtensionsUiEvent.OnRemoveStremioAddon -> removeStremioAddon(event.manifestUrl)
            is ExtensionsUiEvent.OnSetStremioAddonEnabled -> setStremioAddonEnabled(event.manifestUrl, event.enabled)
            is ExtensionsUiEvent.OnRefreshStremioAddon -> refreshStremioAddon(event.manifestUrl)
            is ExtensionsUiEvent.OnMoveStremioAddon -> moveStremioAddon(event.fromIndex, event.toIndex)
        }
    }

    private fun addRepositoryFromInput(input: String) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val addedRepos = addPluginRepository.await(input)
                if (!addedRepos.isNullOrEmpty()) {
                    val repoNames = addedRepos.take(2).joinToString { it.name } + if (addedRepos.size > 2) " and ${addedRepos.size - 2} more" else ""
                    val allPlugins = getAvailablePlugins.get()
                    updateState { copy(plugins = allPlugins, statusText = "Added ${addedRepos.size} repository(s): $repoNames.") }
                    refreshInstalled()
                } else {
                    updateState { copy(statusText = "Failed to load repository. Check the URL and try again.") }
                }
            } catch (e: Throwable) {
                updateState { copy(statusText = "Error: ${e.message}") }
            }
        }
    }

    private fun removeRepository(url: String) {
        viewModelScope.launch(Dispatchers.IO) {
            removePluginRepository.await(url)
            pluginRepo.incrementSyncGeneration()
            refreshInstalled()
        }
    }

    private fun removeRepositories(urls: List<String>) {
        if (urls.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            updateState { copy(isFetching = true, statusText = "Removing ${urls.size} repositories...") }
            try {
                val removedCount = DesktopRepositoryManager.removeRepositories(urls)
                refreshInstalled()
                val validRepoNames = DesktopRepositoryManager.getSavedRepositories().map { it.name }.toSet()
                updateState {
                    copy(
                        browseRepoFilter = browseRepoFilter.filterTo(linkedSetOf()) { it in validRepoNames },
                        statusText = "Removed $removedCount repositor${if (removedCount == 1) "y" else "ies"}.",
                    )
                }
                com.lagradost.cloudstream3.desktop.ui.components.AppToastManager.showInfo(
                    "Removed $removedCount repositor${if (removedCount == 1) "y" else "ies"}.",
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                val reason = e.message ?: e.javaClass.simpleName
                updateState { copy(statusText = "Error removing repositories: $reason") }
                com.lagradost.cloudstream3.desktop.ui.components.AppToastManager.showError("Failed removing repositories: $reason")
            } finally {
                updateState { copy(isFetching = false) }
            }
        }
    }

    private fun syncRepositories(urls: List<String>) {
        if (urls.isEmpty()) return
        syncJob?.cancel()
        syncJob = viewModelScope.launch(Dispatchers.IO) {
            updateState { copy(isSyncing = true, isFetching = true, statusText = "Refreshing ${urls.size} selected repositories...") }
            try {
                val count = DesktopRepositoryManager.syncRepositories(urls) { done, total ->
                    val currentPlugins = getAvailablePlugins.get()
                    updateState {
                        copy(
                            plugins = currentPlugins,
                            statusText = "Refreshing selected repositories ($done/$total)...",
                        )
                    }
                }
                val allPlugins = getAvailablePlugins.get()
                updateState { copy(plugins = allPlugins, statusText = "Refreshed ${urls.size} repositories ($count plugins indexed).") }
                com.lagradost.cloudstream3.desktop.ui.components.AppToastManager.showSuccess(
                    "Synced ${urls.size} repositor${if (urls.size == 1) "y" else "ies"} ($count plugins).",
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                val reason = com.lagradost.cloudstream3.desktop.repo.ExtensionRetryUtils.formatFailureReason(e)
                updateState { copy(statusText = "Error refreshing: $reason") }
                com.lagradost.cloudstream3.desktop.ui.components.AppToastManager.showError("Repository sync failed: $reason")
            } finally {
                updateState { copy(isSyncing = false, isFetching = false) }
            }
        }
    }

    private fun syncAllRepos() {
        syncJob?.cancel()
        syncJob = viewModelScope.launch(Dispatchers.IO) {
            updateState { copy(isSyncing = true, isFetching = true, statusText = "Refreshing repositories...") }
            com.lagradost.cloudstream3.desktop.ui.components.AppToastManager.showInfo("Checking extension repositories for updates...")
            try {
                syncPluginRepositories.await { done, total ->
                    val currentPlugins = getAvailablePlugins.get()
                    updateState {
                        copy(
                            plugins = currentPlugins,
                            statusText = "Refreshing repositories ($done/$total)...",
                        )
                    }
                }
                val allPlugins = getAvailablePlugins.get()
                updateState { copy(plugins = allPlugins, statusText = "Refresh completed successfully.") }
                com.lagradost.cloudstream3.desktop.ui.components.AppToastManager.showSuccess("Extension repositories synced.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                val reason = com.lagradost.cloudstream3.desktop.repo.ExtensionRetryUtils.formatFailureReason(e)
                updateState { copy(statusText = "Error refreshing: $reason") }
                com.lagradost.cloudstream3.desktop.ui.components.AppToastManager.showError("Repository update check failed: $reason")
            } finally {
                updateState { copy(isSyncing = false, isFetching = false) }
            }
        }
    }

    private fun inspectRepository(repoName: String?) {
        updateState { copy(inspectedRepoName = repoName) }
    }

    private fun fetchPlugins() {
        syncJob?.cancel()
        updateState { copy(isFetching = true, statusText = "Fetching plugins from repositories...") }
        syncJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                syncPluginRepositories.await { done, total ->
                    val currentPlugins = getAvailablePlugins.get()
                    updateState {
                        copy(
                            plugins = currentPlugins,
                            statusText = "Fetching repositories ($done/$total)...",
                        )
                    }
                }
                val allPlugins = getAvailablePlugins.get()
                val text = "Fetched ${allPlugins.size} plugins from ${getPluginRepositories.get().size} repositories."
                updateState { copy(plugins = allPlugins, statusText = text) }
            } catch (e: Throwable) {
                updateState { copy(statusText = "Error: ${e.message}") }
            } finally {
                updateState { copy(isFetching = false) }
            }
        }
    }

    private fun loadPluginsFromManager() {
        val allPlugins = getAvailablePlugins.get()
        val text = "Showing ${allPlugins.size} plugins from ${getPluginRepositories.get().size} repositories."
        updateState { copy(plugins = allPlugins, statusText = text) }
    }

    private fun refreshInstalled() {
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch(Dispatchers.IO) {
            val allRemote = getAvailablePlugins.get()
            val savedRepos = getPluginRepositories.get()
            val entries = com.lagradost.cloudstream3.desktop.repo.ProfileExtensionStore.getProfileExtensions()

            val list = entries.mapNotNull { entry ->
                val jar = com.lagradost.cloudstream3.desktop.repo.ProfileExtensionStore.casFileFor(entry.sha256)
                if (!jar.isFile) return@mapNotNull null

                val manifest = pluginRepo.readPluginManifest(jar)
                val name = entry.name.ifBlank { manifest?.get("name") as? String ?: entry.internalName.ifBlank { jar.nameWithoutExtension } }
                val internalName = entry.internalName.ifBlank { manifest?.get("internalName") as? String ?: name }
                val version = if (entry.version > 0) entry.version else (manifest?.get("version")?.toString()?.toIntOrNull() ?: 0)
                val iconUrl = entry.iconUrl ?: manifest?.get("iconUrl") as? String

                val matchingSavedRepo = savedRepos.find {
                    (entry.repoUrl.isNotBlank() && it.url.equals(entry.repoUrl, ignoreCase = true)) ||
                        it.name.equals(entry.repoName, ignoreCase = true)
                }
                val remoteMatch = allRemote.find { (rName, p) ->
                    p.internalName.equals(internalName, ignoreCase = true) &&
                        (entry.repoName.isBlank() || rName.equals(entry.repoName, ignoreCase = true))
                }
                val repoName = matchingSavedRepo?.name
                    ?: remoteMatch?.first
                    ?: entry.repoName.ifBlank { "Local" }

                val rawTvTypes = manifest?.get("tvTypes")
                val tvTypes = when {
                    entry.tvTypes.isNotEmpty() -> entry.tvTypes
                    rawTvTypes is List<*> -> rawTvTypes.filterIsInstance<String>()
                    rawTvTypes is String -> listOf(rawTvTypes)
                    else -> remoteMatch?.second?.tvTypes ?: emptyList()
                }
                val language = entry.language ?: manifest?.get("language") as? String ?: remoteMatch?.second?.language
                val description = entry.description ?: manifest?.get("description") as? String ?: remoteMatch?.second?.description

                LocalPlugin(
                    file = jar,
                    name = name,
                    internalName = internalName,
                    version = version,
                    iconUrl = iconUrl,
                    repoName = repoName,
                    language = language,
                    tvTypes = tvTypes,
                    description = description,
                    fileSize = jar.length(),
                )
            }
            updateState { copy(installedPlugins = list) }
        }
    }

    private suspend fun loadInstalledPlugin(file: File, bypassSecurity: Boolean = false) {
        if (SandboxedPluginManager.isEnabled()) {
            SandboxedPluginManager.unloadPlugin(file)
            SandboxedPluginManager.loadPlugin(file, forceRetry = true)
        } else {
            ExtensionLoader.unloadPlugin(file.absolutePath)
            com.lagradost.cloudstream3.desktop.repo.PluginUpdateEngine.loadLocalPlugin(file, forceRetry = true, bypassSecurity = bypassSecurity)
        }
    }

    private fun installPluginKeys(repoName: String, plugin: SitePlugin): Set<String> {
        val repoCleanName = repoName.replace(REPO_CLEAN_REGEX, "_")
        return setOf("$repoCleanName:${plugin.internalName}", "$repoName:${plugin.internalName}", plugin.internalName)
    }

    private fun installPlugins(items: List<Pair<String, SitePlugin>>, singleDirectPrompt: Boolean = false) {
        if (items.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            val installedInternalNames = uiState.value.installedPlugins.map { it.internalName.lowercase() }.toSet()
            val activeInstalling = uiState.value.installingPlugins
            val queue = items
                .distinctBy { it.second.internalName.lowercase() }
                .filter { (repoName, plugin) ->
                    plugin.internalName.lowercase() !in installedInternalNames &&
                        installPluginKeys(repoName, plugin).none { it in activeInstalling }
                }
            if (queue.isEmpty()) return@launch

            val allKeys = queue.flatMap { (repoName, plugin) -> installPluginKeys(repoName, plugin) }.toSet()
            val profileName = com.lagradost.cloudstream3.desktop.profile.ProfileManager.activeProfile.value.name
            val showBatchProgress = queue.size > 1
            updateState {
                copy(
                    installingPlugins = installingPlugins + allKeys,
                    batchInstallProgress = if (showBatchProgress) 0 to queue.size else batchInstallProgress,
                    statusText = if (showBatchProgress) "Installing 0/${queue.size} extensions..." else statusText,
                )
            }

            try {
                val semaphore = Semaphore(4)
                val existingByInternal = com.lagradost.cloudstream3.desktop.repo.ProfileExtensionStore.getProfileExtensions()
                    .associateBy { it.internalName.lowercase() }

                val completedCount = java.util.concurrent.atomic.AtomicInteger(0)
                val downloadedResults = coroutineScope {
                    queue.map { (repoName, plugin) ->
                        async {
                            semaphore.withPermit {
                                val existingEntry = existingByInternal[plugin.internalName.lowercase()]
                                val existingJar = existingEntry?.let { com.lagradost.cloudstream3.desktop.repo.ProfileExtensionStore.casFileFor(it.sha256) }
                                if (existingJar != null && existingJar.isFile) {
                                    if (SandboxedPluginManager.isEnabled()) {
                                        runCatching { SandboxedPluginManager.unloadPlugin(existingJar) }
                                    }
                                    runCatching { ExtensionLoader.unloadPlugin(existingJar.absolutePath) }
                                }
                                val casResult = runCatching {
                                    DesktopRepositoryManager.downloadOrReusePlugin(repoName, plugin)
                                }.getOrNull()
                                if (casResult != null) {
                                    com.lagradost.cloudstream3.desktop.repo.ProfileExtensionStore.clearQuarantineForProfile(casResult.jarFile)
                                    ExtensionLoader.clearFailedMarker(casResult.jarFile)
                                }
                                if (showBatchProgress) {
                                    val done = completedCount.incrementAndGet()
                                    updateState {
                                        copy(
                                            batchInstallProgress = done to queue.size,
                                            statusText = "Downloaded $done/${queue.size} extensions...",
                                        )
                                    }
                                }
                                Triple(repoName, plugin, casResult)
                            }
                        }
                    }.awaitAll()
                }

                ExtensionLoader.setActiveProfileJars(com.lagradost.cloudstream3.desktop.repo.ProfileExtensionStore.getActiveExtensionFiles())

                var installedCount = 0
                var reusedCount = 0
                var downloadFailedCount = 0
                var loadFailedCount = 0
                val flaggedBypass = mutableListOf<Triple<String, SitePlugin, String>>()
                var firstPermRequest: Triple<String, SitePlugin, String>? = null
                var singleSuccessMessage: String? = null
                var singleErrorMessage: String? = null

                for ((repoName, plugin, casResult) in downloadedResults) {
                    if (casResult == null) {
                        downloadFailedCount++
                        singleErrorMessage = "Failed to download '${plugin.name}': Network or server error"
                        continue
                    }

                    try {
                        if (!ExtensionLoader.isPluginLoaded(casResult.jarFile.absolutePath)) {
                            loadInstalledPlugin(casResult.jarFile)
                        }
                        installedCount++
                        if (casResult.reusedExistingBlob) {
                            reusedCount++
                        }
                        if (queue.size == 1) {
                            singleSuccessMessage = if (casResult.reusedExistingBlob) {
                                "Enabled '${plugin.name}' (v${casResult.entry.version}) for '$profileName' (reused cached extension)"
                            } else {
                                "Installed '${plugin.name}' (v${plugin.version}) for '$profileName'"
                            }
                        }
                    } catch (e: com.lagradost.runtime.security.RequiresPermissionException) {
                        com.lagradost.common.logging.AppLogger.e("Permission required for plugin", e)
                        if (firstPermRequest == null) {
                            firstPermRequest = Triple(repoName, plugin, e.permissionName)
                        }
                    } catch (e: java.lang.SecurityException) {
                        com.lagradost.cloudstream3.desktop.repo.ProfileExtensionStore.uninstallFromProfile(
                            internalNames = listOf(plugin.internalName),
                        )
                        com.lagradost.common.logging.AppLogger.e("Security notice installing plugin", e)
                        val reason = e.message ?: "Suspicious bytecode or unverified class access detected."
                        flaggedBypass.add(Triple(repoName, plugin, reason))
                    } catch (e: Throwable) {
                        loadFailedCount++
                        com.lagradost.common.logging.AppLogger.e("Error loading plugin", e)
                        singleErrorMessage = "Failed to install '${plugin.name}': ${e.message ?: e.javaClass.simpleName}"
                    }
                }

                ExtensionLoader.filterActiveProviders()
                com.lagradost.cloudstream3.desktop.repo.ActiveProviderRepository.refreshProviders()
                refreshInstalled()
                pluginRepo.incrementSyncGeneration()

                if (firstPermRequest != null && singleDirectPrompt) {
                    updateState { copy(pluginRequiringPermission = firstPermRequest) }
                }

                if (flaggedBypass.size == 1 && singleDirectPrompt) {
                    updateState { copy(pluginRequiringBypass = flaggedBypass.first()) }
                } else if (flaggedBypass.isNotEmpty()) {
                    updateState { copy(pluginsRequiringBatchBypass = flaggedBypass) }
                }

                val failedTotal = downloadFailedCount + loadFailedCount
                when {
                    queue.size == 1 && singleSuccessMessage != null -> {
                        com.lagradost.cloudstream3.desktop.ui.components.AppToastManager.showSuccess(singleSuccessMessage)
                    }
                    queue.size == 1 && singleErrorMessage != null && flaggedBypass.isEmpty() && firstPermRequest == null -> {
                        com.lagradost.cloudstream3.desktop.ui.components.AppToastManager.showError(singleErrorMessage)
                    }
                    installedCount > 0 -> {
                        val reusedSuffix = if (reusedCount > 0) " ($reusedCount reused from cache)" else ""
                        val failedSuffix = if (failedTotal > 0) "; $failedTotal failed" else ""
                        val trustSuffix = if (flaggedBypass.isNotEmpty()) "; ${flaggedBypass.size} need review" else ""
                        val summary = "Installed $installedCount extension(s) for '$profileName'$reusedSuffix$failedSuffix$trustSuffix"
                        updateState { copy(statusText = summary) }
                        com.lagradost.cloudstream3.desktop.ui.components.AppToastManager.showSuccess(summary)
                    }
                    failedTotal > 0 -> {
                        val summary = "Failed to install $failedTotal extension(s)."
                        updateState { copy(statusText = summary) }
                        com.lagradost.cloudstream3.desktop.ui.components.AppToastManager.showError(summary)
                    }
                }
            } finally {
                updateState {
                    copy(
                        installingPlugins = installingPlugins - allKeys,
                        batchInstallProgress = if (showBatchProgress) null else batchInstallProgress,
                    )
                }
            }
        }
    }

    private fun bypassSecurityAndInstall(repoName: String, plugin: SitePlugin) {
        viewModelScope.launch(Dispatchers.IO) {
            val allKeys = installPluginKeys(repoName, plugin)
            val profileName = com.lagradost.cloudstream3.desktop.profile.ProfileManager.activeProfile.value.name
            updateState { copy(isDialogInstalling = true, installingPlugins = installingPlugins + allKeys) }

            try {
                DesktopDataStore.setPluginsTrusted(listOf(plugin.internalName, plugin.name), true)

                val casResult = DesktopRepositoryManager.downloadOrReusePlugin(repoName, plugin)
                if (casResult != null) {
                    com.lagradost.cloudstream3.desktop.repo.ProfileExtensionStore.clearQuarantineForProfile(casResult.jarFile)
                    ExtensionLoader.addTrusted(casResult.jarFile, plugin.internalName, manifestName = plugin.name)
                    ExtensionLoader.clearFailedMarker(casResult.jarFile)
                    ExtensionLoader.setActiveProfileJars(com.lagradost.cloudstream3.desktop.repo.ProfileExtensionStore.getActiveExtensionFiles())
                    if (!ExtensionLoader.isPluginLoaded(casResult.jarFile.absolutePath)) {
                        loadInstalledPlugin(casResult.jarFile, bypassSecurity = true)
                    } else {
                        ExtensionLoader.filterActiveProviders()
                        com.lagradost.cloudstream3.desktop.repo.ActiveProviderRepository.refreshProviders()
                    }
                    refreshInstalled()
                    pluginRepo.incrementSyncGeneration()
                    com.lagradost.cloudstream3.desktop.ui.components.AppToastManager.showSuccess(
                        "Trusted and installed '${plugin.name}' for '$profileName'",
                    )
                } else {
                    com.lagradost.cloudstream3.desktop.ui.components.AppToastManager.showError(
                        "Failed to download '${plugin.name}'",
                    )
                }
            } catch (e: Throwable) {
                com.lagradost.common.logging.AppLogger.e("Error loading plugin", e)
                com.lagradost.cloudstream3.desktop.ui.components.AppToastManager.showError(
                    "Failed to load '${plugin.name}': ${e.message ?: e.javaClass.simpleName}",
                )
            } finally {
                updateState { copy(pluginRequiringBypass = null, isDialogInstalling = false, installingPlugins = installingPlugins - allKeys) }
            }
        }
    }

    private fun bypassSecurityAndInstallAll() {
        val batch = uiState.value.pluginsRequiringBatchBypass
        if (batch.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            val allKeys = batch.flatMap { (repoName, plugin, _) -> installPluginKeys(repoName, plugin) }.toSet()
            val profileName = com.lagradost.cloudstream3.desktop.profile.ProfileManager.activeProfile.value.name
            updateState { copy(isDialogInstalling = true, installingPlugins = installingPlugins + allKeys) }

            try {
                val trustedNames = batch.flatMap { (_, plugin, _) -> listOf(plugin.internalName, plugin.name) }
                DesktopDataStore.setPluginsTrusted(trustedNames, true)

                val semaphore = Semaphore(4)
                val downloaded = coroutineScope {
                    batch.map { (repoName, plugin, _) ->
                        async {
                            semaphore.withPermit {
                                val casResult = runCatching { DesktopRepositoryManager.downloadOrReusePlugin(repoName, plugin) }.getOrNull()
                                if (casResult != null) {
                                    com.lagradost.cloudstream3.desktop.repo.ProfileExtensionStore.clearQuarantineForProfile(casResult.jarFile)
                                    ExtensionLoader.addTrusted(casResult.jarFile, plugin.internalName, manifestName = plugin.name)
                                    ExtensionLoader.clearFailedMarker(casResult.jarFile)
                                }
                                Triple(repoName, plugin, casResult)
                            }
                        }
                    }.awaitAll()
                }

                ExtensionLoader.setActiveProfileJars(com.lagradost.cloudstream3.desktop.repo.ProfileExtensionStore.getActiveExtensionFiles())
                var successCount = 0
                var failedCount = 0
                for ((_, plugin, casResult) in downloaded) {
                    if (casResult == null) {
                        failedCount++
                        continue
                    }
                    runCatching {
                        if (!ExtensionLoader.isPluginLoaded(casResult.jarFile.absolutePath)) {
                            loadInstalledPlugin(casResult.jarFile, bypassSecurity = true)
                        }
                    }.onSuccess {
                        successCount++
                    }.onFailure {
                        failedCount++
                        com.lagradost.common.logging.AppLogger.e("Error loading trusted plugin '${plugin.name}'", it)
                    }
                }

                ExtensionLoader.filterActiveProviders()
                com.lagradost.cloudstream3.desktop.repo.ActiveProviderRepository.refreshProviders()
                refreshInstalled()
                pluginRepo.incrementSyncGeneration()

                if (successCount > 0) {
                    val failedSuffix = if (failedCount > 0) " ($failedCount failed)" else ""
                    com.lagradost.cloudstream3.desktop.ui.components.AppToastManager.showSuccess(
                        "Trusted and installed $successCount extension(s) for '$profileName'$failedSuffix",
                    )
                } else if (failedCount > 0) {
                    com.lagradost.cloudstream3.desktop.ui.components.AppToastManager.showError(
                        "Failed to install $failedCount trusted extension(s).",
                    )
                }
            } finally {
                updateState {
                    copy(
                        pluginsRequiringBatchBypass = emptyList(),
                        isDialogInstalling = false,
                        installingPlugins = installingPlugins - allKeys,
                    )
                }
            }
        }
    }

    private fun clearBypass() {
        updateState { copy(pluginRequiringBypass = null, isDialogInstalling = false) }
    }

    private fun grantPermissionAndInstall(repoName: String, plugin: SitePlugin, permissionName: String) {
        com.lagradost.runtime.permission.PluginPermissionAPI.grantPermission(plugin.internalName, permissionName)
        updateState { copy(pluginRequiringPermission = null) }
        installPlugins(listOf(repoName to plugin), singleDirectPrompt = true)
    }

    private fun clearPermissionRequest() {
        updateState { copy(pluginRequiringPermission = null, isDialogInstalling = false) }
    }

    private fun uninstallPlugins(plugins: List<LocalPlugin>) {
        val profileId = DesktopDataStore.activeProfileId
        viewModelScope.launch(Dispatchers.IO) {
            updateState { copy(isUninstalling = true) }
            try {
                val removedPaths = plugins.flatMap { listOf(it.file.absolutePath, it.file.canonicalPath) }.toSet()
                val removedProviders = com.lagradost.cloudstream3.APIHolder.allProviders.filter { provider ->
                    removedPaths.any { provider.sourcePlugin.equals(it, ignoreCase = true) }
                }
                for (plugin in plugins) {
                    try {
                        ExtensionLoader.removeTrusted(plugin.file, plugin.internalName, manifestName = plugin.name)
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        com.lagradost.common.logging.AppLogger.e("Error preparing uninstall for '${plugin.name}'", e)
                    }
                }

                // Unlink from current profile and run RefCount GC (deletes physical JAR only if refCount == 0)
                val activeKeys = ActiveProviderRepository.activeProviderKeys.value
                val removedKeys = activeKeys.filter { key ->
                    removedProviders.any { ActiveProviderRepository.matchesKey(it, key) }
                }.toSet()
                val selected = DesktopDataStore.getProfileKey<String>(PreferenceKeys.PREF_SELECTED_PROVIDER, profileId)
                val clearSelection = selected != null && removedProviders.any {
                    ActiveProviderRepository.matchesKey(it, selected)
                }
                com.lagradost.cloudstream3.desktop.repo.ProfileExtensionStore.uninstallFromProfile(
                    profileId = profileId,
                    internalNames = plugins.map { it.internalName },
                    filePaths = plugins.map { it.file },
                )
                if (clearSelection && DesktopDataStore.getProfileKey<String>(PreferenceKeys.PREF_SELECTED_PROVIDER, profileId) == selected) {
                    DesktopDataStore.removeProfileKey(PreferenceKeys.PREF_SELECTED_PROVIDER, profileId)
                }
                if (DesktopDataStore.activeProfileId == profileId && removedKeys.isNotEmpty()) {
                    ActiveProviderRepository.setActiveProviders(ActiveProviderRepository.activeProviderKeys.value.filterNot(removedKeys::contains))
                }
                for (plugin in plugins) {
                    com.lagradost.cloudstream3.desktop.repo.ProfileExtensionStore.clearQuarantineForProfile(plugin.file, profileId)
                    if (SandboxedPluginManager.isEnabled()) {
                        runCatching { SandboxedPluginManager.unloadPlugin(plugin.file) }
                    } else {
                        runCatching { ExtensionLoader.unloadPlugin(plugin.file.absolutePath) }
                    }
                }

                val remainingActiveFiles = com.lagradost.cloudstream3.desktop.repo.ProfileExtensionStore.getActiveExtensionFiles()
                ExtensionLoader.setActiveProfileJars(remainingActiveFiles)
                ExtensionLoader.filterActiveProviders()
                com.lagradost.cloudstream3.desktop.repo.ActiveProviderRepository.refreshProviders()
            } finally {
                refreshInstalled()
                pluginRepo.incrementSyncGeneration()
                updateState { copy(isUninstalling = false) }
            }
        }
    }

    private fun uninstallCatalogPlugins(items: List<Pair<String, SitePlugin>>) {
        if (items.isEmpty()) return
        val installed = uiState.value.installedPlugins
        val matches = items.mapNotNull { (repoName, plugin) ->
            val cleanRepo = repoName.replace(REPO_CLEAN_REGEX, "_")
            installed.find {
                it.internalName == plugin.internalName && (
                    it.file.parentFile?.name?.equals(cleanRepo, ignoreCase = true) == true ||
                        it.repoName.equals(repoName, ignoreCase = true)
                    )
            } ?: installed.find { it.internalName == plugin.internalName }
        }.distinctBy { it.file.absolutePath }
        if (matches.isNotEmpty()) {
            uninstallPlugins(matches)
        }
    }

    private fun uninstallPlugin(repoName: String, internalName: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val cleanRepo = repoName.replace(REPO_CLEAN_REGEX, "_")
            val installedMatch = uiState.value.installedPlugins.find {
                it.internalName == internalName && (
                    it.file.parentFile?.name?.equals(cleanRepo, ignoreCase = true) == true ||
                        it.repoName.equals(repoName, ignoreCase = true)
                    )
            }
            if (installedMatch != null) {
                uninstallPlugins(listOf(installedMatch))
            }
        }
    }

    private fun uninstallByInternalName(internalName: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val installedMatch = uiState.value.installedPlugins.find { it.internalName == internalName }
            if (installedMatch != null) {
                uninstallPlugins(listOf(installedMatch))
            }
        }
    }

    private fun loadLocalPlugin(file: File) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val casResult = DesktopRepositoryManager.importLocalArchiveForActiveProfile(file)
                com.lagradost.cloudstream3.desktop.repo.ProfileExtensionStore.clearQuarantineForProfile(casResult.jarFile)
                ExtensionLoader.clearFailedMarker(casResult.jarFile)
                ExtensionLoader.setActiveProfileJars(com.lagradost.cloudstream3.desktop.repo.ProfileExtensionStore.getActiveExtensionFiles())
                loadInstalledPlugin(casResult.jarFile, bypassSecurity = false)
                com.lagradost.cloudstream3.desktop.ui.components.AppToastManager.showSuccess(
                    if (casResult.reusedExistingBlob) {
                        "Enabled '${casResult.entry.name}' (reused cached binary)"
                    } else {
                        "Imported '${casResult.entry.name}'"
                    },
                )
            } catch (e: Exception) {
                com.lagradost.common.logging.AppLogger.e("Error loading local plugin", e)
                com.lagradost.cloudstream3.desktop.ui.components.AppToastManager.showError(
                    "Failed to load local plugin '${file.name}': ${e.message ?: e.javaClass.simpleName}",
                )
            }
            refreshInstalled()
            pluginRepo.incrementSyncGeneration()
        }
    }

    private fun reloadPluginAfterSettings(file: File, pluginName: String) {
        if (!file.exists()) return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                com.lagradost.cloudstream3.desktop.repo.ProfileExtensionStore.clearQuarantineForProfile(file)
                ExtensionLoader.clearFailedMarker(file)
                ExtensionLoader.unloadPlugin(file.absolutePath)
                loadInstalledPlugin(file, bypassSecurity = true)
                refreshInstalled()
                pluginRepo.incrementSyncGeneration()
                com.lagradost.common.logging.AppLogger.i("Reloaded plugin $pluginName after settings update")
                com.lagradost.cloudstream3.desktop.ui.components.AppToastManager.showSuccess("Reloaded '$pluginName'")
            } catch (e: Throwable) {
                com.lagradost.common.logging.AppLogger.e("Failed to reload plugin $pluginName", e)
                com.lagradost.cloudstream3.desktop.ui.components.AppToastManager.showError(
                    "Failed to reload '$pluginName': ${e.message ?: e.javaClass.simpleName}",
                )
            }
        }
    }

    private fun clearUpdateHistory() {
        viewModelScope.launch(Dispatchers.IO) {
            com.lagradost.common.storage.DesktopDataStore.clearUpdatesHistory()
        }
    }

    private fun addStremioAddon(url: String) {
        updateState { copy(isInstallingStremioAddon = true, stremioAddonStatus = null) }
        viewModelScope.launch(Dispatchers.IO) {
            val result = com.lagradost.cloudstream3.desktop.stremio.StremioAddonManager.addAddon(url)
            val status = result.fold(
                onSuccess = { true to "Installed '${it.name}' successfully!" },
                onFailure = { false to (it.message ?: "Failed to install addon") },
            )
            updateState { copy(isInstallingStremioAddon = false, stremioAddonStatus = status) }
        }
    }

    private fun clearStremioAddonStatus() {
        updateState { copy(stremioAddonStatus = null) }
    }

    private fun removeStremioAddon(manifestUrl: String) {
        viewModelScope.launch(Dispatchers.IO) {
            com.lagradost.cloudstream3.desktop.stremio.StremioAddonManager.removeAddon(manifestUrl)
        }
    }

    private fun setStremioAddonEnabled(manifestUrl: String, enabled: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            com.lagradost.cloudstream3.desktop.stremio.StremioAddonManager.setAddonEnabled(manifestUrl, enabled)
        }
    }

    private fun refreshStremioAddon(manifestUrl: String) {
        viewModelScope.launch(Dispatchers.IO) {
            com.lagradost.cloudstream3.desktop.stremio.StremioAddonManager.refreshAddon(manifestUrl)
        }
    }

    private fun moveStremioAddon(fromIndex: Int, toIndex: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            com.lagradost.cloudstream3.desktop.stremio.StremioAddonManager.moveAddon(fromIndex, toIndex)
        }
    }

    override fun dispose() {
        syncJob?.cancel()
        syncJob = null
        refreshJob?.cancel()
        refreshJob = null
        super.dispose()
    }
}
