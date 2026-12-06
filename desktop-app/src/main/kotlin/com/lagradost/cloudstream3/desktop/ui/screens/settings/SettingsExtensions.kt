package com.lagradost.cloudstream3.desktop.ui.screens.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import com.lagradost.cloudstream3.desktop.ui.navigation.Config
import com.lagradost.cloudstream3.desktop.ui.screens.extensions.ComposeExtensionScreen
import com.lagradost.cloudstream3.desktop.ui.screens.extensions.ExtensionsViewModel

@Composable
fun SettingsExtensions(
    onNavigate: (Config) -> Unit = {},
    initialTab: Int = 0,
    viewModel: ExtensionsViewModel? = null,
) {
    val ownedViewModel = remember(viewModel) {
        if (viewModel == null) ExtensionsViewModel() else null
    }
    DisposableEffect(ownedViewModel) {
        onDispose { ownedViewModel?.dispose() }
    }
    val activeViewModel = viewModel ?: ownedViewModel!!
    ComposeExtensionScreen(
        onNavigate = onNavigate,
        initialTab = initialTab,
        viewModel = activeViewModel,
        isInsideSettings = true,
    )
}
