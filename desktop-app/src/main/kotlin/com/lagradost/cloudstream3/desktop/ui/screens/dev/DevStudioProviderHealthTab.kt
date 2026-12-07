package com.lagradost.cloudstream3.desktop.ui.screens.dev

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lagradost.cloudstream3.desktop.ui.components.DesktopBadgePill
import com.lagradost.cloudstream3.desktop.ui.components.DesktopButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopOutlinedButton
import com.lagradost.runtime.executor.PluginHealthStats
import com.lagradost.runtime.executor.PluginHealthStatus

// -------------------------------------------------------------------------------------------------
// TAB 4: Provider Health & Circuit Breakers
// -------------------------------------------------------------------------------------------------

@Composable
internal fun ProviderHealthTabContent(
    state: DevStudioUiState,
    onEvent: (DevStudioUiEvent) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
            .verticalScroll(rememberScrollState()),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("JVM and WebView2 resources", style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DesktopOutlinedButton(
                    enabled = !state.isCapturingMemory,
                    onClick = { onEvent(DevStudioUiEvent.CaptureMemory) },
                ) {
                    Text(if (state.isCapturingMemory) "Capturing…" else "Capture memory")
                }
                if (state.memoryReports.isNotEmpty()) {
                    DesktopOutlinedButton(onClick = { onEvent(DevStudioUiEvent.CopyMemoryReports) }) {
                        Text("Copy snapshots")
                    }
                }
            }
            state.memoryReports.lastOrNull()?.let {
                Surface(shape = RoundedCornerShape(8.dp), color = DevCardDark, modifier = Modifier.fillMaxWidth()) {
                    Text(it.format(), modifier = Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        Spacer(Modifier.height(20.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Plugin & Provider Circuit Breakers", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)

            if (state.pluginHealth.isNotEmpty()) {
                DesktopButton(
                    onClick = { onEvent(DevStudioUiEvent.ResetAllCircuits) },
                    colors = ButtonDefaults.buttonColors(containerColor = DevAccentCyan.copy(alpha = 0.2f)),
                    shape = com.lagradost.cloudstream3.desktop.ui.theme.LocalDesktopButtonShapes.current.compact,
                    modifier = Modifier.height(30.dp),
                ) {
                    Text("Reset All Circuits", fontSize = 11.sp, color = DevAccentCyan, fontWeight = FontWeight.Bold)
                }
            }
        }

        Spacer(Modifier.height(14.dp))

        if (state.pluginHealth.isEmpty()) {
            Box(modifier = Modifier.fillMaxWidth().height(150.dp), contentAlignment = Alignment.Center) {
                Text("No provider traffic recorded yet in this session", color = Color.Gray, fontSize = 13.sp)
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                state.pluginHealth.values.sortedBy { it.providerName }.forEach { health ->
                    androidx.compose.runtime.key(health.providerName) {
                        ProviderHealthDetailCard(
                            health = health,
                            onReset = { onEvent(DevStudioUiEvent.ResetCircuit(health.providerName)) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ProviderHealthDetailCard(
    health: PluginHealthStats,
    onReset: () -> Unit,
) {
    val (statusColor, statusLabel) = when (health.status) {
        PluginHealthStatus.HEALTHY -> Pair(DevLevelDebug, "HEALTHY")
        PluginHealthStatus.DEGRADED -> Pair(DevLevelWarn, "DEGRADED (${health.consecutiveFailures} fails)")
        PluginHealthStatus.TRIPPED_AUTO_DISABLED -> Pair(DevLevelError, "TRIPPED / BLOCKED")
        PluginHealthStatus.HALF_OPEN -> Pair(DevAccentCyan, "HALF-OPEN (TESTING)")
    }

    Surface(
        color = DevCardDark,
        shape = RoundedCornerShape(8.dp),
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            if (health.status == PluginHealthStatus.TRIPPED_AUTO_DISABLED) DevLevelError else DevBorderDark,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = health.providerName,
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    DesktopBadgePill(
                        text = statusLabel,
                        containerColor = statusColor.copy(alpha = 0.2f),
                        contentColor = statusColor,
                        shape = RoundedCornerShape(4.dp),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                    )
                }

                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Calls: ${health.totalCalls} (${health.successfulCalls} OK / ${health.failedCalls} Failed) • Avg Latency: ${health.averageLatencyMs}ms",
                    color = Color.Gray,
                    fontSize = 11.sp,
                )

                if (health.lastFailureReason != null) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "Last Failure: ${health.lastFailureReason}",
                        color = DevLevelWarn,
                        fontSize = 10.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (health.status == PluginHealthStatus.TRIPPED_AUTO_DISABLED || health.status == PluginHealthStatus.DEGRADED) {
                DesktopButton(
                    onClick = onReset,
                    colors = ButtonDefaults.buttonColors(containerColor = DevAccentCyan.copy(alpha = 0.25f)),
                    shape = com.lagradost.cloudstream3.desktop.ui.theme.LocalDesktopButtonShapes.current.compact,
                    modifier = Modifier.height(30.dp),
                ) {
                    Text("Reset Circuit", fontSize = 11.sp, color = DevAccentCyan, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
