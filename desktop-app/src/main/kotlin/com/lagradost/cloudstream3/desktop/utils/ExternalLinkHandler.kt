package com.lagradost.cloudstream3.desktop.utils

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.lagradost.cloudstream3.desktop.ui.components.CloudstreamAlertDialog
import com.lagradost.cloudstream3.desktop.ui.components.DesktopButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopOutlinedButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopTextButton
import com.lagradost.common.logging.AppLogger
import com.lagradost.common.storage.DesktopDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.Desktop
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.File
import java.net.URI

object ExternalLinkHandler {
    fun isExternalBrowserAllowed(): Boolean {
        return DesktopDataStore.getKey<Boolean>(DesktopDataStore.PREF_ALLOW_EXTERNAL_BROWSER) ?: true
    }

    fun isIsolatedBrowserEnabled(): Boolean {
        return DesktopDataStore.getKey<Boolean>(DesktopDataStore.PREF_ISOLATED_EXTERNAL_BROWSER) ?: true
    }

    fun isDontAskEnabled(): Boolean {
        return DesktopDataStore.getKey<Boolean>(DesktopDataStore.PREF_DONT_ASK_EXTERNAL_LINKS) ?: false
    }

    fun copyToClipboard(text: String): Boolean {
        val writeAwt: () -> Boolean = {
            var copied = false
            for (attempt in 0 until 3) {
                try {
                    val selection = StringSelection(text)
                    Toolkit.getDefaultToolkit().systemClipboard.setContents(selection, selection)
                    copied = true
                    break
                } catch (_: IllegalStateException) {
                    // Windows clipboard can be briefly locked by another window or modal popup.
                    if (attempt < 2) Thread.sleep(35L)
                }
            }
            copied
        }

        val awtOk = try {
            if (javax.swing.SwingUtilities.isEventDispatchThread() || java.awt.GraphicsEnvironment.isHeadless()) {
                writeAwt()
            } else {
                var result = false
                javax.swing.SwingUtilities.invokeAndWait { result = writeAwt() }
                result
            }
        } catch (e: Throwable) {
            AppLogger.w("ExternalLinkHandler", "AWT clipboard write fallback: ${e.message}")
            false
        }
        if (awtOk) return true

        if (System.getProperty("os.name").lowercase().contains("win")) {
            val clipOk = try {
                val proc = ProcessBuilder("clip.exe").start()
                proc.outputStream.use { out ->
                    out.write(text.toByteArray(java.nio.charset.StandardCharsets.UTF_16LE))
                }
                proc.waitFor() == 0
            } catch (e: Throwable) {
                AppLogger.e("ExternalLinkHandler", "Failed to copy to clipboard via clip.exe: ${e.message}")
                false
            }
            if (clipOk) return true
        }
        return false
    }

    fun launchSystemBrowser(url: String): Boolean {
        appScope.launch(Dispatchers.IO) {
            try {
                if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                    Desktop.getDesktop().browse(URI.create(url))
                } else {
                    val os = System.getProperty("os.name").lowercase()
                    when {
                        os.contains("win") -> Runtime.getRuntime().exec(arrayOf("rundll32", "url.dll,FileProtocolHandler", url))
                        os.contains("mac") -> Runtime.getRuntime().exec(arrayOf("open", url))
                        os.contains("nix") || os.contains("nux") -> Runtime.getRuntime().exec(arrayOf("xdg-open", url))
                    }
                }
            } catch (e: Exception) {
                AppLogger.e("ExternalLinkHandler", "Failed to open link '$url' in browser: ${e.message}")
                copyToClipboard(url)
            }
        }
        return true
    }

    fun launchStandaloneIsolatedBrowser(url: String) {
        val sessionDirName = "CloudStream_Sandbox_${System.currentTimeMillis()}"
        val userDataDir = File(System.getProperty("java.io.tmpdir"), sessionDirName).apply { mkdirs() }

        val browserFile = NativeBrowserManager.systemBrowserExecutable.value
        if (browserFile == null || !browserFile.exists()) {
            AppLogger.w("ExternalLinkHandler", "No Edge or Chrome found for standalone sandbox. Falling back to system browser.")
            launchSystemBrowser(url)
            return
        }

        AppLogger.i("ExternalLinkHandler", "Launching standalone sandbox for $url")
        val process = ProcessBuilder(
            browserFile.absolutePath,
            "--app=$url",
            "--user-data-dir=${userDataDir.absolutePath}",
            "--window-size=1280,720",
            "--block-new-web-contents",
            "--disable-popup-blocking=false",
            "--disable-extensions",
            "--disable-component-extensions-with-background-pages",
            "--disable-background-networking",
            "--disable-sync",
            "--no-default-browser-check",
            "--no-first-run",
        ).start()

        appScope.launch(Dispatchers.IO) {
            try {
                process.waitFor()
                delay(1000)
                userDataDir.deleteRecursively()
                AppLogger.i("ExternalLinkHandler", "Standalone sandbox closed, cleaned up $sessionDirName")
            } catch (e: Exception) {
                AppLogger.e("ExternalLinkHandler", "Error cleaning up standalone sandbox: ${e.message}")
            }
        }
    }

    fun openOrPrompt(url: String, onPromptNeeded: (String) -> Unit) {
        appScope.launch(Dispatchers.IO) {
            if (!isExternalBrowserAllowed()) {
                AppLogger.i("ExternalLinkHandler", "External browser toggle is OFF. Ignored link click: $url")
                return@launch
            }

            if (isDontAskEnabled()) {
                if (isIsolatedBrowserEnabled()) {
                    launchStandaloneIsolatedBrowser(url)
                } else {
                    launchSystemBrowser(url)
                }
            } else {
                withContext(Dispatchers.Main) {
                    onPromptNeeded(url)
                }
            }
        }
    }
}

@Composable
fun ExternalLinkConfirmationDialog(
    url: String?,
    onDismiss: () -> Unit,
) {
    if (url.isNullOrBlank()) return

    var dontAskAgain by remember { mutableStateOf(false) }
    var isIsolatedBrowser by remember { mutableStateOf(true) }
    LaunchedEffect(url) {
        isIsolatedBrowser = withContext(Dispatchers.IO) {
            ExternalLinkHandler.isIsolatedBrowserEnabled()
        }
    }

    CloudstreamAlertDialog(
        show = true,
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "External Link",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "You are about to open an external link. How would you like to open it?",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = url,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 3,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
                Spacer(modifier = Modifier.height(16.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = dontAskAgain,
                        onCheckedChange = { dontAskAgain = it },
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Don't ask me again",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        },
        confirmButton = {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(top = 8.dp),
            ) {
                DesktopOutlinedButton(
                    onClick = {
                        ExternalLinkHandler.copyToClipboard(url)
                        onDismiss()
                    },
                ) {
                    Text("Copy")
                }
                DesktopButton(
                    onClick = {
                        appScope.launch(Dispatchers.IO) {
                            if (dontAskAgain) {
                                DesktopDataStore.setKey(DesktopDataStore.PREF_DONT_ASK_EXTERNAL_LINKS, true)
                            }
                            if (isIsolatedBrowser) {
                                ExternalLinkHandler.launchStandaloneIsolatedBrowser(url)
                            } else {
                                ExternalLinkHandler.launchSystemBrowser(url)
                            }
                        }
                        onDismiss()
                    },
                ) {
                    Text(if (isIsolatedBrowser) "Open Sandboxed" else "Open in Browser")
                }
            }
        },
        dismissButton = {
            DesktopTextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}
