package com.lagradost.cloudstream3.desktop.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lagradost.cloudstream3.desktop.platform.player.DesktopPlayerNativeHost
import com.lagradost.cloudstream3.desktop.platform.player.PlayerRuntimeDiagnostics
import com.lagradost.cloudstream3.desktop.utils.ExternalLinkHandler
import com.lagradost.common.platform.PlatformPaths
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

object LinuxRuntimeSetupState {
    var isEnabled by mutableStateOf(true)
    var isDismissedForSession by mutableStateOf(false)
}

@Composable
fun LinuxRuntimeSetupDialog() {
    if (!LinuxRuntimeSetupState.isEnabled || PlatformPaths.currentOS != PlatformPaths.OS.LINUX) return
    if (LinuxRuntimeSetupState.isDismissedForSession) return

    val scope = rememberCoroutineScope()
    var diagnostics by remember { mutableStateOf<PlayerRuntimeDiagnostics?>(null) }
    var isChecking by remember { mutableStateOf(false) }

    fun runProbe(notifyOnReady: Boolean) {
        isChecking = true
        scope.launch(Dispatchers.IO) {
            val result = DesktopPlayerNativeHost.current.inspectRuntimeDiagnostics()
            withContext(Dispatchers.Main) {
                diagnostics = result
                isChecking = false
                if (!result.hasMissingDependencies) {
                    if (notifyOnReady) {
                        AppToastManager.showSuccess("All Linux video playback runtimes detected.")
                    }
                    LinuxRuntimeSetupState.isDismissedForSession = true
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        runProbe(notifyOnReady = false)
    }

    val currentDiag = diagnostics ?: return
    if (!currentDiag.hasMissingDependencies) return

    val missingDeps = currentDiag.dependencies.filterNot { it.isAvailable }
    val copyableHints = missingDeps.mapNotNull { it.installHint }.distinct().joinToString("\n")

    CloudstreamAlertDialog(
        show = true,
        onDismissRequest = { LinuxRuntimeSetupState.isDismissedForSession = true },
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.Warning,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(24.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text("Missing Linux Playback Libraries", fontWeight = FontWeight.Bold)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Browsing works, but playback requires these system libraries:",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                currentDiag.dependencies.forEach { dep ->
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (dep.isAvailable) {
                            Color(0xFF1B5E20).copy(alpha = 0.18f)
                        } else {
                            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.25f)
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = if (dep.isAvailable) Icons.Default.CheckCircle else Icons.Default.Warning,
                                    contentDescription = null,
                                    tint = if (dep.isAvailable) Color(0xFF4CAF50) else MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = "${dep.name}: ${if (dep.isAvailable) "Ready" else "Missing"}",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (dep.isAvailable) Color(0xFF81C784) else MaterialTheme.colorScheme.error,
                                )
                            }
                            Text(
                                text = dep.detail.take(140),
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                if (copyableHints.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = copyableHints,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f),
                            )
                            DesktopIconButton(
                                onClick = {
                                    ExternalLinkHandler.copyToClipboard(copyableHints)
                                    AppToastManager.showSuccess("Install commands copied to clipboard.")
                                },
                                modifier = Modifier.size(30.dp),
                            ) {
                                Icon(
                                    Icons.Default.ContentCopy,
                                    contentDescription = "Copy install commands",
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            DesktopButton(
                onClick = { LinuxRuntimeSetupState.isDismissedForSession = true },
            ) {
                Text("Continue Anyway")
            }
        },
        dismissButton = {
            DesktopTextButton(
                onClick = { if (!isChecking) runProbe(notifyOnReady = true) },
                enabled = !isChecking,
            ) {
                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (isChecking) "Checking..." else "Re-check")
            }
        },
    )
}
