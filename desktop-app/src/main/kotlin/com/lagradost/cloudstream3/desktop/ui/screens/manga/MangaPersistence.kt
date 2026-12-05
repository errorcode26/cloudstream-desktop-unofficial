package com.lagradost.cloudstream3.desktop.ui.screens.manga

import androidx.compose.runtime.Immutable
import com.lagradost.common.logging.AppLogger
import com.lagradost.common.storage.DesktopDataStore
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
) {
    val compositeKey: String get() = "$sourceId|$mangaUrl"
}

@Immutable
@Serializable
data class MangaReaderSettings(
    val readingMode: MangaReadingMode = MangaReadingMode.VERTICAL_WEBTOON,
    val fitMode: MangaPageFitMode = MangaPageFitMode.FIT_HEIGHT,
    val zoomScale: Float = 1.0f,
    val webtoonGapDp: Int = 0,
    val backdrop: MangaReaderBackdrop = MangaReaderBackdrop.THEME,
    val showCornerIndicator: Boolean = true,
    val chapterViewMode: MangaChapterViewMode = MangaChapterViewMode.CARDS,
)

object MangaLibraryStore {
    const val PROFILE_MANGA_BOOKMARKS_KEY = "mihon_manga_bookmarks_v1"
    const val PROFILE_MANGA_PROGRESS_KEY = "mihon_reading_progress_v1"
    const val PROFILE_MANGA_READER_SETTINGS_KEY = "mihon_reader_settings_v1"

    private val mutex = Mutex()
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
        _bookmarks.value = readBookmarksLocked(profileId)
        _progressMap.value = readProgressLocked(profileId).associateBy { it.compositeKey }
        _readerSettings.value = readReaderSettingsLocked(profileId)
    }

    fun currentReaderSettings(): MangaReaderSettings = _readerSettings.value

    suspend fun saveReaderSettings(settings: MangaReaderSettings) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val profileId = DesktopDataStore.activeProfileId
            val merged = settings.copy(chapterViewMode = _readerSettings.value.chapterViewMode)
            _readerSettings.value = merged
            DesktopDataStore.setProfileKey(
                PROFILE_MANGA_READER_SETTINGS_KEY,
                MihonProtocolSerializer.encode(merged),
                profileId,
            )
        }
    }

    suspend fun saveChapterViewMode(mode: MangaChapterViewMode) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val profileId = DesktopDataStore.activeProfileId
            val updated = _readerSettings.value.copy(chapterViewMode = mode)
            _readerSettings.value = updated
            DesktopDataStore.setProfileKey(
                PROFILE_MANGA_READER_SETTINGS_KEY,
                MihonProtocolSerializer.encode(updated),
                profileId,
            )
        }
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

    suspend fun saveProgress(progress: MangaReadingProgress) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val profileId = DesktopDataStore.activeProfileId
            val current = readProgressLocked(profileId).toMutableList()
            val key = progress.compositeKey
            current.removeAll { it.compositeKey == key }
            current.add(0, progress)
            // Keep at most 500 recent reading progress records per profile
            val trimmed = if (current.size > 500) current.take(500) else current
            saveProgressLocked(trimmed, profileId)
            _progressMap.value = trimmed.associateBy { it.compositeKey }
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
        val raw = DesktopDataStore.getProfileKey<String>(PROFILE_MANGA_BOOKMARKS_KEY, profileId) ?: return emptyList()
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
        val raw = DesktopDataStore.getProfileKey<String>(PROFILE_MANGA_PROGRESS_KEY, profileId) ?: return emptyList()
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
        val raw = DesktopDataStore.getProfileKey<String>(PROFILE_MANGA_READER_SETTINGS_KEY, profileId)
            ?: return MangaReaderSettings()
        return runCatching {
            MihonProtocolSerializer.decode<MangaReaderSettings>(raw)
        }.onFailure {
            AppLogger.w("Failed parsing profile $profileId manga reader settings: ${it.message}")
        }.getOrDefault(MangaReaderSettings())
    }
}
