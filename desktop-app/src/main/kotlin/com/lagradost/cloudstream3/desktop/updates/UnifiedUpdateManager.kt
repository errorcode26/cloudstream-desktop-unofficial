package com.lagradost.cloudstream3.desktop.updates

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
import com.lagradost.cloudstream3.desktop.AppConfig
import com.lagradost.cloudstream3.desktop.download.AppDownloadManager
import com.lagradost.cloudstream3.desktop.player.ytdl.DesktopYtDlpBinary
import com.lagradost.cloudstream3.desktop.torrent.DesktopTorrServerBinary
import com.lagradost.common.logging.AppLogger
import com.lagradost.common.platform.PlatformPaths
import com.lagradost.common.storage.DesktopDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.awt.Desktop
import java.io.File
import java.io.StringReader
import java.net.URI
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

enum class UpdateType {
    APP_CLIENT,
    TORRENT_ENGINE,
    STREAM_RESOLVER,
}

data class PendingUpdate(
    val id: String,
    val type: UpdateType,
    val title: String,
    val currentVersion: String,
    val newVersion: String,
    val releaseNotes: String?,
    val downloadUrl: String,
    val releaseHtmlUrl: String? = null,
    val publishedAt: String? = null,
    val assetName: String? = null,
    val assetSize: Long = 0L,
    val expectedSha256: String? = null,
)

@JsonIgnoreProperties(ignoreUnknown = true)
data class GitHubAsset(
    val name: String,
    val browser_download_url: String,
    val size: Long = 0L,
    val digest: String? = null,
)

data class CompanionBinarySource(
    val tag: String,
    val downloadUrl: String,
    val expectedSha256: String?,
)

@JsonIgnoreProperties(ignoreUnknown = true)
data class GitHubApiRelease(
    val tag_name: String,
    val name: String? = null,
    val body: String? = null,
    val html_url: String,
    val published_at: String? = null,
    val prerelease: Boolean = false,
    val draft: Boolean = false,
    val assets: List<GitHubAsset> = emptyList(),
)

object UnifiedUpdateManager {
    const val PREF_TORRSERVER_VERSION = "TORRSERVER_INSTALLED_VERSION"
    const val DEFAULT_TORRSERVER_VERSION = "MatriX.144.1"
    const val PREF_YTDL_VERSION = "YTDL_INSTALLED_VERSION"
    const val DEFAULT_YTDL_VERSION = "2025.01.26"
    const val PREF_IGNORED_UPDATE_PREFIX = "pref_ignored_update_"
    private const val PREF_RELEASE_HISTORY_ETAG = "PREF_RELEASE_HISTORY_ETAG"
    private const val PREF_RELEASE_HISTORY_JSON = "PREF_RELEASE_HISTORY_JSON"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val client: OkHttpClient get() = com.lagradost.cloudstream3.app.baseClient
    private val mapper = jacksonObjectMapper()

    @Volatile
    internal var githubApiBaseUrl: String = "https://api.github.com"

    @Volatile
    internal var githubWebBaseUrl: String = "https://github.com"

    @Volatile
    internal var appVersionOverride: String? = null

    internal fun resetForTesting() {
        githubApiBaseUrl = "https://api.github.com"
        githubWebBaseUrl = "https://github.com"
        appVersionOverride = null
        hasCheckedInitial = false
        _availableUpdates.value = emptyList()
        _activeDialogUpdate.value = null
        _releaseHistory.value = emptyList()
        _releaseHistoryError.value = null
        _isFetchingHistory.value = false
    }

    private val _availableUpdates = MutableStateFlow<List<PendingUpdate>>(emptyList())
    val availableUpdates: StateFlow<List<PendingUpdate>> = _availableUpdates.asStateFlow()

    private val _activeDialogUpdate = MutableStateFlow<PendingUpdate?>(null)
    val activeDialogUpdate: StateFlow<PendingUpdate?> = _activeDialogUpdate.asStateFlow()

    private val _releaseHistory = MutableStateFlow<List<GitHubApiRelease>>(emptyList())
    val releaseHistory: StateFlow<List<GitHubApiRelease>> = _releaseHistory.asStateFlow()

    private val _releaseHistoryError = MutableStateFlow<String?>(null)
    val releaseHistoryError: StateFlow<String?> = _releaseHistoryError.asStateFlow()

    private val _isFetchingHistory = MutableStateFlow(false)
    val isFetchingHistory: StateFlow<Boolean> = _isFetchingHistory.asStateFlow()

    private fun githubApiRequest(url: String, etag: String? = null): Request {
        return Request.Builder()
            .url(url)
            .header("Accept", "application/vnd.github.v3+json")
            .header("User-Agent", "CloudStream-Desktop/${AppConfig.APP_VERSION}")
            .apply {
                if (!etag.isNullOrBlank()) {
                    header("If-None-Match", etag)
                }
            }
            .build()
    }

    fun resolveInstallerAsset(
        release: GitHubApiRelease,
        flavor: PlatformPaths.Flavor = PlatformPaths.installationFlavor,
    ): GitHubAsset? {
        return when (flavor) {
            PlatformPaths.Flavor.PORTABLE -> {
                release.assets.firstOrNull { it.name.contains("portable", ignoreCase = true) && it.name.endsWith(".zip", ignoreCase = true) }
            }
            PlatformPaths.Flavor.MSI -> {
                release.assets.firstOrNull { it.name.endsWith(".msi", ignoreCase = true) }
                    ?: release.assets.firstOrNull { it.name.startsWith("CloudStream-Setup", ignoreCase = true) && it.name.endsWith(".exe", ignoreCase = true) }
            }
            PlatformPaths.Flavor.INNO_SETUP -> {
                release.assets.firstOrNull { it.name.startsWith("CloudStream-Setup", ignoreCase = true) && it.name.endsWith(".exe", ignoreCase = true) }
                    ?: release.assets.firstOrNull { it.name.endsWith(".exe", ignoreCase = true) }
            }
        }
    }

    suspend fun fetchReleaseHistory(force: Boolean = false): List<GitHubApiRelease> = withContext(Dispatchers.IO) {
        if (!force && _releaseHistory.value.isNotEmpty()) return@withContext _releaseHistory.value
        _isFetchingHistory.value = true
        val cachedList = loadCachedReleaseHistory()
        var failureReason: String? = null

        try {
            val url = "$githubApiBaseUrl/repos/${AppConfig.GITHUB_REPO}/releases?per_page=30"
            val savedEtag = DesktopDataStore.getKey<String>(PREF_RELEASE_HISTORY_ETAG)
            val req = githubApiRequest(url, etag = if (cachedList.isNotEmpty()) savedEtag else null)

            client.newCall(req).execute().use { response ->
                when {
                    response.code == 304 && cachedList.isNotEmpty() -> {
                        _releaseHistory.value = cachedList
                        _releaseHistoryError.value = null
                        return@withContext cachedList
                    }
                    response.isSuccessful -> {
                        val body = response.body.string()
                        val list = mapper.readValue<List<GitHubApiRelease>>(body).filterNot { it.draft }
                        response.header("ETag")?.takeIf { it.isNotBlank() }?.let { etag ->
                            DesktopDataStore.setKey(PREF_RELEASE_HISTORY_ETAG, etag)
                        }
                        DesktopDataStore.setKey(PREF_RELEASE_HISTORY_JSON, body)
                        _releaseHistory.value = list
                        _releaseHistoryError.value = null
                        return@withContext list
                    }
                    else -> {
                        val rateRemaining = response.header("X-RateLimit-Remaining")
                        val rateReset = response.header("X-RateLimit-Reset")?.toLongOrNull()
                        val errorBody = runCatching { response.body.string() }.getOrNull().orEmpty()
                        failureReason = formatGitHubHttpError(response.code, rateRemaining, rateReset)
                        AppLogger.w(
                            "UnifiedUpdateManager fetchReleaseHistory HTTP ${response.code} " +
                                "(remaining=$rateRemaining): ${errorBody.take(240)}",
                        )
                    }
                }
            }
        } catch (t: Throwable) {
            failureReason = "Network error while contacting GitHub (${t.message ?: t::class.simpleName})."
            AppLogger.e("UnifiedUpdateManager fetchReleaseHistory error: ${t.message}", t)
        } finally {
            _isFetchingHistory.value = false
        }

        // Fall back to GitHub's Atom feed (independent of the api.github.com IP quota) or local disk cache.
        val atomFallback = fetchReleasesAtomFallback()
        if (atomFallback.isNotEmpty()) {
            _releaseHistory.value = atomFallback
            _releaseHistoryError.value = if (failureReason != null) {
                "$failureReason Showing releases via Atom feed."
            } else {
                null
            }
            return@withContext atomFallback
        }

        if (cachedList.isNotEmpty()) {
            _releaseHistory.value = cachedList
            _releaseHistoryError.value = failureReason?.let { "$it Showing cached history." }
            return@withContext cachedList
        }

        _releaseHistoryError.value = failureReason
        _releaseHistory.value
    }

    private fun loadCachedReleaseHistory(): List<GitHubApiRelease> {
        val raw = DesktopDataStore.getKey<String>(PREF_RELEASE_HISTORY_JSON) ?: return emptyList()
        return try {
            mapper.readValue<List<GitHubApiRelease>>(raw).filterNot { it.draft }
        } catch (t: Throwable) {
            AppLogger.w("UnifiedUpdateManager: Discarding unreadable cached release history (${t.message})")
            emptyList()
        }
    }

    private fun formatGitHubHttpError(code: Int, rateRemaining: String?, resetEpochSec: Long?): String {
        if (code == 403 && rateRemaining == "0") {
            val resetText = resetEpochSec?.let { epoch ->
                DateTimeFormatter.ofPattern("HH:mm 'UTC'").withZone(ZoneOffset.UTC).format(Instant.ofEpochSecond(epoch))
            }
            return if (resetText != null) {
                "GitHub API rate limit reached for this network IP (resets at $resetText)."
            } else {
                "GitHub API rate limit reached for this network IP."
            }
        }
        return "GitHub API returned HTTP $code."
    }

    private fun fetchReleasesAtomFallback(): List<GitHubApiRelease> {
        return try {
            val atomUrl = "$githubWebBaseUrl/${AppConfig.GITHUB_REPO}/releases.atom"
            val req = Request.Builder()
                .url(atomUrl)
                .header("Accept", "application/atom+xml, application/xml, text/xml")
                .header("User-Agent", "CloudStream-Desktop/${AppConfig.APP_VERSION}")
                .build()
            client.newCall(req).execute().use { response ->
                if (!response.isSuccessful) {
                    AppLogger.w("UnifiedUpdateManager releases.atom HTTP ${response.code}")
                    return emptyList()
                }
                parseReleasesAtom(response.body.string())
            }
        } catch (t: Throwable) {
            AppLogger.w("UnifiedUpdateManager releases.atom fallback failed: ${t.message}")
            emptyList()
        }
    }

    internal fun parseReleasesAtom(xmlBody: String): List<GitHubApiRelease> {
        if (xmlBody.isBlank()) return emptyList()
        return try {
            val factory = DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = true
                setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
                setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
                setFeature("http://xml.org/sax/features/external-general-entities", false)
                setFeature("http://xml.org/sax/features/external-parameter-entities", false)
                isExpandEntityReferences = false
            }
            val doc = factory.newDocumentBuilder().parse(InputSource(StringReader(xmlBody)))
            val entries = doc.getElementsByTagNameNS("*", "entry")
            val results = mutableListOf<GitHubApiRelease>()
            for (i in 0 until entries.length) {
                val entry = entries.item(i) as? Element ?: continue
                var htmlUrl = ""
                val links = entry.getElementsByTagNameNS("*", "link")
                for (j in 0 until links.length) {
                    val linkEl = links.item(j) as? Element ?: continue
                    val rel = linkEl.getAttribute("rel")
                    val href = linkEl.getAttribute("href")
                    if (href.isNotBlank() && (rel.isBlank() || rel == "alternate")) {
                        htmlUrl = href
                        break
                    }
                }
                val idText = entry.getElementsByTagNameNS("*", "id").item(0)?.textContent?.trim().orEmpty()
                val tag = when {
                    htmlUrl.contains("/releases/tag/") -> htmlUrl.substringAfterLast("/releases/tag/")
                    idText.contains('/') -> idText.substringAfterLast('/')
                    else -> ""
                }.trim()
                if (tag.isBlank()) continue

                val title = entry.getElementsByTagNameNS("*", "title").item(0)?.textContent?.trim()
                val updated = entry.getElementsByTagNameNS("*", "updated").item(0)?.textContent?.trim()
                val contentHtml = entry.getElementsByTagNameNS("*", "content").item(0)?.textContent
                val resolvedHtmlUrl = htmlUrl.ifBlank { "$githubWebBaseUrl/${AppConfig.GITHUB_REPO}/releases/tag/$tag" }
                results += GitHubApiRelease(
                    tag_name = tag,
                    name = title?.ifBlank { tag } ?: tag,
                    body = contentHtml?.let(::atomHtmlToPlainText),
                    html_url = resolvedHtmlUrl,
                    published_at = updated,
                    prerelease = tag.contains('-'),
                    draft = false,
                    assets = emptyList(),
                )
            }
            results
        } catch (t: Throwable) {
            AppLogger.w("UnifiedUpdateManager parseReleasesAtom failed: ${t.message}")
            emptyList()
        }
    }

    private fun atomHtmlToPlainText(html: String): String {
        val withBreaks = html
            .replace(Regex("(?i)<br\\s*/?>"), "\n")
            .replace(Regex("(?i)<li[^>]*>"), "\n• ")
            .replace(Regex("(?i)</(p|div|h[1-6]|tr|ul|ol)>"), "\n")
            .replace(Regex("<[^>]+>"), "")
        return withBreaks
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&nbsp;", " ")
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()
    }

    fun installRelease(release: GitHubApiRelease) {
        scope.launch {
            var installerAsset = resolveInstallerAsset(release)
            var downloadUrl = installerAsset?.browser_download_url ?: release.html_url
            var expectedSha256 = if (installerAsset != null) {
                fetchReleaseChecksum(release, installerAsset.name)
            } else null

            // Releases loaded from Atom fallback have no inline asset list; resolve from direct release checksums.
            if (installerAsset == null) {
                val expectedAssetName = getAppInstallerFile(release.tag_name).name
                val directChecksumsUrl = "$githubWebBaseUrl/${AppConfig.GITHUB_REPO}/releases/download/${release.tag_name}/checksums.txt"
                val directSha = runCatching {
                    val req = Request.Builder()
                        .url(directChecksumsUrl)
                        .header("User-Agent", "CloudStream-Desktop/${AppConfig.APP_VERSION}")
                        .build()
                    client.newCall(req).execute().use { resp ->
                        if (resp.isSuccessful) parseSha256(resp.body.string(), expectedAssetName) else null
                    }
                }.getOrNull()

                if (!directSha.isNullOrBlank()) {
                    installerAsset = GitHubAsset(
                        name = expectedAssetName,
                        browser_download_url = "$githubWebBaseUrl/${AppConfig.GITHUB_REPO}/releases/download/${release.tag_name}/$expectedAssetName",
                    )
                    downloadUrl = installerAsset.browser_download_url
                    expectedSha256 = directSha
                }
            }

            val update = PendingUpdate(
                id = "app_client_${release.tag_name}",
                type = UpdateType.APP_CLIENT,
                title = "CS3 Desktop Client",
                currentVersion = "v${AppConfig.APP_VERSION}",
                newVersion = release.tag_name,
                releaseNotes = release.body,
                downloadUrl = downloadUrl,
                releaseHtmlUrl = release.html_url,
                publishedAt = release.published_at,
                assetName = installerAsset?.name,
                assetSize = installerAsset?.size ?: 0L,
                expectedSha256 = expectedSha256,
            )
            withContext(Dispatchers.Main) {
                installUpdate(update)
            }
        }
    }

    private var hasCheckedInitial = false

    fun isUpdateIgnored(update: PendingUpdate): Boolean {
        val ignored = DesktopDataStore.getKey<String>("${PREF_IGNORED_UPDATE_PREFIX}${update.id}")
        return ignored != null && ignored == update.newVersion
    }

    fun ignoreUpdate(update: PendingUpdate) {
        DesktopDataStore.setKey("${PREF_IGNORED_UPDATE_PREFIX}${update.id}", update.newVersion)
        _availableUpdates.update { list -> list.filterNot { it.id == update.id } }
        dismissDialog()
    }

    fun getTorrServerInstalledVersion(): String {
        if (!com.lagradost.cloudstream3.desktop.torrent.DesktopTorrServerBinary().isInstalled()) return "Not Installed"
        return DesktopDataStore.getKey<String>(PREF_TORRSERVER_VERSION) ?: DEFAULT_TORRSERVER_VERSION
    }

    fun setTorrServerInstalledVersion(version: String) {
        DesktopDataStore.setKey(PREF_TORRSERVER_VERSION, version)
    }

    fun getYtDlpInstalledVersion(): String {
        if (!com.lagradost.cloudstream3.desktop.player.ytdl.DesktopYtDlpBinary().isInstalled()) return "Not Installed"
        return DesktopDataStore.getKey<String>(PREF_YTDL_VERSION) ?: DEFAULT_YTDL_VERSION
    }

    fun setYtDlpInstalledVersion(version: String) {
        DesktopDataStore.setKey(PREF_YTDL_VERSION, version)
    }

    suspend fun checkAllUpdates(force: Boolean = false) = withContext(Dispatchers.IO) {
        if (hasCheckedInitial && !force) return@withContext
        try {
            val appJob = async { checkAppUpdate(force = force) }
            val torrJob = async {
                if (DesktopTorrServerBinary().isInstalled()) {
                    checkTorrServerUpdate(force = force)
                } else {
                    null
                }
            }
            val ytdlJob = async {
                if (DesktopYtDlpBinary().isInstalled()) {
                    checkYtDlpUpdate(force = force)
                } else {
                    null
                }
            }

            val appUpdate = appJob.await()
            val torrUpdate = torrJob.await()
            val ytdlUpdate = ytdlJob.await()

            hasCheckedInitial = true

            if (_activeDialogUpdate.value == null) {
                val candidate = appUpdate ?: torrUpdate ?: ytdlUpdate
                if (candidate != null && !isUpdateIgnored(candidate)) {
                    _activeDialogUpdate.value = candidate
                }
            }
        } catch (t: Throwable) {
            AppLogger.e("UnifiedUpdateManager checkAllUpdates failed", t)
        }
    }

    suspend fun checkAppUpdate(force: Boolean = false): PendingUpdate? = withContext(Dispatchers.IO) {
        try {
            val url = "$githubApiBaseUrl/repos/${AppConfig.GITHUB_REPO}/releases?per_page=5"
            val req = githubApiRequest(url)

            client.newCall(req).execute().use { response ->
                if (response.isSuccessful) {
                    val body = response.body.string()
                    val releases = mapper.readValue<List<GitHubApiRelease>>(body)
                    val release = releases.firstOrNull { !it.draft } ?: return@withContext null
                    val remoteVersion = release.tag_name.removePrefix("v")
                    val currentVersion = appVersionOverride ?: AppConfig.APP_VERSION

                    val installerAsset = resolveInstallerAsset(release)
                    val downloadUrl = installerAsset?.browser_download_url ?: release.html_url
                    val expectedSha256 = if (installerAsset != null) {
                        fetchReleaseChecksum(release, installerAsset.name)
                    } else null

                    val isDevBuild = AppConfig.isDevBuild(currentVersion)
                    if (!isDevBuild && compareSemVer(remoteVersion, currentVersion) > 0) {
                        val update = PendingUpdate(
                            id = "app_client",
                            type = UpdateType.APP_CLIENT,
                            title = "CS3 Desktop Client",
                            currentVersion = "v$currentVersion",
                            newVersion = release.tag_name,
                            releaseNotes = release.body,
                            downloadUrl = downloadUrl,
                            releaseHtmlUrl = release.html_url,
                            publishedAt = release.published_at,
                            assetName = installerAsset?.name,
                            assetSize = installerAsset?.size ?: 0L,
                            expectedSha256 = expectedSha256,
                        )
                        if (!force && isUpdateIgnored(update)) {
                            _availableUpdates.update { list -> list.filterNot { it.id == update.id } }
                            return@withContext null
                        }
                        _availableUpdates.update { list -> list.filterNot { it.id == update.id } + update }
                        return@withContext update
                    } else {
                        _availableUpdates.update { list -> list.filterNot { it.id == "app_client" } }
                    }
                }
            }
        } catch (t: Throwable) {
            AppLogger.e("UnifiedUpdateManager checkAppUpdate error: ${t.message}", t)
        }
        null
    }

    suspend fun checkTorrServerUpdate(force: Boolean = false): PendingUpdate? = withContext(Dispatchers.IO) {
        try {
            val url = "$githubApiBaseUrl/repos/YouROK/TorrServer/releases/latest"
            val req = githubApiRequest(url)

            client.newCall(req).execute().use { response ->
                if (response.isSuccessful) {
                    val body = response.body.string()
                    val release = mapper.readValue<GitHubApiRelease>(body)
                    val remoteTag = release.tag_name
                    val installedTag = getTorrServerInstalledVersion()

                    if (compareTorrVersions(remoteTag, installedTag) > 0) {
                        val update = PendingUpdate(
                            id = "torrserver",
                            type = UpdateType.TORRENT_ENGINE,
                            title = "TorrServer Streaming Engine",
                            currentVersion = installedTag,
                            newVersion = remoteTag,
                            releaseNotes = release.body,
                            downloadUrl = release.html_url,
                            releaseHtmlUrl = release.html_url,
                            publishedAt = release.published_at,
                        )
                        if (!force && isUpdateIgnored(update)) {
                            _availableUpdates.update { list -> list.filterNot { it.id == update.id } }
                            return@withContext null
                        }
                        _availableUpdates.update { list -> list.filterNot { it.id == update.id } + update }
                        return@withContext update
                    } else {
                        _availableUpdates.update { list -> list.filterNot { it.id == "torrserver" } }
                    }
                }
            }
        } catch (t: Throwable) {
            AppLogger.e("UnifiedUpdateManager checkTorrServerUpdate error: ${t.message}", t)
        }
        null
    }

    suspend fun checkYtDlpUpdate(force: Boolean = false): PendingUpdate? = withContext(Dispatchers.IO) {
        try {
            val url = "$githubApiBaseUrl/repos/yt-dlp/yt-dlp/releases/latest"
            val req = githubApiRequest(url)

            client.newCall(req).execute().use { response ->
                if (response.isSuccessful) {
                    val body = response.body.string()
                    val release = mapper.readValue<GitHubApiRelease>(body)
                    val remoteTag = release.tag_name.removePrefix("v")
                    val installedTag = getYtDlpInstalledVersion().removePrefix("v")

                    if (compareSemVer(remoteTag, installedTag) > 0) {
                        val update = PendingUpdate(
                            id = "ytdl",
                            type = UpdateType.STREAM_RESOLVER,
                            title = "yt-dlp Stream Resolver",
                            currentVersion = installedTag,
                            newVersion = remoteTag,
                            releaseNotes = release.body,
                            downloadUrl = release.html_url,
                            releaseHtmlUrl = release.html_url,
                            publishedAt = release.published_at,
                        )
                        if (!force && isUpdateIgnored(update)) {
                            _availableUpdates.update { list -> list.filterNot { it.id == update.id } }
                            return@withContext null
                        }
                        _availableUpdates.update { list -> list.filterNot { it.id == update.id } + update }
                        return@withContext update
                    } else {
                        _availableUpdates.update { list -> list.filterNot { it.id == "ytdl" } }
                    }
                }
            }
        } catch (t: Throwable) {
            AppLogger.e("UnifiedUpdateManager checkYtDlpUpdate error: ${t.message}", t)
        }
        null
    }

    fun parseSha256(content: String, targetFileName: String): String? {
        val targetName = targetFileName.trim()
        val lines = content.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }

        // 1. Exact filename match: "<hash>  <filename>" or "<hash> *<filename>"
        for (line in lines) {
            val parts = line.split(Regex("\\s+"))
            if (parts.size >= 2) {
                val hash = parts[0].trim().lowercase()
                val file = parts[1].trim().removePrefix("*")
                if (hash.length == 64 && file.equals(targetName, ignoreCase = true)) {
                    return hash
                }
            }
        }

        // 2. Loose filename match
        for (line in lines) {
            val parts = line.split(Regex("\\s+"))
            if (parts.size >= 2) {
                val hash = parts[0].trim().lowercase()
                val file = parts[1].trim().removePrefix("*")
                if (hash.length == 64 && (file.contains(targetName, ignoreCase = true) || targetName.contains(file, ignoreCase = true))) {
                    return hash
                }
            }
        }

        // 3. Dedicated single-line hash file
        if (lines.size == 1) {
            val single = lines[0].split(Regex("\\s+"))[0].trim().lowercase()
            if (single.length == 64 && single.all { it in '0'..'9' || it in 'a'..'f' }) {
                return single
            }
        }

        return null
    }

    fun computeSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { fis ->
            val buffer = ByteArray(64 * 1024)
            var bytesRead: Int
            while (fis.read(buffer).also { bytesRead = it } != -1) {
                digest.update(buffer, 0, bytesRead)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    internal fun extractSha256FromDigest(digest: String?): String? {
        val raw = digest?.trim()
            ?.removePrefix("sha256:")
            ?.removePrefix("SHA256:")
            ?.lowercase(Locale.ROOT)
            ?: return null
        return raw.takeIf { it.length == 64 && it.all { c -> c in '0'..'9' || c in 'a'..'f' } }
    }

    fun verifyFileSha256OrThrow(file: File, expectedSha256: String, label: String) {
        val actual = computeSha256(file)
        if (!actual.equals(expectedSha256, ignoreCase = true)) {
            throw SecurityException("$label SHA-256 verification failed for ${file.name}. Expected: $expectedSha256, Actual: $actual")
        }
        AppLogger.i("UnifiedUpdateManager: SHA-256 verified for $label (${file.name}): $actual")
    }

    fun resolveCompanionBinaryDownload(
        repoSlug: String,
        expectedAssetName: String,
        requireChecksum: Boolean,
    ): CompanionBinarySource {
        val url = "$githubApiBaseUrl/repos/$repoSlug/releases/latest"
        val req = githubApiRequest(url)

        client.newCall(req).execute().use { response ->
            if (!response.isSuccessful) {
                throw IllegalStateException("Release metadata lookup failed for $repoSlug (HTTP ${response.code})")
            }
            val release = mapper.readValue<GitHubApiRelease>(response.body.string())
            val binaryAsset = release.assets.firstOrNull { it.name.equals(expectedAssetName, ignoreCase = true) }
                ?: release.assets.firstOrNull { it.name.contains(expectedAssetName, ignoreCase = true) }
                ?: throw IllegalStateException("Release ${release.tag_name} in $repoSlug has no asset '$expectedAssetName'")

            val expectedSha256 = fetchReleaseChecksum(release, binaryAsset.name)
            if (requireChecksum && expectedSha256.isNullOrBlank()) {
                throw SecurityException(
                    "Verification failed: Release ${release.tag_name} in $repoSlug is missing a SHA-256 checksum for ${binaryAsset.name}",
                )
            }
            return CompanionBinarySource(
                tag = release.tag_name.removePrefix("v"),
                downloadUrl = binaryAsset.browser_download_url,
                expectedSha256 = expectedSha256,
            )
        }
    }

    private fun fetchReleaseChecksum(release: GitHubApiRelease, targetFileName: String): String? {
        val checksumAsset = release.assets.firstOrNull {
            it.name.equals("SHA2-256SUMS", ignoreCase = true) ||
                it.name.equals("checksums.txt", ignoreCase = true) ||
                it.name.equals("SHA256SUMS.txt", ignoreCase = true) ||
                it.name.equals("SHA256SUMS", ignoreCase = true) ||
                it.name.equals("$targetFileName.sha256", ignoreCase = true)
        }
        if (checksumAsset != null) {
            try {
                val req = Request.Builder().url(checksumAsset.browser_download_url).build()
                client.newCall(req).execute().use { response ->
                    if (response.isSuccessful) {
                        parseSha256(response.body.string(), targetFileName)?.let { return it }
                    }
                }
            } catch (e: Exception) {
                AppLogger.w("UnifiedUpdateManager: Failed to fetch checksum from ${checksumAsset.name}: ${e.message}")
            }
        }

        val targetAsset = release.assets.firstOrNull { it.name.equals(targetFileName, ignoreCase = true) }
        return extractSha256FromDigest(targetAsset?.digest)
    }

    fun getUpdatesDirectory(): File {
        val dir = File(PlatformPaths.appDataDir, "updates")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun getAppInstallerFile(
        version: String,
        flavor: PlatformPaths.Flavor = PlatformPaths.installationFlavor,
    ): File {
        val cleanTag = version.removePrefix("v")
        val fileName = when (flavor) {
            PlatformPaths.Flavor.PORTABLE -> "CloudStream-Portable-$cleanTag-windows-x64.zip"
            PlatformPaths.Flavor.MSI -> "CloudStream-Desktop-$cleanTag.msi"
            PlatformPaths.Flavor.INNO_SETUP -> "CloudStream-Setup-$cleanTag-windows-x64.exe"
        }
        return File(getUpdatesDirectory(), fileName)
    }

    fun isAppInstallerDownloaded(update: PendingUpdate): Boolean {
        val file = getAppInstallerFile(update.newVersion)
        if (!file.exists()) return false
        val len = file.length()
        if (len <= 0L) return false
        if (update.assetSize > 0L && len < update.assetSize) return false
        val expected = update.expectedSha256
        if (!expected.isNullOrBlank()) {
            val actual = computeSha256(file)
            if (!actual.equals(expected, ignoreCase = true)) {
                try { file.delete() } catch (e: Throwable) { AppLogger.w("UnifiedUpdateManager: Failed to delete corrupt installer ${file.name}", e) }
                return false
            }
        }
        return true
    }

    fun cleanOldInstallers(keepVersion: String) {
        try {
            val keepName = getAppInstallerFile(keepVersion).name
            getUpdatesDirectory().listFiles()?.forEach { f ->
                if (f.isFile && (f.name.startsWith("CloudStream-Setup-") || f.name.startsWith("CloudStream-Portable-") || f.name.startsWith("CloudStream-Desktop-") || f.name.endsWith(".tmp", ignoreCase = true)) && f.name != keepName) {
                    f.delete()
                }
            }
        } catch (e: Exception) {
            AppLogger.w("UnifiedUpdateManager: Failed to clean old installers", e)
        }
    }

    fun extractVersionFromInstallerFileName(fileName: String): String? {
        val lower = fileName.lowercase()
        if (!lower.endsWith(".exe") && !lower.endsWith(".msi") && !lower.endsWith(".zip")) return null
        if (!lower.startsWith("cloudstream-setup") &&
            !lower.startsWith("cloudstream-portable") &&
            !lower.startsWith("cloudstream-desktop")
        ) return null

        val stripped = fileName
            .removePrefix("CloudStream-Setup-v")
            .removePrefix("CloudStream-Setup-")
            .removePrefix("CloudStream-Desktop-v")
            .removePrefix("CloudStream-Desktop-")
            .removePrefix("CloudStream-Portable-v")
            .removePrefix("CloudStream-Portable-")
            .substringBefore("-windows")
            .substringBefore("-x64")
            .substringBefore(".exe")
            .substringBefore(".msi")
            .substringBefore(".zip")

        return stripped.ifBlank { null }
    }

    fun cleanCompletedInstallers(targetDirectory: File = getUpdatesDirectory(), currentVersion: String = AppConfig.APP_VERSION) {
        try {
            if (!targetDirectory.exists()) return
            targetDirectory.listFiles()?.forEach { f ->
                if (f.isFile) {
                    if (f.name.endsWith(".tmp", ignoreCase = true) || f.name.endsWith(".part", ignoreCase = true)) {
                        f.delete()
                    } else {
                        val ver = extractVersionFromInstallerFileName(f.name)
                        if (ver != null && compareSemVer(ver, currentVersion) <= 0) {
                            f.delete()
                        }
                    }
                }
            }
        } catch (e: Exception) {
            AppLogger.w("UnifiedUpdateManager: Failed to clean completed installers", e)
        }
    }

    fun downloadAppUpdate(update: PendingUpdate, onComplete: ((File) -> Unit)? = null): Boolean {
        val isSupportedPackage = update.downloadUrl.endsWith(".exe", ignoreCase = true) ||
            update.downloadUrl.endsWith(".zip", ignoreCase = true) ||
            update.downloadUrl.endsWith(".msi", ignoreCase = true)
        if (!isSupportedPackage) {
            try {
                update.releaseHtmlUrl?.let { Desktop.getDesktop().browse(URI(it)) }
            } catch (e: Exception) {
                AppLogger.e("Failed to open update browser URL", e)
            }
            return false
        }

        val expected = update.expectedSha256
        if (expected.isNullOrBlank()) {
            AppLogger.e("UnifiedUpdateManager: No expected SHA-256 available for ${update.newVersion}; refusing unverified download.")
            com.lagradost.cloudstream3.desktop.ui.components.AppToastManager.showError(
                "Update verification failed: Missing release checksum. Please update manually via GitHub.",
            )
            return false
        }

        cleanOldInstallers(update.newVersion)
        val targetFile = getAppInstallerFile(update.newVersion)
        AppDownloadManager.startDownload(
            id = "app_update",
            title = "CloudStream Desktop ${update.newVersion}",
            url = update.downloadUrl,
            targetFile = targetFile,
            verifyTempFile = { tempFile ->
                try {
                    verifyFileSha256OrThrow(tempFile, expected, "Installer")
                } catch (e: SecurityException) {
                    AppLogger.e("UnifiedUpdateManager: ${e.message}", e)
                    com.lagradost.cloudstream3.desktop.ui.components.AppToastManager.showError(
                        "Update verification failed: Checksum mismatch. Download discarded for security.",
                    )
                    throw e
                }
            },
            onComplete = { file ->
                onComplete?.invoke(file)
            },
        )
        return true
    }

    fun launchInstallerAndExit(file: File) {
        if (!file.exists()) return
        try {
            kotlinx.coroutines.runBlocking {
                com.lagradost.cloudstream3.desktop.backup.DesktopBackupEngine.createPreUpdateBackup()
            }
        } catch (t: Throwable) {
            AppLogger.w("UnifiedUpdateManager: Pre-update safety backup failed (${t.message})")
        }
        try {
            com.lagradost.cloudstream3.desktop.sandbox.SandboxedPluginManager.close()
        } catch (t: Throwable) {
            AppLogger.w("UnifiedUpdateManager: Failed to close sandboxed plugin manager during update shutdown", t)
        }
        try {
            com.lagradost.cloudstream3.desktop.torrent.DesktopTorrentEngine.binary.stop()
        } catch (t: Throwable) {
            AppLogger.w("UnifiedUpdateManager: Failed to stop torrent binary during update shutdown", t)
        }
        try {
            com.lagradost.runtime.loader.ExtensionLoader.unloadAllPlugins()
        } catch (t: Throwable) {
            AppLogger.w("UnifiedUpdateManager: Failed to unload plugins during update shutdown", t)
        }
        try {
            if (file.name.endsWith(".msi", ignoreCase = true)) {
                try {
                    ProcessBuilder("msiexec.exe", "/i", file.absolutePath).start()
                } catch (e: Exception) {
                    AppLogger.e("msiexec primary launch failed, falling back to desktop open", e)
                    Desktop.getDesktop().open(file)
                }
            } else if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
                Desktop.getDesktop().open(file)
            } else {
                ProcessBuilder(
                    "powershell.exe",
                    "-NoProfile",
                    "-WindowStyle", "Hidden",
                    "-Command",
                    "Start-Process",
                    "\"${file.absolutePath}\"",
                    "-Verb", "RunAs",
                ).start()
            }
        } catch (e: Exception) {
            AppLogger.e("UnifiedUpdateManager primary launch failed, trying cmd start fallback", e)
            try {
                ProcessBuilder("cmd.exe", "/c", "start", "\"\"", "\"${file.absolutePath}\"").start()
            } catch (e2: Exception) {
                AppLogger.e("UnifiedUpdateManager cmd start fallback failed", e2)
                return
            }
        }

        CoroutineScope(Dispatchers.Default).launch {
            kotlinx.coroutines.delay(400)
            kotlin.system.exitProcess(0)
        }
    }

    fun showDialogForUpdate(update: PendingUpdate) {
        _activeDialogUpdate.value = update
    }

    fun dismissDialog() {
        _activeDialogUpdate.value = null
    }

    fun installUpdate(update: PendingUpdate) {
        when (update.type) {
            UpdateType.APP_CLIENT -> {
                if (isAppInstallerDownloaded(update)) {
                    val file = getAppInstallerFile(update.newVersion)
                    val expected = update.expectedSha256
                    if (expected.isNullOrBlank()) {
                        AppLogger.e("UnifiedUpdateManager: No expected SHA-256 available for ${file.name}; refusing unverified installation.")
                        file.delete()
                        com.lagradost.cloudstream3.desktop.ui.components.AppToastManager.showError(
                            "Update verification failed: Missing release checksum. Please update manually via GitHub."
                        )
                        dismissDialog()
                        return
                    }
                    val actual = computeSha256(file)
                    if (!actual.equals(expected, ignoreCase = true)) {
                        AppLogger.e("UnifiedUpdateManager: Cached installer SHA-256 mismatch. Expected: $expected, Actual: $actual")
                        file.delete()
                        com.lagradost.cloudstream3.desktop.ui.components.AppToastManager.showError(
                            "Installer verification failed: Checksum mismatch. File discarded for security."
                        )
                        dismissDialog()
                        return
                    }
                    if (PlatformPaths.isPortable) {
                        try {
                            Desktop.getDesktop().open(file)
                        } catch (e: Exception) {
                            AppLogger.e("Failed to open portable zip", e)
                        }
                    } else {
                        dismissDialog()
                        launchInstallerAndExit(file)
                    }
                } else {
                    val started = downloadAppUpdate(update) {
                        com.lagradost.cloudstream3.desktop.ui.components.AppToastManager.showSuccess(
                            "Update ${update.newVersion} downloaded. Ready to install."
                        )
                        _activeDialogUpdate.value = update
                    }
                    if (!started) {
                        dismissDialog()
                    }
                }
            }
            UpdateType.TORRENT_ENGINE -> {
                dismissDialog()
                DesktopTorrServerBinary().downloadWithManager {
                    setTorrServerInstalledVersion(update.newVersion)
                    _availableUpdates.update { list -> list.filterNot { it.id == update.id } }
                }
            }
            UpdateType.STREAM_RESOLVER -> {
                dismissDialog()
                DesktopYtDlpBinary().downloadWithManager {
                    setYtDlpInstalledVersion(update.newVersion)
                    _availableUpdates.update { list -> list.filterNot { it.id == update.id } }
                }
            }
        }
    }

    fun compareSemVer(v1: String, v2: String): Int = AppConfig.compareSemVer(v1, v2)

    internal fun compareTorrVersions(v1: String, v2: String): Int {
        val clean1 = v1.removePrefix("MatriX.").removePrefix("v")
        val clean2 = v2.removePrefix("MatriX.").removePrefix("v")

        val parts1 = clean1.split(".").mapNotNull { it.toIntOrNull() }
        val parts2 = clean2.split(".").mapNotNull { it.toIntOrNull() }

        val length = maxOf(parts1.size, parts2.size)
        for (i in 0 until length) {
            val p1 = parts1.getOrElse(i) { 0 }
            val p2 = parts2.getOrElse(i) { 0 }
            if (p1 != p2) return p1.compareTo(p2)
        }
        return 0
    }
}
