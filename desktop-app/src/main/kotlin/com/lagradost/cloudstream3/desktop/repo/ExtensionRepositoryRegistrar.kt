package com.lagradost.cloudstream3.desktop.repo

import com.lagradost.cloudstream3.desktop.sandbox.host.SandboxSecurityPolicy
import com.lagradost.cloudstream3.desktop.ui.components.AppToastManager
import com.lagradost.cloudstream3.ui.settings.extensions.RepositoryData
import com.lagradost.common.logging.AppLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal class ExtensionRepositoryRegistrar(
    private val isBlocked: (String) -> Boolean = SandboxSecurityPolicy::isBlockedOrPrivateUrl,
    private val save: suspend (RepositoryData) -> Boolean,
    private val syncBatch: (suspend (List<RepositoryData>) -> Unit)? = null,
    private val notifySummary: ((List<RepositoryData>) -> Unit)? = null,
    private val scope: CoroutineScope = CoroutineScope(Dispatchers.IO + SupervisorJob()),
) {
    private val batchLock = Any()
    private val pendingSync = mutableListOf<RepositoryData>()
    private val pendingToast = mutableListOf<RepositoryData>()
    private var syncJob: Job? = null
    private var toastJob: Job? = null

    suspend fun register(
        rawName: String?,
        rawUrl: String?,
        rawIcon: String? = null,
    ): Boolean {
        val normalized = validate(rawName, rawUrl, rawIcon) ?: return false
        val savedNew = save(normalized)
        if (!savedNew) return false

        schedulePostRegisterWork(normalized)
        return true
    }

    private fun validate(
        rawName: String?,
        rawUrl: String?,
        rawIcon: String?,
    ): RepositoryData? {
        val input = rawUrl?.trim()?.takeIf { it.length in 1..MAX_URL_LENGTH } ?: return null
        val parsed = input.toHttpUrlOrNull() ?: return null
        if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) return null

        val cleanUrl = parsed.newBuilder().fragment(null).build().toString()
        if (isBlocked(cleanUrl)) {
            AppLogger.w("ExtensionRepositoryRegistrar: Rejected blocked or private repository URL: $cleanUrl")
            return null
        }

        val cleanName = rawName.orEmpty().take(MAX_NAME_LENGTH)
            .filterNot { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }
            .trim()
            .ifEmpty { parsed.host }

        val cleanIcon = rawIcon?.trim()?.takeIf { candidate ->
            if (candidate.length !in 1..MAX_URL_LENGTH) return@takeIf false
            val iconHttp = candidate.toHttpUrlOrNull() ?: return@takeIf false
            iconHttp.username.isEmpty() && iconHttp.password.isEmpty() && !isBlocked(iconHttp.toString())
        }

        return RepositoryData(iconUrl = cleanIcon, name = cleanName, url = cleanUrl)
    }

    private fun schedulePostRegisterWork(repo: RepositoryData) {
        if (syncBatch != null) {
            synchronized(batchLock) {
                pendingSync.add(repo)
                syncJob?.cancel()
                syncJob = scope.launch {
                    delay(SYNC_DEBOUNCE_MS)
                    val batch = synchronized(batchLock) {
                        val copy = pendingSync.toList()
                        pendingSync.clear()
                        copy
                    }
                    if (batch.isNotEmpty()) {
                        runCatching { syncBatch.invoke(batch) }
                            .onFailure { AppLogger.w("Failed syncing auto-registered repositories: ${it.message}") }
                    }
                }
            }
        }

        if (notifySummary != null) {
            synchronized(batchLock) {
                pendingToast.add(repo)
                toastJob?.cancel()
                toastJob = scope.launch {
                    delay(TOAST_DEBOUNCE_MS)
                    val batch = synchronized(batchLock) {
                        val copy = pendingToast.toList()
                        pendingToast.clear()
                        copy
                    }
                    if (batch.isNotEmpty()) {
                        notifySummary.invoke(batch)
                    }
                }
            }
        }
    }

    companion object {
        private const val MAX_NAME_LENGTH = 120
        private const val MAX_URL_LENGTH = 2048
        private const val SYNC_DEBOUNCE_MS = 450L
        private const val TOAST_DEBOUNCE_MS = 1800L

        val current = ExtensionRepositoryRegistrar(
            save = { RepositoryStorage.saveRepository(it, updateExisting = false) },
            syncBatch = { batch ->
                PluginCatalogSync.syncRepositories(batch.map { it.url })
            },
            notifySummary = { batch ->
                val msg = if (batch.size == 1) {
                    "Added repository '${batch.first().name}' from extension."
                } else {
                    "Added ${batch.size} repositories from extension."
                }
                AppToastManager.showSuccess(msg)
            },
        )
    }
}
