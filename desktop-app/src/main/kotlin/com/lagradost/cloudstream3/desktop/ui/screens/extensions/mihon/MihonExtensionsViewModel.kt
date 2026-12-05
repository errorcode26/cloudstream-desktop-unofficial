package com.lagradost.cloudstream3.desktop.ui.screens.extensions.mihon

import com.lagradost.cloudstream3.desktop.repo.mihon.MihonInstalledExtensionEntry
import com.lagradost.cloudstream3.desktop.repo.mihon.MihonRepositoryManager
import com.lagradost.cloudstream3.desktop.repo.mihon.MihonSavedRepoEntry
import com.lagradost.cloudstream3.desktop.sandbox.mihon.MihonSandboxedHost
import com.lagradost.cloudstream3.desktop.ui.base.BaseMviViewModel
import com.lagradost.mihon.ipc.MihonPreferenceSchemaDto
import com.lagradost.mihon.ipc.MihonRepoCatalogDto
import com.lagradost.mihon.ipc.MihonRepoExtensionDto
import com.lagradost.mihon.ipc.MihonSourceDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MihonExtensionsViewModel(
    private val reposFlow: StateFlow<List<MihonSavedRepoEntry>> = MihonRepositoryManager.savedRepos,
    private val catalogFlow: StateFlow<Map<String, List<MihonRepoExtensionDto>>> = MihonRepositoryManager.catalogByRepo,
    private val installedFlow: StateFlow<List<MihonInstalledExtensionEntry>> = MihonRepositoryManager.installedExtensions,
    private val activeSourcesFlow: StateFlow<List<MihonSourceDto>> = MihonRepositoryManager.activeSources,
    private val addRepoAction: suspend (String) -> MihonRepoCatalogDto = { MihonRepositoryManager.addRepository(it) },
    private val removeRepoAction: suspend (String) -> Unit = { MihonRepositoryManager.removeRepository(it) },
    private val syncAllAction: suspend () -> Int = { MihonRepositoryManager.syncAllRepositories() },
    private val installFromRepoAction: suspend (MihonRepoExtensionDto) -> MihonInstalledExtensionEntry = {
        MihonRepositoryManager.installFromRepo(it)
    },
    private val installLocalAction: suspend (File) -> MihonInstalledExtensionEntry = {
        MihonRepositoryManager.installLocalArchive(it)
    },
    private val uninstallAction: suspend (String) -> Unit = { MihonRepositoryManager.uninstallExtension(it) },
    private val refreshStoreAction: () -> Unit = { MihonRepositoryManager.refreshStateFlows() },
    private val fetchPreferencesAction: suspend (Long) -> List<MihonPreferenceSchemaDto> = { sourceId ->
        MihonSandboxedHost.instance.getPreferences(sourceId)
    },
    private val setPreferenceAction: suspend (Long, String, String) -> Boolean = { sourceId, key, valueJson ->
        MihonSandboxedHost.instance.setPreference(sourceId, key, valueJson)
    },
) : BaseMviViewModel<MihonExtensionsUiState, MihonExtensionsUiEvent, MihonExtensionsUiEffect>(
    initialState = MihonExtensionsUiState(
        savedRepos = reposFlow.value,
        catalogByRepo = catalogFlow.value,
        installedExtensions = installedFlow.value,
        activeSources = activeSourcesFlow.value,
    ),
) {
    init {
        viewModelScope.launch {
            reposFlow.collect { repos ->
                updateState { copy(savedRepos = repos) }
            }
        }
        viewModelScope.launch {
            catalogFlow.collect { catalog ->
                updateState { copy(catalogByRepo = catalog) }
            }
        }
        viewModelScope.launch {
            installedFlow.collect { installed ->
                updateState { copy(installedExtensions = installed) }
            }
        }
        viewModelScope.launch {
            activeSourcesFlow.collect { sources ->
                updateState { copy(activeSources = sources) }
            }
        }
    }

    override fun handleEvent(event: MihonExtensionsUiEvent) {
        when (event) {
            MihonExtensionsUiEvent.OnRefreshState -> {
                viewModelScope.launch(Dispatchers.IO) {
                    refreshStoreAction()
                }
            }
            is MihonExtensionsUiEvent.OnSelectSubTab -> {
                updateState { copy(activeSubTab = event.subTab) }
            }
            is MihonExtensionsUiEvent.OnInspectRepository -> {
                updateState {
                    copy(
                        inspectedRepoUrl = event.repoUrl,
                        activeSubTab = if (event.repoUrl != null) MihonExtensionsSubTab.REPOSITORIES else activeSubTab,
                    )
                }
            }
            is MihonExtensionsUiEvent.OnRepoUrlInputChanged -> {
                updateState { copy(repoUrlInput = event.value) }
            }
            MihonExtensionsUiEvent.OnAddRepository -> addRepository()
            is MihonExtensionsUiEvent.OnRemoveRepository -> removeRepository(event.repoUrl)
            MihonExtensionsUiEvent.OnSyncAllRepositories -> syncAllRepositories()
            is MihonExtensionsUiEvent.OnSearchQueryChanged -> {
                updateState { copy(searchQuery = event.query) }
            }
            is MihonExtensionsUiEvent.OnSelectRepoFilter -> {
                updateState { copy(selectedRepoFilter = event.repoUrl) }
            }
            is MihonExtensionsUiEvent.OnSelectLangFilter -> {
                updateState { copy(selectedLangFilter = event.lang) }
            }
            is MihonExtensionsUiEvent.OnToggleShowNsfw -> {
                updateState { copy(showNsfw = event.enabled) }
            }
            is MihonExtensionsUiEvent.OnToggleInstalledOnly -> {
                updateState { copy(showInstalledOnly = event.enabled) }
            }
            is MihonExtensionsUiEvent.OnInstallCatalogExtension -> installCatalogExtension(event.ext)
            is MihonExtensionsUiEvent.OnInstallLocalArchive -> installLocalArchive(event.file)
            is MihonExtensionsUiEvent.OnUninstallExtension -> uninstallExtension(event.pkgName)
            is MihonExtensionsUiEvent.OnUninstallMultiple -> uninstallMultiple(event.pkgNames)
            is MihonExtensionsUiEvent.OnOpenExtensionConfig -> openExtensionConfig(event.ext)
            is MihonExtensionsUiEvent.OnSelectConfigSource -> loadSourcePreferences(event.sourceId)
            MihonExtensionsUiEvent.OnCloseExtensionConfig -> {
                updateState {
                    copy(
                        configExtension = null,
                        configSelectedSourceId = null,
                        configPreferences = emptyList(),
                        isLoadingPreferences = false,
                    )
                }
            }
            is MihonExtensionsUiEvent.OnUpdateSourcePreference -> {
                updateSourcePreference(event.sourceId, event.key, event.valueJson)
            }
        }
    }

    private fun addRepository() {
        val rawUrl = uiState.value.repoUrlInput.trim()
        if (rawUrl.isBlank()) {
            sendEffect(MihonExtensionsUiEffect.ShowMessage("Enter a repository index URL first", isError = true))
            return
        }
        viewModelScope.launch {
            updateState { copy(isAddingRepo = true, statusMessage = "Fetching repository index...") }
            try {
                val catalog = withContext(Dispatchers.IO) { addRepoAction(rawUrl) }
                updateState {
                    copy(
                        isAddingRepo = false,
                        repoUrlInput = "",
                        statusMessage = "Added '${catalog.name}' (${catalog.extensions.size} extensions)",
                    )
                }
                sendEffect(MihonExtensionsUiEffect.ShowMessage("Added repository '${catalog.name}' (${catalog.extensions.size} extensions)"))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val msg = e.message ?: "Failed to add repository"
                updateState { copy(isAddingRepo = false, statusMessage = msg) }
                sendEffect(MihonExtensionsUiEffect.ShowMessage(msg, isError = true))
            }
        }
    }

    private fun removeRepository(repoUrl: String) {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { removeRepoAction(repoUrl) }
                updateState {
                    copy(
                        selectedRepoFilter = if (selectedRepoFilter == repoUrl) null else selectedRepoFilter,
                        inspectedRepoUrl = if (inspectedRepoUrl == repoUrl) null else inspectedRepoUrl,
                        statusMessage = "Removed repository",
                    )
                }
                sendEffect(MihonExtensionsUiEffect.ShowMessage("Repository removed"))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                sendEffect(MihonExtensionsUiEffect.ShowMessage(e.message ?: "Failed to remove repository", isError = true))
            }
        }
    }

    private fun syncAllRepositories() {
        viewModelScope.launch {
            updateState { copy(isSyncingRepos = true, statusMessage = "Syncing Mihon repositories...") }
            try {
                val count = withContext(Dispatchers.IO) { syncAllAction() }
                updateState {
                    copy(
                        isSyncingRepos = false,
                        statusMessage = "Synced $count repository catalog(s)",
                    )
                }
                sendEffect(MihonExtensionsUiEffect.ShowMessage("Synced $count repository catalog(s)"))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val msg = e.message ?: "Repository sync failed"
                updateState { copy(isSyncingRepos = false, statusMessage = msg) }
                sendEffect(MihonExtensionsUiEffect.ShowMessage(msg, isError = true))
            }
        }
    }

    private fun installCatalogExtension(ext: MihonRepoExtensionDto) {
        viewModelScope.launch {
            updateState {
                copy(
                    busyPkgNames = busyPkgNames + ext.pkgName,
                    statusMessage = "Installing ${ext.name}...",
                )
            }
            try {
                val installed = withContext(Dispatchers.IO) { installFromRepoAction(ext) }
                updateState {
                    copy(
                        busyPkgNames = busyPkgNames - ext.pkgName,
                        statusMessage = "Installed ${installed.name} v${installed.versionName}",
                    )
                }
                sendEffect(MihonExtensionsUiEffect.ShowMessage("Installed ${installed.name} (${installed.sources.size} source(s))"))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val msg = e.message ?: "Failed to install ${ext.name}"
                updateState {
                    copy(
                        busyPkgNames = busyPkgNames - ext.pkgName,
                        statusMessage = msg,
                    )
                }
                sendEffect(MihonExtensionsUiEffect.ShowMessage(msg, isError = true))
            }
        }
    }

    private fun installLocalArchive(file: File) {
        viewModelScope.launch {
            updateState { copy(isSideloading = true, statusMessage = "Installing ${file.name}...") }
            try {
                val installed = withContext(Dispatchers.IO) { installLocalAction(file) }
                updateState {
                    copy(
                        isSideloading = false,
                        statusMessage = "Installed ${installed.name} v${installed.versionName}",
                    )
                }
                sendEffect(MihonExtensionsUiEffect.ShowMessage("Sideloaded ${installed.name} (${installed.sources.size} source(s))"))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val msg = e.message ?: "Failed to sideload ${file.name}"
                updateState { copy(isSideloading = false, statusMessage = msg) }
                sendEffect(MihonExtensionsUiEffect.ShowMessage(msg, isError = true))
            }
        }
    }

    private fun uninstallExtension(pkgName: String) {
        viewModelScope.launch {
            updateState { copy(busyPkgNames = busyPkgNames + pkgName) }
            try {
                withContext(Dispatchers.IO) { uninstallAction(pkgName) }
                updateState {
                    copy(
                        busyPkgNames = busyPkgNames - pkgName,
                        configExtension = if (configExtension?.pkgName == pkgName) null else configExtension,
                        statusMessage = "Uninstalled $pkgName",
                    )
                }
                sendEffect(MihonExtensionsUiEffect.ShowMessage("Extension uninstalled"))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                updateState { copy(busyPkgNames = busyPkgNames - pkgName) }
                sendEffect(MihonExtensionsUiEffect.ShowMessage(e.message ?: "Failed to uninstall", isError = true))
            }
        }
    }

    private fun uninstallMultiple(pkgNames: List<String>) {
        if (pkgNames.isEmpty()) return
        viewModelScope.launch {
            updateState { copy(busyPkgNames = busyPkgNames + pkgNames) }
            try {
                withContext(Dispatchers.IO) {
                    pkgNames.forEach { pkg -> uninstallAction(pkg) }
                }
                val removedSet = pkgNames.toHashSet()
                updateState {
                    copy(
                        busyPkgNames = busyPkgNames - removedSet,
                        configExtension = if (configExtension?.pkgName in removedSet) null else configExtension,
                        statusMessage = "Uninstalled ${pkgNames.size} extension(s)",
                    )
                }
                sendEffect(MihonExtensionsUiEffect.ShowMessage("Uninstalled ${pkgNames.size} extension(s)"))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                updateState { copy(busyPkgNames = busyPkgNames - pkgNames.toHashSet()) }
                sendEffect(MihonExtensionsUiEffect.ShowMessage(e.message ?: "Failed batch uninstall", isError = true))
            }
        }
    }

    private fun openExtensionConfig(ext: MihonInstalledExtensionEntry) {
        val defaultSource = ext.sources.firstOrNull { it.isConfigurable } ?: ext.sources.firstOrNull()
        updateState {
            copy(
                configExtension = ext,
                configSelectedSourceId = defaultSource?.id,
                configPreferences = emptyList(),
            )
        }
        if (defaultSource != null && defaultSource.isConfigurable) {
            loadSourcePreferences(defaultSource.id)
        }
    }

    private fun loadSourcePreferences(sourceId: Long) {
        val source = uiState.value.configExtension?.sources?.firstOrNull { it.id == sourceId }
        updateState {
            copy(
                configSelectedSourceId = sourceId,
                configPreferences = emptyList(),
                isLoadingPreferences = source?.isConfigurable == true,
            )
        }
        if (source?.isConfigurable != true) return
        viewModelScope.launch {
            try {
                val prefs = withContext(Dispatchers.IO) { fetchPreferencesAction(sourceId) }
                if (uiState.value.configSelectedSourceId == sourceId) {
                    updateState { copy(configPreferences = prefs, isLoadingPreferences = false) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (uiState.value.configSelectedSourceId == sourceId) {
                    updateState { copy(isLoadingPreferences = false) }
                }
                sendEffect(MihonExtensionsUiEffect.ShowMessage(e.message ?: "Failed loading preferences", isError = true))
            }
        }
    }

    private fun updateSourcePreference(
        sourceId: Long,
        key: String,
        valueJson: String,
    ) {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { setPreferenceAction(sourceId, key, valueJson) }
                val refreshed = withContext(Dispatchers.IO) { fetchPreferencesAction(sourceId) }
                if (uiState.value.configSelectedSourceId == sourceId) {
                    updateState { copy(configPreferences = refreshed) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                sendEffect(MihonExtensionsUiEffect.ShowMessage(e.message ?: "Failed updating preference", isError = true))
            }
        }
    }
}
