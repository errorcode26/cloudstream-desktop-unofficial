package com.lagradost.cloudstream3.desktop.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lagradost.cloudstream3.desktop.backup.DesktopBackupEngine
import com.lagradost.cloudstream3.desktop.init.CrashRecoveryManager
import com.lagradost.common.db.DatabaseFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Startup dialog displayed when an abnormal termination or crash is detected from the prior session.
 * Uses shared CloudstreamAlertDialog wrapper to ensure strict Amoled/Dark consistency.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CrashRecoveryDialog() {
    val quarantinedFile = DatabaseFactory.lastQuarantinedBackupFile
    if (!CrashRecoveryManager.hasCrashDetected && quarantinedFile == null) return
    val scope = rememberCoroutineScope()
    var copyingLogs by remember { mutableStateOf(false) }
    val recoveringCrash = CrashRecoveryManager.hasCrashDetected

    CloudstreamAlertDialog(
        show = true,
        modifier = Modifier.widthIn(min = 440.dp, max = 620.dp),
        onDismissRequest = {
            CrashRecoveryManager.dismiss()
            DatabaseFactory.clearLastQuarantinedBackupNotice()
        },
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.Warning,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(24.dp),
                )
                Text(
                    text = if (quarantinedFile != null) "Database Recovery Triggered" else "Previous Session Ended Unexpectedly",
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp,
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = if (quarantinedFile != null) {
                        "CloudStream Desktop detected SQLite corruption on startup and quarantined your previous database to ${quarantinedFile.name}. You can restore from an automatic safety backup under Settings -> Advanced -> Backup & Restore."
                    } else {
                        "CloudStream Desktop closed unexpectedly. Copy the crash report or find last-crash.txt in the logs folder."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    lineHeight = 20.sp,
                )
            }
        },
        confirmButton = {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                DesktopOutlinedButton(
                    onClick = {
                        scope.launch(Dispatchers.IO) {
                            runCatching {
                                java.awt.Desktop.getDesktop().open(DesktopBackupEngine.getBackupsRootDir())
                            }.onFailure {
                                AppToastManager.showError("Could not open backups folder")
                            }
                        }
                    },
                ) {
                    Icon(
                        imageVector = Icons.Default.Backup,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Backups", maxLines = 1, softWrap = false)
                }

                DesktopOutlinedButton(
                    onClick = {
                        if (openLogsFolder()) {
                            AppToastManager.showInfo("Opened logs folder in Explorer")
                        } else {
                            AppToastManager.showError("Could not open logs folder")
                        }
                    },
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Open Logs", maxLines = 1, softWrap = false)
                }

                DesktopButton(
                    onClick = {
                        if (!copyingLogs) {
                            copyingLogs = true
                            scope.launch {
                                try {
                                    val copied = (recoveringCrash && copyLastCrashReportToClipboard()) ||
                                        copyDiagnosticLogsToClipboard()
                                    if (copied) {
                                        AppToastManager.showSuccess("Diagnostic logs copied to clipboard")
                                        CrashRecoveryManager.dismiss()
                                        DatabaseFactory.clearLastQuarantinedBackupNotice()
                                    } else {
                                        AppToastManager.showError("Failed to copy crash logs")
                                    }
                                } finally {
                                    copyingLogs = false
                                }
                            }
                        }
                    },
                    enabled = !copyingLogs,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) {
                    Icon(
                        imageVector = Icons.Default.ContentCopy,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = when {
                            copyingLogs -> "Copying…"
                            recoveringCrash -> "Copy Crash Report"
                            else -> "Copy Diagnostics"
                        },
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        },
        dismissButton = {
            DesktopTextButton(
                onClick = {
                    CrashRecoveryManager.dismiss()
                    DatabaseFactory.clearLastQuarantinedBackupNotice()
                },
            ) {
                Text("Dismiss", maxLines = 1, softWrap = false)
            }
        },
    )
}
