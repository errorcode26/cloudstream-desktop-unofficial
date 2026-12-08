package com.lagradost.cloudstream3.desktop.ui.screens.manga

import androidx.compose.runtime.Immutable
import com.lagradost.common.logging.AppLogger
import com.lagradost.common.storage.DesktopDataStore
import com.lagradost.mihon.ipc.MihonChapterDto
import com.lagradost.mihon.ipc.MihonMangaDto
import com.lagradost.mihon.ipc.MihonProtocolSerializer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

@Immutable
@Serializable
data class MangaBookmarkEntry(
    val sourceId: Long,
    val sourceName: String,
    val manga: MihonMangaDto,
    val addedAt: Long = System.currentTimeMillis(),
) {
    val compositeKey: String get() = "$sourceId|${manga.url}"
}

@Immutable
@Serializable
data class MangaChapterProgress(
    val chapterUrl: String,
    val chapterName: String = "",
    val pageIndex: Int = 0,
    val totalPages: Int = 0,
    val updatedAt: Long = System.currentTimeMillis(),
)

@Immutable
@Serializable
data class MangaReadingProgress(
    val sourceId: Long,
    val mangaUrl: String,
    val chapterUrl: String,
    val chapterName: String,
    val pageIndex: Int = 0,
    val totalPages: Int = 0,
    val updatedAt: Long = System.currentTimeMillis(),
    val sourceName: String = "",
    val mangaTitle: String = "",
    val thumbnailUrl: String? = null,
    val readChapterUrls: Set<String> = emptySet(),
    val chapterProgressMap: Map<String, MangaChapterProgress> = emptyMap(),
) {
    val compositeKey: String get() = "$sourceId|$mangaUrl"

    fun progressForChapter(targetChapterUrl: String): MangaChapterProgress? =
        chapterProgressMap[targetChapterUrl]
            ?: if (chapterUrl == targetChapterUrl && (pageIndex > 0 || totalPages > 0)) {
                MangaChapterProgress(
                    chapterUrl = chapterUrl,
                    chapterName = chapterName,
                    pageIndex = pageIndex,
                    totalPages = totalPages,
                    updatedAt = updatedAt,
                )
            } else {
                null
            }

    fun isChapterCompleted(targetChapterUrl: String): Boolean {
        if (targetChapterUrl in readChapterUrls) return true
        val cp = progressForChapter(targetChapterUrl) ?: return false
        return cp.totalPages > 1 && cp.pageIndex >= cp.totalPages - 1
    }
}

@Immutable
@Serializable
data class MangaReaderSettings(
    val readingMode: MangaReadingMode = MangaReadingMode.VERTICAL_WEBTOON,
    val fitMode: MangaPageFitMode = MangaPageFitMode.FIT_HEIGHT,
    val zoomScale: Float = 1.0f,
    val webtoonGapDp: Int = 0,
    val backdrop: MangaReaderBackdrop = MangaReaderBackdrop.THEME,
    val displayFilter: MangaDisplayFilterConfig = MangaDisplayFilterConfig(),
    val showCornerIndicator: Boolean = true,
    val chapterViewMode: MangaChapterViewMode = MangaChapterViewMode.CARDS,
    val chapterSortDescending: Boolean = true,
    val chapterUnreadOnly: Boolean = false,
    val homeBrowseMode: MangaBrowseMode = MangaBrowseMode.DISCOVER,
    val lastSelectedSourceId: Long? = null,
)

object MangaLibraryStore {
    const val PROFILE_MANGA_BOOKMARKS_KEY = "mihon_manga_bookmarks_v1"
    const val PROFILE_MANGA_PROGRESS_KEY = "mihon_reading_progress_v1"
    const val PROFILE_MANGA_READER_SETTINGS_KEY = "mihon_reader_settings_v1"

    private val mutex = Mutex()
    @Volatile
    private var loadedProfileId: Int? = null
    private val _bookmarks = MutableStateFlow<List<MangaBookmarkEntry>>(emptyList())
    val bookmarks: StateFlow<List<MangaBookmarkEntry>> = _bookmarks.asStateFlow()

    private val _progressMap = MutableStateFlow<Map<String, MangaReadingProgress>>(emptyMap())
    val progressMap: StateFlow<Map<String, MangaReadingProgress>> = _progressMap.asStateFlow()

    private val _readerSettings = MutableStateFlow(MangaReaderSettings())
    val readerSettings: StateFlow<MangaReaderSettings> = _readerSettings.asStateFlow()

    fun compositeKey(
        sourceId: Long,
        mangaUrl: String,
    ): String = "$sourceId|$mangaUrl"

    fun refreshForActiveProfile() {
        val profileId = DesktopDataStore.activeProfileId
        loadedProfileId = profileId
        _bookmarks.value = readBookmarksLocked(profileId)
        _progressMap.value = readProgressLocked(profileId).associateBy { it.compositeKey }
        _readerSettings.value = readReaderSettingsLocked(profileId)
    }

    fun resetForTesting() {
        loadedProfileId = null
        _bookmarks.value = emptyList()
        _progressMap.value = emptyMap()
        _readerSettings.value = MangaReaderSettings()
    }

    fun currentReaderSettings(): MangaReaderSettings {
        val profileId = DesktopDataStore.activeProfileId
        if (loadedProfileId != profileId) {
            refreshForActiveProfile()
        }
        return _readerSettings.value
    }

    suspend fun saveReaderSettings(settings: MangaReaderSettings) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val profileId = DesktopDataStore.activeProfileId
            val current = readReaderSettingsLocked(profileId)
            val merged = settings.copy(
                chapterViewMode = current.chapterViewMode,
                chapterSortDescending = current.chapterSortDescending,
                chapterUnreadOnly = current.chapterUnreadOnly,
                homeBrowseMode = current.homeBrowseMode,
                lastSelectedSourceId = current.lastSelectedSourceId,
            )
            saveSettingsLocked(merged, profileId)
        }
    }

    suspend fun saveChapterViewMode(mode: MangaChapterViewMode) =
        saveDetailsPreferences(chapterViewMode = mode)

    suspend fun saveDetailsPreferences(
        chapterViewMode: MangaChapterViewMode? = null,
        chapterSortDescending: Boolean? = null,
        chapterUnreadOnly: Boolean? = null,
    ) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val profileId = DesktopDataStore.activeProfileId
            val current = readReaderSettingsLocked(profileId)
            val updated = current.copy(
                chapterViewMode = chapterViewMode ?: current.chapterViewMode,
                chapterSortDescending = chapterSortDescending ?: current.chapterSortDescending,
                chapterUnreadOnly = chapterUnreadOnly ?: current.chapterUnreadOnly,
            )
            saveSettingsLocked(updated, profileId)
        }
    }

    suspend fun saveHomePreferences(
        browseMode: MangaBrowseMode? = null,
        selectedSourceId: Long? = null,
    ) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val profileId = DesktopDataStore.activeProfileId
            val current = readReaderSettingsLocked(profileId)
            val persistedMode = browseMode?.takeIf { it != MangaBrowseMode.SEARCH } ?: current.homeBrowseMode
            val updated = current.copy(
                homeBrowseMode = persistedMode,
                lastSelectedSourceId = selectedSourceId ?: current.lastSelectedSourceId,
            )
            saveSettingsLocked(updated, profileId)
        }
    }

    private fun saveSettingsLocked(settings: MangaReaderSettings, profileId: Int) {
        loadedProfileId = profileId
        _readerSettings.value = settings
        DesktopDataStore.setProfileKey(
            PROFILE_MANGA_READER_SETTINGS_KEY,
            MihonProtocolSerializer.encode(settings),
            profileId,
        )
    }

    fun isBookmarked(
        sourceId: Long,
        mangaUrl: String,
    ): Boolean {
        val key = compositeKey(sourceId, mangaUrl)
        return _bookmarks.value.any { it.compositeKey == key }
    }

    suspend fun toggleBookmark(
        sourceId: Long,
        sourceName: String,
        manga: MihonMangaDto,
    ): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            val profileId = DesktopDataStore.activeProfileId
            val current = readBookmarksLocked(profileId).toMutableList()
            val key = compositeKey(sourceId, manga.url)
            val existingIdx = current.indexOfFirst { it.compositeKey == key }
            val nowBookmarked = if (existingIdx >= 0) {
                current.removeAt(existingIdx)
                false
            } else {
                current.add(0, MangaBookmarkEntry(sourceId = sourceId, sourceName = sourceName, manga = manga))
                true
            }
            saveBookmarksLocked(current, profileId)
            _bookmarks.value = current
            nowBookmarked
        }
    }

    fun getProgressForChapter(
        sourceId: Long,
        mangaUrl: String,
        chapterUrl: String,
    ): MangaChapterProgress? {
        val profileId = DesktopDataStore.activeProfileId
        if (loadedProfileId != profileId) {
            refreshForActiveProfile()
        }
        return _progressMap.value[compositeKey(sourceId, mangaUrl)]?.progressForChapter(chapterUrl)
    }

    suspend fun saveProgress(
        progress: MangaReadingProgress,
        markCompleted: Boolean = false,
    ) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val profileId = DesktopDataStore.activeProfileId
            val current = readProgressLocked(profileId).toMutableList()
            val key = progress.compositeKey
            val existing = current.firstOrNull { it.compositeKey == key }
            val mergedReadSet = (existing?.readChapterUrls.orEmpty() + progress.readChapterUrls).toMutableSet()
            if (markCompleted || (progress.totalPages > 1 && progress.pageIndex >= progress.totalPages - 1)) {
                mergedReadSet.add(progress.chapterUrl)
            }

            val mergedChapterMap = LinkedHashMap<String, MangaChapterProgress>()
            if (existing != null) {
                mergedChapterMap.putAll(existing.chapterProgressMap)
                if (existing.totalPages > 0 && existing.chapterUrl !in mergedChapterMap) {
                    mergedChapterMap[existing.chapterUrl] = MangaChapterProgress(
                        chapterUrl = existing.chapterUrl,
                        chapterName = existing.chapterName,
                        pageIndex = existing.pageIndex,
                        totalPages = existing.totalPages,
                        updatedAt = existing.updatedAt,
                    )
                }
            }
            mergedChapterMap.putAll(progress.chapterProgressMap)
            if (progress.totalPages > 0) {
                mergedChapterMap[progress.chapterUrl] = MangaChapterProgress(
                    chapterUrl = progress.chapterUrl,
                    chapterName = progress.chapterName,
                    pageIndex = progress.pageIndex,
                    totalPages = progress.totalPages,
                    updatedAt = progress.updatedAt,
                )
            }
            val boundedChapterMap = if (mergedChapterMap.size > 1000) {
                mergedChapterMap.values
                    .sortedByDescending { it.updatedAt }
                    .take(1000)
                    .associateBy { it.chapterUrl }
            } else {
                mergedChapterMap
            }

            val updatedProgress = progress.copy(
                readChapterUrls = mergedReadSet,
                chapterProgressMap = boundedChapterMap,
            )
            current.removeAll { it.compositeKey == key }
            current.add(0, updatedProgress)
            val trimmed = if (current.size > 500) current.take(500) else current
            saveProgressLocked(trimmed, profileId)
            _progressMap.value = trimmed.associateBy { it.compositeKey }
        }
    }

    suspend fun markChaptersRead(
        sourceId: Long,
        sourceName: String,
        manga: MihonMangaDto,
        chapters: Collection<MihonChapterDto>,
        read: Boolean,
    ) = withContext(Dispatchers.IO) {
        if (chapters.isEmpty()) return@withContext
        mutex.withLock {
            val profileId = DesktopDataStore.activeProfileId
            val current = readProgressLocked(profileId).toMutableList()
            val key = compositeKey(sourceId, manga.url)
            val existing = current.firstOrNull { it.compositeKey == key }
            val targetUrls = chapters.map { it.url }.toSet()
            val updatedReadSet = if (read) {
                existing?.readChapterUrls.orEmpty() + targetUrls
            } else {
                existing?.readChapterUrls.orEmpty() - targetUrls
            }
            val updatedChapterMap = if (read || existing == null) {
                existing?.chapterProgressMap.orEmpty()
            } else {
                existing.chapterProgressMap.filterKeys { it !in targetUrls }
            }
            val latestChapter = chapters.last()
            val nextEntry = existing?.copy(
                pageIndex = if (!read && existing.chapterUrl in targetUrls) 0 else existing.pageIndex,
                readChapterUrls = updatedReadSet,
                chapterProgressMap = updatedChapterMap,
                updatedAt = System.currentTimeMillis(),
            ) ?: MangaReadingProgress(
                sourceId = sourceId,
                mangaUrl = manga.url,
                chapterUrl = latestChapter.url,
                chapterName = latestChapter.name,
                pageIndex = 0,
                totalPages = 0,
                sourceName = sourceName,
                mangaTitle = manga.title,
                thumbnailUrl = manga.thumbnailUrl,
                readChapterUrls = updatedReadSet,
                chapterProgressMap = updatedChapterMap,
            )
            current.removeAll { it.compositeKey == key }
            current.add(0, nextEntry)
            saveProgressLocked(current, profileId)
            _progressMap.value = current.associateBy { it.compositeKey }
        }
    }

    suspend fun removeProgress(compositeKey: String) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val profileId = DesktopDataStore.activeProfileId
            val current = readProgressLocked(profileId).toMutableList()
            if (current.removeAll { it.compositeKey == compositeKey }) {
                saveProgressLocked(current, profileId)
                _progressMap.value = current.associateBy { it.compositeKey }
            }
        }
    }

    suspend fun clearProgress() = withContext(Dispatchers.IO) {
        mutex.withLock {
            val profileId = DesktopDataStore.activeProfileId
            saveProgressLocked(emptyList(), profileId)
            _progressMap.value = emptyMap()
        }
    }

    private fun readBookmarksLocked(profileId: Int): List<MangaBookmarkEntry> {
        val raw = runCatching {
            DesktopDataStore.getProfileKey<String>(PROFILE_MANGA_BOOKMARKS_KEY, profileId)
        }.getOrNull() ?: return emptyList()
        return runCatching {
            MihonProtocolSerializer.decode<List<MangaBookmarkEntry>>(raw)
        }.onFailure {
            AppLogger.w("Failed parsing profile $profileId manga bookmarks: ${it.message}")
        }.getOrDefault(emptyList())
    }

    private fun saveBookmarksLocked(
        entries: List<MangaBookmarkEntry>,
        profileId: Int,
    ) {
        DesktopDataStore.setProfileKey(
            PROFILE_MANGA_BOOKMARKS_KEY,
            MihonProtocolSerializer.encode(entries),
            profileId,
        )
    }

    private fun readProgressLocked(profileId: Int): List<MangaReadingProgress> {
        val raw = runCatching {
            DesktopDataStore.getProfileKey<String>(PROFILE_MANGA_PROGRESS_KEY, profileId)
        }.getOrNull() ?: return emptyList()
        return runCatching {
            MihonProtocolSerializer.decode<List<MangaReadingProgress>>(raw)
        }.onFailure {
            AppLogger.w("Failed parsing profile $profileId manga reading progress: ${it.message}")
        }.getOrDefault(emptyList())
    }

    private fun saveProgressLocked(
        entries: List<MangaReadingProgress>,
        profileId: Int,
    ) {
        DesktopDataStore.setProfileKey(
            PROFILE_MANGA_PROGRESS_KEY,
            MihonProtocolSerializer.encode(entries),
            profileId,
        )
    }

    private fun readReaderSettingsLocked(profileId: Int): MangaReaderSettings {
        val raw = runCatching {
            DesktopDataStore.getProfileKey<String>(PROFILE_MANGA_READER_SETTINGS_KEY, profileId)
        }.getOrNull() ?: return MangaReaderSettings()
        return runCatching {
            MihonProtocolSerializer.decode<MangaReaderSettings>(raw)
        }.onFailure {
            AppLogger.w("Failed parsing profile $profileId manga reader settings: ${it.message}")
        }.getOrDefault(MangaReaderSettings())
    }
}
