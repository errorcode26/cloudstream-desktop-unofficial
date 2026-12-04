package com.lagradost.cloudstream3.desktop.repo

import com.lagradost.cloudstream3.desktop.sandbox.host.SandboxSecurityPolicy
import com.lagradost.cloudstream3.desktop.ui.components.AppToastManager
import com.lagradost.cloudstream3.ui.settings.extensions.RepositoryData
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.IOException

internal class ExtensionRepositoryApprovals(
    private val isSaved: (String) -> Boolean,
    private val isBlocked: (String) -> Boolean,
    private val save: suspend (RepositoryData) -> Boolean,
    private val notifyPending: () -> Unit = {},
) {
    private val _pending = MutableStateFlow<List<RepositoryData>>(emptyList())
    val pending = _pending.asStateFlow()
    private val declined = linkedSetOf<String>()
    private val approving = mutableSetOf<String>()

    @Synchronized
    fun request(rawName: String?, rawUrl: String?) {
        val input = rawUrl?.trim()?.takeIf { it.length in 1..MAX_URL_LENGTH } ?: return
        val parsed = input.toHttpUrlOrNull() ?: return
        if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) return
        val url = parsed.newBuilder().fragment(null).build().toString()
        val requests = _pending.value
        if (requests.size + approving.size >= MAX_PENDING || url in declined || url in approving ||
            requests.any { it.url == url } || isSaved(url)
        ) return
        val name = rawName.orEmpty().take(MAX_NAME_LENGTH)
            .filterNot { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }
            .trim().ifEmpty { parsed.host }
        _pending.value = requests + RepositoryData(name = name, url = url)
        if (requests.isEmpty()) notifyPending()
    }

    @Synchronized
    fun decline(url: String) {
        val requests = _pending.value
        if (requests.none { it.url == url }) return
        _pending.value = requests.filterNot { it.url == url }
        if (declined.size == MAX_DECLINED) declined.remove(declined.first())
        declined.add(url)
    }

    suspend fun approve(url: String): Boolean {
        val request = synchronized(this) {
            val candidate = _pending.value.firstOrNull { it.url == url } ?: return false
            approving.add(url)
            _pending.value = _pending.value.filterNot { it.url == url }
            candidate
        }
        return try {
            if (isSaved(url)) return false
            if (isBlocked(url)) throw IOException("Repository address is private, invalid, or unreachable")
            save(request)
        } catch (e: Exception) {
            synchronized(this) {
                _pending.value = listOf(request) + _pending.value
            }
            throw e
        } finally {
            synchronized(this) { approving.remove(url) }
        }
    }

    companion object {
        private const val MAX_PENDING = 24
        private const val MAX_DECLINED = 128
        private const val MAX_NAME_LENGTH = 120
        private const val MAX_URL_LENGTH = 2048

        val current = ExtensionRepositoryApprovals(
            isSaved = { url -> RepositoryStorage.getSavedRepositories().any { it.url.toHttpUrlOrNull()?.toString() == url } },
            isBlocked = SandboxSecurityPolicy::isBlockedOrPrivateUrl,
            save = { RepositoryStorage.saveRepository(it, updateExisting = false) },
            notifyPending = { AppToastManager.showInfo("An extension requested a repository. Review it in Extensions → Repositories.") },
        )
    }
}
