package com.lagradost.cloudstream3.desktop.player.webview

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.Executor

internal class WebViewSessionLifecycle(
    private val executor: Executor,
    private val initialize: (Long, Int, Int) -> Long,
    private val destroy: () -> Unit,
) {
    private val lock = Any()
    private var owner: Session? = null

    // Accessed only by tasks on the single-threaded executor.
    private var nativeOwner: Session? = null

    inner class Session {
        private var closed = false
        private var ready = false
        private var opening: CompletableDeferred<Long>? = null

        fun open(host: Long, width: Int, height: Int): Deferred<Long> = synchronized(lock) {
            if (closed) return@synchronized CompletableDeferred(0L)
            opening?.let { return@synchronized it }
            if (owner != null) return@synchronized CompletableDeferred(0L)

            val result = CompletableDeferred<Long>()
            opening = result
            owner = this
            executor.execute {
                if (!synchronized(lock) { owner === this }) {
                    result.complete(0L)
                    return@execute
                }
                nativeOwner = this
                try {
                    val window = initialize(host, width, height)
                    val published = synchronized(lock) {
                        ready = owner === this && window != 0L
                        if (ready) window else 0L
                    }
                    result.complete(published)
                } catch (failure: Throwable) {
                    result.completeExceptionally(failure)
                }
            }
            result
        }

        fun isCurrent(): Boolean = synchronized(lock) { owner === this && ready }

        suspend fun awaitWindow(host: Long, width: Int, height: Int): Long {
            var window = 0L
            try {
                window = withTimeoutOrNull(5_000) { open(host, width, height).await() } ?: 0L
                return window
            } finally {
                if (window == 0L) close()
            }
        }

        fun ifCurrent(action: () -> Unit) = synchronized(lock) {
            if (owner === this && ready) action()
        }

        fun close(onClosed: () -> Unit = {}) {
            synchronized(lock) {
                if (closed) return
                closed = true
                if (owner !== this) return
                owner = null
                executor.execute {
                    try {
                        if (nativeOwner === this) destroy()
                    } finally {
                        if (nativeOwner === this) nativeOwner = null
                        onClosed()
                    }
                }
            }
        }
    }
}
