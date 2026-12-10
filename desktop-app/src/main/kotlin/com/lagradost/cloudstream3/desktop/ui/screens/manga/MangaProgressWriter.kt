package com.lagradost.cloudstream3.desktop.ui.screens.manga

import com.lagradost.common.logging.AppLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlin.coroutines.coroutineContext

internal class MangaProgressWriter(
    private val save: suspend (Int, MangaReadingProgress) -> Unit,
) {
    private val scope = CoroutineScope(Dispatchers.IO)
    private val lock = Any()
    private val pending = LinkedHashMap<Pair<Int, String>, PendingProgress>()
    private var drainJob: Job? = null

    fun submit(profileId: Int, progress: MangaReadingProgress) {
        synchronized(lock) {
            val key = profileId to progress.compositeKey
            val batch = pending.remove(key) ?: PendingProgress(progress)
            batch.add(progress)
            pending[key] = batch
            if (drainJob == null) drainJob = scope.launch { drain() }
        }
    }

    suspend fun flush() {
        while (true) {
            val running = synchronized(lock) { drainJob } ?: return
            running.join()
        }
    }

    private suspend fun drain() {
        while (true) {
            val (profileId, progress) = synchronized(lock) {
                val iterator = pending.iterator()
                if (!iterator.hasNext()) {
                    drainJob = null
                    return
                }
                val entry = iterator.next()
                val next = entry.key.first to entry.value.snapshot()
                iterator.remove()
                next
            }
            try {
                save(profileId, progress)
            } catch (e: Exception) {
                coroutineContext.ensureActive()
                AppLogger.w("Failed saving manga reading progress", e)
            }
        }
    }

    private class PendingProgress(private var latest: MangaReadingProgress) {
        private val readChapters = mutableSetOf<String>()
        private val chapterPositions = LinkedHashMap<String, MangaChapterProgress>()

        fun add(progress: MangaReadingProgress) {
            latest = progress
            readChapters.addAll(progress.readChapterUrls)
            if (progress.isLastPage()) readChapters.add(progress.chapterUrl)
            chapterPositions.putAll(progress.chapterProgressMap)
            if (progress.totalPages > 0) chapterPositions[progress.chapterUrl] = progress.asChapterProgress()
        }

        fun snapshot() = latest.copy(readChapterUrls = readChapters, chapterProgressMap = chapterPositions)
    }
}
