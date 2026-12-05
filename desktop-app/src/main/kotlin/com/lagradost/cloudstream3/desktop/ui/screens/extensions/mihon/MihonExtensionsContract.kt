package com.lagradost.cloudstream3.desktop.ui.screens.extensions.mihon

import androidx.compose.runtime.Immutable
import com.lagradost.cloudstream3.desktop.repo.mihon.MihonInstalledExtensionEntry
import com.lagradost.cloudstream3.desktop.repo.mihon.MihonSavedRepoEntry
import com.lagradost.cloudstream3.desktop.ui.base.UiEffect
import com.lagradost.cloudstream3.desktop.ui.base.UiEvent
import com.lagradost.cloudstream3.desktop.ui.base.UiState
import com.lagradost.mihon.ipc.MihonPreferenceSchemaDto
import com.lagradost.mihon.ipc.MihonRepoExtensionDto
import com.lagradost.mihon.ipc.MihonSourceDto
import java.io.File

enum class MihonExtensionsSubTab(val label: String) {
    BROWSE("Browse"),
    INSTALLED("Installed"),
    REPOSITORIES("Repositories"),
}

@Immutable
data class MihonExtensionsUiState(
    val activeSubTab: MihonExtensionsSubTab = MihonExtensionsSubTab.INSTALLED,
    val inspectedRepoUrl: String? = null,
    val savedRepos: List<MihonSavedRepoEntry> = emptyList(),
    val catalogByRepo: Map<String, List<MihonRepoExtensionDto>> = emptyMap(),
    val installedExtensions: List<MihonInstalledExtensionEntry> = emptyList(),
    val activeSources: List<MihonSourceDto> = emptyList(),
    val repoUrlInput: String = "",
    val searchQuery: String = "",
    val selectedRepoFilter: String? = null,
    val selectedLangFilter: String? = null,
    val showNsfw: Boolean = false,
    val showInstalledOnly: Boolean = false,
    val isAddingRepo: Boolean = false,
    val isSyncingRepos: Boolean = false,
    val busyPkgNames: Set<String> = emptySet(),
    val isSideloading: Boolean = false,
    val configExtension: MihonInstalledExtensionEntry? = null,
    val configSelectedSourceId: Long? = null,
    val configPreferences: List<MihonPreferenceSchemaDto> = emptyList(),
    val isLoadingPreferences: Boolean = false,
    val statusMessage: String? = null,
) : UiState

sealed interface MihonExtensionsUiEvent : UiEvent {
    data object OnRefreshState : MihonExtensionsUiEvent
    data class OnSelectSubTab(val subTab: MihonExtensionsSubTab) : MihonExtensionsUiEvent
    data class OnInspectRepository(val repoUrl: String?) : MihonExtensionsUiEvent
    data class OnRepoUrlInputChanged(val value: String) : MihonExtensionsUiEvent
    data object OnAddRepository : MihonExtensionsUiEvent
    data class OnRemoveRepository(val repoUrl: String) : MihonExtensionsUiEvent
    data object OnSyncAllRepositories : MihonExtensionsUiEvent
    data class OnSearchQueryChanged(val query: String) : MihonExtensionsUiEvent
    data class OnSelectRepoFilter(val repoUrl: String?) : MihonExtensionsUiEvent
    data class OnSelectLangFilter(val lang: String?) : MihonExtensionsUiEvent
    data class OnToggleShowNsfw(val enabled: Boolean) : MihonExtensionsUiEvent
    data class OnToggleInstalledOnly(val enabled: Boolean) : MihonExtensionsUiEvent
    data class OnInstallCatalogExtension(val ext: MihonRepoExtensionDto) : MihonExtensionsUiEvent
    data class OnInstallLocalArchive(val file: File) : MihonExtensionsUiEvent
    data class OnUninstallExtension(val pkgName: String) : MihonExtensionsUiEvent
    data class OnUninstallMultiple(val pkgNames: List<String>) : MihonExtensionsUiEvent
    data class OnOpenExtensionConfig(val ext: MihonInstalledExtensionEntry) : MihonExtensionsUiEvent
    data class OnSelectConfigSource(val sourceId: Long) : MihonExtensionsUiEvent
    data object OnCloseExtensionConfig : MihonExtensionsUiEvent
    data class OnUpdateSourcePreference(
        val sourceId: Long,
        val key: String,
        val valueJson: String,
    ) : MihonExtensionsUiEvent
}

sealed interface MihonExtensionsUiEffect : UiEffect {
    data class ShowMessage(val message: String, val isError: Boolean = false) : MihonExtensionsUiEffect
}
