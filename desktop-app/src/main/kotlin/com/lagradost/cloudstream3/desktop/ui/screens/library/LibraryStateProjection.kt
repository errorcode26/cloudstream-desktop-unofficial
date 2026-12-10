package com.lagradost.cloudstream3.desktop.ui.screens.library

import com.lagradost.cloudstream3.desktop.tracking.UnifiedLibraryEntry
import com.lagradost.cloudstream3.desktop.tracking.UnifiedWatchStatus
import com.lagradost.cloudstream3.desktop.ui.screens.library.contract.LibraryBookmarkLinks
import com.lagradost.cloudstream3.desktop.ui.screens.library.contract.LibraryRows
import com.lagradost.cloudstream3.desktop.ui.screens.library.contract.LibrarySection
import com.lagradost.cloudstream3.desktop.ui.screens.library.contract.LibraryUiState
import com.lagradost.cloudstream3.desktop.ui.screens.library.contract.LibraryWatchTab
import com.lagradost.cloudstream3.desktop.ui.screens.library.contract.LocalTrackerLinkInfo
import com.lagradost.cloudstream3.desktop.ui.screens.library.contract.SortOption
import com.lagradost.cloudstream3.desktop.ui.screens.library.contract.normalizeLibraryEpochMillis
import com.lagradost.cloudstream3.desktop.ui.screens.library.contract.toUnifiedWatchStatus
import com.lagradost.common.storage.DesktopBookmark
import java.util.Locale

internal fun LibraryUiState.recomputeLibraryState(previous: LibraryUiState? = null): LibraryUiState {
    if (this === previous) return this

    val query = searchQuery.trim()
    val queryChanged = query != previous?.searchQuery?.trim()
    val orderChanged = previous == null || selectedTab != previous.selectedTab || sortOption != previous.sortOption
    val bookmarksChanged = previous == null || bookmarks !== previous.bookmarks || selectedProvider != previous.selectedProvider
    val links = previous?.bookmarkLinks?.takeIf {
        bookmarks === previous.bookmarks && trackerEntriesByProvider === previous.trackerEntriesByProvider &&
            connectedTrackers === previous.connectedTrackers && verifiedBindings === previous.verifiedBindings
    } ?: resolveBookmarkLinks()

    val bookmarkOrderChanged = bookmarksChanged || orderChanged || when (sortOption) {
        SortOption.RECENTLY_UPDATED -> localProgressByBookmarkId !== previous.localProgressByBookmarkId
        SortOption.SCORE_DESC, SortOption.YEAR_DESC -> links !== previous.bookmarkLinks
        else -> false
    }
    val scopedBookmarks = if (bookmarkOrderChanged) {
        selectedProvider?.let { provider -> bookmarks.filter { it.apiName == provider } } ?: bookmarks
    } else {
        emptyList()
    }
    val orderedBookmarks = if (bookmarkOrderChanged) {
        orderRows(
            rows = inSelectedTab(scopedBookmarks) { it.watchType.toUnifiedWatchStatus() },
            title = DesktopBookmark::name,
            recent = { maxOf(normalizeLibraryEpochMillis(it.dateAdded), localProgressByBookmarkId[it.id]?.lastWatchedAtMs ?: 0L) },
            added = { normalizeLibraryEpochMillis(it.dateAdded) },
            score = { links.trackersByBookmarkId[it.id]?.mapNotNull(LocalTrackerLinkInfo::score100)?.maxOrNull() ?: 0 },
            year = { links.trackersByBookmarkId[it.id]?.firstNotNullOfOrNull { link -> link.seasonYear } ?: 0 },
        )
    } else {
        bookmarkRows.ordered
    }
    val localCounts = if (bookmarksChanged) {
        tabCounts(scopedBookmarks.size, scopedBookmarks.groupingBy { it.watchType.toUnifiedWatchStatus() }.eachCount())
    } else {
        bookmarkRows.tabCounts
    }

    val providerId = (selectedSection as? LibrarySection.Tracker)?.providerId
    val previousProviderId = (previous?.selectedSection as? LibrarySection.Tracker)?.providerId
    val entries = trackerEntriesByProvider[providerId].orEmpty()
    val entriesChanged = entries !== previous?.trackerEntriesByProvider?.get(previousProviderId).orEmpty()
    val orderedEntries = if (previous == null || entriesChanged || orderChanged) {
        val updatedAt: (UnifiedLibraryEntry) -> Long = { normalizeLibraryEpochMillis(it.updatedAt) }
        orderRows(
            rows = inSelectedTab(entries, UnifiedLibraryEntry::status),
            title = UnifiedLibraryEntry::title,
            recent = updatedAt,
            added = updatedAt,
            score = UnifiedLibraryEntry::score100,
            year = { it.seasonYear ?: 0 },
        )
    } else {
        trackerRows.ordered
    }
    val serverCounts = trackerStatusCountsByProvider[providerId]
    val serverTotal = trackerTotalCountByProvider[providerId]
    val trackerCounts = if (previous == null || entriesChanged ||
        serverCounts !== previous.trackerStatusCountsByProvider[previousProviderId] ||
        serverTotal != previous.trackerTotalCountByProvider[previousProviderId]
    ) {
        if (serverCounts == null) tabCounts(entries.size, entries.groupingBy { it.status }.eachCount())
        else tabCounts(serverTotal ?: serverCounts.values.sum(), serverCounts)
    } else {
        trackerRows.tabCounts
    }

    return copy(
        bookmarkLinks = links,
        bookmarkRows = bookmarkRows.project(orderedBookmarks, localCounts, query, queryChanged, DesktopBookmark::name),
        trackerRows = trackerRows.project(orderedEntries, trackerCounts, query, queryChanged, UnifiedLibraryEntry::title),
    )
}

private fun LibraryUiState.resolveBookmarkLinks(): LibraryBookmarkLinks {
    if (verifiedBindings.isEmpty() || bookmarks.isEmpty()) return LibraryBookmarkLinks()

    val bookmarksById = bookmarks.associateBy { it.id }
    val descriptorsById = connectedTrackers.associateBy { it.id }
    val entriesByKey = buildMap {
        for (entries in trackerEntriesByProvider.values) {
            for (entry in entries) put(entry.uniqueKey, entry)
        }
    }
    val bookmarksByTrackerKey = LinkedHashMap<String, DesktopBookmark>()
    val trackersByBookmarkId = LinkedHashMap<String, MutableList<LocalTrackerLinkInfo>>()
    for (record in verifiedBindings) {
        val bookmark = bookmarksById[record.showKey] ?: continue
        val key = "${record.trackerId}:${record.remoteMediaId}"
        bookmarksByTrackerKey[key] = bookmark
        val descriptor = descriptorsById[record.trackerId] ?: continue
        val links = trackersByBookmarkId.getOrPut(bookmark.id) { mutableListOf() }
        if (links.any { it.providerId == record.trackerId }) continue

        val entry = entriesByKey[key]
        links += LocalTrackerLinkInfo(
            providerId = record.trackerId,
            descriptor = descriptor,
            remoteMediaId = record.remoteMediaId,
            progress = entry?.progress,
            totalEpisodes = entry?.totalEpisodes,
            score100 = entry?.score100,
            seasonYear = entry?.seasonYear,
        )
    }
    return LibraryBookmarkLinks(trackersByBookmarkId, bookmarksByTrackerKey)
}

private fun tabCounts(total: Int, byStatus: Map<UnifiedWatchStatus, Int>): Map<LibraryWatchTab, Int> =
    LibraryWatchTab.entries.associateWith { tab ->
        tab.filterStatus?.let { byStatus[it] ?: 0 } ?: total
    }

private inline fun <T> LibraryUiState.inSelectedTab(rows: List<T>, status: (T) -> UnifiedWatchStatus): List<T> {
    val selectedStatus = selectedTab.filterStatus ?: return rows
    return rows.filter { status(it) == selectedStatus }
}

private fun <T> LibraryUiState.orderRows(
    rows: List<T>,
    title: (T) -> String,
    recent: (T) -> Long,
    added: (T) -> Long,
    score: (T) -> Int,
    year: (T) -> Int,
): List<T> = when (sortOption) {
    SortOption.RECENTLY_UPDATED -> rows.sortedByDescending(recent)
    SortOption.DATE_ADDED_ASC -> rows.sortedBy(added)
    SortOption.ALPHA_ASC -> rows.sortedBy { title(it).lowercase(Locale.ROOT) }
    SortOption.ALPHA_DESC -> rows.sortedByDescending { title(it).lowercase(Locale.ROOT) }
    SortOption.SCORE_DESC -> rows.sortedWith(compareByDescending(score).thenBy { title(it).lowercase(Locale.ROOT) })
    SortOption.YEAR_DESC -> rows.sortedWith(compareByDescending(year).thenBy { title(it).lowercase(Locale.ROOT) })
}

private inline fun <T> LibraryRows<T>.project(
    ordered: List<T>,
    counts: Map<LibraryWatchTab, Int>,
    query: String,
    queryChanged: Boolean,
    title: (T) -> String,
): LibraryRows<T> {
    val filterChanged = ordered !== this.ordered || queryChanged
    if (!filterChanged && counts === tabCounts) return this
    val matching = when {
        !filterChanged -> visible
        query.isEmpty() -> ordered
        else -> ordered.filter { title(it).contains(query, ignoreCase = true) }
    }
    return LibraryRows(ordered, matching, counts)
}
