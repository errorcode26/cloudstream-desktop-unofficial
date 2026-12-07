package com.lagradost.cloudstream3.desktop.ui.screens.dev

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lagradost.cloudstream3.desktop.ui.components.DesktopBadgePill
import com.lagradost.cloudstream3.desktop.ui.components.DesktopButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopFilledTonalButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopIconButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopOutlinedButton
import com.lagradost.runtime.executor.PluginHealthStatus
import kotlinx.coroutines.flow.collectLatest

@Composable
fun DevStudioView(
    modifier: Modifier = Modifier,
    isDetached: Boolean = false,
    onClose: () -> Unit = { DevStudioState.close() },
    viewModel: DevStudioViewModel = remember { DevStudioViewModel() },
) {
    DisposableEffect(viewModel) {
        onDispose {
            viewModel.dispose()
        }
    }

    val state by viewModel.uiState.collectAsState()
    var snackbarMessage by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        viewModel.effectFlow.collectLatest { effect ->
            when (effect) {
                is DevStudioUiEffect.CopyToClipboard -> {
                    val copied = com.lagradost.cloudstream3.desktop.utils.ExternalLinkHandler.copyToClipboard(effect.text)
                    if (!copied) {
                        snackbarMessage = "Failed copying ${effect.label} to clipboard"
                    }
                }
                is DevStudioUiEffect.ShowToast -> {
                    snackbarMessage = effect.message
                }
            }
        }
    }

    LaunchedEffect(snackbarMessage) {
        if (snackbarMessage != null) {
            kotlinx.coroutines.delay(2500)
            snackbarMessage = null
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(DevBgDark),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            if (!state.isAdvancedMode) {
                // Simple Mode Header
                DevStudioSimpleTopBar(
                    state = state,
                    isDetached = isDetached,
                    onEvent = viewModel::onEvent,
                    onClose = onClose,
                )

                // Simple Mode Log Table
                Box(modifier = Modifier.fillMaxSize().weight(1f)) {
                    DevStudioLogTable(
                        logs = state.logs,
                        selectedEntry = state.selectedEntry,
                        isPaused = state.isPaused,
                        autoScrollEnabled = state.autoScrollEnabled,
                        searchQuery = "",
                        onSelectEntry = { viewModel.onEvent(DevStudioUiEvent.SelectEntry(it)) },
                        onCopyLine = { viewModel.onEvent(DevStudioUiEvent.CopyLogLine(it)) },
                        onToggleAutoScroll = { viewModel.onEvent(DevStudioUiEvent.ToggleAutoScroll) },
                    )
                }
            } else {
                // Advanced Dev Mode Top Bar with Tabs
                DevStudioTopBar(
                    state = state,
                    isDetached = isDetached,
                    onEvent = viewModel::onEvent,
                    onClose = onClose,
                )

                // Dynamic Tab Content
                Box(modifier = Modifier.fillMaxSize().weight(1f)) {
                    when (state.currentTab) {
                        DevStudioTab.LOGS -> LogCatTabContent(state = state, onEvent = viewModel::onEvent)
                        DevStudioTab.NETWORK -> NetworkInspectorTabContent(state = state, onEvent = viewModel::onEvent)
                        DevStudioTab.PLAYER -> PlayerDiagnosticsTabContent(state = state, onEvent = viewModel::onEvent)
                        DevStudioTab.PROVIDERS -> ProviderHealthTabContent(state = state, onEvent = viewModel::onEvent)
                        DevStudioTab.FOCUS_HUD -> FocusHudTabContent(
                            onToast = { msg -> viewModel.onEvent(DevStudioUiEvent.ShowHudToast(msg)) },
                        )
                    }
                }
            }
        }

        // Floating Toast / Feedback Badge
        AnimatedVisibility(
            visible = snackbarMessage != null,
            modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp),
            enter = fadeIn() + slideInVertically(initialOffsetY = { it / 2 }),
            exit = fadeOut() + slideOutVertically(targetOffsetY = { it / 2 }),
        ) {
            Surface(
                color = Color(0xFF1E2233),
                shape = RoundedCornerShape(8.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, DevAccentCyan.copy(alpha = 0.5f)),
                shadowElevation = 8.dp,
            ) {
                Text(
                    text = snackbarMessage ?: "",
                    color = Color.White,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                )
            }
        }
    }
}

// -------------------------------------------------------------------------------------------------
// Top Bar & Tab Navigation
// -------------------------------------------------------------------------------------------------

@Composable
private fun DevStudioTopBar(
    state: DevStudioUiState,
    isDetached: Boolean,
    onEvent: (DevStudioUiEvent) -> Unit,
    onClose: () -> Unit,
) {
    Surface(
        color = DevSurfaceDark,
        modifier = Modifier.fillMaxWidth().height(48.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, DevBorderDark),
    ) {
        Row(
            modifier = Modifier.fillMaxSize().padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            // Left: Title & Tabs
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "DevTools Suite",
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                )

                // Segmented Tabs
                Surface(
                    color = DevBgDark,
                    shape = RoundedCornerShape(8.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, DevBorderDark),
                ) {
                    Row(modifier = Modifier.padding(2.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        DevStudioTab.entries.forEach { tab ->
                            val isSelected = state.currentTab == tab
                            val errorBadge = when (tab) {
                                DevStudioTab.LOGS -> state.errorCount
                                DevStudioTab.NETWORK -> state.networkErrorCount
                                DevStudioTab.PROVIDERS -> state.pluginHealth.values.count { it.status == PluginHealthStatus.TRIPPED_AUTO_DISABLED }
                                else -> 0
                            }

                            Surface(
                                color = if (isSelected) DevCardDark else Color.Transparent,
                                shape = com.lagradost.cloudstream3.desktop.ui.theme.LocalDesktopButtonShapes.current.compact,
                                border = if (isSelected) androidx.compose.foundation.BorderStroke(1.dp, DevAccentCyan.copy(alpha = 0.5f)) else null,
                                modifier = Modifier.clickable { onEvent(DevStudioUiEvent.SwitchTab(tab)) },
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = tab.title,
                                        color = if (isSelected) DevAccentCyan else Color.Gray,
                                        fontSize = 11.sp,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (errorBadge > 0) {
                                        DesktopBadgePill(
                                            text = errorBadge.toString(),
                                            containerColor = DevLevelError.copy(alpha = 0.3f),
                                            contentColor = DevLevelError,
                                            shape = RoundedCornerShape(4.dp),
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.Bold,
                                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 1.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Right: Global Actions
            val isFocusHudEnabled by DevStudioState.isVisualFocusHudEnabled.collectAsState()
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val compactShape = com.lagradost.cloudstream3.desktop.ui.theme.LocalDesktopButtonShapes.current.compact
                DesktopFilledTonalButton(
                    onClick = { DevStudioState.toggleVisualFocusHud() },
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = if (isFocusHudEnabled) Color(0xFF16A34A).copy(alpha = 0.25f) else DevBgDark,
                        contentColor = if (isFocusHudEnabled) Color(0xFF4ADE80) else Color.LightGray,
                    ),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    shape = compactShape,
                    modifier = Modifier.height(30.dp),
                ) {
                    Icon(Icons.Default.CenterFocusStrong, contentDescription = null, tint = if (isFocusHudEnabled) Color(0xFF4ADE80) else Color.LightGray, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(if (isFocusHudEnabled) "Focus HUD ON (F9)" else "Focus HUD (F9)", fontSize = 11.sp, fontWeight = FontWeight.Medium)
                }

                // Switch to Simple Mode
                DesktopFilledTonalButton(
                    onClick = { onEvent(DevStudioUiEvent.ToggleAdvancedMode) },
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = DevBgDark,
                        contentColor = Color.LightGray,
                    ),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    shape = compactShape,
                    modifier = Modifier.height(30.dp),
                ) {
                    Icon(Icons.Default.ViewAgenda, contentDescription = null, tint = Color.LightGray, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Simple Mode", fontSize = 11.sp, fontWeight = FontWeight.Medium)
                }

                // Copy All Logs
                DesktopButton(
                    onClick = { onEvent(DevStudioUiEvent.CopyAllLogs) },
                    colors = ButtonDefaults.buttonColors(containerColor = DevAccentCyan.copy(alpha = 0.2f)),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    shape = compactShape,
                    modifier = Modifier.height(30.dp),
                ) {
                    Icon(Icons.Default.ContentCopy, contentDescription = null, tint = DevAccentCyan, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Copy All Logs", fontSize = 11.sp, color = DevAccentCyan, fontWeight = FontWeight.SemiBold)
                }

                // Bug report
                DesktopButton(
                    onClick = { onEvent(DevStudioUiEvent.CopyAiSnapshot(null)) },
                    colors = ButtonDefaults.buttonColors(containerColor = DevAccentCyan.copy(alpha = 0.2f)),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    shape = compactShape,
                    modifier = Modifier.height(30.dp),
                ) {
                    Icon(Icons.Default.ContentCopy, contentDescription = null, tint = DevAccentCyan, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Copy Bug Report", fontSize = 11.sp, color = DevAccentCyan, fontWeight = FontWeight.SemiBold)
                }

                // Discord Community
                DesktopOutlinedButton(
                    onClick = {
                        try {
                            java.awt.Desktop.getDesktop().browse(java.net.URI("https://discord.gg/cgy9GZcdAH"))
                        } catch (e: Throwable) { com.lagradost.common.logging.AppLogger.d("DevStudioView", "Discord browser launch note: ${e.message}") }
                    },
                    border = androidx.compose.foundation.BorderStroke(1.dp, DevAccentCyan.copy(alpha = 0.4f)),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    shape = compactShape,
                    modifier = Modifier.height(30.dp),
                ) {
                    Text("Discord (benene)", fontSize = 11.sp, color = DevAccentCyan, fontWeight = FontWeight.Medium)
                }

                // Pop-out / Dock Toggle
                DesktopIconButton(
                    onClick = {
                        if (isDetached) {
                            DevStudioState.dockToMain()
                        } else {
                            DevStudioState.detachToWindow()
                        }
                    },
                    modifier = Modifier.size(30.dp),
                ) {
                    Icon(
                        if (isDetached) Icons.Default.VerticalAlignBottom else Icons.AutoMirrored.Filled.OpenInNew,
                        contentDescription = "Toggle Window Mode",
                        tint = Color.LightGray,
                        modifier = Modifier.size(16.dp),
                    )
                }

                // Close Button
                DesktopIconButton(
                    onClick = onClose,
                    modifier = Modifier.size(30.dp),
                ) {
                    Icon(Icons.Default.Close, contentDescription = "Close Dev Studio", tint = Color.LightGray, modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}

@Composable
private fun DevStudioSimpleTopBar(
    state: DevStudioUiState,
    isDetached: Boolean,
    onEvent: (DevStudioUiEvent) -> Unit,
    onClose: () -> Unit,
) {
    Surface(
        color = DevSurfaceDark,
        modifier = Modifier.fillMaxWidth().height(48.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, DevBorderDark),
    ) {
        Row(
            modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            // Left: Title & Count
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.Description,
                    contentDescription = null,
                    tint = DevAccentCyan,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = "Application Logs",
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                )
                DesktopBadgePill(
                    text = "${state.totalCount} events",
                    containerColor = DevBgDark,
                    contentColor = Color.LightGray,
                    shape = RoundedCornerShape(6.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, DevBorderDark),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Normal,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                )
                if (state.errorCount > 0) {
                    DesktopBadgePill(
                        text = "${state.errorCount} errors",
                        containerColor = DevLevelError.copy(alpha = 0.2f),
                        contentColor = DevLevelError,
                        shape = RoundedCornerShape(6.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, DevLevelError.copy(alpha = 0.4f)),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
            }

            // Right: Simple Actions + Switch to Dev Mode + Window controls
            val isFocusHudEnabled by DevStudioState.isVisualFocusHudEnabled.collectAsState()
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val compactShape = com.lagradost.cloudstream3.desktop.ui.theme.LocalDesktopButtonShapes.current.compact
                DesktopFilledTonalButton(
                    onClick = { DevStudioState.toggleVisualFocusHud() },
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = if (isFocusHudEnabled) Color(0xFF16A34A).copy(alpha = 0.25f) else DevCardDark,
                        contentColor = if (isFocusHudEnabled) Color(0xFF4ADE80) else Color.LightGray,
                    ),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    shape = compactShape,
                    modifier = Modifier.height(30.dp),
                ) {
                    Icon(Icons.Default.CenterFocusStrong, contentDescription = null, tint = if (isFocusHudEnabled) Color(0xFF4ADE80) else Color.LightGray, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(if (isFocusHudEnabled) "Focus HUD ON (F9)" else "Focus HUD (F9)", fontSize = 11.sp, fontWeight = FontWeight.Medium)
                }

                // Primary: Copy All Logs
                DesktopButton(
                    onClick = { onEvent(DevStudioUiEvent.CopyAllLogs) },
                    colors = ButtonDefaults.buttonColors(containerColor = DevAccentCyan),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    shape = compactShape,
                    modifier = Modifier.height(30.dp),
                ) {
                    Icon(Icons.Default.ContentCopy, contentDescription = null, tint = Color.Black, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Copy All Logs", fontSize = 11.sp, color = Color.Black, fontWeight = FontWeight.Bold)
                }

                // Secondary: Copy Bug Report
                DesktopOutlinedButton(
                    onClick = { onEvent(DevStudioUiEvent.CopyAiSnapshot(null)) },
                    border = androidx.compose.foundation.BorderStroke(1.dp, DevAccentCyan.copy(alpha = 0.5f)),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    shape = compactShape,
                    modifier = Modifier.height(30.dp),
                ) {
                    Text("Copy Bug Report", fontSize = 11.sp, color = DevAccentCyan, fontWeight = FontWeight.SemiBold)
                }

                // Logs Folder
                DesktopOutlinedButton(
                    onClick = {
                        if (!com.lagradost.cloudstream3.desktop.ui.components.openLogsFolder()) {
                            onEvent(DevStudioUiEvent.ShowHudToast("Could not open logs folder"))
                        }
                    },
                    border = androidx.compose.foundation.BorderStroke(1.dp, DevBorderDark),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    shape = compactShape,
                    modifier = Modifier.height(30.dp),
                ) {
                    Text("Logs Folder", fontSize = 11.sp, color = Color.LightGray, fontWeight = FontWeight.Medium)
                }

                // Discord Community
                DesktopOutlinedButton(
                    onClick = {
                        try {
                            java.awt.Desktop.getDesktop().browse(java.net.URI("https://discord.gg/cgy9GZcdAH"))
                        } catch (e: Throwable) { com.lagradost.common.logging.AppLogger.d("DevStudioView", "Discord browser launch note: ${e.message}") }
                    },
                    border = androidx.compose.foundation.BorderStroke(1.dp, DevAccentCyan.copy(alpha = 0.5f)),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    shape = compactShape,
                    modifier = Modifier.height(30.dp),
                ) {
                    Text("Discord (benene)", fontSize = 11.sp, color = DevAccentCyan, fontWeight = FontWeight.SemiBold)
                }

                // Switch to Advanced Mode
                DesktopFilledTonalButton(
                    onClick = { onEvent(DevStudioUiEvent.ToggleAdvancedMode) },
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = DevCardDark,
                        contentColor = Color.LightGray,
                    ),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    shape = compactShape,
                    modifier = Modifier.height(30.dp),
                ) {
                    Icon(Icons.Default.Terminal, contentDescription = null, tint = Color.LightGray, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Advanced Mode", fontSize = 11.sp, fontWeight = FontWeight.Medium)
                }

                // Pop-out / Dock Toggle
                DesktopIconButton(
                    onClick = {
                        if (isDetached) {
                            DevStudioState.dockToMain()
                        } else {
                            DevStudioState.detachToWindow()
                        }
                    },
                    modifier = Modifier.size(30.dp),
                ) {
                    Icon(
                        if (isDetached) Icons.Default.VerticalAlignBottom else Icons.AutoMirrored.Filled.OpenInNew,
                        contentDescription = "Toggle Window Mode",
                        tint = Color.LightGray,
                        modifier = Modifier.size(16.dp),
                    )
                }

                // Close Button
                DesktopIconButton(
                    onClick = onClose,
                    modifier = Modifier.size(30.dp),
                ) {
                    Icon(Icons.Default.Close, contentDescription = "Close", tint = Color.LightGray, modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}
